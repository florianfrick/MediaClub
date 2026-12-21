package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ClubCreation
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Invites
import java.time.Instant

/** In-memory [ClubsRepository] for previews and tests. */
class InMemoryClubsRepository(
    initialClubs: List<Club> = emptyList(),
    private val inviteCodes: Map<String, Club> = emptyMap(),
) : ClubsRepository {
    override var clubs by mutableStateOf(initialClubs)
        private set

    override val isLoading: Boolean
        get() = false

    override val errorMessage: String?
        get() = null

    private var nextClubNumber = initialClubs.size + 1

    override fun refresh() = Unit

    override fun createClub(
        name: String,
        privacy: String,
        onResult: (Result<Club>) -> Unit,
    ) {
        val result = runCatching {
            val id = "club-$nextClubNumber"
            val parsedPrivacy = runCatching { ClubPrivacy.valueOf(privacy) }.getOrNull()
                ?: throw IllegalArgumentException("Privacy must be PRIVATE or PUBLIC")
            val bootstrap = ClubCreation.create(
                clubId = id,
                rawName = name,
                creatorId = "in-memory-user",
                now = Instant.now(),
                privacy = parsedPrivacy,
            )
            nextClubNumber += 1
            Club(
                id = bootstrap.club.id,
                name = bootstrap.club.name,
                privacy = bootstrap.club.privacy.name,
                ownerId = bootstrap.club.ownerId,
                permissions = bootstrap.club.permissions,
            )
        }
        result.onSuccess { club ->
            clubs = (clubs + club).sortedWith(compareBy({ it.name }, { it.id }))
        }
        onResult(result)
    }

    override fun joinClub(code: String, onResult: (Result<JoinResult>) -> Unit) {
        val result = runCatching {
            val normalized = Invites.normalizeCode(code)
            val club = inviteCodes[normalized]
                ?: throw IllegalArgumentException("Invalid or expired invite code.")
            JoinResult(JoinStatus.JOINED, club)
        }
        result.onSuccess { joined ->
            val club = joined.club
            if (club != null && joined.status == JoinStatus.JOINED) {
                clubs = (clubs.filterNot { it.id == club.id } + club)
                    .sortedWith(compareBy({ it.name }, { it.id }))
            }
        }
        onResult(result)
    }
}
