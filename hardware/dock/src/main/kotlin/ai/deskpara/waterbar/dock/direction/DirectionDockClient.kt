package ai.deskpara.waterbar.dock.direction

import ai.deskpara.waterbar.dock.DirectionCommandType
import ai.deskpara.waterbar.dock.DirectionCorrelationGuard
import ai.deskpara.waterbar.dock.DirectionDecodeResult
import ai.deskpara.waterbar.dock.DirectionDockCodec
import ai.deskpara.waterbar.dock.DirectionDockTransport
import ai.deskpara.waterbar.dock.DirectionFrame
import ai.deskpara.waterbar.dock.DirectionGuardResult
import ai.deskpara.waterbar.dock.DirectionMessage
import ai.deskpara.waterbar.dock.DirectionSession
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class DirectionClientState { UNAVAILABLE, CONNECTING, HANDSHAKING, READY, FAULT_LATCHED, CLOSED }
enum class DirectionSector { LEFT, CENTER, RIGHT, UNKNOWN }

data class DirectionSectorCodes(
    val left: Int,
    val center: Int,
    val right: Int,
    val unknown: Int,
) {
    init {
        require(setOf(left, center, right, unknown).size == 4)
        require(listOf(left, center, right, unknown).all { it in 0..255 })
    }

    fun decode(value: Int): DirectionSector = when (value) {
        left -> DirectionSector.LEFT
        center -> DirectionSector.CENTER
        right -> DirectionSector.RIGHT
        else -> DirectionSector.UNKNOWN
    }

    fun encode(value: DirectionSector): Int = when (value) {
        DirectionSector.LEFT -> left
        DirectionSector.CENTER -> center
        DirectionSector.RIGHT -> right
        DirectionSector.UNKNOWN -> unknown
    }
}

data class StableDirection(val sector: DirectionSector, val confidence: Int)

enum class DirectionFailure {
    UNAVAILABLE,
    SUBSCRIPTION_FAILED,
    HANDSHAKE_TIMEOUT,
    PROTOCOL_ERROR,
    TRANSPORT_REJECTED,
    ACK_TIMEOUT,
    COMPLETION_TIMEOUT,
    NACK,
    FAULT_LATCHED,
    ALREADY_ORIENTED,
    NO_STABLE_DIRECTION,
    SEQUENCE_EXHAUSTED,
    DISCONNECTED,
    CANCELLED_BY_STOP,
    CLOSED,
}

sealed interface DirectionClientResult {
    data class Accepted(val sequence: Int, val status: Int) : DirectionClientResult
    /** A correlated protocol frame, not elapsed-time inference or physical evidence by itself. */
    data class ProtocolCompleted(val sequence: Int, val result: Int) : DirectionClientResult
    data class Failed(val reason: DirectionFailure, val detail: Int? = null) : DirectionClientResult
}

interface DirectionGattLink : Closeable {
    suspend fun subscribe(
        serviceUuid: String,
        rxUuid: String,
        txUuid: String,
        onNotification: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
    ): Boolean

    suspend fun write(rxUuid: String, frame: ByteArray): Boolean
}

fun interface DirectionConnectionFactory {
    suspend fun open(): DirectionGattLink?
}

