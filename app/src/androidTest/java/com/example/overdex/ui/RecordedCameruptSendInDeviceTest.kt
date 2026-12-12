package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.PairedReplayEvidenceBuilder
import com.example.overdex.battle.replay.PairedReplayProjection
import com.example.overdex.battle.replay.ReplayChargePhase
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.ReplaySpriteSmoothing
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class RecordedCameruptSendInDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pixelShowsDragonClawOnTheLeftAndKeepsTheExistingChargeOnSeek() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = File(context.cacheDir, "charge-review")
        val original = File(files, "pixel.zip")
        assumeTrue("The original November 22 Pixel archive is required", original.isFile)
        val archive = original.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val game = GameMasterLoader(context)
        val species = requireNotNull(game.getPokemon("turtonator"))
        val moves = species.chargedMoves.map { move ->
            val charge = requireNotNull(game.getMove(move))
            Move(charge.name, PokemonType.valueOf(charge.type.uppercase()), charge.power, charge.energy, false)
        }
        val model = MatchReplayModel(archive, chargedMovesBySpeciesName = mapOf(species.speciesName to moves))
        val opening = 937_800_000_000L
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            it.side == "PLAYER" && it.label == "Charged move · Dragon Claw" }
        val strikes = (marker.sourceAtNanos..marker.sourceAtNanos + 3_000_000_000L step 25_000_000L).filter { at ->
            model.sceneAt(at).chargedMoveActions.any {
                it.side == "PLAYER" && it.moveName == "Dragon Claw" && it.phase == ReplayChargePhase.STRIKING
            }
        }
        val strike = strikes.first { at -> model.sceneAt(at).chargedMoveActions.single {
            it.side == "PLAYER" && it.moveName == "Dragon Claw"
        }.progress in 0.7f..0.9f }
        val cursor = mutableLongStateOf(opening)
        val art = runBlocking { prepareReplaySpriteArt(context, model.combatantAppearancesForSprites()) }
        compose.setContent {
            ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art)
        }
        fun frame(name: String, at: Long) {
            compose.runOnIdle { cursor.longValue = at }
            File(files, "pixel-charge-slot-$name.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val left = compose.onNodeWithContentDescription("Player charged move 1: Dragon Claw")
        val right = compose.onNodeWithContentDescription("Player charged move 2: Brutal Swing")
        val projectile = compose.onNodeWithContentDescription("Charged move projectile")
        frame("opening", opening)
        val openingScene = model.sceneAt(opening)
        left.assert(SemanticsMatcher("Dragon Claw costs 50 energy") {
            it.config[SemanticsProperties.StateDescription].contains("cost 50")
        })
        right.assertExists()
        compose.onNodeWithContentDescription("Player charged move 1: Dragon Pulse").assertDoesNotExist()
        frame("strike", strike)
        left.assertDoesNotExist()
        projectile.assertExists()
        compose.onNodeWithContentDescription("Opponent Protect Shield").assertDoesNotExist()
        frame("rewound", opening)
        left.assertExists()
        right.assertExists()
        assertEquals(openingScene, model.sceneAt(cursor.longValue))
        projectile.assertDoesNotExist()
    }

    @Test fun pendingIncinerateLandsDuringPreparationAndRewinds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = File(context.cacheDir, "charge-review")
        val file = File(files, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val model = MatchReplayModel(archive, videoReview = review, fastMoveTypesByName = mapOf("INCINERATE" to PokemonType.FIRE))
        val start = requireNotNull(model.matchStartNanos)
        val fire = review.at(review.fastMoveMotion.single().effectVideoNanos, start)
        val cue = start + 51_209_628_541L
        val receipt = start + 51_353_494_387L
        val cursor = mutableLongStateOf(fire - 1)
        val art = runBlocking { prepareReplaySpriteArt(context, model.combatantAppearancesForSprites()) }
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art) }
        fun frame(name: String, at: Long) {
            compose.runOnIdle { cursor.longValue = at }
            File(files, "pending-incinerate-$name.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val projectile = compose.onNodeWithContentDescription("PLAYER Incinerate projectile")
        projectile.assertDoesNotExist()
        frame("flight", fire + 300_000_000L)
        projectile.assertExists()
        frame("prompt", cue + 50_000_000L)
        projectile.assertExists()
        frame("receipt", receipt)
        projectile.assertExists()
        val landing = model.sceneAt(receipt)
        frame("settling", receipt + 150_000_000L)
        projectile.assertDoesNotExist()
        frame("rewound", fire - 1)
        projectile.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = receipt }
        assertEquals(landing, model.sceneAt(cursor.longValue))
        projectile.assertExists()
    }

    @Test fun reviewedTurtonatorFireWaitsForTheNativeEffect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "charge-review/dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val model = MatchReplayModel(archive, videoReview = review)
        val fire = review.at(review.fastMoveMotion.single().effectVideoNanos, requireNotNull(model.matchStartNanos))
        val cursor = mutableLongStateOf(fire - 1)
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context) }
        val projectile = compose.onNodeWithContentDescription("PLAYER Incinerate projectile")
        projectile.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = fire }
        projectile.assertExists()
        compose.runOnIdle { cursor.longValue = fire - 1 }
        projectile.assertDoesNotExist()
    }

    @Test fun renderedSendInAndFireFollowSourceFramesAndRewind() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = File(context.cacheDir, "charge-review")
        val pixelFile = File(files, "pixel.zip")
        val moonFile = File(files, "moon.zip")
        assumeTrue("Original archives are required", pixelFile.isFile && moonFile.isFile)
        val pixel = pixelFile.inputStream().use { MatchArchivePackageReader.read(it) }
        val moon = moonFile.inputStream().use { MatchArchivePackageReader.read(it) }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, pixel))
        val evidence = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val model = MatchReplayModel(pixel, videoReview = review,
            fastMovesBySpeciesName = mapOf("Camerupt" to listOf(Move("Incinerate", PokemonType.FIRE, 20, 20, true, 5))))
            .pairedWith(evidence)
        val start = requireNotNull(model.matchStartNanos)
        val projection = PairedReplayProjection(pixel.matchId, start, evidence, model = model)
        fun scene(at: Long) = projection.apply(model.sceneAt(at), at)
        val clock = requireNotNull(review.calibratedClock(pixel))
        val sendIn = requireNotNull(review.sendInInterval(review.sendIns.single(), start, clock))
        val fire = 978_067_257_458L
        assertEquals(976_526_424_125L, sendIn.ballAtNanos)
        assertEquals(977_122_190_791L, sendIn.spriteAtNanos)
        // Isolate the paused-clock poses from asset decode time in the frame comparison.
        val sprites = LocalSpriteProvider(context.assets)
        val spriteUrls = listOf(
            sprites.getReplaySpriteUrl(776, "Turtonator", true),
            sprites.getReplaySpriteUrl(323, "Camerupt", true),
            sprites.getReplaySpriteUrl(475, "Gallade", false),
        )
        runBlocking {
            for (url in spriteUrls) {
                val request = ImageRequest.Builder(context).data(url).allowHardware(false)
                    .size(Size.ORIGINAL).transformations(ReplaySpriteSmoothing).build()
                assertTrue("Could not load $url", Coil.imageLoader(context).execute(request) is SuccessResult)
            }
        }
        val cursor = mutableLongStateOf(sendIn.departureAtNanos - 1)
        compose.setContent { ReplayBattlefield(scene(cursor.longValue), cursor.longValue, context) }
        fun frame(name: String, at: Long) {
            compose.runOnIdle { cursor.longValue = at }
            File(files, "camerupt-$name.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val outgoing = compose.onNodeWithContentDescription("Turtonator")
        val incoming = compose.onNodeWithContentDescription("Camerupt")
        val ball = compose.onNodeWithContentDescription("Player send-in Poké Ball")
        val projectile = compose.onNodeWithContentDescription("PLAYER Incinerate projectile")
        outgoing.assertExists()
        frame("clear", sendIn.clearAtNanos)
        outgoing.assertDoesNotExist()
        incoming.assertDoesNotExist()
        frame("ball", (sendIn.ballAtNanos + sendIn.ballClearAtNanos) / 2)
        ball.assertExists()
        incoming.assertDoesNotExist()
        frame("materializing", (sendIn.spriteAtNanos + sendIn.settledAtNanos) / 2)
        ball.assertDoesNotExist()
        incoming.assertExists()
        compose.runOnIdle { cursor.longValue = fire - 1 }
        projectile.assertDoesNotExist()
        frame("first-fire", fire)
        projectile.assertExists()
        val flight = if (review.fastMoveEffects.isEmpty()) fire + 300_000_000L else 978_264_346_347L
        frame("fire", flight)
        projectile.assertExists()
        val forward = scene(flight)
        if (review.fastMoveEffects.isNotEmpty()) {
            assertEquals(1f, forward.fastMoveArtworkActions.single { it.side == "PLAYER" }.progress, 0f)
            frame("fire-cleared", 979_640_235_236L)
            projectile.assertDoesNotExist()
        }
        frame("rewound", (sendIn.ballAtNanos + sendIn.ballClearAtNanos) / 2)
        ball.assertExists()
        incoming.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = flight }
        assertEquals(forward, scene(cursor.longValue))
        projectile.assertExists()
    }
}
