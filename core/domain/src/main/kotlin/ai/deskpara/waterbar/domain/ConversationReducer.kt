package ai.deskpara.waterbar.domain

import ai.deskpara.waterbar.contracts.LocalFallbacks
import ai.deskpara.waterbar.contracts.PerceptionResult
import ai.deskpara.waterbar.contracts.PerceptionStatus
import ai.deskpara.waterbar.contracts.TurnResponse

object ConversationReducer {
    fun reduce(state: ConversationState, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.QuietModeChanged -> quietModeChanged(state, event.enabled)
        ConversationEvent.UserCancelled -> cancel(state, CloseReason.USER_CANCELLED)
        ConversationEvent.LifecycleStopped -> cancel(state, CloseReason.LIFECYCLE_STOPPED)
        is ConversationEvent.SessionTimedOut -> sessionTimedOut(state, event)
        else -> reduceStateEvent(state, event)
    }.also(ConversationInvariants::requireValid)

    private fun reduceStateEvent(state: ConversationState, event: ConversationEvent): Transition = when (state) {
        is ConversationState.Idle -> reduceIdle(state, event)
        is ConversationState.Starting -> reduceStarting(state, event)
        is ConversationState.RequestingTurn -> reduceRequesting(state, event)
        is ConversationState.Speaking -> reduceSpeaking(state, event)
        is ConversationState.SilentReply -> reduceSilent(state, event)
        is ConversationState.Capturing -> reduceCapturing(state, event)
        is ConversationState.Perceiving -> reducePerceiving(state, event)
        is ConversationState.ClosingCleanup -> reduceCleanup(state, event)
        is ConversationState.Cooldown -> reduceCooldown(state, event)
        is ConversationState.ErrorRecovery -> reduceRecovery(state, event)
    }

    private fun reduceIdle(state: ConversationState.Idle, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.HotwordDetected -> start(state, event.nowMs, SessionTrigger.HOTWORD)
        is ConversationEvent.ScreenStartRequested -> start(state, event.nowMs, SessionTrigger.SCREEN)
        is ConversationEvent.StartupRecoveryRequired -> if (event.remainingResourceKinds.isEmpty()) {
            Transition(state.copy(hotwordArmed = true))
        } else {
            Transition(
                ConversationState.ErrorRecovery(
                    generation = state.generation,
                    remainingResourceKinds = event.remainingResourceKinds,
                    quietMode = state.quietMode,
                ),
            )
        }
        else -> unchanged(state)
    }

    private fun start(state: ConversationState.Idle, nowMs: Long, trigger: SessionTrigger): Transition {
        val generation = state.generation.next()
        val timeoutToken = EffectToken(generation, TurnOrdinal(0), EffectId(1))
        val prepareToken = EffectToken(generation, TurnOrdinal(0), EffectId(2))
        val session = ActiveSession(
            generation = generation,
            startedAtMs = nowMs,
            deadlineAtMs = nowMs + DomainModule.SESSION_DURATION_MS,
            turn = TurnOrdinal(0),
            nextEffectId = 3,
            pendingEffects = setOf(timeoutToken, prepareToken),
            timeoutToken = timeoutToken,
            cameraCaptures = 0,
            closingOpportunityUsed = false,
            quietMode = state.quietMode,
            history = emptyList(),
            media = emptyList(),
        )
        return Transition(
            ConversationState.Starting(session, trigger, prepareToken),
            listOf(
                ConversationEffect.ScheduleSessionTimeout(timeoutToken, session.deadlineAtMs),
                ConversationEffect.PrepareSession(prepareToken, trigger),
            ),
        )
    }

    private fun reduceStarting(state: ConversationState.Starting, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.SessionPrepared -> ifAccepted(state, state.session, state.prepareToken, event.token) { session ->
            requestTurn(session, closing = false)
        }
        is ConversationEvent.SessionPreparationFailed -> ifAccepted(state, state.session, state.prepareToken, event.token) { session ->
            beginCleanup(session, CloseReason.START_FAILED)
        }
        else -> unchanged(state)
    }

    private fun reduceRequesting(
        state: ConversationState.RequestingTurn,
        event: ConversationEvent,
    ): Transition = when (event) {
        is ConversationEvent.TurnResponseReceived -> ifAccepted(state, state.session, state.requestToken, event.token) { session ->
            val response = if (state.closingRequest && !event.response.end) LocalFallbacks.terminal() else event.response
            presentReply(session, response)
        }
        is ConversationEvent.TurnRequestFailed -> ifAccepted(state, state.session, state.requestToken, event.token) { session ->
            val fallback = if (session.turn.value == 1 && !state.closingRequest) {
                LocalFallbacks.opening()
            } else {
                LocalFallbacks.terminal()
            }
            presentReply(session, fallback)
        }
        else -> unchanged(state)
    }

