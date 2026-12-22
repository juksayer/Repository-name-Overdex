package com.example.overdex.battle.observation

internal fun BattleCropBounds.encloses(b: BattleCropBounds): Boolean =
    b.left >= left && b.top >= top && b.right <= right && b.bottom <= bottom

/** The only join between independent pixel measurements and the assignment on that image.
 * No reader recovery is invoked here. In particular this cannot prime a frame's badge cache.
 */
internal data class BattleLandmarkComparison(
    val landmark: BattleLandmark,
    val assigned: BattleCropBounds?,
    val trial: LandmarkTrial? = null,
) {
    val dx = landmark.bounds?.let { b -> assigned?.let { (b.left + b.right - it.left - it.right) / 2.0 } }
    val dy = landmark.bounds?.let { b -> assigned?.let { (b.top + b.bottom - it.top - it.bottom) / 2.0 } }
    val contained = landmark.bounds?.let { assigned?.encloses(it) }
}

internal class BattleLandmarkReport private constructor(
    private val geometry: BattleFrameGeometry,
    private val publication: Long?,
    val comparisons: List<BattleLandmarkComparison>,
) {
    fun toTsv(): String = buildString {
        val source = geometry.source
        val prefix = listOf(source.matchId, source.attempt, source.stream, geometry.acquiredSequence,
            geometry.capturedAtNanos, publication, source.width, source.height, source.displayWidth,
            source.displayHeight, geometry.layout.profileId).joinToString("\t") { it?.toString().orEmpty() }
        fun rect(box: BattleCropBounds?) {
            if (box == null) append("\t\t\t\t")
            else append("\t${box.left}\t${box.top}\t${box.right}\t${box.bottom}")
        }
        for (comparison in comparisons) with(comparison) {
            append(prefix).append('\t').append(landmark.region).append('\t').append(landmark.status)
            rect(assigned)
            rect(landmark.bounds)
            append('\t').append(dx ?: "").append('\t').append(dy ?: "").append('\t').append(contained ?: "")
            append('\t').append(trial?.phase ?: "").append('\t').append(trial?.support?.joinToString(",").orEmpty())
            rect(trial?.box)
            append('\t').append(trial?.contained ?: "")
            append('\n')
        }
    }

    companion object {
        const val HEADER = "match\tattempt\tstream\tacquired\tcapturedNs\tpublished\twidth\theight\t" +
            "displayWidth\tdisplayHeight\tprofile\tregion\tstatus\tleft\ttop\tright\tbottom\t" +
            "seenLeft\tseenTop\tseenRight\tseenBottom\tdx\tdy\tcontained\ttrial\tsupport\t" +
            "proposedLeft\tproposedTop\tproposedRight\tproposedBottom\tproposedContained\n"

        fun measure(
            detector: BattleLandmarkDetector,
            geometry: BattleFrameGeometry,
            publication: Long? = null,
            excluded: List<BattleCropBounds> = emptyList(),
            proposals: BattleLandmarkProposals? = null,
            readRows: (firstRow: Int, rowCount: Int, target: IntArray) -> Unit,
        ): BattleLandmarkReport {
            val source = geometry.source
            val landmarks = detector.detect(source.width, source.height, excluded, readRows)
            val rows = landmarks.map {
                BattleLandmarkComparison(it, BattleCropResolver.resolveBounds(
                    geometry.assigned(it.region), source.width, source.height))
            }
            return BattleLandmarkReport(geometry, publication, proposals?.evaluate(geometry, rows) ?: rows)
        }
    }
}
