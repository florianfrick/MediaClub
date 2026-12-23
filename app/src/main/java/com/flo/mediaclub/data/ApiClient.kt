package com.flo.mediaclub.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal class ClubApiException(
    message: String,
    /** True only when the local session can no longer supply a valid token. */
    val sessionExpired: Boolean = false,
    /** HTTP status code for server responses, or null for local/transport failures. */
    val status: Int? = null,
) : RuntimeException(message)

private data class HttpResult(val status: Int, val text: String)

/**
 * Shared HTTP transport for the MediaClub API. Auth headers come from [ApiAuth]:
 * dev mode sends `X-Dev-User-Id`; Cognito mode sends `Authorization: Bearer
 * <access token>` and refreshes once on 401 before returning to sign-in.
 */
internal class ApiClient(
    private val baseUrl: String,
    private val auth: ApiAuth?,
) {
    suspend fun request(method: String, path: String, body: String? = null): String {
        val first = performRequest(method, path, body, forceRefresh = false)
        if (first.status in 200..299) return first.text
        if (first.status != 401 || auth == null) {
            throw ClubApiException(
                errorMessage(first.text, first.status),
                status = first.status,
            )
        }
        if (auth.devUserId != null) {
            throw ClubApiException(errorMessage(first.text, 401), status = 401)
        }

        // Bearer session rejected: force one token refresh and retry.
        val retry = try {
            performRequest(method, path, body, forceRefresh = true)
        } catch (e: ClubApiException) {
            // A transport failure after a 401 is not a session expiry; keep the
            // user signed in and surface the real error.
            if (e.sessionExpired) {
                auth.onUnauthorized()
                throw ClubApiException("Session expired. Please sign in again.", sessionExpired = true)
            }
            throw e
        }
        if (retry.status in 200..299) return retry.text
        if (retry.status == 401) {
            auth.onUnauthorized()
            throw ClubApiException(
                "Session expired. Please sign in again.",
                sessionExpired = true,
                status = 401,
            )
        }
        throw ClubApiException(
            errorMessage(retry.text, retry.status),
            status = retry.status,
        )
    }

    private suspend fun performRequest(
        method: String,
        path: String,
        body: String?,
        forceRefresh: Boolean,
    ): HttpResult = withContext(Dispatchers.IO) {
        val headers = mutableMapOf("Accept" to "application/json")
        if (auth != null) {
            val devUserId = auth.devUserId
            if (devUserId != null) {
                headers["X-Dev-User-Id"] = devUserId
            } else {
                val token = auth.accessToken(forceRefresh)
                    ?: throw ClubApiException(
                        if (auth.hasStoredSession) {
                            "Could not refresh your session. Check your connection and try again."
                        } else {
                            "Please sign in to continue."
                        },
                        sessionExpired = !auth.hasStoredSession,
                    )
                headers["Authorization"] = "Bearer $token"
            }
        }

        val connection = try {
            (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5_000
                // Java Lambda cold starts take ~7s; allow room for the first request.
                readTimeout = 15_000
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
        } catch (e: IOException) {
            throw ClubApiException("Could not reach the club server.")
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResult(code, text)
        } catch (e: IOException) {
            Log.w("MediaClubApi", "Request failed for $method $path", e)
            throw ClubApiException("Could not reach the club server.")
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(body: String, status: Int): String =
        runCatching { JSONObject(body).optString("error") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Request failed with status $status."
}
