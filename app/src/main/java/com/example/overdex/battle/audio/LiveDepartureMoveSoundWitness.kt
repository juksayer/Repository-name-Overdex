package com.example.overdex.battle.audio

import android.content.Context
import android.util.Log
import com.example.overdex.battle.artifact.AudioArtifactReference
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.Match
import com.example.overdex.battle.observation.Observer
import com.example.overdex.battle.observation.isAttackOwnerIdentity
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject

/** Checks the already saved game-audio clip only when a distinct, sided departure cry is available. */
class LiveDepartureMoveSoundWitness internal constructor(
    private val readClip: (AudioArtifactReference) -> ByteArray?,
    private val loadReferences: (BattleCryLocalized, Set<String>) -> List<ReplayAudioReference>,
) : Observer {
    constructor(context: Context) : this({ ref ->
        File(context.filesDir, ref.relativePath).takeIf { it.isFile && it.length() == ref.byteCount }?.readBytes()
    }, referenceLoader(context))

    override val observerId = ObserverId(SOURCE, ObservationSource.AUDIO_CAPTURE)
    override val name = "Fast Move Audio at Departure"
    private var worker: Job? = null

    override fun start(match: Match) {
        if (worker != null) return
        worker = match.launchDepartureAudioReview {
            val pending = linkedMapOf<String, RealityArticle>()
            val measuredCries = mutableSetOf<Pair<String, Boolean>>()
            val attempts = mutableMapOf<String, Request>()
            var fromNanos = Long.MIN_VALUE
            var cursor = 0
            match.departureAudioUpdates.collect {
                val tail = match.realityTimeline.getArticlesFrom(cursor)
                cursor += tail.size
                var earliestInput = Long.MAX_VALUE
                for (article in tail) {
                    if (!isInput(article)) continue
                    val at = article.monotonicTimeNanos ?: continue
                    if (at < fromNanos) continue
                    if (isBoundary(article)) {
                        fromNanos = at
                        earliestInput = Long.MAX_VALUE
                        pending.clear()
                        attempts.clear()
                        measuredCries.clear()
                        continue
                    }
                    if (article.payload is RepeatCryDepartureCandidateObserved || article.payload is ActivePokemonFaintedWitnessed) {
                        pending[article.id.value] = article
                        if (pending.size > CryDepartureEvidence.MAX_CRIES) {
                            val oldest = pending.keys.first()
                            pending.remove(oldest)
                            attempts.remove(oldest)
                        }
                    }
                    earliestInput = minOf(earliestInput, at)
                }
                // Later sightings need no scan. A delayed earlier identity, move, or clip can
                // complete a pending request, including while an earlier comparison was running.
                if (pending.values.none { earliestInput <= it.monotonicTimeNanos!! }) {
                    match.markDepartureAudioReviewed(cursor)
                    return@collect
                }
                val rows = match.realityTimeline.getArticles().asSequence().take(cursor)
                    .filter { (it.monotonicTimeNanos ?: Long.MIN_VALUE) >= fromNanos }.toList()
                val waiting = pending.values.iterator()
                while (waiting.hasNext()) {
                    val occurrence = waiting.next()
                    if (earliestInput > occurrence.monotonicTimeNanos!!) continue
                    val request = request(occurrence, rows) ?: continue
                    val key = occurrence.id.value
                    val cryId = request.cry.id.value
                    val confirmed = occurrence.payload is ActivePokemonFaintedWitnessed
                    val reviewedCry = cryId to confirmed
                    // A repeat-cry comparison and a confirmed faint inspect
                    // different parts of the waveform. The first cannot satisfy the second.
                    if (reviewedCry in measuredCries || rows.any { it.sourceId.id == SOURCE &&
                            it.payload is DepartureFastMoveSoundMeasured &&
                            cryId in it.evidenceReferences.orEmpty() && key in it.evidenceReferences.orEmpty() }) {
                        waiting.remove()
                        attempts.remove(key)
                        continue
                    }
                    if (attempts[key] == request) continue
                    attempts[key] = request
                    val (sound, measuredClip) = try {
                        measure(request)
                    } catch (error: IOException) {
                        Log.w("DepartureMoveSound", "Preserved audio unavailable", error)
                        null
                    } ?: continue
                    ensureActive()
                    // Read source-time identity changes that arrived during disk/CPU work before
                    // publishing an association with those identities as its evidence.
                    val added = match.realityTimeline.getArticlesFrom(cursor)
                    if (added.any { isBoundary(it) && (it.monotonicTimeNanos ?: Long.MIN_VALUE) >= fromNanos }) continue
                    val lateInputs = added.filter { isInput(it) &&
                        (it.monotonicTimeNanos ?: Long.MIN_VALUE) in fromNanos..occurrence.monotonicTimeNanos }
                    if (lateInputs.isNotEmpty() && request(occurrence, rows + lateInputs) != request) {
                        attempts.remove(key)
                        continue
                    }
                    if (measuredCries.size >= 2 * CryDepartureEvidence.MAX_CRIES || !measuredCries.add(reviewedCry)) continue
                    waiting.remove()
                    attempts.remove(key)
                    match.custody.submitTestimony(SourceId(SOURCE), sound, request.cry.perceivedAt,
                        sound.fragments.minOf { it.correlation },
                        (listOf(measuredClip.id.value, cryId, key) + request.moves.map { it.id.value }).distinct(),
                        requireNotNull(request.cry.monotonicTimeNanos))
                }
                match.markDepartureAudioReviewed(cursor)
            }
        }
    }

    override fun stop() {
        worker?.cancel()
        worker = null
    }

    private data class Request(
        val repeat: RealityArticle, val cry: RealityArticle, val clips: List<RealityArticle>, val moves: List<RealityArticle>,
    )

    private fun request(repeat: RealityArticle, rows: List<RealityArticle>): Request? {
        val event = repeat.payload as? RepeatCryDepartureCandidateObserved
        val faint = repeat.payload as? ActivePokemonFaintedWitnessed
        val recipient = event?.side ?: faint?.side ?: return null
        val species = event?.speciesId ?: faint?.speciesId ?: return null
        val cryIds = event?.cryOccurrenceIds ?: repeat.evidenceReferences.orEmpty()
        val at = repeat.monotonicTimeNanos ?: return null
        val cry = rows.singleOrNull { row ->
            val sound = row.payload as? BattleCryLocalized
            row.id.value in cryIds && row.sourceId.id == CryDepartureEvidence.SOURCE &&
                row.monotonicTimeNanos == at && sound != null && sound.speciesId == species && sound.correlation in .80f..1f
        } ?: return null
        val clip = rows.singleOrNull { row ->
            row.id.value in cry.evidenceReferences.orEmpty() && row.sourceId.id == "LOCALIZED_CRY_AUDIO_CAPTURE" &&
                (row.payload as? AudioCaptured)?.cueKind == "LOCALIZED_CRY"
        }
        if (clip == null && faint == null) return null
        val history = rows.filter { it.monotonicTimeNanos?.let { time -> time <= at } == true }
        val moves = ActivePokemonSide.entries.map { side ->
            val identities = history.filter { row -> (row.payload as? ActivePokemonSpeciesWitnessed)?.side == side &&
                isAttackOwnerIdentity(row) }
            val latest = identities.maxByOrNull { it.monotonicTimeNanos!! } ?: return null
            val active = latest.payload as ActivePokemonSpeciesWitnessed
            val speciesId = active.speciesId ?: return null
            if ((side == recipient) != (speciesId == species)) return null
            val previous = identities.filter { (it.payload as ActivePokemonSpeciesWitnessed).speciesId != speciesId }
                .maxOfOrNull { it.monotonicTimeNanos!! } ?: Long.MIN_VALUE
            val since = identities.filter { it.monotonicTimeNanos!! > previous }.minOfOrNull { it.monotonicTimeNanos!! }
                ?: return null
            val supported = history.filter { row ->
                val move = row.payload as? FastMoveIdentified
                move?.side == side && row.monotonicTimeNanos!! >= since &&
                    move.speciesName.equals(active.speciesName, ignoreCase = true)
            }
            val lastTime = supported.maxOfOrNull { it.monotonicTimeNanos!! } ?: return null
            val last = supported.filter { it.monotonicTimeNanos == lastTime }
            if (last.map { (it.payload as FastMoveIdentified).moveName.lowercase() }.distinct().size != 1) return null
            last.first()
        }
        if (moves.map { (it.payload as FastMoveIdentified).moveName.lowercase() }.distinct().size != 2) return null
        val alternatives = if (faint == null) emptyList() else history.filter { row ->
            val audio = row.payload as? AudioCaptured
            audio != null && retainedMoveClip(row, audio) && audio.durationNanos in 1..MAX_DURATION &&
                at - row.monotonicTimeNanos!! < audio.durationNanos + 2_500_000_000L
        }.sortedByDescending { row ->
            val start = row.monotonicTimeNanos!!
            val end = start + (row.payload as AudioCaptured).durationNanos
            minOf(end, at) - maxOf(start, at - 2_500_000_000L)
        }
        val clips = (listOfNotNull(clip) + alternatives).distinctBy { (it.payload as AudioCaptured).artifact.sha256 }.take(4)
        return Request(repeat, cry, clips, moves).takeIf { clips.isNotEmpty() }
    }

    private suspend fun measure(request: Request): Pair<DepartureFastMoveSoundMeasured, RealityArticle>? {
        val names = request.moves.map { (it.payload as FastMoveIdentified).moveName }.toSet()
        val cry = request.cry.payload as BattleCryLocalized
        val refs = withContext(Dispatchers.IO) { loadReferences(cry, names) }
        for (clip in request.clips) {
            val measured = measureClip(request, clip, names, cry, refs)
            if (measured != null) return measured to clip
        }
        return null
    }

    private suspend fun measureClip(request: Request, clip: RealityArticle, names: Set<String>,
            cry: BattleCryLocalized, refs: List<ReplayAudioReference>): DepartureFastMoveSoundMeasured? {
        val audio = clip.payload as AudioCaptured
        val ref = audio.artifact
        if (audio.captureSource != "PLAYBACK_POKEMON_GO" || audio.durationNanos !in 1..MAX_DURATION ||
            ref.byteCount !in 44..2_880_044L || ref.mediaType != "audio/wav" || !SHA256.matches(ref.sha256) ||
            ref.relativePath != "artifacts/audio/sha256/${ref.sha256}.wav") return null
        val bytes = withContext(Dispatchers.IO) { readClip(ref) } ?: return null
        if (bytes.size.toLong() != ref.byteCount || statSoundSha256(bytes) != ref.sha256) return null
        val pcm = WavPcm16.decode(bytes) ?: return null
        if (pcm.channelCount != audio.channelCount || pcm.sampleRateHz != audio.sampleRateHz ||
            pcm.samples.size.toLong() > 15L * pcm.channelCount * pcm.sampleRateHz) return null
        val faint = request.repeat.payload as? ActivePokemonFaintedWitnessed
        val start = clip.monotonicTimeNanos ?: return null
        val at = request.cry.monotonicTimeNanos ?: return null
        val matched = if (faint != null) {
            val attacker = request.moves.map { it.payload as FastMoveIdentified }.single { it.side != faint.side }
            val samples = StatChangeSoundMatcher.mono8k(pcm)
            val skip = maxOf(0, ((at - start - 4_000_000_000L + 124_999L) / 125_000L).toInt())
            if (skip >= samples.size) return null
            val slice = samples.copyOfRange(skip, minOf(samples.size, skip + 32_000))
            val offset = skip * 125_000L
            DepartureMoveSoundMatcher.beforeCry(slice, clip.id.value, ref.sha256, start + offset, at,
                attacker, refs)?.let { fit -> fit.copy(fragments = fit.fragments.map {
                    it.copy(captureAtNanos = start, queryOffsetNanos = it.queryOffsetNanos + offset)
                }) }
        } else DepartureMoveSoundMatcher.measure(
            StatChangeSoundMatcher.mono8k(pcm), cry.speciesId, cry.referenceSha256, request.cry.monotonicTimeNanos!!,
            clip.id.value, ref.sha256, start, names, refs,
        )
        matched ?: return null
        return DepartureFastMoveSoundMeasured(matched.moveName, matched.fragments.first().referenceSha256,
            matched.estimatedOnsetNanos, matched.fragments.map {
                DepartureSoundFragment(it.queryOffsetNanos, it.referenceOffsetNanos, it.durationNanos, it.correlation)
            })
    }

    companion object {
        const val SOURCE = "DEPARTURE_FAST_MOVE_SOUND_WITNESS"
        private const val MAX_DURATION = 15_000_000_000L
        internal fun retainedMoveClip(row: RealityArticle, audio: AudioCaptured) =
            (audio.cueKind == "FAST_MOVE_AUDIO_STREAM" && row.sourceId.id == "FAST_MOVE_STREAM_AUDIO_CAPTURE") ||
                (audio.cueKind == "CHARGED_MOVE_EFFECT" && row.sourceId.id == "STAT_CHANGE_AUDIO_CAPTURE")
        private val SHA256 = Regex("[0-9a-f]{64}")

        private fun isBoundary(article: RealityArticle) = when (article.payload) {
            // Stop ends new capture. A confirmed faint and its saved pre-stop
            // audio remain eligible while the completed archive drains.
            ObservationRestartedByUser, ScreenIgnoredByUser -> true
            else -> false
        }

        internal fun isInput(article: RealityArticle) = when (val payload = article.payload) {
            is ActivePokemonFaintedWitnessed -> payload.basis == com.example.overdex.battle.inference.DepartureCryFaint.LAST &&
                payload.speciesId != null && article.sourceId.id == "${payload.side.name}_POKEMON_FAINT_WITNESS"
            is RepeatCryDepartureCandidateObserved -> article.sourceId.id == "REPEAT_CRY_DEPARTURE_WITNESS" &&
                payload.side != null && payload.possibleAppearanceIds.size == 1 && payload.cryOccurrenceIds.size == 2
            is ActivePokemonSpeciesWitnessed -> isAttackOwnerIdentity(article)
            is FastMoveIdentified -> true
            is BattleCryLocalized -> article.sourceId.id == CryDepartureEvidence.SOURCE
            is AudioCaptured -> payload.cueKind == "LOCALIZED_CRY" || retainedMoveClip(article, payload)
            else -> isBoundary(article)
        }

        private fun referenceLoader(context: Context): (BattleCryLocalized, Set<String>) -> List<ReplayAudioReference> {
            val cryCatalog by lazy { CryReferenceCatalog.load(context) }
            val fastCatalog by lazy {
                context.assets.open("fast_move_sounds/manifest.json").bufferedReader().use {
                    JSONObject(it.readText()).getJSONArray("references")
                }
            }
            return load@{ cry, names ->
                val ref = cryCatalog.referencesFor(cry.speciesId).firstOrNull { it.sha256 == cry.referenceSha256 }
                    ?: return@load emptyList()
                val cryPcm = cryCatalog.openVerified(context, ref)?.let(WavPcm16::decodeBundledReference)
                    ?: return@load emptyList()
                val refs = mutableListOf(ReplayAudioReference("Cry ${ref.speciesId}", false, ref.speciesId, ref.sha256, cryPcm))
                for (i in 0 until fastCatalog.length()) {
                    val entry = fastCatalog.getJSONObject(i)
                    val name = entry.getString("moveName")
                    if (names.none { it.equals(name, ignoreCase = true) }) continue
                    val bytes = context.assets.open("fast_move_sounds/${entry.getString("file")}").use { it.readBytes() }
                    val hash = entry.getString("sha256")
                    if (statSoundSha256(bytes) != hash) return@load emptyList()
                    val pcm = WavPcm16.decodeBundledReference(bytes) ?: return@load emptyList()
                    refs += ReplayAudioReference(name, false, null, hash, pcm)
                }
                refs
            }
        }
    }
}
