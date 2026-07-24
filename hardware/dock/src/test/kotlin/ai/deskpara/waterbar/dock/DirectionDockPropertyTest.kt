package ai.deskpara.waterbar.dock

import io.kotest.common.ExperimentalKotest
import io.kotest.property.PropTestConfig
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

@OptIn(ExperimentalKotest::class)
class DirectionDockPropertyTest {
    @Test
    fun `given deterministic command values when round tripped then sequence flags and payload are preserved`() = runTest {
        checkAll(
            PropTestConfig(seed = 0x4d4f44454cL, iterations = 1_000),
            Arb.int(1..0xffff),
            Arb.int(0..0xff),
        ) { sequence, value ->
            val frame = DirectionFrame(sequence, flags = value, message = DirectionMessage.Mode(value))

            val decoded = DirectionDockCodec.decode(DirectionDockCodec.encode(frame))

            assertEquals(frame, assertInstanceOf(DirectionDecodeResult.Success::class.java, decoded).frame)
        }
    }

    @Test
    fun `given deterministic orientation values when round tripped then signed i16 is preserved`() = runTest {
        checkAll(
            PropTestConfig(seed = 0x414e474c45L, iterations = 1_000),
            Arb.int(0..0xff),
            Arb.int(Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()),
        ) { sector, angle ->
            val frame = DirectionFrame(0, message = DirectionMessage.Orientation(sector, angle))

            val decoded = DirectionDockCodec.decode(DirectionDockCodec.encode(frame))

            assertEquals(frame, assertInstanceOf(DirectionDecodeResult.Success::class.java, decoded).frame)
        }
    }

    @Test
    fun `given deterministic single byte corruption when decoded then every mutated frame is rejected`() = runTest {
        val valid = DirectionDockCodec.encode(DirectionFrame(0x4242, message = DirectionMessage.Turn(2)))
        checkAll(
            PropTestConfig(seed = 0x4352433136L, iterations = 1_000),
            Arb.int(valid.indices),
            Arb.int(1..0xff),
        ) { index, difference ->
            val corrupt = valid.copyOf()
            corrupt[index] = (corrupt[index].toInt() xor difference).toByte()

            val decoded = DirectionDockCodec.decode(corrupt)

            assertInstanceOf(DirectionDecodeResult.Failure::class.java, decoded)
        }
    }
}
