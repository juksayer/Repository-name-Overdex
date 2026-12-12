package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordedJumpluffEnergyBallTest {
    @Test fun allEightAnnouncementsNameOneCompletedAttackEach() {
        // Original announcement, identity, phase and spend articles in custody order.
        val archive = javaClass.getResourceAsStream("/replay/nov23-1047-timeline.json.gz")!!
            .let(::GZIPInputStream).bufferedReader().use { MatchArchiveSerializer.deserialize(it.readText()) }
        val raw = archive.articles.single { it.sourceId == "ANNOUNCEMENT_WITNESS" &&
            (it.payload as? ArchivedRawText)?.value == "Jumpluff used Energy Ball!D" }
        val model = MatchReplayModel(archive, chargedMovesBySpeciesName = mapOf(
            "Jumpluff" to listOf(Move("Energy Ball", PokemonType.GRASS, 90, 45, false),
                Move("Aerial Ace", PokemonType.FLYING, 55, 40, false)),
        ))
        val attacks = model.attackSoundEvents.filter { it.charged }
        assertEquals(listOf("Poison Fang", "Poison Fang", "Mud Bomb", "Close Combat",
            "Energy Ball", "Mud Bomb", "Mud Bomb", "Energy Ball"), attacks.map { it.moveName })
        assertEquals(raw.monotonicTimeNanos, attacks.last().atNanos)
        val strike = model.sceneAt(raw.monotonicTimeNanos!!).chargedMoveActions.single()
        assertEquals("PLAYER", strike.side)
        assertEquals("Energy Ball", strike.moveName)
    }
}
