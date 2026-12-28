package red.elevated.sundial.engine

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

internal const val MIDDLE = 1040.0

/** Radius of the standard circle. */
internal const val RADIUS = 882.0

/** An adaptive icon is 108 dp wide, and 72 dp of it are as large as the standard circle. */
internal const val ADAPTIVE = 2 * RADIUS * 108 / 72

/** Between the middle of a curve's end and the handle for a quarter of a circle. */
private const val QUARTER = 0.5522847

/**
 * The outline of the icons.
 *
 * Shapes with corners are a little smaller than the box around the circle, so that all of them look
 * about equally large. Drawing begins at the top and goes clockwise.
 */
internal class Outline(style: Style) {

    /** The shape around (0, 0) at the standard size. */
    private val points: Points = when (style.shape) {
        Shape.CIRCLE -> square(RADIUS, 1.0)
        Shape.SQUIRCLE -> squircle(840.0)
        Shape.ROUNDED -> square(mix(772.0, RADIUS, (style.corner / 100.0).pow(1.6)), style.corner / 100.0)
        Shape.SQUARE -> square(772.0, 0.0)
        Shape.CUT_CORNERS -> polygon(cut(790.0, 0.62 * style.corner / 100), 26.0)
        Shape.HEXAGON -> polygon(regular(6, 950.0, 0.0), 110.0)
        Shape.OCTAGON -> polygon(regular(8, 925.0, PI / 8), 70.0)
        Shape.DIAMOND -> polygon(regular(4, 1130.0, 0.0), 300.0)
        Shape.DROP -> corners(RADIUS - 14, 1.0, 1.0, 0.16, 1.0)
        Shape.LEAF -> corners(RADIUS - 34, 0.16, 1.0, 0.16, 1.0)
        Shape.FLOWER -> petals(8, 640.0, 285.0)
        Shape.COOKIE -> waves(12, 872.0, 0.035)
        // Reaches beyond everything the launcher can show
        Shape.LAUNCHER -> square(ADAPTIVE / 2, 0.0)
    }

    val adaptive = style.shape == Shape.LAUNCHER

    /** Shapes with long corners cannot get as large as a circle: nothing may leave the canvas. */
    val scale = if (adaptive) 1.0 else min(style.size / 100.0, (MIDDLE - 2) / points.most(::hypot))

    /** The path on the canvas, [share] of the size of the shape. */
    fun path(share: Double = 1.0): String {
        val k = scale * share
        return points.path { x, y -> MIDDLE + x * k to MIDDLE + y * k }
    }

    /** What the launcher will show about, for the preview of an adaptive icon. */
    val clip: String =
        if (adaptive) square(RADIUS, 1.0).path { x, y -> MIDDLE + x to MIDDLE + y } else path()

    /** How far the shape goes from the middle in the direction of [angle] (radians). */
    fun reach(angle: Double): Double {
        if (adaptive) return RADIUS
        val dx = cos(angle)
        val dy = sin(angle)
        return scale * points.most { x, y -> x * dx + y * dy }
    }

    /** Radius around the middle that is inside of the shape on all sides, whatever the launcher cuts. */
    val inside: Double = if (adaptive) RADIUS * 33 / 36 else -scale * points.most { x, y -> -hypot(x, y) }

    /**
     * Where the line through (x, y) in the direction (dx, dy) leaves the shape, on the canvas. The
     * point can be inside or beyond that place.
     */
    fun rim(x: Double, y: Double, dx: Double, dy: Double): Pair<Double, Double> {
        var way: Double? = null
        var before: Pair<Double, Double>? = null
        points.each { rimX, rimY ->
            // Seen along the line: how far, and how far beside it
            val along = (MIDDLE + rimX * scale - x) * dx + (MIDDLE + rimY * scale - y) * dy
            val beside = (MIDDLE + rimY * scale - y) * dx - (MIDDLE + rimX * scale - x) * dy
            before?.let { (alongBefore, besideBefore) ->
                if ((beside > 0) != (besideBefore > 0)) {
                    val cross = mix(alongBefore, along, besideBefore / (besideBefore - beside))
                    way = max(way ?: cross, cross)
                }
            }
            before = along to beside
        }
        return (way ?: 0.0).let { x + dx * it to y + dy * it }
    }
}

