package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.Move
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** Frozen 09:47 Moondrop archive, prepared evidence, move references and trainer entry. */
class RecordedFastMoveDamagePlaybackTest {
    private val root: File get() {
        val path = System.getenv("OVERDEX_NOV21_HP_FIXTURE")
        assumeTrue("Set OVERDEX_NOV21_HP_FIXTURE to the saved 09:47 review folder", path != null)
        return File(requireNotNull(path))
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val model by lazy {
        val file = root.listFiles().orEmpty().single { it.name.endsWith(".odxmatch.zip") }
        val archive = ZipFile(file).use { zip ->
            val timeline = zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText()
            MatchArchiveSerializer.deserialize(timeline)
        }
        val review = json.decodeFromString<ReplayReviewEvidence>(File(root, "review.json").readText().substringAfter('\n'))
        val moves = json.decodeFromString<Map<String, List<Move>>>(File(root, "moves.json").readText())
        MatchReplayModel(archive,
            archivedCropIdentities = review.identities,
            fastMovesBySpeciesName = moves.mapValues { (_, choices) -> choices.filter { it.isFast } },
            chargedMovesBySpeciesName = moves.mapValues { (_, choices) -> choices.filterNot { it.isFast } },
            audioRecovery = review.audio,
            impactEvidence = review.impact,
            lastOpponentFastEvidence = review.fastFinish,
            retainedSliverEvidence = review.retainedSliverEvidence,
            recoveredEndingAnnouncements = review.endingReview.announcements,
            endingDarkCropIds = review.endingReview.darkCropIds,
        )
    }

    @Test fun everySupportedLandingShowsItsRecipientTakingDamage() {
        val markers = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAST_MOVE }
        val (supported, inferred) = markers.partition { it.inferenceExplanation == null }
        val usedDamage = mutableSetOf<Pair<String?, Long>>()
        assertEquals(45, supported.size)
        assertTrue(inferred.isNotEmpty())
        fun recipientHp(marker: ReplayEventMarker, time: Long): Float? {
            val scene = model.sceneAt(time)
            return if (marker.side == "PLAYER") scene.opponentHp?.filledFraction else scene.playerHp?.filledFraction
        }
        for (marker in supported.reversed()) {
            val time = marker.atNanos
            val before = requireNotNull(recipientHp(marker, time - 1))
            val after = requireNotNull(recipientHp(marker, time))
            assertTrue("${marker.label} at $time: $before to $after", after < before)
            val action = model.sceneAt(time).fastMoveActions.single { it.side == marker.side && it.impactAtNanos == time }
            assertTrue("Duplicate damage observation", usedDamage.add(marker.side to action.damageObservationTimesNanos.single()))
        }
        for (marker in inferred) {
            assertEquals(recipientHp(marker, marker.atNanos - 1), recipientHp(marker, marker.atNanos))
        }
        println("Fast Move landings with distinct HP drops: ${supported.size}. Rhythm-only landings: ${inferred.size}.")
    }

    @Test fun originalCorrectionWithEditedSpeciesMarksTheReturningPoliwrath() {
        val original = json.decodeFromString<ReplayTrainerCorrection>(File(root, "trainer-entry-before.json").readText())
        assertEquals("cradily", original.speciesName)
        val corrected = original.withSpecies("Poliwrath")
        val start = requireNotNull(model.matchStartNanos)
        val time = start + corrected.matchOffsetNanos
        val projection = ReplayTrainerProjection(corrected.matchId, start, listOf(corrected))
        val marker = projection.markers().single()
        assertTrue(marker.label.contains("Poliwrath"))
        assertEquals(time, marker.atNanos)
        val recipient = requireNotNull(projection.apply(model.sceneAt(time), time).opponent)
        assertEquals("Poliwrath", recipient.speciesName)
        assertEquals(time, recipient.faintedAtNanos)
        assertTrue(recipient.isFainted)
        assertEquals("TRAINER_ENTRY", recipient.knockoutBasis)
        assertNull(recipient.trainerFinishingMove)
    }
}
