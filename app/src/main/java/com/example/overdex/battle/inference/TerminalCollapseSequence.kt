package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.TerminalFlashFeature
import com.example.overdex.battle.custody.TerminalParticleSample
import kotlin.math.hypot

internal data class TerminalEffectFrame(val articleId: String, val sample: TerminalParticleSample)
internal interface TerminalFinishSequence {
    val startedAt: Long
    val clearedAt: Long
    val evidenceReferences: List<String>
}
internal data class TerminalCollapseSequence(
    override val startedAt: Long, val peakAt: Long, val contractedAt: Long, override val clearedAt: Long,
    override val evidenceReferences: List<String>,
) : TerminalFinishSequence

/** Pixel order only. QTE can satisfy this sequence; no side, damage or KO is implied. */
internal object TerminalCollapseSequences {
    private data class Seed(val frame: TerminalEffectFrame, val x: Double, val y: Double,
        var peak: TerminalFlashFeature? = null, var peakAt: Long = 0,
        var contractedAt: Long? = null, var clearFrames: Int = 0,
        val refs: MutableSet<String> = linkedSetOf())

    fun find(frames: List<TerminalEffectFrame>, requiredClearFrames: Int = 2,
        coreSupported: (TerminalParticleSample, TerminalFlashFeature) -> Boolean = { _, _ -> false },
    ): List<TerminalCollapseSequence> {
        val seeds = mutableListOf<Seed>()
        val result = mutableListOf<TerminalCollapseSequence>()
        var previous: TerminalParticleSample? = null
        var cooldown = Long.MIN_VALUE
        // A source instant with conflicting readings is an unavailable barrier.
        for ((_, copies) in frames.groupBy { it.sample.sourceAtNanos }.toSortedMap()) {
            val readings = copies.map { it.sample }.distinct()
            if (readings.size != 1) { seeds.clear(); previous = null; continue }
            val frame = copies.minBy { it.articleId }; val s = frame.sample; val at = s.sourceAtNanos
            val old = previous
            val contiguous = old != null && at - old.sourceAtNanos in 1..250_000_000L &&
                s.previousSourceAtNanos == old.sourceAtNanos && s.sourceWidth == old.sourceWidth &&
                s.sourceHeight == old.sourceHeight && s.bounds == old.bounds &&
                s.publicationStream == old.publicationStream
            if (!contiguous || s.status != "SAMPLED") seeds.clear()
            previous = s
            if (!contiguous || s.status != "SAMPLED" || s.sourceWidth <= 0 || s.sourceHeight <= 0 || s.bounds?.size != 4) continue
            val b = s.bounds
            if (b[0] < 0 || b[1] < 0 || b[2] > s.sourceWidth || b[3] > s.sourceHeight ||
                b[0] >= b[2] || b[1] >= b[3] ||
                (s.publicationSequence != null && old?.publicationSequence != null &&
                    s.publicationSequence <= old.publicationSequence)) { seeds.clear(); continue }
            fun inside(x: Double, y: Double) = x.isFinite() && y.isFinite() &&
                x >= b[0] && x < b[2] && y >= b[1] && y < b[3]
            if (s.flashes.size > 16 || s.points.size > 128 || s.flashes.any {
                    !inside(it.x,it.y) || it.area <= 0 || it.density !in .4..1.0
                } || s.points.any { !inside(it.x,it.y) }) { seeds.clear(); continue }
            seeds.removeAll { at - it.frame.sample.sourceAtNanos > 1_500_000_000L }
            fun near(seed: Seed) = s.flashes.filter {
                hypot(it.x - seed.x, it.y - seed.y) <= .15 * s.sourceWidth
            }.maxByOrNull { it.area }
            var completed: TerminalCollapseSequence? = null
            for (seed in seeds) {
                seed.refs += frame.articleId
                val core = near(seed)
                if (core != null) {
                    seed.clearFrames = 0
                    if (seed.peak == null || core.area > seed.peak!!.area) {
                        seed.peak = core; seed.peakAt = at; seed.contractedAt = null
                    } else if (core.area <= seed.peak!!.area * .5 && at - seed.peakAt <= 800_000_000L) {
                        seed.contractedAt = at
                    }
                } else if (seed.contractedAt?.let { at - it <= 500_000_000L } == true) {
                    if (++seed.clearFrames >= requiredClearFrames) {
                        completed = TerminalCollapseSequence(seed.frame.sample.sourceAtNanos, seed.peakAt,
                            seed.contractedAt!!, at, seed.refs.toList()); break
                    }
                }
            }
            if (completed != null) {
                result += completed; seeds.clear(); cooldown = at + 500_000_000L
            }
            if (at >= cooldown && seeds.isEmpty()) {
                val core = s.flashes.filter { coreSupported(s, it) }.singleOrNull()
                if (core != null) seeds += Seed(frame, core.x, core.y, core, at, refs = linkedSetOf(frame.articleId))
            }
            if (s.points.size >= 4 && at >= cooldown) {
                fun median(v: List<Double>): Double = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
                val seed = Seed(frame, median(s.points.map { it.x }), median(s.points.map { it.y }))
                seed.refs += frame.articleId
                near(seed)?.let { seed.peak = it; seed.peakAt = at }
                seeds += seed
                // A storm is unavailable, not a truncated positive.
                if (seeds.size > 32) { seeds.clear(); cooldown = at + 1_500_000_000L }
            }
        }
        return result
    }
}

