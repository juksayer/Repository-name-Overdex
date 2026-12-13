package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPixelReceivingChargeTest {
    @Test fun theOriginalVideoAddsVisualBoundariesToTheSameShieldedAttack() {
        val (pixel, moon, review) = originalInputs()
        val motion = requireNotNull(review.checked(pixel)?.receivingCharges?.singleOrNull())
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(video: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(video))
        val baseline = model(pixel, moon, review.copy(receivingCharges = emptyList()), motion.shieldCropArticleId)
        val reviewed = model(pixel, moon, review, motion.shieldCropArticleId)
        val prep = at(motion.preparationVideoNanos)
        val selected = at(motion.shieldSelectedVideoNanos)
        val release = at(motion.releaseVideoNanos)
        val offscreen = at(motion.shieldOffscreenVideoNanos)
        val shieldReturn = at(motion.shieldReturnVideoNanos)
        val contact = at(motion.contactVideoNanos)
        val blocked = at(motion.blockedVideoNanos)
        val shieldClear = at(motion.shieldClearVideoNanos)
        val wide = at(motion.camera.wideVideoNanos)
        val controls = at(motion.controlsReturnVideoNanos)
        val blockClear = at(requireNotNull(motion.blockedClearVideoNanos))
        assertFalse(reviewed.sceneAt(prep - 1).chargeControlsHeld)
        assertEquals("Attack incoming! Use a Protect Shield?", reviewed.sceneAt(prep).announcement)
        assertNull(reviewed.sceneAt(selected - 1).protectShield)
        assertEquals("PLAYER", reviewed.sceneAt(selected).protectShield?.defendingSide)
        assertNull(reviewed.sceneAt(offscreen).protectShield)
        assertEquals("PLAYER", reviewed.sceneAt(shieldReturn).protectShield?.defendingSide)
        // The reconstructed camera can already be active. Only the review supplies
        // the exact native close-shot timing and measurements checked below.
        assertFalse(requireNotNull(baseline.sceneAt(release).chargeCamera).sourceReviewed)
        assertEquals(release, reviewed.sceneAt(release).chargeCamera?.startedAtNanos)
        assertTrue(reviewed.sceneAt(release).chargedMoveActions.any {
            it.moveName == motion.move && it.phase == ReplayChargePhase.STRIKING
        })
        val hit = reviewed.sceneAt(contact)
        val ace = hit.chargedMoveActions.single { it.moveName == "Aerial Ace" }
        assertTrue(ace.hitsProtectShield)
        assertEquals("OPPONENT", ace.side)
        assertEquals(1f, ReplayChargePose.at(ace, player = false).projectileProgress, 0f)
        assertNull(ace.finishingAssociation)
        assertEquals(0L, hit.protectShield?.nanosSinceImpact)
        assertTrue(hit.playerFacesCamera)
        assertEquals("Jumpluff used Aerial Ace!", reviewed.sceneAt(blocked - 1).announcement)
        assertTrue(reviewed.sceneAt(blocked).announcement.orEmpty().contains("blocked Jumpluff"))
        assertNull(reviewed.sceneAt(shieldClear).protectShield)
        assertNull(reviewed.sceneAt(wide).chargeCamera)
        assertTrue(reviewed.sceneAt(controls - 1).chargeControlsHeld)
        assertFalse(reviewed.sceneAt(controls).chargeControlsHeld)
        assertTrue(reviewed.sceneAt(controls).announcement.orEmpty().contains("blocked Jumpluff"))
        assertTrue(reviewed.sceneAt(blockClear - 1).announcement.orEmpty().contains("blocked Jumpluff"))
        assertFalse(reviewed.sceneAt(blockClear).announcement.orEmpty().contains("blocked Jumpluff"))
        val nearCut = requireNotNull(motion.playerBodyOutOfFrame)
        val farCut = requireNotNull(motion.opponentBodyOutOfFrame)
        val nearOffscreen = reviewed.sceneAt(at(nearCut.firstAbsentVideoNanos))
        val farOffscreen = reviewed.sceneAt(at(farCut.firstAbsentVideoNanos))
        assertFalse(nearOffscreen.playerBodyInFrame)
        assertEquals("Gourgeist (Average)", nearOffscreen.player?.speciesName)
        assertFalse(farOffscreen.opponentBodyInFrame)
        assertEquals("Jumpluff", farOffscreen.opponent?.speciesName)
        assertTrue(reviewed.sceneAt(at(nearCut.firstVisibleVideoNanos)).playerBodyInFrame)
        assertTrue(reviewed.sceneAt(at(farCut.firstVisibleVideoNanos)).opponentBodyInFrame)
        assertEquals(baseline.eventMarkers, reviewed.eventMarkers)
        assertEquals(baseline.sceneAt(contact).playerResources, hit.playerResources)
        assertEquals(baseline.sceneAt(contact).playerHp, hit.playerHp)
        assertEquals(hit, reviewed.sceneAt(contact))
    }

    @Test fun timingCannotCreateAShieldWithoutThePositiveSourceImage() {
        val (pixel, moon, review) = originalInputs()
        val motion = requireNotNull(review.receivingCharges.singleOrNull())
        val clock = requireNotNull(review.calibratedClock(pixel))
        val at = requireNotNull(clock.nativeVideoToArchiveNanos(motion.shieldSelectedVideoNanos))
        val noPanel = model(pixel, moon, review, null)
        assertNull(noPanel.sceneAt(at).protectShield)
        assertFalse(noPanel.sceneAt(at).chargeControlsHeld)
        val wrongDefender = review.copy(receivingCharges = listOf(motion.copy(defender = "Turtonator")))
        assertNull(model(pixel, moon, wrongDefender, motion.shieldCropArticleId).sceneAt(at).protectShield)
    }

    @Test fun terminalShotAndFaintRespectTheirOwnVideoClocksWithTheSameSavedCredit() {
        val (pixel, moon, review) = originalInputs(finishingReview = true)
        val motion = requireNotNull(review.checked(pixel)?.receivingFinishes?.singleOrNull())
        val shield = review.receivingCharges.single().shieldCropArticleId
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(video: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(video))
        val audio = Json.decodeFromString<ReplayAudioRecovery>(javaClass.getResource("/replay/pixel-aerial-ace-cries.json")!!.readText())
        val lights = readLateLights(pixel)
        assertEquals(listOf(true, false), lights.map { it.hasCore })
        val baseline = model(pixel, moon, review.copy(receivingFinishes = emptyList()), shield, audio, lights)
        val corrected = model(pixel, moon, review, shield, audio, lights)
        val credit = corrected.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
        val start = requireNotNull(corrected.matchStartNanos)
        assertEquals(start + 133_003_438_553L, credit.moveSourceAtNanos)
        assertEquals(start + 134_310_588_672L, credit.faintSourceAtNanos)
        assertNull(credit.reception)
        val contact = at(motion.contactVideoNanos)
        val landed = corrected.sceneAt(contact)
        val strike = landed.chargedMoveActions.single { it.moveName == motion.move }
        assertEquals(credit, strike.finishingAssociation)
        assertEquals(1f, ReplayChargePose.at(strike, player = false).projectileProgress, 0f)
        assertNull(corrected.sceneAt(contact - 1).playerChargeImpactProgress)
        assertEquals(0f, landed.playerChargeImpactProgress)
        assertNull(corrected.sceneAt(at(motion.strikeClearVideoNanos)).playerChargeImpactProgress)
        assertFalse(strike.hitsProtectShield)
        assertTrue(landed.chargeCamera?.sourceReviewed == true)
        assertNull(landed.playerFaintBurst)
        assertTrue(requireNotNull(landed.playerHp?.filledFraction) > 0f)
        val orange = at(motion.orangeAtVideoNanos)
        assertEquals(0f, corrected.sceneAt(orange).playerHp?.filledFraction)
        assertEquals(motion.orangeColumns.toFloat() / motion.barColumns,
            requireNotNull(corrected.sceneAt(orange).playerHp?.damageTrailFraction), 0f)
        assertNull(corrected.sceneAt(at(motion.barClearVideoNanos)).playerHp)
        assertTrue(corrected.sceneAt(credit.landingAtNanos).chargedMoveActions.none { it.finishingAssociation == credit })
        val burstAt = at(motion.burstStartVideoNanos)
        val faintStart = at(motion.faintStartVideoNanos)
        assertTrue(corrected.sceneAt(at(motion.camera.wideVideoNanos)).chargeControlsHeld)
        assertNull(corrected.sceneAt(burstAt - 1).playerFaintBurst)
        assertNotNull(corrected.sceneAt(burstAt).playerFaintBurst)
        assertEquals(faintStart, corrected.sceneAt(faintStart).playerFaintVisualInterval?.startedAtNanos)
        assertNull(ReplayCombatantEndPose.at(corrected.sceneAt(faintStart - 1).player, faintStart - 1, true,
            corrected.sceneAt(faintStart - 1).playerFaintVisualInterval))
        val bodyCleared = corrected.sceneAt(at(motion.faintClearVideoNanos))
        assertNotNull(bodyCleared.playerFaintBurst)
        assertEquals(0f, ReplayCombatantEndPose.at(bodyCleared.player, at(motion.faintClearVideoNanos), true,
            bodyCleared.playerFaintVisualInterval)?.opacity)
        assertNull(corrected.sceneAt(at(motion.burstClearVideoNanos)).playerFaintBurst)
        assertEquals(baseline.eventMarkers, corrected.eventMarkers)
        assertEquals(baseline.finishingAttributions, corrected.finishingAttributions)
        assertEquals(landed, corrected.sceneAt(contact))
    }

    @Test fun terminalVisualReviewRequiresIndependentCreditAndItsOriginalAftermath() {
        val (pixel, moon, review) = originalInputs(finishingReview = true)
        val motion = review.receivingFinishes.single()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val burstAt = requireNotNull(clock.nativeVideoToArchiveNanos(motion.burstStartVideoNanos))
        val lights = readLateLights(pixel)
        val audio = Json.decodeFromString<ReplayAudioRecovery>(javaClass.getResource("/replay/pixel-aerial-ace-cries.json")!!.readText())
        assertNull(model(pixel, moon, review, null, lights = lights).sceneAt(burstAt).playerFaintBurst)
        assertNull(model(pixel, moon, review, null, audio, emptyList()).sceneAt(burstAt).playerFaintBurst)
        val broken = review.copy(receivingFinishes = listOf(motion.copy(orangeColumns = 0)))
        assertTrue(requireNotNull(broken.checked(pixel)).receivingFinishes.isEmpty())
    }

    private fun readLateLights(archive: MatchArchive): List<ReplayImpactLight> {
        val start = archive.articles.single { it.payload == com.example.overdex.battle.archive.ArchivedMatchStarted }.monotonicTimeNanos!!
        return ZipFile(findArchive(PIXEL)!!).use { zip ->
            archive.articles.filter { it.sourceId == "CHARGED_IMPACT_HP_CAPTURE" && it.monotonicTimeNanos!! > start + 130_000_000_000L }
                .sortedBy { it.monotonicTimeNanos }
                .mapNotNull { row ->
                    val crop = row.payload as? ArchivedCropCaptured ?: return@mapNotNull null
                    val image = zip.getInputStream(zip.getEntry(crop.artifactPath)).use(ImageIO::read)
                    ReplayImpactLight.measure(row.articleId, image.width, image.height, image::getRGB)
                }
        }
    }

    private fun findArchive(suffix: String): File? {
        val directory = File(System.getenv("OVERDEX_NOV22_PAIR_DIR")
            ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        return directory.listFiles().orEmpty().singleOrNull { it.name.endsWith(suffix) }
    }

    private fun originalInputs(finishingReview: Boolean = false): Triple<MatchArchive, MatchArchive, ReplayVideoReview> {
        val pixel = findArchive(PIXEL)
        val moon = findArchive("dc17f020-bf69-4bf4-b1af-f2dcf1aba095.odxmatch.zip")
        val report = if (finishingReview) "replay-pixel-unshielded-20261210" else "replay-pixel-ace-timing-20261210"
        val review = File(System.getenv(if (finishingReview) "OVERDEX_PIXEL_FINISH_REVIEW" else "OVERDEX_PIXEL_ACE_REVIEW")
            ?: "/mnt/overdex-backup/archives/$report/pixel-combined-review.json")
        assumeTrue(pixel != null && moon != null && review.isFile)
        fun read(file: File) = file.inputStream().use(MatchArchivePackageReader::read)
        return Triple(read(pixel!!), read(moon!!), Json.decodeFromString(review.readText()))
    }

    private fun model(pixel: MatchArchive, moon: MatchArchive, review: ReplayVideoReview?, panel: String?,
                      audio: ReplayAudioRecovery = ReplayAudioRecovery(), lights: List<ReplayImpactLight> = emptyList()): MatchReplayModel {
        val pool = mapOf("Jumpluff" to listOf(
            Move("Aerial Ace", PokemonType.FLYING, 60, 45, false),
            Move("Energy Ball", PokemonType.GRASS, 80, 45, false),
            Move("Dazzling Gleam", PokemonType.FAIRY, 90, 55, false),
            Move("Solar Beam", PokemonType.GRASS, 150, 80, false),
            Move("Acrobatics", PokemonType.FLYING, 110, 55, false),
        ), "Gourgeist (Average)" to listOf(
            Move("Seed Bomb", PokemonType.GRASS, 55, 40, false),
            Move("Shadow Ball", PokemonType.GHOST, 100, 50, false),
        ))
        val evidence = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        return MatchReplayModel(pixel, chargedMovesBySpeciesName = pool, videoReview = review,
            audioRecovery = audio, retainedSliverEvidence = ReplayRetainedSliverEvidence(impactLights = lights),
            shieldImpactReadings = listOfNotNull(panel?.let { ReplayShieldImpactReading(it, true) })).pairedWith(evidence)
    }

    private companion object {
        const val PIXEL = "d2895133-75c6-47ab-a7b2-34a41d70c3bd.odxmatch.zip"
    }
}
