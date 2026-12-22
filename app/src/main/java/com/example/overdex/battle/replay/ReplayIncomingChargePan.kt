package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.observation.ActiveHpBarMeasurement
import com.example.overdex.battle.observation.ChargedImpactHpSource
import com.example.overdex.battle.observation.ChargedImpactHpWatchPolicy
import com.example.overdex.battle.observation.IncomingChargePan
import java.util.TreeMap
import kotlin.math.abs

/** Older readers labeled the first centered outline with the expected recipient.
 * Qualify those readings once, by source time, before constructing HP evidence.
 * The unfiltered articles remain in the archive and in the inspection timeline. */
internal object ReplayIncomingChargePan {
    private val CAMERA = ChargedImpactHpSource.id(ActivePokemonSide.PLAYER)
    private const val PROFILE = "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS"
    private const val MARGIN = 2 * IncomingChargePan.EDGE_TOLERANCE

    data class Return(val from: Long, val measurement: ArchivedRealityArticle)
    data class Pending(val from: Long, val until: Long, val edge: Float)
    data class LiveImpact(
        val release: Long, val at: Long, val until: Long, val live: Float, val orangeEnd: Float,
        val sourceIds: List<String>,
    )
    data class Resolution(
        val disputedIds: Set<String>,
        val returns: Set<Return>,
        val pending: Set<Pending>,
        val liveImpacts: Set<LiveImpact>,
    )

    private data class PairFrame(val width: Int, val height: Int, val pair: IncomingChargePan, val player: ArchivedRealityArticle)

    fun resolve(
        articles: List<ArchivedRealityArticle>,
        samePair: (Long, Long) -> Boolean,
    ): Resolution {
        if (articles.none { it.sourceId == CAMERA || it.sourceId == PROFILE && !it.evidenceReferences.isNullOrEmpty() })
            return Resolution(emptySet(), emptySet(), emptySet(), emptySet())
        val disputed = mutableSetOf<String>()
        val returns = mutableSetOf<Return>()
        val pending = mutableSetOf<Pending>()
        val liveImpacts = mutableSetOf<LiveImpact>()
        for (match in articles.filter { it.monotonicTimeNanos != null }.groupBy { it.matchId }.values) {
            val frames = TreeMap(match.groupBy { it.monotonicTimeNanos!! })
            val pairs = TreeMap<Long, PairFrame>()
            for ((at, frame) in frames) ordinaryPair(at, frame)?.let { pairs[at] = it }
            for ((at, frame) in frames) {
                // A complete profile can arrive alone when the numeric reader
                // cannot settle the fill. It still needs an ownership check.
                if (frame.none { it.sourceId == CAMERA }) {
                    val prior = pairs.lowerEntry(at)?.value ?: continue
                    val upper = frame.singleOrNull { it.sourceId == PROFILE } ?: continue
                    val impact = survivingPan(frames, prior, at, upper) ?: continue
                    if (samePair(prior.pair.at, impact.until)) {
                        disputed += upper.articleId
                        liveImpacts += impact
                    }
                    continue
                }
                val camera = frame.singleOrNull { it.sourceId == CAMERA } ?: continue
                val bar = camera.payload as? ArchivedActiveHpBarMeasured ?: continue
                if (bar.side != "PLAYER" || !valid(camera, bar) || camera.evidenceReferences.isNullOrEmpty()) continue
                val before = pairs.lowerEntry(at)?.value ?: continue
                if (before.width != bar.sourceWidth || before.height != bar.sourceHeight) continue
                val prior = before.pair
                val profiles = frame.filter { it.sourceId == PROFILE }
                val profile = profiles.singleOrNull()?.payload as? ArchivedCompleteHpBarObserved
                // Repeated numeric readings may share one coalesced color profile.
                if (profiles.isNotEmpty() && (profile == null || !sameOutline(bar, profile) ||
                        profile.status != "LIVE_COLOR" || profile.liveColumns <= 0)) continue
                if (!prior.disputesPlayer(before.width, at, bar.measurement(camera),
                        profile?.interiorColumns, profile?.liveColumns, profile?.damageColumns ?: 0)) continue

                // A percentage match alone is insufficient. Require a second
                // recipient outline or a contradictory two-sided ordinary return.
                val end = at + ChargedImpactHpWatchPolicy.IMPACT_WINDOW_NANOS
                for ((time, rows) in frames.subMap(prior.at, false, end, true)) {
                    if (rows.any { interrupts(it, at) }) break
                    if (time <= at) continue
                    val normal = pairs[time]?.takeIf {
                        it.width == before.width && it.height == before.height &&
                            (it.pair.player.filledFraction - bar.filledFraction) * it.pair.player.width > MARGIN
                    }
                    val row = rows.singleOrNull { it.sourceId == PROFILE }
                    val recipient = recipientProfile(row, camera.evidenceReferences, bar, prior)
                    if (normal == null && recipient == null) continue
                    if (!samePair(prior.at, time)) break
                    disputed += camera.articleId
                    profiles.singleOrNull()?.let { disputed += it.articleId }
                    if (normal != null && verifiedReturn(normal, row, prior)) {
                        returns += Return(prior.at, normal.player)
                    } else if (recipient != null && recipient.liveColumns == 0 && recipient.coherentDamageColor == true) {
                        val through = confirmedEmptyAfter(frames, time, end, recipient, camera.evidenceReferences)
                        if (through != null && samePair(time, through - 1))
                            pending += Pending(time, through, recipient.damageColumns.toFloat() / recipient.interiorColumns)
                    }
                    break
                }
            }
        }
        return Resolution(disputed, returns, pending, liveImpacts)
    }

