package com.example.overdex.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedPokemonBinderTest {
    private val card = OwnedPokemon(
        id = "owned-6",
        speciesId = 6,
        isFavorite = true,
        isShadow = true,
        isShiny = false,
    )

    @Test
    fun `binder views reference the same owned card`() {
        val allCard = listOf(card).filter(OwnedPokemonBinder.ALL::contains).single()
        val favoriteCard = listOf(card).filter(OwnedPokemonBinder.FAVORITES::contains).single()
        val shadowCard = listOf(card).filter(OwnedPokemonBinder.SHADOW::contains).single()

        assertSame(card, allCard)
        assertSame(card, favoriteCard)
        assertSame(card, shadowCard)
        assertFalse(OwnedPokemonBinder.SHINY.contains(card))
    }

    @Test
    fun `league binders are disjoint cp views and retain all owned`() {
        val leagueBinders = listOf(OwnedPokemonBinder.LITTLE, OwnedPokemonBinder.GREAT, OwnedPokemonBinder.ULTRA, OwnedPokemonBinder.MASTER)
        val cases = listOf(
            9 to null, 10 to OwnedPokemonBinder.LITTLE, 500 to OwnedPokemonBinder.LITTLE,
            501 to OwnedPokemonBinder.GREAT, 1500 to OwnedPokemonBinder.GREAT,
            1501 to OwnedPokemonBinder.ULTRA, 2500 to OwnedPokemonBinder.ULTRA,
            2501 to OwnedPokemonBinder.MASTER, 9999 to OwnedPokemonBinder.MASTER, 10000 to null, null to null,
        )
        cases.forEach { (cp, expected) ->
            val sample = card.copy(cp = cp)
            assertTrue(OwnedPokemonBinder.ALL.contains(sample))
            assertEquals(listOfNotNull(expected), leagueBinders.filter { it.contains(sample) })
        }
        leagueBinders.forEach { assertEquals(it, OwnedPokemonBinder.fromRouteKey(it.routeKey)) }
    }

    @Test
    fun `unknown binder route safely opens all owned`() {
        assertTrue(OwnedPokemonBinder.fromRouteKey("missing") == OwnedPokemonBinder.ALL)
    }
}
