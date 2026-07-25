package ai.deskpara.waterbar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import ai.deskpara.waterbar.conversation.CleanupLane
import ai.deskpara.waterbar.conversation.CleanupPort
import ai.deskpara.waterbar.conversation.CleanupResult
import ai.deskpara.waterbar.conversation.ConversationEnvironment
import ai.deskpara.waterbar.conversation.ConversationOrchestrator
import ai.deskpara.waterbar.conversation.ConversationRuntime
import ai.deskpara.waterbar.conversation.DirectionDockPort
import ai.deskpara.waterbar.conversation.DirectionObservation
import ai.deskpara.waterbar.conversation.GatewayPerceptionPort
import ai.deskpara.waterbar.conversation.GatewayTurnPort
import ai.deskpara.waterbar.conversation.HotwordPort
import ai.deskpara.waterbar.conversation.LegacyEarPort
import ai.deskpara.waterbar.conversation.LifecycleCleanupCoordinator
import ai.deskpara.waterbar.conversation.LifecycleCleanupResources
import ai.deskpara.waterbar.conversation.MediaReleasePort
import ai.deskpara.waterbar.conversation.OfflineStoryEnvironment
import ai.deskpara.waterbar.conversation.PermissionPort
import ai.deskpara.waterbar.conversation.PlaybackPort
import ai.deskpara.waterbar.conversation.PortResult
import ai.deskpara.waterbar.conversation.ProcessDeathOrphanSweeper
import ai.deskpara.waterbar.conversation.RealTimeTimerPort
import ai.deskpara.waterbar.conversation.RuntimeConfiguration
import ai.deskpara.waterbar.conversation.RuntimeFailure
import ai.deskpara.waterbar.conversation.RuntimeMode
import ai.deskpara.waterbar.conversation.OrphanRecoveryCleanupPort
import ai.deskpara.waterbar.conversation.SessionPreparationPort
import ai.deskpara.waterbar.conversation.audio.AndroidAudioRuntime
import ai.deskpara.waterbar.conversation.audio.SingleOwnerAudio
import ai.deskpara.waterbar.conversation.audio.playback.AndroidWavPlayer
import ai.deskpara.waterbar.conversation.audio.playback.AssetFallbackWavSource
import ai.deskpara.waterbar.conversation.audio.playback.AssetMagicAudioSource
import ai.deskpara.waterbar.conversation.audio.playback.CharacterPlaybackPort
import ai.deskpara.waterbar.conversation.audio.playback.EphemeralTtsWavStore
import ai.deskpara.waterbar.conversation.audio.playback.FallbackWavSource
import ai.deskpara.waterbar.conversation.audio.playback.SingleOwnerPlaybackAudioGate
import ai.deskpara.waterbar.conversation.capture.CameraPermissionGate
import ai.deskpara.waterbar.conversation.capture.CameraXCaptureEngine
import ai.deskpara.waterbar.conversation.capture.EphemeralMediaRegistry
import ai.deskpara.waterbar.conversation.capture.PrivacyCaptureCoordinator
import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MonotonicClock
import ai.deskpara.waterbar.domain.SessionTrigger
import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.dock.direction.AndroidDirectionConnectionFactory
import ai.deskpara.waterbar.dock.direction.DirectionClientResult
import ai.deskpara.waterbar.dock.direction.DirectionDockClient
import ai.deskpara.waterbar.dock.direction.DirectionSectorCodes
import ai.deskpara.waterbar.dock.legacy.AndroidLegacyBlePlatform
import ai.deskpara.waterbar.dock.legacy.LegacyEarClient
import ai.deskpara.waterbar.dock.legacy.LegacyEarAdmission
import ai.deskpara.waterbar.dock.legacy.LegacyEarResult
import ai.deskpara.waterbar.gateway.model.GatewaySchemas
import ai.deskpara.waterbar.gateway.model.ModelGatewayConfig
import ai.deskpara.waterbar.gateway.GatewayClientFactory
import ai.deskpara.waterbar.gateway.tts.TtsGatewayConfig
import ai.deskpara.waterbar.gateway.tts.TtsFailure
import ai.deskpara.waterbar.gateway.tts.TtsGateway
import ai.deskpara.waterbar.gateway.tts.TtsResult
import ai.deskpara.waterbar.storage.DiagnosticOutcome
import ai.deskpara.waterbar.storage.DiagnosticsRepository
import ai.deskpara.waterbar.storage.StoredRuntimeMode
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import java.net.URI
import java.net.InetSocketAddress
import java.net.Proxy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class AndroidConversationRuntime @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val diagnostics: DiagnosticsRepository,
) : ConversationRuntime, Closeable {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val clock = MonotonicClock(SystemClock::elapsedRealtime)
    private val mutableMediaRoot = File(context.noBackupFilesDir, "session-media")
    private val orphanSweeper = ProcessDeathOrphanSweeper(mutableMediaRoot)
    private val startupRecoveryResourceKinds = orphanSweeper.sweep()
    private val audio = AndroidAudioRuntime.create(context.assets, scope, HOTWORD_ACTIVATION_ENABLED)
    private val lifecycleOwner = AtomicReference<LifecycleOwner?>(null)
    private val offlineMagicStore = EphemeralTtsWavStore(File(context.noBackupFilesDir, "offline-magic"))
    private val offlineMagicPlayer = AndroidWavPlayer(context)
    private val offlineMagicPlayback = CharacterPlaybackPort(
        tts = TtsGateway { TtsResult.Failure(TtsFailure.INVALID_WAV) },
        store = offlineMagicStore,
        player = offlineMagicPlayer,
        audioGate = SingleOwnerPlaybackAudioGate(audio),
        fallback = FallbackWavSource { null },
        magicAudioSource = AssetMagicAudioSource(context.assets),
    )
    private val offline = OfflineStoryEnvironment(
        context.assets,
        HotwordPort { audio.detections },
        offlineMagicPlayback::playMagicAudio,
    ).ports
    private val switching = SwitchingEnvironment(
        offline = offline,
        liveFactory = { configuration -> createLiveEnvironment(configuration) },
        clock = clock,
        hotword = HotwordPort { audio.detections },
        recoveryCleanup = OrphanRecoveryCleanupPort(orphanSweeper, clock::nowMs),
    )
    private val delegate = ConversationOrchestrator(
        scope,
        switching.ports,
        initialRecoveryResourceKinds = startupRecoveryResourceKinds,
        hotwordEnabled = HOTWORD_ACTIVATION_ENABLED,
    )
    private var diagnosticConfiguration = RuntimeConfiguration(RuntimeMode.OFFLINE)
    private var diagnosticStartedAtMs = 0L
    private var lastRecordedGeneration = -1L
    private val audioState = scope.launch {
        delegate.state.collect { state ->
            if (HOTWORD_ACTIVATION_ENABLED && state is ConversationState.Idle && state.hotwordArmed &&
                context.hasPermission(Manifest.permission.RECORD_AUDIO)
            ) {
                audio.armHotword()
            } else {
                audio.disarmHotword()
            }
        }
    }
    private val diagnosticState = scope.launch {
        delegate.state.collect { state ->
            Log.i(FLOW_LOG_TAG, "state=${state.javaClass.simpleName}")
            if (state is ConversationState.ClosingCleanup && state.generation.value != lastRecordedGeneration) {
                lastRecordedGeneration = state.generation.value
                val failure = delegate.failure.value
                diagnostics.recordSession(
                    runtimeMode = StoredRuntimeMode.valueOf(diagnosticConfiguration.mode.name),
                    endpointHost = if (diagnosticConfiguration.mode == RuntimeMode.LIVE) {
                        runCatching { URI(diagnosticConfiguration.modelBaseUrl).host.orEmpty() }.getOrDefault("")
                    } else {
                        ""
                    },
                    stateCategory = "closing_cleanup",
                    durationMs = (clock.nowMs() - diagnosticStartedAtMs).coerceAtLeast(0),
                    outcome = failure.toDiagnosticOutcome(),
                    fallbackDelta = if (failure == null) 0 else 1,
                )
            }
        }
    }
    private val diagnosticFailure = scope.launch {
        delegate.failure.collect { failure ->
            if (failure != null) Log.w(FLOW_LOG_TAG, "failure=${failure.name}")
        }
    }

    override val state = delegate.state
    override val failure = delegate.failure
    override val trace = delegate.trace

    override fun start(configuration: RuntimeConfiguration, trigger: SessionTrigger) {
        diagnosticConfiguration = configuration.copy(credential = "", ttsCredential = "")
        diagnosticStartedAtMs = clock.nowMs()
        delegate.start(configuration, trigger)
    }
    override fun cancel() = delegate.cancel()
    override fun retryCleanup() = delegate.retryCleanup()

    override fun lifecycleStopped() {
        scope.launch { audio.disarmHotword() }
        delegate.lifecycleStopped()
    }

    override fun audioPermissionChanged(granted: Boolean) {
        scope.launch {
            val idle = delegate.state.value as? ConversationState.Idle
            if (HOTWORD_ACTIVATION_ENABLED && granted && idle?.hotwordArmed == true) audio.armHotword()
            else audio.disarmHotword()
        }
    }

    fun lifecycleOwnerChanged(owner: LifecycleOwner?) {
        lifecycleOwner.set(owner)
    }

    override fun close() {
        audioState.cancel()
        diagnosticState.cancel()
        diagnosticFailure.cancel()
        switching.close()
        offlineMagicPlayer.stop()
        offlineMagicStore.invalidate()
        audio.close()
        delegate.close()
        scope.cancel()
    }

    private fun createLiveEnvironment(configuration: RuntimeConfiguration): ConversationEnvironment? {
        val owner = lifecycleOwner.get() ?: return null
        return runCatching {
            val proxy = context.configuredHttpProxy()
            val schemas = GatewaySchemas.parse(
                context.assets.open("turn-response-v1.schema.json").bufferedReader().use { it.readText() },
                context.assets.open("perception-result-v1.schema.json").bufferedReader().use { it.readText() },
            )
            val turnModel = GatewayClientFactory.model(
                ModelGatewayConfig.create(configuration.modelBaseUrl, configuration.modelId, configuration.credential),
                schemas,
                proxy,
                ::debugGatewayLog,
            )
            val perceptionModel = GatewayClientFactory.model(
                ModelGatewayConfig.create(configuration.modelBaseUrl, configuration.perceptionModelId, configuration.credential),
                schemas,
                proxy,
                ::debugGatewayLog,
            )
            val tts = GatewayClientFactory.tts(
                TtsGatewayConfig.create(configuration.ttsUrl, configuration.ttsCredential.ifBlank { null }),
                proxy,
                ::debugGatewayLog,
            )
            LiveEnvironment(context, owner, scope, clock, audio, turnModel, perceptionModel, tts).ports
        }.onFailure { error ->
            debugGatewayLog(
                "live_environment_failure type=${error.javaClass.simpleName} message=${error.message.orEmpty()}",
            )
        }.getOrNull()
    }
}

