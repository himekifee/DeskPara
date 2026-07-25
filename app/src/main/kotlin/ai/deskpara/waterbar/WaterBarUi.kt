package ai.deskpara.waterbar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.deskpara.waterbar.stage.CharacterStage
import ai.deskpara.waterbar.conversation.RuntimeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

const val ADMIN_HOLD_MILLIS: Long = 2_000
const val ACTIVATION_HOLD_MILLIS: Long = 1_000
const val ACTIVATION_VISUAL_MILLIS: Int = 1_500
private const val DEMO_CREDENTIAL_MAX_LENGTH = 2_048

private val Ink = Color(0xFF252A33)
private val Mint = Color(0xFFD9ECE8)
private val Coral = Color(0xFFE46C78)
private val Gold = Color(0xFFF2C94C)
private val Paper = Color(0xFFF8FAF9)

@Composable
fun WaterBarTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Coral,
            secondary = Gold,
            background = Ink,
            surface = Color(0xFF303640),
            onPrimary = Color.White,
            onBackground = Paper,
            onSurface = Paper,
        ),
        content = content,
    )
}

@Composable
fun WaterBarApp(state: StageUiState, controller: StageController) {
    if (state.adminVisible) {
        AdminScreen(state.admin, controller)
    } else {
        StageScreen(state, controller)
    }
}

