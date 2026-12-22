package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.model.PokemonType
import com.example.overdex.battle.custody.OpponentBattleResource
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.FinishingHitCredited
import com.example.overdex.battle.forecast.OpponentEnergyHud
import com.example.overdex.battle.inference.TeamLossResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Presentation-only state for the service-owned Droidball overlay. */
enum class DroidballOverlayMode {
    PRE_BATTLE,
    SEEKING_TEAM_SELECT,
    TEAM_SELECT,
    CALIBRATING,
    /** Display-only acknowledgement; the requested mode remains BATTLE_HUD. */
    BATTLE_READY,
    /** The Droidball Battle HUD is open; GO has not necessarily started the Match yet. */
    BATTLE_HUD,
    BATTLE_LIVE,
    RESULT
}

/** Acknowledge the request while native badge evidence still gates the battle layout. */
internal fun battleOverlayDisplayMode(mode: DroidballOverlayMode, badgeSeen: Boolean): DroidballOverlayMode =
    if (!badgeSeen && mode in setOf(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayMode.BATTLE_LIVE))
        DroidballOverlayMode.BATTLE_READY else mode

data class ObservedOpponentSpecies(
    val speciesName: String,
    val speciesId: Int?,
    val isFainted: Boolean = false,
    /** Audio may populate the HUD immediately while visual witnesses catch up. */
    val isProvisional: Boolean = false,
    val observedAtNanos: Long? = null,
    val lastHpPercent: Int? = null,
    val resolvedFormName: String? = null,
) {
    // Keep roster, HP and faint keys in the language of the original badge.
    val referenceName: String get() = resolvedFormName ?: speciesName
}

data class OpponentMovePossibilities(
    val speciesName: String,
    val fastMoves: List<OverlayMovePossibility>,
    val chargedMoves: List<OverlayMovePossibility>
)

/** Latest witnessed counts, in source-time order. */
data class HudOpponentResources(
    val pokeBalls: Int? = null,
    val shields: Int? = null,
    val pokeBallsSourceAtNanos: Long? = null,
)

internal data class HudFinishingCredit(val decision: FinishingHitCredited, val showUntilNanos: Long)
internal data class HudNamedFaint(val side: ActivePokemonSide, val speciesName: String?, val shownAtNanos: Long)

data class OverlayMovePossibility(
    val name: String,
    val type: PokemonType,
    /** Damage multiplier from this move's type against the currently observed player types. */
    val effectivenessMultiplier: Double,
    val isConfirmed: Boolean = false,
    val energy: Int? = null,
    /** Repeated weak audio favors this candidate, without confirmation or energy attribution. */
    val isAudioFavored: Boolean = false,
    /** Source time of the most recent announcement, used only to fit a crowded HUD. */
    val lastAnnouncementNanos: Long? = null,
    val isAnnouncementPreview: Boolean = false,
) {
    val hazardous: Boolean get() = effectivenessMultiplier > 1.0
    /** The increase over neutral damage, for a compact live HUD warning. */
    val damageIncreasePercent: Int get() = ((effectivenessMultiplier - 1.0) * 100.0).toInt()
}

object DroidballOverlayPresentation {
    private val _opponentResources = MutableStateFlow(HudOpponentResources())
    val opponentResources = _opponentResources.asStateFlow()
    private val resourceTimes = mutableMapOf<OpponentBattleResource, Long>()
    @Volatile private var reportedBallDrawAt: Long? = null
    private val _namedFaint = MutableStateFlow<HudNamedFaint?>(null)
    internal val namedFaint = _namedFaint.asStateFlow()
    private val namedFaintsBySide = mutableMapOf<ActivePokemonSide, Set<String>>()
    private val faintBadgeBySide = mutableMapOf<ActivePokemonSide, Pair<Long, Int>>()
    @Volatile private var reportedFaintDrawAt: Long? = null
    private val _opponentEnergyHud = MutableStateFlow(OpponentEnergyHud())
    internal val opponentEnergyHud = _opponentEnergyHud.asStateFlow()
    private var energyForecastMatchId: String? = null
    private val _saferSwitchHint = MutableStateFlow<com.example.overdex.battle.forecast.SaferSwitchHint?>(null)
    internal val saferSwitchHint = _saferSwitchHint.asStateFlow()

    @Synchronized internal fun setSaferSwitchHint(matchId: String, hint: com.example.overdex.battle.forecast.SaferSwitchHint?) {
        if (energyForecastMatchId == matchId) _saferSwitchHint.value = hint
    }

    private val _finishingCredit = MutableStateFlow<HudFinishingCredit?>(null)
    internal val finishingCredit = _finishingCredit.asStateFlow()

