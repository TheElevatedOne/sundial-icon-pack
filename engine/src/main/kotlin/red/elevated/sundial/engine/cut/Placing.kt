package red.elevated.sundial.engine.cut

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Root of the area that a logo spans (its hull), on the 208 canvas. */
private const val OPTICAL = 80.0

/**
 * How much of its box a logo has to span for that. A triangle spans half of it: its corners reach far
 * out, and with the same area it looks much larger than a circle. So it gets smaller by as much as is
 * missing.
 */
private const val FULL = 0.76

/** But never wider or higher than this. */
private const val LONGEST = 111.0

/** And never further from the middle. */
private const val FARTHEST = 74.0

/** Optical sizes at which a logo that runs out of its icon does the same here. */
private val AT_RIM = 60.0..135.0

/** How far off its visual middle a logo may be in the real icon and still count as centerd. */
private const val CENTRED = 4.5

/** A logo at its place in the pack. [scale]: px of the canvas for each px of the real icon. */
internal class Placed(val logo: Plane, val scale: Double, val off: Double, val atRim: Boolean, val lost: Double)

/**
 * Gives a logo the same optical size as all others and centres it by eye, not by its outline.
 *
 * @param middle middle of the real icon in [mask]. If the logo is visually centred there, it keeps
 * exactly that place: designers centre by eye, a flap at one side does not move a round logo.
 * Otherwise it is centred here
 * @param side how wide the real icon is in [mask]
 * @param open the logo runs out of the real icon, like the f of Facebook. It does the same here if
 * its size fits in with the others and no letters are cut off
 */
internal fun place(mask: Plane, middle: Point, side: Double, open: Boolean): Placed {
    val whole = mask.bits { it > 0.5f }
    val all = whole.box() ?: return Placed(Plane(MASTER, MASTER), 1.0, 0.0, false, 0.0)
    val solid = whole.withoutSmallText(LONGEST / all.longest).core()
    var source = mask
    if (solid !== whole) {
        val near = solid.grown(2)
        source = Plane(mask.width, mask.height, FloatArray(mask.data.size) { if (near.on[it]) mask.data[it] else 0f })
    }
    val box = solid.box() ?: all
    val hull = hull(solid.outerEdge())
    val spanned = sqrt(max(area(hull), 1.0))
    val points = hull.map { it + 0.5 }
    var size = min(OPTICAL * pointed(hull) / spanned, LONGEST / box.longest)
    val natural = 2 * CIRCLE / side
    val atRim = open && spanned * natural in AT_RIM && !solid.cutByCircle(middle, CIRCLE / natural)
    val (eye, candidates) = middles(solid, box)
    val off = distance(middle, hull(candidates)) * size
    var centre = if (atRim || off <= CENTRED) middle else eye
    if (atRim) {
        size = natural
    } else {
        fun reach() = points.maxOf { it.to(centre) }
        if (FARTHEST / reach() < 0.9 * size) {
            // A long part at one side: a little nearer to the middle of the outline, so that the logo does not get small
            for (step in 1..10) {
                centre = Point(centre.x + (box.middleX - centre.x) * step / 10, centre.y + (box.middleY - centre.y) * step / 10)
                if (FARTHEST / reach() >= 0.9 * size) break
            }
        }
        size = min(size, FARTHEST / reach())
    }

    val k = MASTER / UNIT * size
    if (k < 1) source = source.blur(0.4 / k)
    // The points of a plane lie in the middle of its squares
    val drawn = source.moved(k, MASTER / 2 - centre.x * k + (k - 1) / 2, MASTER / 2 - centre.y * k + (k - 1) / 2, MASTER, MASTER, cubic = k > 1)
    val (logo, lost) = redrawn(drawn.map { it.coerceIn(0f, 1f) })
    if (!atRim) return Placed(logo, k, off, false, lost)
    return Placed(Plane(MASTER, MASTER, FloatArray(logo.data.size) { logo.data[it] * circle(it) }), k, off, true, lost)
}

/** 1 for round and square logos, less for those with far corners, such as a triangle (0.75: as wide as a circle). */
private fun pointed(hull: List<Point>): Double {
    val wide = hull.maxOf { it.x } - hull.minOf { it.x } + 1
    val high = hull.maxOf { it.y } - hull.minOf { it.y } + 1
    val tightest = hull.indices.minOf { i ->
        val a = hull[i]
        val b = hull[(i + 1) % hull.size]
        val long = length(b.x - a.x, b.y - a.y)
        val x = if (long > 0) (b.x - a.x) / long else 1.0
        val y = if (long > 0) (b.y - a.y) / long else 0.0
        val along = hull.map { it.x * x + it.y * y }
        val across = hull.map { it.y * x - it.x * y }
        (along.max() - along.min()) * (across.max() - across.min())
    }
    // The upright box and the tightest one: a long logo that lies askew is not a pointed one
    return (sqrt(area(hull) / (wide * high) * area(hull) / max(tightest, 1.0)) / FULL).coerceIn(0.75, 1.0)
}

/** Whether a circle would cut something off a word or another logo of several parts. Icons in the stores are square. */
private fun Bits.cutByCircle(middle: Point, radius: Double): Boolean {
    val pieces = pieces(diagonal = true)
    val total = pieces.area.sum()
    val parts = (1 until pieces.count).filter { pieces.area[it] > 0.02 * total }
    if (parts.size < 4) return false
    val gone = IntArray(pieces.count)
    for (i in on.indices) {
        if (on[i] && length(i % width + 0.5 - middle.x, i / width + 0.5 - middle.y) > radius) gone[pieces.number[i]]++
    }
    return parts.maxOf { gone[it] / pieces.area[it].toDouble() } >= if (parts.size >= 6) 0.02 else 0.045
}

