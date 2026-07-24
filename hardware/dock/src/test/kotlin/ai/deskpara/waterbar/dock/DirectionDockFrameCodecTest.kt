package ai.deskpara.waterbar.dock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class DirectionDockFrameCodecTest {
    @Test
    fun `given direction transport contract when inspected then UUIDs and GATT roles are exact`() {
        assertEquals("8f3a0001-7c2d-4d6b-9f34-6e5a2b1c0001", DirectionDockTransport.SERVICE_UUID)
        assertEquals("8f3a0002-7c2d-4d6b-9f34-6e5a2b1c0001", DirectionDockTransport.RX_UUID)
        assertEquals("8f3a0003-7c2d-4d6b-9f34-6e5a2b1c0001", DirectionDockTransport.TX_UUID)
        assertEquals(DirectionGattProperty.WRITE, DirectionDockTransport.RX_PROPERTY)
        assertEquals(DirectionWriteType.WITH_RESPONSE, DirectionDockTransport.RX_WRITE_TYPE)
        assertEquals(DirectionGattProperty.NOTIFY, DirectionDockTransport.TX_PROPERTY)
    }

    @Test
    fun `given standard CRC input when calculated then CCITT FALSE known answer matches`() {
        assertEquals(0x29b1, DirectionDockCodec.crc16CcittFalse("123456789".encodeToByteArray()))
    }

    @Test
    fun `given hello command when encoded then maximum fields and little endian CRC match golden`() {
        val frame = DirectionFrame(
            sequence = 0x1234,
            message = DirectionMessage.Hello(clientCapabilities = 0x0003),
        )

        val encoded = DirectionDockCodec.encode(frame)

        assertEquals("da7a01010034120203009886", encoded.toHex())
        assertEquals(frame, assertSuccess(DirectionDockCodec.decode(encoded)))
    }

    @Test
    fun `given every command and event when round tripped then payload types remain exact`() {
        val correlated = listOf(
            DirectionMessage.Hello(0xffff),
            DirectionMessage.Ping,
            DirectionMessage.Mode(0x7f),
            DirectionMessage.Turn(0x02),
            DirectionMessage.Home,
            DirectionMessage.ClearFault,
            DirectionMessage.Stop,
            DirectionMessage.Capabilities(0x1234),
            DirectionMessage.Ack(DirectionCommandType.TURN, 0),
            DirectionMessage.Nack(DirectionCommandType.HOME, 0x44),
            DirectionMessage.Completed(DirectionCommandType.TURN, 0),
        )
        val unsolicited = listOf(
            DirectionMessage.Doa(sector = 2, confidence = 100),
            DirectionMessage.Orientation(sector = 2, angleDeciDegrees = -100),
            DirectionMessage.Fault(code = 1, latched = true),
            DirectionMessage.State(mode = 1, safe = false),
        )

        correlated.forEach { message ->
            val frame = DirectionFrame(sequence = 65535, flags = 0xa5, message = message)
            assertEquals(frame, assertSuccess(DirectionDockCodec.decode(DirectionDockCodec.encode(frame))))
        }
        unsolicited.forEach { message ->
            val frame = DirectionFrame(sequence = 0, message = message)
            assertEquals(frame, assertSuccess(DirectionDockCodec.decode(DirectionDockCodec.encode(frame))))
        }
    }

    @Test
    fun `given signed orientation and confidence boundaries when encoded then values are exact`() {
        listOf(-32768, 32767).forEach { angle ->
            val frame = DirectionFrame(0, message = DirectionMessage.Orientation(255, angle))
            assertEquals(frame, assertSuccess(DirectionDockCodec.decode(DirectionDockCodec.encode(frame))))
        }
        listOf(0, 100).forEach { confidence ->
            val frame = DirectionFrame(0, message = DirectionMessage.Doa(255, confidence))
            assertEquals(frame, assertSuccess(DirectionDockCodec.decode(DirectionDockCodec.encode(frame))))
        }
    }

    @Test
    fun `given invalid confidence when encoded or decoded then range is rejected`() {
        listOf(-1, 101).forEach { confidence ->
            val failure = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                DirectionDockCodec.encode(DirectionFrame(0, message = DirectionMessage.Doa(0, confidence)))
            }
            assertEquals("confidence must be in 0..100", failure.message)
        }
        val valid = DirectionDockCodec.encode(DirectionFrame(0, message = DirectionMessage.Doa(2, 100)))
        valid[9] = 101.toByte()
        rewriteCrc(valid)

        assertFailure(DirectionDecodeError.INVALID_PAYLOAD, DirectionDockCodec.decode(valid))
    }

    @Test
    fun `given corrupt CRC length version type payload and sequence when decoded then each is rejected`() {
        val valid = DirectionDockCodec.encode(DirectionFrame(7, message = DirectionMessage.Turn(2)))
        val corruptMagic = valid.copyOf().also { it[0] = 0xdb.toByte() }
        val corruptCrc = valid.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val corruptLength = valid.copyOf().also { it[7] = 2 }
        val corruptVersion = valid.copyOf().also { it[2] = 2; rewriteCrc(it) }
        val corruptType = valid.copyOf().also { it[3] = 0x55; rewriteCrc(it) }
        val corruptPayload = DirectionDockCodec.encode(DirectionFrame(0, message = DirectionMessage.State(1, true)))
            .also { it[9] = 2; rewriteCrc(it) }
        val corruptSequence = valid.copyOf().also { it[5] = 0; it[6] = 0; rewriteCrc(it) }
        val unsolicitedSequence = DirectionDockCodec.encode(DirectionFrame(0, message = DirectionMessage.Doa(2, 100)))
            .also { it[5] = 1; rewriteCrc(it) }
        val unknownCommandInAck = DirectionDockCodec.encode(
            DirectionFrame(7, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)),
        ).also { it[8] = 0x55; rewriteCrc(it) }

        assertFailure(DirectionDecodeError.WRONG_MAGIC, DirectionDockCodec.decode(corruptMagic))
        assertFailure(DirectionDecodeError.CRC_MISMATCH, DirectionDockCodec.decode(corruptCrc))
        assertFailure(DirectionDecodeError.LENGTH_MISMATCH, DirectionDockCodec.decode(corruptLength))
        assertFailure(DirectionDecodeError.UNSUPPORTED_VERSION, DirectionDockCodec.decode(corruptVersion))
        assertFailure(DirectionDecodeError.UNKNOWN_TYPE, DirectionDockCodec.decode(corruptType))
        assertFailure(DirectionDecodeError.INVALID_PAYLOAD, DirectionDockCodec.decode(corruptPayload))
        assertFailure(DirectionDecodeError.INVALID_SEQUENCE, DirectionDockCodec.decode(corruptSequence))
        assertFailure(DirectionDecodeError.INVALID_SEQUENCE, DirectionDockCodec.decode(unsolicitedSequence))
        assertFailure(DirectionDecodeError.INVALID_PAYLOAD, DirectionDockCodec.decode(unknownCommandInAck))
    }

    @Test
    fun `given structural length boundaries when decoded then oversized and truncated frames are rejected`() {
        val maxSizeUnknown = ByteArray(DirectionDockCodec.MAX_FRAME_BYTES).also {
            it[0] = 0xda.toByte()
            it[1] = 0x7a
            it[2] = 1
            it[3] = 0x55
            it[7] = DirectionDockCodec.MAX_PAYLOAD_BYTES.toByte()
            rewriteCrc(it)
        }

        assertFailure(DirectionDecodeError.UNKNOWN_TYPE, DirectionDockCodec.decode(maxSizeUnknown))
        assertFailure(DirectionDecodeError.FRAME_SIZE, DirectionDockCodec.decode(ByteArray(9)))
        assertFailure(DirectionDecodeError.FRAME_SIZE, DirectionDockCodec.decode(ByteArray(20)))
    }

    @Test
    fun `given valid CRC but wrong payload size when decoded then every message type rejects it`() {
        val invalidPayloads = mapOf(
            0x01 to byteArrayOf(1),
            0x02 to byteArrayOf(1),
            0x10 to byteArrayOf(),
            0x20 to byteArrayOf(),
            0x21 to byteArrayOf(1),
            0x22 to byteArrayOf(1),
            0x7f to byteArrayOf(1),
            0x81 to byteArrayOf(1),
            0x82 to byteArrayOf(0x20),
            0x83 to byteArrayOf(0x20),
            0x84 to byteArrayOf(0x20),
            0x90 to byteArrayOf(1),
            0x91 to byteArrayOf(1, 2),
            0x92 to byteArrayOf(1),
            0x93 to byteArrayOf(1),
        )

        invalidPayloads.forEach { (type, payload) ->
            val sequence = if (type in 0x90..0x93) 0 else 1

            assertFailure(DirectionDecodeError.INVALID_PAYLOAD, DirectionDockCodec.decode(rawFrame(type, sequence, payload)))
        }
    }

    private fun assertSuccess(result: DirectionDecodeResult): DirectionFrame {
        return assertInstanceOf(DirectionDecodeResult.Success::class.java, result).frame
    }

    private fun assertFailure(expected: DirectionDecodeError, result: DirectionDecodeResult) {
        assertEquals(expected, assertInstanceOf(DirectionDecodeResult.Failure::class.java, result).error)
    }

    private fun rewriteCrc(frame: ByteArray) {
        val payloadLength = frame[7].toInt() and 0xff
        val crcIndex = 8 + payloadLength
        val crc = DirectionDockCodec.crc16CcittFalse(frame.copyOfRange(2, crcIndex))
        frame[crcIndex] = (crc and 0xff).toByte()
        frame[crcIndex + 1] = (crc ushr 8).toByte()
    }

    private fun rawFrame(type: Int, sequence: Int, payload: ByteArray): ByteArray {
        val frame = ByteArray(10 + payload.size)
        frame[0] = 0xda.toByte()
        frame[1] = 0x7a
        frame[2] = 1
        frame[3] = type.toByte()
        frame[5] = sequence.toByte()
        frame[6] = (sequence ushr 8).toByte()
        frame[7] = payload.size.toByte()
        payload.copyInto(frame, destinationOffset = 8)
        rewriteCrc(frame)
        return frame
    }

    private fun ByteArray.toHex(): String = joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
}
