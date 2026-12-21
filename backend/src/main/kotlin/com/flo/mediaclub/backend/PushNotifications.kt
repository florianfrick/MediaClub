package com.flo.mediaclub.backend

import com.amazonaws.services.lambda.runtime.Context
import com.amazonaws.services.lambda.runtime.RequestHandler
import com.flo.mediaclub.domain.NotificationKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

data class FirebaseServiceAccount(
    val projectId: String,
    val clientEmail: String,
    val privateKeyPem: String,
    val tokenUri: String,
)

interface FirebaseCredentialsProvider {
    fun get(): FirebaseServiceAccount
}

/** Deployed Firebase credentials: reads the service-account JSON from SSM SecureString. */
class SsmFirebaseCredentials(
    private val parameterName: String?,
    private val region: String,
    private val clientFactory: () -> SsmClient = {
        SsmClient.builder().region(Region.of(region)).build()
    },
) : FirebaseCredentialsProvider {
    @Volatile
    private var cached: FirebaseServiceAccount? = null
    private val lock = Any()
    private val client by lazy { clientFactory() }

    override fun get(): FirebaseServiceAccount {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val name = parameterName?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("FIREBASE_SERVICE_ACCOUNT_PARAMETER is not configured")
            val raw = client.getParameter(
                GetParameterRequest.builder()
                    .name(name)
                    .withDecryption(true)
                    .build(),
            ).parameter()?.value()?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Firebase service account parameter is empty")
            val parsed = parseServiceAccount(raw)
            cached = parsed
            return parsed
        }
    }

    companion object {
        fun parseServiceAccount(raw: String): FirebaseServiceAccount {
            val root = Json.parseToJsonElement(raw).jsonObject
            fun required(name: String): String =
                root[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Firebase service account missing $name")
            return FirebaseServiceAccount(
                projectId = required("project_id"),
                clientEmail = required("client_email"),
                privateKeyPem = required("private_key"),
                tokenUri = root["token_uri"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: "https://oauth2.googleapis.com/token",
            )
        }
    }
}

data class PushMessage(
    val token: String,
    val title: String,
    val body: String,
    val data: Map<String, String>,
)

sealed interface PushSendResult {
    data object Sent : PushSendResult
    data object InvalidToken : PushSendResult
    data class Retryable(val message: String) : PushSendResult
}

internal fun classifyFcmResponse(statusCode: Int, responseBody: String): PushSendResult = when {
    statusCode in 200..299 -> PushSendResult.Sent
    statusCode == 404 || responseBody.contains("UNREGISTERED") -> PushSendResult.InvalidToken
    statusCode == 400 &&
        responseBody.contains("registration token", ignoreCase = true) &&
        (
            responseBody.contains("not a valid", ignoreCase = true) ||
                responseBody.contains("invalid registration token", ignoreCase = true)
            ) -> PushSendResult.InvalidToken
    else -> PushSendResult.Retryable("FCM HTTP $statusCode: ${responseBody.take(300)}")
}

interface PushSender {
    fun send(message: PushMessage): PushSendResult
}

/** Sends FCM HTTP v1 messages using OAuth2 JWT auth from the Firebase service account. */
class FcmPushSender(
    private val credentials: () -> FirebaseServiceAccount,
    private val http: HttpClient = HttpClient.newHttpClient(),
    private val clock: Clock = Clock.systemUTC(),
) : PushSender {
    private val json = Json { ignoreUnknownKeys = true }
    private var cachedToken: String? = null
    private var cachedTokenExpiresAt: Instant = Instant.EPOCH
    private val lock = Any()

    override fun send(message: PushMessage): PushSendResult {
        return try {
            val account = credentials()
            val accessToken = accessToken(account)
            val body = buildJsonObject {
                putJsonObject("message") {
                    put("token", message.token)
                    putJsonObject("notification") {
                        put("title", message.title)
                        put("body", message.body)
                    }
                    putJsonObject("android") {
                        put("priority", "HIGH")
                        putJsonObject("notification") {
                            put("channel_id", "mediaclub")
                        }
                    }
                    if (message.data.isNotEmpty()) {
                        putJsonObject("data") {
                            message.data.forEach { (key, value) -> put(key, value) }
                        }
                    }
                }
            }.toString()
            val request = HttpRequest.newBuilder()
                .uri(URI.create("https://fcm.googleapis.com/v1/projects/${account.projectId}/messages:send"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            classifyFcmResponse(response.statusCode(), response.body().orEmpty())
        } catch (e: Exception) {
            PushSendResult.Retryable(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun accessToken(account: FirebaseServiceAccount): String {
        val now = clock.instant()
        synchronized(lock) {
            val cached = cachedToken
            if (cached != null && now.isBefore(cachedTokenExpiresAt.minusSeconds(60))) return cached
            val assertion = buildJwt(account, now)
            val form = "grant_type=" +
                URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", "UTF-8") +
                "&assertion=" + URLEncoder.encode(assertion, "UTF-8")
            val request = HttpRequest.newBuilder()
                .uri(URI.create(account.tokenUri))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                throw IllegalStateException(
                    "Firebase token exchange failed: HTTP ${response.statusCode()} ${response.body().take(200)}",
                )
            }
            val obj = Json.parseToJsonElement(response.body()).jsonObject
            val token = obj["access_token"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Firebase token response missing access_token")
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
            cachedToken = token
            cachedTokenExpiresAt = now.plusSeconds(expiresIn)
            return token
        }
    }

    private fun buildJwt(account: FirebaseServiceAccount, now: Instant): String {
        val header = buildJsonObject {
            put("alg", "RS256")
            put("typ", "JWT")
        }.toString()
        val claims = buildJsonObject {
            put("iss", account.clientEmail)
            put("scope", "https://www.googleapis.com/auth/firebase.messaging")
            put("aud", account.tokenUri)
            put("iat", now.epochSecond)
            put("exp", now.epochSecond + 3600)
        }.toString()
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val signingInput = encoder.encodeToString(header.toByteArray(StandardCharsets.UTF_8)) +
            "." + encoder.encodeToString(claims.toByteArray(StandardCharsets.UTF_8))
        val keyBytes = Base64.getMimeDecoder().decode(
            account.privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("\\s".toRegex(), ""),
        )
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(signingInput.toByteArray(StandardCharsets.UTF_8))
        }.sign()
        return signingInput + "." + encoder.encodeToString(signature)
    }
}

/** Processes transactional push outbox rows with bounded retries. */
class PushOutboxProcessor(
    private val store: ClubStore,
    private val sender: PushSender,
    private val clock: Clock = Clock.systemUTC(),
    private val logger: (String) -> Unit = {},
    private val maxConcurrency: Int = 1,
) {
    fun process(): Int {
        val now = clock.instant()
        val workerId = "push-worker-${UUID.randomUUID()}"
        store.loadNotificationFanout().forEach { event ->
            if (store.claimNotificationFanout(event, workerId, now, FANOUT_CLAIM_LEASE)) {
                store.applyNotificationFanout(event)
            }
        }
        val dueRows = store.loadDuePushOutbox(now)
            .filter { row -> store.claimPushOutbox(row, workerId, now, PUSH_CLAIM_LEASE) }
        val clubCache = mutableMapOf<String, ClubRecords?>()
        val tokenCache = mutableMapOf<String, List<DeviceTokenRecord>>()
        if (maxConcurrency <= 1 || dueRows.size <= 1) {
            return dueRows.sumOf { row -> processRow(row, now, clubCache, tokenCache) }
        }
        val executor = Executors.newFixedThreadPool(minOf(maxConcurrency, dueRows.size))
        try {
            val futures = dueRows.map { row ->
                executor.submit(Callable { processRow(row, now, clubCache, tokenCache) })
            }
            return futures.sumOf { future ->
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun processRow(
        row: PushOutboxRecord,
        now: Instant,
        clubCache: MutableMap<String, ClubRecords?>,
        tokenCache: MutableMap<String, List<DeviceTokenRecord>>,
    ): Int {
        if (row.attempts >= MAX_ATTEMPTS) {
            store.deletePushOutbox(row)
            return 0
        }
        val club = synchronized(clubCache) {
            if (clubCache.containsKey(row.clubId)) {
                clubCache[row.clubId]
            } else {
                store.loadClub(row.clubId).also { clubCache[row.clubId] = it }
            }
        }
        if (club == null) {
            store.deletePushOutbox(row)
            return 1
        }
        val tokens = synchronized(tokenCache) {
            tokenCache[row.userId]
                ?: store.loadDeviceTokens(row.userId).also { tokenCache[row.userId] = it }
        }
        if (tokens.isEmpty()) {
            store.deletePushOutbox(row)
            return 1
        }
        val text = pushMessage(club, row)
        val data = buildMap {
            put("kind", row.kind.name)
            put("clubId", row.clubId)
            put("notificationId", row.notificationId)
            row.bookId?.let { put("bookId", it) }
            row.meetingId?.let { put("meetingId", it) }
        }
        var retryError: String? = null
        val delivered = row.deliveredTokens.toMutableSet()
        var remainingTokens: List<DeviceTokenRecord> = tokens
        tokens.forEach { token ->
            if (token.token in row.deliveredTokens) return@forEach
            when (val result = sender.send(PushMessage(token.token, club.club.name, text, data))) {
                PushSendResult.Sent -> delivered += token.token
                PushSendResult.InvalidToken -> {
                    store.unregisterDeviceToken(row.userId, token.token)
                    remainingTokens = remainingTokens.filterNot { it.token == token.token }
                }
                is PushSendResult.Retryable -> if (retryError == null) retryError = result.message
            }
        }
        synchronized(tokenCache) { tokenCache[row.userId] = remainingTokens }
        val error = retryError
        if (error == null) {
            store.deletePushOutbox(row)
        } else {
            val attempts = row.attempts + 1
            if (attempts >= MAX_ATTEMPTS) {
                val message = "Push outbox row ${row.id} for ${row.userId} failed permanently " +
                    "after $attempts attempts: $error"
                logger(permanentFailureLogLine(message, now))
                store.recordFailedPush(
                    FailedPushRecord(
                        id = row.id,
                        notificationId = row.notificationId,
                        userId = row.userId,
                        clubId = row.clubId,
                        kind = row.kind,
                        actorId = row.actorId,
                        bookId = row.bookId,
                        meetingId = row.meetingId,
                        createdAt = row.createdAt,
                        attempts = attempts,
                        lastError = error,
                        failedAt = now,
                    ),
                )
                store.deletePushOutbox(row)
            } else {
                val backoffMinutes = minOf(60L, 1L shl minOf(6, attempts - 1))
                store.savePushOutbox(
                    row.copy(
                        attempts = attempts,
                        nextAttemptAt = now.plusSeconds(backoffMinutes * 60),
                        lastError = error,
                        deliveredTokens = delivered,
                    ),
                    previous = row,
                )
            }
        }
        return 1
    }

    private fun permanentFailureLogLine(message: String, failedAt: Instant): String =
        buildJsonObject {
            putJsonObject("_aws") {
                put("Timestamp", failedAt.toEpochMilli())
                putJsonArray("CloudWatchMetrics") {
                    add(
                        buildJsonObject {
                            put("Namespace", "MediaClub/Push")
                            putJsonArray("Dimensions") {
                                add(buildJsonArray { add(JsonPrimitive("Service")) })
                            }
                            putJsonArray("Metrics") {
                                add(
                                    buildJsonObject {
                                        put("Name", "PermanentFailures")
                                        put("Unit", "Count")
                                    },
                                )
                            }
                        },
                    )
                }
            }
            put("Service", "PushOutbox")
            put("PermanentFailures", 1)
            put("level", "ERROR")
            put("message", message)
        }.toString()

    private fun pushMessage(records: ClubRecords, row: PushOutboxRecord): String {
        val actorName = records.members.firstOrNull { it.id == row.actorId }?.name
            ?: records.joinRequests.firstOrNull { it.request.userId == row.actorId }?.request?.name
            ?: row.actorId
        val bookTitle = row.bookId?.let { id -> records.books.firstOrNull { it.id == id }?.title }
        val title = bookTitle?.let { "\"$it\"" }
        val clubName = records.club.name
        val action = when (row.kind) {
            NotificationKind.ITEM_ADDED -> "added an item"
            NotificationKind.PROGRESS_UPDATED -> "updated progress"
            NotificationKind.PROGRESS_CLEARED -> "cleared progress"
            NotificationKind.COMPLETED -> "completed"
            NotificationKind.RATED -> "rated"
            NotificationKind.RATING_CLEARED -> "cleared the rating"
            NotificationKind.ANSWERS_UPDATED -> "updated answers"
            NotificationKind.LIKED -> "liked"
            NotificationKind.LIKE_REMOVED -> "removed the like"
            NotificationKind.SKIPPED -> "is intending to skip"
            NotificationKind.SKIPPED_UNDONE -> "is no longer intending to skip"
            NotificationKind.MEETING_SCHEDULED -> "scheduled a meeting"
            NotificationKind.MEETING_CHANGED -> "changed a meeting"
            NotificationKind.MEETING_CANCELLED -> "cancelled a meeting"
            NotificationKind.MEMBER_JOINED -> "joined the club"
            NotificationKind.MEETING_REMINDER -> "has an upcoming meeting"
            NotificationKind.YOUR_TURN_TO_PICK -> "is next to pick"
            NotificationKind.COMPLETION_FOLLOW_UP -> "completed"
            NotificationKind.JOIN_REQUESTED -> "requested to join"
            NotificationKind.JOIN_REQUEST_APPROVED -> "approved a join request"
            NotificationKind.JOIN_REQUEST_REJECTED -> "rejected a join request"
            NotificationKind.PROPOSAL_SUBMITTED -> "submitted a proposal"
        }
        return when (row.kind) {
            NotificationKind.ITEM_ADDED -> "$actorName added ${title ?: "an item"} to $clubName"
            NotificationKind.MEMBER_JOINED -> "$actorName joined $clubName"
            NotificationKind.ANSWERS_UPDATED -> if (title != null) {
                "$actorName updated answers on $title in $clubName"
            } else {
                "$actorName updated answers in $clubName"
            }
            NotificationKind.MEETING_REMINDER -> if (title != null) {
                "Upcoming meeting for $title in $clubName"
            } else {
                "Upcoming meeting in $clubName"
            }
            NotificationKind.YOUR_TURN_TO_PICK -> if (title != null) {
                "Your turn to pick for $title in $clubName"
            } else {
                "Your turn to pick in $clubName"
            }
            NotificationKind.COMPLETION_FOLLOW_UP -> if (title != null) {
                "How was $title? Add a rating or answer questions in $clubName"
            } else {
                "Add a rating or answer questions in $clubName"
            }
            NotificationKind.JOIN_REQUESTED -> "$actorName requested to join $clubName"
            NotificationKind.JOIN_REQUEST_APPROVED -> "Your request to join $clubName was approved"
            NotificationKind.JOIN_REQUEST_REJECTED -> "Your request to join $clubName was rejected"
            NotificationKind.PROPOSAL_SUBMITTED -> if (title != null) {
                "$actorName submitted a proposal for $title in $clubName"
            } else {
                "$actorName submitted a proposal in $clubName"
            }
            NotificationKind.MEETING_SCHEDULED,
            NotificationKind.MEETING_CHANGED,
            NotificationKind.MEETING_CANCELLED,
            -> if (title != null) {
                "$actorName $action for $title in $clubName"
            } else {
                "$actorName $action in $clubName"
            }
            else -> if (title != null) {
                val connector = when (row.kind) {
                    NotificationKind.PROGRESS_CLEARED,
                    NotificationKind.RATING_CLEARED,
                    NotificationKind.LIKE_REMOVED,
                    -> " on "
                    else -> " "
                }
                "$actorName $action$connector$title in $clubName"
            } else {
                "$actorName $action in $clubName"
            }
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        val FANOUT_CLAIM_LEASE: Duration = Duration.ofMinutes(2)
        val PUSH_CLAIM_LEASE: Duration = Duration.ofMinutes(2)
    }
}

/** Scheduled Lambda entry point for push outbox delivery. */
class PushOutboxHandler : RequestHandler<Map<String, Any>, Unit> {
    private val config = BackendConfig.fromEnv(localDefaults = false)
    private val store by lazy {
        DynamoClubStore(DynamoSetup.createClient(config), config.tableName)
    }
    private val sender by lazy {
        FcmPushSender(
            credentials = SsmFirebaseCredentials(
                parameterName = config.firebaseServiceAccountParameter,
                region = config.region,
            ).let { provider -> { provider.get() } },
        )
    }

    override fun handleRequest(input: Map<String, Any>?, context: Context?) {
        try {
            val clock = Clock.systemUTC()
            ScheduledNotificationsProcessor(store, clock).process()
            PushOutboxProcessor(
                store,
                sender,
                clock,
                logger = { message -> context?.logger?.log(message) },
                maxConcurrency = 4,
            ).process()
        } catch (e: Exception) {
            context?.logger?.log("Push outbox processing failed: ${e.stackTraceToString()}")
            throw e
        }
    }
}
