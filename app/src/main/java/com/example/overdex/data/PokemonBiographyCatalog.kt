package com.example.overdex.data

import com.example.overdex.model.BiographyReference
import com.example.overdex.model.BiographySection
import com.example.overdex.model.BiographySectionType
import com.example.overdex.model.PokemonBiography
import com.example.overdex.model.ReferenceType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The compact index contributes dated appearances alongside hand-authored notes. */
internal class PokemonBiographyCatalog(index: String, curated: String) {
    private val records = Json.decodeFromString<Map<Int, BiographyRecord>>(index)
    private val authored = Json.decodeFromString<Map<Int, PokemonBiography>>(curated)

    fun forSpecies(id: Int): PokemonBiography? {
        val custom = authored[id]
        val record = records[id] ?: return custom
        val sections = buildList {
            record.television?.let { episode ->
                add(episode.section(BiographySectionType.ANIME, "TV series debut", ReferenceType.ANIME_SOURCE, "Episode guide"))
            }
            addAll(custom?.sections.orEmpty())
            // The pilot entries already include their Ash stories and the corresponding manga chapter.
            if (custom?.sections.orEmpty().none { it.type == BiographySectionType.ANIME }) {
                record.ash?.let { partner ->
                    add(BiographySection(
                        type = BiographySectionType.ANIME,
                        title = "Ash's team",
                        subtitle = "Pokémon the Series",
                        content = listOf(partner.note ?: "Appears on Ash's original anime roster."),
                        references = listOf(partner.reference(ReferenceType.ANIME_SOURCE, "Ash's Pokémon · Profile")),
                    ))
                }
            }
            if (custom?.sections.orEmpty().none { it.type == BiographySectionType.MANGA }) {
                record.adventures?.let { chapter ->
                    add(chapter.section(BiographySectionType.MANGA, "Pokémon Adventures · Earliest listed chapter",
                        ReferenceType.MANGA_SOURCE, "Chapter guide"))
                }
            }
            add(BiographySection(
                type = BiographySectionType.GAMES,
                title = "Game debut",
                subtitle = "Generation ${GENERATIONS[record.generation - 1]}",
                content = listOf("English Pokédex records · ${record.editions.joinToString(" / ")}"),
                references = listOf(BiographyReference(ReferenceType.GAME_SOURCE, "PokéAPI · Species record",
                    identifier = "https://pokeapi.co/api/v2/pokemon-species/$id/")),
            ))
        }
        return PokemonBiography(sections)
    }

    @Serializable
    private data class BiographyRecord(
        val generation: Int,
        val editions: List<String>,
        val television: Appearance? = null,
        val adventures: Appearance? = null,
        val ash: Appearance? = null,
    )

    @Serializable
    private data class Appearance(
        val page: String,
        val code: String? = null,
        val title: String? = null,
        val note: String? = null,
    ) {
        fun reference(type: ReferenceType, label: String): BiographyReference =
            BiographyReference(type, "$label · Bulbapedia", identifier = "https://bulbapedia.bulbagarden.net/wiki/$page")

        fun section(type: BiographySectionType, heading: String, source: ReferenceType, label: String) = BiographySection(
            type = type,
            title = heading,
            subtitle = listOfNotNull(code, title).joinToString(" · "),
            content = listOfNotNull(note),
            references = listOf(reference(source, label)),
        )
    }

    private companion object {
        val GENERATIONS = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX")
    }
}
