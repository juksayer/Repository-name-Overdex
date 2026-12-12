package com.example.overdex.battle.audio

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.RealityArticle
import kotlin.math.abs

/** Whole-reference measurements in the already preserved charge probe. Offsets stay relative
 * to the original recording, including when more than one slice contains the same sound. */
internal object ChargeClipCries {
    const val MAX_BYTES = 250_000L

    fun eligible(row: RealityArticle): Boolean {
        val clip = row.payload as? AudioCaptured ?: return false
        return row.sourceId.id == "STAT_CHANGE_AUDIO_CAPTURE" && clip.cueKind == "CHARGED_MOVE_EFFECT" &&
            !row.evidenceReferences.isNullOrEmpty() && clip.sampleRateHz == CryWaveformMatcher.RATE &&
            clip.channelCount == 1 && clip.durationNanos in 1..15_000_000_000L &&
            clip.artifact.byteCount in 1..MAX_BYTES
    }

    // A strong full cry can stand on its own. For a less clean recording require
    // a decisive lead over every other team species, even at their best offsets.
    internal fun clearChargeFit(fit: CryWaveformFit, lineup: List<CryWaveformFit>): Boolean {
        if (fit.correlation >= .90f) return true
        val competitor = lineup.filter { it.speciesId != fit.speciesId }.maxOfOrNull { it.correlation } ?: return false
        return fit.correlation >= .85f && fit.correlation - competitor >= .20f
    }

    fun measure(clip: AudioCaptured, bytes: ByteArray, matcher: CryWaveformMatcher): List<CryWaveformFit> {
        if (bytes.size.toLong() != clip.artifact.byteCount || statSoundSha256(bytes) != clip.artifact.sha256) return emptyList()
        val pcm = WavPcm16.decode(bytes) ?: return emptyList()
        if (pcm.channelCount != 1 || pcm.sampleRateHz != CryWaveformMatcher.RATE ||
            pcm.samples.size * 125_000L != clip.durationNanos || pcm.samples.isEmpty()) return emptyList()
        val width = minOf(pcm.samples.size, CryWaveformMatcher.MAX_QUERY_SAMPLES)
        val fits = mutableListOf<CryWaveformFit>()
        var offset = 0
        while (true) {
            val window = pcm.samples.copyOfRange(offset, offset + width)
            val lineup = matcher.measureMono8k(window)
            for (local in CryWaveformAcceptance.select(lineup)) {
                if (!clearChargeFit(local, lineup)) continue
                val fit = local.copy(offsetNanos = offset * 125_000L + local.offsetNanos)
                if (fits.none { it.speciesId == fit.speciesId && abs(it.offsetNanos - fit.offsetNanos) < fit.durationNanos })
                    fits += fit
            }
            if (offset + width == pcm.samples.size) break
            offset = minOf(offset + CryWaveformMatcher.RATE, pcm.samples.size - width)
        }
        return fits
    }
}

internal class ChargeClipContext {
    private var lastBallsAt = Long.MIN_VALUE
    private var lastBalls = 0
    fun observe(article: RealityArticle) {
        when (val p = article.payload) {
            ObservationRestartedByUser -> { lastBallsAt = Long.MIN_VALUE; lastBalls = 0 }
            is OpponentBattleResourceCountMeasured -> if (p.resource == OpponentBattleResource.POKE_BALLS &&
                article.sourceId.id == "OPPONENT_POKE_BALLS_WITNESS" && p.maximumCount == 3 &&
                article.monotonicTimeNanos != null && article.monotonicTimeNanos >= lastBallsAt) {
                lastBalls = p.visibleCount; lastBallsAt = article.monotonicTimeNanos
            }
            else -> Unit
        }
    }

    fun accepts(row: RealityArticle) = lastBalls == 1 && (row.monotonicTimeNanos ?: Long.MIN_VALUE) >= lastBallsAt &&
        ChargeClipCries.eligible(row)
}
