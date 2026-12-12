package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.PairedReplayEvidenceBuilder
import com.example.overdex.battle.replay.PairedReplayProjection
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedGalladeJumpluffReplacementDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun standaloneBallAndHpAreVisibleOnTheirRecordedFrames() = renderReplacement(paired = false)

    @Test fun pairedBallAndHpAreVisibleOnTheirRecordedFrames() = renderReplacement(paired = true)

    private fun renderReplacement(paired: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frames = File(context.cacheDir, "charge-review")
        val pixel = File(frames, "pixel.zip")
        val moon = File(frames, "moon.zip")
        val cries = File(frames, "pixel-aerial-ace-cries.json")
        val entrance = File(frames, "nov22-pixel-shadow-ball-entrance.json")
        assumeTrue("The November 22 originals and retained audio fixtures are required",
            listOf(pixel, cries, entrance).all { it.isFile } && (!paired || moon.isFile))
        fun read(file: File) = file.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val archive = read(pixel)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        requireNotNull(review.opponentFaintReplacements.singleOrNull())
        requireNotNull(review.fastMoveEffects.singleOrNull { it.useArticleId == INCINERATE_USE }?.recipientHp)
        requireNotNull(review.fastMoveEffects.singleOrNull { it.useArticleId == SECOND_INCINERATE_USE }?.peerMatchId)
        assertEquals(2, review.fastMoveReceptions.count { it.move == "Fairy Wind" })
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val terminalAudio = Json.decodeFromString<ReplayAudioRecovery>(cries.readText())
        val entranceAudio = Json.decodeFromString<ReplayAudioRecovery>(entrance.readText())
        val solo = MatchReplayModel(archive, videoReview = review,
            speciesIdsByName = mapOf("Jumpluff" to 189, "Gallade" to 475, "Golbat" to 42, "Gourgeist" to 711),
            audioRecovery = terminalAudio.copy(entranceSounds = entranceAudio.entranceSounds),
            fastMovesBySpeciesName = mapOf("Jumpluff" to listOf(Move("Fairy Wind", PokemonType.FAIRY, 3, 9, true, 2))),
            shieldImpactReadings = listOf(ReplayShieldImpactReading(incoming.shieldCropArticleId, true)),
            chargedMovesBySpeciesName = mapOf(
                "Gourgeist (Average)" to listOf(Move("Shadow Ball", PokemonType.GHOST, 100, 50, false),
                    Move("Seed Bomb", PokemonType.GRASS, 55, 40, false)),
                "Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 60, 45, false),
                    Move("Energy Ball", PokemonType.GRASS, 80, 45, false)),
            ))
        val pair = if (paired) {
            val other = read(moon)
            PairedReplayEvidenceBuilder.build(archive, other, PairedReplayEvidenceBuilder.proposedAnchors(archive, other))
        } else null
        val model = pair?.let(solo::pairedWith) ?: solo
        val projection = pair?.let {
            PairedReplayProjection(archive.matchId, requireNotNull(model.matchStartNanos), it, model = model)
        }
        val cursor = mutableLongStateOf(at(LAST_GALLADE))
        val omitBall = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val source = cursor.longValue
            val original = model.sceneAt(source)
            val scene = projection?.apply(original, source) ?: original
            val rendered = if (!omitBall.value) scene else scene.copy(
                reviewedOpponentReplacement = scene.reviewedOpponentReplacement?.copy(ball = null),
                opponentSwitchArtwork = scene.opponentSwitchArtwork?.let { artwork ->
                    artwork.copy(pose = artwork.pose?.copy(ballProgress = null))
                },
            )
            ReplayBattlefield(rendered, source, context, preparedArt = art)
        }

        fun seek(pts: Long) = compose.runOnIdle { cursor.longValue = at(pts) }
        fun capture(name: String): Bitmap = compose.onRoot().captureToImage().asAndroidBitmap().also { image ->
            val mode = if (paired) "paired" else "standalone"
            File(frames, "gallade-jumpluff-$mode-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val gallade = compose.onNode(hasContentDescription("Gallade") or hasContentDescription("Gallade, fainted"))
        val jumpluff = compose.onNodeWithContentDescription("Jumpluff")
        val galladeHp = compose.onNodeWithContentDescription("Opponent Gallade HP")
        val jumpluffHp = compose.onNodeWithContentDescription("Opponent Jumpluff HP")
        val gourgeist = compose.onNodeWithContentDescription("Gourgeist")
        val gourgeistHp = compose.onNodeWithContentDescription("Player Gourgeist HP")
        val timer = compose.onNodeWithContentDescription("Decision timer:", substring = true)
        val viewport = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true)
        val departure = compose.onNodeWithContentDescription("Opponent departure burst")
        val ball = compose.onNodeWithContentDescription("Opponent send-in Poké Ball")
        val light = compose.onNodeWithContentDescription("Opponent send-in light")
        val incinerate = compose.onNodeWithContentDescription("PLAYER Incinerate projectile", useUnmergedTree = true)
        val fairyWind = compose.onNodeWithContentDescription("OPPONENT Fairy Wind projectile", useUnmergedTree = true)
        val flyingFire = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "In flight")
        val contactFire = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Fire at recipient")
        val impact = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Impact")
        val nearHpAfterSecondWind = SemanticsMatcher("32 percent near HP") { node ->
            node.config.getOrNull(SemanticsProperties.StateDescription)?.contains("32 percent") == true
        }
        val farHpAfterBlock = SemanticsMatcher("71 percent far HP") { node ->
            node.config.getOrNull(SemanticsProperties.StateDescription)?.contains("71 percent") == true
        }
        val farShield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        val nearShield = compose.onNodeWithContentDescription("Player Protect Shield")
        fun bodyBounds(): Rect {
            jumpluff.assertIsDisplayed()
            return jumpluff.fetchSemanticsNode().boundsInRoot
        }
        fun assertHpCenter(centerX: Float, centerY: Float, arenaAlignment: Float = 0f): Rect {
            val field = viewport.fetchSemanticsNode().boundsInRoot
            val hp = jumpluffHp.fetchSemanticsNode().boundsInRoot
            val ordinaryY = .5f - 89.5f * context.resources.displayMetrics.density / field.height
            val expectedX = centerX + (.68f - .6397059f) * arenaAlignment
            val expectedY = centerY + (ordinaryY - .4427817f) * arenaAlignment
            assertEquals(expectedX, (hp.center.x - field.left) / field.width, 2f / field.width)
            assertEquals(expectedY, (hp.center.y - field.top) / field.height, 2f / field.height)
            assertTrue(hp.left >= field.left && hp.right <= field.right && hp.top >= field.top && hp.bottom <= field.bottom)
            return hp
        }
        fun hpColors(node: SemanticsNodeInteraction): List<Int> {
            val bar = node.captureToImage().asAndroidBitmap()
            return try {
                List(bar.width) { column -> bar.getPixel(column, bar.height / 2) }
            } finally {
                bar.recycle()
            }
        }
        fun jumpluffHpColors() = hpColors(jumpluffHp)
        fun List<Int>.orangeColumns() = count { Color.red(it) >= 240 && Color.green(it) in 130..180 && Color.blue(it) <= 30 }
        fun List<Int>.greenColumns() = count { Color.green(it) >= 170 && Color.green(it) - Color.red(it) > 80 }
        fun List<Int>.yellowColumns() = count { Color.red(it) >= 230 && Color.green(it) >= 195 && Color.blue(it) in 42..130 }
        fun List<Int>.interiorOrangeColumns() = subList(size / 10, size * 9 / 10).orangeColumns()

        seek(COUNT_BEFORE)
        compose.onNodeWithContentDescription("Opponent: 2 of 3 Pokémon remaining", substring = true).assertIsDisplayed()
        seek(COUNT_DROPS)
        compose.onNodeWithContentDescription("Opponent: 1 of 3 Pokémon remaining", substring = true).assertIsDisplayed()
        gallade.assertIsDisplayed()
        capture("count-drop").recycle()
        seek(LAST_GALLADE)
        gallade.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        capture("last-gallade").recycle()
        seek(GALLADE_BLOOM)
        gallade.assertDoesNotExist()
        departure.assertIsDisplayed()
        capture("departure").recycle()
        seek(OLD_EMPTY_HP)
        gallade.assertDoesNotExist()
        galladeHp.assertIsDisplayed()
        jumpluffHp.assertDoesNotExist()
        capture("old-empty-hp").recycle()
        seek(EMPTY_FIELD)
        gallade.assertDoesNotExist()
        jumpluff.assertDoesNotExist()
        ball.assertDoesNotExist()
        capture("empty-field").recycle()

        seek(BALL_FLIGHT)
        gallade.assertDoesNotExist()
        jumpluff.assertDoesNotExist()
        galladeHp.assertDoesNotExist()
        jumpluffHp.assertDoesNotExist()
        ball.assertIsDisplayed()
        gourgeist.assertDoesNotExist()
        gourgeistHp.assertIsDisplayed()
        timer.assertDoesNotExist()
        val inFlight = capture("ball-flight")
        compose.runOnIdle { omitBall.value = true }
        ball.assertDoesNotExist()
        val fieldOnly = capture("ball-flight-without-ball")
        assertFalse("The ball changes the pixels of the empty field", inFlight.sameAs(fieldOnly))
        fieldOnly.recycle()
        compose.runOnIdle { omitBall.value = false }
        seek(BALL_CLEAR)
        ball.assertDoesNotExist()
        jumpluff.assertDoesNotExist()

        seek(FIRST_JUMPLUFF)
        gallade.assertDoesNotExist()
        jumpluff.assertIsDisplayed()
        jumpluffHp.assertDoesNotExist()
        timer.assertDoesNotExist()
        val beginning = bodyBounds()
        capture("first-jumpluff").recycle()
        seek(FIRST_HP)
        jumpluff.assertIsDisplayed()
        jumpluffHp.assertIsDisplayed()
        galladeHp.assertDoesNotExist()
        val hp = jumpluffHp.captureToImage().asAndroidBitmap()
        try {
            assertTrue("The new outline contains the green living HP fill", (0 until hp.width).any { x ->
                val pixelColor = hp.getPixel(x, hp.height / 2)
                Color.green(pixelColor) > 170 && Color.green(pixelColor) - Color.red(pixelColor) > 80
            })
        } finally {
            hp.recycle()
        }
        val duringEntry = capture("first-new-hp")
        seek(FULL_GROWTH)
        val full = bodyBounds()
        assertTrue("Jumpluff has visibly grown by the clear full-body frame", full.width > beginning.width * 1.25f)
        gourgeist.assertDoesNotExist()
        gourgeistHp.assertIsDisplayed()
        timer.assertDoesNotExist()
        capture("full-growth").recycle()
        seek(LIGHT_LINGERS)
        jumpluffHp.assertIsDisplayed()
        light.assertIsDisplayed()
        capture("feet-light").recycle()
        seek(LIGHT_CLEAR)
        jumpluff.assertIsDisplayed()
        light.assertDoesNotExist()
        capture("feet-light-cleared").recycle()

        seek(FIRST_INCINERATE - 1)
        incinerate.assertDoesNotExist()
        seek(FIRST_INCINERATE)
        incinerate.assertIsDisplayed().assert(flyingFire)
        gourgeist.assertDoesNotExist()
        capture("first-incinerate-fire").recycle()
        seek(PLAYER_LAST_ABSENT)
        gourgeist.assertDoesNotExist()
        gourgeistHp.assertIsDisplayed()
        seek(PLAYER_FIRST_FRINGE)
        gourgeist.assertIsDisplayed()
        capture("first-gourgeist-fringe").recycle()
        seek(CENTERED_COMBAT)
        val centered = bodyBounds()
        val field = viewport.fetchSemanticsNode().boundsInRoot
        assertEquals("Jumpluff stays full-size when ordinary attacks resume", full.width, centered.width, field.width * .04f)
        val centeredHp = assertHpCenter(.5009191f, .5083627f)
        timer.assertDoesNotExist()
        incinerate.assertIsDisplayed().assert(contactFire)
        capture("centered-combat").recycle()
        seek(PLAYER_BACK_IN_FRAME)
        gourgeist.assertIsDisplayed()
        gourgeistHp.assertIsDisplayed()
        seek(PAN_MIDDLE)
        val moving = bodyBounds()
        assertTrue("Jumpluff begins the measured rightward pan", moving.center.x - centered.center.x > field.width * .035f)
        assertEquals("The pan narrows Jumpluff's close-up", .85f, moving.width / centered.width, .055f)
        val midAlignment = (PAN_MIDDLE - PLAYER_BACK_IN_FRAME).toFloat() / (RIGHT_SLOT - PLAYER_BACK_IN_FRAME)
        val movingHp = assertHpCenter(.5597426f, .4784331f, midAlignment)
        assertTrue(movingHp.center.x > centeredHp.center.x && movingHp.center.y < centeredHp.center.y)
        incinerate.assertIsDisplayed().assert(contactFire)
        val panning = capture("pan-right")
        seek(RIGHT_SLOT)
        val returned = bodyBounds()
        assertTrue("Jumpluff continues moving to the ordinary slot", returned.center.x - moving.center.x > field.width * .04f)
        assertEquals("The wide battle view restores ordinary sprite size", .70f, returned.width / centered.width, .045f)
        val returnedHp = assertHpCenter(.6406250f, .4427817f, arenaAlignment = 1f)
        assertTrue(returnedHp.center.x > movingHp.center.x && returnedHp.center.y < movingHp.center.y)
        assertEquals("The sprite and HP bar follow the same horizontal camera travel",
            returnedHp.center.x - centeredHp.center.x, returned.center.x - centered.center.x, field.width * .025f)
        gourgeist.assertIsDisplayed()
        capture("right-slot").recycle()

        seek(WIDE_RELEASE - 1_000_000L)
        val beforeRelease = bodyBounds()
        val hpBeforeRelease = jumpluffHp.fetchSemanticsNode().boundsInRoot
        capture("before-wide-release").recycle()
        seek(WIDE_RELEASE + 1_000_000L)
        val afterRelease = bodyBounds()
        val hpAfterRelease = jumpluffHp.fetchSemanticsNode().boundsInRoot
        assertEquals(beforeRelease.width, afterRelease.width, field.width * .02f)
        assertEquals(beforeRelease.center.x, afterRelease.center.x, field.width * .02f)
        assertEquals(beforeRelease.center.y, afterRelease.center.y, field.height * .02f)
        assertEquals(hpBeforeRelease.center.x, hpAfterRelease.center.x, field.width * .012f)
        assertEquals(hpBeforeRelease.center.y, hpAfterRelease.center.y, field.height * .012f)
        capture("after-wide-release").recycle()

        seek(INCINERATE_HP_ON - 1)
        val beforeTrail = jumpluffHpColors()
        assertEquals(0, beforeTrail.orangeColumns())
        assertTrue(beforeTrail.greenColumns() > beforeTrail.size / 2)
        seek(INCINERATE_HP_ON)
        val withTrail = jumpluffHpColors()
        assertTrue(withTrail.orangeColumns() >= 4)
        assertTrue(withTrail.greenColumns() > withTrail.orangeColumns())
        assertTrue(withTrail.greenColumns() < beforeTrail.greenColumns())
        val firstTrail = capture("incinerate-hp-trail")
        seek(INCINERATE_CLEAR)
        incinerate.assertDoesNotExist()
        assertTrue(jumpluffHpColors().orangeColumns() > 0)
        capture("incinerate-cleared").recycle()
        seek(PIXEL_HP_FRAME)
        val lateTrailColumns = jumpluffHpColors().orangeColumns()
        assertTrue(lateTrailColumns in 1 until withTrail.orangeColumns())
        capture("incinerate-hp-at-archived-read").recycle()
        seek(INCINERATE_HP_CLEAR)
        val settledBar = jumpluffHpColors()
        assertEquals(0, settledBar.orangeColumns())
        assertTrue(settledBar.greenColumns() > settledBar.size / 2)
        capture("incinerate-hp-cleared").recycle()
        seek(INCINERATE_HP_CLEAR + 180_000_000L)
        assertEquals(0, jumpluffHpColors().orangeColumns())

        seek(FIRST_FAIRY_WIND_BEFORE)
        compose.onNode(hasContentDescription("OPPONENT Fairy Wind projectile") and impact, useUnmergedTree = true)
            .assertDoesNotExist()
        val beforeFirstWind = hpColors(gourgeistHp)
        seek(FIRST_FAIRY_WIND_ON)
        fairyWind.assertIsDisplayed().assert(impact)
        val firstWindBar = hpColors(gourgeistHp)
        assertTrue(firstWindBar.yellowColumns() in 1 until beforeFirstWind.yellowColumns())
        assertTrue(firstWindBar.interiorOrangeColumns() > 0)
        val firstWind = capture("first-fairy-wind-native-impact")
        if (paired) {
            seek(SECOND_INCINERATE_FIRE_ON - 1)
            incinerate.assertDoesNotExist()
            seek(SECOND_INCINERATE_FIRE_ON)
            incinerate.assertIsDisplayed().assert(flyingFire)
            capture("second-incinerate-launch").recycle()
            seek(SECOND_INCINERATE_CONTACT)
            incinerate.assertIsDisplayed().assert(contactFire)
            val secondContact = capture("second-incinerate-contact")
            val beforeSecondTrail = jumpluffHp.fetchSemanticsNode().boundsInRoot
            seek(SECOND_HP_ON - 1)
            assertEquals(0, jumpluffHpColors().orangeColumns())
            seek(SECOND_HP_ON)
            incinerate.assertIsDisplayed().assert(contactFire)
            fairyWind.assertIsDisplayed()
            val secondTrail = jumpluffHpColors()
            val atSecondTrail = jumpluffHp.fetchSemanticsNode().boundsInRoot
            assertEquals(beforeSecondTrail.center.x, atSecondTrail.center.x, field.width * .01f)
            assertEquals(beforeSecondTrail.center.y, atSecondTrail.center.y, field.height * .01f)
            assertTrue(secondTrail.orangeColumns() >= 4)
            assertTrue(secondTrail.greenColumns() > secondTrail.orangeColumns())
            capture("second-incinerate-trail").recycle()

            seek(SECOND_FAIRY_WIND_BEFORE)
            val beforeSecondWind = hpColors(gourgeistHp)
            seek(SECOND_FAIRY_WIND_ON)
            fairyWind.assertIsDisplayed().assert(impact)
            incinerate.assertIsDisplayed().assert(contactFire)
            val secondWindBar = hpColors(gourgeistHp)
            assertTrue(secondWindBar.yellowColumns() in 1 until beforeSecondWind.yellowColumns())
            assertTrue(secondWindBar.interiorOrangeColumns() > 0)
            val secondWind = capture("second-fairy-wind-native-impact")
            seek(SECOND_INCINERATE_FIRE_CLEAR)
            incinerate.assertDoesNotExist()
            assertTrue(jumpluffHpColors().orangeColumns() > 0)
            capture("second-incinerate-fire-cleared").recycle()
            seek(SECOND_PAIRED_RECEIPT)
            incinerate.assertDoesNotExist()
            fairyWind.assertDoesNotExist()
            gourgeist.assertIsDisplayed()
            jumpluff.assertIsDisplayed()
            capture("fairy-wind-no-archived-afterimage").recycle()
            seek(SHADOW_BALL_CUE - 1)
            incinerate.assertDoesNotExist()
            fairyWind.assertDoesNotExist()
            seek(NEAR_BAR_GLARE)
            val glareBar = hpColors(gourgeistHp)
            assertTrue(glareBar.yellowColumns() > 0)
            assertEquals(0, glareBar.interiorOrangeColumns())
            seek(NEAR_BAR_AFTER_GLARE)
            gourgeistHp.assertIsDisplayed()
            val unpannedNearBar = gourgeistHp.fetchSemanticsNode().boundsInRoot
            seek(SECOND_HP_LAST_WHOLE)
            jumpluffHp.assertIsDisplayed()
            capture("second-incinerate-hp-into-charge-pan").recycle()
            seek(LAST_BOTH_WHOLE_BARS)
            jumpluffHp.assertIsDisplayed()
            gourgeistHp.assertIsDisplayed()
            val pannedNearBar = gourgeistHp.fetchSemanticsNode().boundsInRoot
            assertEquals(.65073529f - .20588235f, (pannedNearBar.center.x - unpannedNearBar.center.x) / field.width, .02f)
            seek(BOTH_HP_OUT_OF_FRAME)
            jumpluffHp.assertDoesNotExist()
            gourgeistHp.assertDoesNotExist()
            seek(SECOND_HP_OUT_OF_FRAME)
            jumpluffHp.assertDoesNotExist()
            capture("opponent-hp-out-of-charge-frame").recycle()
            seek(SECOND_FAIRY_WIND_ON)
            fairyWind.assertIsDisplayed().assert(impact)
            val rewoundSecondWind = capture("rewound-second-fairy-wind-impact")
            assertSameRenderedFrame(secondWind, rewoundSecondWind)
            secondWind.recycle()
            rewoundSecondWind.recycle()
            seek(SECOND_INCINERATE_CONTACT)
            incinerate.assertIsDisplayed().assert(contactFire)
            val rewoundContact = capture("rewound-second-incinerate-contact")
            assertSameRenderedFrame(secondContact, rewoundContact)
            secondContact.recycle()
            rewoundContact.recycle()
        } else {
            seek(SECOND_INCINERATE_CONTACT)
            compose.onNode(hasContentDescription("PLAYER Incinerate projectile") and contactFire, useUnmergedTree = true)
                .assertDoesNotExist()
            seek(SECOND_HP_ON)
            assertEquals(0, jumpluffHpColors().orangeColumns())
            capture("second-incinerate-local-evidence").recycle()
            seek(SECOND_FAIRY_WIND_ON)
            compose.onNode(hasContentDescription("OPPONENT Fairy Wind projectile") and impact, useUnmergedTree = true)
                .assertDoesNotExist()
        }
        seek(NEAR_BAR_FIRST_RETURN - 1)
        gourgeistHp.assertDoesNotExist()
        seek(NEAR_BAR_FIRST_RETURN)
        gourgeistHp.assertIsDisplayed().assert(nearHpAfterSecondWind)
        val centeredReturn = gourgeistHp.fetchSemanticsNode().boundsInRoot
        capture("near-hp-first-return").recycle()
        seek(FAR_BAR_FIRST_RETURN - 1)
        jumpluffHp.assertDoesNotExist()
        seek(FAR_BAR_FIRST_RETURN)
        jumpluffHp.assertIsDisplayed().assert(farHpAfterBlock)
        jumpluff.assertDoesNotExist()
        gourgeistHp.assertIsDisplayed().assert(nearHpAfterSecondWind)
        farShield.assertDoesNotExist()
        val farReturn = jumpluffHp.fetchSemanticsNode().boundsInRoot
        capture("far-hp-first-return").recycle()
        seek(NEAR_BAR_LAST_WHOLE)
        gourgeistHp.assertIsDisplayed().assert(nearHpAfterSecondWind)
        gourgeist.assertDoesNotExist()
        val leftReturn = gourgeistHp.fetchSemanticsNode().boundsInRoot
        assertEquals(.5f - .20404412f, (centeredReturn.center.x - leftReturn.center.x) / field.width, .02f)
        assertEquals(.65096831f - .53785211f, (leftReturn.center.y - centeredReturn.center.y) / field.height, .02f)
        capture("near-hp-last-whole").recycle()
        seek(NEAR_BAR_SECOND_ABSENCE)
        gourgeistHp.assertDoesNotExist()
        jumpluffHp.assertIsDisplayed().assert(farHpAfterBlock)
        capture("near-hp-first-absent").recycle()
        seek(FAR_SHIELD_FIRST_VISIBLE)
        val farShieldBar = jumpluffHp.fetchSemanticsNode().boundsInRoot
        assertEquals(.65140845f - .54621479f, (farReturn.center.y - farShieldBar.center.y) / field.height, .012f)
        gourgeistHp.assertDoesNotExist()
        jumpluff.assertDoesNotExist()
        farShield.assertIsDisplayed()
        nearShield.assertDoesNotExist()
        capture("far-hp-at-shield").recycle()
        seek(FAR_SHIELD_CONTACT)
        farShield.assertIsDisplayed()
        nearShield.assertDoesNotExist()
        jumpluffHp.assertIsDisplayed().assert(farHpAfterBlock)
        val farContact = jumpluffHp.fetchSemanticsNode().boundsInRoot
        val contactColors = jumpluffHpColors()
        assertTrue(contactColors.greenColumns() > contactColors.size / 2)
        assertEquals(0, contactColors.interiorOrangeColumns())
        val contactFrame = capture("far-hp-at-contact")
        seek(NEAR_BAR_SECOND_RETURN - 1)
        gourgeistHp.assertDoesNotExist()
        seek(NEAR_BAR_SECOND_RETURN)
        gourgeistHp.assertIsDisplayed().assert(nearHpAfterSecondWind)
        gourgeist.assertDoesNotExist()
        val barBeforeBody = gourgeistHp.fetchSemanticsNode().boundsInRoot
        assertEquals(leftReturn.center.x, barBeforeBody.center.x, field.width * .012f)
        assertEquals(leftReturn.center.y, barBeforeBody.center.y, field.height * .012f)
        capture("near-hp-second-return").recycle()
        seek(FAR_BAR_BEFORE_PROMPT)
        jumpluffHp.assertIsDisplayed().assert(farHpAfterBlock)
        val farBeforePrompt = jumpluffHp.fetchSemanticsNode().boundsInRoot
        assertEquals(.63786765f - .50183824f, (farBeforePrompt.center.x - farContact.center.x) / field.width, .012f)
        farShield.assertDoesNotExist()
        capture("far-hp-pre-prompt").recycle()
        seek(FAR_SHIELD_CONTACT)
        assertEquals(farContact, jumpluffHp.fetchSemanticsNode().boundsInRoot)
        val rewoundContact = capture("rewound-far-hp-at-contact")
        assertSameRenderedFrame(contactFrame, rewoundContact)
        contactFrame.recycle()
        rewoundContact.recycle()
        seek(FAR_BAR_FIRST_RETURN)
        assertEquals(farReturn, jumpluffHp.fetchSemanticsNode().boundsInRoot)
        farShield.assertDoesNotExist()
        seek(NEAR_BAR_FIRST_RETURN)
        gourgeistHp.assertIsDisplayed().assert(nearHpAfterSecondWind)
        assertEquals(centeredReturn, gourgeistHp.fetchSemanticsNode().boundsInRoot)
        seek(FIRST_FAIRY_WIND_ON)
        fairyWind.assertIsDisplayed().assert(impact)
        val rewoundFirstWind = capture("rewound-first-fairy-wind-impact")
        assertSameRenderedFrame(firstWind, rewoundFirstWind)
        firstWind.recycle()
        rewoundFirstWind.recycle()
        seek(INCINERATE_HP_ON)
        val rewoundTrail = capture("rewound-incinerate-hp-trail")
        assertEquals(withTrail, jumpluffHpColors())
        assertSameRenderedFrame(firstTrail, rewoundTrail)
        firstTrail.recycle()
        rewoundTrail.recycle()

        seek(PAN_MIDDLE)
        incinerate.assertIsDisplayed().assert(contactFire)
        val rewoundPan = capture("rewound-pan-right")
        assertEquals(moving, bodyBounds())
        assertSameRenderedFrame(panning, rewoundPan)
        panning.recycle()
        rewoundPan.recycle()

        seek(FIRST_HP)
        val rewoundHp = capture("rewound-first-new-hp")
        assertSameRenderedFrame(duringEntry, rewoundHp)
        duringEntry.recycle()
        rewoundHp.recycle()
        seek(BALL_FLIGHT)
        val rewoundBall = capture("rewound-ball-flight")
        assertSameRenderedFrame(inFlight, rewoundBall)
        inFlight.recycle()
        rewoundBall.recycle()
    }

    private fun assertSameRenderedFrame(expected: Bitmap, actual: Bitmap) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        if (expected.sameAs(actual)) return
        // SwiftShader occasionally changes one isolated pixel at a fixed cursor.
        val expectedRow = IntArray(expected.width)
        val actualRow = IntArray(expected.width)
        var differingPixels = 0
        for (y in 0 until expected.height) {
            expected.getPixels(expectedRow, 0, expected.width, 0, y, expected.width, 1)
            actual.getPixels(actualRow, 0, actual.width, 0, y, actual.width, 1)
            for (x in expectedRow.indices) {
                if (expectedRow[x] != actualRow[x]) {
                    differingPixels++
                    assertTrue("Rendered frame changed at ($x, $y)", differingPixels <= 2)
                }
            }
        }
    }

    private companion object {
        const val COUNT_BEFORE = 92_942_844_444L
        const val COUNT_DROPS = 92_967_888_888L
        const val LAST_GALLADE = 93_337_900_000L
        const val GALLADE_BLOOM = 93_361_466_666L
        const val OLD_EMPTY_HP = 93_529_622_222L
        const val EMPTY_FIELD = 93_569_622_222L
        const val BALL_FLIGHT = 95_003_266_666L
        const val BALL_CLEAR = 95_078_800_000L
        const val FIRST_JUMPLUFF = 95_377_677_777L
        const val FIRST_HP = 95_505_088_888L
        const val FULL_GROWTH = 95_692_688_888L
        const val LIGHT_LINGERS = 96_102_877_777L
        const val LIGHT_CLEAR = 96_151_900_000L
        const val FIRST_INCINERATE = 96_173_622_222L
        const val PLAYER_LAST_ABSENT = 96_233_922_222L
        const val PLAYER_FIRST_FRINGE = 96_262_844_444L
        const val CENTERED_COMBAT = 96_316_433_333L
        const val PLAYER_BACK_IN_FRAME = 96_426_644_444L
        const val PAN_MIDDLE = 96_580_444_444L
        const val RIGHT_SLOT = 96_763_244_444L
        const val WIDE_RELEASE = 96_910_555_555L
        const val INCINERATE_HP_ON = 97_598_355_555L
        const val INCINERATE_CLEAR = 97_745_033_333L
        const val PIXEL_HP_FRAME = 98_087_300_000L
        const val INCINERATE_HP_CLEAR = 98_496_000_000L
        const val FIRST_FAIRY_WIND_BEFORE = 99_012_144_444L
        const val FIRST_FAIRY_WIND_ON = 99_035_177_777L
        const val SECOND_INCINERATE_FIRE_ON = 98_496_000_000L
        const val SECOND_INCINERATE_CONTACT = 98_696_755_555L
        const val SECOND_FAIRY_WIND_BEFORE = 99_937_488_888L
        const val SECOND_HP_ON = 99_966_133_333L
        const val SECOND_FAIRY_WIND_ON = 99_987_866_666L
        const val SECOND_INCINERATE_FIRE_CLEAR = 100_011_377_777L
        const val SECOND_PAIRED_RECEIPT = 100_516_824_821L
        const val SHADOW_BALL_CUE = 100_552_144_444L
        const val NEAR_BAR_GLARE = 101_030_988_888L
        const val NEAR_BAR_AFTER_GLARE = 101_096_733_333L
        const val SECOND_HP_LAST_WHOLE = 101_206_766_666L
        const val LAST_BOTH_WHOLE_BARS = 101_262_655_555L
        const val BOTH_HP_OUT_OF_FRAME = 101_289_700_000L
        const val SECOND_HP_OUT_OF_FRAME = 101_321_177_777L
        const val NEAR_BAR_FIRST_RETURN = 109_252_322_222L
        const val FAR_BAR_FIRST_RETURN = 110_016_355_555L
        const val NEAR_BAR_LAST_WHOLE = 110_039_900_000L
        const val NEAR_BAR_SECOND_ABSENCE = 110_072_344_444L
        const val FAR_SHIELD_FIRST_VISIBLE = 110_127_177_777L
        const val FAR_SHIELD_CONTACT = 110_931_200_000L
        const val NEAR_BAR_SECOND_RETURN = 112_360_111_111L
        const val FAR_BAR_BEFORE_PROMPT = 113_117_944_444L
        const val INCINERATE_USE = "a5f5d836-ae3c-44d0-9194-e0a6f43d0c39"
        const val SECOND_INCINERATE_USE = "38260c47-a10d-41a7-8d80-43c01b2f46cc"
    }
}