/** Curves one after the other: the start, then three points for each curve (or line). */
private class Points {
    private val x = ArrayList<Double>()
    private val y = ArrayList<Double>()

    fun start(x0: Double, y0: Double) {
        x += x0
        y += y0
    }

    fun line(toX: Double, toY: Double) {
        val fromX = x.last()
        val fromY = y.last()
        if (hypot(toX - fromX, toY - fromY) < 0.5) return
        curve(
            mix(fromX, toX, 1 / 3.0), mix(fromY, toY, 1 / 3.0),
            mix(fromX, toX, 2 / 3.0), mix(fromY, toY, 2 / 3.0),
            toX, toY,
        )
    }

    fun end() = line(x.first(), y.first())

    fun curve(x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) {
        x += listOf(x1, x2, x3)
        y += listOf(y1, y2, y3)
    }

    fun path(place: (Double, Double) -> Pair<Double, Double>): String {
        val out = PathWriter()
        val at = x.indices.map { place(x[it], y[it]) }
        out.move(at[0].first, at[0].second)
        for (i in 1 until at.size step 3) {
            val (a, b, c) = at.subList(i, i + 3)
            out.cubic(a.first, a.second, b.first, b.second, c.first, c.second)
        }
        return out.close().toString()
    }

    fun most(value: (Double, Double) -> Double): Double {
        var most = Double.NEGATIVE_INFINITY
        each { x, y -> most = max(most, value(x, y)) }
        return most
    }

    /** Places all along the outline, once around. */
    inline fun each(action: (Double, Double) -> Unit) {
        for (i in 0 until x.size - 1 step 3) {
            for (step in 0 until 8) {
                val t = step / 8.0
                val u = 1 - t
                val a = u * u * u
                val b = 3 * u * u * t
                val c = 3 * u * t * t
                val d = t * t * t
                action(a * x[i] + b * x[i + 1] + c * x[i + 2] + d * x[i + 3], a * y[i] + b * y[i + 1] + c * y[i + 2] + d * y[i + 3])
            }
        }
        action(x[0], y[0])
    }
}

/** A square with round corners. [round] is the share of the side that is round, 1 for a circle. */
private fun square(half: Double, round: Double) = corners(half, round, round, round, round)

/** The same with another share for each corner, from the top left on clockwise. */
private fun corners(half: Double, topLeft: Double, topRight: Double, bottomRight: Double, bottomLeft: Double) = Points().apply {
    val h = QUARTER
    val a = half * topRight
    val b = half * bottomRight
    val c = half * bottomLeft
    val d = half * topLeft
    start(0.0, -half)
    line(half - a, -half)
    if (a > 0) curve(half - a + a * h, -half, half, -half + a - a * h, half, -half + a)
    line(half, half - b)
    if (b > 0) curve(half, half - b + b * h, half - b + b * h, half, half - b, half)
    line(-half + c, half)
    if (c > 0) curve(-half + c - c * h, half, -half, half - c + c * h, -half, half - c)
    line(-half, -half + d)
    if (d > 0) curve(-half, -half + d - d * h, -half + d - d * h, -half, -half + d, -half)
    end()
}

/** Between a circle and a square, without a place where the round part begins. */
private fun squircle(half: Double) = Points().apply {
    val k = half * 0.909
    start(0.0, -half)
    curve(k, -half, half, -k, half, 0.0)
    curve(half, k, k, half, 0.0, half)
    curve(-k, half, -half, k, -half, 0.0)
    curve(-half, -k, -k, -half, 0.0, -half)
}