    @Synchronized internal fun recordFinishingCredit(matchId: String, credit: FinishingHitCredited): Boolean {
        if (energyForecastMatchId != matchId) return false
        if (credit.valid) {
            _finishingCredit.value = HudFinishingCredit(credit, System.nanoTime() + 5_000_000_000L)
        } else if (_finishingCredit.value?.decision?.faintArticleId == credit.faintArticleId) {
            _finishingCredit.value = null
        }
        return true
    }
    private val _battleBadgeSeen = MutableStateFlow(false)
    val battleBadgeSeen = _battleBadgeSeen.asStateFlow()

    @Synchronized fun beginEnergyForecast(matchId: String) {
        if (energyForecastMatchId != matchId) clearOpponentSpecies()
        energyForecastMatchId = matchId
        _saferSwitchHint.value = null
        _finishingCredit.value = null
        _opponentEnergyHud.value = OpponentEnergyHud()
        _trainerReportedFaints.value = emptySet()
    }

    @Synchronized internal fun setOpponentEnergyHud(matchId: String, energy: OpponentEnergyHud) {
        if (energyForecastMatchId == matchId) _opponentEnergyHud.value = energy
    }

    /** Capture-only presence, never a species/count witness or a Timeline event. */
    fun recordBattleBadgePresent() {
        preBattleMenuSuppressed = true
        _battleBadgeSeen.value = true
        if (!userHidPendingHud && _mode.value == DroidballOverlayMode.BATTLE_HUD) {
            _expanded.value = _panelAllowed.value
        }
    }

    @Synchronized fun recordOpponentResources(count: OpponentBattleResourceCountMeasured, at: Long) {
        if (at <= (resourceTimes[count.resource] ?: Long.MIN_VALUE)) return
        val old = _opponentResources.value
        if (count.resource == OpponentBattleResource.POKE_BALLS &&
            (count.maximumCount != 3 || count.visibleCount !in 1..(old.pokeBalls ?: 3) || count.visibleCount == old.pokeBalls)) return
        resourceTimes[count.resource] = at
        _opponentResources.value = when (count.resource) {
            OpponentBattleResource.POKE_BALLS -> old.copy(pokeBalls = count.visibleCount, pokeBallsSourceAtNanos = at)
            OpponentBattleResource.SHIELDS -> old.copy(shields = count.visibleCount)
        }
        recordBattleBadgePresent()
    }

    @Synchronized internal fun recordMatchOpponentResources(
        matchId: String, count: OpponentBattleResourceCountMeasured, sourceAt: Long,
    ) {
        if (energyForecastMatchId == matchId && _mode.value != DroidballOverlayMode.RESULT)
            recordOpponentResources(count, sourceAt)
    }

    internal fun noteOpponentBallCountDrawn(state: HudOpponentResources) {
        val at = state.pokeBallsSourceAtNanos ?: return
        if (reportedBallDrawAt == at || _opponentResources.value.pokeBallsSourceAtNanos != at) return
        reportedBallDrawAt = at
        android.util.Log.i("LIVE_BALL_COUNT", "match=$energyForecastMatchId visible=${state.pokeBalls} sourceAt=$at drawAt=${System.nanoTime()}")
    }

    /** Counts own the occurrence. An unresolved identity cannot hide the loss. */
    @Synchronized internal fun showCountFaint(matchId: String, side: ActivePokemonSide, count: Int,
        at: Long, namedInThisUpdate: Boolean) {
        if (count !in 1..3 || energyForecastMatchId != matchId || _mode.value == DroidballOverlayMode.RESULT) return
        val previous = faintBadgeBySide[side]
        if (previous != null && (at <= previous.first || count > previous.second)) return
        faintBadgeBySide[side] = at to count
        if (previous != null && previous.second - count == 1 && !namedInThisUpdate)
            _namedFaint.value = HudNamedFaint(side, null, System.nanoTime())
    }

    @Synchronized internal fun presentMatchFaints(matchId: String, side: ActivePokemonSide, names: Set<String>): Boolean {
        if (energyForecastMatchId != matchId || _mode.value == DroidballOverlayMode.RESULT) return false
        if (side == ActivePokemonSide.OPPONENT) reconcileOpponentFaints(names)
        val previous = namedFaintsBySide.put(side, names).orEmpty()
        if (_namedFaint.value?.let { it.side == side && it.speciesName != null && it.speciesName !in names } == true)
            _namedFaint.value = null
        val latest = (names - previous).lastOrNull() ?: return false
        _namedFaint.value = HudNamedFaint(side, latest, System.nanoTime())
        return true
    }