private fun Context.configuredHttpProxy(): Proxy? {
    val value = Settings.Global.getString(contentResolver, "http_proxy")
        ?.takeUnless { it.isBlank() || it == "null" || it == ":0" }
        ?: return null
    val separator = value.lastIndexOf(':')
    if (separator <= 0 || separator == value.lastIndex) return null
    val host = value.substring(0, separator).removePrefix("[").removeSuffix("]")
    val port = value.substring(separator + 1).toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null
    return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
}

private const val FLOW_LOG_TAG = "DeskParaFlow"
private const val HOTWORD_ACTIVATION_ENABLED = false
private const val DEBUG_LOG_CHUNK_BYTES = 3_500

private fun debugGatewayLog(message: String) {
    if (!BuildConfig.DEBUG) return
    val chunks = message.logcatChunks()
    chunks.forEachIndexed { index, chunk ->
        Log.i(FLOW_LOG_TAG, "debug_response chunk=${index + 1}/${chunks.size} $chunk")
    }
}

private fun String.logcatChunks(): List<String> {
    if (isEmpty()) return listOf("")
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < length) {
        var end = start
        var bytes = 0
        while (end < length) {
            val codePoint = codePointAt(end)
            val encodedBytes = String(Character.toChars(codePoint)).encodeToByteArray().size
            if (bytes + encodedBytes > DEBUG_LOG_CHUNK_BYTES && end > start) break
            bytes += encodedBytes
            end += Character.charCount(codePoint)
        }
        chunks += substring(start, end)
        start = end
    }
    return chunks
}

