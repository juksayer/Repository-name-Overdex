package com.example.overdex.ui.ODXFi

import android.content.res.Configuration
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowLeft
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavBackStackEntry
import com.example.overdex.model.observation.InstrumentDeploymentState
import com.example.overdex.model.observation.ObservationSessionState
import com.example.overdex.presentation.InstrumentLifecycle
import com.example.overdex.presentation.ObservationIndicator
import com.example.overdex.presentation.PresentationState
import com.example.overdex.presentation.DroidballJourney
import com.example.overdex.presentation.DroidballJourneyPhase
import com.example.overdex.presentation.DroidballChoreography
import com.example.overdex.presentation.rememberDroidballPose
import com.example.overdex.ui.PokedexViewModel
import com.example.overdex.ui.components.DroidballAcknowledgingBody
import com.example.overdex.ui.components.DROIDBALL_BODY_DIAMETER_FRACTION
import com.example.overdex.ui.components.BreathingLED
import com.example.overdex.ui.components.EnemyTeamMemoryOverlay
import com.example.overdex.ui.components.FilterSettings
import com.example.overdex.ui.components.InstrumentLCD
import com.example.overdex.model.navigation.DesktopPointerController
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.Canvas
import com.example.overdex.ui.components.LiveMoveAnalysisPanel
import com.example.overdex.ui.components.OverlayState
import com.example.overdex.ui.components.StatusIndicator
import com.example.overdex.ui.components.TerminalKeyboardController
import com.example.overdex.ui.components.TypeIconText
import com.example.overdex.ui.components.glassShield
import com.example.overdex.ui.lcdDisplayEffect
import com.example.overdex.ui.theme.PokedexScreen
import com.example.overdex.ui.theme.TerminalGreen
import java.util.UUID


private val instrumentButtonLift = 2.5.dp

@Composable
fun InstrumentButton(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onPressChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    color: Color = Color(LocalODXFiAppearance.current.buttonColorArgb),
    labelColor: Color = odxFiLabelColor(color).copy(alpha = 0.8f),
    enabled: Boolean = true,
    iconRotationDegrees: Float = 0f,
    labelRotationDegrees: Float = 0f,
    contentDescription: String? = label
) {
    val click = rememberUpdatedState(onClick)
    val longClick = rememberUpdatedState(onLongClick)
    val pressChanged = rememberUpdatedState(onPressChanged)
    val interactionSource = remember { MutableInteractionSource() }
    val clickablePressed by interactionSource.collectIsPressedAsState()
    var pointerPressed by remember { mutableStateOf(false) }
    val pressed = enabled && (pointerPressed || clickablePressed)
    val travel = animateFloatAsState(
        if (pressed) 1f else 0f,
        animationSpec = tween(if (pressed) 60 else 110),
        label = "Instrument button travel",
    )
    val interactionModifier = if (onPressChanged != null && enabled) {
        // A repeated action recomposes its screen. Callback identity must not
        // cancel the still-held pointer or synthesize an early release.
        Modifier.pointerInput(enabled) {
            detectTapGestures(
                onPress = {
                    pointerPressed = true
                    try {
                        pressChanged.value?.invoke(true)
                        tryAwaitRelease()
                    } finally {
                        pointerPressed = false
                        pressChanged.value?.invoke(false)
                    }
                },
                onTap = { click.value() },
                onLongPress = { longClick.value?.invoke() }
            )
        }
    } else {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }

    Box(
        modifier = modifier
            .testTag("odxfi-button-${contentDescription ?: label ?: "control"}")
            .size(width = 56.dp, height = 36.dp)
            .drawBehind {
                val inset = 1.dp.toPx()
                val lift = instrumentButtonLift.toPx()
                val corner = CornerRadius(3.dp.toPx())
                val faceTop = inset + lift * travel.value
                val faceBottom = size.height - inset - lift * (1f - travel.value)
                val tint = if (enabled) color else lerp(color, Color.Black, .25f)
                val capWidth = size.width - 2f * inset
                if (capWidth <= 0f || faceBottom <= faceTop) return@drawBehind

                // The socket and hit target stay put while the cap sinks into its rim.
                drawRoundRect(lerp(tint, Color.Black, .72f), cornerRadius = corner)
                drawRoundRect(
                    lerp(tint, Color.Black, .38f),
                    topLeft = Offset(inset, inset + lift),
                    size = Size(capWidth, size.height - 2f * inset - lift),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to lerp(tint, Color.White, .46f),
                        .39f to lerp(tint, Color.White, .20f),
                        .43f to tint,
                        .82f to lerp(tint, Color.Black, .08f),
                        1f to lerp(tint, Color.Black, .22f),
                        startY = faceTop,
                        endY = faceBottom,
                    ),
                    topLeft = Offset(inset, faceTop),
                    size = Size(capWidth, faceBottom - faceTop),
                    cornerRadius = corner,
                )
                drawLine(
                    Color.White.copy(alpha = if (enabled) .44f else .20f),
                    start = Offset(inset + corner.x, faceTop + .5.dp.toPx()),
                    end = Offset(size.width - inset - corner.x, faceTop + .5.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .then(interactionModifier)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = labelColor,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { translationY = instrumentButtonLift.toPx() * travel.value }
                    .rotate(iconRotationDegrees)
            )
        } else if (label != null) {
            Text(
                text = label,
                color = labelColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .graphicsLayer { translationY = instrumentButtonLift.toPx() * travel.value }
                    .rotate(labelRotationDegrees)
            )
        }
    }
}

