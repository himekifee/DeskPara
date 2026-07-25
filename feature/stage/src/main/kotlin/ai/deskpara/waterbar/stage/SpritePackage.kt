package ai.deskpara.waterbar.stage

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.min

private const val SPRITE_FRAME_COUNT = 12
private const val SPRITE_FRAME_MS = 1_000L / 12
internal const val SPRITE_TRANSITION_MS = SPRITE_FRAME_COUNT * SPRITE_FRAME_MS

@Serializable
private data class SpriteDocument(
    val state: SpriteState,
    val assets: List<SpriteAsset>,
    val layers: Map<String, SpriteLayer>,
    val frameOverrides: List<JsonObject> = emptyList(),
)

@Serializable
private data class SpriteState(
    val id: String,
    val name: String,
    val timelineMode: String,
    val motion: CharacterMotion,
    val picks: Map<String, SpritePick>,
    val frameOverrides: List<JsonObject>,
)

@Serializable
private data class SpritePick(
    val hold: String,
    val retriggerMs: Long = 0,
    val playbackMode: String? = null,
    val assetFiles: List<String> = emptyList(),
)

@Serializable
private data class SpriteAsset(
    val name: String,
    val component: String,
    val kind: String,
    val state: String,
    val frame: Int? = null,
)

@Serializable
private data class SpriteLayer(
    val x: Float,
    val y: Float,
    val scale: Float,
    val opacity: Float,
    val visible: Boolean,
)

class SpritePackageException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