private fun RuntimeFailure?.toDiagnosticOutcome(): DiagnosticOutcome = when (this) {
    null -> DiagnosticOutcome.SUCCEEDED
    RuntimeFailure.MODEL_TIMEOUT,
    RuntimeFailure.PERCEPTION_TIMEOUT,
    RuntimeFailure.TTS_TIMEOUT,
    RuntimeFailure.CLEANUP_TIMEOUT,
    -> DiagnosticOutcome.TIMEOUT
    RuntimeFailure.CONFIGURATION_REQUIRED,
    RuntimeFailure.LIVE_ADAPTER_UNAVAILABLE,
    RuntimeFailure.PERMISSION_DENIED,
    -> DiagnosticOutcome.UNAVAILABLE
    RuntimeFailure.MODEL_INVALID_PAYLOAD,
    RuntimeFailure.MODEL_FAILED,
    RuntimeFailure.TTS_FAILED,
    RuntimeFailure.CAPTURE_DENIED,
    RuntimeFailure.CAPTURE_NO_INPUT,
    RuntimeFailure.CAPTURE_FAILED,
    RuntimeFailure.PERCEPTION_INVALID_PAYLOAD,
    RuntimeFailure.PERCEPTION_FAILED,
    RuntimeFailure.PREPARATION_FAILED,
    -> DiagnosticOutcome.FALLBACK
}

