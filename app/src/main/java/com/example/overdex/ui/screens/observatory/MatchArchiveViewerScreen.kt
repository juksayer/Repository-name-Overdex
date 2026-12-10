package com.example.overdex.ui.screens.observatory

import com.example.overdex.diagnostics.sourceJobLabel
import com.example.overdex.diagnostics.HpObservationDiagnosticText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.ReplayExcerptStore
import com.example.overdex.model.PokemonType
import com.example.overdex.model.Move
import com.example.overdex.ui.components.TerminalHeader
import com.example.overdex.ui.components.TerminalPathIndicator
import com.example.overdex.ui.components.TerminalScreen
import com.example.overdex.ui.components.TerminalText
import com.example.overdex.ui.theme.TerminalBlack
import com.example.overdex.ui.theme.TerminalDimGreen
import com.example.overdex.ui.theme.TerminalGreen
import com.example.overdex.ui.theme.TerminalPurple
import androidx.compose.material3.HorizontalDivider
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ArchiveViewerAction(val label: String) {
    REPLAY("Replay"),
    OPEN_REPLAY("Open Replay"),
    REPLAY_EVENTS("Events"),
    REPLAY_LEGEND("Marker Legend"),
    MARK_START("Mark Start"),
    MARK_END_AND_SAVE("Mark End + Save"),
    CLIP_LIBRARY("Clip Library"),
    DETAILS("Article Details"),
    BACK("Back"),
}

