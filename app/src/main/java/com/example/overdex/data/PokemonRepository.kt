package com.example.overdex.data

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.overdex.data.local.PokemonDao
import com.example.overdex.data.local.PokemonEntity
import com.example.overdex.data.registration.RegistrationCatalogue
import com.example.overdex.data.registration.buildRegistrationCatalogue
import com.example.overdex.model.Evolution
import com.example.overdex.model.EvolutionImport
import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.Move
import com.example.overdex.model.MoveCategory
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import kotlinx.serialization.json.Json

class PokemonRepository(
    private val pokemonDao: PokemonDao,
    private val spriteProvider: SpriteProvider,
    /** Current battle reference data. The legacy Pokédex import alone ends at 2017. */
    private val gameMasterLoader: GameMasterLoader? = null,
    private val cryProvider: CryProvider? = null,
) : PokemonKnowledge {

    // Existing OCR vocabulary only. Eligibility and category come from the form's pools.
    private val announcementMoves by lazy {
        gameMasterLoader?.ordinaryMoveDefinitions.orEmpty().filter { it.energy > 0 && it.energyGain == 0 }
            .map { it.name.lowercase() }.toSet()
    }
    override fun chargedMoveNames(): Set<String> = announcementMoves

    private val searchRepository = PokemonSearchRepository(pokemonDao)
    private suspend fun registrationRows() = pokemonDao.getRegistrationCatalogue()
        .filterNot { it.id == DroidballDexEntry.ID }

    suspend fun getRegistrationCatalogue(): List<Pokemon> = gameMasterLoader?.let { registrationCatalogue(it).species }
        ?: registrationRows().map { it.metadata() }

    internal suspend fun registrationCatalogue(loader: GameMasterLoader): RegistrationCatalogue {
        // Stored spellings still help OCR. Only the builder's current pools supply definitions.
        fun labels(json: String) = runCatching { Json.decodeFromString<List<Move>>(json) }.getOrDefault(emptyList())
        val rows = registrationRows().map { row ->
            // A species row seeded from the first form is not a trainer's form selection.
            val name = loader.pokemonMoves.speciesLabel(row.id, row.name)
            row.metadata().copy(name = name, fastMoves = labels(row.fastMovesJson), chargedMoves = labels(row.chargedMovesJson))
        }
        return buildRegistrationCatalogue(rows, loader)
    }

    override suspend fun getPokemonById(id: Int): Pokemon? {
        val row = pokemonDao.getPokemonById(id)
        val catalogue = gameMasterLoader?.pokemonMoves ?: return row?.metadata()
        return reference(row, catalogue.ordinary(id))
    }

    override suspend fun getPokemonByName(name: String): Pokemon? {
        val stored = pokemonDao.getPokemonByName(name)
        val catalogue = gameMasterLoader?.pokemonMoves ?: return stored?.metadata()
        val forms = catalogue.battleForms(name, stored?.id)
        val dex = forms.map { it.dex }.distinct().singleOrNull()
        if (dex == null) return stored?.let { catalogue.withMoves(it.metadata(), emptyList()) }
        return reference(stored ?: pokemonDao.getPokemonById(dex), forms, explicit = '(' in name)
    }

    override suspend fun getPokemonBySpriteVariant(id: Int, variant: String): Pokemon? {
        val catalogue = gameMasterLoader?.allPokemon() ?: return super.getPokemonBySpriteVariant(id, variant)
        val form = PokemonFormReference.bySprite(id, variant, catalogue) ?: return null
        if (form.released == false && form.formChange == null) return null
        return reference(pokemonDao.getPokemonById(id), listOf(form), explicit = true)
    }

    /** Compare a selection to today's pool without assigning today's provenance to the input. */
    fun resolveCurrentMove(
        pokemon: Pokemon,
        category: MoveCategory,
        moveId: String? = null,
        displayName: String? = null,
    ): MoveReferenceResolution? = gameMasterLoader?.pokemonMoves?.resolveSelection(pokemon, category, moveId, displayName)

    /**
     * Recognition must use the same current catalogue as battle interpretation.
     * The old `pokemon_go_data.json` import is intentionally retained for the
     * Pokédex UI, but it cannot be the boundary of what a match can name.
     */
    override suspend fun getAllSpeciesNames(): Set<String> {
        val imported = pokemonDao.getAllPokemonNames()
        val current = gameMasterLoader?.allPokemonNames().orEmpty()
        return (imported + current).filterNot { it.equals(DroidballDexEntry.NAME, ignoreCase = true) }.toSet()
    }

    private fun reference(row: PokemonEntity?, forms: List<GameMasterPokemon>, explicit: Boolean = false): Pokemon? {
        val stored = row?.metadata()
        val catalogue = gameMasterLoader?.pokemonMoves ?: return stored
        if (forms.isEmpty()) return stored?.let { catalogue.withMoves(it, forms) }
        val dex = forms.map { it.dex }.distinct().single()
        val bare = forms.map { it.speciesName.substringBefore(" (") }.distinct().singleOrNull()
        val name = if (explicit) {
            forms.map { it.speciesName }.distinct().singleOrNull()
        } else {
            // An obsolete form label on a dex row cannot name the ordinary form's pool.
            stored?.let { catalogue.speciesLabel(dex, it.name) }
                ?.takeIf { '(' !in it || catalogue.named(it, dex).isNotEmpty() } ?: bare
        }
        val pokemon = stored ?: Pokemon(
            id = dex, name = name ?: return null, types = emptyList(), region = "",
            fastMoves = emptyList(), chargedMoves = emptyList(),
            spriteUrl = spriteProvider.getSpriteUrl(dex), cryUrl = cryProvider?.getCryUrl(dex).orEmpty(),
        )
        // Retain Room metadata. A requested variant must use its own typing and stats.
        val metadata = if (stored != null && !explicit) pokemon.copy(name = name ?: pokemon.name) else {
            val stats = forms.map { it.baseStats }.distinct().singleOrNull()
            val types = forms.map { it.types }.distinct().singleOrNull().orEmpty()
            pokemon.copy(
                name = name ?: return null,
                types = types.mapNotNull { raw -> PokemonType.entries.find { it.name.equals(raw, true) } },
                baseAttack = stats?.atk ?: 0, baseDefense = stats?.def ?: 0, baseStamina = stats?.hp ?: 0,
            )
        }
        return catalogue.withMoves(metadata, forms)
    }

    fun search(
        query: String,
        type: PokemonType?,
        dexRange: IntRange? = null,
    ): PagingSource<Int, Pokemon> {
        val source = searchRepository.search(query, type, dexRange)

        return object : PagingSource<Int, Pokemon>() {

            override suspend fun load(
                params: LoadParams<Int>
            ): LoadResult<Int, Pokemon> {
                return when (val result = source.load(params)) {
                    is PagingSource.LoadResult.Page -> {
                        PagingSource.LoadResult.Page(
                            data = result.data.map { row ->
                                reference(row, gameMasterLoader?.pokemonMoves?.ordinary(row.id).orEmpty()) ?: row.metadata()
                            },
                            prevKey = result.prevKey,
                            nextKey = result.nextKey,
                            itemsBefore = result.itemsBefore,
                            itemsAfter = result.itemsAfter
                        )
                    }

                    is PagingSource.LoadResult.Error -> {
                        PagingSource.LoadResult.Error(result.throwable)
                    }

                    is PagingSource.LoadResult.Invalid -> {
                        PagingSource.LoadResult.Invalid()
                    }
                }
            }

            override fun getRefreshKey(
                state: PagingState<Int, Pokemon>
            ): Int? {
                return null
            }
        }
    }
    private fun PokemonEntity.metadata(): Pokemon {
        val types = try {
            Json.decodeFromString<List<PokemonType>>(typesJson)
        } catch (e: Exception) {
            emptyList()
        }

        val prevEvolutions = try {
            Json.decodeFromString<List<EvolutionImport>>(prevEvolutionsJson)
                .map { Evolution(it.num, it.name) }
        } catch (e: Exception) {
            emptyList()
        }

        val nextEvolutions = try {
            Json.decodeFromString<List<EvolutionImport>>(nextEvolutionsJson)
                .map { Evolution(it.num, it.name) }
        } catch (e: Exception) {
            emptyList()
        }

        return Pokemon(
            id = id,
            name = name,
            types = types,
            region = region,
            genus = genus,
            prevEvolutions = prevEvolutions,
            nextEvolutions = nextEvolutions,
            height = height,
            weight = weight,
            baseAttack = baseAttack,
            baseDefense = baseDefense,
            baseStamina = baseStamina,
            fastMoves = emptyList(),
            chargedMoves = emptyList(),
            spriteUrl = spriteProvider.getSpriteUrl(id = id),
            // Resolve this at read time so existing Room rows that contain an old
            // remote URL become offline immediately without a destructive migration.
            cryUrl = cryProvider?.getCryUrl(id)?.takeIf(String::isNotEmpty) ?: cryUrl,
            description = description
        )
    }
}