    internal fun noteNamedFaintDrawn(faint: HudNamedFaint) {
        if (reportedFaintDrawAt == faint.shownAtNanos || _namedFaint.value != faint) return
        reportedFaintDrawAt = faint.shownAtNanos
        android.util.Log.i("LIVE_BALL_COUNT", "match=$energyForecastMatchId faintSide=${faint.side} " +
            "species=${faint.speciesName} hudStateAt=${faint.shownAtNanos} drawAt=${System.nanoTime()}")
    }
    private val _mode = MutableStateFlow(DroidballOverlayMode.PRE_BATTLE)
    val mode = _mode.asStateFlow()
    private val _expanded = MutableStateFlow(false)
    val expanded = _expanded.asStateFlow()
    private val _panelAllowed = MutableStateFlow(false)
    /** Team Select, accepted Match Start, or a deliberate tap may reveal a display. */
    val panelAllowed = _panelAllowed.asStateFlow()
    // A setup menu must not stay over entry announcements or 3/2/1 while the
    // compact battle layout is still waiting for its native badge anchor.
    private val setupSuppressed = MutableStateFlow(false)
    internal val setupHidden = setupSuppressed.asStateFlow()
    private var preBattleMenuSuppressed: Boolean
        get() = setupSuppressed.value
        set(value) { setupSuppressed.value = value }
    @Volatile private var userHidPendingHud = false
    private var lastAutomaticallyOpenedMatchId: String? = null
    @Volatile private var matchStartRequestedHud = false
    private val _opponentSpecies = MutableStateFlow<List<ObservedOpponentSpecies>>(emptyList())
    /** First-seen opponent identities for the three HUD cells. */
    val opponentSpecies = _opponentSpecies.asStateFlow()
    private val _trainerReportedFaints = MutableStateFlow<Set<String>>(emptySet())
    val trainerReportedFaints = _trainerReportedFaints.asStateFlow()

    /** A trainer's temporary visual reminder never changes battle evidence. */
    @Synchronized fun toggleTrainerFaintReminder(speciesName: String) {
        val key = TeamLossResolver.speciesKey(speciesName)
        if (key.isBlank()) return
        _trainerReportedFaints.value = if (key in _trainerReportedFaints.value)
            _trainerReportedFaints.value - key else _trainerReportedFaints.value + key
    }
    private val _inferredPlayerTeam = MutableStateFlow<List<String?>>(List(3) { null })
    val inferredPlayerTeam = _inferredPlayerTeam.asStateFlow()
    private val _playerTeamConfirmed = MutableStateFlow(false)
    val playerTeamConfirmed = _playerTeamConfirmed.asStateFlow()
    private val _configuredPlayerTeam = MutableStateFlow<List<String>>(emptyList())
    /** Deliberate pre-flight configuration; kept separate from visual Team Select testimony. */
    val configuredPlayerTeam = _configuredPlayerTeam.asStateFlow()
    private val _teamEditingAllowed = MutableStateFlow(false)
    val teamEditingAllowed = _teamEditingAllowed.asStateFlow()
    private val _chargeTextProtected = MutableStateFlow(false)
    /** Only the transient lower move/status lines yield; the roster stays visible. */
    val chargeTextProtected = _chargeTextProtected.asStateFlow()

    /** Presentation hook; its caller owns source-time phase validation and expiry. */
    fun setChargeTextProtection(protected: Boolean) { _chargeTextProtected.value = protected }

    private val _activeOpponentMovePossibilities = MutableStateFlow<OpponentMovePossibilities?>(null)
    val activeOpponentMovePossibilities = _activeOpponentMovePossibilities.asStateFlow()
    private var activePlayerTypes: List<PokemonType> = emptyList()
    private var activeOpponentFastMoves: List<Pair<String, PokemonType>> = emptyList()
    private var activeOpponentChargedMoves: List<Pair<String, PokemonType>> = emptyList()
    private var activeOpponentObservedAt = Long.MIN_VALUE
    private var activeOpponentSince = Long.MIN_VALUE
    private var activeOpponentSpeciesName: String? = null
    private var activeMoveEnergy: Map<String, Int> = emptyMap()
    private val confirmedFastMovesBySpecies = mutableMapOf<String, String>()
    private var opponentFastMoveCandidateNames: Set<String>? = null
    private var opponentAudioFavoredMoveName: String? = null
    private val confirmedChargedMovesBySpecies = mutableMapOf<String, MutableMap<String, Long?>>()
    private data class ChargePreview(val move: String, val atNanos: Long)
    private var chargePreview: ChargePreview? = null
    private var previewClosedThrough = Long.MIN_VALUE
    private val faintedSpeciesNames = mutableSetOf<String>()

