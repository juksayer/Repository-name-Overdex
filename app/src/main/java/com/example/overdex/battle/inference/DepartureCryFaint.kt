package com.example.overdex.battle.inference

import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource
import com.example.overdex.model.BattleResult
import kotlin.math.abs

/** Resolve the recipient independently of the attack. All times are capture times. */
internal object DepartureCryFaint {
    const val LAST = "LAST_ACTIVE_DEPARTURE_CRY"
    const val REPLACED = "DEPARTURE_CRY_AND_REPLACEMENT"
    const val IMPACT = "OBSERVED_DAMAGE_COLOR_BEFORE_DEPARTURE_CRY"
    const val MIN_REPEAT_CORRELATION = CryWaveformAcceptance.MIN_CORRELATION
    const val MIN_IMPACT_CORRELATION = .90f
    private const val SECOND = 1_000_000_000L
    fun isBasis(basis: String?) = basis == LAST || basis == REPLACED

    fun orange(p: CompleteHpBarObserved) = (p.status == "DAMAGE_COLOR" || p.status == "SUSTAINED_DAMAGE_COLOR") &&
        p.liveColumns == 0 && p.damageColumns in 1..p.interiorColumns && p.unmaskedUncertainColumns == 0

    private fun bar(r: TerminalFinishRecord, side: ActivePokemonSide) =
        (r.payload as? CompleteHpBarObserved)?.takeIf { p ->
            r.source == "COMPLETE_${side.name}_HP_BAR_FRAME_WITNESS" && p.side == side &&
                r.confidence?.let { it in .80f..1f } == true && p.barLeft >= 0 && p.barTop >= 0 &&
                p.barRight <= p.sourceWidth && p.barBottom < p.sourceHeight && p.barBottom > p.barTop &&
                p.barRight - p.barLeft >= 6 * (p.barBottom - p.barTop) && p.interiorColumns in 1..(p.barRight - p.barLeft)
        }

