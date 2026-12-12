package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.FastMoveUseEvidence
import kotlinx.serialization.Serializable

@Serializable
data class ReplayRetainedDepartureReading(val cropArticleId: String, val sha256: String)

/** Scoped to a last-player charged exchange; an image cue is not itself a faint. */
internal object ReplayRetainedDeparture {
    const val BASIS = "REPLAY_RETAINED_DEPARTURE_AND_CHARGED_DAMAGE"
    private const val SECOND = 1_000_000_000L
    data class Finish(val faint: ReplayKnockout, val credit: ReplayFinishingChargeAssociation?)

    fun candidate(row: ArchivedRealityArticle, end: Long): Boolean {
        val crop = row.payload as? ArchivedCropCaptured ?: return false
        return row.sourceId == "PLAYER_TERMINAL_VISUAL_CAPTURE" && crop.cropName == "PlayerTerminalVisualCrop" &&
            row.monotonicTimeNanos?.let { end - it in 1..8 * SECOND } == true &&
            crop.overlayBounds == null && crop.mediaType == "image/png" && crop.byteCount in 1..1_000_000 &&
            crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png" &&
            crop.sourceWidth in 240..4320 && crop.sourceHeight in 420..7680 &&
            crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
            crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight &&
            (crop.cropRight - crop.cropLeft).toLong() * (crop.cropBottom - crop.cropTop) <= 600_000
    }

    /** A dispersed, localized bright cluster in player territory, not a single white area.
     * Work in a normalized grid so Replay can apply the same check at different resolutions. */
    fun inspect(row: ArchivedRealityArticle, pixel: (Int, Int) -> Int): ReplayRetainedDepartureReading? {
        val crop = row.payload as? ArchivedCropCaptured ?: return null
        val left = crop.sourceWidth * 3 / 100
        val right = crop.sourceWidth * 45 / 100
        val top = crop.sourceHeight * 63 / 100
        val bottom = crop.sourceHeight * 92 / 100
        if (left < crop.cropLeft || right > crop.cropRight || top < crop.cropTop || bottom > crop.cropBottom) return null
        val w = 144
        val h = 216
        val bright = BooleanArray(w * h) { i ->
            val p = pixel(left + (i % w) * (right - left) / w, top + (i / w) * (bottom - top) / h)
            (p ushr 24) == 255 && (p ushr 16 and 255) >= 200 &&
                (p ushr 8 and 255) >= 235 && (p and 255) >= 245
        }
        if (bright.count { it } !in bright.size / 40..bright.size / 5) return null
        val stack = IntArray(bright.size)
        val centers = mutableListOf<Pair<Int, Int>>()
        var hasCore = false
        for (i in bright.indices) {
            if (!bright[i]) continue
            var size = 0
            var head = 0
            var tail = 1
            var xs = 0
            var ys = 0
            stack[0] = i
            bright[i] = false
            while (head < tail) {
                val p = stack[head++]
                val x = p % w
                val y = p / w
                size++; xs += x; ys += y
                fun push(n: Int) {
                    if (bright[n]) { bright[n] = false; stack[tail++] = n }
                }
                if (x > 0) push(p - 1)
                if (x < w - 1) push(p + 1)
                if (y > 0) push(p - w)
                if (y < h - 1) push(p + w)
            }
            if (size in 12..1800) centers += xs / size to ys / size
            if (size in 240..1800) hasCore = true
        }
        if (!hasCore || centers.size !in 5..20 ||
            centers.maxOf { it.first } - centers.minOf { it.first } < w / 3 ||
            centers.maxOf { it.second } - centers.minOf { it.second } < h / 3) return null
        return ReplayRetainedDepartureReading(row.articleId, crop.sha256)
    }

