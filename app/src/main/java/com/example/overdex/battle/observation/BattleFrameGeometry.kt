package com.example.overdex.battle.observation

import android.content.Context
import com.example.overdex.CalibrationManager
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.CustomBattleCrop
import com.example.overdex.data.CustomBattleCropManager
import com.example.overdex.data.MatchCalibrationProfileStore
import com.example.overdex.data.QteGlyphCrop
import com.example.overdex.data.qteGlyphRegion
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.CapturedVisualFrame
import java.util.Collections
import java.util.EnumMap

/** One read of the match's selected profile. No bitmap, editor state or write-back. */
internal class BattleCalibrationSnapshot(
    battle: BattleCalibration,
    val teamSelect: TeamSelectCalibration,
    custom: List<CustomBattleCrop>,
    val profileId: String? = null,
) {
    val battle = battle.copy(qteGlyphRegions = Collections.unmodifiableMap(battle.qteGlyphRegions.toMap()))
    val glyphs = Collections.unmodifiableMap(QteGlyphCrop.entries.associateWith(this.battle::qteGlyphRegion))
    val custom = Collections.unmodifiableList(custom.toList())
    private val customById = this.custom.groupBy { it.id }.mapValues { it.value.singleOrNull() }

    fun customCrop(id: String): CustomBattleCrop? = customById[id]

    /** Only the two live editors can change the assignment for subsequent frames. */
    fun withLiveEdits(
        glyphRegions: Map<QteGlyphCrop, AnchorRegion> = battle.qteGlyphRegions,
        handRegion: AnchorRegion = battle.opponentTrainerHandRegion,
    ) = BattleCalibrationSnapshot(
        battle.copy(qteGlyphRegions = glyphRegions, opponentTrainerHandRegion = handRegion),
        teamSelect, custom, profileId,
    )

    companion object {
        fun load(context: Context): BattleCalibrationSnapshot {
            val profile = MatchCalibrationProfileStore(context).activeProfile()
            return BattleCalibrationSnapshot(
                profile?.battleCalibration ?: CalibrationManager(context).loadPreferences(),
                profile?.teamSelectCalibration ?: TeamSelectCalibrationStore(context).loadPreferences(),
                CustomBattleCropManager.from(context).load(), profile?.id,
            )
        }
    }
}

/**
 * Bound once at image receipt, even for an image used only by lookbacks. The
 * acquisition number is independent of the (optional, later) feed publication.
 * Keep this small. Only normalized coordinates are shared across frames.
 */
class BattleFrameGeometry internal constructor(
    internal val layout: BattleCalibrationSnapshot,
    internal val source: HpCropLookback.Source,
    val acquiredSequence: Long,
    val capturedAtNanos: Long,
    private val qteSample: AnchorRegion? = null,
    private val handSample: AnchorRegion? = null,
    private val previousNativeBallRow: BattleCropBounds? = null,
) {
    internal fun belongsTo(matchId: String, attempt: Long): Boolean =
        source.matchId == matchId && source.attempt == attempt && capturedAtNanos >= attempt

    /** An explicitly requested draft only applies to its own raw sample. */
    internal fun assigned(region: BattleRegionId): AnchorRegion = when (region) {
        BattleRegionId.QTE_TYPE_ICONS -> qteSample
        BattleRegionId.OPPONENT_TRAINER_HAND -> handSample
        else -> null
    } ?: region.regionIn(layout.battle)

    /** Native-only rows have no published bitmap on which to run existing badge recovery. */
    internal fun bounds(crop: BattleCropContract, frame: CapturedVisualFrame? = null): BattleCropBounds? {
        if (frame != null) {
            require(frame.geometry === this)
            return crop.bounds(layout.battle, frame)
        }
        if (previousNativeBallRow != null && crop == BattleCropContracts.opponentPokeBalls) {
            return previousNativeBallRow
        }
        return BattleCropResolver.resolveBounds(crop.measurementArea(assigned(crop.region)), source.width, source.height,
            crop.minimumSize, crop.areaInRegion)
    }

    // Existing native badge recovery is demand-driven. Cache even an unsuccessful
    // probe so capture, a later reader and a companion crop see one decision.
    // Never cache pixel readers, bitmaps, or references back to the session.
    private var located: EnumMap<BattleRegionId, AnchorRegion?>? = null
    private var measuredBadges: EnumMap<ActivePokemonSide, NativeTeamBadgeGeometry?>? = null

    /** A measured panel and all of its child crops share this frame's pixel evidence. */
    @Synchronized internal fun measuredBadge(side: ActivePokemonSide, probe: () -> NativeTeamBadgeGeometry?): NativeTeamBadgeGeometry? {
        val cache = measuredBadges ?: EnumMap<ActivePokemonSide, NativeTeamBadgeGeometry?>(ActivePokemonSide::class.java)
            .also { measuredBadges = it }
        if (!cache.containsKey(side)) cache[side] = probe()
        return cache[side]
    }

    @Synchronized internal fun badgeRegion(id: BattleRegionId, probe: () -> AnchorRegion?): AnchorRegion? {
        val cache = located ?: EnumMap<BattleRegionId, AnchorRegion?>(BattleRegionId::class.java)
            .also { located = it }
        if (!cache.containsKey(id)) cache[id] = probe()
        return cache[id]
    }
}

/** Unstamped screenshot/fixture inputs still use their explicitly supplied calibration. */
internal fun CapturedVisualFrame.calibrationOr(fallback: BattleCalibration): BattleCalibration =
    geometry?.layout?.battle ?: fallback

internal fun CapturedVisualFrame.belongsTo(match: Match): Boolean =
    geometry?.belongsTo(match.matchId, match.observationAttemptStartedAtNanos) == true
