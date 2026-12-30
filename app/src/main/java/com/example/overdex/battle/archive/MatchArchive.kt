package com.example.overdex.battle.archive

import com.example.overdex.model.GameMasterIdentity

import kotlinx.serialization.Serializable

/**
 * An export representation of one Match's canonical Timeline slice.
 */
@Serializable
data class MatchArchive(
    val schemaVersion: Int = 1,
    val matchId: String,
    val articles: List<ArchivedRealityArticle>,
    /** Capture references remain testimony even when their image/audio bytes are omitted. */
    val mediaIncluded: Boolean = true,
    /** Superseded interpretations retained for audit, never counted as additional events. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val supersededDecisions: List<ArchivedRealityArticle> = emptyList(),
    /** Source at capture, independent of any catalogue used to review the recording. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val recordedGameMaster: GameMasterIdentity? = null,
)
