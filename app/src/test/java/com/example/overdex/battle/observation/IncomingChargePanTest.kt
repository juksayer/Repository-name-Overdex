package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import org.junit.Assert.*
import org.junit.Test

class IncomingChargePanTest {
    private val player = ActivePokemonSide.PLAYER
    private val opponent = ActivePokemonSide.OPPONENT
    private val left = ActiveHpBarMeasurement(51, 1140, 307, 1163, .845f, .95f)
    private val right = ActiveHpBarMeasurement(460, 714, 716, 737, .10f, .91f)
    private val upper = ActiveHpBarMeasurement(320, 1050, 576, 1073, .10f, .99f)
    private val lower = ActiveHpBarMeasurement(321, 1219, 575, 1242, .843f, .99f)
    private val base = 15_000_000_000L
    private val pan = base + 6_500_000_000L
    private val before = pan - 600_000_000L

    private fun prepared(side: ActivePokemonSide = player) = ChargedImpactHpWatchPolicy().apply {
        request(896, 1892, base - 2)
        seed(player, left, base - 1)
        seed(opponent, right, base - 1)
        prepare(side, base, "cue")
        seed(player, left, before)
        seed(opponent, right, before)
        impact(pan - 50_000_000L, "announcement")
    }

    @Test fun incomingAttackerCannotAcquireTheWatchOrDisplaceABufferedRecipient() {
        val watch = prepared()
        val first = requireNotNull(watch.request(896, 1892, pan))
        val orange = CompleteHpBarSample(BattleCropBounds(320, 1050, 576, 1073), .99f,
            250, 24, 17, false, 240f, 180f)
        // With no verified numeric sample the geometry anchor has a synthetic zero.
        assertEquals(0f, orange.anchor().filledFraction)
        assertNotNull(watch.disputedPlayerBar(player, orange.anchor(), pan, orange))
        val later = pan + 600_000_000L
        val fresh = requireNotNull(watch.request(896, 1892, later))
        assertNull(fresh.anchor)
        assertEquals(first.token, fresh.token)
        assertNull(watch.disputedPlayerBar(player, lower, later))
        assertTrue(watch.acceptGeometry(fresh, lower, later))
        watch.seed(player, left.copy(filledFraction = .10f), later)
        watch.seed(opponent, right, later)
        assertTrue(watch.canReviewBuffered(first, pan))
        assertEquals(before, watch.disputedPlayerBar(player, upper, pan)?.at)
        assertEquals(lower, watch.request(896, 1892, later + 1)?.anchor)
    }

    @Test fun onlyFreshSameFrameReferencesForBothCurrentAppearancesCanDisputeTheBar() {
        for (side in listOf(player, opponent)) {
            val watch = prepared()
            assertNotNull(watch.disputedPlayerBar(player, upper, pan))
            watch.appearanceBoundary(side, before)
            assertNull(watch.disputedPlayerBar(player, upper, pan))
        }
        val watch = prepared()
        watch.seed(player, left, pan - 100L)
        assertEquals(before, watch.disputedPlayerBar(player, upper, pan)?.at)
        assertNull(watch.disputedPlayerBar(player, upper, before + IncomingChargePan.MAX_AGE_NANOS + 1))
        watch.request(720, 1520, pan)
        assertNull(watch.disputedPlayerBar(player, upper, pan))
        assertNull(prepared(opponent).disputedPlayerBar(opponent, upper, pan))
    }

    @Test fun pendingLossToSamePercentageEqualBarsAndTerminalSliversRemainEligible() {
        val pair = IncomingChargePan(before, left, right)
        assertTrue(pair.disputesPlayer(896, pan, upper, 250, 24, 17))
        assertFalse(pair.disputesPlayer(896, pan, upper, 250, 25, 186))
        assertFalse(pair.copy(player = left.copy(filledFraction = .105f)).disputesPlayer(896, pan, upper))
        assertFalse(pair.disputesPlayer(896, pan, right))
        assertFalse(pair.disputesPlayer(896, pan, upper.copy(right = 400)))
        val sliver = pair.copy(opponent = right.copy(filledFraction = .004f))
        assertFalse(sliver.disputesPlayer(896, pan, upper.copy(filledFraction = .004f), 250, 1))
        assertFalse(sliver.disputesPlayer(896, pan, upper.copy(filledFraction = 0f), 250, 0))
        assertTrue(pair.copy(player = left.copy(filledFraction = .3735f),
            opponent = right.copy(filledFraction = .32f)).disputesPlayer(896, pan, upper.copy(filledFraction = .3145f)))
    }

    @Test fun centeredBarMatchingTheOpponentsHigherHpIsWithheldDuringTheChargePan() {
        val lowPlayer = left.copy(filledFraction = 10f / 251f)
        val highOpponent = right.copy(filledFraction = 151f / 251f)
        val centeredAttacker = upper.copy(filledFraction = 151f / 252f)
        val pair = IncomingChargePan(before, lowPlayer, highOpponent)

        assertTrue(pair.disputesPlayer(896, pan, centeredAttacker, interior = 252, live = 151, pending = 0))
    }

    @Test fun aConfirmedDefenderRemainsEligibleWhenOrangeClearsToTheAttackersPercentage() {
        val watch = prepared()
        val request = requireNotNull(watch.request(896, 1892, pan))
        val impact = CompleteHpBarSample(BattleCropBounds(321, 1219, 575, 1242), .99f,
            248, 25, 185, false, 235f, 165f)
        val settled = lower.copy(filledFraction = .10f)
        assertNull(watch.disputedPlayerBar(player, impact.anchor(), pan, impact))
        assertTrue(watch.acceptGeometry(request, impact.anchor(), pan, impact))
        assertNull(watch.disputedPlayerBar(player, settled, pan + 210_000_000L))
        assertNotNull(watch.disputedPlayerBar(player, upper, pan + 210_000_000L))
        assertNotNull(watch.disputedPlayerBar(player, settled, pan - 1))
        assertNotNull(watch.disputedPlayerBar(player, settled, pan + 510_000_000L))
    }

    @Test fun cameraTaggedOrdinaryFramesBeforeAcquisitionAlsoRequireAnOwner() {
        val watch = ChargedImpactHpWatchPolicy().apply {
            request(896, 1892, base - 2)
            seed(player, left, base - 1)
            prepare(player, base, "cue")
            seed(player, left, base + 1)
            seed(opponent, right, base + 1)
        }
        assertNotNull(watch.cameraCueIds(player, upper, base + 2))
        assertNotNull(watch.disputedPlayerBar(player, upper, base + 2))
    }
}
