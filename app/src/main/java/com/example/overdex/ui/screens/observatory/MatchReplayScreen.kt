package com.example.overdex.ui.screens.observatory

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.example.overdex.ui.ODXFi.PublishReplayInstrumentStatus
import com.example.overdex.ui.ODXFi.ReplayInstrumentStatus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.replay.ReplayEventSource
import com.example.overdex.battle.replay.ReplayEvidenceRecheck
import com.example.overdex.battle.replay.ReplayRecheckReport
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayFastMoveAction
import com.example.overdex.battle.replay.ReplayChargedMoveAction
import com.example.overdex.battle.replay.ReplayChargeCameraPose
import com.example.overdex.battle.replay.ReplayShoulderStaging
import com.example.overdex.battle.replay.ReplayChargePose
import com.example.overdex.battle.replay.ReplayStalledPlayerBodyFrame
import com.example.overdex.battle.replay.ReplayChargePhase
import com.example.overdex.battle.replay.ReplayScene
import com.example.overdex.battle.replay.ReplayResultVisualFrame
import com.example.overdex.battle.replay.ReplayResultVisualPhase
import com.example.overdex.battle.replay.ReplayResultRewardFrame
import com.example.overdex.battle.replay.ReplayResultRewardKind
import com.example.overdex.battle.replay.ReplayCropProgress
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayCombatant
import com.example.overdex.battle.replay.ReplayIdentityObservation
import com.example.overdex.battle.replay.ReplayHpState
import com.example.overdex.battle.replay.ReplayPlayerChargeEffect
import com.example.overdex.battle.replay.ReplayProtectShield
import com.example.overdex.battle.replay.ReplayReviewedChargeOrb
import com.example.overdex.battle.replay.ReplayReviewedShieldBounds
import com.example.overdex.battle.replay.ReplayReviewedShieldPlane
import com.example.overdex.battle.replay.ReplayReplacementCircle
import com.example.overdex.battle.replay.ReplayReviewedHpPlacement
import com.example.overdex.battle.replay.ReplayReplacementScreenPoint
import com.example.overdex.battle.replay.ReplayCombatantEndPose
import com.example.overdex.battle.replay.ReplayFaintVisualInterval
import com.example.overdex.battle.replay.ReplaySendInMaterializationFrame
import com.example.overdex.battle.replay.ReplaySendInMaterializationPhase
import com.example.overdex.battle.replay.ReplaySendInPose
import com.example.overdex.battle.replay.ReplayAttackSounds
import com.example.overdex.battle.replay.replayAttackSoundsBetween
import com.example.overdex.battle.replay.ReplayTransportSounds
import com.example.overdex.battle.replay.ReplayPlaybackClock
import com.example.overdex.battle.replay.ReplayEventMarker
import com.example.overdex.battle.replay.ReplayEventMarkers
import com.example.overdex.battle.replay.ReplayAudioRecovery
import com.example.overdex.battle.replay.ReplayPreparationCoordinator
import com.example.overdex.battle.replay.ReplayPreparationState
import com.example.overdex.battle.replay.ReplayReferenceLookup
import com.example.overdex.battle.replay.ReplayCorrectionSide
import com.example.overdex.battle.replay.ReplayTrainerCorrection
import com.example.overdex.battle.replay.ReplayCorrectionKind
import com.example.overdex.battle.replay.ReplayTrainerProjection
import com.example.overdex.battle.replay.prepareReplay
import com.example.overdex.battle.replay.ReplayEventMarkerNavigation
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.components.PokemonTypeIcon
import com.example.overdex.ui.components.TypeIconStyle
import com.example.overdex.ui.theme.TerminalGreen
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.example.overdex.battle.replay.ReplayExcerptStore
import com.example.overdex.battle.replay.ReplayWindow

// Hold the fixed pre-pan viewpoint while validating event and damage parity.
// Keep reviewed camera evidence in the model without using it to move the stage.
private const val REPLAY_CHARGE_CAMERA_MOTION = false

enum class ReplayEntryPoint { Playback, Events, Legend }

