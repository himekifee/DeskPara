package ai.deskpara.waterbar.conversation.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import ai.deskpara.waterbar.domain.MediaKind
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

object JpegNormalizer {
    fun normalize(jpeg: ByteArray, rotationDegrees: Int, mirrored: Boolean, output: File): MediaInspection? = runCatching {
        require(rotationDegrees in setOf(0, 90, 180, 270))
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size))
        val matrix = Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            if (mirrored) postScale(-1f, 1f)
        }
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        val scale = minOf(1.0, 1280.0 / maxOf(oriented.width, oriented.height))
        val width = (oriented.width * scale).roundToInt().coerceAtLeast(1)
        val height = (oriented.height * scale).roundToInt().coerceAtLeast(1)
        val bounded = if (width != oriented.width || height != oriented.height) {
            oriented.scale(width, height).also { oriented.recycle() }
        } else {
            oriented
        }
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { stream -> check(bounded.compress(Bitmap.CompressFormat.JPEG, 85, stream)) }
        bounded.recycle()
        MediaInspection(
            kind = MediaKind.IMAGE,
            bytes = output.length(),
            mimeType = "image/jpeg",
            width = width,
            height = height,
        ).takeIf { MediaPolicy.evaluate(listOf(it)).accepted } ?: error("normalized JPEG exceeds policy")
    }.getOrElse {
        output.delete()
        null
    }
}
