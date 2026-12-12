package com.example.overdex.battle.observation

/** Source-timed scanning with at most one confirmed type per charge. */
internal class QteGlyphEpisode(
    private val diagnostics: QteGlyphWindowMetrics? = null,
    private val now: () -> Long = System::nanoTime,
) {
    data class Window(val startedAt: Long, val cueId: String, val duration: Long)
    data class Confirmation(val firstAt: Long, val score: Float)

    private var active = false
    private var window: Window? = null
    private var boundary = Long.MIN_VALUE
    private var lastCompletion: Long? = null
    private var lastFrame: Long? = null
    private var previous: Pair<Long, QteGlyphMatcher.Reading>? = null
    private var confirmed = false

    @Synchronized fun begin(at: Long = Long.MIN_VALUE) {
        active = true
        window = null
        boundary = at
        lastCompletion = null
        previous = null
    }

    @Synchronized fun stop() {
        active = false
        window = null
        previous = null
    }

    @Synchronized fun ready(at: Long, cueId: String) {
        if (!active || at <= boundary || now() - at !in 0 until WINDOW_NANOS) return
        val prior = window
        if (prior != null && at - prior.startedAt < WINDOW_NANOS) return
        open(at, cueId, "GET_READY", WINDOW_NANOS)
    }

    @Synchronized fun grade(at: Long, cueId: String, grade: String?) {
        if (!active || (grade != "NICE" && grade != "GREAT")) return
        val prior = window
        val rejection = when {
            at <= boundary -> "beforeBoundary"
            now() - at !in 0 until GRADE_WINDOW_NANOS -> "expired"
            prior != null && at - prior.startedAt < WINDOW_NANOS -> "alreadyArmed"
            lastCompletion?.let { at - it in 0 until GRADE_WINDOW_NANOS } == true -> "nearCompletion"
            else -> null
        }
        if (rejection != null) {
            diagnostics?.rejectGrade(rejection)
            return
        }
        open(at, cueId, grade, GRADE_WINDOW_NANOS)
    }

    private fun open(at: Long, cueId: String, reason: String, duration: Long) {
        window = Window(at, cueId, duration)
        diagnostics?.openGlyphWindow(cueId, reason, at, now())
        lastFrame = null
        previous = null
        confirmed = false
    }

    @Synchronized fun close(at: Long) {
        boundary = maxOf(boundary, at)
        lastCompletion = boundary
        if (window?.let { at >= it.startedAt } == true) {
            window = null
            previous = null
        }
    }

    @Synchronized fun permit(at: Long, stream: Long? = null, sequence: Long? = null): Window? {
        val current = window ?: return null
        if (confirmed || now() - current.startedAt !in 0 until current.duration ||
            at - current.startedAt !in 0 until current.duration) return null
        diagnostics?.glyphFrameDelivered(current.cueId, stream, sequence)
        if (lastFrame?.let { at - it < INTERVAL_NANOS } == true) return null
        diagnostics?.checkGlyphFrame(current.cueId, at)
        lastFrame = at
        return current
    }

    @Synchronized fun record(current: Window, at: Long, reading: QteGlyphMatcher.Reading): Confirmation? {
        if (window !== current || confirmed || lastFrame != at) return null
        diagnostics?.glyphCandidate(current.cueId, at, reading.key)
        val prior = previous
        previous = at to reading
        if (prior == null || prior.second.key != reading.key || at - prior.first !in 1..CORROBORATION_NANOS) return null
        confirmed = true
        diagnostics?.glyphConfirmed(current.cueId, at, now(), reading.key)
        return Confirmation(prior.first, minOf(prior.second.score, reading.score))
    }

    private companion object {
        // A progress grade arrives mid-sequence. Budget from its image time, including OCR delay.
        const val GRADE_WINDOW_NANOS = 3_000_000_000L
        const val WINDOW_NANOS = 10_000_000_000L
        // Slight tolerance around 8 Hz keeps an ordinary 30 Hz feed from falling to 6 Hz.
        const val INTERVAL_NANOS = 120_000_000L
        const val CORROBORATION_NANOS = 1_250_000_000L
    }
}

/** Optional, bounded diagnostics. Only source clocks and counters survive each inspected frame. */
class QteGlyphWindowMetrics internal constructor() {
    data class GlyphWindow(
        val cueId: String, val reason: String, val cueSourceNanos: Long, val openedNanos: Long,
        var framesDelivered: Int = 0, var comparableFramePairs: Int = 0,
        var missedPublishedFrames: Long = 0, var largestPublicationGap: Long = 0,
        var scans: Int = 0, var firstScanSourceNanos: Long? = null, var lastScanSourceNanos: Long? = null,
        var largestScanGapNanos: Long? = null, var candidates: Int = 0,
        var firstCandidateSourceNanos: Long? = null, var lastCandidateType: Int? = null,
        var confirmedType: Int? = null, var confirmedSourceNanos: Long? = null, var confirmedAtNanos: Long? = null,
    )
    private var previousStream: Long? = null
    private var previousSequence: Long? = null
    private val glyphWindows = ArrayDeque<GlyphWindow>()
    private val rejectedGrades = mutableMapOf<String, Long>()

    @Synchronized internal fun windows() = glyphWindows.map { it.copy() }
    @Synchronized internal fun rejections() = rejectedGrades.toMap()
    @Synchronized internal fun rejectGrade(reason: String) {
        val key = "qteGlyph.grade.$reason"
        rejectedGrades[key] = (rejectedGrades[key] ?: 0) + 1
    }

    @Synchronized internal fun openGlyphWindow(id: String, reason: String, at: Long, opened: Long) {
        if (glyphWindows.size == 32) glyphWindows.removeFirst()
        previousStream = null
        previousSequence = null
        glyphWindows.addLast(GlyphWindow(id, reason, at, opened))
    }
    @Synchronized internal fun glyphFrameDelivered(id: String, stream: Long?, sequence: Long?) {
        val row = glyphWindows.lastOrNull()?.takeIf { it.cueId == id } ?: return
        row.framesDelivered++
        val previous = previousSequence
        val sameStream = stream != null && stream == previousStream
        previousStream = stream
        previousSequence = sequence
        if (sameStream && previous != null && sequence != null && sequence > previous) {
            val gap = sequence - previous - 1
            row.comparableFramePairs++
            row.missedPublishedFrames += gap
            row.largestPublicationGap = maxOf(row.largestPublicationGap, gap)
        }
    }
    @Synchronized internal fun checkGlyphFrame(id: String, at: Long) {
        val row = glyphWindows.lastOrNull()?.takeIf { it.cueId == id } ?: return
        row.lastScanSourceNanos?.let { row.largestScanGapNanos = maxOf(row.largestScanGapNanos ?: 0, at - it) }
        if (row.scans == 0) row.firstScanSourceNanos = at
        row.lastScanSourceNanos = at
        row.scans++
    }
    @Synchronized internal fun glyphCandidate(id: String, at: Long, type: Int) {
        val row = glyphWindows.lastOrNull()?.takeIf { it.cueId == id } ?: return
        if (row.candidates == 0) row.firstCandidateSourceNanos = at
        row.candidates++
        row.lastCandidateType = type
    }
    @Synchronized internal fun glyphConfirmed(id: String, at: Long, recognized: Long, type: Int) {
        val row = glyphWindows.lastOrNull()?.takeIf { it.cueId == id } ?: return
        row.confirmedType = type
        row.confirmedSourceNanos = at
        row.confirmedAtNanos = recognized
    }

}
