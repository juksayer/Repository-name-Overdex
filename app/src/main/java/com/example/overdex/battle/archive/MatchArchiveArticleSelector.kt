package com.example.overdex.battle.archive

import com.example.overdex.battle.replay.ReplayShieldPanel
import com.example.overdex.battle.observation.BattleCalibrationPreviewSelection
import com.example.overdex.battle.observation.FINAL_HIT_CROP_SOURCE
import com.example.overdex.battle.audio.LOCALIZED_CRY_CUE
import com.example.overdex.battle.audio.ENDING_CRY_LOOKBACK
import com.example.overdex.battle.audio.ENDING_CRY_TAIL
import com.example.overdex.battle.audio.FINAL_EXCHANGE_AUDIO_SOURCE
import com.example.overdex.battle.audio.FINAL_EXCHANGE_AUDIO_CUE
import com.example.overdex.battle.audio.FINAL_EXCHANGE_MAX_DURATION_NANOS

/** Selects a self-contained Timeline slice for a requested archive profile. */
object MatchArchiveArticleSelector {
    fun select(
        articles: List<ArchivedRealityArticle>,
        mode: MatchArchiveExportMode
    ): List<ArchivedRealityArticle> {
        if (mode != MatchArchiveExportMode.COMPACT_CITED_EVIDENCE) return articles

        val byId = articles.associateBy { it.articleId }
        val retainedIds = linkedSetOf<String>()
        val pendingIds = ArrayDeque<String>()
        val previewIds = calibrationPreviewIds(articles)
        val exchangeAudioIds = finalExchangeAudioIds(articles, byId)
        val endingAnnouncementIds = articles.groupBy { it.matchId }.entries.flatMap { (matchId, rows) ->
            ReplayEndingAnnouncementCrops.select(rows) + MatchEndConcession.candidateCrops(MatchArchive(matchId = matchId, articles = rows))
        }.mapTo(hashSetOf()) { it.articleId }
        // Preserve raw windup candidates from the existing collector, even
        // when nothing in the strip is readable text. No new live reader.
        val shieldPanelCropIds = articles.groupBy { it.matchId }.values.flatMap(ReplayShieldPanel::candidates)
            .mapTo(hashSetOf()) { it.articleId }
        val endingHpFrameIds = articles.groupBy { it.matchId }.values.flatMap {
            ReplayEndingHpFrames.select(it)
        }.mapTo(hashSetOf()) { it.frame.articleId }

        val switchBallCropIds = articles.groupBy { it.matchId }.flatMap { (matchId, rows) ->
            // A completed snapshot can beat the handoff report. Keep small
            // native badge crops from the scheduled battle capture even when
            // the departure hint was never confirmed. They create no duty.
            val inBattle = rows.any { it.payload == ArchivedMatchStarted }
            if (inBattle) rows.filter(PlayerSwitchBallReservation::isCrop)
            else PlayerSwitchBallReservation.checks(rows, matchId).flatMap { it.crops }
        }.mapTo(hashSetOf()) { it.articleId }

        // The timeline remains intact. Raw artifact records join it only when a
        // retained observation explicitly cites them as evidence. The bounded,
        // explicitly named QTE/hand/charged-HP calibration samples and a bounded real-battle
        // LCD preview are retained independently of successful recognition. Hand
        // samples are raw calibration or bounded departure-hint captures, not
        // recall/send-out testimony.
        articles.filter {
            !isRawArtifact(it) || isCalibrationSample(it) ||
                it.articleId in previewIds || it.articleId in endingAnnouncementIds || it.articleId in endingHpFrameIds ||
                it.articleId in exchangeAudioIds || it.articleId in switchBallCropIds ||
                it.articleId in shieldPanelCropIds
        }.forEach { article ->
            retainedIds += article.articleId
            article.referencedArticleIds().forEach(pendingIds::addLast)
        }

        while (pendingIds.isNotEmpty()) {
            val article = byId[pendingIds.removeFirst()] ?: continue
            if (!retainedIds.add(article.articleId)) continue
            article.referencedArticleIds().forEach(pendingIds::addLast)
        }

        return articles.filter { it.articleId in retainedIds }
    }

    internal fun isRawArtifact(article: ArchivedRealityArticle): Boolean =
        article.payload is ArchivedCropCaptured || article.payload is ArchivedAudioCaptured