@Composable
private fun StageScreen(state: StageUiState, controller: StageController) {
    var activationPressed by remember { mutableStateOf(false) }
    val reveal = remember { Animatable(if (state.active) 1f else 0f) }
    val ripple = remember { Animatable(0f) }
    LaunchedEffect(state.active, state.startEnabled, activationPressed) {
        when {
            state.active -> {
                val remainingMillis = ((1f - reveal.value) * ACTIVATION_VISUAL_MILLIS).toInt()
                if (remainingMillis > 0) {
                    reveal.animateTo(1f, tween(remainingMillis, easing = LinearEasing))
                }
            }
            activationPressed && state.startEnabled -> {
                reveal.animateTo(1f, tween(ACTIVATION_VISUAL_MILLIS, easing = LinearEasing))
            }
            else -> reveal.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        }
    }
    LaunchedEffect(state.active, state.startEnabled, activationPressed) {
        if (!state.active && activationPressed && state.startEnabled) {
            ripple.animateTo(1f, tween(ACTIVATION_VISUAL_MILLIS, easing = LinearEasing))
        } else {
            ripple.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .testTag("stage"),
    ) {
        CharacterStage(recipe = state.recipe, modifier = Modifier.fillMaxSize(), revealProgress = reveal.value)
        if (!state.active && state.startEnabled) {
            ActivationTarget(
                holdProgress = ripple.value,
                onPressedChanged = { activationPressed = it },
                onActivated = controller::startFromScreen,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            PrivacyStatus(
                indicator = state.indicator,
                captureDurationSeconds = state.captureDurationSeconds,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!state.active) {
                    OutlinedButton(
                        onClick = controller::openAdmin,
                        modifier = Modifier.testTag("settings"),
                    ) {
                        Text("Settings")
                    }
                }
                if (state.active) {
                    FilledIconButton(
                        onClick = controller::stop,
                        modifier = Modifier.testTag("stop"),
                    ) {
                        Text("■", modifier = Modifier.semantics { contentDescription = "Stop conversation" })
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(0.72f)
                .padding(top = 80.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            state.subtitle?.let {
                Text(
                    it,
                    color = Paper,
                    fontSize = 20.sp,
                    letterSpacing = 0.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC252A33))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                        .testTag("subtitle"),
                )
            }
        }
    }
}

@Composable
private fun PrivacyStatus(
    indicator: PrivacyIndicator,
    captureDurationSeconds: Int?,
    modifier: Modifier = Modifier,
) {
    var remainingSeconds by remember(indicator, captureDurationSeconds) {
        mutableIntStateOf(captureDurationSeconds ?: 0)
    }
    LaunchedEffect(indicator, captureDurationSeconds) {
        remainingSeconds = captureDurationSeconds ?: 0
        while (remainingSeconds > 0) {
            delay(1_000)
            remainingSeconds -= 1
        }
    }
    val (label, color) = when (indicator) {
        PrivacyIndicator.IDLE -> "Ready" to Color(0xFF39796C)
        PrivacyIndicator.ORIENTING -> "Starting" to Gold
        PrivacyIndicator.LISTENING -> "Listening ${remainingSeconds}s" to Coral
        PrivacyIndicator.CAMERA -> "Looking ${remainingSeconds}s" to Coral
        PrivacyIndicator.PROCESSING -> "Processing" to Gold
        PrivacyIndicator.SPEAKING -> "Speaking" to Color(0xFF39796C)
        PrivacyIndicator.CASTING -> "Magic" to Coral
        PrivacyIndicator.CLEANUP -> "Closing" to Gold
        PrivacyIndicator.ERROR -> "Unavailable" to Coral
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xEAF8FAF9))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("privacy-${indicator.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        Text(label, color = Ink, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
    }
}

@Composable
private fun ActivationTarget(
    holdProgress: Float,
    onPressedChanged: (Boolean) -> Unit,
    onActivated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(172.dp)
            .semantics {
                contentDescription = "Hold to start"
                testTag = "activation-target"
            }
            .holdAction(
                durationMillis = ACTIVATION_HOLD_MILLIS,
                action = onActivated,
                onPressedChanged = onPressedChanged,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val easedProgress = FastOutSlowInEasing.transform(holdProgress.coerceIn(0f, 1f))
        Canvas(Modifier.fillMaxSize()) {
            repeat(3) { index ->
                val phase = (easedProgress * 1.4f - index * 0.2f).coerceIn(0f, 1f)
                if (phase > 0f && phase < 1f) {
                    drawCircle(
                        color = Gold.copy(alpha = (1f - phase) * 0.68f),
                        radius = size.minDimension * (0.14f + phase * 0.35f),
                        style = Stroke(width = (4f - phase * 2f).coerceAtLeast(1f)),
                    )
                }
            }
        }
        Image(
            painter = painterResource(R.drawable.activation_fingerprint),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(96.dp).height(132.dp),
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AdminScreen(admin: AdminUiState, controller: StageController) {
    val credentialState = rememberTextFieldState(admin.credential)
    val ttsCredentialState = rememberTextFieldState(admin.ttsCredential)
    LaunchedEffect(credentialState) {
        snapshotFlow { credentialState.text.toString() }.collect { value ->
            controller.updateAdmin { it.copy(credential = value.take(DEMO_CREDENTIAL_MAX_LENGTH)) }
        }
    }
    LaunchedEffect(ttsCredentialState) {
        snapshotFlow { ttsCredentialState.text.toString() }.collect { value ->
            controller.updateAdmin { it.copy(ttsCredential = value.take(DEMO_CREDENTIAL_MAX_LENGTH)) }
        }
    }
    Surface(Modifier.fillMaxSize().testTag("admin"), color = Ink) {
        Row(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Operator settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Supervised access - no authentication", color = Gold)
                AdminTextField("Model base URL", admin.modelBaseUrl) { value -> controller.updateAdmin { it.copy(modelBaseUrl = value) } }
                AdminTextField("Model ID", admin.modelId) { value -> controller.updateAdmin { it.copy(modelId = value) } }
                AdminTextField("Multimodal model ID", admin.perceptionModelId) { value ->
                    controller.updateAdmin { it.copy(perceptionModelId = value) }
                }
                AdminTextField("TTS URL", admin.ttsUrl) { value -> controller.updateAdmin { it.copy(ttsUrl = value) } }
                OutlinedSecureTextField(
                    state = credentialState,
                    label = { Text(if (admin.credentialStatus.modelConfigured) "Model credential (configured)" else "Model credential") },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics {
                            contentDescription = "Model credential input"
                            testTag = "credential"
                        },
                )
                OutlinedSecureTextField(
                    state = ttsCredentialState,
                    label = { Text(if (admin.credentialStatus.ttsConfigured) "TTS credential (configured)" else "TTS credential") },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics {
                            contentDescription = "TTS credential input"
                            testTag = "tts-credential"
                        },
                )
            }
            Column(
                Modifier.weight(0.72f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Runtime", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SingleChoiceSegmentedButtonRow {
                    RuntimeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = admin.mode == mode,
                            onClick = { controller.updateAdmin { it.copy(mode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(index, RuntimeMode.entries.size),
                        ) {
                            Text(mode.name)
                        }
                    }
                }
                AdminTextField("Ear device", admin.earDevice) { value -> controller.updateAdmin { it.copy(earDevice = value) } }
                AdminTextField("Direction device", admin.directionDevice) { value -> controller.updateAdmin { it.copy(directionDevice = value) } }
                Text(
                    "Build 0.1.0 | ${admin.mode.name} | Sessions ${admin.diagnosticSessions} | ${admin.diagnosticOutcome.name}",
                    color = Color(0xFFB9C3C0),
                )
                Spacer(Modifier.weight(1f))
                if (admin.recoveryRequired) {
                    Button(
                        onClick = controller::retryCleanup,
                        colors = ButtonDefaults.buttonColors(containerColor = Coral),
                        modifier = Modifier.testTag("retry-cleanup"),
                    ) {
                        Text("Retry cleanup")
                    }
                }
                Button(
                    onClick = {},
                    modifier = Modifier.holdAction(ADMIN_HOLD_MILLIS, controller::confirmCalibration),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39796C)),
                ) {
                    Text(if (admin.calibrationConfirmed) "Calibration confirmed" else "Hold calibration")
                }
                if (admin.resetConfirmation) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = controller::confirmReset, colors = ButtonDefaults.buttonColors(containerColor = Coral)) { Text("Confirm reset") }
                        OutlinedButton(onClick = controller::cancelReset) { Text("Cancel") }
                    }
                } else {
                    OutlinedButton(onClick = controller::requestReset) { Text("Clear all") }
                }
                Button(onClick = controller::closeAdmin, modifier = Modifier.align(Alignment.End)) { Text("Done") }
            }
        }
    }
}

@Composable
private fun AdminTextField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(512)) },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun Modifier.holdAction(
    durationMillis: Long,
    action: () -> Unit,
    onPressedChanged: (Boolean) -> Unit = {},
): Modifier = pointerInput(durationMillis, action, onPressedChanged) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        onPressedChanged(true)
        try {
            val heldForDuration = withTimeoutOrNull(durationMillis) {
                waitForUpOrCancellation()
                false
            } ?: true
            if (heldForDuration) {
                action()
                waitForUpOrCancellation()
            }
        } finally {
            onPressedChanged(false)
        }
    }
}