    fun resolve(
        input: List<ArchivedRealityArticle>, readings: List<ReplayRetainedDepartureReading>,
        actorAt: (String, Long) -> ReplayCombatant?, appearanceAt: (String, Long) -> Long,
        nextAppearance: (String, Long) -> Long?, confirmedBlocked: (String) -> Boolean,
    ): Finish? {
        if (readings.isEmpty()) return null
        val rows = input.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val end = rows.singleOrNull { it.payload is ArchivedMatchEnded } ?: return null
        if ((end.payload as ArchivedMatchEnded).result != "LOSS") return null
        val endAt = end.monotonicTimeNanos!!
        val start = rows.lastOrNull { it.payload is ArchivedMatchStarted && it.monotonicTimeNanos!! < endAt }
            ?.monotonicTimeNanos ?: return null
        return readings.distinct().mapNotNull { reading ->
            val frame = rows.singleOrNull { it.articleId == reading.cropArticleId && candidate(it, endAt) }
                ?: return@mapNotNull null
            if ((frame.payload as ArchivedCropCaptured).sha256 != reading.sha256) return@mapNotNull null
            val at = frame.monotonicTimeNanos!!
            val move = rows.singleOrNull {
                it.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
                    (it.payload as? ArchivedChargedMoveEnergySpent)?.side == "OPPONENT" &&
                    at - it.monotonicTimeNanos!! in SECOND..5 * SECOND
            } ?: return@mapNotNull null
            val moveAt = move.monotonicTimeNanos!!
            val charge = move.payload as ArchivedChargedMoveEnergySpent
            if (charge.moveName.isBlank()) return@mapNotNull null
            val owner = actorAt("OPPONENT", moveAt) ?: return@mapNotNull null
            val player = actorAt("PLAYER", moveAt) ?: return@mapNotNull null
            if (!charge.speciesName.equals(owner.speciesName, true) || player.speciesId == null) return@mapNotNull null
            val playerAt = appearanceAt("PLAYER", moveAt)
            val ownerAt = appearanceAt("OPPONENT", moveAt)
            if (playerAt !in start..moveAt || ownerAt !in start..moveAt ||
                nextAppearance("PLAYER", moveAt)?.let { it <= endAt } == true ||
                nextAppearance("OPPONENT", moveAt)?.let { it <= at } == true) return@mapNotNull null
            val ball = rows.lastOrNull {
                it.sourceId == "PLAYER_POKE_BALLS_WITNESS" && it.payload is ArchivedPlayerPokeBallCountMeasured &&
                    it.monotonicTimeNanos!! in maxOf(start, moveAt - 45 * SECOND)..moveAt
            } ?: return@mapNotNull null
            if ((ball.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount != 1) return@mapNotNull null
            val bars = rows.filter {
                it.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" &&
                    (it.payload as? ArchivedCompleteHpBarObserved)?.let { p ->
                        p.side == "PLAYER" && ReplaySliverExchange.whole(p, "PLAYER") &&
                            p.appearanceStartedAtNanos != null &&
                            appearanceAt("PLAYER", p.appearanceStartedAtNanos) == playerAt
                    } == true && it.confidence?.let { c -> c in .8f..1f } == true
            }
            val damage = bars.lastOrNull { it.monotonicTimeNanos!! in (moveAt + 1) until at }
                ?: return@mapNotNull null
            val damageAt = damage.monotonicTimeNanos!!
            val before = bars.lastOrNull { it.monotonicTimeNanos!! in maxOf(playerAt, moveAt - SECOND) until damageAt }
                ?: return@mapNotNull null
            val low = before.payload as ArchivedCompleteHpBarObserved
            val impacted = damage.payload as ArchivedCompleteHpBarObserved
            if (damageAt < moveAt || at - damageAt !in 1..2 * SECOND ||
                damageAt - before.monotonicTimeNanos!! !in 1..2 * SECOND ||
                low.status != "LIVE_COLOR" || low.liveColumns !in 1..(low.interiorColumns / 5) ||
                !ReplaySliverExchange.inBattlePosition(low) || impacted.sourceWidth != low.sourceWidth ||
                impacted.sourceHeight != low.sourceHeight || impacted.liveColumns != 0 ||
                impacted.damageColumns < low.liveColumns - 1 || impacted.status !in setOf("DAMAGE_COLOR", "UNRESOLVED_COLOR") ||
                kotlin.math.abs(impacted.barLeft + impacted.barRight - impacted.sourceWidth) > impacted.sourceWidth / 10)
                return@mapNotNull null
            val interval = rows.filter { it.monotonicTimeNanos!! in (moveAt + 1) until endAt }
            if (interval.any { row ->
                when (val p = row.payload) {
                    is ArchivedAttackIncoming, is ArchivedGetReadyWitnessed, is ArchivedChargedMoveEnergySpent,
                    is ArchivedObservationSessionStoppedByUser, is ArchivedObservationRestartedByUser,
                    is ArchivedScreenIgnoredByUser -> true
                    is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                    is ArchivedActivePokemonSpeciesWitnessed -> p.side == "PLAYER" &&
                        (p.speciesId != player.speciesId || row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS")
                    is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount > 1
                    is ArchivedActivePokemonFaintedWitnessed -> row.monotonicTimeNanos!! > moveAt &&
                        p.side == "PLAYER" && p.speciesId != player.speciesId
                    is ArchivedCompleteHpBarObserved -> p.side == "PLAYER" && p.status == "LIVE_COLOR" &&
                        p.liveColumns > 0 && row.monotonicTimeNanos!! > damageAt
                    is ArchivedActiveHpBarMeasured -> p.side == "PLAYER" && p.filledFraction > 0f &&
                        row.monotonicTimeNanos!! > damageAt && p.fillColor in setOf("RED", "YELLOW", "GREEN")
                    is ArchivedRawText -> p.value.contains("surrender", true) || p.value.contains("conceded", true)
                    else -> false
                }
            }) return@mapNotNull null
            val refs = listOf(before.articleId, damage.articleId, ball.articleId, frame.articleId, end.articleId)
            val departure = ReplayTimeBound(at, frame.articleId)
            val faint = ReplayKnockout("PLAYER", player.speciesName, playerAt, at, at, null, refs,
                basis = BASIS, timing = ReplayFaintTiming.Window(ReplayTimeBound(before.monotonicTimeNanos!!, before.articleId), departure))
            Finish(faint, ReplayFinishingChargeAssociation("OPPONENT", owner.speciesName, ownerAt,
                "PLAYER", player.speciesName, playerAt, charge.moveName, moveAt, at, damageAt, null,
                listOf(move.articleId), refs, emptyList(), basis = BASIS, departedBy = departure,
                impactSupportArticleIds = listOf(damage.articleId)).takeUnless { confirmedBlocked(move.articleId) })
        }.singleOrNull()
    }
}
