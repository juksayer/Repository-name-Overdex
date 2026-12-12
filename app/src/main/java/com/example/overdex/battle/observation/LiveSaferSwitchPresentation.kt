package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.forecast.PlayerBenchCells
import com.example.overdex.battle.forecast.SaferSwitchAvailability
import com.example.overdex.battle.forecast.SaferSwitchHint
import com.example.overdex.battle.forecast.SwitchBenchOption
import com.example.overdex.battle.forecast.saferSwitchHint
import com.example.overdex.battle.inference.TeamLossResolver
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.model.BattleMode
import com.example.overdex.model.Pokemon
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.data.PokemonFormReference

/** An advisory projection only. It never adds testimony or touches the game. */
internal class LiveSaferSwitchPresentation(private val knowledge: PokemonKnowledge) {
    private val availability = SaferSwitchAvailability()
    private val benchSprites = PlayerBenchSpriteCheck()
    private var start: Long? = null
    private var attempt = Long.MIN_VALUE
    private var ended = false
    private var player: Seen? = null
    private val playerAppearances = sortedMapOf<Long, String>()
    private var conflictingPlayerOrder = false
    private var opponent: Seen? = null
    private var blockedSince: Long? = null
    private var mode: BattleMode? = null
    private var modeConflict = false
    private val configured = mutableMapOf<Int, Seen>()
    private val roster = mutableMapOf<Int, MutableList<Seen>>()
    private var partyAt: Long? = null
    private var partyClosedAt: Long? = null
    private var rosterConfirmation: Pair<Long, PlayerTeamRosterConfirmation>? = null
    private var partyRescanAt = Long.MIN_VALUE
    private val fainted = mutableMapOf<String, Long>()
    private var balls: Pair<Int, Long>? = null
    private var requestedCountAt: Long? = null
    private var requestedPairFor: Long? = null
    private data class Seen(val name: String, val at: Long, val explicitSprite: Boolean = false) { val key get() = TeamLossResolver.speciesKey(name) }
    private val species = mutableMapOf<String, Pokemon>()

    fun battlefield(at: Long, visible: Boolean) = availability.observe(at, visible)

    // All non-frame inputs are collected on Match's serial publisher.
    fun observe(row: RealityArticle) {
        val at = row.monotonicTimeNanos ?: return
        if (at < attempt) return
        benchSprites.observe(row)
        when (val p = row.payload) {
            MatchStarted -> if (!ended && start == null) {
                start = at
                closeParty(at)
            }
            VsScreenWitnessed, is CountdownGlyphWitnessed -> closeParty(at)
            TeamSelectPartyWitnessed -> if (start?.let { at < it } != false && at >= partyRescanAt) {
                partyAt = maxOf(partyAt ?: Long.MIN_VALUE, at)
            }
            TeamSelectScanStartedByUser -> if (at > partyRescanAt && start?.let { at < it } != false) {
                partyRescanAt = at
                if (partyClosedAt?.let { it < at } == true) partyClosedAt = null
            }
            ObservationRestartedByUser, ScreenIgnoredByUser -> {
                attempt = at
                start = null; ended = false; player = null; opponent = null; blockedSince = null
                playerAppearances.clear(); conflictingPlayerOrder = false
                mode = null; modeConflict = false; balls = null; requestedCountAt = null; requestedPairFor = null
                fainted.clear(); roster.clear(); configured.clear(); availability.reset(); benchSprites.clear()
                partyAt = null; partyClosedAt = null; rosterConfirmation = null; partyRescanAt = Long.MIN_VALUE
            }
            is MatchEnded, is ObservationSessionStoppedByUser -> ended = true
            is RawTestimony -> if (row.sourceId.id == BattleModeWitness.SOURCE_ID && !row.evidenceReferences.isNullOrEmpty()) {
                val named = BattleMode.entries.firstOrNull { it.name == p.data && it != BattleMode.UNCLASSIFIED }
                if (named != null && (start?.let { at < it } != false)) {
                    if (mode != null && mode != named) modeConflict = true
                    mode = named
                }
            }
            is PlayerTeamSlotConfigured -> if (at >= (configured[p.slot]?.at ?: Long.MIN_VALUE))
                configured[p.slot] = Seen(p.speciesName, at)
            is PlayerTeamRosterSlotWitnessed -> if (start?.let { at < it } != false) {
                roster.getOrPut(p.slot, ::mutableListOf).add(Seen(p.speciesName, at, p.spriteVariant != null))
            }
            is PlayerTeamRosterConfirmation -> if (at >= (rosterConfirmation?.first ?: Long.MIN_VALUE)) {
                rosterConfirmation = at to p
            }
            is ActivePokemonSpeciesWitnessed -> if (isSideLocatedSpeciesSource(row.sourceId.id) ||
                row.sourceId.id == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && !row.evidenceReferences.isNullOrEmpty()) {
                val update = Seen(p.speciesName, at)
                if (p.side == ActivePokemonSide.PLAYER) {
                    val earlier = playerAppearances.putIfAbsent(at, update.key)
                    if (earlier != null && earlier != update.key) conflictingPlayerOrder = true
                    val previous = player
                    if (previous == null || at > previous.at) {
                        val lateFirst = previous == null && start?.let { at - it > 8_000_000_000L } == true
                        if (lateFirst || previous != null && previous.key != update.key) {
                            blockedSince = maxOf(blockedSince ?: Long.MIN_VALUE, at)
                        }
                        player = update
                    }
                } else if (at > (opponent?.at ?: Long.MIN_VALUE)) opponent = update
            }
            is ForcedReplacementPromptWitnessed -> blockedSince = maxOf(blockedSince ?: Long.MIN_VALUE, at)
            is ActivePokemonFaintedWitnessed -> if (p.side == ActivePokemonSide.PLAYER) {
                blockedSince = maxOf(blockedSince ?: Long.MIN_VALUE, at)
                p.speciesName?.let { name -> fainted.merge(TeamLossResolver.speciesKey(name), at, ::maxOf) }
            }
            is PlayerPokeBallCountMeasured -> if (p.maximumCount == 3 && at > (balls?.second ?: Long.MIN_VALUE))
                balls = p.visibleCount to at
            else -> Unit
        }
    }