@Composable
fun InstrumentLCD(
    deploymentState: InstrumentDeploymentState = InstrumentDeploymentState.IDLE,
    frameCount: Long = 0,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
            .border(1.dp, Color.Black.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
            .padding(8.dp)
    ) {
        // LCD Surface
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF121510)) // Dim greenish-black LCD
                .border(1.dp, Color.Black, RoundedCornerShape(1.dp))
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = when (deploymentState) {
                    InstrumentDeploymentState.IDLE -> "READY"
                    InstrumentDeploymentState.REQUESTING_PERMISSIONS -> "PERMISSIONS"
                    InstrumentDeploymentState.READY -> "PRIMED"
                    InstrumentDeploymentState.DEPLOYING -> "DEPLOYING"
                    InstrumentDeploymentState.OBSERVING -> "OBSERVING"
                    InstrumentDeploymentState.RETURNING -> "RETURNING"
                },
                color = TerminalGreen.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "OBSERVATION ENGINE",
                color = TerminalGreen.copy(alpha = 0.5f),
                fontSize = 10.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )
            Text(
                text = if (deploymentState == InstrumentDeploymentState.OBSERVING) "ACTIVE ($frameCount)" else "OFFLINE",
                color = if (deploymentState == InstrumentDeploymentState.OBSERVING) TerminalGreen else TerminalGreen.copy(alpha = 0.7f),
                fontSize = 12.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )
        }
    }
}

/**
 * Presents a landscape instrument viewport inside the fixed portrait hardware.
 * The phone remains portrait; only the active instrument surface turns.
 */
@Composable
private fun RotatedInstrumentViewport(
    active: Boolean,
    modifier: Modifier = Modifier,
    rotationDegrees: Float = -90f,
    content: @Composable () -> Unit
) {
    if (!active) {
        Box(modifier = modifier) { content() }
        return
    }

    BoxWithConstraints(modifier = modifier) {
        Box(
            modifier = Modifier
                // Rotation swaps the available axes. required* is intentional:
                // ordinary width/height are clamped by the portrait parent and
                // collapse this landscape surface into a square.
                .requiredWidth(maxHeight)
                .requiredHeight(maxWidth)
                .align(Alignment.Center)
                .rotate(rotationDegrees)
        ) {
            content()
        }
    }
}

private enum class ShellDirection { UP, DOWN, LEFT, RIGHT }

