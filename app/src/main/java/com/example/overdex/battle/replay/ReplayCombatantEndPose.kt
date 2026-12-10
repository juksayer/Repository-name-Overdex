package com.example.overdex.battle.replay

/** Cursor-based ending presentation keeps a result-only defeat distinct from a witnessed faint. */
data class ReplayCombatantEndPose(
    val opacity: Float,
    val shakePixels: Float = 0f,
    val rotationDegrees: Float = 0f,
    val dropPixels: Float = 0f,
    val saturation: Float = 1f,
    val withdrawalPixels: Float = 0f,
    val scale: Float = 1f,
) {
    companion object {
        const val DEFEAT_DURATION_NANOS = 900_000_000L

        fun at(combatant: ReplayCombatant?, cursorNanos: Long, player: Boolean,
            faintVisualInterval: ReplayFaintVisualInterval? = null): ReplayCombatantEndPose? {
            combatant ?: return null
            if (faintVisualInterval?.contraction == true) {
                val elapsed = cursorNanos - faintVisualInterval.startedAtNanos
                if (elapsed < 0L) return null
                val duration = faintVisualInterval.clearedAtNanos - faintVisualInterval.startedAtNanos
                val progress = (elapsed.toFloat() / duration.coerceAtLeast(1L)).coerceIn(0f, 1f)
                return ReplayCombatantEndPose(opacity = if (progress < 1f) 1f else 0f,
                    dropPixels = 12f * progress, scale = 1f - progress)
            }
            if (combatant.isFainted || faintVisualInterval != null) {
                val faint = ReplayFaintPose.at(
                    faintVisualInterval?.startedAtNanos ?: combatant.knockoutPresentationAtNanos ?: combatant.faintedAtNanos,
                    cursorNanos, player, faintVisualInterval?.clearedAtNanos ?: combatant.knockoutFinishByNanos,
                ) ?: return null
                val opacity = if (faintVisualInterval != null && cursorNanos >= faintVisualInterval.clearedAtNanos) 0f
                    else faint.opacity
                return ReplayCombatantEndPose(opacity, faint.shakePixels,
                    faint.rotationDegrees, faint.dropPixels, faint.saturation)
            }
            val defeatedAt = combatant.defeatedAtNanos ?: return null
            // An already witnessed finishing projectile may still need to land.
            // Alignment changes the departure's presentation, never its cause.
            val elapsed = cursorNanos - (combatant.knockoutPresentationAtNanos ?: defeatedAt)
            if (elapsed < 0) return null
            val progress = (elapsed.toFloat() / DEFEAT_DURATION_NANOS).coerceIn(0f, 1f)
            val smooth = progress * progress * (3f - 2f * progress)
            return ReplayCombatantEndPose(opacity = 1f - smooth,
                withdrawalPixels = (if (player) -24f else 24f) * smooth)
        }
    }
}
