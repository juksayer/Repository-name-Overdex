package com.example.overdex.battle.observation

/** Bounded, out-of-band measurements. Never submits testimony or changes scheduling. */
class MatchProcessingDiagnostics(
    private val elapsedClock: () -> Long = System::nanoTime,
    private val cpuClock: () -> Long = android.os.Debug::threadCpuTimeNanos,
) {
    data class Timing(val calls: Long, val elapsedNanos: Long, val cpuNanos: Long,
        val maximumNanos: Long, val histogram: List<Long>, val invalidCpuSamples: Long,
        val maximumCpuNanos: Long, val cpuHistogram: List<Long>)
    data class Rebuild(val calls: Long, val totalInputs: Long, val maximumInputs: Int)
    /** Original audio clocks and worker milestones for one accepted localized cry. */
    data class CryPositiveTiming(
        val speciesId: Int,
        val catchUp: Boolean,
        val onsetNanos: Long,
        val windowEndNanos: Long,
        val bufferedNanos: Long,
        val referencesStartedNanos: Long,
        val referencesReadyNanos: Long,
        val analysisStartNanos: Long,
        val matchDoneNanos: Long,
        val preservedNanos: Long,
        val captureSubmittedNanos: Long,
        val captureReceiptNanos: Long,
        val crySubmittedNanos: Long,
        val captureSequence: Long,
        val crySequence: Long,
    )
    data class GradeInterval(val decision: String, val firstId: String, val lastId: String,
        val firstSourceNanos: Long, val lastSourceNanos: Long, val samples: Int)
    data class Snapshot(val stages: Map<String, Timing>, val rebuilds: Map<String, Rebuild>,
        val completed: Long, val lastCompletedSequence: Long, val activeSequence: Long?,
        val activeStage: String?, val activeAgeNanos: Long, val cryPositiveCount: Long,
        val recentCryPositives: List<CryPositiveTiming>, val badgePixelReads: Map<String, Long>, val readerWork: Map<String, Long> = emptyMap(),
        val recentGradeIntervals: List<GradeInterval> = emptyList(), val glyphWindows: List<QteGlyphWindowMetrics.GlyphWindow> = emptyList())
    private class Counter {
        var calls = 0L; var elapsed = 0L; var cpu = 0L; var maximum = 0L; var invalidCpu = 0L
        var maximumCpu = 0L
        val buckets = LongArray(BOUNDS.size)
        val cpuBuckets = LongArray(BOUNDS.size)
    }
    private val counters = linkedMapOf<String, Counter>()
    private val rebuildCounters = linkedMapOf<String, Rebuild>()
    private val recentCryPositives = ArrayDeque<CryPositiveTiming>()
    internal val qteGlyph = QteGlyphWindowMetrics()
    private val gradeIntervals = ArrayDeque<GradeInterval>()
    private val readerWork = mutableMapOf<String, Long>()
    private val badgePixelReads = mutableMapOf<String, Long>()
    private var cryPositiveCount = 0L
    private var completed = 0L
    private var lastCompleted = Long.MIN_VALUE
    private var sequence: Long? = null
    private var activeStage: String? = null
    private var activeFrom = 0L

    // Recording may run ahead of interpretation. Its stages share the counters,
    // never the active analysis position or the completed-receipt count.
    internal fun recording(kind: String) = Span(kind, recording = true)

    inner class Span internal constructor(private val kind: String, private val recording: Boolean = false) {
        private var stage = if (recording) "recording" else "raw_preparation"
        private var from = elapsedClock()
        private var cpuFrom = cpuClock()
        private var thread = Thread.currentThread().id
        fun next(next: String) {
            val now = elapsedClock(); val cpuNow = cpuClock(); val tid = Thread.currentThread().id
            record(stage, kind, (now - from).coerceAtLeast(0),
                if (thread == tid && cpuFrom >= 0 && cpuNow >= cpuFrom) cpuNow - cpuFrom else null)
            stage = next; from = now; cpuFrom = cpuNow; thread = tid
            if (!recording) synchronized(this@MatchProcessingDiagnostics) { activeStage = next }
        }
        fun complete(sequenceNumber: Long) {
            next("complete")
            synchronized(this@MatchProcessingDiagnostics) {
                completed++; lastCompleted = sequenceNumber; sequence = null; activeStage = null
            }
        }
    }
    @Synchronized fun begin(sequenceNumber: Long, kind: String): Span {
        sequence = sequenceNumber; activeFrom = elapsedClock(); activeStage = "raw_preparation"
        return Span(kind)
    }
    @Synchronized private fun record(stage: String, kind: String, elapsed: Long, cpu: Long?) {
        val requested = "$stage/$kind"
        val key = if (requested in counters || counters.size < MAX_KEYS) requested else "overflow"
        val c = counters.getOrPut(key) { Counter() }
        c.calls++; c.elapsed += elapsed; c.maximum = maxOf(c.maximum, elapsed)
        if (cpu == null) c.invalidCpu++ else {
            c.cpu += cpu; c.maximumCpu = maxOf(c.maximumCpu, cpu)
            c.cpuBuckets[BOUNDS.indexOfFirst { cpu <= it }]++
        }
        c.buckets[BOUNDS.indexOfFirst { elapsed <= it }]++
    }
    @Synchronized fun rebuild(name: String, inputs: Int) {
        val key = if (name in rebuildCounters || rebuildCounters.size < MAX_REBUILD_KEYS) name else "overflow"
        val old = rebuildCounters[key] ?: Rebuild(0, 0, 0)
        rebuildCounters[key] = Rebuild(old.calls + 1, old.totalInputs + inputs, maxOf(old.maximumInputs, inputs))
    }
    /** Called at the counter itself, including unsuccessful adjacent-strip probes. */
    @Synchronized fun recordBadgePixelRead(crop: String) {
        badgePixelReads[crop] = (badgePixelReads[crop] ?: 0L) + 1
    }
    @Synchronized internal fun recordGradeDecision(reason: String, id: String, at: Long) {
        recordReaderWork("grade.$reason")
        val last = gradeIntervals.lastOrNull()
        if (last != null && last.decision == reason && at >= last.lastSourceNanos) {
            gradeIntervals.removeLast()
            gradeIntervals.addLast(last.copy(lastId = id, lastSourceNanos = at, samples = last.samples + 1))
        } else {
            if (gradeIntervals.size >= 128) gradeIntervals.removeFirst()
            gradeIntervals.addLast(GradeInterval(reason, id, id, at, at, 1))
        }
    }
    @Synchronized fun recordReaderWork(kind: String) {
        readerWork[kind] = (readerWork[kind] ?: 0L) + 1
    }
    @Synchronized fun recordCryPositive(timing: CryPositiveTiming) {
        cryPositiveCount++
        if (recentCryPositives.size == MAX_CRY_POSITIVES) recentCryPositives.removeFirst()
        recentCryPositives.addLast(timing)
    }
    @Synchronized fun snapshot(): Snapshot = Snapshot(counters.mapValues { (_, c) ->
        Timing(c.calls, c.elapsed, c.cpu, c.maximum, c.buckets.toList(), c.invalidCpu, c.maximumCpu, c.cpuBuckets.toList())
    }, rebuildCounters.toMap(), completed, lastCompleted, sequence, activeStage,
        if (sequence == null) 0 else (elapsedClock() - activeFrom).coerceAtLeast(0),
        cryPositiveCount, recentCryPositives.toList(), badgePixelReads.toMap(), readerWork.toMap() + qteGlyph.rejections(), gradeIntervals.toList(), qteGlyph.windows())

    companion object {
        const val MAX_KEYS = 2048
        const val MAX_REBUILD_KEYS = 64
        const val MAX_CRY_POSITIVES = 64
        val BOUNDS = listOf(100_000L, 1_000_000L, 4_000_000L, 16_000_000L, 50_000_000L,
            250_000_000L, 1_000_000_000L, 5_000_000_000L, Long.MAX_VALUE)
    }
}