@Composable
fun MatchArchiveViewerScreen(
    archive: MatchArchive,
    onBack: () -> Unit,
    onUp: (() -> Unit) -> Unit = {},
    onDown: (() -> Unit) -> Unit = {},
    onLeft: (() -> Unit) -> Unit = {},
    onRight: (() -> Unit) -> Unit = {},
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
    resolveChargedMoves: suspend (speciesName: String) -> List<Move> = { emptyList() },
    resolveFastMoves: suspend (speciesName: String) -> List<com.example.overdex.model.Move> = { emptyList() },
    impactArchiveUri: android.net.Uri? = null,
    replayPreparation: com.example.overdex.battle.replay.ReplayPreparationCoordinator? = null,
    resolveSpeciesNames: suspend () -> Set<String> = { emptySet() },
    onOpenEditor: (() -> Unit)? = null,
    startInReplay: Boolean = false,
    sharedReplay: com.example.overdex.battle.replay.SharedReplay? = null,
    initialCursorNanos: Long? = null,
    findSavedReplayUri: (suspend (String) -> android.net.Uri?)? = null,
) {
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(0) }
    var showDetails by remember { mutableStateOf(false) }
    var showReplay by remember(archive, startInReplay) { mutableStateOf(startInReplay) }
    var excerptStart by remember { mutableStateOf<ArchivedRealityArticle?>(null) }
    var excerptStatus by remember { mutableStateOf<String?>(null) }
    var excerptEnd by remember { mutableStateOf<ArchivedRealityArticle?>(null) }
    var savingExcerpt by remember { mutableStateOf(false) }
    var selectedAction by remember { mutableStateOf(ArchiveViewerAction.REPLAY) }
    var replayExpanded by remember { mutableStateOf(false) }
    var replayEntryPoint by remember { mutableStateOf(ReplayEntryPoint.Playback) }
    
    val listState = rememberLazyListState()
    val detailScrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    val selectedArticle = archive.articles.getOrNull(selectedIndex)

    fun markStart() {
        if (savingExcerpt || excerptEnd != null) return
        val article = selectedArticle
        if (article?.monotonicTimeNanos == null) {
            excerptStatus = "SELECT A TIMED ARTICLE FIRST"
            return
        }
        excerptStart = article
        excerptStatus = "START MARKED: #${selectedIndex + 1}"
    }

    fun markEndAndSave() {
        if (savingExcerpt || excerptEnd != null) return
        val start = excerptStart
        val end = selectedArticle
        if (start == null) {
            excerptStatus = "MARK A START FIRST"
            return
        }
        if (end?.monotonicTimeNanos == null) {
            excerptStatus = "SELECT A TIMED END ARTICLE"
            return
        }
        if (end.monotonicTimeNanos == start.monotonicTimeNanos) {
            excerptStatus = "SELECT A DIFFERENT END ARTICLE"
            return
        }
        excerptEnd = end
    }

    if (excerptEnd != null) ReplayNameDialog("Save replay clip", "Clip", "",
        onDismiss = { excerptEnd = null },
        onSave = { title, notes ->
            val start = excerptStart!!.monotonicTimeNanos!!
            val end = excerptEnd!!.monotonicTimeNanos!!
            excerptEnd = null
            savingExcerpt = true
            scope.launch {
                try {
                    val clip = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        ReplayExcerptStore(context.filesDir).saveRange(archive, minOf(start, end), maxOf(start, end), title, notes)
                    }
                    excerptStart = null
                    excerptStatus = "CLIP SAVED: ${clip.title}"
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    excerptStatus = "CLIP NOT SAVED: ${e.message}"
                } finally { savingExcerpt = false }
            }
        })

    if (showReplay) {
        MatchReplayScreen(
            archive = archive,
            entryPoint = replayEntryPoint,
            initialCursorNanos = initialCursorNanos,
            sharedReplay = sharedReplay,
            allowClipSave = sharedReplay == null,
            playbackLabel = if (sharedReplay != null) "Shared Replay" else null,
            onBack = { if (startInReplay) onBack() else showReplay = false },
            onUp = onUp,
            onDown = onDown,
            onA = onA,
            onB = onB,
            onLeft = onLeft,
            onRight = onRight,
            onOpenEditor = onOpenEditor,
            onLcdDrag = onLcdDrag,
            onLcdTap = onLcdTap,
            onLcdUpdate = onLcdUpdate,
            onLcdContentUpdate = onLcdContentUpdate,
            resolveSpeciesId = resolveSpeciesId,
            resolveSpeciesTypes = resolveSpeciesTypes,
            resolveFastMoveType = resolveFastMoveType,
            resolveChargedMoveType = resolveChargedMoveType,
            resolveChargedMoves = resolveChargedMoves,
            resolveFastMoves = resolveFastMoves,
            impactArchiveUri = impactArchiveUri,
            replayPreparation = replayPreparation,
            resolveSpeciesNames = resolveSpeciesNames,
            findSavedReplayUri = findSavedReplayUri,
        )
        return
    }

    fun back() {
        when {
            showDetails -> showDetails = false
            replayExpanded -> {
                replayExpanded = false
                selectedAction = ArchiveViewerAction.REPLAY
            }
            else -> onBack()
        }
    }
    BackHandler { back() }

    val replayChildren = listOf(
        ArchiveViewerAction.OPEN_REPLAY,
        ArchiveViewerAction.REPLAY_EVENTS,
        ArchiveViewerAction.REPLAY_LEGEND,
    )
    val visibleActions = ArchiveViewerAction.entries.filter { action ->
        when (action) {
            ArchiveViewerAction.CLIP_LIBRARY -> onOpenEditor != null
            in replayChildren -> replayExpanded
            else -> true
        }
    }
    fun actionEnabled(action: ArchiveViewerAction): Boolean =
        !savingExcerpt && excerptEnd == null && when (action) {
            ArchiveViewerAction.MARK_START -> !showDetails && selectedArticle?.monotonicTimeNanos != null
            ArchiveViewerAction.MARK_END_AND_SAVE ->
                !showDetails && excerptStart != null && selectedArticle?.monotonicTimeNanos != null
            ArchiveViewerAction.DETAILS -> selectedArticle != null
            else -> !showDetails
        }

    fun activate(action: ArchiveViewerAction) {
        if (!actionEnabled(action)) return
        selectedAction = action
        when (action) {
            ArchiveViewerAction.REPLAY -> replayExpanded = !replayExpanded
            ArchiveViewerAction.OPEN_REPLAY, ArchiveViewerAction.REPLAY_EVENTS, ArchiveViewerAction.REPLAY_LEGEND -> {
                replayEntryPoint = when (action) {
                    ArchiveViewerAction.REPLAY_EVENTS -> ReplayEntryPoint.Events
                    ArchiveViewerAction.REPLAY_LEGEND -> ReplayEntryPoint.Legend
                    else -> ReplayEntryPoint.Playback
                }
                showReplay = true
            }
            ArchiveViewerAction.MARK_START -> markStart()
            ArchiveViewerAction.MARK_END_AND_SAVE -> markEndAndSave()
            ArchiveViewerAction.CLIP_LIBRARY -> onOpenEditor?.invoke()
            ArchiveViewerAction.DETAILS -> showDetails = !showDetails
            ArchiveViewerAction.BACK -> back()
        }
    }

    fun moveAction(delta: Int) {
        val current = visibleActions.indexOf(selectedAction)
        selectedAction = visibleActions[(current + delta).coerceIn(0, visibleActions.lastIndex)]
    }

    fun moveArticle(delta: Int) {
        if (showDetails || archive.articles.isEmpty()) return
        selectedIndex = (selectedIndex + delta).coerceIn(archive.articles.indices)
        scope.launch { listState.animateScrollToItem(selectedIndex) }
    }

    SideEffect {
        onLcdDrag { }
        onLcdTap { }
        onUp {
            if (showDetails) scope.launch { detailScrollState.scrollBy(-100f) }
            else moveAction(-1)
        }
        onDown {
            if (showDetails) scope.launch { detailScrollState.scrollBy(100f) }
            else moveAction(1)
        }
        onLeft { moveArticle(-1) }
        onRight { moveArticle(1) }
        onA { activate(if (showDetails) ArchiveViewerAction.DETAILS else selectedAction) }
        onB { back() }
    }

    PublishMatchLcd(onLcdContentUpdate) {
        EventRail(
            entries = visibleActions.map { action ->
                EventRailEntry(
                    key = action,
                    label = if (showDetails && action == ArchiveViewerAction.DETAILS) {
                        "Close Details"
                    } else action.label,
                    marker = when (action) {
                        ArchiveViewerAction.REPLAY, ArchiveViewerAction.OPEN_REPLAY -> EventRailMarker.Replay
                        ArchiveViewerAction.MARK_START, ArchiveViewerAction.MARK_END_AND_SAVE,
                        ArchiveViewerAction.CLIP_LIBRARY -> EventRailMarker.Clip
                        else -> EventRailMarker.Article
                    },
                    child = action in replayChildren,
                    expanded = replayExpanded.takeIf { action == ArchiveViewerAction.REPLAY },
                    enabled = actionEnabled(action),
                    activate = { activate(action) },
                )
            },
            selection = selectedAction,
        )
    }

    TerminalScreen {
        TerminalPathIndicator(path = "/signal_observatory/archive_viewer/")

        Column(modifier = Modifier.fillMaxSize()) {
            TerminalHeader(text = "MATCH ARCHIVE")
            TerminalText("ID: ${archive.matchId}", color = Color.White, fontSize = 11.sp)
            TerminalText(
                text = "ARTICLES: ${archive.articles.size}    SELECTED: " +
                    (selectedArticle?.let { selectedIndex + 1 } ?: "—"),
                color = Color.White,
                fontSize = 11.sp,
            )
            val status = if (savingExcerpt) "SAVING CLIP…" else excerptStatus
            status?.let { TerminalText(it, color = TerminalGreen, fontSize = 11.sp) }
            Spacer(Modifier.height(6.dp))
            if (archive.articles.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TerminalText(text = "ARCHIVE IS EMPTY", color = Color.Gray)
                }
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(archive.articles) { index, article ->
                            ArchiveArticleRow(
                                article = article,
                                isSelected = index == selectedIndex && !showDetails
                            )
                        }
                    }

                    if (showDetails && selectedArticle != null) {
                        ArticleDetailsOverlay(
                            article = selectedArticle,
                            scrollState = detailScrollState
                        )
                    }
                }
            }
            

        }
    }
}

