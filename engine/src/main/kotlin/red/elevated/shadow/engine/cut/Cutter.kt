package red.elevated.shadow.engine.cut

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import red.elevated.shadow.engine.Picture

/** px of a finished logo, the whole canvas. */
internal const val MASTER = 1024

/** The canvas that the measures of the pack belong to, and the circle on it. */
internal const val UNIT = 208.0
internal const val CIRCLE = 88.2

/** Why a cut-out may not be good. */
internal enum class Doubt {
    EMPTY, NO_LOGO, TOO_MANY_AREAS, FRAYED, MANY_PIECES, PICTURE, CUT_OFF, TOO_THIN, TOO_FULL, PLAIN_PLATE, TINY,
}

/** What a cut-out was like. From these numbers [quality] tells how good it probably is. */
internal class Measures {
    var areas = 0
    var outline = 0.0
    var pieces = 0
    var busy = 0.0
    var thick = 0.0
    var share = 0.0
    var lost = 0.0
    var off = 0.0
    var scale = 0.0
    var plates = 0
    var atRim = false
    var matted = false
    var gaps = false
    var free = false
}

/**
 * The logo of an icon.
 *
 * @param logo share of white of each point of the canvas, or null if there is none
 */
internal class Cut(val logo: Plane?, val colours: IconColours, val doubts: Set<Doubt>, val measures: Measures)

/**
 * Turns the icon of an app into a white logo and the colours for the circle behind it.
 *
 * 1. The picture is divided into areas between which the colour jumps.
 * 2. What touches the rim is ground. A plain plate (disc, square with round corners) with something
 *    on it is ground too.
 * 3. Areas on the ground become white. Areas inside of a white one become holes, except when they
 *    touch the ground themselves: then a thin gap keeps the two apart.
 * 4. The logo is centred and gets the size that all logos in the pack have.
 *
 * This is tools/cutout.py, which made the icons of the pack. A change there belongs here too.
 */
internal fun cut(picture: Picture): Cut = Cutter(Photo.of(picture)).cut(logoToo = true)

/** Only the colours for the circle, in half of the time. */
internal fun coloursOf(picture: Picture): IconColours = Cutter(Photo.of(picture)).cut(logoToo = false).colours

private class Cutter(private val photo: Photo) {

    private val opaque = photo.opaque
    private val total = WORK * WORK
    private val measures = Measures()
    private val lab = photo.calm().lab()
    private val seeThrough = total - opaque.count() > 0.012 * total

    // Small numbers of points that do not count
    private val speck = total * 0.0004

    private lateinit var map: AreaMap
    private lateinit var ground: BooleanArray

    /** The icon itself: the picture, or the largest plate in it. */
    private var body = Bits(WORK, WORK).map { true }

    fun cut(logoToo: Boolean): Cut {
        if (opaque.count() < 0.02 * total) return Cut(null, IconColours.NEUTRAL, setOf(Doubt.EMPTY), measures)
        map = AreaMap(areas(lab, opaque, 2.6), lab, seeThrough).apply { join(speck, 7.0) }
        measures.areas = (1 until map.count).count { map.size[it] > total * 0.001 }

        ground = rim()
        val first = ground.copyOf()
        val under = plates()
        val seen = logoAreas(tone(under)) ?: return nothing(under)
        val white = white(seen).let { withoutOutlines(it, if (measures.free) null else tone(under)) ?: it }
        var on = map.part { white[it] } and opaque
        val gap = gaps(on, white)
        measures.gaps = gap.any()
        on = clean(on - gap)
        if (on.count() < total * 0.002) return nothing(under)

        val logo = (!map.part { ground[it] } and opaque).filled()
        val outermost = map.part { if (seeThrough) it == 0 else first[it] }
        val colours = IconColours.of(photo, outermost and opaque, map.part { ground[it] } and opaque - outermost, logo)
        if (!logoToo) return Cut(null, colours, emptySet(), measures)

        val soft = soft(on, gap)
        val doubts = rate(on)
        val placed = place(soft, on)
        rate(placed, on, doubts)
        return Cut(placed.logo, colours, doubts, measures)
    }

    private fun nothing(ground: FloatArray) = Cut(null, IconColours.flat(ground), setOf(Doubt.NO_LOGO), measures)

