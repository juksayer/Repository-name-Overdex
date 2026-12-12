package com.example.overdex.battle.replay

/** Visual timing for a reviewed handoff on the recorded player's side. */
data class ReplaySendInVisualInterval(
    val previousSpeciesId: Int,
    val species: String,
    val speciesId: Int,
    val departureAtNanos: Long,
    val clearAtNanos: Long,
    val ballAtNanos: Long,
    val ballClearAtNanos: Long,
    val spriteAtNanos: Long,
    val settledAtNanos: Long,
    val recordingSha256: String,
    val evidenceArticleIds: List<String>,
    val materialization: ReplaySendInMaterializationInterval? = null,
)

data class ReplaySendInPose(
    val departureProgress: Float? = null,
    val ballProgress: Float? = null,
    val spriteOpacity: Float = 0f,
    val spriteScale: Float = 0f,
) {
    companion object {
        fun at(interval: ReplaySendInVisualInterval, cursor: Long): ReplaySendInPose? {
            if (cursor !in interval.departureAtNanos until interval.settledAtNanos) return null

            fun progress(start: Long, end: Long) = (cursor - start).toDouble().div(end - start).toFloat()

            return when {
                cursor < interval.clearAtNanos -> ReplaySendInPose(
                    departureProgress = progress(interval.departureAtNanos, interval.clearAtNanos),
                )
                cursor in interval.ballAtNanos until interval.ballClearAtNanos -> ReplaySendInPose(
                    ballProgress = progress(interval.ballAtNanos, interval.ballClearAtNanos),
                )
                cursor >= interval.spriteAtNanos -> {
                    val p = progress(interval.spriteAtNanos, interval.settledAtNanos)
                    val eased = p * p * (3f - 2f * p)
                    ReplaySendInPose(spriteOpacity = .35f + .65f * eased, spriteScale = .12f + .88f * eased)
                }
                else -> ReplaySendInPose()
            }
        }
    }
}
