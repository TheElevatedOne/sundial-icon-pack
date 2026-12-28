package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import red.elevated.sundial.engine.CANVAS
import red.elevated.sundial.engine.PathWriter

/**
 * The outline of all points above 0.5 as a path on the canvas, holes included.
 *
 * @param tolerance how far the path may be off the outline, in units of the canvas
 * @param least smaller pieces and holes are left out, in square px
 */
internal fun Plane.traced(tolerance: Double, least: Double): String {
    val out = PathWriter()
    val unit = CANVAS / width.toDouble()
    for (loop in loops(this)) {
        if (area(loop) >= least) CurveFit(resampled(loop.map { Point(it.x * unit, it.y * unit) }), tolerance).writeTo(out)
    }
    return out.toString()
}

/**
 * Lines along which the plane is 0.5, exact between the points. What is above lies to the right of
 * the way, so that holes run the other way round.
 */
private fun loops(plane: Plane): List<List<Point>> {
    val width = plane.width + 2
    fun value(x: Int, y: Int) = if (x in 1..plane.width && y in 1..plane.height) plane[x - 1, y - 1] else 0f

    // Edges between two points beside each other (even numbers) or below each other (odd ones):
    // over which other one the line goes on
    val next = IntArray(2 * width * (plane.height + 2)) { -1 }
    for (y in 0..plane.height) for (x in 0..plane.width) {
        val a = value(x, y)
        val b = value(x + 1, y)
        val c = value(x + 1, y + 1)
        val d = value(x, y + 1)
        val form = (if (a > 0.5f) 1 else 0) + (if (b > 0.5f) 2 else 0) + (if (c > 0.5f) 4 else 0) + (if (d > 0.5f) 8 else 0)
        if (form == 0 || form == 15) continue
        val top = 2 * (y * width + x)
        val left = top + 1
        val bottom = top + 2 * width
        val right = left + 2
        val joined = a + b + c + d > 2
        when (form) {
            1 -> next[top] = left
            2 -> next[right] = top
            3 -> next[right] = left
            4 -> next[bottom] = right
            5 -> if (joined) { next[top] = right; next[bottom] = left } else { next[top] = left; next[bottom] = right }
            6 -> next[bottom] = top
            7 -> next[bottom] = left
            8 -> next[left] = bottom
            9 -> next[top] = bottom
            10 -> if (joined) { next[left] = top; next[right] = bottom } else { next[right] = top; next[left] = bottom }
            11 -> next[right] = bottom
            12 -> next[left] = right
            13 -> next[top] = right
            14 -> next[left] = top
        }
    }
    fun place(edge: Int): Point {
        val x = edge / 2 % width
        val y = edge / 2 / width
        val from = value(x, y)
        val down = edge % 2 == 1
        val to = if (down) value(x, y + 1) else value(x + 1, y)
        val share = ((0.5f - from) / (to - from)).toDouble()
        // The middle of the first point of the plane is at 0.5, and here it has the number 1
        return Point(x - 0.5 + if (down) 0.0 else share, y - 0.5 + if (down) share else 0.0)
    }

    val out = ArrayList<List<Point>>()
    for (start in next.indices) {
        if (next[start] < 0) continue
        val loop = ArrayList<Point>()
        var edge = start
        while (next[edge] >= 0) {
            loop += place(edge)
            edge = next[edge].also { next[edge] = -1 }
        }
        out += loop
    }
    return out
}

/** The same closed line with points at even distances of about one step. */
private fun resampled(loop: List<Point>): List<Point> {
    val lengths = DoubleArray(loop.size + 1)
    for (i in loop.indices) lengths[i + 1] = lengths[i] + loop[i].to(loop[(i + 1) % loop.size])
    val count = max(8, (lengths.last() / STEP).roundToInt())
    var i = 0
    return List(count) {
        val at = lengths.last() * it / count
        while (lengths[i + 1] < at) i++
        val share = if (lengths[i + 1] > lengths[i]) (at - lengths[i]) / (lengths[i + 1] - lengths[i]) else 0.0
        val a = loop[i]
        val b = loop[(i + 1) % loop.size]
        Point(a.x + (b.x - a.x) * share, a.y + (b.y - a.y) * share)
    }
}

/** Units between two points. */
private const val STEP = 2.0

/** Over how many points to each side a direction is measured. */
private const val WINDOW = 4

/**
 * Curves through the points of a closed line: the method that Philip J. Schneider described in
 * "An Algorithm for Automatically Fitting Digitized Curves" (Graphics Gems, 1990).
 */