/** Corners of a shape with [n] equal sides. The first corner is at the top, turned by [turn]. */
private fun regular(n: Int, radius: Double, turn: Double) = List(n) {
    val angle = 2 * PI * it / n + turn
    radius * sin(angle) to -radius * cos(angle)
}

private fun cut(half: Double, share: Double): List<Pair<Double, Double>> {
    val c = half * max(share, 0.04)
    return listOf(
        half - c to -half, half to -half + c, half to half - c, half - c to half,
        -half + c to half, -half to half - c, -half to -half + c, -half + c to -half,
    )
}

/** Straight sides between [corners], which are rounded with [radius] as far as there is room. */
private fun polygon(corners: List<Pair<Double, Double>>, radius: Double) = Points().apply {
    val n = corners.size
    fun at(i: Int) = corners[i.mod(n)]
    for (i in 0 until n) {
        val (x, y) = at(i)
        val (x0, y0) = at(i - 1)
        val (x1, y1) = at(i + 1)
        val before = hypot(x0 - x, y0 - y)
        val after = hypot(x1 - x, y1 - y)
        val half = acos(((x0 - x) * (x1 - x) + (y0 - y) * (y1 - y)) / (before * after)) / 2
        // From the corner to where the round part begins
        val cut = min(radius / tan(half), min(before, after) * 0.48)
        val handle = cut - 4 / 3.0 * tan((PI / 2 - half) / 2) * cut * tan(half)
        val fromX = mix(x, x0, cut / before)
        val fromY = mix(y, y0, cut / before)
        if (i == 0) start(fromX, fromY) else line(fromX, fromY)
        curve(
            mix(x, x0, handle / before), mix(y, y0, handle / before),
            mix(x, x1, handle / after), mix(y, y1, handle / after),
            mix(x, x1, cut / after), mix(y, y1, cut / after),
        )
    }
    end()
}

/** [n] round petals of [radius], [far] from the middle. */
private fun petals(n: Int, far: Double, radius: Double) = Points().apply {
    val half = PI / n
    // Where two petals meet, as an angle seen from the middle of a petal
    val meet = far * cos(half) + sqrt(radius * radius - (far * sin(half)).pow(2))
    val open = atan2(meet * sin(half), meet * cos(half) - far)
    val steps = 4
    val h = 4 / 3.0 * tan(open / steps / 2) * radius
    for (petal in 0 until n) {
        val middle = 2 * PI * petal / n
        val x = far * sin(middle)
        val y = -far * cos(middle)
        fun angle(step: Int) = middle - open + 2 * open * step / steps
        if (petal == 0) start(x + radius * sin(angle(0)), y - radius * cos(angle(0)))
        for (step in 0 until steps) {
            val a = angle(step)
            val b = angle(step + 1)
            curve(
                x + radius * sin(a) + h * cos(a), y - radius * cos(a) + h * sin(a),
                x + radius * sin(b) - h * cos(b), y - radius * cos(b) - h * sin(b),
                x + radius * sin(b), y - radius * cos(b),
            )
        }
    }
    end()
}

/** A circle whose radius goes up and down [n] times by [depth]. */
private fun waves(n: Int, radius: Double, depth: Double) = Points().apply {
    val steps = n * 4
    // A wave at the top, so that the shape stands straight
    fun r(t: Double) = radius * (1 + depth * cos(n * t))
    fun slope(t: Double) = -radius * depth * n * sin(n * t)
    fun x(t: Double) = r(t) * sin(t)
    fun y(t: Double) = -r(t) * cos(t)
    fun dx(t: Double) = slope(t) * sin(t) + r(t) * cos(t)
    fun dy(t: Double) = -slope(t) * cos(t) + r(t) * sin(t)
    val h = 2 * PI / steps / 3
    start(x(0.0), y(0.0))
    for (i in 0 until steps) {
        val a = 2 * PI * i / steps
        val b = 2 * PI * (i + 1) / steps
        curve(x(a) + dx(a) * h, y(a) + dy(a) * h, x(b) - dx(b) * h, y(b) - dy(b) * h, x(b), y(b))
    }
}
