package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/** HTTP-backed "my clubs" repository shared by local dev and deployed paths. */
class HttpClubsRepository(
    baseUrl: String,
    private val auth: ApiAuth,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val cache: SnapshotCache? = null,
) : ClubsRepository {
    private val api = ApiClient(baseUrl, auth)
    /** Invalidates in-flight refreshes when a local create/join changes the list. */
    private var generation = 0
    private var resolvedCacheOwner: String? = null
    private val cacheGeneration = cache?.generation ?: 0L

    override var clubs by mutableStateOf<List<Club>>(emptyList())
        private set

    override var isLoading by mutableStateOf(false)
        private set

    override var errorMessage by mutableStateOf<String?>(null)
        private set

    override val isDemoSession: Boolean
        get() = auth.devUserId != null

    init {
        loadCachedClubs()
        refresh()
    }

    override fun refresh() {
        scope.launch {
            if (isLoading) return@launch
            val requestId = ++generation
            isLoading = true
            try {
                val text = api.request("GET", "/clubs")
                val refreshed = parseClubs(text)
                if (requestId == generation) {
                    clubs = refreshed
                    cacheClubs(text)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == generation) {
                    errorMessage = e.message ?: "Could not reach the club server."
                }
            } finally {
                isLoading = false
            }
        }
    }

    override fun createClub(
        name: String,
        privacy: String,
        onResult: (Result<Club>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("name", name)
                    .put("privacy", privacy)
                    .put("memberName", memberName())
                    .toString()
                val created = parseClub(JSONObject(api.request("POST", "/clubs", body)))
                generation++
                clubs = (clubs.filterNot { it.id == created.id } + created)
                    .sortedWith(compareBy({ it.name }, { it.id }))
                cacheClubs(encodeClubsJson(clubs))
                errorMessage = null
                onResult(Result.success(created))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun joinClub(code: String, onResult: (Result<JoinResult>) -> Unit) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("code", code.trim())
                    .put("memberName", memberName())
                    .toString()
                val response = JSONObject(api.request("POST", "/clubs/join", body))
                val status = runCatching { JoinStatus.valueOf(response.getString("status")) }
                    .getOrNull()
                    ?: throw IllegalStateException("Unexpected join status")
                val joined = response.optJSONObject("club")?.let(::parseClub)
                if (joined != null) {
                    generation++
                    clubs = (clubs.filterNot { it.id == joined.id } + joined)
                        .sortedWith(compareBy({ it.name }, { it.id }))
                    cacheClubs(encodeClubsJson(clubs))
                }
                errorMessage = null
                onResult(Result.success(JoinResult(status, joined)))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    private fun memberName(): String =
        auth.displayName()?.trim()?.takeIf { it.isNotEmpty() } ?: "Member"

    private fun cacheOwner(): String? =
        resolvedCacheOwner ?: auth.cacheOwnerId?.also { resolvedCacheOwner = it }

    private fun activeCache(): SnapshotCache? {
        val store = cache ?: return null
        return store.takeIf { it.generation == cacheGeneration }
    }

    private fun loadCachedClubs() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching { store.read(owner, SnapshotCacheKeys.CLUBS) }.getOrNull() ?: return
        try {
            clubs = parseClubs(cached)
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.CLUBS) }
        }
    }

    private fun cacheClubs(json: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.CLUBS, json) }
    }

    private fun parseClubs(text: String): List<Club> {
        val array = JSONObject(text).getJSONArray("clubs")
        return (0 until array.length()).map { index -> parseClub(array.getJSONObject(index)) }
    }

    private fun parseClub(item: JSONObject): Club = parseClubJson(item)
}
