package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.contracts.EarAction
import ai.deskpara.waterbar.domain.ConversationEvent
import ai.deskpara.waterbar.domain.ConversationState
import ai.deskpara.waterbar.domain.DomainModule
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.TurnOrdinal
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationOrchestratorTest {
    @Test
    fun `one hundred virtual sessions preserve cleanup with immediate rearm`() = runTest {
        val scenario = scenarios.first { it.id == "stress-meeting-water" }
        val fakes = FaultCapableFakeEnvironment()
        val runtime = ConversationOrchestrator(this, fakes.ports)

        repeat(100) { index ->
            scenario.turns.forEach { fakes.turns.script.enqueue(FakeStep(PortResult.Success(it))) }
            scenario.perceptions.forEach { fakes.perception.script.enqueue(FakeStep(PortResult.Success(it))) }
            runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
            advanceUntilIdle()

            val idle = assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
            assertTrue(idle.hotwordArmed)
            assertEquals(index + 1, fakes.cleanup.cleanups)
        }

        assertEquals(0, DomainModule.COOLDOWN_DURATION_MS)
        runtime.close()
    }

    @Test
    fun `startup recovery stays disarmed and retries through cleanup before cooldown`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        val runtime = ConversationOrchestrator(
            this,
            fakes.ports,
            initialRecoveryResourceKinds = setOf("session_media"),
        )
        runCurrent()

        assertInstanceOf(ConversationState.ErrorRecovery::class.java, runtime.state.value)
        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        runCurrent()
        assertInstanceOf(ConversationState.ErrorRecovery::class.java, runtime.state.value)

        runtime.retryCleanup()
        advanceUntilIdle()

        val idle = assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        assertTrue(idle.hotwordArmed)
        assertEquals(1, fakes.cleanup.cleanups)
        assertTrue(runtime.trace.value.any { it.event == "RecoveryRequested" })
        runtime.close()
    }

    @Test
    fun `offline stories complete three times with stable golden traces`() = runTest {
        scenarios.forEach { scenario ->
            val traces = List(3) {
                val fakes = FaultCapableFakeEnvironment()
                scenario.turns.forEach { fakes.turns.script.enqueue(FakeStep(PortResult.Success(it))) }
                scenario.perceptions.forEach { fakes.perception.script.enqueue(FakeStep(PortResult.Success(it))) }
                val runtime = ConversationOrchestrator(this, fakes.ports)
                runtime.start(RuntimeConfiguration(scenario.mode))
                advanceUntilIdle()

                val idle = assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
                assertTrue(idle.hotwordArmed)
                assertEquals(1, fakes.cleanup.cleanups)
                assertEquals(scenario.expectedCaptures, fakes.capture.captures)
                assertEquals(scenario.expectedWaterTurnCount, fakes.turns.requests)
                val trace = runtime.trace.value.joinToString("\n", transform = TraceEntry::serialize)
                runtime.close()
                trace
            }
            assertEquals(1, traces.distinct().size, scenario.id)
            assertEquals(golden(scenario.id), traces.first())
        }
    }

    @Test
    fun `live without endpoint model and key refuses before provider or permission calls`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        val runtime = ConversationOrchestrator(this, fakes.ports)

        runtime.start(RuntimeConfiguration(RuntimeMode.LIVE))
        advanceUntilIdle()

        assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        assertEquals(RuntimeFailure.CONFIGURATION_REQUIRED, runtime.failure.value)
        assertEquals(0, fakes.permissions.requests)
        assertEquals(0, fakes.turns.requests)
        assertEquals(0, fakes.perception.requests)
        assertEquals(1, fakes.cleanup.cleanups)
        runtime.close()
    }

    @Test
    fun `fault matrix always reaches bounded cleanup or explicit recovery`() = runTest {
        faultCases.forEach { case ->
            val fakes = FaultCapableFakeEnvironment()
            case.configure(fakes)
            val runtime = ConversationOrchestrator(this, fakes.ports)
            runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
            advanceUntilIdle()

            assertTrue(
                runtime.state.value is ConversationState.Idle || runtime.state.value is ConversationState.ErrorRecovery,
                "${case.id}: ${runtime.state.value}",
            )
            assertTrue(fakes.cleanup.cleanups <= 1, case.id)
            assertFalse(runtime.trace.value.any { it.state.startsWith("Capturing") } && fakes.capture.captures > 2)
            runtime.close()
        }
    }

    @Test
    fun `stale and duplicate callbacks cannot mutate a newer generation`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
        val runtime = ConversationOrchestrator(this, fakes.ports)
        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        advanceUntilIdle()
        val idle = runtime.state.value
        val stale = EffectToken(SessionGeneration(1), TurnOrdinal(1), EffectId(3))

        repeat(2) { runtime.inject(ConversationEvent.TurnRequestFailed(stale, ai.deskpara.waterbar.domain.TurnFailureReason.TIMEOUT)) }
        advanceUntilIdle()

        assertEquals(idle, runtime.state.value)
        runtime.close()
    }

    @Test
    fun `cancel invalidates a running model effect and cannot start later work`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        fakes.turns.script.enqueue(FakeStep(PortResult.Success(openingTurn), delayMs = 10_000))
        val runtime = ConversationOrchestrator(this, fakes.ports)
        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        runCurrent()
        assertInstanceOf(ConversationState.RequestingTurn::class.java, runtime.state.value)

        runtime.cancel()
        advanceUntilIdle()

        assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        assertEquals(1, fakes.turns.requests)
        assertEquals(0, fakes.playback.plays)
        assertEquals(0, fakes.capture.captures)
        assertEquals(0, fakes.perception.requests)
        assertEquals(1, fakes.cleanup.cleanups)
        runtime.close()
    }

    @Test
    fun `slow Bluetooth preparation is concurrent and does not hold the first turn`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        fakes.ears.delayMs = 10_000
        fakes.direction.delayMs = 10_000
        fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn), delayMs = 20_000))
        val runtime = ConversationOrchestrator(this, fakes.ports)

        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        runCurrent()

        assertInstanceOf(ConversationState.RequestingTurn::class.java, runtime.state.value)
        assertEquals(1, fakes.turns.requests)
        assertEquals(1, fakes.ears.preparations)
        assertEquals(1, fakes.direction.orientations)
        assertEquals(0, fakes.ears.completions)
        assertEquals(0, fakes.direction.completions)

        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, fakes.ears.completions)
        assertEquals(1, fakes.direction.completions)

        runtime.cancel()
        advanceUntilIdle()
        assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        runtime.close()
    }

    @Test
    fun `slow model selected ear action cannot hold reply playback or cleanup`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        fakes.ears.actionDelayMs = 10_000
        fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurnWithEarAction)))
        fakes.playback.script.enqueue(FakeStep(PortResult.Success(Unit), delayMs = 1_000))
        val runtime = ConversationOrchestrator(this, fakes.ports)

        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        runCurrent()

        assertInstanceOf(ConversationState.Speaking::class.java, runtime.state.value)
        assertEquals(listOf(EarAction.HAPPY), fakes.ears.actions)
        assertEquals(1, fakes.playback.plays)
        assertEquals(0, fakes.ears.actionCompletions)

        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        assertEquals(0, fakes.ears.actionCompletions)
        assertEquals(1, fakes.cleanup.cleanups)
        runtime.close()
    }

    @Test
    fun `late cancellation-resistant callback cannot mutate a newer session`() = runTest {
        val fakes = FaultCapableFakeEnvironment()
        val stubborn = object : TurnPort {
            var requests = 0
            override suspend fun request(
                token: EffectToken,
                history: List<ai.deskpara.waterbar.domain.HistoryEntry>,
                closingRequest: Boolean,
            ): PortResult<String> {
                requests += 1
                return if (requests == 1) {
                    withContext(NonCancellable) {
                        delay(2_000)
                        PortResult.Success(openingTurn)
                    }
                } else {
                    PortResult.Success(terminalTurn)
                }
            }
        }
        val runtime = ConversationOrchestrator(this, fakes.ports.copy(turns = stubborn))
        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        runCurrent()
        runtime.cancel()
        runCurrent()
        runtime.start(RuntimeConfiguration(RuntimeMode.OFFLINE))
        advanceUntilIdle()

        assertInstanceOf(ConversationState.Idle::class.java, runtime.state.value)
        assertEquals(2, stubborn.requests)
        assertEquals(0, fakes.capture.captures)
        assertEquals(1, fakes.playback.plays)
        assertEquals(2, fakes.cleanup.cleanups)
        runtime.close()
    }

    @Test
    fun `fakes expose every adversarial dock queue and delay control`() = runTest {
        val turns = ScriptedTurnPort(capacity = 1)
        assertTrue(turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn))))
        assertFalse(turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn))))
        assertTrue(turns.script.overflowed)
        assertEquals(
            setOf("NONE", "DISCONNECT_BEFORE_ACK", "NACK", "LOW_CONFIDENCE", "QUEUE_OVERFLOW", "LATCHED_FAULT"),
            FakeDirectionFault.entries.map { it.name }.toSet(),
        )
        assertEquals(
            setOf("NONE", "DISCONNECT_BEFORE_WRITE", "QUEUE_OVERFLOW", "LATCHED_FAULT"),
            FakeEarFault.entries.map { it.name }.toSet(),
        )

        val direction = FakeDirectionDockPort()
        direction.fault = FakeDirectionFault.LOW_CONFIDENCE
        val lowConfidence = assertInstanceOf(PortResult.Success::class.java, direction.orientOnce())
        assertEquals(40, (lowConfidence.value as DirectionObservation).confidence)
        FakeDirectionFault.entries
            .filterNot { it == FakeDirectionFault.NONE || it == FakeDirectionFault.LOW_CONFIDENCE }
            .forEach { fault ->
                direction.fault = fault
                assertInstanceOf(PortResult.Failure::class.java, direction.orientOnce(), fault.name)
            }

        val delayed = BoundedScript<String>()
        delayed.enqueue(FakeStep(PortResult.Success("done"), delayMs = 100))
        var completed = false
        backgroundScope.launch {
            assertEquals(PortResult.Success("done"), delayed.next(PortResult.Failure(RuntimeFailure.MODEL_FAILED)))
            completed = true
        }
        advanceTimeBy(99)
        assertFalse(completed)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(completed)
    }

    private fun golden(id: String): String = checkNotNull(javaClass.getResource("/golden/$id.trace"))
        .readText()
        .trimEnd()

    private data class Scenario(
        val id: String,
        val mode: RuntimeMode,
        val turns: List<String>,
        val perceptions: List<String>,
        val expectedCaptures: Int,
        val expectedWaterTurnCount: Int,
    )

    private data class FaultCase(
        val id: String,
        val configure: (FaultCapableFakeEnvironment) -> Unit,
    )

    private companion object {
        val openingTurn = """{"reply":"说吧，我听着呢。","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":8,"camera":"off","camera_seconds":0,"prompt":"转写用户原话。"}}"""
        val videoTurn = """{"reply":"让我看看你的胜利手势。","mood":"happy","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":0,"camera":"video","camera_seconds":2,"prompt":"判断人物是否做出比心手势。"}}"""
        val terminalTurn = """{"reply":"行啦，喝一口再走。","mood":"happy","end":true,"speak":true,"ear_action":null,"magic_audio":null,"next_input":null}"""
        val terminalTurnWithEarAction =
            """{"reply":"行啦，喝一口再走。","mood":"happy","end":true,"speak":true,"ear_action":"happy","magic_audio":null,"next_input":null}"""
        val quietTurn = """{"reply":"收到，我闭嘴，你休息。","mood":"quiet","end":true,"speak":false,"ear_action":null,"magic_audio":null,"next_input":null}"""
        val perception = """{"status":"ok","observation":"用户完成了重要工作。","confidence":0.92}"""
        val heartPerception = """{"status":"ok","observation":"人物做出了清晰的比心手势。","confidence":0.98}"""

        val scenarios = listOf(
            Scenario(
                id = "stress-meeting-water",
                mode = RuntimeMode.OFFLINE,
                turns = listOf(openingTurn, terminalTurn),
                perceptions = listOf(perception),
                expectedCaptures = 1,
                expectedWaterTurnCount = 2,
            ),
            Scenario(
                id = "victory-heart-video",
                mode = RuntimeMode.DEMO,
                turns = listOf(openingTurn, videoTurn, terminalTurn),
                perceptions = listOf(perception, heartPerception),
                expectedCaptures = 2,
                expectedWaterTurnCount = 3,
            ),
            Scenario(
                id = "quiet-no-speech",
                mode = RuntimeMode.OFFLINE,
                turns = listOf(quietTurn),
                perceptions = emptyList(),
                expectedCaptures = 0,
                expectedWaterTurnCount = 1,
            ),
        )

        val faultCases = listOf(
            FaultCase("preparation-failed") { fakes ->
                fakes.preparation.result = PortResult.Failure(RuntimeFailure.PREPARATION_FAILED)
            },
            FaultCase("permission-denied") { fakes ->
                fakes.permissions.result = PortResult.Failure(RuntimeFailure.PERMISSION_DENIED)
            },
            FaultCase("corrupt-turn") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success("{")))
                fakes.perception.script.enqueue(FakeStep(PortResult.Success(perception)))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("model-timeout") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Failure(RuntimeFailure.MODEL_TIMEOUT)))
                fakes.perception.script.enqueue(FakeStep(PortResult.Success(perception)))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("tts-timeout") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
                fakes.playback.script.enqueue(FakeStep(PortResult.Failure(RuntimeFailure.TTS_TIMEOUT)))
            },
            FaultCase("camera-denied") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(videoTurn)))
                fakes.capture.script.enqueue(FakeStep(PortResult.Failure(RuntimeFailure.CAPTURE_DENIED)))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("no-input") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(openingTurn)))
                fakes.capture.script.enqueue(FakeStep(PortResult.Failure(RuntimeFailure.CAPTURE_NO_INPUT)))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("perception-invalid") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(openingTurn)))
                fakes.perception.script.enqueue(FakeStep(PortResult.Success("[]")))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("perception-timeout") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(openingTurn)))
                fakes.perception.script.enqueue(FakeStep(PortResult.Failure(RuntimeFailure.PERCEPTION_TIMEOUT)))
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("ble-unavailable") { fakes ->
                fakes.ears.fault = FakeEarFault.DISCONNECT_BEFORE_WRITE
                fakes.direction.fault = FakeDirectionFault.NACK
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
            },
            FaultCase("cleanup-timeout") { fakes ->
                fakes.turns.script.enqueue(FakeStep(PortResult.Success(terminalTurn)))
                fakes.cleanup.result = CleanupResult.TimedOut(setOf("media"))
            },
        )
    }
}