/** A clean CRT battle stage. Replay transport and diagnostics live in the ODX-Fi LCD. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MatchReplayScreen(
    archive: MatchArchive,
    onBack: () -> Unit,
    onUp: (() -> Unit) -> Unit = {},
    onDown: (() -> Unit) -> Unit = {},
    onA: (() -> Unit) -> Unit = {},
    onB: (() -> Unit) -> Unit = {},
    onLcdDrag: ((Offset) -> Unit) -> Unit = {},
    onLcdTap: (() -> Unit) -> Unit = {},
    onLcdUpdate: (String, String) -> Unit = { _, _ -> },
    onLcdContentUpdate: ((@Composable () -> Unit)?) -> Unit = {},
    resolveSpeciesId: suspend (String) -> Int? = { null },
    resolveSpeciesTypes: suspend (String) -> List<PokemonType> = { emptyList() },
    resolveFastMoveType: suspend (speciesName: String, moveName: String) -> PokemonType? = { _, _ -> null },
    resolveChargedMoveType: suspend (speciesName: String, moveName: String) -> PokemonType? = { _, _ -> null },
    resolveFastMoves: suspend (speciesName: String) -> List<Move> = { emptyList() },
    resolveChargedMoves: suspend (speciesName: String) -> List<Move> = { emptyList() },
    impactArchiveUri: android.net.Uri? = null,
    replayPreparation: ReplayPreparationCoordinator? = null,
    resolveSpeciesNames: suspend () -> Set<String> = { emptySet() },
    resolveArchivedAudio: (suspend (MatchArchive, List<Move>, Set<Int>) -> ReplayAudioRecovery)? = null,
    resolveArchivedSpeciesCrops: (suspend (MatchArchive, (ReplayCropProgress) -> Unit) -> List<ReplayIdentityObservation>)? = null,
    initialCursorNanos: Long? = null,
    playbackWindow: ReplayWindow? = null,
    autoplay: Boolean = false,
    playbackLabel: String? = null,
    sharedReplay: com.example.overdex.battle.replay.SharedReplay? = null,
    onPlaybackComplete: () -> Unit = {},
    onOpenEditor: (() -> Unit)? = null,
    allowClipSave: Boolean = true,
    onLeft: (() -> Unit) -> Unit = {},
    onRight: (() -> Unit) -> Unit = {},
    initialPlaybackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    pairedReplayScene: ((com.example.overdex.battle.replay.ReplayScene, Long) -> com.example.overdex.battle.replay.ReplayScene)? = null,
    entryPoint: ReplayEntryPoint = ReplayEntryPoint.Playback,
    findSavedReplayUri: (suspend (String) -> android.net.Uri?)? = null,
) {
    val replayContext = LocalContext.current
    var preparation by remember(archive, impactArchiveUri, replayPreparation, sharedReplay) {
        mutableStateOf(ReplayPreparationState())
    }
    var preparedArchiveUri by remember(archive, impactArchiveUri) { mutableStateOf(impactArchiveUri) }
    var retryReview by remember(archive, impactArchiveUri, sharedReplay) { mutableIntStateOf(0) }
    fun retry() {
        preparation = ReplayPreparationState()
        retryReview++
    }
    LaunchedEffect(archive, impactArchiveUri, replayPreparation, sharedReplay, retryReview) {
        try {
            val sourceUri = impactArchiveUri ?: findSavedReplayUri?.let { find ->
                suspend fun findPublishedArchive() = withContext(Dispatchers.IO) { find(archive.matchId) }
                findPublishedArchive() ?: if (archive.mediaIncluded) {
                    preparation = ReplayPreparationState(progress = ReplayCropProgress("WAITING FOR MATCH TO SAVE"))
                    withTimeoutOrNull(30_000L) {
                        var saved: android.net.Uri? = null
                        while (saved == null) {
                            delay(500)
                            saved = findPublishedArchive()
                        }
                        saved
                    }
                } else null
            }
            preparedArchiveUri = sourceUri
            if (replayPreparation != null && sourceUri != null && replayPreparation.owns(sourceUri) &&
                resolveArchivedAudio == null && resolveArchivedSpeciesCrops == null) {
                replayPreparation.observe(sourceUri).collect { state ->
                    require(state.replay?.archive?.matchId?.let { it == archive.matchId } != false) {
                        "Recording belongs to a different match."
                    }
                    preparation = state
                }
            } else {
                preparation = prepareReplay(
                    replayContext, archive, sourceUri,
                    ReplayReferenceLookup(resolveSpeciesId, resolveSpeciesNames, resolveFastMoves,
                        resolveChargedMoves, resolveFastMoveType, resolveChargedMoveType),
                    { preparation = it }, resolveArchivedAudio, resolveArchivedSpeciesCrops,
                    sharedReadings = sharedReplay?.readings,
                )
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            preparation = ReplayPreparationState(complete = true, error = error.message ?: "Replay preparation failed.")
        }
    }
    val reviewed = preparation.playableReplay
    val preparedArt by androidx.compose.runtime.key(reviewed) {
        produceState<Map<ReplaySpriteArtKey, ReplaySpriteArt>?>(null) {
            if (reviewed != null) value = prepareReplaySpriteArt(replayContext, reviewed.model.combatantAppearancesForSprites(),
                reviewed.model.combatantAlternateFacingsForSprites())
        }
    }
    val art = preparedArt
    if (reviewed == null || art == null) {
        val status = if (reviewed == null) preparation else ReplayPreparationState(progress = ReplayCropProgress("LOADING BATTLE SPRITES"))
        LockedReplayContent(status, ::retry, onBack, onUp, onDown, onLeft, onRight, onA, onB,
            onLcdTap, onLcdDrag, onLcdContentUpdate)
    } else {
        androidx.compose.runtime.key(reviewed) {
            ReadyReplayContent(archive, reviewed, art, onBack, onUp, onDown, onA, onB, onLcdTap, onLcdDrag,
                onLcdUpdate, onLcdContentUpdate,
                { name -> reviewed.catalogue?.pokemon(name)?.id },
                { name -> reviewed.catalogue?.pokemon(name)?.types.orEmpty() },
                { name, move -> reviewed.catalogue?.pokemon(name)?.chargedMoves
                    ?.filter { it.name.equals(move, ignoreCase = true) }?.map { it.type }?.distinct()?.singleOrNull() },
                preparedArchiveUri,
                initialCursorNanos, playbackWindow, autoplay, playbackLabel, sharedReplay, onPlaybackComplete,
                onOpenEditor, allowClipSave, initialPlaybackSpeed, onPlaybackSpeedChange, onLeft, onRight,
                pairedReplayScene, entryPoint)
        }
    }
}

@Composable
private fun LockedReplayContent(
    preparation: ReplayPreparationState,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onUp: (() -> Unit) -> Unit,
    onDown: (() -> Unit) -> Unit,
    onLeft: (() -> Unit) -> Unit,
    onRight: (() -> Unit) -> Unit,
    onA: (() -> Unit) -> Unit,
    onB: (() -> Unit) -> Unit,
    onLcdTap: (() -> Unit) -> Unit,
    onLcdDrag: ((Offset) -> Unit) -> Unit,
    onLcdContentUpdate: ((@Composable () -> Unit)?) -> Unit,
) {
    val cropProgress = preparation.progress
    val cropError = preparation.error
    PublishReplayInstrumentStatus(ReplayInstrumentStatus.forPlayback(preparation.complete, hasScene = false))
    val unavailable = preparation.complete
    BackHandler(onBack = onBack)
    SideEffect {
        onUp { }
        onDown { }
        onLeft { }
        onRight { }
        onA { if (unavailable) onRetry() else onBack() }
        onB { onBack() }
        onLcdTap { }
        onLcdDrag { }
    }
    PublishMatchLcd(onLcdContentUpdate) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ReplayLcdText(if (unavailable) "Replay unavailable" else "Preparing Replay…", heading = true)
            if (!unavailable) ReplayLcdText(
                cropProgress.stage +
                    if (cropProgress.total > 0) " ${cropProgress.completed}/${cropProgress.total}" else ""
            )
            if (!unavailable && cropProgress.total > 0) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { cropProgress.completed.toFloat() / cropProgress.total },
                    modifier = Modifier.fillMaxWidth(),
                    color = TerminalGreen,
                )
            } else if (!unavailable) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = TerminalGreen,
                )
            }
            cropError?.let { ReplayLcdText(it) }
            if (unavailable) {
                ReplayLcdButton("Retry review", onRetry, focused = true, revealFocus = false, compact = true)
            }
            ReplayLcdButton("Exit Replay", onBack, focused = !unavailable, revealFocus = false, compact = true)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF163721))
            .border(1.dp, TerminalGreen),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (unavailable) "REPLAY UNAVAILABLE" else "PREPARING REPLAY…", color = TerminalGreen, fontSize = 24.sp)
            Text(if (unavailable) cropError ?: "Could not prepare the saved match." else cropProgress.stage,
                color = TerminalGreen.copy(alpha = 0.7f), fontSize = 12.sp)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ReadyReplayContent(
    archive: MatchArchive,
    reviewed: com.example.overdex.battle.replay.PreparedReplay,
    baseArt: Map<ReplaySpriteArtKey, ReplaySpriteArt>,
    onBack: () -> Unit,
    onUp: (() -> Unit) -> Unit,
    onDown: (() -> Unit) -> Unit,
    onA: (() -> Unit) -> Unit,
    onB: (() -> Unit) -> Unit,
    onLcdTap: (() -> Unit) -> Unit,
    onLcdDrag: ((Offset) -> Unit) -> Unit,
    onLcdUpdate: (String, String) -> Unit,
    onLcdContentUpdate: ((@Composable () -> Unit)?) -> Unit,
    resolveSpeciesId: suspend (String) -> Int?,
    resolveSpeciesTypes: suspend (String) -> List<PokemonType>,
    resolveChargedMoveType: suspend (String, String) -> PokemonType?,
    impactArchiveUri: android.net.Uri?,
    initialCursorNanos: Long?,
    playbackWindow: ReplayWindow?,
    autoplay: Boolean,
    playbackLabel: String?,
    sharedReplay: com.example.overdex.battle.replay.SharedReplay?,
    onPlaybackComplete: () -> Unit,
    onOpenEditor: (() -> Unit)?,
    allowClipSave: Boolean,
    initialPlaybackSpeed: Float,
    onPlaybackSpeedChange: (Float) -> Unit,
    onLeft: (() -> Unit) -> Unit,
    onRight: (() -> Unit) -> Unit,
    pairedReplayScene: ((ReplayScene, Long) -> ReplayScene)?,
    entryPoint: ReplayEntryPoint,
) {
    val replayContext = LocalContext.current
    var pairedEvidence by remember(archive) { mutableStateOf<com.example.overdex.battle.replay.PairedReplayEvidence?>(null) }
    val baseModel = reviewed.model
    val (model, preparedArt) = androidx.compose.runtime.key(baseModel, pairedEvidence) {
        val projection by produceState(baseModel to baseArt) {
            val evidence = pairedEvidence
            if (evidence != null) {
                val paired = withContext(Dispatchers.Default) { baseModel.pairedWith(evidence) }
                val art = prepareReplaySpriteArt(replayContext, paired.combatantAppearancesForSprites(),
                    paired.combatantAlternateFacingsForSprites())
                value = paired to art
            }
        }
        projection
    }
    val archivedCropIdentities = reviewed.identities
    val fastMovesBySpecies = reviewed.fastMoves
    val chargedMovesBySpecies = reviewed.chargedMoves
    val replayArchive = reviewed.archive
    val typeSpeciesNames = remember(replayArchive, archivedCropIdentities) {
        (MatchReplayModel.referencedSpeciesNames(replayArchive) + archivedCropIdentities.map { it.speciesName }).distinct()
    }
    val speciesTypes by produceState<Map<String, List<PokemonType>>>(emptyMap(), replayArchive, typeSpeciesNames) {
        value = typeSpeciesNames.associate { name ->
            name.uppercase().filter(Char::isLetterOrDigit) to resolveSpeciesTypes(name).distinct()
        }
    }
    val context = LocalContext.current
    val correctionStore = remember(context) { com.example.overdex.battle.replay.ReplayTrainerCorrectionStore(context.filesDir) }
    var corrections by remember(replayArchive) { mutableStateOf(if (sharedReplay == null) correctionStore.list(replayArchive.matchId) else emptyList()) }
    val trainerEnd = model.matchStartNanos?.let { start -> corrections.mapNotNull { entry ->
        runCatching { Math.addExact(Math.addExact(start, entry.matchOffsetNanos), 1_000_000_000L) }.getOrNull()
    }.maxOrNull() }
    val playbackEnd = playbackWindow?.endNanos ?: maxOf(model.endNanos, trainerEnd ?: model.endNanos)
    val reviewedOpening = model.reviewedCountdownStartNanos?.takeIf { playbackWindow == null }
    val defaultCursor = com.example.overdex.battle.replay.replayDefaultPosition(
        playbackWindow?.startNanos ?: model.startNanos, playbackEnd,
        if (reviewedOpening == null) model.matchStartNanos else model.reviewedGoAtNanos, playbackWindow != null)
    val playbackStart = reviewedOpening ?: defaultCursor

    val trainerProjection = remember(replayArchive, corrections, model.matchStartNanos, fastMovesBySpecies, chargedMovesBySpecies) {
        model.matchStartNanos?.let { ReplayTrainerProjection(replayArchive.matchId, it, corrections,
            (fastMovesBySpecies.keys + chargedMovesBySpecies.keys).associateWith { name ->
                fastMovesBySpecies[name].orEmpty() + chargedMovesBySpecies[name].orEmpty()
            }) }
    }
    val eventMarkers = remember(model, playbackStart, playbackEnd, trainerProjection) {
        ReplayEventMarkers.lcdMarkers((model.eventMarkers.map { trainerProjection?.applyFaintCause(it) ?: it } + trainerProjection?.markers(model::combatantFor).orEmpty())
            .filter { it.atNanos in playbackStart..playbackEnd }.sortedBy { it.atNanos })
    }
    var selectedMarkerId by remember(replayArchive.matchId, playbackWindow) { mutableStateOf<String?>(null) }
    var cursor by remember(replayArchive.matchId, initialCursorNanos, playbackWindow) {
        mutableLongStateOf((initialCursorNanos ?: defaultCursor).coerceIn(playbackStart, playbackEnd))
    }
    var playing by remember(replayArchive.matchId, playbackWindow) { mutableStateOf(false) }
    var autoStarted by remember(replayArchive.matchId, playbackWindow) { mutableStateOf(false) }
    var playbackSpeed by remember(replayArchive.matchId, playbackWindow) { mutableFloatStateOf(initialPlaybackSpeed) }
    LaunchedEffect(autoplay, replayArchive.matchId, playbackWindow) {
        if (autoplay && !autoStarted) {
            autoStarted = true
            playing = true
        }
    }
    fun setSpeed(speed: Float) {
        playbackSpeed = speed
        onPlaybackSpeedChange(speed)
    }
    val currentModel by rememberUpdatedState(model)
    val pairScope = rememberCoroutineScope()
    var pendingPair by remember(replayArchive) { mutableStateOf<com.example.overdex.battle.replay.PairedReplayEvidence?>(null) }
    var pairStatus by remember(replayArchive) { mutableStateOf<String?>(null) }
    val pairFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pairScope.launch {
            try {
                val evidence = withContext(Dispatchers.IO) {
                    val stream = requireNotNull(context.contentResolver.openInputStream(uri))
                    val other = com.example.overdex.battle.archive.MatchArchivePackageReader.read(stream)
                    val anchors = com.example.overdex.battle.replay.PairedReplayEvidenceBuilder.proposedAnchors(replayArchive, other)
                    com.example.overdex.battle.replay.PairedReplayEvidenceBuilder.build(replayArchive, other, anchors)
                }
                pendingPair = evidence
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                pairStatus = "PAIR FAILED: ${error.message}"
            }
        }
    }
    pendingPair?.let { candidate ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingPair = null },
            title = { Text("Pair this match?") },
            text = { Text("Confirm this is the other trainer's recording of the same battle. Sides will be reversed. Timing-only matches remain uncertain.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                pairedEvidence = candidate; pendingPair = null; pairStatus = "PAIRED RECORD · TIMING APPROXIMATE"
            }) { Text("Pair") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingPair = null }) { Text("Cancel") } },
        )
    }
    val pairedChargedTypes by produceState<Map<Pair<String, String>, PokemonType>>(emptyMap(), pairedEvidence) {
        value = pairedEvidence?.events.orEmpty().flatMap { it.observations }
            .filter { it.kind == com.example.overdex.battle.replay.PairedReplayObservation.Kind.CHARGED_MOVE }
            .mapNotNull { observation ->
                val species = observation.species ?: return@mapNotNull null
                val move = observation.moveName ?: return@mapNotNull null
                resolveChargedMoveType(species, move)?.let { (species.uppercase() to move.uppercase()) to it }
            }.toMap()
    }
    val pairedProjection = remember(pairedEvidence, model, pairedChargedTypes) {
        pairedEvidence?.takeIf { model !== baseModel }?.let { evidence -> model.matchStartNanos?.let {
            com.example.overdex.battle.replay.PairedReplayProjection(replayArchive.matchId, it, evidence, pairedChargedTypes, model)
        } }
    }
    // Keep the requested seek position while the ending is under review. Render
    // only the last preview frame rather than computing a provisional KO scene.
    val rawScene = remember(model, cursor) { model.sceneAt(cursor) }
    val primaryScene = trainerProjection?.apply(rawScene, cursor) ?: rawScene
    val pairedScene = pairedProjection?.apply(primaryScene, cursor) ?: primaryScene
    val scene = pairedReplayScene?.invoke(pairedScene, cursor) ?: pairedScene
    val attackSoundEvents = remember(model, trainerProjection) {
        trainerProjection?.soundEvents(model.attackSoundEvents, model::sceneAt) ?: model.attackSoundEvents
    }
    val currentAttackSoundEvents by rememberUpdatedState(attackSoundEvents)
    val duration = (playbackEnd - playbackStart).coerceAtLeast(1L)
    val reviewedGo = model.reviewedGoAtNanos?.takeIf { playbackWindow == null }
    val displayedMatchStart = reviewedGo ?: model.matchStartNanos ?: model.countdown?.goAtNanos
        ?.takeUnless { model.countdown?.timingBasis == com.example.overdex.battle.replay.ReplayCountdownTiming.PRESENTATION_ONLY }
    val matchStartFraction = displayedMatchStart?.takeIf { it in playbackStart..playbackEnd }?.let { matchStartNanos ->
        ((matchStartNanos - playbackStart).toFloat() / duration).coerceIn(0f, 1f)
    }
    val saveScope = rememberCoroutineScope()
    var addingCorrection by remember(replayArchive) { mutableStateOf(false) }
    var editingSpecies by remember(replayArchive) { mutableStateOf<ReplayTrainerCorrection?>(null) }
    var correctionStatus by remember(replayArchive) { mutableStateOf<String?>(null) }
    var correctionExport by remember { mutableStateOf<ByteArray?>(null) }
    var correctionImport by remember { mutableStateOf<ByteArray?>(null) }
    val exportCorrection = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val bytes = correctionExport
        correctionExport = null
        if (uri != null && bytes != null) runCatching {
            requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        }.onSuccess { correctionStatus = "CORRECTION FILE SAVED" }
            .onFailure { correctionStatus = "COULD NOT SAVE CORRECTION FILE" }
    }
    val importCorrection = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            requireNotNull(context.contentResolver.openInputStream(uri)).use {
                com.example.overdex.battle.replay.ReplayCorrectionTransfer.readBounded(it)
            }.also { com.example.overdex.battle.replay.ReplayCorrectionTransfer.decode(it) }
        }.onSuccess { correctionImport = it }
            .onFailure { correctionStatus = "INVALID CORRECTION FILE: ${it.message}" }
    }
    fun exportEntries() {
        playing = false
        val selected = selectedMarkerId?.takeIf { id -> id.startsWith("trainer:") && eventMarkers.any { it.id == id && it.atNanos == cursor } }?.removePrefix("trainer:")
            ?.let { id -> corrections.singleOrNull { it.id == id } }
        val toExport = if (selected == null) corrections else
            listOfNotNull(selected.finishingMoveId?.let { id -> corrections.singleOrNull { it.id == id } }, selected).distinctBy { it.id }
        runCatching { com.example.overdex.battle.replay.ReplayCorrectionTransfer.encode(
            com.example.overdex.battle.replay.ReplayCorrectionFile(sourceMatchId = replayArchive.matchId, entries = toExport))
        }.onSuccess { correctionExport = it; exportCorrection.launch("overdex-correction.json") }
            .onFailure { correctionStatus = it.message ?: "NO ENTRIES TO EXPORT" }
    }
    fun importEntries() { playing = false; importCorrection.launch(arrayOf("application/json", "application/octet-stream")) }
    correctionImport?.let { bytes ->
        val source = remember(bytes) { com.example.overdex.battle.replay.ReplayCorrectionTransfer.decode(bytes) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { correctionImport = null },
            title = { Text("Import trainer entries?") },
            text = { Text("Confirm this is the same battle. ${source.entries.size} entries from ${source.entries.map { it.authorName }.distinct().joinToString()} will use their match-relative times. Names in a file are self-reported. Choose whether the other recording uses the opposite perspective.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                correctionImport = null
                saveScope.launch {
                    try { val count = withContext(Dispatchers.IO) { correctionStore.importFile(bytes, replayArchive.matchId, true) }
                        corrections = withContext(Dispatchers.IO) { correctionStore.list(replayArchive.matchId) }; correctionStatus = "IMPORTED $count ENTRIES · SIDES REVERSED"
                    } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; correctionStatus = "IMPORT FAILED: ${e.message}" }
                }
            }) { Text("Opposite sides") } },
            dismissButton = { Row {
                androidx.compose.material3.TextButton(onClick = {
                    correctionImport = null
                    saveScope.launch {
                        try { val count = withContext(Dispatchers.IO) { correctionStore.importFile(bytes, replayArchive.matchId, false) }
                            corrections = withContext(Dispatchers.IO) { correctionStore.list(replayArchive.matchId) }; correctionStatus = "IMPORTED $count ENTRIES"
                        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; correctionStatus = "IMPORT FAILED: ${e.message}" }
                    }
                }) { Text("Same sides") }
                androidx.compose.material3.TextButton(onClick = { correctionImport = null }) { Text("Cancel") }
            } },
        )
    }
    var clipStart by remember(replayArchive) { mutableStateOf<Long?>(null) }
    var clipEnd by remember(replayArchive) { mutableStateOf<Long?>(null) }
    var savingClip by remember { mutableStateOf(false) }
    var clipStatus by remember { mutableStateOf<String?>(null) }
    var lcdView by remember(replayArchive.matchId, playbackWindow, entryPoint) {
        mutableStateOf(when (entryPoint) {
            ReplayEntryPoint.Playback -> ReplayLcdView.Playback
            ReplayEntryPoint.Events -> ReplayLcdView.Events
            ReplayEntryPoint.Legend -> ReplayLcdView.Menu
        })
    }
    var lcdSection by remember(replayArchive.matchId, playbackWindow, entryPoint) {
        mutableStateOf(ReplayLcdSection.Legend.takeIf { entryPoint == ReplayEntryPoint.Legend })
    }
    var compactTabs by remember { mutableStateOf(false) }
    var viewChooserOpen by remember(replayArchive.matchId, playbackWindow) { mutableStateOf(false) }
    var focusedAction by remember(replayArchive.matchId, playbackWindow, entryPoint) {
        mutableStateOf(when (entryPoint) {
            ReplayEntryPoint.Playback -> "play"
            ReplayEntryPoint.Events -> "next"
            ReplayEntryPoint.Legend -> "menu"
        })
    }
    var revealFocus by remember { mutableStateOf(false) }
    var eventScrollRevision by remember(replayArchive.matchId, playbackWindow) { mutableIntStateOf(0) }
    val completion by rememberUpdatedState(onPlaybackComplete)
    var reportMoveOnly by remember(replayArchive.matchId) { mutableStateOf(false) }
    var correctionFaint by remember(replayArchive.matchId) { mutableStateOf<ReplayEventMarker?>(null) }
    fun openCorrection(moveOnly: Boolean, faint: ReplayEventMarker? = null) {
        playing = false
        reportMoveOnly = moveOnly
        correctionFaint = faint
        val start = model.matchStartNanos
        if (start == null || (faint?.atNanos ?: cursor) < start) correctionStatus = "SEEK TO A RECORDED MATCH TIME FIRST"
        else addingCorrection = true
    }
    fun addEvent() = openCorrection(moveOnly = false)
    val editableCorrections = remember(corrections) { corrections.filter { it.kind != ReplayCorrectionKind.CONCESSION } }
    if (addingCorrection) ReplayCorrectionDialog(
        matchId = replayArchive.matchId,
        offsetNanos = (correctionFaint?.atNanos ?: cursor) - requireNotNull(model.matchStartNanos),
        reviewedFaintMarkerId = correctionFaint?.id,
        expectedAttackerSide = if (correctionFaint?.side == "PLAYER") ReplayCorrectionSide.OPPONENT else ReplayCorrectionSide.PLAYER,
        suggestedAttacker = correctionFaint?.bestGuess?.attackerSpeciesName.orEmpty(),
        priorEntries = corrections,
        onEditSaved = if (reportMoveOnly || editableCorrections.isEmpty()) null else ({
            addingCorrection = false
            if (editableCorrections.size == 1) editingSpecies = editableCorrections.single()
            else {
                lcdView = ReplayLcdView.Menu
                lcdSection = ReplayLcdSection.Corrections
                focusedAction = "edit-species-${editableCorrections.first().id}"
                revealFocus = true
            }
        }),
        onDismiss = { addingCorrection = false },
        onSave = { correction ->
            addingCorrection = false
            saveScope.launch {
                try {
                    withContext(Dispatchers.IO) { correctionStore.add(correction) }
                    corrections = withContext(Dispatchers.IO) { correctionStore.list(replayArchive.matchId) }
                    correctionStatus = if (correction.kind.isMove) "TRAINER REPORT SAVED" else "TRAINER ENTRY SAVED"
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    correctionStatus = "EVENT NOT SAVED: ${e.message}"
                }
            }
        },
        movesOnly = reportMoveOnly,
    )
    editingSpecies?.let { entry ->
        var species by remember(entry) { mutableStateOf(entry.speciesName) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editingSpecies = null },
            title = { Text("Edit trainer entry") },
            text = { androidx.compose.material3.OutlinedTextField(species, { species = it },
                singleLine = true, label = { Text("Pokémon species") }) },
            confirmButton = { androidx.compose.material3.TextButton(enabled = species.trim().length in 1..100,
                onClick = {
                    editingSpecies = null
                    saveScope.launch {
                        try {
                            corrections = withContext(Dispatchers.IO) {
                                correctionStore.changeSpecies(entry, species)
                                correctionStore.list(entry.matchId)
                            }
                            correctionStatus = "SPECIES UPDATED"
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            correctionStatus = "EDIT FAILED: ${e.message}"
                        }
                    }
                }) { Text("Save") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { editingSpecies = null }) { Text("Cancel") } },
        )
    }
    fun markClipStart() {
        playing = false
        clipStart = cursor
        clipStatus = "START ${formatReplayTime(cursor - playbackStart)}"
    }
    fun markClipEnd() {
        playing = false
        if (clipStart == null) clipStatus = "MARK START FIRST"
        else if (cursor <= clipStart!!) clipStatus = "MOVE FORWARD TO SET THE END"
        else clipEnd = cursor
    }
    if (clipEnd != null) ReplayNameDialog(
        heading = "Save replay clip", initialTitle = "Clip", initialNotes = "",
        onDismiss = { clipEnd = null },
        onSave = { title, notes ->
            val start = clipStart!!
            val end = clipEnd!!
            clipEnd = null
            savingClip = true
            saveScope.launch {
                try {
                    val clip = withContext(Dispatchers.IO) {
                        ReplayExcerptStore(context.filesDir).saveRange(replayArchive, start, end, title, notes,
                            recoveredIdentities = archivedCropIdentities)
                    }
                    clipStatus = "SAVED: ${clip.title}"
                    clipStart = null
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    clipStatus = "NOT SAVED: ${e.message}"
                } finally { savingClip = false }
            }
        },
    )
    val replayPreferences = remember(context) { context.getSharedPreferences("match_replay", Context.MODE_PRIVATE) }
    val battlefieldKey = replayArenaPreferenceKey(replayArchive.matchId)
    val battlefieldReview = remember(replayArchive.matchId) {
        ReplayBattlefieldCatalog.reviewFor(replayArchive.matchId)
    }
    val battlefieldArtAvailable = battlefieldReview?.replayArena != null
    var battlefieldPreference by remember(replayPreferences, battlefieldKey, battlefieldArtAvailable) {
        mutableStateOf(replayArenaPreference(replayPreferences.getString(battlefieldKey, null), battlefieldArtAvailable))
    }
    var eventBlipsEnabled by remember(replayPreferences) {
        mutableStateOf(replayPreferences.getBoolean("event_blips_enabled", false))
    }
    var attackSfxEnabled by remember(replayPreferences) {
        mutableStateOf(replayPreferences.getBoolean("attack_sfx_enabled", true))
    }
    val currentAttackSfxEnabled by rememberUpdatedState(attackSfxEnabled)
    val attackSounds = remember(context) { ReplayAttackSounds(context) }
    LaunchedEffect(attackSoundEvents, attackSounds) { attackSounds.prepare(attackSoundEvents) }
    LaunchedEffect(playing, attackSfxEnabled, playbackSpeed) { attackSounds.stop() }
    val currentEventBlipsEnabled by rememberUpdatedState(eventBlipsEnabled)
    val transportSounds = remember { ReplayTransportSounds(context) }
    val replayHaptics = remember { ReplayHaptics(context) }

    DisposableEffect(transportSounds, replayHaptics, attackSounds) {
        onDispose {
            attackSounds.release()
            transportSounds.release()
            replayHaptics.release()
        }
    }

    LaunchedEffect(transportSounds) {
        transportSounds.insert()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        playing = false
        transportSounds.endScrub()
        attackSounds.stop()
        replayHaptics.release()
    }

    fun togglePlayback() {
        if (!playing && cursor >= playbackEnd) cursor = defaultCursor
        playing = !playing
        if (playing) transportSounds.play() else transportSounds.pause()
    }

    fun scrubBy(deltaNanos: Long) {
        playing = false
        val previous = cursor
        cursor = (cursor + deltaNanos).coerceIn(playbackStart, playbackEnd)
        if (cursor != previous) transportSounds.scrub()
    }

    fun seekMarker(marker: ReplayEventMarker) {
        playing = false
        selectedMarkerId = marker.id
        cursor = marker.atNanos.coerceIn(playbackStart, playbackEnd)
        attackSounds.stop()
        transportSounds.scrub()
    }

    fun seekAdjacentMarker(forward: Boolean) {
        val index = if (forward) ReplayEventMarkerNavigation.nextIndex(eventMarkers, cursor, selectedMarkerId)
            else ReplayEventMarkerNavigation.previousIndex(eventMarkers, cursor, selectedMarkerId)
        index?.let { seekMarker(eventMarkers[it]) }
    }

    fun changeView(view: ReplayLcdView) {
        lcdView = view
        lcdSection = null
        viewChooserOpen = false
        revealFocus = false
        focusedAction = when (view) {
            ReplayLcdView.Playback -> "play"
            ReplayLcdView.Events -> "next"
            ReplayLcdView.Menu -> "settings"
        }
    }
    fun exitReplay() {
        if (!savingClip) {
            playing = false
            transportSounds.stop()
            onBack()
        }
    }
    fun returnFromLcd() {
        when {
            viewChooserOpen -> {
                viewChooserOpen = false
                focusedAction = "views"
            }
            lcdSection != null -> {
                focusedAction = lcdSection!!.id
                lcdSection = null
            }
            lcdView != ReplayLcdView.Playback -> changeView(ReplayLcdView.Playback)
            else -> exitReplay()
        }
    }
    fun seekEvent(forward: Boolean) {
        seekAdjacentMarker(forward)
        revealFocus = false
        eventScrollRevision++
    }
    fun changeSpeed(delta: Float) {
        val speed = ((playbackSpeed + delta) * 10f).roundToInt() / 10f
        setSpeed(speed.coerceIn(ReplayPlaybackClock.MIN_SPEED, ReplayPlaybackClock.MAX_SPEED))
    }
    fun openSection(section: ReplayLcdSection) {
        lcdSection = section
        focusedAction = "menu"
    }

    val tabs = ReplayLcdView.entries.map { view ->
        ReplayLcdAction("view-${view.name}", view.name, run = { changeView(view) })
    }
    val chooser = ReplayLcdAction("views", "Change view", run = {
        viewChooserOpen = true
        focusedAction = "view-${lcdView.name}"
    })
    val exit = ReplayLcdAction("exit", "Exit Replay", enabled = !savingClip, run = ::exitReplay)
    val play = ReplayLcdAction("play", if (playing) "Pause" else "Play", run = ::togglePlayback)
    val playbackActions = listOf(
        ReplayLcdAction("step-back", "−1 sec", "Step backward one second", run = { scrubBy(-SCRUB_STEP_NANOS) }),
        play,
        ReplayLcdAction("step-forward", "+1 sec", "Step forward one second", run = { scrubBy(SCRUB_STEP_NANOS) }),
    )
    val selectedEvent = if (lcdView == ReplayLcdView.Events && !viewChooserOpen) {
        val index = ReplayEventMarkerNavigation.currentIndex(eventMarkers, cursor, selectedMarkerId)
        eventMarkers.getOrNull(index)
    } else null
    val selectedDecision = selectedEvent?.let(model::faintDecision)
    val guessFaint = selectedEvent?.takeIf { it.bestGuess != null }
    var showEventSources by remember(model, selectedEvent?.id) { mutableStateOf(false) }
    val eventSourceRows = remember(model, selectedEvent, showEventSources) {
        if (showEventSources) selectedEvent?.let(model::eventSources).orEmpty() else emptyList()
    }
    val flaggedEnding = remember(replayArchive) {
        com.example.overdex.battle.archive.MatchEndAttackCredit.needsEndingMoveReview(replayArchive)
    }
    val flaggedFaint = selectedDecision?.let {
        it.credit?.moveName == null && (it.bestGuess != null || it.lastWitnessedAttack == null || it.lastWitnessedAttack.ownerOnly)
    } == true
    val moveReview = flaggedEnding || flaggedFaint
    val reportMove = if (moveReview && sharedReplay == null && model.matchStartNanos?.let { cursor >= it } == true)
        ReplayLcdAction("report-move", if (guessFaint != null) "Trainer Correction" else "Report a move",
            "Save what you saw as a separate trainer report",
            run = { openCorrection(moveOnly = true, faint = guessFaint) })
    else null
    val sourceAction = selectedEvent?.let {
        ReplayLcdAction("event-sources", if (showEventSources) "Hide sources" else "Show sources",
            run = { showEventSources = !showEventSources })
    }
    val recheckMarker = selectedEvent?.takeIf { it.kind == ReplayEventMarkerKind.FAINT }
    var recheckRequest by remember(model, recheckMarker?.id, impactArchiveUri) { mutableIntStateOf(0) }
    var recheckReport by remember(model, recheckMarker?.id, impactArchiveUri) { mutableStateOf<ReplayRecheckReport?>(null) }
    var rechecking by remember(model, recheckMarker?.id, impactArchiveUri) { mutableStateOf(false) }
    LaunchedEffect(model, recheckMarker?.id, impactArchiveUri, recheckRequest) {
        val marker = recheckMarker ?: return@LaunchedEffect
        if (recheckRequest == 0) return@LaunchedEffect
        val window = ReplayEvidenceRecheck.window(marker, model.matchStartNanos ?: model.startNanos, model.matchEndNanos)
        recheckReport = try {
            // Use the matchup at the selected exchange, not the final roster or the entire Dex.
            val sceneTimes = listOfNotNull(marker.finishingAttribution?.moveSourceAtNanos, marker.sourceAtNanos,
                marker.atNanos, window.first).filter { it in window }
            val combatants = sceneTimes.flatMap { at ->
                val exchange = model.sceneAt(at)
                listOfNotNull(exchange.player, exchange.opponent)
            }.distinctBy { it.referenceName }
            val moves = combatants.flatMap { fastMovesBySpecies[it.referenceName].orEmpty() +
                chargedMovesBySpecies[it.referenceName].orEmpty() }.distinctBy { it.name }
            val species = combatants.mapNotNull { combatant ->
                (combatant.speciesId ?: resolveSpeciesId(combatant.speciesName))?.let { it to combatant.displayName }
            }.toMap()
            ReplayEvidenceRecheck.read(replayContext, impactArchiveUri, replayArchive, marker, window, moves, species)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("REPLAY_RECHECK", "Selected faint recheck unavailable", error)
            ReplayEvidenceRecheck.unavailable(window, "The saved evidence could not be rechecked")
        } finally {
            rechecking = false
        }
    }
    val recheckAction = recheckMarker?.let {
        ReplayLcdAction("recheck-evidence", "Recheck evidence",
            "Scan saved audio and frames around the selected faint", enabled = !rechecking, run = {
                playing = false
                recheckReport = null
                rechecking = true
                recheckRequest++
            })
    }
    fun jumpToSource(at: Long) {
        playing = false
        selectedMarkerId = null
        cursor = at
        attackSounds.stop()
        transportSounds.scrub()
        changeView(ReplayLcdView.Playback)
    }

    fun sourceJumpAction(source: ReplayEventSource, key: String): ReplayLcdAction? {
        val at = source.witnessTimeIn(playbackStart..playbackEnd) ?: return null
        val time = formatReplayTime(at - playbackStart)
        return ReplayLcdAction(
            key,
            "Jump to $time",
            listOfNotNull("Jump to $time", source.description, source.id).joinToString(" · "),
            run = { jumpToSource(at) },
        )
    }

    val eventSourceJumps = eventSourceRows.associate { it.id to sourceJumpAction(it, "event-source-${it.id}") }
    val recheckSourceJumps = recheckReport?.findings.orEmpty().mapIndexed { index, finding ->
        finding.sourceArticleIds.associateWith { id ->
            model.recordedEventSource(id)?.let { sourceJumpAction(it, "recheck-source-$index-$id") }
        }
    }
    val eventActions = listOf(
        ReplayLcdAction("previous", "Previous", "Previous replay event",
            ReplayEventMarkerNavigation.previousIndex(eventMarkers, cursor, selectedMarkerId) != null,
            run = { seekEvent(false) }),
        ReplayLcdAction("next", "Next", "Next replay event",
            ReplayEventMarkerNavigation.nextIndex(eventMarkers, cursor, selectedMarkerId) != null,
            run = { seekEvent(true) }),
    )
    val section = lcdSection
    val menuActions = when (section) {
        null -> buildList {
            ReplayLcdSection.entries.filter {
                when (it) {
                    ReplayLcdSection.Clips -> allowClipSave || onOpenEditor != null
                    ReplayLcdSection.Corrections -> sharedReplay == null
                    else -> true
                }
            }
                .forEach { entry -> add(ReplayLcdAction(entry.id, entry.title, run = { openSection(entry) })) }
            add(exit)
        }
        ReplayLcdSection.Settings -> listOf(
            ReplayLcdAction("slower", "Slower by 0.1×", enabled = playbackSpeed > ReplayPlaybackClock.MIN_SPEED,
                run = { changeSpeed(-0.1f) }),
            ReplayLcdAction("faster", "Faster by 0.1×", enabled = playbackSpeed < ReplayPlaybackClock.MAX_SPEED,
                run = { changeSpeed(0.1f) }),
            ReplayLcdAction("speed-reset", "Reset speed to 1×", "Reset replay speed to 1x", run = { setSpeed(1f) }),
            ReplayLcdAction("blips", "Event blips: ${if (eventBlipsEnabled) "On" else "Off"}", "Replay event blips",
                selected = eventBlipsEnabled, run = {
                    eventBlipsEnabled = !eventBlipsEnabled
                    replayPreferences.edit().putBoolean("event_blips_enabled", eventBlipsEnabled).apply()
                }),
            ReplayLcdAction("sounds", "Attack sounds: ${if (attackSfxEnabled) "On" else "Off"}", "Replay attack sounds",
                selected = attackSfxEnabled, run = {
                    attackSfxEnabled = !attackSfxEnabled
                    if (!attackSfxEnabled) attackSounds.stop()
                    replayPreferences.edit().putBoolean("attack_sfx_enabled", attackSfxEnabled).apply()
                }),
            ReplayLcdAction("battlefield", "Battlefield: ${battlefieldPreference.label}", run = {
                val next = nextReplayArenaPreference(battlefieldPreference, battlefieldArtAvailable)
                battlefieldPreference = next
                replayPreferences.edit().putString(battlefieldKey, next.valueForMatch(battlefieldArtAvailable)).apply()
            }),
            ReplayLcdAction("restart", "Restart Replay", run = {
                cursor = defaultCursor
                playing = false
                transportSounds.reset()
            }),
        )
        ReplayLcdSection.Corrections -> listOf(
            ReplayLcdAction("add-event", "Add event", run = ::addEvent),
            ReplayLcdAction("export", "Export corrections", run = ::exportEntries),
            ReplayLcdAction("import", "Import corrections", run = ::importEntries),
            ReplayLcdAction("pair", "Pair match", run = {
                pairFile.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }),
        ) + editableCorrections.map { entry ->
            ReplayLcdAction("edit-species-${entry.id}", "Edit ${entry.speciesName} · ${entry.side.name.lowercase()} · " +
                "${entry.moveName ?: "faint"} · ${formatReplayTime(entry.matchOffsetNanos)}", run = {
                playing = false
                editingSpecies = entry
            })
        }
        ReplayLcdSection.Clips -> buildList {
            if (allowClipSave) {
                add(ReplayLcdAction("mark-start", "Mark start", enabled = !savingClip, run = ::markClipStart))
                add(ReplayLcdAction("mark-end", "End and save", enabled = !savingClip, run = ::markClipEnd))
            }
            onOpenEditor?.let { open ->
                add(ReplayLcdAction("clip-library", "Clip library", enabled = !savingClip, run = {
                    playing = false
                    open()
                }))
            }
        }
        ReplayLcdSection.Details, ReplayLcdSection.Legend -> emptyList()
    }
    val menuBack = ReplayLcdAction("menu", "Back to Menu", run = ::returnFromLcd)
    val viewActions = when {
        viewChooserOpen -> tabs
        section != null -> listOf(menuBack) + menuActions
        else -> (if (compactTabs) listOf(chooser) else tabs) + when (lcdView) {
            ReplayLcdView.Playback -> playbackActions
            ReplayLcdView.Events -> eventActions + listOfNotNull(reportMove, sourceAction, recheckAction) +
                recheckSourceJumps.flatMap { it.values.filterNotNull() } + eventSourceJumps.values.filterNotNull()
            ReplayLcdView.Menu -> menuActions
        }
    }
    val enabledActions = viewActions.filter { it.enabled }
    val activeAction = enabledActions.firstOrNull { it.id == focusedAction }
        ?: enabledActions.firstOrNull { it.id == "previous" || it.id == "next" }
        ?: enabledActions.firstOrNull()
    fun moveFocus(delta: Int) {
        if (enabledActions.isEmpty()) return
        val current = enabledActions.indexOf(activeAction)
        focusedAction = enabledActions[Math.floorMod(current + delta, enabledActions.size)].id
        revealFocus = true
    }
    fun activate() {
        if (editingSpecies != null || addingCorrection || correctionImport != null || clipEnd != null || savingClip) return
        activeAction?.run?.invoke()
    }
    val lcdScroll = rememberScrollState()
    fun scrollLegend(direction: Int) {
        saveScope.launch { lcdScroll.animateScrollTo(lcdScroll.value + direction * lcdScroll.viewportSize) }
    }
    BackHandler(enabled = editingSpecies == null && !addingCorrection && correctionImport == null && clipEnd == null) { returnFromLcd() }
    SideEffect {
        onUp {
            when {
                viewChooserOpen -> moveFocus(-1)
                section == ReplayLcdSection.Legend -> scrollLegend(-1)
                section == ReplayLcdSection.Clips -> scrubBy(-SCRUB_STEP_NANOS)
                lcdView == ReplayLcdView.Menu -> moveFocus(-1)
                lcdView == ReplayLcdView.Events -> seekEvent(false)
                else -> scrubBy(-SCRUB_STEP_NANOS)
            }
        }
        onDown {
            when {
                viewChooserOpen -> moveFocus(1)
                section == ReplayLcdSection.Legend -> scrollLegend(1)
                section == ReplayLcdSection.Clips -> scrubBy(SCRUB_STEP_NANOS)
                lcdView == ReplayLcdView.Menu -> moveFocus(1)
                lcdView == ReplayLcdView.Events -> seekEvent(true)
                else -> scrubBy(SCRUB_STEP_NANOS)
            }
        }
        onLeft { moveFocus(-1) }
        onRight { moveFocus(1) }
        onA { activate() }
        onB { returnFromLcd() }
        onLcdTap { togglePlayback() }
        onLcdDrag { delta -> scrubBy((duration * delta.x / LCD_SCRUB_WIDTH_PX).toLong()) }
    }

    PublishReplayInstrumentStatus(ReplayInstrumentStatus.forPlayback(complete = true, hasScene = true,
        reviewPrompt = lcdView == ReplayLcdView.Events && !viewChooserOpen && moveReview))
    PublishMatchLcd(onLcdContentUpdate) {
        LaunchedEffect(lcdView, section, viewChooserOpen, eventScrollRevision) { lcdScroll.scrollTo(0) }

        @Composable fun Action(
            action: ReplayLcdAction,
            modifier: Modifier = Modifier.fillMaxWidth(),
            alignedStart: Boolean = true,
        ) {
            ReplayLcdButton(action.label, {
                focusedAction = action.id
                revealFocus = true
                action.run()
            }, modifier.semantics { action.description?.let { contentDescription = it } },
                focused = activeAction?.id == action.id, enabled = action.enabled,
                selected = action.selected, alignedStart = alignedStart, revealFocus = revealFocus, compact = true)
        }

        @Composable fun MenuRail(actions: List<ReplayLcdAction>) {
            EventRailRows(
                entries = actions.map { action ->
                    EventRailEntry(
                        key = action.id,
                        label = action.label,
                        marker = when {
                            section == ReplayLcdSection.Clips || action.id == "clips" -> EventRailMarker.Clip
                            section == ReplayLcdSection.Settings || action.id == "settings" -> EventRailMarker.Replay
                            else -> EventRailMarker.Article
                        },
                        enabled = action.enabled,
                        description = action.description,
                        activate = {
                            focusedAction = action.id
                            revealFocus = true
                            action.run()
                        },
                    )
                },
                selection = activeAction?.id,
                revealSelection = revealFocus,
            )
        }

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
            val stackControls = maxWidth < 184.dp || LocalDensity.current.fontScale > 1.35f
            Column(Modifier.fillMaxSize().verticalScroll(lcdScroll), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (section == null) {
                    ReplayLcdViewTabs(lcdView, viewChooserOpen, ReplayLcdView.entries.firstOrNull {
                        activeAction?.id == "view-${it.name}"
                    }, activeAction?.id == "views", chooser.run, ::changeView, { compactTabs = it })
                } else {
                    ReplayLcdText(section.title, heading = true)
                }
                if (viewChooserOpen) return@Column
                when (lcdView) {
                    ReplayLcdView.Playback -> {
                        playbackLabel?.let { ReplayLcdText(it) }
                        ReplayLcdTimeline(cursor, playbackStart, duration, playing, eventMarkers, matchStartFraction,
                            ::scrubBy, transportSounds::endScrub, reviewedGo)
                        ReplayLcdActionRow(playbackActions, stackControls) { action, modifier ->
                            Action(action, modifier, alignedStart = stackControls)
                        }
                        ReplayLcdEventDetails(eventMarkers, cursor, selectedMarkerId, defaultCursor,
                            model.matchStartNanos, model.startNanos, playbackSummary = true)
                    }
                    ReplayLcdView.Events -> {
                        ReplayLcdEventDetails(eventMarkers, cursor, selectedMarkerId, defaultCursor,
                            model.matchStartNanos, model.startNanos)
                        ReplayLcdActionRow(eventActions, stackControls) { action, modifier ->
                            Action(action, modifier, alignedStart = stackControls)
                        }
                        if (moveReview) {
                            ReplayLcdText(if (guessFaint != null) "Finishing move not verified"
                                else if (flaggedFaint) "Needs review · Overdex could not identify the finishing move"
                                else "Needs review · Ending move missing from the recording")
                            reportMove?.let { Action(it) }
                            correctionStatus?.let { ReplayLcdText(it) }
                        }
                        selectedDecision?.let { record ->
                            ReplayLcdText("Faint decision", heading = true)
                            record.credit?.moveName?.let { ReplayLcdText("Overdex attribution · $it") }
                            record.bestGuess?.let { ReplayLcdText("Overdex best guess: ${it.moveName} · no KO credit") }
                            val origin = model.matchStartNanos ?: model.startNanos
                            for (entry in record.entries) {
                                val ms = kotlin.math.round((entry.atNanos - origin) / 1_000_000.0).toLong()
                                ReplayLcdText(String.format(Locale.ROOT, "%d:%02d.%03d · %s",
                                    ms / 60_000, ms / 1_000 % 60, ms % 1_000, entry.description))
                            }
                        }
                        sourceAction?.let { Action(it) }
                        recheckAction?.let { Action(it) }
                        if (rechecking) ReplayLcdText("Rechecking saved evidence…")
                        recheckReport?.let { report ->
                            val origin = model.matchStartNanos ?: model.startNanos
                            ReplayLcdText("Evidence recheck", heading = true)
                            ReplayLcdText(report.summary)
                            if (report.unavailableReason == null) {
                                ReplayLcdText("Checked ${formatReplayTime(report.window.first - origin)} to " +
                                    formatReplayTime(report.window.last - origin))
                                ReplayLcdText(report.audio.label("audio clips"))
                                ReplayLcdText(report.frames.label("frames"))
                                if (report.frameTextUnavailable) ReplayLcdText("Android text reader unavailable · banner and shield text not fully checked")
                                if (report.referencesIncomplete) ReplayLcdText("Some audio references were unavailable")
                            }
                            for ((index, finding) in report.findings.withIndex()) {
                                ReplayLcdText("${formatReplayTime(finding.atNanos - origin)} · ${finding.description}")
                                for (id in finding.sourceArticleIds.distinct()) {
                                    ReplayLcdText(id)
                                    recheckSourceJumps[index][id]?.let { Action(it) }
                                }
                            }
                        }
                        if (showEventSources) {
                            ReplayLcdText("Event sources", heading = true)
                            if (eventSourceRows.isEmpty()) ReplayLcdText("No direct timeline entry for this Replay event.")
                            val origin = model.matchStartNanos ?: model.startNanos
                            for (source in eventSourceRows) {
                                val time = source.localDisplayTimeNanos?.let { formatReplayTime(it - origin) }
                                ReplayLcdText(listOfNotNull(time, source.kind.label, source.description).joinToString(" · "))
                                ReplayLcdText(source.id)
                                eventSourceJumps[source.id]?.let { Action(it) }
                            }
                        }
                    }
                    ReplayLcdView.Menu -> {
                        if (section == ReplayLcdSection.Settings) {
                            ReplayLcdText("Playback speed ${String.format(Locale.ROOT, "%.1f×", playbackSpeed)}")
                            Slider(
                                value = playbackSpeed,
                                onValueChange = { setSpeed((it * 10f).roundToInt() / 10f) },
                                valueRange = ReplayPlaybackClock.MIN_SPEED..ReplayPlaybackClock.MAX_SPEED,
                                steps = 48,
                                modifier = Modifier.fillMaxWidth().height(28.dp).semantics {
                                    contentDescription = "Replay speed"
                                    stateDescription = String.format(Locale.ROOT, "%.1f times", playbackSpeed)
                                },
                                colors = SliderDefaults.colors(thumbColor = TerminalGreen, activeTrackColor = TerminalGreen),
                                thumb = { Box(Modifier.size(12.dp).background(TerminalGreen, CircleShape)) },
                                track = { state ->
                                    SliderDefaults.Track(
                                        sliderState = state,
                                        modifier = Modifier.height(4.dp),
                                        colors = SliderDefaults.colors(
                                            activeTrackColor = TerminalGreen,
                                            inactiveTrackColor = TerminalGreen.copy(alpha = 0.25f),
                                        ),
                                        drawTick = { _, _ -> },
                                        drawStopIndicator = null,
                                        thumbTrackGapSize = 0.dp,
                                    )
                                },
                            )
                        }
                        if (section == ReplayLcdSection.Clips) {
                            ReplayLcdText("Clip at ${formatReplayTime(cursor - playbackStart)}")
                        }
                        MenuRail(if (section == null) menuActions else listOf(menuBack) + menuActions)
                        when (section) {
                            ReplayLcdSection.Corrections -> {
                                ReplayLcdText("Select a trainer event to export it, or export all corrections.")
                                pairStatus?.let { ReplayLcdText(it) }
                                pairedEvidence?.let { paired ->
                                    ReplayLcdText("Paired candidates ${paired.events.count { it.ambiguous }} · Approximate timing")
                                }
                                correctionStatus?.let { ReplayLcdText(it) }
                                corrections.forEach { entry ->
                                    val credited = entry.finishingMoveId?.let { id -> corrections.firstOrNull { it.id == id } }
                                    ReplayLcdText("${formatReplayTime(entry.matchOffsetNanos)} · ${entry.side.name} · " +
                                        "${entry.speciesName} · ${entry.moveName ?: "Faint"} · ${entry.authorName}" +
                                        (credited?.let { " · KO credit ${it.moveName}" } ?: ""))
                                }
                            }
                            ReplayLcdSection.Clips -> {
                                if (savingClip) ReplayLcdText("Saving clip…")
                                clipStatus?.let { ReplayLcdText(it) }
                            }
                            ReplayLcdSection.Legend -> ReplayMarkerLegend()
                            ReplayLcdSection.Details -> {
                                ReplayLcdText("Recorded battlefield: " +
                                    (battlefieldReview?.battlefield?.label ?: "Not observed"))
                                ReplayLcdText("Recorded lighting: " +
                                    (battlefieldReview?.lighting?.label ?: "Not observed"))
                                battlefieldReview?.recordingOffsetsMillis?.takeIf { it.isNotEmpty() }?.let { offsets ->
                                    ReplayLcdText("Source video: " +
                                        offsets.joinToString(" · ") { formatReplayTime(it * 1_000_000L) })
                                }
                                scene.countdownFrame?.let { ReplayLcdText(it.lcdLabel) }
                                ReplayLcdText("Estimated energy", heading = true)
                                ReplayLcdText("Player ${energyLedger(scene.playerEnergy)}")
                                ReplayLcdText("Opponent ${energyLedger(scene.opponentEnergy)}")
                                scene.statChanges.filter { it.side == null }.forEach {
                                    ReplayLcdText("${it.label}${it.moveName?.let { move -> " · $move" }.orEmpty()} · Side unconfirmed")
                                }
                                ReplayLcdText(if (replayArchive.mediaIncluded) "Review complete" else "Timeline-only Replay")
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(playing, playbackSpeed, playbackEnd) {
        // Cursor is deliberately not an effect key. A frame is a chance to draw,
        // not a fixed amount of Match time; slow frames must not slow the clock.
        val clock = ReplayPlaybackClock(cursor, playbackEnd, playbackSpeed)
        while (playing && cursor < playbackEnd) {
            val frameNanos = withFrameNanos { it }
            if (!playing) break
            val previous = cursor
            cursor = clock.positionAt(frameNanos)
            if (currentEventBlipsEnabled && currentModel.crossedArticleBoundary(previous, cursor)) transportSounds.tick()
            if (currentAttackSfxEnabled) {
                replayAttackSoundsBetween(currentAttackSoundEvents, previous, cursor).forEach {
                    attackSounds.play(it, playbackSpeed)
                }
            }
            currentModel.hapticEventsBetween(previous, cursor).forEach { event ->
                replayHaptics.play(event.pulseCount)
            }
        }
        if (playing && cursor >= playbackEnd) {
            playing = false
            transportSounds.stop()
            completion()
        }
    }

    val playerTypeReference = remember(replayArchive, scene.player?.speciesName) {
        scene.player?.speciesName?.let { name ->
            com.example.overdex.data.PokemonFormReference.playerReferenceName(name,
                com.example.overdex.battle.replay.latestArchivedPlayerRoster(replayArchive.articles, Long.MAX_VALUE))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val arena = remember(replayArchive, battlefieldPreference, battlefieldReview) {
            resolveReplayArena(replayArchive, battlefieldPreference, battlefieldReview)
        }
        ReplayBattlefieldCapture(context) { captureModifier ->
            ReplayBattlefield(scene, cursor, context, speciesTypes, playerTypeReference, arena,
                preparedArt = preparedArt, modifier = captureModifier)
        }
    }
}

@Composable
private fun ReplaySendInBall(flight: Float, player: Boolean, x: Dp, y: Dp, spriteSize: Dp) {
    val side = if (player) "Player" else "Opponent"
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$side send-in Poké Ball" }) {
        val startX = size.width * .92f
        val endX = size.width * .5f + x.toPx()
        val startY = size.height * (if (player) .76f else .36f)
        val endY = size.height * .5f + y.toPx() + spriteSize.toPx() * .31f
        val lift = 4f * flight * (1f - flight) * size.height * .16f
        val position = Offset(startX + (endX - startX) * flight, startY + (endY - startY) * flight - lift)
        val radius = (16f - 8f * flight) * if (player) 1f else .72f
        rotate(flight * 540f, position) { drawReplayPokeBall(position, radius.dp.toPx()) }
    }
}

@Composable
private fun ReviewedOpponentSendInBall(ball: ReplayReplacementCircle, flight: Float) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Opponent send-in Poké Ball" }) {
        val position = Offset(size.width * ball.centerX, size.height * ball.centerY)
        rotate(flight * 540f, position) {
            drawReplayPokeBall(position, size.width * ball.diameter / 2)
        }
    }
}

@Composable
private fun ReviewedOpponentDeparture(bloom: ReplayReplacementCircle) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Opponent departure burst" }) {
        val position = Offset(size.width * bloom.centerX, size.height * bloom.centerY)
        val radius = size.width * bloom.diameter / 2
        drawCircle(Brush.radialGradient(
            0f to Color.White,
            .43f to Color(0xFFF1FFF9),
            .64f to Color(0xB6CFFFF1),
            1f to Color(0x00BEFDED),
            center = position,
            radius = radius,
        ), radius, position, alpha = bloom.opacity)
        val ray = Color.White.copy(alpha = bloom.opacity * .45f)
        drawLine(ray, position - Offset(radius * .92f, 0f), position + Offset(radius * .92f, 0f),
            strokeWidth = radius * .035f)
        drawLine(ray, position - Offset(0f, radius * .92f), position + Offset(0f, radius * .92f),
            strokeWidth = radius * .035f)
    }
}

@Composable
private fun ReplaySendInLight(
    frame: ReplaySendInMaterializationFrame, player: Boolean, x: Dp, groundY: Dp, sprite: Dp,
    sourceCenter: ReplayReplacementScreenPoint? = null,
) {
    val side = if (player) "Player" else "Opponent"
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$side send-in light" }) {
        val foot = sourceCenter?.let { Offset(size.width * it.x, size.height * it.y) }
            ?: Offset(center.x + x.toPx(), center.y + groundY.toPx())
        val phaseCenter = frame.reviewedCenter?.let { Offset(size.width * it.x, size.height * it.y) }
        val height = sprite.toPx()
        val blue = Color(0xFF63CEFF)
        when (frame.phase) {
            ReplaySendInMaterializationPhase.UPPER_ORB -> {
                val orb = phaseCenter ?: foot - Offset(0f, height * .95f)
                val radius = height * (.08f + .26f * frame.progress)
                drawCircle(Brush.radialGradient(listOf(Color.White, blue.copy(alpha = .55f),
                    blue.copy(alpha = 0f)), orb, radius), radius, orb)
                drawCircle(Color(0xFFF1FBFF), radius * .57f, orb)
            }
            ReplaySendInMaterializationPhase.BODY_HALO -> {
                val origin = phaseCenter ?: foot - Offset(0f, height * .24f)
                val radius = height * (.24f + .24f * frame.progress)
                drawCircle(Brush.radialGradient(
                    0f to Color(0xFFDDF6FF).copy(alpha = .77f),
                    .58f to blue.copy(alpha = .60f),
                    .82f to Color(0xFF498BFF).copy(alpha = .50f),
                    1f to blue.copy(alpha = 0f), center = origin, radius = radius,
                ), radius, origin)
                drawCircle(blue.copy(alpha = .52f), radius * .76f, origin, style = Stroke(height * .014f))
            }
            ReplaySendInMaterializationPhase.FEET_BLOOM -> {
                val origin = phaseCenter ?: foot - Offset(0f, height * .09f)
                val solidFraction = .65f
                val radius = frame.reviewedCoreDiameter?.let { size.width * it / (2f * solidFraction) }
                    ?: height * (if (player) .68f else .58f) *
                        (1f - frame.progress) * (.24f + .76f * frame.bloomGrowth)
                if (radius <= 0f) return@Canvas
                drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFDDF6FF).copy(alpha = .82f),
                    blue.copy(alpha = 0f)), origin, radius), radius, origin)
                for (ray in 0 until 8) {
                    rotate(ray * 45f + 15f, origin) {
                        drawLine(Color(0xFFEBFAFF).copy(alpha = .58f * (1f - frame.progress)),
                            origin, origin - Offset(0f, radius * if (ray % 2 == 0) 1.25f else .98f),
                            strokeWidth = radius * .06f, cap = StrokeCap.Round)
                    }
                }
                drawCircle(Color(0xFFF3FCFF), radius * solidFraction, origin)
            }
        }
    }
}

@Composable
internal fun ReplayBattlefield(scene: ReplayScene, cursor: Long, context: Context,
                               speciesTypes: Map<String, List<PokemonType>> = emptyMap(),
                               playerTypeReference: String? = null,
                               arena: ReplayArenaChoice? = null,
                               preparedArt: Map<ReplaySpriteArtKey, ReplaySpriteArt> = emptyMap(),
                               modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(2.dp)
                .background(Color(0xFF163721))
                .border(1.dp, TerminalGreen),
            contentAlignment = Alignment.Center
        ) {
            val result = scene.resultTransition
            val concession = scene.trainerConcession ?: scene.reviewedConcession ?: scene.likelyConcession
                ?: ReplayCorrectionSide.PLAYER.takeIf { scene.inferredPlayerConcession }
            if (result != null && result.phase != ReplayResultVisualPhase.FADING) {
                ReplayResultVisual(result, scene, arena, concession)
                return@Box
            }
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("replay-battle-viewport")) {
                val fieldWidth = maxWidth
                val fieldHeight = maxHeight
                // Shared centers for fighter slots, ground marks, and attack endpoints.
                val viewport = arena?.let { ReplayArenaViewport(maxWidth.value, maxHeight.value, it) }
                val woodland = if (arena == ReplayArenaChoice.WOODLAND_COURT)
                    ReplayWoodlandCourt.shotAt(cursor, scene.chargeCamera) else null
                val woodlandCharge = woodland?.movingCharge == true
                val woods = woodland?.let { WoodlandProjection(it.camera, fieldWidth.value, fieldHeight.value) }
                val woodsWide = woods?.let { WoodlandProjection(ReplayWoodlandCourt.wide, it.width, it.height) }
                val nearMark = ReplayWoodlandCourt.playerMark
                val farMark = ReplayWoodlandCourt.opponentMark
                val woodlandPlayer = woods?.project(nearMark)
                val woodlandOpponent = woods?.project(farMark)
                val widePlayer = woodsWide?.project(nearMark)
                val wideOpponent = woodsWide?.project(farMark)
                fun withinWoodlandView(point: WoodlandScreenPoint?): Boolean = woods == null ||
                    (point != null && point.x in -.08f * woods.width..1.08f * woods.width &&
                        point.y in 0f..1.14f * woods.height)
                val woodlandPlayerVisible = withinWoodlandView(woodlandPlayer)
                val woodlandOpponentVisible = withinWoodlandView(woodlandOpponent)
                // Offscreen anchors still give an independently supported projectile a direction.
                fun woodsX(point: WoodlandScreenPoint?, edge: Float): Dp? = woods?.let {
                    ((point?.x ?: it.width * edge) - it.width / 2f).coerceIn(-it.width, it.width).dp
                }
                fun woodsGround(point: WoodlandScreenPoint?): Dp? = woods?.let {
                    ((point?.y ?: it.height * .79f) - it.height / 2f).coerceIn(-it.height, it.height).dp
                }
                fun woodsSize(base: Dp, current: WoodlandScreenPoint?, wide: WoodlandScreenPoint?): Dp =
                    if (current == null || wide == null) base else
                        (base * (current.unit / wide.unit)).coerceIn(base * .67f, fieldWidth * .92f)
                val neutralHalfWidth = woodsX(widePlayer, 0f)?.let { -it }
                    ?: viewport?.let { -it.playerX.dp } ?: maxWidth * .18f
                val cameraWindow = scene.chargeCamera.takeIf { REPLAY_CHARGE_CAMERA_MOTION && woodland == null }
                val shoulder = cameraWindow?.shoulderAmountAt(cursor)?.takeIf {
                    it > 0f && scene.player != null && scene.opponent != null &&
                        scene.playerBodyInFrame && scene.opponentBodyInFrame
                }?.let {
                    ReplayShoulderStaging(fieldWidth.value, fieldHeight.value, it)
                }
                val travelHalfWidth = woodsX(woodlandPlayer, -.09f)?.let { -it }
                    ?: shoulder?.playerX(-neutralHalfWidth.value)?.let { -it.dp } ?: neutralHalfWidth
                val replacement = scene.reviewedOpponentReplacement
                val arrival = replacement?.arrivalPose
                val framing = scene.reviewedReplacementFraming
                val framedBody = framing?.opponentBody
                val framingAlignment = framing?.neutralAlignment ?: 0f
                val incomingLanding = replacement?.landing?.takeIf {
                    (scene.opponentSwitchArtwork?.pose?.spriteOpacity ?: 0f) > 0f
                }
                val neutralOpponentX = woodsX(wideOpponent, 1f) ?: viewport?.opponentX?.dp ?: neutralHalfWidth
                val shoulderOpponentX = woodsX(woodlandOpponent, 1.09f)
                    ?: shoulder?.opponentX(neutralOpponentX.value)?.dp ?: neutralOpponentX
                val opponentX = framedBody?.let { body ->
                    val sourceX = fieldWidth * (body.centerX - .5f)
                    val neutralX = framing?.opponentNeutralBody?.centerX ?: body.centerX
                    sourceX + (neutralOpponentX - fieldWidth * (neutralX - .5f)) * framingAlignment
                } ?: arrival?.let {
                    fieldWidth * (it.centerX - .5f) +
                        (neutralOpponentX - fieldWidth * (it.neutralCenterX - .5f)) * it.neutralAlignment
                } ?: incomingLanding?.let { fieldWidth * (it.centerX - .5f) } ?: shoulderOpponentX
                val opponentSlotInset = maxWidth / 4 - opponentX
                val spriteSize = minOf(149.5.dp, maxWidth * .40f)
                val neutralPlayerSpriteSize = spriteSize * 1.27f
                val playerSpriteSize = shoulder?.playerSize(neutralPlayerSpriteSize.value)?.dp
                    ?: woodsSize(neutralPlayerSpriteSize, woodlandPlayer, widePlayer)
                val opponentSpriteSize = woodsSize(spriteSize * (.90f * .925f), woodlandOpponent, wideOpponent)
                val healthBarWidth = maxWidth * .33f
                fun ordinaryBar(x: Dp, player: Boolean) = ReplayReviewedHpPlacement(
                    centerX = .5f + x.value / fieldWidth.value,
                    centerY = .5f + (replayHpBarTop(player) - ReplayCombatantSlotHeight / 2 +
                        ReplayHpBarHeight / 2).value / fieldHeight.value,
                    width = minOf(healthBarWidth, ReplayHpBarWidth).value / fieldWidth.value,
                    height = ReplayHpBarHeight.value / fieldHeight.value,
                )
                fun alignedBar(
                    placement: ReplayReviewedHpPlacement,
                    recordedNeutral: ReplayReviewedHpPlacement?,
                    authoredNeutral: ReplayReviewedHpPlacement,
                    amount: Float = arrival?.neutralAlignment ?: 0f,
                ): ReplayReviewedHpPlacement {
                    if (recordedNeutral == null || amount == 0f) return placement
                    return ReplayReviewedHpPlacement(
                        placement.centerX + (authoredNeutral.centerX - recordedNeutral.centerX) * amount,
                        placement.centerY + (authoredNeutral.centerY - recordedNeutral.centerY) * amount,
                        placement.width * (1f + (authoredNeutral.width / recordedNeutral.width - 1f) * amount),
                        placement.height * (1f + (authoredNeutral.height / recordedNeutral.height - 1f) * amount),
                    )
                }
                val shieldSize = if (woodlandCharge) {
                    minOf(replayProtectShieldSize(opponentSpriteSize, maxHeight), fieldWidth * .73f)
                } else replayProtectShieldSize(spriteSize, maxHeight)
                val playerArtworkCombatant = scene.playerArtworkCombatant
                val playerArtworkMatchesState = scene.playerArtworkMatchesState
                val opponentArtworkCombatant = scene.opponentArtworkCombatant
                val opponentArtworkMatchesState = scene.opponentArtworkMatchesState
                val fastMoveBodyActions = scene.fastMoveBodyActions
                val reviewedPlayerHitHp = scene.reviewedFastMoveHp["PLAYER"].takeIf { scene.player?.isFainted == false }
                val playerHp = (reviewedPlayerHitHp ?: scene.reviewedPlayerChargeHp ?: scene.playerHp).takeIf {
                    playerArtworkMatchesState && scene.playerSendInPose == null && woodlandPlayerVisible &&
                        woodland?.phase != WoodlandShotPhase.PREPARATION &&
                        (scene.reviewedPlayerHpInFrame ?: (!scene.reviewedPlayerChargeActive || scene.playerBodyInFrame))
                }
                val sourcePlayerHpPlacement = scene.reviewedPlayerHpPlacement?.let {
                    alignedBar(it, scene.reviewedFastMoveHpNeutral["PLAYER"], ordinaryBar(-travelHalfWidth, true), 1f)
                } ?: replacement?.playerHpPlacement?.let {
                    alignedBar(it, replacement.playerHpNeutralPlacement, ordinaryBar(-travelHalfWidth, true))
                }
                val sourceOpponentHpPlacement = scene.reviewedOpponentHpPlacement?.let {
                    alignedBar(it, scene.reviewedFastMoveHpNeutral["OPPONENT"], ordinaryBar(neutralOpponentX, false), 1f)
                }
                val reviewedOpponentHitHp = scene.reviewedFastMoveHp["OPPONENT"].takeIf { scene.opponent?.isFainted == false }
                val opponentHp = (reviewedOpponentHitHp ?: scene.reviewedOpponentChargeHp ?: scene.opponentHp).takeIf {
                    replacement == null && opponentArtworkMatchesState && woodlandOpponentVisible && (scene.reviewedOpponentHpInFrame
                        ?: (!scene.reviewedPlayerChargeActive || scene.opponentBodyInFrame))
                }
                val playerDrawsBack = if (woodland != null) {
                    val eye = woodland.camera.eye
                    (eye.x - nearMark.x) * (farMark.x - nearMark.x) +
                        (eye.z - nearMark.z) * (farMark.z - nearMark.z) <= 0f
                } else cameraWindow == null || !scene.playerFacesCamera
                val playerPreparedArt = playerArtworkCombatant.spriteArtKey(back = playerDrawsBack)?.let(preparedArt::get)
                val opponentPreparedArt = opponentArtworkCombatant.spriteArtKey(back = false)?.let(preparedArt::get)
                val reviewedNearBody = scene.reviewedStalledPlayerBody?.takeIf { scene.playerBodyInFrame }
                val reviewedNearArt = if (reviewedNearBody != null && playerArtworkCombatant != null) {
                    playerPreparedArt ?: reviewedPlayerBodyArt(context, playerArtworkCombatant, playerDrawsBack)
                } else null
                var playerDecodedBack by remember(playerArtworkCombatant?.speciesId, playerArtworkCombatant?.speciesName) {
                    mutableStateOf<ReplaySpriteVisibleBounds?>(null)
                }
                var playerDecodedFront by remember(playerArtworkCombatant?.speciesId, playerArtworkCombatant?.speciesName) {
                    mutableStateOf<ReplaySpriteVisibleBounds?>(null)
                }
                var opponentDecodedArt by remember(opponentArtworkCombatant?.speciesId, opponentArtworkCombatant?.referenceName) {
                    mutableStateOf<ReplaySpriteVisibleBounds?>(null)
                }
                val playerArt = playerPreparedArt?.bounds ?: if (playerDrawsBack) playerDecodedBack else playerDecodedFront
                val opponentArt = opponentPreparedArt?.bounds ?: opponentDecodedArt
                val neutralPlayerRight = fieldWidth / 2 - travelHalfWidth +
                    playerSpriteSize * ((playerArt?.right ?: .9f) - .5f)
                val playerDistance = framing?.playerRightEdgeX?.let { right ->
                    val neutralRight = framing.playerNeutralRightEdgeX ?: right
                    val framedRight = fieldWidth * right + (neutralPlayerRight - fieldWidth * neutralRight) * framingAlignment
                    travelHalfWidth + neutralPlayerRight - framedRight
                } ?: framing?.playerRightEdgeLimitX?.let { right ->
                    travelHalfWidth + (neutralPlayerRight - fieldWidth * right).coerceAtLeast(0.dp)
                } ?: (travelHalfWidth + neutralPlayerRight * (1f - (replacement?.playerRightEdgeFraction ?: 1f)))
                val playerSlotInset = maxWidth / 4 - playerDistance
                val opponentFrontFraction = opponentArt?.let { art ->
                    val leadingEdge = if (opponentArtworkCombatant?.speciesId == 776) 1f - art.right else art.left
                    // A small inset overlaps the facing silhouette instead of targeting
                    // transparent PNG margins or the middle of a wide sprite.
                    leadingEdge + (art.right - art.left) * .10f
                } ?: .22f
                // Position the sprite by the visible foot, not the padding of its image node.
                val playerBaseArt = if (playerDrawsBack) playerArt else {
                    playerArtworkCombatant.spriteArtKey(back = true)?.let(preparedArt::get)?.bounds ?: playerDecodedBack
                }
                val playerBaseBottom = playerBaseArt?.bottom ?: .87f
                val playerFootCorrection = playerSpriteSize * (playerBaseBottom - (playerArt?.bottom ?: .87f))
                val neutralPlayerCenterY = viewport?.let {
                    it.playerGroundY.dp - neutralPlayerSpriteSize * (playerBaseBottom - .5f)
                } ?: 24.dp
                val playerCenterY = woodsGround(woodlandPlayer)?.let { it - playerSpriteSize * (playerBaseBottom - .5f) }
                    ?: shoulder?.playerCenterY(neutralPlayerCenterY.value, playerSpriteSize.value,
                    playerArt?.top ?: .15f, playerArt?.bottom ?: .87f)?.dp ?: neutralPlayerCenterY
                val playerActionY = if (woodland != null) playerCenterY
                    else shoulder?.playerActionY(neutralPlayerCenterY.value)?.dp ?: neutralPlayerCenterY
                val opponentFootOffset = opponentSpriteSize * ((opponentArt?.bottom ?: .87f) - .5f)
                val neutralOpponentCenterY = viewport?.let { it.opponentGroundY.dp - opponentFootOffset } ?: 0.dp
                val opponentCenterY = framedBody?.let { body ->
                    val sourceY = fieldHeight * (body.groundY - .5f) - opponentFootOffset
                    val neutralY = framing?.opponentNeutralBody?.groundY ?: body.groundY
                    sourceY + (neutralOpponentCenterY - fieldHeight * (neutralY - .5f) + opponentFootOffset) * framingAlignment
                } ?: arrival?.let {
                    val sourceY = fieldHeight * (it.centerY - .5f) - opponentFootOffset
                    sourceY + (neutralOpponentCenterY - fieldHeight * (it.neutralCenterY - .5f) +
                        opponentFootOffset) * it.neutralAlignment
                } ?: incomingLanding?.let { fieldHeight * (it.centerY - .5f) - opponentFootOffset }
                    ?: woodsGround(woodlandOpponent)?.let { it - opponentFootOffset }
                    ?: shoulder?.opponentY(neutralOpponentCenterY.value)?.dp ?: neutralOpponentCenterY
                val opponentGround = opponentCenterY + opponentFootOffset
                fun woodlandRail(x: Dp, head: Dp): ReplayReviewedHpPlacement {
                    val minY = fieldHeight * -.5f + 47.dp
                    val maxY = (fieldHeight * .5f - 18.dp).coerceAtLeast(minY)
                    val y = (head - 13.dp).coerceIn(minY, maxY)
                    return ordinaryBar(x, false).copy(centerY = .5f + y.value / fieldHeight.value)
                }
                val playerHpPlacement = if (woodland != null && (woodlandCharge || sourcePlayerHpPlacement == null))
                    woodlandRail(-playerDistance, playerCenterY + playerFootCorrection +
                        playerSpriteSize * ((playerArt?.top ?: .15f) - .5f)) else sourcePlayerHpPlacement
                val opponentHpPlacement = if (woodland != null && (woodlandCharge || sourceOpponentHpPlacement == null))
                    woodlandRail(opponentX, opponentCenterY + opponentSpriteSize * ((opponentArt?.top ?: .15f) - .5f))
                    else sourceOpponentHpPlacement
                val playerBaselinePixels = if (viewport == null && shoulder == null) 25f else 0f
                val opponentDrawnSize = opponentSpriteSize * (framedBody?.scale ?: arrival?.renderScale ?: 1f)
                val opponentForwardX = opponentX + opponentDrawnSize *
                    (opponentFrontFraction - .5f)
                val opponentForwardY = opponentGround - opponentDrawnSize * (opponentArt?.let { art ->
                    // Place the glyph on the visible upper body. A fixed shoulder height
                    // can float above short, wide art.
                    (art.bottom - art.top) * .55f
                } ?: .49f)
                val woodlandShieldLanding = if (woodlandCharge) {
                    val limit = ((fieldWidth - shieldSize) / 2 - 2.dp).coerceAtLeast(0.dp)
                    val x = shieldCenterX(false, travelHalfWidth, playerSpriteSize, opponentForwardX)
                    DpOffset(x.coerceIn(-limit, limit), opponentForwardY)
                } else null
                val reviewedOpponentPose = framedBody?.let { body -> ReplaySendInPose(spriteOpacity = 1f, spriteScale = body.scale) }
                    ?: scene.opponentSwitchArtwork?.pose
                val entryLight = scene.opponentSendInMaterialization
                val entryEffectCenter = entryLight?.reviewedCenter?.takeIf { replacement?.landing != null }
                val entryEffectY = if (entryLight?.phase == ReplaySendInMaterializationPhase.UPPER_ORB)
                    replacement?.landing?.centerY else entryEffectCenter?.y
                val camera = cameraWindow?.takeIf { it.sourceReviewed }?.poseAt(cursor)
                val playerShieldPlacement = scene.protectShield?.takeIf { it.defendingSide == "PLAYER" }
                    ?.reviewedBounds?.let { bounds ->
                        // The source placement is measured in the viewport. Undo the camera transform
                        // so the shield can stay between the opponent and player in the world layer.
                        val scale = camera?.scale ?: 1f
                        val shiftX = camera?.horizontalTranslation(1f) ?: 0f
                        val shiftY = camera?.verticalTranslation(1f) ?: 0f
                        bounds.copy(centerX = .5f + (bounds.centerX - .5f - shiftX) / scale,
                            centerY = .5f + (bounds.centerY - .5f - shiftY) / scale,
                            width = bounds.width / scale, height = bounds.height / scale)
                    }
                val reviewedShieldCenter = playerShieldPlacement?.let {
                    DpOffset(fieldWidth * (it.centerX - .5f), fieldHeight * (it.centerY - .5f))
                }
                val closePlayerShield = scene.protectShield?.takeIf {
                    it.reviewedPlane == ReplayReviewedShieldPlane.CLOSE && playerShieldPlacement != null
                }
                val archivedFinish = scene.chargeFinishingVisual
                val nativeImpact = archivedFinish?.contactAtNanos?.let { at ->
                    (cursor - at).takeIf { it in 0 until 220_000_000L }?.let { it / 220_000_000f }
                }
                val nativeDeparture = archivedFinish?.departureVisual?.let {
                    (it.startedAtNanos until it.clearedAtNanos).takeIf { frames -> cursor in frames }
                }
                Box(Modifier.fillMaxSize().graphicsLayer {
                    camera?.let { pose ->
                        scaleX = pose.scale
                        scaleY = pose.scale
                        translationX = pose.horizontalTranslation(size.width)
                        translationY = pose.verticalTranslation(size.height)
                    }
                }) {
                    val scenery = Modifier.fillMaxSize().graphicsLayer {
                        val amount = shoulder?.amount ?: 0f
                        scaleX = 1f + amount * .08f
                        scaleY = scaleX
                        translationX = -size.width * amount * .025f
                    }
                    if (woodland != null) ReplayWoodlandCourtBackdrop(woodland, scenery)
                    else if (arena != null) ReplayArenaBackdrop(arena, scenery)
                    else ReplayArenaGround(scenery, fieldWidth, fieldHeight, neutralHalfWidth,
                        neutralPlayerSpriteSize, opponentSpriteSize)
                    val opponentLight = scene.opponentSendInMaterialization
                    val playerLight = scene.playerSendInMaterialization
                    val playerGround = woodsGround(woodlandPlayer) ?: viewport?.playerGroundY?.dp
                        ?: (24.dp + playerSpriteSize * .37f)
                    opponentLight?.takeUnless { replacement != null || it.phase == ReplaySendInMaterializationPhase.FEET_BLOOM }?.let {
                        ReplaySendInLight(it, false, opponentX, opponentGround, opponentSpriteSize)
                    }
                    playerLight?.takeUnless { it.phase == ReplaySendInMaterializationPhase.FEET_BLOOM }?.let {
                        ReplaySendInLight(it, true, -travelHalfWidth, playerGround, playerSpriteSize)
                    }
                    // Keep the far combatant behind the attack plane and the near
                    // combatant in front through both views. Opponent-side glyphs remain visible
                    // over its forward shoulder without painting over the player.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f))
                        ReplayCombatantSlot(
                            combatant = opponentArtworkCombatant,
                            cursorNanos = cursor,
                            hp = opponentHp.takeIf { opponentHpPlacement == null },
                            context = context,
                            useBackSprite = false,
                            fastAction = fastMoveBodyActions.lastOrNull { opponentArtworkMatchesState && scene.opponent != null && it.performerOnField && it.side == "OPPONENT" },
                            chargedAction = scene.chargedMoveActions.lastOrNull { opponentArtworkMatchesState && scene.opponent != null && it.performerOnField && it.side == "OPPONENT" },
                            qteMilestone = scene.qteMilestone.takeIf { opponentArtworkMatchesState && scene.opponent != null && scene.qteMilestoneSide == "OPPONENT" },
                            statChanges = scene.statChanges.filter { opponentArtworkMatchesState && scene.opponent != null && it.side == "OPPONENT" },
                            spriteSize = opponentSpriteSize,
                            onVisibleArt = { opponentDecodedArt = it },
                            hpMaxWidth = healthBarWidth,
                            modifier = Modifier.weight(1f).offset(x = -opponentSlotInset),
                            arenaSpriteY = opponentCenterY.takeIf {
                                viewport != null || shoulder != null || incomingLanding != null || arrival != null || framedBody != null
                            },
                            faintVisualInterval = scene.opponentFaintVisualInterval.takeIf { opponentArtworkMatchesState },
                            sendInPose = reviewedOpponentPose,
                            reviewedFastMoveBodyProgress = scene.reviewedFastMoveBodyProgress["OPPONENT"].takeIf { opponentArtworkMatchesState },
                            preparedArt = opponentPreparedArt,
                            drawBody = scene.opponentBodyInFrame && woodlandOpponentVisible && framing?.hideOpponentBody != true,
                            blockedCalloutGap = (fieldHeight * .004f).takeIf { "OPPONENT" in scene.blockedCalloutSides },
                        )
                    }
                    opponentLight?.takeIf { replacement == null && it.phase == ReplaySendInMaterializationPhase.FEET_BLOOM }?.let {
                        ReplaySendInLight(it, false, opponentX, opponentGround, opponentSpriteSize)
                    }
                    if (archivedFinish?.recipientSide == "OPPONENT") {
                        nativeImpact?.let { ReplayChargeContactEffect(it, opponentX, opponentCenterY, opponentSpriteSize,
                            receiver = "Opponent") }
                        if (replacement == null) nativeDeparture?.let {
                            ReplayFaintDepartureBurst(cursor, it, opponentX, opponentGround,
                                opponentSpriteSize, participant = "Opponent")
                        }
                    }
                    scene.reviewedPlayerChargeEffect?.takeIf { opponentArtworkMatchesState }?.let { hit ->
                        ReplayOutgoingChargeEffect(hit, opponentForwardX, opponentForwardY, opponentSpriteSize)
                    }
                    // Within the space between sprites, the near shield covers the projectile.
                    Box(Modifier.fillMaxSize()) {
                        scene.reviewedReceivingSlashProgress?.let { ReviewedReceivingSlash(it, camera) }
                        scene.protectShield?.takeIf {
                            it !== closePlayerShield &&
                                (it.defendingSide == "PLAYER" || ((it.reviewedBounds == null || woodlandCharge) &&
                                    opponentArtworkMatchesState && woodlandOpponentVisible))
                        }?.let { shield ->
                            val playerDefends = shield.defendingSide == "PLAYER"
                            val placement = playerShieldPlacement.takeIf { playerDefends }
                            if (placement != null) {
                                ReviewedPlayerShield(shield, placement, fieldWidth, fieldHeight,
                                    Modifier.align(AbsoluteAlignment.TopLeft).zIndex(1f))
                            } else {
                                val x = woodlandShieldLanding?.x?.takeUnless { playerDefends }
                                    ?: shieldCenterX(playerDefends, travelHalfWidth, playerSpriteSize, opponentForwardX)
                                val visibleShield = if (woodlandCharge && !playerDefends) shield.copy(reviewedBounds = null) else shield
                                ProtectShieldGraphic(visibleShield, Modifier.align(Alignment.Center)
                                    .zIndex(if (playerDefends) 1f else 0f)
                                    .offset(x, if (playerDefends) playerActionY else opponentForwardY)
                                    .graphicsLayer {
                                        translationY = if (playerDefends) playerBaselinePixels else 0f
                                    }.size(shieldSize))
                            }
                        }
                        scene.fastMoveArtworkActions.forEach { action ->
                            if (!opponentArtworkMatchesState && action.side == "OPPONENT") return@forEach
                            val fade = action.effectFade
                            if (fade != null) {
                                val playerAttacks = action.side == "PLAYER"
                                ReplayIncinerateEffect(action.side, action.progress, fade,
                                    originX = if (playerAttacks) -playerDistance + playerSpriteSize * .22f else opponentForwardX,
                                    originY = if (playerAttacks) playerCenterY - playerSpriteSize * .12f else opponentForwardY,
                                    targetX = if (playerAttacks) entryEffectCenter?.let { fieldWidth * (it.x - .5f) }
                                        ?: opponentX else -playerDistance,
                                    targetY = if (playerAttacks) entryEffectY?.let { fieldHeight * (it - .5f) }
                                        ?: (opponentGround - opponentSpriteSize * .12f)
                                        else playerGround - playerSpriteSize * .12f,
                                    targetSize = if (playerAttacks) opponentSpriteSize else playerSpriteSize)
                            } else {
                                FastMoveReplayIndicator(action, playerDistance, opponentForwardX, opponentForwardY,
                                    Modifier.align(Alignment.Center), playerCenterY = playerCenterY,
                                    playerBaselinePixels = playerBaselinePixels)
                            }
                        }
                        scene.playerSendInPose?.ballProgress?.let { flight ->
                            ReplaySendInBall(flight, true, -travelHalfWidth, playerCenterY, playerSpriteSize)
                        }
                        if (replacement?.usesMeasuredBall != true) {
                            scene.opponentSwitchArtwork?.pose?.ballProgress?.let { flight ->
                                ReplaySendInBall(flight, false, opponentX, opponentCenterY, opponentSpriteSize)
                            }
                        }
                        scene.chargedMoveActions.forEach { action ->
                            if (action.reviewedPlayerHit) return@forEach
                            if (!opponentArtworkMatchesState && action.side == "OPPONENT") return@forEach
                            val visible = if (action.side == "OPPONENT" && cursor < action.announcementAtNanos &&
                                !(action.hitsProtectShield && action.phase == ReplayChargePhase.STRIKING))
                                action.copy(moveName = null, type = null) else action
                            ChargedMoveReplayIndicator(visible, travelHalfWidth, playerSpriteSize,
                                opponentForwardX, opponentForwardY, Modifier.align(Alignment.Center),
                                playerCenterY = playerActionY, playerBaselinePixels = playerBaselinePixels,
                                reviewedShieldLanding = if (!visible.hitsProtectShield) null
                                    else if (visible.side == "PLAYER") woodlandShieldLanding else reviewedShieldCenter)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReplayCombatantSlot(
                            combatant = playerArtworkCombatant,
                            cursorNanos = cursor,
                            hp = playerHp.takeIf { playerHpPlacement == null },
                            context = context,
                            useBackSprite = true,
                            fastAction = fastMoveBodyActions.lastOrNull { playerArtworkMatchesState && scene.player != null && it.performerOnField && it.side == "PLAYER" },
                            chargedAction = scene.chargedMoveActions.lastOrNull { playerArtworkMatchesState && scene.player != null && it.performerOnField && it.side == "PLAYER" },
                            qteMilestone = scene.qteMilestone.takeIf { playerArtworkMatchesState && scene.player != null && scene.qteMilestoneSide == "PLAYER" },
                            statChanges = scene.statChanges.filter { playerArtworkMatchesState && scene.player != null && it.side == "PLAYER" },
                            spriteSize = playerSpriteSize,
                            hpMaxWidth = healthBarWidth,
                            modifier = Modifier.weight(1f).offset(x = playerSlotInset),
                            onVisibleArt = { if (playerDrawsBack) playerDecodedBack = it else playerDecodedFront = it },
                            arenaSpriteY = playerCenterY.takeIf { viewport != null || shoulder != null },
                            faintVisualInterval = scene.playerFaintVisualInterval.takeIf { playerArtworkMatchesState },
                            sendInPose = scene.playerSendInPose,
                            reviewedFastMoveBodyProgress = scene.reviewedFastMoveBodyProgress["PLAYER"],
                            preparedArt = playerPreparedArt,
                            drawBackSprite = playerDrawsBack,
                            footCorrection = playerFootCorrection,
                            drawBody = scene.playerBodyInFrame && woodlandPlayerVisible && reviewedNearArt == null,
                            blockedCalloutGap = (fieldHeight * .004f).takeIf { "PLAYER" in scene.blockedCalloutSides },
                        )
                        Box(Modifier.weight(1f))
                    }
                    if (reviewedNearBody != null && reviewedNearArt != null && playerArtworkCombatant != null) {
                        val scale = camera?.scale ?: 1f
                        val shiftX = camera?.horizontalTranslation(1f) ?: 0f
                        val shiftY = camera?.verticalTranslation(1f) ?: 0f
                        val width = fieldWidth * (reviewedNearBody.width / scale)
                        val height = fieldHeight * (reviewedNearBody.height / scale)
                        val centerX = fieldWidth * (.5f + (reviewedNearBody.centerX - .5f - shiftX) / scale)
                        val centerY = fieldHeight * (.5f + (reviewedNearBody.centerY - .5f - shiftY) / scale)
                        ReviewedStalledPlayerSprite(reviewedNearArt, reviewedNearBody, playerArtworkCombatant.displayName,
                            Modifier.align(AbsoluteAlignment.TopLeft)
                                .absoluteOffset(centerX - width / 2, centerY - height / 2)
                                .wrapContentSize(AbsoluteAlignment.TopLeft, unbounded = true)
                                .requiredSize(width, height))
                    }
                    if (closePlayerShield != null && playerShieldPlacement != null) {
                        // The reviewed close view looks across the plate at the recipient.
                        // Its translucent cells overlap the body while the HP rail stays above them.
                        ReviewedPlayerShield(closePlayerShield, playerShieldPlacement, fieldWidth, fieldHeight,
                            Modifier.align(AbsoluteAlignment.TopLeft))
                    }
                    playerLight?.takeIf { it.phase == ReplaySendInMaterializationPhase.FEET_BLOOM }?.let {
                        ReplaySendInLight(it, true, -travelHalfWidth, playerGround, playerSpriteSize)
                    }
                    (scene.playerChargeImpactProgress ?: nativeImpact.takeIf { archivedFinish?.recipientSide == "PLAYER" })
                        ?.let { progress ->
                        ReplayChargeContactEffect(progress, -travelHalfWidth, playerCenterY, playerSpriteSize)
                    }
                    scene.playerShieldImpactProgress?.let { progress ->
                        ReplayShieldImpactEffect(progress, reviewedShieldCenter?.x ?: -travelHalfWidth,
                            reviewedShieldCenter?.y ?: playerCenterY, playerSpriteSize)
                    }
                    (scene.playerFaintBurst ?: nativeDeparture.takeIf { archivedFinish?.recipientSide == "PLAYER" })
                        ?.let { interval ->
                        ReplayFaintDepartureBurst(cursor, interval, -travelHalfWidth,
                            playerCenterY + playerSpriteSize * (playerBaseBottom - .5f), playerSpriteSize)
                    }
                }
                replacement?.let { visual ->
                    if (visual.departureBloom != null) {
                        ReviewedOpponentDeparture(visual.departureBloom)
                    } else scene.opponentFaintVisualInterval?.let { interval ->
                        ReplayFaintDepartureBurst(cursor, interval.startedAtNanos until interval.clearedAtNanos,
                            opponentX, opponentCenterY + opponentSpriteSize * .37f, opponentSpriteSize, "Opponent")
                    }
                    visual.ball?.let { ReviewedOpponentSendInBall(it, scene.opponentSwitchArtwork?.pose?.ballProgress ?: 0f) }
                    scene.opponentSendInMaterialization?.let {
                        val lightCenter = visual.lightCenter ?: visual.landing?.let { ball ->
                            ReplayReplacementScreenPoint(ball.centerX, ball.centerY)
                        }
                        ReplaySendInLight(it, false, opponentX, opponentGround,
                            opponentSpriteSize, sourceCenter = lightCenter)
                    }
                    visual.hp?.let { bar ->
                        val label = "Opponent ${bar.species} HP"
                        val placement = bar.placement?.let {
                            alignedBar(it, visual.incomingHpNeutralPlacement, ordinaryBar(neutralOpponentX, false))
                        }
                        if (placement != null) ReviewedReplayHpBar(placement, bar.state, label, fieldWidth, fieldHeight,
                            "replay-reviewed-opponent-replacement-hp",
                            Modifier.align(AbsoluteAlignment.TopLeft).graphicsLayer { alpha = bar.opacity })
                        else ReplayHpBar(bar.state, label, Modifier.align(Alignment.Center)
                            .offset(opponentX, opponentCenterY - opponentSpriteSize * .52f).width(healthBarWidth)
                            .graphicsLayer { alpha = bar.opacity })
                    }
                }
                scene.reviewedShieldedOrb?.let { orb ->
                    val projected = woodlandShieldLanding?.let { landing ->
                        val action = scene.chargedMoveActions.firstOrNull { it.side == "PLAYER" && it.hitsProtectShield }
                        val flight = action?.let { ReplayChargePose.at(it, true).projectileProgress } ?: 1f
                        val x = (-travelHalfWidth + playerSpriteSize * .28f) * (1f - flight) + landing.x * flight
                        val y = (playerActionY - playerSpriteSize * .12f) * (1f - flight) + landing.y * flight
                        orb.copy(centerX = .5f + x.value / fieldWidth.value, centerY = .5f + y.value / fieldHeight.value)
                    } ?: orb
                    ReviewedShadowOrb(projected, fieldWidth, fieldHeight, Modifier.align(AbsoluteAlignment.TopLeft))
                }
                scene.protectShield?.takeIf { it.defendingSide == "OPPONENT" && !woodlandCharge }?.let { shield ->
                    shield.reviewedBounds?.takeIf { opponentArtworkMatchesState }?.let { bounds ->
                        val width = fieldWidth * bounds.width
                        val height = fieldHeight * bounds.height
                        ProtectShieldGraphic(shield, Modifier.align(AbsoluteAlignment.TopLeft)
                            .absoluteOffset(fieldWidth * bounds.centerX - width / 2, fieldHeight * bounds.centerY - height / 2)
                            .requiredSize(width, height))
                    }
                }
                // The native HP rails stay legible over the shield and projectile.
                if (playerHp != null && playerArtworkCombatant != null) {
                    playerHpPlacement?.let { placement ->
                        ReviewedReplayHpBar(placement, playerHp, "Player ${playerArtworkCombatant.displayName} HP",
                            fieldWidth, fieldHeight, "replay-reviewed-player-hp", Modifier.align(AbsoluteAlignment.TopLeft))
                    }
                }
                if (opponentHp != null && opponentArtworkCombatant != null) {
                    opponentHpPlacement?.let { placement ->
                        ReviewedReplayHpBar(placement, opponentHp, "Opponent ${opponentArtworkCombatant.displayName} HP",
                            fieldWidth, fieldHeight, "replay-reviewed-opponent-hp", Modifier.align(AbsoluteAlignment.TopLeft))
                    }
                }
                for (side in scene.blockedCalloutSides) {
                    val placement = when (side) {
                        "PLAYER" -> playerHpPlacement.takeIf { playerHp != null && playerArtworkCombatant != null }
                        else -> opponentHpPlacement.takeIf { opponentHp != null && opponentArtworkCombatant != null }
                    } ?: continue
                    ReplayBlockedCallout(side.lowercase(), Modifier.align(Alignment.TopCenter).absoluteOffset(
                        x = fieldWidth * (placement.centerX - .5f),
                        y = fieldHeight * (placement.centerY - placement.height / 2f - .004f),
                    ))
                }
                scene.reviewedQte?.let { ReplayQteTargets(it, fieldWidth, fieldHeight, Modifier.matchParentSize()) }
                scene.connectionWaitProgress?.let { progress ->
                    val diameter = fieldWidth * .063f
                    ReplayConnectionWait(progress, Modifier.align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset(fieldWidth * .081f - diameter / 2,
                            fieldHeight * .192f - diameter / 2)
                        .size(diameter))
                }
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    fun typesFor(name: String?) =
                        speciesTypes[name?.uppercase()?.filter(Char::isLetterOrDigit)].orEmpty()
                    ReplayResourceBadge(scene.playerResources, "Player", scene.playerEnergy.takeIf { playerArtworkMatchesState },
                        types = typesFor(playerTypeReference ?: scene.player?.speciesName ?: scene.heldPlayerSprite?.speciesName))
                    val opponentResources = replacement?.let { scene.opponentResources.copy(pokeBalls = it.pokeBalls) }
                        ?: scene.opponentResources
                    ReplayResourceBadge(opponentResources, "Opponent",
                        scene.opponentEnergy.takeIf { opponentArtworkMatchesState }, mirrored = true,
                        types = if (replacement != null) typesFor(replacement.badgeSpecies)
                            else opponentArtworkCombatant?.regionalForm?.types ?: typesFor(opponentArtworkCombatant?.speciesName))
                }
                val controlsOpacity = replacement?.controlsOpacity ?: 1f
                if (controlsOpacity > 0f && playerArtworkMatchesState && scene.player != null && scene.playerSendInPose == null && !scene.player.isFainted && !scene.combatEnded && scene.outcome == null && scene.trainerConcession == null &&
                    scene.visibleDecisionTimer == null && scene.chargedMoveActions.isEmpty() && scene.chargeCamera == null &&
                    !scene.chargeControlsHeld) {
                    ReplayChargeButtons(scene.playerChargedMoves, scene.playerEnergy,
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 18.dp)
                            .graphicsLayer { alpha = controlsOpacity })
                }
                scene.countdownGlyph?.let { glyph ->
                    val frame = scene.countdownFrame
                    Text(
                        text = glyph,
                        color = Color.White,
                        fontSize = if (glyph == "GO") 72.sp else 88.sp,
                        modifier = Modifier.align(Alignment.Center).graphicsLayer {
                            alpha = frame?.opacity ?: 1f
                            scaleX = frame?.scale ?: 1f
                            scaleY = scaleX
                        },
                    )
                }
                scene.visibleDecisionTimer?.let { timer ->
                    Column(Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(44.dp).background(Color(0xD0233545), CircleShape)
                            .semantics {
                                contentDescription = timer.secondsRemaining?.let { "Decision timer: $it" }
                                    ?: "Decision timer: waiting for replacement"
                                stateDescription = timer.basis
                            }, contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                                drawCircle(Color.White.copy(alpha = .25f), style = Stroke(2.dp.toPx()))
                                drawArc(Color.White, -90f, 360f * timer.remainingFraction,
                                    useCenter = false, style = Stroke(2.dp.toPx()))
                            }
                            Text(timer.secondsRemaining?.toString() ?: "…", color = Color.White, fontSize = 24.sp)
                        }
                        timer.reason?.let { reason ->
                        val caption = if (reason == "CHOOSE POKÉMON") "SWITCH IN A NEW POKÉMON" else reason
                        Text(caption, Modifier.widthIn(max = 100.dp), color = Color.White,
                            fontSize = 10.sp, textAlign = TextAlign.Center)
                    }
                    }
                }
                scene.qteMilestone?.let { milestone ->
                    Text(
                        text = milestone,
                        color = when (milestone) {
                            "NICE" -> Color.White
                            "GREAT" -> Color(0xFFFFD54F)
                            else -> Color(0xFFFF8A65)
                        },
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.Center).offset(y = (-76).dp),
                    )
                }
                val recordedResult = scene.outcome?.let(::replayOutcomeLabel)
                val resultLabel = concession?.concessionLabel ?: recordedResult
                val lifecycle = scene.lifecycleAnnouncement?.takeUnless { concession != null }
                val charge = scene.announcement?.takeUnless {
                    resultLabel != null || lifecycle?.lineSequence()?.any { line -> line == it } == true ||
                        (it == scene.blockExplanation &&
                            (("PLAYER" in scene.blockedCalloutSides && playerHp != null) ||
                                ("OPPONENT" in scene.blockedCalloutSides && opponentHp != null)))
                }
                val reviewedCaption = charge.takeIf {
                    woodlandCharge || scene.reviewedShieldedPresentation || scene.reviewedIncomingHitPresentation
                }
                reviewedCaption?.let { caption ->
                    Text(caption, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.align(Alignment.TopCenter).offset(y = fieldHeight * .18f)
                            .background(Color(0xB3233545), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp))
                }
                listOfNotNull(lifecycle, charge.takeUnless { reviewedCaption != null }).joinToString("\n")
                    .takeIf(String::isNotEmpty)?.let { announcement ->
                    Text(announcement, color = Color.White, fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = if (resultLabel == null) 12.dp else 60.dp)
                            .background(Color(0xCC233545), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp))
                }
                scene.reviewedShieldChoiceCount?.let { available ->
                    ReplayShieldChoice(available, Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = fieldHeight * .055f), includesIncoming = scene.shieldChoiceIncludesIncoming)
                }
                scene.reviewedReplacementChoices?.let { choices ->
                    ReplayReplacementPicker(choices, Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = fieldHeight * .035f))
                }
                resultLabel?.let { label ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .background(Color(0xE6102418))
                            .border(2.dp, TerminalGreen)
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, color = Color.White, fontSize = if (concession == null) 40.sp else 22.sp,
                                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            if (concession != null) {
                                Text(replayConcessionProvenance(scene), color = Color.White, fontSize = 14.sp)
                                val expected = if (concession == ReplayCorrectionSide.OPPONENT) "YOU WIN" else "GOOD EFFORT"
                                if (recordedResult != null && recordedResult != expected) {
                                    Text("Recorded result · $recordedResult", color = Color.White, fontSize = 14.sp)
                                }
                            } else scene.likelyFinisher?.let { ReplayLikelyFinishNote(it) }
                        }
                    }
                }
            }
            if (result != null) Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = result.fadeAlpha))
                .semantics { contentDescription = "Battlefield fading" })
        }
    }
}

@Composable
private fun ReviewedPlayerShield(
    shield: ReplayProtectShield,
    bounds: ReplayReviewedShieldBounds,
    fieldWidth: Dp,
    fieldHeight: Dp,
    modifier: Modifier,
) {
    val width = fieldWidth * bounds.width
    val height = fieldHeight * bounds.height
    ProtectShieldGraphic(shield, modifier
        .absoluteOffset(fieldWidth * bounds.centerX - width / 2, fieldHeight * bounds.centerY - height / 2)
        .wrapContentSize(AbsoluteAlignment.TopLeft, unbounded = true)
        .requiredSize(width, height)
        .testTag("replay-reviewed-player-shield"))
}

@Composable
private fun reviewedPlayerBodyArt(context: Context, combatant: ReplayCombatant, back: Boolean): ReplaySpriteArt? {
    val key = combatant.spriteArtKey(back) ?: return null
    val result by produceState<Pair<ReplaySpriteArtKey, ReplaySpriteArt?>>(key to null, key) {
        val appearances: Pair<List<ReplayCombatant>, List<ReplayCombatant>> =
            (if (back) listOf(combatant) else emptyList()) to emptyList()
        val front = if (back) emptyList() else listOf(combatant)
        value = key to prepareReplaySpriteArt(context, appearances, front)[key]
    }
    return result.second.takeIf { result.first == key }
}

@Composable
private fun ReviewedStalledPlayerSprite(
    art: ReplaySpriteArt,
    pose: ReplayStalledPlayerBodyFrame,
    name: String,
    modifier: Modifier,
) {
    Canvas(modifier.testTag("replay-reviewed-player-body").semantics { contentDescription = name }) {
        val bounds = art.bounds
        val squareWidth = size.width / (bounds.right - bounds.left)
        val squareHeight = size.height / (bounds.bottom - bounds.top)
        // Fit the opaque artwork to the native viewport envelope. Transparent margins and
        // the camera's parent transform must not shrink or shift the measured body.
        val longestEdge = maxOf(art.image.width, art.image.height).toFloat()
        val imageWidth = squareWidth * art.image.width / longestEdge
        val imageHeight = squareHeight * art.image.height / longestEdge
        val artCenter = Offset((bounds.left + bounds.right - 1f) * squareWidth / 2f,
            (bounds.top + bounds.bottom - 1f) * squareHeight / 2f)
        val topLeft = center - artCenter - Offset(imageWidth / 2f, imageHeight / 2f)
        rotate(pose.rotationDegrees, center) {
            drawImage(art.image, dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                dstSize = IntSize(imageWidth.roundToInt().coerceAtLeast(1), imageHeight.roundToInt().coerceAtLeast(1)))
        }
    }
}

@Composable
private fun ReplayConnectionWait(progress: Float, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "Waiting for the battle to reconnect" }) {
        val inset = size.minDimension * .13f
        val extent = Size(size.width - inset * 2, size.height - inset * 2)
        val ring = Stroke(size.minDimension * .085f, cap = StrokeCap.Round)
        val angle = progress * 2_160f
        drawCircle(Color(0x4D192B3A))
        drawArc(Color(0xAABCD8EA), angle, 88f, false, Offset(inset, inset), extent, style = ring)
        drawArc(Color(0xDCF5FBFF), angle + 125f, 58f, false, Offset(inset, inset), extent, style = ring)
        drawArc(Color(0x66B1CADD), angle + 230f, 60f, false, Offset(inset, inset), extent, style = ring)
    }
}

@Composable
private fun ReviewedReceivingSlash(progress: Float, camera: ReplayChargeCameraPose?) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Aerial Ace diagonal strike" }) {
        // Recordings describe the slash in viewport coordinates. Convert its endpoints back
        // to the battle layer so camera motion leaves it under the reviewed shield.
        fun point(x: Float, y: Float): Offset {
            val scale = camera?.scale ?: 1f
            val dx = camera?.horizontalTranslation(size.width) ?: 0f
            val dy = camera?.verticalTranslation(size.height) ?: 0f
            return center + Offset((size.width * (x - .5f) - dx) / scale,
                (size.height * (y - .5f) - dy) / scale)
        }
        val drift = progress * .56f
        val opacity = 1f - .64f * progress
        for (index in 0..2) {
            val x = -.16f + drift + index * .087f
            val start = point(x, .12f)
            val end = point(x + .73f, .72f - index * .025f)
            drawLine(Color(0xA0141017).copy(alpha = .76f * opacity), start, end,
                size.width * (if (index == 1) .012f else .005f))
            if (index == 1) drawLine(Color(0xFFE96379).copy(alpha = .68f * opacity), start, end,
                size.width * .004f)
        }
    }
}

@Composable
private fun ReplayResultVisual(
    visual: ReplayResultVisualFrame,
    scene: ReplayScene,
    arena: ReplayArenaChoice?,
    concession: ReplayCorrectionSide?,
) {
    if (visual.phase == ReplayResultVisualPhase.BLACKOUT) {
        Box(Modifier.fillMaxSize().background(Color.Black)
            .semantics { contentDescription = "Battlefield blackout" })
        return
    }

    Box(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF163721))
        .semantics { contentDescription = "Result field" }, contentAlignment = Alignment.Center) {
        // Reframe the arena art for the result while hiding the combatants,
        // battle HUD, and transient battle effects.
        if (arena != null) ReplayArenaBackdrop(arena, Modifier.fillMaxSize().graphicsLayer {
            scaleX = 1.5f
            scaleY = 1.5f
            translationY = size.height * .14f
        })
        if (visual.shadeAlpha > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = visual.shadeAlpha)))
        visual.reward?.let { ReplayResultReward(it) }
        visual.caption?.let { caption ->
            Column(Modifier.graphicsLayer { alpha = visual.captionAlpha }, horizontalAlignment = Alignment.CenterHorizontally) {
                if (visual.reviewedCaptionLines.isEmpty()) {
                    Text(caption, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.background(Color.Black.copy(alpha = .56f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp))
                } else {
                    val shadow = with(LocalDensity.current) {
                        Shadow(Color.Black.copy(alpha = .85f), Offset(0f, 1.dp.toPx()), 3.dp.toPx())
                    }
                    visual.reviewedCaptionLines.forEach { line ->
                        Text(line, color = Color.White, fontSize = 34.sp, lineHeight = 37.sp,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                            style = TextStyle(shadow = shadow))
                    }
                }
                if (concession != null) {
                    Text("${concession.concessionLabel} · ${replayConcessionProvenance(scene)}",
                        color = Color.White, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.background(Color.Black.copy(alpha = .56f)).padding(6.dp))
                } else scene.likelyFinisher?.let { ReplayLikelyFinishNote(it) }
            }
        }
    }
}

@Composable
private fun ReplayLikelyFinishNote(guess: com.example.overdex.battle.replay.ReplayLikelyFinisher) {
    Column(Modifier.testTag("replay-likely-finisher")
        .background(Color.Black.copy(alpha = .66f), RoundedCornerShape(4.dp))
        .padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(guess.label, color = Color(0xFFFFDF95), fontSize = 14.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Text(guess.qualification, color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ReplayResultReward(reward: ReplayResultRewardFrame) {
    val medal = reward.kind == ReplayResultRewardKind.LEAGUE_MEDAL
    val description = if (medal) "League medal reward" else "Fast TM reward"
    val light = if (medal) Color(0xFFB5E9DB) else Color(0xFFFFDA82)
    val value = reward.value?.let { amount ->
        remember(amount) { java.text.NumberFormat.getIntegerInstance(Locale.US).format(amount) }
    }
    Column(Modifier.graphicsLayer { alpha = reward.alpha }, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(164.dp).semantics { contentDescription = description }) {
            val span = size.minDimension
            val radius = span * .34f
            drawCircle(Color(0xEE142F2B), radius)
            drawCircle(light, radius, style = Stroke(span * .024f))
            drawCircle(light.copy(alpha = .48f), radius * .84f, style = Stroke(span * .013f))
            if (medal) {
                drawCircle(light, span * .12f, style = Stroke(span * .018f))
                for (direction in 0..3) {
                    rotate(direction * 90f) {
                        drawLine(light, center + Offset(0f, -span * .16f), center + Offset(0f, -span * .24f),
                            strokeWidth = span * .026f, cap = StrokeCap.Round)
                    }
                }
                drawCircle(light, span * .032f)
            } else {
                val edge = span * .16f
                val step = span * .075f
                for (band in -1..1) {
                    val down = band * step
                    drawLine(light, center + Offset(-edge, down + step), center + Offset(edge, down - step),
                        strokeWidth = span * .022f, cap = StrokeCap.Round)
                }
            }
            reward.pulseProgress?.let { progress ->
                for (delay in listOf(0f, .28f)) {
                    val phase = (progress - delay) / (1f - delay)
                    if (phase in 0f..1f) {
                        drawCircle(light.copy(alpha = .72f * (1f - phase)), radius + span * .14f * phase,
                            style = Stroke(span * .009f))
                    }
                }
            }
        }
        // Preserve the emblem center when the numeric readout appears later.
        Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) {
            val label = if (medal) value else "Fast TM"
            if (label != null) Text(label, color = light, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(Color(0xDD142F2B), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp))
        }
    }
}

private fun replayConcessionProvenance(scene: ReplayScene): String = when {
    scene.trainerConcession != null -> "Trainer entry"
    scene.reviewedConcession != null -> "Reviewed recording"
    scene.likelyConcession != null -> "Likely · saved evidence"
    else -> "Inferred from saved evidence"
}

@Composable
private fun ReplayShieldChoice(available: Int, modifier: Modifier = Modifier, includesIncoming: Boolean = false) {
    Column(
        modifier.testTag("replay-shield-choice").background(Color(0xE0242940), RoundedCornerShape(12.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (includesIncoming) {
            Text("Attack incoming!", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Text("Use a Protect Shield?", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
        Text("×$available", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF1B6FA))
        Text("Not now", fontSize = 13.sp, color = Color(0xFFCAD2DD))
    }
}

@Composable
private fun ReplayReplacementPicker(choices: List<String>, modifier: Modifier = Modifier) {
    Column(
        modifier.testTag("replay-player-replacement").background(Color(0xED18283A), RoundedCornerShape(12.dp))
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Choose a Pokémon", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
        if (choices.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { name ->
                Text(name, modifier = Modifier.background(Color(0xFF354C60), RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp), fontSize = 14.sp,
                    color = Color.White, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ReplayChargeContactEffect(progress: Float, x: Dp, y: Dp, spriteSize: Dp, receiver: String = "Player") {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$receiver charged move impact" }) {
        val point = center + Offset(x.toPx(), y.toPx())
        val unit = spriteSize.toPx()
        val glow = 1f - progress
        drawCircle(Color(0xFFCAF3FF).copy(alpha = .44f * glow), unit * (.16f + .26f * progress), point)
        drawCircle(Color.White.copy(alpha = .85f * glow), unit * (.09f + .15f * progress), point,
            style = Stroke(unit * .023f * glow))
        drawCircle(Color.White.copy(alpha = .7f * glow * glow), unit * .055f * glow, point)
    }
}

@Composable
private fun ReplayShieldImpactEffect(progress: Float, x: Dp, y: Dp, spriteSize: Dp) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Charged move splash on Protect Shield" }) {
        val unit = spriteSize.toPx()
        val landing = center + Offset(x.toPx(), y.toPx() + unit * .2f)
        val opacity = (progress * 8f).coerceAtMost(1f) * (1f - progress)
        val spread = unit * (.25f + .4f * progress)
        drawOval(Color(0xFF83D9F8).copy(alpha = opacity * .36f), landing - Offset(spread, spread * .28f),
            Size(spread * 2f, spread * .56f))
        repeat(11) { index ->
            val angle = (index - 5) * .23f
            val reach = spread * (.55f + index % 3 * .18f)
            val tip = landing + Offset(sin(angle) * reach, -cos(angle) * reach * (1f - .42f * progress))
            drawLine(Color(0xFFD6F6FF).copy(alpha = opacity * .72f), landing, tip, unit * .016f)
            drawCircle(Color(0xFFBDEEFF).copy(alpha = opacity), unit * (.015f + index % 3 * .007f), tip)
        }
    }
}

@Composable
private fun ReviewedShadowOrb(orb: ReplayReviewedChargeOrb, width: Dp, height: Dp, modifier: Modifier) {
    val diameter = width * orb.diameter
    val half = diameter / 2
    Canvas(modifier.absoluteOffset(width * orb.centerX - half, height * orb.centerY - half)
        .requiredSize(diameter)
        .semantics { contentDescription = "Shadow Ball projectile" }) {
        val radius = size.minDimension * .5f
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color(0xFFDD8BBC), .22f to Color(0xFF542694),
                .72f to Color(0xFF221049), .90f to Color(0xFF100917),
                1f to Color(0xFF8E56C5), center = center, radius = radius,
            ),
            radius = radius,
            alpha = orb.opacity,
        )
    }
}

@Composable
private fun ReplayOutgoingChargeEffect(hit: ReplayPlayerChargeEffect, x: Dp, y: Dp, spriteSize: Dp) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "${hit.moveName} on opponent" }) {
        val contact = hit.contactProgress
        val target = center + Offset(x.toPx(), y.toPx())
        val span = spriteSize.toPx()
        val movement = hit.progress - 1f + (contact ?: 0f) * .6f
        val opacity = 1f - (contact ?: 0f)
        val tint = hit.type?.color ?: Color(0xFFA9D8D0)
        for (index in 0 until 3) {
            val point = target + Offset(span * (movement * .85f + index * .10f),
                span * (.14f - index * .15f - movement * .20f))
            val tail = point + Offset(-span * (.36f - index * .065f), span * .22f)
            drawLine(tint.copy(alpha = .75f * opacity), tail, point, span * .065f, cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = .9f * opacity), tail, point, span * .023f, cap = StrokeCap.Round)
        }
        if (contact != null) {
            drawCircle(Color.White.copy(alpha = .65f * opacity * opacity), span * (.06f + contact * .14f), target)
        }
    }
}

@Composable
private fun ReplayFaintDepartureBurst(
    cursor: Long, interval: LongRange, x: Dp, y: Dp, spriteSize: Dp, participant: String = "Player",
) {
    val progress = ((cursor - interval.first).toDouble() / (interval.last + 1 - interval.first)).toFloat().coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "$participant faint departure" }) {
        val origin = center + Offset(x.toPx(), y.toPx())
        val unit = spriteSize.toPx()
        for (particle in 0 until 12) {
            val angle = particle * (Math.PI * 2 / 12)
            val growth = progress * (.27f + (particle % 4) * .10f) * unit
            val point = origin + Offset(kotlin.math.cos(angle).toFloat() * growth,
                sin(angle).toFloat() * growth - progress * .18f * unit)
            val alpha = (1f - progress) * (.48f + (particle % 3) * .15f)
            val radius = unit * (.027f + (particle % 3) * .007f) * (1f - progress * .68f)
            drawCircle(Color(0xFFCEF5FF).copy(alpha = alpha * .25f), radius * 1.8f, point)
            drawCircle(Color.White.copy(alpha = alpha), radius, point)
        }
    }
}

/** Replays accepted QTE vibration testimony only while the archive is playing forward. */
private class ReplayHaptics(context: Context) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun play(pulseCount: Int) {
        val pulses = pulseCount.coerceIn(1, 4)
        val timings = LongArray(pulses * 2) { index -> if (index % 2 == 0) 0L else 36L }
        for (index in 2 until timings.size step 2) timings[index] = 54L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createWaveform(timings, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(timings, -1)
        }
    }

    fun release() {
        vibrator?.cancel()
    }
}

