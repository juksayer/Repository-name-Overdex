package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.Pcm16Audio
import com.example.overdex.battle.audio.StatChangeSoundMatcher
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.replay.ReplayMixedAudioCandidate
import com.example.overdex.battle.replay.ReplayMixedAudioRecovery
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs

internal data class MatchEndFastSound(val measured: ArchivedDepartureFastMoveSoundMeasured, val sources: List<String>)

/** A saved match may outlive its loose WAV. Only read a requested original clip,
 * never extract it to disk. The matcher verifies the digest before decoding. */
internal fun retainedFastMoveClip(audio: ArchivedAudioCaptured, open: () -> InputStream?): ByteArray? {
    if (audio.byteCount !in 44..2_880_044 || audio.artifactPath != "artifacts/audio/sha256/${audio.sha256}.wav")
        return null
    return try {
        ZipInputStream(open() ?: return null).use { zip ->
            var found: ByteArray? = null
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name != audio.artifactPath) continue
                if (found != null) return null
                val bytes = ByteArray(audio.byteCount.toInt())
                var read = 0
                while (read < bytes.size) {
                    val n = zip.read(bytes, read, bytes.size - read)
                    if (n <= 0) return null
                    read += n
                }
                if (zip.read() != -1) return null
                found = bytes
            }
            found
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

/** A mixed sound can contain both sides. Require the configured owner's reference, two coherent
 * waveform fragments and a separately measured spectral onset from that same source clip. */
internal fun laterMatchEndSound(rows: List<ArchivedRealityArticle>, known: ArchivedFastMoveIdentified,
    lastUse: Long, cryAt: Long, load: (String, String) -> ReplayAudioReference?,
    read: (ArchivedAudioCaptured) -> ByteArray?): MatchEndFastSound? {
    if (known.moveDurationNanos !in 1..2_500_000_000L) return null
    val window = maxOf(lastUse + known.moveDurationNanos / 2, cryAt - 2 * known.moveDurationNanos)
    if (window >= cryAt) return null
    val ownerOnly = rows.any { row ->
        val hit = row.payload as? ArchivedFinishingHitCredited
        hit != null && hit.valid && hit.basis == LiveFinishingHitResolver.FINAL_CRY_OWNER &&
            hit.moveKind == "UNKNOWN" && hit.landingAtNanos == cryAt && hit.attackingSide == known.side &&
            hit.attackerSpeciesName.equals(known.speciesName, true)
    }
    val sounds = rows.filter { it.payload is ArchivedFastMoveSoundMeasured &&
        it.monotonicTimeNanos!! in (window - 4_000_000_000L)..cryAt }.takeLast(12)
    val byId = rows.associateBy { it.articleId }
    val fits = sounds.flatMap { row ->
        val p = row.payload as ArchivedFastMoveSoundMeasured
        val owners = p.referenceSearchScopes.filter { scope -> scope.moveNames.any { it.equals(known.moveName, true) } }
        if (owners.singleOrNull()?.let { it.side == known.side && it.speciesName.equals(known.speciesName, true) } != true)
            return@flatMap emptyList()
        val candidate = p.referenceCandidates.singleOrNull { it.moveName.equals(known.moveName, true) }
            ?: return@flatMap emptyList()
        // A different move scoped only to the recipient cannot win KO credit.
        // A sound shared by both sides is still ambiguous (owners above).
        val focused = ownerOnly && p.audible && candidate.similarity >= .89f &&
            candidate.changingSimilarity >= .75f && candidate.referenceOffsetNanos == 0L &&
            candidate.matchedDurationNanos >= 400_000_000L
        val standard = candidate.similarity >= .90f
        if (!focused && !standard) return@flatMap emptyList()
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
        val local = if (focused) atSpectralOnset(pcm, clip.articleId, start, audio.sha256, reference, spectralAt, cryAt) else null
        val candidates = when {
            local != null -> listOf(local)
            standard -> ReplayMixedAudioRecovery.measure(pcm, clip.articleId, start,
                audio.sha256, listOf(reference), shortFragments = true)
            else -> emptyList()
        }
        candidates
            .filter { fit -> fit.estimatedOnsetNanos in window until cryAt &&
                abs(fit.estimatedOnsetNanos - spectralAt) <= 16_000_000L && fit.fragments.all { it.correlation >= .30f } }
            .map { fit -> MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured(known.moveName, reference.sha256,
                fit.estimatedOnsetNanos, fit.fragments.map { ArchivedDepartureSoundFragment(it.queryOffsetNanos,
                    it.referenceOffsetNanos, it.durationNanos, it.correlation) }), listOf(clip.articleId, row.articleId)) }
    }
    return fits.maxByOrNull { it.measured.excerptAtNanos }
}

/** A louder repetition elsewhere in the clip can steal one fragment of a quieter
 * attack. Check its first two 200 ms segments together, keeping original offsets. */
private fun atSpectralOnset(pcm: Pcm16Audio, clipId: String, start: Long, hash: String,
    reference: ReplayAudioReference, spectralAt: Long, cryAt: Long): ReplayMixedAudioCandidate? {
    val sample = 125_000L // mono 8 kHz
    val samples = StatChangeSoundMatcher.mono8k(pcm)
    val from = maxOf(0L, (spectralAt - start - 16_000_000L) / sample)
    val until = minOf(samples.size.toLong(), (minOf(cryAt, spectralAt + 416_000_000L) - start) / sample)
    if (until - from < 3_200) return null
    val offset = from * sample
    val slice = Pcm16Audio(8000, 1, samples.copyOfRange(from.toInt(), until.toInt()))
    val fit = ReplayMixedAudioRecovery.measure(slice, clipId, start + offset, hash, listOf(reference),
        shortFragments = true).singleOrNull { candidate ->
        val parts = candidate.fragments.sortedBy { it.referenceOffsetNanos }
        parts.size == 2 && parts[0].referenceOffsetNanos == 0L && parts[1].referenceOffsetNanos == 200_000_000L &&
            parts.all { it.correlation >= .35f } &&
            abs(parts[0].estimatedOnsetNanos - parts[1].estimatedOnsetNanos) <= 1_000_000L
    } ?: return null
    return fit.copy(fragments = fit.fragments.sortedBy { it.referenceOffsetNanos }.map {
        it.copy(captureAtNanos = start, queryOffsetNanos = it.queryOffsetNanos + offset)
    })
}