    @Synchronized fun showSessionPhase(phase: DroidballSessionPhase) {
        if (phase == DroidballSessionPhase.RESULT || phase == DroidballSessionPhase.ENDED) {
            _chargeTextProtected.value = false
        }
        val enteringResult = phase == DroidballSessionPhase.RESULT && _mode.value != DroidballOverlayMode.RESULT
        _teamEditingAllowed.value = phase !in setOf(DroidballSessionPhase.BATTLE_ACTIVE, DroidballSessionPhase.RESULT, DroidballSessionPhase.ENDED)
        // Session state is delivered asynchronously. A prebattle emission can
        // arrive after VS/countdown has requested the HUD layout; it must not
        // erase that layout. Layout requests do not themselves authorize a panel.
        _mode.value = when (phase) {
            DroidballSessionPhase.NAVIGATION_IDLE -> preserveBattleHudOr(DroidballOverlayMode.PRE_BATTLE)
            DroidballSessionPhase.SEEKING_TEAM_SELECT -> preserveBattleHudOr(DroidballOverlayMode.SEEKING_TEAM_SELECT)
            DroidballSessionPhase.TEAM_SELECT_ACTIVE -> preserveBattleHudOr(DroidballOverlayMode.TEAM_SELECT)
            DroidballSessionPhase.CALIBRATING -> if (_mode.value == DroidballOverlayMode.BATTLE_HUD) {
                DroidballOverlayMode.BATTLE_HUD
            } else {
                DroidballOverlayMode.CALIBRATING
            }
            DroidballSessionPhase.COUNTDOWN -> DroidballOverlayMode.BATTLE_HUD
            DroidballSessionPhase.BATTLE_ACTIVE -> DroidballOverlayMode.BATTLE_HUD
            DroidballSessionPhase.RESULT -> DroidballOverlayMode.RESULT
            DroidballSessionPhase.ENDED -> DroidballOverlayMode.PRE_BATTLE
        }
        if (phase == DroidballSessionPhase.COUNTDOWN || phase == DroidballSessionPhase.BATTLE_ACTIVE) {
            if (!_battleBadgeSeen.value) dismissTeamSelectForBattle()
            _expanded.value = _panelAllowed.value && (_battleBadgeSeen.value || matchStartRequestedHud) && !userHidPendingHud
        } else if (enteringResult) {
            // Finalization may still publish old crops. Retire this UI owner
            // even if navigation changes phase before the next Match exists.
            energyForecastMatchId = null
            clearOpponentSpecies()
            preBattleMenuSuppressed = true
            userHidPendingHud = false
            _panelAllowed.value = true
            _expanded.value = true
        }
    }

    private fun preserveBattleHudOr(requested: DroidballOverlayMode): DroidballOverlayMode =
        if (_mode.value == DroidballOverlayMode.BATTLE_HUD) DroidballOverlayMode.BATTLE_HUD else requested

    /** A scan request chooses the scanner but cannot reveal a display by itself. */
    fun showTeamSelectScan() {
        matchStartRequestedHud = false
        preBattleMenuSuppressed = false
        userHidPendingHud = false
        _battleBadgeSeen.value = false
        _mode.value = DroidballOverlayMode.SEEKING_TEAM_SELECT
        _expanded.value = _panelAllowed.value
    }

    /** A deliberate navigation boundary is not a late prebattle phase emission. */
    fun showNavigationIdle() {
        matchStartRequestedHud = false
        preBattleMenuSuppressed = false
        userHidPendingHud = false
        _battleBadgeSeen.value = false
        _mode.value = DroidballOverlayMode.PRE_BATTLE
    }

    fun showAcceptedTeamSelect() {
        if (_mode.value == DroidballOverlayMode.RESULT) return
        // A delayed prebattle read may still contribute roster evidence, but
        // it cannot replace a started Match's display or undo a later Hide.
        if (matchStartRequestedHud) return
        if (preBattleMenuSuppressed) {
            // A result from an older party frame may finish after the surface
            // has departed. Its roster remains useful; its menu must not reopen.
            _panelAllowed.value = true
            if (_battleBadgeSeen.value && !userHidPendingHud) _expanded.value = true
            return
        }
        val requestedMode = _mode.value
        val awaitingBattle = battleOverlayDisplayMode(requestedMode, _battleBadgeSeen.value) ==
            DroidballOverlayMode.BATTLE_READY
        val preserveVisibility = awaitingBattle && _panelAllowed.value
        _battleBadgeSeen.value = false
        // Recognition may finish after the user arms the HUD. Keep that request,
        // including an explicit Hide, while still accepting the roster evidence.
        _mode.value = if (awaitingBattle) requestedMode else DroidballOverlayMode.TEAM_SELECT
        _panelAllowed.value = true
        if (!preserveVisibility) _expanded.value = true
    }