private class SwitchingEnvironment(
    private val offline: ConversationEnvironment,
    private val liveFactory: (RuntimeConfiguration) -> ConversationEnvironment?,
    clock: MonotonicClock,
    hotword: HotwordPort,
    recoveryCleanup: CleanupPort,
) : Closeable {
    private val active = AtomicReference(offline)
    val ports = ConversationEnvironment(
        clock = clock,
        timers = RealTimeTimerPort(clock),
        hotword = hotword,
        permissions = PermissionPort { active.get().permissions.ensureRequestedPermissions() },
        preparation = SessionPreparationPort { configuration, trigger ->
            val selected = when (configuration.mode) {
                RuntimeMode.OFFLINE, RuntimeMode.DEMO -> offline
                RuntimeMode.LIVE -> liveFactory(configuration)
                    ?: return@SessionPreparationPort PortResult.Failure(RuntimeFailure.LIVE_ADAPTER_UNAVAILABLE)
            }
            active.set(selected)
            selected.preparation.prepare(configuration, trigger)
        },
        turns = ai.deskpara.waterbar.conversation.TurnPort { token, history, closing ->
            active.get().turns.request(token, history, closing)
        },
        perception = ai.deskpara.waterbar.conversation.PerceptionPort { token, request, media ->
            active.get().perception.perceive(token, request, media)
        },
        playback = object : PlaybackPort {
            override suspend fun play(token: EffectToken, reply: String) = active.get().playback.play(token, reply)
            override suspend fun playMagicAudio(token: EffectToken, audio: MagicAudio) =
                active.get().playback.playMagicAudio(token, audio)
            override suspend fun stop() = active.get().playback.stop()
        },
        capture = ai.deskpara.waterbar.conversation.CapturePort { token, request ->
            active.get().capture.capture(token, request)
        },
        cleanup = ai.deskpara.waterbar.conversation.CleanupPort { token, reason ->
            if (reason == CloseReason.CLEANUP_RECOVERY) {
                val selected = active.get()
                val result = if (selected === offline) {
                    recoveryCleanup.cleanup(token, reason)
                } else {
                    selected.cleanup.cleanup(token, reason)
                }
                if (result is CleanupResult.Succeeded) active.compareAndSet(selected, offline)
                return@CleanupPort result
            }
            val selected = active.get()
            selected.cleanup.cleanup(token, reason).also { result ->
                if (result is CleanupResult.Succeeded) active.compareAndSet(selected, offline)
            }
        },
        mediaRelease = MediaReleasePort { media -> active.get().mediaRelease.release(media) },
        ears = object : LegacyEarPort {
            override suspend fun prepareForSession(): PortResult<Unit> = active.get().ears.prepareForSession()

            override suspend fun playAction(action: EarAction): PortResult<Unit> = active.get().ears.playAction(action)
        },
        direction = DirectionDockPort { active.get().direction.orientOnce() },
    )

    override fun close() {
        active.set(offline)
    }
}

