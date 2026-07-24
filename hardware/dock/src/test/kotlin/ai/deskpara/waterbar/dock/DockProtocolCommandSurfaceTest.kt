package ai.deskpara.waterbar.dock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class DockProtocolCommandSurfaceTest {
    @Test
    fun `given conformance vectors and corrupt fixtures when verified then observed result codes are exact`() {
        val vectorCount = DockProtocolConformanceVectors.vectorCount()
        val directionFrames = DockProtocolConformanceVectors.directionFrames()
        directionFrames.forEach { (_, frame) ->
            assertEquals(frame, assertInstanceOf(
                DirectionDecodeResult.Success::class.java,
                DirectionDockCodec.decode(DirectionDockCodec.encode(frame)),
            ).frame)
        }
        LegacyEarAction.entries.forEach(LegacyEarCodec::encode)
        val simulatedCompletion = directionFrames.single { (_, frame) -> frame.message is DirectionMessage.Completed }
        val physicalClaim = if (
            simulatedCompletion.first.provenance == "simulated-protocol-frame-not-physical-evidence"
        ) {
            0
        } else {
            1
        }

        val valid = DirectionDockCodec.encode(DirectionFrame(41, message = DirectionMessage.Turn(2)))
        val corruptCrc = valid.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val corruptLength = valid.copyOf().also { it[7] = 2 }
        val crcResultCode = DirectionDockCodec.decode(corruptCrc).rejectionCode(DirectionDecodeError.CRC_MISMATCH)
        val lengthResultCode = DirectionDockCodec.decode(corruptLength).rejectionCode(DirectionDecodeError.LENGTH_MISMATCH)

        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(41, message = DirectionMessage.Turn(2)))
        guard.receive(session, DirectionFrame(41, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))
        guard.track(session, DirectionFrame(42, message = DirectionMessage.Stop))
        val staleResult = guard.receive(
            session,
            DirectionFrame(41, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)),
        )
        val staleResultCode = if (
            staleResult is DirectionGuardResult.Rejected &&
            staleResult.reason == DirectionGuardRejection.STALE_SEQUENCE
        ) {
            1
        } else {
            0
        }

        assertEquals(35, vectorCount)
        assertEquals(1, crcResultCode)
        assertEquals(1, lengthResultCode)
        assertEquals(1, staleResultCode)
        assertEquals(0, physicalClaim)
        println("SEMANTIC_AND_DIRECTION_ROUND_TRIPS=PASS vectors=$vectorCount")
        println("CORRUPT_CRC_REJECTION=PASS result_code=$crcResultCode")
        println("CORRUPT_LENGTH_REJECTION=PASS result_code=$lengthResultCode")
        println("STALE_COMPLETION_REJECTION=PASS result_code=$staleResultCode")
        println("SIMULATED_COMPLETION_FIXTURE=PASS physical_claim=$physicalClaim")
    }

    private fun DirectionDecodeResult.rejectionCode(expected: DirectionDecodeError): Int =
        if (this is DirectionDecodeResult.Failure && error == expected) 1 else 0
}
