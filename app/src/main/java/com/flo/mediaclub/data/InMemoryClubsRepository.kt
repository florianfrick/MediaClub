package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ClubCreation
import java.time.Instant

/** In-memory [ClubsRepository] for previews and tests. */
class InMemoryClubsRepository(
    initialClubs: List<Club> = emptyList(),
) : ClubsRepository {
    override var clubs by mutableStateOf(initialClubs)
        private set

    override val isLoading: Boolean
        get() = false

    override val errorMessage: String?
        get() = null

    private var nextClubNumber = initialClubs.size + 1

    override fun refresh() = Unit

    override fun createClub(name: String, onResult: (Result<Club>) -> Unit) {
        val result = runCatching {
            val id = "club-$nextClubNumber"
            val bootstrap = ClubCreation.create(
                clubId = id,
                rawName = name,
                creatorId = "in-memory-user",
                now = Instant.now(),
            )
            nextClubNumber += 1
            Club(
                id = bootstrap.club.id,
                name = bootstrap.club.name,
                privacy = bootstrap.club.privacy.name,
            )
        }
        result.onSuccess { club ->
            clubs = (clubs + club).sortedWith(compareBy({ it.name }, { it.id }))
        }
        onResult(result)
    }
}