    /** Collapse setup from fresh surface departure, without testifying that GO occurred. */
    fun dismissTeamSelectForBattle() {
        preBattleMenuSuppressed = true
        if (_battleBadgeSeen.value || matchStartRequestedHud || _mode.value == DroidballOverlayMode.RESULT) return
        _expanded.value = false
    }

    /**
     * An accepted start reveals this Match's display once. The current live session
     * owns this call; neither an inferred layout nor Replay may request it.
     * Repeated delivery must not undo a later deliberate collapse.
     */
    fun showStartedMatch(matchId: String): Boolean {
        if (matchId == lastAutomaticallyOpenedMatchId) return false
        preBattleMenuSuppressed = true
        lastAutomaticallyOpenedMatchId = matchId
        matchStartRequestedHud = true
        _panelAllowed.value = true
        userHidPendingHud = false
        _mode.value = DroidballOverlayMode.BATTLE_HUD
        _expanded.value = true
        return true
    }

    /** Other battle evidence selects its layout without authorizing a new display. */
    fun showBattleHud(userRequested: Boolean = false) {
        if (_mode.value == DroidballOverlayMode.RESULT) return
        if (userRequested) {
            _panelAllowed.value = true
            userHidPendingHud = false
        }
        _mode.value = DroidballOverlayMode.BATTLE_HUD
        if (!userRequested && !_battleBadgeSeen.value) dismissTeamSelectForBattle()
        _expanded.value = _panelAllowed.value &&
            (userRequested || ((_battleBadgeSeen.value || matchStartRequestedHud) && !userHidPendingHud))
    }

    @Synchronized fun clearOpponentSpecies() {
        lastOpponentHpAt = Long.MIN_VALUE
        _finishingCredit.value = null
        _opponentResources.value = HudOpponentResources()
        reportedBallDrawAt = null
        _namedFaint.value = null
        namedFaintsBySide.clear()
        faintBadgeBySide.clear()
        reportedFaintDrawAt = null
        resourceTimes.clear()
        _opponentEnergyHud.value = OpponentEnergyHud()
        _battleBadgeSeen.value = false
        _opponentSpecies.value = emptyList()
        _activeOpponentMovePossibilities.value = null
        activePlayerTypes = emptyList()
        activeOpponentFastMoves = emptyList()
        activeOpponentChargedMoves = emptyList()
        activeOpponentObservedAt = Long.MIN_VALUE
        activeOpponentSince = Long.MIN_VALUE
        chargePreview = null
        previewClosedThrough = Long.MIN_VALUE
        activeOpponentSpeciesName = null
        confirmedFastMovesBySpecies.clear()
        opponentFastMoveCandidateNames = null
        opponentAudioFavoredMoveName = null
        confirmedChargedMovesBySpecies.clear()
        faintedSpeciesNames.clear()
        _trainerReportedFaints.value = emptySet()
    }

    fun recordInferredPlayerRosterSlot(slot: Int, speciesName: String) {
        if (slot !in 1..3) return
        if (_inferredPlayerTeam.value[slot - 1] == speciesName) return
        _inferredPlayerTeam.value = _inferredPlayerTeam.value.toMutableList().also { it[slot - 1] = speciesName }
        _playerTeamConfirmed.value = false
    }

    fun confirmInferredPlayerTeam() {
        _playerTeamConfirmed.value = true
        _configuredPlayerTeam.value = emptyList()
    }

    fun clearInferredPlayerTeam() {
        _inferredPlayerTeam.value = List(3) { null }
        _playerTeamConfirmed.value = false
    }

    fun setConfiguredPlayerTeam(speciesNames: List<String>) {
        _configuredPlayerTeam.value = speciesNames.filter(String::isNotBlank).take(3)
    }

    @Synchronized fun setActivePlayerTypes(types: List<PokemonType>) {
        activePlayerTypes = types
        publishMovePossibilities()
    }

