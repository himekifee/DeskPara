package ai.deskpara.waterbar.dock.direction

import ai.deskpara.waterbar.dock.DirectionCommandType
import ai.deskpara.waterbar.dock.DirectionDockCodec
import ai.deskpara.waterbar.dock.DirectionDockTransport
import ai.deskpara.waterbar.dock.DirectionFrame
import ai.deskpara.waterbar.dock.DirectionMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DirectionDockClientTest {
    private val codes = DirectionSectorCodes(left = 1, center = 2, right = 3, unknown = 0)

    @Test
    fun handshakeUsesAssignedGattRolesAndCapabilities() = runTest {
        val peripheral = AdversarialDirectionPeripheral()
        val client = client(FakeDirectionConnectionFactory(peripheral))

        assertInstanceOf(DirectionClientResult.Accepted::class.java, client.connect())

        assertEquals(DirectionDockTransport.SERVICE_UUID, peripheral.serviceUuid)
        assertEquals(DirectionDockTransport.RX_UUID, peripheral.rxUuid)
        assertEquals(DirectionDockTransport.TX_UUID, peripheral.txUuid)
        assertEquals(0x0003, client.capabilities.value)
        assertEquals(DirectionClientState.READY, client.state.value)
        assertEquals(DirectionMessage.Hello(0x0003), peripheral.writes.single().message)
        assertEquals("fake", peripheral.evidenceClass)
        assertEquals("simulated protocol COMPLETED frame", peripheral.evidenceDescription)
    }

    @Test
    fun exactFiveSampleWindowRequiresFourHighConfidenceAgreements() = runTest {
        var now = 0L
        val peripheral = AdversarialDirectionPeripheral()
        val client = client(FakeDirectionConnectionFactory(peripheral)) { now }
        client.connect()
        val stable = async { client.stableDirections.first() }

        listOf(1 to 82, 1 to 75, 3 to 99, 1 to 70, 1 to 91).forEach { (sector, confidence) ->
            peripheral.emit(DirectionFrame(0, message = DirectionMessage.Doa(sector, confidence)))
            now += 100
            runCurrent()
        }

        assertEquals(StableDirection(DirectionSector.LEFT, 70), stable.await())
        assertInstanceOf(DirectionClientResult.ProtocolCompleted::class.java, client.turnToStableDirection())
        assertEquals(DirectionMessage.Turn(1), peripheral.writes.last().message)
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.ALREADY_ORIENTED),
            client.turn(DirectionSector.RIGHT),
        )
    }

    @Test
    fun lowConfidenceAndExpiredSamplesNeverOrient() = runTest {
        var now = 0L
        val peripheral = AdversarialDirectionPeripheral()
        val client = client(FakeDirectionConnectionFactory(peripheral)) { now }
        client.connect()
        repeat(5) {
            peripheral.emit(DirectionFrame(0, message = DirectionMessage.Doa(2, 69)))
            now += 100
        }
        runCurrent()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.NO_STABLE_DIRECTION),
            client.turnToStableDirection(),
        )

        repeat(4) {
            peripheral.emit(DirectionFrame(0, message = DirectionMessage.Doa(2, 90)))
            now += 200
        }
        peripheral.emit(DirectionFrame(0, message = DirectionMessage.Doa(2, 90)))
        runCurrent()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.NO_STABLE_DIRECTION),
            client.turnToStableDirection(),
        )
    }

    @Test
    fun ackIsNotCompletionAndNackOrTimeoutCannotProduceSuccess() = runTest {
        val ackOnly = AdversarialDirectionPeripheral().apply {
            commandResponses[DirectionCommandType.TURN] = PeripheralResponse.ACK_ONLY
        }
        val first = client(FakeDirectionConnectionFactory(ackOnly))
        first.connect()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.COMPLETION_TIMEOUT),
            first.turn(DirectionSector.LEFT),
        )

        val nack = AdversarialDirectionPeripheral().apply {
            commandResponses[DirectionCommandType.TURN] = PeripheralResponse.NACK
        }
        val second = client(FakeDirectionConnectionFactory(nack))
        second.connect()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.NACK, 1),
            second.turn(DirectionSector.LEFT),
        )

        val outOfOrder = AdversarialDirectionPeripheral().apply {
            commandResponses[DirectionCommandType.TURN] = PeripheralResponse.COMPLETION_BEFORE_ACK
        }
        val third = client(FakeDirectionConnectionFactory(outOfOrder))
        third.connect()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.ACK_TIMEOUT),
            third.turn(DirectionSector.LEFT),
        )
    }

    @Test
    fun priorityStopCancelsOutstandingTurnAndRepeatedStopIsIdempotent() = runTest {
        val peripheral = AdversarialDirectionPeripheral().apply {
            commandResponses[DirectionCommandType.TURN] = PeripheralResponse.SILENT
        }
        val client = client(FakeDirectionConnectionFactory(peripheral))
        client.connect()
        val turn = async { client.turn(DirectionSector.RIGHT) }
        runCurrent()

        assertInstanceOf(DirectionClientResult.Accepted::class.java, client.stopPriority())
        assertTrue(turn.isCancelled)
        assertInstanceOf(DirectionClientResult.Accepted::class.java, client.stopPriority())
        assertEquals(2, peripheral.writes.count { it.message == DirectionMessage.Stop })
    }

    @Test
    fun latchedFaultBlocksMotionUntilCorrelatedClearCompletes() = runTest {
        val peripheral = AdversarialDirectionPeripheral()
        val client = client(FakeDirectionConnectionFactory(peripheral))
        client.connect()
        peripheral.emit(DirectionFrame(0, message = DirectionMessage.Fault(2, true)))
        runCurrent()

        assertEquals(2, client.fault.value)
        assertEquals(DirectionClientState.FAULT_LATCHED, client.state.value)
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.FAULT_LATCHED),
            client.turn(DirectionSector.CENTER),
        )
        assertInstanceOf(DirectionClientResult.ProtocolCompleted::class.java, client.clearFault())
        assertNull(client.fault.value)
        assertEquals(DirectionClientState.READY, client.state.value)
        assertInstanceOf(DirectionClientResult.ProtocolCompleted::class.java, client.turn(DirectionSector.CENTER))
    }

    @Test
    fun badFrameAndStaleDisconnectedGenerationCannotMutateNewSession() = runTest {
        val first = AdversarialDirectionPeripheral()
        val second = AdversarialDirectionPeripheral()
        val client = client(FakeDirectionConnectionFactory(first, second))
        client.connect()
        val bad = DirectionDockCodec.encode(DirectionFrame(0, message = DirectionMessage.Fault(1, true)))
            .also { it[it.lastIndex] = (it.last() + 1).toByte() }
        first.emitRaw(bad)
        runCurrent()
        assertNull(client.fault.value)

        first.disconnect()
        runCurrent()
        assertEquals(DirectionClientState.UNAVAILABLE, client.state.value)
        client.connect()
        first.emit(DirectionFrame(0, message = DirectionMessage.Fault(1, true)))
        runCurrent()

        assertNull(client.fault.value)
        assertEquals(DirectionClientState.READY, client.state.value)
        assertEquals(1, first.closeCalls)
        assertEquals(0, second.closeCalls)
    }

    @Test
    fun absentHardwareAndSubscriptionOrWriteFailureDegradeIndependently() = runTest {
        val absent = client(FakeDirectionConnectionFactory())
        assertEquals(DirectionClientResult.Failed(DirectionFailure.UNAVAILABLE), absent.connect())

        val unsubscribed = AdversarialDirectionPeripheral().apply { subscribeResult = false }
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.SUBSCRIPTION_FAILED),
            client(FakeDirectionConnectionFactory(unsubscribed)).connect(),
        )
        assertEquals(1, unsubscribed.closeCalls)

        val rejected = AdversarialDirectionPeripheral().apply {
            commandResponses[DirectionCommandType.HOME] = PeripheralResponse.WRITE_REJECTED
        }
        val connected = client(FakeDirectionConnectionFactory(rejected))
        connected.connect()
        assertEquals(
            DirectionClientResult.Failed(DirectionFailure.TRANSPORT_REJECTED),
            connected.home(),
        )
        assertFalse(connected.state.value == DirectionClientState.CLOSED)
    }

    private fun TestScope.client(
        factory: DirectionConnectionFactory,
        nowMs: () -> Long = { testScheduler.currentTime },
    ): DirectionDockClient = DirectionDockClient(backgroundScope, factory, codes, nowMs)
}