    suspend fun hint(
        now: Long,
        pool: OpponentMovePossibilities?,
        refreshBenchPair: (Long) -> Unit = {},
        refreshPlayerCount: () -> Unit = {},
    ): SaferSwitchHint? {
        val go = start ?: return null
        if (ended || conflictingPlayerOrder || modeConflict || mode != null && mode != BattleMode.GO_BATTLE_LEAGUE ||
            !availability.canSuggest(now, blockedSince)) return null
        val active = player ?: return null
        val foe = opponent ?: return null
        if (pool == null || TeamLossResolver.speciesKey(pool.speciesName) != foe.key) return null
        if (active.at - go > 8_000_000_000L && blockedSince == null) return null
        val pickedParty = partyAt?.takeIf { it >= partyRescanAt }
        val acceptedWindow = TeamSelectRosterWindow().apply {
            pickedParty?.let(::confirm)
            partyClosedAt?.let(::close)
        }
        val witnessedRows = roster.mapValues { (_, entries) ->
            entries.filter { it.at >= partyRescanAt && acceptedWindow.allows(it.at) }
        }
        // Conflicting reads of the same frame cannot be settled by whichever
        // reader happened to publish last. A newer frame supersedes the older.
        val witnessConflict = witnessedRows.values.any(::conflictingLatest)
        val witnessed = witnessedRows.mapNotNull { (slot, entries) ->
            rosterReading(entries)?.let { slot to it }
        }.toMap()
        val preGoRows = roster.mapValues { (_, entries) -> entries.filter { it.at in partyRescanAt until go } }
        val unordered = preGoRows.mapNotNull { (slot, entries) ->
            rosterReading(entries)?.let { slot to it }
        }.toMap()
        val confirmation = rosterConfirmation?.takeIf {
            it.first >= maxOf(partyRescanAt, pickedParty ?: Long.MIN_VALUE)
        }?.second
        if (confirmation?.confirmed == false || witnessConflict || preGoRows.values.any(::conflictingLatest)) return null
        val confirmedNames = confirmation?.speciesBySlot?.takeIf { slots -> slots.all { !it.isNullOrBlank() } }
            ?.filterNotNull()
        val confirmedKeys = confirmedNames?.map(TeamLossResolver::speciesKey)
        if (confirmedKeys != null && witnessed.values.any { it.key !in confirmedKeys }) return null
        // User-confirmed names can help choose a Pokémon; only a coherent
        // source-timed Team Select roster can locate an actual card.
        val ordered = witnessed.takeIf { it.keys == setOf(1, 2, 3) &&
            (confirmedKeys == null || confirmedKeys ==
                (1..3).map { slot -> it.getValue(slot).key }) }
        val teamNames = when {
            ordered != null -> (1..3).map { ordered.getValue(it).name }
            confirmedNames != null -> confirmedNames
            unordered.keys == setOf(1, 2, 3) -> unordered.values.map { it.name }
            configured.keys == setOf(1, 2, 3) &&
                unordered.values.all { seen -> configured.values.any { it.key == seen.key } } ->
                configured.values.map { it.name }
            else -> return null
        }
        val keys = teamNames.map(TeamLossResolver::speciesKey)
        val layout = PlayerBenchCells.project(keys, playerAppearances, fainted) ?: return null
        val living = teamNames.filterNot { TeamLossResolver.speciesKey(it) in fainted }
        val activeName = living.singleOrNull { TeamLossResolver.speciesKey(it) == active.key } ?: return null
        val types = reference(activeName)?.types ?: return null
        // Configuration can fill the roster for count checks but cannot
        // by itself prove that an unobserved substitute is on this team.
        val provenIdentities = if (ordered != null || confirmedNames != null) keys.toSet()
            else unordered.values.map { it.key }.toSet() + playerAppearances.values
        val bench = layout.inactiveTopToBottom?.filter { it in provenIdentities }?.map { key ->
            val candidate = living.single { TeamLossResolver.speciesKey(it) == key }
            val ref = reference(candidate)
            SwitchBenchOption(candidate, ref?.types.orEmpty(), ref?.id)
        } ?: return null
        if (ended || start != go || player != active || opponent != foe ||
            fainted.size + living.size != 3 || !availability.canSuggest(now, blockedSince)) return null
        val suggestion = saferSwitchHint(types, pool, bench, switchAvailable = true) ?: return null
        val count = balls
        if (count?.first == 1 || count?.first == 0) return null
        if (count == null || now - count.second !in 0..MAX_COUNT_AGE ||
            count.second < go || fainted.values.any { it > count.second }) {
            if (requestedCountAt?.let { now - it < REFRESH_DEBOUNCE } != true) {
                requestedCountAt = now
                refreshPlayerCount()
            }
            return null
        }
        return suggestion.takeIf { count.first == living.size }?.let {
            val names = it.cells.map { cell -> cell.speciesName }
            val since = maxOf(go, blockedSince ?: go)
            val verdict = if (ordered != null) benchSprites.verdict(names, since, now)
                else PlayerBenchSpriteCheck.Verdict.INSUFFICIENT
            if (ordered != null && verdict != PlayerBenchSpriteCheck.Verdict.AGREES &&
                requestedPairFor != since && benchSprites.hasReferences(names, now)) {
                requestedPairFor = since
                refreshBenchPair(now)
            }
            val conflict = verdict == PlayerBenchSpriteCheck.Verdict.CONFLICT
            // Conflicting pixels remove the highlight, not the party order
            // or the independently supported recommendation by name.
            if (ordered == null || conflict) it.copy(cells = emptyList(), cardConflict = conflict) else it
        }
    }