@Composable
private fun ArchiveArticleRow(
    article: ArchivedRealityArticle,
    isSelected: Boolean
) {
    val timeFormatter = remember {
        DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneId.systemDefault())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) TerminalGreen.copy(alpha = 0.1f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (isSelected) TerminalGreen else Color.Transparent,
                shape = RoundedCornerShape(2.dp)
            )
            .padding(4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TerminalText(
                text = sourceJobLabel(article.sourceId),
                color = if (isSelected) TerminalGreen else TerminalPurple,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth()
            )
            TerminalText(
                text = articleConfidenceLabel(article.confidence),
                color = TerminalDimGreen,
                fontSize = 9.sp,
                modifier = Modifier.fillMaxWidth()
            )
        }

        val payloadText = when (val p = article.payload) {
            is ArchivedTerminalParticleObservations -> "PARTICLE OBSERVATIONS [${p.samples.size} readings${if (p.ended) "; window closed" else ""}]"
            is ArchivedForcedReplacementPromptWitnessed -> "REPLACEMENT PROMPT: ${p.rawText}"
            is ArchivedTerminalVisualSequenceCaptured -> "${p.side} VISUAL SEQUENCE [${p.frameCount} frames]"
            is com.example.overdex.battle.archive.ArchivedResultTransitionVisualObserved -> "FIELD BLACKOUT AND RETURN"
            is com.example.overdex.battle.archive.ArchivedPlayerActiveIdentityResolved ->
                "PLAYER IDENTITY: ${p.speciesName} [slot=${p.teamSlot ?: "unresolved"}; ${p.basis}]"
            is com.example.overdex.battle.archive.ArchivedMatchResultMusicMeasured -> "RESULT MUSIC [${p.theme}; similarity=${p.similarity}; runner-up=${p.runnerUpSimilarity}; windows=${p.confirmingWindows}]"
            is com.example.overdex.battle.archive.ArchivedMatchResultMusicCompared -> "RESULT MUSIC ${if (p.agrees) "AGREES" else "CONFLICTS"} [music=${p.musicTheme}; recorded=${p.recordedResult}]"
            is com.example.overdex.battle.archive.ArchivedStatChangeSoundChecked -> "STAT SOUND CHECK [${p.status}; candidate=${p.candidateCue ?: "none"}; similarity=${p.similarity}; runner-up=${p.runnerUpSimilarity}]"
            is com.example.overdex.battle.archive.ArchivedStatChangeSoundMeasured -> "STAT SOUND [${p.cue}, similarity=${p.similarity}, runner-up=${p.runnerUpSimilarity}]"
            is com.example.overdex.battle.archive.ArchivedStatChangeObserved -> "STAT CHANGE [${p.affectedSide ?: "SIDE UNCONFIRMED"}, ${p.stat}, ${if (p.direction > 0) "UP" else "DOWN"}, move=${p.moveName ?: "unresolved"}, basis=${p.basis}]"
            is com.example.overdex.battle.archive.ArchivedPlayerChargeButtonTouchWitnessed -> "PLAYER BUTTON CONTACT [slot=${p.slot}, X=${p.x}, Y=${p.y}, display=${p.displayWidth}×${p.displayHeight}; intent only]"
                is com.example.overdex.battle.archive.ArchivedPlayerChargeMoveLabelRead -> "PLAYER MOVE LABEL [slot=${p.slot}]: ${p.text}"
                is com.example.overdex.battle.archive.ArchivedPlayerChargedMoveEffectivenessObserved -> "PLAYER CHARGED BUTTON ${p.slot}: ${p.recognizedText} [matchup hint; no attack]"
                is com.example.overdex.battle.archive.ArchivedPlayerBattleInformationChecked -> "PLAYER CHECK ${p.speciesName} ${p.field}: ${p.observedValue} [${p.status}; saved=${p.configuredValue ?: "none"}; ${p.basis}]"
                is ArchivedRawText -> p.value
            is com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed ->
                "RESULT LABEL [${p.result}; ${p.basis}; frames=${p.supportingFrameCount}]: ${p.rawText}"
            is ArchivedRawInt -> p.value.toString()
            is ArchivedMatchRecordStarted -> "MATCH RECORD STARTED [basis=DROIDBALL DEPLOYED]"
            is ArchivedBattleOverlayOpened -> "BATTLE OVERLAY OPENED [reason=${p.reason}]"
            is ArchivedTeamSelectScanStartedByUser -> "TEAM SELECT SCAN STARTED BY USER"
            is ArchivedScreenIgnoredByUser -> "SCREEN INTERPRETATION SUSPENDED BY USER"
            is ArchivedObservationRestartedByUser -> "OBSERVATION RESTARTED BY USER"
            is ArchivedObservationSessionStoppedByUser -> "OBSERVATION SESSION STOPPED BY USER"
            is ArchivedVsScreenWitnessed -> "VS SCREEN WITNESSED [central anchor available]"
            is ArchivedAttackIncoming -> "ATTACK INCOMING"
            is com.example.overdex.battle.archive.ArchivedBattleDecisionTimerObserved ->
                "DECISION TIMER [${p.secondsRemaining?.let { "$it seconds" } ?: "cleared"}; ${p.basis}]"
            is ArchivedPokemonIdentified -> "POKEMON: ${p.species}"
            is ArchivedActivePokemonSpeciesWitnessed -> "ACTIVE SPECIES [side=${p.side}, species=${p.speciesName}, id=${p.speciesId ?: "unresolved"}]"
            is ArchivedActivePokemonFaintedWitnessed -> "FAINTED [side=${p.side}, species=${p.speciesName ?: "unresolved"}, basis=${p.basis}]"
            is ArchivedTeamSelectPartyWitnessed -> "TEAM SELECT PARTY WITNESSED"
            is ArchivedTeamSelectLeagueWitnessed -> "LEAGUE [${p.league.replace('_', ' ')}; ${p.basis}]"
            is ArchivedPlayerTeamRosterSlotWitnessed -> "PLAYER ROSTER [slot=${p.slot}, species=${p.speciesName}, id=${p.speciesId ?: "unresolved"}]"
            is ArchivedPlayerTeamRosterConfirmation -> "PLAYER ROSTER ${if (p.confirmed) "CONFIRMED" else "REJECTED"} [${p.speciesBySlot.joinToString()}]"
            is ArchivedPlayerTeamSlotConfigured -> "CURRENT TEAM [slot=${p.slot}, species=${p.speciesName}, fast=${p.fastMoveName}, charged=${p.chargedMoveNames.joinToString(" / ")}]"
            is ArchivedSupportingMatchStart -> "MATCH START SUPPORT [frame=${p.frameIndex}, upper=${String.format(Locale.ROOT, "%.3f", p.upperColorfulPixelFraction)}, lower=${String.format(Locale.ROOT, "%.3f", p.lowerColorfulPixelFraction)}, basis=${p.basis}]"
            is ArchivedCountdownGlyphWitnessed -> "COUNTDOWN GLYPH [glyph=${p.glyph}, similarity=${String.format(Locale.ROOT, "%.3f", p.similarity)}, frame=${p.frameIndex}, basis=${p.basis}]"
            is ArchivedCropCaptured -> "CROP CAPTURED [crop=${p.cropName}, artifact=${p.artifactPath}, sha256=${p.sha256.take(12)}…]"
            is ArchivedSpeciesCheckMeasured -> "SPECIES CHECK [${p.side} ${p.status}, ${p.reason}, ${p.elapsedNanos / 1_000_000} ms / ${p.targetNanos / 1_000_000} ms target${if (p.elapsedNanos > p.targetNanos) " MISSED" else ""}, species=${p.speciesName ?: "unresolved"}]"
            is ArchivedAudioInputStatus -> "AUDIO INPUT [${p.captureSource}: ${p.state}]"
            is ArchivedAudioCaptured -> "AUDIO CAPTURED [source=${p.captureSource}, peak=${p.peakAmplitude}, cue=${p.cueKind}, ${p.sampleRateHz} Hz, ${p.channelCount} ch, ${p.durationNanos / 1_000_000} ms, sha256=${p.sha256.take(12)}…]"
            is ArchivedBattleCryLocalized -> "CRY LOCALIZED [species=${p.speciesId}, correlation=${p.correlation}, durationNs=${p.durationNanos}]"
            is ArchivedDepartureFastMoveSoundMeasured -> "Fast Move sound near departure · ${p.moveName} · ${p.fragments.size} matching excerpts"
            is ArchivedFinishingHitCredited -> if (p.valid) "${p.recipientSpeciesName} fainted · ${p.moveName} by ${p.attackerSpeciesName}"
                else "Finishing credit withdrawn · ${p.moveName} by ${p.attackerSpeciesName}"
            is ArchivedRepeatCryDepartureCandidate -> "DEPARTURE CANDIDATE [species=${p.speciesId}, side=${p.side ?: "UNRESOLVED"}; faint not established]"
            is ArchivedBattleCryCandidatesMeasured -> "CRY CANDIDATES [cue=${p.cueKind}, ${p.candidates.joinToString { "#${it.speciesId} ${String.format(Locale.ROOT, "%.3f", it.similarity)}" }}]"
            is ArchivedVisualCaptureGapObserved -> "VISUAL GAP [${p.durationNanos / 1_000_000} ms unobserved]"
            is ArchivedOutOfBattleMenuWitnessed -> "OUT OF BATTLE MENU WITNESSED"
            is ArchivedWitnessOperating -> "WITNESS ${if (p.operating) "OPERATING" else "STOPPED"}"
            is ArchivedActivePokemonTypesWitnessed -> "ACTIVE TYPES [side=${p.side}, types=${p.types.joinToString()}, similarity=${String.format(Locale.ROOT, "%.3f", p.similarity)}]"
            is ArchivedGetReadyWitnessed -> "GET READY"
            is com.example.overdex.battle.archive.ArchivedQteMoveTypeWitnessed -> "QTE type · ${p.type}"
            is ArchivedChargeMoveUsedAnnounced -> "CHARGE MOVE USED"
            is ArchivedDeviceMotionPulseMeasured -> "DEVICE MOTION PULSE [${p.durationNanos / 1_000_000} ms, peak=${String.format(Locale.ROOT, "%.3f", p.peakLinearAccelerationMetersPerSecondSquared)} m/s², samples=${p.sampleCount}]"
            is ArchivedChargeMoveQteVibrationPatternInferred -> "CHARGE MOVE QTE VIBRATION [side=${p.side}, pulses=${p.pulseCount}, window=${String.format(Locale.ROOT, "%.2f", p.windowNanos / 1_000_000_000.0)}s]"
            is ArchivedPlayerInactiveHpBarMeasured -> "UNASSIGNED INACTIVE HP [screenSlot=${p.slot}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%]"
            is ArchivedPlayerBenchHpMeasured -> "PLAYER BENCH HP [${p.speciesName}, teamSlot=${p.teamSlot}, screenSlot=${p.screenSlot}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%]"
            is com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured -> "PLAYER SHIELDS [${p.visibleCount}/${p.maximumCount} visible]"
            is ArchivedPlayerPokeBallCountMeasured -> "PLAYER POKÉ BALLS [${p.visibleCount}/${p.maximumCount} visible]"
            is ArchivedOpponentBattleResourceCountMeasured -> "OPPONENT ${p.resource.replace('_', ' ')} [${p.visibleCount}/${p.maximumCount} visible]"
            is ArchivedHpObservationPipelineMeasured -> HpObservationDiagnosticText.summary(p)
            is com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved -> "COMPLETE HP BAR [${p.side}, ${p.status}, live columns=${p.liveColumns}, damage columns=${p.damageColumns}; color evidence, not an HP amount]"
            is ArchivedActiveHpBarMeasured -> "ACTIVE HP [side=${p.side}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%, bounds=${p.barLeft},${p.barTop},${p.barRight},${p.barBottom}]"
            is ArchivedActiveHpBarMotionCadenceMeasured -> "HP MOTION CADENCE [attacker=${p.movingSide}, interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s, excursion=${String.format(Locale.ROOT, "%.1f", p.verticalExcursionPixels)}px]"
            is ArchivedPlayerChargeButtonFillHeightMeasured -> "CHARGE FILL HEIGHT [button=${p.slot}, ${p.status}, fraction=${p.fillHeightFraction ?: "unknown"}, tolerance=${p.pixelTolerance}px; layer unknown]"
            is ArchivedPlayerChargeMoveEnergyFillIncreased -> "PLAYER ENERGY FILL [slots=${p.changedSlots.joinToString()}, before=${p.beforeBySlot.joinToString { String.format(Locale.ROOT, "%.2f", it) }}, after=${p.afterBySlot.joinToString { String.format(Locale.ROOT, "%.2f", it) }}]"
            is ArchivedPlayerChargeMoveEnergyFillCadenceMeasured -> "PLAYER ENERGY FILL CADENCE [interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s, slots=${p.contributingSlots.joinToString()}]"
            is ArchivedActiveHpBarBorderCadenceMeasured -> "HP BORDER CADENCE [bar=${p.damagedBarSide}, attacker=${if (p.damagedBarSide == "PLAYER") "OPPONENT" else "PLAYER"}, interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "legacy"}]"
            is ArchivedActiveHpBarBorderPulseObserved -> "HP BORDER PULSE [bar=${p.damagedBarSide}, attacker=${if (p.damagedBarSide == "PLAYER") "OPPONENT" else "PLAYER"}, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: String.format(Locale.ROOT, "legacy %.3f", p.peakColorDistance)}]"
            is ArchivedHpBarBorderPulse -> "HP BORDER PULSE [bar=${p.barSide}, status=${p.status}, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "n/a"}]"
            is ArchivedActiveHpBarDamageTickMeasured -> "HP DAMAGE TICK [bar=${p.damagedSide}, attacker=${if (p.damagedSide == "PLAYER") "OPPONENT" else "PLAYER"}, lost=${String.format(Locale.ROOT, "%.1f", p.lostFraction * 100)}%]"
            is ArchivedFastMoveRecipientVisualArtifactMeasured -> "FAST MOVE VISUAL ARTIFACT [recipient=${p.damagedSide}, area=${String.format(Locale.ROOT, "%.1f", p.changedPixelFraction * 100)}%, color=${String.format(Locale.ROOT, "%.3f", p.meanColorDistance)}, center=${String.format(Locale.ROOT, "%.2f", p.centroidX)},${String.format(Locale.ROOT, "%.2f", p.centroidY)}]"
            is ArchivedFastMoveRecipientVisualCadenceMeasured -> "FAST MOVE VISUAL CADENCE [recipient=${p.damagedSide}, interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s]"
            is ArchivedFastMoveUseObserved -> "FAST MOVE USE [id=${p.useId}, attacker=${p.attackingSide}, recipient=${p.damagedSide}, species=${p.attackerSpeciesName ?: "unresolved"}, evidence=${p.evidenceKinds.joinToString()}]"
            is ArchivedFastMoveEffectivenessWitnessed -> "FAST MOVE EFFECTIVENESS [${p.effectiveness}, damaged=${p.damagedSide ?: "direction inferred downstream"}, text=${p.recognizedText}]"
            is ArchivedFastMoveIdentified -> "FAST MOVE [side=${p.side}, species=${p.speciesName}, move=${p.moveName}, cadence=${p.observedMedianIntervalNanos?.let { String.format(Locale.ROOT, "%.2f", it / 1_000_000_000.0) + "s" } ?: "not yet measured"}]"
            is ArchivedFastMoveEnergyDerived -> "ENERGY DERIVED [side=${p.side}, move=${p.moveName}, uses=${p.observedCompletedUses}, generated=${p.totalEnergyGenerated}]"
            is ArchivedChargedMoveEnergySpent -> "CHARGED ENERGY SPENT [side=${p.side}, species=${p.speciesName}, move=${p.moveName}, cost=${p.energyCost}]"
            is ArchivedFastMoveSoundMeasured -> fastMoveSoundDescription(p)
            is ArchivedPlayerInactiveSpeciesSpriteFingerprintMeasured -> "INACTIVE SPRITE [slot=${p.slot}, fingerprint=${p.fingerprint}]"
            is ArchivedMatchStarted -> "MATCH STARTED [basis=GO GLYPH]"
            is ArchivedMatchEnded -> "MATCH ENDED [result=${p.result}]"
        }

        TerminalText(text = payloadText, color = Color.White, fontSize = 12.sp)

        Row(modifier = Modifier.fillMaxWidth()) {
            TerminalText(
                text = "P: ${timeFormatter.format(Instant.ofEpochMilli(article.perceivedAt))}",
                color = Color.Gray,
                fontSize = 8.sp,
                modifier = Modifier.weight(1f)
            )
            TerminalText(
                text = "R: ${timeFormatter.format(Instant.ofEpochMilli(article.recordedAt))}",
                color = Color.Gray,
                fontSize = 8.sp,
                modifier = Modifier.weight(1f)
            )
        }
        article.monotonicTimeNanos?.let { monotonicTimeNanos ->
            TerminalText(
                text = "M: ${monotonicTimeNanos}ns",
                color = Color.Gray,
                fontSize = 8.sp
            )
        }
    }
}

