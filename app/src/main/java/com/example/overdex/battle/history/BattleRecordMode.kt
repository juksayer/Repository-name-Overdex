package com.example.overdex.battle.history

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.observation.BattleModeCue
import com.example.overdex.battle.observation.BattleModeWitness
import com.example.overdex.battle.observation.GRUNT_DEFEATED_SUMMARY
import com.example.overdex.battle.observation.ROCKET_SUMMARY_WITNESS
import com.example.overdex.battle.observation.TeamLeader
import com.example.overdex.model.BattleMode

internal data class BattleRecordContext(val mode: BattleMode, val teamLeader: TeamLeader? = null)

internal fun battleRecordMode(archive: MatchArchive): BattleMode = battleRecordContext(archive).mode

/** Uses the same source-timed mode evidence for records and Replay's match theme. */
internal fun battleRecordContext(archive: MatchArchive): BattleRecordContext {
    val rows = archive.articles
    val go = rows.asSequence().filter { it.payload is ArchivedMatchStarted }.mapNotNull { it.monotonicTimeNanos }.minOrNull()
    val end = rows.asSequence().filter { it.payload is ArchivedMatchEnded }.mapNotNull { it.monotonicTimeNanos }.minOrNull()
    val entryBoundary = go ?: end ?: Long.MAX_VALUE
    val attempt = rows.asSequence().filter {
        it.payload is ArchivedObservationRestartedByUser || it.payload is ArchivedScreenIgnoredByUser
    }.mapNotNull { it.monotonicTimeNanos }.filter { it < entryBoundary }.maxOrNull() ?: Long.MIN_VALUE
    val observations = rows.mapNotNull { row ->
        val at = row.monotonicTimeNanos ?: return@mapNotNull null
        val mode = when (val payload = row.payload) {
            is ArchivedMatchOutcomeLabelWitnessed -> BattleMode.ROCKET.takeIf {
                row.sourceId == ROCKET_SUMMARY_WITNESS && payload.basis == GRUNT_DEFEATED_SUMMARY &&
                    payload.result == "WIN" && row.evidenceReferences.orEmpty().isNotEmpty() &&
                    (go == null || at >= go) && (end == null || at <= end)
            }
            is ArchivedRawText -> when {
                row.evidenceReferences.isNullOrEmpty() -> null
                row.sourceId == BattleModeWitness.SOURCE_ID && at in attempt until entryBoundary ->
                    BattleMode.entries.firstOrNull { it.name == payload.value && it != BattleMode.UNCLASSIFIED }
                row.sourceId == "ANNOUNCEMENT_WITNESS" && go != null && at >= go &&
                    (end == null || at - end <= 30_000_000_000L) &&
                    payload.value.lineSequence().any { it.trim().equals("Grunt Defeated", ignoreCase = true) } ->
                    BattleMode.ROCKET
                else -> null
            }
            else -> null
        } ?: return@mapNotNull null
        row to mode
    }
    val mode = observations.map { it.second }.distinct().singleOrNull() ?: BattleMode.UNCLASSIFIED
    if (mode != BattleMode.TEAM_LEADER) return BattleRecordContext(mode)

    val byId = rows.associateBy { it.articleId }
    val source = BattleModeWitness.SOURCE_ID
    val leaders = observations.flatMap { (decision, _) ->
        if (decision.matchId != archive.matchId) return@flatMap emptyList()
        decision.evidenceReferences.orEmpty().mapNotNull { id ->
            val reading = byId[id] ?: return@mapNotNull null
            if (reading.sourceId != "${source}_OCR" || reading.matchId != decision.matchId ||
                reading.monotonicTimeNanos != decision.monotonicTimeNanos) return@mapNotNull null
            val text = reading.payload as? ArchivedRawText ?: return@mapNotNull null
            val hasVersusCrop = reading.evidenceReferences.orEmpty().mapNotNull(byId::get).any { crop ->
                crop.matchId == reading.matchId && crop.sourceId == "${source}_CAPTURE" &&
                    crop.monotonicTimeNanos == reading.monotonicTimeNanos &&
                    (crop.payload as? ArchivedCropCaptured)?.cropName == "BattleModeOpponentLabelCrop"
            }
            BattleModeCue.teamLeader(text.value).takeIf { hasVersusCrop }
        }
    }.distinct()
    return BattleRecordContext(mode, leaders.singleOrNull())
}
