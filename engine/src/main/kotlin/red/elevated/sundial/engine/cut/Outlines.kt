package red.elevated.sundial.engine.cut

import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Like hypot, which takes many times as long because it is ready for numbers that do not occur here. */
internal fun length(x: Double, y: Double): Double = sqrt(x * x + y * y)

internal fun length(x: Float, y: Float): Float = sqrt(x * x + y * y)

/** A point of a picture. The middle of the first one is (0, 0). */
internal data class Point(val x: Double, val y: Double) {
    fun to(other: Point) = length(other.x - x, other.y - y)
    operator fun plus(by: Double) = Point(x + by, y + by)
}

/** The outer edges of the pieces, the lowest one first, as OpenCV has them. Pieces inside of others are left out. */
internal fun Bits.outerEdge(): List<Point> {
    val filled = filled()
    val pieces = filled.pieces(diagonal = true)
    return (pieces.count - 1 downTo 1).flatMap { edge(filled, pieces.first[it], hole = false) }
}

/** Length of all edges, also of those of the holes. */
internal fun Bits.edgeLength(): Double {
    fun length(start: Int, hole: Boolean): Double {
        val edge = edge(this, start, hole)
        return edge.indices.sumOf { edge[it].to(edge[(it + 1) % edge.size]) }
    }
    val pieces = pieces(diagonal = true)
    val rest = (!this).pieces(diagonal = false)
    return (1 until pieces.count).sumOf { length(pieces.first[it], false) } +
        (1 until rest.count).sumOf {
            val box = rest.box[it]
            if (box.left == 0 || box.top == 0 || box.right == width || box.bottom == height) 0.0
            else length(rest.first[it] - 1, true)
        }
}

// To the right, then against the clock
private val STEP_X = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
private val STEP_Y = intArrayOf(0, -1, -1, -1, 0, 1, 1, 1)

/**
 * Walks once along an edge.
 *
 * @param start the first point of a piece, row by row, or the point left of the first one of a hole
 */
private fun edge(bits: Bits, start: Int, hole: Boolean): List<Point> {
    val width = bits.width
    val startX = start % width
    val startY = start / width
    fun on(x: Int, y: Int) = x in 0 until width && y in 0 until bits.height && bits[x, y]

    val points = ArrayList<Point>()
    val first = if (hole) 0 else 4
    var side = first
    do side = side - 1 and 7 while (!on(startX + STEP_X[side], startY + STEP_Y[side]) && side != first)
    if (side == first && !on(startX + STEP_X[side], startY + STEP_Y[side])) return listOf(Point(startX.toDouble(), startY.toDouble()))
    val lastX = startX + STEP_X[side]
    val lastY = startY + STEP_Y[side]
    var x = startX
    var y = startY
    while (true) {
        do side = side + 1 and 7 while (!on(x + STEP_X[side], y + STEP_Y[side]))
        points += Point(x.toDouble(), y.toDouble())
        val nextX = x + STEP_X[side]
        val nextY = y + STEP_Y[side]
        if (nextX == startX && nextY == startY && x == lastX && y == lastY) return points
        x = nextX
        y = nextY
        side = side + 4 and 7
    }
}

