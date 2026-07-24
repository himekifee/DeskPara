package ai.deskpara.waterbar.conversation.capture

import ai.deskpara.waterbar.domain.MediaKind
import ai.deskpara.waterbar.domain.MediaReference
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.exists
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class EphemeralMediaRegistryTest {
    @TempDir lateinit var directory: Path

    @Test
    fun consumesOnlyRegisteredMediaAndCleanupIsIdempotent() {
        val registered = directory.resolve("registered.jpg").createFile().toFile()
        val unknown = directory.resolve("unknown.jpg").createFile().toFile()
        val registry = EphemeralMediaRegistry()
        registry.register(registered)

        assertFalse(registry.consume(MediaReference(MediaKind.IMAGE, unknown.absolutePath)))
        assertTrue(unknown.toPath().exists())
        assertTrue(registry.consume(MediaReference(MediaKind.IMAGE, registered.absolutePath)))
        assertFalse(registered.toPath().exists())
        assertEquals(0, registry.retainedCount())
        assertTrue(registry.cleanup().isEmpty())
        assertTrue(registry.cleanup().isEmpty())
    }
}