    private fun presentReply(sessionWithRequest: ActiveSession, response: TurnResponse): Transition {
        val session = sessionWithRequest.copy(
            history = sessionWithRequest.history + HistoryEntry.AssistantTurn(
                reply = response.reply,
                mood = response.mood,
                ended = response.end,
                drinkName = response.drinkName,
            ),
        )
        return if (session.quietMode || !response.speak) {
            val (updated, token) = issue(session)
            val duration = (response.reply.codePointCount(0, response.reply.length) * 80L).coerceIn(1_200L, 6_000L)
            Transition(
                ConversationState.SilentReply(updated, response, token),
                listOf(ConversationEffect.WaitSilentReply(token, duration)),
            )
        } else {
            val (updated, token) = issue(session)
            Transition(
                ConversationState.Speaking(updated, response, token),
                listOf(ConversationEffect.PlayReply(token, response.reply)),
            )
        }
    }

    private fun reduceSpeaking(state: ConversationState.Speaking, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.ReplyCompleted -> ifAccepted(state, state.session, state.playbackToken, event.token) { session ->
            afterReply(session, state.response)
        }
        is ConversationEvent.ReplyFailed -> ifAccepted(state, state.session, state.playbackToken, event.token) { session ->
            afterReply(session, state.response)
        }
        else -> unchanged(state)
    }

    private fun reduceSilent(state: ConversationState.SilentReply, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.ReplyCompleted -> ifAccepted(state, state.session, state.dwellToken, event.token) { session ->
            afterReply(session, state.response)
        }
        is ConversationEvent.ReplyFailed -> ifAccepted(state, state.session, state.dwellToken, event.token) { session ->
            afterReply(session, state.response)
        }
        else -> unchanged(state)
    }

    private fun afterReply(session: ActiveSession, response: TurnResponse): Transition {
        if (response.end) return beginCleanup(session, CloseReason.COMPLETED)
        val request = checkNotNull(response.nextInput)
        if (session.turn.value >= DomainModule.MAX_TURNS ||
            (request.requestsCamera() && session.cameraCaptures >= DomainModule.MAX_CAMERA_CAPTURES)
        ) {
            return presentReply(session, LocalFallbacks.terminal())
        }
        val cameraCaptures = session.cameraCaptures + if (request.requestsCamera()) 1 else 0
        val (updated, token) = issue(session.copy(cameraCaptures = cameraCaptures))
        return Transition(
            ConversationState.Capturing(updated, request, token),
            listOf(ConversationEffect.CaptureInput(token, request)),
        )
    }

    private fun reduceCapturing(state: ConversationState.Capturing, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.CaptureCompleted -> ifAccepted(state, state.session, state.captureToken, event.token) { session ->
            val media = event.payload.media.toList()
            if (!media.matches(state.request)) {
                closeAfterFailedObservation(session, "capture_partial")
            } else {
                val withMedia = session.copy(media = media)
                val (updated, token) = issue(withMedia)
                Transition(
                    ConversationState.Perceiving(updated, state.request, token),
                    listOf(ConversationEffect.RequestPerception(token, state.request, media)),
                )
            }
        }
        is ConversationEvent.CaptureFailed -> ifAccepted(state, state.session, state.captureToken, event.token) { session ->
            closeAfterFailedObservation(session, "capture_${event.reason.name.lowercase()}")
        }
        else -> unchanged(state)
    }

    private fun reducePerceiving(state: ConversationState.Perceiving, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.PerceptionCompleted -> ifAccepted(state, state.session, state.perceptionToken, event.token) { session ->
            val cleanSession = session.copy(
                history = session.history + event.result.toHistory(),
                media = emptyList(),
            )
            requestNextOrFallback(cleanSession)
        }
        is ConversationEvent.PerceptionFailed -> ifAccepted(state, state.session, state.perceptionToken, event.token) { session ->
            closeAfterFailedObservation(session.copy(media = emptyList()), "perception_${event.reason.name.lowercase()}")
        }
        else -> unchanged(state)
    }

    private fun closeAfterFailedObservation(session: ActiveSession, category: String): Transition {
        val failed = HistoryEntry.Observation(PerceptionStatus.FAILED.name.lowercase(), category, 0.0)
        val updated = session.copy(history = session.history + failed, media = emptyList())
        return if (!updated.closingOpportunityUsed && updated.turn.value < DomainModule.MAX_TURNS) {
            requestTurn(updated.copy(closingOpportunityUsed = true), closing = true)
        } else {
            presentReply(updated, LocalFallbacks.terminal())
        }
    }

