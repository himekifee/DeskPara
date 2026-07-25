package ai.deskpara.waterbar.storage

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CredentialRepositoryTest {
    @field:TempDir lateinit var root: File

    @Test
    fun `atomic restart exposes only masked status and explicit runtime access`() = runTest {
        val file = root.resolve("no-backup/service-credentials.v1")
        val credentials = ServiceCredentials(
            model = "model-sentinel/ABC+12==",
            tts = "tts-sentinel_XYZ",
        )
        val repository = FileCredentialRepository(file)
        repository.replace(credentials)

        assertEquals(credentials, repository.readForRuntime())
        assertEquals("********", repository.status.first().maskedModel)
        assertEquals("********", repository.status.first().maskedTts)
        assertFalse(repository.status.first().toString().contains("sentinel"))
        assertTrue(file.readText().contains("model-sentinel"))

        val restarted = FileCredentialRepository(file)
        assertEquals(credentials, restarted.readForRuntime())
        assertTrue(restarted.status.first().modelConfigured)
        assertEquals(
            setOf("OWNER_READ", "OWNER_WRITE"),
            runCatching { Files.getPosixFilePermissions(file.toPath()).map { it.name }.toSet() }.getOrNull(),
        )
    }

    @Test
    fun `clear removes credentials and malformed files fail without content in exception`() = runTest {
        val file = root.resolve("no-backup/service-credentials.v1")
        val repository = FileCredentialRepository(file)
        repository.replace(ServiceCredentials(model = "credential-sentinel"))
        repository.clear()
        assertFalse(file.exists())
        assertEquals(ServiceCredentials(), repository.readForRuntime())
        assertEquals(CredentialStatus(), repository.status.first())

        requireNotNull(file.parentFile).mkdirs()
        file.writeText("credential-sentinel\nmalformed")
        val error = assertThrows(CredentialStorageException::class.java) {
            kotlinx.coroutines.runBlocking { FileCredentialRepository(file).readForRuntime() }
        }
        assertEquals("credential storage unavailable", error.message)
        assertFalse(error.stackTraceToString().contains("credential-sentinel"))
    }

    @Test
    fun `demo credentials accept provider formats but reject control characters`() {
        listOf("has space", "quoted\"", "\u5bc6\u94a5").forEach { accepted ->
            ServiceCredentials(model = accepted)
        }
        listOf("line\nbreak", "tab\tbreak").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { ServiceCredentials(model = invalid) }
        }
    }
}