/** The points around which a rubber band would lie. */
internal fun hull(points: List<Point>): List<Point> {
    val sorted = points.sortedWith(compareBy({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    fun half(points: List<Point>): List<Point> {
        val out = ArrayList<Point>()
        for (p in points) {
            while (out.size > 1 && turn(out[out.size - 2], out.last(), p) <= 0) out.removeAt(out.lastIndex)
            out += p
        }
        return out.dropLast(1)
    }
    return half(sorted) + half(sorted.asReversed())
}

private fun turn(a: Point, b: Point, c: Point) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

internal fun area(outline: List<Point>): Double =
    abs(outline.indices.sumOf { i ->
        val a = outline[i]
        val b = outline[(i + 1) % outline.size]
        a.x * b.y - b.x * a.y
    }) / 2

/** The point on which a plate of this form would lie still. Null if it has no area. */
internal fun centre(outline: List<Point>): Point? {
    var area = 0.0
    var x = 0.0
    var y = 0.0
    for (i in outline.indices) {
        val a = outline[i]
        val b = outline[(i + 1) % outline.size]
        val part = a.x * b.y - b.x * a.y
        area += part
        x += (a.x + b.x) * part
        y += (a.y + b.y) * part
    }
    return if (abs(area) < 1e-9) null else Point(x / (3 * area), y / (3 * area))
}

/** Middle of the smallest circle around a [hull]. */
internal fun circleAround(hull: List<Point>): Point {
    var middle = hull[0]
    var radius = 0.0
    fun outside(p: Point) = middle.to(p) > radius + 1e-7
    fun take(a: Point, b: Point) {
        middle = Point((a.x + b.x) / 2, (a.y + b.y) / 2)
        radius = a.to(b) / 2
    }
    // Each point that is outside lies on the edge of the circle around all points before it
    for (i in hull.indices) {
        if (!outside(hull[i])) continue
        middle = hull[i]
        radius = 0.0
        for (j in 0 until i) {
            if (!outside(hull[j])) continue
            take(hull[i], hull[j])
            for (k in 0 until j) {
                if (!outside(hull[k])) continue
                val centre = through(hull[i], hull[j], hull[k]) ?: continue
                middle = centre
                radius = centre.to(hull[i])
            }
        }
    }
    return middle
}

/** Middle of the circle through three points. Null if they lie on a line. */
internal fun through(a: Point, b: Point, c: Point): Point? {
    val bx = b.x - a.x
    val by = b.y - a.y
    val cx = c.x - a.x
    val cy = c.y - a.y
    val cross = 2 * (bx * cy - by * cx)
    if (abs(cross) < 1e-9) return null
    val b2 = bx * bx + by * by
    val c2 = cx * cx + cy * cy
    return Point(a.x + (cy * b2 - by * c2) / cross, a.y + (bx * c2 - cx * b2) / cross)
}

/** How far a point lies outside of a [hull], 0 inside. */
internal fun distance(point: Point, hull: List<Point>): Double {
    if (hull.size > 2) {
        val turns = hull.indices.map { turn(hull[it], hull[(it + 1) % hull.size], point) }
        if (turns.all { it >= 0 } || turns.all { it <= 0 }) return 0.0
    }
    return hull.indices.minOf { i ->
        val a = hull[i]
        val b = hull[(i + 1) % hull.size]
        val length = (b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)
        val t = if (length == 0.0) 0.0 else ((point.x - a.x) * (b.x - a.x) + (point.y - a.y) * (b.y - a.y)) / length
        val near = min(1.0, max(0.0, t))
        point.to(Point(a.x + near * (b.x - a.x), a.y + near * (b.y - a.y)))
    }
}

/**
 * A circle.
 *
 * @param share how much of it is there, 0 to 1
 * @param drawn how much of it is there as a line. Letters touch a circle in many places, but only a
 * ring or a disc runs along it
 */
internal class Circle(val middle: Point, val radius: Double, val share: Double, val drawn: Double)

/** The largest circle that much of an [edge] follows. */
internal fun roundPart(edge: List<Point>): Circle? {
    val step = max(1, edge.size / 320)
    val points = edge.filterIndexed { i, _ -> i % step == 0 }
    if (points.size < 24) return null
    val size = max(points.maxOf { it.x } - points.minOf { it.x }, points.maxOf { it.y } - points.minOf { it.y })
    // Circles through any three points. The same ones each time, so that an icon always gets the same place
    val dice = Dice()
    var best: Circle? = null
    var most = 0.0
    fun distances(middle: Point, radius: Double) = points.filter { abs(it.to(middle) - radius) < 0.018 * size }
    fun sector(p: Point, middle: Point) = ((Math.atan2(p.y - middle.y, p.x - middle.x) + Math.PI) / (2 * Math.PI) * 24).toInt() % 24
    repeat(260) {
        val a = points[dice.below(points.size)]
        val b = points[dice.below(points.size)]
        val c = points[dice.below(points.size)]
        if (abs(turn(a, b, c)) * 2 <= 0.05 * size * size) return@repeat
        val middle = through(a, b, c) ?: return@repeat
        val radius = middle.to(a)
        if (radius <= 0.24 * size || radius >= 0.56 * size) return@repeat
        val sectors = BooleanArray(24)
        for (p in distances(middle, radius)) sectors[sector(p, middle)] = true
        val share = sectors.count { it } / 24.0
        val worth = share * (0.6 + radius / size)
        if (worth > most) {
            most = worth
            best = Circle(middle, radius, share, 0.0)
        }
    }
    val found = best ?: return null
    // A little more exact with all points that lie on it: x² + y² = 2ax + 2by + c
    val on = distances(found.middle, found.radius)
    val length = IntArray(24)
    for (p in on) length[sector(p, found.middle)] += step
    val drawn = length.count { it > 0.55 * 2 * Math.PI * found.radius / 24 } / 24.0
    val solved = leastSquares(on.map { doubleArrayOf(2 * it.x, 2 * it.y, 1.0) }, on.map { it.x * it.x + it.y * it.y }.toDoubleArray())
    val middle = Point(solved[0], solved[1])
    return Circle(middle, sqrt(max(solved[2] + middle.x * middle.x + middle.y * middle.y, 0.0)), found.share, drawn)
}

/** The numbers of numpy.random.default_rng(1), so that a logo gets the place that tools/cutout.py gives it. */
private class Dice {
    private var state = BigInteger("9c5b484bfedb756c2a6e7d6f320fbc7e", 16)
    private var rest = -1L

    private fun next(): Long {
        if (rest >= 0) return rest.also { rest = -1 }
        state = state.multiply(FACTOR).add(PLUS).and(ALL)
        val high = state.shiftRight(64).toLong()
        val value = java.lang.Long.rotateRight(high xor state.toLong(), (high ushr 58).toInt())
        rest = value ushr 32
        return value and 0xFFFFFFFFL
    }

    fun below(count: Int): Int {
        var product = next() * count
        // Without these few every number would not be equally likely
        val unfair = ((1L shl 32) - count) % count
        while (product and 0xFFFFFFFFL < unfair) product = next() * count
        return (product ushr 32).toInt()
    }

    private companion object {
        val FACTOR = BigInteger("2360ed051fc65da44385df649fccf645", 16)
        val PLUS = BigInteger("922af2da2645f895a19857b95740937b", 16)
        val ALL: BigInteger = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)
    }
}
