package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.data.observation.OutcomeTextRecognizer
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.BattleMode
import com.example.overdex.model.observation.CapturedVisualFrame
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Classifies the mode from one source frame while the versus screen is visible. */
internal class BattleModeWitness(
    private val input: ObservationInput,
    private val store: CropArtifactStore,
    private val isEnabled: () -> Boolean,
) : Observer {
    override val observerId = ObserverId(SOURCE_ID, ObservationSource.SCREEN_CAPTURE)
    override val name = "Battle Mode"
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { observation ->
            observation.launch {
                var lastProbeAt: Long? = null
                var classifiedScreen = false
                input.supplyFrames { frame ->
                    val at = frame.capturedAtMonotonicTimeNanos
                    if (!isEnabled() || lastProbeAt?.let { at - it < PROBE_INTERVAL_NANOS } == true) return@supplyFrames
                    lastProbeAt = at
                    try {
                        if (!BattleModeCue.hasVersusDivider(frame.bitmap)) {
                            classifiedScreen = false
                            return@supplyFrames
                        }
                        if (classifiedScreen) return@supplyFrames
                        val (headerCrop, rankCrop) = BattleModeCue.crops(frame) ?: return@supplyFrames
                        try {
                            val header = headerCrop.withOcrPixels { OutcomeTextRecognizer.readText(it) }
                            val rankedStart = BattleModeCue.hasRankedStartText(header)
                            val rank = if (rankedStart) {
                                rankCrop?.withOcrPixels { OutcomeTextRecognizer.readText(it) }
                            } else null
                            val decision = BattleModeCue.classify(header, rank) ?: return@supplyFrames
                            currentCoroutineContext().ensureActive()
                            val headerId = preserve(match, frame, headerCrop, header) ?: return@supplyFrames
                            val rankId = if (rank != null && rankCrop != null) {
                                preserve(match, frame, rankCrop, rank) ?: return@supplyFrames
                            } else null
                            match.custody.submitTestimony(SourceId(SOURCE_ID), RawTestimony(decision.name),
                                frame.capturedAtWallTimeMillis, null, listOfNotNull(headerId, rankId), at)
                            classifiedScreen = true
                        } finally {
                            headerCrop.bitmap.recycle()
                            rankCrop?.bitmap?.recycle()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Log.w("BattleMode", "Could not classify the versus screen", failure)
                    }
                }
            }
        }
    }

    private suspend fun preserve(match: Match, frame: CapturedVisualFrame,
        crop: ResolvedBattleCrop, rawText: String): String? {
        val artifact = store.preservePng(crop.bitmap) ?: return null
        val sourceTime = frame.capturedAtMonotonicTimeNanos
        val wallTime = frame.capturedAtWallTimeMillis
        val cropReceipt = match.custody.submitTestimony(SourceId("${SOURCE_ID}_CAPTURE"),
            CropCaptured(artifact, crop.provenance), wallTime, null, emptyList(), sourceTime)
        val cropId = match.awaitRawArticlePublished(cropReceipt.sequenceNumber).id.value
        val raw = match.custody.submitTestimony(SourceId("${SOURCE_ID}_OCR"), RawTestimony(rawText),
            wallTime, null, listOf(cropId), sourceTime)
        return match.awaitRawArticlePublished(raw.sequenceNumber).id.value
    }

    override fun stop() {
        scope?.cancel("Battle mode witness stopped")
        scope = null
    }

    companion object {
        const val SOURCE_ID = "BATTLE_MODE_WITNESS"
        private const val PROBE_INTERVAL_NANOS = 550_000_000L
    }
}

internal enum class TeamLeader { BLANCHE, CANDELA, SPARK }

internal object BattleModeCue {
    private val opponentLabel = AnchorRegion(.027f, .348f, .53f, .103f)
    private val playerRank = AnchorRegion(.766f, .855f, .192f, .075f)
    private val rankedBadges = setOf("ACE", "VETERAN", "EXPERT", "LEGEND")

    fun hasRankedStartText(header: String): Boolean =
        header.lineSequence().any { normalize(it) == "BATTLESTARTING" }

    fun classify(header: String, rank: String?): BattleMode? {
        val labels = header.lineSequence().map(::normalize).filter(String::isNotBlank).toList()
        if ("BATTLESTARTING" in labels) {
            val badge = normalize(rank.orEmpty())
            if ((badge.toIntOrNull() ?: 0) in 1..20 || badge in rankedBadges) {
                return BattleMode.GO_BATTLE_LEAGUE
            }
            return null
        }
        if (teamLeader(header) != null) return BattleMode.TEAM_LEADER
        return BattleMode.ROCKET.takeIf { labels.singleOrNull() == "TEAMGOROCKETGRUNT" }
    }

    fun teamLeader(header: String): TeamLeader? {
        val label = header.lineSequence().map(::normalize).filter(String::isNotBlank).singleOrNull()
        return TeamLeader.entries.firstOrNull { it.name == label }
    }

    fun crops(frame: CapturedVisualFrame): Pair<ResolvedBattleCrop, ResolvedBattleCrop?>? {
        if (!frame.canObserve(opponentLabel)) return null
        val header = BattleCropResolver.resolve("BattleModeOpponentLabelCrop", opponentLabel, frame, 24) ?: return null
        val rank = if (frame.canObserve(playerRank)) {
            BattleCropResolver.resolve("BattleModePlayerRankCrop", playerRank, frame, 24)
        } else null
        return header to rank
    }

    fun hasVersusDivider(bitmap: Bitmap): Boolean {
        // The horizontal line is visible at the screen edges even when the
        // setup overlay briefly covers the central VS disc.
        val left = (bitmap.width * .023f).toInt()
        val right = (bitmap.width * .976f).toInt()
        val margin = (bitmap.height * .012f).toInt().coerceAtLeast(2)
        fun pale(x: Int, y: Int): Boolean {
            val pixel = bitmap.getPixel(x, y)
            return minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) >= 238
        }
        return ((bitmap.height * .485f).toInt()..(bitmap.height * .516f).toInt()).any { y ->
            pale(left, y) && pale(right, y) && (!pale(left, y - margin) || !pale(right, y - margin))
        }
    }

    private fun normalize(text: String) = text.uppercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
}
