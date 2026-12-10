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
    fun find(frames: List<TerminalEffectFrame>, requiredClearFrames: Int = 2,
        coreSupported: (TerminalParticleSample, TerminalFlashFeature) -> Boolean = { _, _ -> false },
    ): List<TerminalCollapseSequence> {
        val tracker = OrderedTracker(requiredClearFrames, coreSupported)
        val result = mutableListOf<TerminalCollapseSequence>()
        // A source instant with conflicting readings is an unavailable barrier.
        for ((_, copies) in frames.groupBy { it.sample.sourceAtNanos }.toSortedMap()) {
            if (copies.map { it.sample }.distinct().size != 1) {
                tracker.interrupt()
                continue
            }
            val frame = copies.minBy { it.articleId }
            tracker.accept(frame.sample, frame.articleId)?.let(result::add)
        }
        return result
    }

    /** One source-ordered pass. Live samples have no Article ID until their batch publishes. */
    internal class OrderedTracker(
        private val requiredClearFrames: Int = 2,
        private val coreSupported: (TerminalParticleSample, TerminalFlashFeature) -> Boolean = { _, _ -> false },
    ) {
        private data class Seed(val startedAt: Long, val x: Double, val y: Double,
            var peak: TerminalFlashFeature? = null, var peakAt: Long = 0,
            var contractedAt: Long? = null, var clearFrames: Int = 0,
            val refs: MutableSet<String> = linkedSetOf())

        private val seeds = mutableListOf<Seed>()
        private var previous: TerminalParticleSample? = null
        private var cooldown = Long.MIN_VALUE

        fun interrupt() {
            seeds.clear()
            previous = null
        }

        fun accept(sample: TerminalParticleSample, articleId: String? = null): TerminalCollapseSequence? {
            val at = sample.sourceAtNanos
            val old = previous
            val contiguous = old != null && at - old.sourceAtNanos in 1..250_000_000L &&
                sample.previousSourceAtNanos == old.sourceAtNanos && sample.sourceWidth == old.sourceWidth &&
                sample.sourceHeight == old.sourceHeight && sample.bounds == old.bounds &&
                sample.publicationStream == old.publicationStream
            previous = sample
            if (!contiguous || sample.status != "SAMPLED") {
                seeds.clear()
                return null
            }
            val b = sample.bounds
            if (b?.size != 4 || b[0] < 0 || b[1] < 0 || b[2] > sample.sourceWidth || b[3] > sample.sourceHeight ||
                b[0] >= b[2] || b[1] >= b[3] ||
                (sample.publicationSequence != null && old?.publicationSequence != null &&
                    sample.publicationSequence <= old.publicationSequence)) {
                seeds.clear()
                return null
            }
            fun inside(x: Double, y: Double) = x.isFinite() && y.isFinite() &&
                x >= b[0] && x < b[2] && y >= b[1] && y < b[3]
            if (sample.flashes.size > 16 || sample.points.size > 128 || sample.flashes.any {
                    !inside(it.x,it.y) || it.area <= 0 || it.density !in .4..1.0
                } || sample.points.any { !inside(it.x,it.y) }) {
                seeds.clear()
                return null
            }
            seeds.removeAll { at - it.startedAt > 1_500_000_000L }
            fun near(seed: Seed) = sample.flashes.filter {
                hypot(it.x - seed.x, it.y - seed.y) <= .15 * sample.sourceWidth
            }.maxByOrNull { it.area }
            for (seed in seeds) {
                articleId?.let(seed.refs::add)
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
                        seeds.clear()
                        cooldown = at + 500_000_000L
                        return TerminalCollapseSequence(seed.startedAt, seed.peakAt, seed.contractedAt!!,
                            at, seed.refs.toList())
                    }
                }
            }
            if (at >= cooldown && seeds.isEmpty()) {
                val core = sample.flashes.filter { coreSupported(sample, it) }.singleOrNull()
                if (core != null) {
                    val seed = Seed(at, core.x, core.y, core, at)
                    articleId?.let(seed.refs::add)
                    seeds += seed
                }
            }
            if (sample.points.size >= 4 && at >= cooldown) {
                fun median(v: List<Double>): Double = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
                val seed = Seed(at, median(sample.points.map { it.x }), median(sample.points.map { it.y }))
                articleId?.let(seed.refs::add)
                near(seed)?.let { seed.peak = it; seed.peakAt = at }
                seeds += seed
                // A storm is unavailable, not a truncated positive.
                if (seeds.size > 32) { seeds.clear(); cooldown = at + 1_500_000_000L }
            }
            return null
        }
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