    /** Preserve each side’s latest HP clip and one result clip even if every recognizer abstained. */
    private fun finalExchangeAudioIds(rows: List<ArchivedRealityArticle>, byId: Map<String, ArchivedRealityArticle>): Set<String> {
        val retained = mutableMapOf<Pair<String, String>, ArchivedRealityArticle>()
        for (row in rows) {
            if (row.sourceId != FINAL_EXCHANGE_AUDIO_SOURCE && row.sourceId != "LOCALIZED_CRY_AUDIO_CAPTURE") continue
            val pcm = row.payload as? ArchivedAudioCaptured ?: continue
            val at = row.monotonicTimeNanos ?: continue
            val cue = row.evidenceReferences.orEmpty().singleOrNull()?.let(byId::get) ?: continue
            if (row.sourceId == "LOCALIZED_CRY_AUDIO_CAPTURE") {
                val end = cue.monotonicTimeNanos ?: continue
                if (cue.payload is ArchivedMatchEnded && cue.sourceId == "BATTLE_INTERPRETER" && cue.matchId == row.matchId &&
                    pcm.cueKind == LOCALIZED_CRY_CUE && pcm.captureSource == "PLAYBACK_POKEMON_GO" &&
                    pcm.durationNanos in 1..(ENDING_CRY_LOOKBACK + ENDING_CRY_TAIL) &&
                    end - at in 0..pcm.durationNanos) retained[row.matchId to LOCALIZED_CRY_CUE] = row
                continue
            }
            val hp = cue.payload as? ArchivedCompleteHpBarObserved ?: continue
            val cueAt = cue.monotonicTimeNanos ?: continue
            if (pcm.cueKind != FINAL_EXCHANGE_AUDIO_CUE || pcm.durationNanos !in 1..FINAL_EXCHANGE_MAX_DURATION_NANOS ||
                cueAt < at || cueAt - at > pcm.durationNanos || row.matchId != cue.matchId ||
                hp.side !in setOf("PLAYER", "OPPONENT") || cue.sourceId != "COMPLETE_${hp.side}_HP_BAR_FRAME_WITNESS") continue
            val key = row.matchId to hp.side
            if ((retained[key]?.monotonicTimeNanos ?: Long.MIN_VALUE) < at) retained[key] = row
        }
        return retained.values.mapTo(hashSetOf()) { it.articleId }
    }

    private fun isCalibrationSample(article: ArchivedRealityArticle): Boolean {
        val crop = article.payload as? ArchivedCropCaptured ?: return false
        return when (article.sourceId) {
            "QTE_TYPE_ICONS_CAPTURE" -> crop.cropName == "QteTypeIconsCrop"
            "OPPONENT_TRAINER_HAND_CAPTURE" -> crop.cropName == "OpponentTrainerHandCrop"
            FINAL_HIT_CROP_SOURCE -> crop.cropName in setOf("PlayerHpEvidenceCrop", "OpponentHpEvidenceCrop", "AnnouncementCrop")
            "CHARGED_IMPACT_HP_CAPTURE" -> crop.cropName == "ChargedImpactHpCrop"
            "OPPONENT_ENTRY_HP_PAIR_CAPTURE" -> crop.cropName == "OpponentEntryHpPairCrop"
            "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE" -> crop.cropName == "AnnouncementCrop"
            "FORCED_REPLACEMENT_MESSAGE_CAPTURE" -> crop.cropName == "ForcedReplacementMessageCrop"
            "PLAYER_TERMINAL_VISUAL_CAPTURE" -> crop.cropName == "PlayerTerminalVisualCrop"
            "OPPONENT_TERMINAL_VISUAL_CAPTURE" -> crop.cropName == "OpponentTerminalVisualCrop"
            else -> false
        }
    }

    /** At most eight extra raw previews; phase-bounded calibration samples remain independent. */
    private fun calibrationPreviewIds(articles: List<ArchivedRealityArticle>): Set<String> =
        articles.groupBy { it.matchId }.flatMap { (matchId, rows) ->
            BattleCalibrationPreviewSelection.fromArchivedArticles(matchId, rows)?.selectedArticleIds.orEmpty()
        }.toSet()

    private fun ArchivedRealityArticle.referencedArticleIds(): Sequence<String> = sequence {
        yieldAll(predecessorIds)
        evidenceReferences?.let { yieldAll(it) }
    }
}
