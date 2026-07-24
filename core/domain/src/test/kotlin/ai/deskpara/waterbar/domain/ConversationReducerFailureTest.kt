package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConversationReducerFailureTest {
    @Test
    fun `start failure timeout lifecycle stop and duplicate cancel each emit cleanup at most once`() {
        val starting = start()
        val failed = ConversationReducer.reduce(
            starting,
            ConversationEvent.SessionPreparationFailed(starting.prepareToken),
        )
        assertCleanup(failed, CloseReason.START_FAILED)

        val timedOut = ConversationReducer.reduce(starting, ConversationEvent.SessionTimedOut(starting.session.timeoutToken))
        assertCleanup(timedOut, CloseReason.SESSION_TIMEOUT)

        val stopped = ConversationReducer.reduce(starting, ConversationEvent.LifecycleStopped)
        val cleanup = assertCleanup(stopped, CloseReason.LIFECYCLE_STOPPED)
        assertEquals(cleanup, ConversationReducer.reduce(cleanup, ConversationEvent.UserCancelled).state)
        assertTrue(ConversationReducer.reduce(cleanup, ConversationEvent.UserCancelled).effects.isEmpty())
    }

    @Test
    fun `first turn failure uses opening fallback while later failure closes with a named water`() {
        var requesting = requestFirstTurn()
        var transition = ConversationReducer.reduce(
            requesting,
            ConversationEvent.TurnRequestFailed(requesting.requestToken, TurnFailureReason.NETWORK),
        )
        val opening = transition.state as ConversationState.Speaking
        assertFalse(opening.response.end)
        assertEquals(null, opening.response.drinkName)

        val capture = ConversationReducer.reduce(opening, ConversationEvent.ReplyFailed(opening.playbackToken, PlaybackFailureReason.PLAYER_ERROR))
            .state as ConversationState.Capturing
        val perceiving = ConversationReducer.reduce(
            capture,
            ConversationEvent.CaptureCompleted(
                capture.captureToken,
                CapturePayload(listOf(MediaReference(MediaKind.AUDIO, "ephemeral.wav"))),
            ),
        ).state as ConversationState.Perceiving
        requesting = ConversationReducer.reduce(
            perceiving,
            ConversationEvent.PerceptionCompleted(perceiving.perceptionToken, observation),
        ).state as ConversationState.RequestingTurn
        transition = ConversationReducer.reduce(
            requesting,
            ConversationEvent.TurnRequestFailed(requesting.requestToken, TurnFailureReason.TIMEOUT),
        )
        val terminal = transition.state as ConversationState.Speaking
        assertTrue(terminal.response.end)
        assertTrue(terminal.response.drinkName!!.endsWith("水"))
    }

    @Test
    fun `perception failure gets exactly one closing opportunity and no media survives`() {
        val capture = advanceToCapture()
        val perceiving = ConversationReducer.reduce(
            capture,
            ConversationEvent.CaptureCompleted(
                capture.captureToken,
                CapturePayload(listOf(MediaReference(MediaKind.AUDIO, "temporary.wav"))),
            ),
        ).state as ConversationState.Perceiving
        val closing = ConversationReducer.reduce(
            perceiving,
            ConversationEvent.PerceptionFailed(perceiving.perceptionToken, PerceptionFailureReason.TIMEOUT),
        ).state as ConversationState.RequestingTurn
        assertTrue(closing.closingRequest)
        assertTrue(closing.session.closingOpportunityUsed)
        assertTrue(closing.session.media.isEmpty())

        val terminal = ConversationReducer.reduce(
            closing,
            ConversationEvent.TurnRequestFailed(closing.requestToken, TurnFailureReason.TIMEOUT),
        ).state as ConversationState.Speaking
        assertTrue(terminal.response.end)
    }

    @Test
    fun `fifth main turn cannot open another capture`() {
        var state: ConversationState = requestFirstTurn()
        repeat(DomainModule.MAX_TURNS) { index ->
            val request = state as ConversationState.RequestingTurn
            val speaking = ConversationReducer.reduce(
                request,
                ConversationEvent.TurnResponseReceived(request.requestToken, nonterminal),
            ).state as ConversationState.Speaking
            state = ConversationReducer.reduce(speaking, ConversationEvent.ReplyCompleted(speaking.playbackToken)).state
            if (index < DomainModule.MAX_TURNS - 1) {
                val capture = state as ConversationState.Capturing
                val perceiving = ConversationReducer.reduce(
                    capture,
                    ConversationEvent.CaptureCompleted(
                        capture.captureToken,
                        CapturePayload(listOf(MediaReference(MediaKind.AUDIO, "turn-$index.wav"))),
                    ),
                ).state as ConversationState.Perceiving
                state = ConversationReducer.reduce(
                    perceiving,
                    ConversationEvent.PerceptionCompleted(perceiving.perceptionToken, observation),
                ).state
            }
        }
        val forcedTerminal = state as ConversationState.Speaking
        assertTrue(forcedTerminal.response.end)
        assertFalse(ConversationReducer.reduce(forcedTerminal, ConversationEvent.DockFailed(DockFailureReason.FAULT)).effects.any {
            it is ConversationEffect.CaptureInput
        })
    }

    @Test
    fun `cleanup timeout enters disarmed recovery and cannot rearm from an unrelated callback`() {
        val cleanup = ConversationReducer.reduce(start(), ConversationEvent.UserCancelled).state
            as ConversationState.ClosingCleanup
        val recovery = ConversationReducer.reduce(
            cleanup,
            ConversationEvent.CleanupFailedTimeout(cleanup.cleanupToken, setOf("camera", "media_file")),
        ).state as ConversationState.ErrorRecovery
        assertEquals(setOf("camera", "media_file"), recovery.remainingResourceKinds)

        val unrelated = EffectToken(recovery.generation, TurnOrdinal(0), EffectId(9_999))
        assertEquals(
            recovery,
            ConversationReducer.reduce(recovery, ConversationEvent.CleanupSucceeded(unrelated, 4_000)).state,
        )
        assertEquals(recovery, ConversationReducer.reduce(recovery, ConversationEvent.HotwordDetected(5_000)).state)
    }

    @Test
    fun `startup and failed retries stay in recovery until cleanup succeeds then cools down`() {
        var state: ConversationState = ConversationState.Idle(hotwordArmed = false)
        state = ConversationReducer.reduce(
            state,
            ConversationEvent.StartupRecoveryRequired(setOf("session_media")),
        ).state
        val recovery = state as ConversationState.ErrorRecovery
        assertEquals(setOf("session_media"), recovery.remainingResourceKinds)

        var transition = ConversationReducer.reduce(recovery, ConversationEvent.RecoveryRequested)
        var cleanup = transition.state as ConversationState.ClosingCleanup
        assertEquals(CloseReason.CLEANUP_RECOVERY, cleanup.reason)
        assertEquals(
            listOf(ConversationEffect.CleanupSession(cleanup.cleanupToken, CloseReason.CLEANUP_RECOVERY)),
            transition.effects,
        )

        state = ConversationReducer.reduce(
            cleanup,
            ConversationEvent.CleanupFailedTimeout(cleanup.cleanupToken, setOf("session_media")),
        ).state
        val failedAgain = state as ConversationState.ErrorRecovery
        assertTrue(failedAgain.nextEffectId > cleanup.cleanupToken.effectId.value)
        assertEquals(failedAgain, ConversationReducer.reduce(failedAgain, ConversationEvent.ScreenStartRequested(50)).state)

        transition = ConversationReducer.reduce(failedAgain, ConversationEvent.RecoveryRequested)
        cleanup = transition.state as ConversationState.ClosingCleanup
        val cooldown = ConversationReducer.reduce(
            cleanup,
            ConversationEvent.CleanupSucceeded(cleanup.cleanupToken, 100),
        ).state as ConversationState.Cooldown
        val idle = ConversationReducer.reduce(
            cooldown,
            ConversationEvent.CooldownElapsed(cooldown.cooldownToken, cooldown.untilMs),
        ).state as ConversationState.Idle
        assertTrue(idle.hotwordArmed)
    }

    @Test
    fun `hotword presence and dock faults never disturb an active conversation`() {
        val requesting = requestFirstTurn()
        val events = listOf(
            ConversationEvent.HotwordDetected(1),
            ConversationEvent.ScreenStartRequested(1),
            ConversationEvent.PresenceDetected,
            ConversationEvent.DockFailed(DockFailureReason.UNAVAILABLE),
            ConversationEvent.DockFailed(DockFailureReason.FAULT),
        )
        events.forEach { event ->
            val result = ConversationReducer.reduce(requesting, event)
            assertEquals(requesting, result.state)
            assertTrue(result.effects.isEmpty())
        }
    }

    private fun start(): ConversationState.Starting = ConversationReducer.reduce(
        ConversationState.Idle(),
        ConversationEvent.HotwordDetected(0),
    ).state as ConversationState.Starting

    private fun requestFirstTurn(): ConversationState.RequestingTurn {
        val starting = start()
        return ConversationReducer.reduce(starting, ConversationEvent.SessionPrepared(starting.prepareToken)).state
            as ConversationState.RequestingTurn
    }

    private fun advanceToCapture(): ConversationState.Capturing {
        val request = requestFirstTurn()
        val speaking = ConversationReducer.reduce(
            request,
            ConversationEvent.TurnResponseReceived(request.requestToken, nonterminal),
        ).state as ConversationState.Speaking
        return ConversationReducer.reduce(speaking, ConversationEvent.ReplyCompleted(speaking.playbackToken)).state
            as ConversationState.Capturing
    }

    private fun assertCleanup(transition: Transition, reason: CloseReason): ConversationState.ClosingCleanup {
        val cleanup = assertInstanceOf(ConversationState.ClosingCleanup::class.java, transition.state)
        assertEquals(reason, cleanup.reason)
        assertEquals(1, transition.effects.filterIsInstance<ConversationEffect.CleanupSession>().size)
        return cleanup
    }

    private companion object {
        val nonterminal = TurnResponseFactory.parse(
            """{"reply":"再说一点，我听着。","mood":"neutral","end":false,"drink_name":null,"speak":true,"next_input":{"mic_seconds":4,"camera":"off","camera_seconds":0,"prompt":"转写用户原话。"}}""",
        )
        val observation = PerceptionResultFactory.parse(
            """{"status":"ok","observation":"用户继续讲述当前感受。","confidence":0.8}""",
        )
    }
}