private class LiveEnvironment(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    scope: CoroutineScope,
    clock: MonotonicClock,
    audio: SingleOwnerAudio,
    turnModel: ai.deskpara.waterbar.gateway.model.ModelGateway,
    perceptionModel: ai.deskpara.waterbar.gateway.model.ModelGateway,
    tts: ai.deskpara.waterbar.gateway.tts.TtsGateway,
) : Closeable {
    private val root = File(context.noBackupFilesDir, "session-media/${UUID.randomUUID()}").apply { mkdirs() }
    private val registry = EphemeralMediaRegistry()
    private val ttsStore = EphemeralTtsWavStore(File(root, "tts"))
    private val player = AndroidWavPlayer(context)
    private val camera = CameraXCaptureEngine(
        context,
        lifecycleOwner,
        CameraPermissionGate { context.hasPermission(Manifest.permission.CAMERA) },
    )
    private val capture = PrivacyCaptureCoordinator(
        speech = { seconds, output -> audio.capture(seconds, output) },
        camera = camera,
        allocate = { kind, source -> allocate(kind, source) },
        registry = registry,
    )
    private val ears = LegacyEarClient(scope, AndroidLegacyBlePlatform(context), LegacyEarAdmission.ALL)
    private val direction = DirectionDockClient(
        scope,
        AndroidDirectionConnectionFactory(context),
        DirectionSectorCodes(left = 1, center = 2, right = 3, unknown = 0),
        clock::nowMs,
    )
    private val tracedTts = TtsGateway { request ->
        val startedAtMs = clock.nowMs()
        when (val result = tts.synthesize(request)) {
            is TtsResult.Success -> result.also {
                Log.i(FLOW_LOG_TAG, "tts_gateway_success duration_ms=${clock.nowMs() - startedAtMs}")
            }
            is TtsResult.Failure -> result.also {
                Log.w(
                    FLOW_LOG_TAG,
                    "tts_gateway_failure=${result.reason.name} duration_ms=${clock.nowMs() - startedAtMs}",
                )
            }
        }
    }
    private val playback = CharacterPlaybackPort(
        tracedTts,
        ttsStore,
        player,
        SingleOwnerPlaybackAudioGate(audio),
        AssetFallbackWavSource(context.assets),
        magicAudioSource = AssetMagicAudioSource(context.assets),
    )
    private val resources = AndroidCleanupResources(root, registry, ttsStore, playback, player, audio, camera, ears, direction)

    val ports = ConversationEnvironment(
        clock = clock,
        timers = RealTimeTimerPort(clock),
        hotword = HotwordPort { emptyFlow() },
        permissions = PermissionPort {
            if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) PortResult.Success(Unit)
            else PortResult.Failure(RuntimeFailure.PERMISSION_DENIED)
        },
        preparation = SessionPreparationPort { _, _ -> PortResult.Success(Unit) },
        turns = GatewayTurnPort(
            turnModel,
            reportFailure = { Log.w(FLOW_LOG_TAG, "turn_gateway_failure=${it.name}") },
            reportSuccess = { Log.i(FLOW_LOG_TAG, "turn_gateway_success") },
        ),
        perception = GatewayPerceptionPort(
            perceptionModel,
            reportFailure = { Log.w(FLOW_LOG_TAG, "perception_gateway_failure=${it.name}") },
            reportSuccess = { Log.i(FLOW_LOG_TAG, "perception_gateway_success") },
        ),
        playback = playback,
        capture = capture,
        cleanup = LifecycleCleanupCoordinator(resources, clock::nowMs),
        mediaRelease = MediaReleasePort { media ->
            media.filterNot(registry::consume).mapTo(linkedSetOf()) { "media" }
        },
        ears = object : LegacyEarPort {
            override suspend fun prepareForSession(): PortResult<Unit> = when (ears.prepareForSession()) {
                LegacyEarResult.Prepared,
                is LegacyEarResult.TimelineAccepted,
                is LegacyEarResult.TransportAccepted,
                LegacyEarResult.Queued,
                -> PortResult.Success(Unit)
                is LegacyEarResult.Failed -> PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
            }

            override suspend fun playAction(action: EarAction): PortResult<Unit> {
                val result = ears.playAction(action)
                Log.i(
                    FLOW_LOG_TAG,
                    "ear_action=${action.name.lowercase()} result=${result.javaClass.simpleName}",
                )
                return when (result) {
                    LegacyEarResult.Prepared,
                    is LegacyEarResult.TimelineAccepted,
                    is LegacyEarResult.TransportAccepted,
                    LegacyEarResult.Queued,
                    -> PortResult.Success(Unit)
                    is LegacyEarResult.Failed -> PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
                }
            }
        },
        direction = DirectionDockPort {
            if (direction.connect() is DirectionClientResult.Failed) {
                PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
            } else {
                val stable = withTimeoutOrNull(2_000) { direction.stableDirections.first() }
                if (stable == null || direction.turnToStableDirection() is DirectionClientResult.Failed) {
                    PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
                } else {
                    PortResult.Success(DirectionObservation(stable.sector.name.lowercase(), stable.confidence))
                }
            }
        },
    )

    override fun close() = resources.close()

    private fun allocate(kind: MediaKind, source: Boolean): File {
        val extension = when (kind) {
            MediaKind.AUDIO -> "wav"
            MediaKind.IMAGE -> "jpg"
            MediaKind.VIDEO -> "mp4"
        }
        return File(root, "${UUID.randomUUID()}${if (source) ".source" else ""}.$extension")
    }
}