    @Synchronized fun recordOpponentSpecies(
        speciesName: String,
        speciesId: Int?,
        possibleFastMoves: List<Pair<String, PokemonType>>,
        possibleChargedMoves: List<Pair<String, PokemonType>>,
        provisional: Boolean = false,
        observedAtNanos: Long? = null,
        moveEnergy: Map<String, Int> = emptyMap(),
        matchId: String? = null,
        resolvedFormName: String? = null,
    ) {
        if (matchId != null && (energyForecastMatchId != matchId || _mode.value == DroidballOverlayMode.RESULT)) return
        // An older badge can finish OCR after the replacement already has a confirmed move.
        // Its original article stays in custody; only the current HUD selection has a time floor.
        if (observedAtNanos != null) {
            if (observedAtNanos < activeOpponentObservedAt) return
            activeOpponentObservedAt = observedAtNanos
        }
        val existing = _opponentSpecies.value.firstOrNull {
            it.speciesName.equals(speciesName, ignoreCase = true)
        }
        if (existing == null && !provisional) {
            val replaceable = _opponentSpecies.value.indexOfFirst { observed ->
                observed.isProvisional &&
                    observed.observedAtNanos != null &&
                    observedAtNanos != null &&
                    observedAtNanos - observed.observedAtNanos in 0..PROVISIONAL_CORRECTION_WINDOW_NANOS
            }
            if (replaceable >= 0) {
                _opponentSpecies.value = _opponentSpecies.value.toMutableList().also { species ->
                    species[replaceable] = ObservedOpponentSpecies(
                        speciesName = speciesName,
                        speciesId = speciesId,
                        isProvisional = false,
                        isFainted = TeamLossResolver.speciesKey(speciesName) in faintedSpeciesNames,
                        observedAtNanos = observedAtNanos,
                        resolvedFormName = resolvedFormName,
                    )
                }
            } else if (_opponentSpecies.value.size < 3) {
                _opponentSpecies.value += ObservedOpponentSpecies(
                    speciesName,
                    speciesId,
                    isProvisional = false,
                    isFainted = TeamLossResolver.speciesKey(speciesName) in faintedSpeciesNames,
                    observedAtNanos = observedAtNanos,
                    resolvedFormName = resolvedFormName,
                )
            }
        } else if (existing == null && _opponentSpecies.value.size < 3) {
            _opponentSpecies.value += ObservedOpponentSpecies(
                speciesName,
                speciesId,
                isProvisional = true,
                isFainted = TeamLossResolver.speciesKey(speciesName) in faintedSpeciesNames,
                observedAtNanos = observedAtNanos,
                resolvedFormName = resolvedFormName,
            )
        } else {
            _opponentSpecies.value = _opponentSpecies.value.map { observed ->
                if (observed.speciesName.equals(speciesName, ignoreCase = true)) {
                    // Pokémon GO can leave the same badge readable after a
                    // faint. Repeated identity evidence must not revive it.
                    observed.copy(
                        speciesId = speciesId ?: observed.speciesId,
                        resolvedFormName = resolvedFormName,
                        isProvisional = observed.isProvisional && provisional,
                        observedAtNanos = observedAtNanos ?: observed.observedAtNanos,
                    )
                } else observed
            }
        }
        if (activeOpponentSpeciesName != speciesName) {
            chargePreview = null
            activeOpponentSince = observedAtNanos ?: Long.MIN_VALUE
            opponentFastMoveCandidateNames = null
            opponentAudioFavoredMoveName = null
        }
        activeOpponentSpeciesName = speciesName
        activeOpponentFastMoves = possibleFastMoves
        activeOpponentChargedMoves = possibleChargedMoves
        activeMoveEnergy = moveEnergy.mapKeys { normalizeMoveName(it.key) }
        publishMovePossibilities()
    }

    private var lastOpponentHpAt = Long.MIN_VALUE

    @Synchronized fun recordOpponentHp(speciesName: String, percent: Int, at: Long) {
        if (at <= lastOpponentHpAt || at < activeOpponentObservedAt ||
            !activeOpponentSpeciesName.equals(speciesName, ignoreCase = true)) return
        val roster = _opponentSpecies.value
        val member = roster.firstOrNull { it.speciesName.equals(speciesName, ignoreCase = true) && !it.isFainted } ?: return
        lastOpponentHpAt = at
        if (member.lastHpPercent != percent) _opponentSpecies.value = roster.map {
            if (it === member) it.copy(lastHpPercent = percent) else it
        }
    }

    private const val PROVISIONAL_CORRECTION_WINDOW_NANOS = 4_000_000_000L

    /**
     * Replace the presentation's complete faint resolution after source-time evidence changes.
     * The caller serializes current snapshots, including revisions caused by late evidence.
     * A historical correction leaves the current active opponent and witnessed resource counts intact.
     */
    @Synchronized fun reconcileOpponentFaints(speciesNames: Set<String>) {
        val resolved = speciesNames.map(TeamLossResolver::speciesKey).filter(String::isNotBlank).toSet()
        if (resolved == faintedSpeciesNames) return
        faintedSpeciesNames.clear()
        faintedSpeciesNames.addAll(resolved)
        _opponentSpecies.value = _opponentSpecies.value.map { observed ->
            val fainted = TeamLossResolver.speciesKey(observed.speciesName) in resolved
            if (observed.isFainted == fainted) observed else observed.copy(isFainted = fainted)
        }
        // Restoring a wrongly dimmed active cell must restore its existing move knowledge,
        // while a correction about an earlier opponent leaves the current actor selected.
        publishMovePossibilities()
    }

