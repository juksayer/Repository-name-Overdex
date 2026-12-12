package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.observation.OcrBox
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordedCameraHpOwnershipTest {
    @Test fun `the archived two-sided return prevents centered Turtonator HP from pinning Cramorant low`() {
        val model = MatchReplayModel(archive)
        val at = time(CAMERA_ID)
        val returned = time(OPPONENT_RETURN_ID)
        val firstHit = time(FIRST_DAMAGE_ID)
        val secondHit = time(SECOND_DAMAGE_ID)
        assertEquals(opponentFill(model, at - 1), opponentFill(model, at), 0f)
        assertEquals(.34920636f, opponentFill(model, returned), .00001f)
        assertNull(model.sceneAt(returned).opponentHp?.damageTrailFraction)
        assertEquals(.26455027f, opponentFill(model, firstHit), .00001f)
        assertEquals(.2606383f, opponentFill(model, secondHit - 1), .00001f)
        assertEquals(.18518518f, opponentFill(model, secondHit), .00001f)
        val receipt = model.sceneAt(secondHit)
        assertEquals(.2606383f, requireNotNull(receipt.opponentHp?.damageTrailFraction), .00001f)
        assertEquals(80, receipt.playerGeneratedEnergy)
        assertFalse(requireNotNull(receipt.opponent).isFainted)
        assertEquals(.26455027f, opponentFill(model, time(RESTORED_ID)), .00001f)

        val preserved = archive.articles.single { it.articleId == CAMERA_ID }
        assertEquals(preserved, model.timedArticles.single { it.articleId == CAMERA_ID })
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAST_MOVE && SECOND_DAMAGE_ID in it.sourceArticleIds }
        assertEquals(secondHit, marker.sourceAtNanos)
        val later = model.sceneAt(time(ATTACKER_FAINT_ID))
        assertEquals(time(ATTACKER_FAINT_ID), later.player?.faintedAtNanos)
        assertEquals(2, later.playerResources.pokeBalls)
        assertEquals(3, later.opponentResources.pokeBalls)
        assertEquals(receipt, model.sceneAt(secondHit))
    }

    @Test fun `one co-timed return or only opposing-side agreement is insufficient`() {
        val source = archive.copy(articles = archive.articles.filterNot { it.articleId == PLAYER_REPEAT_ID })
        val model = MatchReplayModel(source)
        assertEquals(.2263158f, opponentFill(model, time(OPPONENT_RETURN_ID)), .00001f)
    }

    @Test fun `wrong other-side value cannot establish the centered bar as disputed`() {
        val source = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != PLAYER_RETURN_ID && row.articleId != PLAYER_REPEAT_ID) row
            else row.copy(payload = (row.payload as ArchivedActiveHpBarMeasured).copy(filledFraction = .4f))
        })
        assertNoExclusion(source)
    }

    @Test fun `camera reading with explicit recipient damage remains eligible`() {
        val tick = archive.articles.single { it.articleId == FIRST_DAMAGE_ID }
        val cameraAt = time(CAMERA_ID)
        val witness = tick.copy(articleId = "same-frame-opponent-receipt", monotonicTimeNanos = cameraAt,
            payload = ArchivedActiveHpBarDamageTickMeasured("OPPONENT", .66f, .2263158f, .4336842f))
        assertNoExclusion(archive.copy(articles = archive.articles + witness))
    }

    @Test fun `a changed active appearance cannot reinterpret the earlier camera bar`() {
        val evidence = ReplayHpEvidence(archive.articles)
        val confirmed = ReplayCameraHpOwnership.contradictedOpponentReads(archive.articles, evidence) { _, _ -> true }
        val acrossSwitch = ReplayCameraHpOwnership.contradictedOpponentReads(archive.articles, evidence) { _, _ -> false }
        assertTrue(CAMERA_ID in confirmed)
        assertFalse(CAMERA_ID in acrossSwitch)
    }

    @Test fun `a one-column camera sliver remains eligible even with a low matching player bar`() {
        val source = archive.copy(articles = archive.articles.map { row ->
            when (row.articleId) {
                CAMERA_ID -> row.copy(payload =
                    (row.payload as ArchivedActiveHpBarMeasured).copy(filledFraction = 1f / 190f))
                CAMERA_PROFILE_ID -> row.copy(payload =
                    (row.payload as ArchivedCompleteHpBarObserved).copy(liveColumns = 1, damageColumns = 0))
                PLAYER_RETURN_ID, PLAYER_REPEAT_ID -> row.copy(payload =
                    (row.payload as ArchivedActiveHpBarMeasured).copy(filledFraction = 1f / 187f))
                else -> row
            }
        })
        assertNoExclusion(source)
    }

    @Test fun `same-frame Blocked and charged HP place Cramorant without changing the timeline`() {
        val model = MatchReplayModel(archive)
        val at = time(BLOCKED_HP_ID)
        assertEquals(9_394_910_267_021L, at)
        assertEquals(at, time(BLOCKED_PROFILE_ID))
        assertEquals(at, time(BLOCKED_CROP_ID))
        assertEquals(2, archive.articles.count { it.articleId in blockedTextRows && it.monotonicTimeNanos == at })
        val before = MatchArchiveSerializer.serialize(archive)

        val scene = model.sceneAt(at)
        val placement = requireNotNull(scene.reviewedOpponentHpPlacement)
        assertEquals("Cramorant", scene.opponent?.speciesName)
        assertFalse(requireNotNull(scene.opponent).isFainted)
        assertEquals(.81914896f, requireNotNull(scene.opponentHp?.filledFraction), .000001f)
        assertEquals(true, scene.reviewedOpponentHpInFrame)
        assertEquals(.5f, placement.centerX, .000001f)
        assertEquals(780.5f / 1493f, placement.centerY, .000001f)
        assertEquals(192f / 672f, placement.width, .000001f)
        assertEquals(17f / 1493f, placement.height, .000001f)
        assertNull(scene.reviewedPlayerHpPlacement)
        assertNull(model.sceneAt(time(FALSE_CENTERED_OPPONENT_ID)).reviewedOpponentHpPlacement)
        assertNull(model.sceneAt(at + 66_000_000L).reviewedOpponentHpPlacement)
        assertEquals(scene, model.sceneAt(at))

        val withoutLocalText = MatchReplayModel(archive.mapRows { row ->
            row.moveBlockedText { it.copy(top = 151f, bottom = 169f) }
        })
        val original = withoutLocalText.sceneAt(at)
        assertNull(original.reviewedOpponentHpPlacement)
        assertEquals(original.opponentHp, scene.opponentHp)
        assertEquals(original.playerHp, scene.playerHp)
        assertEquals(original.protectShield, scene.protectShield)
        assertEquals(original.chargedMoveActions, scene.chargedMoveActions)
        assertEquals(original.fastMoveActions, scene.fastMoveActions)
        assertEquals(original.opponentResources, scene.opponentResources)
        assertEquals(original.playerResources, scene.playerResources)
        assertEquals(withoutLocalText.eventMarkers, model.eventMarkers)
        assertEquals(withoutLocalText.finishingAttributions, model.finishingAttributions)
        assertEquals(withoutLocalText.attackSoundEvents, model.attackSoundEvents)
        assertEquals(before, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun `an unrelated phase or nonlocal proof cannot move the archived HP bar`() {
        val at = time(BLOCKED_HP_ID)
        val incoming = archive.articles.single { it.articleId == BLOCKED_HP_ID }.copy(
            articleId = "intervening-incoming-charge", sourceId = "ATTACK_INCOMING_WITNESS",
            payload = ArchivedAttackIncoming, monotonicTimeNanos = at - 70_000_000L, evidenceReferences = emptyList())
        val controls = listOf(
            "missing charge crop" to archive.copy(articles = archive.articles.filterNot { it.articleId == SHARED_CHARGE_CROP_ID }),
            "missing exact Blocked crop" to archive.copy(articles = archive.articles.filterNot { it.articleId == BLOCKED_CROP_ID }),
            "unrelated charge reference" to archive.mapRows {
                if (it.articleId == BLOCKED_HP_ID) it.copy(evidenceReferences = emptyList()) else it
            },
            "laterally displaced Blocked" to archive.mapRows { row ->
                row.moveBlockedText { it.copy(left = 6f, right = 124f) }
            },
            "mismatched whole-bar width" to archive.mapRows { row ->
                if (row.articleId == BLOCKED_PROFILE_ID) row.copy(payload =
                    (row.payload as ArchivedCompleteHpBarObserved).copy(barRight = 406)) else row
            },
            "different appearance" to archive.mapRows { row ->
                if (row.articleId == BLOCKED_PROFILE_ID) row.copy(payload =
                    (row.payload as ArchivedCompleteHpBarObserved).copy(appearanceStartedAtNanos = at + 1)) else row
            },
            "incoming phase interrupts outgoing charge" to archive.copy(articles = archive.articles + incoming),
        )
        for ((reason, invalid) in controls) {
            assertNull(reason, MatchReplayModel(invalid).sceneAt(at).reviewedOpponentHpPlacement)
        }
    }

    @Test fun `two archived shield panels support Cramorant placement before the same charge Blocked reading`() {
        val early = time(SHIELDED_PROFILE_ID)
        val late = time(BLOCKED_HP_ID)
        val middle = early + (late - early) / 2
        assertEquals(9_394_176_675_405L, early)
        assertTrue(time(FIRST_SHIELD_PNG_ID) < early && early < time(SECOND_SHIELD_PNG_ID))
        assertTrue(time(SECOND_SHIELD_PNG_ID) < late)
        val archiveOnly = MatchReplayModel(archive)
        assertNull(archiveOnly.sceneAt(early).reviewedOpponentHpPlacement)
        assertNull(archiveOnly.sceneAt(middle).reviewedOpponentHpPlacement)

        val model = MatchReplayModel(archive, shieldImpactReadings = shieldPanels)
        val duringShield = model.sceneAt(early)
        val midway = model.sceneAt(middle)
        val atBlock = model.sceneAt(late)
        assertEquals("Cramorant", duringShield.opponent?.speciesName)
        assertPlacement(duringShield, 779f, 18f)
        assertPlacement(midway, 779.75f, 17.5f)
        assertPlacement(atBlock, 780.5f, 17f)
        assertNull(model.sceneAt(early - 1).reviewedOpponentHpPlacement)
        assertNull(model.sceneAt(time(FALSE_CENTERED_OPPONENT_ID)).reviewedOpponentHpPlacement)
        for ((at, visual) in listOf(early to duringShield, middle to midway)) {
            val paint = requireNotNull(visual.reviewedOpponentChargeHp)
            assertEquals(.81914896f, requireNotNull(paint.filledFraction), .000001f)
            assertNull(paint.damageTrailFraction)
            assertFalse(paint.currentHpConfirmed)
            assertEquals(archiveOnly.sceneAt(at).opponentHp, visual.opponentHp)
            assertTrue(requireNotNull(visual.opponentHp).assumedInitialFull)
        }
        assertEquals(archiveOnly.sceneAt(late).opponentHp, atBlock.opponentHp)
        assertEquals(.81914896f, requireNotNull(atBlock.opponentHp?.filledFraction), .000001f)
        assertEquals(duringShield, model.sceneAt(early))
    }

    @Test fun `weak panel proof or conflicting evidence keeps the exact late placement only`() {
        val early = time(SHIELDED_PROFILE_ID)
        val late = time(BLOCKED_HP_ID)
        val middle = early + (late - early) / 2
        val hp = archive.articles.single { it.articleId == BLOCKED_HP_ID }
        val tick = archive.articles.single { it.articleId == FIRST_DAMAGE_ID }
        val counterRead = hp.copy(articleId = "different-center-fill", monotonicTimeNanos = middle,
            payload = (hp.payload as ArchivedActiveHpBarMeasured).copy(filledFraction = .58f))
        val counterTick = tick.copy(articleId = "intervening-recipient-damage", monotonicTimeNanos = middle,
            payload = ArchivedActiveHpBarDamageTickMeasured("OPPONENT", .81914896f, .68f, .13914896f))
        val wideEarlyProfile = archive.mapRows { row ->
            if (row.articleId == SHIELDED_PROFILE_ID) row.copy(payload =
                (row.payload as ArchivedCompleteHpBarObserved).copy(barLeft = 216, barRight = 456)) else row
        }
        val cases = listOf(
            Triple("one panel", archive, listOf(shieldPanels.first())),
            Triple("second panel rejected by detector", archive, listOf(shieldPanels.first(), shieldPanels.last().copy(visiblePanel = false))),
            Triple("early outline too wide", wideEarlyProfile, shieldPanels),
            Triple("different centered HP in between", archive.copy(articles = archive.articles + counterRead), shieldPanels),
            Triple("damage tick in between", archive.copy(articles = archive.articles + counterTick), shieldPanels),
        )
        for ((reason, source, panels) in cases) {
            val model = MatchReplayModel(source, shieldImpactReadings = panels)
            assertNull(reason, model.sceneAt(early).reviewedOpponentHpPlacement)
            assertNull(reason, model.sceneAt(middle).reviewedOpponentChargeHp)
            assertPlacement(model.sceneAt(late), 780.5f, 17f)
        }
    }

    private fun assertPlacement(scene: ReplayScene, centerY: Float, height: Float) {
        val placement = requireNotNull(scene.reviewedOpponentHpPlacement)
        assertEquals(true, scene.reviewedOpponentHpInFrame)
        assertEquals(.5f, placement.centerX, .000001f)
        assertEquals(centerY / 1493f, placement.centerY, .000001f)
        assertEquals(192f / 672f, placement.width, .000001f)
        assertEquals(height / 1493f, placement.height, .000001f)
    }

    private fun MatchArchive.mapRows(transform: (ArchivedRealityArticle) -> ArchivedRealityArticle) =
        copy(articles = articles.map(transform))

    private fun ArchivedRealityArticle.moveBlockedText(move: (OcrBox) -> OcrBox): ArchivedRealityArticle {
        if (articleId !in blockedTextRows) return this
        val raw = payload as ArchivedRawText
        val ocr = requireNotNull(raw.ocr)
        return copy(payload = raw.copy(ocr = ocr.copy(words = ocr.words.map { word ->
            word.copy(bounds = move(requireNotNull(word.bounds)))
        })))
    }

    private fun assertNoExclusion(source: MatchArchive) {
        val disputed = ReplayCameraHpOwnership.contradictedOpponentReads(source.articles,
            ReplayHpEvidence(source.articles)) { _, _ -> true }
        assertFalse(CAMERA_ID in disputed)
    }

    private fun opponentFill(model: MatchReplayModel, at: Long): Float =
        requireNotNull(model.sceneAt(at).opponentHp?.filledFraction)

    private fun time(id: String): Long = requireNotNull(archive.articles.single { it.articleId == id }.monotonicTimeNanos)

    private companion object {
        val archive: MatchArchive by lazy {
            val stream = requireNotNull(RecordedCameraHpOwnershipTest::class.java
                .getResourceAsStream("/replay/dec05-pending-incinerate-timeline.json.gz"))
            GZIPInputStream(stream).bufferedReader().use { MatchArchiveSerializer.deserialize(it.readText()) }
        }
        const val CAMERA_ID = "4c720da6-b2c3-4480-b412-dd885c18c661"
        const val CAMERA_PROFILE_ID = "3ca606c9-f83b-4b7e-93c9-5542eca162d3"
        const val PLAYER_RETURN_ID = "de4847f1-9e66-491b-b78a-9f2edeaebab5"
        const val PLAYER_REPEAT_ID = "e61723c2-4fc1-4302-aa61-82b07cb52d15"
        const val OPPONENT_RETURN_ID = "950789cf-d248-4903-92e5-586ff4c34d4c"
        const val FIRST_DAMAGE_ID = "e8883ba7-b219-48d8-b452-f0ef607f2138"
        const val SECOND_DAMAGE_ID = "aafcf5e5-5331-46e7-9ff6-4f68c27b1d39"
        const val RESTORED_ID = "d0e34eaa-6187-4af1-a9c3-c71562dd2a65"
        const val ATTACKER_FAINT_ID = "7e5bbfdd-34d5-4a77-95ba-5890f10035e2"
        const val FALSE_CENTERED_OPPONENT_ID = "4f174a0d-843d-48cc-a5f0-741f3ae047cd"
        const val SHARED_CHARGE_CROP_ID = "0dbc6631-1ee0-3afe-aec4-c8cd1bc5ce68"
        const val BLOCKED_CROP_ID = "9ee588b6-d13b-3f5e-884b-130aad891444"
        const val BLOCKED_HP_ID = "a059d389-9bb3-4135-8b86-beea67d588ee"
        const val BLOCKED_PROFILE_ID = "885b4de3-a864-47ca-b893-fb32a81f0d73"
        const val SHIELDED_PROFILE_ID = "b009db93-21cb-42ce-880b-edcfcf93ab0e"
        const val FIRST_SHIELD_PNG_ID = "a9dcb7fc-91de-432f-ad4e-ed37f02f925d"
        const val SECOND_SHIELD_PNG_ID = "8b333d67-6e1d-48de-83c6-6b60f3ba20d9"
        val blockedTextRows = setOf("b94002b7-f962-4bb2-a397-81c9e334b496", "12f46583-2664-4a43-b690-e9965189cd73")
        val shieldPanels = listOf(ReplayShieldImpactReading(FIRST_SHIELD_PNG_ID, true),
            ReplayShieldImpactReading(SECOND_SHIELD_PNG_ID, true))
    }
}
