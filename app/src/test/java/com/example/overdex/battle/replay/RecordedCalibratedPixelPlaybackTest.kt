package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedCalibratedPixelPlaybackTest {
    private val review = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
        javaClass.getResource("/replay/nov22-pixel-calibrated-send-in.json")).readText())

    @Test fun originalPixelRecordCorrectsOnlyTurtonatorsStaleLeftButton() {
        val pixel = originalArchive("d2895133")
        val original = MatchArchiveSerializer.serialize(pixel)
        val moon = originalArchive("dc17f020")
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val standalone = chargeModel(pixel)
        val paired = standalone.pairedWith(pairing)
        val before = chargeModel(pixel.copy(articles = pixel.articles.filterNot { it.articleId == SECOND_RIGHT_CROP }))
        for (model in listOf(standalone, paired)) {
            val opening = model.sceneAt(FIRST_CONTROLS)
            assertEquals("Turtonator", opening.player?.speciesName)
            assertEquals(listOf(1, 2), opening.playerChargedMoves.map { it.slot })
            assertEquals(listOf("Dragon Claw", "Brutal Swing"), opening.playerChargedMoves.map { it.moveName })
            val claw = opening.playerChargedMoves.first()
            assertEquals(50, claw.energyCost)
            assertEquals(PokemonType.DRAGON, claw.type)
            assertEquals(setOf(CLAW_SPEND, CLAW_BANNER, CLAW_CROP, FIRST_RIGHT_READ, FIRST_RIGHT_CROP,
                SECOND_RIGHT_READ, SECOND_RIGHT_CROP), claw.evidenceArticleIds)
            val charge = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
                it.side == "PLAYER" && it.label == "Charged move · Dragon Claw" }
            assertEquals(CLAW_TIME, charge.sourceAtNanos)
            assertFalse(model.sceneAt(FIRE).playerChargedMoves.any { it.moveName == claw.moveName })
            assertEquals(opening, model.sceneAt(FIRST_CONTROLS))
        }
        assertEquals(listOf("Dragon Pulse", "Brutal Swing"),
            before.sceneAt(FIRST_CONTROLS).playerChargedMoves.map { it.moveName })
        for (at in listOf(FIRST_CONTROLS, CLAW_TIME - 1, CLAW_TIME, CLAW_TIME + 1_500_000_000L, FIRE)) {
            val unchanged = before.sceneAt(at)
            assertEquals("Only the equipment display changes at $at",
                unchanged, standalone.sceneAt(at).copy(playerChargedMoves = unchanged.playerChargedMoves))
        }
        assertEquals(before.eventMarkers, standalone.eventMarkers)
        assertEquals(before.finishingAttributions, standalone.finishingAttributions)
        assertEquals(original, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun aRepeatedCropOrAnUnbackedNamedUseCannotFillTheOtherButton() {
        val pixel = originalArchive("d2895133")
        val first = pixel.articles.single { it.articleId == FIRST_RIGHT_CROP }.payload as ArchivedCropCaptured
        val cached = pixel.copy(articles = pixel.articles.map { row ->
            if (row.articleId == SECOND_RIGHT_CROP) row.copy(payload = first) else row
        })
        val unbacked = pixel.copy(articles = pixel.articles.filterNot { it.articleId == CLAW_CROP })
        for (match in listOf(cached, unbacked)) {
            assertEquals(listOf("Dragon Pulse", "Brutal Swing"),
                chargeModel(match).sceneAt(FIRST_CONTROLS).playerChargedMoves.map { it.moveName })
        }
    }

    @Test fun usesTheSameClockForCameruptArrivalAndItsFirstIncinerate() {
        val pixel = originalArchive("d2895133")
        val moon = originalArchive("dc17f020")
        val original = MatchArchiveSerializer.serialize(pixel)
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val baseline = MatchReplayModel(pixel).pairedWith(pairing)
        val standalone = MatchReplayModel(pixel, videoReview = review)
        val model = standalone.pairedWith(pairing)
        val projection = PairedReplayProjection(pixel.matchId, ARCHIVE_START, pairing, model = model)
        fun render(at: Long) = projection.apply(model.sceneAt(at), at)

        // Independent native frame comparisons plus the bounded crop-clock fit.
        assertEquals(ARCHIVE_START, model.matchStartNanos)
        assertEquals(935_169_018_569L, model.reviewedGoAtNanos)
        assertNull(render(BALL - 1).playerSendInPose?.ballProgress)
        assertEquals(0f, requireNotNull(render(BALL).playerSendInPose?.ballProgress), 0f)
        assertEquals(0f, requireNotNull(render(SPRITE - 1).playerSendInPose?.spriteOpacity), 0f)
        val arriving = render(SPRITE)
        assertEquals("Camerupt", arriving.playerArtworkCombatant?.speciesName)
        assertFalse(arriving.playerArtworkMatchesState)
        assertTrue(requireNotNull(arriving.playerSendInPose?.spriteOpacity) > 0f)
        val bloom = render(BLOOM)
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM, bloom.playerSendInMaterialization?.phase)
        assertEquals(1f, requireNotNull(bloom.playerSendInMaterialization?.bloomGrowth), 0f)
        assertNull(bloom.playerSendInPose)
        assertEquals("Camerupt", bloom.playerArtworkCombatant?.speciesName)
        assertNull(render(LIGHT_CLEAR).playerSendInMaterialization)

        assertTrue(render(FIRE - 1).fastMoveArtworkActions.none { it.side == "PLAYER" })
        val incinerate = render(FIRE).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals("Incinerate", incinerate.moveName)
        assertEquals(0f, incinerate.progress, 0f)
        assertEquals(RECEIPT, incinerate.impactAtNanos)
        assertTrue(render(RECEIPT).fastMoveActions.any { it.side == "PLAYER" && it.impactAtNanos == RECEIPT })
        assertEquals(arriving, render(SPRITE))
        assertEquals(bloom, render(BLOOM))

        // Pixel alone has no independent native Camerupt badge in this exchange.
        assertNull(standalone.sceneAt(SPRITE).playerSendInPose)
        assertNull(standalone.sceneAt(SPRITE).reviewedPlayerSprite)
        assertEquals(MatchReplayModel(pixel).sceneAt(FIRE).fastMoveActions, standalone.sceneAt(FIRE).fastMoveActions)
        for (time in listOf(BALL, SPRITE, BLOOM, FIRE, RECEIPT)) {
            val old = baseline.sceneAt(time)
            val now = model.sceneAt(time)
            assertEquals(old.player, now.player)
            assertEquals(old.playerHp, now.playerHp)
            assertEquals(old.opponentHp, now.opponentHp)
            assertEquals(old.fastMoveActions, now.fastMoveActions)
        }
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.finishingAttributions, model.finishingAttributions)
        assertEquals(baseline.attackSoundEvents, model.attackSoundEvents)
        assertEquals(original, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun aCropOfTheArrivalCannotServeAsProofOfAnEarlierEmptyField() {
        val pixel = originalArchive("d2895133")
        val sendIn = review.sendIns.single()
        val arrival = requireNotNull(sendIn.arrivalFrame)
        assertEquals(listOf(sendIn), review.checked(pixel)?.sendIns)
        for (invalid in listOf(null, arrival.copy(cropSha256 = "0".repeat(64)),
                arrival.copy(uncertaintyNanos = 0),
                arrival.copy(videoFrameNanos = sendIn.clearVideoNanos),
                arrival.copy(videoFrameNanos = arrival.videoFrameNanos + 80_000_000L))) {
            assertTrue(review.copy(sendIns = listOf(sendIn.copy(arrivalFrame = invalid)))
                .checked(pixel)?.sendIns.orEmpty().isEmpty())
        }
        val mislabeled = sendIn.copy(arrivalFrame = null, emptyTerritoryCropArticleId = arrival.cropArticleId)
        assertTrue(review.copy(sendIns = listOf(mislabeled)).checked(pixel)?.sendIns.orEmpty().isEmpty())
        assertTrue(review.copy(clockCalibration = null).checked(pixel)?.sendIns.orEmpty().isEmpty())
    }

    @Test fun firstIncinerateRendersFireAtGalladeWithoutRetimingTheDamage() {
        val pixel = originalArchive("d2895133")
        val moon = originalArchive("dc17f020")
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val effect = ReplayFastMoveEffectReview("PLAYER", "Camerupt", "Gallade", review.fastMoveMotion.single().useArticleId,
            56_267_744_444L, 56_464_833_333L, 57_840_722_222L)
        val baseline = MatchReplayModel(pixel, videoReview = review).pairedWith(pairing)
        val model = MatchReplayModel(pixel, videoReview = review.copy(fastMoveEffects = listOf(effect))).pairedWith(pairing)
        fun fireAt(at: Long) = model.sceneAt(at).fastMoveArtworkActions.singleOrNull { it.side == "PLAYER" }
        val contact = 978_264_346_347L
        val clear = 979_640_235_236L
        assertNull(fireAt(FIRE - 1))
        assertEquals(0f, requireNotNull(fireAt(FIRE)?.effectFade), 0f)
        assertTrue(requireNotNull(fireAt(contact - 10_000_000L)).progress < 1f)
        val arrived = requireNotNull(fireAt(contact))
        assertEquals(1f, arrived.progress, 0f)
        assertEquals(RECEIPT, arrived.impactAtNanos)
        assertEquals(setOf(RECEIPT), arrived.damageObservationTimesNanos)
        assertTrue(requireNotNull(fireAt(clear - 10_000_000L)?.effectFade) > .95f)
        assertNull(fireAt(clear))
        assertNull(fireAt(RECEIPT))
        assertEquals(arrived, fireAt(contact))
        assertEquals(baseline.sceneAt(RECEIPT).fastMoveActions, model.sceneAt(RECEIPT).fastMoveActions)
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.finishingAttributions, model.finishingAttributions)

        val wrongRecipient = MatchReplayModel(pixel, videoReview = review.copy(
            fastMoveEffects = listOf(effect.copy(recipient = "Golbat")),
        )).pairedWith(pairing)
        assertNull(wrongRecipient.sceneAt(contact).fastMoveArtworkActions.single { it.side == "PLAYER" }.effectFade)
    }

    private fun originalArchive(prefix: String): MatchArchive {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426") ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val file = directory.listFiles().orEmpty().singleOrNull { prefix in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Stage the original November 22 archive $prefix", file != null)
        return requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private fun chargeModel(archive: MatchArchive) = MatchReplayModel(archive, chargedMovesBySpeciesName = mapOf(
        "Turtonator" to listOf(Move("Dragon Claw", PokemonType.DRAGON, 80, 50, false),
            Move("Dragon Pulse", PokemonType.DRAGON, 90, 55, false),
            Move("Brutal Swing", PokemonType.DARK, 55, 35, false)),
        "Camerupt" to listOf(Move("Rock Tomb", PokemonType.ROCK, 75, 50, false),
            Move("Earth Power", PokemonType.GROUND, 90, 50, false)),
    ))

    private companion object {
        const val FIRST_CONTROLS = 937_800_000_000L
        const val CLAW_TIME = 960_944_821_818L
        const val CLAW_SPEND = "2a4f3803-6462-4786-aa44-43770af8382c"
        const val CLAW_BANNER = "5cccabaa-30e4-4d70-91eb-b4158a978a35"
        const val CLAW_CROP = "e00ae54f-a22e-32ca-a853-657e38235b86"
        const val FIRST_RIGHT_READ = "ebfdf37b-6dfe-4174-bca2-5bfe96244be9"
        const val FIRST_RIGHT_CROP = "25b4d983-0945-4db5-ba46-20750d8dac14"
        const val SECOND_RIGHT_READ = "75844770-0332-4559-98af-46aec416c910"
        const val SECOND_RIGHT_CROP = "f25331df-3d66-4a80-9f90-15800367f4fb"
        const val ARCHIVE_START = 935_942_839_910L
        const val BALL = 976_526_424_125L
        const val SPRITE = 977_122_190_791L
        const val BLOOM = 977_294_313_014L
        const val LIGHT_CLEAR = 977_994_524_125L
        const val FIRE = 978_067_257_458L
        const val RECEIPT = 979_780_389_059L
    }
}
