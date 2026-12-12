package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPixelShadowBallHandoffTest {
    @Test fun shieldedShadowBallHandsOffToAerialAceWithoutOrdinaryControls() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val pixelBefore = MatchArchiveSerializer.serialize(pixel)
        val moonBefore = MatchArchiveSerializer.serialize(moon)
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        assertNotNull(review.checked(pixel)?.shieldedPlayerCharges?.singleOrNull())
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))

        val standard = model(pixel, review.copy(shieldedPlayerCharges = emptyList()), incoming.shieldCropArticleId)
        val reviewed = model(pixel, review, incoming.shieldCropArticleId)
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        for ((actual, ordinary) in listOf(reviewed to standard, reviewed.pairedWith(pairing) to standard.pairedWith(pairing))) {
            fun scene(pts: Long) = actual.sceneAt(at(pts))

            assertOrdinaryControlsHeld(scene(CONTROLS_CLEAR), CONTROLS_CLEAR)
            assertEquals(ReplayChargePhase.CHARGING, scene(CONTROLS_CLEAR).shadowBall().phase)
            val ready = scene(READY)
            assertTrue(ready.announcement.orEmpty().contains("Get Ready", ignoreCase = true))
            assertTrue(ready.chargeCamera?.sourceReviewed == true)
            val ghost = scene(FIRST_GHOST)
            assertNull(ghost.qteMilestone)
            assertNull(ghost.reviewedShieldedOrb)
            if (outgoing.qteBubbles != null) {
                val targets = requireNotNull(ghost.reviewedQte)
                assertEquals(PokemonType.GHOST, targets.type)
                assertTrue(targets.bubbles.isNotEmpty())
                assertNull(scene(GRADE_CLEAR).reviewedQte)
            }
            val nice = scene(NICE)
            assertEquals("NICE", nice.qteMilestone)
            assertEquals("PLAYER", nice.qteMilestoneSide)
            assertEquals(1, nice.shadowBall().qteLevel)
            assertNull(scene(GRADE_CLEAR).qteMilestone)

            val release = scene(SHADOW_BALL_BANNER)
            assertEquals("Gourgeist used Shadow Ball!", release.announcement)
            val windup = release.shadowBall()
            assertEquals(ReplayChargePhase.STRIKING, windup.phase)
            assertEquals(at(outgoing.releaseVideoNanos), windup.announcementAtNanos)
            assertEquals(0f, ReplayChargePose.at(windup, player = true).projectileProgress, 0f)
            assertNull(release.protectShield)
            assertEquals(0f, ReplayChargePose.at(scene(outgoing.projectileDepartureVideoNanos - 1).shadowBall(), player = true).projectileProgress, 0f)

            assertNull(scene(SHIELD_ON - 1).protectShield)
            val shieldEntry = scene(SHIELD_ON)
            assertEquals("OPPONENT", shieldEntry.protectShield?.defendingSide)
            assertFalse(shieldEntry.opponentBodyInFrame)
            val airborne = scene(110_480_000_000L)
            assertNull(airborne.reviewedShieldedOrb)
            assertTrue(ReplayChargePose.at(airborne.shadowBall(), player = true).projectileProgress in 0.001f..0.999f)
            assertNotNull(scene(110_905_588_888L).reviewedShieldedOrb)
            val block = scene(SHADOW_BALL_CONTACT)
            assertEquals("OPPONENT", block.protectShield?.defendingSide)
            assertEquals(0L, block.protectShield?.nanosSinceImpact)
            val shadowAtContact = block.shadowBall()
            assertTrue(shadowAtContact.hitsProtectShield)
            assertEquals(1f, ReplayChargePose.at(shadowAtContact, player = true).projectileProgress, 0f)
            assertNull(shadowAtContact.finishingAssociation)
            assertNotNull(block.reviewedShieldedOrb)
            assertTrue(block.opponent?.isFainted == false)
            assertEquals("Jumpluff", block.opponent?.speciesName)
            assertNull(scene(SHIELD_CLEAR).protectShield)
            assertNotNull(scene(SHIELD_CLEAR).reviewedShieldedOrb)
            assertEquals(true, scene(outgoing.blockedVideoNanos).reviewedShieldedBlock)
            assertEquals(true, scene(SHIELD_CLEAR).reviewedShieldedBlock)

            val handoff = scene(INCOMING_LEGIBLE)
            assertNull(handoff.reviewedShieldedOrb)
            assertNull(handoff.protectShield)
            assertTrue(handoff.announcement.orEmpty().contains("Attack incoming", ignoreCase = true))
            assertEquals(true, handoff.reviewedShieldedBlock)
            assertTrue(handoff.chargedMoveActions.none { it.side == "PLAYER" && it.moveName == "Shadow Ball" })
            assertTrue(scene(incoming.preparationVideoNanos).announcement.orEmpty().contains("Use a Protect Shield?"))
            val selected = scene(incoming.shieldSelectedVideoNanos)
            assertEquals("PLAYER", selected.protectShield?.defendingSide)
            val ace = scene(incoming.contactVideoNanos)
            assertEquals("PLAYER", ace.protectShield?.defendingSide)
            val incomingAttack = ace.chargedMoveActions.single { it.side == "OPPONENT" && it.moveName == "Aerial Ace" }
            assertTrue(incomingAttack.hitsProtectShield)
            assertEquals(1f, ReplayChargePose.at(incomingAttack, player = false).projectileProgress, 0f)
            assertNull(incomingAttack.finishingAssociation)
            assertNull(ace.reviewedShieldedOrb)
            assertNull(scene(incoming.shieldClearVideoNanos).protectShield)
            assertFalse(scene(incoming.controlsReturnVideoNanos).chargeControlsHeld)

            val samples = listOf(CONTROLS_CLEAR, READY, FIRST_GHOST, NICE, GRADE_CLEAR, SHADOW_BALL_BANNER,
                SHIELD_ON, SHADOW_BALL_CONTACT, SHIELD_CLEAR, 111_650_000_000L, INCOMING_LEGIBLE,
                112_700_000_000L, incoming.preparationVideoNanos, incoming.shieldSelectedVideoNanos,
                incoming.contactVideoNanos, incoming.shieldClearVideoNanos, incoming.controlsReturnVideoNanos - 1)
            for (pts in samples) {
                val display = scene(pts)
                assertOrdinaryControlsHeld(display, pts)
                val original = ordinary.sceneAt(at(pts))
                assertEquals(original.playerHp, display.playerHp)
                assertEquals(original.opponentHp, display.opponentHp)
                assertEquals(original.playerEnergy, display.playerEnergy)
                assertEquals(original.opponentEnergy, display.opponentEnergy)
                assertEquals(original.playerResources, display.playerResources)
                assertEquals(original.opponentResources, display.opponentResources)
            }
            assertNull(ordinary.sceneAt(at(SHADOW_BALL_CONTACT)).reviewedShieldedOrb)
            val forward = samples.map(::scene)
            assertEquals(forward.asReversed(), samples.asReversed().map(::scene))
            assertEquals(ordinary.eventMarkers, actual.eventMarkers)
            assertEquals(ordinary.finishingAttributions, actual.finishingAttributions)
            assertEquals(ordinary.attackSoundEvents, actual.attackSoundEvents)
            assertEquals(ordinary.timedArticles, actual.timedArticles)
            val shadow = actual.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
                it.side == "PLAYER" && it.sourceAtNanos == ARCHIVED_SHADOW_BALL }
            assertEquals("Charged move · Shadow Ball", shadow.label)
            assertEquals(ARCHIVED_SHADOW_BALL, shadow.atNanos)
            assertNull(shadow.finishingAttribution)
        }
        assertEquals(pixelBefore, MatchArchiveSerializer.serialize(pixel))
        assertEquals(moonBefore, MatchArchiveSerializer.serialize(moon))
    }

    @Test fun returnedPlayerHpUsesItsOwnAppearanceAndCameraFrames() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val local = model(pixel, review, incoming.shieldCropArticleId)
        val defaultHp = model(pixel, review.copy(shieldedPlayerCharges = listOf(outgoing.copy(playerHpReturns = emptyList()))),
            incoming.shieldCropArticleId)
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val first = outgoing.playerHpReturns.single { it.measurementArticleId == RELEASE_HP_MEASUREMENT }
        val second = outgoing.playerHpReturns.single { it.measurementArticleId == HANDOFF_HP_MEASUREMENT }
        assertEquals(RELEASE_COMPLETE_BAR, first.completeBarArticleId)
        assertEquals(HANDOFF_COMPLETE_BAR, second.completeBarArticleId)
        assertEquals(RELEASE_HP_SOURCE, requireNotNull(pixel.articles.single { it.articleId == first.measurementArticleId }.monotonicTimeNanos))
        assertNull(MatchReplayModel(pixel).sceneAt(at(NEAR_HP_FIRST_RETURNS)).reviewedPlayerChargeHp)

        val times = listOf(NEAR_HP_FIRST_RETURNS - 1, NEAR_HP_FIRST_RETURNS, NEAR_HP_PAN_LEFT, RELEASE_HP_SOURCE_PTS - 1,
            RELEASE_HP_SOURCE_PTS, NEAR_HP_LAST_WHOLE, NEAR_HP_HIDDEN, SHIELD_ON, SHADOW_BALL_CONTACT,
            INCOMING_LEGIBLE - 1, INCOMING_LEGIBLE, NEAR_HP_MOVES_BACK, HANDOFF_HP_SOURCE_PTS)
        for ((actual, baseline) in listOf(local to defaultHp, local.pairedWith(pairing) to defaultHp.pairedWith(pairing))) {
            fun frame(pts: Long) = actual.sceneAt(at(pts))
            fun assertNearBar(pts: Long, x: Float, y: Float) {
                val scene = frame(pts)
                val state = requireNotNull(scene.reviewedPlayerChargeHp)
                val placement = requireNotNull(scene.reviewedPlayerHpPlacement)
                assertEquals(48f / 148f, requireNotNull(state.filledFraction), .00001f)
                assertEquals("YELLOW", state.reviewedFillColor)
                assertNull(state.damageTrailFraction)
                assertFalse(state.borderPulse)
                assertEquals(true, scene.reviewedPlayerHpInFrame)
                assertEquals(x, placement.centerX, .003f)
                assertEquals(y, placement.centerY, .003f)
            }
            assertNull(frame(NEAR_HP_FIRST_RETURNS - 1).reviewedPlayerChargeHp)
            assertNearBar(NEAR_HP_FIRST_RETURNS, .5f, .53785211f)
            assertNearBar(NEAR_HP_PAN_LEFT, .30514706f, .54049296f)
            assertNearBar(NEAR_HP_LAST_WHOLE, .20404412f, .65096831f)
            assertFalse(frame(NEAR_HP_LAST_WHOLE).playerBodyInFrame)
            assertNearBar(INCOMING_LEGIBLE, .20404412f, .65096831f)
            assertFalse(frame(INCOMING_LEGIBLE).playerBodyInFrame)
            assertNearBar(NEAR_HP_MOVES_BACK, .32536765f, .65096831f)
            for (pts in listOf(NEAR_HP_HIDDEN, SHIELD_ON, SHADOW_BALL_CONTACT, INCOMING_LEGIBLE - 1)) {
                assertNull(frame(pts).reviewedPlayerChargeHp)
                assertEquals(false, frame(pts).reviewedPlayerHpInFrame)
            }
            val contact = frame(SHADOW_BALL_CONTACT)
            assertEquals("OPPONENT", contact.protectShield?.defendingSide)
            assertTrue(contact.shadowBall().hitsProtectShield)
            assertNull(contact.shadowBall().finishingAssociation)
            assertEquals(.35106382f, requireNotNull(frame(NEAR_HP_FIRST_RETURNS).playerHp?.filledFraction), .00001f)
            assertEquals(.35106382f, requireNotNull(frame(RELEASE_HP_SOURCE_PTS - 1).playerHp?.filledFraction), .00001f)
            assertEquals(.32446808f, requireNotNull(frame(RELEASE_HP_SOURCE_PTS).playerHp?.filledFraction), .00001f)
            assertEquals(.32446808f, requireNotNull(frame(HANDOFF_HP_SOURCE_PTS).playerHp?.filledFraction), .00001f)
            for (pts in times) {
                val ordinary = baseline.sceneAt(at(pts))
                val display = frame(pts)
                assertNull(ordinary.reviewedPlayerChargeHp)
                assertEquals(ordinary.playerHp, display.playerHp)
                assertEquals(ordinary.opponentHp, display.opponentHp)
                assertEquals(ordinary.playerResources, display.playerResources)
                assertEquals(ordinary.opponentResources, display.opponentResources)
                assertEquals(ordinary.protectShield, display.protectShield)
            }
            assertEquals(times.map(::frame).asReversed(), times.asReversed().map(::frame))
            assertEquals(baseline.eventMarkers, actual.eventMarkers)
            assertEquals(baseline.finishingAttributions, actual.finishingAttributions)
            assertEquals(baseline.timedArticles, actual.timedArticles)
        }
    }

    @Test fun invalidHpCitationsLeaveTheOtherReturnAndShieldIntact() {
        val pixel = archive("d2895133")
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        fun withReturns(returns: List<ReplayChargeHpReturnReview>) = model(pixel,
            review.copy(shieldedPlayerCharges = listOf(outgoing.copy(playerHpReturns = returns))), incoming.shieldCropArticleId)
        val first = outgoing.playerHpReturns.single { it.measurementArticleId == RELEASE_HP_MEASUREMENT }
        val second = outgoing.playerHpReturns.single { it.measurementArticleId == HANDOFF_HP_MEASUREMENT }
        for ((bad, good) in listOf(
            first.copy(measurementArticleId = OLD_PLAYER_HP_MEASUREMENT) to second,
            second.copy(measurementArticleId = OTHER_SIDE_HP_MEASUREMENT) to first,
            second.copy(measurementArticleId = first.measurementArticleId, completeBarArticleId = first.completeBarArticleId) to first,
            first.copy(completeBarArticleId = second.completeBarArticleId) to second,
        )) {
            val control = withReturns(listOf(good))
            val rejected = withReturns(listOf(good, bad))
            for (pts in listOf(NEAR_HP_FIRST_RETURNS, NEAR_HP_LAST_WHOLE, SHADOW_BALL_CONTACT, INCOMING_LEGIBLE)) {
                assertEquals(control.sceneAt(at(pts)), rejected.sceneAt(at(pts)))
            }
            assertEquals(control.eventMarkers, rejected.eventMarkers)
            assertNotNull(rejected.sceneAt(at(if (good == first) NEAR_HP_FIRST_RETURNS else INCOMING_LEGIBLE)).reviewedPlayerChargeHp)
        }
    }

    @Test fun returnedOpponentHpFollowsTheFarBarThroughTheBlockedHitAndHandoff() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))

        val far = outgoing.opponentHpReturns.single()
        assertEquals(OTHER_SIDE_HP_MEASUREMENT, far.measurementArticleId)
        assertEquals(FAR_HP_COMPLETE_BAR, far.completeBarArticleId)
        assertEquals(FAR_HP_SOURCE, pixel.articles.single { it.articleId == far.measurementArticleId }.monotonicTimeNanos)
        assertEquals(FAR_HP_SOURCE, pixel.articles.single { it.articleId == far.completeBarArticleId }.monotonicTimeNanos)
        assertNull(MatchReplayModel(pixel).sceneAt(at(FAR_HP_FIRST_RETURN)).reviewedOpponentChargeHp)

        val actual = model(pixel, review, incoming.shieldCropArticleId)
        val baseline = model(pixel, review.copy(shieldedPlayerCharges = listOf(outgoing.copy(opponentHpReturns = emptyList()))),
            incoming.shieldCropArticleId)
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val times = listOf(FAR_HP_FIRST_RETURN - 1, FAR_HP_FIRST_RETURN, NEAR_HP_LAST_WHOLE, NEAR_HP_HIDDEN, SHIELD_ON,
            SHADOW_BALL_CONTACT, SHIELD_CLEAR, INCOMING_LEGIBLE, HANDOFF_HP_SOURCE_PTS, FAR_HP_BEFORE_PROMPT)
        for ((reviewed, ordinary) in listOf(actual to baseline, actual.pairedWith(pairing) to baseline.pairedWith(pairing))) {
            fun frame(pts: Long) = reviewed.sceneAt(at(pts))
            fun farBar(pts: Long, x: Float, y: Float) {
                val scene = frame(pts)
                val state = requireNotNull(scene.reviewedOpponentChargeHp)
                val placement = requireNotNull(scene.reviewedOpponentHpPlacement)
                assertEquals("Jumpluff", scene.opponent?.speciesName)
                assertEquals(106f / 148f, requireNotNull(state.filledFraction), .00001f)
                assertEquals("GREEN", state.reviewedFillColor)
                assertNull(state.damageTrailFraction)
                assertFalse(state.borderPulse)
                assertEquals(true, scene.reviewedOpponentHpInFrame)
                assertEquals(x, placement.centerX, .003f)
                assertEquals(y, placement.centerY, .003f)
                assertEquals(.28676471f, placement.width, .003f)
            }

            assertEquals(false, frame(FAR_HP_FIRST_RETURN - 1).reviewedOpponentHpInFrame)
            assertNull(frame(FAR_HP_FIRST_RETURN - 1).reviewedOpponentChargeHp)
            farBar(FAR_HP_FIRST_RETURN, .79963235f, .65140845f)
            assertFalse(frame(FAR_HP_FIRST_RETURN).opponentBodyInFrame)
            assertNotNull(frame(FAR_HP_FIRST_RETURN).reviewedPlayerChargeHp)
            assertNull(frame(FAR_HP_FIRST_RETURN).protectShield)
            farBar(SHIELD_ON, .79779412f, .54621479f)
            assertFalse(frame(SHIELD_ON).opponentBodyInFrame)
            assertEquals(false, frame(SHIELD_ON).reviewedPlayerHpInFrame)
            farBar(SHADOW_BALL_CONTACT, .50183824f, .57438380f)
            val contact = frame(SHADOW_BALL_CONTACT)
            assertEquals("OPPONENT", contact.protectShield?.defendingSide)
            assertEquals(0L, contact.protectShield?.nanosSinceImpact)
            assertTrue(contact.shadowBall().hitsProtectShield)
            assertNull(contact.shadowBall().finishingAssociation)
            assertNull(frame(SHIELD_CLEAR).protectShield)
            farBar(INCOMING_LEGIBLE, .54595588f, .42429577f)
            assertNotNull(frame(INCOMING_LEGIBLE).reviewedPlayerChargeHp)
            farBar(FAR_HP_BEFORE_PROMPT, .63786765f, .43926056f)

            for (pts in times) {
                val unchanged = ordinary.sceneAt(at(pts))
                val painted = frame(pts)
                assertNull(unchanged.reviewedOpponentChargeHp)
                assertEquals(unchanged.playerHp, painted.playerHp)
                assertEquals(unchanged.opponentHp, painted.opponentHp)
                assertEquals(unchanged.reviewedPlayerChargeHp, painted.reviewedPlayerChargeHp)
                assertEquals(unchanged.playerResources, painted.playerResources)
                assertEquals(unchanged.opponentResources, painted.opponentResources)
                assertEquals(unchanged.protectShield, painted.protectShield)
            }
            assertEquals(times.map(::frame).asReversed(), times.asReversed().map(::frame))
            assertEquals(ordinary.eventMarkers, reviewed.eventMarkers)
            assertEquals(ordinary.finishingAttributions, reviewed.finishingAttributions)
            assertEquals(ordinary.timedArticles, reviewed.timedArticles)
        }
    }

    @Test fun mismatchedFarBarEvidenceLeavesTheNearBarAndBlockUntouched() {
        val pixel = archive("d2895133")
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        fun withReturns(archive: MatchArchive, returns: List<ReplayChargeHpReturnReview>) = model(archive,
            review.copy(shieldedPlayerCharges = listOf(outgoing.copy(opponentHpReturns = returns))), incoming.shieldCropArticleId)
        val far = outgoing.opponentHpReturns.single()
        val wrongAppearance = pixel.copy(articles = pixel.articles.map { article ->
            if (article.articleId == far.completeBarArticleId) article.copy(payload =
                (article.payload as ArchivedCompleteHpBarObserved).copy(appearanceStartedAtNanos = at(SHIELD_ON)))
            else article
        })
        val controls = listOf(
            pixel to far.copy(measurementArticleId = HANDOFF_HP_MEASUREMENT, completeBarArticleId = HANDOFF_COMPLETE_BAR),
            pixel to far.copy(completeBarArticleId = EARLIER_FAR_COMPLETE_BAR),
            wrongAppearance to far,
        )
        for ((archive, bad) in controls) {
            val baseline = withReturns(archive, emptyList())
            val rejected = withReturns(archive, listOf(bad))
            for (pts in listOf(FAR_HP_FIRST_RETURN, SHIELD_ON, SHADOW_BALL_CONTACT, INCOMING_LEGIBLE, FAR_HP_BEFORE_PROMPT)) {
                val visible = rejected.sceneAt(at(pts))
                assertEquals(baseline.sceneAt(at(pts)), visible)
                assertNull(visible.reviewedOpponentChargeHp)
            }
            assertNotNull(rejected.sceneAt(at(FAR_HP_FIRST_RETURN)).reviewedPlayerChargeHp)
            assertNotNull(rejected.sceneAt(at(INCOMING_LEGIBLE)).reviewedPlayerChargeHp)
            assertEquals("OPPONENT", rejected.sceneAt(at(SHADOW_BALL_CONTACT)).protectShield?.defendingSide)
            assertEquals(baseline.eventMarkers, rejected.eventMarkers)
        }
    }

    @Test fun anAmbiguousOrUncorroboratedBlockCannotCreateTheReviewedOrbAndShield() {
        val pixel = archive("d2895133")
        val review = review()
        val outgoing = review.shieldedPlayerCharges.single()
        val incoming = review.receivingCharges.single { it.move == "Aerial Ace" }
        val clock = requireNotNull(review.calibratedClock(pixel))
        val contact = requireNotNull(clock.nativeVideoToArchiveNanos(SHADOW_BALL_CONTACT))

        val raw = MatchReplayModel(pixel, videoReview = review)
        assertNull(raw.sceneAt(contact).reviewedShieldedOrb)
        assertTrue(raw.eventMarkers.any { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            it.sourceAtNanos == ARCHIVED_SHADOW_BALL && it.label == "Charged move · Shadow Ball" })
        val wrongBlock = review.copy(shieldedPlayerCharges = listOf(outgoing.copy(blockArticleId = outgoing.gradeArticleId)))
        val wrongHandoff = review.copy(shieldedPlayerCharges = listOf(outgoing.copy(nextPromptCropArticleId = outgoing.chargeArticleId)))
        val archived = model(pixel, review.copy(shieldedPlayerCharges = emptyList()), incoming.shieldCropArticleId)
        for (invalid in listOf(wrongBlock, wrongHandoff)) {
            assertTrue(requireNotNull(invalid.checked(pixel)).shieldedPlayerCharges.isEmpty())
            val fallback = model(pixel, invalid, incoming.shieldCropArticleId)
            assertNull(fallback.sceneAt(contact).reviewedShieldedOrb)
            assertEquals(archived.sceneAt(contact).protectShield, fallback.sceneAt(contact).protectShield)
            assertEquals(archived.eventMarkers, fallback.eventMarkers)
        }
    }

    private fun ReplayScene.shadowBall() = chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Shadow Ball" }

    private fun assertOrdinaryControlsHeld(scene: ReplayScene, pts: Long) {
        assertTrue("No ordinary controls at native PTS $pts", scene.chargeControlsHeld)
    }

    private fun model(pixel: MatchArchive, review: ReplayVideoReview, panel: String): MatchReplayModel {
        val cries = Json.decodeFromString<ReplayAudioRecovery>(resource("pixel-aerial-ace-cries.json"))
        val entrance = Json.decodeFromString<ReplayAudioRecovery>(resource("nov22-pixel-shadow-ball-entrance.json"))
        return MatchReplayModel(pixel, videoReview = review,
            speciesIdsByName = mapOf("Jumpluff" to 189, "Gallade" to 475, "Golbat" to 42, "Gourgeist" to 711),
            audioRecovery = cries.copy(entranceSounds = entrance.entranceSounds),
            fastMovesBySpeciesName = mapOf("Jumpluff" to listOf(Move("Fairy Wind", PokemonType.FAIRY, 3, 9, true, 2))),
            shieldImpactReadings = listOf(ReplayShieldImpactReading(panel, true)),
            chargedMovesBySpeciesName = mapOf(
                "Gourgeist (Average)" to listOf(Move("Shadow Ball", PokemonType.GHOST, 100, 50, false),
                    Move("Seed Bomb", PokemonType.GRASS, 55, 40, false)),
                "Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 60, 45, false),
                    Move("Energy Ball", PokemonType.GRASS, 80, 45, false)),
            ))
    }

    private fun review() = Json.decodeFromString<ReplayVideoReview>(resource("nov22-pixel-shadow-ball-review.json"))

    private fun resource(name: String) = requireNotNull(javaClass.getResource("/replay/$name")).readText()

    private fun archive(id: String): MatchArchive {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426") ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val file = directory.listFiles().orEmpty().singleOrNull { id in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Stage the original November 22 archive $id", file != null)
        return requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private companion object {
        const val CONTROLS_CLEAR = 100_552_144_444L
        const val READY = 101_403_533_333L
        const val FIRST_GHOST = 102_583_244_444L
        const val NICE = 105_317_144_444L
        const val GRADE_CLEAR = 108_007_700_000L
        const val NEAR_HP_FIRST_RETURNS = 109_252_322_222L
        const val SHADOW_BALL_BANNER = 109_371_033_333L
        const val NEAR_HP_PAN_LEFT = 109_882_333_333L
        const val RELEASE_HP_SOURCE_PTS = 109_901_403_874L
        const val FAR_HP_FIRST_RETURN = 110_016_355_555L
        const val NEAR_HP_LAST_WHOLE = 110_039_900_000L
        const val NEAR_HP_HIDDEN = 110_072_344_444L
        const val SHIELD_ON = 110_127_177_777L
        const val SHADOW_BALL_CONTACT = 110_931_200_000L
        const val SHIELD_CLEAR = 111_005_944_444L
        const val INCOMING_LEGIBLE = 112_360_111_111L
        const val NEAR_HP_MOVES_BACK = 112_448_433_333L
        const val HANDOFF_HP_SOURCE_PTS = 112_807_504_267L
        const val FAR_HP_BEFORE_PROMPT = 113_117_944_444L
        const val RELEASE_HP_MEASUREMENT = "a2fbd2db-50ef-4ea2-a2d8-bfb2711c6a22"
        const val RELEASE_COMPLETE_BAR = "b3fbc9e6-6e7f-48cd-bd5d-de0c68f02768"
        const val HANDOFF_HP_MEASUREMENT = "9c348f30-bef0-422d-93d4-feb794e07d9d"
        const val HANDOFF_COMPLETE_BAR = "238ff21f-8e62-442d-a678-856eb5a5a1e6"
        const val OLD_PLAYER_HP_MEASUREMENT = "0f0389e4-19bf-4a1d-83e0-b65f31996c83"
        const val OTHER_SIDE_HP_MEASUREMENT = "123b19c5-a206-41b6-bebd-ae91853cda4d"
        const val FAR_HP_COMPLETE_BAR = "9c466814-8239-4fe6-8e54-d4c1efd1dfc4"
        const val EARLIER_FAR_COMPLETE_BAR = "994aacd9-2aa1-4b40-ac55-937a21321061"
        const val FAR_HP_SOURCE = 1_034_607_017_281L
        const val RELEASE_HP_SOURCE = 1_031_700_916_888L
        const val ARCHIVED_SHADOW_BALL = 1_031_700_916_888L
    }
}
