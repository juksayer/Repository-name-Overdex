package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedFastMoveEnergyDerived
import com.example.overdex.battle.archive.ArchivedFastMoveSoundMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordedPendingIncinerateTest {
    @Test fun `a second Incinerate remains visible across the opposing prompt and lands once`() {
        val model = MatchReplayModel(archive)
        val withoutSound = MatchReplayModel(archiveWithoutSound())
        val cue = time(INCOMING_ID)
        val receipt = time(DAMAGE_ID)
        val previousReceipt = time(PREVIOUS_USE_ID)
        val at = listOf(cue - 1, cue, cue + 50_000_000, receipt, receipt + 500_000_000)
        val forward = at.map(model::sceneAt)
        assertFalse(forward.first().chargedMoveActions.any { it.side == "OPPONENT" })
        assertTrue(forward.slice(1..3).all { scene ->
            scene.chargedMoveActions.single { it.side == "OPPONENT" }.phase == ReplayChargePhase.CHARGING
        })
        val flight = forward.take(4).map { scene -> scene.fastMoveActions.single { it.side == "PLAYER" } }
        assertEquals(1, flight.map { it.startedAtNanos }.distinct().size)
        assertTrue(flight.first().startedAtNanos in previousReceipt until cue)
        for (action in flight) {
            assertEquals("Incinerate", action.moveName)
            assertEquals(receipt, action.impactAtNanos)
            assertEquals(setOf(receipt), action.damageObservationTimesNanos)
            assertTrue(action.sourceArticleIds.containsAll(listOf(USE_ID, DAMAGE_ID, SOUND_ID)))
            assertNull(action.finishingAssociation)
        }
        assertTrue(flight.first().progress < 1f)
        assertEquals(1f, flight.last().progress, 0f)
        val landingArt = forward[3].fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(flight.last().sourceArticleIds, landingArt.sourceArticleIds)
        assertEquals(receipt, landingArt.impactAtNanos)
        assertEquals(1f, landingArt.progress, 0f)
        assertTrue(forward.last().fastMoveActions.none { it.side == "PLAYER" })

        val before = model.sceneAt(receipt - 1)
        val impact = forward[3]
        assertEquals(.18518518f, requireNotNull(impact.opponentHp?.filledFraction), .00001f)
        assertTrue(requireNotNull(before.opponentHp?.filledFraction) > .20f)
        assertEquals(impact.opponentHp, model.sceneAt(receipt + 1).opponentHp)
        assertEquals(20, impact.playerGeneratedEnergy - before.playerGeneratedEnergy)
        assertEquals(before.playerSpentEnergy, impact.playerSpentEnergy)
        val recipient = requireNotNull(impact.opponent)
        assertFalse(recipient.isFainted)
        assertNull(recipient.faintedAtNanos)
        assertEquals("Cramorant", recipient.speciesName)
        val archivedEnergy = article(ENERGY_ID).payload as ArchivedFastMoveEnergyDerived
        assertEquals(20, archivedEnergy.totalEnergyGenerated)
        assertEquals(listOf(USE_ID, CONFIGURED_INCINERATE_ID), article(ENERGY_ID).predecessorIds)
        assertEquals(receipt, time(ENERGY_ID))
        assertEquals(article(DAMAGE_ID), model.timedArticles.single { it.articleId == DAMAGE_ID })
        assertEquals(article(ENERGY_ID), model.timedArticles.single { it.articleId == ENERGY_ID })

        for ((cursor, expected) in at.zip(forward).asReversed()) {
            val original = withoutSound.sceneAt(cursor)
            assertEquals(expected, model.sceneAt(cursor))
            assertEquals(original.opponentHp?.copy(damageTrailFraction = null),
                expected.opponentHp?.copy(damageTrailFraction = null))
            assertEquals(original.playerGeneratedEnergy, expected.playerGeneratedEnergy)
            assertEquals(original.playerSpentEnergy, expected.playerSpentEnergy)
        }
        assertEquals(withoutSound.finishingAttributions, model.finishingAttributions)
    }

    @Test fun `a receipt during preparation without its independently scoped sound does not restore a move`() {
        assertNoPendingIncinerate(archiveWithoutSound())
    }

    @Test fun `a sound segment crossing the saved cue cannot prove an in-flight move`() {
        // Its segment still begins before the cue, but ends 50 ms into preparation.
        assertNoPendingIncinerate(archiveWithSoundShift(350_000_000))
    }

    @Test fun `a receipt outside the scoped audio alignment does not restore a move`() {
        // The original segment ends 443.784 ms before receipt. This crosses the 450 ms bound.
        assertNoPendingIncinerate(archiveWithSoundShift(-7_000_000))
    }

    @Test fun `an archived use without its cited single-hit tick does not restore a move`() {
        val missingTick = archive.copy(articles = archive.articles.filterNot { it.articleId == DAMAGE_ID })
        assertNoPendingIncinerate(missingTick)
    }

    @Test fun `native living HP returns at the first corroborated profile after Dive`() {
        val model = MatchReplayModel(archive)
        val restoredAt = time(RESTORED_HP_ID)
        val attackerFaintAt = time(ATTACKER_FAINT_ID)
        val before = model.sceneAt(restoredAt - 1)
        val restored = model.sceneAt(restoredAt)
        val after = model.sceneAt(time(RESTORED_REPEAT_ID))
        assertTrue(requireNotNull(before.opponentHp?.filledFraction) < .20f)
        assertEquals(.26455027f, requireNotNull(restored.opponentHp?.filledFraction), .00001f)
        assertEquals(restored.opponentHp, after.opponentHp)
        assertNull(restored.opponentHp?.damageTrailFraction)
        assertFalse(requireNotNull(restored.opponent).isFainted)
        assertEquals("Cramorant", restored.opponent.speciesName)
        assertEquals(before.opponentResources, restored.opponentResources)
        assertEquals(before.playerGeneratedEnergy, restored.playerGeneratedEnergy)

        val faintScene = model.sceneAt(attackerFaintAt)
        assertEquals(3, restored.playerResources.pokeBalls)
        assertEquals(2, faintScene.playerResources.pokeBalls)
        assertEquals(attackerFaintAt, faintScene.player?.faintedAtNanos)
        assertEquals(restored.opponentHp, faintScene.opponentHp)
        val pending = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAST_MOVE && USE_ID in it.sourceArticleIds }
        assertEquals(time(DAMAGE_ID), pending.sourceAtNanos)
        assertEquals(restored, model.sceneAt(restoredAt))
        assertEquals(before, model.sceneAt(restoredAt - 1))
        val laterDamage = model.sceneAt(time(NEXT_DAMAGE_ID))
        assertTrue(requireNotNull(laterDamage.opponentHp?.filledFraction) < .20f)
    }

    @Test fun `one restored profile is insufficient when its independent whole bar corroboration is missing`() {
        val first = time(RESTORED_HP_ID)
        val last = time(RESTORED_REPEAT_ID)
        val source = archive.copy(articles = archive.articles.filterNot { row ->
            (row.payload as? ArchivedCompleteHpBarObserved)?.side == "OPPONENT" &&
                row.monotonicTimeNanos?.let { it in (first + 1)..last } == true
        })
        val model = MatchReplayModel(source)
        assertTrue(requireNotNull(model.sceneAt(last).opponentHp?.filledFraction) < .20f)
        assertEquals(2, model.sceneAt(last).playerResources.pokeBalls)
    }

    @Test fun `ordinary same species refill stays rejected without the independent attacker faint`() {
        val source = archive.copy(articles = archive.articles.filterNot { it.articleId == ATTACKER_FAINT_ID })
        val model = MatchReplayModel(source)
        assertTrue(requireNotNull(model.sceneAt(time(RESTORED_REPEAT_ID)).opponentHp?.filledFraction) < .20f)
    }

    @Test fun `archive-only hold ends at the last verified orange profile`() {
        val model = MatchReplayModel(archive)
        val receipt = time(DAMAGE_ID)
        val last = time(ORANGE_REPEAT_ID)
        assertNull(model.sceneAt(receipt - 1).opponentHp?.damageTrailFraction)
        val trail = requireNotNull(model.sceneAt(receipt).opponentHp?.damageTrailFraction)
        assertEquals(trail, requireNotNull(model.sceneAt(last - 1).opponentHp?.damageTrailFraction), 0f)
        assertEquals(trail, requireNotNull(model.sceneAt(last).opponentHp?.damageTrailFraction), 0f)
        assertNull(model.sceneAt(last + 1).opponentHp?.damageTrailFraction)
        assertNull(model.sceneAt(time(RESTORED_HP_ID)).opponentHp?.damageTrailFraction)
        assertEquals(trail, requireNotNull(model.sceneAt(last).opponentHp?.damageTrailFraction), 0f)
    }

    @Test fun `orange counted against masked background cannot extend an archive-only trail`() {
        val changed = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != ORANGE_REPEAT_ID) row
            else row.copy(payload = (row.payload as ArchivedCompleteHpBarObserved).copy(backgroundMaskedColumns = 16))
        })
        val model = MatchReplayModel(changed)
        val receipt = time(DAMAGE_ID)
        assertTrue(model.sceneAt(receipt).opponentHp?.damageTrailFraction != null)
        assertNull(model.sceneAt(receipt + 500_000_000L).opponentHp?.damageTrailFraction)
    }

    @Test fun `reviewed orange remains through the last readable Dive frame without moving the receipt or HP return`() {
        val review = trailReview()
        val model = MatchReplayModel(archive, videoReview = review)
        val baseline = MatchReplayModel(archive)
        val receipt = time(DAMAGE_ID)
        val last = review.at(review.pendingHpTrails.single().lastOrangeVideoNanos, time(START_ID))
        val restored = time(RESTORED_HP_ID)
        assertNull(model.sceneAt(receipt - 1).opponentHp?.damageTrailFraction)
        val impact = model.sceneAt(receipt)
        val trail = requireNotNull(impact.opponentHp?.damageTrailFraction)
        assertEquals(baseline.sceneAt(receipt).opponentHp, impact.opponentHp)
        for (cursor in listOf(last - 3_000_000_000L, last - 1, last)) {
            val current = model.sceneAt(cursor)
            val ordinary = baseline.sceneAt(cursor)
            assertEquals(trail, requireNotNull(current.opponentHp?.damageTrailFraction), 0f)
            assertNull(ordinary.opponentHp?.damageTrailFraction)
            assertEquals(ordinary.opponentHp, current.opponentHp?.copy(damageTrailFraction = null))
            assertEquals(ordinary.playerGeneratedEnergy, current.playerGeneratedEnergy)
        }
        assertNull(model.sceneAt(last + 1).opponentHp?.damageTrailFraction)
        assertEquals(baseline.sceneAt(restored).opponentHp, model.sceneAt(restored).opponentHp)
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.finishingAttributions, model.finishingAttributions)
        assertEquals(baseline.timedArticles, model.timedArticles)
        assertEquals(trail, requireNotNull(model.sceneAt(last).opponentHp?.damageTrailFraction), 0f)
    }

    @Test fun `wrong recipient in the review preserves only the archive trail interval`() {
        val review = trailReview()
        val unrelated = review.copy(pendingHpTrails = listOf(
            review.pendingHpTrails.single().copy(recipientSpecies = "Jumpluff"),
        ))
        val model = MatchReplayModel(archive, videoReview = unrelated)
        val archiveEnd = time(ORANGE_REPEAT_ID)
        assertTrue(model.sceneAt(archiveEnd).opponentHp?.damageTrailFraction != null)
        assertNull(model.sceneAt(archiveEnd + 1).opponentHp?.damageTrailFraction)
    }

    @Test fun `a confirmed shorter clean bar ends a pending trail even when the review would extend it`() {
        val changed = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != ORANGE_REPEAT_ID) row
            else row.copy(payload = (row.payload as ArchivedCompleteHpBarObserved).copy(damageColumns = 0))
        })
        val review = trailReview()
        val model = MatchReplayModel(changed, videoReview = review)
        val lastReviewed = review.at(review.pendingHpTrails.single().lastOrangeVideoNanos, time(START_ID))
        for (at in listOf(time(ORANGE_REPEAT_ID), lastReviewed)) {
            val hp = requireNotNull(model.sceneAt(at).opponentHp)
            val fill = requireNotNull(hp.filledFraction)
            assertNull(hp.damageTrailFraction)
            assertTrue(fill > 0f && fill < .20f)
        }
        val restore = time(RESTORED_HP_ID)
        assertEquals(MatchReplayModel(changed).sceneAt(restore).opponentHp, model.sceneAt(restore).opponentHp)
    }

    @Test fun `reviewed second motion binds to the original use and settles after receipt`() {
        val json = requireNotNull(javaClass.getResource("/replay/dec05-pending-incinerate-motion.json"))
        val review = requireNotNull(Json.decodeFromString<ReplayVideoReview>(json.readText()).checked(archive))
        val motion = review.fastMoveMotion.single()
        val start = time(START_ID)
        val model = MatchReplayModel(archive, videoReview = review)
        val onset = review.at(motion.onsetVideoNanos, start)
        val fire = review.at(motion.effectVideoNanos, start)
        val settled = review.at(motion.settledVideoNanos, start)
        val receipt = time(DAMAGE_ID)
        assertEquals(USE_ID, motion.useArticleId)
        assertTrue(onset < fire && fire < time(INCOMING_ID) && receipt < settled)
        assertTrue(model.sceneAt(fire - 1).fastMoveArtworkActions.none { it.side == "PLAYER" })
        val debut = model.sceneAt(fire).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(0f, debut.progress, 0f)
        val hit = model.sceneAt(receipt).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(1f, hit.progress, 0f)
        assertEquals(receipt, hit.impactAtNanos)
        val stillSettling = model.sceneAt(receipt + 150_000_000L)
        assertTrue(stillSettling.fastMoveArtworkActions.none { it.side == "PLAYER" })
        assertTrue(requireNotNull(stillSettling.reviewedFastMoveBodyProgress["PLAYER"]) > 0f)
        assertNull(model.sceneAt(settled).reviewedFastMoveBodyProgress["PLAYER"])
        assertEquals(debut, model.sceneAt(fire).fastMoveArtworkActions.single { it.side == "PLAYER" })
    }

    private fun trailReview(): ReplayVideoReview {
        val json = requireNotNull(javaClass.getResource("/replay/dec05-pending-incinerate-trail.json"))
        return Json.decodeFromString<ReplayVideoReview>(json.readText())
    }

    private fun assertNoPendingIncinerate(source: MatchArchive) {
        val model = MatchReplayModel(source)
        for (at in listOf(time(INCOMING_ID) - 1, time(INCOMING_ID), time(DAMAGE_ID), time(DAMAGE_ID) + 50_000_000)) {
            val scene = model.sceneAt(at)
            assertTrue(scene.fastMoveActions.none { it.side == "PLAYER" })
            assertTrue(scene.fastMoveArtworkActions.none { it.side == "PLAYER" })
        }
    }

    private fun archiveWithoutSound() =
        archive.copy(articles = archive.articles.filterNot { it.articleId in setOf(SOUND_ID, PCM_ID) })

    private fun archiveWithSoundShift(delta: Long) = archive.copy(articles = archive.articles.map { row ->
        when (row.articleId) {
            SOUND_ID -> {
                val sound = row.payload as ArchivedFastMoveSoundMeasured
                row.copy(monotonicTimeNanos = requireNotNull(row.monotonicTimeNanos) + delta,
                    payload = sound.copy(soundOnsetMonotonicNanos = sound.soundOnsetMonotonicNanos?.plus(delta)))
            }
            PCM_ID -> row.copy(monotonicTimeNanos = requireNotNull(row.monotonicTimeNanos) + delta)
            else -> row
        }
    })

    private fun article(id: String): ArchivedRealityArticle = archive.articles.single { it.articleId == id }

    private fun time(id: String): Long = requireNotNull(article(id).monotonicTimeNanos)

    private companion object {
        // This gzip contains the byte-identical timeline.json from the Dec 5 archive.
        val archive: MatchArchive by lazy {
            val stream = requireNotNull(RecordedPendingIncinerateTest::class.java
                .getResourceAsStream("/replay/dec05-pending-incinerate-timeline.json.gz"))
            GZIPInputStream(stream).bufferedReader().use { MatchArchiveSerializer.deserialize(it.readText()) }
        }

        const val START_ID = "00afcc9e-bb71-4cc5-8a9c-58d538b115f2"
        const val INCOMING_ID = "91613415-42a3-48ab-93dc-67954467c9dd"
        const val PREVIOUS_USE_ID = "7a45d3d6-dea0-499f-9ec3-d6f894bfbac1"
        const val USE_ID = "23880d9b-a1bc-4d67-8cda-95cb9487c3d2"
        const val DAMAGE_ID = "aafcf5e5-5331-46e7-9ff6-4f68c27b1d39"
        const val SOUND_ID = "a9ce6fd4-b511-4da4-8148-8437af12d791"
        const val PCM_ID = "c19d0e1f-e2fe-4117-bbf3-753eca8edd3b"
        const val ENERGY_ID = "4e0539f4-caa8-46d9-b866-531374cddb8c"
        const val RESTORED_HP_ID = "d0e34eaa-6187-4af1-a9c3-c71562dd2a65"
        const val RESTORED_REPEAT_ID = "a5c27bf6-76f2-4cfc-b01f-0e7a1ff22cce"
        const val ATTACKER_FAINT_ID = "7e5bbfdd-34d5-4a77-95ba-5890f10035e2"
        const val ORANGE_REPEAT_ID = "9d9b604e-0dfe-4851-8ebe-4498eb2bdcca"
        const val NEXT_DAMAGE_ID = "02a6212b-3fcb-4b4a-9905-3bc4dfcb4d9b"
        const val CONFIGURED_INCINERATE_ID = "b318ad89-da44-40dc-8461-2ecb1b60dd17"
    }
}
