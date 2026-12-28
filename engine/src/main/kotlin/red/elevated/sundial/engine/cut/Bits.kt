package red.elevated.sundial.engine.cut

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The part of a picture in which something lies. [right] and [bottom] are the first points after it. */
internal class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val longest get() = max(width, height)
    val middleX get() = (left + right) / 2.0
    val middleY get() = (top + bottom) / 2.0
}

/** Which points of a picture belong to something. */
internal class Bits(val width: Int, val height: Int, val on: BooleanArray = BooleanArray(width * height)) {

    val size get() = on.size

    operator fun get(x: Int, y: Int): Boolean = on[y * width + x]

    fun count(): Int = on.count { it }

    fun any(): Boolean = on.any { it }

    inline fun map(change: (Int) -> Boolean) = Bits(width, height, BooleanArray(size) { change(it) })

    infix fun and(other: Bits) = map { on[it] && other.on[it] }

    infix fun or(other: Bits) = map { on[it] || other.on[it] }

    operator fun minus(other: Bits) = map { on[it] && !other.on[it] }

    operator fun not() = map { !on[it] }

    fun plane() = Plane(width, height, FloatArray(size) { if (on[it]) 1f else 0f })

    /** Null if nothing is on. */
    fun box(): Box? {
        var left = width
        var top = -1
        var right = 0
        var bottom = 0
        for (y in 0 until height) for (x in 0 until width) if (on[y * width + x]) {
            if (top < 0) top = y
            bottom = y + 1
            left = min(left, x)
            right = max(right, x + 1)
        }
        return if (top < 0) null else Box(left, top, right, bottom)
    }

    /** Also what lies outside of the picture can be asked for, it is off. */
    fun part(x: Int, y: Int, width: Int, height: Int): Bits {
        val out = Bits(width, height)
        for (row in max(0, -y) until min(height, this.height - y)) for (column in max(0, -x) until min(width, this.width - x)) {
            out.on[row * width + column] = this[x + column, y + row]
        }
        return out
    }

    fun part(box: Box) = part(box.left, box.top, box.width, box.height)

    /** Larger by [reach] points to all sides, in a square. */
    fun grown(reach: Int): Bits = grown(IntArray(2 * reach + 1) { reach })

    /** Larger in the form of a disc of [size] points (an odd number). */
    fun grownRound(size: Int): Bits = grown(disc(size))

    /** What stays if everything outside grows by [reach] points. What lies outside of the picture is off if [open]. */
    fun shrunk(reach: Int, open: Boolean): Bits {
        val less = !(!this).grown(reach)
        if (!open) return less
        return less.map {
            val x = it % width
            val y = it / width
            less.on[it] && x >= reach && y >= reach && x < width - reach && y < height - reach
        }
    }

    /** Closes gaps that are narrower than a disc of [size] points. */
    fun closed(size: Int): Bits = !(!grownRound(size)).grownRound(size)

    /** @param rows how far each row of the form goes to the left and to the right, -1 for not at all */
    private fun grown(rows: IntArray): Bits {
        val out = Bits(width, height)
        val middle = rows.size / 2
        val sums = IntArray(width + 1)
        for (reach in rows.distinct()) {
            if (reach < 0) continue
            val shifts = rows.indices.filter { rows[it] == reach }.map { it - middle }
            for (y in 0 until height) {
                for (x in 0 until width) sums[x + 1] = sums[x] + if (on[y * width + x]) 1 else 0
                if (sums[width] == 0) continue
                val line = BooleanArray(width) { sums[min(width, it + reach + 1)] > sums[max(0, it - reach)] }
                for (shift in shifts) {
                    val row = y + shift
                    if (row !in 0 until height) continue
                    for (x in 0 until width) if (line[x]) out.on[row * width + x] = true
                }
            }
        }
        return out
    }

    /** Without holes. */
    fun filled(): Bits {
        val outside = BooleanArray(size)
        val queue = IntArray(size)
        var end = 0
        fun visit(i: Int) {
            if (!on[i] && !outside[i]) {
                outside[i] = true
                queue[end++] = i
            }
        }
        for (x in 0 until width) {
            visit(x)
            visit((height - 1) * width + x)
        }
        for (y in 0 until height) {
            visit(y * width)
            visit(y * width + width - 1)
        }
        var next = 0
        while (next < end) {
            val i = queue[next++]
            val x = i % width
            if (x > 0) visit(i - 1)
            if (x < width - 1) visit(i + 1)
            if (i >= width) visit(i - width)
            if (i < size - width) visit(i + width)
        }
        return Bits(width, height, BooleanArray(size) { !outside[it] })
    }

    /** Divides it into its pieces. [diagonal]: points that only touch at a corner belong together. */
    fun pieces(diagonal: Boolean): Pieces = Pieces(this, diagonal)

    /** For each point the place of the nearest one that is on, -1 if there is none. */
    fun nearest(): IntArray {
        val rows = nearestRows()
        val out = IntArray(size)
        nearestColumns(rows) { i, column -> out[i] = if (column < 0) -1 else rows[i - i % width + column] * width + column }
        return out
    }

