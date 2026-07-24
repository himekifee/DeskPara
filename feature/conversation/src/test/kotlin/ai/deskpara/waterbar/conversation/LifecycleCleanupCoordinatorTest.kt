package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.TurnOrdinal
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LifecycleCleanupCoordinatorTest {
    @Test
    fun `teardown lanes start together and forced resources can still cleanly delete`() = runTest {
        val resources = RecordingCleanupResources(
            nowMs = { testScheduler.currentTime },
            hanging = CleanupLane.entries.toSet(),
        )
        val coordinator = LifecycleCleanupCoordinator(
            resources = resources,
            monotonicMs = { testScheduler.currentTime },
        )

        val result = coordinator.cleanup(token, CloseReason.USER_CANCELLED)

        assertEquals(CleanupResult.Succeeded, result)
        assertEquals(CleanupLane.entries.toSet(), resources.started.keys)
        assertTrue(resources.started.values.all { it == 0L })
        assertEquals(
            mapOf(
                CleanupLane.NETWORK to 250L,
                CleanupLane.PLAYER to 500L,
                CleanupLane.AUDIO to 1_000L,
                CleanupLane.CAMERA to 2_000L,
            ),
            resources.forced,
        )
        assertEquals(2_000L, resources.deletedAtMs)
        assertEquals(2_000L, testScheduler.currentTime)
    }

    @Test
    fun `residual resource emits one timeout result at three second deadline`() = runTest {
        val resources = RecordingCleanupResources(
            nowMs = { testScheduler.currentTime },
            residual = setOf("locked_media"),
        )
        val coordinator = LifecycleCleanupCoordinator(
            resources = resources,
            monotonicMs = { testScheduler.currentTime },
        )

        val result = coordinator.cleanup(token, CloseReason.LIFECYCLE_STOPPED)

        assertEquals(CleanupResult.TimedOut(setOf("locked_media")), result)
        assertEquals(0L, resources.deletedAtMs)
        assertEquals(3_000L, testScheduler.currentTime)
    }

    private class RecordingCleanupResources(
        private val nowMs: () -> Long,
        private val hanging: Set<CleanupLane> = emptySet(),
        private val residual: Set<String> = emptySet(),
    ) : LifecycleCleanupResources {
        val started = linkedMapOf<CleanupLane, Long>()
        val forced = linkedMapOf<CleanupLane, Long>()
        var deletedAtMs: Long? = null

        override suspend fun invalidate(token: EffectToken, reason: CloseReason) = Unit

        override suspend fun stop(lane: CleanupLane) {
            started[lane] = nowMs()
            if (lane in hanging) awaitCancellation()
        }

        override suspend fun forceClose(lane: CleanupLane) {
            forced[lane] = nowMs()
        }

        override suspend fun deleteSessionFiles(): Set<String> {
            deletedAtMs = nowMs()
            return residual
        }

        override suspend fun remainingResourceKinds(): Set<String> = residual
    }

    private companion object {
        val token = EffectToken(SessionGeneration(2), TurnOrdinal(1), EffectId(8))
    }
}
