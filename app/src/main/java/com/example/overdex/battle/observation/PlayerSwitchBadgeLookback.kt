package com.example.overdex.battle.observation

import android.graphics.Bitmap
import com.example.overdex.battle.archive.PlayerSwitchBallReservation
import com.example.overdex.battle.archive.RealityArticleArchiveMapper
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.CapturedVisualFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Own just the native player resource strip before OCR or shared-frame delivery.
 * Nothing is published from this ring until a source-timed handoff owns a window.
 */
internal class PlayerSwitchBadgeLookback(private val store: CropArtifactStore) {
    internal data class Frame(val at: Long, val wallTime: Long, val provenance: BattleCropProvenance, val argb: IntArray) {
        val bytes get() = argb.size * Int.SIZE_BYTES
    }

    internal class Buffer {
        private val recent = ArrayDeque<Frame>()
        private val reserved = ArrayDeque<Frame>()
        private val requests = linkedSetOf<Long>()
        private var recentBytes = 0
        private var reservedBytes = 0
        private var sampledAt: Long? = null
        private var source: HpCropLookback.Source? = null

        @Synchronized fun maySample(source: HpCropLookback.Source, at: Long): Boolean {
            val old = this.source
            if (at < source.attempt || old != null && (source.attempt < old.attempt || source.stream < old.stream)) return false
            if (source != old) {
                this.source = source
                recent.clear()
                recentBytes = 0
                sampledAt = null
                // Never construct a pair across an attempt, display size, or stream change.
                reserved.clear()
                reservedBytes = 0
                requests.clear()
            }
            if (sampledAt?.let { at - it < INTERVAL } == true) return false
            sampledAt = at
            return true
        }

        @Synchronized fun add(source: HpCropLookback.Source, frame: Frame) {
            if (this.source != source || sampledAt != frame.at || frame.bytes !in 1..MAX_FRAME_BYTES) return
            while (recent.isNotEmpty() && (frame.at - recent.first().at > AGE ||
                recentBytes + frame.bytes > POOL_BYTES)) recentBytes -= recent.removeFirst().bytes
            recent.addLast(frame)
            recentBytes += frame.bytes
            if (requests.any { frame.at - it in 0..WINDOW }) retain(frame)
            requests.removeAll { frame.at - it > WINDOW }
        }

        @Synchronized fun reserve(attempt: Long, cue: Long) {
            if (source?.attempt != attempt || cue < attempt) return
            requests += cue
            if (requests.size > 32) requests.remove(requests.first())
            recent.filter { it.at - cue in 0..WINDOW }.forEach(::retain)
        }

        private fun retain(frame: Frame) {
            if (reserved.any { it.at == frame.at }) return
            while (reserved.isNotEmpty() && reservedBytes + frame.bytes > POOL_BYTES)
                reservedBytes -= reserved.removeFirst().bytes
            reserved.addLast(frame)
            reservedBytes += frame.bytes
        }

        @Synchronized fun inWindow(attempt: Long, from: Long, until: Long): List<Frame> {
            if (source?.attempt != attempt || from < attempt) return emptyList()
            return (reserved + recent).asSequence().filter { it.at in from..until }
                .distinctBy { it.at }.sortedBy { it.at }.toList()
        }
    }

    internal val buffer = Buffer()

    fun offer(geometry: BattleFrameGeometry, published: CapturedVisualFrame?, wallTime: Long, statusBarBottom: Int,
              overlay: AnchorRegion?, copy: (BattleCropBounds) -> IntArray?) {
        val source = geometry.source
        val at = geometry.capturedAtNanos
        if (!buffer.maySample(source, at)) return
        val contract = BattleCropContracts.playerPokeBalls
        val bounds = geometry.bounds(contract, published) ?: return
        val size = (bounds.right - bounds.left).toLong() * (bounds.bottom - bounds.top)
        // Do not preserve Android chrome, rendered HUD, or a mis-sized calibration.
        if (bounds.top < statusBarBottom || size * Int.SIZE_BYTES !in 1..MAX_FRAME_BYTES.toLong())
            return
        val provenance = BattleCropProvenance(contract.cropName, source.width, source.height, bounds)
        if (provenance.overlayBounds(overlay) != null) return
        val rgba = copy(bounds) ?: return
        if (rgba.size.toLong() != size) return
        for (i in rgba.indices) rgba[i] = Integer.rotateRight(rgba[i], 8)
        buffer.add(source, Frame(at, wallTime, provenance, rgba))
    }

    suspend fun publishForArchive(match: Match) = withContext(Dispatchers.IO) {
        val attempt = match.observationAttemptStartedAtNanos
        val id = MatchId(match.matchId)
        val rows = match.realityTimeline.getArticles().filter { it.matchId == id }
        // Map the small set of article types needed by the existing reservation planner.
        val relevant = rows.filter {
            it.payload == com.example.overdex.battle.custody.MatchStarted ||
                it.payload is com.example.overdex.battle.custody.MatchEnded ||
                it.payload == com.example.overdex.battle.custody.ObservationRestartedByUser ||
                it.payload == com.example.overdex.battle.custody.ScreenIgnoredByUser ||
                it.payload is com.example.overdex.battle.custody.ObservationSessionStoppedByUser ||
                it.payload is com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed ||
                it.sourceId.id == PlayerSwitchBallReservation.SOURCE ||
                it.payload is CropCaptured && it.sourceId.id in setOf(
                    PlayerSwitchBallReservation.CAPTURE, PlayerSwitchBallReservation.LOOKBACK, "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE")
        }.map(RealityArticleArchiveMapper::map)
        val checks = PlayerSwitchBallReservation.checks(relevant, match.matchId)
        val published = relevant.filter(PlayerSwitchBallReservation::isCrop).mapNotNullTo(hashSetOf()) { it.monotonicTimeNanos }
        for (check in checks) {
            val from = requireNotNull(check.cue.monotonicTimeNanos)
            if (from < attempt) continue
            var saved = 0
            for (frame in buffer.inWindow(attempt, from, check.stopExclusive - 1)) {
                if (saved >= 12 || attempt != match.observationAttemptStartedAtNanos) break
                if (!published.add(frame.at)) continue
                val w = frame.provenance.bounds.right - frame.provenance.bounds.left
                val h = frame.provenance.bounds.bottom - frame.provenance.bounds.top
                // No picture of a visible native ball row? There is no testimony to publish.
                if (OpponentBattleResourceCounter.pokeBallCount(w, h, null) { x, y -> frame.argb[y*w+x] } == null)
                    continue
                val bitmap = Bitmap.createBitmap(frame.argb, w, h, Bitmap.Config.ARGB_8888)
                val png = try { store.preservePng(bitmap) } finally { bitmap.recycle() } ?: continue
                if (attempt != match.observationAttemptStartedAtNanos) break
                match.custody.submitTestimony(SourceId(PlayerSwitchBallReservation.LOOKBACK),
                    CropCaptured(png, frame.provenance), frame.wallTime, null, emptyList(), frame.at)
                saved++
            }
        }
    }

    internal companion object {
        const val INTERVAL = 200_000_000L
        const val AGE = 24_000_000_000L
        const val WINDOW = PlayerSwitchBallReservation.WINDOW_NANOS
        const val POOL_BYTES = 3 * 1024 * 1024
        const val MAX_FRAME_BYTES = 96 * 1024
    }
}
