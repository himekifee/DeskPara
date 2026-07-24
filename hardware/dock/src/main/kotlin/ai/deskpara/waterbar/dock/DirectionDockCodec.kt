package ai.deskpara.waterbar.dock

enum class DirectionDecodeError {
    FRAME_SIZE,
    WRONG_MAGIC,
    UNSUPPORTED_VERSION,
    LENGTH_MISMATCH,
    CRC_MISMATCH,
    UNKNOWN_TYPE,
    INVALID_PAYLOAD,
    INVALID_SEQUENCE,
}

sealed interface DirectionDecodeResult {
    data class Success(val frame: DirectionFrame) : DirectionDecodeResult

    data class Failure(val error: DirectionDecodeError) : DirectionDecodeResult
}

enum class DirectionGattProperty {
    WRITE,
    NOTIFY,
}

enum class DirectionWriteType {
    WITH_RESPONSE,
}

object DirectionDockTransport {
    const val SERVICE_UUID = "8f3a0001-7c2d-4d6b-9f34-6e5a2b1c0001"
    const val RX_UUID = "8f3a0002-7c2d-4d6b-9f34-6e5a2b1c0001"
    const val TX_UUID = "8f3a0003-7c2d-4d6b-9f34-6e5a2b1c0001"
    val RX_PROPERTY = DirectionGattProperty.WRITE
    val RX_WRITE_TYPE = DirectionWriteType.WITH_RESPONSE
    val TX_PROPERTY = DirectionGattProperty.NOTIFY
}

object DirectionDockCodec {
    const val MAX_PAYLOAD_BYTES = 9
    const val MAX_FRAME_BYTES = 19
    private const val MIN_FRAME_BYTES = 10
    private const val VERSION = 1

    fun encode(frame: DirectionFrame): ByteArray {
        val payload = encodePayload(frame.message)
        check(payload.size <= MAX_PAYLOAD_BYTES)
        val output = ByteArray(MIN_FRAME_BYTES + payload.size)
        output[0] = 0xda.toByte()
        output[1] = 0x7a
        output[2] = VERSION.toByte()
        output[3] = frame.message.type.toByte()
        output[4] = frame.flags.toByte()
        output[5] = frame.sequence.toByte()
        output[6] = (frame.sequence ushr 8).toByte()
        output[7] = payload.size.toByte()
        payload.copyInto(output, destinationOffset = 8)
        val crcIndex = 8 + payload.size
        val crc = crc16CcittFalse(output.copyOfRange(2, crcIndex))
        output[crcIndex] = crc.toByte()
        output[crcIndex + 1] = (crc ushr 8).toByte()
        return output
    }

