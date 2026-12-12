package com.example.overdex.battle.archive

import com.example.overdex.battle.inference.BattleStartEvidence
import com.example.overdex.battle.audio.BattleCryListeningCue
import com.example.overdex.battle.custody.BattleCryCandidatesMeasured
import com.example.overdex.battle.custody.BattleCryCandidateMeasurement
import com.example.overdex.battle.observation.DecisiveBattleCryRule
import com.example.overdex.battle.observation.BattleCropContracts
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource

/** Recover the first witnessed boundary of the current attempt for archive-only readers. */
internal fun MatchArchive.withWitnessedBattleStart(): MatchArchive {
    if (articles.any { it.payload == ArchivedMatchStarted }) return this
    val witness = articles.filter { it.matchId == matchId }.firstWitnessedBattleEvent() ?: return this
    val start = witness.copy(articleId = "replay-start-" + witness.articleId, sourceId = BattleStartEvidence.SOURCE,
        payload = ArchivedMatchStarted, predecessorIds = listOf(witness.articleId), evidenceReferences = listOf(witness.articleId),
        confidence = null, sequenceNumber = null)
    val index = articles.indexOf(witness)
    return copy(articles = articles.toMutableList().apply { add(index + 1, start) })
}

/** Source-time bounds keep a prior attempt or post-result observations from opening this attempt. */
private fun List<ArchivedRealityArticle>.firstWitnessedBattleEvent(): ArchivedRealityArticle? {
    val reset = asSequence().filter { it.payload == ArchivedScreenIgnoredByUser || it.payload == ArchivedObservationRestartedByUser }
        .mapNotNull { it.monotonicTimeNanos }.maxOrNull() ?: Long.MIN_VALUE
    val end = asSequence().filter { it.payload is ArchivedMatchEnded }.mapNotNull { it.monotonicTimeNanos }
        .filter { it > reset }.minOrNull() ?: Long.MAX_VALUE
    val startsMidBattle = !hasPreBattleScreen()
    return asSequence().filter { row ->
        val at = row.monotonicTimeNanos
        // Older compact records retained the accepted side-specific identity without OCR metadata.
        val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed
        val legacyIdentity = startsMidBattle && species?.speciesId != null && species.ocrText == null &&
            species.ocrMatchBasis == null && (row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
                isSideLocatedSpeciesSource(row.sourceId) && row.sourceId.startsWith(species.side + "_"))
        at != null && at > reset && at <= end && (BattleStartEvidence.accepts(row) || legacyIdentity)
    }.minWithOrNull(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
}

internal fun List<ArchivedRealityArticle>.badgeBattleBoundary(): ArchivedRealityArticle? =
    firstOrNull { it.payload == ArchivedMatchStarted } ?: firstWitnessedBattleEvent()

internal fun List<ArchivedRealityArticle>.hasPreBattleScreen(): Boolean = any {
    when (it.payload) {
        ArchivedTeamSelectPartyWitnessed, is ArchivedTeamSelectLeagueWitnessed, ArchivedVsScreenWitnessed,
        is ArchivedCountdownGlyphWitnessed, is ArchivedPlayerTeamRosterSlotWitnessed -> true
        else -> false
    }
}

/** A pre-GO entry has no side of its own. Only a known lead or a
 * corroborating opening badge can place it on the field. */
internal fun openingAnnouncementSide(name: String, at: Long, boundary: Long?,
    rows: List<ArchivedRealityArticle>, configuration: ArchivedPlayerTeamConfiguration): String? {
    val wanted = TeamRosterSpeciesAttributor.speciesKey(name)
    val lead = configuration.rosterSlotsAt(at)[1]
    val sides = mutableSetOf<String>()
    if (lead != null && TeamRosterSpeciesAttributor.speciesKey(lead) == wanted) sides += "PLAYER"
    if (boundary != null) {
        val openingBadges = rows.asSequence().filter { isSideLocatedSpeciesSource(it.sourceId) &&
            it.payload is ArchivedActivePokemonSpeciesWitnessed &&
            it.monotonicTimeNanos?.let { captured -> captured >= boundary && captured - at in 0..8_000_000_000L } == true
        }.sortedBy { it.monotonicTimeNanos }.distinctBy { (it.payload as ArchivedActivePokemonSpeciesWitnessed).side }
        for (badge in openingBadges) {
            val species = badge.payload as ArchivedActivePokemonSpeciesWitnessed
            if (TeamRosterSpeciesAttributor.speciesKey(species.speciesName) == wanted) sides += species.side
        }
    }
    return sides.singleOrNull()
}

/** Older party-name records stored the recognizer score but omitted its basis.
 * Only its known catalogue-repair scores have this meaning. */
private fun unsupportedPartySlots(rows: List<ArchivedRealityArticle>,
    byId: Map<String, ArchivedRealityArticle>): Set<String> {
    val slots = rows.mapNotNull { row ->
        val p = row.payload as? ArchivedPlayerTeamRosterSlotWitnessed ?: return@mapNotNull null
        if (row.sourceId != "TEAM_SELECT_PLAYER_SLOT_${p.slot}_OCR_WITNESS") return@mapNotNull null
        row to p
    }
    if (slots.isEmpty()) return emptySet()
    val invalid = mutableSetOf<String>()
    val repaired = mutableListOf<Pair<ArchivedRealityArticle, ArchivedPlayerTeamRosterSlotWitnessed>>()
    for ((row, slot) in slots) {
        val expected = "TeamSelectPlayerRosterName${slot.slot}Crop"
        val crops = (row.predecessorIds + row.evidenceReferences.orEmpty()).mapNotNull { byId[it]?.payload as? ArchivedCropCaptured }
        when {
            crops.isNotEmpty() && crops.none { it.cropName == expected } -> invalid += row.articleId
            row.confidence in setOf(.68f, .76f, .82f) -> repaired += row to slot
        }
    }
    if (repaired.isNotEmpty()) {
        val excluded = invalid + repaired.map { it.first.articleId }
        val independent = ArchivedPlayerTeamConfiguration(rows.filterNot { it.articleId in excluded })
        for ((row, slot) in repaired) {
            val name = row.monotonicTimeNanos?.let { independent.rosterSlotsAt(it)[slot.slot] }
            if (name == null || TeamRosterSpeciesAttributor.speciesKey(name) !=
                TeamRosterSpeciesAttributor.speciesKey(slot.speciesName)) invalid += row.articleId
        }
    }
    return invalid
}

/** A derived view for combatant attribution. Raw observations stay in the source archive. */
internal fun MatchArchive.withQualifiedBattleIdentities(): MatchArchive {
    val rawRows = articles.filter { it.matchId == matchId }
    val byId = rawRows.associateBy { it.articleId }
    val badSlots = unsupportedPartySlots(rawRows, byId)
    val rows = if (badSlots.isEmpty()) rawRows else rawRows.filterNot { it.articleId in badSlots }
    val start = rows.badgeBattleBoundary()
    val preBattleOnly = start == null && rows.hasPreBattleScreen()
    val configuration by lazy { ArchivedPlayerTeamConfiguration(rows) }
    fun beforeStart(row: ArchivedRealityArticle): Boolean {
        if (start == null) return false
        val at = row.monotonicTimeNanos
        val go = start.monotonicTimeNanos
        return if (at != null && go != null) at < go else row.perceivedAt < start.perceivedAt
    }
    fun badgeCrops(row: ArchivedRealityArticle): List<ArchivedRealityArticle> =
        (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(byId::get)
            .filter { it.payload is ArchivedCropCaptured }
    fun expectedCrop(side: String) = if (side == "PLAYER") BattleCropContracts.playerActiveSpeciesText.cropName
        else BattleCropContracts.opponentActiveSpeciesText.cropName
    fun inBadgeChannel(row: ArchivedRealityArticle, side: String): Boolean =
        isSideLocatedSpeciesSource(row.sourceId) && (row.sourceId.startsWith("PLAYER_") == (side == "PLAYER"))
    fun correctCrop(crop: ArchivedRealityArticle, side: String) =
        (crop.payload as ArchivedCropCaptured).cropName == expectedCrop(side) && !beforeStart(crop)
    val battleBadges by lazy {
        rows.filter { row ->
            val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@filter false
            if (!inBadgeChannel(row, p.side) || beforeStart(row) || row.monotonicTimeNanos == null ||
                p.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true) return@filter false
            val crops = badgeCrops(row)
            crops.isEmpty() || crops.any { correctCrop(it, p.side) }
        }.sortedBy { it.monotonicTimeNanos }
    }
    val entries by lazy {
        rows.mapNotNull { row ->
            if (row.sourceId != "ANNOUNCEMENT_WITNESS" || beforeStart(row)) return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            val words = (row.payload as? ArchivedRawText)?.value?.trim() ?: return@mapNotNull null
            val name = ENTRY_LINE.matchEntire(words)?.groupValues?.get(1) ?: return@mapNotNull null
            at to name
        }.sortedBy { it.first }
    }
    fun corroboratedLegacyBadge(row: ArchivedRealityArticle, p: ArchivedActivePokemonSpeciesWitnessed): Boolean {
        // An old reader often classified an intact name with a stray border glyph
        // (e.g. "| Mewtwo") as fuzzy. Require a separate capture or announcement.
        val at = row.monotonicTimeNanos ?: return false
        val printedName = p.ocrText?.trim { !it.isLetterOrDigit() } ?: return false
        if (!printedName.equals(p.speciesName, ignoreCase = true)) return false
        val entry = entries.lastOrNull { it.first <= at }
        if (entry != null && at - entry.first <= 12_000_000_000L &&
            entry.second.equals(p.speciesName, ignoreCase = true)) return true
        val prior = battleBadges.lastOrNull { badge ->
            badge.monotonicTimeNanos!! < at && (badge.payload as ArchivedActivePokemonSpeciesWitnessed).side == p.side
        } ?: return false
        val priorAt = prior.monotonicTimeNanos!!
        return at - priorAt <= 20_000_000_000L && (entry == null || entry.first <= priorAt) &&
            (prior.payload as ArchivedActivePokemonSpeciesWitnessed).speciesName.equals(p.speciesName, ignoreCase = true)
    }
    val rejected = rows.filter { row ->
        val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@filter false
        if (row.sourceId == "TEAM_SELECT_LEAD_INFERENCE" &&
            (row.predecessorIds + row.evidenceReferences.orEmpty()).any { it in badSlots }) {
            val lead = row.monotonicTimeNanos?.let { configuration.rosterSlotsAt(it)[1] }
            return@filter lead == null || TeamRosterSpeciesAttributor.speciesKey(lead) !=
                TeamRosterSpeciesAttributor.speciesKey(p.speciesName)
        }
        val badge = isSideLocatedSpeciesSource(row.sourceId)
        val cry = row.sourceId == "DECISIVE_BATTLE_CRY_SPECIES_WITNESS"
        if (!badge && !cry) return@filter false
        if (preBattleOnly || beforeStart(row)) return@filter true

        val repaired = p.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") == false ||
            (p.ocrMatchBasis == null && p.ocrText != null && (row.confidence ?: 1f) <= .68f)
        if (badge) {
            if (!inBadgeChannel(row, p.side)) return@filter true
            val crops = badgeCrops(row)
            val qualified = crops.filter { correctCrop(it, p.side) }
            if (crops.isNotEmpty() && qualified.isEmpty()) return@filter true
            if (repaired && qualified.none { (it.payload as ArchivedCropCaptured).nativeTeamBadgePresent == true } &&
                !corroboratedLegacyBadge(row, p))
                return@filter true
        }
        if (cry) {
            val supported = (row.predecessorIds + row.evidenceReferences.orEmpty()).mapNotNull(byId::get).any { source ->
                val comparison = source.payload as? ArchivedBattleCryCandidatesMeasured ?: return@any false
                val cueAt = source.monotonicTimeNanos ?: return@any false
                if (source.sourceId != BattleCryListeningCue.candidateWitnessId || beforeStart(source) ||
                    (comparison.cueKind.startsWith("COUNTDOWN_") && start?.payload !is ArchivedMatchStarted)) return@any false
                val candidates = BattleCryCandidatesMeasured(comparison.cueKind, comparison.candidates.map {
                    BattleCryCandidateMeasurement(it.speciesId, it.referenceSha256, it.similarity)
                })
                val decisive = DecisiveBattleCryRule.match(candidates, cueAt, start?.monotonicTimeNanos) ?: return@any false
                decisive.speciesId == p.speciesId
            }
            if (!supported) return@filter true
        }
        if (!repaired && !cry) return@filter false
        if (start == null) return@filter true
        p.side == "PLAYER" && configuration.conflictsWithFullRoster(
            p.speciesName, row.monotonicTimeNanos ?: configuration.battleSetupAt)
    }
    val rejectedBadgeIds = rejected.mapTo(hashSetOf()) { it.articleId }
    val qualifiedRows by lazy { rows.filterNot { it.articleId in rejectedBadgeIds } }
    val unsupportedOpeningAnnouncements = rows.filter { row ->
        val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@filter false
        if (!preBattleOnly && !beforeStart(row)) return@filter false
        when (row.sourceId) {
            "ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS" -> true
            "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" -> {
                val at = row.monotonicTimeNanos ?: return@filter true
                openingAnnouncementSide(species.speciesName, at, start?.monotonicTimeNanos, qualifiedRows, configuration) != species.side
            }
            else -> false
        }
    }
    val rejectedIdentities = rejected + unsupportedOpeningAnnouncements
    if (rejectedIdentities.isEmpty() && badSlots.isEmpty()) return this
    val rejectedById = rejectedIdentities.associate { it.articleId to it.payload as ArchivedActivePokemonSpeciesWitnessed }
    val rejectedPlayerStarts = rejectedIdentities.filter { (it.payload as ArchivedActivePokemonSpeciesWitnessed).side == "PLAYER" }
        .mapTo(hashSetOf()) { it.monotonicTimeNanos to
            TeamRosterSpeciesAttributor.speciesKey((it.payload as ArchivedActivePokemonSpeciesWitnessed).speciesName) }
    val accepted = articles.mapNotNull { row ->
        if (row.matchId != matchId) return@mapNotNull row
        if (row.articleId in rejectedById || row.articleId in badSlots) return@mapNotNull null
        fun citesRejectedIdentity(side: String, name: String?): Boolean =
            name != null && (row.predecessorIds + row.evidenceReferences.orEmpty()).any { id ->
                rejectedById[id]?.let { it.side == side && TeamRosterSpeciesAttributor.speciesKey(it.speciesName) ==
                    TeamRosterSpeciesAttributor.speciesKey(name) } == true
            }
        when (val p = row.payload) {
            is ArchivedFastMoveUseObserved -> if (p.appearanceId in rejectedById ||
                citesRejectedIdentity(p.attackingSide, p.attackerSpeciesName))
                row.copy(payload = p.copy(appearanceId = null, attackerSpeciesName = null)) else row
            is ArchivedPlayerActiveIdentityResolved -> row.takeUnless { citesRejectedIdentity("PLAYER", p.observedSpeciesName) ||
                (p.appearanceStartedAtNanos to TeamRosterSpeciesAttributor.speciesKey(p.observedSpeciesName)) in rejectedPlayerStarts }
            is ArchivedActivePokemonFaintedWitnessed -> if (citesRejectedIdentity(p.side, p.speciesName))
                row.copy(payload = p.copy(speciesName = null, speciesId = null)) else row
            is ArchivedChargedMoveEnergySpent -> row.takeUnless {
                citesRejectedIdentity(p.side, p.speciesName) && (row.predecessorIds + row.evidenceReferences.orEmpty())
                    .mapNotNull(byId::get).none { evidence -> evidence.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        (evidence.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')?.equals(
                            "${p.speciesName} used ${p.moveName}", ignoreCase = true) == true }
            }
            is ArchivedFastMoveIdentified -> row.takeUnless { citesRejectedIdentity(p.side, p.speciesName) }
            else -> row
        }
    }
    return copy(articles = accepted)
}

private val ENTRY_LINE = Regex("^Go,\\s*(.+?)!+$", RegexOption.IGNORE_CASE)
