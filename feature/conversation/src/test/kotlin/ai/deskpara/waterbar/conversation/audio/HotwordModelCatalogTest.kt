package ai.deskpara.waterbar.conversation.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class HotwordModelCatalogTest {
    @Test
    fun `strict manifest maps only admitted asset paths`() {
        val assets = validAssets()
        val model = HotwordModelCatalog(assets::getValue).load()

        assertEquals("hotword/encoder.onnx", model.encoder)
        assertEquals("hotword/decoder.onnx", model.decoder)
        assertEquals("hotword/joiner.onnx", model.joiner)
        assertEquals("hotword/tokens.txt", model.tokens)
        assertEquals("hotword/keywords.txt", model.keywords)
    }

    @Test
    fun `extra fields traversal and absent files are rejected`() {
        val extra = validAssets().toMutableMap().also { assets ->
            assets["hotword/manifest-v1.json"] = manifest.replace("\"files\"", "\"unexpected\":true,\"files\"").encodeToByteArray()
        }
        assertThrows(IllegalArgumentException::class.java) { HotwordModelCatalog(extra::getValue).load() }

        val traversal = validAssets().toMutableMap().also { assets ->
            assets["hotword/manifest-v1.json"] = manifest.replace("encoder.onnx", "../encoder.onnx").encodeToByteArray()
        }
        assertThrows(IllegalArgumentException::class.java) { HotwordModelCatalog(traversal::getValue).load() }

        val absent = validAssets() - "hotword/encoder.onnx"
        assertThrows(NoSuchElementException::class.java) { HotwordModelCatalog(absent::getValue).load() }
    }

    private fun validAssets(): Map<String, ByteArray> = buildMap {
        put("hotword/manifest-v1.json", manifest.encodeToByteArray())
        listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", "keywords.txt", "LICENSE").forEach {
            put("hotword/$it", byteArrayOf(1))
        }
    }

    private companion object {
        val manifest = """
            {
              "schema_version": 1,
              "engine": "sherpa-onnx-v1.13.4",
              "architecture": "arm64-v8a",
              "phrase": "猫娘猫娘",
              "encoder": "encoder.onnx",
              "decoder": "decoder.onnx",
              "joiner": "joiner.onnx",
              "tokens": "tokens.txt",
              "keywords": "keywords.txt",
              "license_file": "LICENSE",
              "files": [
                {"path":"encoder.onnx","sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},
                {"path":"decoder.onnx","sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},
                {"path":"joiner.onnx","sha256":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"},
                {"path":"tokens.txt","sha256":"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"},
                {"path":"keywords.txt","sha256":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"},
                {"path":"LICENSE","sha256":"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"}
              ]
            }
        """.trimIndent()
    }
}
