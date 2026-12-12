package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.PairedReplayEvidence
import com.example.overdex.battle.replay.PairedReplayEvidenceBuilder
import com.example.overdex.battle.replay.ReplayAudioRecovery
import com.example.overdex.battle.replay.ReplayChargePhase
import com.example.overdex.battle.replay.ReplayChargePose
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayImpactLight
import com.example.overdex.battle.replay.ReplayReceivingChargeVisualReview
import com.example.overdex.battle.replay.ReplayRetainedSliverEvidence
import com.example.overdex.battle.replay.ReplayShieldImpactReading
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.battle.replay.ReplayVisibleShield
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayArenaChoice
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import com.example.overdex.ui.screens.observatory.spriteArtKey
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayCameraDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val frames get() = File(context.cacheDir, "charge-review")

    @Test fun recordedDragonPulseFramesAttackerAndDefenderAndRewinds() {
        val (model, review, withoutReviewedCamera) = loadDecemberFiveMatch()
        val start = requireNotNull(model.matchStartNanos)
        val recordedMotion = review.chargedMoveMotion.single()
        val phase = recordedMotion.interval { review.at(it, start) }
        val camera = requireNotNull(model.sceneAt(phase.releaseAtNanos).chargeCamera)
        assertTrue("The staged local review must include the native camera frames", camera.sourceReviewed)
        val cursor = mutableLongStateOf(camera.startedAtNanos - 1)
        val fixed = mutableStateOf(false)
        val rear = mutableStateOf(false)
        val hideAttacker = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        val actor = model.sceneAt(camera.attackerFramedAtNanos).player
        val actorKeys = listOf(requireNotNull(actor.spriteArtKey(back = true)), requireNotNull(actor.spriteArtKey(back = false)))
        val concealedArt = art + actorKeys.associateWith { key ->
            val prepared = requireNotNull(art[key]) { "Turtonator's $key must be prepared for an immediate seek" }
            prepared.copy(image = Bitmap.createBitmap(prepared.image.width, prepared.image.height,
                Bitmap.Config.ARGB_8888).asImageBitmap())
        }
        compose.setContent {
            val at = cursor.longValue
            val scene = model.sceneAt(at)
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(scene.copy(chargeCamera = scene.chargeCamera.takeUnless { fixed.value },
                    playerFacesCamera = scene.playerFacesCamera && !rear.value), at, context,
                    arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = if (hideAttacker.value) concealedArt else art)
            }
        }
        fun draw(at: Long, fixedStage: Boolean = false, rearArtwork: Boolean = false, hideArtwork: Boolean = false) {
            compose.runOnIdle {
                cursor.longValue = at
                fixed.value = fixedStage
                rear.value = rearArtwork
                hideAttacker.value = hideArtwork
            }
            compose.waitForIdle()
        }
        fun closeToCenter(frame: Rect, stage: Rect) = abs(frame.center.x - stage.center.x)
        val stage = compose.onNodeWithTag(STAGE).fetchSemanticsNode().boundsInRoot
        val held = compose.onNodeWithContentDescription("Charging move", useUnmergedTree = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield", useUnmergedTree = true)
        val controls = compose.onNodeWithText("Dragon Pulse")

        val preparation = maxOf(camera.attackerFramedAtNanos, phase.preparationAtNanos + 1)
        val firstFront = review.at(67_030_866_667L, start)
        val firstWithoutFront = review.at(74_036_944_444L, start)
        assertFalse("Before the recorded orbit, Turtonator presents its ordinary rear view",
            model.sceneAt(camera.startedAtNanos - 1).playerFacesCamera)
        assertFalse(model.sceneAt(firstFront - 1).playerFacesCamera)
        assertTrue(model.sceneAt(firstFront).playerFacesCamera)
        assertTrue("The reviewed attacker close-up shows Turtonator's face", model.sceneAt(preparation).playerFacesCamera)
        assertTrue(model.sceneAt(firstWithoutFront - 1).playerFacesCamera)
        assertFalse(model.sceneAt(firstWithoutFront).playerFacesCamera)
        draw(preparation, fixedStage = true)
        val fixedAttacker = spriteBounds("Turtonator")
        val fixedHp = spriteBounds("Player Turtonator HP")
        val fixedHud = resourceBounds()
        val fixedPreparation = frame("preparation-fixed")
        draw(preparation)
        held.assertIsDisplayed()
        controls.assertDoesNotExist()
        shield.assertDoesNotExist()
        val framedAttacker = spriteBounds("Turtonator")
        val framedHp = spriteBounds("Player Turtonator HP")
        assertTrue("Preparation enlarges the attacker", framedAttacker.width > fixedAttacker.width + 1f)
        assertTrue("Preparation moves the attacker toward the center", closeToCenter(framedAttacker, stage) < closeToCenter(fixedAttacker, stage))
        assertTrue("The HP bar shares the battlefield zoom", framedHp.width > fixedHp.width + 1f)
        assertEquals("The resource HUD remains fixed", fixedHud, resourceBounds())
        val frontPreparation = frame("preparation")
        assertFalse("The attacker framing is rendered", fixedPreparation.sameAs(frontPreparation))
        draw(preparation, hideArtwork = true)
        val frontFoot = visibleSpriteBottom(frontPreparation, captureStage())
        draw(preparation, rearArtwork = true)
        val rearPreparation = frame("preparation-rear-control")
        assertFalse("The same camera renders different artwork for the selected front view", frontPreparation.sameAs(rearPreparation))
        assertEquals("Facing keeps the player's HP bar on the same anchor", framedHp, spriteBounds("Player Turtonator HP"))
        draw(preparation, rearArtwork = true, hideArtwork = true)
        val rearFoot = visibleSpriteBottom(rearPreparation, captureStage())
        assertTrue("Front and rear visible feet are within three pixels ($frontFoot and $rearFoot)", abs(frontFoot - rearFoot) <= 3)

        draw(camera.panAtNanos)
        val attackerAtPanStart = spriteBounds("Turtonator")
        val flightAt = maxOf(phase.projectileDepartureAtNanos + 40_000_000L,
            camera.panAtNanos + (camera.recipientFramedAtNanos - camera.panAtNanos) / 2)
        assertTrue("Sample the camera pan before the shield appears", flightAt in camera.panAtNanos until phase.shieldAtNanos)
        draw(flightAt, fixedStage = true)
        val fixedFlight = frame("flight-fixed")
        draw(flightAt)
        projectile.assertIsDisplayed()
        shield.assertDoesNotExist()
        assertTrue("The pan leaves the attacker toward the left of the stage",
            spriteBounds("Turtonator").center.x < attackerAtPanStart.center.x - 1f)
        assertFalse("The flight is drawn during a camera transition", fixedFlight.sameAs(frame("flight")))
        assertEquals(fixedHud, resourceBounds())

        draw(phase.contactAtNanos, fixedStage = true)
        val fixedRecipient = spriteBounds("Cramorant")
        val fixedShield = spriteBounds("Opponent Protect Shield")
        val fixedContact = frame("contact-fixed")
        draw(phase.contactAtNanos)
        shield.assertIsDisplayed()
        compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Cramorant blocked", substring = true).assertIsDisplayed()
        val recipient = spriteBounds("Cramorant")
        val contactShield = spriteBounds("Opponent Protect Shield")
        assertTrue("Receipt moves the defender toward the center", closeToCenter(recipient, stage) < closeToCenter(fixedRecipient, stage))
        assertTrue("The shield follows the defender into the receipt frame", closeToCenter(contactShield, stage) < closeToCenter(fixedShield, stage))
        assertTrue("The shield remains over the defender", recipient.overlaps(contactShield))
        assertEquals(fixedHud, resourceBounds())
        val contact = frame("contact")
        assertFalse("Receipt framing differs from the fixed stage", fixedContact.sameAs(contact))
        val contactScene = model.sceneAt(phase.contactAtNanos)
        val strike = contactScene.chargedMoveActions.single { it.moveName == "Dragon Pulse" }
        assertEquals("PLAYER", strike.side)
        assertEquals(phase.releaseAtNanos, strike.startedAtNanos)
        assertTrue(strike.hitsProtectShield)
        assertEquals("OPPONENT", contactScene.protectShield?.defendingSide)
        assertEquals(0L, requireNotNull(contactScene.protectShield).nanosSinceImpact)
        assertEquals(withoutReviewedCamera.sceneAt(phase.contactAtNanos).chargedMoveActions, contactScene.chargedMoveActions)
        assertEquals(withoutReviewedCamera.sceneAt(phase.contactAtNanos).protectShield, contactScene.protectShield)
        fun marker(replay: MatchReplayModel) = replay.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE && recordedMotion.chargeArticleId in it.sourceArticleIds
        }
        assertEquals("Camera review keeps the ledger's Dragon Pulse marker and source time", marker(withoutReviewedCamera), marker(model))

        val ordinaryAt = maxOf(camera.clearAtNanos, phase.controlsReturnAtNanos)
        assertTrue("Controls return before the next charge preparation", ordinaryAt < phase.followingPreparationAtNanos)
        draw(ordinaryAt, fixedStage = true)
        val fixedControls = controls.fetchSemanticsNode().boundsInRoot
        val fixedOrdinary = frame("ordinary-fixed")
        draw(ordinaryAt)
        controls.assertIsDisplayed()
        shield.assertDoesNotExist()
        assertEquals(fixedControls, controls.fetchSemanticsNode().boundsInRoot)
        assertTrue("The stage returns exactly to the normal frame", fixedOrdinary.sameAs(frame("ordinary")))
        assertFalse(model.sceneAt(ordinaryAt).playerFacesCamera)
        assertFalse(model.sceneAt(requireNotNull(model.matchEndNanos)).playerFacesCamera)

        draw(phase.contactAtNanos)
        assertEquals(recipient, spriteBounds("Cramorant"))
        assertEquals(contactShield, spriteBounds("Opponent Protect Shield"))
        assertTrue("Reverse seeking restores the same receipt pixels", contact.sameAs(frame("contact-rewound")))
        draw(preparation)
        assertTrue("Reverse seeking restores the same front-facing pixels", frontPreparation.sameAs(frame("preparation-rewound")))
    }

    @Test fun pairedNovemberAerialAceFramesTheShieldFromSavedEvidence() {
        val moonFile = File(frames, "moon.zip")
        val pixelFile = File(frames, "pixel.zip")
        assumeTrue("Both November 22 recordings are required", moonFile.isFile && pixelFile.isFile)
        val moon = moonFile.inputStream().use(MatchArchivePackageReader::read)
        val pixel = pixelFile.inputStream().use(MatchArchivePackageReader::read)
        val paired = PairedReplayEvidenceBuilder.build(moon, pixel,
            PairedReplayEvidenceBuilder.proposedAnchors(moon, pixel))
        val model = MatchReplayModel(moon, chargedMoveTypesByName = mapOf("AERIALACE" to PokemonType.FLYING)).pairedWith(paired)
        val start = requireNotNull(model.matchStartNanos)
        val contactAt = start + 108_415_077_546L
        val atContact = model.sceneAt(contactAt)
        val camera = requireNotNull(atContact.chargeCamera)
        assertEquals("PLAYER", camera.attackingSide)
        assertFalse(camera.sourceReviewed)
        assertEquals("OPPONENT", atContact.protectShield?.defendingSide)
        assertEquals(0L, requireNotNull(atContact.protectShield).nanosSinceImpact)
        val cursor = mutableLongStateOf(contactAt)
        val fixed = mutableStateOf(true)
        val rear = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val at = cursor.longValue
            val scene = model.sceneAt(at)
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(scene.copy(chargeCamera = scene.chargeCamera.takeUnless { fixed.value },
                    playerFacesCamera = scene.playerFacesCamera && !rear.value), at, context,
                    arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        val fixedDefender = spriteBounds("Gourgeist")
        val fixedShield = spriteBounds("Opponent Protect Shield")
        val fixedHud = resourceBounds()
        val fixedContact = frame("contact-fixed", "aerial-ace")
        compose.runOnIdle { fixed.value = false }
        val defender = spriteBounds("Gourgeist")
        val shield = spriteBounds("Opponent Protect Shield")
        assertTrue("The saved paired recipient and shield are reframed together", defender.overlaps(shield) &&
            defender.center.x < fixedDefender.center.x - 1f && shield.center.x < fixedShield.center.x - 1f)
        assertEquals(fixedHud, resourceBounds())
        val contact = frame("contact", "aerial-ace")
        assertFalse(fixedContact.sameAs(contact))

        // Moondrop shows the player's Jumpluff facing the camera as it releases its attack.
        val releaseAt = atContact.chargedMoveActions.single { it.moveName == "Aerial Ace" }.startedAtNanos
        val firstFramedRelease = maxOf(releaseAt, camera.attackerFramedAtNanos)
        val releaseFraming = firstFramedRelease + (camera.panAtNanos - firstFramedRelease) / 2
        assertTrue(releaseFraming in camera.attackerFramedAtNanos until camera.panAtNanos)
        val release = model.sceneAt(releaseFraming)
        assertTrue(release.playerFacesCamera)
        assertTrue(art.containsKey(requireNotNull(release.player.spriteArtKey(back = false))))
        val aerialAce = release.chargedMoveActions.single { it.moveName == "Aerial Ace" }
        assertEquals("PLAYER", aerialAce.side)
        assertEquals(ReplayChargePhase.STRIKING, aerialAce.phase)
        assertTrue(aerialAce.hitsProtectShield)
        compose.runOnIdle { cursor.longValue = releaseFraming }
        val front = frame("release-front", "aerial-ace")
        val playerHp = spriteBounds("Player Jumpluff HP")
        compose.runOnIdle { rear.value = true }
        assertFalse("The close-up renders the front Jumpluff artwork", front.sameAs(frame("release-rear-control", "aerial-ace")))
        assertEquals(playerHp, spriteBounds("Player Jumpluff HP"))

        assertFalse(model.sceneAt(camera.startedAtNanos - 1).playerFacesCamera)
        assertFalse(model.sceneAt(camera.clearAtNanos).playerFacesCamera)
        compose.runOnIdle {
            cursor.longValue = camera.clearAtNanos
            rear.value = false
        }
        val wide = frame("wide", "aerial-ace")
        compose.runOnIdle {
            fixed.value = true
            rear.value = true
        }
        assertTrue(wide.sameAs(frame("wide-fixed", "aerial-ace")))
        compose.runOnIdle {
            cursor.longValue = contactAt
            fixed.value = false
            rear.value = false
        }
        assertEquals(defender, spriteBounds("Gourgeist"))
        assertEquals(shield, spriteBounds("Opponent Protect Shield"))
        assertTrue(contact.sameAs(frame("contact-rewound", "aerial-ace")))
        compose.runOnIdle { cursor.longValue = releaseFraming }
        assertTrue(front.sameAs(frame("release-rewound", "aerial-ace")))
    }

    @Test fun pixelPairedAerialAceRestoresTheNearShieldAndFrontFacingGourgeist() {
        val fixture = loadPixelAerialAce()
        val model = fixture.replay()
        val start = requireNotNull(model.matchStartNanos)
        val contactAt = fixture.archivedBlockAtNanos
        assertEquals(106_938_240_644L, contactAt - start)
        val archiveOnly = fixture.replay(showPanel = false)
        val baseline = archiveOnly.sceneAt(contactAt)
        assertNull("The panel input restores the shield for this archive", baseline.protectShield)
        val contactScene = model.sceneAt(contactAt)
        val shieldStyle = requireNotNull(contactScene.protectShield)
        assertEquals("PLAYER", shieldStyle.defendingSide)
        assertEquals(0L, shieldStyle.nanosSinceImpact)
        assertEquals(baseline.playerResources, contactScene.playerResources)
        assertEquals("Gourgeist (Average)", contactScene.player?.speciesName)
        assertEquals("Jumpluff", contactScene.opponent?.speciesName)
        val strike = contactScene.chargedMoveActions.single()
        assertEquals("Aerial Ace", strike.moveName)
        assertEquals("OPPONENT", strike.side)
        assertEquals(PokemonType.FLYING, strike.type)
        assertTrue(strike.hitsProtectShield)
        assertEquals(1f, ReplayChargePose.at(strike, player = false).projectileProgress, 0f)
        val camera = requireNotNull(contactScene.chargeCamera)
        assertEquals("OPPONENT", camera.attackingSide)
        assertFalse(model.sceneAt(camera.startedAtNanos - 1).playerFacesCamera)
        assertTrue("The receiving close-up shows the nearby Pokémon's front", contactScene.playerFacesCamera)

        val cursor = mutableLongStateOf(contactAt)
        val fixed = mutableStateOf(true)
        val rear = mutableStateOf(false)
        val showBaseline = mutableStateOf(true)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        assertTrue(art.containsKey(requireNotNull(contactScene.player.spriteArtKey(back = false))))
        compose.setContent {
            val at = cursor.longValue
            val scene = if (showBaseline.value) archiveOnly.sceneAt(at) else model.sceneAt(at)
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(scene.copy(chargeCamera = scene.chargeCamera.takeUnless { fixed.value },
                    playerFacesCamera = scene.playerFacesCamera && !rear.value), at, context,
                    arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        val gourgeist = requireNotNull(contactScene.player).displayName
        val shield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val shadowBall = compose.onNodeWithContentDescription("Player charged move 2: Shadow Ball", useUnmergedTree = true)
        shield.assertDoesNotExist()
        val archiveOnlyContact = frame("contact-baseline", "pixel-aerial-ace")
        compose.runOnIdle { showBaseline.value = false }
        val fixedShield = spriteBounds("Player Protect Shield")
        val fixedHud = resourceBounds()
        val fixedContact = frame("contact-fixed", "pixel-aerial-ace")
        compose.runOnIdle { fixed.value = false }
        shield.assertIsDisplayed()
        compose.onNodeWithContentDescription("Opponent Protect Shield", useUnmergedTree = true).assertDoesNotExist()
        val recipient = spriteBounds(gourgeist)
        val framedShield = spriteBounds("Player Protect Shield")
        assertTrue(framedShield.overlaps(recipient))
        assertTrue("The near shield moves toward center during the receiving shot", framedShield.center.x > fixedShield.center.x + 1f)
        // At the endpoint the icon has fully faded into the shield, but retains its positioned node.
        assertTrue("The projectile lands on the screen-space shield", framedShield.contains(projectile.fetchSemanticsNode().boundsInRoot.center))
        assertEquals(fixedHud, resourceBounds())
        val contact = frame("contact-front", "pixel-aerial-ace")
        assertFalse(archiveOnlyContact.sameAs(contact))
        assertFalse(fixedContact.sameAs(contact))
        compose.runOnIdle { rear.value = true }
        assertFalse("The receiving shot draws the front Gourgeist artwork", contact.sameAs(frame("contact-rear-control", "pixel-aerial-ace")))
        assertEquals(framedShield, spriteBounds("Player Protect Shield"))

        val flightAt = contactAt - 30_000_000L
        val flying = model.sceneAt(flightAt).chargedMoveActions.single { it.moveName == "Aerial Ace" }
        assertTrue(ReplayChargePose.at(flying, player = false).projectileProgress in 0.001f..0.999f)
        compose.runOnIdle {
            cursor.longValue = flightAt
            rear.value = false
        }
        projectile.assertIsDisplayed()
        frame("flight", "pixel-aerial-ace")
        val returnPanAt = requireNotNull((contactAt until camera.clearAtNanos).step(5_000_000L).firstOrNull { at ->
            val tail = model.sceneAt(at)
            tail.chargeCamera != null && tail.chargedMoveActions.isEmpty()
        }) { "Use a frame after the action clears while the camera is still returning" }
        compose.runOnIdle { cursor.longValue = returnPanAt }
        shadowBall.assertDoesNotExist()
        frame("return-pan-controls-hidden", "pixel-aerial-ace")
        val wideAt = maxOf(camera.clearAtNanos, contactAt + shieldStyle.fadeDelayNanos + shieldStyle.fadeNanos + 1)
        assertFalse(model.sceneAt(wideAt).playerFacesCamera)
        compose.runOnIdle { cursor.longValue = wideAt }
        shield.assertDoesNotExist()
        shadowBall.assertIsDisplayed()
        val wide = frame("wide-rear", "pixel-aerial-ace")
        compose.runOnIdle {
            fixed.value = true
            rear.value = true
        }
        assertTrue(wide.sameAs(frame("wide-fixed", "pixel-aerial-ace")))
        compose.runOnIdle {
            cursor.longValue = contactAt
            fixed.value = false
            rear.value = false
        }
        assertEquals(framedShield, spriteBounds("Player Protect Shield"))
        assertTrue(contact.sameAs(frame("contact-rewound", "pixel-aerial-ace")))
    }

    @Test fun pixelReviewedReceivingShotUsesNativeTimingForOneAerialAceDefense() {
        val fixture = loadPixelAerialAce()
        val path = File(context.filesDir, "replay_video_reviews/${fixture.archive.matchId}.json")
        assumeTrue("Stage the checked native Pixel receiving-shot review", path.isFile)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, fixture.archive))
        val timing = review.receivingCharges.single()
        val clock = requireNotNull(review.calibratedClock(fixture.archive))
        fun time(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val selectedAt = time(timing.shieldSelectedVideoNanos)
        val offscreenAt = time(timing.shieldOffscreenVideoNanos)
        val returningShieldAt = time(timing.shieldReturnVideoNanos)
        val contactAt = time(timing.contactVideoNanos)
        val blockAt = time(timing.blockedVideoNanos)
        val blockClearAt = time(requireNotNull(timing.blockedClearVideoNanos))
        val clearAt = time(timing.shieldClearVideoNanos)
        val wideAt = time(timing.camera.wideVideoNanos)
        val controlsAt = time(timing.controlsReturnVideoNanos)
        val facing = requireNotNull(timing.camera.playerFacing)
        val frontAt = time(facing.frontVideoNanos)
        val rearAt = time(facing.clearFrontVideoNanos)
        val model = fixture.replay(review)
        val unreviewed = fixture.replay()
        val start = requireNotNull(model.matchStartNanos)
        fun scene(at: Long) = model.sceneAt(at)
        fun seconds(at: Long) = (at - start) / 1_000_000_000.0
        assertEquals(100.981, seconds(selectedAt), .04)
        assertEquals(105.522, seconds(time(timing.camera.moveInVideoNanos)), .04)
        assertEquals(106.179, seconds(time(timing.camera.panVideoNanos)), .04)
        assertEquals(106.531, seconds(contactAt), .04)
        assertEquals(106.903, seconds(blockAt), .04)
        assertEquals(107.406, seconds(clearAt), .04)
        assertEquals(107.689, seconds(rearAt), .04)
        assertTrue(seconds(wideAt) in 107.88..107.99)
        assertEquals(108.185, seconds(controlsAt), .04)

        val archivedReleasedAt = fixture.archive.articles.single { it.articleId == timing.bannerArticleId }.monotonicTimeNanos
        assertEquals(start + 106_332_146_208L, archivedReleasedAt)
        assertEquals(start + 106_938_240_644L, fixture.archivedBlockAtNanos)
        fun releaseMarker(replay: MatchReplayModel) = replay.eventMarkers.single { marker ->
            marker.kind == ReplayEventMarkerKind.CHARGED_MOVE && timing.bannerArticleId in marker.sourceArticleIds
        }
        val marker = releaseMarker(model)
        assertEquals(archivedReleasedAt, marker.sourceAtNanos)
        assertEquals(releaseMarker(unreviewed).atNanos, marker.atNanos)
        assertTrue(PIXEL_ACE_PANEL in marker.sourceArticleIds)
        assertEquals(unreviewed.eventMarkers.filter { it.kind == ReplayEventMarkerKind.SHIELD },
            model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.SHIELD })

        assertNull(scene(selectedAt - 1).protectShield)
        val selected = requireNotNull(scene(selectedAt).protectShield)
        assertEquals("PLAYER", selected.defendingSide)
        assertEquals(selectedAt - contactAt, selected.nanosSinceImpact)
        assertNull(unreviewed.sceneAt(selectedAt).protectShield)
        assertNotNull(scene(offscreenAt - 1).protectShield)
        assertNull(scene(offscreenAt).protectShield)
        assertNull(scene(returningShieldAt - 1).protectShield)
        assertEquals(returningShieldAt - contactAt, requireNotNull(scene(returningShieldAt).protectShield).nanosSinceImpact)
        assertFalse(scene(frontAt - 1).playerFacesCamera)
        assertTrue(scene(frontAt).playerFacesCamera)
        assertTrue(scene(rearAt - 1).playerFacesCamera)
        assertFalse(scene(rearAt).playerFacesCamera)

        val contactScene = scene(contactAt)
        val camera = requireNotNull(contactScene.chargeCamera)
        assertTrue(camera.sourceReviewed)
        assertEquals("OPPONENT", camera.attackingSide)
        assertEquals(time(timing.camera.moveInVideoNanos), camera.startedAtNanos)
        assertEquals(time(timing.camera.panVideoNanos), camera.panAtNanos)
        assertEquals(wideAt, camera.clearAtNanos)
        assertEquals(-1L, requireNotNull(scene(contactAt - 1).protectShield).nanosSinceImpact)
        val contact = requireNotNull(contactScene.protectShield)
        assertEquals("PLAYER", contact.defendingSide)
        assertEquals(0L, contact.nanosSinceImpact)
        val strike = contactScene.chargedMoveActions.single()
        assertEquals("Aerial Ace", strike.moveName)
        assertEquals("OPPONENT", strike.side)
        assertEquals(time(timing.releaseVideoNanos), strike.startedAtNanos)
        assertTrue(strike.hitsProtectShield)
        assertEquals(1f, ReplayChargePose.at(strike, player = false).projectileProgress, 0f)
        for (at in listOf(blockAt, fixture.archivedBlockAtNanos, clearAt - 1)) {
            val after = scene(at)
            assertEquals("PLAYER", after.protectShield?.defendingSide)
            assertEquals(at - contactAt, requireNotNull(after.protectShield).nanosSinceImpact)
            assertEquals(strike.startedAtNanos, after.chargedMoveActions.single { it.moveName == "Aerial Ace" }.startedAtNanos)
        }
        assertFalse(scene(blockAt - 1).announcement.orEmpty().contains("blocked", ignoreCase = true))
        assertTrue(scene(blockAt).announcement.orEmpty().contains("blocked", ignoreCase = true))
        assertNull(scene(clearAt).protectShield)
        assertTrue(scene(clearAt).chargedMoveActions.isEmpty())
        assertEquals(unreviewed.sceneAt(fixture.archivedBlockAtNanos).playerResources, scene(fixture.archivedBlockAtNanos).playerResources)

        val cursor = mutableLongStateOf(selectedAt - 1)
        val rearControl = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                val projection = scene(at)
                ReplayBattlefield(projection.copy(playerFacesCamera = projection.playerFacesCamera && !rearControl.value),
                    at, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        fun draw(at: Long) { compose.runOnIdle { cursor.longValue = at } }
        fun rendered(name: String) = frame(name, "pixel-timed-ace")
        val shield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val shadowBall = compose.onNodeWithContentDescription("Player charged move 2: Shadow Ball", useUnmergedTree = true)
        val blocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val wrongBlock = compose.onNodeWithTag("replay-blocked-opponent", useUnmergedTree = true)
        fun bodyCut(window: ReplayReceivingChargeVisualReview.OutOfFrame,
                    player: Boolean, shieldVisible: Boolean) {
            val absentAt = time(window.firstAbsentVideoNanos)
            val before = scene(absentAt - 1)
            val absent = scene(absentAt)
            val actor = requireNotNull(if (player) before.player else before.opponent)
            assertEquals(actor, if (player) absent.player else absent.opponent)
            assertEquals(if (player) before.playerHp else before.opponentHp, if (player) absent.playerHp else absent.opponentHp)
            assertEquals(if (shieldVisible) "PLAYER" else null, absent.protectShield?.defendingSide)
            val body = compose.onNodeWithContentDescription(actor.displayName, useUnmergedTree = true)
            assertTrue(if (player) before.playerBodyInFrame else before.opponentBodyInFrame)
            draw(absentAt - 1)
            body.assertExists()
            assertFalse(if (player) absent.playerBodyInFrame else absent.opponentBodyInFrame)
            draw(absentAt)
            body.assertDoesNotExist()
            if (shieldVisible) shield.assertIsDisplayed() else shield.assertDoesNotExist()
            draw(time(window.firstVisibleVideoNanos))
            body.assertExists()
        }
        shield.assertDoesNotExist()
        draw(selectedAt)
        shield.assertIsDisplayed()
        projectile.assertDoesNotExist()
        val selectionFrame = rendered("selected-shield")
        bodyCut(requireNotNull(timing.playerBodyOutOfFrame), player = true, shieldVisible = true)
        bodyCut(requireNotNull(timing.opponentBodyOutOfFrame), player = false, shieldVisible = false)
        draw(offscreenAt)
        shield.assertDoesNotExist()
        rendered("attacker-shot").recycle()
        draw(time(timing.projectileDepartureVideoNanos) + 10_000_000L)
        projectile.assertIsDisplayed()
        rendered("pan-flight").recycle()
        draw(contactAt)
        shield.assertIsDisplayed()
        val shieldBounds = spriteBounds("Player Protect Shield")
        assertTrue(shieldBounds.contains(projectile.fetchSemanticsNode().boundsInRoot.center))
        val contactFrame = rendered("contact-front")
        compose.runOnIdle { rearControl.value = true }
        val contactRear = rendered("contact-rear-control")
        assertFalse(contactFrame.sameAs(contactRear))
        assertEquals(shieldBounds, spriteBounds("Player Protect Shield"))
        contactRear.recycle()
        compose.runOnIdle { rearControl.value = false }
        draw(blockAt)
        shield.assertIsDisplayed()
        blocked.assertIsDisplayed()
        wrongBlock.assertDoesNotExist()
        rendered("blocked").recycle()
        draw(clearAt)
        shield.assertDoesNotExist()
        shadowBall.assertDoesNotExist()
        rendered("shield-cleared").recycle()
        draw(wideAt)
        shadowBall.assertDoesNotExist()
        rendered("wide-without-controls").recycle()
        draw(controlsAt - 1)
        shadowBall.assertDoesNotExist()
        draw(controlsAt)
        shadowBall.assertIsDisplayed()
        assertTrue(blockClearAt > controlsAt)
        blocked.assertIsDisplayed()
        rendered("controls-return").recycle()
        draw(blockClearAt - 1)
        blocked.assertIsDisplayed()
        draw(blockClearAt)
        blocked.assertDoesNotExist()
        draw(contactAt)
        assertEquals(shieldBounds, spriteBounds("Player Protect Shield"))
        val rewound = rendered("contact-rewound")
        assertTrue(contactFrame.sameAs(rewound))
        draw(selectedAt)
        val reselection = rendered("selection-rewound")
        assertTrue(selectionFrame.sameAs(reselection))
        listOf(selectionFrame, contactFrame, rewound, reselection).forEach(Bitmap::recycle)
    }

    @Test fun pixelReviewedUnshieldedAerialAceKeepsSavedCreditAndSeparatesHitFromDeparture() {
        val fixture = loadPixelAerialAce()
        val path = File(context.filesDir, "replay_video_reviews/${fixture.archive.matchId}.json")
        assumeTrue("Stage the checked native Pixel finishing-shot review", path.isFile)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, fixture.archive))
        val timing = review.receivingFinishes.single()
        val clock = requireNotNull(review.calibratedClock(fixture.archive))
        fun time(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val prepAt = time(timing.preparationVideoNanos)
        val throwAt = time(timing.projectileDepartureVideoNanos)
        val contactAt = time(timing.contactVideoNanos)
        val flightAt = throwAt + (contactAt - throwAt) / 2L
        val strikeClearAt = time(timing.strikeClearVideoNanos)
        val orangeAt = time(timing.orangeAtVideoNanos)
        val barClearAt = time(timing.barClearVideoNanos)
        val wideAt = time(timing.camera.wideVideoNanos)
        val faintAt = time(timing.faintStartVideoNanos)
        val faintClearAt = time(timing.faintClearVideoNanos)
        val burstAt = time(timing.burstStartVideoNanos)
        val burstClearAt = time(timing.burstClearVideoNanos)

        val evidence = loadPixelAerialAceFinish(fixture)
        val model = fixture.replay(review, finish = evidence)
        val baseline = fixture.replay(finish = evidence)
        val start = requireNotNull(model.matchStartNanos)
        val credit = baseline.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
        assertEquals(listOf(credit), model.finishingChargeAssociations.filter { it.moveName == "Aerial Ace" })
        assertEquals("Jumpluff", credit.attackerSpeciesName)
        assertEquals("OPPONENT", credit.attackingSide)
        assertTrue(credit.recipientSpeciesName.startsWith("Gourgeist"))
        assertEquals("PLAYER", credit.recipientSide)
        assertNull(credit.reception)
        assertEquals(start + 133_003_438_553L, credit.moveSourceAtNanos)
        assertEquals(start + 134_310_588_672L, credit.faintSourceAtNanos)
        fun marker(replay: MatchReplayModel, kind: ReplayEventMarkerKind) = replay.eventMarkers.single {
            it.kind == kind && it.finishingAttribution == credit
        }
        val faintMarker = marker(model, ReplayEventMarkerKind.FAINT)
        val moveMarker = marker(model, ReplayEventMarkerKind.CHARGED_MOVE)
        assertEquals(marker(baseline, ReplayEventMarkerKind.FAINT), faintMarker)
        assertEquals(marker(baseline, ReplayEventMarkerKind.CHARGED_MOVE), moveMarker)
        assertEquals(start + 135_952_992_649L, faintMarker.atNanos)
        assertTrue(timing.bannerArticleId in moveMarker.sourceArticleIds)
        assertEquals(faintMarker.atNanos,
            fixture.archive.articles.single { it.articleId == timing.aftermathCropArticleId }.monotonicTimeNanos)

        assertEquals(146_608_711_111L, timing.contactVideoNanos)
        assertEquals(146_772_888_889L, timing.orangeAtVideoNanos)
        assertEquals(149_035_755_556L, timing.burstStartVideoNanos)
        assertEquals(148_380_966_667L, timing.camera.wideVideoNanos)
        assertTrue(contactAt < credit.moveSourceAtNanos)
        val landing = model.sceneAt(contactAt)
        val camera = requireNotNull(landing.chargeCamera)
        assertTrue(camera.sourceReviewed)
        assertEquals(time(timing.camera.panVideoNanos), camera.panAtNanos)
        assertEquals(wideAt, camera.clearAtNanos)
        assertTrue(landing.playerFacesCamera)
        assertFalse(model.sceneAt(wideAt).playerFacesCamera)
        val activeFlight = model.sceneAt(flightAt).chargedMoveActions.single()
        assertTrue(ReplayChargePose.at(activeFlight, player = false).projectileProgress in 0.001f..0.999f)
        val hit = landing.chargedMoveActions.single()
        assertEquals("Aerial Ace", hit.moveName)
        assertEquals("OPPONENT", hit.side)
        assertEquals(time(timing.releaseVideoNanos), hit.startedAtNanos)
        assertEquals(activeFlight.startedAtNanos, hit.startedAtNanos)
        assertFalse(hit.hitsProtectShield)
        assertEquals(credit, hit.finishingAssociation)
        assertEquals(1f, ReplayChargePose.at(hit, player = false).projectileProgress, 0f)
        assertTrue(model.sceneAt(strikeClearAt).chargedMoveActions.isEmpty())
        assertTrue(ReplayChargePose.at(baseline.sceneAt(contactAt).chargedMoveActions.single(), player = false).projectileProgress < 1f)

        for (at in listOf(prepAt, flightAt, contactAt, orangeAt, wideAt, faintAt, burstClearAt)) {
            assertNull(model.sceneAt(at).protectShield)
            assertTrue(model.sceneAt(at).blockedCalloutSides.isEmpty())
        }
        val trail = timing.orangeColumns.toFloat() / timing.barColumns
        assertEquals(26f / 152f, trail, 0f)
        assertTrue((landing.playerHp?.filledFraction ?: 0f) > 0f)
        for (at in listOf(orangeAt, barClearAt - 1)) {
            val hp = requireNotNull(model.sceneAt(at).playerHp)
            assertEquals(0f, requireNotNull(hp.filledFraction), 0f)
            assertEquals(trail, requireNotNull(hp.damageTrailFraction), 0f)
        }
        assertNull(model.sceneAt(barClearAt).playerHp)
        assertNull(model.sceneAt(wideAt).chargeCamera)
        val contraction = requireNotNull(model.sceneAt(faintAt).playerFaintVisualInterval)
        assertTrue(contraction.contraction)
        assertEquals(faintAt, contraction.startedAtNanos)
        assertEquals(faintClearAt, contraction.clearedAtNanos)

        val cursor = mutableLongStateOf(prepAt)
        val useBaseline = mutableStateOf(false)
        val hideContact = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                val scene = (if (useBaseline.value) baseline else model).sceneAt(at)
                ReplayBattlefield(scene.copy(playerChargeImpactProgress = scene.playerChargeImpactProgress.takeUnless { hideContact.value }),
                    at, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        fun draw(at: Long) { compose.runOnIdle { cursor.longValue = at } }
        fun rendered(name: String) = frame(name, "pixel-unshielded-ace")
        val name = requireNotNull(landing.player).displayName
        val body = compose.onNode(hasContentDescription(name) or hasContentDescription("$name, fainted") or
            hasContentDescription("$name, defeated"), useUnmergedTree = true)
        val hp = compose.onNodeWithContentDescription("Player $name HP", useUnmergedTree = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true)
        val shield = compose.onNodeWithContentDescription("Player Protect Shield", useUnmergedTree = true)
        val departure = compose.onNodeWithContentDescription("Player faint departure", useUnmergedTree = true)
        val contactEffect = compose.onNodeWithContentDescription("Player charged move impact", useUnmergedTree = true)
        val controls = compose.onNodeWithContentDescription("Player charged move 2: Shadow Ball", useUnmergedTree = true)
        shield.assertDoesNotExist()
        compose.onNodeWithText("No Protect Shields remaining!").assertIsDisplayed()
        rendered("no-shields-prompt").recycle()
        draw(flightAt)
        projectile.assertIsDisplayed()
        contactEffect.assertDoesNotExist()
        rendered("flight").recycle()
        draw(contactAt)
        projectile.assertIsDisplayed()
        body.assertIsDisplayed()
        shield.assertDoesNotExist()
        contactEffect.assertIsDisplayed()
        val contactFrame = rendered("contact")
        compose.runOnIdle { hideContact.value = true }
        contactEffect.assertDoesNotExist()
        val coveredContact = rendered("contact-without-effect")
        assertFalse(contactFrame.sameAs(coveredContact))
        coveredContact.recycle()
        compose.runOnIdle { hideContact.value = false }
        compose.runOnIdle { useBaseline.value = true }
        val contactBaseline = rendered("contact-baseline")
        assertFalse(contactFrame.sameAs(contactBaseline))
        compose.runOnIdle { useBaseline.value = false }
        draw(orangeAt)
        hp.assertIsDisplayed()
        val bar = hp.captureToImage().asAndroidBitmap()
        assertTrue("The rendered HP bar contains the orange damage trail", (0 until bar.width).any { x ->
            val pixel = bar.getPixel(x, bar.height / 2)
            Color.red(pixel) > 230 && Color.green(pixel) in 140..180 && Color.blue(pixel) < 25
        })
        bar.recycle()
        val orangeFrame = rendered("orange-trail")
        draw(wideAt)
        projectile.assertDoesNotExist()
        contactEffect.assertDoesNotExist()
        hp.assertDoesNotExist()
        body.assertIsDisplayed()
        controls.assertDoesNotExist()
        departure.assertDoesNotExist()
        rendered("wide-before-faint").recycle()
        draw(burstAt)
        departure.assertIsDisplayed()
        body.assertIsDisplayed()
        val burstFrame = rendered("departure")
        draw(faintClearAt)
        body.assertDoesNotExist()
        departure.assertIsDisplayed()
        draw(burstClearAt)
        departure.assertDoesNotExist()
        for ((at, original, label) in listOf(
            Triple(burstAt, burstFrame, "departure"), Triple(orangeAt, orangeFrame, "orange-trail"),
            Triple(contactAt, contactFrame, "contact"),
        )) {
            draw(at)
            val rewound = rendered("$label-rewound")
            assertTrue("Rewinding restores the same $label pixels", original.sameAs(rewound))
            rewound.recycle()
        }
        listOf(contactFrame, contactBaseline, orangeFrame, burstFrame).forEach(Bitmap::recycle)
    }

    @Test fun pixelReviewedEndingFadesThroughBlackAndResultFieldAndRewinds() {
        val fixture = loadPixelAerialAce()
        val path = File(context.filesDir, "replay_video_reviews/${fixture.archive.matchId}.json")
        assumeTrue("Stage the checked native Pixel result transition review", path.isFile)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, fixture.archive))
        val evidence = loadPixelAerialAceFinish(fixture)
        val model = fixture.replay(review, finish = evidence)
        val baseline = fixture.replay(finish = evidence)
        val go = requireNotNull(model.matchStartNanos)
        val fadeAt = go + 135_926_328_660L
        val darkAt = go + 136_377_595_326L
        val fieldAt = go + 137_312_928_660L
        val captionAt = go + 138_694_728_660L
        val resultAt = go + 139_041_934_102L
        val fadeSample = fadeAt + (darkAt - fadeAt) / 2
        val darkSample = darkAt + (fieldAt - darkAt) / 2
        val fieldSample = fieldAt + (captionAt - fieldAt) / 2

        fun phaseAt(at: Long) = model.sceneAt(at).resultTransition?.phase?.name
        assertNull(phaseAt(fadeAt - 1))
        assertEquals("FADING", phaseAt(fadeAt))
        assertEquals("FADING", phaseAt(darkAt - 1))
        assertEquals("BLACKOUT", phaseAt(darkAt))
        assertEquals("BLACKOUT", phaseAt(fieldAt - 1))
        assertEquals("RESULT_FIELD", phaseAt(fieldAt))
        assertEquals("RESULT_FIELD", phaseAt(captionAt - 1))
        assertEquals("RESULT_CAPTION", phaseAt(captionAt))
        assertTrue(requireNotNull(model.sceneAt(fadeSample).resultTransition).fadeAlpha in 0.1f..0.9f)
        assertNull(model.sceneAt(fieldSample).resultTransition?.caption)
        assertEquals("GOOD EFFORT", model.sceneAt(captionAt).resultTransition?.caption)
        assertTrue(model.endNanos >= resultAt)
        assertEquals(resultAt, model.matchEndNanos)
        assertEquals(baseline.matchEndNanos, model.matchEndNanos)
        assertNull(model.sceneAt(resultAt - 1).outcome)
        assertEquals("LOSS", model.sceneAt(resultAt).outcome)
        assertNull(baseline.sceneAt(darkSample).resultTransition)
        assertNull(baseline.sceneAt(captionAt).resultTransition)
        assertEquals(baseline.finishingChargeAssociations, model.finishingChargeAssociations)
        val fightKinds = setOf(ReplayEventMarkerKind.FAINT, ReplayEventMarkerKind.CHARGED_MOVE, ReplayEventMarkerKind.SHIELD)
        assertEquals(baseline.eventMarkers.filter { it.kind in fightKinds }, model.eventMarkers.filter { it.kind in fightKinds })

        val cursor = mutableLongStateOf(fadeAt - 1)
        val hideTransition = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                val scene = model.sceneAt(at)
                ReplayBattlefield(scene.copy(resultTransition = scene.resultTransition.takeUnless { hideTransition.value }),
                    at, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        fun seek(at: Long) { compose.runOnIdle { cursor.longValue = at } }
        fun save(label: String) = frame(label, "pixel-reviewed-result")
        fun sampleBrightness(bitmap: Bitmap): Double = (2..8).flatMap { y ->
            (2..8).map { x ->
                val pixel = bitmap.getPixel(bitmap.width * x / 10, bitmap.height * y / 10)
                maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
            }
        }.average()

        val fading = compose.onNodeWithContentDescription("Battlefield fading", useUnmergedTree = true)
        val blackout = compose.onNodeWithContentDescription("Battlefield blackout", useUnmergedTree = true)
        val field = compose.onNodeWithContentDescription("Result field", useUnmergedTree = true)
        val caption = compose.onNodeWithText("GOOD EFFORT")
        val departure = compose.onNodeWithContentDescription("Player faint departure", useUnmergedTree = true)
        departure.assertIsDisplayed()
        fading.assertDoesNotExist()
        caption.assertDoesNotExist()
        save("before-fade").recycle()

        seek(fadeSample)
        fading.assertIsDisplayed()
        caption.assertDoesNotExist()
        val faded = save("fading")
        compose.runOnIdle { hideTransition.value = true }
        val clear = captureStage()
        assertTrue("The fade visibly darkens the same battlefield frame", sampleBrightness(faded) < sampleBrightness(clear) * .9)
        clear.recycle()
        compose.runOnIdle { hideTransition.value = false }

        seek(darkSample)
        blackout.assertIsDisplayed()
        departure.assertDoesNotExist()
        field.assertDoesNotExist()
        caption.assertDoesNotExist()
        val dark = save("blackout")
        assertTrue("Blackout covers the interior of the playfield", sampleBrightness(dark) <= 8)

        seek(fieldSample)
        blackout.assertDoesNotExist()
        field.assertIsDisplayed()
        caption.assertDoesNotExist()
        val backdrop = save("result-field")
        assertTrue("The result field is visible before the caption", sampleBrightness(backdrop) > 8)

        seek(captionAt)
        field.assertIsDisplayed()
        caption.assertIsDisplayed()
        val captioned = save("caption")
        assertFalse(backdrop.sameAs(captioned))
        seek(resultAt)
        caption.assertIsDisplayed()
        for ((at, original, label) in listOf(
            Triple(captionAt, captioned, "caption"), Triple(fieldSample, backdrop, "result-field"),
            Triple(darkSample, dark, "blackout"), Triple(fadeSample, faded, "fading"),
        )) {
            seek(at)
            val rewound = save("$label-rewound")
            assertTrue("Rewinding restores the same $label pixels", original.sameAs(rewound))
            rewound.recycle()
            original.recycle()
        }
    }

    @Test fun moondropReviewedConcessionShowsResultWithoutAddingAKnockout() {
        val file = File(frames, "dec07-result-concession.zip")
        assumeTrue("Stage the original December 7 Moondrop archive", file.isFile)
        val archive = file.inputStream().use(MatchArchivePackageReader::read)
        val path = File(context.filesDir, "replay_video_reviews/${archive.matchId}.json")
        assumeTrue("Stage the checked Moondrop result transition review", path.isFile)
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val cue = requireNotNull(review.resultTransition)
        val clock = requireNotNull(review.calibratedClock(archive))
        fun time(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val fadeAt = time(cue.fadeVideoNanos)
        val darkAt = time(cue.blackoutVideoNanos)
        val fieldAt = time(cue.resultFieldVideoNanos)
        val captionAt = time(cue.captionVideoNanos)
        val model = MatchReplayModel(archive, videoReview = review)
        val baseline = MatchReplayModel(archive)
        val resultAt = requireNotNull(baseline.matchEndNanos)

        assertEquals(146_838_377_778L, cue.captionVideoNanos)
        assertTrue(resultAt - captionAt in 5_500_000_000L..5_900_000_000L)
        assertEquals(resultAt, model.matchEndNanos)
        assertNull(model.sceneAt(resultAt - 1).outcome)
        assertEquals("WIN", model.sceneAt(resultAt).outcome)
        assertEquals(baseline.sceneAt(resultAt).outcome, model.sceneAt(resultAt).outcome)
        val faints = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        assertEquals(baseline.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }, faints)
        assertTrue("The fade does not turn the last opponent's exit into a KO", faints.none { it.atNanos >= fadeAt })
        assertEquals(baseline.finishingFastMoveAssociations, model.finishingFastMoveAssociations)
        assertEquals(baseline.finishingChargeAssociations, model.finishingChargeAssociations)

        val cursor = mutableLongStateOf(darkAt)
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(model.sceneAt(at), at, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY)
            }
        }
        fun seek(at: Long) { compose.runOnIdle { cursor.longValue = at } }
        val blackout = compose.onNodeWithContentDescription("Battlefield blackout", useUnmergedTree = true)
        val field = compose.onNodeWithContentDescription("Result field", useUnmergedTree = true)
        val caption = compose.onNodeWithText("YOU WIN")
        blackout.assertIsDisplayed()
        caption.assertDoesNotExist()
        val dark = frame("blackout", "moondrop-reviewed-concession")
        assertEquals(Color.BLACK, dark.getPixel(dark.width / 2, dark.height / 2))
        seek(fieldAt)
        field.assertIsDisplayed()
        caption.assertDoesNotExist()
        frame("result-field", "moondrop-reviewed-concession").recycle()
        seek(captionAt)
        field.assertIsDisplayed()
        caption.assertIsDisplayed()
        frame("caption", "moondrop-reviewed-concession").recycle()
        seek(darkAt)
        val rewound = frame("blackout-rewound", "moondrop-reviewed-concession")
        assertTrue("Rewinding restores the same concession blackout", dark.sameAs(rewound))
        rewound.recycle()
        dark.recycle()
    }

    private data class PixelAerialAceFixture(
        val file: File,
        val archive: MatchArchive,
        val paired: PairedReplayEvidence,
        val chargeMoves: Map<String, List<Move>>,
        val panel: ReplayShieldImpactReading,
        val archivedBlockAtNanos: Long,
    ) {
        fun replay(review: ReplayVideoReview? = null, showPanel: Boolean = true,
                   finish: PixelAerialAceFinishEvidence? = null) = MatchReplayModel(archive,
            speciesIdsByName = finish?.let { mapOf("Jumpluff" to 189, "Gourgeist" to 711, "Gourgeist (Average)" to 711) }.orEmpty(),
            chargedMoveTypesByName = mapOf("AERIALACE" to chargeMoves.getValue("Jumpluff").single { it.name == "Aerial Ace" }.type),
            chargedMovesBySpeciesName = chargeMoves, shieldImpactReadings = listOf(panel).takeIf { showPanel }.orEmpty(),
            audioRecovery = finish?.audio ?: ReplayAudioRecovery(),
            retainedSliverEvidence = ReplayRetainedSliverEvidence(impactLights = finish?.lights.orEmpty()),
            videoReview = review).pairedWith(paired)
    }

    private data class PixelAerialAceFinishEvidence(val audio: ReplayAudioRecovery, val lights: List<ReplayImpactLight>)

    private fun loadPixelAerialAceFinish(fixture: PixelAerialAceFixture): PixelAerialAceFinishEvidence {
        val recoveryFile = File(frames, "pixel-aerial-ace-cries.json")
        assumeTrue("Stage the recorded KO scorecard's audio recovery fixture", recoveryFile.isFile)
        val audio = Json.decodeFromString<ReplayAudioRecovery>(recoveryFile.readText())
        val archive = fixture.archive
        val go = requireNotNull(archive.articles.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos)
        val lights = ZipFile(fixture.file).use { zip ->
            fun read(path: String, sha256: String, byteCount: Long): ByteArray {
                val bytes = zip.getInputStream(requireNotNull(zip.getEntry(path))).use { it.readBytes() }
                assertEquals(byteCount, bytes.size.toLong())
                assertEquals(sha256, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
                return bytes
            }
            for (fragment in audio.cries.flatMap { it.fragments }.distinctBy { it.articleId }) {
                val row = archive.articles.single { it.articleId == fragment.articleId }
                val clip = row.payload as ArchivedAudioCaptured
                assertEquals(fragment.captureAtNanos, row.monotonicTimeNanos)
                assertEquals(fragment.audioSha256, clip.sha256)
                read(clip.artifactPath, clip.sha256, clip.byteCount)
            }
            archive.articles.filter { row ->
                row.payload is ArchivedCropCaptured && row.sourceId == "CHARGED_IMPACT_HP_CAPTURE" &&
                    (row.monotonicTimeNanos ?: 0) > go + 130_000_000_000L
            }.sortedBy { it.monotonicTimeNanos }.map { row ->
                val crop = row.payload as ArchivedCropCaptured
                val bytes = read(crop.artifactPath, crop.sha256, crop.byteCount)
                val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                try {
                    assertEquals(crop.cropRight - crop.cropLeft, bitmap.width)
                    assertEquals(crop.cropBottom - crop.cropTop, bitmap.height)
                    requireNotNull(ReplayImpactLight.measure(row.articleId, bitmap.width, bitmap.height, bitmap::getPixel))
                } finally {
                    bitmap.recycle()
                }
            }
        }
        assertEquals(listOf(true, false), lights.map { it.hasCore })
        return PixelAerialAceFinishEvidence(audio, lights)
    }

    private fun loadPixelAerialAce(): PixelAerialAceFixture {
        val pixelFile = File(frames, "pixel.zip")
        val moonFile = File(frames, "moon.zip")
        assumeTrue("Both original November 22 archives are required", pixelFile.isFile && moonFile.isFile)
        val pixel = pixelFile.inputStream().use(MatchArchivePackageReader::read)
        val moon = moonFile.inputStream().use(MatchArchivePackageReader::read)
        val evidence = PairedReplayEvidenceBuilder.build(pixel, moon,
            PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))

        val candidate = ReplayVisibleShield.candidates(pixel.articles).singleOrNull { it.row.articleId == PIXEL_ACE_PANEL }
        val source = requireNotNull(candidate) { "Replay must admit the original Pixel BLOCKED crop" }
        val crop = source.row.payload as ArchivedCropCaptured
        val bytes = ZipFile(pixelFile).use { zip -> zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() } }
        assertEquals(crop.byteCount, bytes.size.toLong())
        assertEquals(crop.sha256, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
        val recognized = requireNotNull(runBlocking { ReplayVisibleShield.inspect(source, bytes, readText = false) })
        assertEquals(ReplayShieldImpactReading(PIXEL_ACE_PANEL, visiblePanel = true), recognized)

        val catalogue = GameMasterLoader(context)
        val chargeMoves = listOf("jumpluff", "gourgeist_average").map { id ->
            val pokemon = requireNotNull(catalogue.getPokemon(id))
            pokemon.speciesName to pokemon.chargedMoves.map { moveId ->
                val sourceMove = requireNotNull(catalogue.getMove(moveId))
                Move(sourceMove.name, PokemonType.valueOf(sourceMove.type.uppercase()), sourceMove.power,
                    abs(sourceMove.energy), isFast = false)
            }
        }.toMap()
        val legal = chargeMoves.getValue("Jumpluff")
        assertEquals(setOf("Dazzling Gleam", "Energy Ball", "Aerial Ace", "Solar Beam", "Acrobatics"),
            legal.map { it.name }.toSet())
        return PixelAerialAceFixture(pixelFile, pixel, evidence, chargeMoves, recognized, requireNotNull(source.row.monotonicTimeNanos))
    }

    private fun spriteBounds(label: String): Rect = compose.onNodeWithContentDescription(label, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun resourceBounds(): Rect = compose.onNodeWithContentDescription("Player:", substring = true, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun captureStage(): Bitmap = compose.onNodeWithTag(STAGE).captureToImage().asAndroidBitmap()

    private fun frame(name: String, move: String = "dragon"): Bitmap = captureStage().also { bitmap ->
        File(frames, "camera-$move-$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun visibleSpriteBottom(rendered: Bitmap, withoutSprite: Bitmap): Int {
        assertEquals(rendered.width, withoutSprite.width)
        assertEquals(rendered.height, withoutSprite.height)
        val artRow = IntArray(rendered.width)
        val backgroundRow = IntArray(rendered.width)
        try {
            // Both captures use the same stage and pinned alpha bounds. The only change is the
            // attacker's bitmap, whose transparent control retains its layout and attack pose.
            for (y in rendered.height - 1 downTo 0) {
                rendered.getPixels(artRow, 0, rendered.width, 0, y, rendered.width, 1)
                withoutSprite.getPixels(backgroundRow, 0, rendered.width, 0, y, rendered.width, 1)
                val changed = artRow.indices.count { x ->
                    val sprite = artRow[x]
                    val ground = backgroundRow[x]
                    abs(Color.red(sprite) - Color.red(ground)) + abs(Color.green(sprite) - Color.green(ground)) +
                        abs(Color.blue(sprite) - Color.blue(ground)) >= 30
                }
                if (changed >= 4) return y
            }
            error("The rendered attacker has no visible pixels")
        } finally {
            withoutSprite.recycle()
        }
    }

    private fun loadDecemberFiveMatch(): Triple<MatchReplayModel, ReplayVideoReview, MatchReplayModel> {
        val file = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val shieldId = review.chargedMoveMotion.single().shieldCropArticleId
        val crop = archive.articles.single { it.articleId == shieldId }.payload as ArchivedCropCaptured
        val bytes = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() } }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(crop.sha256, digest)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            val step = crop.sourceWidth / 336.0
            assertTrue(ReplayVisibleShield.hasPanel((bitmap.width / step).toInt(), (bitmap.height / step).toInt()) { x, y ->
                bitmap.getPixel(((x + .5) * step).toInt(), ((y + .5) * step).toInt())
            })
        } finally {
            bitmap.recycle()
        }
        fun replay(videoReview: ReplayVideoReview) = MatchReplayModel(archive,
            chargedMoveTypesByName = mapOf("DRAGONPULSE" to PokemonType.DRAGON),
            shieldImpactReadings = listOf(ReplayShieldImpactReading(shieldId, true)), videoReview = videoReview)
        val unreviewedCamera = review.copy(chargedMoveMotion = review.chargedMoveMotion.map { it.copy(camera = null) })
        return Triple(replay(review), review, replay(unreviewedCamera))
    }

    private companion object {
        const val STAGE = "camera-test-stage"
        const val PIXEL_ACE_PANEL = "1d2270ab-c764-4b1d-ba9e-e01cb3204f32"
    }
}
