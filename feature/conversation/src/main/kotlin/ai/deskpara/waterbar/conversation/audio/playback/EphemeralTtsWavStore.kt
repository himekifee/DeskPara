package ai.deskpara.waterbar.conversation.audio.playback

import java.io.File
import java.nio.file.Files
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class EphemeralTtsWavStore(private val root: File) {
    private val tracked = ConcurrentHashMap.newKeySet<File>()
    private val valid = AtomicBoolean(true)

    init {
        require(root.mkdirs() || root.isDirectory) { "unable to create TTS session directory" }
    }

    fun write(bytes: ByteArray): File {
        require(bytes.isNotEmpty() && bytes.size <= CharacterPlaybackPort.MAX_STORED_WAV_BYTES)
        check(valid.get()) { "TTS session store is invalidated" }
        val temporary = File.createTempFile("tts-", ".part", root)
        val output = File(root, "${UUID.randomUUID()}.wav")
        try {
            temporary.outputStream().use { stream ->
                stream.write(bytes)
                stream.flush()
                (stream as java.io.FileOutputStream).fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    output.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            tracked += output
            if (!valid.get()) {
                delete(output)
                error("TTS session store is invalidated")
            }
            return output
        } finally {
            temporary.delete()
        }
    }

    fun delete(file: File): Boolean {
        if (file.parentFile?.canonicalFile != root.canonicalFile) return false
        val deleted = !file.exists() || file.delete()
        if (deleted) tracked.remove(file)
        return deleted
    }

    fun cleanup(): Set<String> {
        tracked.toList().forEach(::delete)
        root.listFiles()?.filter { it.extension == "part" || it.extension == "wav" }?.forEach(File::delete)
        return if (root.listFiles().isNullOrEmpty()) emptySet() else setOf("tts_wav")
    }

    fun invalidate() {
        valid.set(false)
        cleanup()
    }

    fun retainedCount(): Int = tracked.count(File::exists)
}
