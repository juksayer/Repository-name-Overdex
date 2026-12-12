package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedRealityArticle

internal enum class ReplayEventSourceKind(val label: String) {
    TIMELINE("Timeline entry"),
    TIMELINE_SUPPORT("Supporting timeline entry"),
    PAIRED_TIMELINE("Paired timeline entry"),
    DERIVED("Replay reconstruction"),
    TRAINER("Trainer report"),
    NOT_RETAINED("Referenced entry not retained"),
}

internal data class ReplayEventSource(
    val id: String,
    val atNanos: Long?,
    val kind: ReplayEventSourceKind,
    val description: String? = null,
) {
    /** A paired row's timestamp uses the other device's monotonic clock. */
    val localDisplayTimeNanos get() = atNanos.takeUnless { kind == ReplayEventSourceKind.PAIRED_TIMELINE }

    /** Never round, clamp to a clip edge, or substitute a reconstructed event time. */
    fun witnessTimeIn(playback: LongRange): Long? = localDisplayTimeNanos?.takeIf {
        (kind == ReplayEventSourceKind.TIMELINE || kind == ReplayEventSourceKind.TIMELINE_SUPPORT) &&
            it in playback
    }
}

/** Resolve the actual cited rows; a Replay-only ID must never masquerade as recorded testimony. */
internal class ReplayEventSourceIndex(
    archive: List<ArchivedRealityArticle>,
    projected: List<ArchivedRealityArticle>,
    paired: List<ArchivedRealityArticle> = emptyList(),
    private val describe: (ArchivedRealityArticle) -> String,
) {
    private val archiveById = archive.uniqueRows()
    private val archiveIds = archive.mapTo(hashSetOf()) { it.articleId }
    private val replayById = projected.uniqueRows()
    private val pairedById = paired.uniqueRows()

    fun recorded(id: String): ReplayEventSource? = archiveById[id]?.let {
        ReplayEventSource(id, it.monotonicTimeNanos, ReplayEventSourceKind.TIMELINE_SUPPORT, describe(it))
    }

    fun read(marker: ReplayEventMarker, decisions: List<ReplayDecisionEntry> = emptyList()): List<ReplayEventSource> {
        val directIds = marker.sourceArticleIds.toHashSet()
        val pending = ArrayDeque((marker.sourceArticleIds + marker.supportingArticleIds +
            decisions.flatMap { it.sourceArticleIds }).filter(String::isNotBlank))
        val visited = hashSetOf<String>()
        return buildList {
            marker.id.takeIf { it.startsWith("trainer:") }?.let {
                add(ReplayEventSource(it, marker.atNanos, ReplayEventSourceKind.TRAINER, marker.label))
            }
            marker.trainerCause?.let { correction ->
                add(ReplayEventSource("trainer:${correction.id}", marker.atNanos, ReplayEventSourceKind.TRAINER,
                    listOfNotNull(correction.authorName, correction.moveName).joinToString(" · ")))
            }
            while (pending.isNotEmpty() && visited.size < 256) {
                val id = pending.removeFirst()
                if (!visited.add(id)) continue
                val original = archiveById[id]
                val peer = pairedById[id]
                val derived = if (id !in archiveIds) replayById[id] else null
                val row = original ?: peer ?: derived
                val kind = when {
                    original != null && id in directIds -> ReplayEventSourceKind.TIMELINE
                    original != null -> ReplayEventSourceKind.TIMELINE_SUPPORT
                    peer != null -> ReplayEventSourceKind.PAIRED_TIMELINE
                    derived != null -> ReplayEventSourceKind.DERIVED
                    else -> ReplayEventSourceKind.NOT_RETAINED
                }
                add(ReplayEventSource(id, row?.monotonicTimeNanos, kind, row?.let(describe)))
                if (derived != null) pending.addAll(derived.predecessorIds + derived.evidenceReferences.orEmpty())
            }
        }
    }

    private fun List<ArchivedRealityArticle>.uniqueRows() =
        groupBy { it.articleId }.mapNotNull { (id, rows) -> rows.distinct().singleOrNull()?.let { id to it } }.toMap()
}