    /** Follow a profile-only pan across the release. The defender is seen
     * at its original edge just before impact and near the new live edge
     * afterwards. A reversal, unreadable return or intervening hit fails closed. */
    private fun survivingPan(
        frames: TreeMap<Long, List<ArchivedRealityArticle>>, prior: PairFrame, at: Long, upper: ArchivedRealityArticle,
    ): LiveImpact? {
        val p = upper.payload as? ArchivedCompleteHpBarObserved ?: return null
        if (upper.evidenceReferences.isNullOrEmpty() || (upper.confidence ?: 0f) !in .80f..1f ||
            p.sourceWidth != prior.width || p.sourceHeight != prior.height || !ReplaySliverExchange.whole(p, "PLAYER") ||
            p.status != "LIVE_COLOR" || !prior.pair.disputesPlayer(prior.width, at,
                ActiveHpBarMeasurement(p.barLeft, p.barTop, p.barRight, p.barBottom, 0f, upper.confidence!!),
                p.interiorColumns, p.liveColumns, p.damageColumns)) return null
        val window = frames.subMap(at, false, at + ChargedImpactHpWatchPolicy.IMPACT_WINDOW_NANOS, true)
        val profiles = window.entries.filter { (_, rows) -> rows.any { it.sourceId == PROFILE } }.take(3)
        if (profiles.size < 3) return null
        val (before, impact, after) = profiles
        val release = before.value.singleOrNull {
            (it.payload as? ArchivedChargedMoveEnergySpent)?.side == "OPPONENT"
        } ?: return null
        val initial = confirmedPlayer(before.value) ?: return null
        val last = confirmedPlayer(after.value) ?: return null
        val row = impact.value.singleOrNull { it.sourceId == PROFILE } ?: return null
        val hp = row.payload as? ArchivedCompleteHpBarObserved ?: return null
        if ((row.confidence ?: 0f) !in .80f..1f || row.evidenceReferences.isNullOrEmpty() ||
            !ReplaySliverExchange.whole(hp, "PLAYER") || hp.status != "LIVE_COLOR" || hp.liveColumns <= 0 ||
            hp.damageColumns <= MARGIN || hp.sourceWidth != p.sourceWidth || hp.sourceHeight != p.sourceHeight ||
            initial.sourceWidth != p.sourceWidth || initial.sourceHeight != p.sourceHeight ||
            last.sourceWidth != p.sourceWidth || last.sourceHeight != p.sourceHeight ||
            abs(hp.barTop - p.barTop) <= 2 * (p.barBottom - p.barTop) ||
            abs(hp.barLeft + hp.barRight - hp.sourceWidth) > hp.sourceWidth * .20f ||
            hp.appearanceStartedAtNanos != p.appearanceStartedAtNanos ||
            abs(initial.filledFraction - prior.pair.player.filledFraction) * hp.interiorColumns > MARGIN ||
            abs(last.filledFraction * hp.interiorColumns - hp.liveColumns) > MARGIN ||
            hp.liveColumns + hp.damageColumns > initial.filledFraction * hp.interiorColumns + MARGIN) return null
        if (frames.subMap(prior.pair.at, false, after.key, true).any { (time, rows) ->
                rows.any { interrupts(it, at) || it.payload is ArchivedChargedMoveEnergySpent && it != release ||
                    (it.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER" && time != before.key && time != after.key }
            }) return null
        val columns = hp.interiorColumns.toFloat()
        return LiveImpact(before.key, impact.key, after.key, hp.liveColumns / columns,
            (hp.liveColumns + hp.damageColumns) / columns, listOf(upper.articleId, row.articleId, release.articleId))
    }

    private fun confirmedPlayer(rows: List<ArchivedRealityArticle>): ArchivedActiveHpBarMeasured? {
        val reading = rows.singleOrNull { it.sourceId == "PLAYER_ACTIVE_HP_BAR_WITNESS" } ?: return null
        val hp = reading.payload as? ArchivedActiveHpBarMeasured ?: return null
        val row = rows.singleOrNull { it.sourceId == PROFILE } ?: return null
        val p = row.payload as? ArchivedCompleteHpBarObserved ?: return null
        return hp.takeIf { hp.side == "PLAYER" && valid(reading, hp) && hp.barRight <= p.sourceWidth / 2 &&
            (row.confidence ?: 0f) in .80f..1f && sameOutline(hp, p) && p.status == "LIVE_COLOR" &&
            p.liveColumns > 0 && abs(p.liveColumns - hp.filledFraction * p.interiorColumns) <= IncomingChargePan.EDGE_TOLERANCE }
    }

    private fun recipientProfile(
        row: ArchivedRealityArticle?, cues: List<String>, bar: ArchivedActiveHpBarMeasured, prior: IncomingChargePan,
    ): ArchivedCompleteHpBarObserved? {
        val p = row?.payload as? ArchivedCompleteHpBarObserved ?: return null
        if ((row.confidence ?: 0f) !in .80f..1f || row.evidenceReferences.orEmpty().none(cues::contains) ||
            p.sourceWidth != bar.sourceWidth || p.sourceHeight != bar.sourceHeight ||
            !ReplaySliverExchange.whole(p, "PLAYER") ||
            abs(p.barTop - bar.barTop) <= 2 * (bar.barBottom - bar.barTop) ||
            (p.appearanceStartedAtNanos ?: Long.MIN_VALUE) > prior.at) return null
        val higher = p.liveColumns > 0 && p.status == "LIVE_COLOR" &&
            p.liveColumns - bar.filledFraction * p.interiorColumns > MARGIN
        val bridges = p.damageColumns > 0 && (p.liveColumns > 0 || p.coherentDamageColor == true) &&
            abs(p.liveColumns + p.damageColumns - prior.player.filledFraction * p.interiorColumns) <= MARGIN
        return p.takeIf { higher || bridges }
    }

    private fun verifiedReturn(normal: PairFrame, row: ArchivedRealityArticle?, prior: IncomingChargePan): Boolean {
        val p = row?.payload as? ArchivedCompleteHpBarObserved ?: return false
        val hp = normal.pair.player.filledFraction
        return p.status == "LIVE_COLOR" && p.liveColumns > 0 && p.damageColumns == 0 &&
            (row.confidence ?: 0f) in .80f..1f && sameOutline(normal.player.payload as ArchivedActiveHpBarMeasured, p) &&
            abs(hp * p.interiorColumns - p.liveColumns) <= IncomingChargePan.EDGE_TOLERANCE &&
            (prior.player.filledFraction - hp) * p.interiorColumns > MARGIN
    }

    // Pending orange cannot prove zero. Only bridge to a separately recorded
    // faint and empty bar, stopping at the first intervening observation.
    private fun confirmedEmptyAfter(
        frames: TreeMap<Long, List<ArchivedRealityArticle>>, time: Long, end: Long,
        recipient: ArchivedCompleteHpBarObserved, cues: List<String>,
    ): Long? {
        val next = frames.subMap(time, false, minOf(end, time + 1_000_000_000L), true).entries.firstOrNull { (_, rows) ->
            rows.any { it.sourceId == PROFILE || (it.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER" ||
                interrupts(it, time) }
        } ?: return null
        if (next.value.none { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.side == "PLAYER" }) return null
        val row = next.value.singleOrNull { (it.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER" } ?: return null
        val empty = row.payload as ArchivedActiveHpBarMeasured
        return next.key.takeIf {
            row.sourceId == CAMERA && empty.fillColor == "EMPTY" && empty.filledFraction == 0f &&
                (row.confidence ?: 0f) in .80f..1f && sameOutline(empty, recipient) &&
                row.evidenceReferences.orEmpty().any(cues::contains)
        }
    }

    private fun ordinaryPair(at: Long, frame: List<ArchivedRealityArticle>): PairFrame? {
        val left = frame.singleOrNull { it.sourceId == "PLAYER_ACTIVE_HP_BAR_WITNESS" } ?: return null
        val right = frame.singleOrNull { it.sourceId == "OPPONENT_ACTIVE_HP_BAR_WITNESS" } ?: return null
        val p = left.payload as? ArchivedActiveHpBarMeasured ?: return null
        val o = right.payload as? ArchivedActiveHpBarMeasured ?: return null
        if (p.side != "PLAYER" || o.side != "OPPONENT" || !valid(left, p) || !valid(right, o) ||
            p.sourceWidth != o.sourceWidth || p.sourceHeight != o.sourceHeight ||
            p.barRight > p.sourceWidth!! / 2 || o.barLeft < p.sourceWidth / 2) return null
        return PairFrame(p.sourceWidth, p.sourceHeight!!, IncomingChargePan(at, p.measurement(left), o.measurement(right)), left)
    }

    private fun valid(row: ArchivedRealityArticle, bar: ArchivedActiveHpBarMeasured): Boolean =
        (row.confidence ?: 0f) in .80f..1f && bar.filledFraction in Float.MIN_VALUE..1f &&
            bar.fillColor != "EMPTY" && bar.barLeft >= 0 && bar.barTop >= 0 &&
            bar.barRight < (bar.sourceWidth ?: 0) && bar.barBottom < (bar.sourceHeight ?: 0) &&
            bar.barBottom > bar.barTop && bar.barRight - bar.barLeft >= 6 * (bar.barBottom - bar.barTop)

    private fun ArchivedActiveHpBarMeasured.measurement(row: ArchivedRealityArticle) =
        ActiveHpBarMeasurement(barLeft, barTop, barRight, barBottom, filledFraction, requireNotNull(row.confidence))

    private fun sameOutline(bar: ArchivedActiveHpBarMeasured, p: ArchivedCompleteHpBarObserved) =
        ReplaySliverExchange.whole(p, "PLAYER") && p.sourceWidth == bar.sourceWidth && p.sourceHeight == bar.sourceHeight &&
            abs(p.barLeft - bar.barLeft) <= 1 && abs(p.barRight - bar.barRight) <= 1 && abs(p.barTop - bar.barTop) <= 1 &&
            abs(p.barBottom - bar.barBottom) <= 1

    private fun interrupts(row: ArchivedRealityArticle, at: Long): Boolean =
        isReplayConnectionInterruption(row) || isReplayPlayerChargeCue(row) ||
            (row.monotonicTimeNanos!! > at && isReplayAttackIncomingCue(row)) ||
            when (val p = row.payload) {
                is ArchivedActiveHpBarDamageTickMeasured -> p.damagedSide == "PLAYER"
                is ArchivedChargedMoveEnergySpent -> p.side != "OPPONENT"
                is ArchivedActivePokemonFaintedWitnessed, is ArchivedMatchStarted, is ArchivedMatchEnded,
                is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
                is ArchivedScreenIgnoredByUser -> true
                else -> false
            }
}