@Composable
fun ODXFiShell(
    onUp: () -> Unit = {},
    onUpLong: () -> Unit = {},
    onUpPressChanged: ((Boolean) -> Unit)? = null,
    onDown: () -> Unit = {},
    onDownLong: () -> Unit = {},
    onDownPressChanged: ((Boolean) -> Unit)? = null,
    onLeft: () -> Unit = {},
    onLeftLong: () -> Unit = {},
    onLeftPressChanged: (Boolean) -> Unit = {},
    onRight: () -> Unit = {},
    onRightLong: () -> Unit = {},
    onRightPressChanged: (Boolean) -> Unit = {},
    onA: () -> Unit = {},
    onALong: () -> Unit = {},
    onB: () -> Unit = {},
    filterSettings: FilterSettings = FilterSettings(),
    onFilterSettingsChange: (FilterSettings) -> Unit = {},
    onSelect: () -> Unit = {},
    onSelectLong: () -> Unit = {},
    onStart: (() -> Unit)? = null,
    startLabel: String? = null,
    onLaunchProbe: () -> Unit = {},
    onLaunchObservatory: () -> Unit = {},
    onLaunchMatchCalibration: () -> Unit = {},
    deploymentState: InstrumentDeploymentState? = null,
    frameCount: Long = 0,
    lcdLine1: String? = null,
    lcdLine2: String? = null,
    lcdLines: List<String> = emptyList(),
    lcdContent: (@Composable () -> Unit)? = null,
    lcdEdgeToEdgeContent: Boolean = false,
    /** Optional CRT input preview for screens whose main content does not show the query/draft. */
    keyboardPreviewOnCrt: String? = null,
    title: String? = null,
    breadcrumb: String? = null,
    keyboardController: TerminalKeyboardController? = null,
    onKeyActivated: ((String) -> Unit)? = null,
    onLcdDrag: ((Offset) -> Unit)? = null,
    onLcdTap: (() -> Unit)? = null,
    lcdDesktopPointer: DesktopPointerController? = null,
    onLcdTrackballHover: (String) -> Unit = {},

    showBattleOverlay: Boolean = true,
    viewModel: PokedexViewModel? = null,
    instrumentState: ObservationSessionState? = null,
    isLogoInteractive: Boolean = false,
    isBinderMode: Boolean = false,
    content: @Composable (com.example.overdex.BattleMemory?) -> Unit,
) {
    val activeMatch by viewModel?.activeMatch?.collectAsState() ?: remember { mutableStateOf(null) }
    val battleMemory = activeMatch?.battleMemory
    val sessionControl = LocalDroidballSessionControl.current
    val observedDeploymentState by viewModel?.deploymentState?.collectAsState()
        ?: remember { mutableStateOf(InstrumentDeploymentState.IDLE) }
    val currentDeploymentState = deploymentState ?: sessionControl?.deploymentState ?: observedDeploymentState
    val startAction: () -> Unit = onStart ?: sessionControl?.toggle ?: { viewModel?.toggleObservation() }

    val replayInstrumentStatus = remember { mutableStateOf<ReplayInstrumentStatus?>(null) }
    val shellTrackball = remember { DesktopPointerController() }
    val lcdPointer = lcdDesktopPointer ?: shellTrackball
    var trackballTravel by remember { mutableStateOf(Offset.Zero) }

    var overlayState by remember { mutableStateOf(OverlayState.EXPANDED) }

    val currentRoute = com.example.overdex.diagnostics.DiagnosticLogger.LocalCurrentRoute.current
    // NavHost supplies this exact entry as the local lifecycle owner. The global
    // diagnostic route may still describe the previous screen on first composition,
    // and two entries can have the same route, so it cannot establish ownership.
    val lifecycleOwner = LocalLifecycleOwner.current
    val navigationOwner = lifecycleOwner as? NavBackStackEntry
    val ownerLifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    var owningRoute by remember { mutableStateOf(currentRoute) }
    var inputAttached by remember { mutableStateOf(true) }
    SideEffect {
        // Standalone previews/tests do not have a navigation entry. Retain their
        // route guard, including the initial unnamed-route handoff.
        if (navigationOwner == null && owningRoute == null && currentRoute != null) owningRoute = currentRoute
    }
    fun ownsInput(): Boolean = inputAttached && if (navigationOwner != null) {
        // Read the live lifecycle at dispatch as well as observing it for rendering;
        // an outgoing callback can run before its next recomposition or after disposal.
        navigationOwner.lifecycle.currentState == Lifecycle.State.RESUMED
    } else currentRoute == owningRoute
    val isInputOwner = inputAttached && if (navigationOwner != null) {
        ownerLifecycleState == Lifecycle.State.RESUMED
    } else currentRoute == owningRoute
    fun dispatchDirection(direction: ShellDirection) {
        if (!ownsInput()) return
        when (direction) {
            ShellDirection.UP -> onUp()
            ShellDirection.DOWN -> onDown()
            ShellDirection.LEFT -> onLeft()
            ShellDirection.RIGHT -> onRight()
        }
    }
    val instanceId = remember { UUID.randomUUID().toString().take(8) }
    val remoteFocusRequester = remember { FocusRequester() }
    val remoteBackPressTracker = remember {
        RemoteBackPressTracker(ViewConfiguration.getLongPressTimeout().toLong())
    }
    val isTelevision = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK ==
        Configuration.UI_MODE_TYPE_TELEVISION

    LaunchedEffect(instanceId, isInputOwner) {
        if (isInputOwner) remoteFocusRequester.requestFocus()
    }

    BackHandler(enabled = isTelevision && isInputOwner) {
        if (ownsInput()) onB()
    }

    DisposableEffect(instanceId, navigationOwner) {
        inputAttached = true
        com.example.overdex.diagnostics.DiagnosticLogger.logLifecycle(instanceId, "INIT", currentRoute)
        onDispose {
            inputAttached = false
            remoteBackPressTracker.cancel()
            com.example.overdex.diagnostics.DiagnosticLogger.logLifecycle(instanceId, "DISPOSE", currentRoute)
        }
    }

    val currentState = instrumentState ?: ObservationSessionState.IDLE

    val serviceMode = currentState == ObservationSessionState.SERVICE_ACTIVE
    val journey by DroidballJourney.state.collectAsState()
    val droidballPose = rememberDroidballPose(journey, driveDeparture = true)
    LaunchedEffect(journey.generation, journey.phase) {
        if (journey.phase == DroidballJourneyPhase.DOCKING) {
            val elapsed = (System.nanoTime() - journey.startedAtNanos).coerceAtLeast(0) / 1_000_000
            kotlinx.coroutines.delay((DroidballChoreography.DOCKING_MILLIS - elapsed).coerceAtLeast(0))
            DroidballJourney.dockingFinished(journey.generation)
        }
    }

    // Shared physical material for the CRT and lower service assembly. The top
    // CRT rail is deeper only to retain the etched model badge.
    val appearance = LocalODXFiAppearance.current
    val caseColor = Color(appearance.caseColorArgb)
    val instrumentBezelColor = Color(appearance.bezelColorArgb)
    val instrumentBezelBorderColor = Color.Black.copy(alpha = 0.15f)
    val crtTopBezel = 28.dp

    val context = LocalContext.current
    var currentDecision by remember { mutableStateOf<com.example.overdex.model.DecisionAnalysis?>(null) }

    // Matchup Intelligence Foundation Verification
    var currentMatchup by remember { mutableStateOf<com.example.overdex.model.MatchupAnalysis?>(null) }

    val timelineEventCount = battleMemory?.timeline?.eventCount ?: 0

    val presentationState = remember(
        battleMemory,
        timelineEventCount
    ) {
        com.example.overdex.presentation.PresentationState(
            timeline = com.example.overdex.presentation.TimelinePresentation(
                eventCount = timelineEventCount
            )
        )
    }

    LaunchedEffect(
        battleMemory?.enemyTeam?.find { it.isActive },
        battleMemory?.playerActivePokemon
    ) {
        if (battleMemory == null) return@LaunchedEffect

        val activeEnemy = battleMemory.enemyTeam.find { it.isActive }

        if (viewModel != null && activeEnemy != null) {
            val enemyData = activeEnemy.speciesId?.let {
                viewModel.getPokemonById(it)
            } ?: viewModel.getPokemonByName(activeEnemy.species)
            val playerData = battleMemory.playerActivePokemonId?.let {
                viewModel.getPokemonById(it)
            } ?: battleMemory.playerActivePokemon?.let {
                viewModel.getPokemonByName(it)
            }

            if (enemyData != null && playerData != null) {
                val matchupAnalysis = com.example.overdex.data.matchup.MatchupEngine.analyze(
                    player = playerData,
                    enemy = enemyData,
                    enemyMemory = activeEnemy
                )
                currentMatchup = matchupAnalysis

                val decision = com.example.overdex.data.matchup.DecisionEngine.analyze(matchupAnalysis)
                currentDecision = decision

                android.util.Log.d(
                    "MATCHUP_ENGINE",
                    "Analysis: ${matchupAnalysis.playerSpecies} vs ${matchupAnalysis.enemySpecies}"
                )
                android.util.Log.d(
                    "MATCHUP_ENGINE",
                    "Advantage: ${matchupAnalysis.playerAdvantage} | Threat: ${matchupAnalysis.enemyThreatLevel}"
                )

                android.util.Log.d(
                    "DECISION_ENGINE",
                    "Recommendation: ${decision.recommendedAction} (Priority: ${decision.actionPriority})"
                )
                android.util.Log.d(
                    "DECISION_ENGINE",
                    "Reasoning: ${decision.reasoning}"
                )
                android.util.Log.d(
                    "DECISION_ENGINE",
                    "Shield Recommended: ${decision.shieldRecommended}"
                )
            } else {
                currentMatchup = null
                currentDecision = null
            }
        } else {
            currentMatchup = null
            currentDecision = null
        }
    }

    val remoteKeyModifier = Modifier
        .onPreviewKeyEvent { composeEvent ->
            val event = composeEvent.nativeKeyEvent
            val keyDown = event.action == KeyEvent.ACTION_DOWN
            val firstPress = keyDown && event.repeatCount == 0
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (keyDown) dispatchDirection(ShellDirection.UP)
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (keyDown) dispatchDirection(ShellDirection.DOWN)
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (keyDown) dispatchDirection(ShellDirection.LEFT)
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (keyDown) dispatchDirection(ShellDirection.RIGHT)
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BUTTON_A -> {
                    if (firstPress) onA()
                    true
                }
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_BUTTON_B -> {
                    val action = when (event.action) {
                        KeyEvent.ACTION_DOWN -> remoteBackPressTracker.onDown(
                            eventTimeMillis = event.eventTime,
                            downTimeMillis = event.downTime,
                            repeatCount = event.repeatCount,
                            isLongPress = event.isLongPress,
                        )
                        KeyEvent.ACTION_UP -> remoteBackPressTracker.onUp(
                            eventTimeMillis = event.eventTime,
                            downTimeMillis = event.downTime,
                        )
                        else -> {
                            remoteBackPressTracker.cancel()
                            RemoteBackAction.CONSUME
                        }
                    }
                    if (ownsInput()) when (action) {
                        RemoteBackAction.RETURN -> onB()
                        RemoteBackAction.RESTORE_NAVIGATION -> remoteFocusRequester.requestFocus()
                        RemoteBackAction.CONSUME -> Unit
                    }
                    true
                }
                KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_BUTTON_SELECT -> {
                    if (firstPress) onSelect()
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_BUTTON_START -> {
                    if (firstPress) startAction()
                    true
                }
                else -> false
            }
        }
        .focusRequester(remoteFocusRequester)
        .focusable()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val keyboardVisible = keyboardController?.isVisible == true
        val panel = keyboardPanelDimensions(maxHeight, keyboardVisible, isBinderMode)
        val controlModifier = Modifier.size(panel.controlWidth, panel.controlHeight)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("odxfi-case")
                .background(caseColor)
                .padding(8.dp)
                .then(remoteKeyModifier)
        ) {
            // Top Lights (PWR/Red, OBS/Amber, LINK/Green)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp, start = 2.dp),
                verticalAlignment = Alignment.Top
            ) {
                // The empty dock stays in place while the single body is in the field.
                Box(Modifier.size(54.dp)) {
                    if (journey.shellOwnsBody) DroidballAcknowledgingBody(
                        // Travel remains screen-left even when the binder rotates the body.
                        modifier = Modifier.fillMaxSize()
                            .absoluteOffset(x = 54.dp * DROIDBALL_BODY_DIAMETER_FRACTION * droidballPose.xBodies)
                            .rotate(if (isBinderMode) 90f else 0f),
                        pose = droidballPose.copy(xBodies = 0f),
                        interactive = isLogoInteractive && journey.phase == DroidballJourneyPhase.DOCKED && isInputOwner,
                        resetKey = journey.generation to (navigationOwner?.id ?: currentRoute),
                    )
                }

                Spacer(modifier = Modifier.width(24.dp))

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val replayStatus = replayInstrumentStatus.value
                    val labelColor = odxFiLabelColor(caseColor).copy(alpha = .7f)
                    StatusIndicator(label = when (replayStatus) {
                        null -> "PWR"
                        ReplayInstrumentStatus.Unavailable -> "ERROR"
                        else -> "WAIT"
                    }, color = Color.Red, cycleDurationMillis = 5000, labelColor = labelColor,
                        steady = replayStatus?.let { it == ReplayInstrumentStatus.Preparing || it == ReplayInstrumentStatus.Unavailable })
                    StatusIndicator(label = if (replayStatus == null) "OBS" else "REVIEW",
                        color = if (replayStatus == null) Color(0xFFFFA500) else Color(0xFFFFD447),
                        cycleDurationMillis = 3000, labelColor = labelColor,
                        steady = replayStatus?.let { it == ReplayInstrumentStatus.NeedsReview })
                    StatusIndicator(label = if (replayStatus == null) "LINK" else "READY",
                        color = Color.Green, cycleDurationMillis = 4000, labelColor = labelColor,
                        steady = replayStatus?.let { it == ReplayInstrumentStatus.Ready })
                }
            }

            // Main Screen Area (Dominant Portrait CRT)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("odxfi-crt-bezel")
                    .weight(1.3f) // Increase dominance of CRT
                    .background(instrumentBezelColor, RoundedCornerShape(4.dp))
                    .border(1.dp, instrumentBezelBorderColor, RoundedCornerShape(4.dp))
                    .padding(
                        bottom = 8.dp,
                        start = 8.dp,
                        end = 8.dp
                    )
                    .glassShield() // The Glass Shield enforcement point
            ) {
                Text(
                    text = "oDX-Fi",
                    color = odxFiLabelColor(instrumentBezelColor).copy(alpha = 0.6f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 2.sp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 5.dp)
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = crtTopBezel)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isBinderMode) Color(0xFF241A12) else PokedexScreen)
                        .border(1.dp, Color.Black.copy(alpha = 0.3f), RoundedCornerShape(2.dp))
                        .onSizeChanged { shellTrackball.setViewport(it.width.toFloat(), it.height.toFloat()) }
                ) {
                    RotatedInstrumentViewport(
                        active = isBinderMode,
                        modifier = Modifier.fillMaxSize(),
                        rotationDegrees = 90f
                    ) {
                        // Application Layer (Shader applied here)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                // A binder is viewed as a physical object on a tabletop. Keep
                                // the CRT shader for instrument screens, but do not bend,
                                // vignette, or scan-line the binder pages.
                                .then(
                                    if (filterSettings.isEnabled && !isBinderMode) {
                                        Modifier.lcdDisplayEffect(filterSettings)
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            // Keep the content call site stable when typing starts/stops:
                            // binder paging and directory state belong to this composition.
                            Column(Modifier.fillMaxSize()) {
                                if (keyboardController?.isVisible == true && keyboardPreviewOnCrt != null) {
                                    TypeIconText(
                                        text = keyboardPreviewOnCrt,
                                        color = TerminalGreen,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 3,
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    CompositionLocalProvider(LocalReplayInstrumentStatus provides replayInstrumentStatus) {
                                        content(battleMemory)
                                    }
                                }
                            }
                        }

                    // HUD Overlay Layer (Kept clean and sharp)
                    if (showBattleOverlay && serviceMode) {
                        Column {
                            if (overlayState == OverlayState.EXPANDED) {
                                EnemyTeamMemoryOverlay(
                                    opponent = presentationState.team.opponent,
                                    tactical = presentationState.tactical,
                                    spriteProvider = viewModel?.spriteProvider
                                        ?: com.example.overdex.data.LocalSpriteProvider(context.assets)
                                )

                                // Live Move Analysis Panel - Displays moves for the active enemy
                                LiveMoveAnalysisPanel(
                                    opponent = presentationState.team.opponent,
                                    tactical = presentationState.tactical
                                )
                            }
                        }
                    }

                    }
                    if (lcdDesktopPointer == null && shellTrackball.holding) {
                        Canvas(Modifier.fillMaxSize().testTag("odxfi-trackball-cursor")) {
                            val radius = 5.dp.toPx()
                            val center = Offset(
                                shellTrackball.pixelX.coerceIn(radius, (size.width - radius).coerceAtLeast(radius)),
                                shellTrackball.pixelY.coerceIn(radius, (size.height - radius).coerceAtLeast(radius)),
                            )
                            drawCircle(Color(0xFF080F0B), radius, center)
                            drawCircle(TerminalGreen, radius - 1.dp.toPx(), center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            @Composable fun NavigationButtons() {
                InstrumentButton(
                    modifier = controlModifier,
                    icon = Icons.Default.ArrowDropUp,
                    contentDescription = "Up",
                    iconRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = { dispatchDirection(ShellDirection.UP) },
                    onLongClick = { if (ownsInput()) onUpLong() },
                    onPressChanged = onUpPressChanged,
                )
                InstrumentButton(
                    modifier = controlModifier,
                    icon = Icons.Default.ArrowDropDown,
                    contentDescription = "Down",
                    iconRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = { dispatchDirection(ShellDirection.DOWN) },
                    onLongClick = { if (ownsInput()) onDownLong() },
                    onPressChanged = onDownPressChanged,
                )
                InstrumentButton(
                    modifier = controlModifier,
                    icon = Icons.AutoMirrored.Filled.ArrowLeft,
                    contentDescription = "Left",
                    iconRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = { dispatchDirection(ShellDirection.LEFT) },
                    onLongClick = { if (ownsInput()) onLeftLong() },
                    onPressChanged = if (isBinderMode) onLeftPressChanged else null
                )
                InstrumentButton(
                    modifier = controlModifier,
                    icon = Icons.AutoMirrored.Filled.ArrowRight,
                    contentDescription = "Right",
                    iconRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = { dispatchDirection(ShellDirection.RIGHT) },
                    onLongClick = { if (ownsInput()) onRightLong() },
                    onPressChanged = if (isBinderMode) onRightPressChanged else null
                )
            }

            @Composable fun ActionButtons() {
                InstrumentButton(
                    modifier = controlModifier,
                    label = "A",
                    labelRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = onA,
                    onLongClick = onALong
                )
                InstrumentButton(
                    modifier = controlModifier,
                    label = "B",
                    labelRotationDegrees = if (isBinderMode) 90f else 0f,
                    onClick = {
                        val isOwner = ownsInput()
                        com.example.overdex.diagnostics.DiagnosticLogger.logInput(instanceId, "B", currentRoute, isOwner)
                        if (isOwner) {
                            onB()
                        } else {
                            android.util.Log.d("NavDebug", "STALE DISPATCH: inst=$instanceId route=$currentRoute owner=${navigationOwner?.id ?: owningRoute}")
                        }
                    }
                )
                InstrumentButton(
                    modifier = controlModifier,
                    label = if (isBinderMode) null else "SELECT",
                    icon = if (isBinderMode) Icons.Default.Search else null,
                    iconRotationDegrees = if (isBinderMode) 90f else 0f,
                    contentDescription = if (isBinderMode) "Search Pokédex" else "Select",
                    onClick = onSelect,
                    onLongClick = onSelectLong
                )
                InstrumentButton(
                    modifier = controlModifier,
                    // An explicit contextual callback without an explicit
                    // session state retains its own START key. It must not
                    // claim to Stop Droidball while editing a card or message.
                    label = startLabel ?: if (onStart != null && deploymentState == null) "START" else when (currentDeploymentState) {
                        InstrumentDeploymentState.OBSERVING,
                        InstrumentDeploymentState.DEPLOYING,
                        InstrumentDeploymentState.READY,
                        InstrumentDeploymentState.RETURNING -> "STOP"
                        else -> "START"
                    },
                    // Modules inherit the live session control unless they own
                    // an explicit Start action, such as replay or calibration.
                    onClick = startAction,
                    enabled = onStart != null || currentDeploymentState != InstrumentDeploymentState.RETURNING,
                )
            }

            @Composable fun Lcd(modifier: Modifier) {
                InstrumentLCD(
                    presentationState = presentationState,
                    deploymentState = currentDeploymentState,
                    frameCount = frameCount,
                    lcdLine1 = lcdLine1,
                    lcdLine2 = lcdLine2,
                    lcdLines = lcdLines,
                    lcdContent = lcdContent,
                    keyboardController = keyboardController,
                    onKeyActivated = onKeyActivated,
                    onDrag = onLcdDrag,
                    onTap = onLcdTap,
                    holdTrackball = !lcdPointer.latched && isInputOwner,
                    onTrackballStart = { position ->
                        trackballTravel = Offset.Zero
                        if (ownsInput()) lcdPointer.beginHold(position.x, position.y)
                    },
                    onTrackballMove = { delta ->
                        if (lcdPointer.holding && ownsInput()) {
                            val moved = lcdPointer.moveBy(delta.x, delta.y, 1f, 1f)
                            if (lcdDesktopPointer != null) {
                                if (moved) lcdPointer.hoveredTargetId?.let(onLcdTrackballHover)
                            } else {
                                // A hold routes to the same navigation actions as the D-pad.
                                // Binder content is a quarter turn relative to the physical LCD.
                                val logical = if (isBinderMode) Offset(delta.y, -delta.x) else delta
                                val travel = trackballTravel + logical
                                val vertical = kotlin.math.abs(travel.y) >= kotlin.math.abs(travel.x)
                                val distance = if (vertical) travel.y else travel.x
                                val step = 0.15f
                                val steps = (kotlin.math.abs(distance) / step).toInt().coerceAtMost(8)
                                if (steps == 0) trackballTravel = travel
                                else {
                                    val direction = if (distance < 0f) -1 else 1
                                    val residual = (distance - direction * steps * step).coerceIn(-step, step)
                                    trackballTravel = if (vertical) Offset(0f, residual) else Offset(residual, 0f)
                                    val action = if (vertical) {
                                        if (direction < 0) ShellDirection.UP else ShellDirection.DOWN
                                    } else {
                                        if (direction < 0) ShellDirection.LEFT else ShellDirection.RIGHT
                                    }
                                    repeat(steps) { dispatchDirection(action) }
                                }
                            }
                        }
                    },
                    onTrackballEnd = {
                        lcdPointer.endHold()
                        trackballTravel = Offset.Zero
                    },
                    contentRotationDegrees = if (isBinderMode) 90f else 0f,
                    edgeToEdgeContent = isBinderMode || lcdEdgeToEdgeContent || keyboardVisible,
                    modifier = modifier
                )
            }

            val panelModifier = Modifier
                .fillMaxWidth()
                .testTag("odxfi-control-bezel")
                .height(panel.panelHeight)
                .background(instrumentBezelColor, RoundedCornerShape(4.dp))
                .border(1.dp, instrumentBezelBorderColor, RoundedCornerShape(4.dp))
                .padding(vertical = 8.dp)
            // The physical console stays compact while its LCD changes content.
            // Typing must not relocate either instrument-button column.
            Row(panelModifier,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(panel.controlWidth).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    NavigationButtons()
                }
                Lcd(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(panel.controlWidth).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    ActionButtons()
                }
            }
        }
    }
}