private class AndroidCleanupResources(
    private val root: File,
    private val registry: EphemeralMediaRegistry,
    private val ttsStore: EphemeralTtsWavStore,
    private val playback: CharacterPlaybackPort,
    private val player: AndroidWavPlayer,
    private val audio: SingleOwnerAudio,
    private val camera: CameraXCaptureEngine,
    private val ears: LegacyEarClient,
    private val direction: DirectionDockClient,
) : LifecycleCleanupResources, Closeable {
    private val active = ConcurrentHashMap.newKeySet<String>().apply {
        addAll(CleanupLane.entries.map(CleanupLane::resourceKind))
    }

    override suspend fun invalidate(token: EffectToken, reason: CloseReason) {
        registry.invalidate()
        ttsStore.invalidate()
    }

    override suspend fun stop(lane: CleanupLane) {
        when (lane) {
            CleanupLane.NETWORK -> {
                direction.stopPriority()
                direction.close()
                ears.disconnectControlled()
                ears.close()
            }
            CleanupLane.PLAYER -> playback.stop()
            CleanupLane.AUDIO -> audio.stopAll()
            CleanupLane.CAMERA -> camera.close()
        }
        active -= lane.resourceKind
    }

    override suspend fun forceClose(lane: CleanupLane) {
        when (lane) {
            CleanupLane.NETWORK -> {
                direction.close()
                ears.close()
            }
            CleanupLane.PLAYER -> player.stop()
            CleanupLane.AUDIO -> audio.close()
            CleanupLane.CAMERA -> camera.close()
        }
        active -= lane.resourceKind
    }

    override suspend fun deleteSessionFiles(): Set<String> {
        val remaining = registry.cleanup() + ttsStore.cleanup()
        root.walkBottomUp().forEach { file -> if (file != root) file.delete() }
        root.delete()
        return remaining + if (root.exists()) setOf("media") else emptySet()
    }

    override suspend fun remainingResourceKinds(): Set<String> = active.toSet()

    override fun close() {
        registry.invalidate()
        ttsStore.invalidate()
        player.stop()
        direction.close()
        ears.close()
        root.walkBottomUp().forEach(File::delete)
        active.clear()
    }
}

private fun Context.hasPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@Module
@InstallIn(SingletonComponent::class)
abstract class AndroidConversationModule {
    @Binds
    @Singleton
    abstract fun bindConversationRuntime(runtime: AndroidConversationRuntime): ConversationRuntime
}