    /** The ground is what touches the rim. With see-through corners that is nothing, and the plate comes next. */
    private fun rim(): BooleanArray {
        val out = BooleanArray(map.count)
        if (seeThrough) {
            out[0] = true
            return out
        }
        val touching = IntArray(map.count)
        for (i in map.number.indices) {
            val x = i % WORK
            val y = i / WORK
            if (x < 3 || y < 3 || x >= WORK - 3 || y >= WORK - 3) touching[map.number[i]]++
        }
        // Logos may run over the rim, but the ground takes most of it
        for (area in out.indices) out[area] = touching[area] > 4 * WORK * 3 * 0.2
        val main = touching.indices.maxByOrNull { touching[it] } ?: 0
        if (out.none { it }) out[main] = true
        if (out.count { it } > 1) {
            val left = (1 until map.count).sumOf { if (!out[it] && map.size[it] > speck) map.size[it] else 0 }
            if (left < total * 0.03) {
                out.fill(false)
                out[main] = true
            }
        }
        return out
    }

    /** Plates below the logo become ground. Returns the colour of the last one. */
    private fun plates(): FloatArray {
        var colour = if (seeThrough) null else photo.median(map.part { ground[it] })
        for (round in 0 until 3) {
            val rest = !map.part { ground[it] }
            if (!rest.any()) break
            val united = rest.filled()
            val candidates = (1 until map.count).filter { !ground[it] }
            if (candidates.isEmpty() || !united.isPlate(if (colour != null) 0.2 else 0.12)) break
            val touching = DoubleArray(map.count)
            for ((a, b, length) in map.neighbours()) {
                if (ground[b] && !ground[a]) touching[a] += length
                if (ground[a] && !ground[b]) touching[b] += length
            }
            val around = candidates.sumOf { touching[it] }.let { if (it == 0.0) 1.0 else it }
            val plate = candidates.filter { touching[it] > 0.15 * around }
            if (plate.size !in 1..3 || plate.sumOf { touching[it] } < 0.75 * around) break
            val base = map.part { it in plate }
            // On the plate there has to be something with a clear colour of its own
            val other = BooleanArray(map.count) { area -> plate.all { map.mean[area].to(map.mean[it]) > 14 } }
            val inside = rest and map.part { it !in plate && other[it] }
            val share = inside.count() / united.count().toDouble()
            if (share < if (colour == null) 0.02 else 0.05) break
            if (colour != null && (base.count() < united.count() * 0.35 || isRing(united, inside.filled()))) break
            for (area in plate) ground[area] = true
            if (united.count() > total * 0.3) body = united
            val main = plate.maxBy { map.size[it] }
            colour = photo.median(map.part { it == main })
            measures.plates++
        }
        // A free shape on nothing: the shape is the logo
        measures.free = colour == null
        return colour ?: floatArrayOf(255f, 255f, 255f)
    }

    /** What stands on the ground. Decoration in nearly the same colour (patterns, hard shadows) becomes ground. */
    private fun logoAreas(under: Tone): List<Int>? {
        val contrast = DoubleArray(map.count) { if (ground[it]) 0.0 else map.mean[it].to(under) }
        val seen = (1 until map.count).filter { !ground[it] && map.size[it] > speck }
        if (seen.isEmpty()) return null
        val weighted = seen.flatMap { area -> List(max(map.size[area] / 100, 1)) { contrast[area].toFloat() } }
        val strongest = percentile(weighted.toFloatArray(), 90.0)
        for (area in seen) {
            val near = map.neighbours(area)
            val onGround = near.entries.sumOf { (other, length) -> if (ground[other]) length else 0.0 } / max(near.values.sum(), 1.0)
            val sameHue = map.mean[area].hueTo(under) < 14 + 0.25 * under.chroma
            val darker = map.mean[area].l < under.l
            if (contrast[area] < 9 || contrast[area] < 0.34 * strongest && onGround > 0.3 && sameHue && (darker || contrast[area] < 14)) {
                ground[area] = true
            }
        }
        return seen.filter { !ground[it] }.ifEmpty { null }
    }

