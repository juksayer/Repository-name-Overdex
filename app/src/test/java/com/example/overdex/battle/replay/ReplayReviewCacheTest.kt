package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayReviewCacheTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `persisted sound fits retain source times and only apply to identical review inputs`() = runBlocking {
        val archive = MatchArchive(matchId = "match", articles = emptyList())
        suspend fun open(media: String = "audio", install: Long = 1, timeline: MatchArchive = archive) =
            requireNotNull(ReplayReviewCache.open(temp.root, install, timeline) { media.byteInputStream() })
        val args = listOf("ending-audio", "9", "11", "Dragon Pulse", "134,776", "Dragon Pulse")
        val cache = open()
        val key = cache.key(args)
        val fragment = ReplayAudioFragment("article", 42L, "clip", "ref", 3, 2, 12, .97f)
        val cry = ReplayRecoveredCry(134, 43L, 18L, listOf(fragment))
        val audio = ReplayAudioRecovery(cries = listOf(cry), terminalWholeCries = listOf(cry),
            partialCryCandidates = listOf(ReplayPartialCryCandidate(134, 45L, listOf(fragment), .6f)))
        cache.write(key, audio)
        assertEquals(audio, open().read<ReplayAudioRecovery>(key))
        for (changed in listOf(open("replacement"), open(install = 2), open(timeline = archive.copy(mediaIncluded = false)))) {
            assertNull(changed.read<ReplayAudioRecovery>(changed.key(args)))
        }
        for (i in args.indices) {
            assertNull(cache.read<ReplayAudioRecovery>(cache.key(args.toMutableList().also { it[i] += "-different" })))
        }
        val entry = File(temp.root, "$key.json")
        entry.writeText(entry.readText().replace("article", "wrongid"))
        assertNull(cache.read<ReplayAudioRecovery>(key))
        cache.write(key, audio)
        assertEquals(audio, cache.read<ReplayAudioRecovery>(key))
    }

    @Test fun `unreadable sources bypass cache and writes stay bounded`() = runBlocking {
        val archive = MatchArchive(matchId = "match", articles = emptyList())
        assertNull(ReplayReviewCache.open(temp.root, 1, archive) { null })
        val cache = requireNotNull(ReplayReviewCache.open(temp.root, 1, archive) { "zip".byteInputStream() })
        repeat(135) { cache.write(cache.key(listOf("species", it.toString())), listOf("Vaporeon")) }
        assertEquals(128, temp.root.listFiles()!!.size)
        val huge = cache.key(listOf("huge"))
        cache.write(huge, "a".repeat(512 * 1024))
        assertNull(cache.read<String>(huge))
    }

    @Test fun `complete review keeps its move and hit provenance across cache reopen`() = runBlocking {
        val archive = MatchArchive(matchId = "match", articles = emptyList())
        val actor = com.example.overdex.battle.archive.ArchivedPlayerTeamSlotConfigured(
            1, "Turtonator", 776, "Incinerate", listOf("Dragon Pulse"),
        )
        val fragment = ReplayAudioFragment("source-audio", 42L, "clip", "ref", 3, 2, 12, .97f)
        val charge = ReplayRecoveredCharge("Dragon Pulse", 43L, 18L, listOf(fragment))
        val audio = ReplayAudioRecovery(charges = listOf(charge))
        val evidence = ReplayReviewEvidence(
            listOf(ReplayIdentityObservation("OPPONENT", "Vaporeon", 134, 41L, "CROP", articleId = "species-crop")),
            audio,
            ReplayImpactEvidence(ReplayImpactFrame("banner", "frame", 43L, actor, "Dragon Pulse",
                "impact", 45L, listOf("departure"), 47L, charge), audio),
            ReplayLastOpponentFastEvidence(audio, emptyMap(), setOf("Water Gun"), "source-cry"),
        )
        suspend fun open(zip: String) =
            requireNotNull(ReplayReviewCache.open(temp.root, 1L, archive) { zip.byteInputStream() })
        val cache = open("recording")
        val key = cache.key(listOf("prepared-review-v1"))
        cache.write(key, evidence)
        assertEquals(evidence, open("recording").read<ReplayReviewEvidence>(key))
        val refreshed = open("recording-with-late-evidence")
        assertNull(refreshed.read<ReplayReviewEvidence>(refreshed.key(listOf("prepared-review-v1"))))
    }

    @Test fun `an unchanged recording reuses verified readings without turning missing crops into evidence`() = runBlocking {
        val archive = MatchArchive(matchId = "match", articles = emptyList())
        val cache = requireNotNull(ReplayReviewCache.open(temp.root, 1, archive) { "immutable zip".byteInputStream() })
        val key = cache.key(listOf("prepared-review-v20"))
        val evidence = ReplayReviewEvidence(
            endingReview = ReplayEndingReview(announcements = listOf(ReplayEndingAnnouncement("observed", "Go, Hakamo-o!"))),
        )
        val review = CachedReplayReview(evidence, ReplayReviewVisualGaps(listOf("missing-banner"), listOf("missing-badge")))

        cache.writePreparedReview(key, review, retryRequired = true)
        assertNull(cache.read<CachedReplayReview>(key))

        cache.writePreparedReview(key, review, retryRequired = false)
        val fresh = requireNotNull(ReplayReviewCache.open(temp.root, 1, archive) { "immutable zip".byteInputStream() })
        val recovered = requireNotNull(fresh.read<CachedReplayReview>(key))
        assertEquals(review, recovered)
        assertEquals(listOf("observed"), recovered.evidence.endingReview.announcements.map { it.cropArticleId })
        assertTrue(recovered.evidence.identities.isEmpty())
        assertEquals(2, recovered.visualGaps.count)
        assertTrue(recovered.canReuse(textStillUnavailable = false))
        val deferred = review.copy(textDeferred = true)
        cache.writePreparedReview(key, deferred, retryRequired = false)
        val deferredReopen = requireNotNull(fresh.read<CachedReplayReview>(key))
        assertEquals(deferred, deferredReopen)
        assertTrue(deferredReopen.canReuse(textStillUnavailable = true))
        assertFalse(deferredReopen.canReuse(textStillUnavailable = false))

        val changed = requireNotNull(ReplayReviewCache.open(temp.root, 1, archive) { "replacement zip".byteInputStream() })
        assertNull(changed.read<CachedReplayReview>(changed.key(listOf("prepared-review-v20"))))
    }

}
