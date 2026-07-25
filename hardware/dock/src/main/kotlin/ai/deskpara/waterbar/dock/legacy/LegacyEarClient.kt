package ai.deskpara.waterbar.dock.legacy

import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.dock.LegacyEarAction
import ai.deskpara.waterbar.dock.LegacyEarCodec
import ai.deskpara.waterbar.dock.LegacyEarTransport
import ai.deskpara.waterbar.dock.LegacyEarWireCommand
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

enum class LegacyEarTransportState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    DISCOVERING,
    READY,
    WRITING,
    UNAVAILABLE,
    FAILED,
    CLOSED,
}

enum class LegacyEarFailure {
    PERMISSION_DENIED,
    BLUETOOTH_UNAVAILABLE,
    DEVICE_NOT_FOUND,
    CONNECT_FAILED,
    SERVICE_MISSING,
    CHARACTERISTIC_MISSING,
    WRITE_FAILED,
    CLOSED,
}

sealed interface LegacyEarResult {
    /** The GATT transport accepted a packet. This is never physical completion. */
    data class TransportAccepted(val sentAction: LegacyEarAction, val qualificationFallback: Boolean) : LegacyEarResult
    data class TimelineAccepted(val action: EarAction, val frameCount: Int) : LegacyEarResult
    data object Prepared : LegacyEarResult
    data object Queued : LegacyEarResult
    data class Failed(val reason: LegacyEarFailure) : LegacyEarResult
}

fun interface LegacyEarAdmission {
    fun allows(action: LegacyEarAction): Boolean

    companion object {
        val ALL = LegacyEarAdmission { true }

        val RESET_ONLY = LegacyEarAdmission { action ->
            action == LegacyEarAction.RELAX || action == LegacyEarAction.SLEEPY
        }

        internal fun verifiedForTests(actions: Set<LegacyEarAction>): LegacyEarAdmission =
            LegacyEarAdmission { it in actions || it == LegacyEarAction.RELAX || it == LegacyEarAction.SLEEPY }
    }
}

interface LegacyBlePlatform {
    suspend fun scan(deviceName: String): LegacyBleScanResult
    suspend fun connect(device: LegacyBleDevice): LegacyBleConnectResult
}

@JvmInline
value class LegacyBleDevice(val opaqueId: String)

sealed interface LegacyBleScanResult {
    data class Found(val device: LegacyBleDevice) : LegacyBleScanResult
    data class Failed(val reason: LegacyEarFailure) : LegacyBleScanResult
}

sealed interface LegacyBleConnectResult {
    data class Connected(val link: LegacyGattLink) : LegacyBleConnectResult
    data class Failed(val reason: LegacyEarFailure) : LegacyBleConnectResult
}

sealed interface LegacyDiscoveryResult {
    data object Ready : LegacyDiscoveryResult
    data class Failed(val reason: LegacyEarFailure) : LegacyDiscoveryResult
}

interface LegacyGattLink : Closeable {
    suspend fun discover(serviceUuid: String, characteristicUuid: String): LegacyDiscoveryResult
    suspend fun write(characteristicUuid: String, packet: ByteArray, writeType: Int): Boolean
    fun setUnexpectedDisconnectListener(listener: () -> Unit)
}

