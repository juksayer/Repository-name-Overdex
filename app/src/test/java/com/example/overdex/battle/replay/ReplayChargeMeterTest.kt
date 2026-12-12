package com.example.overdex.battle.replay

import org.junit.Assert.*
import org.junit.Test

class ReplayChargeMeterTest {
    private fun at(cost: Int, balance: Int, max: Int = balance) =
        requireNotNull(ReplayChargeMeter.from(cost, ReplayEnergyState(balance, 0, 0, max)))

    @Test fun eachCompleteLayerBuysOneUseFromTheSameCappedBalance() {
        assertEquals(listOf(34f / 35, 0f), at(35, 34).fillLayers)
        assertEquals("1 ready", at(35, 35).readyLabel)
        assertEquals(listOf(1f, 25f / 35), at(35, 60).fillLayers)
        assertEquals("2 ready", at(35, 70).readyLabel)
        assertEquals(listOf(1f, 1f), at(35, 100).fillLayers)
        assertEquals("2 ready", at(50, 100).readyLabel)
        assertEquals("1 ready", at(80, 100).readyLabel)
        assertEquals(listOf(1f), at(80, 100).fillLayers)
        assertEquals("0 ready", at(100, 99).readyLabel)
        assertEquals("1 ready", at(100, 100).readyLabel)
        assertEquals("0 ready", at(120, 120).readyLabel)
        assertEquals("4 ready", at(25, 100).readyLabel)
    }

    @Test fun uncertainBalanceShowsARangeButOnlyFillsTheSupportedMinimum() {
        val charge = at(35, 38, 100)
        assertEquals("1–2 ready", charge.readyLabel)
        assertEquals(listOf(1f, 3f / 35), charge.fillLayers)
        assertNull(ReplayChargeMeter.from(0, ReplayEnergyState(100, 0, 0)))
        assertNull(ReplayChargeMeter.from(null, ReplayEnergyState(100, 0, 0)))
        assertNull(ReplayChargeMeter.from(35, null))
    }
}
