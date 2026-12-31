package com.example.overdex.data

import androidx.paging.PagingSource
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.TestimonyPayload
import com.example.overdex.battle.inference.ChargedMoveAnnouncementInference
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.local.PokemonMoveIndex
import com.example.overdex.data.local.refreshMoveIndex
import com.example.overdex.data.local.moveIndex
import com.example.overdex.data.local.PokemonDao
import com.example.overdex.model.Move
import kotlinx.serialization.json.Json
import com.example.overdex.data.local.PokemonEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PokemonRepositoryTest {

    @Test fun `form survives repository lookup and sprite reference conversion`() = runBlocking {
        val provider = object : SpriteProvider {
            override fun getSpriteUrl(id: Int, isShiny: Boolean, isShadow: Boolean, isPurified: Boolean) = "sprite/$id"
            override fun exists(id: Int, isShiny: Boolean) = true
        }
        val repository = PokemonRepository(FakePokemonDao(), provider,
            GameMasterLoader { java.io.File("src/main/assets/gamemaster.json").readText() })
        for (pokemon in listOf(repository.getPokemonByName("Raichu (Alolan)"),
            repository.getPokemonBySpriteVariant(26, "fALOLA.s"))) {
            assertEquals("Raichu (Alolan)", pokemon?.name)
            org.junit.Assert.assertTrue(com.example.overdex.model.PokemonType.PSYCHIC in pokemon!!.types)
            org.junit.Assert.assertFalse(pokemon.fastMoves.any { it.name == "Charm" })
            org.junit.Assert.assertTrue(pokemon.fastMoves.any { it.name == "Spark" })
        }
        // The first form in a catalogue is not visual proof of that form.
        assertEquals("Gourgeist", repository.getPokemonByName("Gourgeist")?.name)
        assertEquals("Gourgeist", repository.getPokemonById(711)?.name)
        assertEquals("Gourgeist (Super)", repository.getPokemonByName("Gourgeist (Super)")?.name)
    }

    @Test
    fun `getPokemonById(4) returns Pokemon with correct sprite URL from SpriteProvider`() = runBlocking {
        // Arrange
        val expectedSpriteUrl = "https://example.com/sprites/4.png"
        val fakeDao = FakePokemonDao()
        val fakeSpriteProvider = object : SpriteProvider {
            override fun getSpriteUrl(id: Int, isShiny: Boolean, isShadow: Boolean, isPurified: Boolean): String {
                return if (id == 4) expectedSpriteUrl else ""
            }
            override fun exists(id: Int, isShiny: Boolean): Boolean = true
        }
        
        val repository = PokemonRepository(fakeDao, fakeSpriteProvider)
        
        // Act
        val pokemon = repository.getPokemonById(4)
        
        // Assert
        assertEquals("Charmander", pokemon?.name)
        assertEquals(expectedSpriteUrl, pokemon?.spriteUrl)
    }

    @Test fun upgradeAndFreshSeedGiveTheSameDexCardAndBattleMechanics() = runBlocking<Unit> {
        fun loader(path: String) = GameMasterLoader { java.io.File("src/main/assets/$path").readText() }
        val current = loader("gamemaster.json")
        val old = loader("historical/june-2026.json")
        assertEquals(HistoricalCatalogue.DECEMBER, current.identity.sha256)
        val dao = FakePokemonDao()
        fun row(id: Int, name: String, master: GameMasterLoader): PokemonEntity {
            val index = master.moveIndex(id)
            return PokemonEntity(id, name, "[]", "stored region", fastMovesJson = index.fastMovesJson,
                chargedMovesJson = index.chargedMovesJson, spriteUrl = "sprite", cryUrl = "cry", description = "keep")
        }
        val before = (1..1025).map { row(it, old.getPokemonByDex(it)!!.speciesName, old) }
        dao.seedMissing(before + DroidballDexEntry.entity)
        val repository = PokemonRepository(dao, object : SpriteProvider {
            override fun getSpriteUrl(id: Int, isShiny: Boolean, isShadow: Boolean, isPurified: Boolean) = "sprite/$id"
            override fun exists(id: Int, isShiny: Boolean) = true
        }, current)
        val actor = repository.getPokemonByName("Annihilape")!!
        val rage = actor.chargedMoves.single { it.moveId == "RAGE_FIST" }
        assertEquals(55 to 40, rage.damage to rage.energy)
        val kick = actor.fastMoves.single { it.moveId == "LOW_KICK" }
        assertEquals(6 to 8, kick.damage to kick.energy)
        val changed = dao.refreshMoveIndex(current)
        val expected = before.map { row(it.id, it.name, current) }
        assertEquals(before.zip(expected).count { (a,b) -> a != b }, changed)
        println("Updated $changed of 1025 reference rows")
        assertEquals(expected + DroidballDexEntry.entity, dao.getRegistrationCatalogue())
        assertEquals(0, dao.refreshMoveIndex(current))
        assertEquals(1, dao.updates)
        val cards = repository.getRegistrationCatalogue().associateBy { it.id }
        val hud = PokemonFormKnowledge(repository)
        fun rowOf(source: String, payload: TestimonyPayload, at: Long) = RealityArticle(
            id = ArticleId(source), perceivedAt = at, recordedAt = at,
            sourceId = SourceId(source), payload = payload, monotonicTimeNanos = at,
        )
        for (id in listOf(765, 979)) {
            val dex = repository.getPokemonById(id)!!
            val stored = Json.decodeFromString<List<Move>>(dao.getPokemonById(id)!!.chargedMovesJson)
            assertEquals(dex.chargedMoves, stored)
            val move = if (id == 979) rage else dex.chargedMoves.single { it.moveId == "BRUTAL_SWING" }
            if (id == 765) assertEquals(60 to 35, move.damage to move.energy)
            assertEquals(move, cards.getValue(id).chargedMoves.single { it.moveId == move.moveId })
            val observed = hud.forObservedName(dex.name, id)
            assertEquals(move, observed.chargedMoves.single { it.moveId == move.moveId })
            if (id == 979) assertEquals(kick, observed.fastMoves.single { it.moveId == kick.moveId })
            val inference = ChargedMoveAnnouncementInference(repository)
            inference.accept(rowOf("PLAYER_ACTIVE_IDENTITY_INFERENCE",
                ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, dex.name, id, playerTeamSlot = 1), 1L), { null })
            val spend = inference.accept(rowOf("ANNOUNCEMENT_WITNESS",
                RawTestimony("${dex.name} used ${move.name}!"), 2L), { null })
            assertEquals(move.energy, spend?.payload?.energyCost)
        }
        assertEquals(kick, cards.getValue(979).fastMoves.single { it.moveId == kick.moveId })
        assertEquals(true, repository.getPokemonByName("Muk (Alolan)")!!.chargedMoves.any { it.moveId == "BRUTAL_SWING" })
        assertEquals(false, repository.getPokemonById(89)!!.chargedMoves.any { it.moveId == "BRUTAL_SWING" })
        assertEquals(false, cards.values.any { c -> c.chargedMoves.any { it.reference?.isMegaMove == true || it.reference?.damageMethod != null } })
        assertEquals(false, "surf+" in repository.chargedMoveNames())
    }

    internal class FakePokemonDao : PokemonDao {
        private val rows = linkedMapOf<Int, PokemonEntity>()
        var updates = 0
        override suspend fun seedMissing(rows: List<PokemonEntity>) {
            rows.forEach { this.rows.putIfAbsent(it.id, it) }
        }
        override suspend fun readMoveIndex() = rows.values.map { PokemonMoveIndex(it.id, it.fastMovesJson, it.chargedMovesJson) }
        override suspend fun updateMoveIndex(rows: List<PokemonMoveIndex>): Int {
            updates++
            rows.forEach {
                this.rows[it.id] = this.rows.getValue(it.id).copy(fastMovesJson = it.fastMovesJson, chargedMovesJson = it.chargedMovesJson)
            }
            return rows.size
        }
        override suspend fun getRegistrationCatalogue(): List<PokemonEntity> = rows.values.toList()
        override fun searchPokemon(query: String): PagingSource<Int, PokemonEntity> = TODO()
        override fun searchPokemonInDexRange(query: String, firstDex: Int, lastDex: Int, type: String?): PagingSource<Int, PokemonEntity> = TODO()
        override fun getPokemonByType(type: String): PagingSource<Int, PokemonEntity> = TODO()
        override fun getAllPokemon(): PagingSource<Int, PokemonEntity> = TODO()

        override suspend fun getPokemonById(id: Int): PokemonEntity? {
            rows[id]?.let { return it }
            return if (id == 4) {
                PokemonEntity(
                    id = 4,
                    name = "Charmander",
                    typesJson = "[]",
                    region = "Kanto",
                    fastMovesJson = "[]",
                    chargedMovesJson = "[]",
                    spriteUrl = "WRONG_URL", // This should be overwritten by the repository
                    cryUrl = "cry://4"
                )
            } else null
        }

        override suspend fun getPokemonByName(name: String): PokemonEntity? = rows.values.firstOrNull { it.name.equals(name, true) }
        override suspend fun getAllPokemonNames(): List<String> = rows.values.map { it.name }
        override suspend fun getCount(): Int = 0
        override suspend fun insertAll(pokemon: List<PokemonEntity>) = TODO()
        override suspend fun clearAll() = TODO()
    }
}
