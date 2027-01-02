package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.PlayerTeamRosterSlotWitnessed
import com.example.overdex.battle.custody.PlayerTeamRosterConfirmation
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.ChargedMoveEnergySpent
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.PlayerChargeButtonTouchWitnessed
import com.example.overdex.battle.custody.PlayerChargeMoveLabelRead
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.observation.SpeciesTextResolver
import com.example.overdex.battle.observation.SpeciesOcrTypography
import com.example.overdex.battle.observation.MoveTextAliases
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.data.PokemonFormKnowledge
import com.example.overdex.model.GameMasterIdentity
import com.example.overdex.model.Pokemon
import com.example.overdex.model.Move

data class ChargedMoveAnnouncementDerivation(
    val payload: ChargedMoveEnergySpent,
    val predecessorIds: List<ArticleId>,
    val observedArticle: RealityArticle
)

/**
 * Resolves a preserved “<Pokémon> used <move>!” announcement against immutable
 * Pokédex knowledge. It remains silent if the announcement, move, or performer
 * is ambiguous; the original raw announcement stays available either way.
 */
class ChargedMoveAnnouncementInference(
    private val pokemonKnowledge: PokemonKnowledge,
    private val onRebuild: ((String, Int) -> Unit)? = null,
    private val faintHistoryCache: FaintHistoryCache? = null,
    private val battleUnderwayAt: ((Long?) -> Boolean)? = null,
    private val selectedCardForNickname: ((String, Long) -> RealityArticle?)? = null,
    // Null leaves the ordinary species lookup in force. An empty scoped pool
    // means the form is unresolved and cannot be used to exclude an actor.
    private val opponentReferenceAt: (suspend (speciesName: String, observedAtNanos: Long) ->
        Pair<List<Move>, List<ArticleId>>?)? = null,
    private val recordedGameMaster: GameMasterIdentity? = null,
) {
    private val activeSpeciesHistory = ArrayDeque<RealityArticle>()
    private var knownSpeciesNames: Set<String>? = null
    private data class Spend(val side: ActivePokemonSide, val species: String, val move: String, val at: Long,
                             val inferredClippedPrefix: Boolean = false)
    private val recentSpends = ArrayDeque<Spend>()
    private val controlEvidence = ArrayDeque<RealityArticle>()
    private val pendingAnnouncements = ArrayDeque<RealityArticle>()
    private val speciesByReading = linkedMapOf<String, String?>()
    private val pokemonByName = mutableMapOf<String, Pokemon?>()
    private val faintHistory = FaintedCombatants(onRebuild, faintHistoryCache)
    private val clippedEvidence = ClippedChargeAnnouncementEvidence()
    private val clippedFormKnowledge = PokemonFormKnowledge(pokemonKnowledge)

    /** Raw player badges are independent evidence even when only the resolved
     * form/slot projection may own a normal charged-move spend. */
    internal fun observeNativePlayerIdentity(article: RealityArticle) {
        if (recordedGameMaster != null) clippedEvidence.observe(article)
    }

    suspend fun accept(
        article: RealityArticle,
        rosterSideForSpecies: (String) -> ActivePokemonSide?
    ): ChargedMoveAnnouncementDerivation? =
        acceptPending(article, { name, _ -> rosterSideForSpecies(name)?.let { it to emptyList() } }, oneOnly = true).singleOrNull()

    /** One late badge or form reading may complete several distinct earlier exchanges.
     * Emit them now with their own source clocks, even if this is the last receipt. */
    internal suspend fun acceptAll(
        article: RealityArticle,
        rosterSideForSpecies: (String, Long) -> Pair<ActivePokemonSide, List<ArticleId>>?
    ): List<ChargedMoveAnnouncementDerivation> =
        acceptPending(article, rosterSideForSpecies, oneOnly = false)

    private suspend fun acceptPending(
        article: RealityArticle,
        rosterSideForSpecies: (String, Long) -> Pair<ActivePokemonSide, List<ArticleId>>?,
        oneOnly: Boolean,
    ): List<ChargedMoveAnnouncementDerivation> {
        faintHistory.observe(article)
        if (article.payload == com.example.overdex.battle.custody.ObservationRestartedByUser ||
            article.payload == com.example.overdex.battle.custody.ScreenIgnoredByUser) {
            activeSpeciesHistory.clear()
            controlEvidence.clear()
            pendingAnnouncements.clear()
            recentSpends.clear()
            clippedEvidence.clear()
            return emptyList()
        }
        if (recordedGameMaster != null) clippedEvidence.observe(article)
        val lateLinkedSource = recordedGameMaster != null &&
            clippedEvidence.relatedSourceArrived(article, pendingAnnouncements)
        val updatesControls = article.payload is PlayerChargeButtonTouchWitnessed || article.payload is PlayerChargeMoveLabelRead ||
            article.payload is GetReadyWitnessed || article.payload is AttackIncoming || article.payload is ActivePokemonFaintedWitnessed
        val isAnnouncement = article.sourceId.id == ANNOUNCEMENT_SOURCE && article.payload is RawTestimony
        val retryPending = pendingAnnouncements.isNotEmpty() &&
            (article.payload is PlayerTeamRosterSlotWitnessed || article.payload is PlayerTeamSlotConfigured ||
                article.payload is PlayerTeamRosterConfirmation || article.payload is ChargeMoveUsedAnnounced ||
                article.payload is MatchStarted ||
                article.payload is ActiveHpBarDamageTickMeasured ||
                (opponentReferenceAt != null && (article.payload as? ActivePokemonTypesWitnessed)?.side == ActivePokemonSide.OPPONENT))
        if (!updatesControls && !isAnnouncement && article.payload !is ActivePokemonSpeciesWitnessed && !retryPending && !lateLinkedSource) return emptyList()
        (article.payload as? ActivePokemonSpeciesWitnessed)?.let {
            if (it.appearanceStartedAtNanos != null) activeSpeciesHistory.removeAll { previous ->
                (previous.payload as? ActivePokemonSpeciesWitnessed)?.side == it.side &&
                    previous.monotonicTimeNanos == it.appearanceStartedAtNanos
            }
            activeSpeciesHistory.addLast(article)
        }
        if (updatesControls) {
            controlEvidence.addLast(article)
            while (controlEvidence.size > 512) controlEvidence.removeFirst()
        }
        if (isAnnouncement) {
            val text = (article.payload as RawTestimony).data as? String ?: return emptyList()
            if (article.monotonicTimeNanos == null || matchAnnouncement(text) == null) return emptyList()
            pendingAnnouncements.addLast(article)
        }
        // Only references to the match's banner articles remain pending. Newer
        // OCR attempts must not evict an unresolved exchange or extend capture.
        if (pendingAnnouncements.isEmpty()) return emptyList()
        val resolved = mutableListOf<ChargedMoveAnnouncementDerivation>()
        // Repeated native clipping is narrowly useful for the earlier, typed
        // exchange. Try the new literal reading first, then only nearby raw
        // readings which already own a source-linked typed Used cue.
        val candidates = if (isAnnouncement) {
            listOf(article) + if (recordedGameMaster == null) emptyList() else pendingAnnouncements.filter {
                it.id != article.id && it.matchId == article.matchId &&
                    kotlin.math.abs(requireNotNull(it.monotonicTimeNanos) -
                        requireNotNull(article.monotonicTimeNanos)) <= CLIPPED_REPEAT_WINDOW_NANOS &&
                    clippedEvidence.hasTypedCue(it)
            }.sortedBy { it.monotonicTimeNanos }
        } else pendingAnnouncements.sortedBy { it.monotonicTimeNanos }
        for (pending in candidates) {
            if (battleUnderwayAt?.invoke(pending.monotonicTimeNanos) == false) continue
            val result = resolveAnnouncement(pending, rosterSideForSpecies) ?: continue
            pendingAnnouncements.remove(pending)
            resolved.add(result)
            if (oneOnly) break
        }
        return resolved
    }

    private suspend fun resolveAnnouncement(
        article: RealityArticle,
        rosterSideForSpecies: (String, Long) -> Pair<ActivePokemonSide, List<ArticleId>>?
    ): ChargedMoveAnnouncementDerivation? {
        val text = ((article.payload as? RawTestimony)?.data as? String)?.trim() ?: return null
        val match = matchAnnouncement(text) ?: return null
        val at = article.monotonicTimeNanos ?: return null
        val activeAtUse = activeSpeciesHistory.filter { (it.monotonicTimeNanos ?: Long.MAX_VALUE) <= at }
            .groupBy { (it.payload as ActivePokemonSpeciesWitnessed).side }
            .mapValues { (_, appearances) -> appearances.maxBy { it.monotonicTimeNanos!! } }
        val activeSpeciesBySide = activeAtUse.mapValues { (_, appearance) ->
            (appearance.payload as ActivePokemonSpeciesWitnessed).speciesName
        }
        // A delayed icon read can resolve a previously seen banner. Consult
        // the original appearance on every retry, never the current HUD slot
        // or a form cached under the bare species name.
        var opponentReference: Pair<List<Move>, List<ArticleId>>? = null
        suspend fun activeMoves(side: ActivePokemonSide, active: Pokemon): List<Move>? {
            if (side != ActivePokemonSide.OPPONENT) return active.chargedMoves
            val name = activeSpeciesBySide[side] ?: return active.chargedMoves
            val reference = opponentReferenceAt?.invoke(name, at) ?: return active.chargedMoves
            if (reference.first.isEmpty() || reference.second.isEmpty()) return null
            opponentReference = reference
            return reference.first
        }
        val performerText = match.groupValues[1]
        val performerKey = normalize(performerText)
        val speciesName = if (speciesByReading.containsKey(performerKey)) speciesByReading[performerKey] else {
            SpeciesTextResolver.resolve(performerText, knownSpeciesNames ?: pokemonKnowledge.getAllSpeciesNames()
                .also { knownSpeciesNames = it }).also {
                speciesByReading[performerKey] = it
                if (speciesByReading.size > 64) speciesByReading.remove(speciesByReading.keys.first())
            }
        }
        var moveName = normalize(match.groupValues[2])
        val pokemon: Pokemon
        val move: Move
        val side: ActivePokemonSide
        val supportingIds: List<ArticleId>
        val basis: String
        var inferredClippedPrefix = false
        val card = selectedCardForNickname?.invoke(performerText, at)
        if (card != null && (knownSpeciesNames.orEmpty().none { it.equals(performerText, true) })) {
            val member = card.payload as com.example.overdex.battle.custody.PlayerTeamSlotConfigured
            side = ActivePokemonSide.PLAYER
            val player = activeSpeciesBySide[side]
            if ((player != null && !member.speciesName.equals(player, true)) ||
                member.speciesName.equals(activeSpeciesBySide[ActivePokemonSide.OPPONENT], true)) return null
            pokemon = pokemon(member.speciesName) ?: return null
            val name = LegalChargedMoveTextResolver.namedAnnouncementReading(match.groupValues[2], pokemon.chargedMoves)
            val equipped = member.chargedMoveNames.singleOrNull {
                it.equals(name.trim(), true)
            } ?: return null
            move = pokemon.chargedMoves.singleOrNull { it.name.equals(equipped, true) } ?: return null
            supportingIds = listOfNotNull(card.id, activeAtUse[side]?.id)
            basis = "ANNOUNCED_MOVE_AND_CONFIRMED_PLAYER_CARD_NICKNAME"
        } else if (speciesName != null) {
            // GO's announcement uses the bare species label. Side selection
            // compares that label; the selected appearance supplies the form's
            // legal movepool. A mirror's player roster never supplies its opponent.
            val activeSides = activeSpeciesBySide.filterValues {
                com.example.overdex.battle.observation.TeamRosterSpeciesAttributor.speciesKey(it) ==
                    com.example.overdex.battle.observation.TeamRosterSpeciesAttributor.speciesKey(speciesName)
            }.keys
            val namedSide = activeSides.singleOrNull()
            val namedMoves = namedSide?.let {
                val name = activeSpeciesBySide.getValue(it)
                val moves = activeMoves(it, pokemon(name) ?: return null) ?: return null
                if (performerKey == normalize(name)) {
                    moveName = normalize(LegalChargedMoveTextResolver.namedAnnouncementReading(match.groupValues[2], moves))
                }
                moves
            }
            val selection = if (ActivePokemonSide.PLAYER in activeSides) {
                val player = pokemon(activeSpeciesBySide.getValue(ActivePokemonSide.PLAYER)) ?: return null
                selectedPlayerMove(player, moveName, at, requireReady = activeSides.size > 1)
            } else null
            val roster = if (activeSides.isEmpty()) rosterSideForSpecies(speciesName, at) else null
            side = when {
                activeSides.size == 1 -> activeSides.single()
                selection != null -> ActivePokemonSide.PLAYER
                activeSides.isNotEmpty() -> null // Mirrors still need independent direction evidence.
                else -> roster?.first
            } ?: return null
            // A roster can locate the trainer, but a different active species
            // must not spend energy for the named performer during a handoff.
            if (activeSides.isEmpty() && activeSpeciesBySide[side] != null) return null
            pokemon = pokemon(activeSpeciesBySide[side] ?: speciesName) ?: return null
            val exact = LegalChargedMoveTextResolver.bestMatches(moveName, namedMoves ?: pokemon.chargedMoves).singleOrNull()?.move
            // No global prefix relaxation: only a natively clipped, repeated,
            // side-owned announcement with independent charge phase and pinned
            // exhaustive reference may establish the missing move name.
            val completed = if (exact == null && selection == null && activeSides.size == 1)
                activeAtUse[side]?.let { actor -> completeClippedMove(article, side, actor,
                    namedMoves ?: pokemon.chargedMoves) } else null
            move = exact ?: selection?.move ?: completed?.move ?: return null
            if (completed != null) {
                inferredClippedPrefix = true
                supportingIds = completed.ids
                basis = "INFERRED_CLIPPED_ANNOUNCEMENT_UNIQUE_LEGAL_PREFIX_AND_CHARGE_PHASE"
            } else if (exact == null || activeSides.size > 1) {
                supportingIds = selection?.ids ?: return null
                basis = "ANNOUNCEMENT_AND_PLAYER_BUTTON_LABEL_AND_VISIBLE_TOUCH"
            } else {
                supportingIds = roster?.second ?: listOfNotNull(activeAtUse[side]?.id)
                basis = "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST"
            }
        } else {
            // Pokémon GO shows player nicknames here. The observed move can resolve
            // the performer only when BOTH active combatants are known and exactly
            // one can use it. A missing opponent is not proof it cannot use the move.
            if (activeSpeciesBySide.keys != ActivePokemonSide.entries.toSet()) return null
            val candidates = mutableListOf<Triple<ActivePokemonSide, Pokemon, LegalChargedMoveTextResolver.Match>>()
            for ((activeSide, name) in activeSpeciesBySide) {
                val active = pokemon(name) ?: return null
                val moves = activeMoves(activeSide, active) ?: return null
                LegalChargedMoveTextResolver.bestMatches(moveName, moves).forEach {
                    candidates += Triple(activeSide, active, it)
                }
            }
            val bestRank = candidates.minOfOrNull { it.third.repairRank } ?: return null
            val candidate = candidates.filter { it.third.repairRank == bestRank }.singleOrNull() ?: return null
            side = candidate.first; pokemon = candidate.second; move = candidate.third.move
            supportingIds = activeAtUse.values.map { it.id }
            basis = "ANNOUNCED_CHARGED_MOVE_AND_UNIQUE_ACTIVE_MOVEPOOL"
        }
        if (side == ActivePokemonSide.OPPONENT) opponentReference?.first?.let { moves ->
            // Text recognition groups equal labels. A label still cannot
            // choose between distinct mechanical definitions.
            if (moves.filter { normalize(it.name) == normalize(move.name) }.distinct().size != 1) return null
        }
        // OCR can publish the same on-screen announcement with and without
        // punctuation. Preserve both raw readings, but debit this use only once.
        val spend = Spend(side, normalize(pokemon.name), normalize(move.name), at, inferredClippedPrefix)
        if (recentSpends.any {
                it.side == spend.side && it.species == spend.species &&
                    (it.move == spend.move || it.inferredClippedPrefix || spend.inferredClippedPrefix) &&
                    kotlin.math.abs(it.at - at) <= ANNOUNCEMENT_EPISODE_NANOS
            }) {
            // This reading already has an episode. Keep its raw testimony
            // but stop re-resolving it on every later type or HP update.
            pendingAnnouncements.remove(article)
            return null
        }
        recentSpends.addLast(spend)
        return ChargedMoveAnnouncementDerivation(
            payload = ChargedMoveEnergySpent(
                side = side,
                speciesName = pokemon.name,
                moveName = move.name,
                energyCost = move.energy,
                basis = basis + if (inferredClippedPrefix || basis.contains("VISIBLE_TOUCH")) "" else {
                    LegalChargedMoveTextResolver.bestMatches(moveName, listOf(move))
                        .singleOrNull()?.repairBasis?.let { "_$it" }.orEmpty()
                }
            ),
            predecessorIds = (listOf(article.id) + supportingIds + opponentReference?.second.orEmpty()).distinct(),
            observedArticle = article
        )
    }

    private data class ClippedCompletion(val move: Move, val ids: List<ArticleId>)

    private suspend fun completeClippedMove(
        article: RealityArticle,
        side: ActivePokemonSide,
        actor: RealityArticle,
        activeLegalMoves: List<Move>,
    ): ClippedCompletion? {
        val pinned = recordedGameMaster ?: return null
        val proofs = clippedEvidence.proofs(article, side, actor, activeSpeciesHistory, controlEvidence)
        if (proofs.isEmpty()) return null
        val identity = actor.payload as ActivePokemonSpeciesWitnessed
        val pool = clippedFormKnowledge.forObservedName(identity.speciesName, identity.speciesId)
        // Bare badges can denote multiple forms. Do not autocomplete from
        // a partial projection, a stale/unpinned catalogue, or a pool missing
        // an extra charged definition. All alternatives count, even if the
        // currently displayed move list narrows them.
        if (!pool.chargedMoveCandidates.complete || pool.pokemon.any { pokemon ->
                val reference = pokemon?.movePool
                reference == null || reference.catalogue != pinned || reference.forms.any {
                    !it.extraChargedMoves.isNullOrEmpty()
                }
            }) return null
        val completeMoves = pool.chargedMoves
        if (completeMoves.isEmpty()) return null
        val candidates = proofs.mapNotNull { proof ->
            val moves = completeMoves.distinct().filter { move ->
                MoveTextAliases.normalizedNames(move.name).any { it.startsWith(proof.prefix) }
            }
            val candidate = moves.singleOrNull()?.takeIf { move -> !move.isFast &&
                move.energy in 1..100 && move.moveId != null &&
                MoveTextAliases.normalizedNames(move.name).any { it.startsWith(proof.prefix) && it != proof.prefix } &&
                activeLegalMoves.any { it == move } } ?: return@mapNotNull null
            ClippedCompletion(candidate, proof.ids)
        }
        val move = candidates.map { it.move }.distinct().singleOrNull() ?: return null
        return ClippedCompletion(move, candidates.first { it.move == move }.ids)
    }

    private fun normalize(value: String): String = SpeciesOcrTypography.normalizeLabel(value)

    /** OCR line breaks and a missing gap after "used" are formatting, not a new move. */
    private fun matchAnnouncement(text: String): MatchResult? {
        val line = text.trim().replace(ANNOUNCEMENT_WHITESPACE, " ")
        return USED_MOVE_PATTERN.matchEntire(line) ?: COMPACT_USED_MOVE_PATTERN.matchEntire(line)
    }

    /** Contact updates must not turn one unresolved announcement into repeated Room queries. */
    private suspend fun pokemon(name: String): Pokemon? {
        if (!pokemonByName.containsKey(name)) pokemonByName[name] = pokemonKnowledge.getPokemonByName(name)
        return pokemonByName[name]
    }

    private data class Selection(val move: Move, val ids: List<ArticleId>)

    /**
     * A contact is intent only. A visible used-move announcement is still
     * required before spending energy or animating a completed charge move.
     */
    private fun selectedPlayerMove(pokemon: Pokemon, reading: String, at: Long, requireReady: Boolean): Selection? {
        if (reading.length < 3) return null
        val lastSpend = recentSpends.filter { it.side == ActivePokemonSide.PLAYER && it.at < at - ANNOUNCEMENT_EPISODE_NANOS }
            .maxOfOrNull { it.at } ?: Long.MIN_VALUE
        val contacts = controlEvidence.filter { it.payload is PlayerChargeButtonTouchWitnessed &&
            it.monotonicTimeNanos?.let { time -> time in (at - 15_000_000_000L)..at && time > lastSpend } == true }
            .sortedByDescending { it.monotonicTimeNanos }
        for (contact in contacts) {
            val contactAt = contact.monotonicTimeNanos!!
            val touch = contact.payload as PlayerChargeButtonTouchWitnessed
            val active = activeSpeciesHistory.filter { (it.payload as ActivePokemonSpeciesWitnessed).side == ActivePokemonSide.PLAYER &&
                (it.monotonicTimeNanos ?: Long.MAX_VALUE) <= contactAt }.maxByOrNull { it.monotonicTimeNanos!! }
                ?: continue
            if (normalize((active.payload as ActivePokemonSpeciesWitnessed).speciesName) != normalize(pokemon.name)) continue
            if (activeSpeciesHistory.any { appearance ->
                    val value = appearance.payload as ActivePokemonSpeciesWitnessed
                    value.side == ActivePokemonSide.PLAYER && normalize(value.speciesName) != normalize(pokemon.name) &&
                        appearance.monotonicTimeNanos?.let { it in contactAt..at } == true
                }) continue
            if (controlEvidence.any { evidence ->
                    val faint = evidence.payload as? ActivePokemonFaintedWitnessed
                    faint?.side == ActivePokemonSide.PLAYER && evidence.monotonicTimeNanos?.let {
                        it in contactAt..at && (!com.example.overdex.battle.inference.isRevisableVisualFaint(faint.basis) || faintHistory.supports(faint, it))
                    } == true
                }) continue
            val labelArticle = controlEvidence.filter {
                (it.payload as? PlayerChargeMoveLabelRead)?.slot == touch.slot &&
                    it.monotonicTimeNanos?.let { t -> t in (contactAt - 2_000_000_000L)..contactAt } == true
            }.maxByOrNull { it.monotonicTimeNanos!! } ?: continue
            // The latest blank/ambiguous read deliberately blocks stale labels during QTE.
            val label = labelArticle.payload as PlayerChargeMoveLabelRead
            val labelMatches = pokemon.chargedMoves.filter { MoveTextAliases.matchesButtonLabel(label.text, it.name) }
            val move = when (labelMatches.size) {
                1 -> labelMatches.single()
                0 -> LegalChargedMoveTextResolver.bestMatches(normalize(MoveTextAliases.buttonLabelText(label.text)), pokemon.chargedMoves).singleOrNull()?.move
                else -> null
            } ?: continue
            if (MoveTextAliases.normalizedNames(move.name).none { reading == it || it.startsWith(reading) } &&
                LegalChargedMoveTextResolver.bestMatches(reading, listOf(move)).isEmpty()) continue
            val ready = controlEvidence.filter { it.payload is GetReadyWitnessed &&
                it.monotonicTimeNanos?.let { t -> t in contactAt..minOf(at, contactAt + 2_000_000_000L) } == true
            }.minByOrNull { it.monotonicTimeNanos!! }
            if (requireReady && ready == null) continue
            if (requireReady && controlEvidence.any { it.payload is AttackIncoming &&
                    it.monotonicTimeNanos?.let { t -> t in contactAt..at } == true }) continue
            return Selection(move, listOf(active.id, contact.id, labelArticle.id) + listOfNotNull(ready?.id))
        }
        return null
    }

    private companion object {
        const val ANNOUNCEMENT_SOURCE = "ANNOUNCEMENT_WITNESS"
        const val ANNOUNCEMENT_EPISODE_NANOS = 4_000_000_000L
        const val CLIPPED_REPEAT_WINDOW_NANOS = 1_500_000_000L
        val ANNOUNCEMENT_WHITESPACE = Regex("\\s+")
        val USED_MOVE_PATTERN = Regex("^\\s*(?:(.+?)\\s+)?used\\s*(.+?)[!.]*\\s*$", RegexOption.IGNORE_CASE)
        // Some small crops lose both word gaps: the October 13 record read "salusedDischargo".
        val COMPACT_USED_MOVE_PATTERN = Regex("^\\s*(\\p{L}{2,24})used([\\p{L}\\p{N}|$@€!]{6,})[!.]*\\s*$", RegexOption.IGNORE_CASE)
    }
}
