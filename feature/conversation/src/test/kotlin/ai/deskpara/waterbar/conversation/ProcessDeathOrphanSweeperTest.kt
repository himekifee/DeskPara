package ai.deskpara.waterbar.conversation

import ai.deskpara.waterbar.domain.CloseReason
import ai.deskpara.waterbar.domain.EffectId
import ai.deskpara.waterbar.domain.EffectToken
import ai.deskpara.waterbar.domain.SessionGeneration
import ai.deskpara.waterbar.domain.TurnOrdinal
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProcessDeathOrphanSweeperTest {
    @Test
    fun `startup sweep deletes orphan content but never packaged assets or newer sessions`() {
        val appRoot = Files.createTempDirectory("orphan-sweep").toFile()
        val mediaRoot = File(appRoot, "no-backup/session-media")
        val orphan = File(mediaRoot, "old/tts/old.wav").apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(byteArrayOf(1))
        }
        val packaged = File(appRoot, "assets/fallback.wav").apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(byteArrayOf(2))
        }
        lateinit var newer: File
        val sweeper = ProcessDeathOrphanSweeper(mediaRoot, afterSnapshot = {
            newer = File(mediaRoot, "new/session.wav").apply {
                requireNotNull(parentFile).mkdirs()
                writeBytes(byteArrayOf(3))
            }
        })

        assertEquals(emptySet<String>(), sweeper.sweep())
        assertFalse(orphan.exists())
        assertTrue(newer.exists())
        assertTrue(packaged.exists())
    }

    @Test
    fun `failed recovery reports only a resource kind at the absolute deadline`() = runTest {
        val mediaRoot = Files.createTempDirectory("blocked-orphan").toFile()
        File(mediaRoot, "old/locked.wav").apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(byteArrayOf(1))
        }
        var nowMs = 100L
        val port = OrphanRecoveryCleanupPort(
            ProcessDeathOrphanSweeper(mediaRoot, delete = { false }),
            monotonicMs = { nowMs },
            wait = { nowMs += it },
        )

        val result = port.cleanup(token(), CloseReason.CLEANUP_RECOVERY)

        assertEquals(CleanupResult.TimedOut(setOf(ProcessDeathOrphanSweeper.RESOURCE_KIND)), result)
        assertEquals(3_100L, nowMs)
    }

    private fun token() = EffectToken(SessionGeneration(1), TurnOrdinal(0), EffectId(1))
}