    private fun identity(r: TerminalFinishRecord, side: ActivePokemonSide) =
        (r.payload as? ActivePokemonSpeciesWitnessed)?.takeIf {
            it.side == side && it.speciesId != null && r.confidence?.let { c -> c in .80f..1f } == true &&
                (isSideLocatedSpeciesSource(r.source) || r.source == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS")
        }

    private val entry = Regex("""^Go,\s+([^!]+)!$""", RegexOption.IGNORE_CASE)

    fun entryName(payload: TestimonyPayload): String? = ((payload as? RawTestimony)?.data as? String)
        ?.let { entry.matchEntire(it.trim())?.groupValues?.get(1) }

    private fun remaining(r: TerminalFinishRecord, side: ActivePokemonSide): Int? {
        if (r.source != "${side.name}_POKE_BALLS_WITNESS") return null
        return when (val p = r.payload) {
            is PlayerPokeBallCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.PLAYER && p.maximumCount == 3 }
            is OpponentBattleResourceCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.OPPONENT &&
                p.resource == OpponentBattleResource.POKE_BALLS && p.maximumCount == 3 }
            else -> null
        }?.takeIf { it in 1..3 }
    }

    fun resolve(input: List<TerminalFinishRecord>, minimumRepeatCorrelation: Float = MIN_REPEAT_CORRELATION): List<TerminalChargedFaintResolution> {
        if (input.none { it.payload is BattleCryLocalized }) return emptyList()
        val reset = input.filter { it.payload == ScreenIgnoredByUser || it.payload == ObservationRestartedByUser }.maxOfOrNull { it.at } ?: Long.MIN_VALUE
        val start = input.filter { it.at > reset && it.payload == MatchStarted }.maxOfOrNull { it.at }
            ?: input.asSequence().filter { it.at > reset && BattleStartEvidence.accepts(it.payload, it.source) }.minOfOrNull { it.at }
            ?: return emptyList()
        val end = input.filter { it.payload is MatchEnded && it.at >= start }.minOfOrNull { it.at } ?: Long.MAX_VALUE
        val groups = input.filter { it.at in start..end || it.at > reset && it.at <= start && isRosterEvidence(it.payload) }.groupBy { it.id }
        if (groups.any { (_, copies) -> copies.any { it != copies.first() } }) return emptyList()
        val rows = groups.values.map { it.first() }.sortedWith(compareBy({ it.at }, { it.id }))
        val cries = rows.filter { it.payload is BattleCryLocalized && it.source == "LOCALIZED_BATTLE_CRY_WITNESS" &&
            it.payload.correlation in minOf(MIN_IMPACT_CORRELATION, minimumRepeatCorrelation)..1f && it.payload.referenceSha256.isNotBlank() && it.payload.durationNanos > 0 }
        return cries.flatMap { cry ->
            ActivePokemonSide.entries.mapNotNull { side ->
                val score = (cry.payload as BattleCryLocalized).correlation
                val impact = if (score >= MIN_IMPACT_CORRELATION) resolve(rows, side, cry) else null
                impact ?: if (side == ActivePokemonSide.OPPONENT && score >= minimumRepeatCorrelation)
                    lastOpponent(rows, cry, start) else null
            }
        }
            .distinctBy { it.side to it.owner.appearanceArticleId }
    }

    fun isRosterEvidence(p: TestimonyPayload) = p is PlayerTeamSlotConfigured ||
        p is PlayerTeamRosterConfirmation || p is PlayerTeamRosterSlotWitnessed

    // With no orange-only frame the cry needs its own side and appearance evidence.
    // The first localized sound is used only to identify entry, independently corroborated
    // by the native badge. Overlapping detections of that sound are still one occurrence.
    private fun lastOpponent(rows: List<TerminalFinishRecord>, cry: TerminalFinishRecord, rosterCutoff: Long): TerminalChargedFaintResolution? {
        val side = ActivePokemonSide.OPPONENT
        val sound = cry.payload as BattleCryLocalized
        val badges = rows.filter { identity(it, side) != null && isSideLocatedSpeciesSource(it.source) }
        val owner = badges.lastOrNull { it.at < cry.at } ?: return null
        val active = identity(owner, side) ?: return null
        if (active.speciesId != sound.speciesId) return null
        val previous = badges.lastOrNull { it.at < owner.at && identity(it, side)?.speciesId != sound.speciesId }
        val first = badges.firstOrNull { it.at > (previous?.at ?: Long.MIN_VALUE) && it.at <= owner.at &&
            identity(it, side)?.speciesId == sound.speciesId } ?: return null
        // The actual send-in can precede the first legible native badge. Use the
        // side-resolved announcement from this appearance as another entry clock.
        val announcedEntry = rows.lastOrNull { row ->
            row.at > (previous?.at ?: Long.MIN_VALUE) && row.at <= first.at &&
                row.source == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && identity(row, side)?.speciesId == sound.speciesId
        }
        // A late native badge can miss a genuine entry by a little more
        // than the normal three-second window. Only bridge that delay when a
        // recent complete bar also shows a matched transition to damage-only.
        val damage = rows.lastOrNull { r -> cry.at - r.at in 0..SECOND && bar(r, side)?.let(::orange) == true }
        fun agreesWithRed(sample: TerminalFinishRecord, row: TerminalFinishRecord, live: CompleteHpBarObserved): Boolean {
            val hp = sample.payload as? ActiveHpBarMeasured
            return sample.source == "OPPONENT_ACTIVE_HP_BAR_WITNESS" &&
                abs(sample.at - row.at) <= 350_000_000L && hp?.side == side && hp.fillColor == "RED" &&
                sample.confidence?.let { it in .80f..1f } == true &&
                hp.sourceWidth == live.sourceWidth && hp.sourceHeight == live.sourceHeight &&
                abs(hp.barLeft - live.barLeft) <= 3 && abs(hp.barTop - live.barTop) <= 8 &&
                abs(hp.filledFraction * live.interiorColumns - live.liveColumns) <= 3f
        }
        val prior = damage?.let { hit ->
            val trail = bar(hit, side)!!
            rows.lastOrNull { r ->
                val live = bar(r, side) ?: return@lastOrNull false
                hit.at - r.at in 1..SECOND && live.status == "LIVE_COLOR" &&
                    live.liveColumns in 1..(live.interiorColumns / 5) &&
                    (live.unmaskedUncertainColumns == 0 || rows.any { agreesWithRed(it, r, live) }) &&
                    live.interiorColumns == trail.interiorColumns &&
                    abs(live.liveColumns - trail.damageColumns) <= 1 &&
                    live.sourceWidth == trail.sourceWidth && live.sourceHeight == trail.sourceHeight &&
                    abs(live.barLeft - trail.barLeft) <= 4 && abs(live.barTop - trail.barTop) <= 12
            }
        }
        val entry = rows.firstOrNull { row ->
            val p = row.payload as? BattleCryLocalized
            row.source == "LOCALIZED_BATTLE_CRY_WITNESS" && p?.speciesId == sound.speciesId &&
                p.referenceSha256 == sound.referenceSha256 && p.durationNanos > 0 &&
                p.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f &&
                (abs(row.at - first.at) <= maxOf(p.durationNanos, 3 * SECOND) ||
                    announcedEntry?.let { abs(row.at - it.at) <= maxOf(p.durationNanos, 3 * SECOND) } == true ||
                    (prior != null && first.at - row.at in (3 * SECOND + 1)..(4 * SECOND))) &&
                (row.cryMatchedThroughNanos ?: (row.at + p.durationNanos)) < cry.at && row.at > (previous?.at ?: Long.MIN_VALUE)
        }
        val entrySound = entry?.payload as? BattleCryLocalized
        val entered: Long
        val entryProof: List<TerminalFinishRecord>
        if (entry != null && entrySound != null) {
            entered = entry.cryMatchedThroughNanos ?: (entry.at + entrySound.durationNanos)
            val activeAfterEntry = if (owner.at <= entered) {
                // The badge can appear while the entrance cry is still playing.
                // Require a separate ordinary living bar once that sound has ended.
                rows.firstOrNull { r ->
                    val hp = r.payload as? ActiveHpBarMeasured
                    r.at > entered && r.at < cry.at && r.source == "OPPONENT_ACTIVE_HP_BAR_WITNESS" &&
                        hp?.side == side && hp.filledFraction in Float.MIN_VALUE..1f &&
                        hp.fillColor in setOf("RED", "YELLOW", "GREEN") && r.confidence?.let { it in .80f..1f } == true
                } ?: return null
            } else null
            val entryClock = announcedEntry?.takeIf { abs(entry.at - first.at) > maxOf(entrySound.durationNanos, 3 * SECOND) }
            val lateEntryDamage = if (first.at - entry.at > 3 * SECOND && entryClock == null) {
                val profile = prior?.let { bar(it, side) }
                val corroboratingRed = if (profile != null && profile.unmaskedUncertainColumns != 0)
                    rows.lastOrNull { agreesWithRed(it, prior, profile) } else null
                listOfNotNull(prior, damage, corroboratingRed)
            } else emptyList()
            entryProof = listOfNotNull(entryClock, entry, activeAfterEntry) + lateEntryDamage
        } else {
            // An independently sided send-in and native badge identify the entrant.
            // Require settled, injured HP during ordinary play after that appearance
            // and clear temporal separation from the entrance before accepting its cry.
            val sendIn = announcedEntry ?: return null
            val impact = rows.lastOrNull { r ->
                cry.at - r.at in 0..2 * SECOND && bar(r, side)?.let(::orange) == true
            } ?: return null
            if (sound.correlation < MIN_IMPACT_CORRELATION ||
                rows.any { it.at >= impact.at && contradictsDeparture(it, active) }) return null
            val hp = rows.lastOrNull { r ->
                val p = r.payload as? ActiveHpBarMeasured
                r.at > first.at && r.at < impact.at && r.source == "OPPONENT_ACTIVE_HP_BAR_WITNESS" &&
                    p?.side == side && p.filledFraction > 0 && p.filledFraction < 1 &&
                    p.fillColor in setOf("GREEN", "YELLOW", "RED") && r.confidence?.let { it in .80f..1f } == true
            } ?: return null
            if (cry.at - first.at <= maxOf(sound.durationNanos, 3 * SECOND)) return null
            entered = sendIn.at
            entryProof = listOf(sendIn, hp, impact)
        }
        // A native badge and ball count can appear while the entrance sound is still playing.
        // Use that appearance's own badge as an additional lower bound for the count.
        val countFrom = if (entry != null) minOf(entered, maxOf(first.at, entry.at)) else entered
        val ball = rows.lastOrNull { it.at < cry.at && remaining(it, side) != null } ?: return null
        var beforeDrop: TerminalFinishRecord? = null
        if (ball.at < countFrom) {
            // The team counter may change just before the survivor's entrance sound.
            if (entry == null || entry.at - ball.at !in 0..3 * SECOND || previous == null ||
                previous.at >= ball.at || identity(previous, side)?.speciesId == sound.speciesId) return null
            beforeDrop = rows.lastOrNull { it.at < ball.at && remaining(it, side) != null } ?: return null
            if (remaining(beforeDrop, side) != 2) return null
        }
        if (remaining(ball, side) != 1) return null

        val roster = playerRosterExcluding(rows, rosterCutoff, active) ?: return null
        if (rows.any { r ->
                identity(r, ActivePokemonSide.PLAYER)?.speciesId == sound.speciesId ||
                    (r.at >= ball.at && (remaining(r, side) ?: 0) > 1) ||
                    (r.at > entered && r.source == "ANNOUNCEMENT_WITNESS" &&
                        entryName(r.payload)?.equals(active.speciesName, true) == true) ||
                    (r.at > entered && r.source == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && identity(r, side) != null) ||
                    (r.at >= cry.at && contradictsDeparture(r, active)) ||
                    (r.payload as? MatchEnded)?.result == BattleResult.LOSS
            }) return null
        return TerminalChargedFaintResolution(side, TeamLossCandidate(owner.id, owner.at, active.speciesName, sound.speciesId),
            cry.at, cry.id, (roster + entryProof + listOfNotNull(beforeDrop, first, owner, ball, cry)).map { it.id }.distinct(), LAST)
    }

    private fun contradictsDeparture(row: TerminalFinishRecord, active: ActivePokemonSpeciesWitnessed): Boolean {
        val side = active.side
        return when (val p = row.payload) {
            is ActivePokemonSpeciesWitnessed -> identity(row, side)?.speciesId?.let { it != active.speciesId } == true
            is CompleteHpBarObserved -> (bar(row, side)?.liveColumns ?: 0) > 0
            is ActiveHpBarMeasured -> row.source == "${side.name}_ACTIVE_HP_BAR_WITNESS" && p.side == side &&
                p.filledFraction > 0 && p.fillColor in setOf("RED", "GREEN", "YELLOW") && row.confidence?.let { it in .8f..1f } == true
            is FastMoveUseObserved -> p.attackingSide == side && p.attackerSpeciesName.equals(active.speciesName, true)
            else -> false
        }
    }

    private fun playerRosterExcluding(rows: List<TerminalFinishRecord>, rosterCutoff: Long,
        target: ActivePokemonSpeciesWitnessed): List<TerminalFinishRecord>? {
        val setup = rows.filter { it.at <= rosterCutoff && isRosterEvidence(it.payload) }
        val confirmation = setup.lastOrNull { (it.payload as? PlayerTeamRosterConfirmation)?.confirmed == true }
        // The team publisher stamps all three slots of one selection with the same source time.
        // Combining individual slots across timestamps could construct a team the trainer never selected.
        val selected = setup.filter { it.source == "CURRENT_TEAM_CONFIGURATION" && it.payload is PlayerTeamSlotConfigured }
            .groupBy { it.at }.values.lastOrNull { batch ->
                batch.size == 3 && batch.map { (it.payload as PlayerTeamSlotConfigured).slot }.toSet().size == 3
            }
        val roster = if (confirmation != null && (selected == null || confirmation.at >= selected.first().at)) {
            val names = (confirmation.payload as PlayerTeamRosterConfirmation).speciesBySlot
            if (names.any { it.isNullOrBlank() || TeamLossResolver.speciesKey(it) == TeamLossResolver.speciesKey(target.speciesName) })
                return null
            listOf(confirmation)
        } else {
            selected?.takeIf { batch -> batch.all { (it.payload as PlayerTeamSlotConfigured).speciesId > 0 } } ?: return null
        }

        fun matchesTarget(id: Int?, name: String) = id == target.speciesId ||
            TeamLossResolver.speciesKey(name) == TeamLossResolver.speciesKey(target.speciesName)
        // A newer partial scan or edit can still warn of a mirror, even without a full replacement team.
        val mirror = setup.any { row -> row.at >= roster.first().at && when (val p = row.payload) {
            is PlayerTeamRosterSlotWitnessed -> matchesTarget(p.speciesId, p.speciesName)
            is PlayerTeamSlotConfigured -> matchesTarget(p.speciesId, p.speciesName)
            else -> false
        } }
        return roster.takeUnless { mirror }
    }

    private fun resolve(rows: List<TerminalFinishRecord>, side: ActivePokemonSide, cry: TerminalFinishRecord): TerminalChargedFaintResolution? {
        val species = (cry.payload as BattleCryLocalized).speciesId
        val impact = rows.lastOrNull { cry.at - it.at in 0..2 * SECOND && bar(it, side)?.let(::orange) == true } ?: return null
        val damage = impact.payload as CompleteHpBarObserved
        val before = rows.lastOrNull { impact.at - it.at in 1..600_000_000L && bar(it, side)?.status == "LIVE_COLOR" }
        val live = before?.payload as? CompleteHpBarObserved
        if (live != null && (live.liveColumns <= 0 || abs(live.liveColumns - damage.damageColumns) > 1 ||
            live.sourceWidth != damage.sourceWidth || live.sourceHeight != damage.sourceHeight ||
            live.interiorColumns != damage.interiorColumns || abs(live.barLeft - damage.barLeft) > 8 ||
            abs(live.barTop - damage.barTop) > 20 || live.appearanceStartedAtNanos != damage.appearanceStartedAtNanos)) return null
        val liveAt = before?.at ?: impact.at
        val ids = rows.filter { identity(it, side) != null }
        val owner = ids.lastOrNull { it.at <= liveAt } ?: return null
        val active = owner.payload as ActivePokemonSpeciesWitnessed
        if (active.speciesId != species || ids.any { it.at in owner.at..cry.at &&
                ((it.payload as ActivePokemonSpeciesWitnessed).speciesId != species ||
                    it.at > liveAt && it.source == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS") }) return null
        val other = ActivePokemonSide.entries.single { it != side }
        val opponent = rows.lastOrNull { it.at <= impact.at && identity(it, other) != null } ?: return null
        if (rows.any { it.at in opponent.at..cry.at && identity(it, other)?.speciesId == species }) return null

        val nextBadge = ids.firstOrNull { it.at > cry.at && (it.payload as ActivePokemonSpeciesWitnessed).speciesId != species }
        // A returning bench member can be announced before the next badge is visible.
        // Only side a "Go" when a previous native badge identifies that species on
        // this team and no independent badge puts it on the other team.
        var benchBadge: TerminalFinishRecord? = null
        val nextEntry = rows.firstOrNull { r ->
            if (r.at - cry.at !in 1..3 * SECOND || r.source != "ANNOUNCEMENT_WITNESS") return@firstOrNull false
            val name = entryName(r.payload) ?: return@firstOrNull false
            if (name.equals(active.speciesName, true) || rows.any { identity(it, other)?.speciesName.equals(name, true) })
                return@firstOrNull false
            benchBadge = ids.lastOrNull { it.at < owner.at && isSideLocatedSpeciesSource(it.source) &&
                identity(it, side)?.speciesName.equals(name, true) }
            benchBadge != null
        }
        val replacement = listOfNotNull(nextBadge, nextEntry).minByOrNull { it.at }
        val lastCount = rows.lastOrNull { it.at <= impact.at && remaining(it, side) != null }
        val last = lastCount != null && remaining(lastCount, side) == 1 &&
            rows.none { it.at >= lastCount.at && (remaining(it, side) ?: 0) > 1 }
        val priorLosses = rows.filter { r ->
            val p = r.payload as? ActivePokemonFaintedWitnessed
            r.at < liveAt && p?.side == side && p.speciesId != null && p.speciesId != species &&
                r.source == "${side.name}_POKEMON_FAINT_WITNESS" && (p.basis.startsWith("${side.name}_POKE_BALL_COUNT_DECREASE") ||
                p.basis == VerifiedHpFaintResolver.BASIS)
        }.distinctBy { (it.payload as ActivePokemonFaintedWitnessed).speciesId }
        val lastActive = last || priorLosses.size == 2 && rows.none { it.at >= priorLosses.last().at && (remaining(it, side) ?: 0) > 1 }
        if (!lastActive && before == null) return null
        if (lastActive && rows.any {
                val winner = if (side == ActivePokemonSide.PLAYER) BattleResult.WIN else BattleResult.LOSS
                (it.payload as? MatchEnded)?.result == winner
            }) return null
        val previousCount = lastCount?.let { remaining(it, side) }
        if (replacement != null && previousCount != null && rows.any {
                it.at >= replacement.at && (remaining(it, side) ?: -1) >= previousCount
            }) return null
        if (lastActive && replacement != null || !lastActive && (replacement == null || replacement.at - cry.at > 3 * SECOND)) return null
        if (ids.any { replacement != null && it.at >= replacement.at && (it.payload as ActivePokemonSpeciesWitnessed).speciesId == species }) return null
        val until = replacement?.at ?: Long.MAX_VALUE
        if (rows.any { it.at in impact.at until until && (bar(it, side)?.liveColumns ?: 0) > 0 }) return null
        // A post-impact living frame before the replacement vetoes the departure, even for one column.
        if (rows.any { r ->
                val p = r.payload as? ActiveHpBarMeasured
                r.at > impact.at && r.at < until && p?.side == side && p.filledFraction > 0 &&
                    p.fillColor in setOf("GREEN","YELLOW","RED") && r.confidence?.let { it in .8f..1f } == true
            }) return null
        val refs = listOfNotNull(owner, opponent, before, impact, cry) + when {
            last -> listOfNotNull(lastCount)
            lastActive -> priorLosses
            else -> listOfNotNull(replacement, benchBadge.takeIf { replacement == nextEntry })
        }
        return TerminalChargedFaintResolution(side, TeamLossCandidate(owner.id, owner.at, active.speciesName, species),
            cry.at, cry.id, refs.map { it.id }, if (lastActive) LAST else REPLACED)
    }
}
