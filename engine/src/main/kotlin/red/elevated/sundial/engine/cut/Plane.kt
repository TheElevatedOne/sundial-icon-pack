package red.elevated.sundial.engine.cut

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A grid of numbers: the lightness of each point of a picture, or how much of it a logo covers. */
internal class Plane(val width: Int, val height: Int, val data: FloatArray = FloatArray(width * height)) {

    operator fun get(x: Int, y: Int): Float = data[y * width + x]

    inline fun map(change: (Float) -> Float) = Plane(width, height, FloatArray(data.size) { change(data[it]) })

    inline fun bits(test: (Float) -> Boolean) = Bits(width, height, BooleanArray(data.size) { test(data[it]) })

    fun sum(): Double {
        var sum = 0.0
        for (value in data) sum += value
        return sum
    }

    /** The part from (x, y) on. What lies outside of the plane is 0, or like the edge if [edge]. */
    fun part(x: Int, y: Int, width: Int, height: Int, edge: Boolean = false): Plane {
        val out = Plane(width, height)
        for (row in 0 until height) for (column in 0 until width) {
            var fromX = x + column
            var fromY = y + row
            if (edge) {
                fromX = fromX.coerceIn(0, this.width - 1)
                fromY = fromY.coerceIn(0, this.height - 1)
            } else if (fromX !in 0 until this.width || fromY !in 0 until this.height) continue
            out.data[row * width + column] = this[fromX, fromY]
        }
        return out
    }

