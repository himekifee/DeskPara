package ai.deskpara.waterbar.storage

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class OperatorSettingsRepositoryTest {
    @field:TempDir lateinit var root: File

    @Test
    fun `atomic save restart and clear preserve only validated non-secret settings`() = runTest {
        val file = root.resolve("settings.preferences_pb")
        val firstScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val first = repository(file, firstScope)
        val expected = OperatorSettings(
            mode = StoredRuntimeMode.DEMO,
            modelBaseUrl = "https://models.example.test/v1",
            modelId = "model-v2",
            ttsUrl = "https://voice.example.test/tts",
            earDevice = "Ears West",
            directionDevice = "Dock East",
            hotwordThreshold = 0.72f,
        )
        first.save(expected)
        assertEquals(expected, first.settings.first())
        firstScope.cancel()

        val restartedScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val restarted = repository(file, restartedScope)
        assertEquals(expected, restarted.settings.first())
        restarted.clearAll()
        assertEquals(OperatorSettings(), restarted.settings.first())
        assertEquals(-1, file.readBytes().indexOfSlice("credential-sentinel".encodeToByteArray()))
        restartedScope.cancel()
    }

    @Test
    fun `corruption resets and invalid endpoint or schema downgrade is rejected`() = runTest {
        val file = root.resolve("corrupt.preferences_pb").apply { writeText("not-a-preferences-file") }
        val dataStoreScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        assertEquals(OperatorSettings(), repository(file, dataStoreScope).settings.first())
        dataStoreScope.cancel()
        assertThrows(IllegalArgumentException::class.java) {
            OperatorSettings(modelBaseUrl = "https://example.test/v1?token=secret")
        }
        listOf(
            "https://EXAMPLE.test/v1",
            "https://example.test.:443/v1",
            "https://example.test:443/v1",
            "https://example.test/v1/%2e%2e/secret",
            "https://example.test/v1//chat",
            "https://user@example.test/v1",
        ).forEach { endpoint ->
            assertThrows(IllegalArgumentException::class.java) { OperatorSettings(modelBaseUrl = endpoint) }
        }
        assertThrows(IllegalArgumentException::class.java) { OperatorSettings(schemaVersion = 0) }
    }

    @Test
    fun `diagnostic model admits only fixed content-free fields`() {
        DiagnosticAllowlist.requireContentFree(DiagnosticSnapshot::class.java)
        val snapshot = DiagnosticSnapshot(
            endpointHost = "models.example.test",
            stateCategory = "closing_cleanup",
            outcome = DiagnosticOutcome.TIMEOUT,
            fallbackCount = 2,
            aggregateSessionCount = 9,
        )
        assertEquals("models.example.test", snapshot.endpointHost)
        assertThrows(IllegalArgumentException::class.java) {
            DiagnosticAllowlist.requireContentFree(ContentBearingDiagnostic::class.java)
        }
    }

    @Test
    fun `diagnostics persist only aggregate typed values in the shared store`() = runTest {
        val file = root.resolve("diagnostics.preferences_pb")
        val dataStoreScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = dataStoreScope,
            produceFile = { file },
        )
        val diagnostics = DataStoreDiagnosticsRepository(dataStore)
        diagnostics.recordSession(
            runtimeMode = StoredRuntimeMode.LIVE,
            endpointHost = "models.example.test",
            stateCategory = "closing_cleanup",
            durationMs = 1_230,
            outcome = DiagnosticOutcome.FALLBACK,
            fallbackDelta = 1,
            earState = DiagnosticDockState.DISCONNECTED,
            directionState = DiagnosticDockState.UNAVAILABLE,
        )
        diagnostics.recordSession(
            runtimeMode = StoredRuntimeMode.OFFLINE,
            endpointHost = "",
            stateCategory = "closing_cleanup",
            durationMs = 500,
            outcome = DiagnosticOutcome.SUCCEEDED,
        )

        val snapshot = diagnostics.snapshot.first()
        assertEquals(2, snapshot.aggregateSessionCount)
        assertEquals(1, snapshot.fallbackCount)
        assertEquals(StoredRuntimeMode.OFFLINE, snapshot.runtimeMode)
        diagnostics.clear()
        assertEquals(0, diagnostics.snapshot.first().aggregateSessionCount)
        val bytes = file.readBytes().decodeToString()
        listOf("transcript", "prompt", "reply", "water_name", "authorization").forEach { forbidden ->
            assertEquals(false, forbidden in bytes.lowercase())
        }
        dataStoreScope.cancel()
    }

    private fun repository(file: File, scope: CoroutineScope): DataStoreOperatorSettingsRepository =
        DataStoreOperatorSettingsRepository(
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                migrations = listOf(OperatorSettingsMigration()),
                scope = scope,
                produceFile = { file },
            ),
        )

    private data class ContentBearingDiagnostic(val transcript: String)
}

private fun ByteArray.indexOfSlice(needle: ByteArray): Int = indices.firstOrNull { start ->
    start + needle.size <= size && needle.indices.all { offset -> this[start + offset] == needle[offset] }
} ?: -1
