package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.CompleteHpBarObserved
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.ForcedReplacementPromptWitnessed
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.battle.custody.OpponentBattleResource
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.PlayerPokeBallCountMeasured
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.inference.TeamLossResolver
import com.example.overdex.battle.inference.VerifiedHpFaintObservation
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.reality.RealityArticle
import java.util.TreeMap

/** Only identities with an independent side and a confirmed name can hold an active stint. */
internal fun confirmedLiveIdentity(article: RealityArticle): ActivePokemonSpeciesWitnessed? {
    val identity = article.payload as? ActivePokemonSpeciesWitnessed ?: return null
    if (identity.speciesId == null || TeamLossResolver.speciesKey(identity.speciesName).isBlank() ||
        article.confidence?.let { it in .80f..1f } != true) return null
    val exact = identity.ocrMatchBasis?.startsWith("EXACT") == true
    val namedCard = identity.side == ActivePokemonSide.PLAYER && identity.ocrMatchBasis == "CONFIRMED_CARD_NICKNAME"
    val cited = article.evidenceReferences.orEmpty().distinct()
    val selectedLead = article.sourceId.id == "TEAM_SELECT_LEAD_INFERENCE" &&
        identity.side == ActivePokemonSide.PLAYER && identity.playerTeamSlot == 1 &&
        article.predecessorIds.isNotEmpty()
    return identity.takeIf {
        selectedLead || (exact || namedCard) && isSideLocatedSpeciesSource(article.sourceId.id) && cited.isNotEmpty() ||
            exact && article.sourceId.id == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && cited.size >= 2
    }
}

/** Live evidence for a single side, keyed by its original capture time and eventual article ID. */
internal class LiveOutgoingFaintReservations(private val side: ActivePokemonSide) {
    data class Resolution(
        val owner: ActivePokemonSpeciesWitnessed,
        val count: RealityArticle,
        val afterCount: Int,
        val evidenceIds: List<String>,
        val committed: Boolean,
    )

    data class Notice(val status: String, val owner: String, val source: RealityArticle, val evidenceIds: List<String>)

    private data class Count(val value: Int, val article: RealityArticle)
    private data class Reading(val hp: VerifiedHpFaintObservation.Hp, val article: RealityArticle)

    private val identities = TreeMap<Long, MutableList<RealityArticle>>()
    private val counts = TreeMap<Long, MutableList<Count>>()
    private val hp = TreeMap<Long, MutableList<Reading>>()
    private val prompts = TreeMap<Long, RealityArticle>()
    private val countCropTimes = mutableMapOf<String, Long>()
    private val articles = mutableMapOf<String, RealityArticle>()
    private val committed = mutableSetOf<String>()
    private val conflicting = mutableSetOf<String>()
    private val returnProofIds = mutableSetOf<String>()
    private val opened = mutableMapOf<String, String>()
    private val closedAsLiving = mutableSetOf<String>()
    private val notices = mutableListOf<Notice>()
    private var priorOwnerKeys = emptySet<Pair<Int?, String>>()
    private var start: Long? = null
    private var attemptAt = Long.MIN_VALUE
    private var end = Long.MAX_VALUE
    private var closed = false
    private var incomingByCount = emptyMap<String, String>()
    var resolutions = emptyList<Resolution>()
        private set

    fun blocksIncoming(countId: String, speciesName: String) =
        incomingByCount[countId] == TeamLossResolver.speciesKey(speciesName)

    fun takeNotices(): List<Notice> = notices.toList().also { notices.clear() }

