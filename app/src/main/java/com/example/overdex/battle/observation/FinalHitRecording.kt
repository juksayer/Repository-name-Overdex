package com.example.overdex.battle.observation

import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.artifact.AudioArtifactStore
import com.example.overdex.battle.audio.FINAL_EXCHANGE_AUDIO_CUE
import com.example.overdex.battle.audio.FINAL_EXCHANGE_AUDIO_SOURCE
import com.example.overdex.battle.audio.FinalExchangeAudio
import com.example.overdex.battle.audio.FinalExchangePcm
import com.example.overdex.battle.audio.Pcm16WavEncoder
import com.example.overdex.battle.audio.PcmSignalLevel
import com.example.overdex.battle.custody.AudioCaptured
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.CompleteHpBarObserved
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.observation.CapturedVisualFrame
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

internal const val FINAL_HIT_CROP_SOURCE = "FINAL_HIT_BUFFERED_CROP"

internal class FinalHitRecording(
    private val input: ObservationInput,
    private val calibration: BattleCalibration,
    private val artifactStore: CropArtifactStore,
    private val audioStore: AudioArtifactStore,
    private val acceptsFrame: () -> Boolean,
) : Observer {
    internal val terminalImages = (artifactStore as? com.example.overdex.battle.artifact.FileCropArtifactStore)
        ?.let { com.example.overdex.battle.archive.TerminalBarImages(it.repositoryRoot) }

    override val observerId = ObserverId(FINAL_HIT_CROP_SOURCE, ObservationSource.SCREEN_CAPTURE)
    override val name = "Final Hit Recording"
    override val managesAvailability = true

    private data class Crop(
        val pixels: ResolvedBattleCrop,
        val wallTime: Long,
        val sourceTime: Long,
        val side: ActivePokemonSide?,
        val sampled: Boolean,
        val sparseSampled: Boolean,
    )

    private data class HpRead(
        val side: ActivePokemonSide,
        val wallTime: Long,
        val sourceTime: Long,
        val publicationSequence: Long?,
        val appearanceAt: Long?,
        val path: String,
        val status: String,
        val fraction: Float?,
        val interiorColumns: Int?,
        val liveColumns: Int?,
        val damageColumns: Int?,
        val uncertainColumns: Int?,
        val possibleLiveColumns: Int?,
    )

    private val contracts = listOf(BattleCropContracts.playerHpEvidence,
        BattleCropContracts.opponentHpEvidence, BattleCropContracts.announcement)
    // The collector owns the pixel ring until finalization joins it.
    private val crops = ArrayDeque<Crop>()
    private var cropBytes = 0L
    private val readings = ArrayDeque<HpRead>()
    private val archiveLock = Mutex()
    private val retention = AtomicReference(FinalHitRetention())
    private data class Exchange(val matchId: String, val attempt: Long, val at: Long, val sequence: Long,
        val audio: FinalExchangeAudio?)
    private val exchanges = mutableMapOf<ActivePokemonSide, Exchange>()
    private var attemptAt: Long? = null
    private var stoppedAt: Long? = null
    private var collector: Job? = null
    private var frozen = false

    override fun start(match: Match) {
        if (collector != null) return
        match.finalHitRecording = this
        collector = CoroutineScope(Dispatchers.IO).launch {
            var lastSampleAt = 0L
            var lastCandidateSampleAt = 0L
            var lastSparseSampleAt = 0L
            input.supplyFrames { frame ->
                val at = frame.capturedAtMonotonicTimeNanos
                if (!acceptsFrame() || at - lastSampleAt < SAMPLE_INTERVAL_NANOS) return@supplyFrames
                lastSampleAt = at
                val windows = retention.get()
                val sampled = at - lastCandidateSampleAt >= 200_000_000L
                if (sampled) lastCandidateSampleAt = at
                val sparseSampled = at - lastSparseSampleAt >= 500_000_000L
                if (sparseSampled) lastSparseSampleAt = at
                fun priority(crop: Crop) = windows.priority(crop.side, crop.sourceTime, at, crop.sampled, crop.sparseSampled)
                var index = 0
                while (index < crops.size && at - crops[index].sourceTime > WINDOW_NANOS) {
                    if (priority(crops[index]) != FinalHitRetention.ORDINARY) index++ else evictCrop(index)
                }
                for (contract in contracts) {
                    val rect = contract.bounds(calibration, frame) ?: continue
                    val width = rect.right - rect.left
                    val height = rect.bottom - rect.top
                    val bytes = width.toLong() * height * 4
                    if (bytes !in 1..MAX_CROP_BYTES ||
                        (width == frame.bitmap.width && height == frame.bitmap.height)) continue
                    val crop = contract.resolve(calibration, frame) ?: continue
                    val side = when (contract) {
                        BattleCropContracts.playerHpEvidence -> ActivePokemonSide.PLAYER
                        BattleCropContracts.opponentHpEvidence -> ActivePokemonSide.OPPONENT
                        else -> null
                    }
                    val incoming = windows.priority(side, at, at, sampled, sparseSampled)
                    while (cropBytes + crop.bitmap.allocationByteCount > MAX_BUFFER_BYTES || crops.size >= MAX_CROPS) {
                        val index = FinalHitRetention.evictionIndex(crops, incoming, ::priority)
                        if (index < 0) break
                        evictCrop(index)
                    }
                    if (cropBytes + crop.bitmap.allocationByteCount > MAX_BUFFER_BYTES || crops.size >= MAX_CROPS) {
                        crop.bitmap.recycle()
                        continue
                    }
                    crops.addLast(Crop(crop, frame.capturedAtWallTimeMillis, at, side, sampled, sparseSampled))
                    cropBytes += crop.bitmap.allocationByteCount
                }
            }
        }
    }

    fun markFaint(at: Long) {
        synchronized(readings) { retention.set(retention.get().confirmed(at)) }
    }

    fun considerHpExchange(match: Match, hp: CompleteHpBarObserved, at: Long, sequence: Long) = synchronized(readings) {
        val attempt = match.observationAttemptStartedAtNanos
        if (frozen || stoppedAt != null || at < attempt) return@synchronized
        if (attemptAt != null && attemptAt != attempt) {
            exchanges.clear()
            retention.set(FinalHitRetention())
        }
        attemptAt = attempt
        val previous = retention.get()
        val next = previous.consider(hp, at)
        if (next === previous) return@synchronized
        retention.set(next)
        exchanges[hp.side] = Exchange(match.matchId, attempt, at, sequence,
            DroidballService.requestFinalExchangeAudio(hp.side, at, attempt, next.usesExtendedAudio(hp.side)))
    }

    private fun evictCrop(index: Int = 0) {
        val bitmap = crops.removeAt(index).pixels.bitmap
        cropBytes -= bitmap.allocationByteCount
        bitmap.recycle()
    }

    fun recordHp(
        frame: CapturedVisualFrame, side: ActivePokemonSide, appearanceAt: Long?,
        path: String, status: String, sample: TrackedTerminalHpBarSample? = null,
        complete: CompleteHpBarSample? = null,
    ) = recordHp(frame.capturedAtWallTimeMillis, frame.capturedAtMonotonicTimeNanos, frame.publication?.sequenceNumber,
        side, appearanceAt, path, status, sample, complete)

    fun recordHp(
        wallTime: Long, at: Long, sequence: Long?, side: ActivePokemonSide, appearanceAt: Long?,
        path: String, status: String, sample: TrackedTerminalHpBarSample?, complete: CompleteHpBarSample?,
    ) = synchronized(readings) {
        if (frozen) return@synchronized
        val windows = retention.get()
        fun priority(read: HpRead) = windows.priority(read.side, read.sourceTime, at)
        var index = 0
        while (index < readings.size && at - readings[index].sourceTime > WINDOW_NANOS) {
            if (priority(readings[index]) != FinalHitRetention.ORDINARY) index++ else readings.removeAt(index)
        }
        if (readings.size >= MAX_HP_READS) {
            val replaceable = FinalHitRetention.evictionIndex(readings, windows.priority(side, at, at), ::priority)
            if (replaceable < 0) return@synchronized
            readings.removeAt(replaceable)
        }
        readings.addLast(HpRead(side, wallTime, at, sequence,
            appearanceAt, path, status, sample?.measurement?.filledFraction,
            complete?.interiorColumns, complete?.liveColumns, complete?.damageColumns,
            complete?.unmaskedUncertainColumns, complete?.possibleLiveColumns))
    }

    suspend fun publishForArchive(match: Match) = archiveLock.withLock {
        if (frozen) return@withLock
        collector?.cancelAndJoin()
        val hp = synchronized(readings) {
            frozen = true
            val newestAt = maxOf(crops.lastOrNull()?.sourceTime ?: 0L, readings.lastOrNull()?.sourceTime ?: 0L)
            val windows = retention.get()
            readings.filter {
                newestAt - it.sourceTime <= WINDOW_NANOS ||
                    windows.priority(it.side, it.sourceTime, newestAt) != FinalHitRetention.ORDINARY
            }.also { readings.clear() }
        }
        try {
            withContext(Dispatchers.IO) {
                publishExchangeAudio(match)
                for (reading in hp) {
                    match.custody.submitTestimony(SourceId("FINAL_HIT_HP_READ"),
                        RawTestimony("side=${reading.side} path=${reading.path} status=${reading.status}" +
                            " fraction=${reading.fraction} interiorColumns=${reading.interiorColumns}" +
                            " liveColumns=${reading.liveColumns} damageColumns=${reading.damageColumns}" +
                            " unmaskedUncertainColumns=${reading.uncertainColumns} possibleLiveColumns=${reading.possibleLiveColumns}" +
                            " appearanceAtNanos=${reading.appearanceAt} publicationSequence=${reading.publicationSequence}"),
                        reading.wallTime, null, emptyList(), reading.sourceTime)
                }
                val earliestCrop = crops.firstOrNull()?.sourceTime
                val anchors = if (earliestCrop == null) emptyList() else match.realityTimeline.getArticles().filter {
                    it.payload is ActiveHpBarMeasured &&
                        (it.monotonicTimeNanos ?: 0L) >= earliestCrop - TerminalHpWatchPolicy.MAX_ANCHOR_AGE_NANOS
                }.sortedBy { it.monotonicTimeNanos }
                for ((crop, wallTime, sourceTime) in crops) {
                    val artifact = try {
                        artifactStore.preservePng(crop.bitmap)
                    } catch (failure: java.io.IOException) {
                        Log.w("FinalHitRecording", "Could not preserve final-hit crop", failure)
                        null
                    } ?: continue
                    match.custody.submitTestimony(SourceId(FINAL_HIT_CROP_SOURCE),
                        CropCaptured(artifact, crop.provenance, crop.provenance.hudBounds),
                        wallTime, null, emptyList(), sourceTime)
                    reviewHpCrop(match, crop, wallTime, sourceTime, anchors, artifact.sha256)
                }
            }
        } finally {
            while (crops.isNotEmpty()) evictCrop()
        }
    }

    private fun publishExchangeAudio(match: Match) {
        val rows = match.realityTimeline.getArticles()
        val end = rows.firstOrNull { it.matchId?.value == match.matchId && it.payload is MatchEnded &&
            (it.monotonicTimeNanos ?: Long.MIN_VALUE) >= match.observationAttemptStartedAtNanos }?.monotonicTimeNanos
        val through = minOf(end ?: Long.MAX_VALUE, synchronized(readings) { stoppedAt } ?: System.nanoTime())
        for ((side, cue) in exchanges) {
            if (cue.matchId != match.matchId || cue.attempt != match.observationAttemptStartedAtNanos ||
                (end != null && cue.at > end)) continue
            val parent = rows.singleOrNull { it.matchId?.value == cue.matchId && it.sequenceNumber == cue.sequence &&
                it.monotonicTimeNanos == cue.at && it.sourceId.id == "COMPLETE_${side.name}_HP_BAR_FRAME_WITNESS" &&
                (it.payload as? CompleteHpBarObserved)?.side == side } ?: continue
            val refs = listOf(parent.id.value)
            val handle = cue.audio
            val pcm = handle?.finish?.invoke(through) ?: FinalExchangePcm.Missing("NO_AUDIO_INPUT")
            var status = (pcm as? FinalExchangePcm.Missing)?.reason
            if (pcm is FinalExchangePcm.Clip && handle != null) {
                val format = handle.format
                val bytes = Pcm16WavEncoder.encode(pcm.bytes, format.sampleRateHz, format.channelCount)
                val artifact = try { audioStore.preserveWav(bytes) } catch (_: java.io.IOException) { null }
                status = if (artifact == null) "PERSIST_FAILED" else {
                    match.custody.submitTestimony(SourceId(FINAL_EXCHANGE_AUDIO_SOURCE),
                        AudioCaptured(artifact, format.sampleRateHz, format.channelCount,
                            pcm.bytes.size.toLong() * 1_000_000_000L / format.bytesPerSecond,
                            FINAL_EXCHANGE_AUDIO_CUE, handle.source, PcmSignalLevel.peak(pcm.bytes)),
                        pcm.wallMillis, null, refs, pcm.startNanos)
                    pcm.status
                }
            }
            match.custody.submitTestimony(SourceId("FINAL_EXCHANGE_AUDIO_STATUS"),
                RawTestimony("side=$side status=$status cueAtNanos=${cue.at}"),
                parent.perceivedAt, null, refs, cue.at)
        }
        exchanges.clear()
    }

    /** Recheck retained pixels against nearby live geometry for archive review only. */
    private fun reviewHpCrop(
        match: Match, crop: ResolvedBattleCrop, wallTime: Long, sourceTime: Long,
        anchors: List<RealityArticle>, cropHash: String,
    ) {
        val provenance = crop.provenance
        if (provenance.hudBounds != null || provenance.statusBarRows > 0) return
        val side = when (provenance.cropName) {
            BattleCropContracts.playerHpEvidence.cropName -> ActivePokemonSide.PLAYER
            BattleCropContracts.opponentHpEvidence.cropName -> ActivePokemonSide.OPPONENT
            else -> return
        }
        val prior = anchors.lastOrNull { row ->
            val at = row.monotonicTimeNanos ?: return@lastOrNull false
            val hp = row.payload as ActiveHpBarMeasured
            hp.side == side && sourceTime - at in 0..TerminalHpWatchPolicy.MAX_ANCHOR_AGE_NANOS &&
                hp.sourceWidth == provenance.sourceWidth && hp.sourceHeight == provenance.sourceHeight &&
                row.confidence?.let { it >= .8f } == true
        } ?: return
        val hp = prior.payload as ActiveHpBarMeasured
        val bounds = provenance.bounds
        val anchor = ActiveHpBarMeasurement(hp.barLeft - bounds.left, hp.barTop - bounds.top,
            hp.barRight - bounds.left, hp.barBottom - bounds.top, hp.filledFraction, requireNotNull(prior.confidence))
        val complete = TrackedTerminalHpBarMeasurer.measureComplete(crop.bitmap, anchor)
        val sample = complete?.hpSample
        match.custody.submitTestimony(SourceId("FINAL_HIT_CROP_HP_REVIEW"),
            RawTestimony("side=$side cropSha256=$cropHash" +
                " status=${sample?.fillColor?.name ?: if (complete == null) "UNAVAILABLE" else "GEOMETRY_ONLY"}" +
                " fraction=${sample?.measurement?.filledFraction} liveColumns=${complete?.liveColumns}" +
                " damageColumns=${complete?.damageColumns} interiorColumns=${complete?.interiorColumns}" +
                " unmaskedUncertainColumns=${complete?.unmaskedUncertainColumns} possibleLiveColumns=${complete?.possibleLiveColumns}"),
            wallTime, sample?.measurement?.confidence, listOf(prior.id.value), sourceTime)
    }

    override fun stop() {
        synchronized(readings) {
            if (stoppedAt == null) stoppedAt = System.nanoTime()
        }
        collector?.cancel()
    }

    private companion object {
        const val SAMPLE_INTERVAL_NANOS = 66_000_000L
        const val WINDOW_NANOS = 5_000_000_000L
        const val MAX_CROP_BYTES = 1_500_000L
        const val MAX_BUFFER_BYTES = 24_000_000L
        const val MAX_CROPS = 225
        const val MAX_HP_READS = 600
    }
}
