package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.replay.ReplayMixedAudioRecovery
import kotlin.math.abs

internal data class MatchEndFastSound(val measured: ArchivedDepartureFastMoveSoundMeasured, val sources: List<String>)

/** A mixed sound can contain both sides. Require the configured owner's reference, two coherent
 * waveform fragments and a separately measured spectral onset from that same source clip. */
internal fun laterMatchEndSound(rows: List<ArchivedRealityArticle>, known: ArchivedFastMoveIdentified,
    lastUse: Long, cryAt: Long, load: (String, String) -> ReplayAudioReference?,
    read: (ArchivedAudioCaptured) -> ByteArray?): MatchEndFastSound? {
    val window = maxOf(lastUse + known.moveDurationNanos / 2, cryAt - 2 * known.moveDurationNanos)
    if (window >= cryAt || known.moveDurationNanos !in 1..2_500_000_000L) return null
    val sounds = rows.filter { it.payload is ArchivedFastMoveSoundMeasured &&
        it.monotonicTimeNanos!! in (window - 4_000_000_000L)..cryAt }.takeLast(12)
    val byId = rows.associateBy { it.articleId }
    val fits = sounds.flatMap { row ->
        val p = row.payload as ArchivedFastMoveSoundMeasured
        val owners = p.referenceSearchScopes.filter { scope -> scope.moveNames.any { it.equals(known.moveName, true) } }
        if (owners.singleOrNull()?.let { it.side == known.side && it.speciesName.equals(known.speciesName, true) } != true)
            return@flatMap emptyList()
        val candidate = p.referenceCandidates.singleOrNull { it.moveName.equals(known.moveName, true) && it.similarity >= .90f }
            ?: return@flatMap emptyList()
        val clip = row.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull { it.payload is ArchivedAudioCaptured }
            ?: return@flatMap emptyList()
        val audio = clip.payload as ArchivedAudioCaptured
        val start = clip.monotonicTimeNanos ?: return@flatMap emptyList()
        val spectralAt = start + candidate.matchingOffsetNanos - candidate.referenceOffsetNanos
        if (spectralAt !in window until cryAt || audio.captureSource != "PLAYBACK_POKEMON_GO" ||
            audio.durationNanos !in 1..4_000_000_000L || audio.byteCount !in 44..2_880_044) return@flatMap emptyList()
        val reference = load(known.moveName, candidate.referenceSha256) ?: return@flatMap emptyList()
        val bytes = read(audio) ?: return@flatMap emptyList()
        if (statSoundSha256(bytes) != audio.sha256) return@flatMap emptyList()
        val pcm = WavPcm16.decode(bytes) ?: return@flatMap emptyList()
        ReplayMixedAudioRecovery.measure(pcm, clip.articleId, start, audio.sha256, listOf(reference), shortFragments = true)
            .filter { fit -> fit.estimatedOnsetNanos in window until cryAt &&
                abs(fit.estimatedOnsetNanos - spectralAt) <= 16_000_000L && fit.fragments.all { it.correlation >= .30f } }
            .map { fit -> MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured(known.moveName, reference.sha256,
                fit.estimatedOnsetNanos, fit.fragments.map { ArchivedDepartureSoundFragment(it.queryOffsetNanos,
                    it.referenceOffsetNanos, it.durationNanos, it.correlation) }), listOf(clip.articleId, row.articleId)) }
    }
    return fits.maxByOrNull { it.measured.excerptAtNanos }
}