    /** Preview can project to the HUD. Only a fully committed resolution can reach custody. */
    fun observe(article: RealityArticle, inTimeline: Boolean = true): Boolean {
        val at = article.monotonicTimeNanos ?: return false
        if (at < attemptAt) return false
        when (article.payload) {
            ObservationRestartedByUser, ScreenIgnoredByUser, ObservationSessionStoppedByUser -> {
                if (!inTimeline || at == attemptAt) return false
                attemptAt = at
                start = null
                end = Long.MAX_VALUE
                closed = article.payload != ObservationRestartedByUser
                identities.clear(); counts.clear(); hp.clear(); prompts.clear()
                articles.clear(); committed.clear(); conflicting.clear(); returnProofIds.clear()
                countCropTimes.clear(); priorOwnerKeys = emptySet()
                opened.clear(); closedAsLiving.clear(); notices.clear()
                return replace(emptyList())
            }
            MatchStarted -> {
                if (!inTimeline || closed) return false
                start = minOf(start ?: at, at)
                return reconcile()
            }
            is MatchEnded -> {
                if (!inTimeline) return false
                end = minOf(end, at)
                return reconcile()
            }
            else -> Unit
        }
        if (closed || at > end) return false
        if (article.payload is CropCaptured) {
            if (!inTimeline || !isCountCrop(article)) return false
            countCropTimes[article.id.value] = at
            return counts.values.asSequence().flatten().any { article.id.value in it.article.evidenceReferences.orEmpty() } && reconcile()
        }
        val identity = confirmedLiveIdentity(article)?.takeIf { it.side == side }
        val count = nativeCount(article)
        val reading = nativeHp(article)
        val prompt = side == ActivePokemonSide.PLAYER && article.payload is ForcedReplacementPromptWitnessed &&
            article.sourceId.id == "FORCED_REPLACEMENT_MESSAGE_WITNESS" && !article.evidenceReferences.isNullOrEmpty()
        if (identity == null && count == null && reading == null && !prompt) return false
        val id = article.id.value
        val previous = articles[id]
        val firstCommit = inTimeline && committed.add(id)
        if (previous != null) {
            if (previous.payload != article.payload || previous.sourceId != article.sourceId || previous.at != at) {
                conflicting += id
                return reconcile()
            }
            if (firstCommit) articles[id] = article
            return firstCommit && (identity != null || count != null || resolutions.any { id in it.evidenceIds } ||
                reading != null && nearReturn(at)) && reconcile()
        }
        articles[id] = article
        if (identity != null) identities.getOrPut(at) { mutableListOf() }.add(article)
        if (count != null) counts.getOrPut(at) { mutableListOf() }.add(Count(count, article))
        if (reading != null) {
            hp.getOrPut(at) { mutableListOf() }.add(Reading(reading, article))
            trimHp()
        }
        if (prompt) prompts[at] = article
        // Ordinary HP frames outside the intervals around measured count changes
        // cannot alter a reservation's independent proof.
        if (reading != null && counts.subMap(at - HANDOFF_WINDOW, true, at + HANDOFF_WINDOW, true)
                .values.flatten().none { it.value < 3 } && !nearReturn(at)) return false
        return reconcile()
    }

    private fun reconcile(): Boolean {
        val go = start ?: return replace(emptyList())
        val handoffs = identities.headMap(end, true).entries.mapNotNull { (_, frame) ->
            frame.firstOrNull()?.takeIf { frame.none { it.id.value in conflicting } &&
                frame.map { identityKey(it) }.distinct().size == 1 }
        }.fold(mutableListOf<RealityArticle>()) { changes, identity ->
            if (changes.lastOrNull()?.let(::identityKey) != identityKey(identity)) changes += identity
            changes
        }
        val countFrames = counts.headMap(end, true).values
        val invalidTimes = countFrames.filter { frame ->
            frame.any { it.article.id.value in conflicting } || frame.map { it.value }.distinct().size != 1
        }.map { it.first().article.at }
        priorOwnerKeys = handoffs.dropLast(1).mapTo(mutableSetOf(), ::identityKey)
        val newNotice = reconcileNotices(go, handoffs, countFrames.map { it.first() }, invalidTimes.toSet())
        val results = mutableListOf<Resolution>()
        val incomingNames = mutableMapOf<String, String>()
        var baseline: Count? = null
        for (count in countFrames.map { it.first() }) {
            if (count.article.at < go - HANDOFF_WINDOW || count.article.at in invalidTimes) continue
            val before = baseline
            if (before != null && count.value > before.value) continue
            // The badge can retain its old count during entry. Keep the count
            // from before that handoff available for a delayed real decrease.
            if (before != null && count.value == before.value && handoffs.drop(1).any {
                    it.at > before.article.at && count.article.at - it.at in 0 until HANDOFF_WINDOW
                }) continue
            baseline = count
            if (before == null || before.value - count.value != 1 || count.article.at < go) continue
            if (invalidTimes.any { it in before.article.at..count.article.at }) continue
            val changes = handoffs.filter { it.at > before.article.at && it.at <= count.article.at + HANDOFF_WINDOW }
                .filterNot { it === handoffs.firstOrNull() }
            val incoming = changes.singleOrNull() ?: continue
            if (kotlin.math.abs(incoming.at - count.article.at) > HANDOFF_WINDOW) continue
            val outgoing = handoffs.getOrNull(handoffs.indexOf(incoming) - 1) ?: continue
            // While this handoff's outgoing loss is unsettled, an incoming
            // badge must not inherit the earlier count by elimination.
            incomingNames[count.article.id.value] = identityKey(incoming).second
            val selectedLead = outgoing.sourceId.id == "TEAM_SELECT_LEAD_INFERENCE" && outgoing.at == go
            if (outgoing.at > before.article.at && !selectedLead) continue
            val frames = identities.subMap(outgoing.at, true, maxOf(incoming.at, count.article.at), true)
            if (frames.values.any { frame -> frame.any { it.id.value in conflicting } ||
                    frame.map { identityKey(it) }.distinct().size > 1 }) continue
            val proof = proof(outgoing, incoming, before, count) ?: continue
            val evidence = listOf(before.article, count.article, outgoing, incoming) + proof
            val ids = evidence.map { it.id.value }.distinct()
            results += Resolution(outgoing.payload as ActivePokemonSpeciesWitnessed,
                articles.getValue(count.article.id.value), count.value, ids, ids.all { it in committed })
        }
        return replace(results, incomingNames) || newNotice
    }

