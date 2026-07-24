package ai.deskpara.waterbar.stage

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class LabColor(val l: Double, val a: Double, val b: Double)

object ColorScience {
    fun srgb8ToLab(red: Int, green: Int, blue: Int): LabColor {
        require(red in 0..255 && green in 0..255 && blue in 0..255)
        val r = linear(red / 255.0)
        val g = linear(green / 255.0)
        val b = linear(blue / 255.0)
        val x = (r * 0.4124564 + g * 0.3575761 + b * 0.1804375) / 0.95047
        val y = (r * 0.2126729 + g * 0.7151522 + b * 0.0721750)
        val z = (r * 0.0193339 + g * 0.1191920 + b * 0.9503041) / 1.08883
        val fx = pivot(x)
        val fy = pivot(y)
        val fz = pivot(z)
        return LabColor(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
    }

    fun ciede2000(first: LabColor, second: LabColor): Double {
        val c1 = hypot(first.a, first.b)
        val c2 = hypot(second.a, second.b)
        val cMean = (c1 + c2) / 2
        val g = 0.5 * (1 - sqrt(cMean.pow(7) / (cMean.pow(7) + 25.0.pow(7))))
        val a1 = (1 + g) * first.a
        val a2 = (1 + g) * second.a
        val cp1 = hypot(a1, first.b)
        val cp2 = hypot(a2, second.b)
        val hp1 = hue(a1, first.b)
        val hp2 = hue(a2, second.b)
        val deltaL = second.l - first.l
        val deltaC = cp2 - cp1
        val deltaHAngle = when {
            cp1 * cp2 == 0.0 -> 0.0
            hp2 - hp1 > 180 -> hp2 - hp1 - 360
            hp2 - hp1 < -180 -> hp2 - hp1 + 360
            else -> hp2 - hp1
        }
        val deltaH = 2 * sqrt(cp1 * cp2) * sin(Math.toRadians(deltaHAngle / 2))
        val lMean = (first.l + second.l) / 2
        val cpMean = (cp1 + cp2) / 2
        val hpMean = when {
            cp1 * cp2 == 0.0 -> hp1 + hp2
            kotlin.math.abs(hp1 - hp2) <= 180 -> (hp1 + hp2) / 2
            hp1 + hp2 < 360 -> (hp1 + hp2 + 360) / 2
            else -> (hp1 + hp2 - 360) / 2
        }
        val t = 1 - 0.17 * cos(Math.toRadians(hpMean - 30)) +
            0.24 * cos(Math.toRadians(2 * hpMean)) +
            0.32 * cos(Math.toRadians(3 * hpMean + 6)) -
            0.20 * cos(Math.toRadians(4 * hpMean - 63))
        val sl = 1 + 0.015 * (lMean - 50).pow(2) / sqrt(20 + (lMean - 50).pow(2))
        val sc = 1 + 0.045 * cpMean
        val sh = 1 + 0.015 * cpMean * t
        val rotation = 30 * exp(-((hpMean - 275) / 25).pow(2))
        val rc = 2 * sqrt(cpMean.pow(7) / (cpMean.pow(7) + 25.0.pow(7)))
        val rt = -sin(Math.toRadians(2 * rotation)) * rc
        val dl = deltaL / sl
        val dc = deltaC / sc
        val dh = deltaH / sh
        return sqrt(dl * dl + dc * dc + dh * dh + rt * dc * dh)
    }

    private fun linear(value: Double): Double = if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    private fun pivot(value: Double): Double = if (value > 216.0 / 24_389) value.pow(1.0 / 3) else (24_389.0 / 27 * value + 16) / 116
    private fun hypot(a: Double, b: Double): Double = sqrt(a * a + b * b)
    private fun hue(a: Double, b: Double): Double = Math.toDegrees(atan2(b, a)).let { if (it < 0) it + 360 else it }
}
