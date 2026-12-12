package com.example.overdex.battle.observation

import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.RealityArticle

/** Scheduling only. Neither resting the badge reader nor waiting for audio publishes an identity. */
internal class PlayerBadgeReadPolicy {
    private var start: Long? = null
    private var lead: PlayerTeamSlotConfigured? = null
    private var openingCry: Pair<Int, Long>? = null
    private var opponent: ActivePokemonSpeciesWitnessed? = null
    private var opponentAt = Long.MIN_VALUE
    private var confirmed: String? = null
    private var confirmedAt = Long.MIN_VALUE
    private var changedAt = Long.MIN_VALUE
    private var pendingEntry: Pair<String, Long>? = null

    fun changed(at: Long) {
        if (at < confirmedAt || at < changedAt) return
        changedAt = at
        confirmed = null
        pendingEntry = null
        lead = null
    }

    fun badge(name: String, at: Long) {
        if (at < changedAt || at < confirmedAt) return
        confirmed = name
        confirmedAt = at
        lead = null
        pendingEntry = null
    }

    fun observe(article: RealityArticle, selectedLead: PlayerTeamSlotConfigured? = null) {
        val at = article.monotonicTimeNanos ?: return
        when (val p = article.payload) {
            MatchStarted -> if (start == null) {
                start = at
                if (changedAt < at && confirmed == null) lead = selectedLead
            }
            is BattleCryLocalized -> if ((start == null || p.speciesId == lead?.speciesId) &&
                article.sourceId.id == "LOCALIZED_BATTLE_CRY_WITNESS" && p.durationNanos > 0 &&
                p.referenceSha256.isNotBlank() && p.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f &&
                (start == null || start?.let { at - it in -2_000_000_000L..OPENING_WINDOW } == true)) openingCry = p.speciesId to at
            is ActivePokemonSpeciesWitnessed -> if (p.side == ActivePokemonSide.OPPONENT && at >= opponentAt &&
                isSideLocatedSpeciesSource(article.sourceId.id)) {
                opponent = p
                opponentAt = at
                pendingEntry?.let { (name, entered) ->
                    if (p.speciesName.equals(name, true) && at >= entered) pendingEntry = null
                }
                if (lead != null && (p.speciesId == lead?.speciesId || p.speciesName.equals(lead?.speciesName, true))) changed(at)
            } else if (p.side == ActivePokemonSide.PLAYER && at >= confirmedAt &&
                !(confirmed ?: lead?.speciesName ?: p.speciesName).equals(p.speciesName, true)) changed(at)
            is ActivePokemonFaintedWitnessed -> if (p.side == ActivePokemonSide.PLAYER &&
                (p.speciesName == null || confirmed == null || p.speciesName.equals(confirmed, true))) changed(at)
            is ForcedReplacementPromptWitnessed -> changed(at)
            is PlayerTeamRosterConfirmation -> if (p.confirmed && start?.let { at >= it } == true) changed(at)
            is PlayerTeamSlotConfigured -> if (start?.let { at >= it } == true) changed(at)
            is RawTestimony -> if (article.sourceId.id == "ANNOUNCEMENT_WITNESS" && at > confirmedAt && confirmed != null) {
                val entry = EntryAnnouncementSpeciesTextResolver.entryField(p.data as? String ?: return) ?: return
                if (!entry.equals(confirmed, true) && !(opponent?.speciesName.equals(entry, true) && opponentAt >= at)) {
                    if (pendingEntry?.first?.equals(entry, true) != true) pendingEntry = entry to at
                }
            }
            else -> return
        }
        val member = lead ?: return
        val started = start ?: return
        val cry = openingCry?.takeIf { it.first == member.speciesId && it.second - started in -2_000_000_000L..OPENING_WINDOW }?.second ?: return
        if (confirmed == null && opponent?.speciesId != null && opponentAt - started in -2_000_000_000L..OPENING_WINDOW &&
            opponent?.speciesId != member.speciesId && changedAt < cry) {
            confirmed = member.speciesName
            confirmedAt = cry
        }
    }

    fun requiresRecheck() = changedAt != Long.MIN_VALUE && confirmed == null

    fun resting(now: Long): Boolean {
        val pending = pendingEntry
        if (pending != null && now - pending.second >= ENTRY_GRACE) changed(pending.second)
        return confirmed != null || lead != null && start?.let { now - it in 0..OPENING_WINDOW } == true
    }

    companion object {
        private const val OPENING_WINDOW = 8_000_000_000L
        private const val ENTRY_GRACE = 3_000_000_000L
    }
}