class LegacyEarClient(
    private val scope: CoroutineScope,
    private val platform: LegacyBlePlatform,
    private val admission: LegacyEarAdmission = LegacyEarAdmission.RESET_ONLY,
    private val elapsedRealtimeMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : Closeable {
    private val io = Mutex()
    private val pending = AtomicReference<LegacyEarAction?>(null)
    private val generation = AtomicLong(0)
    private val mutableState = MutableStateFlow(LegacyEarTransportState.DISCONNECTED)
    private var link: LegacyGattLink? = null
    private var disconnectJob: Job? = null
    private var resetBeforeNextAction = false
    private var closed = false
    private var lastFailure = LegacyEarFailure.CONNECT_FAILED

    val state: StateFlow<LegacyEarTransportState> = mutableState.asStateFlow()

    suspend fun send(action: LegacyEarAction): LegacyEarResult {
        if (!io.tryLock()) {
            pending.set(action)
            return LegacyEarResult.Queued
        }
        return try {
            var current: LegacyEarAction? = action
            var firstResult: LegacyEarResult? = null
            while (current != null) {
                val result = sendNow(current)
                if (firstResult == null) firstResult = result
                current = pending.getAndSet(null)
            }
            checkNotNull(firstResult)
        } finally {
            io.unlock()
        }
    }

    suspend fun prepareForSession(): LegacyEarResult {
        io.lock()
        return try {
            if (closed) return LegacyEarResult.Failed(LegacyEarFailure.CLOSED)
            if (ensureConnected() == null) failureForState() else LegacyEarResult.Prepared
        } finally {
            io.unlock()
        }
    }

    suspend fun playAction(action: EarAction): LegacyEarResult {
        io.lock()
        return try {
            if (closed) return LegacyEarResult.Failed(LegacyEarFailure.CLOSED)
            pending.set(null)
            val active = ensureConnected() ?: return failureForState()
            resetBeforeNextAction = false
            val startedAtMs = elapsedRealtimeMs()
            var frameCount = 0
            for (frame in CatEarActionCatalog.timeline(action)) {
                val elapsedMs = elapsedRealtimeMs() - startedAtMs
                val waitMs = frame.offsetMs - elapsedMs
                if (waitMs > 0) wait(waitMs)
                if (closed) return LegacyEarResult.Failed(LegacyEarFailure.CLOSED)

                val pose = CatEarActionCatalog.absolutePose(frame.deltas)
                val write = LegacyEarCodec.encodeWire(
                    LegacyEarWireCommand.SetPose(pose[0], pose[1], pose[2], pose[3]),
                )
                mutableState.value = LegacyEarTransportState.WRITING
                if (!active.write(
                        LegacyEarTransport.RX_UUID,
                        write.bytes,
                        LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT,
                    )
                ) {
                    lastFailure = LegacyEarFailure.WRITE_FAILED
                    clearLink(LegacyEarTransportState.FAILED)
                    return LegacyEarResult.Failed(LegacyEarFailure.WRITE_FAILED)
                }
                frameCount += 1
            }
            mutableState.value = LegacyEarTransportState.READY
            LegacyEarResult.TimelineAccepted(action, frameCount)
        } finally {
            io.unlock()
        }
    }

    suspend fun disconnectControlled() {
        io.lock()
        try {
            if (closed) return
            link?.let { active ->
                runCatching {
                    mutableState.value = LegacyEarTransportState.WRITING
                    val reset = LegacyEarCodec.encode(LegacyEarAction.RELAX)
                    active.write(
                        LegacyEarTransport.RX_UUID,
                        reset.bytes,
                        LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT,
                    )
                }
            }
            clearLink(if (closed) LegacyEarTransportState.CLOSED else LegacyEarTransportState.DISCONNECTED)
        } finally {
            io.unlock()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        pending.set(null)
        generation.incrementAndGet()
        disconnectJob?.cancel()
        disconnectJob = null
        link?.close()
        link = null
        mutableState.value = LegacyEarTransportState.CLOSED
    }

    private suspend fun sendNow(requested: LegacyEarAction): LegacyEarResult {
        if (closed) return LegacyEarResult.Failed(LegacyEarFailure.CLOSED)
        val active = ensureConnected() ?: return failureForState()
        if (resetBeforeNextAction) {
            val reset = LegacyEarCodec.encode(LegacyEarAction.RELAX)
            mutableState.value = LegacyEarTransportState.WRITING
            if (!active.write(LegacyEarTransport.RX_UUID, reset.bytes, LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT)) {
                clearLink(LegacyEarTransportState.FAILED)
                return LegacyEarResult.Failed(LegacyEarFailure.WRITE_FAILED)
            }
            resetBeforeNextAction = false
        }
        val qualified = admission.allows(requested)
        val sent = if (qualified) requested else LegacyEarAction.RELAX
        val write = LegacyEarCodec.encode(sent)
        mutableState.value = LegacyEarTransportState.WRITING
        val accepted = active.write(
            LegacyEarTransport.RX_UUID,
            write.bytes,
            LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT,
        )
        if (closed) return LegacyEarResult.Failed(LegacyEarFailure.CLOSED)
        mutableState.value = if (accepted) LegacyEarTransportState.READY else LegacyEarTransportState.FAILED
        return if (accepted) {
            LegacyEarResult.TransportAccepted(sent, qualificationFallback = !qualified)
        } else {
            lastFailure = LegacyEarFailure.WRITE_FAILED
            clearLink(LegacyEarTransportState.FAILED)
            LegacyEarResult.Failed(LegacyEarFailure.WRITE_FAILED)
        }
    }

    private suspend fun ensureConnected(): LegacyGattLink? {
        link?.let { return it }
        mutableState.value = LegacyEarTransportState.SCANNING
        val device = when (val result = platform.scan(LegacyEarTransport.DEVICE_NAME)) {
            is LegacyBleScanResult.Found -> result.device
            is LegacyBleScanResult.Failed -> {
                lastFailure = result.reason
                mutableState.value = if (result.reason == LegacyEarFailure.BLUETOOTH_UNAVAILABLE) {
                    LegacyEarTransportState.UNAVAILABLE
                } else {
                    LegacyEarTransportState.FAILED
                }
                return null
            }
        }
        if (closed) return null
        mutableState.value = LegacyEarTransportState.CONNECTING
        val connected = when (val result = platform.connect(device)) {
            is LegacyBleConnectResult.Connected -> result.link
            is LegacyBleConnectResult.Failed -> {
                lastFailure = result.reason
                mutableState.value = LegacyEarTransportState.FAILED
                return null
            }
        }
        if (closed) {
            connected.close()
            return null
        }
        mutableState.value = LegacyEarTransportState.DISCOVERING
        when (val discovery = connected.discover(LegacyEarTransport.SERVICE_UUID, LegacyEarTransport.RX_UUID)) {
            LegacyDiscoveryResult.Ready -> Unit
            is LegacyDiscoveryResult.Failed -> {
                lastFailure = discovery.reason
                connected.close()
                mutableState.value = LegacyEarTransportState.FAILED
                return null
            }
        }
        if (closed) {
            connected.close()
            return null
        }
        val connectedGeneration = generation.incrementAndGet()
        connected.setUnexpectedDisconnectListener {
            disconnectJob?.cancel()
            disconnectJob = scope.launch { handleUnexpectedDisconnect(connected, connectedGeneration) }
        }
        link = connected
        mutableState.value = LegacyEarTransportState.READY
        return connected
    }

    private suspend fun handleUnexpectedDisconnect(disconnected: LegacyGattLink, callbackGeneration: Long) {
        io.lock()
        try {
            if (closed || generation.get() != callbackGeneration || link !== disconnected) return
            disconnected.close()
            link = null
            generation.incrementAndGet()
            resetBeforeNextAction = true
            mutableState.value = LegacyEarTransportState.DISCONNECTED
        } finally {
            io.unlock()
        }
    }

    private fun clearLink(nextState: LegacyEarTransportState) {
        generation.incrementAndGet()
        disconnectJob?.cancel()
        disconnectJob = null
        link?.close()
        link = null
        mutableState.value = nextState
    }

    private fun failureForState(): LegacyEarResult.Failed = LegacyEarResult.Failed(
        if (mutableState.value == LegacyEarTransportState.CLOSED) LegacyEarFailure.CLOSED else lastFailure,
    )
}
