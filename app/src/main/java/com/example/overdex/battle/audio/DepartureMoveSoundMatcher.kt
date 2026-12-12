package com.example.overdex.battle.audio

import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.replay.ReplayMixedAudioCandidate
import com.example.overdex.battle.replay.ReplayMixedAudioRecovery
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Shared by live and saved-match analysis. Measures a coherent excerpt in preserved audio. */
internal object DepartureMoveSoundMatcher {
    /** Fit the archived full cry at its original sample. Remove it only from a scratch buffer. */
    fun residual(query: ShortArray, reference: ShortArray, offset: Int): ShortArray? {
        if (query.size > 32_000 || reference.size !in 800..32_000 || offset !in 0..query.size-reference.size) return null
        // Playback and the bundled cry can be a fraction of one 8 kHz sample apart.
        // Fit the same waveform at its two adjacent sample positions over the complete cry.
        var directPower = 0.0
        var delayedPower = 0.0
        var neighborProduct = 0.0
        var directProduct = 0.0
        var delayedProduct = 0.0
        var clipPower = 0.0
        var delayed = 0.0
        for (i in reference.indices) {
            val direct = reference[i].toDouble()
            val sample = query[offset + i].toDouble()
            directPower += direct * direct
            delayedPower += delayed * delayed
            neighborProduct += direct * delayed
            directProduct += direct * sample
            delayedProduct += delayed * sample
            clipPower += sample * sample
            delayed = direct
        }
        if (directPower <= 0 || clipPower <= 0 || abs(directProduct) / sqrt(directPower * clipPower) < .80) return null
        val determinant = directPower * delayedPower - neighborProduct * neighborProduct
        if (determinant <= directPower * delayedPower * 1e-6) return null
        val directGain = (directProduct * delayedPower - delayedProduct * neighborProduct) / determinant
        val delayedGain = (delayedProduct * directPower - directProduct * neighborProduct) / determinant
        val cleaned = query.copyOf()
        delayed = 0.0
        for (i in reference.indices) {
            val direct = reference[i].toDouble()
            cleaned[offset + i] = (query[offset + i] - directGain * direct - delayedGain * delayed)
                .roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            delayed = direct
        }
        return cleaned
    }

    /** Inspect only the audio preceding an independently located departure. Subtract
     * strongly aligned outgoing effects on a private copy before testing the incoming one. */
    fun beforeCry(samples: ShortArray, clipId: String, hash: String, start: Long, cryAt: Long,
                  attacker: com.example.overdex.battle.custody.FastMoveIdentified,
                  refs: List<ReplayAudioReference>): ReplayMixedAudioCandidate? {
        val duration = attacker.moveDurationNanos
        if (duration !in 1..2_500_000_000L || cryAt - start !in 1..4_000_000_000L) return null
        val end = ((cryAt - start) / 125_000L).toInt()
        val scratch = samples.copyOfRange(0, minOf(end, samples.size))
        val moves = refs.filter { !it.charged && it.speciesId == null }
        val incoming = moves.filter { it.name.equals(attacker.moveName, true) }
        val outgoing = moves - incoming.toSet()
        if (incoming.isEmpty() || outgoing.isEmpty()) return null
        fun fits(signal: ShortArray, at: Long, pool: List<ReplayAudioReference>) =
            ReplayMixedAudioRecovery.measure(Pcm16Audio(8000, 1, signal), clipId, at, hash, pool, shortFragments = true)
        // Strong independent fragments locate interfering sounds. Fitting local gain allows
        // for volume changes across an effect. Only the scratch samples are changed.
        val interference = fits(scratch, start, outgoing).filter { candidate ->
            candidate.fragments.all { it.correlation >= .55f }
        }.sortedByDescending { it.fragments.minOf { part -> part.correlation } }.take(4)
        for (effect in interference) {
            val ref = outgoing.first { it.sha256 == effect.fragments.first().referenceSha256 }
            val wave = StatChangeSoundMatcher.mono8k(ref.audio)
            val offset = ((effect.estimatedOnsetNanos - start) / 125_000L).toInt()
            for (i in maxOf(0, -offset) until minOf(wave.size, scratch.size - offset) step 400) {
                val last = minOf(i + 400, wave.size, scratch.size - offset)
                var cross = 0.0
                var power = 0.0
                for (j in i until last) {
                    cross += scratch[offset + j].toDouble() * wave[j]
                    power += wave[j].toDouble() * wave[j]
                }
                if (power == 0.0) continue
                val gain = cross / power
                for (j in i until last) scratch[offset + j] = (scratch[offset + j] - gain * wave[j])
                    .roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
        // Inspect the latest move-length interval independently so a louder earlier
        // performance cannot hide the final one. Match only complete aligned fragments.
        val first = maxOf(0, end - (duration / 125_000L).toInt())
        val offsetNs = first * 125_000L
        if (first >= scratch.size) return null
        return fits(scratch.copyOfRange(first, scratch.size), start + offsetNs, incoming).filter { candidate ->
            candidate.estimatedOnsetNanos in start + offsetNs until cryAt &&
                candidate.fragments.all { it.correlation >= .80f }
        }.singleOrNull()?.let { fit -> fit.copy(fragments = fit.fragments.map {
            it.copy(captureAtNanos = start, queryOffsetNanos = it.queryOffsetNanos + offsetNs)
        }) }
    }

    fun measure(
        samples: ShortArray,
        speciesId: Int,
        crySha256: String,
        cryAtNanos: Long,
        clipId: String,
        clipSha256: String,
        captureAtNanos: Long,
        moveNames: Set<String>,
        refs: List<ReplayAudioReference>,
    ): ReplayMixedAudioCandidate? {
        // A species can have multiple asset paths for the exact same verified waveform.
        val cryRef = refs.firstOrNull { it.speciesId == speciesId && it.sha256 == crySha256 } ?: return null
        val candidates = refs.filter { !it.charged && it.speciesId == null && moveNames.any { name -> name.equals(it.name,true) } }
        if (candidates.map { it.name.lowercase() }.distinct().size != moveNames.size) return null
        val offset = cryAtNanos - captureAtNanos
        if (offset !in 0..4_000_000_000L) return null
        val cleaned = residual(samples, StatChangeSoundMatcher.mono8k(cryRef.audio), (offset * 8000 / 1_000_000_000L).toInt()) ?: return null
        return ReplayMixedAudioRecovery.measure(Pcm16Audio(8000, 1, cleaned), clipId, captureAtNanos,
            clipSha256, candidates).singleOrNull {
            abs(it.estimatedOnsetNanos - cryAtNanos) <= 100_000_000L && it.fragments.all { part -> part.correlation >= .80f }
        }
    }
}
