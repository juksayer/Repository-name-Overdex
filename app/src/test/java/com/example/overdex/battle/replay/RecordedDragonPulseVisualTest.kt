package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedDragonPulseVisualTest {
    @Test fun `the estimated camera frames both sides gently without turning the player sprite`() {
        val from = 2_000_000_000L
        val release = 8_000_000_000L
        val contact = 9_200_000_000L
        val clear = 9_900_000_000L
        val outgoing = ReplayChargeCameraWindow.estimated("PLAYER", from, release, contact, clear)
        val incoming = ReplayChargeCameraWindow.estimated("OPPONENT", from, release, contact, clear)
        assertTrue(outgoing.playerFrontFrames.isEmpty())
        assertTrue(incoming.playerFrontFrames.isEmpty())
        assertEquals(1.378f, outgoing.poseAt(release).scale, .001f)
        assertEquals(1.336f, incoming.poseAt(release).scale, .001f)
        assertTrue(outgoing.poseAt(release).centerX < .5f)
        assertTrue(incoming.poseAt(release).centerX > .5f)
        assertEquals(1.308f, outgoing.poseAt(contact).scale, .001f)
        assertEquals(1.336f, incoming.poseAt(contact).scale, .001f)
        assertEquals(1f, outgoing.poseAt(clear).scale, 0f)
        assertEquals(1f, incoming.poseAt(clear).scale, 0f)
        assertEquals(1.378f, outgoing.poseAt(release).scale, .001f)
    }

    @Test fun `recorded preparation throw and shield timing keep the ordinary return between charges`() {
        val archive = recordedArchive()
        val review = recordedReview()
        val motion = review.chargedMoveMotion.single()
        val shieldReadings = listOf(ReplayShieldImpactReading(motion.shieldCropArticleId, true))
        val model = MatchReplayModel(archive, videoReview = review, shieldImpactReadings = shieldReadings)
        val baseline = MatchReplayModel(archive, shieldImpactReadings = shieldReadings)
        val start = requireNotNull(model.matchStartNanos)
        val fit = motion.interval { review.at(it, start) }
        assertEquals(motion, review.checked(archive)?.chargedMoveMotion?.single())

        fun scene(at: Long) = model.sceneAt(at)
        fun attack(at: Long) = scene(at).chargedMoveActions.single { it.moveName == "Dragon Pulse" }
        fun flight(at: Long) = ReplayChargePose.at(attack(at), player = true).projectileProgress

        assertTrue(scene(fit.preparationAtNanos - 1).chargedMoveActions.none { it.moveName == "Dragon Pulse" })
        assertEquals(ReplayChargePhase.CHARGING, attack(fit.preparationAtNanos).phase)
        assertTrue(baseline.sceneAt(fit.preparationAtNanos).chargedMoveActions.none { it.moveName == "Dragon Pulse" })
        assertEquals(ReplayChargePhase.STRIKING, attack(fit.releaseAtNanos).phase)
        assertTrue(scene(fit.releaseAtNanos).announcement.orEmpty().contains("used Dragon Pulse"))
        assertEquals(0f, flight(fit.projectileDepartureAtNanos - 1), 0f)
        assertTrue(flight(fit.projectileDepartureAtNanos + 10_000_000) in 0.001f..0.99f)
        assertEquals(1f, flight(fit.contactAtNanos), 0f)
        assertNull(scene(fit.shieldAtNanos - 1).protectShield)
        assertEquals("OPPONENT", scene(fit.shieldAtNanos).protectShield?.defendingSide)
        assertEquals(0L, requireNotNull(scene(fit.contactAtNanos).protectShield).nanosSinceImpact)
        assertEquals(fit.shieldFadeAtNanos - fit.contactAtNanos,
            requireNotNull(scene(fit.shieldFadeAtNanos).protectShield).fadeDelayNanos)
        assertTrue(scene(fit.contactAtNanos).announcement.orEmpty().contains("Cramorant blocked"))
        assertNull(scene(fit.shieldClearAtNanos).protectShield)
        assertTrue(scene(fit.controlsReturnAtNanos).chargedMoveActions.isEmpty())
        assertTrue(scene(fit.followingPreparationAtNanos - 1).chargedMoveActions.isEmpty())
        val followup = scene(fit.followingPreparationAtNanos).chargedMoveActions.single()
        assertEquals(ReplayChargePhase.CHARGING, followup.phase)
        assertEquals("OPPONENT", followup.side)
        assertEquals("Dive", followup.moveName)

        val cameraEntry = requireNotNull(motion.camera)
        val camera = requireNotNull(scene(fit.preparationAtNanos).chargeCamera)
        assertTrue(camera.sourceReviewed)
        assertEquals(review.at(cameraEntry.moveInVideoNanos, start), camera.startedAtNanos)
        assertEquals(review.at(cameraEntry.panVideoNanos, start), camera.panAtNanos)
        assertEquals(review.at(cameraEntry.wideVideoNanos, start), camera.clearAtNanos)
        assertNull(scene(camera.startedAtNanos - 1).chargeCamera)
        assertTrue(camera.poseAt(camera.attackerFramedAtNanos).centerX < .5f)
        assertTrue(camera.poseAt(fit.contactAtNanos).centerX > .5f)
        assertNull(scene(camera.clearAtNanos).chargeCamera)
        assertEquals(camera, scene(camera.panAtNanos + 100_000_000L).chargeCamera)
        val facing = requireNotNull(cameraEntry.playerFacing)
        val frontAt = review.at(facing.frontVideoNanos, start)
        val frontClearAt = review.at(facing.clearFrontVideoNanos, start)
        assertFalse(scene(frontAt - 1).playerFacesCamera)
        assertTrue(scene(frontAt).playerFacesCamera)
        assertTrue(scene(fit.releaseAtNanos).playerFacesCamera)
        assertTrue(scene(frontClearAt - 1).playerFacesCamera)
        assertFalse(scene(frontClearAt).playerFacesCamera)
        assertFalse(scene(fit.contactAtNanos).playerFacesCamera)
        assertFalse(scene(camera.clearAtNanos).playerFacesCamera)
        assertTrue(scene(frontAt).playerFacesCamera)
        assertTrue(model.combatantAlternateFacingsForSprites().any { it.speciesName == "Turtonator" })

        val times = listOf(fit.preparationAtNanos, fit.releaseAtNanos, fit.projectileDepartureAtNanos,
            fit.shieldAtNanos, fit.contactAtNanos, fit.shieldClearAtNanos, fit.controlsReturnAtNanos, fit.followingPreparationAtNanos)
        val forward = times.map(::scene)
        assertEquals(forward.asReversed(), times.asReversed().map(::scene))
        for ((time, reviewed) in times.zip(forward)) {
            val original = baseline.sceneAt(time)
            assertEquals(original.playerHp, reviewed.playerHp)
            assertEquals(original.opponentHp, reviewed.opponentHp)
            assertEquals(original.playerEnergy, reviewed.playerEnergy)
            assertEquals(original.opponentEnergy, reviewed.opponentEnergy)
            assertEquals(original.fastMoveActions, reviewed.fastMoveActions)
        }
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.attackSoundEvents, model.attackSoundEvents)
        assertEquals(baseline.timedArticles, model.timedArticles)

        val badBracket = review.copy(chargedMoveMotion = listOf(motion.copy(projectileDeparture = motion.blocked)))
        assertTrue(requireNotNull(badBracket.checked(archive)).chargedMoveMotion.isEmpty())
        val badCamera = review.copy(chargedMoveMotion = listOf(motion.copy(
            camera = cameraEntry.copy(panVideoNanos = cameraEntry.returnVideoNanos))))
        assertEquals(motion.copy(camera = null, playerBodyOutOfFrame = null, playerHpOutOfFrame = null),
            badCamera.checked(archive)?.chargedMoveMotion?.single())
        val unverifiedPanel = MatchReplayModel(archive, videoReview = review)
        assertFalse(unverifiedPanel.sceneAt(fit.preparationAtNanos).chargedMoveActions.any { it.moveName == "Dragon Pulse" })
        assertTrue(unverifiedPanel.sceneAt(fit.preparationAtNanos).chargeCamera?.sourceReviewed != true)
    }

    @Test fun `source review retains distinct near body and HP bounds and a lingering block label`() {
        val archive = recordedArchive()
        val review = recordedReview()
        val body = ReplayReceivingChargeVisualReview.OutOfFrame(74_163_611_111L, 75_606_711_111L)
        val hp = ReplayReceivingChargeVisualReview.OutOfFrame(74_267_633_333L, 75_606_711_111L)
        val clear = ReplayChargedMoveVisualReview.Cue(77_501_666_667L, 77_561_177_778L)
        val motion = review.chargedMoveMotion.single().copy(
            playerBodyOutOfFrame = body, playerHpOutOfFrame = hp, blockedClear = clear,
        )
        val checked = review.copy(chargedMoveMotion = listOf(motion)).checked(archive)?.chargedMoveMotion?.single()
        assertEquals(motion, checked)
        val offset = 1_000_000_000L
        val visual = requireNotNull(checked).interval { it + offset }
        val bodyFrames = requireNotNull(visual.playerBodyOutOfFrame)
        val hpFrames = requireNotNull(visual.playerHpOutOfFrame)
        val blockFrames = requireNotNull(visual.blockFrames)

        assertEquals(body.firstAbsentVideoNanos + offset until body.firstVisibleVideoNanos + offset, bodyFrames)
        assertEquals(hp.firstAbsentVideoNanos + offset until hp.firstVisibleVideoNanos + offset, hpFrames)
        assertFalse(bodyFrames.first in hpFrames)
        assertTrue(visual.shieldClearAtNanos in bodyFrames)
        assertTrue(visual.shieldClearAtNanos in hpFrames)
        assertFalse(body.firstVisibleVideoNanos + offset in bodyFrames)
        assertFalse(hp.firstVisibleVideoNanos + offset in hpFrames)
        assertEquals(visual.contactAtNanos until clear.visibleVideoNanos + offset, blockFrames)
        assertTrue(visual.followingPreparationAtNanos in blockFrames)
        assertFalse(clear.visibleVideoNanos + offset in blockFrames)
    }

    @Test fun `unsupported optional frame intervals cannot invalidate or extend the original strike`() {
        val archive = recordedArchive()
        val review = recordedReview()
        val original = review.chargedMoveMotion.single()
        val camera = requireNotNull(original.camera)
        val motion = original.copy(
            playerBodyOutOfFrame = ReplayReceivingChargeVisualReview.OutOfFrame(
                camera.panVideoNanos - 1, camera.wideVideoNanos,
            ),
            playerHpOutOfFrame = ReplayReceivingChargeVisualReview.OutOfFrame(
                camera.recipientFramedVideoNanos, camera.wideVideoNanos + 1,
            ),
            blockedClear = ReplayChargedMoveVisualReview.Cue(
                original.blocked.visibleVideoNanos, original.blocked.visibleVideoNanos + 4_000_000_000L,
            ),
        )
        val checked = review.copy(chargedMoveMotion = listOf(motion)).checked(archive)?.chargedMoveMotion?.single()
        assertEquals(original.copy(playerBodyOutOfFrame = null, playerHpOutOfFrame = null, blockedClear = null), checked)
        val visual = requireNotNull(checked).interval { it }
        assertNull(visual.playerBodyOutOfFrame)
        assertNull(visual.playerHpOutOfFrame)
        assertNull(visual.blockFrames)
        assertEquals(original.blocked.visibleVideoNanos, visual.contactAtNanos)
    }

    private fun recordedArchive(): MatchArchive {
        val file = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        return file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private fun recordedReview() = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
        javaClass.getResource("/replay/dec05-turtonator-dragon-pulse-motion.json")).readText())
}
