package ai.deskpara.waterbar.dock

import java.security.MessageDigest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class DockProtocolVectorTest {
    @Test
    fun `given authoritative codecs when vectors are generated then checked in canonical JSON is exact`() {
        val resource = requireNotNull(javaClass.getResource("/dock-protocol-vectors-v1.json"))
            .readText(Charsets.UTF_8)

        assertEquals(DockProtocolConformanceVectors.canonicalJson(), resource)
    }

    @Test
    fun `given canonical vector resource when hashed then pinned SHA256 is exact`() {
        val resource = requireNotNull(javaClass.getResource("/dock-protocol-vectors-v1.json"))
            .readBytes()
        val manifest = requireNotNull(javaClass.getResource("/dock-protocol-vectors-v1.json.sha256"))
            .readText(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(resource).toHex()

        assertEquals("$digest  dock-protocol-vectors-v1.json\n", manifest)
    }

    @Test
    fun `given every direction vector when decoded then typed frame round trips`() {
        DockProtocolConformanceVectors.directionFrames().forEach { (vector, frame) ->
            val decoded = DirectionDockCodec.decode(vector.bytes)

            assertEquals(frame, assertInstanceOf(DirectionDecodeResult.Success::class.java, decoded).frame, vector.id)
        }
    }
}

internal object DockProtocolConformanceVectors {
    fun vectorCount(): Int = allVectors().size

    fun canonicalJson(): String = buildString {
        append("{\"schemaVersion\":1,\"vectors\":[")
        allVectors().forEachIndexed { index, vector ->
            if (index > 0) append(',')
            append("{\"id\":\"")
            append(vector.id)
            append("\",\"protocol\":\"")
            append(vector.protocol)
            append("\",\"provenance\":\"")
            append(vector.provenance)
            append("\",\"hex\":\"")
            append(vector.bytes.toHex())
            append("\"}")
        }
        append("]}\n")
    }

    fun directionFrames(): List<Pair<Vector, DirectionFrame>> = directionMessages().map { (id, frame, provenance) ->
        Vector(id, "direction-dock-v1", provenance, DirectionDockCodec.encode(frame)) to frame
    }

    private fun allVectors(): List<Vector> = legacyWireVectors() + legacySemanticVectors() + directionFrames().map { it.first }

    private fun legacyWireVectors(): List<Vector> {
        val commands = listOf(
            "legacy.wire.set-angle.minimum" to LegacyEarWireCommand.SetAngle(1, 30),
            "legacy.wire.set-angle.ninety" to LegacyEarWireCommand.SetAngle(2, 90),
            "legacy.wire.set-angle.maximum" to LegacyEarWireCommand.SetAngle(4, 120),
            "legacy.wire.reset" to LegacyEarWireCommand.Reset,
            "legacy.wire.happy" to LegacyEarWireCommand.Happy,
            "legacy.wire.listen" to LegacyEarWireCommand.Listen,
            "legacy.wire.save-neutral" to LegacyEarWireCommand.SaveNeutral,
            "legacy.wire.excited" to LegacyEarWireCommand.Excited,
            "legacy.wire.curious" to LegacyEarWireCommand.Curious,
            "legacy.wire.alert" to LegacyEarWireCommand.Alert,
            "legacy.wire.shy" to LegacyEarWireCommand.Shy,
            "legacy.wire.set-pose" to LegacyEarWireCommand.SetPose(90, 80, 111, 101),
        )
        return commands.map { (id, command) ->
            Vector(id, "legacy-ear-v0", "firmware-golden-transport-encoding", LegacyEarCodec.encodeWire(command).bytes)
        }
    }

    private fun legacySemanticVectors(): List<Vector> = LegacyEarAction.entries.map { action ->
        Vector(
            id = "legacy.semantic.${action.name.lowercase()}",
            protocol = "legacy-ear-v0",
            provenance = "transport-encoding-only",
            bytes = LegacyEarCodec.encode(action).bytes,
        )
    }

    private fun directionMessages(): List<DirectionVectorInput> = listOf(
        DirectionVectorInput("direction.command.hello", DirectionFrame(1, message = DirectionMessage.Hello(3))),
        DirectionVectorInput("direction.command.ping", DirectionFrame(2, message = DirectionMessage.Ping)),
        DirectionVectorInput("direction.command.mode", DirectionFrame(3, message = DirectionMessage.Mode(1))),
        DirectionVectorInput("direction.command.turn", DirectionFrame(4, message = DirectionMessage.Turn(2))),
        DirectionVectorInput("direction.command.home", DirectionFrame(5, message = DirectionMessage.Home)),
        DirectionVectorInput("direction.command.clear-fault", DirectionFrame(6, message = DirectionMessage.ClearFault)),
        DirectionVectorInput("direction.command.stop", DirectionFrame(7, message = DirectionMessage.Stop)),
        DirectionVectorInput("direction.event.capabilities", DirectionFrame(1, message = DirectionMessage.Capabilities(3))),
        DirectionVectorInput("direction.event.ack", DirectionFrame(4, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0))),
        DirectionVectorInput("direction.event.nack", DirectionFrame(5, message = DirectionMessage.Nack(DirectionCommandType.HOME, 1))),
        DirectionVectorInput(
            "direction.event.completed.simulated",
            DirectionFrame(4, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)),
            "simulated-protocol-frame-not-physical-evidence",
        ),
        DirectionVectorInput("direction.event.doa", DirectionFrame(0, message = DirectionMessage.Doa(2, 100))),
        DirectionVectorInput("direction.event.orientation", DirectionFrame(0, message = DirectionMessage.Orientation(2, -100))),
        DirectionVectorInput("direction.event.fault.range-fixture", DirectionFrame(0, message = DirectionMessage.Fault(1, true))),
        DirectionVectorInput("direction.event.fault.overcurrent-fixture", DirectionFrame(0, message = DirectionMessage.Fault(2, true))),
        DirectionVectorInput("direction.event.state", DirectionFrame(0, message = DirectionMessage.State(1, false))),
    )

    internal data class Vector(
        val id: String,
        val protocol: String,
        val provenance: String,
        val bytes: ByteArray,
    )

    private data class DirectionVectorInput(
        val id: String,
        val frame: DirectionFrame,
        val provenance: String = "codec-conformance",
    )
}

private fun ByteArray.toHex(): String = joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
