package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.history.battleRecordMode
import com.example.overdex.model.BattleMode
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.inference.TerminalCollapseSequences
import com.example.overdex.battle.inference.TerminalEffectFrame
import com.example.overdex.battle.inference.TerminalWhiteCoreSequences
import com.example.overdex.battle.observation.settledHpPercent
import com.example.overdex.battle.replay.ArchivedImpactFrameRecognizer
import com.example.overdex.battle.replay.ReplayEndingAnnouncements
import com.example.overdex.battle.replay.ReplayHpEvidence
import com.example.overdex.battle.replay.ReplaySliverExchange
import com.example.overdex.battle.replay.isReplayAttackIncomingCue
import com.example.overdex.battle.replay.isReplayConnectionInterruption
import com.example.overdex.battle.replay.isReplayPlayerChargeCue
import java.io.IOException
import kotlin.math.abs

/** A surviving exit by both active combatants supports a likely concession. The result supplies the side. */
internal object MatchEndConcession {
    const val SOURCE = "MATCH_END_INFERRED_CONCESSION"
    private const val BASIS = "BOTH_LIVING_HP_AND_DARK_TRANSITION"
    private const val SECOND = 1_000_000_000L
    private const val MAX_CROPS = 16
    private val hash = Regex("[0-9a-f]{64}")
    private val sides = listOf("PLAYER", "OPPONENT")

    data class Decision(
        val concedingSide: String, val result: String, val atNanos: Long, val resultAtNanos: Long,
        val firstLivingHpAtNanos: Long, val lastLivingHpAtNanos: Long, val sourceArticleIds: List<String>,
        val reviewedQte: Boolean = false,
    )

    private data class Exchange(
        val fields: List<ArchivedRealityArticle>,
        val bars: List<ArchivedRealityArticle>, val end: ArchivedRealityArticle,
    ) {
        val first get() = fields.first()
        val result get() = (end.payload as ArchivedMatchEnded).result
        val decision get() = Decision(if (result == "WIN") "OPPONENT" else "PLAYER", result,
            first.monotonicTimeNanos!!, end.monotonicTimeNanos!!, bars.minOf { it.monotonicTimeNanos!! },
            bars.maxOf { it.monotonicTimeNanos!! },
            (bars + fields + end).map { it.articleId })
    }

    fun candidateCrops(archive: MatchArchive): List<ArchivedRealityArticle> =
        exchanges(archive).flatMap { it.fields }.distinctBy { it.articleId }

