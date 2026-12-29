package com.example.overdex.battle.replay

import android.content.Context
import android.net.Uri
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.TerminalCollapseSequences
import com.example.overdex.battle.inference.TerminalEffectFrame
import com.example.overdex.battle.inference.qualifiedCenteredDamage
import com.example.overdex.model.Move
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ReplayRecheckCoverage(val inspected: Int, val partial: Boolean = false) {
    fun label(unit: String): String = if (inspected == 0) "No readable $unit available for this check"
        else "$inspected $unit checked" + if (partial) " · coverage incomplete" else ""
}

internal data class ReplayRecheckReport(
    val window: LongRange,
    val audio: ReplayRecheckCoverage,
    val frames: ReplayRecheckCoverage,
    val findings: List<ReplayDecisionEntry>,
    val unavailableReason: String? = null,
    val referencesIncomplete: Boolean = false,
    val frameTextUnavailable: Boolean = false,
) {
    val summary: String get() = unavailableReason ?: when {
        findings.isNotEmpty() -> "Evidence found · no change to KO credit"
        audio.inspected + frames.inspected == 0 -> "No saved media could be checked here"
        else -> "No supported match in the evidence checked"
    }
}

/** A temporary report for one event. Never refreshes the Replay model or publishes testimony. */
internal object ReplayEvidenceRecheck {
    private const val SECOND = 1_000_000_000L

    fun window(marker: ReplayEventMarker, matchStart: Long, matchEnd: Long?): LongRange {
        val by = when (val timing = marker.faintTiming) {
            is ReplayFaintTiming.Cry -> timing.onset.atNanos
            is ReplayFaintTiming.ZeroHp -> timing.frame.atNanos
            is ReplayFaintTiming.Window -> timing.by.atNanos
            is ReplayFaintTiming.TrainerMark -> timing.atNanos
            else -> marker.sourceAtNanos
        }
        // A retained match-end credit can anchor the marker to the announcement,
        // not the later contact/departure. Keep room for that follow-through.
        val coarseEndCredit = marker.finishingAttribution?.basis == MatchEndAttackCredit.BASIS &&
            marker.faintTiming !is ReplayFaintTiming.Cry && marker.faintTiming !is ReplayFaintTiming.ZeroHp
        val followThrough = (if (coarseEndCredit) 6 else 3) * SECOND
        val end = minOf(by + followThrough, matchEnd ?: Long.MAX_VALUE).coerceAtLeast(matchStart)
        val start = maxOf(matchStart, end - 12 * SECOND, by - 9 * SECOND)
        return start.coerceAtMost(end)..end
    }

    suspend fun read(
        context: Context, uri: Uri?, archive: MatchArchive, marker: ReplayEventMarker, window: LongRange,
        moves: List<Move>, species: Map<Int, String>,
    ): ReplayRecheckReport = if (!archive.mediaIncluded) {
        unavailable(window, "Timeline only · no audio or frames were saved in this copy")
    } else if (uri == null) {
        unavailable(window, "The saved recording is unavailable")
    } else {
        readSaved(archive, marker, window, moves, species,
            { context.contentResolver.openInputStream(uri) },
            { path -> context.assets.open(path).use { it.readBytes() } })
    }