private class CurveFit(private val loop: List<Point>, private val tolerance: Double) {

    private val size = loop.size

    private fun point(i: Int) = loop[i.mod(size)]

    private fun direction(from: Point, to: Point): Point {
        val length = max(from.to(to), 1e-9)
        return Point((to.x - from.x) / length, (to.y - from.y) / length)
    }

    /** From the end of the last piece to [d]: a curve with the handles [b] and [c], or a line without them. */
    private class Piece(val b: Point?, val c: Point?, val d: Point)

    private val pieces = ArrayList<Piece>()

    fun writeTo(out: PathWriter) {
        val corners = corners()
        val start = corners.firstOrNull() ?: 0
        pieces.clear()
        if (corners.isEmpty()) {
            // Round everywhere: the end has to go on where the start began
            val way = direction(point(-WINDOW / 2), point(WINDOW / 2))
            fit(0, size, way, Point(-way.x, -way.y))
        } else for ((i, from) in corners.withIndex()) {
            val to = if (i == corners.lastIndex) corners[0] + size else corners[i + 1]
            val near = minOf(WINDOW, to - from)
            fit(from, to, direction(point(from), point(from + near)), direction(point(to), point(to - near)))
        }
        write(out, point(start))
    }

    private fun write(out: PathWriter, start: Point) {
        out.move(start.x, start.y)
        var at = start
        var i = 0
        while (i < pieces.size) {
            val piece = pieces[i]
            var last = i
            if (piece.b == null || piece.c == null) {
                // Lines that go on in the same direction are one line
                while (last + 1 < pieces.size && pieces[last + 1].b == null && (i..last).all { pieces[it].d.near(at, pieces[last + 1].d) }) last++
                // The last one is drawn by closing the path
                if (last < pieces.lastIndex || pieces[last].d.to(start) > 1) out.line(pieces[last].d.x, pieces[last].d.y)
            } else out.cubic(piece.b.x, piece.b.y, piece.c.x, piece.c.y, piece.d.x, piece.d.y)
            at = pieces[last].d
            i = last + 1
        }
        out.close()
    }

    /** Whether a point lies on the line from [a] to [b]. */
    private fun Point.near(a: Point, b: Point): Boolean {
        val length = a.to(b)
        if (length < 1e-6) return false
        return abs((b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)) / length < STRAIGHT && to(a) <= length + STRAIGHT && to(b) <= length + STRAIGHT
    }

    /** Points at which the line turns sharply. */
    private fun corners(): List<Int> {
        if (size < 4 * WINDOW) return emptyList()
        val turns = DoubleArray(size) {
            val before = direction(point(it - WINDOW), point(it))
            val after = direction(point(it), point(it + WINDOW))
            abs(atan2(before.x * after.y - before.y * after.x, before.x * after.x + before.y * after.y))
        }
        return turns.indices.filter { i ->
            turns[i] > SHARP && (1..WINDOW).all { turns[i] >= turns[(i + it) % size] && turns[i] > turns[(i - it).mod(size)] }
        }
    }

    /** Finds curves for the points [from] to [to]. The directions at both ends point into the line. */
    private fun fit(from: Int, to: Int, start: Point, end: Point) {
        val a = point(from)
        val b = point(to)
        if ((from + 1 until to).all { point(it).near(a, b) }) {
            pieces += Piece(null, null, b)
            return
        }
        if (to - from < 3) {
            val third = a.to(b) / 3
            pieces += Piece(Point(a.x + start.x * third, a.y + start.y * third), Point(b.x + end.x * third, b.y + end.y * third), b)
            return
        }
        val places = DoubleArray(to - from + 1)
        for (i in 1 until places.size) places[i] = places[i - 1] + point(from + i - 1).to(point(from + i))
        for (i in places.indices) places[i] /= max(places.last(), 1e-9).let { if (i == places.lastIndex) max(places[i], 1e-9) else it }
        var worst = from
        for (round in 0 until 5) {
            val curve = curve(from, to, places, start, end)
            var most = 0.0
            for (i in 1 until places.size - 1) {
                val away = curve.at(places[i]).to(point(from + i))
                if (away > most) {
                    most = away
                    worst = from + i
                }
            }
            if (most <= tolerance) {
                pieces += Piece(curve.b, curve.c, b)
                return
            }
            if (most > 4 * tolerance) break
            for (i in 1 until places.size - 1) places[i] = curve.nearer(places[i], point(from + i))
        }
        worst = worst.coerceIn(from + 1, to - 1)
        val near = minOf(WINDOW / 2, worst - from, to - worst).coerceAtLeast(1)
        val way = direction(point(worst - near), point(worst + near))
        fit(from, worst, start, Point(-way.x, -way.y))
        fit(worst, to, way, end)
    }

