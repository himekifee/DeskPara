package ai.deskpara.waterbar.dock

class DirectionSession internal constructor(internal val value: Long)

enum class DirectionGuardRejection {
    STALE_SESSION,
    INVALID_DIRECTION,
    DUPLICATE_SEQUENCE,
    STALE_SEQUENCE,
    QUEUE_OVERFLOW,
    COMMAND_TYPE_MISMATCH,
    DUPLICATE_EVENT,
    COMPLETION_BEFORE_ACK,
    INVALID_EVENT,
}

sealed interface DirectionGuardResult {
    data class Tracked(val sequence: Int) : DirectionGuardResult

    data class Acknowledged(val sequence: Int, val status: Int) : DirectionGuardResult

    data class NegativeAcknowledgement(val sequence: Int, val reason: Int) : DirectionGuardResult

    data class CompletionFrameAccepted(val sequence: Int, val result: Int) : DirectionGuardResult

    data class CapabilitiesReceived(val sequence: Int, val capabilities: Int) : DirectionGuardResult

    data class Unsolicited(val message: DirectionMessage.UnsolicitedEvent) : DirectionGuardResult

    data class Rejected(val reason: DirectionGuardRejection) : DirectionGuardResult
}

class DirectionCorrelationGuard(private val maxPending: Int) {
    private var generation = 0L
    private var active = false
    private val pending = mutableMapOf<Int, PendingCommand>()
    private val retired = mutableSetOf<Int>()

    init {
        require(maxPending >= 1) { "maxPending must be positive" }
    }

    fun openSession(): DirectionSession {
        generation += 1
        active = true
        pending.clear()
        retired.clear()
        return DirectionSession(generation)
    }

    fun closeSession(session: DirectionSession) {
        if (isCurrent(session)) {
            retired.addAll(pending.keys)
            pending.clear()
            active = false
        }
    }

    fun track(session: DirectionSession, frame: DirectionFrame): DirectionGuardResult {
        if (!isCurrent(session)) return rejected(DirectionGuardRejection.STALE_SESSION)
        val command = frame.message as? DirectionMessage.Command
            ?: return rejected(DirectionGuardRejection.INVALID_DIRECTION)
        if (frame.sequence in pending) return rejected(DirectionGuardRejection.DUPLICATE_SEQUENCE)
        if (frame.sequence in retired) return rejected(DirectionGuardRejection.STALE_SEQUENCE)
        if (command.commandType == DirectionCommandType.STOP) {
            retired.addAll(pending.keys)
            pending.clear()
        }
        if (pending.size >= maxPending) return rejected(DirectionGuardRejection.QUEUE_OVERFLOW)
        pending[frame.sequence] = PendingCommand(command.commandType)
        return DirectionGuardResult.Tracked(frame.sequence)
    }

    fun receive(session: DirectionSession, frame: DirectionFrame): DirectionGuardResult {
        if (!isCurrent(session)) return rejected(DirectionGuardRejection.STALE_SESSION)
        if (frame.sequence == 0) {
            val event = frame.message as? DirectionMessage.UnsolicitedEvent
                ?: return rejected(DirectionGuardRejection.INVALID_EVENT)
            return DirectionGuardResult.Unsolicited(event)
        }
        val tracked = pending[frame.sequence]
            ?: return rejected(DirectionGuardRejection.STALE_SEQUENCE)
        return when (val message = frame.message) {
            is DirectionMessage.Ack -> acceptAck(frame.sequence, tracked, message)
            is DirectionMessage.Nack -> acceptNack(frame.sequence, tracked, message)
            is DirectionMessage.Completed -> acceptCompletion(frame.sequence, tracked, message)
            is DirectionMessage.Capabilities -> acceptCapabilities(frame.sequence, tracked, message)
            else -> rejected(DirectionGuardRejection.INVALID_EVENT)
        }
    }

    private fun acceptAck(
        sequence: Int,
        tracked: PendingCommand,
        message: DirectionMessage.Ack,
    ): DirectionGuardResult {
        if (tracked.type != message.commandType) return rejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH)
        if (tracked.phase == CommandPhase.ACKNOWLEDGED) return rejected(DirectionGuardRejection.DUPLICATE_EVENT)
        tracked.phase = CommandPhase.ACKNOWLEDGED
        return DirectionGuardResult.Acknowledged(sequence, message.status)
    }

    private fun acceptNack(
        sequence: Int,
        tracked: PendingCommand,
        message: DirectionMessage.Nack,
    ): DirectionGuardResult {
        if (tracked.type != message.commandType) return rejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH)
        retire(sequence)
        return DirectionGuardResult.NegativeAcknowledgement(sequence, message.reason)
    }

    private fun acceptCompletion(
        sequence: Int,
        tracked: PendingCommand,
        message: DirectionMessage.Completed,
    ): DirectionGuardResult {
        if (tracked.type != message.commandType) return rejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH)
        if (tracked.phase != CommandPhase.ACKNOWLEDGED) {
            return rejected(DirectionGuardRejection.COMPLETION_BEFORE_ACK)
        }
        retire(sequence)
        return DirectionGuardResult.CompletionFrameAccepted(sequence, message.result)
    }

    private fun acceptCapabilities(
        sequence: Int,
        tracked: PendingCommand,
        message: DirectionMessage.Capabilities,
    ): DirectionGuardResult {
        if (tracked.type != DirectionCommandType.HELLO) {
            return rejected(DirectionGuardRejection.COMMAND_TYPE_MISMATCH)
        }
        retire(sequence)
        return DirectionGuardResult.CapabilitiesReceived(sequence, message.capabilities)
    }

    private fun retire(sequence: Int) {
        pending.remove(sequence)
        retired.add(sequence)
    }

    private fun isCurrent(session: DirectionSession): Boolean = active && session.value == generation

    private fun rejected(reason: DirectionGuardRejection): DirectionGuardResult = DirectionGuardResult.Rejected(reason)

    private data class PendingCommand(
        val type: DirectionCommandType,
        var phase: CommandPhase = CommandPhase.SENT,
    )

    private enum class CommandPhase {
        SENT,
        ACKNOWLEDGED,
    }

}

sealed interface DirectionSequenceResult {
    data class Value(val sequence: Int) : DirectionSequenceResult

    data object Exhausted : DirectionSequenceResult
}

class DirectionSequenceAllocator(initial: Int = 1) {
    private var next = initial
    private var exhausted = false

    init {
        require(initial in 1..0xffff) { "initial must be in 1..65535" }
    }

    fun next(): Int = when (val result = nextResult()) {
        is DirectionSequenceResult.Value -> result.sequence
        DirectionSequenceResult.Exhausted -> error("sequence space exhausted; reconnect before reuse")
    }

    fun nextResult(): DirectionSequenceResult {
        if (exhausted) return DirectionSequenceResult.Exhausted
        val value = next
        if (next == 0xffff) {
            exhausted = true
        } else {
            next += 1
        }
        return DirectionSequenceResult.Value(value)
    }
}