    private fun requestNextOrFallback(session: ActiveSession): Transition =
        if (session.turn.value >= DomainModule.MAX_TURNS) presentReply(session, LocalFallbacks.terminal())
        else requestTurn(session, closing = false)

    private fun requestTurn(session: ActiveSession, closing: Boolean): Transition {
        if (session.turn.value >= DomainModule.MAX_TURNS) return presentReply(session, LocalFallbacks.terminal())
        val nextTurn = TurnOrdinal(session.turn.value + 1)
        val advanced = session.copy(turn = nextTurn)
        val (updated, token) = issue(advanced)
        return Transition(
            ConversationState.RequestingTurn(updated, token, closing),
            listOf(ConversationEffect.RequestTurn(token, updated.history, closing)),
        )
    }

    private fun reduceCleanup(state: ConversationState.ClosingCleanup, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.CleanupSucceeded -> if (event.token == state.cleanupToken) {
            val token = EffectToken(state.generation, state.cleanupToken.turn, EffectId(state.cleanupToken.effectId.value + 1))
            val untilMs = event.nowMs + DomainModule.COOLDOWN_DURATION_MS
            Transition(
                ConversationState.Cooldown(state.generation, untilMs, token, state.quietMode),
                listOf(ConversationEffect.ScheduleCooldown(token, untilMs)),
            )
        } else {
            unchanged(state)
        }
        is ConversationEvent.CleanupFailedTimeout -> if (event.token == state.cleanupToken) {
            Transition(
                ConversationState.ErrorRecovery(
                    state.generation,
                    event.remainingResourceKinds,
                    state.quietMode,
                    nextEffectId = state.cleanupToken.effectId.value + 1,
                ),
            )
        } else {
            unchanged(state)
        }
        else -> unchanged(state)
    }

    private fun reduceCooldown(state: ConversationState.Cooldown, event: ConversationEvent): Transition = when (event) {
        is ConversationEvent.CooldownElapsed -> if (event.token == state.cooldownToken && event.nowMs >= state.untilMs) {
            Transition(ConversationState.Idle(state.generation, state.quietMode, hotwordArmed = true))
        } else {
            unchanged(state)
        }
        else -> unchanged(state)
    }

    private fun reduceRecovery(state: ConversationState.ErrorRecovery, event: ConversationEvent): Transition = when (event) {
        ConversationEvent.RecoveryRequested -> {
            val token = EffectToken(state.generation, TurnOrdinal(0), EffectId(state.nextEffectId))
            Transition(
                ConversationState.ClosingCleanup(
                    state.generation,
                    CloseReason.CLEANUP_RECOVERY,
                    token,
                    state.quietMode,
                ),
                listOf(ConversationEffect.CleanupSession(token, CloseReason.CLEANUP_RECOVERY)),
            )
        }
        else -> unchanged(state)
    }

    private fun quietModeChanged(state: ConversationState, enabled: Boolean): Transition = when (state) {
        is ConversationState.Idle -> Transition(state.copy(quietMode = enabled))
        is ConversationState.Starting -> Transition(state.copy(session = state.session.copy(quietMode = enabled)))
        is ConversationState.RequestingTurn -> Transition(state.copy(session = state.session.copy(quietMode = enabled)))
        is ConversationState.Capturing -> Transition(state.copy(session = state.session.copy(quietMode = enabled)))
        is ConversationState.Perceiving -> Transition(state.copy(session = state.session.copy(quietMode = enabled)))
        is ConversationState.SilentReply -> Transition(state.copy(session = state.session.copy(quietMode = enabled)))
        is ConversationState.Speaking -> if (!enabled) {
            Transition(state.copy(session = state.session.copy(quietMode = false)))
        } else {
            val withoutPlayback = consume(state.session, state.playbackToken).copy(quietMode = true)
            val (updated, token) = issue(withoutPlayback)
            Transition(
                ConversationState.SilentReply(updated, state.response, token),
                listOf(ConversationEffect.StopPlaybackAndComplete(token)),
            )
        }
        is ConversationState.ClosingCleanup -> Transition(state.copy(quietMode = enabled))
        is ConversationState.Cooldown -> Transition(state.copy(quietMode = enabled))
        is ConversationState.ErrorRecovery -> Transition(state.copy(quietMode = enabled))
    }

    private fun cancel(state: ConversationState, reason: CloseReason): Transition = when (state) {
        is ConversationState.Idle -> unchanged(state)
        is ConversationState.ClosingCleanup -> unchanged(state)
        is ConversationState.Cooldown -> unchanged(state)
        is ConversationState.ErrorRecovery -> unchanged(state)
        is ConversationState.Starting -> beginCleanup(state.session, reason)
        is ConversationState.RequestingTurn -> beginCleanup(state.session, reason)
        is ConversationState.Speaking -> beginCleanup(state.session, reason)
        is ConversationState.SilentReply -> beginCleanup(state.session, reason)
        is ConversationState.Capturing -> beginCleanup(state.session, reason)
        is ConversationState.Perceiving -> beginCleanup(state.session, reason)
    }

