package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.MagicAudio
import ai.deskpara.waterbar.contracts.TurnResponse
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConversationReducerTest {
    @Test
    fun `normal conversation preserves reply-before-capture then cleans all content`() {
        val clock = VirtualClock(10_000)
        var transition = ConversationReducer.reduce(ConversationState.Idle(), ConversationEvent.HotwordDetected(clock.nowMs()))
        val starting = assertInstanceOf(ConversationState.Starting::class.java, transition.state)
        assertEquals(2, transition.effects.size)

        transition = ConversationReducer.reduce(starting, ConversationEvent.SessionPrepared(starting.prepareToken))
        val firstRequest = assertInstanceOf(ConversationState.RequestingTurn::class.java, transition.state)
        assertEquals(1, firstRequest.session.turn.value)

        transition = ConversationReducer.reduce(
            firstRequest,
            ConversationEvent.TurnResponseReceived(firstRequest.requestToken, audioTurn),
        )
        val speaking = assertInstanceOf(ConversationState.Speaking::class.java, transition.state)
        assertTrue(transition.effects.single() is ConversationEffect.PlayReply)

        transition = ConversationReducer.reduce(speaking, ConversationEvent.ReplyCompleted(speaking.playbackToken))
        val capturing = assertInstanceOf(ConversationState.Capturing::class.java, transition.state)
        assertEquals(12, capturing.request.micSeconds)

        transition = ConversationReducer.reduce(
            capturing,
            ConversationEvent.CaptureCompleted(capturing.captureToken, audioPayload("session-a.wav")),
        )
        val perceiving = assertInstanceOf(ConversationState.Perceiving::class.java, transition.state)
        assertEquals(1, perceiving.session.media.size)

        transition = ConversationReducer.reduce(
            perceiving,
            ConversationEvent.PerceptionCompleted(perceiving.perceptionToken, perception),
        )
        val secondRequest = assertInstanceOf(ConversationState.RequestingTurn::class.java, transition.state)
        assertTrue(secondRequest.session.media.isEmpty())
        assertEquals(2, secondRequest.session.turn.value)

        transition = ConversationReducer.reduce(
            secondRequest,
            ConversationEvent.TurnResponseReceived(secondRequest.requestToken, terminalTurn),
        )
        val terminalSpeaking = assertInstanceOf(ConversationState.Speaking::class.java, transition.state)
        transition = ConversationReducer.reduce(
            terminalSpeaking,
            ConversationEvent.ReplyCompleted(terminalSpeaking.playbackToken),
        )
        val cleanup = assertInstanceOf(ConversationState.ClosingCleanup::class.java, transition.state)
        assertEquals(CloseReason.COMPLETED, cleanup.reason)
        assertEquals(
            setOf("generation", "reason", "cleanupToken"),
            cleanup::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") }.toSet(),
        )

        clock.advanceBy(1_000)
        transition = ConversationReducer.reduce(cleanup, ConversationEvent.CleanupSucceeded(cleanup.cleanupToken, clock.nowMs()))
        val cooldown = assertInstanceOf(ConversationState.Cooldown::class.java, transition.state)
        transition = ConversationReducer.reduce(
            cooldown,
            ConversationEvent.CooldownElapsed(cooldown.cooldownToken, cooldown.untilMs - 1),
        )
        assertEquals(cooldown, transition.state)
        transition = ConversationReducer.reduce(
            cooldown,
            ConversationEvent.CooldownElapsed(cooldown.cooldownToken, cooldown.untilMs),
        )
        assertInstanceOf(ConversationState.Idle::class.java, transition.state)
    }

    @Test
    fun `user cancellation invalidates generation and every old callback is a no-op`() {
        val startingTransition = ConversationReducer.reduce(ConversationState.Idle(), ConversationEvent.HotwordDetected(0))
        val starting = startingTransition.state as ConversationState.Starting
        val oldGeneration = starting.generation
        val oldTokens = starting.session.pendingEffects.toList()

        val cancel = ConversationReducer.reduce(starting, ConversationEvent.UserCancelled)
        val cleanup = cancel.state as ConversationState.ClosingCleanup
        assertNotEquals(oldGeneration, cleanup.generation)
        assertEquals(listOf(ConversationEffect.CleanupSession(cleanup.cleanupToken, CloseReason.USER_CANCELLED)), cancel.effects)

        val staleEvents = oldTokens.flatMap { token ->
            listOf(
                ConversationEvent.SessionPrepared(token),
                ConversationEvent.TurnResponseReceived(token, audioTurn),
                ConversationEvent.ReplyCompleted(token),
                ConversationEvent.CaptureCompleted(token, audioPayload("stale.wav")),
                ConversationEvent.PerceptionCompleted(token, perception),
                ConversationEvent.SessionTimedOut(token),
            )
        }
        staleEvents.shuffled(Random(19)).forEach { stale ->
            val ignored = ConversationReducer.reduce(cleanup, stale)
            assertEquals(cleanup, ignored.state)
            assertTrue(ignored.effects.isEmpty())
        }

        val cooldown = ConversationReducer.reduce(
            cleanup,
            ConversationEvent.CleanupSucceeded(cleanup.cleanupToken, 100),
        ).state as ConversationState.Cooldown
        val idle = ConversationReducer.reduce(
            cooldown,
            ConversationEvent.CooldownElapsed(cooldown.cooldownToken, cooldown.untilMs),
        ).state as ConversationState.Idle
        val sessionB = ConversationReducer.reduce(idle, ConversationEvent.ScreenStartRequested(cooldown.untilMs + 1)).state
        staleEvents.forEach { stale -> assertEquals(sessionB, ConversationReducer.reduce(sessionB, stale).state) }
    }

    @Test
    fun `a valid token for the wrong pending effect cannot be confused with the expected callback`() {
        val starting = ConversationReducer.reduce(
            ConversationState.Idle(),
            ConversationEvent.HotwordDetected(0),
        ).state as ConversationState.Starting
        val result = ConversationReducer.reduce(
            starting,
            ConversationEvent.SessionPrepared(starting.session.timeoutToken),
        )
        assertEquals(starting, result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `capture failure permits one closing request and rejects a nonterminal closing response`() {
        var state: ConversationState = advanceToCapture(audioTurn)
        val capture = state as ConversationState.Capturing
        state = ConversationReducer.reduce(
            capture,
            ConversationEvent.CaptureFailed(capture.captureToken, CaptureFailureReason.PERMISSION_DENIED),
        ).state
        val closingRequest = state as ConversationState.RequestingTurn
        assertTrue(closingRequest.closingRequest)
        assertTrue(closingRequest.session.closingOpportunityUsed)

        state = ConversationReducer.reduce(
            closingRequest,
            ConversationEvent.TurnResponseReceived(closingRequest.requestToken, audioTurn),
        ).state
        val forcedTerminal = state as ConversationState.Speaking
        assertTrue(forcedTerminal.response.end)

        state = ConversationReducer.reduce(
            forcedTerminal,
            ConversationEvent.ReplyCompleted(forcedTerminal.playbackToken),
        ).state
        val cleanup = state as ConversationState.ClosingCleanup
        assertEquals(CloseReason.COMPLETED, cleanup.reason)
    }

    @Test
    fun `speak false waits silently before advancing to capture`() {
        val silentTurn = TurnResponseFactory.parse(
            """{"reply":"小声说，我在听。","mood":"quiet","end":false,"speak":false,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":3,"camera":"off","camera_seconds":0,"prompt":"转写用户原话。"}}""",
        )
        val starting = ConversationReducer.reduce(
            ConversationState.Idle(),
            ConversationEvent.ScreenStartRequested(0),
        ).state as ConversationState.Starting
        val requesting = ConversationReducer.reduce(
            starting,
            ConversationEvent.SessionPrepared(starting.prepareToken),
        ).state as ConversationState.RequestingTurn
        val presentation = ConversationReducer.reduce(
            requesting,
            ConversationEvent.TurnResponseReceived(requesting.requestToken, silentTurn),
        )
        val silent = presentation.state as ConversationState.SilentReply
        assertTrue(presentation.effects.single() is ConversationEffect.WaitSilentReply)

        val afterStop = ConversationReducer.reduce(silent, ConversationEvent.ReplyCompleted(silent.dwellToken)).state
        assertInstanceOf(ConversationState.Capturing::class.java, afterStop)
    }

    @Test
    fun `partial combined capture becomes one failed observation without recapture`() {
        val combined = TurnResponseFactory.parse(
            """{"reply":"让我听听也看看。","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":3,"camera":"video","camera_seconds":2,"prompt":"描述声音和动作。"}}""",
        )
        val capture = advanceToCapture(combined)
        val result = ConversationReducer.reduce(
            capture,
            ConversationEvent.CaptureCompleted(capture.captureToken, audioPayload("partial.wav")),
        )
        val closing = result.state as ConversationState.RequestingTurn
        assertTrue(closing.closingRequest)
        assertFalse(result.effects.any { it is ConversationEffect.CaptureInput })
    }

    @Test
    fun `magic audio plays after reply and before combined observation capture`() {
        val magicTurn = TurnResponseFactory.parse(
            """{"reply":"跟着我念第一句。","mood":"happy","end":false,"speak":true,"ear_action":null,"magic_audio":"moemoe","next_input":{"mic_seconds":3,"camera":"video","camera_seconds":3,"prompt":"判断用户是否跟念 moemoe。"}}""",
        )
        val speaking = advanceToSpeaking(magicTurn)
        val cue = ConversationReducer.reduce(
            speaking,
            ConversationEvent.ReplyCompleted(speaking.playbackToken),
        )
        val playing = assertInstanceOf(ConversationState.PlayingMagicAudio::class.java, cue.state)
        val effect = assertInstanceOf(ConversationEffect.PlayMagicAudio::class.java, cue.effects.single())
        assertEquals(MagicAudio.MOEMOE, effect.audio)

        val capture = ConversationReducer.reduce(
            playing,
            ConversationEvent.MagicAudioCompleted(playing.playbackToken),
        ).state as ConversationState.Capturing
        assertEquals(3, capture.request.micSeconds)
        assertEquals("VIDEO", capture.request.camera.name)
    }

    @Test
    fun `ten thousand seeded traces preserve invariants and converge through cleanup`() {
        repeat(10_000) { seed ->
            val random = Random(seed)
            var state: ConversationState = ConversationState.Idle()
            state = ConversationReducer.reduce(state, ConversationEvent.HotwordDetected(seed.toLong())).state

            repeat(24) {
                val event = if (random.nextInt(10) < 2) staleEvent(seed, random) else validProgressEvent(state, seed)
                val transition = ConversationReducer.reduce(state, event)
                ConversationInvariants.requireValid(transition)
                if (event is ConversationEvent.DockFailed) assertEquals(state, transition.state)
                state = transition.state
            }

            if (state is ConversationState.Starting ||
                state is ConversationState.RequestingTurn ||
                state is ConversationState.Speaking ||
                state is ConversationState.SilentReply ||
                state is ConversationState.PlayingMagicAudio ||
                state is ConversationState.Capturing ||
                state is ConversationState.Perceiving
            ) {
                state = ConversationReducer.reduce(state, ConversationEvent.UserCancelled).state
            }
            assertTrue(
                state is ConversationState.ClosingCleanup ||
                    state is ConversationState.Cooldown ||
                    state is ConversationState.Idle ||
                    state is ConversationState.ErrorRecovery,
                "seed=$seed state=$state",
            )
        }
    }

    private fun validProgressEvent(state: ConversationState, seed: Int): ConversationEvent = when (state) {
        is ConversationState.Idle -> ConversationEvent.ScreenStartRequested(seed.toLong())
        is ConversationState.Starting -> ConversationEvent.SessionPrepared(state.prepareToken)
        is ConversationState.RequestingTurn -> ConversationEvent.TurnResponseReceived(
            state.requestToken,
            if (state.closingRequest || state.session.turn.value >= 3) terminalTurn else audioTurn,
        )
        is ConversationState.Speaking -> ConversationEvent.ReplyCompleted(state.playbackToken)
        is ConversationState.SilentReply -> ConversationEvent.ReplyCompleted(state.dwellToken)
        is ConversationState.PlayingMagicAudio -> ConversationEvent.MagicAudioCompleted(state.playbackToken)
        is ConversationState.Capturing -> ConversationEvent.CaptureCompleted(state.captureToken, payloadFor(state))
        is ConversationState.Perceiving -> ConversationEvent.PerceptionCompleted(state.perceptionToken, perception)
        is ConversationState.ClosingCleanup -> ConversationEvent.CleanupSucceeded(state.cleanupToken, seed.toLong())
        is ConversationState.Cooldown -> ConversationEvent.CooldownElapsed(state.cooldownToken, state.untilMs)
        is ConversationState.ErrorRecovery -> ConversationEvent.PresenceDetected
    }

    private fun staleEvent(seed: Int, random: Random): ConversationEvent {
        val token = EffectToken(SessionGeneration(99_000L + seed), TurnOrdinal(random.nextInt(0, 6)), EffectId(99))
        return when (random.nextInt(6)) {
            0 -> ConversationEvent.TurnResponseReceived(token, terminalTurn)
            1 -> ConversationEvent.ReplyCompleted(token)
            2 -> ConversationEvent.CaptureCompleted(token, audioPayload("stale-$seed.wav"))
            3 -> ConversationEvent.PerceptionCompleted(token, perception)
            4 -> ConversationEvent.SessionTimedOut(token)
            else -> ConversationEvent.DockFailed(DockFailureReason.DISCONNECTED)
        }
    }

    private fun advanceToSpeaking(response: TurnResponse): ConversationState.Speaking {
        val starting = ConversationReducer.reduce(ConversationState.Idle(), ConversationEvent.HotwordDetected(0)).state
            as ConversationState.Starting
        val requesting = ConversationReducer.reduce(starting, ConversationEvent.SessionPrepared(starting.prepareToken)).state
            as ConversationState.RequestingTurn
        return ConversationReducer.reduce(
            requesting,
            ConversationEvent.TurnResponseReceived(requesting.requestToken, response),
        ).state as ConversationState.Speaking
    }

    private fun advanceToCapture(response: TurnResponse): ConversationState.Capturing {
        val speaking = advanceToSpeaking(response)
        return ConversationReducer.reduce(speaking, ConversationEvent.ReplyCompleted(speaking.playbackToken)).state
            as ConversationState.Capturing
    }

    private fun payloadFor(state: ConversationState.Capturing): CapturePayload {
        val media = buildList {
            if (state.request.micSeconds > 0) add(MediaReference(MediaKind.AUDIO, "audio.wav"))
            when (state.request.camera.name) {
                "IMAGE" -> add(MediaReference(MediaKind.IMAGE, "image.jpg"))
                "VIDEO" -> add(MediaReference(MediaKind.VIDEO, "video.mp4"))
            }
        }
        return CapturePayload(media)
    }

    private fun audioPayload(path: String) = CapturePayload(listOf(MediaReference(MediaKind.AUDIO, path)))

    private companion object {
        val audioTurn = TurnResponseFactory.parse(
            """{"reply":"说吧，我听着呢。","mood":"neutral","end":false,"speak":true,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":12,"camera":"off","camera_seconds":0,"prompt":"转写用户原话。"}}""",
        )
        val terminalTurn = TurnResponseFactory.parse(
            """{"reply":"行啦，喝一口再走。","mood":"happy","end":true,"speak":true,"ear_action":null,"magic_audio":null,"next_input":null}""",
        )
        val perception = PerceptionResultFactory.parse(
            """{"status":"ok","observation":"用户说今天完成了重要工作。","confidence":0.92}""",
        )
    }
}