    internal suspend fun readSaved(
        archive: MatchArchive, marker: ReplayEventMarker, window: LongRange, moves: List<Move>, species: Map<Int, String>,
        open: () -> java.io.InputStream?, readAsset: (String) -> ByteArray,
    ): ReplayRecheckReport = withContext(Dispatchers.IO) {
        if (!archive.mediaIncluded) return@withContext unavailable(window, "Timeline only · no audio or frames were saved in this copy")
        val decoded = mutableSetOf<String>()
        var incompleteFrames = false
        var frameTextUnavailable = false
        val announcements = attempt({ incompleteFrames = true }, ReplayEndingReview()) {
            ReplayEndingAnnouncements.read(archive, open, { incompleteFrames = true }, window, { decoded += it },
                onTextUnavailable = {
                    frameTextUnavailable = true
                    incompleteFrames = true
                })
        }
        val hp = attempt({ incompleteFrames = true }, ReplayRetainedSliverEvidence()) {
            ReplayRetainedSliverReader.read(archive, open, window, { decoded += it }, { incompleteFrames = true })
        }
        var verifiedClips = 0
        var incompleteAudio = false
        val selectedClips = ReplayRetainedAudioRecovery.selectedArticles(archive, window, includeOverlap = true)
        val audio = attempt({ incompleteAudio = true }, ReplayAudioRecovery()) {
            ArchivedEndingAudioRecognizer.recognize(archive, moves, species.keys, open, window,
                marker.finishingAttribution?.moveName ?: marker.bestGuess?.moveName,
                readAsset, onRecheckClip = { verifiedClips++ })
        }
        report(archive, marker.side, window, announcements, hp, audio, species,
            ReplayRecheckCoverage(verifiedClips, incompleteAudio || selectedClips.size > verifiedClips || selectedClips.size >= 64),
            ReplayRecheckCoverage(decoded.size, incompleteFrames)).copy(frameTextUnavailable = frameTextUnavailable)
    }

