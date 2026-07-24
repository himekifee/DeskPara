package ai.deskpara.waterbar.stage

import java.io.Closeable
import java.util.LinkedHashMap

interface DecodedLayer : Closeable {
    val width: Int
    val height: Int
    val byteCount: Long
}

fun interface LayerDecoder {
    fun decode(assetPath: String): DecodedLayer
}

data class LayerPlacement(
    val layerId: String,
    val z: Int,
    val origin: IntPoint,
    val size: IntSize,
    val assetPath: String,
)

data class RenderPlan(
    val canvas: CharacterCanvas,
    val recipe: AnimationRecipe,
    val placements: List<LayerPlacement>,
    val usedStaticFallback: Boolean,
)

class AcquiredRender internal constructor(
    val plan: RenderPlan,
    val leases: List<DecodedLayerCache.Lease>,
) : Closeable {
    override fun close() {
        leases.asReversed().forEach(DecodedLayerCache.Lease::close)
    }
}

class DecodedLayerCache(
    private val decoder: LayerDecoder,
    val maxBytes: Long = MAX_CACHE_BYTES,
) : Closeable {
    private data class Entry(val layer: DecodedLayer, var references: Int)

    inner class Lease internal constructor(val path: String, val layer: DecodedLayer) : Closeable {
        private var closed = false

        override fun close() {
            if (!closed) {
                closed = true
                release(path)
            }
        }
    }

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    var decodedBytes: Long = 0
        private set

    @Synchronized
    fun acquire(path: String, expectedSize: IntSize): Lease? {
        entries[path]?.let { entry ->
            entry.references += 1
            return Lease(path, entry.layer)
        }
        val decoded = runCatching { decoder.decode(path) }.getOrNull() ?: return null
        if (decoded.width != expectedSize.width || decoded.height != expectedSize.height ||
            decoded.byteCount <= 0 || decoded.byteCount > maxBytes
        ) {
            decoded.close()
            return null
        }
        evictUntilFits(decoded.byteCount)
        if (decodedBytes + decoded.byteCount > maxBytes) {
            decoded.close()
            return null
        }
        entries[path] = Entry(decoded, references = 1)
        decodedBytes += decoded.byteCount
        return Lease(path, decoded)
    }

    @Synchronized
    fun trimMemory() {
        entries.entries.toList().forEach { (path, entry) ->
            if (entry.references == 0) remove(path, entry)
        }
    }

    @Synchronized
    override fun close() {
        entries.entries.toList().forEach { (path, entry) ->
            if (entry.references == 0) remove(path, entry)
        }
    }

    @Synchronized
    private fun release(path: String) {
        val entry = entries[path] ?: return
        check(entry.references > 0)
        entry.references -= 1
    }

    private fun evictUntilFits(incomingBytes: Long) {
        val iterator = entries.entries.iterator()
        while (decodedBytes + incomingBytes > maxBytes && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.references == 0) {
                decodedBytes -= entry.value.layer.byteCount
                entry.value.layer.close()
                iterator.remove()
            }
        }
    }

    private fun remove(path: String, entry: Entry) {
        entries.remove(path)
        decodedBytes -= entry.layer.byteCount
        entry.layer.close()
    }

    companion object {
        const val MAX_CACHE_BYTES: Long = 96L * 1024 * 1024
    }
}

class LayeredCompositor(
    private val manifest: CharacterManifest,
    private val cache: DecodedLayerCache,
) {
    fun plan(recipe: AnimationRecipe, elapsedMs: Long, blinkSeed: Long): RenderPlan =
        runCatching { createPlan(recipe, elapsedMs, blinkSeed) }
            .getOrElse { createPlan(manifest.staticFallback, 0, 0, usedStaticFallback = true) }

    fun acquire(plan: RenderPlan): List<DecodedLayerCache.Lease>? {
        val leases = mutableListOf<DecodedLayerCache.Lease>()
        for (placement in plan.placements) {
            val lease = cache.acquire(placement.assetPath, placement.size)
            if (lease == null) {
                leases.asReversed().forEach(DecodedLayerCache.Lease::close)
                return null
            }
            leases += lease
        }
        return leases
    }

    fun prepare(recipe: AnimationRecipe, elapsedMs: Long, blinkSeed: Long): AcquiredRender? {
        val requested = plan(recipe, elapsedMs, blinkSeed)
        acquire(requested)?.let { return AcquiredRender(requested, it) }
        val fallback = createPlan(manifest.staticFallback, 0, 0, usedStaticFallback = true)
        return acquire(fallback)?.let { AcquiredRender(fallback, it) }
    }

    private fun createPlan(
        recipe: AnimationRecipe,
        elapsedMs: Long,
        blinkSeed: Long,
        usedStaticFallback: Boolean = false,
    ): RenderPlan {
        require(elapsedMs >= 0)
        val layerSequences = manifest.recipes.getValue(recipe).layers
        val placements = manifest.layers.map { layer ->
            val requestedSequence = layerSequences.getValue(layer.id)
            val blinkPhase = if (layer.id == "eyes" && requestedSequence == "open") blinkPhase(elapsedMs, blinkSeed) else null
            val sequenceId = if (blinkPhase != null) "blink" else requestedSequence
            val sequence = layer.sequences.getValue(sequenceId)
            LayerPlacement(
                layerId = layer.id,
                z = layer.z,
                origin = layer.origin,
                size = layer.size,
                assetPath = sequence.frameAt(blinkPhase ?: elapsedMs),
            )
        }
        return RenderPlan(manifest.canvas, recipe, placements, usedStaticFallback)
    }

    private fun blinkPhase(elapsedMs: Long, seed: Long): Long? {
        val interval = 2_500L + (seed.mix() and Long.MAX_VALUE) % 3_501L
        val local = elapsedMs % interval
        return local.takeIf { elapsedMs >= interval && it < 310L }
    }

    private fun FrameSequence.frameAt(elapsedMs: Long): String {
        val total = durationsMs.sum().toLong()
        val local = if (loop) elapsedMs % total else elapsedMs.coerceAtMost(total - 1)
        var cursor = 0L
        frames.indices.forEach { index ->
            cursor += durationsMs[index]
            if (local < cursor) return frames[index]
        }
        return frames.last()
    }

    private fun Long.mix(): Long {
        var value = this
        value = (value xor (value ushr 30)) * -4658895280553007687L
        value = (value xor (value ushr 27)) * -7723592293110705685L
        return value xor (value ushr 31)
    }
}