    suspend fun review(archive: MatchArchive, read: (ArchivedCropCaptured) -> ByteArray?): MatchArchive {
        if (archive.articles.any { it.matchId == archive.matchId && it.sourceId == SOURCE }) return archive
        val darkByHash = mutableMapOf<String, Boolean>()
        val darkIds = candidateCrops(archive).filter { row ->
            val crop = row.payload as ArchivedCropCaptured
            darkByHash.getOrPut(crop.sha256) {
                val bytes = try { read(crop) } catch (_: IOException) { null }
                if (bytes == null || bytes.size.toLong() != crop.byteCount || statSoundSha256(bytes) != crop.sha256)
                    return@getOrPut false
                val bitmap = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft,
                    crop.cropBottom - crop.cropTop) ?: return@getOrPut false
                try { ReplayEndingAnnouncements.isDarkField(bitmap, crop) } finally { bitmap.recycle() }
            }
        }.map { it.articleId }
        return resolve(archive, darkIds)
    }

    fun resolve(archive: MatchArchive, darkCropIds: Collection<String>): MatchArchive {
        if (darkCropIds.size < 2 || archive.articles.any { it.matchId == archive.matchId && it.sourceId == SOURCE }) return archive
        val exchange = find(archive, darkCropIds) ?: return archive
        val decision = exchange.decision
        val row = exchange.first.copy(articleId = "${exchange.end.articleId}:likely-concession", sourceId = SOURCE,
            payload = ArchivedRawText("$BASIS ${decision.concedingSide}"), sequenceNumber = null, confidence = null,
            recordedAt = archive.articles.maxOf { it.recordedAt }, predecessorIds = decision.sourceArticleIds,
            evidenceReferences = decision.sourceArticleIds)
        if (archive.articles.any { it.articleId == row.articleId }) return archive
        return archive.copy(articles = archive.articles + row)
    }

    /** Recheck the references and any later-arriving testimony before displaying the decision. */
    fun saved(archive: MatchArchive): Decision? {
        val row = archive.articles.singleOrNull { it.matchId == archive.matchId && it.sourceId == SOURCE } ?: return null
        val refs = row.evidenceReferences ?: return null
        val decision = find(archive, refs)?.decision ?: return null
        return decision.takeIf { row.monotonicTimeNanos == it.atNanos && refs == it.sourceArticleIds &&
            row.predecessorIds == refs && (row.payload as? ArchivedRawText)?.value == "$BASIS ${it.concedingSide}" }
    }

    private fun find(archive: MatchArchive, ids: Collection<String>): Exchange? {
        val dark = ids.toSet()
        return exchanges(archive).firstOrNull { it.fields.all { frame -> frame.articleId in dark } &&
            !contradicted(archive, it) }
    }

    private fun exchanges(archive: MatchArchive): List<Exchange> {
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val results = rows.filter { it.payload is ArchivedMatchEnded }
        val end = results.singleOrNull { it.sourceId == "BATTLE_INTERPRETER" } ?: return emptyList()
        val result = (end.payload as ArchivedMatchEnded).result
        val at = end.monotonicTimeNanos ?: return emptyList()
        if (result !in setOf("WIN", "LOSS") || results.any { (it.payload as ArchivedMatchEnded).result != result })
            return emptyList()
        if (result == "WIN" && battleRecordMode(archive.copy(articles = rows)) in setOf(BattleMode.ROCKET, BattleMode.TEAM_LEADER))
            return emptyList()
        // The strictly scoped HP pair can establish active combat even if GO was never captured.
        val reset = rows.asSequence().filter { it.payload == ArchivedScreenIgnoredByUser || it.payload == ArchivedObservationRestartedByUser }
            .mapNotNull { it.monotonicTimeNanos }.filter { it < at }.maxOrNull() ?: 0L
        val start = rows.asSequence().filter { it.payload == ArchivedMatchStarted }
            .mapNotNull { it.monotonicTimeNanos }.filter { it in reset until at }.maxOrNull() ?: reset
        val profiles = rows.filter { it.payload is ArchivedCompleteHpBarObserved &&
            it.monotonicTimeNanos?.let { time -> time in maxOf(start, at - 13 * SECOND)..at } == true }
            .groupBy { (it.payload as ArchivedCompleteHpBarObserved).side }
        if (sides.any { profiles[it].isNullOrEmpty() }) return emptyList()
        // Include unreadable, masked and non-dark captures in the ordering. Never bridge one to form a pair.
        val fields = rows.asSequence().filter {
            (it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" || it.sourceId == "FINAL_HIT_BUFFERED_CROP") &&
                (it.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop" &&
                it.monotonicTimeNanos?.let { time -> time in maxOf(start, at - 12 * SECOND) until at } == true
        }.groupBy { it.monotonicTimeNanos!! }.toSortedMap().values.map { copies ->
            // Copies with incompatible geometry, pixels or masks make this instant unreadable.
            copies.minWith(compareBy({ it.sourceId != "ANNOUNCEMENT_CROP_CAPTURE" }, { it.articleId }))
                .takeIf { frame -> copies.all { it.payload == frame.payload } }
        }
        val candidates = mutableListOf<Exchange>()
        val retained = mutableSetOf<String>()
        for (index in fields.indices.reversed()) {
            val first = fields[index] ?: continue
            val time = first.monotonicTimeNanos!!
            val firstCrop = first.payload as ArchivedCropCaptured
            if (!nativeCrop(firstCrop)) continue
            val bars = sides.mapNotNull { side ->
                val latest = profiles.getValue(side).filter { time - it.monotonicTimeNanos!! in 1..ReplayHpEvidence.FRESH_HP_NANOS }
                val lastAt = latest.maxOfOrNull { it.monotonicTimeNanos!! } ?: return@mapNotNull null
                val sameFrame = latest.filter { it.monotonicTimeNanos == lastAt }
                if (sameFrame.any { it.payload != sameFrame.first().payload || !settled(it) ||
                        (it.payload as ArchivedCompleteHpBarObserved).appearanceStartedAtNanos!! < reset }) return@mapNotNull null
                sameFrame.minBy { it.articleId }
            }
            if (bars.size != 2) continue
            val window = mutableListOf(first)
            for (j in index + 1 until fields.size) {
                val next = fields[j] ?: break
                val crop = next.payload as ArchivedCropCaptured
                if (next.monotonicTimeNanos!! - time > 1_500_000_000L ||
                    firstCrop.copy(artifactPath = crop.artifactPath, sha256 = crop.sha256, byteCount = crop.byteCount) != crop ||
                    !nativeCrop(crop)) break
                window += next
                if (window.size > MAX_CROPS) break
                if (next.monotonicTimeNanos - time < 100_000_000L) continue
                val ids = window.map { it.articleId }
                if ((retained + ids).size <= MAX_CROPS) {
                    candidates += Exchange(window, bars, end)
                    retained.addAll(ids)
                }
                break
            }
        }
        return candidates.asReversed()
    }

    private fun nativeCrop(c: ArchivedCropCaptured) = c.cropName == "AnnouncementCrop" && c.mediaType == "image/png" &&
        c.byteCount in 1..128_000 && c.sha256.matches(hash) && c.artifactPath == "artifacts/crops/sha256/${c.sha256}.png" &&
        c.statusBarRows == 0 && c.overlayBounds == null && c.cropLeft >= 0 && c.cropRight <= c.sourceWidth &&
        c.cropTop >= 0 && c.cropBottom in (c.cropTop + 1)..c.sourceHeight &&
        c.sourceWidth / 2 in (c.cropLeft + 1) until c.cropRight && c.cropRight - c.cropLeft >= c.sourceWidth / 3

    private fun settled(row: ArchivedRealityArticle): Boolean {
        val hp = row.payload as ArchivedCompleteHpBarObserved
        return row.sourceId == "COMPLETE_${hp.side}_HP_BAR_FRAME_WITNESS" && (row.confidence ?: 0f) in .80f..1f &&
            hp.appearanceStartedAtNanos?.let { it in 1..row.monotonicTimeNanos!! } == true &&
            hp.status == "LIVE_COLOR" && hp.liveColumns > 0 && ReplaySliverExchange.whole(hp, hp.side) &&
            ReplaySliverExchange.inBattlePosition(hp) && settledHpPercent(hp.liveColumns, hp.interiorColumns,
                hp.damageColumns, hp.unmaskedUncertainColumns) != null
    }

    private fun contradicted(archive: MatchArchive, exchange: Exchange): Boolean {
        val bars = exchange.bars.associateBy { (it.payload as ArchivedCompleteHpBarObserved).side }
        val from = exchange.bars.minOf { it.monotonicTimeNanos!! }
        val darkAt = exchange.first.monotonicTimeNanos!!
        val end = exchange.end.monotonicTimeNanos!!
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val counts = mutableMapOf<String, Int>()
        for (row in rows.sortedBy { it.monotonicTimeNanos }) {
            val at = row.monotonicTimeNanos!!
            val payload = row.payload
            val count = when (payload) {
                is ArchivedPlayerPokeBallCountMeasured -> if (row.sourceId == "PLAYER_POKE_BALLS_WITNESS" && payload.maximumCount == 3) "PLAYER" to payload.visibleCount else null
                is ArchivedOpponentBattleResourceCountMeasured -> if (row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                    payload.resource == "POKE_BALLS" && payload.maximumCount == 3)
                    "OPPONENT" to payload.visibleCount else null
                else -> null
            }
            if (count != null && count.second in 1..3) {
                val previous = counts.put(count.first, count.second)
                if (at in from..end && previous != null && previous != count.second) return true
            }
            // Candidate crops are sampled. A combat sighting on the far side of the blackout
            // rules out that transition even if its article arrived out of order.
            val actionAt = when (payload) {
                is ArchivedSpeciesCheckMeasured -> payload.triggerMonotonicNanos
                is ArchivedFastMoveSoundMeasured -> payload.soundOnsetMonotonicNanos ?: at
                is ArchivedDepartureFastMoveSoundMeasured -> payload.excerptAtNanos
                else -> at
            }
            if (actionAt in from..end && battleAction(row)) return true
            if (at in from..end && (isReplayConnectionInterruption(row) || exitConflict(row, at < darkAt)))
                return true
            if (payload is ArchivedVisualCaptureGapObserved && payload.durationNanos > 0 &&
                at >= from && at - payload.durationNanos <= darkAt && at <= end) return true
            if (payload is ArchivedCompleteHpBarObserved) {
                val selected = bars[payload.side] ?: continue
                val current = selected.payload as ArchivedCompleteHpBarObserved
                if (at in darkAt..end && settled(row)) return true
                if (at in (from - SECOND)..darkAt && at < selected.monotonicTimeNanos!! &&
                    payload.appearanceStartedAtNanos == current.appearanceStartedAtNanos &&
                    (payload.damageColumns > 0 || payload.status == "VISIBLE_EMPTY" ||
                        settled(row) && (current.liveColumns.toLong() * payload.interiorColumns -
                            payload.liveColumns.toLong() * current.interiorColumns > payload.interiorColumns))) return true
            }
            if (payload is ArchivedActiveHpBarMeasured && at in from..end) {
                val selected = bars[payload.side] ?: continue
                if (at < selected.monotonicTimeNanos!!) continue
                val hp = selected.payload as ArchivedCompleteHpBarObserved
                if (at >= darkAt || row.sourceId != "${hp.side}_ACTIVE_HP_BAR_WITNESS" ||
                    (row.confidence ?: 0f) !in .80f..1f || payload.fillColor !in setOf("GREEN", "YELLOW", "RED") ||
                    payload.sourceWidth != hp.sourceWidth || payload.sourceHeight != hp.sourceHeight ||
                    !payload.filledFraction.isFinite() ||
                    abs(payload.filledFraction * hp.interiorColumns - hp.liveColumns) > 1) return true
            }
            if (payload is ArchivedActivePokemonFaintedWitnessed) {
                val hp = bars[payload.side]?.payload as? ArchivedCompleteHpBarObserved ?: continue
                if (at in hp.appearanceStartedAtNanos!!..end) return true
            }
        }
        val batches = rows.filter { it.sourceId == "TERMINAL_PARTICLE_WITNESS" && it.payload is ArchivedTerminalParticleObservations }
            .groupBy { (it.payload as ArchivedTerminalParticleObservations).let { p -> p.requestedRecipient to p.phaseAtNanos } }
        for ((key, group) in batches) {
            val frames = group.flatMap { row ->
                val p = row.payload as ArchivedTerminalParticleObservations
                p.samples.filter { it.sourceAtNanos in maxOf(p.phaseAtNanos, from - SECOND)..minOf(p.sourceDeadlineNanos, end) }
                    .map { TerminalEffectFrame(row.articleId, it) }
            }
            if (TerminalCollapseSequences.find(frames).any { it.clearedAt >= from } ||
                key.first == "PLAYER" && TerminalWhiteCoreSequences.find(frames).any { it.clearedAt >= from }) return true
        }
        return false
    }

    private fun battleAction(row: ArchivedRealityArticle): Boolean = when (val p = row.payload) {
        is ArchivedActivePokemonFaintedWitnessed, is ArchivedFinishingHitCredited,
        is ArchivedActivePokemonSpeciesWitnessed, is ArchivedPlayerActiveIdentityResolved,
        is ArchivedForcedReplacementPromptWitnessed, is ArchivedRepeatCryDepartureCandidate,
        is ArchivedActiveHpBarDamageTickMeasured, is ArchivedChargedMoveEnergySpent,
        is ArchivedQteMoveTypeWitnessed, is ArchivedPlayerChargeButtonTouchWitnessed,
        is ArchivedChargeMoveQteVibrationPatternInferred, ArchivedChargeMoveUsedAnnounced,
        is ArchivedBattleDecisionTimerObserved, ArchivedObservationRestartedByUser, ArchivedScreenIgnoredByUser,
        ArchivedObservationSessionStoppedByUser -> true
        is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
        is ArchivedFastMoveSoundMeasured -> p.audible && p.referenceMatchAccepted
        is ArchivedDepartureFastMoveSoundMeasured -> true
        is ArchivedBattleCryLocalized -> p.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f &&
            p.durationNanos > 0 && p.referenceSha256.isNotBlank()
        is ArchivedSpeciesCheckMeasured -> p.triggerMonotonicNanos in 1..row.monotonicTimeNanos!! && p.reason in setOf("DEPARTURE", "BALL_DECREASE", "HP_CONTRADICTION", "ENTRY", "SWITCH", "FAINT")
        else -> isReplayAttackIncomingCue(row) || isReplayPlayerChargeCue(row)
    }

    private fun exitConflict(row: ArchivedRealityArticle, beforeDark: Boolean): Boolean {
        val text = (row.payload as? ArchivedRawText)?.value ?: return false
        if (row.sourceId == "FINAL_HIT_HP_READ") {
            val fields = text.split(' ').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val status = fields["status"]
            if (!beforeDark) return fields["fraction"]?.toFloatOrNull()?.let { it > 0f } == true
            return status !in setOf("GREEN", "YELLOW", "RED", "LIVE_COLOR") ||
                fields["damageColumns"]?.toIntOrNull()?.let { it > 0 } == true
        }
        if (row.sourceId != "ANNOUNCEMENT_WITNESS" && row.sourceId != "MATCH_OUTCOME_TEXT_WITNESS") return false
        val line = text.trim().lowercase()
        return line.startsWith("go, ") || line.contains(" used ") ||
            line.trimEnd('!', '.') in setOf("time's up", "time’s up", "time up", "time out", "timeout",
                "surrender cancelled", "surrender canceled", "weak connection", "poor connection")
    }
}
