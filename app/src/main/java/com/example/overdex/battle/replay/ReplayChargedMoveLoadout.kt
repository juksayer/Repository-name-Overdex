package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.MoveTextAliases
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType

/** Equipped moves learned from this recording, not the species' possible movepool. */
data class ReplayChargedMoveSlot(
    val slot: Int,
    val moveName: String,
    val type: PokemonType?,
    val energyCost: Int?,
    val evidenceArticleIds: Set<String>,
)

/** Build once from the completed archive so later readings also survive backward scrubs. */
internal class ReplayChargedMoveLoadout(
    articles: List<ArchivedRealityArticle>,
    movesBySpecies: Map<String, List<Move>>,
    private val appearanceAt: (String, Long) -> Long? = { _, _ -> null },
    combatantAt: (String, Long) -> ReplayCombatant?,
) {
    private data class ButtonReading(val species: String, val slot: ReplayChargedMoveSlot, val row: ArchivedRealityArticle)
    private data class NamedUse(val species: String, val move: Move, val row: ArchivedRealityArticle, val sources: Set<String>)

    private val byId = articles.associateBy(ArchivedRealityArticle::articleId)
    private val references = movesBySpecies.entries.associate { (species, moves) ->
        key(species) to moves.filterNot(Move::isFast)
    }
    private val slotsBySpecies = mutableMapOf<String, List<ReplayChargedMoveSlot>>()
    private val formsByBase = (movesBySpecies.keys + articles.mapNotNull {
        (it.payload as? ArchivedPlayerTeamSlotConfigured)?.speciesName
    }).distinct().groupBy(TeamRosterSpeciesAttributor::speciesKey)
    private val baseByKey = formsByBase.flatMap { (base, forms) -> forms.map { key(it) to base } }.toMap()

    init {
        val team = ArchivedPlayerTeamConfiguration(articles)
        val configured = team.recordsAt()
        configured.groupBy { key((it.payload as ArchivedPlayerTeamSlotConfigured).speciesName) }
            .forEach { (species, records) ->
                // A species alone cannot select between different owned copies.
                if (records.map { (it.payload as ArchivedPlayerTeamSlotConfigured).chargedMoveNames }.distinct().size == 1) {
                    val record = records.last()
                    val team = record.payload as ArchivedPlayerTeamSlotConfigured
                    slotsBySpecies[species] = team.chargedMoveNames.filter(String::isNotBlank).distinct().take(2)
                        .mapIndexed { index, name -> resolve(species, index + 1, name, setOf(record.articleId)) }
                }
            }

        val readings = articles.mapNotNull { article ->
            val label = article.payload as? ArchivedPlayerChargeMoveLabelRead ?: return@mapNotNull null
            if (label.slot !in 1..2 || label.basis != "OCR") return@mapNotNull null
            val at = article.monotonicTimeNanos ?: return@mapNotNull null
            val species = combatantAt("PLAYER", at)?.speciesName?.let(::key) ?: return@mapNotNull null
            val move = references[species].orEmpty().singleOrNull { MoveTextAliases.matchesButtonLabel(label.text, it.name) } ?: return@mapNotNull null
            ButtonReading(species, resolve(species, label.slot, move.name, setOf(article.articleId)), article)
        }
        val namedUses = articles.mapNotNull { exactPlayerUse(it, combatantAt) }.groupBy(NamedUse::species)
        val roster = team.rosterSlotsAt(team.battleSetupAt).values.groupingBy(TeamRosterSpeciesAttributor::speciesKey).eachCount()
        readings.groupBy(ButtonReading::species).forEach { (species, samples) ->
            val configuredSlots = slotsBySpecies[species].orEmpty()
            val slots = samples.groupBy { it.slot.slot }.mapNotNull { (_, slotSamples) ->
                val candidates = slotSamples.groupBy { it.slot.moveName }
                val most = candidates.values.maxOf { it.size }
                val best = candidates.values.singleOrNull { it.size == most } ?: return@mapNotNull null
                val chosen = best.first().slot
                val old = configuredSlots.firstOrNull { it.slot == chosen.slot }
                // A single noisy frame must not displace explicit equipment. Fresh
                // repeated OCR can correct it; cached pixels are not another vote.
                if (old != null && old.moveName != chosen.moveName && best.size < 2) return@mapNotNull null
                chosen.copy(evidenceArticleIds = best.map { it.row.articleId }.toSet())
            }
            // The same label read in both regions cannot establish two equipped moves.
            val unique = slots.filter { slot -> slots.count { it.moveName == slot.moveName } == 1 }
            val combined = configuredSlots.filter { old -> unique.none { it.slot == old.slot || it.moveName == old.moveName } } + unique
            val corrected = if (configuredSlots.size == 2 && roster[baseByKey[species] ?: species] == 1) {
                recoverOtherSlot(samples, namedUses[species].orEmpty(), combined)
            } else null
            slotsBySpecies[species] = (combined.filterNot { it.slot == corrected?.slot } + listOfNotNull(corrected)).sortedBy { it.slot }
        }

        articles.forEach { article ->
            val spent = article.payload as? ArchivedChargedMoveEnergySpent ?: return@forEach
            if (spent.side != "PLAYER" || spent.moveName.isBlank()) return@forEach
            val active = article.monotonicTimeNanos?.let { combatantAt("PLAYER", it)?.speciesName }
            val species = key(active?.takeIf {
                '(' !in spent.speciesName && TeamRosterSpeciesAttributor.speciesKey(it) ==
                    TeamRosterSpeciesAttributor.speciesKey(spent.speciesName)
            } ?: spent.speciesName)
            val slots = slotsBySpecies[species].orEmpty()
            if (slots.any { MoveTextAliases.matches(spent.moveName, it.moveName) } || slots.size >= 2) return@forEach
            val slot = (1..2).first { number -> slots.none { it.slot == number } }
            val known = resolve(species, slot, spent.moveName, setOf(article.articleId))
            slotsBySpecies[species] = slots + known.copy(energyCost = known.energyCost ?: spent.energyCost.takeIf { it > 0 })
        }
    }

    private fun exactPlayerUse(row: ArchivedRealityArticle, combatantAt: (String, Long) -> ReplayCombatant?): NamedUse? {
        val spend = row.payload as? ArchivedChargedMoveEnergySpent ?: return null
        val at = row.monotonicTimeNanos ?: return null
        if (spend.side != "PLAYER" || row.sourceId != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" ||
            spend.basis != "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST") return null
        val active = combatantAt("PLAYER", at) ?: return null
        val base = TeamRosterSpeciesAttributor::speciesKey
        if (base(active.speciesName) != base(spend.speciesName) ||
            combatantAt("OPPONENT", at)?.let { base(it.speciesName) == base(active.speciesName) } == true) return null
        val species = key(active.speciesName)
        val move = reference(species, spend.moveName) ?: return null
        val banner = citedRows(row).singleOrNull { source ->
            if (source.sourceId != "ANNOUNCEMENT_WITNESS" || source.monotonicTimeNanos != at) return@singleOrNull false
            val text = (source.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.') ?: return@singleOrNull false
            val tokens = USED_SEPARATOR.split(text, limit = 2)
            tokens.size == 2 && base(tokens[0]) == base(active.speciesName) && MoveTextAliases.matches(tokens[1], move.name)
        } ?: return null
        val crop = nativeCrop(banner, "AnnouncementCrop", ANNOUNCEMENT_CAPTURES) ?: return null
        return NamedUse(species, move, row, setOf(row.articleId, banner.articleId, crop.articleId))
    }

    /** A confirmed move plus a separately fixed companion determines the remaining equipped slot. */
    private fun recoverOtherSlot(
        samples: List<ButtonReading>,
        uses: List<NamedUse>,
        slots: List<ReplayChargedMoveSlot>,
    ): ReplayChargedMoveSlot? {
        val missing = uses.map { it.move.name }.distinct()
            .filter { name -> slots.none { it.moveName == name } }.singleOrNull() ?: return null
        val native = samples.mapNotNull { sample ->
            val slot = sample.slot.slot
            val payload = sample.row.payload as ArchivedPlayerChargeMoveLabelRead
            if (sample.row.sourceId != "PLAYER_CHARGE_MOVE_LABEL_${slot}_WITNESS" ||
                !payload.text.lineSequence().any { MoveTextAliases.matches(MoveTextAliases.buttonLabelText(it), sample.slot.moveName) })
                return@mapNotNull null
            val name = if (slot == 1) "PlayerChargeMoveNameLeftCrop" else "PlayerChargeMoveNameRightCrop"
            val crop = nativeCrop(sample.row, name, setOf("PLAYER_CHARGE_MOVE_LABEL_${slot}_WITNESS_CAPTURE")) ?: return@mapNotNull null
            sample to crop
        }
        val companion = slots.singleOrNull { slot ->
            uses.none { it.move.name != missing && it.move.name != slot.moveName } &&
                samples.all { sample ->
                    val expected = if (sample.slot.slot == slot.slot) slot.moveName else missing
                    sample.slot.moveName == expected
                }
        } ?: return null
        return uses.asSequence().filter { it.move.name == missing }.sortedBy { it.row.monotonicTimeNanos }.mapNotNull { use ->
            val seenAt = use.row.monotonicTimeNanos ?: return@mapNotNull null
            val appearance = appearanceAt("PLAYER", seenAt) ?: return@mapNotNull null
            val support = native.filter { (sample, _) -> sample.slot.slot == companion.slot &&
                sample.row.monotonicTimeNanos?.let { appearanceAt("PLAYER", it) == appearance } == true }
            if (support.distinctBy { it.first.row.monotonicTimeNanos }.size < 2 ||
                support.map { (_, row) -> (row.payload as ArchivedCropCaptured).sha256 }.distinct().size < 2) return@mapNotNull null
            val evidence = use.sources + support.flatMap { (sample, crop) -> listOf(sample.row.articleId, crop.articleId) }
            val cost = (use.row.payload as ArchivedChargedMoveEnergySpent).energyCost.takeIf { it in 1..100 }
            resolve(use.species, 3 - companion.slot, use.move.name, evidence).let { it.copy(energyCost = cost ?: it.energyCost) }
        }.firstOrNull()
    }

    private fun citedRows(row: ArchivedRealityArticle) =
        (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(byId::get).filter { it.matchId == row.matchId }

    private fun nativeCrop(row: ArchivedRealityArticle, name: String, sources: Set<String>) = citedRows(row).singleOrNull {
        val image = it.payload as? ArchivedCropCaptured ?: return@singleOrNull false
        it.sourceId in sources && it.monotonicTimeNanos == row.monotonicTimeNanos &&
            image.cropName == name && image.overlayBounds == null && image.mediaType == "image/png" && image.byteCount > 0 &&
            image.sha256.matches(SHA256) && image.artifactPath == "artifacts/crops/sha256/${image.sha256}.png" &&
            image.cropLeft in 0 until image.cropRight && image.cropRight <= image.sourceWidth &&
            image.cropTop in 0 until image.cropBottom && image.cropBottom <= image.sourceHeight
    }

    fun movesFor(combatant: ReplayCombatant?): List<ReplayChargedMoveSlot> {
        combatant ?: return emptyList()
        val key = key(combatant.speciesName)
        val candidates = slotsBySpecies.keys.filter { (baseByKey[it] ?: it) == (baseByKey[key] ?: key) }
        if ('(' !in combatant.speciesName && combatant.playerTeamSlot == null && candidates.size > 1) return emptyList()
        return (slotsBySpecies[key] ?: candidates.singleOrNull()?.let(slotsBySpecies::get)).orEmpty()
            .sortedBy(ReplayChargedMoveSlot::slot)
    }

    private fun reference(species: String, name: String) = (references[species] ?: references[baseByKey[species]]).orEmpty()
        .singleOrNull { MoveTextAliases.matches(name, it.name) }

    private fun resolve(species: String, slot: Int, name: String, evidence: Set<String>): ReplayChargedMoveSlot {
        val move = reference(species, name)
        return ReplayChargedMoveSlot(slot, move?.name ?: name, move?.type,
            move?.energy?.takeIf { it > 0 }, evidence)
    }

    private fun key(species: String) = species.uppercase().filter(Char::isLetterOrDigit)

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
        val USED_SEPARATOR = Regex("\\s+used\\s+", RegexOption.IGNORE_CASE)
        val ANNOUNCEMENT_CAPTURES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
    }
}