    /** Which areas are white. The others are holes. */
    private fun white(seen: List<Int>): BooleanArray {
        val white = BooleanArray(map.count)
        val near = seen.associateWith { map.neighbours(it) }
        var open = seen.filter { area ->
            val around = near.getValue(area)
            val onGround = around.entries.sumOf { (other, length) -> if (ground[other]) length else 0.0 }
            white[area] = onGround / max(around.values.sum(), 1.0) > 0.12
            !white[area]
        }
        for (round in 0 until 8) {
            // From the outside to the inside: what lies in something white is a hole, if its colour differs
            val left = ArrayList<Int>()
            val waiting = open.toHashSet()
            for (area in open) {
                val main = near.getValue(area).filterKeys { it !in waiting }.maxByOrNull { it.value }?.key
                if (main == null) {
                    left += area
                    continue
                }
                val step = map.mean[area].to(map.mean[main])
                white[area] = if (step < 12) white[main] else !(white[main] && !ground[main])
            }
            if (left.isEmpty() || left.size == open.size) break
            open = left
        }
        return white
    }

    /**
     * Light shapes with a dark line around them, a white ghost with a black rim for example. The line
     * alone would be a thin, empty outline. So what it encloses becomes white, and the lines are gaps.
     *
     * @param under colour below the logo, null if there is nothing below it
     * @return the white areas, or null if there is no such shape
     */
    private fun withoutOutlines(white: BooleanArray, under: Tone?): BooleanArray? {
        val on = map.part { white[it] } and opaque
        val parts = on.pieces(diagonal = true)
        val united = on.filled().count()
        val out = white.copyOf()
        var found = false
        for (i in 1 until parts.count) {
            // What it encloses is never larger than its box: most parts are done with here
            val most = parts.box[i].width * parts.box[i].height
            if (most < 0.12 * united || parts.area[i] > 0.55 * most) continue
            val line = on.map { parts.number[it] == i }
            val whole = line.filled()
            val inside = whole and opaque - line
            val size = whole.count()
            val empty = inside.count()
            if (size < 0.12 * united || empty < 0.45 * size) continue
            val thick = line.depth()
            val width = 2 * median(line.on.indices.filter { line.on[it] && thick.highest(it) }.map { thick.data[it] }.toFloatArray())
            // Too wide for a line, or it has solid parts of its own
            if (width > 0.12 * sqrt(size.toDouble()) || line.on.indices.count { line.on[it] && thick.data[it] > width } > 0.02 * size) continue

            val members = map.areasIn(inside).filter { !white[it] }
            val body = members.filterTo(LinkedHashSet()) { under == null || map.mean[it].to(under) > 14 }
            for (area in members) if (area !in body) {
                // Its shaded side
                val main = map.neighbours(area).maxByOrNull { it.value }?.key ?: continue
                if (main in body && map.mean[area].to(map.mean[main]) < 16) body += area
            }
            if (inside.on.indices.count { inside.on[it] && map.number[it] in body } < 0.6 * empty) continue
            fun light(areas: Collection<Int>) = areas.sumOf { map.mean[it].l * map.size[it] } / areas.sumOf { map.size[it] }
            if (light(body) < light(map.areasIn(line)) + 12) continue
            for (area in map.areasIn(whole)) out[area] = false
            for (area in body) out[area] = true
            found = true
        }
        return out.takeIf { found }
    }

    /** Whether no point within two points of this one is higher. */
    private fun Plane.highest(i: Int): Boolean {
        val x = i % width
        val y = i / width
        for (row in max(y - 2, 0)..min(y + 2, height - 1)) for (column in max(x - 2, 0)..min(x + 2, width - 1)) {
            if (this[column, row] > data[i]) return false
        }
        return true
    }

    /** Between two white areas of different colours. */
    private fun gaps(on: Bits, white: BooleanArray): Bits {
        val gap = Bits(WORK, WORK)
        val reach = max(2.0, 0.017 * sqrt(on.count().toDouble()) * 1.3)
        for ((a, b, length) in map.neighbours()) {
            if (!white[a] || !white[b] || map.mean[a].to(map.mean[b]) <= 16 || length <= 6) continue
            if (min(map.size[a], map.size[b]) < total * 0.004) continue
            val small = if (map.size[a] < map.size[b]) a else b
            val other = if (small == a) b else a
            val away = map.part { it == other }.away()
            for (i in gap.on.indices) if (map.number[i] == small && away.data[i] <= reach) gap.on[i] = true
        }
        return gap
    }

