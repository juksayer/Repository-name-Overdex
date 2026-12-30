package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.FastMoveEnergyDerived
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.custody.FastMoveUseObserved
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.PokemonFormKnowledge
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.model.Move
import java.util.EnumMap

internal const val CANONICAL_USE_ENERGY = "CANONICAL_USE_REFERENCE_ENERGY_DURATION_BOUNDED"

data class FastMoveEnergyDerivation(
    val payload: FastMoveEnergyDerived,
    val predecessorIds: List<ArticleId>,
    val confidence: Float,
    /** The canonical observed use whose battlefield time this energy belongs to. */
    val observedArticle: RealityArticle
)

/**
 * Joins one canonical Fast Move use to the current move identity and Reference
 * Knowledge. Cadence measurements never count uses here, so several witnesses
 * describing one hit cannot generate duplicate energy.
 */
class FastMoveEnergyInference(
    pokemonKnowledge: PokemonKnowledge,
    private val opponentFormReferences: PokemonFormKnowledge = PokemonFormKnowledge(pokemonKnowledge),
    private val onRebuild: ((String, Int) -> Unit)? = null,
    private val faintHistoryCache: FaintHistoryCache? = null,
) {
    private data class Identity(
        val article: RealityArticle,
        val payload: FastMoveIdentified,
        val definition: Move,
        val appearanceStart: Long?,
        val referenceDurationNanos: Long,
    )

    private var playerRosterConfirmedAt: Long? = null
    private val activeSpecies = EnumMap<ActivePokemonSide, String>(ActivePokemonSide::class.java)
    private val fainted = FaintedCombatants(onRebuild, faintHistoryCache)
    private val identities = EnumMap<ActivePokemonSide, Identity>(ActivePokemonSide::class.java)
    private val pendingUses = EnumMap<ActivePokemonSide, MutableList<RealityArticle>>(ActivePokemonSide::class.java)
    private val attributedUseIds = mutableSetOf<String>()
    private val timingRejectedUseIds = mutableSetOf<String>()
    private val timing = FastMoveEnergyTiming()
    private val appearanceStarts = EnumMap<ActivePokemonSide, Long>(ActivePokemonSide::class.java)
    // A returning Pokémon must establish its own identity. Keep prior definitions
    // available only for late uses from their original appearance.
    private val learnedIdentities = mutableMapOf<Pair<ActivePokemonSide, Long?>, Identity>()
    private val playerAppearances = java.util.TreeMap<Long, ActivePokemonSpeciesWitnessed>()
    private val speciesHistory = EnumMap<ActivePokemonSide, java.util.TreeMap<Long, String>>(ActivePokemonSide::class.java)

    suspend fun accept(article: RealityArticle): List<FastMoveEnergyDerivation> = accept(article, null)

    internal suspend fun accept(
        article: RealityArticle,
        cadence: FastMoveCadenceDerivation?,
    ): List<FastMoveEnergyDerivation> {
        val recoveredIdentities = fainted.observe(article)
        timing.reconcileHpFaints(fainted.hpFaintTimes())
        val recovered = recoveredIdentities.flatMap { acceptEvidence(it) }
        val faint = article.payload as? ActivePokemonFaintedWitnessed
        if (faint != null && !fainted.supports(faint, article.monotonicTimeNanos ?: Long.MIN_VALUE))
            return recovered
        return recovered + acceptEvidence(article, cadence)
    }

    private suspend fun acceptEvidence(
        article: RealityArticle,
        cadence: FastMoveCadenceDerivation? = null,
    ): List<FastMoveEnergyDerivation> {
        timing.observe(article)
        when (val payload = article.payload) {
            is com.example.overdex.battle.custody.PlayerTeamRosterConfirmation -> {
                val at = article.monotonicTimeNanos ?: return emptyList()
                if (payload.confirmed && (playerRosterConfirmedAt == null || at > playerRosterConfirmedAt!!)) {
                    playerRosterConfirmedAt = at
                    identities.remove(ActivePokemonSide.PLAYER)
                    activeSpecies.remove(ActivePokemonSide.PLAYER)
                    learnedIdentities.keys.removeAll { it.first == ActivePokemonSide.PLAYER }
                    pendingUses.remove(ActivePokemonSide.PLAYER)
                    playerAppearances.clear()
                    speciesHistory.remove(ActivePokemonSide.PLAYER)
                    appearanceStarts[ActivePokemonSide.PLAYER] = at
                    timing.appearanceStarted(ActivePokemonSide.PLAYER, at)
                }
                return emptyList()
            }
            is ActivePokemonFaintedWitnessed -> {
                val active = activeSpecies[payload.side]
                val at = article.monotonicTimeNanos ?: Long.MIN_VALUE
                val currentStart = appearanceStarts[payload.side] ?: Long.MIN_VALUE
                val closesCurrent = at >= currentStart &&
                    (payload.speciesName == null || active == null || normalize(payload.speciesName) == normalize(active))
                val historicalSpecies = speciesHistory[payload.side]?.floorEntry(at)?.value
                val closesHistorical = at < currentStart && historicalSpecies != null &&
                    (payload.speciesName == null || normalize(payload.speciesName) == normalize(historicalSpecies))
                if ((closesCurrent || closesHistorical) && !com.example.overdex.battle.inference.isRevisableVisualFaint(payload.basis))
                    timing.fainted(payload.side, at)
                if (closesCurrent) {
                    identities.remove(payload.side)
                    activeSpecies.remove(payload.side)
                    appearanceStarts[payload.side] = at
                }
                return emptyList()
            }
            is SpeciesCheckMeasured -> if (
                payload.status == "OPENED" && payload.reason in setOf("ENTRY", "EMPTY_HP", "FAINT", "SWITCH") &&
                activeSpecies[payload.side] == null &&
                payload.triggerMonotonicNanos > (appearanceStarts[payload.side] ?: Long.MIN_VALUE)
            ) {
                identities.remove(payload.side)
                activeSpecies.remove(payload.side)
                // A later identity may still resolve named uses from the departed
                // combatant. Keep those uses; an entry only closes unsided context.
                appearanceStarts[payload.side] = payload.triggerMonotonicNanos
                return emptyList()
            }

            is ActivePokemonSpeciesWitnessed -> {
                if (payload.side == ActivePokemonSide.PLAYER && playerRosterConfirmedAt?.let {
                        (article.monotonicTimeNanos ?: Long.MIN_VALUE) <= it } == true) return emptyList()
                if (payload.side == ActivePokemonSide.PLAYER && payload.appearanceStartedAtNanos != null)
                    playerAppearances[payload.appearanceStartedAtNanos] = payload
                var appearanceBoundaryRecorded = false
                payload.appearanceStartedAtNanos?.let { boundary ->
                    // A delayed historical appearance still constrains its own
                    // uses even when it must not replace the current combatant.
                    if (!fainted.at(payload.side, payload.speciesName, boundary)) {
                        timing.appearanceStarted(payload.side, boundary)
                        appearanceBoundaryRecorded = true
                        speciesHistory.getOrPut(payload.side) { java.util.TreeMap() }[boundary] = payload.speciesName
                    }
                }
                if (fainted.contains(payload.side, payload.speciesName))
                    return if (appearanceBoundaryRecorded) retryPendingUses() else emptyList()
                if (activeSpecies[payload.side]?.let(::normalize) != normalize(payload.speciesName) ||
                    (payload.appearanceStartedAtNanos != null && payload.appearanceStartedAtNanos != appearanceStarts[payload.side])) {
                    val at = article.monotonicTimeNanos ?: Long.MIN_VALUE
                    if ((payload.appearanceStartedAtNanos ?: at) < (appearanceStarts[payload.side] ?: Long.MIN_VALUE))
                        return if (appearanceBoundaryRecorded) retryPendingUses() else emptyList()
                    if (activeSpecies.containsKey(payload.side) || payload.appearanceStartedAtNanos != null ||
                        appearanceStarts.containsKey(payload.side)) {
                        val boundary = payload.appearanceStartedAtNanos ?: at
                        appearanceStarts[payload.side] = boundary
                        timing.appearanceStarted(payload.side, boundary)
                        appearanceBoundaryRecorded = true
                    }
                    activeSpecies[payload.side] = payload.speciesName
                    val start = payload.appearanceStartedAtNanos ?: at
                    speciesHistory.getOrPut(payload.side) { java.util.TreeMap() }[start] = payload.speciesName
                    // Reconfirming the initial badge with its explicit start must
                    // not clear a move established for that very same appearance.
                    val current = identities[payload.side]
                    if (current != null && (current.appearanceStart != start ||
                            normalize(current.payload.speciesName) != normalize(payload.speciesName)))
                        identities.remove(payload.side)
                }
                // A replacement closes the vacancy for both attackers. Retry
                // only already-witnessed uses, at their original source times.
                return if (appearanceBoundaryRecorded) retryPendingUses() else emptyList()
            }

            is FastMoveIdentified -> {
                val at = article.monotonicTimeNanos ?: return emptyList()
                if (payload.side == ActivePokemonSide.PLAYER && playerRosterConfirmedAt?.let { at <= it } == true)
                    return emptyList()
                val appearance = appearanceAt(payload.side, at)
                if (appearance != null && normalize(appearance.value) != normalize(payload.speciesName))
                    return emptyList()
                val key = payload.side to appearance?.key
                // A single cadence source (and especially a higher-energy tie
                // break) is useful as a live HUD hypothesis, not yet an exact
                // energy identity. Preserve it on the Timeline and wait for a
                // second source, unique reference pool, configured player move,
                // or uniquely resolving effectiveness text.
                val move = if (fastMoveIdentitySupportsEnergy(payload.basis))
                    resolveDefinition(payload, cadence) else null
                val turns = move?.turns
                if (move == null || !move.isFast || move.energy <= 0 || turns == null || turns <= 0) {
                    learnedIdentities.remove(key)
                    if (identities[payload.side]?.appearanceStart == appearance?.key)
                        identities.remove(payload.side)
                    return emptyList()
                }
                val identity = Identity(article, payload, move, appearance?.key, turns.toLong() * 500_000_000L)
                learnedIdentities[key] = identity
                val active = activeSpecies[payload.side]
                if (!fainted.contains(payload.side, payload.speciesName) &&
                    at >= (appearanceStarts[payload.side] ?: Long.MIN_VALUE) &&
                    (active == null || normalize(active) == normalize(payload.speciesName))) {
                    identities[payload.side] = identity
                }
                val waiting = pendingUses[payload.side] ?: return emptyList()
                val resolved = waiting.sortedBy { it.monotonicTimeNanos ?: Long.MAX_VALUE }.mapNotNull { useArticle ->
                    val use = useArticle.payload as FastMoveUseObserved
                    // Unknown older uses cannot inherit a replacement's species.
                    if (use.attackerSpeciesName == null &&
                        (useArticle.monotonicTimeNanos ?: Long.MIN_VALUE) <
                        (appearanceStarts[payload.side] ?: Long.MIN_VALUE)
                    ) null else derive(useArticle, identity)
                }
                val resolvedIds = resolved.map { it.observedArticle.id }.toSet()
                waiting.removeAll { it.id in resolvedIds ||
                    (it.payload as FastMoveUseObserved).useId in timingRejectedUseIds }
                return resolved
            }

            is FastMoveUseObserved -> {
                if (payload.attackingSide == ActivePokemonSide.PLAYER && playerRosterConfirmedAt?.let {
                        (article.monotonicTimeNanos ?: Long.MIN_VALUE) <= it } == true) return emptyList()
                // Charge-button shade can advance through several visual steps
                // during one move, and also changes during the countdown. It is
                // supporting evidence, not a trustworthy one-use counter by
                // itself. Exact energy requires a battlefield hit/use witness.
                if (!FastMoveUseEvidence.establishesUse(payload.evidenceKinds)) return emptyList()
                if (!attributedUseIds.add(payload.useId)) return emptyList()
                val identity = identityForUse(article)
                val derived = identity?.let { derive(article, it) }
                if (derived != null) return listOf(derived)
                if (payload.useId !in timingRejectedUseIds)
                    pendingUses.getOrPut(payload.attackingSide) { mutableListOf() } += article
                return emptyList()
            }

            else -> return emptyList()
        }
        return emptyList()
    }

    private suspend fun resolveDefinition(
        payload: FastMoveIdentified,
        cadence: FastMoveCadenceDerivation?,
    ): Move? {
        // Live cadence has already resolved the definition against the applicable
        // pool and evidence. Never round-trip that decision through a display name.
        if (cadence != null) return cadence.definition.takeIf {
            cadence.payload == payload && it.name == payload.moveName
        }

        // Standalone label-only articles have no mechanical key. Both sides need
        // a complete pool and a single definition across all compatible forms.
        val name = normalize(payload.moveName)
        if (name.isEmpty()) return null
        val pool = opponentFormReferences.forObservedName(payload.speciesName).fastMoveCandidates
        if (!pool.complete) return null
        val unique = pool.moves.singleOrNull { normalize(it.name) == name } ?: return null
        // The duration is historical evidence, not a reason to choose among
        // same-name definitions. It can only veto an otherwise unique match.
        return unique.takeIf { move ->
            val turns = move.turns ?: return@takeIf false
            turns > 0 && turns.toLong() * 500_000_000L == payload.moveDurationNanos
        }
    }

    private fun appearanceAt(side: ActivePokemonSide, at: Long): Map.Entry<Long, String>? {
        val history = speciesHistory[side] ?: return null
        // The first readable badge can follow the first use. Only with no
        // established boundary can it identify an earlier observation.
        return history.floorEntry(at) ?: if (side !in appearanceStarts) history.firstEntry() else null
    }

    private fun identityForUse(article: RealityArticle): Identity? {
        val use = article.payload as FastMoveUseObserved
        val historical = (article.monotonicTimeNanos ?: Long.MAX_VALUE) <
            (appearanceStarts[use.attackingSide] ?: Long.MIN_VALUE)
        if (!historical) return identities[use.attackingSide]
        if (use.attackerSpeciesName == null) return null
        val start = speciesHistory[use.attackingSide]?.floorKey(article.monotonicTimeNanos ?: return null)
        return learnedIdentities[use.attackingSide to start]
    }

    private fun retryPendingUses(): List<FastMoveEnergyDerivation> {
        val resolved = pendingUses.values.flatten()
            .sortedBy { it.monotonicTimeNanos ?: Long.MAX_VALUE }
            .mapNotNull { useArticle -> identityForUse(useArticle)?.let { derive(useArticle, it) } }
        val resolvedIds = resolved.map { it.observedArticle.id }.toSet()
        pendingUses.values.forEach { waiting ->
            waiting.removeAll { it.id in resolvedIds ||
                (it.payload as FastMoveUseObserved).useId in timingRejectedUseIds }
        }
        return resolved
    }

    private fun derive(useArticle: RealityArticle, identity: Identity): FastMoveEnergyDerivation? {
        val use = useArticle.payload as? FastMoveUseObserved ?: return null
        if (use.useId in timingRejectedUseIds) return null
        val observedAt = useArticle.monotonicTimeNanos ?: return null
        if (fainted.at(use.attackingSide, identity.payload.speciesName, observedAt)) return null
        if (use.attackingSide != identity.payload.side) return null
        val appearance = appearanceAt(use.attackingSide, observedAt)
        if (appearance?.key != identity.appearanceStart) return null
        if (appearance != null && normalize(appearance.value) != normalize(identity.payload.speciesName)) return null
        val resolvedPlayer = if (use.attackingSide == ActivePokemonSide.PLAYER)
            playerAppearances.floorEntry(observedAt)?.value else null
        if (resolvedPlayer?.playerTeamSlot != null &&
            normalize(resolvedPlayer.speciesName) != normalize(identity.payload.speciesName)) return null
        if (use.attackerSpeciesName != null && normalize(use.attackerSpeciesName) != normalize(identity.payload.speciesName)) {
            // A form read can refine an earlier bare name within this appearance.
            // It cannot replace an already-qualified name or cross a switch.
            if (appearance == null || '(' in use.attackerSpeciesName || '(' !in appearance.value ||
                TeamRosterSpeciesAttributor.speciesKey(use.attackerSpeciesName) !=
                TeamRosterSpeciesAttributor.speciesKey(appearance.value)) return null
        }
        var support = emptyList<ArticleId>()
        val reservation = timing.reserveDecision(use.attackingSide, observedAt, identity.referenceDurationNanos,
            useArticle) { support = it }
        when (reservation) {
            FastMoveEnergyTiming.ReservationDecision.RESERVED -> Unit
            FastMoveEnergyTiming.ReservationDecision.DEFERRED_UNKNOWN_FAINT_END -> return null
            FastMoveEnergyTiming.ReservationDecision.REJECTED -> {
                timingRejectedUseIds += use.useId
                return null
            }
        }
        return FastMoveEnergyDerivation(
            payload = FastMoveEnergyDerived(
                side = use.attackingSide,
                moveName = identity.payload.moveName,
                observedCompletedUses = 1,
                energyPerUse = identity.definition.energy,
                totalEnergyGenerated = identity.definition.energy,
                basis = CANONICAL_USE_ENERGY
            ),
            predecessorIds = listOf(useArticle.id, identity.article.id) + support,
            confidence = combineConfidence(useArticle.confidence, identity.article.confidence),
            observedArticle = useArticle
        )
    }

    private fun combineConfidence(use: Float?, identity: Float?): Float =
        ((use ?: DEFAULT_USE_CONFIDENCE) * (identity ?: DEFAULT_IDENTITY_CONFIDENCE))
            .coerceIn(0f, 1f)

    private fun normalize(value: String): String = value.uppercase().filter(Char::isLetterOrDigit)

    private companion object {
        const val DEFAULT_USE_CONFIDENCE = 0.75f
        const val DEFAULT_IDENTITY_CONFIDENCE = 0.70f
    }
}

internal fun fastMoveIdentitySupportsEnergy(basis: String): Boolean =
    !basis.contains("HIGHER_ENERGY_TIE_BREAK_ASSUMPTION") &&
        (basis.startsWith("CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES") ||
            basis.startsWith("ACTIVE_SPECIES_UNIQUE_FAST_MOVE_REFERENCE_KNOWLEDGE") ||
            basis.startsWith("AUDIO_REFERENCE_REPEATED_UNIQUE_LEGAL_SIDE") ||
            basis.contains("EFFECTIVENESS_TEXT") ||
            basis.contains("_CORROBORATED_BY_"))
