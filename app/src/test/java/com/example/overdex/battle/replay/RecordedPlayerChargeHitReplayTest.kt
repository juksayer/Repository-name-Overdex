package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPlayerChargeHitReplayTest {
    @Test fun theRecordedDragonClawUsesItsOwnPreparationAndHitsTheLivingGolbat() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val before = MatchArchiveSerializer.serialize(pixel)
        val review = review()
        val hit = review.playerChargeHits.single()
        assertEquals(hit, review.checked(pixel)?.playerChargeHits?.single())
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(videoNanos: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(videoNanos))

        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val reviewed = model(pixel, review)
        val baseline = model(pixel, review.copy(playerChargeHits = emptyList()))
        val snapshots = listOf(CONTROLS_BETWEEN, CONTROLS_FADE, READY, NICE, NICE_CLEAR,
            NAMED_BANNER, HP_TRAIL, CLAW_EFFECT, hit.effectContactVideoNanos, hit.effectClearVideoNanos,
            HP_SETTLED, CONTROLS_RETURN)
        for ((actual, original) in listOf(reviewed to baseline, reviewed.pairedWith(pairing) to baseline.pairedWith(pairing))) {
            fun scene(videoNanos: Long) = actual.sceneAt(at(videoNanos))

            assertTrue(scene(PRIOR_POISON_FANG).announcement.orEmpty().contains("Golbat used Poison Fang"))
            val between = scene(CONTROLS_BETWEEN)
            assertOrdinaryControls(between)
            assertEquals(listOf("Dragon Claw", "Brutal Swing"), between.playerChargedMoves.map { it.moveName })
            val preparation = scene(CONTROLS_FADE)
            assertTrue(preparation.chargeControlsHeld)
            assertEquals(ReplayChargePhase.CHARGING, preparation.dragonClaw().phase)
            assertTrue(scene(READY).announcement.orEmpty().contains("Get Ready", ignoreCase = true))
            assertNull(scene(requireNotNull(hit.gradeOnVideoNanos) - 1).qteMilestone)
            assertEquals("NICE", scene(NICE).qteMilestone)
            assertEquals("PLAYER", scene(NICE).qteMilestoneSide)
            assertEquals(1, scene(NICE).dragonClaw().qteLevel)
            assertNull(scene(NICE_CLEAR).qteMilestone)
            assertEquals(1, scene(NICE_CLEAR).dragonClaw().qteLevel)

            val use = scene(NAMED_BANNER).dragonClaw()
            assertEquals(ReplayChargePhase.STRIKING, use.phase)
            assertEquals(at(hit.releaseVideoNanos), use.announcementAtNanos)
            assertEquals("Turtonator used Dragon Claw!", scene(NAMED_BANNER).announcement)
            assertNull(scene(hit.damageTrailVideoNanos - 1).reviewedOpponentChargeHp)

            val firstTrail = scene(HP_TRAIL)
            assertEquals("Golbat", firstTrail.opponent?.speciesName)
            assertTrue(firstTrail.opponent?.isFainted == false)
            assertNull(firstTrail.reviewedPlayerChargeEffect)
            val orange = requireNotNull(hit.orangeTrail)
            val bar = requireNotNull(firstTrail.reviewedOpponentChargeHp)
            assertEquals(orange.liveColumns.toFloat() / orange.interiorColumns, requireNotNull(bar.filledFraction), 0.00001f)
            assertEquals((orange.liveColumns + orange.damageColumns).toFloat() / orange.interiorColumns,
                requireNotNull(bar.damageTrailFraction), 0.00001f)
            assertTrue(bar.damageTimingReconstructed)
            assertNull(firstTrail.protectShield)
            assertFalse(firstTrail.dragonClaw().hitsProtectShield)
            val taper = requireNotNull(scene(39_956_388_888L).reviewedOpponentChargeHp)
            assertEquals(20f / 150f, requireNotNull(taper.damageTrailFraction) - requireNotNull(taper.filledFraction), 0.015f)
            val cleared = requireNotNull(scene(orange.clearVideoNanos).reviewedOpponentChargeHp)
            assertEquals(bar.filledFraction, cleared.filledFraction)
            assertNull(cleared.damageTrailFraction)

            assertNull(scene(hit.effectStartVideoNanos - 1).reviewedPlayerChargeEffect)
            val visible = requireNotNull(scene(CLAW_EFFECT).reviewedPlayerChargeEffect)
            assertEquals("Dragon Claw", visible.moveName)
            assertEquals(PokemonType.DRAGON, visible.type)
            assertTrue(visible.progress in 0f..1f)
            assertNull(visible.contactProgress)
            val atContact = scene(hit.effectContactVideoNanos)
            assertEquals(1f, requireNotNull(atContact.reviewedPlayerChargeEffect?.progress), 0f)
            assertEquals(0f, requireNotNull(atContact.reviewedPlayerChargeEffect?.contactProgress), 0f)
            assertNull(atContact.dragonClaw().finishingAssociation)
            assertNull(atContact.protectShield)
            assertTrue(scene(hit.controlsReturnVideoNanos - 1).chargeControlsHeld)
            assertNull(scene(hit.effectClearVideoNanos).reviewedPlayerChargeEffect)
            assertNull(requireNotNull(scene(HP_SETTLED).reviewedOpponentChargeHp).damageTrailFraction)
            val settled = requireNotNull(scene(CONTROLS_RETURN).reviewedOpponentChargeHp)
            assertEquals(scene(CONTROLS_RETURN).opponentHp?.filledFraction, settled.filledFraction)
            assertNull(settled.damageTrailFraction)
            assertOrdinaryControls(scene(CONTROLS_RETURN))
            val prepAt = at(READY + 300_000_000L)
            val closeAt = at(requireNotNull(hit.windupZoom).framedVideoNanos)
            assertTrue(requireNotNull(actual.sceneAt(closeAt).chargeCamera).poseAt(closeAt).scale >
                requireNotNull(actual.sceneAt(prepAt).chargeCamera).poseAt(prepAt).scale)
            assertEquals(atContact, scene(hit.effectContactVideoNanos))

            val forward = snapshots.map(::scene)
            assertEquals(forward.asReversed(), snapshots.asReversed().map(::scene))
            for ((native, displayed) in snapshots.zip(forward)) {
                val recorded = original.sceneAt(at(native))
                assertEquals(recorded.opponentHp, displayed.opponentHp)
                assertEquals(recorded.playerHp, displayed.playerHp)
                assertEquals(recorded.opponentEnergy, displayed.opponentEnergy)
                assertEquals(recorded.playerEnergy, displayed.playerEnergy)
                assertEquals(recorded.playerSpentEnergy, displayed.playerSpentEnergy)
            }
            assertEquals(original.eventMarkers, actual.eventMarkers)
            assertEquals(original.finishingAttributions, actual.finishingAttributions)
            assertEquals(original.attackSoundEvents, actual.attackSoundEvents)
            assertEquals(original.timedArticles, actual.timedArticles)
            val marker = actual.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
                it.side == "PLAYER" && it.label == "Charged move · Dragon Claw" }
            assertEquals(ARCHIVED_RELEASE, marker.atNanos)
            assertEquals(ARCHIVED_RELEASE, marker.sourceAtNanos)
            assertNull(marker.finishingAttribution)
            val spend = actual.timedArticles.single { it.articleId == hit.chargeArticleId }
            assertEquals(ARCHIVED_RELEASE, spend.monotonicTimeNanos)
            assertEquals(50, (spend.payload as ArchivedChargedMoveEnergySpent).energyCost)
        }
        assertEquals(before, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun recordedDragonTargetsTravelAndClearWithoutChangingTheChargeGradeOrLedger() {
        val pixel = archive("d2895133")
        val review = review()
        val hit = review.playerChargeHits.single()
        val before = MatchArchiveSerializer.serialize(pixel)
        val clock = requireNotNull(review.calibratedClock(pixel))
        val displayed = model(pixel, review)
        val baseline = model(pixel, review.copy(playerChargeHits = listOf(hit.copy(qteBubbles = null))))
        val moondrop = archive("dc17f020")
        val pair = PairedReplayEvidenceBuilder.build(
            pixel, moondrop, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moondrop),
        )
        val paired = displayed.pairedWith(pair)
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        fun scene(pts: Long) = displayed.sceneAt(at(pts))

        assertNull(scene(READY).reviewedQte)
        assertNull(scene(31_400_000_000L).reviewedQte)
        val first = requireNotNull(scene(FIRST_DRAGON_GLYPH).reviewedQte)
        assertEquals(PokemonType.DRAGON, first.type)
        assertTrue(first.bubbles.any { it.x < .20f && it.opacity > 0f })
        assertNull(scene(FIRST_DRAGON_GLYPH).qteMilestone)

        val grouped = requireNotNull(scene(32_097_188_888L).reviewedQte).bubbles
        assertEquals(5, grouped.size)
        assertTrue(grouped.all { it.diameter in 0.16f..0.25f })
        val advanced = requireNotNull(scene(32_259_733_333L).reviewedQte).bubbles
        assertTrue(advanced.map { it.x }.average() > grouped.map { it.x }.average() + .07)
        assertTrue(advanced.map { it.y }.average() > grouped.map { it.y }.average() + .03)
        val overlapping = requireNotNull(scene(OVERLAPPING_DRAGON_WAVES).reviewedQte).bubbles
        assertTrue(overlapping.any { it.x < .30f } && overlapping.any { it.x > .65f })

        val nice = scene(NICE)
        assertEquals("NICE", nice.qteMilestone)
        assertTrue(requireNotNull(scene(LAST_DRAGON_TARGETS).reviewedQte).bubbles.any { it.opacity in 0.01f..0.9f })
        assertNull(scene(DRAGON_TARGETS_CLEAR).reviewedQte)
        assertNull(scene(NAMED_BANNER).reviewedQte)
        assertEquals(first, scene(FIRST_DRAGON_GLYPH).reviewedQte)
        assertEquals(nice, scene(NICE))

        for (pts in listOf(FIRST_DRAGON_GLYPH, OVERLAPPING_DRAGON_WAVES, NICE, DRAGON_TARGETS_CLEAR, NAMED_BANNER)) {
            val original = baseline.sceneAt(at(pts))
            assertEquals(original.qteMilestone, scene(pts).qteMilestone)
            assertEquals(original.chargedMoveActions, scene(pts).chargedMoveActions)
            assertEquals(scene(pts).reviewedQte, paired.sceneAt(at(pts)).reviewedQte)
        }
        assertEquals(baseline.eventMarkers, displayed.eventMarkers)
        assertEquals(baseline.attackSoundEvents, displayed.attackSoundEvents)
        assertEquals(baseline.timedArticles, displayed.timedArticles)
        assertEquals(before, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun hpVisibilityFollowsEachBarWhileTheBodiesLeaveAndReturn() {
        val pixel = archive("d2895133")
        val review = review()
        val hit = review.playerChargeHits.single()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val displayed = model(pixel, review)
        val baseline = model(pixel, review.copy(playerChargeHits = listOf(hit.copy(
            playerHpOutOfFrame = null, opponentHpOutOfFrame = null,
        ))))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        fun scene(pts: Long) = displayed.sceneAt(at(pts))

        val qte = scene(NICE)
        assertTrue(qte.playerBodyInFrame)
        assertEquals(false, qte.reviewedPlayerHpInFrame)
        assertEquals(false, qte.reviewedOpponentHpInFrame)
        val release = scene(NAMED_BANNER)
        assertTrue(release.playerBodyInFrame)
        assertEquals(true, release.reviewedPlayerHpInFrame)

        val attackerBar = scene(PLAYER_HP_AFTER_BODY_EXIT)
        assertFalse(attackerBar.playerBodyInFrame)
        assertEquals(true, attackerBar.reviewedPlayerHpInFrame)
        val recipientBar = scene(GOLBAT_HP_BEFORE_BODY_RETURNS)
        assertFalse(recipientBar.opponentBodyInFrame)
        assertEquals(true, recipientBar.reviewedOpponentHpInFrame)
        assertEquals(false, recipientBar.reviewedPlayerHpInFrame)

        val returnBar = scene(PLAYER_HP_BEFORE_BODY_RETURNS)
        assertFalse(returnBar.playerBodyInFrame)
        assertEquals(true, returnBar.reviewedPlayerHpInFrame)
        assertTrue(scene(CONTROLS_RETURN).playerBodyInFrame)
        assertNull(scene(CONTROLS_RETURN).reviewedPlayerHpInFrame)
        assertNull(scene(CONTROLS_RETURN).reviewedOpponentHpInFrame)
        assertEquals(attackerBar, scene(PLAYER_HP_AFTER_BODY_EXIT))

        for (pts in listOf(NICE, NAMED_BANNER, PLAYER_HP_AFTER_BODY_EXIT, GOLBAT_HP_BEFORE_BODY_RETURNS,
            PLAYER_HP_BEFORE_BODY_RETURNS, CONTROLS_RETURN)) {
            val original = baseline.sceneAt(at(pts))
            assertEquals(original.playerHp, scene(pts).playerHp)
            assertEquals(original.opponentHp, scene(pts).opponentHp)
            assertEquals(original.reviewedOpponentChargeHp, scene(pts).reviewedOpponentChargeHp)
        }
    }

    @Test fun hpPlacementFollowsTheNativeBarsAndKeepsTheRecordedHpAndTimeline() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val before = MatchArchiveSerializer.serialize(pixel)
        val review = review()
        val hit = review.playerChargeHits.single()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val reviewed = model(pixel, review)
        val baseline = model(pixel, review.copy(playerChargeHits = listOf(hit.copy(
            playerHpPlacement = null, opponentHpPlacement = null,
        ))))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val samples = listOf(HP_OPENING, HP_OPENING_PIVOT, NICE, HP_RELEASE, PLAYER_HP_AFTER_BODY_EXIT,
            GOLBAT_HP_BEFORE_BODY_RETURNS, HP_TRAIL, PLAYER_HP_BEFORE_BODY_RETURNS, CONTROLS_RETURN)
        for ((actual, original) in listOf(reviewed to baseline, reviewed.pairedWith(pairing) to baseline.pairedWith(pairing))) {
            fun scene(pts: Long) = actual.sceneAt(at(pts))

            assertNull(scene(CONTROLS_BETWEEN).reviewedPlayerHpPlacement)
            assertPlacement(scene(HP_OPENING).reviewedPlayerHpPlacement, .2049632f, .3600352f, .2849265f, .0140845f)
            assertPlacement(scene(HP_OPENING).reviewedOpponentHpPlacement, .6443015f, .2508803f, .2886029f, .0140845f)
            assertPlacement(scene(HP_OPENING_PIVOT).reviewedPlayerHpPlacement, .4292279f, .3934859f, .2849265f, .0140845f)
            assertNull(scene(NICE).reviewedPlayerHpPlacement)
            assertNull(scene(NICE).reviewedOpponentHpPlacement)
            assertPlacement(scene(HP_RELEASE).reviewedPlayerHpPlacement, .5027574f, .5061620f, .2849265f, .0140845f)
            assertPlacement(scene(PLAYER_HP_AFTER_BODY_EXIT).reviewedPlayerHpPlacement, .2049632f, .6505282f, .2849265f, .0140845f)

            val opponentOnly = scene(GOLBAT_HP_BEFORE_BODY_RETURNS)
            assertFalse(opponentOnly.opponentBodyInFrame)
            assertNull(opponentOnly.reviewedPlayerHpPlacement)
            assertPlacement(opponentOnly.reviewedOpponentHpPlacement, .8005515f, .4471831f, .2849265f, .0140845f)
            val returning = scene(PLAYER_HP_BEFORE_BODY_RETURNS)
            assertFalse(returning.playerBodyInFrame)
            assertPlacement(returning.reviewedPlayerHpPlacement, .2031250f, .6500880f, .2849265f, .0149648f)
            assertPlacement(returning.reviewedOpponentHpPlacement, .5909926f, .3595951f, .2886029f, .0132042f)
            assertNull(scene(CONTROLS_RETURN).reviewedPlayerHpPlacement)
            assertNull(scene(CONTROLS_RETURN).reviewedOpponentHpPlacement)

            val forward = samples.map(::scene)
            assertEquals(forward.asReversed(), samples.asReversed().map(::scene))
            for ((pts, display) in samples.zip(forward)) {
                val ordinary = original.sceneAt(at(pts))
                assertEquals(ordinary.playerHp, display.playerHp)
                assertEquals(ordinary.opponentHp, display.opponentHp)
                assertEquals(ordinary.reviewedOpponentChargeHp, display.reviewedOpponentChargeHp)
                assertEquals(ordinary.reviewedPlayerHpInFrame, display.reviewedPlayerHpInFrame)
                assertEquals(ordinary.reviewedOpponentHpInFrame, display.reviewedOpponentHpInFrame)
                assertEquals(ordinary.chargedMoveActions, display.chargedMoveActions)
            }
            assertEquals(original.eventMarkers, actual.eventMarkers)
            assertEquals(original.finishingAttributions, actual.finishingAttributions)
            assertEquals(original.attackSoundEvents, actual.attackSoundEvents)
            assertEquals(original.timedArticles, actual.timedArticles)
        }
        assertEquals(before, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun anInvalidHpPlacementOnlyFallsBackForItsOwnBar() {
        val pixel = archive("d2895133")
        val review = review()
        val hit = review.playerChargeHits.single()
        val samples = requireNotNull(hit.playerHpPlacement)
        val sample = samples.first()
        val invalid = hit.copy(playerHpPlacement = listOf(sample.copy(placement = sample.placement.copy(centerX = -0.2f))) +
            samples.drop(1))
        val clock = requireNotNull(review.calibratedClock(pixel))
        val at = requireNotNull(clock.nativeVideoToArchiveNanos(HP_OPENING))
        val normal = model(pixel, review).sceneAt(at)
        val fallback = model(pixel, review.copy(playerChargeHits = listOf(invalid))).sceneAt(at)

        assertEquals(true, fallback.reviewedPlayerHpInFrame)
        assertNull(fallback.reviewedPlayerHpPlacement)
        assertEquals(normal.copy(reviewedPlayerHpPlacement = null), fallback)
        assertPlacement(fallback.reviewedOpponentHpPlacement, .6443015f, .2508803f, .2886029f, .0140845f)
    }

    @Test fun intermediateHpPlacementNeverBridgesAHiddenOrUnmeasuredInterval() {
        val opening = ReplayReviewedHpPlacement(.25f, .40f, .28f, .014f)
        val moving = ReplayReviewedHpPlacement(.45f, .50f, .28f, .014f)
        val returned = ReplayReviewedHpPlacement(.20f, .65f, .29f, .015f)
        val track = ReplayReviewedHpTrack(listOf(
            ReplayReviewedHpTrack.Sample(100_000_000L, opening),
            ReplayReviewedHpTrack.Sample(180_000_000L, moving),
            ReplayReviewedHpTrack.Sample(450_000_000L, returned),
        ), listOf(195_000_000L until 410_000_000L))

        assertPlacement(track.placementAt(140_000_000L), .35f, .45f, .28f, .014f)
        assertEquals(moving, track.placementAt(194_000_000L))
        assertNull(track.placementAt(195_000_000L))
        assertNull(track.placementAt(425_000_000L))
        assertEquals(returned, track.placementAt(450_000_000L))
        assertNull(track.placementAt(500_000_000L))
    }

    private fun assertPlacement(placement: ReplayReviewedHpPlacement?, x: Float, y: Float, width: Float, height: Float) {
        val bar = requireNotNull(placement)
        assertEquals(x, bar.centerX, .00002f)
        assertEquals(y, bar.centerY, .00002f)
        assertEquals(width, bar.width, .00002f)
        assertEquals(height, bar.height, .00002f)
    }

    @Test fun malformedTargetsAndHpVisibilityOnlyDisableTheirOwnArtwork() {
        val pixel = archive("d2895133")
        val review = review()
        val hit = review.playerChargeHits.single()
        val firstHidden = requireNotNull(hit.playerHpOutOfFrame).first()
        val corrupt = hit.copy(
            qteBubbles = requireNotNull(hit.qteBubbles).copy(firstClearVideoNanos = hit.releaseVideoNanos + 1),
            playerHpOutOfFrame = listOf(firstHidden.copy(firstVisibleVideoNanos = firstHidden.firstAbsentVideoNanos)),
        )
        val clock = requireNotNull(review.calibratedClock(pixel))
        val valid = model(pixel, review)
        val invalid = model(pixel, review.copy(playerChargeHits = listOf(corrupt)))
        val nice = requireNotNull(clock.nativeVideoToArchiveNanos(NICE))
        val rejected = invalid.sceneAt(nice)
        assertNull(rejected.reviewedQte)
        assertNull(rejected.reviewedPlayerHpInFrame)
        assertEquals(false, rejected.reviewedOpponentHpInFrame)
        assertEquals("NICE", rejected.qteMilestone)
        assertEquals(valid.sceneAt(nice).chargedMoveActions, rejected.chargedMoveActions)
        val contact = requireNotNull(clock.nativeVideoToArchiveNanos(hit.effectContactVideoNanos))
        assertEquals(valid.sceneAt(contact).reviewedPlayerChargeEffect, invalid.sceneAt(contact).reviewedPlayerChargeEffect)
        assertEquals(valid.eventMarkers, invalid.eventMarkers)
        assertEquals(valid.finishingAttributions, invalid.finishingAttributions)

        val wrongType = hit.copy(qteBubbles = requireNotNull(hit.qteBubbles).copy(type = PokemonType.FIRE))
        val mismatch = model(pixel, review.copy(playerChargeHits = listOf(wrongType))).sceneAt(nice)
        assertNull(mismatch.reviewedQte)
        assertEquals("NICE", mismatch.qteMilestone)
        assertEquals(false, mismatch.reviewedPlayerHpInFrame)
    }

    @Test fun playbackInterpolatesMatchedTargetsOnlyBetweenNearbySamples() {
        val bubble = ReplayReviewedQteBubble(id = 4, x = .1f, y = .2f, diameter = .22f, opacity = 1f)
        val other = bubble.copy(id = 5, x = .45f)
        val first = ReplayReviewedQte.Sample(1_000_000_000L, listOf(bubble))
        val near = ReplayReviewedQte.Sample(1_040_000_000L, listOf(bubble.copy(x = .2f), other))
        val far = ReplayReviewedQte.Sample(1_260_000_000L, listOf(bubble.copy(x = .8f)))
        val bubbles = ReplayReviewedQte(PokemonType.DRAGON, listOf(first, near, far), 1_300_000_000L)
        assertNull(bubbles.frameAt(first.atNanos - 1))
        val halfway = requireNotNull(bubbles.frameAt(1_020_000_000L)).bubbles.single()
        assertEquals(bubble.id, halfway.id)
        assertEquals(.15f, halfway.x, .0001f)
        assertEquals(near.bubbles, bubbles.frameAt(1_070_000_000L)?.bubbles)
        assertNull(bubbles.frameAt(1_180_000_000L))
        assertEquals(far.bubbles, bubbles.frameAt(far.atNanos)?.bubbles)
        assertNull(bubbles.frameAt(1_300_000_000L))
        assertEquals(halfway, bubbles.frameAt(1_020_000_000L)?.bubbles?.single())
    }

    @Test fun aLaterIndependentPulseSurvivesSuppressionOfTheArchivedChargeTrail() {
        val trail = ReplayPlayerChargeHpTrail(.22f, .32f, 600L, 800L, 1_200L, "RED")
        val ordinary = ReplayHpState(.234f, damageTrailFraction = .56f,
            borderPulse = true, lastDamageSourceAtNanos = 1_200L)
        val displayed = requireNotNull(trail.displayAt(1_300L, ordinary))
        assertEquals(ordinary.filledFraction, displayed.filledFraction)
        assertTrue(displayed.borderPulse)
        assertNull(displayed.damageTrailFraction)
        assertNull(trail.displayAt(1_500L, ordinary.copy(filledFraction = .195f, lastDamageSourceAtNanos = 1_450L)))
    }

    @Test fun uncalibratedOrUncorroboratedReviewCannotDrawAnEarlierImpact() {
        val pixel = archive("d2895133")
        val review = review()
        val hit = review.playerChargeHits.single()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val baseline = model(pixel, review.copy(playerChargeHits = emptyList()))
        val withoutProof = listOf(
            review.copy(clockCalibration = null),
            review.copy(playerChargeHits = listOf(hit.copy(chargeArticleId = hit.impactCropArticleId))),
            review.copy(playerChargeHits = listOf(hit.copy(afterHpArticleId = hit.beforeHpArticleId))),
            review.copy(playerChargeHits = listOf(hit.copy(effectStartVideoNanos = hit.releaseVideoNanos))),
            review.copy(playerChargeHits = listOf(hit.copy(defender = "Gallade"))),
            review.copy(playerChargeHits = listOf(hit, hit.copy(controlsReturnVideoNanos = hit.controlsReturnVideoNanos + 5_000_000L))),
        )
        val damaged = pixel.copy(articles = pixel.articles.filterNot { it.articleId == hit.impactCropArticleId })
        val models = withoutProof.map { model(pixel, it) } + model(damaged, review)
        for (actual in models) {
            for (native in listOf(NICE, HP_TRAIL, CLAW_EFFECT)) {
                val at = requireNotNull(clock.nativeVideoToArchiveNanos(native))
                val scene = actual.sceneAt(at)
                assertNull(scene.reviewedPlayerChargeEffect)
                assertNull(scene.reviewedOpponentChargeHp)
                assertEquals(baseline.sceneAt(at).qteMilestone, scene.qteMilestone)
            }
        }
    }

    private fun ReplayScene.dragonClaw() = chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Dragon Claw" }

    private fun assertOrdinaryControls(scene: ReplayScene) {
        assertFalse(scene.chargeControlsHeld)
        assertTrue(scene.chargedMoveActions.isEmpty())
        assertNull(scene.decisionTimer)
        assertNull(scene.chargeCamera)
    }

    private fun model(pixel: MatchArchive, review: ReplayVideoReview) = MatchReplayModel(pixel,
        chargedMovesBySpeciesName = mapOf("Turtonator" to listOf(
            Move("Dragon Claw", PokemonType.DRAGON, 80, 50, false),
            Move("Dragon Pulse", PokemonType.DRAGON, 90, 55, false),
            Move("Brutal Swing", PokemonType.DARK, 55, 35, false),
        )), videoReview = review)

    private fun archive(id: String): MatchArchive {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426") ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val file = directory.listFiles().orEmpty().singleOrNull { id in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Stage the original November 22 archive $id", file != null)
        return requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private fun review() = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
        javaClass.getResource("/replay/nov22-pixel-dragon-claw-review.json")).readText())

    private companion object {
        // Sample one millisecond past each independently measured native frame to allow for TSV rounding.
        const val PRIOR_POISON_FANG = 29_000_000_000L
        const val CONTROLS_BETWEEN = 29_668_000_000L
        const val CONTROLS_FADE = 29_792_988_888L
        const val HP_OPENING = 30_160_655_555L
        const val HP_OPENING_PIVOT = 30_272_755_555L
        const val READY = 30_494_611_000L
        const val FIRST_DRAGON_GLYPH = 31_589_422_222L
        const val OVERLAPPING_DRAGON_WAVES = 32_575_533_333L
        const val NICE = 36_576_544_000L
        const val LAST_DRAGON_TARGETS = 37_051_044_444L
        const val DRAGON_TARGETS_CLEAR = 37_072_822_222L
        const val NICE_CLEAR = 37_073_822_000L
        const val NAMED_BANNER = 38_313_989_000L
        const val HP_RELEASE = 38_312_988_888L
        const val PLAYER_HP_AFTER_BODY_EXIT = 38_938_655_555L
        const val GOLBAT_HP_BEFORE_BODY_RETURNS = 38_999_966_666L
        const val HP_TRAIL = 39_204_022_000L
        const val CLAW_EFFECT = 39_353_244_444L
        const val PLAYER_HP_BEFORE_BODY_RETURNS = 40_290_844_444L
        const val HP_SETTLED = 40_580_000_000L
        const val CONTROLS_RETURN = 40_874_344_000L
        const val ARCHIVED_RELEASE = 960_944_821_818L
    }
}
