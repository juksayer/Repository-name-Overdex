package com.example.overdex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.replay.*
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReplayProtectShieldDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun greninjaPanelRendersBeforeReleaseAndAfterReverseSeek() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "greninja-panel-test.odxmatch.zip")
        val strip = File(context.cacheDir, "greninja-panel-video-control.png")
        org.junit.Assume.assumeTrue("Load the original archive and isolated video strip control", file.isFile && strip.isFile)
        assertEquals("8d9843ca4666a48e8a7fb4a840190f142e9d8551dcc1c74207f8552dee192f3b",
            ReplayRetainedAudioRecovery.sha(file.readBytes()))
        val archive = java.util.zip.ZipFile(file).use { zip ->
            MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use { it.readText() })
        }
        val release = archive.articles.filter { row ->
            (row.payload as? com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent)?.let {
                it.side == "OPPONENT" && it.speciesName == "Greninja" && it.moveName == "Night Slash"
            } == true
        }.minBy { requireNotNull(it.monotonicTimeNanos) }
        val releaseAt = requireNotNull(release.monotonicTimeNanos)
        val at = releaseAt - 3_800_000_000L
        val template = archive.articles.single { it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
            it.monotonicTimeNanos == releaseAt }
        val sha = ReplayRetainedAudioRecovery.sha(strip.readBytes())
        val crop = template.copy(articleId = "test-panel-only", monotonicTimeNanos = at,
            predecessorIds = emptyList(), evidenceReferences = emptyList(),
            payload = (template.payload as com.example.overdex.battle.archive.ArchivedCropCaptured).copy(
                artifactPath = "artifacts/crops/sha256/${sha}.png", sha256 = sha, byteCount = strip.length()))
        val fixture = archive.copy(articles = archive.articles + crop)
        val fixtureZip = File.createTempFile("test-shield-crop", ".zip", context.cacheDir)
        val review = try {
            java.util.zip.ZipOutputStream(fixtureZip.outputStream()).use { output ->
                output.putNextEntry(java.util.zip.ZipEntry("artifacts/crops/sha256/${sha}.png"))
                strip.inputStream().use { it.copyTo(output) }
                output.closeEntry()
            }
            // The panel pass is pixel-only. Isolate its inputs from the fixture's
            // unrelated OCR candidates, which need an optional Play Services model.
            val panelInputs = fixture.copy(articles = listOf(release, crop))
            kotlinx.coroutines.runBlocking { ReplayEndingAnnouncements.read(panelInputs, fixtureZip::inputStream, {}) }
        } finally {
            // Temporary generated test copy only, never the original match.
            fixtureZip.delete()
        }
        assertTrue(review.shieldPanels.any { it.cropArticleId == crop.articleId })
        val model = MatchReplayModel(fixture, shieldPanelReadings = review.shieldPanels)
        var cursor by mutableLongStateOf(at - 1)
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp).testTag("greninja-panel-field")) {
                ReplayBattlefield(model.sceneAt(cursor), cursor, context)
            }
        }
        val shield = compose.onNodeWithContentDescription("Player Protect Shield")
        shield.assertDoesNotExist()
        compose.runOnIdle { cursor = at }
        shield.assertIsDisplayed()
        val screenshot = compose.onNodeWithTag("greninja-panel-field").captureToImage().asAndroidBitmap()
        File(context.cacheDir, "greninja-pre-release-replay.png").outputStream().use {
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        val contact = (0..30).map { releaseAt + it * 100_000_000L }.first { t ->
            model.sceneAt(t).protectShield?.let { it.nanosSinceImpact in 0L..200_000_000L } == true
        }
        compose.runOnIdle { cursor = contact }
        shield.assertIsDisplayed()
        compose.runOnIdle { cursor = at - 1 }
        shield.assertDoesNotExist()
        compose.runOnIdle { cursor = at }
        shield.assertIsDisplayed()
    }

    @Test fun recordedWaterPulseBlockStaysSeparateFromShieldAndTrainerCredit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "protect-shield-vaporeon.odxmatch.zip")
        org.junit.Assume.assumeTrue(file.isFile)
        val hash = ReplayRetainedAudioRecovery.sha(file.readBytes())
        assertEquals("005e78ef51a4f272a89b7a555cb80241703b57770a21b9f3966f34efb797253f", hash)
        val archive = java.util.zip.ZipFile(file).use { zip ->
            MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
        }
        val ids = mapOf("Turtonator" to 776, "Vaporeon" to 134, "Sealeo" to 364, "Sneasel" to 215)
        val identities = kotlinx.coroutines.runBlocking {
            ArchivedSpeciesCropRecognizer.recognize(archive, file::inputStream, ids.keys, { ids[it] })
        }
        val withoutCounts = archive.copy(articles = archive.articles.filterNot {
            it.payload is com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured
        })
        val model = MatchReplayModel(withoutCounts, ids, identities, chargedMovesBySpeciesName = mapOf(
            "Vaporeon" to listOf(Move("Water Pulse", PokemonType.WATER, 0, 0, false))))
        val go = requireNotNull(model.matchStartNanos)
        val block = archive.articles.first { (it.payload as? ArchivedRawText)?.value == "BLOCKED!" }.monotonicTimeNanos!!
        val hit = ReplayTrainerCorrection(java.util.UUID.randomUUID().toString(), archive.matchId, 86_430_000_000L,
            ReplayCorrectionKind.FAST_MOVE, ReplayCorrectionSide.PLAYER, "Turtonator", "Incinerate", authorName = "Trainer", createdAtMillis = 1)
        val faint = ReplayTrainerCorrection(java.util.UUID.randomUUID().toString(), archive.matchId, 96_000_000_000L,
            ReplayCorrectionKind.FAINT, ReplayCorrectionSide.OPPONENT, "Vaporeon", authorName = "Trainer", createdAtMillis = 1,
            finishingMoveId = hit.id)
        val projection = ReplayTrainerProjection(archive.matchId, go, listOf(hit, faint))
        fun scene(at: Long) = projection.apply(model.sceneAt(at), at)
        var cursor by mutableLongStateOf(block)
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp).testTag("recorded-field")) {
                ReplayBattlefield(scene(cursor), cursor, context)
            }
        }
        compose.onNodeWithContentDescription("Player Protect Shield").assertDoesNotExist()
        compose.onNodeWithText("Turtonator blocked Vaporeon’s Water Pulse.").assertIsDisplayed()
        val contact = scene(block)
        val charge = contact.chargedMoveActions.single { it.moveName == "Water Pulse" }
        assertEquals("Water Pulse", charge.moveName)
        assertEquals(1f, charge.progress, 0f)
        assertNull(charge.finishingAssociation)
        File(context.cacheDir, "recorded-vaporeon-protect-shield.png").outputStream().use {
            compose.onNodeWithTag("recorded-field").captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.runOnIdle { cursor = go + faint.matchOffsetNanos }
        compose.onNodeWithContentDescription("Player Protect Shield").assertDoesNotExist()
        assertEquals("Incinerate", scene(cursor).opponent?.trainerFinishingMove)
        compose.runOnIdle { cursor = go + hit.matchOffsetNanos }
        assertTrue(scene(cursor).fastMoveActions.any { it.moveName == "Incinerate" && it.progress == 1f })
        compose.runOnIdle { cursor = block }
        compose.onNodeWithContentDescription("Player Protect Shield").assertDoesNotExist()
        assertEquals(contact, scene(cursor))
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(file.readBytes()))
    }

    @Test fun fearowReplaysBothShieldsAndTwoHpSteps() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "fearow-replay.odxmatch.zip")
        org.junit.Assume.assumeTrue("Copy the recorded match to the isolated test device", file.isFile)
        val hash = ReplayRetainedAudioRecovery.sha(file.readBytes())
        val archive = java.util.zip.ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
        val model = MatchReplayModel(archive)
        val go = requireNotNull(model.matchStartNanos)
        val charges = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Brutal Swing" in it.label }
        assertEquals(3, charges.size)
        val contacts = charges.take(2).map { charge ->
            (charge.atNanos..(charge.atNanos + 2_000_000_000L) step 25_000_000L).first {
                val shield = model.sceneAt(it).protectShield
                shield?.defendingSide == "OPPONENT" && shield.nanosSinceImpact in 0L..100_000_000L
            }
        }
        var cursor by mutableLongStateOf(contacts.first())
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp)) {
                ReplayBattlefield(model.sceneAt(cursor), cursor, context)
            }
        }
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        shield.assertIsDisplayed()
        compose.runOnIdle { cursor = contacts.last() }
        shield.assertIsDisplayed()
        compose.runOnIdle { cursor = charges.last().atNanos + 500_000_000L }
        shield.assertDoesNotExist()
        val steps = model.eventMarkers.filter { it.atNanos in go..(go + 8_000_000_000L) && it.label.startsWith("HP step") }
        assertEquals(2, steps.size)
        val hp = compose.onNodeWithContentDescription("Opponent Fearow HP")
        for ((step, percent) in steps.zip(listOf(86, 70))) {
            compose.runOnIdle { cursor = step.atNanos }
            hp.assertIsDisplayed().assert(SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "Estimated $percent percent between HP readings",
            ))
        }
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(file.readBytes()))
    }

    @Test fun shieldPassesBehindTurtonatorAndInFrontOfVaporeon() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = MatchReplayModel(MatchArchive(matchId = "depth", articles = emptyList())).sceneAt(0)
            .copy(player = ReplayCombatant("Turtonator", 776, 0), opponent = ReplayCombatant("Vaporeon", 134, 0))
        var shield by mutableStateOf<ReplayProtectShield?>(null)
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp).testTag("field")) {
                ReplayBattlefield(base.copy(protectShield = shield), 1, context)
            }
        }
        val field = compose.onNodeWithTag("field")
        for ((side, label) in listOf("PLAYER" to "Player", "OPPONENT" to "Opponent")) {
            compose.runOnIdle { shield = ReplayProtectShield(side, 0) }
            val barrier = compose.onNodeWithContentDescription("$label Protect Shield")
            val area = barrier.fetchSemanticsNode().boundsInRoot.translate(-field.fetchSemanticsNode().boundsInRoot.topLeft)
            compose.runOnIdle { shield = null }
            // Wait for the bundled sprite image to decode. Sample flat patches of its
            // red or blue artwork inside the shield, avoiding translucent edge pixels.
            var spritePixels = emptyList<Pair<Int, Int>>()
            var plain = field.captureToImage().asAndroidBitmap()
            compose.waitUntil(5_000) {
                plain = field.captureToImage().asAndroidBitmap()
                spritePixels = buildList {
                    for (y in area.top.toInt() + 3 until area.bottom.toInt() - 3 step 3) {
                        for (x in area.left.toInt() + 3 until area.right.toInt() - 3 step 3) {
                            val color = plain.getPixel(x, y)
                            val red = android.graphics.Color.red(color)
                            val blue = android.graphics.Color.blue(color)
                            val green = android.graphics.Color.green(color)
                            val onSprite = if (side == "PLAYER") red > green + 35 && red > blue + 35
                                else blue > red + 35 && blue > green
                            if (onSprite && plain.getPixel(x - 2, y) == color && plain.getPixel(x + 2, y) == color) {
                                add(x to y)
                            }
                        }
                    }
                }
                spritePixels.size >= 20
            }
            compose.runOnIdle { shield = ReplayProtectShield(side, 0) }
            val layered = field.captureToImage().asAndroidBitmap()
            val covered = spritePixels.count { (x, y) -> plain.getPixel(x, y) != layered.getPixel(x, y) }
            if (side == "PLAYER") assertEquals("Shield painted over the player's sprite", 0, covered)
            else assertTrue("Shield did not overlap the opponent's sprite", covered >= 10)
        }
    }

    @Test fun approachingGlyphPassesBehindNearShieldAndOverFarShield() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = MatchReplayModel(MatchArchive(matchId = "layers", articles = emptyList())).sceneAt(0)
        var playerDefends by mutableStateOf(true)
        var showProjectile by mutableStateOf(false)
        compose.setContent {
            val attack = ReplayChargedMoveAction(if (playerDefends) "OPPONENT" else "PLAYER",
                "Water Pulse", 0, .98f, type = PokemonType.WATER, hitsProtectShield = true)
            Box(Modifier.size(330.dp, 450.dp).testTag("field")) {
                ReplayBattlefield(base.copy(protectShield = ReplayProtectShield(
                    if (playerDefends) "PLAYER" else "OPPONENT", -1),
                    chargedMoveActions = if (showProjectile) listOf(attack) else emptyList()), 1, context)
            }
        }
        val field = compose.onNodeWithTag("field")
        for (near in listOf(true, false)) {
            compose.runOnIdle { playerDefends = near; showProjectile = false }
            val label = if (near) "Player" else "Opponent"
            val bounds = compose.onNodeWithContentDescription("$label Protect Shield")
                .fetchSemanticsNode().boundsInRoot.translate(-field.fetchSemanticsNode().boundsInRoot.topLeft)
            val before = field.captureToImage().asAndroidBitmap()
            compose.runOnIdle { showProjectile = true }
            val after = field.captureToImage().asAndroidBitmap()
            // Inside the opaque center Droidball only the nearer layer can paint a pixel.
            val radius = (bounds.width * .08f).toInt()
            var differences = 0
            for (y in -radius..radius) for (x in -radius..radius) {
                if (x * x + y * y > radius * radius) continue
                val px = bounds.center.x.toInt() + x
                val py = bounds.center.y.toInt() + y
                if (before.getPixel(px, py) != after.getPixel(px, py)) differences++
            }
            if (near) assertEquals("Incoming glyph covered the player shield", 0, differences)
            else assertTrue("Outgoing glyph should cover the opponent shield", differences > 0)
        }
    }

    @Test fun chargeMeetsDroidballOnEitherSide() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = MatchReplayModel(MatchArchive(matchId = "shield", articles = emptyList())).sceneAt(0)
            .copy(player = ReplayCombatant("Turtonator", 776, 0), opponent = ReplayCombatant("Vaporeon", 134, 0))
        var attacker by mutableStateOf("OPPONENT")
        var blocked by mutableStateOf(true)
        compose.setContent {
            val defender = if (attacker == "PLAYER") "OPPONENT" else "PLAYER"
            val action = ReplayChargedMoveAction(attacker, "Water Pulse", 0, 1f,
                type = PokemonType.WATER, hitsProtectShield = blocked)
            Box(Modifier.size(330.dp, 450.dp).testTag("battlefield")) {
                ReplayBattlefield(base.copy(chargedMoveActions = listOf(action),
                    protectShield = if (blocked) ReplayProtectShield(defender, 0) else null), 1, context)
            }
        }
        for ((side, label) in listOf("OPPONENT" to "Player", "PLAYER" to "Opponent")) {
            compose.runOnIdle { attacker = side }
            val shield = compose.onNodeWithContentDescription("$label Protect Shield")
            shield.assertIsDisplayed()
            val center = shield.fetchSemanticsNode().boundsInRoot.center
            val contact = compose.onNodeWithContentDescription("Charged move projectile")
                .fetchSemanticsNode().boundsInRoot.center
            assertEquals(center.x, contact.x, 2f)
            assertEquals(center.y, contact.y, 2f)
            val stage = compose.onNodeWithTag("battlefield")
            assertEquals(side == "OPPONENT", center.x < stage.fetchSemanticsNode().boundsInRoot.center.x)
            File(context.cacheDir, "replay-protect-shield-$side.png").outputStream().use {
                stage.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.runOnIdle { blocked = false }
        compose.onNodeWithContentDescription("Opponent Protect Shield").assertDoesNotExist()
    }
}
