package ai.deskpara.waterbar

import ai.deskpara.waterbar.contracts.PerceptionResultFactory
import ai.deskpara.waterbar.contracts.TurnResponseFactory
import ai.deskpara.waterbar.conversation.OfflineStoryCatalog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DemoAssetTest {
    @Test
    fun `every packaged story uses frozen contracts and ends cleanly`() {
        val catalog = OfflineStoryCatalog(::resourceText)
        storyIds.forEach { id ->
            val story = catalog.load(id)
            val turns = story.turns.map(TurnResponseFactory::parse)
            story.perceptions.forEach(PerceptionResultFactory::parse)
            assertTrue(turns.last().end, id)
        }
    }

    @Test
    fun `packaged fallback wav files are bounded pcm16 mono 16k`() {
        listOf("opening-placeholder.wav", "fallback-placeholder.wav").forEach { name ->
            val bytes = checkNotNull(javaClass.getResourceAsStream("/demo/$name")).use { it.readBytes() }
            assertTrue(bytes.size in 45..16_044, name)
            assertEquals("RIFF", bytes.copyOfRange(0, 4).decodeToString())
            assertEquals("WAVE", bytes.copyOfRange(8, 12).decodeToString())
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(1, header.getShort(20).toInt())
            assertEquals(1, header.getShort(22).toInt())
            assertEquals(16_000, header.getInt(24))
            assertEquals(16, header.getShort(34).toInt())
        }
    }

    @Test
    fun `four magic recordings are packaged as pcm16 mono wav`() {
        listOf("moemoe", "nyanya", "oishikunare", "moemoekyuun").forEach { cue ->
            val bytes = checkNotNull(javaClass.getResourceAsStream("/magic/$cue.wav")).use { it.readBytes() }
            assertTrue(bytes.size in 6_444..6_291_456, cue)
            assertEquals("RIFF", bytes.copyOfRange(0, 4).decodeToString())
            assertEquals("WAVE", bytes.copyOfRange(8, 12).decodeToString())
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(1, header.getShort(20).toInt())
            assertEquals(1, header.getShort(22).toInt())
            assertEquals(24_000, header.getInt(24))
            assertEquals(16, header.getShort(34).toInt())
        }
    }

    private fun resourceText(path: String): String =
        checkNotNull(javaClass.getResource("/$path")) { "Missing asset $path" }.readText()

    private companion object {
        val storyIds = listOf("stress-meeting-water", "victory-heart-video", "quiet-no-speech")
    }
}