    private fun reconcileNotices(go: Long, handoffs: List<RealityArticle>, counts: List<Count>, invalidTimes: Set<Long>): Boolean {
        val previousSize = notices.size
        handoffs.zipWithNext().forEachIndexed { index, (outgoing, incoming) ->
            val outgoingId = outgoing.id.value
            val incomingId = incoming.id.value
            if (incoming.at < go || outgoingId !in committed || incomingId !in committed ||
                identities.subMap(outgoing.at, true, incoming.at, true).values.any { frame ->
                    frame.any { it.id.value in conflicting } || frame.map(::identityKey).distinct().size > 1
                }) return@forEachIndexed
            val owner = (outgoing.payload as ActivePokemonSpeciesWitnessed).speciesName
            val basis = listOf(outgoingId, incomingId)
            if (opened.putIfAbsent(incomingId, outgoingId) == null) {
                notices += Notice("OUTGOING_IDENTITY_UNCONFIRMED", owner, incoming, basis)
            }
            if (opened[incomingId] != outgoingId || incomingId in closedAsLiving) return@forEachIndexed
            val returned = livingReturn(outgoing, incoming, committedOnly = true)
            if (returned != null) {
                val (badge, hp) = returned
                returnProofIds += hp.article.id.value
                notices += Notice("LIVING_SWITCH_OUTGOING_RETURNED", owner, hp.article,
                    basis + listOf(badge.id.value, hp.article.id.value))
                closedAsLiving += incomingId
                return@forEachIndexed
            }
            val freshAfter = incoming.at + HANDOFF_WINDOW
            val until = minOf(end, incoming.at + UNCHANGED_COUNT_WINDOW, handoffs.getOrNull(index + 2)?.at?.minus(1) ?: end)
            val before = counts.lastOrNull { it.article.at < incoming.at } ?: return@forEachIndexed
            val beforeFrames = sourceCropTimes(before) ?: return@forEachIndexed
            if (beforeFrames.any { it >= incoming.at }) return@forEachIndexed
            val after = counts.firstOrNull { row ->
                row.value == before.value && row.article.at in freshAfter..until &&
                    sourceCropTimes(row)?.all { it in freshAfter..until } == true
            } ?: return@forEachIndexed
            val afterAt = requireNotNull(sourceCropTimes(after)).max()
            if (invalidTimes.any { it in before.article.at..afterAt } || counts.any {
                    it.article.at in before.article.at..afterAt && it.value != before.value
                }) return@forEachIndexed
            closedAsLiving += incomingId
            notices += Notice("LIVING_SWITCH_UNCHANGED_COUNT", owner, after.article,
                basis + listOf(before.article.id.value, after.article.id.value))
        }
        return notices.size != previousSize
    }

