package com.flo.mediaclub.data

import com.flo.mediaclub.domain.Question

data class PublicClub(
    val club: Club,
    val members: List<Member>,
    val books: List<ClubBook>,
    val questions: List<Question>,
    val meetings: List<ClubMeeting>,
    val series: List<ClubSeries>,
    val proposals: List<ClubProposal>,
)

/** Loads the read-only snapshot reached from a public club invite link. */
interface PublicClubRepository {
    fun loadInvite(code: String, onResult: (Result<PublicClub>) -> Unit)
}
