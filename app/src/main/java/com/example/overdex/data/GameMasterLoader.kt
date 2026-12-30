package com.example.overdex.data

import android.content.Context
import com.example.overdex.model.GameMaster
import com.example.overdex.model.GameMasterIdentity
import com.example.overdex.model.GameMasterMove
import com.example.overdex.model.GameMasterPokemon
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/** Catalogue and identity share one byte snapshot, whichever is requested first. */
class GameMasterLoader private constructor(source: Lazy<ByteArray>) {
    internal companion object {
        fun fromBytes(bytes: ByteArray) = GameMasterLoader(lazyOf(bytes.copyOf()))
    }
    constructor(context: Context) : this(lazy {
        context.assets.open("gamemaster.json").use { it.readBytes() }
    })

    /** Text-only sources supply their own UTF-8 content in place of an Android asset. */
    constructor(readRawJson: () -> String) : this(lazy { readRawJson().encodeToByteArray() })

    private val bytes by source
    private val json = Json {
        ignoreUnknownKeys = true
    }

    private val gameMaster by lazy {
        json.decodeFromString<GameMaster>(loadRawJson())
    }

    internal val contentDigest by lazy { MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() }

    val identity: GameMasterIdentity by lazy {
        GameMasterIdentity(
            sourceTimestamp = gameMaster.timestamp,
            sha256 = contentDigest,
            pokemonEntryCount = gameMaster.pokemon.size,
            moveEntryCount = gameMaster.moves.size,
        )
    }

    fun loadRawJson(): String = bytes.decodeToString()

    fun getPokemon(speciesId: String): GameMasterPokemon? = gameMaster.pokemon.find { it.speciesId == speciesId }

    fun allPokemon(): List<GameMasterPokemon> = gameMaster.pokemon

    fun allMoves(): List<GameMasterMove> = gameMaster.moves

    /** A global name fallback must not promote an extra-only effect into an equipped move. */
    internal val ordinaryMoveDefinitions by lazy {
        val additional = gameMaster.pokemon.flatMapTo(mutableSetOf()) { it.extraChargedMoves.orEmpty() }
        gameMaster.pokemon.forEach {
            additional.removeAll(it.fastMoves)
            additional.removeAll(it.chargedMoves)
        }
        gameMaster.moves.filterNot { it.isMegaMove == true || it.moveId in additional }
    }

    /** Repository and registration share the same resolver and the same asset snapshot. */
    internal val pokemonMoves by lazy { PokemonMoveCatalogue(this) }

    /** Includes Pokémon GO's visible base name as an alias for form-specific entries. */
    fun allPokemonNames(): Set<String> = gameMaster.pokemon
        .flatMap { listOf(it.speciesName, it.speciesName.substringBefore(" (")) }
        .toSet()
    fun getPokemonByDex(dex: Int): GameMasterPokemon? {
        return gameMaster.pokemon.find {
            it.dex == dex
        }
    }
    fun getMove(moveId: String): GameMasterMove? {
        return gameMaster.moves.find {
            it.moveId == moveId
        }
    }

}
