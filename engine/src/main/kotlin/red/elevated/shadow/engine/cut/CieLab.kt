package red.elevated.shadow.engine.cut

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A picture in CIELAB, where the distance of two colours is about how different they look. The
 * numbers that divide a picture into areas are made for it, all others in this library use OKLab.
 */
internal class CieLab(val l: Plane, val a: Plane, val b: Plane) {

    fun colour(i: Int) = Tone(l.data[i].toDouble(), a.data[i].toDouble(), b.data[i].toDouble())

    inline fun map(change: (Plane) -> Plane) = CieLab(change(l), change(a), change(b))
}

/** One colour in CIELAB. */
internal class Tone(val l: Double, val a: Double, val b: Double) {

    val chroma get() = length(a, b)

    fun to(other: Tone): Double = sqrt((l - other.l) * (l - other.l) + (a - other.a) * (a - other.a) + (b - other.b) * (b - other.b))

    fun hueTo(other: Tone): Double = length(a - other.a, b - other.b)
}

internal fun Photo.lab(): CieLab {
    val out = CieLab(Plane(red.width, red.height), Plane(red.width, red.height), Plane(red.width, red.height))
    val values = FloatArray(3)
    val known = KNOWN
    for (i in red.data.indices) {
        toLab(known, red.data[i], green.data[i], blue.data[i], values)
        out.l.data[i] = values[0]
        out.a.data[i] = values[1]
        out.b.data[i] = values[2]
    }
    return out
}

internal fun tone(rgb: FloatArray): Tone {
    val out = FloatArray(3)
    toLab(KNOWN, rgb[0], rgb[1], rgb[2], out)
    return Tone(out[0].toDouble(), out[1].toDouble(), out[2].toDouble())
}

/**
 * Between 33 x 33 x 33 known colours, in steps of 1/512. That is a little coarse, but it is what
 * OpenCV does, and so the pictures are divided exactly as in tools/cutout.py. It is quick too.
 */
private fun toLab(known: IntArray, red: Float, green: Float, blue: Float, out: FloatArray) {
    val r = step(red)
    val g = step(green)
    val b = step(blue)
    val dr = r and 15
    val dg = g and 15
    val db = b and 15
    var l = 2048
    var x = 2048
    var y = 2048
    for (corner in 0 until 8) {
        val nextR = corner and 1
        val nextG = corner shr 1 and 1
        val nextB = corner shr 2
        val weight = (if (nextR == 1) dr else 16 - dr) * (if (nextG == 1) dg else 16 - dg) * (if (nextB == 1) db else 16 - db)
        if (weight == 0) continue
        val i = (((r shr 4) + nextR) * NODES + (g shr 4) + nextG) * NODES + (b shr 4) + nextB
        l += known[3 * i] * weight
        x += known[3 * i + 1] * weight
        y += known[3 * i + 2] * weight
    }
    out[0] = (l shr 12) * 100f / UNITS
    out[1] = (x shr 12) * 256f / UNITS - 128
    out[2] = (y shr 12) * 256f / UNITS - 128
}

/** 0..255 as 0..512. */
private fun step(value: Float): Int = Math.rint((value / 255f * UNITS).toDouble()).toInt().coerceIn(0, UNITS) shr 5

private const val NODES = 33
private const val UNITS = 16384

private val KNOWN: IntArray by lazy {
    val linear = DoubleArray(NODES) { (it / 32.0).let { c -> if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) } }
    fun root(x: Double) = if (x > 216 / 24389.0) cbrt(x) else x * 841 / 108 + 16 / 116.0
    val out = IntArray(NODES * NODES * NODES * 3)
    var i = 0
    for (r in linear) for (g in linear) for (b in linear) {
        // The amounts of X, Y and Z, for white each of them is 1
        val x = root((0.412453 * r + 0.357580 * g + 0.180423 * b) / 0.950456)
        val y = root(0.212671 * r + 0.715160 * g + 0.072169 * b)
        val z = root((0.019334 * r + 0.119193 * g + 0.950227 * b) / 1.088754)
        out[i++] = Math.rint(UNITS * (116 * y - 16) / 100).toInt()
        out[i++] = Math.rint(UNITS * (500 * (x - y) + 128) / 256).toInt()
        out[i++] = Math.rint(UNITS * (200 * (y - z) + 128) / 256).toInt()
    }
    out
}
