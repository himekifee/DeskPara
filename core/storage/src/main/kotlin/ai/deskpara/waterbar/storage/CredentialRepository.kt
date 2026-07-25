package ai.deskpara.waterbar.storage

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ServiceCredentials(
    val model: String = "",
    val tts: String = "",
) {
    init {
        requireCredential(model)
        requireCredential(tts)
    }
}

data class CredentialStatus(
    val modelConfigured: Boolean = false,
    val ttsConfigured: Boolean = false,
) {
    val maskedModel: String get() = if (modelConfigured) MASKED_VALUE else ""
    val maskedTts: String get() = if (ttsConfigured) MASKED_VALUE else ""
}

interface CredentialRepository {
    val status: Flow<CredentialStatus>
    suspend fun readForRuntime(): ServiceCredentials
    suspend fun replace(credentials: ServiceCredentials)
    suspend fun clear()
}

class FileCredentialRepository(
    private val file: File,
) : CredentialRepository {
    private val mutex = Mutex()
    private val mutableStatus = MutableStateFlow(readStatus())
    override val status: Flow<CredentialStatus> = mutableStatus.asStateFlow()

    override suspend fun readForRuntime(): ServiceCredentials = mutex.withLock { readCredentials() }

    override suspend fun replace(credentials: ServiceCredentials) = mutex.withLock {
        val parent = file.parentFile ?: throw CredentialStorageException()
        val temporary = parent.resolve(".${file.name}.tmp")
        try {
            parent.mkdirs()
            require(parent.isDirectory)
            temporary.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.appendLine(FILE_HEADER)
                writer.append("model=").appendLine(credentials.model)
                writer.append("tts=").appendLine(credentials.tts)
            }
            setOwnerOnly(temporary)
            try {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            setOwnerOnly(file)
            mutableStatus.value = credentials.status()
        } catch (_: IOException) {
            temporary.delete()
            throw CredentialStorageException()
        } catch (_: SecurityException) {
            temporary.delete()
            throw CredentialStorageException()
        } catch (_: IllegalArgumentException) {
            temporary.delete()
            throw CredentialStorageException()
        }
    }

    override suspend fun clear() = mutex.withLock {
        val temporary = file.parentFile?.resolve(".${file.name}.tmp")
        try {
            if (file.exists() && !file.delete()) throw CredentialStorageException()
            if (temporary?.exists() == true && !temporary.delete()) throw CredentialStorageException()
            mutableStatus.value = CredentialStatus()
        } catch (_: SecurityException) {
            throw CredentialStorageException()
        }
    }

    private fun readStatus(): CredentialStatus = runCatching { readCredentials().status() }
        .getOrDefault(CredentialStatus())

    private fun readCredentials(): ServiceCredentials {
        if (!file.exists()) return ServiceCredentials()
        return try {
            val lines = file.readLines(Charsets.UTF_8)
            if (lines.size != 3 || lines[0] != FILE_HEADER || !lines[1].startsWith("model=") ||
                !lines[2].startsWith("tts=")) {
                throw CredentialStorageException()
            }
            ServiceCredentials(
                model = lines[1].substringAfter("model="),
                tts = lines[2].substringAfter("tts="),
            )
        } catch (_: IOException) {
            throw CredentialStorageException()
        } catch (_: IllegalArgumentException) {
            throw CredentialStorageException()
        } catch (_: SecurityException) {
            throw CredentialStorageException()
        }
    }

    private fun setOwnerOnly(target: File) {
        runCatching {
            Files.setPosixFilePermissions(
                target.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }

    private fun ServiceCredentials.status() = CredentialStatus(
        modelConfigured = model.isNotEmpty(),
        ttsConfigured = tts.isNotEmpty(),
    )

    private companion object {
        const val FILE_HEADER = "DESKPARA-SERVICE-CREDENTIALS-V1"
    }
}

class CredentialStorageException : IllegalStateException("credential storage unavailable")

private fun requireCredential(value: String) {
    require(value.length <= 2_048 && value.none { it.isISOControl() })
}

private const val MASKED_VALUE = "********"