    fun decode(input: ByteArray): DirectionDecodeResult {
        if (input.size !in MIN_FRAME_BYTES..MAX_FRAME_BYTES) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.FRAME_SIZE)
        }
        if (input[0].unsigned() != 0xda || input[1].unsigned() != 0x7a) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.WRONG_MAGIC)
        }
        if (input[2].unsigned() != VERSION) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.UNSUPPORTED_VERSION)
        }
        val payloadLength = input[7].unsigned()
        if (payloadLength > MAX_PAYLOAD_BYTES || input.size != MIN_FRAME_BYTES + payloadLength) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.LENGTH_MISMATCH)
        }
        val crcIndex = 8 + payloadLength
        val expectedCrc = input[crcIndex].unsigned() or (input[crcIndex + 1].unsigned() shl 8)
        val actualCrc = crc16CcittFalse(input.copyOfRange(2, crcIndex))
        if (actualCrc != expectedCrc) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.CRC_MISMATCH)
        }
        val decodedMessage = decodeMessage(input[3].unsigned(), input.copyOfRange(8, crcIndex))
        if (decodedMessage is MessageDecode.Failure) {
            return DirectionDecodeResult.Failure(decodedMessage.error)
        }
        val message = (decodedMessage as MessageDecode.Success).message
        val sequence = input[5].unsigned() or (input[6].unsigned() shl 8)
        val validSequence = when (message) {
            is DirectionMessage.UnsolicitedEvent -> sequence == 0
            else -> sequence != 0
        }
        if (!validSequence) {
            return DirectionDecodeResult.Failure(DirectionDecodeError.INVALID_SEQUENCE)
        }
        return DirectionDecodeResult.Success(DirectionFrame(sequence, input[4].unsigned(), message))
    }

    fun crc16CcittFalse(bytes: ByteArray): Int {
        var crc = 0xffff
        bytes.forEach { byte ->
            crc = crc xor (byte.unsigned() shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xffff
                } else {
                    (crc shl 1) and 0xffff
                }
            }
        }
        return crc
    }

    private fun encodePayload(message: DirectionMessage): ByteArray = when (message) {
        is DirectionMessage.Hello -> u16Le(message.clientCapabilities)
        DirectionMessage.Ping -> byteArrayOf()
        is DirectionMessage.Mode -> byteArrayOf(message.mode.toByte())
        is DirectionMessage.Turn -> byteArrayOf(message.sector.toByte())
        DirectionMessage.Home -> byteArrayOf()
        DirectionMessage.ClearFault -> byteArrayOf()
        DirectionMessage.Stop -> byteArrayOf()
        is DirectionMessage.Capabilities -> u16Le(message.capabilities)
        is DirectionMessage.Ack -> commandValue(message.commandType, message.status)
        is DirectionMessage.Nack -> commandValue(message.commandType, message.reason)
        is DirectionMessage.Completed -> commandValue(message.commandType, message.result)
        is DirectionMessage.Doa -> byteArrayOf(message.sector.toByte(), message.confidence.toByte())
        is DirectionMessage.Orientation -> byteArrayOf(
            message.sector.toByte(),
            message.angleDeciDegrees.toByte(),
            (message.angleDeciDegrees ushr 8).toByte(),
        )

        is DirectionMessage.Fault -> byteArrayOf(message.code.toByte(), message.latched.toWireByte())
        is DirectionMessage.State -> byteArrayOf(message.mode.toByte(), message.safe.toWireByte())
    }

    private fun decodeMessage(type: Int, payload: ByteArray): MessageDecode = when (type) {
        0x01 -> payload.u16Message { DirectionMessage.Hello(it) }
        0x02 -> payload.emptyMessage(DirectionMessage.Ping)
        0x10 -> payload.u8Message { DirectionMessage.Mode(it) }
        0x20 -> payload.u8Message { DirectionMessage.Turn(it) }
        0x21 -> payload.emptyMessage(DirectionMessage.Home)
        0x22 -> payload.emptyMessage(DirectionMessage.ClearFault)
        0x7f -> payload.emptyMessage(DirectionMessage.Stop)
        0x81 -> payload.u16Message { DirectionMessage.Capabilities(it) }
        0x82 -> payload.commandEvent { command, value -> DirectionMessage.Ack(command, value) }
        0x83 -> payload.commandEvent { command, value -> DirectionMessage.Nack(command, value) }
        0x84 -> payload.commandEvent { command, value -> DirectionMessage.Completed(command, value) }
        0x90 -> if (payload.size == 2 && payload[1].unsigned() <= 100) {
            MessageDecode.Success(DirectionMessage.Doa(payload[0].unsigned(), payload[1].unsigned()))
        } else {
            MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)
        }

        0x91 -> if (payload.size == 3) {
            val angle = (payload[1].unsigned() or (payload[2].unsigned() shl 8)).toShort().toInt()
            MessageDecode.Success(DirectionMessage.Orientation(payload[0].unsigned(), angle))
        } else {
            MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)
        }

        0x92 -> payload.booleanMessage { code, value -> DirectionMessage.Fault(code, value) }
        0x93 -> payload.booleanMessage { mode, value -> DirectionMessage.State(mode, value) }
        else -> MessageDecode.Failure(DirectionDecodeError.UNKNOWN_TYPE)
    }

    private fun u16Le(value: Int): ByteArray = byteArrayOf(value.toByte(), (value ushr 8).toByte())

    private fun commandValue(command: DirectionCommandType, value: Int): ByteArray =
        byteArrayOf(command.wireValue.toByte(), value.toByte())

    private fun ByteArray.emptyMessage(message: DirectionMessage): MessageDecode =
        if (isEmpty()) MessageDecode.Success(message) else MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)

    private fun ByteArray.u8Message(factory: (Int) -> DirectionMessage): MessageDecode =
        if (size == 1) MessageDecode.Success(factory(this[0].unsigned())) else MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)

    private fun ByteArray.u16Message(factory: (Int) -> DirectionMessage): MessageDecode =
        if (size == 2) MessageDecode.Success(factory(this[0].unsigned() or (this[1].unsigned() shl 8)))
        else MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)

    private fun ByteArray.commandEvent(factory: (DirectionCommandType, Int) -> DirectionMessage): MessageDecode {
        if (size != 2) return MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)
        val command = DirectionCommandType.fromWire(this[0].unsigned())
            ?: return MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)
        return MessageDecode.Success(factory(command, this[1].unsigned()))
    }

    private fun ByteArray.booleanMessage(factory: (Int, Boolean) -> DirectionMessage): MessageDecode {
        if (size != 2 || this[1].unsigned() !in 0..1) {
            return MessageDecode.Failure(DirectionDecodeError.INVALID_PAYLOAD)
        }
        return MessageDecode.Success(factory(this[0].unsigned(), this[1].unsigned() == 1))
    }

    private sealed interface MessageDecode {
        data class Success(val message: DirectionMessage) : MessageDecode

        data class Failure(val error: DirectionDecodeError) : MessageDecode
    }
}

private fun Byte.unsigned(): Int = toInt() and 0xff

private fun Boolean.toWireByte(): Byte = if (this) 1 else 0
