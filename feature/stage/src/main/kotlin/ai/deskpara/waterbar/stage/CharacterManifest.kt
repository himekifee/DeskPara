package ai.deskpara.waterbar.stage

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class CharacterCanvas(val width: Int, val height: Int, val fps: Int)

@Serializable
data class IntPoint(val x: Int, val y: Int)

@Serializable
data class IntSize(val width: Int, val height: Int)

@Serializable
data class FrameSequence(
    val frames: List<String>,
    @SerialName("durations_ms") val durationsMs: List<Int>,
    val loop: Boolean,
)

@Serializable
data class CharacterMotion(
    val headRotation: Float = 0f,
    val headY: Float = 0f,
    val headScale: Float = 1f,
    val headBreathY: Float = 0f,
    val headSwayDeg: Float = 0f,
    val headMotionMs: Long = 1_000,
    val neckAnchorX: Float = 50f,
    val neckAnchorY: Float = 78f,
)

@Serializable
data class CharacterLayer(
    val id: String,
    val z: Int,
    val origin: IntPoint,
    val size: IntSize,
    val pivot: IntPoint,
    val default: String,
    val sequences: Map<String, FrameSequence>,
)

@Serializable
data class CharacterRecipe(
    val layers: Map<String, String>,
    val motion: CharacterMotion = CharacterMotion(),
)

@Serializable
data class CharacterManifest(
    val version: Int,
    val canvas: CharacterCanvas,
    val layers: List<CharacterLayer>,
    val recipes: Map<AnimationRecipe, CharacterRecipe>,
    @SerialName("static_fallback") val staticFallback: AnimationRecipe,
)

class CharacterManifestException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

object CharacterManifestParser {
    private val strictJson = Json {
        ignoreUnknownKeys = false
        coerceInputValues = false
        isLenient = false
        explicitNulls = false
    }
    private val safeId = Regex("^[a-z][a-z0-9_]*$")
    private val safeFile = Regex("^[a-z][a-z0-9_]*(?:/[a-z][a-z0-9_]*__+[a-z0-9_]+__+[0-9]{3}\\.png)$")

    fun parse(json: String): CharacterManifest {
        val manifest = try {
            strictJson.decodeFromString<CharacterManifest>(json)
        } catch (error: SerializationException) {
            throw CharacterManifestException("invalid character manifest", error)
        } catch (error: IllegalArgumentException) {
            throw CharacterManifestException("invalid character manifest", error)
        }
        validate(manifest)
        return manifest
    }

    private fun validate(manifest: CharacterManifest) {
        requireManifest(manifest.version == 1, "unsupported version")
        requireManifest(manifest.canvas == CharacterCanvas(2856, 1280, 12), "invalid canvas")
        requireManifest(manifest.layers.isNotEmpty(), "no layers")
        requireManifest(manifest.layers.map { it.id }.distinct().size == manifest.layers.size, "duplicate layer")
        requireManifest(manifest.layers.map { it.z }.distinct().size == manifest.layers.size, "duplicate z")
        requireManifest(manifest.layers == manifest.layers.sortedBy { it.z }, "unstable z order")
        requireManifest(manifest.recipes.keys == AnimationRecipe.entries.toSet(), "incomplete recipes")
        requireManifest(manifest.staticFallback == AnimationRecipe.IDLE, "invalid static fallback")

        val layers = manifest.layers.associateBy { it.id }
        manifest.layers.forEach { layer ->
            requireManifest(safeId.matches(layer.id), "unsafe layer id")
            requireManifest(layer.origin.x >= 0 && layer.origin.y >= 0, "negative layer origin")
            requireManifest(layer.size.width > 0 && layer.size.height > 0, "invalid layer size")
            requireManifest(layer.origin.x + layer.size.width <= manifest.canvas.width, "layer exceeds canvas")
            requireManifest(layer.origin.y + layer.size.height <= manifest.canvas.height, "layer exceeds canvas")
            requireManifest(layer.pivot.x in 0..layer.size.width && layer.pivot.y in 0..layer.size.height, "invalid pivot")
            requireManifest(safeFile.matches(layer.default), "unsafe default frame")
            requireManifest(layer.sequences.isNotEmpty(), "missing sequences")
            layer.sequences.forEach { (id, sequence) ->
                requireManifest(safeId.matches(id), "unsafe sequence id")
                requireManifest(sequence.frames.isNotEmpty(), "empty sequence")
                requireManifest(sequence.frames.size == sequence.durationsMs.size, "duration count")
                requireManifest(sequence.frames.all(safeFile::matches), "unsafe frame")
                requireManifest(sequence.durationsMs.all { it in 40..10_000 }, "invalid duration")
            }
        }
        manifest.recipes.forEach { (_, recipe) ->
            requireManifest(recipe.layers.keys == layers.keys, "recipe layer set")
            recipe.layers.forEach { (layerId, sequenceId) ->
                requireManifest(layers.getValue(layerId).sequences.containsKey(sequenceId), "unknown sequence")
            }
            requireManifest(recipe.motion.headScale in 0.5f..1.5f, "invalid head scale")
            requireManifest(recipe.motion.headMotionMs in 100..30_000, "invalid head motion duration")
            requireManifest(recipe.motion.neckAnchorX in 0f..100f && recipe.motion.neckAnchorY in 0f..100f, "invalid neck anchor")
        }
    }

    private fun requireManifest(condition: Boolean, message: String) {
        if (!condition) throw CharacterManifestException(message)
    }
}
