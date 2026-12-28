package com.example.overdex.battle.audio

import com.example.overdex.battle.custody.ActivePokemonSide

internal sealed interface FinalExchangePcm {
    data class Clip(val bytes: ByteArray, val startNanos: Long, val wallMillis: Long,
        val status: String) : FinalExchangePcm
    data class Missing(val reason: String) : FinalExchangePcm
}

internal class FinalExchangeTicket(
    val cueAt: Long,
    val attemptStart: Long,
    val preRollNanos: Long = 1_500_000_000L,
    val postRollNanos: Long = 2_500_000_000L,
) {
    var result: FinalExchangePcm? = null
}

internal class FinalExchangeAudio(val format: Pcm16CaptureFormat, val source: String,
    val finish: (Long) -> FinalExchangePcm)

internal const val FINAL_EXCHANGE_AUDIO_SOURCE = "FINAL_EXCHANGE_AUDIO_CAPTURE"
internal const val FINAL_EXCHANGE_AUDIO_CUE = "FINAL_HP_EXCHANGE"
internal const val FINAL_SLIVER_AUDIO_TAIL_NANOS = 4_000_000_000L
internal const val FINAL_EXCHANGE_MAX_DURATION_NANOS = 5_500_000_000L

/**
 * The visual phenomenon that requested this audio window. Countdown is currently wired; the
 * other values reserve independent future cue routes, rather than treating every departure as a
 * faint or reusing a countdown trigger for unrelated combat sound.
 */
enum class BattleCryCueKind {
    VS_SCREEN,
    SPECIES_ENTRY,
    COUNTDOWN_3,
    COUNTDOWN_2,
    COUNTDOWN_1,
    COUNTDOWN_GO,
    /** A countdown-shaped visual was present, before OCR identified its glyph. */
    COUNTDOWN_VISUAL_PRESENCE,
    POKEMON_FAINTED,
    /** A changed previously established active appearance, not the opening lead. */
    ACTIVE_APPEARANCE_SWITCH,
    OPPONENT_DEPARTED_NON_FAINT,
    CHARGE_MOVE_QTE_ENTERED,
    CHARGE_MOVE_QTE_COMPLETED,
    /** A visual HP-bar cadence measurement requests a short independent audio sample. */
    FAST_MOVE_IMPACT,
    /** Detected directly in the live PCM stream, with no inferred Pokemon side. */
    STAT_CHANGE_SOUND,
    /** A bounded charged-move window, whether or not a stat cue is subsequently recognized. */
    CHARGED_MOVE_EFFECT
}

data class AudioCaptureCue(
    val articleId: String,
    val kind: BattleCryCueKind,
    val observedAtMonotonicNanos: Long? = null,
)

sealed interface CueCenteredPcmResult { val cue: AudioCaptureCue }

data class CueCenteredPcmCapture(
    override val cue: AudioCaptureCue,
    val pcm16le: ByteArray,
    val startedAtMonotonicNanos: Long,
    val startedAtWallTimeMillis: Long,
) : CueCenteredPcmResult

data class CueCenteredPcmUnavailable(
    override val cue: AudioCaptureCue,
    val reason: String,
) : CueCenteredPcmResult

/**
 * Keeps bounded, volatile PCM history so a delayed visual reading can request the
 * sound at its source time. Only the requested pre/post window is ever persisted.
 * Callers serialize access and supply monotonic/wall timestamps for each read's end.
 * Missing history or a discontinuity is unavailable evidence, never newer substitute audio.
 */
