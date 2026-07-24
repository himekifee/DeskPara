package ai.deskpara.waterbar.dock.direction

import ai.deskpara.waterbar.dock.DirectionCommandType
import ai.deskpara.waterbar.dock.DirectionDecodeResult
import ai.deskpara.waterbar.dock.DirectionDockCodec
import ai.deskpara.waterbar.dock.DirectionFrame
import ai.deskpara.waterbar.dock.DirectionMessage
import java.util.concurrent.CopyOnWriteArrayList

enum class PeripheralResponse {
    HAPPY,
    ACK_ONLY,
    NACK,
    COMPLETION_BEFORE_ACK,
    SILENT,
    WRITE_REJECTED,
}

class AdversarialDirectionPeripheral : DirectionGattLink {
    val evidenceClass: String = "fake"
    val evidenceDescription: String = "simulated protocol COMPLETED frame"
    val writes = CopyOnWriteArrayList<DirectionFrame>()
    var serviceUuid: String? = null
    var rxUuid: String? = null
    var txUuid: String? = null
    var subscribeResult = true
    var closeCalls = 0
    var defaultResponse = PeripheralResponse.HAPPY
    val commandResponses = mutableMapOf<DirectionCommandType, PeripheralResponse>()
    private var notification: (ByteArray) -> Unit = {}
    private var disconnected: () -> Unit = {}

    override suspend fun subscribe(
        serviceUuid: String,
        rxUuid: String,
        txUuid: String,
        onNotification: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
    ): Boolean {
        this.serviceUuid = serviceUuid
        this.rxUuid = rxUuid
        this.txUuid = txUuid
        notification = onNotification
        disconnected = onDisconnect
        return subscribeResult
    }

    override suspend fun write(rxUuid: String, frame: ByteArray): Boolean {
        val decoded = DirectionDockCodec.decode(frame) as? DirectionDecodeResult.Success ?: return false
        val command = decoded.frame.message as? DirectionMessage.Command ?: return false
        writes += decoded.frame
        val response = commandResponses[command.commandType] ?: defaultResponse
        if (response == PeripheralResponse.WRITE_REJECTED) return false
        if (command is DirectionMessage.Hello && response == PeripheralResponse.HAPPY) {
            emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Capabilities(0x0003)))
            return true
        }
        when (response) {
            PeripheralResponse.HAPPY -> {
                emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Ack(command.commandType, 0)))
                if (command.commandType in COMPLETING_COMMANDS) {
                    emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Completed(command.commandType, 0)))
                }
            }
            PeripheralResponse.ACK_ONLY ->
                emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Ack(command.commandType, 0)))
            PeripheralResponse.NACK ->
                emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Nack(command.commandType, 1)))
            PeripheralResponse.COMPLETION_BEFORE_ACK ->
                emit(DirectionFrame(decoded.frame.sequence, message = DirectionMessage.Completed(command.commandType, 0)))
            PeripheralResponse.SILENT, PeripheralResponse.WRITE_REJECTED -> Unit
        }
        return true
    }

    fun emit(frame: DirectionFrame) = notification(DirectionDockCodec.encode(frame))
    fun emitRaw(bytes: ByteArray) = notification(bytes.copyOf())
    fun disconnect() = disconnected()

    override fun close() {
        closeCalls += 1
    }

    companion object {
        private val COMPLETING_COMMANDS = setOf(
            DirectionCommandType.MODE,
            DirectionCommandType.TURN,
            DirectionCommandType.HOME,
            DirectionCommandType.CLEAR_FAULT,
        )
    }
}

class FakeDirectionConnectionFactory(vararg peripherals: AdversarialDirectionPeripheral) : DirectionConnectionFactory {
    private val queue = ArrayDeque(peripherals.toList())
    var openCalls = 0
    override suspend fun open(): DirectionGattLink? {
        openCalls += 1
        return queue.removeFirstOrNull()
    }
}