    private suspend fun <T> attempt(onFailure: () -> Unit, fallback: T, block: suspend () -> T): T =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("REPLAY_RECHECK", "Saved evidence could not be scanned", error)
            onFailure()
            fallback
        }

    internal fun unavailable(window: LongRange, reason: String) =
        ReplayRecheckReport(window, ReplayRecheckCoverage(0), ReplayRecheckCoverage(0), emptyList(), reason)

    internal fun report(
        archive: MatchArchive, side: String?, window: LongRange, announcements: ReplayEndingReview,
        hp: ReplayRetainedSliverEvidence, audio: ReplayAudioRecovery, species: Map<Int, String>,
        audioCoverage: ReplayRecheckCoverage, frameCoverage: ReplayRecheckCoverage,
    ): ReplayRecheckReport {
        val rows = archive.articles.filter { it.matchId == archive.matchId }.groupBy { it.articleId }
            .mapNotNull { (id, copies) -> copies.distinct().singleOrNull()?.let { id to it } }.toMap()
        fun cropAt(id: String) = rows[id]?.takeIf { it.payload is ArchivedCropCaptured }
            ?.monotonicTimeNanos?.takeIf { it in window }
        val findings = buildList {
            for (banner in announcements.announcements.groupBy { it.cropArticleId }.values) {
                val reading = banner.firstOrNull { it.blockedCropId != null } ?: banner.first()
                val at = cropAt(reading.cropArticleId) ?: continue
                val block = reading.blockedCropId?.takeIf { cropAt(it) != null }
                if (block != null) add(ReplayDecisionEntry(at,
                    "Shielded charge · not a finishing hit: ${reading.text}",
                    listOf(reading.cropArticleId, block)))
                else add(ReplayDecisionEntry(at, "Frame text: ${reading.text}", listOf(reading.cropArticleId)))
            }
            for (reading in hp.liveFills) {
                if (reading.side != side) continue
                val at = cropAt(reading.cropArticleId) ?: continue
                val columns = if (reading.continuousColumns == 1) "1 column" else "${reading.continuousColumns} columns"
                val pending = if (reading.pendingColumns > 0) " · orange damage pending" else ""
                add(ReplayDecisionEntry(at, "Continuous live HP fill · $columns at left edge$pending",
                    listOf(reading.cropArticleId, reading.barArticleId)))
            }
            for (reading in hp.profiles) {
                if (reading.profile.side != side) continue
                val at = cropAt(reading.cropArticleId) ?: continue
                val p = reading.profile
                add(ReplayDecisionEntry(at,
                    "HP crop · ${p.liveColumns}/${p.interiorColumns} live columns, ${p.damageColumns} damage columns",
                    listOfNotNull(reading.cropArticleId, reading.fieldLiveArticleId)))
            }
            for (reading in hp.departures) {
                val at = cropAt(reading.cropArticleId) ?: continue
                val damage = rows[reading.damageArticleId]?.payload as? ArchivedCompleteHpBarObserved
                if (damage?.side == side && side != null) add(ReplayDecisionEntry(at, "Localized departure-like flash in saved pixels",
                    listOf(reading.cropArticleId, reading.damageArticleId) + reading.particleArticleIds))
            }
            if (side == "PLAYER") for (reading in hp.visualDepartures) {
                val at = cropAt(reading.cropArticleId) ?: continue
                add(ReplayDecisionEntry(at, "Departure-like particle cluster in saved pixels", listOf(reading.cropArticleId)))
            }
            // This is a new pass over saved measurements, explicitly not a re-read of the original images.
            val damage = rows.values.mapNotNull { row ->
                val bar = row.payload as? ArchivedCompleteHpBarObserved ?: return@mapNotNull null
                val at = row.monotonicTimeNanos ?: return@mapNotNull null
                if (side == null || row.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" || bar.side != side ||
                    at !in window || !qualifiedCenteredDamage(bar.barLeft, bar.barTop, bar.barRight, bar.barBottom,
                        bar.sourceWidth, bar.sourceHeight, bar.interiorColumns, bar.liveColumns, bar.damageColumns,
                        bar.status, row.confidence)) null else Triple(at, bar, row.articleId)
            }.sortedByDescending { it.first }.take(8)
            val batches = rows.values.filter { row -> row.sourceId == "TERMINAL_PARTICLE_WITNESS" &&
                (row.payload as? ArchivedTerminalParticleObservations)?.requestedRecipient == side }
                .groupBy { (it.payload as ArchivedTerminalParticleObservations).phaseAtNanos }
            for (batch in batches.values) {
                val frames = batch.flatMap { row ->
                    val p = row.payload as ArchivedTerminalParticleObservations
                    p.samples.filter { it.sourceAtNanos in window && it.sourceAtNanos >= p.phaseAtNanos &&
                        it.sourceAtNanos < p.sourceDeadlineNanos }.map { TerminalEffectFrame(row.articleId, it) }
                }
                val plain = TerminalCollapseSequences.find(frames).map { it to null }
                val anchored = damage.flatMap { (at, bar, id) ->
                    centeredDamageCollapseSequences(frames, at, bar).map { it to id }
                }
                for ((burst, damageId) in (anchored + plain).distinctBy { it.first.clearedAt }) {
                    add(ReplayDecisionEntry(burst.startedAt,
                        "Burst and clearance in recorded particle measurements · not proof of a KO",
                        (listOfNotNull(damageId) + burst.evidenceReferences).distinct()))
                }
            }
            fun sound(at: Long, label: String, fragments: List<ReplayAudioFragment>) {
                if (at !in window) return
                val refs = fragments.filter { it.captureAtNanos + it.queryOffsetNanos in window }
                    .map { it.articleId }.distinct()
                if (refs.isNotEmpty()) add(ReplayDecisionEntry(at, label, refs))
            }
            for (cry in audio.cries + audio.terminalWholeCries) {
                val name = species[cry.speciesId] ?: continue
                sound(cry.estimatedOnsetNanos, "Audio candidate: $name cry · side and purpose unconfirmed", cry.fragments)
            }
            for (charge in audio.charges) sound(charge.estimatedOnsetNanos,
                "Audio candidate: ${charge.moveName} · impact unconfirmed", charge.fragments)
            for (fast in audio.fastEffects) sound(fast.estimatedOnsetNanos,
                "Audio candidate: ${fast.moveName} · impact unconfirmed", fast.fragments)
        }.distinct().sortedBy { it.atNanos }
        return ReplayRecheckReport(window, audioCoverage, frameCoverage, findings,
            referencesIncomplete = audioCoverage.inspected > 0 &&
                (audio.referenceCandidateNames.isEmpty() || audio.unavailableReferences.isNotEmpty()))
    }
}
