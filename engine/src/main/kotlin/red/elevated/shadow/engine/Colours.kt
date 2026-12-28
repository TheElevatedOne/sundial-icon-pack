package red.elevated.shadow.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// The same formulas and numbers as tools/colours.py. ColoursTest compares the two

/** A colour in OKLab: [l] is the lightness from 0 to 1, [a] and [b] are the tint. */
internal data class Lab(val l: Double, val a: Double, val b: Double) {

    /** Strength of the colour, 0 for grey. */
    val chroma: Double get() = hypot(a, b)

    /** In degrees, 0 to 360. */
    val hue: Double get() = Math.toDegrees(atan2(b, a)).mod(360.0)

    fun withChroma(factor: Double) = Lab(l, a * factor, b * factor)

    fun turned(degrees: Double): Lab {
        if (degrees == 0.0) return this
        val angle = Math.toRadians(degrees)
        return Lab(l, a * cos(angle) - b * sin(angle), a * sin(angle) + b * cos(angle))
    }

    fun distance(other: Lab): Double {
        val x = l - other.l
        val y = a - other.a
        val z = b - other.b
        return kotlin.math.sqrt(x * x + y * y + z * z)
    }
}

internal const val WHITE: Int = 0xFFFFFFFF.toInt()
internal const val BLACK: Int = 0xFF000000.toInt()

/** For black, white and grey apps. */
internal val NEUTRAL = Lab(0.53, -0.004, -0.014)

private const val DARKEST = 0.47
private const val LIGHTEST = 0.80
private const val YELLOW_LIGHTEST = 0.86

private val LINEAR = DoubleArray(256) {
    val c = it / 255.0
    if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}

internal fun mix(from: Double, to: Double, share: Double): Double = from + (to - from) * share

internal fun mix(from: Lab, to: Lab, share: Double): Lab =
    Lab(mix(from.l, to.l, share), mix(from.a, to.a, share), mix(from.b, to.b, share))

/** The colour of an ARGB value, its alpha is left out. */
internal fun oklab(argb: Int): Lab {
    val r = LINEAR[argb shr 16 and 255]
    val g = LINEAR[argb shr 8 and 255]
    val b = LINEAR[argb and 255]
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return Lab(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

/** Red, green and blue from 0 to 255, or beyond that if no screen can show the colour. */
private fun srgb(lab: Lab, out: DoubleArray) {
    val l = (lab.l + 0.3963377774 * lab.a + 0.2158037573 * lab.b).let { it * it * it }
    val m = (lab.l - 0.1055613458 * lab.a - 0.0638541728 * lab.b).let { it * it * it }
    val s = (lab.l - 0.0894841775 * lab.a - 1.2914855480 * lab.b).let { it * it * it }
    out[0] = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
    out[1] = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
    out[2] = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    for (i in out.indices) {
        val c = out[i]
        out[i] = 255 * if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055
    }
}

private fun shown(rgb: DoubleArray) = rgb.all { it > -0.6 && it < 255.6 }

/** As an opaque ARGB value, with less strength if no screen could show it otherwise. */
internal fun argb(lab: Lab): Int {
    val rgb = DoubleArray(3)
    srgb(lab, rgb)
    if (!shown(rgb)) {
        var low = 0.0
        var high = 1.0
        repeat(9) {
            val middle = (low + high) / 2
            srgb(lab.withChroma(middle), rgb)
            if (shown(rgb)) low = middle else high = middle
        }
        srgb(lab.withChroma(low), rgb)
    }
    val (r, g, b) = rgb.map { (it.coerceIn(0.0, 255.0) + 0.5).toInt() }
    return BLACK or (r shl 16) or (g shl 8) or b
}

/** The colour as it can really be shown. */
internal fun Lab.inGamut(): Lab = oklab(argb(this))

/** Into the range that shows up on a white and on a black wallpaper, with room for a white logo. */
internal fun allowed(lab: Lab): Lab {
    val c = lab.chroma
    val yellow = (1 - abs(lab.hue - 98) / 34).coerceIn(0.0, 1.0) * ((c - 0.08) / 0.07).coerceIn(0.0, 1.0)
    val top = LIGHTEST + (YELLOW_LIGHTEST - LIGHTEST) * yellow - 0.05 * (1 - c / 0.06).coerceIn(0.0, 1.0)
    val l = min(max(lab.l, DARKEST), top)
    // A dark blue that is made lighter needs more colour to stay the same blue
    val lift = (l / max(lab.l, 0.12)).coerceIn(1.0, 2.2)
    // Grey stays grey, but not the dullest one
    val grey = (1 - c / 0.022).coerceIn(0.0, 1.0)
    return Lab(l, mix(lab.a * lift, NEUTRAL.a, grey), mix(lab.b * lift, NEUTRAL.b, grey))
}

/** Brightness as in the rules for readable text (WCAG), 0 to 1. */
internal fun luminance(argb: Int): Double =
    0.2126 * LINEAR[argb shr 16 and 255] + 0.7152 * LINEAR[argb shr 8 and 255] + 0.0722 * LINEAR[argb and 255]

/** 1 for the same brightness, 21 for black on white. */
internal fun contrast(one: Double, other: Double): Double = (max(one, other) + 0.05) / (min(one, other) + 0.05)

/** [over] painted onto the opaque colour [under]. */
internal fun blend(under: Int, over: Int): Int {
    val alpha = (over ushr 24) / 255.0
    var out = 0xFF
    for (shift in intArrayOf(16, 8, 0)) {
        out = out shl 8 or (mix((under shr shift and 255).toDouble(), (over shr shift and 255).toDouble(), alpha) + 0.5).toInt()
    }
    return out
}

internal fun withAlpha(argb: Int, alpha: Int): Int = argb and 0xFFFFFF or (alpha shl 24)
