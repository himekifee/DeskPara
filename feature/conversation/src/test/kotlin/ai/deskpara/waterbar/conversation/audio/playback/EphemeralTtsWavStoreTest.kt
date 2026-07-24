package ai.deskpara.waterbar.conversation.audio.playback

import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class EphemeralTtsWavStoreTest {
    @Test
    fun `write after invalidation is rejected without recreating content`() {
        val root = Files.createTempDirectory("invalid-tts").toFile()
        val store = EphemeralTtsWavStore(root)
        store.invalidate()

        assertThrows(IllegalStateException::class.java) { store.write(byteArrayOf(1)) }
        assertFalse(root.listFiles().orEmpty().isNotEmpty())
    }
}