    private fun sessionTimedOut(
        state: ConversationState,
        event: ConversationEvent.SessionTimedOut,
    ): Transition {
        val session = state.activeSessionOrNull() ?: return unchanged(state)
        return if (event.token == session.timeoutToken && session.accepts(event.token)) {
            beginCleanup(session, CloseReason.SESSION_TIMEOUT)
        } else {
            unchanged(state)
        }
    }

    private fun beginCleanup(session: ActiveSession, reason: CloseReason): Transition {
        val generation = session.generation.next()
        val token = EffectToken(generation, session.turn, EffectId(session.nextEffectId))
        return Transition(
            ConversationState.ClosingCleanup(generation, reason, token, session.quietMode),
            listOf(ConversationEffect.CleanupSession(token, reason)),
        )
    }

    private inline fun ifAccepted(
        staleState: ConversationState,
        session: ActiveSession,
        expectedToken: EffectToken,
        receivedToken: EffectToken,
        block: (ActiveSession) -> Transition,
    ): Transition = if (receivedToken == expectedToken && session.accepts(receivedToken)) {
        block(consume(session, receivedToken))
    } else {
        unchanged(staleState)
    }

    private fun consume(session: ActiveSession, token: EffectToken): ActiveSession =
        session.copy(pendingEffects = session.pendingEffects - token)

    private fun issue(session: ActiveSession): Pair<ActiveSession, EffectToken> {
        val token = EffectToken(session.generation, session.turn, EffectId(session.nextEffectId))
        return session.copy(
            nextEffectId = session.nextEffectId + 1,
            pendingEffects = session.pendingEffects + token,
        ) to token
    }

    private fun PerceptionResult.toHistory(): HistoryEntry.Observation = HistoryEntry.Observation(
        status = status.name.lowercase(),
        observation = observation,
        confidence = confidence,
    )

    private fun List<MediaReference>.matches(request: ai.deskpara.waterbar.contracts.NextInput): Boolean {
        val expected = buildSet {
            if (request.micSeconds > 0) add(MediaKind.AUDIO)
            when (request.camera) {
                ai.deskpara.waterbar.contracts.CameraInput.OFF -> Unit
                ai.deskpara.waterbar.contracts.CameraInput.IMAGE -> add(MediaKind.IMAGE)
                ai.deskpara.waterbar.contracts.CameraInput.VIDEO -> add(MediaKind.VIDEO)
            }
        }
        return map(MediaReference::kind).toSet() == expected
    }

    private fun ConversationState.activeSessionOrNull(): ActiveSession? = when (this) {
        is ConversationState.Starting -> session
        is ConversationState.RequestingTurn -> session
        is ConversationState.Speaking -> session
        is ConversationState.SilentReply -> session
        is ConversationState.Capturing -> session
        is ConversationState.Perceiving -> session
        else -> null
    }

    private fun unchanged(state: ConversationState): Transition = Transition(state)

}

object ConversationInvariants {
    fun requireValid(transition: Transition) {
        val state = transition.state
        val effectTokens = transition.effects.map(ConversationEffect::token)
        require(effectTokens.size == effectTokens.distinct().size) { "duplicate effect token" }
        require(effectTokens.all { it.generation == state.generation }) { "effect generation differs from state" }

        when (state) {
            is ConversationState.Starting -> require(state.session.accepts(state.prepareToken))
            is ConversationState.RequestingTurn -> require(state.session.accepts(state.requestToken))
            is ConversationState.Speaking -> require(state.session.accepts(state.playbackToken))
            is ConversationState.SilentReply -> require(state.session.accepts(state.dwellToken))
            is ConversationState.Capturing -> {
                require(state.session.accepts(state.captureToken))
                require(state.session.cameraCaptures <= DomainModule.MAX_CAMERA_CAPTURES)
            }
            is ConversationState.Perceiving -> {
                require(state.session.accepts(state.perceptionToken))
                require(state.session.media.isNotEmpty())
            }
            is ConversationState.ClosingCleanup -> {
                require(state.cleanupToken.generation == state.generation)
            }
            is ConversationState.Cooldown -> require(state.cooldownToken.generation == state.generation)
            is ConversationState.ErrorRecovery -> {
                require(state.remainingResourceKinds.isNotEmpty())
                require(state.nextEffectId > 0)
            }
            is ConversationState.Idle -> Unit
        }
    }
}
