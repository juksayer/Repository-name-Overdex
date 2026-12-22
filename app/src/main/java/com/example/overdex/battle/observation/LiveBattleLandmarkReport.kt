package com.example.overdex.battle.observation

import android.util.Log
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.model.observation.ObservationInput
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Optional, match-scoped debug trace. No testimony, availability, or calibration writes. */
internal class LiveBattleLandmarkReport(
    private val input: ObservationInput,
    private val directory: File,
    private val eligible: () -> Boolean,
) : Observer {
    override val observerId = ObserverId("BATTLE_LANDMARK_REPORT", ObservationSource.SCREEN_CAPTURE)
    override val name = "Battle landmark diagnostics"
    override val managesAvailability = true
    private var job: Job? = null

    override fun start(match: Match) {
        if (job != null) return
        job = CoroutineScope(Dispatchers.Default).launch {
            val detector = BattleLandmarkDetector()
            val sampling = LandmarkSampling()
            val proposals = BattleLandmarkProposals()
            try {
                val file = withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    File.createTempFile("landmarks-", ".tsv", directory).also {
                        it.writeText(BattleLandmarkReport.HEADER)
                    }
                }
                input.supplyFrames { frame ->
                    val geometry = frame.geometry ?: return@supplyFrames
                    if (!eligible() || !frame.belongsTo(match) || !sampling.accept(geometry)) return@supplyFrames
                    val bitmap = frame.bitmap
                    val excluded = buildList {
                        if (frame.statusBarBottomPx > 0) add(BattleCropBounds(0, 0, bitmap.width, frame.statusBarBottomPx))
                        for (region in listOfNotNull(frame.overlayRegion, frame.retainedBadgeRegion)) {
                            BattleCropResolver.resolveBounds(region, bitmap.width, bitmap.height)?.let(::add)
                        }
                    }
                    val report = BattleLandmarkReport.measure(detector, geometry, frame.publication?.sequenceNumber,
                        excluded, proposals) { y, rows, pixels ->
                        bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, rows)
                    }
                    val text = report.toTsv()
                    withContext(Dispatchers.IO) { file.appendText(text) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // An inaccessible report directory or unreadable bitmap must not end observation.
                Log.w("BattleLandmarks", "Stopped optional landmark measurements", failure)
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
    }
}

/** No backlog or catch-up burst. Scope and budget are for one match, including stream restarts. */
internal class LandmarkSampling {
    private var last: Long? = null
    private var samples = 0

    fun accept(geometry: BattleFrameGeometry): Boolean {
        if (samples >= 720) return false
        val at = geometry.capturedAtNanos
        last?.let { if (at - it < 500_000_000L) return false }
        last = at
        samples++
        return true
    }
}