    private fun nearReturn(at: Long): Boolean = priorOwnerKeys.isNotEmpty() &&
        identities.subMap(at - HANDOFF_WINDOW, true, at, false).values.any { frame ->
            frame.any { identityKey(it) in priorOwnerKeys }
        }

    private fun sourceCropTimes(count: Count): List<Long>? {
        if (count.article.id.value !in committed) return null
        val refs = count.article.evidenceReferences.orEmpty().distinct()
        return refs.mapNotNull(countCropTimes::get).takeIf { it.size == 2 && it.distinct().size == 2 && refs.size == 2 }
    }

    private fun isCountCrop(article: RealityArticle): Boolean {
        val provenance = (article.payload as CropCaptured).cropProvenance
        return when (side) {
            ActivePokemonSide.PLAYER -> provenance.cropName == BattleCropContracts.playerPokeBalls.cropName &&
                article.sourceId.id == BattleWitnessContracts.playerPokeBallsCapture.witnessId
            ActivePokemonSide.OPPONENT -> provenance.cropName == BattleCropContracts.opponentPokeBalls.cropName &&
                article.sourceId.id in setOf(BattleWitnessContracts.opponentPokeBallsCapture.witnessId,
                    "OPPONENT_POKE_BALLS_NATIVE_CAPTURE")
        }
    }

    private fun trimHp() {
        val cutoff = hp.lastKey() - HP_LOOKBACK
        val pinnedIds = resolutions.flatMapTo(mutableSetOf()) { it.evidenceIds } + returnProofIds
        val frames = hp.entries.iterator()
        while (frames.hasNext()) {
            val (at, readings) = frames.next()
            if (at >= cutoff && hp.size <= MAX_HP_FRAMES) break
            if (readings.any { it.article.id.value in pinnedIds }) continue
            for (reading in readings) {
                val id = reading.article.id.value
                articles.remove(id)
                committed.remove(id)
                conflicting.remove(id)
            }
            frames.remove()
        }
    }

    private fun proof(outgoing: RealityArticle, incoming: RealityArticle, before: Count, count: Count): List<RealityArticle>? {
        val until = minOf(end, count.article.at + HANDOFF_WINDOW, incoming.at + HANDOFF_WINDOW)
        val returned = livingReturn(outgoing, incoming)
        if (returned != null) {
            if (returned.second.article.id.value in committed) returnProofIds += returned.second.article.id.value
            return null
        }
        val next = identities.tailMap(incoming.at, false).values.flatten().firstOrNull {
            identityKey(it) != identityKey(incoming)
        }
        livingHp(maxOf(count.article.at, incoming.at), minOf(until, next?.at?.minus(1) ?: until), incoming.at)?.let {
            return listOf(it.article)
        }
        val from = maxOf(before.article.at, outgoing.at, count.article.at - HANDOFF_WINDOW)
        if (from >= incoming.at) return null
        prompts.subMap(from, false, incoming.at, false).values.lastOrNull { it.id.value !in conflicting }
            ?.let { return listOf(it) }
        val bars = hp.subMap(from, false, incoming.at, false).values.mapNotNull(::uncontested)
        val empty = bars.lastOrNull { it.hp.color == "EMPTY" } ?: return null
        val red = bars.lastOrNull { it.hp.at < empty.hp.at } ?: return null
        if (red.hp.color != "RED" || red.hp.fraction > TerminalHpWatchPolicy.MAX_RED_FRACTION ||
            empty.hp.at - red.hp.at >= TerminalHpWatchPolicy.MAX_BURST_NANOS ||
            !VerifiedHpFaintResolver.near(red.hp, empty.hp) || bars.any { it.hp.at > empty.hp.at }) return null
        return listOf(red.article, empty.article)
    }

    private fun livingReturn(outgoing: RealityArticle, incoming: RealityArticle, committedOnly: Boolean = false): Pair<RealityArticle, Reading>? {
        val key = identityKey(outgoing)
        val later = identities.subMap(incoming.at, false, end, true).values.flatten()
        for (badge in later) {
            if (identityKey(badge) != key || badge.id.value in conflicting || committedOnly && badge.id.value !in committed) continue
            val next = later.firstOrNull { it.at >= badge.at && identityKey(it) != key }
            val until = minOf(end, badge.at + HANDOFF_WINDOW, next?.at?.minus(1) ?: end)
            val hp = livingHp(badge.at, until, badge.at, committedOnly) ?: continue
            return badge to hp
        }
        return null
    }