    /** Without specks, pinholes, badges and what a plate with round corners leaves over in the corners of the picture. */
    private fun clean(logo: Bits): Bits {
        var on = logo
        val least = max(on.count() * 0.002, 16.0)
        val parts = on.pieces(diagonal = true)
        val drop = BooleanArray(parts.count)
        val corners = ArrayList<Int>()
        val cornered = IntArray(parts.count)
        for (i in on.on.indices) if (parts.number[i] > 0 && inCorner(i % WORK, i / WORK)) cornered[parts.number[i]]++
        for (i in 1 until parts.count) {
            val box = parts.box[i]
            if (parts.area[i] < least && !(parts.area[i] > 24 && box.height > 9)) drop[i] = true
            else if (min(min(box.left, box.top), min(WORK - box.right, WORK - box.bottom)) < 0.015 * WORK &&
                cornered[i] > 0.97 * parts.area[i]
            ) corners += i
        }
        if (corners.size in 1 until parts.count - 1) for (i in corners) drop[i] = true
        on = on.map { on.on[it] && !drop[parts.number[it]] }.withoutBadges(body)
        val holes = (!on).pieces(diagonal = false)
        return on.map { on.on[it] || holes.area[holes.number[it]] < least * 0.6 }
    }

    private fun inCorner(x: Int, y: Int): Boolean {
        val sideX = min(x, WORK - 1 - x) / WORK.toDouble()
        val sideY = min(y, WORK - 1 - y) / WORK.toDouble()
        return max(sideX, sideY) < 0.17 && min(sideX, sideY) < 0.13 || min(sideX, sideY) < 0.015
    }

    /** The logo with soft edges. */
    private fun soft(hard: Bits, gap: Bits): Plane {
        val sure = (hard and photo.solid).let { if (it.any()) it else hard }
        val colour = photo.median(hard)
        val tone = tone(colour)
        val spread = FloatArray(sure.count())
        var n = 0
        for (i in sure.on.indices) if (sure.on[i]) spread[n++] = tone(photo.colour(i)).to(tone).toFloat()
        val plain = percentile(spread, 88.0) < 9 && !gap.any()
        // With two colours only, the share of the logo's colour in each point keeps thin lines and round edges
        if (plain && !measures.free) matte(hard, colour)?.let { return it }
        if (plain && seeThrough && measures.free) {
            measures.matted = true
            return Plane(WORK, WORK, FloatArray(total) { if (hard.on[it]) photo.alpha.data[it] else 0f })
        }
        val scale = MASTER / WORK.toDouble()
        val big = hard.plane().moved(scale, (scale - 1) / 2, (scale - 1) / 2, MASTER, MASTER, cubic = true, edge = true)
        return big.blur(0.75 * scale).map { ((it - 0.5f) * 2.2f + 0.5f).coerceIn(0f, 1f) }
    }

    private fun matte(hard: Bits, colour: FloatArray): Plane? {
        val visible = map.part { ground[it] } and opaque
        if (visible.count() <= total * 0.05) return null
        val surface = Array(3) { Plane(WORK, WORK) }
        surface(visible, surface)
        val rest = FloatArray(visible.count())
        var n = 0
        for (i in 0 until total) if (visible.on[i]) {
            rest[n++] = (0..2).maxOf { abs(surface[it].data[i] - photo.channel(it).data[i]) }
        }
        if (percentile(rest, 90.0) >= 14) return null
        measures.matted = true
        // Only around the logo that was found, so that no decoration comes back
        val allowed = hard.grown(3)
        return Plane(WORK, WORK, FloatArray(total) { i ->
            if (!allowed.on[i] || !opaque.on[i]) return@FloatArray 0f
            var along = 0f
            var length = 0f
            for (c in 0..2) {
                val line = colour[c] - surface[c].data[i]
                along += (photo.channel(c).data[i] - surface[c].data[i]) * line
                length += line * line
            }
            ((along / max(length, 1f) - 0.08f) / 0.84f).coerceIn(0f, 1f)
        })
    }

