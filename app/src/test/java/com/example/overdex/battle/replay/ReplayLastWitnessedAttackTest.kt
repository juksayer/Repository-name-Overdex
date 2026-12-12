package com.example.overdex.battle.replay

import org.junit.Assert.*
import org.junit.Test

class ReplayLastWitnessedAttackTest {
    @Test fun `last source time wins regardless of delivery order`() {
        val charge = ReplayLastWitnessedAttack(10, "Golbat", "Shadow Ball", true, listOf("charge"))
        val wing = ReplayLastWitnessedAttack(12, "Golbat", "Wing Attack", false, listOf("wing"))
        assertEquals(wing, ReplayLastWitnessedAttack.latest(listOf(wing, charge)))
        assertEquals(wing, ReplayLastWitnessedAttack.latest(listOf(charge, wing)))
        assertNull(ReplayLastWitnessedAttack.latest(emptyList()))
    }

    @Test fun `conflicting attacks at latest time do not get arbitrary credit`() {
        val wing = ReplayLastWitnessedAttack(12, "Golbat", "Wing Attack", false, listOf("wing"))
        assertNull(ReplayLastWitnessedAttack.latest(listOf(wing, wing.copy(charged = true, moveName = "Shadow Ball"))))
        assertEquals(listOf("second", "wing"), ReplayLastWitnessedAttack.latest(listOf(
            wing, wing.copy(sourceArticleIds = listOf("second"))))?.sourceArticleIds)
    }
}