    /** How far each point is from the nearest one that is on. */
    fun away(): Plane {
        val rows = nearestRows()
        val out = Plane(width, height)
        nearestColumns(rows) { i, column ->
            val x = i % width
            out.data[i] = if (column < 0) FAR else {
                val across = (x - column).toFloat()
                val down = (rows[i - x + column] - i / width).toFloat()
                sqrt(across * across + down * down)
            }
        }
        return out
    }

    /** For each point the row of the nearest one in the same column, -1 if there is none. */
    private fun nearestRows(): IntArray {
        val rows = IntArray(size)
        for (i in 0 until min(width, size)) rows[i] = if (on[i]) 0 else -1
        for (y in 1 until height) for (i in y * width until (y + 1) * width) rows[i] = if (on[i]) y else rows[i - width]
        for (y in height - 2 downTo 0) for (i in y * width until (y + 1) * width) {
            val below = rows[i + width]
            if (below > y && (rows[i] < 0 || below - y < y - rows[i])) rows[i] = below
        }
        return rows
    }

    /** Tells for each point in which column the nearest one is, -1 if there is none. */
    private inline fun nearestColumns(rows: IntArray, tell: (Int, Int) -> Unit) {
        // Along a row: the columns whose nearest point can win, and from where on each one does
        val column = IntArray(width)
        val from = IntArray(width)
        val high = IntArray(width)
        for (y in 0 until height) {
            val row = y * width
            var last = -1
            for (x in 0 until width) {
                if (rows[row + x] < 0) continue
                val up = rows[row + x] - y
                high[x] = up * up
                while (last >= 0) {
                    val start = from[last]
                    val other = column[last]
                    if ((start - other) * (start - other) + high[other] <= (start - x) * (start - x) + high[x]) break
                    last--
                }
                if (last < 0) {
                    last = 0
                    column[0] = x
                    from[0] = 0
                } else {
                    val i = column[last]
                    val start = 1 + Math.floorDiv(x * x - i * i + high[x] - high[i], 2 * (x - i))
                    if (start < width) {
                        last++
                        column[last] = x
                        from[last] = start
                    }
                }
            }
            for (x in width - 1 downTo 0) {
                tell(row + x, if (last < 0) -1 else column[last])
                if (last > 0 && from[last] == x) last--
            }
        }
    }

    /** How deep each point lies inside: how far it is from the nearest one that is off. */
    fun depth(): Plane = (!this).away()

    companion object {
        const val FAR = 1e6f

        private fun disc(size: Int): IntArray {
            val reach = size / 2
            return IntArray(size) {
                val y = it - reach
                (reach * sqrt((reach * reach - y * y) / (reach * reach).toDouble())).let(Math::rint).toInt()
            }
        }
    }
}

/** The pieces of something. The first one has the number 1, and 0 is what lies around them. */
internal class Pieces(bits: Bits, diagonal: Boolean) {

    val number = IntArray(bits.size)

    /** One more than there are pieces. */
    val count: Int
    val area: IntArray
    val box: Array<Box>

    /** Place of the first point of each piece, row by row. */
    val first: IntArray

    init {
        val width = bits.width
        val on = bits.on
        // Every row is a few runs of points. A run belongs to the same piece as those that it touches in the row above
        fun begins(i: Int) = on[i] && (i % width == 0 || !on[i - 1])
        val runs = on.indices.count { begins(it) }
        val starts = IntArray(runs)
        val ends = IntArray(runs)
        // An earlier run of the same piece, or itself for the first one
        val earlier = IntArray(runs) { it }
        fun first(run: Int): Int {
            var i = run
            while (earlier[i] != i) {
                earlier[i] = earlier[earlier[i]]
                i = earlier[i]
            }
            return i
        }
        val reach = if (diagonal) 1 else 0
        var run = 0
        var above = 0
        for (y in 0 until bits.height) {
            val row = y * width
            val here = run
            var x = 0
            while (x < width) {
                if (!on[row + x]) {
                    x++
                    continue
                }
                starts[run] = row + x
                while (x < width && on[row + x]) x++
                ends[run] = row + x
                while (above < here && ends[above] + width <= starts[run] - reach) above++
                var other = above
                while (other < here && starts[other] + width < ends[run] + reach) {
                    val a = first(other++)
                    val b = first(run)
                    earlier[max(a, b)] = min(a, b)
                }
                run++
            }
            above = here
        }

        val piece = IntArray(runs)
        var pieces = 1
        for (i in 0 until runs) piece[i] = first(i).let { if (it == i) pieces++ else piece[it] }
        count = pieces
        area = IntArray(count)
        first = IntArray(count) { -1 }
        val left = IntArray(count) { width }
        val right = IntArray(count)
        val bottom = IntArray(count)
        for (i in 0 until runs) {
            val me = piece[i]
            number.fill(me, starts[i], ends[i])
            if (area[me] == 0) first[me] = starts[i]
            area[me] += ends[i] - starts[i]
            val row = starts[i] / width
            left[me] = min(left[me], starts[i] - row * width)
            right[me] = max(right[me], ends[i] - row * width)
            bottom[me] = row + 1
        }
        box = Array(count) { if (it == 0) Box(0, 0, 0, 0) else Box(left[it], first[it] / width, right[it], bottom[it]) }
    }
}
