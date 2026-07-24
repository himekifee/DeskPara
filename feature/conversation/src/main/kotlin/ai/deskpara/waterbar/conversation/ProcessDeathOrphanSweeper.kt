package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectToken
import java.io.File
import kotlinx.coroutines.delay

/** Deletes only session directories present when a sweep starts. */
class ProcessDeathOrphanSweeper(
    private val mutableMediaRoot: File,
    private val delete: (File) -> Boolean = File::delete,
    private val afterSnapshot: () -> Unit = {},
) {
    fun sweep(): Set<String> {
        if (!mutableMediaRoot.exists()) return emptySet()
        if (!mutableMediaRoot.isDirectory) return setOf(RESOURCE_KIND)
        val orphanRoots = mutableMediaRoot.listFiles()?.toList() ?: return setOf(RESOURCE_KIND)
        afterSnapshot()
        orphanRoots.forEach { orphan ->
            if (orphan.isDirectory) {
                orphan.walkBottomUp().forEach { file -> delete(file) }
            } else {
                delete(orphan)
            }
        }
        return if (orphanRoots.any(File::exists)) setOf(RESOURCE_KIND) else emptySet()
    }

    companion object {
        const val RESOURCE_KIND = "session_media"
    }
}

class OrphanRecoveryCleanupPort(
    private val sweeper: ProcessDeathOrphanSweeper,
    private val monotonicMs: () -> Long,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : CleanupPort {
    override suspend fun cleanup(token: EffectToken, reason: CloseReason): CleanupResult {
        require(reason == CloseReason.CLEANUP_RECOVERY)
        val startedAtMs = monotonicMs()
        var remaining = sweeper.sweep()
        while (remaining.isNotEmpty()) {
            val waitMs = (LifecycleCleanupCoordinator.RESULT_DEADLINE_MS - (monotonicMs() - startedAtMs)).coerceAtLeast(0)
            if (waitMs == 0L) return CleanupResult.TimedOut(remaining)
            wait(minOf(RETRY_INTERVAL_MS, waitMs))
            remaining = sweeper.sweep()
        }
        return CleanupResult.Succeeded
    }

    private companion object {
        const val RETRY_INTERVAL_MS = 100L
    }
}
