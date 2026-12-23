package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import kotlin.system.exitProcess

/**
 * One-time club backfill maintenance entry point:
 * `.\gradlew.bat :backend:backfillClub` with `BACKFILL_PLAN_PATH` pointing at a
 * JSON plan and `DEV_SEED_TARGET=local|aws` selecting the target table.
 *
 * Plans are generated from local spreadsheets/exports outside the repo; this
 * utility resolves canonical media ids, writes shared catalogue rows + club
 * items + member-owned participation rows, and preserves existing club rows not
 * represented in the plan (meetings, questions, proposals, join requests). It
 * is not part of the runtime API.
 */
@Serializable
private data class BackfillMember(
    val id: String,
    val name: String,
)

@Serializable
private data class BackfillParticipation(
    val memberId: String,
    val rating: Double? = null,
    val liked: Boolean = false,
)

@Serializable
private data class BackfillMedia(
    val provider: String,
    val providerId: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val mediaType: String = "BOOK",
    val totalPages: Int? = null,
    val totalChapters: Int? = null,
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    val providerRatingTenths: Int? = null,
    val providerRatingCount: Int? = null,
    val participations: List<BackfillParticipation> = emptyList(),
)

@Serializable
private data class BackfillPlan(
    val clubId: String,
    val ownerId: String,
    val ownerName: String? = null,
    val members: List<BackfillMember> = emptyList(),
    val media: List<BackfillMedia> = emptyList(),
)

private val planJson = Json { ignoreUnknownKeys = true }

private data class BackfillSummary(
    val clubId: String,
    val members: Int,
    val books: Int,
    val movies: Int,
    val tv: Int,
    val participations: Int,
)