    /** The ground as if nothing lay on it: a smooth surface through the points that can be seen. */
    private fun surface(visible: Bits, out: Array<Plane>) {
        fun terms(i: Int): DoubleArray {
            val x = 2.0 * (i % WORK) / (WORK - 1) - 1
            val y = 2.0 * (i / WORK) / (WORK - 1) - 1
            return doubleArrayOf(1.0, x, y, x * y, x * x, y * y)
        }
        var points = visible.on.indices.filter { visible.on[it] }
        if (points.size > 6000) points = List(6000) { points[((points.size - 1) * it.toDouble() / 5999).toInt()] }
        var fit = emptyList<DoubleArray>()
        repeat(3) {
            val rows = points.map(::terms)
            fit = List(3) { c -> leastSquares(rows, DoubleArray(points.size) { photo.channel(c).data[points[it]].toDouble() }) }
            // What does not fit at all is no ground
            val error = FloatArray(points.size) { k ->
                (0..2).maxOf { c -> abs(rows[k].indices.sumOf { rows[k][it] * fit[c][it] } - photo.channel(c).data[points[k]]) }.toFloat()
            }
            val most = max(percentile(error.copyOf(), 85.0), 3.0)
            points = points.filterIndexed { k, _ -> error[k] < most }
        }
        for (i in 0 until total) {
            val terms = terms(i)
            for (c in 0..2) out[c].data[i] = terms.indices.sumOf { terms[it] * fit[c][it] }.toFloat().coerceIn(0f, 255f)
        }
    }

    private fun rate(hard: Bits): MutableSet<Doubt> {
        val doubts = LinkedHashSet<Doubt>()
        val count = hard.count()
        val size = sqrt(count.toDouble())
        measures.outline = hard.edgeLength() / size
        measures.pieces = hard.pieces(diagonal = true).area.count { it > count * 0.004 }
        val soft = lab.map { it.blur(6.0) }
        var busy = 0
        for (i in 0 until total) {
            val l = lab.l.data[i] - soft.l.data[i]
            val a = lab.a.data[i] - soft.a.data[i]
            val b = lab.b.data[i] - soft.b.data[i]
            if (l * l + a * a + b * b > 25) busy++
        }
        measures.busy = busy / total.toDouble()
        val depth = hard.depth()
        val inside = FloatArray(count)
        var n = 0
        for (i in 0 until total) if (hard.on[i]) inside[n++] = depth.data[i]
        measures.thick = percentile(inside, 90.0) / size
        if (measures.areas > 26) doubts += Doubt.TOO_MANY_AREAS
        if (measures.outline > 34) doubts += Doubt.FRAYED
        if (measures.pieces > 14) doubts += Doubt.MANY_PIECES
        if (measures.busy > 0.42) doubts += Doubt.PICTURE
        if (hard.isPlate(0.0) && measures.outline < 5.2) doubts += Doubt.PLAIN_PLATE
        return doubts
    }

    private fun place(soft: Plane, hard: Bits): Placed {
        val box = body.box() ?: Box(0, 0, WORK, WORK)
        val k = soft.width / WORK.toDouble()
        // Does the logo run out of the icon?
        val edge = body - body.shrunk(3, open = true)
        val open = !measures.free && (hard and edge).count() > 0.012 * edge.count()
        return place(soft, Point(box.middleX * k, box.middleY * k), box.longest * k, open)
    }

    private fun rate(placed: Placed, hard: Bits, doubts: MutableSet<Doubt>) {
        measures.atRim = placed.atRim
        measures.off = placed.off
        measures.lost = placed.lost
        measures.scale = placed.scale
        measures.share = placed.logo.sum() / (PI * (CIRCLE / UNIT * MASTER) * (CIRCLE / UNIT * MASTER))
        if (measures.share < 0.035) doubts += Doubt.TOO_THIN
        if (measures.share > 0.36) doubts += Doubt.TOO_FULL
        if (placed.scale > 9) doubts += Doubt.TINY
        val box = hard.box() ?: return
        val atEdge = box.top < 2 || box.left < 2 || box.bottom > WORK - 2 || box.right > WORK - 2
        if (!seeThrough && atEdge && !placed.atRim) doubts += Doubt.CUT_OFF
    }
}