/** How much of a point of the canvas lies in the circle. */
private fun circle(i: Int): Float {
    val away = length(i % MASTER + 0.5 - MASTER / 2, i / MASTER + 0.5 - MASTER / 2)
    return (CIRCLE * MASTER / UNIT - away + 0.5).toFloat().coerceIn(0f, 1f)
}

/** The logo without tiny pieces that lie far off and would make it look small and out of the middle. */
private fun Bits.core(): Bits {
    val size = box()?.longest ?: return this
    // Letters of a word and parts of a sign belong together
    val groups = grownRound(max(3, Math.rint(0.05 * size).toInt()) or 1).pieces(diagonal = true)
    if (groups.count < 3) return this
    val area = IntArray(groups.count)
    for (i in on.indices) if (on[i]) area[groups.number[i]]++
    val total = area.sum()
    val big = (1 until groups.count).filter { area[it] >= 0.03 * total }
    if (big.isEmpty() || big.size == groups.count - 1) return this
    val left = big.minOf { groups.box[it].left }
    val top = big.minOf { groups.box[it].top }
    val right = big.maxOf { groups.box[it].right }
    val bottom = big.maxOf { groups.box[it].bottom }
    val room = 0.16 * max(right - left, bottom - top)
    val drop = BooleanArray(groups.count) {
        val x = groups.box[it].middleX
        val y = groups.box[it].middleY
        it > 0 && it !in big && area[it] < 0.012 * total && (x < left - room || x > right + room || y < top - room || y > bottom + room)
    }
    return if (drop.none { it }) this else map { on[it] && !drop[groups.number[it]] }
}

/**
 * The point around which a weight lies evenly.
 *
 * Weight counts less the further out it is, so a thin flap, an antenna or a tail hardly moves the
 * point: about what the program visual-center of javierbyte does.
 */
private fun weightMiddle(weight: Plane): Point {
    val points = weight.data.indices.filter { weight.data[it] > 0 }
    val x = DoubleArray(points.size) { points[it] % weight.width + 0.5 }
    val y = DoubleArray(points.size) { points[it] / weight.width + 0.5 }
    val w = DoubleArray(points.size) { weight.data[points[it]].toDouble() }
    val far = 1.25 * length(weight.width.toDouble(), weight.height.toDouble())
    val total = w.sum()
    var middle = Point(x.indices.sumOf { x[it] * w[it] } / total, y.indices.sumOf { y[it] * w[it] } / total)
    repeat(40) {
        var sum = 0.0
        var sumX = 0.0
        var sumY = 0.0
        for (i in w.indices) {
            val d = max(length(x[i] - middle.x, y[i] - middle.y), 0.7)
            val pull = w[i] / (d * sqrt(max(1 - d / far, 0.05)))
            sum += pull
            sumX += pull * x[i]
            sumY += pull * y[i]
        }
        val next = Point(sumX / sum, sumY / sum)
        val moved = next.to(middle)
        middle = next
        if (moved < 0.01) return middle
    }
    return middle
}

/**
 * Where the eye sees the middle of a logo, and all points that can pass for it.
 *
 * There is no one rule for it. A triangle is centerd by its weight, an open ring by its circle, a
 * word by its outline, a sign with a small mark beside it by the sign.
 */
private fun middles(solid: Bits, box: Box): Pair<Point, List<Point>> {
    val part = solid.part(box)
    val small = part.plane().shrunk(96.0 / box.longest)
    val longest = max(small.width, small.height)
    val clear = small.bits { it > 0.4f }
    // A closed outline, also one with a small opening, is seen as an area
    val room = longest / 4
    val reach = max(3, Math.rint(0.17 * longest).toInt()) or 1
    val closed = clear.part(-room, -room, small.width + 2 * room, small.height + 2 * room).closed(reach).filled().part(room, room, small.width, small.height)
    val heavy = weightMiddle(Plane(small.width, small.height, FloatArray(small.data.size) { (small.data[it] + if (closed.on[it]) 1f else 0f) / 2 }))
    val centre = Point(small.width / 2.0, small.height / 2.0)
    var seen = Point(centre.x * 0.35 + heavy.x * 0.65, centre.y * 0.35 + heavy.y * 0.65)
    val points = arrayListOf(centre, heavy)

    val edge = clear.outerEdge()
    if (edge.isNotEmpty()) {
        val hull = hull(edge)
        points += circleAround(hull) + 0.5
        centre(hull)?.let { points += it + 0.5 }
        // The main piece, when the rest is only something small beside it
        val pieces = closed.map { closed.on[it] && small.data[it] > 0.1f }.pieces(diagonal = true)
        if (pieces.count > 2) {
            val main = (1 until pieces.count).maxBy { pieces.area[it] }
            val piece = closed.map { pieces.number[it] == main }.filled()
            if (piece.count() > 0.6 * closed.count()) {
                points += Point(pieces.box[main].middleX, pieces.box[main].middleY)
                points += weightMiddle(piece.plane())
            }
        }
        val round = roundPart(edge)
        if (round != null && round.share >= 0.4) {
            // A round sign is centerd by its circle, whatever sticks out of it or is missing in it
            points += round.middle + 0.5
            val filled = closed.on.indices.filter { closed.on[it] }
            val inside = filled.count { length(it % small.width - round.middle.x, it / small.width - round.middle.y) < 1.05 * round.radius }
            if (round.radius > 0.34 * longest && round.drawn >= 0.6 && inside > 0.85 * filled.size) seen = round.middle + 0.5
        }
    }
    fun back(p: Point) = Point(p.x * box.width / small.width + box.left, p.y * box.height / small.height + box.top)
    return back(seen) to points.map(::back)
}
