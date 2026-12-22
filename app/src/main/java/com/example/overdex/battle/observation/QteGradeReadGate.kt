package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

// The verified crop is already durable when custody accepts it. Only phase and
// confirmation signals need the ordinary stream. Serialize both inputs into
// the same gate, with no second crop queue or re-read on the later broadcast.
internal fun Match.gradeInputs() = merge(
    custody.acceptedCrops(BattleCropContracts.qteProgressText.cropName)
        .filter { it.sourceId.id == BattleWitnessContracts.qteProgressTextCapture.witnessId }
        .map(::acceptedLiveEvidenceArticle),
    articles.filter { row ->
        when (row.payload) {
            GetReadyWitnessed, is PlayerChargeButtonTouchWitnessed, is QteMoveTypeWitnessed,
            ChargeMoveUsedAnnounced, AttackIncoming, is FastMoveUseObserved, is MatchEnded -> true
            is ActiveHpBarMeasured -> ChargedImpactHpSource.matches(row.sourceId.id)
            is RawTestimony -> row.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS"
            else -> false
        }
    },
).buffer(0)

/** Scheduling only. Source times belong to the input crops and are never rewritten. */
internal class QteGradeReadGate {
    enum class Reason(val read: Boolean) {
        PLAYER_CHARGE(true), VISIBLE_LETTERS(true), PROBE_UNAVAILABLE(true), LETTERS_CLEARED(true),
        NO_GRADE(false), CONFIRMED_LETTERS(false), AFTER_RESULT(false)
    }

    private var opened = Long.MIN_VALUE
    private var closed = Long.MIN_VALUE
    private var result = Long.MAX_VALUE
    private var confirmedAt = Long.MIN_VALUE
    private var confirmedSignature = 0L
    private var lastVisible = Long.MIN_VALUE

    /** Returns the original start time only for a fresh wake cue. Repeated bubbles keep their first source clock. */
    fun observe(payload: TestimonyPayload, at: Long, sourceId: String = ""): Long? {
        val start = when (payload) {
            GetReadyWitnessed, is PlayerChargeButtonTouchWitnessed -> at
            is QteMoveTypeWitnessed -> payload.firstObservedAtNanos
            else -> {
                when (payload) {
                    is MatchEnded -> result = minOf(at, result)
                    ChargeMoveUsedAnnounced, AttackIncoming, is FastMoveUseObserved -> closed = maxOf(closed, at)
                    is ActiveHpBarMeasured -> if (ChargedImpactHpSource.matches(sourceId)) closed = maxOf(closed, at)
                    else -> Unit
                }
                return null
            }
        }
        if (start <= maxOf(opened, closed) || start >= result) return null
        opened = start
        return start
    }

    fun confirm(text: String, at: Long, signature: Long) {
        val normalized = text.trim().trimEnd('!', '.').uppercase()
        if (normalized !in setOf("NICE", "GREAT", "EXCELLENT") || at < maxOf(opened, closed, confirmedAt)) return
        confirmedAt = at
        confirmedSignature = signature
        if (normalized == "EXCELLENT") closed = at
    }

    fun decide(at: Long, reading: TransientTextProbe.Reading?): Reason {
        if (at >= result) return Reason.AFTER_RESULT
        if (reading == null) return Reason.PROBE_UNAVAILABLE
        // A missed opening cue can still be rescued by large clipped grade letters,
        // or by smaller ordinary lettering such as BLOCKED! at a crop edge.
        if (reading.hasText) {
            val continuous = lastVisible != Long.MIN_VALUE && at - lastVisible in 0..1_500_000_000L
            lastVisible = maxOf(lastVisible, at)
            if (!continuous || reading.signature != confirmedSignature) confirmedSignature = 0L
            if (continuous && confirmedAt >= opened && at >= confirmedAt && reading.signature != 0L &&
                reading.signature == confirmedSignature) return Reason.CONFIRMED_LETTERS
            return Reason.VISIBLE_LETTERS
        }
        if (lastVisible != Long.MIN_VALUE && at >= lastVisible) {
            lastVisible = Long.MIN_VALUE
            confirmedSignature = 0L
            return Reason.LETTERS_CLEARED
        }
        return if (inCharge(at))
            Reason.PLAYER_CHARGE else Reason.NO_GRADE
    }
    fun inCharge(at: Long) = opened != Long.MIN_VALUE && opened > closed && at < result && at - opened in 0..12_000_000_000L
}

/** The ordinary transient probe expects complete small glyphs. Grades can be taller than this strip. */
internal fun gradeTextProbe(
    pixels: IntArray, width: Int, height: Int, excluded: List<TransientTextProbe.PixelBounds>,
    ordinary: TransientTextProbe.Reading,
): TransientTextProbe.Reading {
    if (ordinary.hasText || width < 16 || height < 5) return ordinary
    val step = maxOf(1, width / 512)
    val left = width / 4
    val right = width - left
    var rows = 0
    var hash = 17L
    fun brightness(color: Int) = (color ushr 16 and 255) + (color ushr 8 and 255) + (color and 255)
    for (y in 0 until height step step) {
        var edges = 0
        var previous = false
        for (x in left until right step step) {
            val color = pixels[y * width + x]
            val r = color ushr 16 and 255
            val g = color ushr 8 and 255
            val b = color and 255
            val ink = minOf(r, g, b) >= 170 && maxOf(r, g, b) - minOf(r, g, b) <= 75 ||
                r >= 185 && g >= 85 && b <= 105 && r >= g
            val edge = ink && color ushr 24 >= 128 && (2..3).any { d ->
                val near = x - d * step
                val neighbour = pixels[y * width + near]
                neighbour ushr 24 >= 128 && r + g + b - brightness(neighbour) > 180 &&
                    excluded.none { it.contains(x, y) || it.contains(near, y) }
            }
            if (edge && !previous) { edges++; hash = hash * 31 + x + y * width }
            previous = edge
        }
        if (edges >= 4) rows++
    }
    return if (rows * step >= maxOf(3, height / 4))
        TransientTextProbe.Reading(.75f, true, hash.takeUnless { it == 0L } ?: 1L,
            TransientTextProbe.PixelBounds(left, 0, right, height))
    else ordinary
}
