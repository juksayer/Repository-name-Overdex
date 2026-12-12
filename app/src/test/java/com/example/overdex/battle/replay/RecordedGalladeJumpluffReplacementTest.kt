package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedBattleDecisionTimerObserved
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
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

class RecordedGalladeJumpluffReplacementTest {
    @Test fun recordedDepartureAndSendInArtworkFollowTheirOwnClockInBothReplayModes() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val originalPixel = MatchArchiveSerializer.serialize(pixel)
        val originalMoon = MatchArchiveSerializer.serialize(moon)
        val review = review()
        assertNotNull(review.checked(pixel)?.opponentFaintReplacements?.singleOrNull())
        val fireReview = requireNotNull(review.checked(pixel)?.fastMoveEffects?.singleOrNull { it.useArticleId == INCINERATE_USE })
        assertEquals("PLAYER", fireReview.side)
        assertEquals("Gourgeist (Average)", fireReview.attacker)
        assertEquals("Jumpluff", fireReview.recipient)
        val hpReview = requireNotNull(fireReview.recipientHp)
        assertEquals(INCINERATE_DAMAGE, hpReview.damageArticleId)
        assertEquals(INCINERATE_COMPLETE_BAR, hpReview.completeBarArticleId)
        val damageAt = requireNotNull(pixel.articles.single { it.articleId == INCINERATE_DAMAGE }.monotonicTimeNanos)
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val baseline = model(pixel, review.copy(opponentFaintReplacements = emptyList(),
            fastMoveEffects = review.fastMoveEffects.filter { it.peerMatchId != null }))
        val reviewed = model(pixel, review)
        val pair = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))

        val points = listOf(COUNT_DROPS, LAST_GALLADE, GALLADE_BLOOM, OLD_EMPTY_HP, EMPTY_FIELD, NEW_BADGE,
            OLD_HP_CLEARS, BALL_THROWN, PLAYER_OUT_OF_FRAME, BALL_IN_FLIGHT, BALL_CLEARS, FIRST_JUMPLUFF,
            NEW_HP, FULL_GROWTH, LIGHT_LINGERS, LIGHT_CLEAR, FIRST_INCINERATE - 1, FIRST_INCINERATE, PLAYER_LAST_ABSENT,
            PLAYER_FIRST_FRINGE, CENTERED_COMBAT, PLAYER_BACK_IN_FRAME, PAN_MIDDLE, RIGHT_SLOT,
            WIDE_RELEASE - 1_000_000L, WIDE_RELEASE, INCINERATE_HP_ON - 1, INCINERATE_HP_ON,
            INCINERATE_CLEAR - 1, INCINERATE_CLEAR, PAIRED_HP_SOURCE, PIXEL_HP_SOURCE, PIXEL_HP_FRAME, INCINERATE_HP_LAST_ORANGE,
            INCINERATE_HP_CLEAR, INCINERATE_HP_CLEAR + 180_000_000L, NEXT_DAMAGE_PROFILE, NEXT_SETTLED_HP)
        for ((actual, original) in listOf(reviewed to baseline, reviewed.pairedWith(pair) to baseline.pairedWith(pair))) {
            fun scene(pts: Long) = actual.sceneAt(at(pts))
            val lastGallade = scene(LAST_GALLADE)
            assertEquals("Gallade", lastGallade.opponentArtworkCombatant?.speciesName)
            assertTrue(lastGallade.opponentBodyInFrame)
            assertEquals(1, scene(COUNT_DROPS).reviewedOpponentReplacement?.pokeBalls)
            fun controls(pts: Long) = requireNotNull(scene(pts).reviewedOpponentReplacement).controlsOpacity
            assertEquals(1f, controls(COUNT_DROPS), 0f)
            assertTrue(controls(93_076_111_111L) in 0.01f..0.5f)
            assertEquals(0f, controls(93_101_977_777L), 0f)
            assertEquals(0f, controls(95_799_300_000L), 0f)
            assertTrue(controls(95_853_000_000L) in 0.01f..0.99f)
            assertEquals(1f, controls(95_890_577_777L), 0f)
            val departure = scene(GALLADE_BLOOM)
            assertNotNull(departure.reviewedOpponentReplacement?.departureBloom)
            assertTrue(departure.opponentArtworkCombatant == null || !departure.opponentBodyInFrame)
            assertNull(scene(EMPTY_FIELD).opponentArtworkCombatant)
            assertEquals("Jumpluff", scene(NEW_BADGE).reviewedOpponentReplacement?.badgeSpecies)

            val unresolved = scene(93_413_877_777L).reviewedOpponentReplacement?.hp
            assertTrue(unresolved?.state?.filledFraction != 0f)
            val oldBar = requireNotNull(scene(OLD_EMPTY_HP).reviewedOpponentReplacement?.hp)
            assertEquals("Gallade", oldBar.species)
            assertEquals(0f, requireNotNull(oldBar.state.filledFraction), 0f)
            val fadingBar = requireNotNull(scene(94_347_722_222L).reviewedOpponentReplacement?.hp)
            assertNotNull(fadingBar.placement)
            assertTrue(fadingBar.opacity in 0.05f..0.95f)
            assertNull(scene(OLD_HP_CLEARS).reviewedOpponentReplacement?.hp)
            assertNull(scene(BALL_THROWN - 1).reviewedOpponentReplacement?.ball)
            assertNotNull(scene(BALL_THROWN).reviewedOpponentReplacement?.ball)
            val flight = scene(BALL_IN_FLIGHT)
            assertNull(flight.opponentArtworkCombatant)
            assertNull(flight.reviewedOpponentReplacement?.hp)
            assertNotNull(flight.reviewedOpponentReplacement?.ball)
            val witnessed = ReplayFastMoveAction("PLAYER", "Incinerate", PokemonType.FIRE, at(LAST_GALLADE), 0.8f)
            val predicted = listOf("PLAYER", "OPPONENT").map { side ->
                witnessed.copy(side = side, evidenceKinds = setOf(ReplayFastMoveRhythm.INFERRED))
            }
            val withPredictions = flight.copy(fastMoveActions = predicted + witnessed)
            assertEquals(listOf(witnessed), withPredictions.fastMoveBodyActions)
            assertEquals(listOf(witnessed), withPredictions.fastMoveArtworkActions)
            assertNull(scene(BALL_CLEARS).reviewedOpponentReplacement?.ball)
            assertNull(scene(FIRST_JUMPLUFF - 1).opponentArtworkCombatant)
            val entry = scene(FIRST_JUMPLUFF)
            assertEquals("Jumpluff", entry.opponentArtworkCombatant?.speciesName)
            assertTrue(requireNotNull(entry.opponentSwitchArtwork?.pose).spriteOpacity > 0f)
            assertNull(scene(NEW_HP - 1).reviewedOpponentReplacement?.hp)
            val newBar = requireNotNull(scene(NEW_HP).reviewedOpponentReplacement?.hp)
            assertEquals("Jumpluff", newBar.species)
            assertEquals(147f / 152f, requireNotNull(newBar.state.filledFraction), 0.0001f)

            val glowing = scene(LIGHT_LINGERS)
            assertEquals("Jumpluff", glowing.opponent?.speciesName)
            assertEquals("Jumpluff", glowing.opponentArtworkCombatant?.speciesName)
            assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM, glowing.opponentSendInMaterialization?.phase)
            assertNull(scene(LIGHT_CLEAR).opponentSendInMaterialization)
            assertEquals("Jumpluff", scene(LIGHT_CLEAR).opponentArtworkCombatant?.speciesName)

            val full = requireNotNull(scene(FULL_GROWTH).reviewedOpponentReplacement?.arrivalPose)
            assertEquals(.506f, full.centerX, .025f)
            assertEquals(.595f, full.centerY, .025f)
            assertEquals(1f, full.scale, .05f)
            val centered = requireNotNull(scene(CENTERED_COMBAT).reviewedOpponentReplacement?.arrivalPose)
            val panning = requireNotNull(scene(PAN_MIDDLE).reviewedOpponentReplacement?.arrivalPose)
            val returned = requireNotNull(scene(RIGHT_SLOT).reviewedOpponentReplacement?.arrivalPose)
            assertEquals(.50f, centered.centerX, .025f)
            assertEquals(.56f, panning.centerX, .025f)
            assertEquals(.64f, returned.centerX, .025f)
            assertEquals(full.scale, centered.scale, .025f)
            assertEquals(.85f, panning.scale, .035f)
            assertEquals(.70f, returned.scale, .025f)
            val beforeRelease = scene(WIDE_RELEASE - 1_000_000L)
            val atRelease = scene(WIDE_RELEASE)
            val settled = requireNotNull(beforeRelease.reviewedOpponentReplacement?.arrivalPose)
            assertEquals(.70f, settled.scale, .025f)
            assertEquals(1f, settled.neutralAlignment, 0f)
            assertEquals(1f, requireNotNull(beforeRelease.opponentSwitchArtwork?.pose).spriteScale, .025f)
            assertNull(atRelease.reviewedOpponentReplacement)
            assertEquals("Jumpluff", atRelease.opponentArtworkCombatant?.speciesName)
            assertTrue(centered.centerY > panning.centerY && panning.centerY > returned.centerY)
            assertTrue(centered.offsetFromNeutralX < panning.offsetFromNeutralX)
            assertTrue(panning.offsetFromNeutralX < returned.offsetFromNeutralX)
            fun hpPlacement(pts: Long) = requireNotNull(scene(pts).reviewedOpponentReplacement?.hp?.placement)
            val centeredHp = hpPlacement(CENTERED_COMBAT)
            val panningHp = hpPlacement(PAN_MIDDLE)
            val rightHp = hpPlacement(RIGHT_SLOT)
            assertEquals(.5009191f, centeredHp.centerX, .0001f)
            assertEquals(.5083627f, centeredHp.centerY, .0001f)
            assertEquals(.5597426f, panningHp.centerX, .0001f)
            assertEquals(.4784331f, panningHp.centerY, .0001f)
            assertEquals(.6406250f, rightHp.centerX, .0001f)
            assertEquals(.4427817f, rightHp.centerY, .0001f)

            assertTrue(scene(BALL_THROWN).playerBodyInFrame)
            assertFalse(scene(PLAYER_OUT_OF_FRAME).playerBodyInFrame)
            assertFalse(scene(FULL_GROWTH).playerBodyInFrame)
            assertFalse(scene(FIRST_INCINERATE).playerBodyInFrame)
            assertFalse(scene(PLAYER_LAST_ABSENT).playerBodyInFrame)
            assertTrue(scene(PLAYER_FIRST_FRINGE).playerBodyInFrame)
            assertTrue(scene(PLAYER_BACK_IN_FRAME).playerBodyInFrame)
            assertTrue(scene(RIGHT_SLOT).playerBodyInFrame)
            assertNotNull(scene(FULL_GROWTH).playerHp)
            assertNull(scene(BALL_IN_FLIGHT).visibleDecisionTimer)
            assertNull(scene(FIRST_JUMPLUFF).visibleDecisionTimer)
            assertNull(scene(FULL_GROWTH).visibleDecisionTimer)

            fun fire(pts: Long) = scene(pts).fastMoveArtworkActions.filter { INCINERATE_USE in it.sourceArticleIds }
            assertTrue(fire(FIRST_INCINERATE - 1).isEmpty())
            val launched = fire(FIRST_INCINERATE).single()
            assertEquals("PLAYER", launched.side)
            assertEquals("Incinerate", launched.moveName)
            assertEquals(0f, launched.progress, 0f)
            assertEquals(0f, requireNotNull(launched.effectFade), 0f)
            assertTrue(damageAt in launched.damageObservationTimesNanos)
            assertTrue(at(CENTERED_COMBAT) < damageAt)
            assertNull(launched.finishingAssociation)
            val contact = fire(CENTERED_COMBAT).single()
            assertEquals(1f, contact.progress, 0f)
            assertEquals(0f, requireNotNull(contact.effectFade), 0f)
            val duringPan = fire(PAN_MIDDLE).single()
            assertEquals(1f, duringPan.progress, 0f)
            assertTrue(requireNotNull(duringPan.effectFade) in .01f..0.99f)
            assertEquals(contact.sourceArticleIds, duringPan.sourceArticleIds)
            assertEquals(launched.impactAtNanos, duringPan.impactAtNanos)
            assertEquals(launched.damageObservationTimesNanos, duringPan.damageObservationTimesNanos)
            assertTrue(requireNotNull(fire(INCINERATE_CLEAR - 1).single().effectFade) > .99f)
            assertTrue(fire(INCINERATE_CLEAR).isEmpty())

            fun visibleOpponentHp(pts: Long) = requireNotNull(scene(pts).let { it.reviewedFastMoveHp["OPPONENT"] ?: it.opponentHp })
            fun orangeFraction(pts: Long): Float {
                val hp = visibleOpponentHp(pts)
                return (hp.damageTrailFraction ?: requireNotNull(hp.filledFraction)) - requireNotNull(hp.filledFraction)
            }
            assertEquals(0f, orangeFraction(INCINERATE_HP_ON - 1), 0f)
            val firstTrail = requireNotNull(scene(INCINERATE_HP_ON).reviewedFastMoveHp["OPPONENT"])
            assertEquals("Jumpluff", scene(INCINERATE_HP_ON).opponentArtworkCombatant?.speciesName)
            assertEquals("GREEN", firstTrail.reviewedFillColor)
            assertEquals(128f / 148f, requireNotNull(firstTrail.filledFraction), .00001f)
            assertEquals(20f / 148f, orangeFraction(INCINERATE_HP_ON), .00001f)
            assertFalse(firstTrail.borderPulse)
            assertNull(scene(INCINERATE_HP_ON).reviewedFastMoveHp["PLAYER"])
            assertEquals(.9893617f, requireNotNull(scene(INCINERATE_HP_ON).opponentHp?.filledFraction), .001f)
            assertEquals(20f / 148f, orangeFraction(PAIRED_HP_SOURCE), .00001f)
            assertFalse(visibleOpponentHp(PIXEL_HP_SOURCE).borderPulse)
            assertEquals(16f / 148f, orangeFraction(PIXEL_HP_FRAME), .00001f)
            assertEquals(.85714287f, requireNotNull(scene(PIXEL_HP_FRAME).opponentHp?.filledFraction), .001f)
            assertEquals(1f / 148f, orangeFraction(INCINERATE_HP_LAST_ORANGE), .00001f)
            val cleared = visibleOpponentHp(INCINERATE_HP_CLEAR)
            assertEquals("GREEN", cleared.reviewedFillColor)
            assertEquals(127f / 148f, requireNotNull(cleared.filledFraction), .00001f)
            assertNull(cleared.damageTrailFraction)
            assertFalse(cleared.borderPulse)
            assertEquals(0f, orangeFraction(INCINERATE_HP_CLEAR + 180_000_000L), 0f)
            if (actual === reviewed) {
                assertNull(scene(NEXT_DAMAGE_PROFILE).reviewedFastMoveHp["OPPONENT"])
                assertNull(scene(NEXT_SETTLED_HP).reviewedFastMoveHp["OPPONENT"])
            }
            assertTrue(requireNotNull(scene(NEXT_SETTLED_HP).opponentHp?.filledFraction) < .85f)

            val forward = points.map(::scene)
            assertEquals(forward.asReversed(), points.asReversed().map(::scene))
            for ((pts, display) in points.zip(forward)) {
                val ledger = original.sceneAt(at(pts))
                assertEquals(ledger.opponent, display.opponent)
                assertEquals(ledger.player, display.player)
                assertEquals(ledger.opponentHp, display.opponentHp)
                assertEquals(ledger.playerHp, display.playerHp)
                assertEquals(ledger.opponentEnergy, display.opponentEnergy)
                assertEquals(ledger.playerEnergy, display.playerEnergy)
                assertEquals(ledger.opponentResources, display.opponentResources)
                assertEquals(ledger.playerResources, display.playerResources)
                assertEquals(ledger.decisionTimer, display.decisionTimer)
                assertEquals(ledger.fastMoveActions, display.fastMoveActions)
                assertEquals(ledger.chargedMoveActions, display.chargedMoveActions)
            }
            assertEquals(original.eventMarkers, actual.eventMarkers)
            assertEquals(original.finishingAttributions, actual.finishingAttributions)
            assertEquals(original.attackSoundEvents, actual.attackSoundEvents)
            assertEquals(original.timedArticles, actual.timedArticles)
            assertEquals(1, actual.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT &&
                it.side == "OPPONENT" && it.label.startsWith("Faint · Gallade") })
            assertTrue(actual.finishingAttributions.count { it.recipientSide == "OPPONENT" &&
                it.recipientSpeciesName == "Gallade" } <= 1)
        }
        assertEquals("Gallade", reviewed.sceneAt(at(NEW_HP)).opponent?.speciesName)
        assertEquals("Jumpluff", reviewed.sceneAt(at(NEW_HP)).opponentArtworkCombatant?.speciesName)
        val soloEntry = reviewed.sceneAt(at(FIRST_JUMPLUFF))
        assertEquals("RECONSTRUCTED_REPLACEMENT_PAUSE", soloEntry.decisionTimer?.basis)
        assertEquals("OPPONENT CHOOSING", soloEntry.decisionTimer?.reason)
        assertNull(soloEntry.visibleDecisionTimer)
        assertEquals(originalPixel, MatchArchiveSerializer.serialize(pixel))
        assertEquals(originalMoon, MatchArchiveSerializer.serialize(moon))
    }

    @Test fun fairyWindLandsOnEachNativeNearSideDropWhileKeepingTheTwoReceiptClocks() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val review = review()
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val pair = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val solo = model(pixel, review)
        val paired = solo.pairedWith(pair)
        val unreviewed = model(pixel, review.copy(fastMoveReceptions = emptyList()))
        val local = review.fastMoveReceptions.single { it.useArticleId == FIRST_FAIRY_WIND_USE }
        val peer = review.fastMoveReceptions.single { it.useArticleId == SECOND_FAIRY_WIND_USE }
        assertNull(local.peerMatchId)
        assertEquals(moon.matchId, peer.peerMatchId)
        assertEquals(FIRST_FAIRY_WIND_BEFORE, local.lastBeforeLossVideoNanos)
        assertEquals(FIRST_FAIRY_WIND_ON, local.firstLossVideoNanos)
        assertEquals(SECOND_FAIRY_WIND_BEFORE, peer.lastBeforeLossVideoNanos)
        assertEquals(SECOND_FAIRY_WIND_ON, peer.firstLossVideoNanos)
        assertEquals(FIRST_FAIRY_WIND_TICK, local.damageArticleId)
        assertEquals(SECOND_FAIRY_WIND_TICK, peer.damageArticleId)

        for ((model, baseline, receptions) in listOf(
            Triple(solo, unreviewed, listOf(local)),
            Triple(paired, unreviewed.pairedWith(pair), listOf(local, peer)),
        )) {
            val sampleTimes = receptions.flatMap { listOf(it.lastBeforeLossVideoNanos, it.firstLossVideoNanos) } +
                listOf(FIRST_FAIRY_WIND_SOURCE, SECOND_PAIRED_RECEIPT, SHADOW_BALL_CUE - 1)
            for (reception in receptions) {
                val isPeer = reception.peerMatchId != null
                val sourcePts = if (isPeer) SECOND_PAIRED_RECEIPT else FIRST_FAIRY_WIND_SOURCE
                val before = model.sceneAt(at(reception.lastBeforeLossVideoNanos))
                val landed = model.sceneAt(at(reception.firstLossVideoNanos))
                assertEquals("Jumpluff", landed.opponent?.speciesName)
                assertEquals("Gourgeist", landed.player?.displayName)
                val action = landed.fastMoveArtworkActions.single { it.side == "OPPONENT" && reception.useArticleId in it.sourceArticleIds }
                assertEquals("Fairy Wind", action.moveName)
                assertEquals(at(reception.firstLossVideoNanos), action.impactAtNanos)
                assertEquals(1f, action.progress, 0f)
                assertTrue("REVIEWED_FAST_MOVE_RECEPTION" in action.evidenceKinds)
                assertTrue(reception.damageArticleId in action.sourceArticleIds)
                assertTrue(at(sourcePts) in action.damageObservationTimesNanos)
                assertNull(action.finishingAssociation)
                assertTrue(before.fastMoveArtworkActions.none { reception.useArticleId in it.sourceArticleIds && it.progress >= 1f })
                val oldHp = requireNotNull((before.reviewedFastMoveHp["PLAYER"] ?: before.playerHp)?.filledFraction)
                val hit = requireNotNull(landed.reviewedFastMoveHp["PLAYER"])
                val live = requireNotNull(hit.filledFraction)
                assertEquals("YELLOW", hit.reviewedFillColor)
                assertTrue(live > 0f && live < oldHp)
                assertTrue(requireNotNull(hit.damageTrailFraction) > live)
                assertTrue(model.sceneAt(at(sourcePts)).fastMoveArtworkActions.none { reception.useArticleId in it.sourceArticleIds })

                val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
                    reception.useArticleId in it.sourceArticleIds }
                assertEquals("OPPONENT", marker.side)
                assertTrue(marker.label.contains("Fairy Wind"))
                assertEquals(at(reception.firstLossVideoNanos), marker.atNanos)
                assertEquals(at(sourcePts), marker.sourceAtNanos)
                val damage = model.eventSources(marker).single { it.id == reception.damageArticleId }
                if (isPeer) {
                    assertEquals(ReplayEventSourceKind.PAIRED_TIMELINE, damage.kind)
                    assertEquals(SECOND_MOON_SOURCE_NANOS, damage.atNanos)
                } else {
                    assertEquals(at(FIRST_FAIRY_WIND_SOURCE), damage.witnessTimeIn(at(FIRST_FAIRY_WIND_BEFORE)..at(sourcePts)))
                }
            }
            val forward = sampleTimes.map { model.sceneAt(at(it)) }
            assertEquals(forward.asReversed(), sampleTimes.asReversed().map { model.sceneAt(at(it)) })
            for ((pts, scene) in sampleTimes.zip(forward)) {
                assertEquals(baseline.sceneAt(at(pts)).playerHp, scene.playerHp)
                assertEquals(baseline.sceneAt(at(pts)).opponentHp, scene.opponentHp)
            }
            assertEquals(baseline.finishingAttributions, model.finishingAttributions)
            assertEquals(baseline.timedArticles, model.timedArticles)
        }
        val aloneAtSecond = solo.sceneAt(at(SECOND_FAIRY_WIND_ON))
        assertTrue(aloneAtSecond.fastMoveArtworkActions.none { SECOND_FAIRY_WIND_USE in it.sourceArticleIds })
        assertNull(aloneAtSecond.reviewedFastMoveHp["PLAYER"])

        fun show(pts: Long) = paired.sceneAt(at(pts))
        val nextWind = show(FIRST_FAIRY_WIND_SOURCE).fastMoveActions.single { SECOND_FAIRY_WIND_USE in it.sourceArticleIds }
        assertEquals(at(FIRST_FAIRY_WIND_ON), nextWind.startedAtNanos)
        assertEquals(at(SECOND_FAIRY_WIND_ON), nextWind.impactAtNanos)
        assertEquals(SECOND_FAIRY_WIND_ON - FIRST_FAIRY_WIND_ON, nextWind.durationNanos)
        assertTrue(nextWind.progress in 0f..1f)
        assertTrue(nextWind.startedAtNanos < at(FIRST_FAIRY_WIND_SOURCE))
        assertEquals(1, show(FIRST_FAIRY_WIND_ON).fastMoveArtworkActions.count { it.side == "OPPONENT" && it.moveName == "Fairy Wind" })

        val inGlare = requireNotNull(show(NEAR_BAR_GLARE).reviewedFastMoveHp["PLAYER"])
        assertEquals(48f / 148f, requireNotNull(inGlare.filledFraction), .00001f)
        assertNull(inGlare.damageTrailFraction)
        val wholeAgain = show(NEAR_BAR_AFTER_GLARE)
        val wholeHp = requireNotNull(wholeAgain.reviewedFastMoveHp["PLAYER"])
        assertEquals("YELLOW", wholeHp.reviewedFillColor)
        assertEquals(48f / 148f, requireNotNull(wholeHp.filledFraction), .00001f)
        assertEquals(49f / 148f, requireNotNull(wholeHp.damageTrailFraction), .00001f)
        assertEquals(.20588235f, requireNotNull(wholeAgain.reviewedPlayerHpPlacement).centerX, .0001f)
        val panning = show(SECOND_HP_CLEAR)
        assertEquals(.65073529f, requireNotNull(panning.reviewedPlayerHpPlacement).centerX, .0001f)
        assertEquals(true, panning.reviewedPlayerHpInFrame)
        assertEquals(true, panning.reviewedOpponentHpInFrame)
        val charge = show(BOTH_HP_OUT_OF_FRAME)
        assertEquals(false, charge.reviewedPlayerHpInFrame)
        assertEquals(false, charge.reviewedOpponentHpInFrame)
        assertNotNull(charge.playerHp)
        assertNotNull(charge.opponentHp)

        assertEquals(false, show(NEAR_BAR_FIRST_RETURN - 1).reviewedPlayerHpInFrame)
        val firstReturnedBar = show(NEAR_BAR_FIRST_RETURN)
        assertTrue(firstReturnedBar.reviewedPlayerHpInFrame != false)
        assertEquals(48f / 148f, requireNotNull(firstReturnedBar.reviewedPlayerChargeHp?.filledFraction), .00001f)
        assertTrue(show(NEAR_BAR_SECOND_ABSENCE - 1).reviewedPlayerHpInFrame != false)
        assertFalse(show(NEAR_BAR_SECOND_ABSENCE - 1).playerBodyInFrame)
        assertEquals(false, show(NEAR_BAR_SECOND_ABSENCE).reviewedPlayerHpInFrame)
        assertEquals(false, show(NEAR_BAR_SECOND_RETURN - 1).reviewedPlayerHpInFrame)
        val returnedBar = show(NEAR_BAR_SECOND_RETURN)
        assertTrue(returnedBar.reviewedPlayerHpInFrame != false)
        assertFalse(returnedBar.playerBodyInFrame)
        assertNotNull(returnedBar.playerHp)
        assertEquals(48f / 148f, requireNotNull(returnedBar.reviewedPlayerChargeHp?.filledFraction), .00001f)
    }

    @Test fun invalidFairyWindRolesOrReceiptCitationsLeaveTheOtherExchangeIntact() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val review = review()
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val pair = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val local = review.fastMoveReceptions.single { it.useArticleId == FIRST_FAIRY_WIND_USE }
        val peer = review.fastMoveReceptions.single { it.useArticleId == SECOND_FAIRY_WIND_USE }
        for ((bad, other) in listOf(
            local.copy(side = "PLAYER") to peer,
            local.copy(damageArticleId = INCINERATE_DAMAGE) to peer,
            local.copy(lastBeforeLossVideoNanos = local.firstLossVideoNanos) to peer,
            peer.copy(recipient = "Jumpluff") to local,
            peer.copy(peerMatchId = pixel.matchId) to local,
            peer.copy(damageArticleId = SECOND_INCINERATE_TICK) to local,
        )) {
            val baseline = model(pixel, review.copy(fastMoveReceptions = listOf(other))).pairedWith(pair)
            val rejected = model(pixel, review.copy(fastMoveReceptions = listOf(other, bad))).pairedWith(pair)
            for (pts in listOf(FIRST_FAIRY_WIND_ON, FIRST_FAIRY_WIND_SOURCE, SECOND_HP_ON,
                SECOND_FAIRY_WIND_ON, SECOND_PAIRED_RECEIPT)) {
                assertEquals(baseline.sceneAt(at(pts)), rejected.sceneAt(at(pts)))
            }
            assertEquals(baseline.eventMarkers, rejected.eventMarkers)
            assertEquals(baseline.finishingAttributions, rejected.finishingAttributions)
        }
    }

    @Test fun pairedFastMoveReceiptsReplaceOnlyTheirOwnInferredBeats() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val originalPixel = MatchArchiveSerializer.serialize(pixel)
        val originalMoon = MatchArchiveSerializer.serialize(moon)
        val review = review()
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val local = model(pixel, review)
        val anchors = PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon)
        val evidence = PairedReplayEvidenceBuilder.build(pixel, moon, anchors)
        val paired = local.pairedWith(evidence)
        val start = requireNotNull(paired.matchStartNanos)
        val projection = PairedReplayProjection(pixel.matchId, start, evidence, model = paired)
        val receipt = at(SECOND_PAIRED_RECEIPT)
        val remoteUseIds = setOf(SECOND_INCINERATE_USE, SECOND_FAIRY_WIND_USE)
        val remoteSourceIds = remoteUseIds + setOf(SECOND_INCINERATE_TICK, SECOND_FAIRY_WIND_TICK)
        val remote = evidence.events.flatMap { it.observations }.filter { it.article.articleId in remoteUseIds }
            .associateBy { it.side }
        assertEquals(setOf("PLAYER", "OPPONENT"), remote.keys)
        for ((side, useId, tickId) in listOf(
            Triple("PLAYER", SECOND_INCINERATE_USE, SECOND_INCINERATE_TICK),
            Triple("OPPONENT", SECOND_FAIRY_WIND_USE, SECOND_FAIRY_WIND_TICK),
        )) {
            val witness = remote.getValue(side)
            val originalUse = moon.articles.single { it.articleId == useId }
            val originalTick = moon.articles.single { it.articleId == tickId }
            assertEquals(moon.matchId, witness.archiveId)
            assertEquals(originalUse, witness.article)
            assertEquals(SECOND_MOON_SOURCE_NANOS, witness.article.monotonicTimeNanos)
            assertEquals(originalUse.monotonicTimeNanos, originalTick.monotonicTimeNanos)
            assertTrue(tickId in witness.article.predecessorIds)
            assertEquals(receipt, start + witness.offsetNanos)
            val marker = paired.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAST_MOVE && useId in it.sourceArticleIds }
            assertEquals(side, marker.side)
            assertEquals(receipt, marker.sourceAtNanos)
            assertEquals(if (side == "PLAYER") at(SECOND_HP_ON) else at(SECOND_FAIRY_WIND_ON), marker.atNanos)
            val markerSources = paired.eventSources(marker).associateBy { it.id }
            for (id in listOf(useId, tickId)) {
                val source = markerSources.getValue(id)
                assertEquals(ReplayEventSourceKind.PAIRED_TIMELINE, source.kind)
                assertEquals(SECOND_MOON_SOURCE_NANOS, source.atNanos)
                assertNull(source.witnessTimeIn((SECOND_MOON_SOURCE_NANOS - 1)..(SECOND_MOON_SOURCE_NANOS + 1)))
            }
        }

        for (project in listOf<(Long) -> ReplayScene>(paired::sceneAt, { projection.apply(paired.sceneAt(it), it) })) {
            val firstReceipt = at(PIXEL_HP_SOURCE)
            val first = project(firstReceipt).fastMoveActions.single {
                it.side == "PLAYER" && it.impactAtNanos == firstReceipt
            }
            assertEquals("Incinerate", first.moveName)
            assertTrue(INCINERATE_USE in first.sourceArticleIds && INCINERATE_DAMAGE in first.sourceArticleIds)
            assertFalse(ReplayFastMoveRhythm.INFERRED in first.evidenceKinds)

            val nativeLanding = at(SECOND_HP_ON)
            val fairyWindLanding = at(SECOND_FAIRY_WIND_ON)
            val atNativeLanding = project(nativeLanding)
            val atPeerReceipt = project(receipt)
            val incinerate = atNativeLanding.fastMoveActions.single { it.side == "PLAYER" }
            val fairyWind = project(fairyWindLanding).fastMoveActions.single { it.side == "OPPONENT" && it.impactAtNanos == fairyWindLanding }
            assertEquals("Incinerate", incinerate.moveName)
            assertEquals("Fairy Wind", fairyWind.moveName)
            assertTrue(incinerate.sourceArticleIds.containsAll(listOf(SECOND_INCINERATE_USE, SECOND_INCINERATE_TICK)))
            assertTrue(fairyWind.sourceArticleIds.containsAll(listOf(SECOND_FAIRY_WIND_USE, SECOND_FAIRY_WIND_TICK)))
            assertFalse(incinerate.sourceArticleIds.any { it == SECOND_FAIRY_WIND_USE || it == SECOND_FAIRY_WIND_TICK })
            assertFalse(fairyWind.sourceArticleIds.any { it == SECOND_INCINERATE_USE || it == SECOND_INCINERATE_TICK })
            assertEquals(nativeLanding, incinerate.impactAtNanos)
            assertEquals(fairyWindLanding, fairyWind.impactAtNanos)
            assertTrue(fairyWind.durationNanos in 500_000_000L..1_000_000_000L)
            assertTrue(atNativeLanding.fastMoveActions.any { it.side == "OPPONENT" && SECOND_FAIRY_WIND_USE in it.sourceArticleIds })
            assertFalse(atPeerReceipt.fastMoveActions.any { it.side == "PLAYER" &&
                it.impactAtNanos == at(DISPLACED_INFERRED_LANDING) })
            for (attack in listOf(incinerate, fairyWind)) {
                assertFalse(ReplayFastMoveRhythm.INFERRED in attack.evidenceKinds)
                assertTrue("PAIRED_DAMAGE_RECEIPT" in attack.evidenceKinds)
                assertTrue(receipt in attack.damageObservationTimesNanos)
                assertEquals(1f, attack.progress, 0f)
                assertNull(attack.finishingAssociation)
            }
            for (pts in listOf(SECOND_INCINERATE_FIRE_CLEAR, SECOND_PAIRED_RECEIPT, SHADOW_BALL_CUE - 1)) {
                val playerArtwork = project(at(pts)).fastMoveArtworkActions.filter { it.side == "PLAYER" }
                assertTrue("Unexpected player attack artwork at video time $pts: $playerArtwork", playerArtwork.isEmpty())
            }
            assertTrue(atPeerReceipt.fastMoveArtworkActions.none { it.side == "OPPONENT" && it.moveName == "Fairy Wind" })
            val phases = listOf(SECOND_INCINERATE_FIRE_ON, SECOND_INCINERATE_CONTACT, SECOND_HP_ON,
                SECOND_FAIRY_WIND_ON, SECOND_INCINERATE_FIRE_CLEAR, SECOND_PAIRED_RECEIPT, DISPLACED_INFERRED_LANDING)
            val forward = phases.map { project(at(it)) }
            assertEquals(forward.asReversed(), phases.asReversed().map { project(at(it)) })
        }

        val lone = local.sceneAt(receipt)
        assertTrue((lone.fastMoveActions + lone.fastMoveArtworkActions).none { action -> action.sourceArticleIds.any { it in remoteSourceIds } })
        assertTrue(local.sceneAt(at(SECOND_INCINERATE_CONTACT)).fastMoveArtworkActions.none { it.side == "PLAYER" && it.effectFade != null })
        assertEquals(originalPixel, MatchArchiveSerializer.serialize(pixel))
        assertEquals(originalMoon, MatchArchiveSerializer.serialize(moon))
    }

    @Test fun pairedSecondIncinerateRendersNativeFireAndHpApartFromThePeerReceipt() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val review = review()
        val secondReview = review.fastMoveEffects.single { it.useArticleId == SECOND_INCINERATE_USE }
        assertEquals(moon.matchId, secondReview.peerMatchId)
        assertNotNull(secondReview.recipientHp)
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val pairedEvidence = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val local = model(pixel, review)
        val paired = local.pairedWith(pairedEvidence)
        val otherEffects = review.fastMoveEffects.filterNot { it.useArticleId == SECOND_INCINERATE_USE }
        fun withSecondEffect(effect: ReplayFastMoveEffectReview?) = model(pixel,
            review.copy(fastMoveEffects = otherEffects + listOfNotNull(effect))).pairedWith(pairedEvidence)
        val ordinary = withSecondEffect(null)
        fun scene(pts: Long) = paired.sceneAt(at(pts))
        fun art(pts: Long) = scene(pts).fastMoveArtworkActions.filter { SECOND_INCINERATE_USE in it.sourceArticleIds }
        fun hp(pts: Long) = requireNotNull(scene(pts).reviewedFastMoveHp["OPPONENT"])
        assertTrue(art(SECOND_INCINERATE_FIRE_ON - 1).isEmpty())
        val launch = art(SECOND_INCINERATE_FIRE_ON).single()
        assertEquals(0f, launch.progress, 0f)
        assertEquals(0f, requireNotNull(launch.effectFade), 0f)
        val contact = art(SECOND_INCINERATE_CONTACT).single()
        assertEquals(1f, contact.progress, 0f)
        assertEquals(0f, requireNotNull(contact.effectFade), 0f)
        assertEquals(at(SECOND_HP_ON), contact.impactAtNanos)
        assertTrue(at(SECOND_PAIRED_RECEIPT) in contact.damageObservationTimesNanos)
        assertTrue(art(SECOND_INCINERATE_FIRE_CLEAR).isEmpty())
        assertNull(hp(SECOND_HP_ON - 1).damageTrailFraction)
        val damaged = hp(SECOND_HP_ON)
        assertEquals("GREEN", damaged.reviewedFillColor)
        assertEquals(108f / 148f, requireNotNull(damaged.filledFraction), .00001f)
        assertEquals(126f / 148f, requireNotNull(damaged.damageTrailFraction), .00001f)
        assertFalse(damaged.borderPulse)
        assertNotNull(hp(SECOND_INCINERATE_FIRE_CLEAR).damageTrailFraction)
        assertNotNull(hp(SECOND_PAIRED_RECEIPT).damageTrailFraction)
        assertNotNull(hp(SECOND_HP_LAST_ORANGE).damageTrailFraction)
        assertEquals(true, scene(SECOND_HP_LAST_WHOLE).reviewedOpponentHpInFrame)
        val settled = hp(SECOND_HP_CLEAR)
        assertTrue(requireNotNull(settled.filledFraction) > 0f)
        assertNull(settled.damageTrailFraction)
        val hiddenByCharge = scene(SECOND_HP_OUT_OF_FRAME)
        assertEquals(false, hiddenByCharge.reviewedOpponentHpInFrame)
        assertEquals("Jumpluff", hiddenByCharge.opponent?.speciesName)
        assertNotNull(hiddenByCharge.opponentHp)
        for (pts in listOf(SECOND_HP_ON, SECOND_INCINERATE_FIRE_CLEAR, SECOND_PAIRED_RECEIPT, SECOND_HP_CLEAR)) {
            assertEquals(ordinary.sceneAt(at(pts)).opponentHp, scene(pts).opponentHp)
            assertNull(local.sceneAt(at(pts)).reviewedFastMoveHp["OPPONENT"])
        }
        assertEquals(ordinary.finishingAttributions, paired.finishingAttributions)
        assertEquals(ordinary.timedArticles, paired.timedArticles)

        val invalidEffects = listOf(
            secondReview.copy(peerMatchId = pixel.matchId),
            secondReview.copy(recipientHp = requireNotNull(secondReview.recipientHp).copy(damageArticleId = SECOND_FAIRY_WIND_TICK)),
        )
        val ordinaryReceipt = ordinary.sceneAt(at(SECOND_PAIRED_RECEIPT))
        assertTrue(ordinaryReceipt.fastMoveActions.any { it.side == "PLAYER" && SECOND_INCINERATE_USE in it.sourceArticleIds })
        assertTrue(ordinary.sceneAt(at(SECOND_FAIRY_WIND_ON)).fastMoveActions.any { it.side == "OPPONENT" && SECOND_FAIRY_WIND_USE in it.sourceArticleIds })
        for (invalid in invalidEffects) {
            val rejected = withSecondEffect(invalid)
            for (pts in listOf(SECOND_INCINERATE_CONTACT, SECOND_HP_ON, SECOND_PAIRED_RECEIPT, SECOND_HP_CLEAR)) {
                assertEquals(ordinary.sceneAt(at(pts)), rejected.sceneAt(at(pts)))
            }
            assertEquals(ordinary.eventMarkers, rejected.eventMarkers)
            assertEquals(ordinary.finishingAttributions, rejected.finishingAttributions)
        }
    }

    @Test fun invalidFastMoveHpReviewLeavesFireAndOrdinaryDamageIntact() {
        val pixel = archive("d2895133")
        val review = review()
        val fire = review.fastMoveEffects.single { it.useArticleId == INCINERATE_USE }
        val hp = requireNotNull(fire.recipientHp)
        val first = hp.samples.first()
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun reviewWith(change: ReplayFastMoveEffectReview) = review.copy(fastMoveEffects = review.fastMoveEffects.map {
            if (it.useArticleId == fire.useArticleId) change else it
        })
        val noHpReview = model(pixel, reviewWith(fire.copy(recipientHp = null)))
        val invalid = listOf(
            hp.copy(completeBarArticleId = CO_TIMED_PLAYER_COMPLETE_BAR),
            hp.copy(completeBarArticleId = LATER_OPPONENT_COMPLETE_BAR),
            hp.copy(samples = listOf(first.copy(placement = first.placement.copy(centerX = .02f))) + hp.samples.drop(1)),
            hp.copy(samples = listOf(first.copy(interiorColumns = first.liveColumns + first.orangeColumns - 1)) + hp.samples.drop(1)),
            hp.copy(samples = listOf(first, first.copy(liveColumns = first.liveColumns - 1)) + hp.samples.drop(1)),
        )
        val samples = listOf(FIRST_INCINERATE, INCINERATE_HP_ON, PIXEL_HP_FRAME, INCINERATE_HP_CLEAR, NEXT_SETTLED_HP)
            .map { requireNotNull(clock.nativeVideoToArchiveNanos(it)) }
        assertTrue(noHpReview.sceneAt(samples.first()).fastMoveArtworkActions.any { INCINERATE_USE in it.sourceArticleIds })
        for (candidate in invalid) {
            val rejected = model(pixel, reviewWith(fire.copy(recipientHp = candidate)))
            for (at in samples) assertEquals(noHpReview.sceneAt(at), rejected.sceneAt(at))
            assertEquals(noHpReview.eventMarkers, rejected.eventMarkers)
            assertEquals(noHpReview.finishingAttributions, rejected.finishingAttributions)
        }
        for (species in listOf("Gallade", fire.attacker)) {
            val wrongRecipient = model(pixel, reviewWith(fire.copy(recipient = species)))
            assertTrue(wrongRecipient.sceneAt(samples[1]).reviewedFastMoveHp.isEmpty())
            assertEquals(noHpReview.sceneAt(samples[2]).opponentHp, wrongRecipient.sceneAt(samples[2]).opponentHp)
            assertEquals(noHpReview.eventMarkers, wrongRecipient.eventMarkers)
            assertEquals(noHpReview.finishingAttributions, wrongRecipient.finishingAttributions)
        }
    }

    @Test fun reviewedSendInPreservesARealDecisionDial() {
        val pixel = archive("d2895133")
        val review = review()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val at = requireNotNull(clock.nativeVideoToArchiveNanos(FULL_GROWTH))
        val source = pixel.articles.last { (it.monotonicTimeNanos ?: Long.MAX_VALUE) <= at }
        val elapsedMillis = (at - requireNotNull(source.monotonicTimeNanos)) / 1_000_000L
        val timerRead = source.copy(
            articleId = "test-witnessed-decision-dial",
            perceivedAt = source.perceivedAt + elapsedMillis,
            recordedAt = source.recordedAt + elapsedMillis,
            sourceId = "DECISION_TIMER_WITNESS",
            payload = ArchivedBattleDecisionTimerObserved(6, "6", "NUMERIC_OCR_WITH_TIMER_DIAL"),
            predecessorIds = emptyList(),
            evidenceReferences = null,
            monotonicTimeNanos = at,
        )
        val scene = model(pixel.copy(articles = pixel.articles + timerRead), review).sceneAt(at)
        assertNotNull(scene.reviewedOpponentReplacement?.arrivalPose)
        assertEquals("WITNESSED_TIMER", scene.decisionTimer?.basis)
        assertEquals(6, scene.decisionTimer?.secondsRemaining)
        assertEquals(listOf(timerRead.articleId), scene.decisionTimer?.sourceArticleIds)
        assertEquals(scene.decisionTimer, scene.visibleDecisionTimer)
    }

    @Test fun missingOrMalformedFaintProofCannotCreateReplacementArtwork() {
        val pixel = archive("d2895133")
        val review = review()
        val exchange = review.opponentFaintReplacements.single()
        val clock = requireNotNull(review.calibratedClock(pixel))
        val ballAt = requireNotNull(clock.nativeVideoToArchiveNanos(BALL_IN_FLIGHT))
        val wrongFaint = review.copy(opponentFaintReplacements = listOf(exchange.copy(faintArticleId = exchange.beforeBallCountArticleId)))
        val wrongBanner = review.copy(opponentFaintReplacements = listOf(exchange.copy(
            incomingAnnouncementCropArticleId = exchange.outgoingBadgeCropArticleId,
        )))
        val missingFaint = pixel.copy(articles = pixel.articles.filterNot { it.articleId == exchange.faintArticleId })
        val withLivingCount = pixel.copy(articles = pixel.articles.map { row ->
            if (row.articleId != exchange.afterBallCountArticleId) row else {
                val count = row.payload as ArchivedOpponentBattleResourceCountMeasured
                row.copy(payload = count.copy(visibleCount = 2))
            }
        })
        val noVisualReview = review.copy(opponentFaintReplacements = emptyList())
        for ((archive, invalid) in listOf(pixel to wrongFaint, pixel to wrongBanner, missingFaint to review, withLivingCount to review)) {
            val display = model(archive, invalid)
            val baseline = model(archive, noVisualReview)
            assertNull(display.sceneAt(ballAt).reviewedOpponentReplacement)
            assertNull(display.sceneAt(ballAt).opponentSendInMaterialization)
            assertEquals(baseline.sceneAt(ballAt).opponentArtworkCombatant, display.sceneAt(ballAt).opponentArtworkCombatant)
            assertEquals(baseline.eventMarkers, display.eventMarkers)
            assertEquals(baseline.finishingAttributions, display.finishingAttributions)
        }
    }

    private fun model(archive: MatchArchive, review: ReplayVideoReview): MatchReplayModel {
        val cries = Json.decodeFromString<ReplayAudioRecovery>(resource("pixel-aerial-ace-cries.json"))
        val entrance = Json.decodeFromString<ReplayAudioRecovery>(resource("nov22-pixel-shadow-ball-entrance.json"))
        return MatchReplayModel(archive, videoReview = review,
            speciesIdsByName = mapOf("Jumpluff" to 189, "Gallade" to 475, "Golbat" to 42, "Gourgeist" to 711),
            audioRecovery = cries.copy(entranceSounds = entrance.entranceSounds),
            fastMovesBySpeciesName = mapOf("Jumpluff" to listOf(Move("Fairy Wind", PokemonType.FAIRY, 3, 9, true, 2))))
    }

    private fun review() = Json.decodeFromString<ReplayVideoReview>(resource("nov22-pixel-gallade-jumpluff-review.json"))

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
        const val COUNT_DROPS = 92_967_888_888L
        const val LAST_GALLADE = 93_337_900_000L
        const val GALLADE_BLOOM = 93_361_466_666L
        const val OLD_EMPTY_HP = 93_529_622_222L
        const val EMPTY_FIELD = 93_569_622_222L
        const val NEW_BADGE = 93_897_411_111L
        const val OLD_HP_CLEARS = 94_401_355_555L
        const val BALL_THROWN = 94_723_544_444L
        const val PLAYER_OUT_OF_FRAME = 94_746_377_777L
        const val BALL_IN_FLIGHT = 95_003_266_666L
        const val BALL_CLEARS = 95_078_800_000L
        const val FIRST_JUMPLUFF = 95_377_677_777L
        const val NEW_HP = 95_505_088_888L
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
        const val PAIRED_HP_SOURCE = 97_977_336_897L
        const val PIXEL_HP_SOURCE = 98_086_754_468L
        const val PIXEL_HP_FRAME = 98_087_300_000L
        const val INCINERATE_HP_LAST_ORANGE = 98_462_088_888L
        const val INCINERATE_HP_CLEAR = 98_496_000_000L
        const val FIRST_FAIRY_WIND_BEFORE = 99_012_144_444L
        const val FIRST_FAIRY_WIND_ON = 99_035_177_777L
        const val FIRST_FAIRY_WIND_SOURCE = 99_171_901_607L
        const val SECOND_INCINERATE_FIRE_ON = 98_496_000_000L
        const val SECOND_INCINERATE_CONTACT = 98_696_755_555L
        const val SECOND_FAIRY_WIND_BEFORE = 99_937_488_888L
        const val SECOND_HP_ON = 99_966_133_333L
        const val SECOND_FAIRY_WIND_ON = 99_987_866_666L
        const val SECOND_INCINERATE_FIRE_CLEAR = 100_011_377_777L
        const val NEXT_DAMAGE_PROFILE = 100_023_195_650L
        const val SECOND_PAIRED_RECEIPT = 100_516_824_821L
        const val SHADOW_BALL_CUE = 100_552_144_444L
        const val DISPLACED_INFERRED_LANDING = 100_586_754_468L
        const val NEXT_SETTLED_HP = 100_831_290_262L
        const val NEAR_BAR_GLARE = 101_030_988_888L
        const val NEAR_BAR_AFTER_GLARE = 101_096_733_333L
        const val SECOND_HP_LAST_WHOLE = 101_206_766_666L
        const val SECOND_HP_LAST_ORANGE = 101_262_655_554L
        const val SECOND_HP_CLEAR = 101_262_655_555L
        const val BOTH_HP_OUT_OF_FRAME = 101_289_700_000L
        const val SECOND_HP_OUT_OF_FRAME = 101_321_177_777L
        const val NEAR_BAR_FIRST_RETURN = 109_252_322_222L
        const val NEAR_BAR_SECOND_ABSENCE = 110_072_344_444L
        const val NEAR_BAR_SECOND_RETURN = 112_360_111_111L
        const val INCINERATE_USE = "a5f5d836-ae3c-44d0-9194-e0a6f43d0c39"
        const val INCINERATE_DAMAGE = "a87bc322-2e40-46e1-a6f1-832153c4bb05"
        const val INCINERATE_COMPLETE_BAR = "52b53f26-0455-4b40-a032-4d26acb3cfb1"
        const val FIRST_FAIRY_WIND_USE = "9ae0d0cc-6633-4538-90a0-1742f45483fb"
        const val FIRST_FAIRY_WIND_TICK = "a1254601-cb69-478e-9770-37315e8cd78e"
        const val SECOND_INCINERATE_USE = "38260c47-a10d-41a7-8d80-43c01b2f46cc"
        const val SECOND_INCINERATE_TICK = "fdd67a15-4b2f-497e-b6c8-f98e2dddeffc"
        const val SECOND_FAIRY_WIND_USE = "3c2f0b56-0918-4577-bf16-8627a6c54add"
        const val SECOND_FAIRY_WIND_TICK = "781e2b4c-809d-4863-bcce-7416fb70e403"
        const val SECOND_MOON_SOURCE_NANOS = 36_700_104_821_033L
        const val CO_TIMED_PLAYER_COMPLETE_BAR = "620bf970-8cef-4fc5-be34-687616c34b28"
        const val LATER_OPPONENT_COMPLETE_BAR = "994aacd9-2aa1-4b40-ac55-937a21321061"
    }
}
