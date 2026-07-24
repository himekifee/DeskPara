package ai.deskpara.waterbar.dock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class DirectionCorrelationGuardTest {
    @Test
    fun `given disconnect before ACK when stale response arrives then session is rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        val command = DirectionFrame(1, message = DirectionMessage.Ping)
        assertInstanceOf(DirectionGuardResult.Tracked::class.java, guard.track(session, command))

        guard.closeSession(session)
        val result = guard.receive(session, DirectionFrame(1, message = DirectionMessage.Ack(DirectionCommandType.PING, 0)))

        assertRejected(DirectionGuardRejection.STALE_SESSION, result)
    }

    @Test
    fun `given duplicate retry and duplicate ACK when processed then both are rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        val command = DirectionFrame(9, message = DirectionMessage.Turn(2))
        val ack = DirectionFrame(9, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0))

        assertInstanceOf(DirectionGuardResult.Tracked::class.java, guard.track(session, command))
        assertRejected(DirectionGuardRejection.DUPLICATE_SEQUENCE, guard.track(session, command))
        assertInstanceOf(DirectionGuardResult.Acknowledged::class.java, guard.receive(session, ack))
        assertRejected(DirectionGuardRejection.DUPLICATE_EVENT, guard.receive(session, ack))
    }

    @Test
    fun `given NACK when correlated then command is terminal and late completion is stale`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(3, message = DirectionMessage.Home))

        val nack = guard.receive(session, DirectionFrame(3, message = DirectionMessage.Nack(DirectionCommandType.HOME, 4)))
        val completed = guard.receive(session, DirectionFrame(3, message = DirectionMessage.Completed(DirectionCommandType.HOME, 0)))

        assertInstanceOf(DirectionGuardResult.NegativeAcknowledgement::class.java, nack)
        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, completed)
    }

    @Test
    fun `given completion without ACK or with wrong command type then correlation is rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(5, message = DirectionMessage.Turn(2)))

        val beforeAck = guard.receive(session, DirectionFrame(5, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)))
        val wrongType = guard.receive(session, DirectionFrame(5, message = DirectionMessage.Ack(DirectionCommandType.HOME, 0)))

        assertRejected(DirectionGuardRejection.COMPLETION_BEFORE_ACK, beforeAck)
        assertRejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH, wrongType)
    }

    @Test
    fun `given STOP when tracked then prior completion and repeated STOP response are stale`() {
        val guard = DirectionCorrelationGuard(maxPending = 3)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(11, message = DirectionMessage.Turn(0)))
        guard.receive(session, DirectionFrame(11, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))
        guard.track(session, DirectionFrame(12, message = DirectionMessage.Stop))
        guard.track(session, DirectionFrame(13, message = DirectionMessage.Stop))

        val oldTurn = guard.receive(session, DirectionFrame(11, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)))
        val oldStop = guard.receive(session, DirectionFrame(12, message = DirectionMessage.Ack(DirectionCommandType.STOP, 0)))

        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, oldTurn)
        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, oldStop)
    }

    @Test
    fun `given reconnect with sequence reuse when old completion arrives then old session is rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val oldSession = guard.openSession()
        guard.track(oldSession, DirectionFrame(1, message = DirectionMessage.Turn(2)))
        val newSession = guard.openSession()
        guard.track(newSession, DirectionFrame(1, message = DirectionMessage.Turn(2)))

        val stale = guard.receive(oldSession, DirectionFrame(1, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)))

        assertRejected(DirectionGuardRejection.STALE_SESSION, stale)
    }

    @Test
    fun `given pending queue at capacity when another command is tracked then overflow is rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 1)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(1, message = DirectionMessage.Turn(0)))

        val result = guard.track(session, DirectionFrame(2, message = DirectionMessage.Home))

        assertRejected(DirectionGuardRejection.QUEUE_OVERFLOW, result)
        val originalAck = guard.receive(session, DirectionFrame(1, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))
        assertInstanceOf(DirectionGuardResult.Acknowledged::class.java, originalAck)
    }

    @Test
    fun `given queue at capacity when STOP is tracked then STOP preempts existing command`() {
        val guard = DirectionCorrelationGuard(maxPending = 1)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(1, message = DirectionMessage.Turn(0)))

        val stop = guard.track(session, DirectionFrame(2, message = DirectionMessage.Stop))
        val oldAck = guard.receive(session, DirectionFrame(1, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))
        val stopAck = guard.receive(session, DirectionFrame(2, message = DirectionMessage.Ack(DirectionCommandType.STOP, 0)))

        assertInstanceOf(DirectionGuardResult.Tracked::class.java, stop)
        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, oldAck)
        assertInstanceOf(DirectionGuardResult.Acknowledged::class.java, stopAck)
    }

    @Test
    fun `given NACK after ACK when processed then NACK is terminal and completion is stale`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(8, message = DirectionMessage.Turn(2)))
        guard.receive(session, DirectionFrame(8, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))

        val nack = guard.receive(session, DirectionFrame(8, message = DirectionMessage.Nack(DirectionCommandType.TURN, 7)))
        val completed = guard.receive(session, DirectionFrame(8, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)))

        assertInstanceOf(DirectionGuardResult.NegativeAcknowledgement::class.java, nack)
        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, completed)
    }

    @Test
    fun `given sequence retirement and rollover when reused then ambiguity is rejected`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(65535, message = DirectionMessage.Turn(2)))
        guard.receive(session, DirectionFrame(65535, message = DirectionMessage.Ack(DirectionCommandType.TURN, 0)))
        guard.receive(session, DirectionFrame(65535, message = DirectionMessage.Completed(DirectionCommandType.TURN, 0)))

        val reuse = guard.track(session, DirectionFrame(65535, message = DirectionMessage.Turn(2)))

        assertRejected(DirectionGuardRejection.STALE_SEQUENCE, reuse)
        val allocator = DirectionSequenceAllocator(initial = 65535)
        assertEquals(65535, allocator.next())
        assertInstanceOf(DirectionSequenceResult.Exhausted::class.java, allocator.nextResult())
    }

    @Test
    fun `given unsolicited fault DOA orientation and state when seq is zero then guard accepts protocol events`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        val events = listOf(
            DirectionMessage.Doa(0, 20),
            DirectionMessage.Fault(1, true),
            DirectionMessage.Fault(2, true),
            DirectionMessage.Orientation(1, -900),
            DirectionMessage.State(1, false),
        )

        events.forEach { event ->
            assertInstanceOf(DirectionGuardResult.Unsolicited::class.java, guard.receive(session, DirectionFrame(0, message = event)))
        }
    }

    @Test
    fun `given CAPABILITIES when correlated then only matching HELLO is accepted`() {
        val guard = DirectionCorrelationGuard(maxPending = 2)
        val session = guard.openSession()
        guard.track(session, DirectionFrame(1, message = DirectionMessage.Hello(3)))
        guard.track(session, DirectionFrame(2, message = DirectionMessage.Ping))

        val accepted = guard.receive(session, DirectionFrame(1, message = DirectionMessage.Capabilities(7)))
        val mismatch = guard.receive(session, DirectionFrame(2, message = DirectionMessage.Capabilities(7)))

        assertInstanceOf(DirectionGuardResult.CapabilitiesReceived::class.java, accepted)
        assertRejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH, mismatch)
    }

    private fun assertRejected(expected: DirectionGuardRejection, result: DirectionGuardResult) {
        assertEquals(expected, assertInstanceOf(DirectionGuardResult.Rejected::class.java, result).reason)
    }
}