class DirectionDockClient(
    private val scope: CoroutineScope,
    private val connections: DirectionConnectionFactory,
    private val sectorCodes: DirectionSectorCodes,
    private val nowMs: () -> Long,
    private val clientCapabilities: Int = 0x0003,
) : Closeable {
    private val operations = Mutex()
    private val guardLock = Any()
    private val guard = DirectionCorrelationGuard(maxPending = 4)
    private val generation = AtomicLong(0)
    private val activeOperation = AtomicReference<Job?>(null)
    private val notifications = Channel<Notification>(Channel.UNLIMITED)
    private val waiters = ConcurrentHashMap<Int, Channel<DirectionGuardResult>>()
    private val doaWindow = DirectionDoaWindow(sectorCodes)
    private val mutableState = MutableStateFlow(DirectionClientState.UNAVAILABLE)
    private val mutableCapabilities = MutableStateFlow<Int?>(null)
    private val mutableFault = MutableStateFlow<Int?>(null)
    private val mutableDirections = MutableSharedFlow<StableDirection>(extraBufferCapacity = 4)
    private var link: DirectionGattLink? = null
    private var session: DirectionSession? = null
    private var receiver: Job? = null
    private var nextSequence = 1
    private var orientationLocked = false
    private var closed = false

    val state: StateFlow<DirectionClientState> = mutableState.asStateFlow()
    val capabilities: StateFlow<Int?> = mutableCapabilities.asStateFlow()
    val fault: StateFlow<Int?> = mutableFault.asStateFlow()
    val stableDirections: SharedFlow<StableDirection> = mutableDirections.asSharedFlow()

    suspend fun connect(): DirectionClientResult = operations.withLock {
        if (closed) return@withLock DirectionClientResult.Failed(DirectionFailure.CLOSED)
        link?.let { return@withLock DirectionClientResult.Accepted(0, 0) }
        mutableState.value = DirectionClientState.CONNECTING
        val opened = connections.open() ?: return@withLock fail(DirectionFailure.UNAVAILABLE)
        val linkGeneration = generation.incrementAndGet()
        val subscribed = opened.subscribe(
            DirectionDockTransport.SERVICE_UUID,
            DirectionDockTransport.RX_UUID,
            DirectionDockTransport.TX_UUID,
            onNotification = { bytes ->
                notifications.trySend(Notification(linkGeneration, bytes.copyOf(), nowMs()))
            },
            onDisconnect = { scope.launch { handleDisconnect(opened, linkGeneration) } },
        )
        if (!subscribed || closed) {
            opened.close()
            return@withLock fail(if (closed) DirectionFailure.CLOSED else DirectionFailure.SUBSCRIPTION_FAILED)
        }
        link = opened
        session = synchronized(guardLock) { guard.openSession() }
        nextSequence = 1
        orientationLocked = false
        receiver = scope.launch { receiveLoop(linkGeneration) }
        mutableState.value = DirectionClientState.HANDSHAKING
        when (val handshake = execute(DirectionMessage.Hello(clientCapabilities), requireCompletion = false)) {
            is DirectionClientResult.Accepted -> {
                mutableState.value = DirectionClientState.READY
                handshake
            }
            else -> {
                disconnectCurrent()
                fail(DirectionFailure.HANDSHAKE_TIMEOUT)
            }
        }
    }

    suspend fun turnToStableDirection(): DirectionClientResult {
        val stable = doaWindow.current() ?: return DirectionClientResult.Failed(DirectionFailure.NO_STABLE_DIRECTION)
        if (stable.sector == DirectionSector.UNKNOWN) {
            return DirectionClientResult.Failed(DirectionFailure.NO_STABLE_DIRECTION)
        }
        return turn(stable.sector)
    }

    suspend fun turn(sector: DirectionSector): DirectionClientResult = runOperation {
        if (orientationLocked) return@runOperation DirectionClientResult.Failed(DirectionFailure.ALREADY_ORIENTED)
        if (mutableFault.value != null) return@runOperation DirectionClientResult.Failed(DirectionFailure.FAULT_LATCHED)
        val result = execute(DirectionMessage.Turn(sectorCodes.encode(sector)), requireCompletion = true)
        if (result is DirectionClientResult.ProtocolCompleted) orientationLocked = true
        result
    }

    suspend fun home(): DirectionClientResult = runOperation {
        if (mutableFault.value != null) return@runOperation DirectionClientResult.Failed(DirectionFailure.FAULT_LATCHED)
        execute(DirectionMessage.Home, requireCompletion = true)
    }

    suspend fun clearFault(): DirectionClientResult = runOperation {
        val result = execute(DirectionMessage.ClearFault, requireCompletion = true)
        if (result is DirectionClientResult.ProtocolCompleted) {
            mutableFault.value = null
            mutableState.value = DirectionClientState.READY
        }
        result
    }

    suspend fun stopPriority(): DirectionClientResult {
        activeOperation.getAndSet(null)?.cancel(CancellationException("priority STOP"))
        return operations.withLock { execute(DirectionMessage.Stop, requireCompletion = false) }
    }

    override fun close() {
        if (closed) return
        closed = true
        activeOperation.getAndSet(null)?.cancel()
        disconnectCurrent()
        notifications.close()
        mutableState.value = DirectionClientState.CLOSED
    }

    private suspend fun runOperation(block: suspend () -> DirectionClientResult): DirectionClientResult {
        val job = currentCoroutineContext()[Job]
        activeOperation.set(job)
        return try {
            operations.withLock {
                if (closed) DirectionClientResult.Failed(DirectionFailure.CLOSED)
                else if (link == null) DirectionClientResult.Failed(DirectionFailure.UNAVAILABLE)
                else block()
            }
        } catch (cancelled: CancellationException) {
            if (closed) DirectionClientResult.Failed(DirectionFailure.CLOSED)
            else throw cancelled
        } finally {
            activeOperation.compareAndSet(job, null)
        }
    }

    private suspend fun execute(
        message: DirectionMessage.Command,
        requireCompletion: Boolean,
    ): DirectionClientResult {
        val activeLink = link ?: return DirectionClientResult.Failed(DirectionFailure.UNAVAILABLE)
        val activeSession = session ?: return DirectionClientResult.Failed(DirectionFailure.UNAVAILABLE)
        val sequence = allocateSequence() ?: return DirectionClientResult.Failed(DirectionFailure.SEQUENCE_EXHAUSTED)
        val frame = DirectionFrame(sequence, message = message)
        val tracked = synchronized(guardLock) { guard.track(activeSession, frame) }
        if (tracked !is DirectionGuardResult.Tracked) return DirectionClientResult.Failed(DirectionFailure.PROTOCOL_ERROR)
        val responses = Channel<DirectionGuardResult>(Channel.UNLIMITED)
        waiters[sequence] = responses
        return try {
            if (!activeLink.write(DirectionDockTransport.RX_UUID, DirectionDockCodec.encode(frame))) {
                return DirectionClientResult.Failed(DirectionFailure.TRANSPORT_REJECTED)
            }
            if (message is DirectionMessage.Hello) {
                return awaitCapabilities(sequence, responses)
            }
            val accepted = awaitAck(sequence, responses)
            if (accepted !is DirectionClientResult.Accepted || !requireCompletion) return accepted
            awaitCompletion(sequence, responses)
        } finally {
            waiters.remove(sequence)?.close()
        }
    }

    private suspend fun awaitCapabilities(
        sequence: Int,
        responses: Channel<DirectionGuardResult>,
    ): DirectionClientResult = withTimeoutOrNull(ACK_TIMEOUT_MS) {
        while (true) {
            when (val result = responses.receive()) {
                is DirectionGuardResult.CapabilitiesReceived -> {
                    mutableCapabilities.value = result.capabilities
                    return@withTimeoutOrNull DirectionClientResult.Accepted(sequence, 0)
                }
                is DirectionGuardResult.NegativeAcknowledgement ->
                    return@withTimeoutOrNull DirectionClientResult.Failed(DirectionFailure.NACK, result.reason)
                else -> Unit
            }
        }
        @Suppress("UNREACHABLE_CODE") DirectionClientResult.Failed(DirectionFailure.PROTOCOL_ERROR)
    } ?: DirectionClientResult.Failed(DirectionFailure.HANDSHAKE_TIMEOUT)

    private suspend fun awaitAck(
        sequence: Int,
        responses: Channel<DirectionGuardResult>,
    ): DirectionClientResult = withTimeoutOrNull(ACK_TIMEOUT_MS) {
        while (true) {
            when (val result = responses.receive()) {
                is DirectionGuardResult.Acknowledged ->
                    return@withTimeoutOrNull DirectionClientResult.Accepted(sequence, result.status)
                is DirectionGuardResult.NegativeAcknowledgement ->
                    return@withTimeoutOrNull DirectionClientResult.Failed(DirectionFailure.NACK, result.reason)
                else -> Unit
            }
        }
        @Suppress("UNREACHABLE_CODE") DirectionClientResult.Failed(DirectionFailure.PROTOCOL_ERROR)
    } ?: DirectionClientResult.Failed(DirectionFailure.ACK_TIMEOUT)

    private suspend fun awaitCompletion(
        sequence: Int,
        responses: Channel<DirectionGuardResult>,
    ): DirectionClientResult = withTimeoutOrNull(COMPLETION_TIMEOUT_MS) {
        while (true) {
            when (val result = responses.receive()) {
                is DirectionGuardResult.CompletionFrameAccepted ->
                    return@withTimeoutOrNull DirectionClientResult.ProtocolCompleted(sequence, result.result)
                is DirectionGuardResult.NegativeAcknowledgement ->
                    return@withTimeoutOrNull DirectionClientResult.Failed(DirectionFailure.NACK, result.reason)
                else -> Unit
            }
        }
        @Suppress("UNREACHABLE_CODE") DirectionClientResult.Failed(DirectionFailure.PROTOCOL_ERROR)
    } ?: DirectionClientResult.Failed(DirectionFailure.COMPLETION_TIMEOUT)

    private suspend fun receiveLoop(receiverGeneration: Long) {
        for (notification in notifications) {
            if (notification.generation != receiverGeneration || generation.get() != receiverGeneration) continue
            val decoded = DirectionDockCodec.decode(notification.bytes)
            if (decoded !is DirectionDecodeResult.Success) continue
            val activeSession = session ?: continue
            val result = synchronized(guardLock) { guard.receive(activeSession, decoded.frame) }
            when (result) {
                is DirectionGuardResult.Unsolicited -> handleUnsolicited(result.message, notification.receivedAtMs)
                is DirectionGuardResult.Acknowledged -> waiters[result.sequence]?.trySend(result)
                is DirectionGuardResult.NegativeAcknowledgement -> waiters[result.sequence]?.trySend(result)
                is DirectionGuardResult.CompletionFrameAccepted -> waiters[result.sequence]?.trySend(result)
                is DirectionGuardResult.CapabilitiesReceived -> waiters[result.sequence]?.trySend(result)
                else -> Unit
            }
        }
    }

    private fun handleUnsolicited(message: DirectionMessage.UnsolicitedEvent, receivedAtMs: Long) {
        when (message) {
            is DirectionMessage.Doa -> doaWindow.add(message.sector, message.confidence, receivedAtMs)
                ?.let(mutableDirections::tryEmit)
            is DirectionMessage.Fault -> if (message.latched) {
                mutableFault.value = message.code
                mutableState.value = DirectionClientState.FAULT_LATCHED
            }
            is DirectionMessage.Orientation, is DirectionMessage.State -> Unit
        }
    }

    private suspend fun handleDisconnect(disconnected: DirectionGattLink, disconnectedGeneration: Long) {
        operations.withLock {
            if (closed || generation.get() != disconnectedGeneration || link !== disconnected) return@withLock
            disconnectCurrent()
            mutableState.value = DirectionClientState.UNAVAILABLE
        }
    }

    private fun disconnectCurrent() {
        generation.incrementAndGet()
        receiver?.cancel()
        receiver = null
        session?.let { activeSession -> synchronized(guardLock) { guard.closeSession(activeSession) } }
        session = null
        waiters.values.forEach(Channel<DirectionGuardResult>::close)
        waiters.clear()
        link?.close()
        link = null
        mutableCapabilities.value = null
        orientationLocked = false
    }

    private fun allocateSequence(): Int? = if (nextSequence > 0xffff) null else nextSequence++

    private fun fail(reason: DirectionFailure): DirectionClientResult.Failed {
        mutableState.value = if (closed) DirectionClientState.CLOSED else DirectionClientState.UNAVAILABLE
        return DirectionClientResult.Failed(reason)
    }

    private data class Notification(val generation: Long, val bytes: ByteArray, val receivedAtMs: Long)

    companion object {
        const val ACK_TIMEOUT_MS = 1_000L
        const val COMPLETION_TIMEOUT_MS = 3_000L
    }
}

