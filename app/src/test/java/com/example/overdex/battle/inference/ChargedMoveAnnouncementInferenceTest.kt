package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.model.Move
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargedMoveAnnouncementInferenceTest {
    @Test fun `bare announcement spends the active regional forms legal charge`() = runBlocking {
        val alolan = Pokemon(26, "Raichu (Alolan)", listOf(PokemonType.ELECTRIC, PokemonType.PSYCHIC), "Alola",
            fastMoves = emptyList(), chargedMoves = listOf(Move("Trailblaze", PokemonType.GRASS, 65, 50, false)))
        val ordinary = alolan.copy(name = "Raichu", types = listOf(PokemonType.ELECTRIC),
            chargedMoves = listOf(Move("Thunder", PokemonType.ELECTRIC, 100, 60, false)))
        val knowledge = object : PokemonKnowledge {
            override suspend fun getPokemonByName(name: String) = listOf(alolan, ordinary).find { it.name == name }
            override suspend fun getPokemonById(id: Int) = ordinary.takeIf { id == 26 }
            override suspend fun getAllSpeciesNames() = setOf(alolan.name, ordinary.name)
        }
        val engine = ChargedMoveAnnouncementInference(knowledge)
        engine.accept(article("resolved", SourceId("PLAYER_ACTIVE_IDENTITY_INFERENCE"),
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, alolan.name, 26, playerTeamSlot = 1)), ::noRosterSide)
        val result = engine.accept(announcement("charge", "Raichu used Trailblaze!"), ::noRosterSide)
        assertEquals("Raichu (Alolan)", result?.payload?.speciesName)
        assertEquals("Trailblaze", result?.payload?.moveName)
        assertEquals(50, result?.payload?.energyCost)
        assertNull(engine.accept(announcement("impossible", "Raichu used Thunder!"), ::noRosterSide))
    }
    private val pokemon = Pokemon(
        id = 776,
        name = "Turtonator",
        types = listOf(PokemonType.FIRE),
        region = "Alola",
        fastMoves = emptyList(),
        chargedMoves = listOf(
            Move("Dragon Pulse", PokemonType.DRAGON, 90, 60, isFast = false)
        )
    )
    private val inference = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(pokemon))

    private val ninetales = pokemon.copy(
        id = 38, name = "Ninetales", types = listOf(PokemonType.FIRE),
        chargedMoves = listOf(Move("Overheat", PokemonType.FIRE, 130, 55, false)),
    )
    private val chillingWater = Move("Chilling Water", PokemonType.WATER, 60, 45, false)
    private val foxBadge = article("fox", SourceId("OPPONENT_SPECIES_OVERLAY_PIPELINE"),
        ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Ninetales", 38))
        .copy(monotonicTimeNanos = 87_456_731_369L)
    private val iceFairy = article("icons", SourceId("OPPONENT_ACTIVE_TYPE_ICONS_WITNESS"),
        ActivePokemonTypesWitnessed(ActivePokemonSide.OPPONENT, listOf(PokemonType.ICE, PokemonType.FAIRY), .7258652f))
        .copy(monotonicTimeNanos = 88_820_807_494L)
    private val waterBanner = announcement("water", "Ninetales used Chilling Water!")
        .copy(monotonicTimeNanos = 115_423_742_801L)

    @Test fun `Pixel opponent form scopes both out-of-order banners to one Chilling Water spend`() = runBlocking {
        val lookups = mutableListOf<Long>()
        val resolver = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(ninetales),
            opponentReferenceAt = { name, at ->
                assertEquals("Ninetales", name)
                lookups += at
                if (at < 120_000_000_000L) listOf(chillingWater) to listOf(iceFairy.id) else null
            })
        resolver.accept(foxBadge, ::noRosterSide)
        resolver.accept(iceFairy, ::noRosterSide)
        val spend = requireNotNull(resolver.accept(waterBanner, ::noRosterSide))
        assertEquals(waterBanner, spend.observedArticle)
        assertEquals(ActivePokemonSide.OPPONENT, spend.payload.side)
        assertEquals("Ninetales", spend.payload.speciesName)
        assertEquals("Chilling Water", spend.payload.moveName)
        assertEquals(45, spend.payload.energyCost)
        assertEquals(listOf(waterBanner.id, foxBadge.id, iceFairy.id), spend.predecessorIds)
        resolver.accept(foxBadge.copy(id = ArticleId("repeat-badge"), monotonicTimeNanos = 115_073_758_287L), ::noRosterSide)
        assertNull(resolver.accept(waterBanner.copy(id = ArticleId("earlier"), monotonicTimeNanos = 115_073_758_287L), ::noRosterSide))
        assertNull(resolver.accept(iceFairy.copy(id = ArticleId("repeat-icons")), ::noRosterSide))
        assertEquals(listOf(115_423_742_801L, 115_073_758_287L), lookups)
        val fire = announcement("fire", "Ninetales used Overheat!")
        assertNull(resolver.accept(fire.copy(monotonicTimeNanos = 118_000_000_000L), ::noRosterSide))
        // A new appearance may have the same bare label but a different pool.
        resolver.accept(species("switch", ActivePokemonSide.OPPONENT).copy(monotonicTimeNanos = 120_000_000_000L), ::noRosterSide)
        resolver.accept(foxBadge.copy(id = ArticleId("return"), monotonicTimeNanos = 130_000_000_000L), ::noRosterSide)
        assertNull(resolver.accept(waterBanner.copy(id = ArticleId("later-water"), monotonicTimeNanos = 135_000_000_000L), ::noRosterSide))
        assertEquals("Overheat", resolver.accept(fire.copy(id = ArticleId("later-fire"), monotonicTimeNanos = 136_000_000_000L), ::noRosterSide)?.payload?.moveName)
    }

    @Test fun `late opponent form evidence resolves the original banner even after a switch`() = runBlocking {
        var confirmed = false
        val resolver = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(ninetales),
            opponentReferenceAt = { _, at ->
                assertEquals(waterBanner.monotonicTimeNanos, at)
                if (confirmed) listOf(chillingWater) to listOf(iceFairy.id) else emptyList<Move>() to emptyList<ArticleId>()
            })
        resolver.accept(foxBadge, ::noRosterSide)
        assertNull(resolver.accept(waterBanner, ::noRosterSide))
        resolver.accept(species("switch", ActivePokemonSide.OPPONENT).copy(monotonicTimeNanos = 120_000_000_000L), ::noRosterSide)
        confirmed = true
        val spend = requireNotNull(resolver.accept(iceFairy, ::noRosterSide))
        assertEquals(waterBanner, spend.observedArticle)
        assertEquals("Ninetales", spend.payload.speciesName)
        assertEquals("Chilling Water", spend.payload.moveName)
        assertEquals(listOf(waterBanner.id, foxBadge.id, iceFairy.id), spend.predecessorIds)
        assertNull(resolver.accept(iceFairy, ::noRosterSide))
    }

    @Test fun `scoped pool cannot select a conflicting cost or select an opponent in a mirror`() = runBlocking {
        val resolver = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(ninetales),
            opponentReferenceAt = { _, _ ->
                listOf(chillingWater, chillingWater.copy(energy = 55)) to listOf(iceFairy.id)
            })
        resolver.accept(foxBadge, ::noRosterSide)
        assertNull(resolver.accept(waterBanner, ::noRosterSide))
        val mirror = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(ninetales),
            opponentReferenceAt = { _, _ -> listOf(chillingWater) to listOf(iceFairy.id) })
        mirror.accept(foxBadge, ::noRosterSide)
        mirror.accept(article("player", SourceId("SPECIES"),
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Ninetales", 38)), ::noRosterSide)
        assertNull(mirror.accept(waterBanner, ::noRosterSide))
    }

    @Test fun `an unresolved opponent pool cannot eliminate a possible user or borrow another species banner`() = runBlocking {
        val knowledge = object : PokemonKnowledge {
            override suspend fun getPokemonByName(name: String) = listOf(ninetales, pokemon).find { it.name == name }
            override suspend fun getPokemonById(id: Int) = listOf(ninetales, pokemon).find { it.id == id }
            override suspend fun getAllSpeciesNames() = setOf(ninetales.name, pokemon.name)
        }
        val resolver = ChargedMoveAnnouncementInference(knowledge,
            opponentReferenceAt = { _, _ -> emptyList<Move>() to emptyList<ArticleId>() })
        resolver.accept(foxBadge, ::noRosterSide)
        val other = announcement("other", "Turtonator used Overheat!").copy(monotonicTimeNanos = 110_000_000_000L)
        assertNull(resolver.accept(other) { ActivePokemonSide.OPPONENT })
        resolver.accept(species("player", ActivePokemonSide.PLAYER), ::noRosterSide)
        val nickname = announcement("nickname", "used Dragon Pulse!").copy(monotonicTimeNanos = 115_000_000_000L)
        assertNull(resolver.accept(nickname, ::noRosterSide))
        val player = nickname.copy(id = ArticleId("named-player"), payload = RawTestimony("Turtonator used Dragon Pulse!"))
        assertEquals(ActivePokemonSide.PLAYER, resolver.accept(player, ::noRosterSide)?.payload?.side)
    }

    @Test fun `late publication of an earlier badge resolves a pending move with original time and both links`() = runBlocking {
        val raw = announcement("pending", "Turtonator used Dragon Pulse!").copy(monotonicTimeNanos = 20L)
        assertNull(inference.accept(raw, ::noRosterSide))
        val result = inference.accept(species("delayed-badge", ActivePokemonSide.PLAYER)
            .copy(monotonicTimeNanos = 10L), ::noRosterSide)
        assertEquals(ActivePokemonSide.PLAYER, result?.payload?.side)
        assertEquals(20L, result?.observedArticle?.monotonicTimeNanos)
        assertEquals(listOf(ArticleId("pending"), ArticleId("delayed-badge")), result?.predecessorIds)
    }

    @Test fun `a trailing HUD glyph can follow an exact complete announcement`() = runBlocking {
        val jumpluff = pokemon.copy(name = "Jumpluff", id = 189,
            chargedMoves = listOf(Move("Energy Ball", PokemonType.GRASS, 90, 45, false)))
        val reader = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(jumpluff))
        reader.accept(article("badge", SourceId("SPECIES"), ActivePokemonSpeciesWitnessed(
            ActivePokemonSide.PLAYER, jumpluff.name, jumpluff.id)), ::noRosterSide)
        assertNull(reader.accept(announcement("incomplete", "Jumpluff used Energy Bal!D"), ::noRosterSide))
        val raw = announcement("original", "Jumpluff used Energy Ball!D used Rock Tomb!")
        val result = reader.accept(raw, ::noRosterSide)
        assertEquals("Energy Ball", result?.payload?.moveName)
        assertEquals(raw, result?.observedArticle)
        assertEquals(listOf(raw.id, ArticleId("badge")), result?.predecessorIds)
    }

    @Test fun `named announced charged move cites its Pokedex energy cost`() = runBlocking {
        inference.accept(species("active", ActivePokemonSide.PLAYER), ::noRosterSide)

        val result = inference.accept(announcement("move", "Turtonator used Dragon Pulse!"), ::noRosterSide)

        requireNotNull(result)
        assertEquals(ActivePokemonSide.PLAYER, result.payload.side)
        assertEquals("Dragon Pulse", result.payload.moveName)
        assertEquals(60, result.payload.energyCost)
        assertEquals(listOf(ArticleId("move"), ArticleId("active")), result.predecessorIds)
    }

    @Test fun `mirror active species does not invent the charged move performer`() = runBlocking {
        val mirrorInference = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(pokemon))
        mirrorInference.accept(species("player", ActivePokemonSide.PLAYER), ::noRosterSide)
        mirrorInference.accept(species("opponent", ActivePokemonSide.OPPONENT), ::noRosterSide)

        assertNull(mirrorInference.accept(announcement("move", "Turtonator used Dragon Pulse!"), ::noRosterSide))
    }

    @Test fun `opponent announcement resolves the exact legal move and performer for HUD confirmation`() = runBlocking {
        val sneasel = pokemon.copy(
            id = 215, name = "Sneasel", types = listOf(PokemonType.DARK, PokemonType.ICE),
            chargedMoves = listOf(Move("Foul Play", PokemonType.DARK, 70, 45, isFast = false)),
        )
        val resolver = ChargedMoveAnnouncementInference(SinglePokemonKnowledge(sneasel))
        resolver.accept(article("opponent", SourceId("SPECIES"), ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Sneasel", 215)), ::noRosterSide)
        val result = resolver.accept(announcement("foul-play", "Sneasel used Foul Play!"), ::noRosterSide)
        assertEquals(ActivePokemonSide.OPPONENT, result?.payload?.side)
        assertEquals("Sneasel", result?.payload?.speciesName)
        assertEquals("Foul Play", result?.payload?.moveName)
        assertEquals(listOf(ArticleId("foul-play"), ArticleId("opponent")), result?.predecessorIds)
        assertNull(resolver.accept(announcement("impossible", "Sneasel used Dragon Pulse!"), ::noRosterSide))
    }

    @Test fun `one visible Dragon Pulse announcement debits once despite OCR punctuation and delivery order`() = runBlocking {
        inference.accept(species("active", ActivePokemonSide.PLAYER), ::noRosterSide)
        val first = announcement("first", "Turtonator used Dragon Pulse").copy(monotonicTimeNanos = 154_943_000_000L)
        val second = announcement("second", "Turtonator used Dragon Pulse!").copy(monotonicTimeNanos = 155_439_000_000L)
        assertEquals("first", inference.accept(first, ::noRosterSide)?.observedArticle?.id?.value)
        assertNull(inference.accept(second, ::noRosterSide))
        assertNull(inference.accept(first.copy(id = ArticleId("late-read")), ::noRosterSide))
        assertEquals("next-use", inference.accept(second.copy(id = ArticleId("next-use"), monotonicTimeNanos = 170_000_000_000L), ::noRosterSide)?.observedArticle?.id?.value)
    }

    @Test fun `one late badge reopens all eligible exchanges in capture order without an extra tick`() = runBlocking {
        val later = announcement("later", "Turtonator used Dragon Pulse!").copy(monotonicTimeNanos = 44_000_000_000L)
        val earlier = announcement("earlier", "Turtonator used Dragon Pulse!").copy(monotonicTimeNanos = 20_000_000_000L)
        // A run of unusable reads is still evidence. None can push out the older charge.
        assertTrue(inference.acceptAll(later) { _, _ -> null }.isEmpty())
        assertTrue(inference.acceptAll(earlier) { _, _ -> null }.isEmpty())
        repeat(36) { i ->
            val noisy = announcement("unreadable-$i", "Turtonator used X!").copy(monotonicTimeNanos = 44_000_000_001L + i)
            assertTrue(inference.acceptAll(noisy) { _, _ -> null }.isEmpty())
        }
        val after = species("too-late", ActivePokemonSide.OPPONENT).copy(monotonicTimeNanos = 47_000_000_000L)
        assertTrue(inference.acceptAll(after) { _, _ -> null }.isEmpty())
        val badge = species("old", ActivePokemonSide.OPPONENT).copy(monotonicTimeNanos = 17_000_000_000L)
        val resolved = inference.acceptAll(badge) { _, _ -> null }
        assertEquals(listOf(earlier, later), resolved.map { it.observedArticle })
        assertEquals(listOf(listOf(earlier.id, badge.id), listOf(later.id, badge.id)), resolved.map { it.predecessorIds })
        assertTrue(inference.acceptAll(badge) { _, _ -> null }.isEmpty())
    }

    private fun noRosterSide(@Suppress("UNUSED_PARAMETER") name: String): ActivePokemonSide? = null

    private fun species(id: String, side: ActivePokemonSide) = article(
        id, SourceId("SPECIES"), ActivePokemonSpeciesWitnessed(side, "Turtonator", 776)
    )

    private fun announcement(id: String, text: String) = article(
        id, SourceId("ANNOUNCEMENT_WITNESS"), RawTestimony(text)
    )

    private fun article(id: String, sourceId: SourceId, payload: com.example.overdex.battle.custody.TestimonyPayload) = RealityArticle(
        id = ArticleId(id), perceivedAt = 1, recordedAt = 1, sourceId = sourceId,
        payload = payload, monotonicTimeNanos = 1
    )

    private class SinglePokemonKnowledge(private val pokemon: Pokemon) : PokemonKnowledge {
        override suspend fun getPokemonByName(name: String): Pokemon? = pokemon.takeIf { it.name == name }
        override suspend fun getPokemonById(id: Int): Pokemon? = pokemon.takeIf { it.id == id }
        override suspend fun getAllSpeciesNames(): Set<String> = setOf(pokemon.name)
    }
}
