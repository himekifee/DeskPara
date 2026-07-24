package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.domain.MediaReference
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class EphemeralMediaRegistry {
    private val files = ConcurrentHashMap.newKeySet<File>()

    fun register(file: File): File {
        require(file.isFile)
        files += file
        return file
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