class SpritePackage private constructor(
    private val states: Map<String, SpriteDocument>,
) {
    fun plan(
        recipe: AnimationRecipe,
        elapsedMs: Long,
        previousRecipe: AnimationRecipe? = null,
    ): RenderPlan = runCatching {
        val targetState = stateFor(recipe)
        val transitionState = previousRecipe
            ?.let(::stateFor)
            ?.let { previousState -> TRANSITION_STATES[previousState to targetState] }
            ?.takeIf(states::containsKey)
        val stateId = transitionState?.takeIf { elapsedMs < SPRITE_TRANSITION_MS } ?: targetState
        val stateElapsedMs = if (transitionState != null && stateId == targetState) {
            elapsedMs - SPRITE_TRANSITION_MS
        } else {
            elapsedMs
        }
        createPlan(recipe, stateId, stateElapsedMs)
    }.getOrElse {
        createPlan(AnimationRecipe.IDLE, RECIPE_STATES.getValue(AnimationRecipe.IDLE), 0, usedStaticFallback = true)
    }

    private fun stateFor(recipe: AnimationRecipe): String {
        val preferred = RECIPE_STATES.getValue(recipe)
        return if (preferred == "thinking" && preferred !in states) "looking" else preferred
    }

    private fun createPlan(
        recipe: AnimationRecipe,
        stateId: String,
        elapsedMs: Long,
        usedStaticFallback: Boolean = false,
    ): RenderPlan {
        require(elapsedMs >= 0)
        val document = states.getValue(stateId)
        val placements = COMPONENTS.mapIndexed { index, component ->
            LayerPlacement(
                layerId = component,
                z = (index + 1) * 10,
                origin = IntPoint(0, 0),
                size = IntSize(CANVAS.width, CANVAS.height),
                assetPath = "assets/${document.frameFor(component, elapsedMs)}",
                movesWithHead = component in HEAD_COMPONENTS,
            )
        }
        return RenderPlan(
            canvas = CANVAS,
            recipe = recipe,
            placements = placements,
            usedStaticFallback = usedStaticFallback,
            headTransform = document.state.motion.resolve(elapsedMs, CANVAS),
        )
    }

    private fun SpriteDocument.frameFor(component: String, elapsedMs: Long): String {
        val stateFrame = timelineFrame(state.timelineMode, elapsedMs)
        state.frameOverrides.getOrNull(stateFrame)?.overrideFile(component)?.let { return it }
        frameOverrides.getOrNull(stateFrame)?.overrideFile(component)?.let { return it }
        val pick = state.picks.getValue(component)
        val files = pick.assetFiles.ifEmpty {
            assets.asSequence()
                .filter { it.component == component && it.state == pick.hold }
                .sortedWith(compareBy<SpriteAsset> { it.frame ?: Int.MAX_VALUE }.thenBy { it.name })
                .map(SpriteAsset::name)
                .toList()
        }
        check(files.isNotEmpty())
        return files[sequenceIndex(component, state.timelineMode, pick, files.size, stateFrame, elapsedMs)]
    }

    private fun JsonObject.overrideFile(component: String): String? {
        val value = get(component) ?: return null
        return when (value) {
            is JsonPrimitive -> value.content
            is JsonObject -> listOf("assetFile", "asset", "file", "name")
                .firstNotNullOfOrNull { key -> (value[key] as? JsonPrimitive)?.content }
            else -> null
        }
    }

    private fun sequenceIndex(
        component: String,
        timelineMode: String,
        pick: SpritePick,
        size: Int,
        stateFrame: Int,
        elapsedMs: Long,
    ): Int {
        if (size == 1) return 0
        if (timelineMode != "oneshot" && pick.playbackMode == "oneshot" && pick.retriggerMs > 0) {
            if (component == "eyes" && elapsedMs < pick.retriggerMs) return 0
            val local = elapsedMs % pick.retriggerMs
            val frameMs = min(SPRITE_FRAME_MS, (pick.retriggerMs / size).coerceAtLeast(1))
            return if (local < frameMs * size) (local / frameMs).toInt().coerceAtMost(size - 1) else 0
        }
        return when (pick.playbackMode ?: timelineMode) {
            "loop" -> ((elapsedMs / SPRITE_FRAME_MS) % size).toInt()
            "pingpong" -> pingPongIndex((elapsedMs / SPRITE_FRAME_MS).toInt(), size)
            "oneshot" -> (elapsedMs / SPRITE_FRAME_MS).toInt().coerceAtMost(size - 1)
            else -> (stateFrame * size / SPRITE_FRAME_COUNT).coerceAtMost(size - 1)
        }
    }

    private fun timelineFrame(mode: String, elapsedMs: Long): Int {
        val frame = (elapsedMs / SPRITE_FRAME_MS).toInt()
        return when (mode) {
            "loop" -> frame % SPRITE_FRAME_COUNT
            "pingpong" -> pingPongIndex(frame, SPRITE_FRAME_COUNT)
            "oneshot" -> frame.coerceAtMost(SPRITE_FRAME_COUNT - 1)
            else -> error("unsupported timeline mode")
        }
    }

    private fun pingPongIndex(frame: Int, size: Int): Int {
        val period = (size - 1) * 2
        val local = frame % period
        return if (local < size) local else period - local
    }

    companion object {
        val MANIFEST_FILES: List<String> = listOf(
            "idle_manifest.json",
            "listening_manifest.json",
            "looking_manifest.json",
            "thinking_manifest.json",
            "talking_manifest.json",
            "happy_talking_manifest.json",
            "angry_talking_manifest.json",
            "confused_talking_manifest.json",
            "idle_to_looking_manifest.json",
            "idle_to_listening_manifest.json",
            "looking_to_thinking_manifest.json",
            "listening_to_thinking_manifest.json",
            "thinking_to_angry_manifest.json",
            "thinking_to_confused_manifest.json",
            "thinking_to_happy_manifest.json",
            "thinking_to_talking_manifest.json",
        )

        private val CANVAS = CharacterCanvas(2856, 1280, 12)
        private val COMPONENTS = listOf("backHair", "body", "face", "frontHair", "eyes", "eyebrow", "mouth", "bell")
        private val HEAD_COMPONENTS = setOf("face", "frontHair", "eyes", "eyebrow", "mouth", "bell")
        private val LEGACY_STATE_IDS = setOf(
            "idle",
            "listening",
            "looking",
            "talking",
            "happy-talking",
            "angry-talking",
            "confused-talking",
        )
        private val TRANSITION_STATES = mapOf(
            ("idle" to "looking") to "idle-to-looking",
            ("idle" to "listening") to "idle-to-listening",
            ("looking" to "thinking") to "looking-to-thinking",
            ("listening" to "thinking") to "listening-to-thinking",
            ("thinking" to "angry-talking") to "thinking-to-angry",
            ("thinking" to "confused-talking") to "thinking-to-confused",
            ("thinking" to "happy-talking") to "thinking-to-happy",
            ("thinking" to "talking") to "thinking-to-talking",
        )
        private val FULL_STATE_IDS = LEGACY_STATE_IDS + "thinking" + TRANSITION_STATES.values
        private val RECIPE_STATES = mapOf(
            AnimationRecipe.IDLE to "idle",
            AnimationRecipe.ORIENTING to "looking",
            AnimationRecipe.LISTENING to "listening",
            AnimationRecipe.THINKING to "thinking",
            AnimationRecipe.CAMERA_READY to "looking",
            AnimationRecipe.SPEAKING_NEUTRAL to "talking",
            AnimationRecipe.SPEAKING_GRUMPY to "angry-talking",
            AnimationRecipe.COMFORT to "happy-talking",
            AnimationRecipe.CELEBRATE to "happy-talking",
            AnimationRecipe.QUIET to "idle",
            AnimationRecipe.ERROR to "confused-talking",
        )
        private val SAFE_FILE = Regex("^[A-Za-z][A-Za-z0-9_]*\\.png$")
        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = false
            isLenient = false
            explicitNulls = false
        }

        fun parse(manifests: List<String>, availableAssets: Set<String>): SpritePackage {
            val documents = try {
                manifests.map { json.decodeFromString<SpriteDocument>(it) }
            } catch (error: SerializationException) {
                throw SpritePackageException("invalid sprite package", error)
            } catch (error: IllegalArgumentException) {
                throw SpritePackageException("invalid sprite package", error)
            }
            validate(documents, availableAssets)
            return SpritePackage(documents.associateBy { it.state.id })
        }

        private fun validate(documents: List<SpriteDocument>, availableAssets: Set<String>) {
            val stateIds = documents.map { it.state.id }.toSet()
            requireSprite(stateIds == LEGACY_STATE_IDS || stateIds == FULL_STATE_IDS, "incomplete state set")
            requireSprite(documents.size == stateIds.size, "duplicate state")
            requireSprite(RECIPE_STATES.keys == AnimationRecipe.entries.toSet(), "incomplete recipe map")
            documents.forEach { document ->
                requireSprite(document.state.timelineMode in setOf("loop", "pingpong", "oneshot"), "timeline mode")
                if (document.state.id in TRANSITION_STATES.values) {
                    requireSprite(document.state.timelineMode == "oneshot", "transition timeline mode")
                }
                requireSprite(document.state.picks.keys == COMPONENTS.toSet(), "component picks")
                requireSprite(document.layers.keys == COMPONENTS.toSet(), "component layers")
                requireSprite(document.state.frameOverrides.size == SPRITE_FRAME_COUNT, "state frame count")
                requireSprite(document.frameOverrides.isEmpty() || document.frameOverrides.size == SPRITE_FRAME_COUNT, "frame count")
                document.layers.values.forEach { layer ->
                    requireSprite(layer.visible && layer.x == 0f && layer.y == 0f && layer.scale == 1f && layer.opacity == 1f, "unsupported layer transform")
                }
                val declared = document.assets.map(SpriteAsset::name).toSet()
                document.state.picks.forEach { (component, pick) ->
                    requireSprite(pick.playbackMode == null || pick.playbackMode in setOf("loop", "pingpong", "oneshot"), "playback mode")
                    val resolved = pick.assetFiles.ifEmpty {
                        document.assets.filter { it.component == component && it.state == pick.hold }.map(SpriteAsset::name)
                    }
                    requireSprite(resolved.isNotEmpty(), "missing component assets")
                    requireSprite(resolved.all { SAFE_FILE.matches(it) && it in declared && it in availableAssets }, "missing sprite asset")
                }
            }
        }

        private fun requireSprite(condition: Boolean, message: String) {
            if (!condition) throw SpritePackageException(message)
        }
    }
}