internal data class TerminalWhiteCoreSequence(
    override val startedAt: Long,
    override val clearedAt: Long,
    override val evidenceReferences: List<String>,
) : TerminalFinishSequence

/** A sustained foreground disk followed by two readable clear frames; no KO is implied. */
internal object TerminalWhiteCoreSequences {
    fun find(frames: List<TerminalEffectFrame>): List<TerminalWhiteCoreSequence> {
        data class Run(val first: TerminalEffectFrame, var lastBright: Long, var brightCount: Int,
            var clearCount: Int = 0, val refs: MutableSet<String> = linkedSetOf())
        var previous: TerminalParticleSample? = null
        var run: Run? = null
        val result = mutableListOf<TerminalWhiteCoreSequence>()
        for ((at, copies) in frames.groupBy { it.sample.sourceAtNanos }.toSortedMap()) {
            if (copies.map { it.sample }.distinct().size != 1) { previous = null; run = null; continue }
            val frame = copies.minBy { it.articleId }
            val s = frame.sample
            val old = previous
            previous = s
            val reading = s.whiteCore
            val bounds = s.bounds
            if ((s.status != "SAMPLED" && s.status != "CLUTTER") || reading == null ||
                bounds?.size != 4 || s.sourceWidth <= 0 || s.sourceHeight <= 0 ||
                bounds[0] !in 0 until bounds[2] || bounds[2] > s.sourceWidth ||
                bounds[1] !in 0 until bounds[3] || bounds[3] > s.sourceHeight) {
                run = null
                continue
            }
            if (old == null || s.previousSourceAtNanos != old.sourceAtNanos ||
                at - old.sourceAtNanos !in 1..250_000_000L || bounds != old.bounds ||
                s.sourceWidth != old.sourceWidth || s.sourceHeight != old.sourceHeight ||
                s.publicationStream != old.publicationStream ||
                (s.publicationSequence != null && old.publicationSequence != null &&
                    s.publicationSequence <= old.publicationSequence)) run = null
            val core = reading.strongest
            if (core != null && (core.fraction !in .9..1.0 || !core.x.isFinite() || !core.y.isFinite() ||
                    core.x < bounds[0] || core.x >= bounds[2] || core.y < bounds[1] || core.y >= bounds[3])) {
                run = null
                continue
            }
            val active = run
            val origin = active?.first?.sample?.whiteCore?.strongest
            val established = active != null && active.brightCount >= 3 &&
                active.lastBright - active.first.sample.sourceAtNanos >= 100_000_000L
            val nearOrigin = core != null && origin != null &&
                hypot(core.x - origin.x, core.y - origin.y) <= s.sourceWidth * .09
            if (core != null && (!established || nearOrigin)) {
                if (active == null || !nearOrigin || active.clearCount != 0 ||
                    at - active.first.sample.sourceAtNanos > 1_500_000_000L) {
                    run = Run(frame, at, 1, refs = linkedSetOf(frame.articleId))
                } else {
                    active.brightCount++
                    active.lastBright = at
                    active.refs += frame.articleId
                }
            } else if (active != null) {
                // A separated leftover sparkle is not the sustained foreground core.
                if (!established || at - active.lastBright > 350_000_000L) {
                    run = null
                } else {
                    active.refs += frame.articleId
                    if (core == null) active.clearCount++
                    if (active.clearCount == 2) {
                        result += TerminalWhiteCoreSequence(active.first.sample.sourceAtNanos, at, active.refs.toList())
                        run = null
                    }
                }
            }
        }
        return result
    }
}