    @Synchronized fun markOpponentFainted(speciesName: String? = activeOpponentSpeciesName) {
        val target = speciesName ?: return
        val targetKey = TeamLossResolver.speciesKey(target)
        faintedSpeciesNames.add(targetKey)
        _opponentSpecies.value = _opponentSpecies.value.map { observed ->
            if (TeamLossResolver.speciesKey(observed.speciesName) == targetKey) {
                observed.copy(isFainted = true)
            } else observed
        }
        if (activeOpponentSpeciesName?.let(TeamLossResolver::speciesKey) == targetKey) {
            chargePreview = null
            _activeOpponentMovePossibilities.value = null
        }
    }

    /** Only a visible, validated badge showing zero remaining balls calls this. */
    @Synchronized fun markOpponentTeamFainted() {
        _opponentSpecies.value.forEach { faintedSpeciesNames += TeamLossResolver.speciesKey(it.speciesName) }
        _opponentSpecies.value = _opponentSpecies.value.map { it.copy(isFainted = true) }
        chargePreview = null
        _activeOpponentMovePossibilities.value = null
    }

    /** Only evidence-resolved identities earn a checkmark; energy tie-breaks remain guesses. */
    @Synchronized fun recordOpponentFastMove(identity: com.example.overdex.battle.custody.FastMoveIdentified) {
        if (identity.side != com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT ||
            identity.basis.contains("TIE_BREAK")) return
        confirmedFastMovesBySpecies[normalizeMoveName(identity.speciesName)] = identity.moveName
        publishMovePossibilities()
    }

    /**
     * Narrows the visible move pool without discarding Reference Knowledge.
     * A later, contradictory observation may expand or replace this set.
     */
    @Synchronized fun recordOpponentFastMoveCandidates(speciesName: String, moveNames: List<String>, audioFavoredMoveName: String? = null) {
        if (!activeOpponentSpeciesName.equals(speciesName, ignoreCase = true)) return
        val candidates = moveNames.map(::normalizeMoveName).filter(String::isNotBlank).toSet()
        if (candidates.isEmpty() && activeOpponentFastMoves.isNotEmpty()) return
        opponentFastMoveCandidateNames = candidates
        opponentAudioFavoredMoveName = audioFavoredMoveName?.let(::normalizeMoveName)?.takeIf { it in candidates }
        // Candidate pruning is provisional. Only a new resolved identity replaces
        // an evidence-confirmed move; a transient candidate set must not erase it.
        publishMovePossibilities()
    }

    /** Highlight one existing row. A banner never spends energy or occupies a confirmed slot here. */
    @Synchronized fun previewOpponentChargedMove(
        speciesName: String,
        moveName: String,
        observedAtNanos: Long,
        matchId: String,
    ) {
        if (energyForecastMatchId != matchId || _mode.value == DroidballOverlayMode.RESULT) return
        if (!activeOpponentSpeciesName.equals(speciesName, ignoreCase = true) || observedAtNanos < activeOpponentSince) return
        if (observedAtNanos <= previewClosedThrough || observedAtNanos <= (chargePreview?.atNanos ?: Long.MIN_VALUE)) return
        val rows = _activeOpponentMovePossibilities.value?.chargedMoves ?: return
        val move = normalizeMoveName(moveName)
        if (move.isBlank() || rows.count { normalizeMoveName(it.name) == move } != 1) return
        if (rows.any { (it.lastAnnouncementNanos ?: Long.MIN_VALUE) >= observedAtNanos }) return
        chargePreview = ChargePreview(move, observedAtNanos)
        publishMovePossibilities()
    }

    /** Ordered interpretation can finish before the display consumer even sees this banner. */
    @Synchronized fun retireOpponentChargePreview(observedAtNanos: Long, matchId: String, pairChanged: Boolean = false) {
        if (energyForecastMatchId != matchId) return
        previewClosedThrough = maxOf(previewClosedThrough, observedAtNanos)
        val preview = chargePreview ?: return
        // A delayed handoff can invalidate the pair that justified a *later*
        // preview. A delayed confirmation retires only its own or older previews.
        if (pairChanged || preview.atNanos <= previewClosedThrough) {
            chargePreview = null
            publishMovePossibilities()
        }
    }

