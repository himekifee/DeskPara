package ai.deskpara.waterbar.dock

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class LegacyEarProtocolTest {
    @Test
    fun `given every semantic action when encoded then firmware packet mapping is exact`() {
        val expected = mapOf(
            LegacyEarAction.RELAX to "ca110000",
            LegacyEarAction.SLEEPY to "ca110000",
            LegacyEarAction.ALERT to "ca170000",
            LegacyEarAction.LISTEN to "ca130000",
            LegacyEarAction.HAPPY to "ca120000",
            LegacyEarAction.TWITCH to "ca160000",
            LegacyEarAction.CONFUSED to "ca160000",
        )

        expected.forEach { (action, hex) ->
            assertEquals(hex, LegacyEarCodec.encode(action).bytes.toHex())
        }
    }

    @Test
    fun `given firmware command forms when encoded then all golden packets match`() {
        val expected = mapOf(
            LegacyEarWireCommand.SetAngle(channel = 1, angle = 30) to "ca10011e",
            LegacyEarWireCommand.SetAngle(channel = 2, angle = 90) to "ca10025a",
            LegacyEarWireCommand.SetAngle(channel = 4, angle = 120) to "ca100478",
            LegacyEarWireCommand.Reset to "ca110000",
            LegacyEarWireCommand.Happy to "ca120000",
            LegacyEarWireCommand.Listen to "ca130000",
            LegacyEarWireCommand.SaveNeutral to "ca140000",
            LegacyEarWireCommand.Excited to "ca150000",
            LegacyEarWireCommand.Curious to "ca160000",
            LegacyEarWireCommand.Alert to "ca170000",
            LegacyEarWireCommand.Shy to "ca180000",
            LegacyEarWireCommand.SetPose(90, 80, 111, 101) to "ca195a506f65",
        )

        expected.forEach { (command, hex) ->
            assertEquals(hex, LegacyEarCodec.encodeWire(command).bytes.toHex())
        }
    }

    @Test
    fun `given boundary violations when encoded then channel and angle values are rejected`() {
        listOf(0, 5).forEach { channel ->
            assertThrows(IllegalArgumentException::class.java) {
                LegacyEarCodec.encodeWire(LegacyEarWireCommand.SetAngle(channel, 75))
            }
        }
        listOf(29, 121).forEach { angle ->
            assertThrows(IllegalArgumentException::class.java) {
                LegacyEarCodec.encodeWire(LegacyEarWireCommand.SetAngle(1, angle))
            }
            assertThrows(IllegalArgumentException::class.java) {
                LegacyEarCodec.encodeWire(LegacyEarWireCommand.SetPose(90, 80, angle, 101))
            }
        }
    }

    @Test
    fun `given every valid channel and angle when encoded then firmware range is accepted exactly`() {
        (1..4).forEach { channel ->
            (30..120).forEach { angle ->
                val packet = LegacyEarCodec.encodeWire(LegacyEarWireCommand.SetAngle(channel, angle)).bytes

                assertArrayEquals(
                    byteArrayOf(0xca.toByte(), 0x10, channel.toByte(), angle.toByte()),
                    packet,
                )
            }
        }
    }

    @Test
    fun `given transport contract when inspected then one default write has exact BLE identity`() {
        assertEquals("CatEars", LegacyEarTransport.DEVICE_NAME)
        assertEquals("6e400001-b5a3-f393-e0a9-e50e24dcca9e", LegacyEarTransport.SERVICE_UUID)
        assertEquals("6e400002-b5a3-f393-e0a9-e50e24dcca9e", LegacyEarTransport.RX_UUID)
        assertEquals(setOf(LegacyGattProperty.WRITE, LegacyGattProperty.WRITE_NO_RESPONSE), LegacyEarTransport.RX_PROPERTIES)
        assertEquals(LegacyAndroidWriteType.DEFAULT, LegacyEarCodec.encode(LegacyEarAction.RELAX).writeType)
        assertEquals(2, LegacyEarTransport.ANDROID_WRITE_TYPE_DEFAULT)
        assertEquals(LegacyWriteBoundary.ONE_COMPLETE_PACKET, LegacyEarCodec.encode(LegacyEarAction.RELAX).boundary)
    }

    @Test
    fun `given encoded write when caller mutates returned bytes then encoding remains immutable`() {
        val write = LegacyEarCodec.encode(LegacyEarAction.ALERT)
        val first = write.bytes

        first[0] = 0

        assertArrayEquals(byteArrayOf(0xca.toByte(), 0x17, 0, 0), write.bytes)
    }

    private fun ByteArray.toHex(): String = joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
}