class DirectionDoaWindow(private val codes: DirectionSectorCodes) {
    private val samples = ArrayDeque<Sample>()
    private var stable: StableDirection? = null

    @Synchronized
    fun add(sectorCode: Int, confidence: Int, nowMs: Long): StableDirection? {
        require(confidence in 0..100)
        while (samples.firstOrNull()?.timestampMs?.let { nowMs - it > WINDOW_MS } == true) samples.removeFirst()
        samples.addLast(Sample(codes.decode(sectorCode), confidence, nowMs))
        while (samples.size > SAMPLE_COUNT) samples.removeFirst()
        if (samples.size != SAMPLE_COUNT) return null
        val winner = DirectionSector.entries.maxBy { candidate ->
            samples.count { it.sector == candidate && it.confidence >= MIN_CONFIDENCE }
        }
        val matching = samples.filter { it.sector == winner && it.confidence >= MIN_CONFIDENCE }
        if (winner == DirectionSector.UNKNOWN || matching.size < REQUIRED_AGREEMENT) return null
        return StableDirection(winner, matching.minOf(Sample::confidence)).also { stable = it }
    }

    @Synchronized
    fun current(): StableDirection? = stable

    private data class Sample(val sector: DirectionSector, val confidence: Int, val timestampMs: Long)

    companion object {
        const val WINDOW_MS = 500L
        const val SAMPLE_COUNT = 5
        const val REQUIRED_AGREEMENT = 4
        const val MIN_CONFIDENCE = 70
    }
}