@Composable
private fun ArticleDetailsOverlay(
    article: ArchivedRealityArticle,
    scrollState: androidx.compose.foundation.ScrollState
) {
    val fullTimeFormatter = remember {
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneId.systemDefault())
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalBlack.copy(alpha = 0.95f))
            .border(1.dp, TerminalGreen, RoundedCornerShape(4.dp))
            .padding(8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
        ) {
            TerminalHeader(text = "ARTICLE DETAILS")
            
            DetailField(label = "SOURCE ID", value = article.sourceId)
            
            val payloadText = when (val p = article.payload) {
                is ArchivedTerminalParticleObservations -> "PARTICLE OBSERVATIONS\nRequested territory: ${p.requestedRecipient}\nReadings in this batch: ${p.samples.size}\nTotal readings: ${p.totalSamples}\nWindow closed: ${p.ended}\nPhase source time: ${p.phaseAtNanos}\nSource deadline: ${p.sourceDeadlineNanos}\nStatuses: ${p.samples.groupingBy { it.status }.eachCount()}\nThis observation does not establish a faint."
                is ArchivedForcedReplacementPromptWitnessed -> "REPLACEMENT PROMPT\nOriginal OCR: ${p.rawText}\nBasis: ${p.basis}"
                is ArchivedTerminalVisualSequenceCaptured -> "${p.side} VISUAL SEQUENCE\nCaptured frames: ${p.frameCount}\nReason: ${p.trigger}\nFirst source frame: ${p.sourceStartedAtNanos}\nLast source frame: ${p.sourceEndedAtNanos}"
                is com.example.overdex.battle.archive.ArchivedResultTransitionVisualObserved ->
                    "FIELD BLACKOUT AND RETURN\n" +
                        "Fade start frame: ${p.fadeStartNanos ?: "unavailable"}\nFade samples: ${p.fadeSamples.size}\n" +
                        "Last lit frame before blackout: ${p.lastLitAtNanos}\nFirst black frame: ${p.blackoutAtNanos}\n" +
                        "Last black frame: ${p.lastBlackAtNanos}\nFirst corroborated return frame: ${p.fieldReturnAtNanos}"
                is com.example.overdex.battle.archive.ArchivedPlayerActiveIdentityResolved ->
                    "PLAYER IDENTITY: ${p.speciesName}\nObserved label: ${p.observedSpeciesName}\nTeam slot: ${p.teamSlot ?: "unresolved"}\nAppearance: ${p.appearanceStartedAtNanos}\nBasis: ${p.basis}"
                is com.example.overdex.battle.archive.ArchivedMatchResultMusicMeasured -> "RESULT MUSIC [${p.theme}; similarity=${p.similarity}; runner-up=${p.runnerUpSimilarity}; windows=${p.confirmingWindows}; reference=${p.referenceSha256}; reference offset=${p.referenceOffsetNanos}; duration=${p.durationNanos}]"
                is com.example.overdex.battle.archive.ArchivedMatchResultMusicCompared -> "RESULT MUSIC ${if (p.agrees) "AGREES" else "CONFLICTS"} [music=${p.musicTheme}; recorded=${p.recordedResult}]"
                is com.example.overdex.battle.archive.ArchivedStatChangeSoundChecked -> "STAT SOUND CHECK [${p.status}; candidate=${p.candidateCue ?: "none"}; similarity=${p.similarity}; runner-up=${p.runnerUpSimilarity}]"
                is com.example.overdex.battle.archive.ArchivedStatChangeSoundMeasured -> "STAT SOUND [${p.cue}, similarity=${p.similarity}, runner-up=${p.runnerUpSimilarity}, reference=${p.referenceSha256}]"
                is com.example.overdex.battle.archive.ArchivedStatChangeObserved -> "STAT CHANGE [${p.affectedSide ?: "SIDE UNCONFIRMED"}, ${p.stat}, ${if (p.direction > 0) "UP" else "DOWN"}, nominal stages=${p.stages ?: "unknown"}, move=${p.moveName ?: "unresolved"}, sound=${p.soundArticleId}, basis=${p.basis}]"
                is com.example.overdex.battle.archive.ArchivedPlayerChargeButtonTouchWitnessed -> "PLAYER BUTTON CONTACT [slot=${p.slot}, X=${p.x}, Y=${p.y}, display=${p.displayWidth}×${p.displayHeight}; intent only]"
                is com.example.overdex.battle.archive.ArchivedPlayerChargeMoveLabelRead -> "PLAYER MOVE LABEL [slot=${p.slot}]: ${p.text}"
                is com.example.overdex.battle.archive.ArchivedPlayerChargedMoveEffectivenessObserved -> "PLAYER CHARGED BUTTON ${p.slot}: ${p.recognizedText} [matchup hint; no attack]"
                is com.example.overdex.battle.archive.ArchivedPlayerBattleInformationChecked -> "PLAYER CHECK ${p.speciesName} ${p.field}: ${p.observedValue} [${p.status}; saved=${p.configuredValue ?: "none"}; ${p.basis}]"
                is ArchivedRawText -> p.value
                is com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed ->
                    "RESULT LABEL [${p.result}]\nOriginal OCR: ${p.rawText}\nBasis: ${p.basis}\nSupporting source frames: ${p.supportingFrameCount}\nOCR treatment: ${p.ocr.treatment}"
                is ArchivedRawInt -> p.value.toString()
                is ArchivedMatchRecordStarted -> "MATCH RECORD STARTED [basis=DROIDBALL DEPLOYED]"
                is ArchivedBattleOverlayOpened -> "BATTLE OVERLAY OPENED [reason=${p.reason}]"
                is ArchivedTeamSelectScanStartedByUser -> "TEAM SELECT SCAN STARTED BY USER"
                is ArchivedScreenIgnoredByUser -> "SCREEN INTERPRETATION SUSPENDED BY USER"
                is ArchivedObservationRestartedByUser -> "OBSERVATION RESTARTED BY USER"
                is ArchivedObservationSessionStoppedByUser -> "OBSERVATION SESSION STOPPED BY USER"
                is ArchivedVsScreenWitnessed -> "VS SCREEN WITNESSED [central anchor available]"
                is ArchivedAttackIncoming -> "ATTACK INCOMING"
                is com.example.overdex.battle.archive.ArchivedBattleDecisionTimerObserved ->
                    "DECISION TIMER [${p.secondsRemaining?.let { "$it seconds" } ?: "cleared"}; OCR=${p.rawText}; basis=${p.basis}]"
                is ArchivedPokemonIdentified -> "POKEMON IDENTIFIED: ${p.species}"
                is ArchivedActivePokemonSpeciesWitnessed -> "ACTIVE SPECIES [side=${p.side}, species=${p.speciesName}, id=${p.speciesId ?: "unresolved"}, OCR=${p.ocrText ?: "not recorded"}, match basis=${p.ocrMatchBasis ?: "not recorded"}]"
                is ArchivedActivePokemonFaintedWitnessed -> "FAINTED [side=${p.side}, species=${p.speciesName ?: "unresolved"}, id=${p.speciesId ?: "unresolved"}, basis=${p.basis}]"
                is ArchivedTeamSelectPartyWitnessed -> "TEAM SELECT PARTY WITNESSED"
                is ArchivedTeamSelectLeagueWitnessed -> "LEAGUE [${p.league.replace('_', ' ')}; ${p.basis}]"
                is ArchivedPlayerTeamRosterSlotWitnessed -> "PLAYER ROSTER [slot=${p.slot}, species=${p.speciesName}, id=${p.speciesId ?: "unresolved"}]"
                is ArchivedPlayerTeamRosterConfirmation -> "PLAYER ROSTER ${if (p.confirmed) "CONFIRMED" else "REJECTED"} [${p.speciesBySlot.joinToString()}]"
                is ArchivedPlayerTeamSlotConfigured -> "CURRENT TEAM [slot=${p.slot}, species=${p.speciesName}, id=${p.speciesId}, fast=${p.fastMoveName}, charged=${p.chargedMoveNames.joinToString(" / ")}]"
                is ArchivedSupportingMatchStart -> "MATCH START SUPPORT [frame=${p.frameIndex}, upper=${String.format(Locale.ROOT, "%.3f", p.upperColorfulPixelFraction)}, lower=${String.format(Locale.ROOT, "%.3f", p.lowerColorfulPixelFraction)}, basis=${p.basis}]"
                is ArchivedCountdownGlyphWitnessed -> "COUNTDOWN GLYPH [glyph=${p.glyph}, similarity=${String.format(Locale.ROOT, "%.3f", p.similarity)}, frame=${p.frameIndex}, basis=${p.basis}]"
                is ArchivedCropCaptured -> "CROP CAPTURED [crop=${p.cropName}, artifact=${p.artifactPath}, sha256=${p.sha256}, bytes=${p.byteCount}, bounds=${p.cropLeft},${p.cropTop},${p.cropRight},${p.cropBottom}]"
                is ArchivedSpeciesCheckMeasured -> "SPECIES CHECK [${p.side} ${p.status}, ${p.reason}, ${p.elapsedNanos / 1_000_000} ms / ${p.targetNanos / 1_000_000} ms target${if (p.elapsedNanos > p.targetNanos) " MISSED" else ""}, species=${p.speciesName ?: "unresolved"}]"
            is ArchivedAudioInputStatus -> "AUDIO INPUT [${p.captureSource}: ${p.state}]"
            is ArchivedAudioCaptured -> "AUDIO CAPTURED [source=${p.captureSource}, peak=${p.peakAmplitude}, artifact=${p.artifactPath}, sha256=${p.sha256}, bytes=${p.byteCount}, cue=${p.cueKind}, ${p.sampleRateHz} Hz, ${p.channelCount} channel(s), ${p.durationNanos / 1_000_000} ms]"
                is ArchivedBattleCryLocalized -> "CRY LOCALIZED [species=${p.speciesId}, correlation=${p.correlation}, durationNs=${p.durationNanos}]"
                is ArchivedDepartureFastMoveSoundMeasured -> "Fast Move sound near departure · ${p.moveName} · ${p.fragments.size} matching excerpts"
                is ArchivedFinishingHitCredited -> if (p.valid) "${p.recipientSpeciesName} fainted · ${p.moveName} by ${p.attackerSpeciesName}"
                    else "Finishing credit withdrawn · ${p.moveName} by ${p.attackerSpeciesName}"
                is ArchivedRepeatCryDepartureCandidate -> "DEPARTURE CANDIDATE [species=${p.speciesId}, side=${p.side ?: "UNRESOLVED"}; faint not established]"
                is ArchivedBattleCryCandidatesMeasured -> "CRY CANDIDATES [cue=${p.cueKind}, ${p.candidates.joinToString { "#${it.speciesId} ${String.format(Locale.ROOT, "%.3f", it.similarity)}" }}]"
            is ArchivedVisualCaptureGapObserved -> "VISUAL GAP [${p.durationNanos / 1_000_000} ms unobserved]"
            is ArchivedOutOfBattleMenuWitnessed -> "OUT OF BATTLE MENU WITNESSED"
            is ArchivedWitnessOperating -> "WITNESS ${if (p.operating) "OPERATING" else "STOPPED"}"
                is ArchivedActivePokemonTypesWitnessed -> "ACTIVE TYPES [side=${p.side}, types=${p.types.joinToString()}, similarity=${String.format(Locale.ROOT, "%.3f", p.similarity)}, basis=${p.basis}]"
                is ArchivedGetReadyWitnessed -> "GET READY"
                is com.example.overdex.battle.archive.ArchivedQteMoveTypeWitnessed -> "QTE type · ${p.type}"
                is ArchivedChargeMoveUsedAnnounced -> "CHARGE MOVE USED"
                is ArchivedDeviceMotionPulseMeasured -> "DEVICE MOTION PULSE [duration=${p.durationNanos} ns, peak=${p.peakLinearAccelerationMetersPerSecondSquared} m/s², rms=${p.rmsLinearAccelerationMetersPerSecondSquared} m/s², samples=${p.sampleCount}, sensor=${p.sensorType}]"
                is ArchivedChargeMoveQteVibrationPatternInferred -> "CHARGE MOVE QTE VIBRATION [side=${p.side}, pulses=${p.pulseCount}, window=${p.windowNanos} ns, basis=${p.basis}]"
                is ArchivedPlayerInactiveHpBarMeasured -> "UNASSIGNED INACTIVE HP [screenSlot=${p.slot}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%]"
                is ArchivedPlayerBenchHpMeasured -> "PLAYER BENCH HP [${p.speciesName}, speciesId=${p.speciesId}, ownedPokemonId=${p.ownedPokemonId}, CP=${p.cp}, teamSlot=${p.teamSlot}, screenSlot=${p.screenSlot}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%]"
                is com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured -> "PLAYER SHIELDS [${p.visibleCount}/${p.maximumCount} visible]"
                is ArchivedPlayerPokeBallCountMeasured -> "PLAYER POKÉ BALLS [${p.visibleCount}/${p.maximumCount} visible]"
                is ArchivedOpponentBattleResourceCountMeasured -> "OPPONENT ${p.resource.replace('_', ' ')} [${p.visibleCount}/${p.maximumCount} visible]"
            is ArchivedHpObservationPipelineMeasured -> HpObservationDiagnosticText.details(p)
            is com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved -> "COMPLETE HP BAR [${p.side}, ${p.status}, live columns=${p.liveColumns}, damage columns=${p.damageColumns}; color evidence, not an HP amount]"
            is ArchivedActiveHpBarMeasured -> "ACTIVE HP [side=${p.side}, fill=${String.format(Locale.ROOT, "%.1f", p.filledFraction * 100)}%, bounds=${p.barLeft},${p.barTop},${p.barRight},${p.barBottom}]"
            is ArchivedActiveHpBarMotionCadenceMeasured -> "HP MOTION CADENCE [attacker=${p.movingSide}, interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s, excursion=${String.format(Locale.ROOT, "%.1f", p.verticalExcursionPixels)}px]"
            is ArchivedPlayerChargeButtonFillHeightMeasured -> "CHARGE FILL HEIGHT [button=${p.slot}, ${p.status}, fraction=${p.fillHeightFraction ?: "unknown"}, tolerance=${p.pixelTolerance}px; layer unknown]"
            is ArchivedPlayerChargeMoveEnergyFillIncreased -> "PLAYER ENERGY FILL [slots=${p.changedSlots.joinToString()}, before=${p.beforeBySlot.joinToString { String.format(Locale.ROOT, "%.3f", it) }}, after=${p.afterBySlot.joinToString { String.format(Locale.ROOT, "%.3f", it) }}]"
            is ArchivedPlayerChargeMoveEnergyFillCadenceMeasured -> "PLAYER ENERGY FILL CADENCE [interval=${p.intervalNanos} ns (${String.format(Locale.ROOT, "%.3f", p.intervalNanos / 1_000_000_000.0)}s), slots=${p.contributingSlots.joinToString()}]"
            is ArchivedActiveHpBarBorderCadenceMeasured -> "HP BORDER CADENCE [bar=${p.damagedBarSide}, attacker=${if (p.damagedBarSide == "PLAYER") "OPPONENT" else "PLAYER"}, interval=${String.format(Locale.ROOT, "%.2f", p.intervalNanos / 1_000_000_000.0)}s, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "legacy"}, whiteBaseline=${p.baselineWhiteFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "legacy"}]"
            is ArchivedActiveHpBarBorderPulseObserved -> "HP BORDER PULSE [bar=${p.damagedBarSide}, attacker=${if (p.damagedBarSide == "PLAYER") "OPPONENT" else "PLAYER"}, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: String.format(Locale.ROOT, "legacy %.3f", p.peakColorDistance)}, whiteBaseline=${p.baselineWhiteFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "legacy"}]"
            is ArchivedHpBarBorderPulse -> "HP BORDER PULSE [bar=${p.barSide}, status=${p.status}, orange=${p.peakOrangeFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "n/a"}, whiteBaseline=${p.baselineWhiteFraction?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) } ?: "n/a"}]"
            is ArchivedActiveHpBarDamageTickMeasured -> "HP DAMAGE TICK [bar=${p.damagedSide}, attacker=${if (p.damagedSide == "PLAYER") "OPPONENT" else "PLAYER"}, before=${String.format(Locale.ROOT, "%.1f", p.beforeFraction * 100)}%, after=${String.format(Locale.ROOT, "%.1f", p.afterFraction * 100)}%, lost=${String.format(Locale.ROOT, "%.1f", p.lostFraction * 100)}%]"
            is ArchivedFastMoveRecipientVisualArtifactMeasured -> "FAST MOVE VISUAL ARTIFACT [recipient=${p.damagedSide}, changed=${p.changedSampleCount} samples (${String.format(Locale.ROOT, "%.1f", p.changedPixelFraction * 100)}%), colorDistance=${String.format(Locale.ROOT, "%.3f", p.meanColorDistance)}, rgb=${String.format(Locale.ROOT, "%.3f", p.meanRed)},${String.format(Locale.ROOT, "%.3f", p.meanGreen)},${String.format(Locale.ROOT, "%.3f", p.meanBlue)}, centroid=${String.format(Locale.ROOT, "%.3f", p.centroidX)},${String.format(Locale.ROOT, "%.3f", p.centroidY)}]"
            is ArchivedFastMoveRecipientVisualCadenceMeasured -> "FAST MOVE VISUAL CADENCE [recipient=${p.damagedSide}, interval=${p.intervalNanos} ns (${String.format(Locale.ROOT, "%.3f", p.intervalNanos / 1_000_000_000.0)}s)]"
            is ArchivedFastMoveUseObserved -> "FAST MOVE USE [id=${p.useId}, attacker=${p.attackingSide}, recipient=${p.damagedSide}, appearance=${p.appearanceId ?: "unresolved"}, species=${p.attackerSpeciesName ?: "unresolved"}, evidence=${p.evidenceKinds.joinToString()}, basis=${p.basis}]"
            is ArchivedFastMoveEffectivenessWitnessed -> "FAST MOVE EFFECTIVENESS [${p.effectiveness}, damaged=${p.damagedSide ?: "direction inferred downstream"}, text=${p.recognizedText}]"
            is ArchivedFastMoveIdentified -> "FAST MOVE [side=${p.side}, species=${p.speciesName}, move=${p.moveName}, cadence=${p.observedMedianIntervalNanos?.let { String.format(Locale.ROOT, "%.2f", it / 1_000_000_000.0) + "s" } ?: "not yet measured"}]"
            is ArchivedFastMoveEnergyDerived -> "ENERGY DERIVED [side=${p.side}, move=${p.moveName}, uses=${p.observedCompletedUses}, generated=${p.totalEnergyGenerated}]"
            is ArchivedChargedMoveEnergySpent -> "CHARGED ENERGY SPENT [side=${p.side}, species=${p.speciesName}, move=${p.moveName}, cost=${p.energyCost}, basis=${p.basis}]"
            is ArchivedFastMoveSoundMeasured -> fastMoveSoundDescription(p)
                is ArchivedPlayerInactiveSpeciesSpriteFingerprintMeasured -> "INACTIVE SPRITE [slot=${p.slot}, fingerprint=${p.fingerprint}, bounds=${p.sampleLeft},${p.sampleTop},${p.sampleRight},${p.sampleBottom}]"
                is ArchivedMatchStarted -> "MATCH STARTED [basis=GO GLYPH]"
                is ArchivedMatchEnded -> "MATCH ENDED [result=${p.result}]"
            }
            DetailField(label = "PAYLOAD CONTENT", value = payloadText)
            
            DetailField(label = "CONFIDENCE SCORE",
                value = article.confidence?.let { String.format(Locale.ROOT, "%.3f / 1.000", it) } ?: "Not scored")
            TerminalText(
                text = if (article.confidence == null) {
                    "This witness supplied no confidence score. Missing does not mean zero or false."
                } else {
                    "Score supplied by this witness or inference. It is not a calibrated probability of correctness."
                },
                color = TerminalDimGreen,
                fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth()
            )
            
            DetailField(label = "PERCEIVED TIME", value = fullTimeFormatter.format(Instant.ofEpochMilli(article.perceivedAt)))
            DetailField(label = "RECORDED TIME", value = fullTimeFormatter.format(Instant.ofEpochMilli(article.recordedAt)))
            DetailField(label = "MONOTONIC TIME", value = article.monotonicTimeNanos?.let { "${it} ns" } ?: "Not recorded")

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = TerminalGreen.copy(alpha = 0.3f))
            Spacer(modifier = Modifier.height(8.dp))

            DetailField(label = "ARTICLE ID", value = article.articleId)
            DetailField(label = "SEQUENCE NUMBER", value = article.sequenceNumber?.toString() ?: "Not recorded")
            DetailField(label = "MATCH ID", value = article.matchId)
            
            Spacer(modifier = Modifier.height(8.dp))
            TerminalText(text = "PREDECESSOR IDS:", color = TerminalPurple, fontSize = 10.sp)
            if (article.predecessorIds.isEmpty()) {
                TerminalText(text = "  None", color = Color.Gray, fontSize = 10.sp)
            } else {
                article.predecessorIds.forEach { id ->
                    TerminalText(text = "  • $id", color = Color.White, fontSize = 9.sp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TerminalText(text = "EVIDENCE REFERENCES:", color = TerminalPurple, fontSize = 10.sp)
            if (article.evidenceReferences.isNullOrEmpty()) {
                TerminalText(text = "  Not recorded", color = Color.Gray, fontSize = 10.sp)
            } else {
                article.evidenceReferences.forEach { ref ->
                    TerminalText(text = "  • $ref", color = Color.White, fontSize = 9.sp)
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        TerminalText(text = label, color = TerminalDimGreen, fontSize = 9.sp)
        TerminalText(text = value, color = Color.White, fontSize = 11.sp)
    }
}

private fun articleConfidenceLabel(confidence: Float?): String =
    confidence?.let { String.format(Locale.ROOT, "Confidence score: %.2f / 1.00", it) }
        ?: "Confidence: Not scored"


private fun fastMoveSoundDescription(sound: ArchivedFastMoveSoundMeasured): String {
    val best = sound.referenceCandidates.firstOrNull()
    if (best != null) return "FAST MOVE AUDIO [${best.moveName}: " +
        (if (sound.referenceMatchAccepted) "reference match, side unassigned" else "low-confidence comparison, not confirmed; side unassigned") +
        "; spectrum=${String.format(Locale.ROOT, "%.3f", best.similarity)}, " +
        "changing=${String.format(Locale.ROOT, "%.3f", best.changingSimilarity)}]"
    return if (sound.audible) "FAST MOVE SOUND [onset=${sound.onsetOffsetNanos?.div(1_000_000)} ms, " +
        "duration=${sound.soundDurationNanos?.div(1_000_000)} ms]" else "FAST MOVE SOUND [no distinct acoustic pulse]"
}
