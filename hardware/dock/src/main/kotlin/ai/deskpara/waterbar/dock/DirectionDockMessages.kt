package ai.deskpara.waterbar.dock

enum class DirectionCommandType(val wireValue: Int) {
    HELLO(0x01),
    PING(0x02),
    MODE(0x10),
    TURN(0x20),
    HOME(0x21),
    CLEAR_FAULT(0x22),
    STOP(0x7f),
    ;

    companion object {
        fun fromWire(value: Int): DirectionCommandType? = entries.firstOrNull { it.wireValue == value }
    }
}

sealed interface DirectionMessage {
    val type: Int

    sealed interface Command : DirectionMessage {
        val commandType: DirectionCommandType
    }

    sealed interface CommandEvent : DirectionMessage {
        val commandType: DirectionCommandType
    }

    sealed interface UnsolicitedEvent : DirectionMessage

    data class Hello(val clientCapabilities: Int) : Command {
        init {
            requireU16(clientCapabilities, "clientCapabilities")
        }

        override val commandType = DirectionCommandType.HELLO
        override val type = commandType.wireValue
    }

    data object Ping : Command {
        override val commandType = DirectionCommandType.PING
        override val type = commandType.wireValue
    }

    data class Mode(val mode: Int) : Command {
        init {
            requireU8(mode, "mode")
        }

        override val commandType = DirectionCommandType.MODE
        override val type = commandType.wireValue
    }

    data class Turn(val sector: Int) : Command {
        init {
            requireU8(sector, "sector")
        }

        override val commandType = DirectionCommandType.TURN
        override val type = commandType.wireValue
    }

    data object Home : Command {
        override val commandType = DirectionCommandType.HOME
        override val type = commandType.wireValue
    }

    data object ClearFault : Command {
        override val commandType = DirectionCommandType.CLEAR_FAULT
        override val type = commandType.wireValue
    }

    data object Stop : Command {
        override val commandType = DirectionCommandType.STOP
        override val type = commandType.wireValue
    }

    data class Capabilities(val capabilities: Int) : DirectionMessage {
        init {
            requireU16(capabilities, "capabilities")
        }

        override val type = 0x81
    }

    data class Ack(override val commandType: DirectionCommandType, val status: Int) : CommandEvent {
        init {
            requireU8(status, "status")
        }

        override val type = 0x82
    }

    data class Nack(override val commandType: DirectionCommandType, val reason: Int) : CommandEvent {
        init {
            requireU8(reason, "reason")
        }

        override val type = 0x83
    }

    data class Completed(override val commandType: DirectionCommandType, val result: Int) : CommandEvent {
        init {
            requireU8(result, "result")
        }

        override val type = 0x84
    }

    data class Doa(val sector: Int, val confidence: Int) : UnsolicitedEvent {
        init {
            requireU8(sector, "sector")
            require(confidence in 0..100) { "confidence must be in 0..100" }
        }

        override val type = 0x90
    }

    data class Orientation(val sector: Int, val angleDeciDegrees: Int) : UnsolicitedEvent {
        init {
            requireU8(sector, "sector")
            require(angleDeciDegrees in Short.MIN_VALUE..Short.MAX_VALUE) { "angleDeciDegrees must fit i16" }
        }

        override val type = 0x91
    }

    data class Fault(val code: Int, val latched: Boolean) : UnsolicitedEvent {
        init {
            requireU8(code, "code")
        }

        override val type = 0x92
    }

    data class State(val mode: Int, val safe: Boolean) : UnsolicitedEvent {
        init {
            requireU8(mode, "mode")
        }

        override val type = 0x93
    }
}

data class DirectionFrame(
    val sequence: Int,
    val flags: Int = 0,
    val message: DirectionMessage,
) {
    init {
        require(sequence in 0..0xffff) { "sequence must fit u16" }
        requireU8(flags, "flags")
        when (message) {
            is DirectionMessage.UnsolicitedEvent -> require(sequence == 0) { "unsolicited events require sequence 0" }
            else -> require(sequence != 0) { "correlated frames require nonzero sequence" }
        }
    }
}

private fun requireU8(value: Int, name: String) {
    require(value in 0..0xff) { "$name must fit u8" }
}

private fun requireU16(value: Int, name: String) {
    require(value in 0..0xffff) { "$name must fit u16" }
}
