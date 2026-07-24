package ai.deskpara.waterbar.conversation.audio

import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class HotwordModelCatalog(private val readAsset: (String) -> ByteArray) {
    fun load(): SherpaHotwordModel {
        val root = Json.parseToJsonElement(readAsset(MANIFEST_PATH).decodeToString()).jsonObject
        require(root.keys == EXPECTED_KEYS)
        require(root.getValue("schema_version").jsonPrimitive.content == "1")
        require(root.getValue("engine").jsonPrimitive.content == "sherpa-onnx-v1.13.4")
        require(root.getValue("architecture").jsonPrimitive.content == "arm64-v8a")
        require(root.getValue("phrase").jsonPrimitive.content == "猫娘猫娘")
        val names = listOf("encoder", "decoder", "joiner", "tokens", "keywords", "license_file")
            .associateWith { key -> root.safeFileName(key) }
        val files = root.getValue("files").jsonArray.map { element ->
            val entry = element.jsonObject
            require(entry.keys == setOf("path", "sha256"))
            val path = entry.safeFileName("path")
            require(entry.getValue("sha256").jsonPrimitive.content.matches(Regex("[0-9a-f]{64}")))
            path
        }
        require(files.sorted() == names.values.sorted())
        names.values.forEach { file -> require(readAsset("hotword/$file").isNotEmpty()) }
        return SherpaHotwordModel(
            encoder = "hotword/${names.getValue("encoder")}",
            decoder = "hotword/${names.getValue("decoder")}",
            joiner = "hotword/${names.getValue("joiner")}",
            tokens = "hotword/${names.getValue("tokens")}",
            keywords = "hotword/${names.getValue("keywords")}",
        )
    }

    private fun JsonObject.safeFileName(key: String): String =
        getValue(key).jsonPrimitive.content.also { value ->
            require(value.matches(Regex("[A-Za-z0-9._-]+")))
        }

    private companion object {
        const val MANIFEST_PATH = "hotword/manifest-v1.json"
        val EXPECTED_KEYS = setOf(
            "schema_version",
            "engine",
            "architecture",
            "phrase",
            "encoder",
            "decoder",
            "joiner",
            "tokens",
            "keywords",
            "license_file",
            "files",
        )
    }
}

fun AssetManager.loadSherpaHotwordModelOrNull(): SherpaHotwordModel? = runCatching {
    HotwordModelCatalog { path ->
        open(path).use { input ->
            if (path.endsWith("manifest-v1.json")) input.readBytes() else input.readNBytes(1)
        }
    }.load()
}.getOrNull()

fun AssetManager.hasPackagedHotwordModel(): Boolean = runCatching {
    open("hotword/manifest-v1.json").use { it.read() >= 0 }
}.getOrDefault(false)