    private fun livingHp(after: Long, until: Long, appearanceAt: Long, committedOnly: Boolean = false): Reading? = if (after >= until) null else
        hp.subMap(after, false, until, true).values.asSequence().mapNotNull(::uncontested)
            .firstOrNull { reading ->
                val recordedAppearance = (reading.article.payload as? CompleteHpBarObserved)?.appearanceStartedAtNanos
                reading.hp.fraction > 0f && (!committedOnly || reading.article.id.value in committed) &&
                    (recordedAppearance == null || recordedAppearance in appearanceAt..reading.hp.at)
            }

    private fun uncontested(frame: List<Reading>): Reading? = frame.singleOrNull()?.takeUnless {
        it.article.id.value in conflicting
    }

    private fun replace(next: List<Resolution>, incoming: Map<String, String> = emptyMap()): Boolean {
        if (next == resolutions && incoming == incomingByCount) return false
        resolutions = next
        incomingByCount = incoming
        return true
    }

    private fun nativeCount(article: RealityArticle): Int? {
        if (article.sourceId.id != "${side.name}_POKE_BALLS_WITNESS" ||
            article.evidenceReferences.orEmpty().distinct().size < 2) return null
        return when (val reading = article.payload) {
            is PlayerPokeBallCountMeasured -> reading.visibleCount.takeIf { side == ActivePokemonSide.PLAYER &&
                reading.maximumCount == 3 && it in 1..3 }
            is OpponentBattleResourceCountMeasured -> reading.visibleCount.takeIf { side == ActivePokemonSide.OPPONENT &&
                reading.maximumCount == 3 && reading.resource == OpponentBattleResource.POKE_BALLS && it in 1..3 }
            else -> null
        }
    }

    private fun nativeHp(article: RealityArticle): VerifiedHpFaintObservation.Hp? {
        val observation = when (val bar = article.payload) {
            is ActiveHpBarMeasured -> {
                if (bar.side != side || article.sourceId.id != "${side.name}_ACTIVE_HP_BAR_WITNESS" || bar.fillColor == null) return null
                VerifiedHpFaintObservation.Hp(article.id.value, article.at, bar.barLeft, bar.barTop, bar.barRight,
                    bar.barBottom, bar.filledFraction, bar.fillColor, bar.sourceWidth, bar.sourceHeight, article.confidence,
                    trackedBattlefieldSource = true)
            }
            is CompleteHpBarObserved -> {
                if (bar.side != side || article.sourceId.id != "COMPLETE_${side.name}_HP_BAR_FRAME_WITNESS" ||
                    !article.evidenceReferences.isNullOrEmpty() || bar.status != "LIVE_COLOR" ||
                    bar.interiorColumns !in 1..(bar.barRight - bar.barLeft)) return null
                if (settledHpPercent(bar.liveColumns, bar.interiorColumns, bar.damageColumns, bar.unmaskedUncertainColumns) == null) return null
                VerifiedHpFaintObservation.Hp(article.id.value, article.at, bar.barLeft, bar.barTop, bar.barRight,
                    bar.barBottom, bar.liveColumns.toFloat() / bar.interiorColumns, null, bar.sourceWidth, bar.sourceHeight,
                    article.confidence, trackedBattlefieldSource = true)
            }
            else -> return null
        }
        return observation.takeIf(VerifiedHpFaintResolver::valid)
    }

    private fun identityKey(article: RealityArticle): Pair<Int?, String> {
        val identity = article.payload as ActivePokemonSpeciesWitnessed
        return identity.speciesId to TeamLossResolver.speciesKey(identity.speciesName)
    }

    private val RealityArticle.at get() = requireNotNull(monotonicTimeNanos)

    private companion object {
        const val HANDOFF_WINDOW = 3_000_000_000L
        const val UNCHANGED_COUNT_WINDOW = 6_000_000_000L
        const val HP_LOOKBACK = 30_000_000_000L
        const val MAX_HP_FRAMES = 768
    }
}
