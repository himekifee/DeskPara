package ai.deskpara.waterbar.dock

enum class LegacyEarAction {
    RELAX,
    SLEEPY,
    ALERT,
    LISTEN,
    HAPPY,
    TWITCH,
    CONFUSED,
}

enum class LegacyGattProperty {
    WRITE,
    WRITE_NO_RESPONSE,
}

enum class LegacyAndroidWriteType {
    DEFAULT,
}

enum class LegacyWriteBoundary {
    ONE_COMPLETE_PACKET,
}

object LegacyEarTransport {
    const val DEVICE_NAME = "CatEars"
    const val SERVICE_UUID = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val RX_UUID = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
    const val ANDROID_WRITE_TYPE_DEFAULT = 2
    val RX_PROPERTIES: Set<LegacyGattProperty> = setOf(
        LegacyGattProperty.WRITE,
        LegacyGattProperty.WRITE_NO_RESPONSE,
    )
}

class LegacyEarEncodedWrite internal constructor(packet: ByteArray) {
    private val encodedPacket = packet.copyOf()

    val bytes: ByteArray
        get() = encodedPacket.copyOf()

    val writeType: LegacyAndroidWriteType = LegacyAndroidWriteType.DEFAULT
    val boundary: LegacyWriteBoundary = LegacyWriteBoundary.ONE_COMPLETE_PACKET
}

internal sealed interface LegacyEarWireCommand {
    data class SetAngle(val channel: Int, val angle: Int) : LegacyEarWireCommand

    data object Reset : LegacyEarWireCommand

    data object Happy : LegacyEarWireCommand

    data object Listen : LegacyEarWireCommand

    data object SaveNeutral : LegacyEarWireCommand

    data object Excited : LegacyEarWireCommand

    data object Curious : LegacyEarWireCommand

    data object Alert : LegacyEarWireCommand

    data object Shy : LegacyEarWireCommand

    data class SetPose(
        val angle1: Int,
        val angle2: Int,
        val angle3: Int,
        val angle4: Int,
    ) : LegacyEarWireCommand
}

object LegacyEarCodec {
    private const val TAG = 0xca
    private const val MIN_ANGLE = 30
    private const val MAX_ANGLE = 120

    fun encode(action: LegacyEarAction): LegacyEarEncodedWrite = encodeWire(
        when (action) {
            LegacyEarAction.RELAX,
            LegacyEarAction.SLEEPY,
            -> LegacyEarWireCommand.Reset

            LegacyEarAction.ALERT -> LegacyEarWireCommand.Alert
            LegacyEarAction.LISTEN -> LegacyEarWireCommand.Listen
            LegacyEarAction.HAPPY -> LegacyEarWireCommand.Happy
            LegacyEarAction.TWITCH,
            LegacyEarAction.CONFUSED,
            -> LegacyEarWireCommand.Curious
        },
    )

    internal fun encodeWire(command: LegacyEarWireCommand): LegacyEarEncodedWrite {
        val packet = when (command) {
            is LegacyEarWireCommand.SetAngle -> {
                require(command.channel in 1..4) { "channel must be in 1..4" }
                requireAngle(command.angle)
                byteArrayOf(TAG.toByte(), 0x10, command.channel.toByte(), command.angle.toByte())
            }

            LegacyEarWireCommand.Reset -> barePacket(0x11)
            LegacyEarWireCommand.Happy -> barePacket(0x12)
            LegacyEarWireCommand.Listen -> barePacket(0x13)
            LegacyEarWireCommand.SaveNeutral -> barePacket(0x14)
            LegacyEarWireCommand.Excited -> barePacket(0x15)
            LegacyEarWireCommand.Curious -> barePacket(0x16)
            LegacyEarWireCommand.Alert -> barePacket(0x17)
            LegacyEarWireCommand.Shy -> barePacket(0x18)
            is LegacyEarWireCommand.SetPose -> {
                val angles = listOf(command.angle1, command.angle2, command.angle3, command.angle4)
                angles.forEach(::requireAngle)
                byteArrayOf(
                    TAG.toByte(),
                    0x19,
                    command.angle1.toByte(),
                    command.angle2.toByte(),
                    command.angle3.toByte(),
                    command.angle4.toByte(),
                )
            }
        }
        return LegacyEarEncodedWrite(packet)
    }

    private fun barePacket(opcode: Int): ByteArray = byteArrayOf(TAG.toByte(), opcode.toByte(), 0, 0)

    private fun requireAngle(angle: Int) {
        require(angle in MIN_ANGLE..MAX_ANGLE) { "angle must be in $MIN_ANGLE..$MAX_ANGLE" }
    }
}