    private class Curve(val a: Point, val b: Point, val c: Point, val d: Point) {

        fun at(t: Double): Point {
            val s = 1 - t
            val p = s * s * s
            val q = 3 * s * s * t
            val r = 3 * s * t * t
            val u = t * t * t
            return Point(p * a.x + q * b.x + r * c.x + u * d.x, p * a.y + q * b.y + r * c.y + u * d.y)
        }

        /** A step of Newton's method: a place on the curve that is nearer to [point] than the one at [t]. */
        fun nearer(t: Double, point: Point): Double {
            val s = 1 - t
            val at = at(t)
            fun slope(a: Double, b: Double, c: Double, d: Double) = 3 * (s * s * (b - a) + 2 * s * t * (c - b) + t * t * (d - c))
            fun bend(a: Double, b: Double, c: Double, d: Double) = 6 * (s * (c - 2 * b + a) + t * (d - 2 * c + b))
            val x1 = slope(a.x, b.x, c.x, d.x)
            val y1 = slope(a.y, b.y, c.y, d.y)
            val over = (at.x - point.x) * x1 + (at.y - point.y) * y1
            val under = x1 * x1 + y1 * y1 + (at.x - point.x) * bend(a.x, b.x, c.x, d.x) + (at.y - point.y) * bend(a.y, b.y, c.y, d.y)
            return if (abs(under) < 1e-12) t else (t - over / under).coerceIn(0.0, 1.0)
        }
    }

    /** The curve with these directions at its ends that comes nearest to the points. */
    private fun curve(from: Int, to: Int, places: DoubleArray, start: Point, end: Point): Curve {
        val a = point(from)
        val d = point(to)
        var c00 = 0.0
        var c01 = 0.0
        var c11 = 0.0
        var x0 = 0.0
        var x1 = 0.0
        for (i in places.indices) {
            val t = places[i]
            val s = 1 - t
            val one = 3 * s * s * t
            val two = 3 * s * t * t
            c00 += one * one
            c01 += one * two * (start.x * end.x + start.y * end.y)
            c11 += two * two
            val p = point(from + i)
            val restX = p.x - a.x * (s * s * s + one) - d.x * (two + t * t * t)
            val restY = p.y - a.y * (s * s * s + one) - d.y * (two + t * t * t)
            x0 += one * (restX * start.x + restY * start.y)
            x1 += two * (restX * end.x + restY * end.y)
        }
        val determinant = c00 * c11 - c01 * c01
        val length = a.to(d)
        var one = if (abs(determinant) < 1e-12) 0.0 else (x0 * c11 - x1 * c01) / determinant
        var two = if (abs(determinant) < 1e-12) 0.0 else (c00 * x1 - c01 * x0) / determinant
        if (one < 1e-6 * length || two < 1e-6 * length || one.isNaN() || two.isNaN()) {
            one = length / 3
            two = length / 3
        }
        return Curve(a, Point(a.x + start.x * one, a.y + start.y * one), Point(d.x + end.x * two, d.y + end.y * two), d)
    }

    private companion object {
        /** About 40 degrees. */
        const val SHARP = 0.7

        /** Units that a line may be off. */
        const val STRAIGHT = 0.4
    }
}

/** The logo drawn out endlessly to the bottom right, as far as the shadow can be seen. */
internal fun Plane.longShadow(): Plane {
    val out = Plane(width, height, data.copyOf())
    for (y in 1 until height) for (x in 1 until width) {
        val before = out.data[(y - 1) * width + x - 1]
        if (before > out.data[y * width + x]) out.data[y * width + x] = before
    }
    val px = width / UNIT
    for (y in 0 until height) for (x in 0 until width) {
        val away = length(x + 0.5 - width / 2.0, y + 0.5 - height / 2.0)
        // A touch wider than the circle, so that no line of the ground shows at the rim
        val inside = ((CIRCLE + 0.3) * px - away + 0.5).coerceIn(0.0, 1.0)
        val before = ((SHADOW_END * px - (x + y + 1)) / sqrt(2.0) + 0.5).coerceIn(0.0, 1.0)
        out.data[y * width + x] *= (inside * before).toFloat()
    }
    return out
}

/** x + y at which the shadow has faded out, on the 208 canvas. */
private const val SHADOW_END = 301.5
