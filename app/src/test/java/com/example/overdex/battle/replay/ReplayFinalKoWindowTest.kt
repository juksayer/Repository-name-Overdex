package com.example.overdex.battle.replay

import org.junit.Assert.*
import org.junit.Test

class ReplayFinalKoWindowTest {
    private val end = 12_000_000_000L
    private fun hit(charged: Boolean, beforeMs: Long, id: String = if (charged) "charge" else "fast") =
        ReplayFinalKoWindow.Hit(charged, end - beforeMs * 1_000_000L, setOf(id), "PLAYER", 1, 2)

    @Test fun `an independent late fast hit contests an earlier charge and vice versa`() {
        assertTrue(ReplayFinalKoWindow.interrupted(hit(true, 900), end, listOf(hit(false, 200))))
        assertTrue(ReplayFinalKoWindow.interrupted(hit(false, 900), end, listOf(hit(true, 200))))
        assertFalse(ReplayFinalKoWindow.interrupted(hit(true, 900), end, listOf(hit(false, 1100))))
        assertFalse(ReplayFinalKoWindow.interrupted(hit(false, 3500), end, listOf(hit(true, 3100))))
        assertFalse(ReplayFinalKoWindow.interrupted(hit(false, 400), end, listOf(hit(true, -20))))
    }

    @Test fun `another recipient side same occurrence or changed appearance is not the intervening hit`() {
        val charged = hit(true, 900)
        val fast = hit(false, 200)
        for (other in listOf(fast.copy(ids = charged.ids), fast.copy(attackerSide = "OPPONENT"),
            fast.copy(attackerAppearance = 4), fast.copy(recipientAppearance = 7))) {
            assertFalse(ReplayFinalKoWindow.interrupted(charged, end, listOf(other)))
        }
    }
}