private fun energyLedger(state: com.example.overdex.battle.replay.ReplayEnergyState?): String =
    state?.let { "~${it.balanceLabel}/100" } ?: "—"

private fun replayOutcomeLabel(outcome: String): String = when (
    outcome.uppercase().filter(Char::isLetterOrDigit)
) {
    "WIN", "WON", "VICTORY", "PLAYERWIN" -> "YOU WIN"
    "LOSS", "LOSE", "DEFEAT", "OPPONENTWIN" -> "GOOD EFFORT"
    "TIE", "DRAW" -> "TIE"
    else -> outcome.replace('_', ' ').uppercase()
}

// Both attacks cross the same depth planes. Scale the drawing, not its layout
// or landing point, so the icon still meets the recipient (or shield).
private fun replayProjectileDepthScale(player: Boolean, flight: Float): Float {
    val farFraction = if (player) flight else 1f - flight
    return 1f - 0.30f * farFraction.coerceIn(0f, 1f)
}

@Composable
private fun FastMoveReplayIndicator(
    action: ReplayFastMoveAction,
    travelHalfWidth: androidx.compose.ui.unit.Dp,
    opponentForwardX: androidx.compose.ui.unit.Dp,
    opponentForwardY: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    playerOffsetPixels: Float = 0f,
    opponentOffsetPixels: Float = 0f,
    playerCenterY: Dp = 24.dp,
    playerBaselinePixels: Float = 25f,
) {
    val progress = action.progress.coerceIn(0f, 1f)
    val player = action.side == "PLAYER"
    val originX = if (player) -travelHalfWidth else opponentForwardX
    val targetX = if (player) opponentForwardX else -travelHalfWidth
    val originY = if (player) playerCenterY else opponentForwardY
    val targetY = if (player) opponentForwardY else playerCenterY
    val indicatorColor = action.type?.color ?: Color(0xFF88AFA0)
    Box(
        modifier = modifier
            .offset(x = originX * (1f - progress) + targetX * progress,
                y = originY * (1f - progress) + targetY * progress)
            .graphicsLayer {
                // Finish at the recipient's actual sprite plane, including the
                // player's lower rear-view placement, rather than above its head.
                translationY = playerBaselinePixels * if (player) 1f - progress else progress
                translationX = if (player) playerOffsetPixels * (1f - progress) + opponentOffsetPixels * progress
                    else opponentOffsetPixels * (1f - progress) + playerOffsetPixels * progress
                val depth = replayProjectileDepthScale(player, progress)
                scaleX = depth
                scaleY = depth
            }
            .size(34.dp)
            .background(indicatorColor.copy(alpha = 0.18f), CircleShape)
            .border(1.dp, indicatorColor, CircleShape)
            .semantics {
                contentDescription = "${action.side} ${action.moveName ?: "Fast Move"} projectile"
                stateDescription = if (action.progress >= 1f) "Impact" else "In flight"
            },
        contentAlignment = Alignment.Center
    ) {
        action.type?.let { type ->
            PokemonTypeIcon(type, style = TypeIconStyle.OVERDEX, modifier = Modifier.size(26.dp))
        } ?: Box(
            Modifier
                .size(12.dp)
                .border(1.dp, indicatorColor, CircleShape)
        )
    }
}

