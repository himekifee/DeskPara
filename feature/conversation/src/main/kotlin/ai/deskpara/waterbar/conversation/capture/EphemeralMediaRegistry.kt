package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.domain.MediaReference
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class EphemeralMediaRegistry {
    private val files = ConcurrentHashMap.newKeySet<File>()
    private val valid = AtomicBoolean(true)

    fun register(file: File): File {
        require(file.isFile)
        if (!valid.get()) {
            files += file
            delete(file)
            error("session media registry is invalidated")
        }
        files += file
        if (!valid.get()) {
            delete(file)
            error("session media registry is invalidated")
        }
        return file
    }

    fun invalidate() {
        valid.set(false)
        cleanup()
    }

    fun consume(reference: MediaReference): Boolean = delete(File(reference.opaquePath))

    fun delete(file: File): Boolean {
        if (file !in files) return false
        val deleted = !file.exists() || file.delete()
        if (deleted) files.remove(file)
        return deleted
    }

    fun cleanup(): Set<String> {
        files.toList().forEach(::delete)
        return if (files.any(File::exists)) setOf("media") else emptySet()
    }

    fun retainedCount(): Int = files.count(File::exists)
}
