package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayBlockGlyphTemplate
import com.example.overdex.battle.replay.ReplayChargePose
import com.example.overdex.battle.replay.ReplayEndingAnnouncements
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayRecoveredChargeBannerMethod
import com.example.overdex.battle.replay.ReplayRecoveredChargeBannerReader
import com.example.overdex.battle.replay.REVIEWED_SOURCE_FAST_MOVE
import com.example.overdex.battle.replay.ReplaySendInMaterializationPhase
import com.example.overdex.battle.replay.ReplayShieldImpactReading
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.battle.replay.ReplayVisibleShield
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayArenaChoice
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedDec05MotionDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val frames get() = File(context.cacheDir, "charge-review")

    @Test fun woodlandDragonPulseMovesFromFastPlayThroughReverseQteToTheRecordedBlock() {
        val (model, review) = loadMatch()
        val start = requireNotNull(model.matchStartNanos)
        val charge = review.chargedMoveMotion.single()
        val camera = requireNotNull(charge.camera)
        val wideAt = review.at(camera.moveInVideoNanos - 450_000_000L, start)
        val prepAt = review.at(camera.attackerFramedVideoNanos + 100_000_000L, start)
        val impactAt = review.at(charge.blocked.visibleVideoNanos, start)
        val cursor = mount(model, wideAt, ReplayArenaChoice.WOODLAND_COURT)
        val arena = compose.onNodeWithTag("replay-arena-WOODLAND_COURT", useUnmergedTree = true)
        val player = compose.onNodeWithContentDescription("Turtonator", useUnmergedTree = true)
        val opponent = compose.onNodeWithContentDescription("Cramorant", useUnmergedTree = true)
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield", useUnmergedTree = true)
        fun expectView(phase: String) = arena.assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, phase,
        ))

        frame("woodland-fast-play", cursor, wideAt)
        expectView("WIDE")
        player.assertIsDisplayed()
        opponent.assertIsDisplayed()
        val wideOpponentX = opponent.fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(player.fetchSemanticsNode().boundsInRoot.center.x < wideOpponentX)
        shield.assertDoesNotExist()

        frame("woodland-reverse-qte", cursor, prepAt)
        assertTrue(requireNotNull(model.sceneAt(prepAt).chargeCamera).sourceReviewed)
        expectView("PREPARATION")
        player.assertIsDisplayed()
        val reversePlayer = player.fetchSemanticsNode().boundsInRoot
        assertEquals(arena.fetchSemanticsNode().boundsInRoot.center.x, reversePlayer.center.x, 2f)
        opponent.assertDoesNotExist()
        shield.assertDoesNotExist()

        frame("woodland-swing", cursor, review.at((camera.panVideoNanos + camera.recipientFramedVideoNanos) / 2, start))
        expectView("FLIGHT")
        frame("woodland-impact", cursor, impactAt)
        expectView("IMPACT")
        opponent.assertIsDisplayed()
        player.assertDoesNotExist()
        shield.assertIsDisplayed()
        val receiver = opponent.fetchSemanticsNode().boundsInRoot
        val barrier = shield.fetchSemanticsNode().boundsInRoot
        assertTrue(barrier.center.x < receiver.center.x)
        val field = arena.fetchSemanticsNode().boundsInRoot
        assertTrue(barrier.left > field.left && barrier.right < field.right)
        val hp = compose.onNodeWithContentDescription("Opponent Cramorant HP", useUnmergedTree = true)
        hp.assertIsDisplayed()
        assertEquals(receiver.center.x, hp.fetchSemanticsNode().boundsInRoot.center.x, 2f)
        compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true).assertIsDisplayed()
        assertNull(model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE && charge.chargeArticleId in it.sourceArticleIds
        }.finishingAttribution)

        frame("woodland-return-wide", cursor, review.at(camera.wideVideoNanos, start) + 1)
        expectView("WIDE")
        frame("woodland-impact-rewound", cursor, impactAt)
        assertEquals(receiver, opponent.fetchSemanticsNode().boundsInRoot)
        assertEquals(barrier, shield.fetchSemanticsNode().boundsInRoot)
        frame("woodland-reverse-rewound", cursor, prepAt)
        assertEquals(reversePlayer, player.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun dragonPulseThrowsIntoTheShieldAndReturnsToControls() {
        val (model, review) = loadMatch()
        val start = requireNotNull(model.matchStartNanos)
        val phase = review.chargedMoveMotion.single().interval { review.at(it, start) }
        val cursor = mount(model, phase.preparationAtNanos - 1)
        val held = compose.onNodeWithContentDescription("Charging move")
        val projectile = compose.onNodeWithContentDescription("Charged move projectile")
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        val controls = compose.onNodeWithText("Dragon Pulse")
        held.assertDoesNotExist()
        frame("dragon-preparation", cursor, phase.preparationAtNanos + 30_000_000L)
        held.assertExists()
        shield.assertDoesNotExist()
        controls.assertDoesNotExist()
        frame("dragon-flight", cursor, phase.projectileDepartureAtNanos + 80_000_000L)
        projectile.assertExists()
        shield.assertDoesNotExist()
        val contact = model.sceneAt(phase.contactAtNanos)
        frame("dragon-contact", cursor, phase.contactAtNanos)
        shield.assertExists()
        compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true).assertIsDisplayed()
        frame("dragon-controls", cursor, phase.controlsReturnAtNanos)
        shield.assertDoesNotExist()
        controls.assertExists()
        compose.onNodeWithContentDescription("Player charged move 1: Brutal Swing").assertExists()
        compose.onNodeWithContentDescription("Player charged move 2: Dragon Pulse").assertExists()
        assertTrue(model.sceneAt(cursor.longValue).chargedMoveActions.isEmpty())
        frame("dragon-rewound", cursor, phase.contactAtNanos)
        assertEquals(contact, model.sceneAt(cursor.longValue))
        shield.assertExists()
    }

    @Test fun ordinaryArchivePlacesTheCramorantBarAtTheBlockedFrame() {
        val file = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val model = MatchReplayModel(archive)
        val at = 9_394_910_267_021L
        val wrongSideAt = 9_393_104_100_328L
        val cursor = mount(model, wrongSideAt)
        val hp = compose.onNodeWithContentDescription("Opponent Cramorant HP")
        val measuredHp = compose.onNodeWithTag("replay-reviewed-opponent-hp", useUnmergedTree = true)
        val blocked = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        val playerBlocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        blocked.assertDoesNotExist()
        playerBlocked.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = at - 1 }
        blocked.assertDoesNotExist()
        frame("dec05-archive-block-hp", cursor, at)
        hp.assertIsDisplayed()
        measuredHp.assertIsDisplayed()
        blocked.assertIsDisplayed().assertTextEquals("BLOCKED!")
        playerBlocked.assertDoesNotExist()
        val accepted = model.sceneAt(at)
        val bounds = measuredHp.fetchSemanticsNode().boundsInRoot
        val labelBounds = blocked.fetchSemanticsNode().boundsInRoot
        assertEquals("Cramorant", accepted.opponent?.speciesName)
        assertEquals(.81914896f, requireNotNull(accepted.opponentHp?.filledFraction), .000001f)
        assertEquals(field.left + field.width * .5f, bounds.center.x, 2f)
        assertEquals(field.top + field.height * (780.5f / 1493f), bounds.center.y, 2f)
        assertEquals(field.width * (192f / 672f), bounds.width, 2f)
        assertEquals(field.height * (17f / 1493f), bounds.height, 2f)
        assertEquals(bounds.center.x, labelBounds.center.x, 2f)
        assertEquals(field.height * .004f, bounds.top - labelBounds.bottom, 2f)

        compose.runOnIdle { cursor.longValue = at + 66_000_000L }
        blocked.assertDoesNotExist()
        measuredHp.assertDoesNotExist()
        hp.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = at }
        blocked.assertIsDisplayed()
        measuredHp.assertIsDisplayed()
        assertEquals(bounds, measuredHp.fetchSemanticsNode().boundsInRoot)
        assertEquals(labelBounds, blocked.fetchSemanticsNode().boundsInRoot)
        assertEquals(accepted, model.sceneAt(cursor.longValue))
    }

    @Test fun reviewedCramorantCalloutOutlastsTheShieldAndSeeksBySourceTime() {
        val (model, review) = loadMatch()
        val start = requireNotNull(model.matchStartNanos)
        fun time(pts: Long) = review.at(pts, start)
        val cursor = mount(model, time(74_533_744_444L))
        val blocked = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        val playerBlocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        val playerBody = compose.onNodeWithContentDescription("Turtonator", useUnmergedTree = true)
        val playerHp = compose.onNodeWithContentDescription("Player Turtonator HP")
        val nearRail = compose.onNodeWithTag("replay-reviewed-player-hp", useUnmergedTree = true)
        val farRail = compose.onNodeWithTag("replay-reviewed-opponent-hp", useUnmergedTree = true)
        val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true)

        compose.runOnIdle { cursor.longValue = time(74_163_611_111L) - 1 }
        playerBody.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = time(74_163_611_111L) }
        playerBody.assertDoesNotExist()
        playerHp.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = time(74_267_633_333L) }
        playerHp.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = time(74_533_744_444L) }

        blocked.assertDoesNotExist()
        playerBlocked.assertDoesNotExist()
        val onset = time(74_578_600_000L)
        frame("dec05-reviewed-block-onset", cursor, onset)
        blocked.assertIsDisplayed().assertTextEquals("BLOCKED!")
        playerBlocked.assertDoesNotExist()
        shield.assertIsDisplayed()
        playerBody.assertDoesNotExist()
        playerHp.assertDoesNotExist()
        val expectedOnset = model.sceneAt(onset)
        val onsetBounds = blocked.fetchSemanticsNode().boundsInRoot

        frame("dec05-reviewed-block-after-shield", cursor, time(75_033_233_333L))
        shield.assertDoesNotExist()
        blocked.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = time(75_564_211_111L) }
        playerBody.assertDoesNotExist()
        playerHp.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = time(75_606_711_111L) }
        playerBody.assertIsDisplayed()
        playerHp.assertIsDisplayed()
        val viewport = field.fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.top + viewport.height * .255f, nearRail.fetchSemanticsNode().boundsInRoot.center.y, 2f)
        compose.runOnIdle { cursor.longValue = time(77_501_666_667L) }
        blocked.assertIsDisplayed()
        val farBeforeClear = farRail.fetchSemanticsNode().boundsInRoot
        frame("dec05-reviewed-block-clears", cursor, time(77_561_177_778L))
        blocked.assertDoesNotExist()
        assertEquals(farBeforeClear, farRail.fetchSemanticsNode().boundsInRoot)
        shield.assertDoesNotExist()
        playerBlocked.assertDoesNotExist()

        compose.runOnIdle { cursor.longValue = onset }
        blocked.assertIsDisplayed()
        shield.assertIsDisplayed()
        assertEquals(onsetBounds, blocked.fetchSemanticsNode().boundsInRoot)
        assertEquals(expectedOnset, model.sceneAt(cursor.longValue))
    }

    @Test fun reviewedDiveSeparatesShieldChoiceFromUnshieldedReceptionAndRestoresControls() {
        val (model, review, archive) = loadMatch()
        val start = requireNotNull(model.matchStartNanos)
        val timeFromVideo = review.visualTime(start, review.calibratedClock(archive))
        fun time(pts: Long) = requireNotNull(timeFromVideo(pts))
        val incoming = time(76_348_333_333L)
        val choiceAt = time(77_501_666_667L)
        val previousBlockCleared = time(77_561_177_778L)
        val choiceCleared = time(81_169_166_667L)
        val timing = review.receivingHits.single()
        val release = time(timing.releaseVideoNanos)
        val contact = time(timing.contactVideoNanos)
        val departure = time(timing.projectileDepartureVideoNanos)
        val flight = departure + (contact - departure) / 2
        val strikeCleared = time(timing.strikeClearVideoNanos)
        val controlsAt = time(timing.controlsReturnVideoNanos)

        val marker = model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE && timing.bannerArticleId in it.sourceArticleIds
        }
        assertEquals("OPPONENT", marker.side)
        assertEquals(9_403_146_967_713L, marker.sourceAtNanos)
        assertTrue(timing.bannerArticleId in marker.sourceArticleIds)
        assertNull(marker.finishingAttribution)
        assertTrue(release < marker.sourceAtNanos)

        val cursor = mount(model, incoming - 1)
        val warning = compose.onNodeWithText("Attack incoming!", substring = true)
        val choice = compose.onNodeWithTag("replay-shield-choice", useUnmergedTree = true)
        val playerShield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val opponentShield = compose.onNodeWithContentDescription("Opponent Protect Shield", useUnmergedTree = true)
        val playerBlocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val previousBlock = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        val moveBanner = compose.onNodeWithText("Cramorant used Dive!", substring = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val effect = compose.onNodeWithContentDescription("Player charged move impact", useUnmergedTree = true)
        val playerHp = compose.onNodeWithContentDescription("Player Turtonator HP")
        val controls = compose.onNodeWithContentDescription("Player charged move 2: Dragon Pulse", useUnmergedTree = true)
        val measuredPlayerHp = compose.onNodeWithTag("replay-reviewed-player-hp", useUnmergedTree = true)
        val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true)

        warning.assertDoesNotExist()
        choice.assertDoesNotExist()
        frame("dec05-dive-incoming", cursor, incoming)
        warning.assertIsDisplayed()
        choice.assertDoesNotExist()
        controls.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = choiceAt - 1 }
        choice.assertDoesNotExist()
        frame("dec05-dive-choice", cursor, choiceAt)
        choice.assertIsDisplayed()
        compose.onNodeWithText("Use a Protect Shield?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("×2").assertIsDisplayed()
        compose.onNodeWithText("Not now").assertIsDisplayed()
        assertEquals(2, model.sceneAt(choiceAt).reviewedShieldChoiceCount)
        previousBlock.assertIsDisplayed()
        playerBlocked.assertDoesNotExist()
        playerShield.assertDoesNotExist()
        opponentShield.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = previousBlockCleared }
        previousBlock.assertDoesNotExist()
        choice.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = choiceCleared - 1 }
        choice.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = choiceCleared }
        choice.assertDoesNotExist()
        warning.assertDoesNotExist()
        controls.assertDoesNotExist()
        assertNull(model.sceneAt(choiceCleared).announcement)

        compose.runOnIdle { cursor.longValue = release - 1 }
        moveBanner.assertDoesNotExist()
        frame("dec05-dive-release", cursor, release)
        moveBanner.assertIsDisplayed()
        frame("dec05-dive-flight", cursor, flight)
        projectile.assertIsDisplayed()
        effect.assertDoesNotExist()
        val strike = model.sceneAt(flight).chargedMoveActions.single()
        assertEquals("Dive", strike.moveName)
        assertEquals("OPPONENT", strike.side)
        assertEquals(release, strike.startedAtNanos)
        assertTrue(ReplayChargePose.at(strike, player = false).projectileProgress in .001f..0.999f)
        assertFalse(strike.hitsProtectShield)

        val splash = time(requireNotNull(timing.recipientEffectVideoNanos))
        compose.runOnIdle { cursor.longValue = splash }
        effect.assertIsDisplayed()
        assertNull(model.sceneAt(splash).reviewedPlayerChargeHp)
        frame("dec05-dive-contact", cursor, contact)
        val landed = model.sceneAt(contact)
        assertEquals("Turtonator", landed.player?.speciesName)
        assertTrue(requireNotNull(landed.chargeCamera).sourceReviewed)
        assertEquals(1f, ReplayChargePose.at(landed.chargedMoveActions.single(), player = false).projectileProgress, 0f)
        assertNull(landed.protectShield)
        assertTrue(landed.blockedCalloutSides.isEmpty())
        effect.assertIsDisplayed()
        playerShield.assertDoesNotExist()
        opponentShield.assertDoesNotExist()
        assertEquals(.7777778f, requireNotNull(landed.playerHp?.filledFraction), .00001f)
        val presentationHp = requireNotNull(landed.reviewedPlayerChargeHp)
        val liveFill = requireNotNull(presentationHp.filledFraction)
        assertTrue(liveFill in .45f..0.51f)
        assertTrue(presentationHp.estimatedBetweenMeasurements)
        assertEquals(.7777778f - liveFill, requireNotNull(presentationHp.damageTrailFraction), .01f)
        val viewport = field.fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.left + viewport.width * (267.5f / 536f),
            measuredPlayerHp.fetchSemanticsNode().boundsInRoot.center.x, 2f)
        assertFalse(requireNotNull(landed.player).isFainted)
        assertTrue(landed.playerFaintVisualInterval?.let { contact < it.startedAtNanos } != false)
        val contactImage = compose.onRoot().captureToImage().asAndroidBitmap()

        val fading = model.sceneAt(time(85_308_344_444L))
        assertEquals(8f / 150f, requireNotNull(fading.reviewedPlayerChargeHp?.damageTrailFraction), .02f)
        val trailClear = model.sceneAt(time(timing.trailClearVideoNanos))
        assertNull(trailClear.reviewedPlayerChargeHp?.damageTrailFraction)
        assertTrue(trailClear.playerChargeImpactProgress != null)

        compose.runOnIdle { cursor.longValue = strikeCleared }
        effect.assertDoesNotExist()
        projectile.assertDoesNotExist()
        controls.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = controlsAt - 1 }
        controls.assertDoesNotExist()
        frame("dec05-dive-controls", cursor, controlsAt)
        controls.assertIsDisplayed()
        effect.assertDoesNotExist()
        playerHp.assertIsDisplayed()
        val recovered = model.sceneAt(controlsAt)
        assertEquals(2, recovered.playerResources.shields)
        val recoveredHp = requireNotNull(recovered.playerHp?.filledFraction)
        assertTrue(recoveredHp in .45f..0.51f)
        val recoveredBar = playerHp.captureToImage().asAndroidBitmap()
        try {
            assertEquals("The ordinary rail shows the yellow living HP after Dive", recoveredHp,
                yellowFillFraction(recoveredBar), .03f)
        } finally {
            recoveredBar.recycle()
        }

        frame("dec05-dive-rewound-contact", cursor, contact)
        assertEquals(landed, model.sceneAt(cursor.longValue))
        val rewound = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            assertTrue(contactImage.sameAs(rewound))
        } finally {
            contactImage.recycle()
            rewound.recycle()
        }
        compose.runOnIdle { cursor.longValue = choiceAt }
        choice.assertIsDisplayed()
        previousBlock.assertIsDisplayed()
        playerShield.assertDoesNotExist()
        effect.assertDoesNotExist()
    }

    @Test fun reviewedSecondDiveLandsOnceBeforeTurtonatorFaintsAndTheReplacementPickerOpens() {
        val (model, review, archive) = loadMatch(reviewSecondDive = true)
        val start = requireNotNull(model.matchStartNanos)
        val videoToArchive = review.visualTime(start, review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(videoToArchive(pts))
        val timing = review.receivingFaints.single()
        val incomingAt = at(timing.incomingVideoNanos)
        val choiceAt = at(timing.shieldChoiceVideoNanos)
        val choiceClearAt = at(timing.shieldChoiceClearVideoNanos)
        val releaseAt = at(timing.releaseVideoNanos)
        val throwAt = at(timing.projectileDepartureVideoNanos)
        val contactAt = at(timing.contactVideoNanos)
        val flightAt = throwAt + (contactAt - throwAt) / 2
        val cameraHidesPlayerAt = at(requireNotNull(timing.playerBodyOutOfFrame).firstAbsentVideoNanos)
        val cameraShowsOpponentAt = at(requireNotNull(timing.opponentBodyOutOfFrame).firstVisibleVideoNanos)
        val orangeAt = at(timing.orangeAtVideoNanos)
        val strikeClearAt = at(timing.strikeClearVideoNanos)
        val ballDropAt = at(requireNotNull(timing.ballDropVideoNanos))
        val faintStartAt = at(timing.faintStartVideoNanos)
        val emptyAt = at(timing.emptyAtVideoNanos)
        val faintClearAt = at(timing.faintClearVideoNanos)
        val burstClearAt = at(timing.burstClearVideoNanos)
        val railClearAt = at(timing.railClearVideoNanos)
        val pickerAt = at(timing.replacementPickerVideoNanos)
        val pickerClearAt = at(timing.replacementPickerClearVideoNanos)

        val charges = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }
        val first = charges.single { it.sourceAtNanos == 9_403_146_967_713L }
        val second = charges.single { it.sourceAtNanos == 9_432_700_313_792L }
        val third = charges.single { it.sourceAtNanos == 9_472_808_898_795L }
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Turtonator" in it.label }
        val credit = requireNotNull(faint.finishingAttribution)
        assertEquals(credit, second.finishingAttribution)
        assertNull(first.finishingAttribution)
        assertNull(third.finishingAttribution)
        assertEquals("Cramorant", credit.attackerSpeciesName)
        assertEquals("OPPONENT", credit.attackingSide)
        assertEquals("Turtonator", credit.recipientSpeciesName)
        assertEquals("PLAYER", credit.recipientSide)
        assertEquals("Dive", credit.moveName)
        assertEquals(9_432_700_313_792L, credit.moveSourceAtNanos)
        assertEquals(9_437_032_753_869L, credit.faintSourceAtNanos)
        assertTrue(timing.bannerArticleId in second.sourceArticleIds)
        assertTrue(timing.repeatBannerArticleId in second.sourceArticleIds)

        val cursor = mount(model, incomingAt - 1)
        fun seek(time: Long) = compose.runOnIdle { cursor.longValue = time }
        val incoming = compose.onNodeWithText("Attack incoming!", substring = true)
        val choice = compose.onNodeWithTag("replay-shield-choice", useUnmergedTree = true)
        val banner = compose.onNodeWithText("Cramorant used Dive!", substring = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val impact = compose.onNodeWithContentDescription("Player charged move impact", useUnmergedTree = true)
        val departure = compose.onNodeWithContentDescription("Player faint departure", useUnmergedTree = true)
        val playerBody = compose.onNodeWithContentDescription("Turtonator", useUnmergedTree = true)
        val opponentBody = compose.onNodeWithContentDescription("Cramorant", useUnmergedTree = true)
        val hp = compose.onNodeWithTag("replay-reviewed-player-hp", useUnmergedTree = true)
        val playerShield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val picker = compose.onNodeWithTag("replay-player-replacement", useUnmergedTree = true)
        val controls = compose.onNodeWithContentDescription("Player charged move 2: Dragon Pulse", useUnmergedTree = true)

        incoming.assertDoesNotExist()
        frame("dec05-second-dive-incoming", cursor, incomingAt)
        incoming.assertIsDisplayed()
        choice.assertDoesNotExist()
        controls.assertDoesNotExist()
        frame("dec05-second-dive-choice", cursor, choiceAt)
        choice.assertIsDisplayed()
        compose.onNodeWithText("×2").assertIsDisplayed()
        playerShield.assertDoesNotExist()
        seek(choiceClearAt)
        choice.assertDoesNotExist()
        controls.assertDoesNotExist()

        seek(releaseAt - 1)
        banner.assertDoesNotExist()
        frame("dec05-second-dive-release", cursor, releaseAt)
        banner.assertIsDisplayed()
        seek(cameraHidesPlayerAt - 1)
        playerBody.assertIsDisplayed()
        seek(cameraHidesPlayerAt)
        playerBody.assertDoesNotExist()
        opponentBody.assertIsDisplayed()
        val apexAt = at(requireNotNull(timing.attackerPeakVideoNanos))
        assertEquals(1f, requireNotNull(model.sceneAt(apexAt).chargedMoveActions.single().reviewedReceivingRise), 0f)
        assertEquals(0f, requireNotNull(model.sceneAt(throwAt).chargedMoveActions.single().reviewedReceivingRise), 0f)
        frame("dec05-second-dive-flight", cursor, flightAt)
        projectile.assertIsDisplayed()
        impact.assertDoesNotExist()
        opponentBody.assertDoesNotExist()
        val flying = model.sceneAt(flightAt).chargedMoveActions.single()
        assertEquals(releaseAt, flying.startedAtNanos)
        assertTrue(ReplayChargePose.at(flying, player = false).projectileProgress in 0.001f..0.999f)
        frame("dec05-second-dive-contact", cursor, contactAt)
        val landing = model.sceneAt(contactAt)
        val landed = landing.chargedMoveActions.single()
        assertEquals("Dive", landed.moveName)
        assertEquals(credit, landed.finishingAssociation)
        assertEquals("Turtonator", landing.player?.speciesName)
        assertEquals(1f, ReplayChargePose.at(landed, player = false).projectileProgress, 0f)
        assertEquals(at(timing.camera.panVideoNanos), requireNotNull(landing.chargeCamera).panAtNanos)
        assertFalse(landed.hitsProtectShield)
        assertNull(landing.protectShield)
        assertTrue(landing.blockedCalloutSides.isEmpty())
        assertTrue(requireNotNull(landing.playerHp?.filledFraction) > 0f)
        impact.assertIsDisplayed()
        playerShield.assertDoesNotExist()
        playerBody.assertIsDisplayed()

        fun shownHp(time: Long) = model.sceneAt(time).let { requireNotNull(it.reviewedPlayerChargeHp ?: it.playerHp) }
        frame("dec05-second-dive-orange", cursor, orangeAt)
        hp.assertIsDisplayed()
        val orange = shownHp(orangeAt)
        assertEquals(0f, requireNotNull(orange.filledFraction), 0f)
        assertEquals(15f / 188f, requireNotNull(orange.damageTrailFraction), .00001f)
        val earlyRail = hp.fetchSemanticsNode().boundsInRoot
        val orangeFrame = compose.onRoot().captureToImage().asAndroidBitmap()
        seek(strikeClearAt)
        impact.assertDoesNotExist()
        projectile.assertDoesNotExist()
        assertTrue(shownHp(strikeClearAt).damageTrailFraction != null)
        assertTrue(shownHp(at(timing.orangeBorderVideoNanos)).borderPulse)
        assertEquals(3, model.sceneAt(ballDropAt - 1).playerResources.pokeBalls)
        assertEquals(2, model.sceneAt(ballDropAt).playerResources.pokeBalls)
        assertEquals(2, model.sceneAt(ballDropAt).playerResources.shields)

        frame("dec05-second-dive-faint", cursor, faintStartAt)
        val contracting = requireNotNull(model.sceneAt(faintStartAt).playerFaintVisualInterval)
        assertTrue(contracting.contraction)
        assertEquals(faintStartAt, contracting.startedAtNanos)
        assertEquals(faintClearAt, contracting.clearedAtNanos)
        playerBody.assertExists()
        frame("dec05-second-dive-empty-rail", cursor, emptyAt)
        hp.assertIsDisplayed()
        val empty = shownHp(emptyAt)
        assertEquals(0f, requireNotNull(empty.filledFraction), 0f)
        assertNull(empty.damageTrailFraction)
        assertTrue(hp.fetchSemanticsNode().boundsInRoot.top > earlyRail.top)

        frame("dec05-second-dive-departure", cursor, faintClearAt)
        playerBody.assertDoesNotExist()
        departure.assertIsDisplayed()
        hp.assertIsDisplayed()
        seek(burstClearAt)
        departure.assertDoesNotExist()
        seek(railClearAt - 1)
        hp.assertIsDisplayed()
        seek(railClearAt)
        hp.assertDoesNotExist()
        picker.assertDoesNotExist()
        frame("dec05-second-dive-picker", cursor, pickerAt)
        picker.assertIsDisplayed()
        compose.onNodeWithText("Choose a Pokémon").assertIsDisplayed()
        assertEquals(listOf("Camerupt", "Gourgeist (Average)"), model.sceneAt(pickerAt).reviewedReplacementChoices)
        controls.assertDoesNotExist()
        opponentBody.assertDoesNotExist()
        seek(cameraShowsOpponentAt)
        opponentBody.assertIsDisplayed()
        seek(pickerClearAt)
        picker.assertDoesNotExist()

        frame("dec05-second-dive-orange-rewound", cursor, orangeAt)
        assertEquals(orange, shownHp(cursor.longValue))
        val rewound = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            assertTrue(orangeFrame.sameAs(rewound))
        } finally {
            orangeFrame.recycle()
            rewound.recycle()
        }
        val thirdAt = requireNotNull(third.sourceAtNanos)
        seek(thirdAt)
        assertNull(model.sceneAt(thirdAt).reviewedReplacementChoices)
        assertNull(model.sceneAt(thirdAt).playerFaintBurst)
    }

    @Test fun twoOriginalShieldCropsSupportTheEarlierCramorantBar() {
        val file = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val panels = originalShieldReadings(file, archive)
        val model = MatchReplayModel(archive, shieldImpactReadings = panels)
        val wrongSideAt = 9_393_104_100_328L
        val shieldBarAt = 9_394_176_675_405L
        val cursor = mount(model, wrongSideAt)
        val painted = compose.onNodeWithTag("replay-reviewed-opponent-hp", useUnmergedTree = true)
        val blocked = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        painted.assertDoesNotExist()

        frame("dec05-archive-shield-hp", cursor, shieldBarAt)
        compose.onNodeWithContentDescription("Opponent Cramorant HP").assertIsDisplayed()
        painted.assertIsDisplayed()
        val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val bar = painted.fetchSemanticsNode().boundsInRoot
        assertEquals(field.left + field.width * .5f, bar.center.x, 2f)
        assertEquals(field.top + field.height * (779f / 1493f), bar.center.y, 2f)
        assertEquals(field.width * (192f / 672f), bar.width, 2f)
        assertEquals(field.height * (18f / 1493f), bar.height, 2f)
        val scene = model.sceneAt(shieldBarAt)
        blocked.assertDoesNotExist()
        assertEquals(.81914896f, requireNotNull(scene.reviewedOpponentChargeHp?.filledFraction), .000001f)
        assertTrue(requireNotNull(scene.opponentHp).assumedInitialFull)
        val image = painted.captureToImage().asAndroidBitmap()
        try {
            val green = (0 until image.width).count { x ->
                val color = image.getPixel(x, image.height / 2)
                Color.green(color) >= 170 && Color.green(color) - Color.red(color) > 80
            }.toFloat() / image.width
            assertTrue("The bar paints the supported partial green fill", green in 0.72f..0.86f)
        } finally {
            image.recycle()
        }
        compose.runOnIdle { cursor.longValue = wrongSideAt }
        painted.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = shieldBarAt }
        assertEquals(bar, painted.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { cursor.longValue = 9_394_446_272_944L - 1 }
        blocked.assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = 9_394_446_272_944L }
        blocked.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = 9_394_910_267_021L }
        blocked.assertIsDisplayed()
        compose.runOnIdle { cursor.longValue = shieldBarAt }
        blocked.assertDoesNotExist()
    }

    @Test fun reviewedThirdDiveShowsOneShieldedLandingAndKeepsCameruptAlive() {
        val (model, review, archive) = loadMatch(reviewSecondDive = true, reviewThirdDive = true)
        val start = requireNotNull(model.matchStartNanos)
        val videoToArchive = review.visualTime(start, review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(videoToArchive(pts))
        val timing = review.receivingPanelShields.single()
        val holdAt = at(requireNotNull(timing.controlsHoldVideoNanos))
        val choiceAt = at(timing.shieldChoiceVideoNanos)
        val shieldAt = at(timing.shieldSelectedVideoNanos)
        val releaseAt = at(timing.releaseVideoNanos)
        val wireframeClearAt = at(requireNotNull(timing.shieldOutlineClearVideoNanos))
        val opponentHpHiddenAt = at(requireNotNull(timing.hideOpponentHpAtVideoNanos))
        val contactAt = at(timing.contactVideoNanos)
        val waterAt = at(requireNotNull(timing.waterEffectVideoNanos))
        val spentColorAt = at(requireNotNull(timing.spentColorVideoNanos))
        val blockClearAt = at(timing.blockedClearVideoNanos)
        val shieldClearAt = at(timing.shieldClearVideoNanos)
        val controlsAt = at(timing.controlsReturnVideoNanos)

        val charges = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }
        val first = charges.single { it.sourceAtNanos == 9_403_146_967_713L }
        val second = charges.single { it.sourceAtNanos == 9_432_700_313_792L }
        val third = charges.single { it.sourceAtNanos == 9_472_808_898_795L }
        assertNull(first.finishingAttribution)
        assertEquals("Turtonator", second.finishingAttribution?.recipientSpeciesName)
        assertNull(third.finishingAttribution)
        assertEquals("Charged move · Dive", third.label)
        assertEquals("OPPONENT", third.side)
        assertTrue(timing.bannerArticleId in third.sourceArticleIds)
        assertTrue(model.eventMarkers.none {
            it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" && it.atNanos in holdAt..controlsAt &&
                it.label.startsWith("Faint · Camerupt")
        })

        val cursor = mount(model, holdAt - 1)
        fun seek(time: Long) = compose.runOnIdle { cursor.longValue = time }
        val choice = compose.onNodeWithTag("replay-shield-choice", useUnmergedTree = true)
        val banner = compose.onNodeWithText("Cramorant used Dive!", substring = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val shield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val measuredShield = compose.onNodeWithTag("replay-reviewed-player-shield", useUnmergedTree = true)
        val viewport = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true)
        val blocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val playerHp = compose.onNodeWithContentDescription("Player Camerupt HP")
        val opponentHp = compose.onNodeWithContentDescription("Opponent Cramorant HP")
        val playerBody = compose.onNodeWithContentDescription("Camerupt", useUnmergedTree = true)
        val opponentBody = compose.onNodeWithContentDescription("Cramorant", useUnmergedTree = true)
        val opponentBlocked = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        val controls = compose.onNodeWithContentDescription("Player charged move 1: Rock Tomb", useUnmergedTree = true)
        fun assertMeasuredShield(time: Long) {
            val placement = requireNotNull(model.sceneAt(time).protectShield?.reviewedBounds)
            val field = viewport.fetchSemanticsNode().boundsInRoot
            val rect = measuredShield.fetchSemanticsNode().boundsInRoot
            assertEquals(field.left + field.width * (placement.centerX - placement.width / 2).coerceAtLeast(0f),
                rect.left, 3f)
            assertEquals(field.left + field.width * (placement.centerX + placement.width / 2).coerceAtMost(1f),
                rect.right, 3f)
            assertEquals(field.top + field.height * (placement.centerY - placement.height / 2), rect.top, 3f)
            assertEquals(field.top + field.height * (placement.centerY + placement.height / 2), rect.bottom, 3f)
        }

        choice.assertDoesNotExist()
        shield.assertDoesNotExist()
        seek(holdAt)
        assertTrue(model.sceneAt(holdAt).chargeControlsHeld)
        choice.assertDoesNotExist()
        controls.assertDoesNotExist()
        frame("dec05-third-dive-choice", cursor, choiceAt)
        choice.assertIsDisplayed()
        compose.onNodeWithText("Attack incoming!").assertIsDisplayed()
        compose.onNodeWithText("Use a Protect Shield?").assertIsDisplayed()
        compose.onNodeWithText("×2").assertIsDisplayed()
        assertNull(model.sceneAt(choiceAt).announcement)
        shield.assertDoesNotExist()

        frame("dec05-third-dive-shield-selected", cursor, shieldAt)
        shield.assertIsDisplayed()
        assertMeasuredShield(shieldAt)
        blocked.assertDoesNotExist()
        seek(at(timing.shieldChoiceClearVideoNanos))
        choice.assertDoesNotExist()
        shield.assertIsDisplayed()
        seek(releaseAt - 1)
        banner.assertDoesNotExist()
        frame("dec05-third-dive-release-wireframe", cursor, releaseAt)
        banner.assertIsDisplayed()
        assertTrue(requireNotNull(model.sceneAt(releaseAt).protectShield).reviewedWireframe)
        assertMeasuredShield(releaseAt)
        opponentBody.assertIsDisplayed()
        projectile.assertDoesNotExist()
        seek(at(requireNotNull(timing.hideOpponentBodyAtVideoNanos)))
        opponentBody.assertDoesNotExist()
        seek(wireframeClearAt)
        shield.assertDoesNotExist()
        seek(opponentHpHiddenAt - 1)
        opponentHp.assertExists()
        seek(opponentHpHiddenAt)
        assertEquals("Cramorant", model.sceneAt(opponentHpHiddenAt).opponent?.speciesName)
        opponentHp.assertDoesNotExist()
        seek(at(timing.shieldReturnVideoNanos))
        shield.assertIsDisplayed()
        assertFalse(requireNotNull(model.sceneAt(cursor.longValue).protectShield).reviewedWireframe)
        blocked.assertDoesNotExist()

        frame("dec05-third-dive-contact", cursor, contactAt)
        val contact = model.sceneAt(contactAt)
        assertEquals("Camerupt", contact.player?.speciesName)
        assertFalse(requireNotNull(contact.player).isFainted)
        assertTrue(requireNotNull(contact.chargeCamera).sourceReviewed)
        assertEquals(2, model.sceneAt(contactAt - 1).playerResources.shields)
        assertEquals(1, contact.playerResources.shields)
        assertEquals(setOf("PLAYER"), contact.blockedCalloutSides)
        val action = contact.chargedMoveActions.single()
        assertEquals(releaseAt, action.startedAtNanos)
        assertEquals("OPPONENT", action.side)
        assertEquals("Dive", action.moveName)
        assertTrue(action.hitsProtectShield)
        assertNull(action.finishingAssociation)
        assertEquals(1f, ReplayChargePose.at(action, player = false).projectileProgress, 0f)
        assertNull(contact.playerChargeImpactProgress)
        assertNull(contact.playerShieldImpactProgress)
        blocked.assertIsDisplayed().assertTextEquals("BLOCKED!")
        assertMeasuredShield(contactAt)
        playerHp.assertIsDisplayed()
        playerBody.assertIsDisplayed()
        opponentHp.assertDoesNotExist()
        opponentBlocked.assertDoesNotExist()
        val contactImage = compose.onRoot().captureToImage().asAndroidBitmap()

        frame("dec05-third-dive-water", cursor, waterAt)
        shield.assertIsDisplayed()
        blocked.assertIsDisplayed()
        assertEquals(0f, requireNotNull(model.sceneAt(waterAt).playerShieldImpactProgress), 0f)
        assertTrue(requireNotNull(model.sceneAt(waterAt).playerHp?.filledFraction) > 0f)
        frame("dec05-third-dive-red-shield", cursor, spentColorAt)
        assertTrue(requireNotNull(model.sceneAt(spentColorAt).protectShield).reviewedSpentColor)
        assertMeasuredShield(spentColorAt)
        seek(at(timing.strikeClearVideoNanos))
        assertTrue(model.sceneAt(cursor.longValue).chargedMoveActions.isEmpty())
        assertNull(model.sceneAt(cursor.longValue).playerShieldImpactProgress)
        blocked.assertIsDisplayed()
        shield.assertIsDisplayed()
        seek(blockClearAt)
        blocked.assertDoesNotExist()
        shield.assertIsDisplayed()
        frame("dec05-third-dive-shield-clears", cursor, shieldClearAt)
        shield.assertDoesNotExist()
        playerBody.assertIsDisplayed()
        assertNull(model.sceneAt(shieldClearAt).playerFaintVisualInterval)
        controls.assertDoesNotExist()
        seek(controlsAt - 1)
        controls.assertDoesNotExist()
        frame("dec05-third-dive-controls-return", cursor, controlsAt)
        controls.assertIsDisplayed()
        assertFalse(model.sceneAt(controlsAt).chargeControlsHeld)
        assertEquals("Camerupt", model.sceneAt(controlsAt).player?.speciesName)

        frame("dec05-third-dive-rewound-contact", cursor, contactAt)
        assertEquals(contact, model.sceneAt(cursor.longValue))
        assertMeasuredShield(contactAt)
        val rewound = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            assertSameReplayRaster(contactImage, rewound, "Shield contact")
        } finally {
            contactImage.recycle()
            rewound.recycle()
        }
    }

    @Test fun reviewedCramorantFaintKeepsTheEmptyFieldAndJumpluffEntrySeparate() {
        val (model, review, archive) = loadMatch(reviewSecondDive = true, reviewThirdDive = true)
        val start = requireNotNull(model.matchStartNanos)
        val videoToArchive = review.visualTime(start, review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(videoToArchive(pts))
        val timing = review.opponentCountHandoffs.single()
        val countAt = at(timing.countDropVideoNanos)
        val cryAt = at(timing.cryVideoNanos)
        val departureAt = at(timing.departureVideoNanos)
        val bodyHiddenAt = at(timing.bodyHiddenVideoNanos)
        val emptyAt = at(timing.emptyHpVideoNanos)
        val clearAt = at(timing.hpClearVideoNanos)
        val badgeAt = at(timing.badgeVideoNanos)
        val bannerAt = at(timing.bannerVideoNanos)
        val ballAt = at(timing.ballVideoNanos)
        val ballClearAt = at(timing.ballClearVideoNanos)
        val hpReturnAt = at(timing.hpReturnVideoNanos)
        val spriteAt = at(timing.spriteVideoNanos)
        val settledAt = at(timing.settledVideoNanos)
        val faint = model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.FAINT && it.side == "OPPONENT" && it.label.startsWith("Faint · Cramorant")
        }
        assertEquals(cryAt, faint.sourceAtNanos)
        assertTrue(timing.afterBallCountArticleId in faint.sourceArticleIds)
        assertNull(faint.finishingAttribution)
        val owner = requireNotNull(faint.lastWitnessedAttack)
        assertTrue(owner.ownerOnly)
        assertEquals("Camerupt", owner.attackerSpeciesName)
        assertNull(owner.moveName)
        val thirdDive = model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.sourceAtNanos == 9_472_808_898_795L
        }
        assertEquals(at(review.receivingPanelShields.single().releaseVideoNanos), thirdDive.atNanos)
        assertEquals(9_472_808_898_795L, thirdDive.sourceAtNanos)
        assertNull(thirdDive.finishingAttribution)

        val cursor = mount(model, countAt - 1)
        fun seek(time: Long) = compose.runOnIdle { cursor.longValue = time }
        val cramorant = compose.onNode(hasContentDescription("Cramorant") or hasContentDescription("Cramorant, fainted") or
            hasContentDescription("Cramorant, defeated"), useUnmergedTree = true)
        val jumpluff = compose.onNodeWithContentDescription("Jumpluff", useUnmergedTree = true)
        val oldHp = compose.onNodeWithContentDescription("Opponent Cramorant HP")
        val newHp = compose.onNodeWithContentDescription("Opponent Jumpluff HP")
        val ball = compose.onNodeWithContentDescription("Opponent send-in Poké Ball", useUnmergedTree = true)
        val sendIn = compose.onNodeWithText("Go, Jumpluff!", substring = true)
        assertEquals(3, model.sceneAt(countAt - 1).opponentResources.pokeBalls)
        frame("dec05-jumpluff-handoff-count", cursor, countAt)
        val count = model.sceneAt(countAt)
        assertEquals(2, count.opponentResources.pokeBalls)
        assertEquals("Cramorant", requireNotNull(count.reviewedOpponentReplacement).badgeSpecies)
        assertNull(count.protectShield)
        assertEquals("Camerupt", count.player?.speciesName)

        frame("dec05-jumpluff-handoff-departure", cursor, departureAt)
        val departure = model.sceneAt(departureAt)
        assertEquals("Cramorant", departure.opponentSwitchArtwork?.combatant?.speciesName)
        cramorant.assertExists()
        val burst = if (departure.reviewedOpponentReplacement?.departureBloom != null) "Opponent departure burst"
            else "Opponent faint departure"
        compose.onNodeWithContentDescription(burst, useUnmergedTree = true).assertIsDisplayed()
        val departureImage = compose.onRoot().captureToImage().asAndroidBitmap()
        seek(bodyHiddenAt)
        assertNull(model.sceneAt(bodyHiddenAt).opponentSwitchArtwork?.combatant)
        cramorant.assertDoesNotExist()

        frame("dec05-jumpluff-handoff-empty-rail", cursor, emptyAt)
        val empty = requireNotNull(model.sceneAt(emptyAt).reviewedOpponentReplacement?.hp)
        assertEquals("Cramorant", empty.species)
        assertEquals(0f, requireNotNull(empty.state.filledFraction), 0f)
        oldHp.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-empty-field", cursor, clearAt)
        oldHp.assertDoesNotExist()
        cramorant.assertDoesNotExist()
        newHp.assertDoesNotExist()
        jumpluff.assertDoesNotExist()
        seek(badgeAt)
        assertEquals("Jumpluff", model.sceneAt(badgeAt).reviewedOpponentReplacement?.badgeSpecies)
        assertNull(model.sceneAt(badgeAt).opponentSwitchArtwork?.combatant)

        seek(bannerAt - 1)
        sendIn.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-banner", cursor, bannerAt)
        sendIn.assertIsDisplayed()
        assertFalse(model.sceneAt(bannerAt).chargeControlsHeld)
        ball.assertDoesNotExist()
        jumpluff.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-ball", cursor, ballAt)
        ball.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        seek(ballClearAt)
        ball.assertDoesNotExist()

        frame("dec05-jumpluff-handoff-hp-before-body", cursor, hpReturnAt)
        val beforeBody = model.sceneAt(hpReturnAt)
        assertNull(beforeBody.opponentSwitchArtwork?.combatant)
        val incomingHp = requireNotNull(beforeBody.reviewedOpponentReplacement?.hp)
        assertEquals("Jumpluff", incomingHp.species)
        assertTrue(requireNotNull(incomingHp.state.filledFraction) > 0f)
        newHp.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-sprite", cursor, spriteAt)
        assertEquals("Jumpluff", model.sceneAt(spriteAt).opponentSwitchArtwork?.combatant?.speciesName)
        seek(settledAt)
        val settled = model.sceneAt(settledAt)
        assertEquals("Jumpluff", settled.opponent?.speciesName)
        assertEquals(2, settled.opponentResources.pokeBalls)
        jumpluff.assertIsDisplayed()
        cramorant.assertDoesNotExist()

        frame("dec05-jumpluff-handoff-departure-rewound", cursor, departureAt)
        assertEquals(departure, model.sceneAt(cursor.longValue))
        val rewound = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            assertTrue(departureImage.sameAs(rewound))
        } finally {
            departureImage.recycle()
            rewound.recycle()
        }
    }

    @Test fun reviewedJumpluffArrivalLightAndFirstIncinerateStayOnTheirOwnClocks() {
        val (model, review, archive) = loadMatch(
            reviewSecondDive = true, reviewThirdDive = true, reviewJumpluffHit = true,
        )
        val start = requireNotNull(model.matchStartNanos)
        val videoToArchive = review.visualTime(start, review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(videoToArchive(pts))
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.side == "PLAYER" && it.label == "Fast move · Incinerate · video reviewed" &&
            it.sourceAtNanos == 9_481_864_709_795L }
        val launch = at(161_058_300_000L)
        val audio = at(161_176_000_000L)
        val firstDamage = at(162_286_377_778L)
        val clear = at(162_796_811_111L)
        val settledHp = at(162_946_077_778L)
        assertEquals(firstDamage, marker.atNanos)
        assertEquals(9_481_864_709_795L, marker.sourceAtNanos)
        assertNull(marker.finishingAttribution)
        val sound = model.attackSoundEvents.single { REVIEWED_SOURCE_FAST_MOVE in it.evidenceKinds &&
            it.impactAtNanos == firstDamage }
        assertTrue(sound.atNanos in audio..(audio + 2_500_000))
        assertEquals(firstDamage, sound.impactAtNanos)
        val cursor = mount(model, launch - 1)
        val fire = compose.onNodeWithContentDescription("PLAYER Incinerate projectile", useUnmergedTree = true)
        val light = compose.onNodeWithContentDescription("Opponent send-in light", useUnmergedTree = true)
        val jumpluff = compose.onNodeWithContentDescription("Jumpluff", useUnmergedTree = true)
        fire.assertDoesNotExist()
        light.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-light-first-fire", cursor, launch)
        light.assertIsDisplayed()
        fire.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        assertEquals(ReplaySendInMaterializationPhase.UPPER_ORB, model.sceneAt(launch).opponentSendInMaterialization?.phase)
        frame("dec05-jumpluff-handoff-blue-halo", cursor, at(161_153_666_667L))
        assertEquals(ReplaySendInMaterializationPhase.BODY_HALO,
            model.sceneAt(cursor.longValue).opponentSendInMaterialization?.phase)
        frame("dec05-jumpluff-handoff-foot-bloom", cursor, at(161_331_211_111L))
        val bloom = requireNotNull(model.sceneAt(cursor.longValue).opponentSendInMaterialization)
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM, bloom.phase)
        assertEquals(242f / 1072, requireNotNull(bloom.reviewedCoreDiameter), .0001f)
        light.assertIsDisplayed()
        jumpluff.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-before-hit", cursor, at(162_164_177_778L))
        val before = requireNotNull(model.sceneAt(cursor.longValue).reviewedOpponentReplacement?.hp)
        assertEquals("Jumpluff", before.species)
        assertEquals(253f / 300f, requireNotNull(before.state.filledFraction), .005f)
        assertTrue(requireNotNull(model.sceneAt(cursor.longValue).reviewedReplacementFraming).hideOpponentBody)
        jumpluff.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-first-hit", cursor, firstDamage)
        val hit = model.sceneAt(firstDamage)
        val hp = requireNotNull(hit.reviewedOpponentReplacement?.hp?.state)
        assertEquals("Jumpluff", hit.opponent?.speciesName)
        assertEquals("Camerupt", hit.player?.speciesName)
        assertEquals(200f / 302f, requireNotNull(hp.filledFraction), .005f)
        assertEquals(253f / 302f, requireNotNull(hp.damageTrailFraction), .005f)
        assertFalse(requireNotNull(hit.opponent).isFainted)
        fire.assertIsDisplayed()
        frame("dec05-jumpluff-handoff-camera-first-body", cursor, at(162_439_166_667L))
        val visible = requireNotNull(model.sceneAt(cursor.longValue).reviewedReplacementFraming)
        assertFalse(visible.hideOpponentBody)
        assertTrue(requireNotNull(visible.playerRightEdgeX) < .2f)
        val firstCenter = requireNotNull(visible.opponentBody).centerX
        jumpluff.assertIsDisplayed()
        frame("dec05-jumpluff-handoff-trail-shrinks", cursor, at(162_698_144_444L))
        val returned = requireNotNull(model.sceneAt(cursor.longValue).reviewedReplacementFraming)
        assertTrue(requireNotNull(returned.opponentBody).centerX - firstCenter > .20f)
        assertTrue(requireNotNull(returned.playerRightEdgeX) > .56f)
        val fading = requireNotNull(model.sceneAt(cursor.longValue).reviewedFastMoveHp["OPPONENT"])
        assertEquals(228f / 301f, requireNotNull(fading.damageTrailFraction), .005f)
        frame("dec05-jumpluff-handoff-fire-cleared", cursor, clear)
        fire.assertDoesNotExist()
        light.assertDoesNotExist()
        frame("dec05-jumpluff-handoff-trail-cleared", cursor, settledHp)
        val settled = requireNotNull(model.sceneAt(cursor.longValue).reviewedFastMoveHp["OPPONENT"])
        assertEquals(199f / 301f, requireNotNull(settled.filledFraction), .005f)
        assertNull(settled.damageTrailFraction)
        frame("dec05-jumpluff-handoff-first-hit-rewound", cursor, firstDamage)
        assertEquals(hit, model.sceneAt(cursor.longValue))
        val landed = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-jumpluff-handoff-first-hit.png").path))
        val rewound = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-jumpluff-handoff-first-hit-rewound.png").path))
        try {
            assertSameReplayRaster(landed, rewound, "Incinerate landing")
        } finally {
            landed.recycle()
            rewound.recycle()
        }
    }

    @Test fun secondIncinerateLandsOnItsOwnFrameAndTheOrangeTrailHoldsThroughShieldChoice() {
        val (model, review, archive) = loadMatch(
            reviewSecondDive = true, reviewThirdDive = true, reviewJumpluffHit = true,
        )
        assertEquals(review.recordingSha256, review.verifiedRecordingSha256)
        val start = requireNotNull(model.matchStartNanos)
        val videoToArchive = review.visualTime(start, review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(videoToArchive(pts))
        val before = at(164_470_022_222L)
        val hit = at(164_516_266_667L)
        val warning = at(165_294_355_556L)
        val choice = at(167_964_266_667L)
        val selected = at(168_802_766_667L)
        val release = at(172_873_233_333L)
        val lastVisible = at(173_172_633_333L)
        val concealed = at(173_237_933_333L)
        val second = model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.FAST_MOVE && it.atNanos == hit && it.side == "PLAYER"
        }
        assertEquals("Fast move · Incinerate · video reviewed", second.label)
        assertEquals(9_484_149_087_411L, second.sourceAtNanos)
        assertNull(second.finishingAttribution)
        val reviewedUses = model.eventMarkers.filter { it.label == "Fast move · Incinerate · video reviewed" }
        assertEquals(listOf(at(162_286_377_778L), hit), reviewedUses.map { it.atNanos })
        val hpRecheck = model.sceneAt(9_482_844_191_718L)
        assertEquals("Jumpluff", hpRecheck.opponentArtworkCombatant?.speciesName)
        assertNull(hpRecheck.reviewedFastMoveHp["OPPONENT"]?.damageTrailFraction)
        assertEquals("Jumpluff", model.sceneAt(hit).opponent?.speciesName)
        assertFalse(requireNotNull(model.sceneAt(hit).opponent).isFainted)

        val cursor = mount(model, before)
        val shield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val rail = compose.onNodeWithContentDescription("Opponent Jumpluff HP", useUnmergedTree = true)
        frame("dec05-jumpluff-second-before", cursor, before)
        val oldHp = requireNotNull(model.sceneAt(before).reviewedFastMoveHp["OPPONENT"])
        assertEquals(199f / 301, requireNotNull(oldHp.filledFraction), .002f)
        assertNull(oldHp.damageTrailFraction)
        frame("dec05-jumpluff-second-hit", cursor, hit)
        val landed = model.sceneAt(hit)
        val landedHp = requireNotNull(landed.reviewedFastMoveHp["OPPONENT"])
        assertEquals(144f / 301, requireNotNull(landedHp.filledFraction), .002f)
        assertEquals(199f / 301, requireNotNull(landedHp.damageTrailFraction), .002f)
        shield.assertDoesNotExist()
        rail.assertIsDisplayed()
        frame("dec05-jumpluff-second-warning", cursor, warning)
        assertEquals("Attack incoming!", model.sceneAt(warning).announcement)
        assertTrue(model.sceneAt(warning).chargeControlsHeld)
        assertNull(model.sceneAt(warning).reviewedShieldChoiceCount)
        frame("dec05-jumpluff-second-choice", cursor, choice)
        assertEquals(1, model.sceneAt(choice).reviewedShieldChoiceCount)
        shield.assertDoesNotExist()
        frame("dec05-jumpluff-second-shield", cursor, selected)
        val withShield = model.sceneAt(selected)
        val stalled = review.stalledReceivingCharges.singleOrNull()
        // The native prompt can fade over the first shield cells. The older
        // prelude ends the choice immediately when it has no reviewed fade.
        assertEquals(stalled?.shieldChoiceCount, withShield.reviewedShieldChoiceCount)
        stalled?.let { assertNull(model.sceneAt(at(it.phases.choiceClear)).reviewedShieldChoiceCount) }
        assertEquals("PLAYER", withShield.protectShield?.defendingSide)
        assertEquals(landedHp.filledFraction, withShield.reviewedFastMoveHp["OPPONENT"]?.filledFraction)
        assertEquals(landedHp.damageTrailFraction, withShield.reviewedFastMoveHp["OPPONENT"]?.damageTrailFraction)
        shield.assertIsDisplayed()
        rail.assertIsDisplayed()
        frame("dec05-jumpluff-second-banner", cursor, release)
        assertEquals("Jumpluff used Aerial Ace!", model.sceneAt(release).announcement)
        frame("dec05-jumpluff-second-last-trail", cursor, lastVisible)
        val lastTrail = requireNotNull(model.sceneAt(lastVisible).reviewedFastMoveHp["OPPONENT"]?.damageTrailFraction)
        assertEquals(199f / 301, lastTrail, .012f)
        frame("dec05-jumpluff-second-concealed", cursor, concealed)
        assertEquals(false, model.sceneAt(concealed).reviewedOpponentHpInFrame)
        rail.assertDoesNotExist()
        frame("dec05-jumpluff-second-hit-rewound", cursor, hit)
        assertEquals(landed, model.sceneAt(cursor.longValue))
        val firstFrame = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-jumpluff-second-hit.png").path))
        val rewound = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-jumpluff-second-hit-rewound.png").path))
        try {
            // SwiftShader can flip one edge pixel of the flame mask on a repeat draw.
            assertSameReplayRaster(firstFrame, rewound, "Second Incinerate landing", allowOneEdgePixel = true)
        } finally {
            firstFrame.recycle()
            rewound.recycle()
        }
    }

    @Test fun savedCompleteBarPaintsJumpluffsTrailBeforeTheLaterNumericReading() {
        val file = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val model = MatchReplayModel(archive)
        val firstOrange = 9_484_149_087_411L
        val warning = 9_485_470_962_180L
        val lastOrange = 9_486_129_266_180L
        val cursor = mount(model, firstOrange - 1)
        val rail = compose.onNodeWithContentDescription("Opponent Jumpluff HP", useUnmergedTree = true)
        fun checkOrangeInterior(expected: Boolean) {
            rail.assertIsDisplayed()
            val bar = rail.captureToImage().asAndroidBitmap()
            try {
                val hasOrange = (bar.width / 2 until bar.width * 3 / 5).any { x ->
                    val pixel = bar.getPixel(x, bar.height / 2)
                    Color.red(pixel) >= 235 && Color.green(pixel) in 120..180 && Color.blue(pixel) <= 40
                }
                assertEquals("Orange interior at ${cursor.longValue}", expected, hasOrange)
            } finally {
                bar.recycle()
            }
        }

        frame("dec05-archive-trail-before", cursor, firstOrange - 1)
        checkOrangeInterior(false)
        frame("dec05-archive-trail-first", cursor, firstOrange)
        val first = model.sceneAt(firstOrange)
        assertEquals("Jumpluff", first.opponent?.speciesName)
        assertFalse(requireNotNull(first.opponent).isFainted)
        assertEquals(91f / 189, requireNotNull(first.opponentHp?.filledFraction), .0001f)
        checkOrangeInterior(true)
        frame("dec05-archive-trail-warning", cursor, warning)
        checkOrangeInterior(true)
        frame("dec05-archive-trail-cleared", cursor, lastOrange + 1)
        assertNull(model.sceneAt(lastOrange + 1).opponentHp?.damageTrailFraction)
        checkOrangeInterior(false)
        frame("dec05-archive-trail-rewound", cursor, firstOrange)
        assertEquals(first, model.sceneAt(firstOrange))
        checkOrangeInterior(true)
        val before = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-archive-trail-first.png").path))
        val after = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-archive-trail-rewound.png").path))
        try {
            assertSameReplayRaster(before, after, "Archived Jumpluff trail")
        } finally {
            before.recycle()
            after.recycle()
        }
    }

    @Test fun turtonatorContractsAndClearsBeforeTheBallCountChanges() {
        val (model, review) = loadMatch()
        val start = requireNotNull(model.matchStartNanos)
        val motion = review.faintMotion.single()
        val contracted = review.at(motion.firstContractedVideoNanos, start)
        val clear = review.at(motion.firstClearVideoNanos, start)
        val cursor = mount(model, review.at(motion.lastFullSizeVideoNanos, start))
        val turtonator = compose.onNodeWithContentDescription("Turtonator")
        frame("faint-full", cursor, cursor.longValue)
        turtonator.assertExists()
        frame("faint-contracting", cursor, contracted)
        val contracting = model.sceneAt(cursor.longValue)
        assertTrue(requireNotNull(contracting.playerFaintVisualInterval).contraction)
        turtonator.assertExists()
        frame("faint-clear", cursor, clear)
        turtonator.assertDoesNotExist()
        frame("faint-rewound", cursor, contracted)
        assertEquals(contracting, model.sceneAt(cursor.longValue))
        turtonator.assertExists()

        val hp = compose.onNodeWithContentDescription("Opponent Cramorant HP")
        fun showsOrange(): Boolean {
            val bar = hp.captureToImage().asAndroidBitmap()
            return try {
                (0 until bar.width).any { x ->
                    val color = bar.getPixel(x, bar.height / 2)
                    Color.red(color) >= 245 && Color.green(color) in 135..177 && Color.blue(color) <= 20
                }
            } finally {
                bar.recycle()
            }
        }
        val lastReviewedTrail = start + 58_102_888_333L
        frame("cramorant-trail", cursor, lastReviewedTrail)
        assertTrue(showsOrange())
        val trail = requireNotNull(model.sceneAt(lastReviewedTrail).opponentHp?.damageTrailFraction)
        frame("cramorant-trail-clear", cursor, lastReviewedTrail + 1)
        assertTrue(!showsOrange())

        val firstHitHp = model.sceneAt(start + 48_927_148_233L).opponentHp
        assertEquals(.26455027f, requireNotNull(firstHitHp?.filledFraction), .00001f)
        val secondHitHp = model.sceneAt(start + 51_353_494_387L).opponentHp
        assertEquals(.18518518f, requireNotNull(secondHitHp?.filledFraction), .00001f)
        assertEquals(.2606383f, requireNotNull(secondHitHp?.damageTrailFraction), .00001f)

        val firstRestoredBar = start + 62_376_240_003L
        frame("cramorant-restored", cursor, firstRestoredBar)
        val restored = model.sceneAt(cursor.longValue)
        assertEquals(.26455027f, requireNotNull(restored.opponentHp?.filledFraction), .00001f)
        assertTrue(requireNotNull(model.sceneAt(firstRestoredBar - 1).opponentHp?.filledFraction) < .20f)
        compose.onNodeWithContentDescription("Cramorant").assertExists()
        turtonator.assertDoesNotExist()

        fun acceptedBar(name: String, offset: Long, expected: Float): Pair<Float, Bitmap> {
            val at = start + offset
            frame(name, cursor, at)
            val scene = model.sceneAt(at)
            assertEquals("Cramorant", scene.opponent?.speciesName)
            val fraction = requireNotNull(scene.opponentHp?.filledFraction)
            assertEquals(expected, fraction, .00001f)
            val bar = hp.captureToImage().asAndroidBitmap()
            assertEquals("The yellow rendered fill matches Cramorant's accepted HP", fraction, yellowFillFraction(bar), .025f)
            return fraction to bar
        }
        val firstOrdinaryBar = 46_327_557_464L
        val (earlierHp, earlierBar) = acceptedBar("cramorant-reviewed-earlier-hp", firstOrdinaryBar, .34920636f)
        assertTrue("The first corroborated return is a clean bar", !showsOrange())
        val (beforeIncinerate, preIncinerateBar) = acceptedBar("cramorant-reviewed-before-incinerate", 50_877_151_695L, .2606383f)
        assertTrue("The rendered bar still shows the accepted damage before the second Incinerate",
            yellowFillFraction(earlierBar) - yellowFillFraction(preIncinerateBar) > .06f)
        assertEquals("The pending orange trail reaches the accepted pre-Incinerate fill", beforeIncinerate, trail, .00001f)

        frame("cramorant-reviewed-hp-forward", cursor, firstRestoredBar)
        frame("cramorant-reviewed-hp-rewound", cursor, start + firstOrdinaryBar)
        assertEquals(earlierHp, requireNotNull(model.sceneAt(cursor.longValue).opponentHp?.filledFraction), 0f)
        val rewound = hp.captureToImage().asAndroidBitmap()
        assertTrue("Rewinding restores exactly the same Cramorant HP pixels", earlierBar.sameAs(rewound))
        rewound.recycle()
        earlierBar.recycle()
        preIncinerateBar.recycle()
    }

    private fun yellowFillFraction(bar: Bitmap): Float = (0 until bar.width).count { x ->
        val color = bar.getPixel(x, bar.height / 2)
        Color.red(color) >= 245 && Color.green(color) >= 210 && Color.blue(color) in 57..102
    }.toFloat() / bar.width

    private fun assertSameReplayRaster(before: Bitmap, after: Bitmap, moment: String, allowOneEdgePixel: Boolean = false) {
        assertEquals(before.width, after.width)
        assertEquals(before.height, after.height)
        val beforeRow = IntArray(before.width)
        val afterRow = IntArray(before.width)
        var changedPixels = 0
        var differentEdgePixels = 0
        for (y in 0 until before.height) {
            before.getPixels(beforeRow, 0, before.width, 0, y, before.width, 1)
            after.getPixels(afterRow, 0, after.width, 0, y, after.width, 1)
            for (x in beforeRow.indices) {
                val previous = beforeRow[x]
                val current = afterRow[x]
                if (previous == current) continue
                changedPixels++
                assertEquals("$moment opacity changed at ($x, $y)", Color.alpha(previous), Color.alpha(current))
                if (abs(Color.red(previous) - Color.red(current)) > 2 ||
                    abs(Color.green(previous) - Color.green(current)) > 2 ||
                    abs(Color.blue(previous) - Color.blue(current)) > 2) {
                    differentEdgePixels++
                    assertTrue("$moment changed at ($x, $y)", allowOneEdgePixel && differentEdgePixels == 1)
                }
            }
        }
        // The state and bounds are exact above. Ignore small emulator raster rounding at the edges.
        assertTrue("$changedPixels pixels changed at $moment after seeking",
            changedPixels <= before.width * before.height / 500)
    }

    private fun loadMatch(
        reviewSecondDive: Boolean = false, reviewThirdDive: Boolean = false, reviewJumpluffHit: Boolean = false,
    ):
        Triple<MatchReplayModel, ReplayVideoReview, MatchArchive> {
        val file = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val reviewedPixels = if (reviewSecondDive || reviewThirdDive) runBlocking {
            val secondBanner = if (reviewSecondDive) review.receivingFaints.single().bannerArticleId else null
            val charges = if (secondBanner == null) emptyList() else ReplayRecoveredChargeBannerReader.candidates(archive)
                .filter { it.clipped.articleId == secondBanner }
            ReplayEndingAnnouncements.read(archive, file::inputStream, onIncomplete = {},
                recoveredChargeCandidates = charges, readRecoveredChargeText = { _, _ -> null })
        } else null
        if (reviewSecondDive) assertEquals(ReplayRecoveredChargeBannerMethod.GLYPH_AGREEMENT,
            reviewedPixels?.recoveredChargeBanners?.single()?.method)
        if (reviewThirdDive) assertTrue(reviewedPixels?.earlyShieldedCharges.orEmpty().any {
            it.shieldCropArticleId == review.receivingPanelShields.single().shieldCropArticleId
        })
        val fastMoves = if (reviewJumpluffHit) mapOf(
            "Camerupt" to listOf(Move("Incinerate", PokemonType.FIRE, damage = 20, energy = 20, isFast = true, turns = 5)),
        ) else emptyMap()
        val model = MatchReplayModel(archive, fastMovesBySpeciesName = fastMoves,
            chargedMoveTypesByName = mapOf("DRAGONPULSE" to PokemonType.DRAGON),
            shieldImpactReadings = originalShieldReadings(file, archive), videoReview = review,
            recoveredChargeBanners = reviewedPixels?.recoveredChargeBanners.orEmpty(),
            shieldCountReviews = reviewedPixels?.shieldCountReviews.orEmpty(),
            earlyShieldedCharges = reviewedPixels?.earlyShieldedCharges.orEmpty())
        return Triple(model, review, archive)
    }

    private fun originalShieldReadings(file: File, archive: MatchArchive): List<ReplayShieldImpactReading> {
        val before = "a9dcb7fc-91de-432f-ad4e-ed37f02f925d"
        val showingWord = "8b333d67-6e1d-48de-83c6-6b60f3ba20d9"
        val exact = "9ee588b6-d13b-3f5e-884b-130aad891444"
        val candidates = ReplayVisibleShield.candidates(archive.articles).associateBy { it.row.articleId }
        val templates = mutableMapOf<String, ReplayBlockGlyphTemplate>()
        return ZipFile(file).use { zip ->
            runBlocking {
                listOf(exact, before, showingWord).mapNotNull { id ->
                    val candidate = candidates.getValue(id)
                    val crop = candidate.row.payload as ArchivedCropCaptured
                    val bytes = zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() }
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    assertEquals(crop.sha256, digest)
                    ReplayVisibleShield.inspect(candidate, bytes, readText = false, templates) { templates[id] = it }
                }
            }
        }.also {
            assertEquals(listOf(ReplayShieldImpactReading(before, true), ReplayShieldImpactReading(showingWord, true, exact)), it)
        }
    }

    private fun mount(model: MatchReplayModel, at: Long, arena: ReplayArenaChoice? = null) = mutableLongStateOf(at).also { cursor ->
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, arena = arena, preparedArt = art) }
    }

    private fun frame(name: String, cursor: androidx.compose.runtime.MutableLongState, at: Long) {
        compose.runOnIdle { cursor.longValue = at }
        File(frames, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
