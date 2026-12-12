package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.PairedReplayEvidenceBuilder
import com.example.overdex.battle.replay.ReplayAudioRecovery
import com.example.overdex.battle.replay.ReplayShieldImpactReading
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedPixelShadowBallHandoffDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shadowBallHitsTheFarShieldThenAerialAceHitsTheNearShield() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frames = File(context.cacheDir, "charge-review")
        val pixel = File(frames, "pixel.zip")
        val moon = File(frames, "moon.zip")
        val cries = File(frames, "pixel-aerial-ace-cries.json")
        val entrance = File(frames, "nov22-pixel-shadow-ball-entrance.json")
        assumeTrue("The November 22 archives and preserved audio fixtures are required",
            listOf(pixel, moon, cries, entrance).all { it.isFile })
        fun read(file: File) = file.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val archive = read(pixel)
        val other = read(moon)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(archive))
        val pairing = PairedReplayEvidenceBuilder.build(archive, other, PairedReplayEvidenceBuilder.proposedAnchors(archive, other))
        val terminalAudio = Json.decodeFromString<ReplayAudioRecovery>(cries.readText())
        val entranceAudio = Json.decodeFromString<ReplayAudioRecovery>(entrance.readText())
        val model = MatchReplayModel(archive, videoReview = review,
            speciesIdsByName = mapOf("Jumpluff" to 189, "Gallade" to 475, "Golbat" to 42, "Gourgeist" to 711),
            audioRecovery = terminalAudio.copy(entranceSounds = entranceAudio.entranceSounds),
            fastMovesBySpeciesName = mapOf("Jumpluff" to listOf(Move("Fairy Wind", PokemonType.FAIRY, 3, 9, true, 2))),
            shieldImpactReadings = listOf(ReplayShieldImpactReading(incoming.shieldCropArticleId, true)),
            chargedMovesBySpeciesName = mapOf(
                "Gourgeist (Average)" to listOf(Move("Shadow Ball", PokemonType.GHOST, 100, 50, false),
                    Move("Seed Bomb", PokemonType.GRASS, 55, 40, false)),
                "Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 60, 45, false),
                    Move("Energy Ball", PokemonType.GRASS, 80, 45, false)),
            )).pairedWith(pairing)
        val cursor = mutableLongStateOf(requireNotNull(clock.nativeVideoToArchiveNanos(outgoing.preparationVideoNanos)))
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art) }

        fun frame(name: String, pts: Long) {
            compose.runOnIdle { cursor.longValue = requireNotNull(clock.nativeVideoToArchiveNanos(pts)) }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                File(frames, "shadow-ball-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                image.recycle()
            }
        }

        val farShield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        val nearShield = compose.onNodeWithContentDescription("Player Protect Shield")
        val shadowOrb = compose.onNodeWithContentDescription("Shadow Ball projectile")
        val genericCharge = compose.onNodeWithContentDescription("Charged move projectile")
        val seedBombButton = compose.onNodeWithContentDescription("Player charged move 1: Seed Bomb", substring = true)
        val shadowBallButton = compose.onNodeWithContentDescription("Player charged move 2: Shadow Ball", substring = true)
        val ghostTargets = compose.onNodeWithContentDescription("Ghost charged-move targets")
        val nice = compose.onNodeWithText("NICE")
        val nearHp = compose.onNodeWithContentDescription("Player Gourgeist HP")
        val nearBody = compose.onNodeWithContentDescription("Gourgeist")
        val farHp = compose.onNodeWithContentDescription("Opponent Jumpluff HP")
        val farBody = compose.onNodeWithContentDescription("Jumpluff")
        val blocked = compose.onNodeWithText("BLOCKED!")
        val viewport = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true)
        val greenFarHp = SemanticsMatcher("71 percent far HP") { node ->
            node.config.getOrNull(SemanticsProperties.StateDescription)?.contains("71 percent") == true
        }
        fun controlsHidden() {
            seedBombButton.assertDoesNotExist()
            shadowBallButton.assertDoesNotExist()
        }
        fun assertBlockedAboveFarHp() {
            blocked.assertIsDisplayed()
            farHp.assertIsDisplayed().assert(greenFarHp)
            val label = blocked.fetchSemanticsNode().boundsInRoot
            val bar = farHp.fetchSemanticsNode().boundsInRoot
            val field = viewport.fetchSemanticsNode().boundsInRoot
            assertEquals(bar.center.x, label.center.x, 2f)
            assertEquals(field.height * .004f, bar.top - label.bottom, 2f)
        }

        frame("controls-hidden", 100_552_144_444L)
        controlsHidden()
        farShield.assertDoesNotExist()
        nearShield.assertDoesNotExist()
        frame("ready", 101_403_533_333L)
        compose.onNodeWithText("Get Ready!").assertIsDisplayed()
        if (outgoing.qteBubbles != null) {
            frame("ghost-targets", 102_583_244_444L)
            ghostTargets.assertIsDisplayed()
            nice.assertDoesNotExist()
        }
        frame("nice", 105_317_144_444L)
        nice.assertIsDisplayed()
        frame("qte-cleared", 108_007_700_000L)
        nice.assertDoesNotExist()
        ghostTargets.assertDoesNotExist()
        frame("named", 109_371_033_333L)
        compose.onNodeWithText("Gourgeist used Shadow Ball!").assertIsDisplayed()
        genericCharge.assertDoesNotExist()
        nearHp.assertIsDisplayed()
        farShield.assertDoesNotExist()
        farHp.assertDoesNotExist()

        frame("far-hp-first-return", 110_016_355_555L)
        farHp.assertIsDisplayed().assert(greenFarHp)
        nearHp.assertIsDisplayed()
        farBody.assertDoesNotExist()
        farShield.assertDoesNotExist()
        val firstFarBounds = farHp.fetchSemanticsNode().boundsInRoot

        frame("far-shield", 110_127_177_777L)
        farShield.assertIsDisplayed()
        nearShield.assertDoesNotExist()
        nearHp.assertDoesNotExist()
        farHp.assertIsDisplayed().assert(greenFarHp)
        assertTrue(farHp.fetchSemanticsNode().boundsInRoot.center.y < firstFarBounds.center.y)
        farBody.assertDoesNotExist()
        frame("offscreen-flight", 110_480_000_000L)
        shadowOrb.assertDoesNotExist()
        frame("orb-enters", 110_905_588_888L)
        shadowOrb.assertIsDisplayed()
        frame("far-contact", 110_931_200_000L)
        val farContact = model.sceneAt(cursor.longValue)
        farShield.assertIsDisplayed()
        nearShield.assertDoesNotExist()
        farHp.assertIsDisplayed().assert(greenFarHp)
        val contactFarBounds = farHp.fetchSemanticsNode().boundsInRoot
        assertTrue(contactFarBounds.center.x < firstFarBounds.center.x)
        assertBlockedAboveFarHp()
        shadowOrb.assertIsDisplayed()
        assertTrue(shadowOrb.fetchSemanticsNode().boundsInRoot.overlaps(farShield.fetchSemanticsNode().boundsInRoot))
        genericCharge.assertDoesNotExist()
        frame("far-shield-cleared", 111_005_944_444L)
        farShield.assertDoesNotExist()
        nearShield.assertDoesNotExist()
        shadowOrb.assertIsDisplayed()
        controlsHidden()
        frame("block-hold", 111_650_000_000L)
        controlsHidden()
        assertEquals(true, model.sceneAt(cursor.longValue).reviewedShieldedBlock)

        frame("incoming", 112_360_111_111L)
        controlsHidden()
        compose.onNodeWithText("Attack incoming!", substring = true).assertIsDisplayed()
        assertEquals(true, model.sceneAt(cursor.longValue).reviewedShieldedBlock)
        shadowOrb.assertDoesNotExist()
        nearHp.assertIsDisplayed()
        nearBody.assertDoesNotExist()
        assertBlockedAboveFarHp()
        frame("before-shield-choice", 112_700_000_000L)
        controlsHidden()
        frame("far-hp-pre-prompt", 113_117_944_444L)
        assertBlockedAboveFarHp()
        assertTrue(farHp.fetchSemanticsNode().boundsInRoot.center.x > contactFarBounds.center.x)
        farShield.assertDoesNotExist()
        frame("shield-choice", incoming.preparationVideoNanos)
        controlsHidden()
        compose.onNodeWithText("Use a Protect Shield?", substring = true).assertIsDisplayed()
        frame("block-last-visible", 113_511_922_222L)
        assertBlockedAboveFarHp()
        compose.onNodeWithText("Use a Protect Shield?", substring = true).assertIsDisplayed()
        frame("block-cleared", 113_539_100_000L)
        blocked.assertDoesNotExist()
        farHp.assertIsDisplayed().assert(greenFarHp)
        compose.onNodeWithText("Use a Protect Shield?", substring = true).assertIsDisplayed()
        frame("near-shield", incoming.shieldSelectedVideoNanos)
        nearShield.assertIsDisplayed()
        farShield.assertDoesNotExist()
        frame("near-contact", incoming.contactVideoNanos)
        val nearContact = model.sceneAt(cursor.longValue)
        nearShield.assertIsDisplayed()
        farShield.assertDoesNotExist()
        shadowOrb.assertDoesNotExist()
        frame("controls-return", incoming.controlsReturnVideoNanos)
        seedBombButton.assertIsDisplayed()
        shadowBallButton.assertIsDisplayed()

        frame("rewound-near-contact", incoming.contactVideoNanos)
        assertEquals(nearContact, model.sceneAt(cursor.longValue))
        nearShield.assertIsDisplayed()
        farShield.assertDoesNotExist()
        frame("rewound-far-contact", outgoing.contactVideoNanos)
        assertEquals(farContact, model.sceneAt(cursor.longValue))
        farShield.assertIsDisplayed()
        nearShield.assertDoesNotExist()
        farHp.assertIsDisplayed().assert(greenFarHp)
        assertEquals(contactFarBounds, farHp.fetchSemanticsNode().boundsInRoot)
        assertBlockedAboveFarHp()
        shadowOrb.assertIsDisplayed()
        frame("rewound-far-hp-first-return", 110_016_355_555L)
        farHp.assertIsDisplayed().assert(greenFarHp)
        assertEquals(firstFarBounds, farHp.fetchSemanticsNode().boundsInRoot)
        farShield.assertDoesNotExist()
    }
}
