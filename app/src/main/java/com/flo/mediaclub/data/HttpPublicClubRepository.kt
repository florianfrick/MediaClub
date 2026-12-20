package com.flo.mediaclub.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.URLEncoder

/** Unauthenticated HTTP reader for `GET /public/invites/{code}`. */
class HttpPublicClubRepository(
    baseUrl: String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : PublicClubRepository {
    private val api = ApiClient(baseUrl, auth = null)

    override fun loadInvite(code: String, onResult: (Result<PublicClub>) -> Unit) {
        scope.launch {
            try {
                val encoded = URLEncoder.encode(code.trim(), "UTF-8")
                val preview = parsePublicClub(api.request("GET", "/public/invites/$encoded"))
                onResult(Result.success(preview))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }
}