private fun applyBackfillPlan(
    store: ClubStore,
    plan: BackfillPlan,
    now: Instant,
): BackfillSummary {
    require(plan.clubId.isNotBlank()) { "Plan clubId is required" }
    require(plan.ownerId.isNotBlank()) { "Plan ownerId is required" }
    val existing = store.loadClub(plan.clubId)
        ?: error("Club ${plan.clubId} does not exist")
    require(existing.club.ownerId == plan.ownerId) {
        "Club ${plan.clubId} owner is ${existing.club.ownerId}, expected ${plan.ownerId}"
    }

    val existingById = existing.members.associateBy { it.id }
    val membersById = linkedMapOf<String, MemberRecord>()
    val ownerExisting = existingById[plan.ownerId]
    membersById[plan.ownerId] = MemberRecord(
        id = plan.ownerId,
        name = plan.ownerName?.trim()?.takeIf { it.isNotEmpty() }
            ?: ownerExisting?.name?.takeIf { it.isNotBlank() }
            ?: "Member",
        membership = ownerExisting?.membership
            ?: Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
    )
    plan.members.forEach { member ->
        if (member.id == plan.ownerId || member.id in membersById) return@forEach
        val existingMember = existingById[member.id]
        membersById[member.id] = existingMember?.copy(
            name = member.name.ifBlank { existingMember.name },
        ) ?: MemberRecord(
            id = member.id,
            name = member.name,
            membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
        )
    }
    val memberIds = membersById.keys

    val books = mutableListOf<BookRecord>()
    val participations = mutableListOf<ParticipationRecord>()
    val activity = ItemActivity(lastActivityAt = now)
    plan.media.forEach { media ->
        val mediaType = runCatching { MediaType.valueOf(media.mediaType) }.getOrElse {
            error("Invalid mediaType '${media.mediaType}' for ${media.title}")
        }
        val providerId = MediaTypes.normalizeProviderId(mediaType, media.providerId)
        val itemId = MediaTypes.itemId(mediaType, providerId)
        val mediaId = MediaTypes.mediaId(mediaType, providerId)
        val expectedProvider = MediaTypes.provider(mediaType)
        require(media.provider.equals(expectedProvider, ignoreCase = true)) {
            "Media ${media.title} provider ${media.provider} does not match $expectedProvider"
        }
        val record = BookRecord(
            id = itemId,
            mediaId = mediaId,
            title = media.title,
            authors = media.authors,
            totalPages = media.totalPages,
            totalChapters = media.totalChapters,
            chapterStartPages = media.chapterStartPages,
            audioSeconds = media.audioSeconds,
            coverUrl = media.coverUrl,
            releaseYear = media.releaseYear,
            activity = activity,
            createdAt = now,
            mediaType = mediaType,
            overview = media.overview,
            totalSeasons = media.totalSeasons,
            totalEpisodes = media.totalEpisodes,
            seasonEpisodeCounts = media.seasonEpisodeCounts,
            genres = media.genres,
            providerRatingTenths = media.providerRatingTenths,
            providerRatingCount = media.providerRatingCount,
        )
        books += record
        media.participations.forEach { participation ->
            require(participation.memberId in memberIds) {
                "Participation references unknown member ${participation.memberId} for ${media.title}"
            }
            val rating = participation.rating?.let { Rating.of(it) }
            val progress = when (mediaType) {
                MediaType.BOOK -> media.totalPages
                    ?.takeIf { it > 0 }
                    ?.let { Progress.Tracked(ProgressMethod.PAGES, it, it) }
                    ?: Progress.Untracked
                MediaType.MOVIE -> Progress.Tracked(ProgressMethod.WATCHED, 1, 1)
                MediaType.TV -> {
                    val counts = media.seasonEpisodeCounts
                        ?.takeIf { list -> list.isNotEmpty() && list.all { it > 0 } }
                        ?: media.totalSeasons?.let { seasons ->
                            media.totalEpisodes?.takeIf { it >= seasons }?.let { episodes ->
                                runCatching {
                                    Progress.SeasonEpisode.countsFor(seasons, episodes)
                                }.getOrNull()
                            }
                        }
                    if (counts != null) {
                        Progress.SeasonEpisode(
                            currentSeason = counts.size,
                            currentEpisode = counts.last(),
                            seasonEpisodeCounts = counts,
                        )
                    } else {
                        Progress.Untracked
                    }
                }
            }
            participations += ParticipationRecord(
                bookId = itemId,
                memberId = participation.memberId,
                participation = Participation(
                    progress = progress,
                    completed = true,
                    completedAt = null,
                    rating = rating,
                    liked = participation.liked,
                    answers = emptyMap(),
                    hidden = false,
                    skipped = false,
                ),
                version = 1,
                share = ItemShare(),
            )
        }
    }

    store.seedClub(
        club = existing.club.copy(ownerId = plan.ownerId),
        members = membersById.values.toList(),
        books = books,
        participations = participations,
        meetings = existing.meetings,
        rsvps = existing.rsvps,
        series = existing.series,
        proposals = existing.proposals,
        questions = existing.questions,
        joinRequests = existing.joinRequests,
    )
    return BackfillSummary(
        clubId = plan.clubId,
        members = membersById.size,
        books = books.count { it.mediaType == MediaType.BOOK },
        movies = books.count { it.mediaType == MediaType.MOVIE },
        tv = books.count { it.mediaType == MediaType.TV },
        participations = participations.size,
    )
}

fun main() {
    val env = System.getenv()
    val planPath = env["BACKFILL_PLAN_PATH"]?.trim()?.takeIf { it.isNotEmpty() }
    if (planPath == null) {
        System.err.println("BACKFILL_PLAN_PATH is required")
        exitProcess(1)
    }
    val target = try {
        parseSeedTarget(env["DEV_SEED_TARGET"])
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(1)
    }
    val plan = try {
        planJson.decodeFromString(BackfillPlan.serializer(), File(planPath).readText())
    } catch (e: Exception) {
        System.err.println("Could not read backfill plan $planPath: ${e.message}")
        exitProcess(1)
    }
    val config = BackendConfig.fromEnv(env, localDefaults = target == SeedTarget.LOCAL)
    val client = DynamoSetup.createClient(config)
    try {
        if (target == SeedTarget.LOCAL) {
            DynamoSetup.ensureTable(client, config.tableName)
        }
        val summary = applyBackfillPlan(
            store = DynamoClubStore(client, config.tableName),
            plan = plan,
            now = Instant.now(),
        )
        println(
            "Backfilled club ${summary.clubId}: members=${summary.members}, " +
                "books=${summary.books}, movies=${summary.movies}, tv=${summary.tv}, " +
                "participations=${summary.participations}",
        )
    } catch (e: Exception) {
        System.err.println("Backfill failed: ${e.message}")
        e.printStackTrace()
        exitProcess(1)
    } finally {
        client.close()
    }
}
