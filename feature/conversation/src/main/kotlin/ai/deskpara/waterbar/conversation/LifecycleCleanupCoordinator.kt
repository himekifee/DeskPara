package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class CleanupLane(val deadlineMs: Long, val resourceKind: String) {
    NETWORK(250, "network"),
    PLAYER(500, "player"),
    AUDIO(1_000, "audio"),
    CAMERA(2_000, "camera"),
}

interface LifecycleCleanupResources {
    suspend fun invalidate(token: EffectToken, reason: CloseReason)
    suspend fun stop(lane: CleanupLane)
    suspend fun forceClose(lane: CleanupLane)
    suspend fun deleteSessionFiles(): Set<String>
    suspend fun remainingResourceKinds(): Set<String>
}

/** Runs all teardown lanes from one monotonic T0 and emits one definitive result. */
class LifecycleCleanupCoordinator(
    private val resources: LifecycleCleanupResources,
    private val monotonicMs: () -> Long,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : CleanupPort {
    override suspend fun cleanup(token: EffectToken, reason: CloseReason): CleanupResult = coroutineScope {
        val startedAtMs = monotonicMs()
        resources.invalidate(token, reason)
        val lanes = CleanupLane.entries.associateWith { lane ->
            async { runCatchingUnlessCancelled { resources.stop(lane) } }
        }

        val uncertainKinds = linkedSetOf<String>()
        CleanupLane.entries.sortedBy(CleanupLane::deadlineMs).forEach { lane ->
            val remaining = (startedAtMs + lane.deadlineMs - monotonicMs()).coerceAtLeast(0)
            val completed = withTimeoutOrNull(remaining.coerceAtLeast(1)) { lanes.getValue(lane).await() } == true
            if (!completed) {
                lanes.getValue(lane).cancel()
                uncertainKinds += lane.resourceKind
                withContext(NonCancellable) {
                    val forceBudget = (startedAtMs + DELETE_START_DEADLINE_MS - monotonicMs()).coerceAtLeast(0)
                    withTimeoutOrNull(forceBudget.coerceAtLeast(1)) {
                        runCatchingUnlessCancelled { resources.forceClose(lane) }
                    }
                }
            }
        }

        val deletionBudget = (startedAtMs + RESULT_DEADLINE_MS - monotonicMs()).coerceAtLeast(0)
        val inventory = withTimeoutOrNull(deletionBudget.coerceAtLeast(1)) {
            resources.deleteSessionFiles() + resources.remainingResourceKinds()
        }
        val remaining = inventory ?: (uncertainKinds + "media")
        if (remaining.isEmpty()) {
            CleanupResult.Succeeded
        } else {
            val untilDeadline = (startedAtMs + RESULT_DEADLINE_MS - monotonicMs()).coerceAtLeast(0)
            if (untilDeadline > 0) wait(untilDeadline)
            CleanupResult.TimedOut(remaining)
        }
    }

    companion object {
        const val DELETE_START_DEADLINE_MS = 2_000L
        const val RESULT_DEADLINE_MS = 3_000L
    }
}

private suspend inline fun runCatchingUnlessCancelled(crossinline block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    false
}
