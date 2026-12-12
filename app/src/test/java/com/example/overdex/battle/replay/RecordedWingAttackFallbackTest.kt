package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedDepartureFastMoveSoundMeasured
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedWingAttackFallbackTest {
    @Test fun survivalRulesOutTheEarlierHitAndOnlyRecoveredWingAttackGetsCredit() {
        val originalPath = System.getenv("OVERDEX_GOLBAT_1512_ARCHIVE")
        val reviewedPath = System.getenv("OVERDEX_GOLBAT_1512_REVIEWED")
        assumeTrue(!originalPath.isNullOrBlank() && !reviewedPath.isNullOrBlank())
        val originalFile = File(requireNotNull(originalPath))
        val reviewedFile = File(requireNotNull(reviewedPath))
        val hash = ReplayRetainedAudioRecovery.sha(originalFile.readBytes())
        assertEquals("5e0abcf836cc8c3b1c63b11a0bc9a30f90c4e612e0a3b6c0223ad90ead5249b3", hash)
        val archive = read(originalFile)
        val review = read(reviewedFile)
        assertEquals(archive.matchId, review.matchId)
        assertEquals(archive.articles, review.articles.take(archive.articles.size))
        val before = MatchArchiveSerializer.serialize(archive)
        val start = archive.articles.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!
        val early = archive.articles.single { it.articleId == EARLIER }
        val live = archive.articles.single { it.articleId == SLIVER }
        val cry = archive.articles.single { it.articleId == CRY }
        val sound = review.articles.single { it.articleId == LATER }.payload as ArchivedDepartureFastMoveSoundMeasured
        val sliverAt = requireNotNull(live.monotonicTimeNanos)
        assertTrue(early.monotonicTimeNanos!! < sliverAt)
        assertTrue(sliverAt < sound.excerptAtNanos)
        assertEquals(71.327, (sound.excerptAtNanos - start) / 1e9, .001)
        val tick = archive.articles.single { it.articleId == TICK }
        val cryAt = requireNotNull(cry.monotonicTimeNanos)
        assertEquals(sliverAt, ReplayHpEvidence(archive.articles).corroboratedPostHitSurvivalAt(tick, cryAt) { true })
        // Repeated readings at a single capture time cannot confirm the plateau.
        assertNull(ReplayHpEvidence(archive.articles).corroboratedPostHitSurvivalAt(tick, cryAt) {
            it == tick.monotonicTimeNanos || it == sliverAt
        })

        val originalReplay = replay(archive)
        val initialFaint = faint(originalReplay)
        assertEquals(cry.monotonicTimeNanos, initialFaint.atNanos)
        assertTrue(initialFaint.faintTiming is ReplayFaintTiming.Cry)
        // Owner-only credit does not name the earlier attack or fabricate a Wing Attack.
        val owner = requireNotNull(initialFaint.lastWitnessedAttack)
        assertTrue(owner.ownerOnly)
        assertEquals("Golbat", owner.attackerSpeciesName)
        assertNull(owner.moveName)
        assertTrue(EARLIER !in owner.sourceArticleIds)
        assertNull(initialFaint.finishingAttribution)
        assertTrue(originalReplay.timedArticles.any { it.articleId == EARLIER })

        for (rows in listOf(review.articles, review.articles.reversed())) {
            val replay = replay(archive.copy(articles = rows))
            val link = replay.finishingFastMoveAssociations.single { it.recipientSpeciesName == "Vaporeon" }
            assertEquals("Wing Attack", link.moveName)
            assertEquals("Golbat", link.attackerSpeciesName)
            assertEquals(sound.excerptAtNanos, link.moveSourceAtNanos)
            assertEquals(listOf(LATER), link.moveArticleIds)
            assertNull(link.reception)
            assertEquals(cry.monotonicTimeNanos, faint(replay).atNanos)
            assertEquals(link, faint(replay).finishingAttribution)
            assertNull(faint(replay).lastWitnessedAttack)
            assertEquals(1, replay.sceneAt(link.landingAtNanos).fastMoveActions.count { it.finishingAssociation == link })
            assertTrue(replay.eventMarkers.none { EARLIER in it.sourceArticleIds && it.finishingAttribution != null })
        }
        assertEquals(before, MatchArchiveSerializer.serialize(archive))
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(originalFile.readBytes()))
    }

    private fun read(file: File) = ZipFile(file).use { zip ->
        MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
    }

    private fun replay(archive: MatchArchive) = MatchReplayModel(archive, mapOf("Golbat" to 42, "Vaporeon" to 134),
        fastMovesBySpeciesName = mapOf("Golbat" to listOf(Move("Wing Attack", PokemonType.FLYING, 5, 7, true, 2))))

    private fun faint(replay: MatchReplayModel) = replay.eventMarkers.single {
        it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label
    }

    private companion object {
        const val EARLIER = "980b8f78-02fb-4445-98d3-b219efe8feb4"
        const val TICK = "78d0e065-7c12-4f2a-8dcc-80ffdbad949a"
        const val SLIVER = "75d63c96-90f2-4155-b642-7ef7911789ec"
        const val CRY = "279d8bab-ef2c-47e4-a981-b6baa3f2e800"
        const val LATER = "0d6cf4a5-fed3-4121-89b5-e54593454fb4"
    }
}