    private fun closeParty(at: Long) {
        if (at < partyRescanAt) return
        partyClosedAt = minOf(partyClosedAt ?: at, at)
    }

    private fun latest(entries: List<Seen>): List<Seen> =
        entries.maxOfOrNull { it.at }?.let { at -> entries.filter { it.at == at } }.orEmpty()

    private fun conflictingLatest(entries: List<Seen>): Boolean {
        val readings = latest(entries)
        return readings.map { it.key }.distinct().size > 1 ||
            readings.filter { '(' in it.name || it.explicitSprite }.map { it.name }.distinct().size > 1
    }

    private fun rosterReading(entries: List<Seen>): Seen? {
        if (conflictingLatest(entries)) return null
        val winner = latest(entries).maxByOrNull { if ('(' in it.name) 2 else if (it.explicitSprite) 1 else 0 }
            ?: return null
        val form = entries.filter { it.at < winner.at && it.key == winner.key }.maxByOrNull { it.at }
        val name = PokemonFormReference.mergeRosterName(form?.name, winner.name, winner.explicitSprite)
        return winner.copy(name = name)
    }

    companion object {
        private const val MAX_COUNT_AGE = 8_000_000_000L
        private const val REFRESH_DEBOUNCE = 9_000_000_000L
    }

    private suspend fun reference(name: String): Pokemon? =
        species[name] ?: knowledge.getPokemonByName(name)?.also { species[name] = it }
}
