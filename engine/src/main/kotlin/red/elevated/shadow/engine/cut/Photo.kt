package red.elevated.shadow.engine.cut

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import red.elevated.shadow.engine.Picture

/** px that an icon is examined at. */
internal const val WORK = 512

/** The icon of an app, [WORK] px wide and high. Red, green and blue go from 0 to 255, [alpha] from 0 to 1. */
internal class Photo(val red: Plane, val green: Plane, val blue: Plane, val alpha: Plane) {

    val opaque: Bits = alpha.bits { it > 0.5f }

    /** Points that let nothing shine through, so their colour is the true one. */
    val solid: Bits = alpha.bits { it > 0.95f }

    fun colour(i: Int) = floatArrayOf(red.data[i], green.data[i], blue.data[i])

    /** The colour that half of the points are above and half below. Of points with a true colour, if there are any. */
    fun median(part: Bits): FloatArray {
        val sure = part and solid
        if (!sure.any()) {
            val count = max(part.count(), 1)
            return FloatArray(3) { c -> (part.on.indices.sumOf { if (part.on[it]) channel(c).data[it].toDouble() else 0.0 } / count).toFloat() }
        }
        val values = FloatArray(sure.count())
        return FloatArray(3) { c ->
            var n = 0
            for (i in sure.on.indices) if (sure.on[i]) values[n++] = channel(c).data[i]
            median(values, n).toFloat()
        }
    }

    fun channel(number: Int) = when (number) {
        0 -> red
        1 -> green
        else -> blue
    }

    companion object {
        /** Transparent parts are filled with the colour that is nearest to them. */
        fun of(picture: Picture): Photo {
            val size = max(picture.width, picture.height)
            // In a square, transparent where the picture is not
            val planes = Array(4) { Plane(size, size) }
            val left = (size - picture.width) / 2
            val top = (size - picture.height) / 2
            for (y in 0 until picture.height) for (x in 0 until picture.width) {
                val argb = picture.argb[y * picture.width + x]
                val i = (y + top) * size + x + left
                for (c in 0..2) planes[c].data[i] = (argb shr (16 - 8 * c) and 255).toFloat()
                planes[3].data[i] = (argb ushr 24) / 255f
            }
            if (size != WORK) scale(planes)

            val (red, green, blue, alpha) = planes
            if (alpha.data.any { it < 0.98f } && alpha.data.any { it > 0.9f }) {
                val nearest = alpha.bits { it > 0.9f }.nearest()
                for (c in 0..2) planes[c] = Plane(WORK, WORK, FloatArray(nearest.size) { planes[c].data[nearest[it]] })
                return Photo(planes[0], planes[1], planes[2], alpha)
            }
            return Photo(red, green, blue, alpha)
        }

        /** To the size that all are examined at. Colours count as much as they can be seen. */
        private fun scale(planes: Array<Plane>) {
            val alpha = planes[3]
            val small = lanczos(alpha)
            for (c in 0..2) {
                val seen = lanczos(Plane(alpha.width, alpha.height, FloatArray(alpha.data.size) { planes[c].data[it] * alpha.data[it] }))
                planes[c] = Plane(WORK, WORK, FloatArray(seen.data.size) {
                    if (small.data[it] < 1 / 510f) 0f else Math.rint((seen.data[it] / small.data[it]).toDouble()).toFloat().coerceIn(0f, 255f)
                })
            }
            planes[3] = small.map { it.coerceIn(0f, 1f) }
        }

        private fun lanczos(plane: Plane): Plane {
            val scale = plane.width.toDouble() / WORK
            val wide = max(scale, 1.0)
            fun wave(x: Double) = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
            val taps = Array(WORK) { x ->
                val middle = (x + 0.5) * scale
                val first = max(0, floor(middle - 3 * wide + 0.5).toInt())
                val last = min(plane.width, ceil(middle + 3 * wide - 0.5).toInt() + 1)
                val weights = DoubleArray(last - first) {
                    val at = (first + it + 0.5 - middle) / wide
                    if (abs(at) >= 3) 0.0 else wave(at) * wave(at / 3)
                }
                val sum = weights.sum()
                first to FloatArray(weights.size) { (weights[it] / sum).toFloat() }
            }
            val across = Plane(WORK, plane.height)
            for (y in 0 until plane.height) for ((x, tap) in taps.withIndex()) {
                var sum = 0f
                for ((i, weight) in tap.second.withIndex()) sum += weight * plane.data[y * plane.width + tap.first + i]
                across.data[y * WORK + x] = sum
            }
            val out = Plane(WORK, WORK)
            for ((y, tap) in taps.withIndex()) for ((i, weight) in tap.second.withIndex()) {
                val row = (tap.first + i) * WORK
                for (x in 0 until WORK) out.data[y * WORK + x] += weight * across.data[row + x]
            }
            return out
        }
    }
}

/** The same without the noise that JPEG leaves behind: each point takes a little from like-coloured ones around it. */
internal fun Photo.calm(): Photo {
    val width = red.width
    val height = red.height
    val sources = Array(3) { channel(it).data }
    val out = Array(3) { Plane(width, height) }
    // How much a point counts by the difference of its colour, red + green + blue
    val alike = FloatArray(LEVELS + 2) { exp(-0.5 * (it / STEPS.toDouble() / 12).let { d -> d * d }).toFloat() }
    val near = ArrayList<Triple<Int, Int, Float>>()
    for (dy in -2..2) for (dx in -2..2) {
        val far = dx * dx + dy * dy
        if (far in 1..4) near += Triple(dx, dy, exp(-far / 8.0).toFloat())
    }
    val shiftX = IntArray(near.size) { near[it].first }
    val shiftY = IntArray(near.size) { near[it].second }
    val weights = FloatArray(near.size) { near[it].third }
    fun mirror(at: Int, size: Int) = if (at < 0) -at else if (at >= size) 2 * size - 2 - at else at
    val (r, g, b) = sources
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * width + x
        var sum = 1f
        var sumR = r[i]
        var sumG = g[i]
        var sumB = b[i]
        val inside = x in 2 until width - 2 && y in 2 until height - 2
        for (n in weights.indices) {
            val other = if (inside) i + shiftY[n] * width + shiftX[n]
            else mirror(y + shiftY[n], height) * width + mirror(x + shiftX[n], width)
            val difference = abs(r[other] - r[i]) + abs(g[other] - g[i]) + abs(b[other] - b[i])
            val weight = weights[n] * alike[min((difference * STEPS + 0.5f).toInt(), LEVELS + 1)]
            sum += weight
            sumR += weight * r[other]
            sumG += weight * g[other]
            sumB += weight * b[other]
        }
        out[0].data[i] = sumR / sum
        out[1].data[i] = sumG / sum
        out[2].data[i] = sumB / sum
    }
    return Photo(out[0], out[1], out[2], alpha)
}

/** Steps between two values of a colour, and the most that two colours can differ. */
private const val STEPS = 4
private const val LEVELS = 765 * STEPS