    /**
     * A Gaussian blur.
     *
     * @param zeros what lies outside counts as 0. Otherwise the picture is mirrored at its edges
     */
    fun blur(sigma: Double, zeros: Boolean = false): Plane {
        // A wide blur leaves nothing fine, half as many rows and columns say the same. Halving and
        // doubling blur a little themselves: the 1 is what they add to the square of sigma
        if (sigma >= 4 && min(width, height) >= 64) return halved(zeros).blur(sqrt(sigma * sigma - 1) / 2, zeros).doubled(width, height)

        val bell = bell(sigma)
        val reach = bell.size - 1
        // One more row, which stays 0, for what lies outside
        val across = FloatArray(data.size + width)
        val line = FloatArray(width + 2 * reach)
        for (y in 0 until height) {
            val row = y * width
            data.copyInto(line, reach, row, row + width)
            if (!zeros) for (i in 1..reach) {
                line[reach - i] = data[row + mirror(-i, width)]
                line[reach + width - 1 + i] = data[row + mirror(width - 1 + i, width)]
            }
            for (x in 0 until width) across[row + x] = bell[0] * line[reach + x]
            for (i in 1..reach step 2) {
                val near = bell[i]
                val far = if (i < reach) bell[i + 1] else 0f
                val left = reach - i
                val right = reach + i
                // Two steps at once, which saves half of the reading and writing
                val further = if (i < reach) 1 else 0
                for (x in 0 until width) {
                    across[row + x] += near * (line[left + x] + line[right + x]) + far * (line[left - further + x] + line[right + further + x])
                }
            }
        }
        fun row(y: Int) = if (zeros && y !in 0 until height) data.size else mirror(y, height) * width
        val out = Plane(width, height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) out.data[row + x] = bell[0] * across[row + x]
            for (i in 1..reach step 2) {
                val near = bell[i]
                val far = if (i < reach) bell[i + 1] else 0f
                val a = row(y - i)
                val b = row(y + i)
                val c = row(y - i - 1)
                val d = row(y + i + 1)
                for (x in 0 until width) out.data[row + x] += near * (across[a + x] + across[b + x]) + far * (across[c + x] + across[d + x])
            }
        }
        return out
    }

    /** Half as many rows and columns, each point is the mean of four. */
    private fun halved(zeros: Boolean): Plane {
        val out = Plane((width + 1) / 2, (height + 1) / 2)
        for (y in 0 until out.height) {
            val a = 2 * y * width
            val b = if (2 * y + 1 < height) a + width else a
            for (x in 0 until width / 2) out.data[y * out.width + x] = (data[a + 2 * x] + data[a + 2 * x + 1] + data[b + 2 * x] + data[b + 2 * x + 1]) / 4
            if (width % 2 == 1) out.data[y * out.width + out.width - 1] = (data[a + width - 1] + data[b + width - 1]) / if (zeros) 4 else 2
            if (zeros && a == b) for (x in 0 until out.width) out.data[y * out.width + x] /= 2f
        }
        return out
    }

    /** Back from [halved]: between the points it changes evenly. */
    private fun doubled(width: Int, height: Int): Plane {
        val out = Plane(width, height)
        val line = FloatArray(this.width)
        for (y in 0 until height) {
            val near = y / 2
            val far = (if (y % 2 == 0) near - 1 else near + 1).coerceIn(0, this.height - 1)
            for (x in line.indices) line[x] = 0.75f * data[near * this.width + x] + 0.25f * data[far * this.width + x]
            val row = y * width
            for (x in 0 until width) {
                val beside = (if (x % 2 == 0) x / 2 - 1 else x / 2 + 1).coerceIn(0, this.width - 1)
                out.data[row + x] = 0.75f * line[x / 2] + 0.25f * line[beside]
            }
        }
        return out
    }

    /** Another size. Each new point is the mean of the points it covers. */
    fun resized(width: Int, height: Int): Plane {
        if (width == this.width && height == this.height) return this
        val smaller = width <= this.width && height <= this.height
        return sampled(
            if (smaller) Taps.mean(this.width, width) else Taps.between(this.width, width),
            if (smaller) Taps.mean(this.height, height) else Taps.between(this.height, height),
            edge = true,
        )
    }

    /** Smaller by a [factor] below 1. */
    fun shrunk(factor: Double): Plane {
        if (factor >= 1) return this
        fun size(old: Int) = max(1, Math.rint(old * factor).toInt())
        return sampled(Taps.mean(width, size(width), 1 / factor), Taps.mean(height, size(height), 1 / factor), edge = true)
    }

    /**
     * Scaled by [scale] and then moved by (x, y). What lies outside is 0, or like the edge if [edge].
     *
     * @param cubic sharper, for making things larger
     */
    fun moved(scale: Double, x: Double, y: Double, width: Int, height: Int, cubic: Boolean, edge: Boolean = false): Plane =
        sampled(Taps.moved(scale, x, width, cubic), Taps.moved(scale, y, height, cubic), edge)

    private fun sampled(columns: Taps, rows: Taps, edge: Boolean): Plane {
        val width = columns.first.size
        val across = Plane(width, height)
        for (y in 0 until height) {
            val row = y * this.width
            for (x in 0 until width) {
                val weights = columns.weights[x]
                var sum = 0f
                for (i in weights.indices) {
                    var from = columns.first[x] + i
                    if (from !in 0 until this.width) {
                        if (!edge) continue
                        from = from.coerceIn(0, this.width - 1)
                    }
                    sum += weights[i] * data[row + from]
                }
                across.data[y * width + x] = sum
            }
        }
        val out = Plane(width, rows.first.size)
        for (y in rows.first.indices) {
            val weights = rows.weights[y]
            for (i in weights.indices) {
                var from = rows.first[y] + i
                if (from !in 0 until height) {
                    if (!edge) continue
                    from = from.coerceIn(0, height - 1)
                }
                val weight = weights[i]
                for (x in 0 until width) out.data[y * width + x] += weight * across.data[from * width + x]
            }
        }
        return out
    }

    /** Which points of a line each new point is made of: from [first] on, with these [weights]. */
    private class Taps(val first: IntArray, val weights: Array<FloatArray>) {
        companion object {
            /** @param scale how many old points a new one covers */
            fun mean(from: Int, to: Int, scale: Double = from.toDouble() / to): Taps {
                val first = IntArray(to)
                val weights = Array(to) { x ->
                    val start = x * scale
                    val end = min(start + scale, from.toDouble())
                    first[x] = floor(start + 1e-9).toInt()
                    val last = max(first[x], ceil(end - 1e-9).toInt() - 1)
                    FloatArray(last - first[x] + 1) {
                        val point = first[x] + it
                        ((min(end, point + 1.0) - max(start, point.toDouble())) / (end - start)).toFloat()
                    }
                }
                return Taps(first, weights)
            }

            /** For more points than there are: each lies on one of the old ones or between two. */
            fun between(from: Int, to: Int): Taps {
                val first = IntArray(to) { floor(it * from.toDouble() / to).toInt() }
                return Taps(first, Array(to) { x ->
                    val over = (x + 1) - (first[x] + 1) * (to.toDouble() / from)
                    val share = if (over <= 0) 0f else (over - floor(over)).toFloat()
                    floatArrayOf(1 - share, share)
                })
            }

            fun moved(scale: Double, by: Double, count: Int, cubic: Boolean): Taps {
                val first = IntArray(count)
                val weights = Array(count) { x ->
                    val at = (x - by) / scale
                    val whole = floor(at)
                    val f = at - whole
                    first[x] = whole.toInt() - if (cubic) 1 else 0
                    if (cubic) cubic(f) else floatArrayOf((1 - f).toFloat(), f.toFloat())
                }
                return Taps(first, weights)
            }

            private fun cubic(f: Double): FloatArray {
                val a = -0.75
                fun near(x: Double) = ((a + 2) * x - (a + 3)) * x * x + 1
                val before = ((a * (f + 1) - 5 * a) * (f + 1) + 8 * a) * (f + 1) - 4 * a
                return floatArrayOf(before.toFloat(), near(f).toFloat(), near(1 - f).toFloat(), (1 - before - near(f) - near(1 - f)).toFloat())
            }
        }
    }

    private companion object {
        /** Half of a bell curve, the other half is the same. */
        fun bell(sigma: Double): FloatArray {
            val reach = (Math.rint(sigma * 8 + 1).toInt() or 1) / 2
            val half = DoubleArray(reach + 1) { exp(-it * it / (2 * sigma * sigma)) }
            val sum = 2 * half.sum() - half[0]
            return FloatArray(reach + 1) { (half[it] / sum).toFloat() }
        }

        fun mirror(at: Int, size: Int): Int {
            if (size == 1) return 0
            var i = at
            while (i !in 0 until size) i = if (i < 0) -i else 2 * size - 2 - i
            return i
        }
    }
}