    /** A resolved named announcement confirms a move for that combatant across switches. */
    @JvmOverloads
    @Synchronized fun recordOpponentChargedMove(
        speciesName: String,
        moveName: String,
        observedAtNanos: Long? = null,
        matchId: String? = null,
    ) {
        if (matchId != null && (energyForecastMatchId != matchId || _mode.value == DroidballOverlayMode.RESULT)) return
        val move = normalizeMoveName(moveName)
        if (move.isBlank()) return
        val confirmed = confirmedChargedMovesBySpecies.getOrPut(normalizeMoveName(speciesName)) { mutableMapOf() }
        if (move in confirmed) {
            if (observedAtNanos == null || observedAtNanos <= (confirmed[move] ?: Long.MIN_VALUE)) return
        } else if (confirmed.size >= 2) return
        confirmed[move] = observedAtNanos
        if (observedAtNanos != null && activeOpponentSpeciesName.equals(speciesName, ignoreCase = true) &&
            observedAtNanos >= (chargePreview?.atNanos ?: Long.MAX_VALUE)) {
            chargePreview = null
        }
        publishMovePossibilities()
    }

    private fun publishMovePossibilities() {
        val speciesName = activeOpponentSpeciesName ?: return
        if (TeamLossResolver.speciesKey(speciesName) in faintedSpeciesNames) {
            chargePreview = null
            _activeOpponentMovePossibilities.value = null
            return
        }
        val confirmedCharged = confirmedChargedMovesBySpecies[normalizeMoveName(speciesName)].orEmpty()
        val charged = activeOpponentChargedMoves.filter { confirmedCharged.size < 2 || normalizeMoveName(it.first) in confirmedCharged }
        chargePreview?.let { preview ->
            if (charged.count { normalizeMoveName(it.first) == preview.move } != 1) chargePreview = null
        }
        val identifiedOpponentFastMove = confirmedFastMovesBySpecies[normalizeMoveName(speciesName)]
        fun scored(moves: List<Pair<String, PokemonType>>) = moves.map { (name, type) ->
            OverlayMovePossibility(name, type, type.damageMultiplierAgainst(activePlayerTypes), energy = activeMoveEnergy[normalizeMoveName(name)])
        }
        val fastMoves = identifiedOpponentFastMove?.let { identified ->
            activeOpponentFastMoves.filter { normalizeMoveName(it.first) == normalizeMoveName(identified) }
        } ?: opponentFastMoveCandidateNames?.let { candidates ->
            activeOpponentFastMoves.filter { normalizeMoveName(it.first) in candidates }
        } ?: activeOpponentFastMoves
        _activeOpponentMovePossibilities.value = OpponentMovePossibilities(
            speciesName,
            scored(fastMoves).map { it.copy(
                isConfirmed = identifiedOpponentFastMove != null && normalizeMoveName(it.name) == normalizeMoveName(identifiedOpponentFastMove),
                isAudioFavored = identifiedOpponentFastMove == null && normalizeMoveName(it.name) == opponentAudioFavoredMoveName,
            ) },
            scored(charged).map {
                val key = normalizeMoveName(it.name)
                val preview = chargePreview?.takeIf { value -> value.move == key }
                it.copy(
                    isConfirmed = key in confirmedCharged,
                    lastAnnouncementNanos = preview?.atNanos ?: confirmedCharged[key],
                    isAnnouncementPreview = preview != null,
                )
            }
        )
    }

    private fun normalizeMoveName(value: String): String =
        value.uppercase().filter(Char::isLetterOrDigit)

    fun toggleExpanded() {
        _panelAllowed.value = true
        val willExpand = !_expanded.value
        if (!willExpand &&
            (_mode.value in setOf(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayMode.BATTLE_LIVE,
                DroidballOverlayMode.RESULT) || preBattleMenuSuppressed)) {
            userHidPendingHud = true
        } else if (willExpand) userHidPendingHud = false
        _expanded.value = willExpand
    }

    fun reset() {
        _chargeTextProtected.value = false
        energyForecastMatchId = null
        _saferSwitchHint.value = null
        lastAutomaticallyOpenedMatchId = null
        matchStartRequestedHud = false
        _panelAllowed.value = false
        preBattleMenuSuppressed = false
        userHidPendingHud = false
        _teamEditingAllowed.value = false
        _mode.value = DroidballOverlayMode.PRE_BATTLE
        _expanded.value = false
        clearOpponentSpecies()
        clearInferredPlayerTeam()
        setConfiguredPlayerTeam(emptyList())
    }
}

/** Readiness is presentation based on the labeled energy estimate, not testimony. */
enum class HudChargeReadiness { BUILDING, ONE_FAST_MOVE_AWAY, READY }

fun hudChargeReadiness(cost: Int?, energy: Int?, fastGain: Int?): HudChargeReadiness {
    if (cost == null || cost <= 0 || cost > 100 || energy == null) return HudChargeReadiness.BUILDING
    if (energy >= cost) return HudChargeReadiness.READY
    return if (fastGain != null && fastGain > 0 && (energy + fastGain).coerceAtMost(100) >= cost)
        HudChargeReadiness.ONE_FAST_MOVE_AWAY else HudChargeReadiness.BUILDING
}