private enum class ReplayLcdSection(val id: String, val title: String) {
    Settings("settings", "Playback settings"),
    Legend("legend", "Legend"),
    Corrections("corrections", "Trainer corrections"),
    Clips("clips", "Clips"),
    Details("details", "Match details"),
}

private data class ReplayLcdAction(
    val id: String,
    val label: String,
    val description: String? = null,
    val enabled: Boolean = true,
    val selected: Boolean? = null,
    val run: () -> Unit,
)

@Composable
private fun ReplayLcdActionRow(
    actions: List<ReplayLcdAction>,
    stacked: Boolean,
    content: @Composable (ReplayLcdAction, Modifier) -> Unit,
) {
    if (stacked) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            actions.forEach { content(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            actions.forEach { content(it, Modifier.weight(1f)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplayLcdTimeline(
    cursor: Long,
    start: Long,
    duration: Long,
    playing: Boolean,
    markers: List<ReplayEventMarker>,
    goFraction: Float?,
    scrubBy: (Long) -> Unit,
    onScrubFinished: () -> Unit,
    reviewedGoAtNanos: Long?,
) {
    val scrub by rememberUpdatedState(scrubBy)
    val finish by rememberUpdatedState(onScrubFinished)
    val elapsed = (cursor - start).coerceIn(0L, duration)
    val currentElapsed by rememberUpdatedState(elapsed)
    val fraction = (elapsed.toDouble() / duration).toFloat()
    Column(Modifier.fillMaxWidth().semantics {
        contentDescription = "Replay timeline"
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        setProgress { progress ->
            scrubBy((duration * progress.coerceIn(0f, 1f)).toLong() - elapsed)
            onScrubFinished()
            true
        }
    }.pointerInput(duration) {
        detectHorizontalDragGestures(onDragEnd = { finish() }, onDragCancel = { finish() }) { change, delta ->
            change.consume()
            scrub((duration * delta / size.width.coerceAtLeast(1)).toLong())
        }
    }.pointerInput(duration) {
        detectTapGestures { offset ->
            val target = (duration * (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)).toLong()
            scrub(target - currentElapsed)
            finish()
        }
    }, verticalArrangement = Arrangement.Center) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            val go = reviewedGoAtNanos
            val clock = if (go == null || cursor < go) "${formatReplayTime(elapsed)} / ${formatReplayTime(duration)}"
                else "GO+${formatReplayTime(cursor - go)} / ${formatReplayTime(start + duration - go)}"
            ReplayLcdText(clock, heading = true)
            ReplayLcdText(if (playing) "Playing" else "Paused")
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(9.dp)) {
            androidx.compose.material3.LinearProgressIndicator(progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.Center), color = TerminalGreen)
            ReplayEventMarkerStrip(markers, start, start + duration, Modifier.fillMaxSize())
            goFraction?.let {
                ReplayMatchStartTick(Modifier.offset(x = (maxWidth - 3.dp) * it).size(3.dp, 9.dp))
            }
        }
    }
}

private const val SCRUB_STEP_NANOS = 1_000_000_000L
private const val LCD_SCRUB_WIDTH_PX = 600f
private val ReplayCombatantSlotHeight = 150.dp
private val ReplayHpBarWidth = 132.dp
private val ReplayHpBarHeight = 11.dp

private fun replayHpBarTop(player: Boolean) = if (player) 4.dp else (-20).dp

internal fun formatReplayTime(nanos: Long): String {
    val deciseconds = (nanos / 100_000_000L).coerceAtLeast(0L)
    val minutes = deciseconds / 600L
    val seconds = (deciseconds % 600L) / 10L
    return "%02d:%02d.%d".format(minutes, seconds, deciseconds % 10L)
}

@Composable
internal fun ReplayCombatantSlot(
    combatant: ReplayCombatant?,
    cursorNanos: Long,
    hp: ReplayHpState?,
    context: android.content.Context,
    useBackSprite: Boolean,
    fastAction: ReplayFastMoveAction?,
    chargedAction: ReplayChargedMoveAction?,
    qteMilestone: String?,
    spriteSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    statChanges: List<com.example.overdex.battle.replay.ReplayStatChangeAction> = emptyList(),
    hpMaxWidth: androidx.compose.ui.unit.Dp = 132.dp,
    onVisibleArt: (ReplaySpriteVisibleBounds) -> Unit = {},
    arenaSpriteY: Dp? = null,
    faintVisualInterval: ReplayFaintVisualInterval? = null,
    sendInPose: ReplaySendInPose? = null,
    reviewedFastMoveBodyProgress: Float? = null,
    preparedArt: ReplaySpriteArt? = null,
    drawBackSprite: Boolean = useBackSprite,
    footCorrection: Dp = 0.dp,
    drawBody: Boolean = true,
    blockedCalloutGap: Dp? = null,
) {
    val endPose = if (sendInPose == null) ReplayCombatantEndPose.at(combatant, cursorNanos, useBackSprite, faintVisualInterval) else null
    val inactive = endPose != null
    val departure = sendInPose?.departureProgress
    val transitionOpacity = departure?.let { 1f - it } ?: sendInPose?.spriteOpacity ?: 1f
    val transitionScale = departure?.let { 1f - .9f * it } ?: sendInPose?.spriteScale ?: 1f
    Box(
        modifier = modifier.height(ReplayCombatantSlotHeight),
        contentAlignment = Alignment.Center
    ) {
        combatant?.speciesId?.takeIf { drawBody && (faintVisualInterval == null || endPose?.opacity != 0f) }?.let { speciesId ->
            var decodedBounds by remember(speciesId, combatant.referenceName, drawBackSprite) {
                mutableStateOf<ReplaySpriteVisibleBounds?>(null)
            }
            val bounds = preparedArt?.bounds ?: decodedBounds
            val description = when {
                transitionOpacity == 0f -> null
                combatant.isFainted -> "${combatant.displayName}, fainted"
                inactive && faintVisualInterval == null -> "${combatant.displayName}, defeated"
                else -> combatant.displayName
            }
            val imageModifier = Modifier
                .requiredSize(spriteSize)
                // Pokémon GO places the player's combatant
                // lower in the field. A small downward offset aligns its
                // head with the opponent while preserving the left/right
                // battle orientation.
                .offset(y = (arenaSpriteY ?: if (useBackSprite) 24.dp else 0.dp) + footCorrection)
                .graphicsLayer {
                    // Correct Turtonator's authored orientation for both views.
                    // In a close front shot its head points left, as in the recording.
                    val scale = transitionScale * (endPose?.scale ?: 1f)
                    scaleX = if (speciesId == 776) -scale else scale
                    scaleY = scale
                    // Fit artwork can contain transparent top padding and letterboxing.
                    transformOrigin = if (sendInPose != null || faintVisualInterval?.contraction == true)
                        TransformOrigin(.5f, bounds?.bottom ?: 1f)
                        else if (inactive) TransformOrigin.Center
                        else TransformOrigin(0.5f, bounds?.top ?: 0f)
                    // Keep fading on the transformed layer so a separate
                    // opacity layer cannot clip the falling sprite.
                    alpha = endPose?.opacity ?: transitionOpacity
                    // Cursor-driven pixels: pausing and scrubbing preserve the pose.
                    val attackOffset = chargedAction?.let { ReplayChargePose.at(it, useBackSprite).risePixels }
                        ?: reviewedFastMoveBodyProgress?.let { -6f * it }
                        ?: fastAction?.let {
                            // Keep the short, sharp sprite bounce while the
                            // complete attack cycle uses its reference duration.
                            it.progress * it.durationNanos / (450_000_000L * REPLAY_BOB_DURATION_FRACTION)
                        }
                        ?.coerceIn(0f, 1f)
                        ?.let { quickProgress ->
                            val amplitudePixels = if (useBackSprite) 16f else 8f
                            if (quickProgress <= FAST_MOVE_RISE_FRACTION) {
                                val rise = quickProgress / FAST_MOVE_RISE_FRACTION
                                -amplitudePixels * sin(rise * Math.PI / 2.0).toFloat()
                            } else {
                                val drop = (quickProgress - FAST_MOVE_RISE_FRACTION) /
                                    (1f - FAST_MOVE_RISE_FRACTION)
                                -amplitudePixels * (1f - drop).pow(3)
                            }
                        }
                        ?: 0f
                    // Fine positioning uses physical pixels, independent of display density.
                    val reviewedLunge = (reviewedFastMoveBodyProgress ?: 0f) * size.width *
                        if (useBackSprite) .045f else -.045f
                    translationX = (endPose?.shakePixels ?: 0f) + (endPose?.withdrawalPixels ?: 0f) + reviewedLunge
                    rotationZ = endPose?.rotationDegrees ?: 0f
                    translationY = (if (inactive) endPose?.dropPixels ?: 0f else attackOffset) +
                        if (useBackSprite && arenaSpriteY == null) 25f else 0f
                }
            val tint = if (inactive) {
                ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(endPose?.saturation ?: 1f) })
            } else null
            if (preparedArt != null) {
                Image(preparedArt.image, description, imageModifier, contentScale = ContentScale.Fit, colorFilter = tint)
            } else {
                val request = remember(context, speciesId, combatant.referenceName, drawBackSprite) {
                    val url = LocalSpriteProvider(context.assets).getReplaySpriteUrl(speciesId, combatant.referenceName, drawBackSprite)
                    replaySpriteRequest(context, url)
                }
                AsyncImage(
                    model = request,
                    onSuccess = { state ->
                        val art = (state.result.drawable as? BitmapDrawable)?.bitmap
                            ?.let(::replaySpriteVisibleBounds) ?: ReplaySpriteVisibleBounds(0f, 0f, 1f, 1f)
                        decodedBounds = art
                        onVisibleArt(art)
                    },
                    contentDescription = description,
                    modifier = imageModifier,
                    contentScale = ContentScale.Fit,
                    colorFilter = tint,
                )
            }
        }
        if (combatant != null && hp != null) {
            val hpTop = replayHpBarTop(useBackSprite)
            ReplayHpBar(
                hp,
                "${if (useBackSprite) "Player" else "Opponent"} ${combatant.displayName} HP",
                Modifier.align(Alignment.TopCenter).offset(y = hpTop).widthIn(max = hpMaxWidth),
            )
            blockedCalloutGap?.let { gap ->
                ReplayBlockedCallout(if (useBackSprite) "player" else "opponent",
                    Modifier.align(Alignment.TopCenter).offset(y = hpTop - gap))
            }
        }
        if (combatant != null) {
            Column(Modifier.align(Alignment.TopCenter).offset(y = if (useBackSprite) 20.dp else (-4).dp)) {
                statChanges.forEach { change ->
                    val color = if (change.direction > 0) Color(0xFF9AFFCC) else Color(0xFFFFB27C)
                    Column(Modifier.graphicsLayer {
                            translationY = -change.direction * change.progress * 24f
                            alpha = ((1f - change.progress) * 3f).coerceIn(0f, 1f)
                        }.background(Color(0xD0163721), RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Text(change.label, color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        change.moveName?.let { move -> Text(move, color = color, fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChargedMoveReplayIndicator(
    action: ReplayChargedMoveAction,
    travelHalfWidth: androidx.compose.ui.unit.Dp,
    playerSpriteSize: androidx.compose.ui.unit.Dp,
    opponentForwardX: androidx.compose.ui.unit.Dp,
    opponentForwardY: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    performerOffsetPixels: Float = 0f,
    recipientOffsetPixels: Float = 0f,
    playerCenterY: Dp = 24.dp,
    playerBaselinePixels: Float = 25f,
    reviewedShieldLanding: DpOffset? = null,
) {
    if (!action.projectileInFrame) return
    val player = action.side == "PLAYER"
    val attributed = action.side == "PLAYER" || action.side == "OPPONENT"
    val pose = ReplayChargePose.at(action, player)
    if (action.reviewedReceivingRise != null && pose.iconAlpha == 0f) return
    val flight = pose.projectileProgress
    // The opponent's front shoulder is both its launch point and the player's
    // landing point. Its glyph is drawn above that sprite on the attack plane.
    val originX = if (player) -travelHalfWidth + playerSpriteSize * 0.28f else opponentForwardX
    val targetX = reviewedShieldLanding?.x
        ?: if (action.hitsProtectShield) shieldCenterX(!player, travelHalfWidth, playerSpriteSize, opponentForwardX)
        else if (player) opponentForwardX else -travelHalfWidth
    val originY = if (player) playerCenterY - playerSpriteSize * 0.12f else opponentForwardY
    val targetY = reviewedShieldLanding?.y ?: if (player) opponentForwardY else playerCenterY
    val color = action.type?.color ?: Color(0xFF88AFA0)
    Box(modifier
        .offset(x = if (attributed) originX * (1f - flight) + targetX * flight else 0.dp,
            y = if (attributed) originY * (1f - flight) + targetY * flight else 0.dp)
        .graphicsLayer {
            translationY = if (attributed) {
                (pose.projectileRisePixels + if (player) playerBaselinePixels else 0f) * (1f - flight) +
                    (if (player || reviewedShieldLanding != null) 0f else playerBaselinePixels) * flight -
                    18f * sin(flight * Math.PI).toFloat()
            } else 0f
            translationX = if (attributed) performerOffsetPixels * (1f - flight) + recipientOffsetPixels * flight else 0f
            alpha = if (action.hitsProtectShield) pose.iconAlpha * ((1f - flight) * 10f).coerceIn(0f, 1f)
                else pose.iconAlpha
            val depth = if (attributed) replayProjectileDepthScale(player, flight) else 1f
            scaleX = pose.iconScale * depth
            scaleY = pose.iconScale * depth
        }
        .size(54.dp)
        .semantics(mergeDescendants = true) {
            contentDescription = if (flight > 0f) "Charged move projectile" else "Charging move"
            stateDescription = "${action.side}: ${action.moveName ?: "Move unconfirmed"}; " +
                "${action.type?.name ?: "type unconfirmed"}; QTE level ${action.qteLevel}"
        }, contentAlignment = Alignment.Center) {
        if (action.type != null) {
            PokemonTypeIcon(action.type, modifier = Modifier.fillMaxSize(), style = TypeIconStyle.OVERDEX)
        } else {
            // Missing identity never borrows the combatant's own type.
            Box(Modifier.size(42.dp).border(2.dp, color, CircleShape))
        }
    }
}

@Composable
private fun ReviewedReplayHpBar(
    placement: ReplayReviewedHpPlacement,
    hp: ReplayHpState,
    label: String,
    viewportWidth: Dp,
    viewportHeight: Dp,
    tag: String,
    modifier: Modifier,
) {
    val width = viewportWidth * placement.width
    val height = viewportHeight * placement.height
    val left = viewportWidth * placement.centerX - width / 2
    val top = viewportHeight * placement.centerY - height / 2
    ReplayHpBar(hp, label, modifier.absoluteOffset(x = left, y = top).requiredSize(width, height).testTag(tag),
        scaleChromeToHeight = true)
}

@Composable
private fun ReplayBlockedCallout(side: String, modifier: Modifier) {
    Text("BLOCKED!", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.graphicsLayer { translationY = -size.height }.testTag("replay-blocked-$side"))
}

@Composable
internal fun ReplayHpBar(
    hp: ReplayHpState,
    label: String,
    modifier: Modifier = Modifier,
    scaleChromeToHeight: Boolean = false,
) {
    // Display the existing per-Pokémon reconstructed bar continuously. Freshness
    // remains separate evidence and must not turn this display into a survival veto.
    val fraction = hp.filledFraction
    val lastSeen = fraction != null && !hp.currentHpConfirmed && !hp.assumedInitialFull && fraction != 0f
    val fillColor = when {
        fraction == null -> Color.Transparent
        hp.reviewedFillColor == "RED" -> Color(0xFFEF5350)
        hp.reviewedFillColor == "YELLOW" -> Color(0xFFFFDF4F)
        hp.reviewedFillColor == "GREEN" -> Color(0xFF00DFAC)
        fraction <= 0.2f -> Color(0xFFEF5350)
        fraction <= 0.5f -> Color(0xFFFFDF4F)
        else -> Color(0xFF00DFAC)
    }
    val orange = Color(0xFFFFA000)
    Box(modifier.width(ReplayHpBarWidth).height(ReplayHpBarHeight).semantics {
        contentDescription = label
        stateDescription = if (hp.assumedInitialFull) "Full HP assumed on first entry"
            else if (hp.estimatedBetweenMeasurements && fraction != null) "Estimated ${(fraction * 100).toInt()} percent between HP readings"
            else if (lastSeen) "Earlier reading ${(fraction!! * 100).toInt()} percent. Current HP unknown"
            else if (hp.remainingHpUnresolvedAfterImpact || fraction == null && hp.damageTrailFraction != null)
                "Damage color observed. Remaining HP unknown"
            else fraction?.let { "${(it * 100).toInt()} percent" } ?: "HP not recorded"
    }) {
      Canvas(Modifier.fillMaxSize()) {
        val inset = if (scaleChromeToHeight) size.height * (2f / 11f) else 2.dp.toPx()
        val borderWidth = if (scaleChromeToHeight) size.height * (1.5f / 11f) else 1.5.dp.toPx()
        val innerWidth = (size.width - inset * 2).coerceAtLeast(0f)
        val innerHeight = (size.height - inset * 2).coerceAtLeast(0f)
        drawRoundRect(Color.Black.copy(alpha = 0.55f), cornerRadius = CornerRadius(inset))
        if (fraction != null) {
            drawRect(fillColor, Offset(inset, inset), Size(innerWidth * fraction, innerHeight))
        } else if (hp.remainingHpUnresolvedAfterImpact && hp.damageTrailFraction == null && innerHeight > 0f) {
            // A muted broken rail reads as unknown, not a falsely measured empty bar.
            val dash = innerHeight.coerceAtLeast(1f)
            var x = inset
            while (x < inset + innerWidth) {
                drawLine(Color.LightGray.copy(alpha = .52f), Offset(x, size.height / 2),
                    Offset(minOf(x + dash / 2, inset + innerWidth), size.height / 2), strokeWidth = 1.dp.toPx())
                x += dash
            }
        }
        hp.damageTrailFraction?.let { trail ->
            val filled = fraction ?: 0f
            drawRect(orange, Offset(inset + innerWidth * filled, inset),
                Size(innerWidth * (trail - filled).coerceAtLeast(0f), innerHeight))
        }
        drawRoundRect(
            if (hp.borderPulse) orange else Color.White,
            topLeft = Offset(borderWidth / 2, borderWidth / 2),
            size = Size(size.width - borderWidth, size.height - borderWidth),
            cornerRadius = CornerRadius(inset),
            style = Stroke(borderWidth),
        )
      }
    }
}

private const val REPLAY_BOB_DURATION_FRACTION = 0.6f
private const val FAST_MOVE_RISE_FRACTION = 0.72f