class CueCenteredPcmCollector(
    private val preRollBytes: Int,
    private val postRollBytes: Int,
    private val bytesPerSecond: Int = 96_000, // 48 kHz mono PCM-16
    historyBytes: Int = bytesPerSecond * 8,
    channelCount: Int = 1,
) {
    private val bytesPerFrame = channelCount * 2
    private val history = ByteArray(historyBytes)
    private var next = 0
    private var size = 0
    private var endNanos: Long? = null
    private var endWallMillis = 0L
    private val pending = ArrayDeque<AudioCaptureCue>()
    // A result owns a separate ticket. It cannot displace either side's pending HP exchange.
    private val finalExchanges = mutableMapOf<ActivePokemonSide?, FinalExchangeTicket>()

    /** A match keeps its own handle when capture switches to the next attempt or recording. */
    internal fun requestFinalExchange(side: ActivePokemonSide, cueAt: Long, attemptStart: Long,
        extendedSliver: Boolean = false) =
        request(side, if (extendedSliver) FinalExchangeTicket(cueAt, attemptStart,
            postRollNanos = FINAL_SLIVER_AUDIO_TAIL_NANOS) else FinalExchangeTicket(cueAt, attemptStart))

    internal fun requestEndingCries(cueAt: Long, attemptStart: Long) =
        request(null, FinalExchangeTicket(cueAt, attemptStart, ENDING_CRY_LOOKBACK, ENDING_CRY_TAIL))

    private fun request(side: ActivePokemonSide?, ticket: FinalExchangeTicket): FinalExchangeTicket {
        if (ticket.cueAt < ticket.attemptStart || ticket.attemptStart < 0) {
            ticket.result = FinalExchangePcm.Missing("OUTSIDE_MATCH_ATTEMPT")
            return ticket
        }
        finalExchanges.remove(side)?.let { captureExchange(it, "NEXT_EXCHANGE") }
        captureExchange(ticket)
        if (ticket.result == null) finalExchanges[side] = ticket
        return ticket
    }

    internal fun closeFinalExchanges(reason: String) {
        finalExchanges.values.forEach { captureExchange(it, reason) }
        finalExchanges.clear()
    }

    internal fun finishFinalExchange(ticket: FinalExchangeTicket, through: Long): FinalExchangePcm {
        finalExchanges.values.remove(ticket)
        captureExchange(ticket, "CAPTURE_ENDED")
        val result = requireNotNull(ticket.result)
        if (result !is FinalExchangePcm.Clip) return result
        if (through < ticket.cueAt) return FinalExchangePcm.Missing("ENDED_BEFORE_CUE")
        if (result.startNanos + duration(result.bytes.size) <= through) return result
        val length = framesBefore(through - result.startNanos) * bytesPerFrame
        if (length <= 0) return FinalExchangePcm.Missing("NO_MATCH_AUDIO")
        return result.copy(bytes = result.bytes.copyOf(length), status = "PARTIAL_AT_MATCH_END")
    }

    private fun captureExchange(ticket: FinalExchangeTicket, closing: String? = null) {
        if (ticket.result != null) return
        val last = endNanos
        val wantedEnd = ticket.cueAt + ticket.postRollNanos
        if (closing == null && (last == null || last < wantedEnd)) return
        if (last == null || last < ticket.cueAt || size == 0) {
            ticket.result = FinalExchangePcm.Missing(closing ?: "NO_SOURCE_AUDIO")
            return
        }
        val first = last - duration(size)
        if (first > ticket.cueAt) {
            ticket.result = FinalExchangePcm.Missing("OUTSIDE_RETAINED_AUDIO")
            return
        }
        val wantedStart = maxOf(ticket.cueAt - ticket.preRollNanos, ticket.attemptStart)
        val startOffset = (maxOf(first, wantedStart) - first)
        // Round start up and end down to keep interleaved channels intact and stay inside the attempt.
        val rate = bytesPerSecond / bytesPerFrame
        val from = ((startOffset * rate + 999_999_999L) / 1_000_000_000L).toInt() * bytesPerFrame
        val until = (framesBefore(minOf(last, wantedEnd) - first) * bytesPerFrame).coerceAtMost(size)
        if (until <= from) {
            ticket.result = FinalExchangePcm.Missing("NO_SOURCE_AUDIO")
            return
        }
        val at = first + duration(from)
        val status = when {
            last < wantedEnd -> "PARTIAL_${closing ?: "POST_ROLL"}"
            first > wantedStart || wantedStart > ticket.cueAt - ticket.preRollNanos -> "PARTIAL_PRE_ROLL"
            else -> "COMPLETE"
        }
        ticket.result = FinalExchangePcm.Clip(copyPcm(from, until - from), at,
            endWallMillis - (last - at) / 1_000_000L, status)
    }

    private fun framesBefore(deltaNanos: Long): Int =
        (deltaNanos * (bytesPerSecond / bytesPerFrame) / 1_000_000_000L).toInt()

    private fun copyPcm(offset: Int, length: Int): ByteArray {
        val source = (next - size + history.size + offset) % history.size
        val head = minOf(length, history.size - source)
        return ByteArray(length).also {
            history.copyInto(it, 0, source, source + head)
            if (head < length) history.copyInto(it, head, 0, length - head)
        }
    }

    init {
        require(channelCount in 1..2)
        require(bytesPerSecond > 0 && bytesPerSecond % bytesPerFrame == 0)
        require(preRollBytes >= 0 && postRollBytes > 0)
        require(preRollBytes % bytesPerFrame == 0 && postRollBytes % bytesPerFrame == 0)
        require(historyBytes >= preRollBytes + postRollBytes && historyBytes % bytesPerFrame == 0)
    }

    fun cue(cue: AudioCaptureCue): CueCenteredPcmUnavailable? {
        if (cue.observedAtMonotonicNanos == null) return CueCenteredPcmUnavailable(cue, "MISSING_SOURCE_TIME")
        if (pending.size >= MAX_PENDING) return CueCenteredPcmUnavailable(cue, "REQUEST_QUEUE_FULL")
        pending += cue
        return null
    }

    fun ingest(chunk: ByteArray, endedAtMonotonicNanos: Long, endedAtWallTimeMillis: Long): List<CueCenteredPcmResult> {
        require(chunk.size % bytesPerFrame == 0)
        if (chunk.isEmpty()) return emptyList()
        val completed = mutableListOf<CueCenteredPcmResult>()
        val previousEnd = endNanos
        if (previousEnd != null && (endedAtMonotonicNanos <= previousEnd ||
                kotlin.math.abs(endedAtMonotonicNanos - previousEnd - duration(chunk.size)) > MAX_READ_GAP_NANOS)) {
            completed += pending.map { CueCenteredPcmUnavailable(it, "INPUT_GAP") }
            pending.clear()
            closeFinalExchanges("INPUT_GAP")
            next = 0
            size = 0
        }

        val count = minOf(chunk.size, history.size)
        val sourceStart = chunk.size - count
        val firstCopy = minOf(count, history.size - next)
        chunk.copyInto(history, next, sourceStart, sourceStart + firstCopy)
        if (firstCopy < count) chunk.copyInto(history, 0, sourceStart + firstCopy, chunk.size)
        next = (next + count) % history.size
        size = minOf(size + count, history.size)
        endNanos = endedAtMonotonicNanos
        endWallMillis = endedAtWallTimeMillis

        val firstAt = endedAtMonotonicNanos - duration(size)
        if (finalExchanges.isNotEmpty()) {
            val requests = finalExchanges.values.iterator()
            while (requests.hasNext()) {
                val ticket = requests.next()
                captureExchange(ticket)
                if (ticket.result != null) requests.remove()
            }
        }
        val length = preRollBytes + postRollBytes
        val requests = pending.iterator()
        while (requests.hasNext()) {
            val request = requests.next()
            val startAt = requireNotNull(request.observedAtMonotonicNanos) - duration(preRollBytes)
            if (startAt < firstAt) {
                completed += CueCenteredPcmUnavailable(request, "REQUEST_OUTSIDE_RETAINED_AUDIO")
                requests.remove()
                continue
            }
            if (startAt + duration(length) > endedAtMonotonicNanos) continue
            // Keep the entire L/R frame together, including sub-frame visual cue times.
            val from = ((startAt - firstAt) * bytesPerSecond / 1_000_000_000L /
                bytesPerFrame * bytesPerFrame).toInt()
            if (from + length > size) continue
            val pcm = copyPcm(from, length)
            val actualStart = firstAt + duration(from)
            completed += CueCenteredPcmCapture(request, pcm, actualStart,
                endWallMillis - (endedAtMonotonicNanos - actualStart) / 1_000_000L)
            requests.remove()
        }
        return completed
    }

    fun reset() {
        closeFinalExchanges("INPUT_RESET")
        next = 0; size = 0; endNanos = null
        pending.clear()
    }

    private fun duration(bytes: Int) = bytes.toLong() * 1_000_000_000L / bytesPerSecond

    private companion object {
        const val MAX_PENDING = 32
        const val MAX_READ_GAP_NANOS = 250_000_000L
    }
}
