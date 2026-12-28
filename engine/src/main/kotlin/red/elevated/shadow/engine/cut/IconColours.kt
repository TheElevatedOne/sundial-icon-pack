package red.elevated.shadow.engine.cut

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import red.elevated.shadow.engine.Lab
import red.elevated.shadow.engine.NEUTRAL
import red.elevated.shadow.engine.allowed
import red.elevated.shadow.engine.argb
import red.elevated.shadow.engine.oklab

/**
 * The colours of an app, taken from its icon. This is `circle` of tools/colours.py.
 *
 * @param field [FIELD] x [FIELD] colours that are stretched over the canvas: the circle. Never white,
 * black or close to them, so that the icon stands out on a light and on a dark home screen
 * @param palette up to four clearly different colours as they are in the icon, the most important
 * one first. Empty for a black, white or grey icon
 */
internal class IconColours(val field: IntArray, val palette: IntArray, val neutral: Boolean = false) {

    companion object {
        const val FIELD = 32

        /** A slate grey for icons without a colour. */
        val NEUTRAL = IconColours(IntArray(FIELD * FIELD) { argb(red.elevated.shadow.engine.NEUTRAL) }, IntArray(0), neutral = true)

        fun flat(rgb: FloatArray, palette: IntArray = IntArray(0)) = flat(pack(rgb[0], rgb[1], rgb[2]), palette)

        fun flat(argb: Int, palette: IntArray = IntArray(0)): IconColours {
            val colour = argb(allowed(oklab(argb)))
            return IconColours(IntArray(FIELD * FIELD) { colour }, palette)
        }

        /**
         * @param ground the outermost area
         * @param plates the plates below the logo
         * @param logo the logo with its insides
         */
        fun of(photo: Photo, ground: Bits, plates: Bits, logo: Bits): IconColours = ColourFinder(photo, ground, plates, logo).find()
    }
}

private fun pack(red: Float, green: Float, blue: Float): Int =
    0xFF000000.toInt() or ((red + 0.5f).toInt() shl 16) or ((green + 0.5f).toInt() shl 8) or (blue + 0.5f).toInt()

private class ColourFinder(photo: Photo, private val ground: Bits, private val plates: Bits, private val logo: Bits) {

    private class Ground(val points: Bits, val size: Double, val colour: Lab, val coloured: Double)

    private val total = WORK * WORK
    private val opaque = photo.opaque
    private val argb = IntArray(total) { pack(photo.red.data[it], photo.green.data[it], photo.blue.data[it]) }
    private val l = Plane(WORK, WORK)
    private val a = Plane(WORK, WORK)
    private val b = Plane(WORK, WORK)

    init {
        // Most points have the same colour as the one before
        var last = 0
        var colour = oklab(0)
        for (i in argb.indices) {
            if (argb[i] != last) {
                last = argb[i]
                colour = oklab(last)
            }
            l.data[i] = colour.l.toFloat()
            a.data[i] = colour.a.toFloat()
            b.data[i] = colour.b.toFloat()
        }
    }

    /** What a round launcher icon would show. */
    private val seen = Bits(WORK, WORK).map { length(it % WORK - WORK / 2.0, it / WORK - WORK / 2.0) < WORK / 2.0 }
    private val seenCount = seen.count()

    private fun strength(i: Int) = length(a.data[i], b.data[i])

    /** How much each point is a colour, and not white, black or grey: 0 to 1. */
    private val colourful = Plane(WORK, WORK, FloatArray(total) {
        val light = l.data[it]
        ((strength(it) - 0.045f) / 0.05f).coerceIn(0f, 1f) * ((light - 0.16f) / 0.10f).coerceIn(0f, 1f) * ((0.985f - light) / 0.03f).coerceIn(0f, 1f)
    })

    private fun share(points: Bits): Double {
        var sum = 0.0
        var count = 0
        for (i in 0 until total) if (points.on[i]) {
            sum += colourful.data[i]
            count++
        }
        return sum / max(count, 1)
    }

    private fun ground(points: Bits): Ground? {
        val size = (points and seen).count() / seenCount.toDouble()
        if (size < 0.05) return null
        val values = FloatArray(points.count())
        val (x, y, z) = listOf(l, a, b).map { plane ->
            var n = 0
            for (i in 0 until total) if (points.on[i]) values[n++] = plane.data[i]
            median(values)
        }
        return Ground(points, size, Lab(x, y, z), share(points))
    }

    fun find(): IconColours {
        val grounds = listOfNotNull(ground(ground and opaque), ground(plates and opaque)).sortedByDescending { it.size }
        // Holes that show the ground are not part of the logo
        val logo = Bits(WORK, WORK).map { i ->
            logo.on[i] && opaque.on[i] && grounds.all {
                val x = l.data[i] - it.colour.l
                val y = a.data[i] - it.colour.a
                val z = b.data[i] - it.colour.b
                x * x + y * y + z * z > 0.07 * 0.07
            }
        }
        val logoColour = share(logo)
        var chosen: Bits? = null
        var weight = colourful
        for (it in grounds) {
            val level = it.colour.l
            val tone = it.colour.chroma
            if (it.coloured > 0.45 && level > 0.33 && !(level > 0.90 && tone < 0.07)) {
                chosen = it.points
                break
            }
            if (level > 0.40 && level < 0.80 && it.size > 0.3 && (tone > 0.05 || logoColour < 0.3)) {
                // A plain grey or blue grey is a colour too
                chosen = it.points
                weight = Plane(WORK, WORK, FloatArray(total) { 1f })
                break
            }
        }
        if (chosen == null && logoColour > 0.05 && logoColour * logo.count() / total > 0.004) chosen = logo
        if (chosen == null) {
            // A dark ground with a white logo: its colour, made lighter
            chosen = grounds.find { it.colour.l <= 0.42 && it.colour.chroma > 0.022 }?.points
            weight = Plane(WORK, WORK, FloatArray(total) { ((strength(it) - 0.012f) / 0.02f).coerceIn(0f, 1f) })
        }
        if (chosen == null) return IconColours.NEUTRAL

        val counted = Plane(WORK, WORK, FloatArray(total) { if (chosen.on[it]) weight.data[it] else 0f })
        // The colour of the circle first, then what else is in the icon
        val everything = FloatArray(total) { if (opaque.on[it] && seen.on[it]) max(colourful.data[it], counted.data[it]) else 0f }
        val palette = palette(everything, chosen)
        val field = field(counted) ?: return IconColours(IconColours.NEUTRAL.field, palette)
        if (range(field) >= 0.045) return IconColours(field, palette)
        val least = if (counted.data.any { it > 0.5f }) 0.5f else 0f
        return IconColours.flat(median(counted.bits { it > least }), palette)
    }

    private fun median(points: Bits): FloatArray {
        val values = FloatArray(points.count())
        return FloatArray(3) { c ->
            var n = 0
            for (i in 0 until total) if (points.on[i]) values[n++] = (argb[i] shr (16 - 8 * c) and 255).toFloat()
            median(values).toFloat()
        }
    }

    /**
     * The colours of the points that count, each about where it is in the icon, blended softly into
     * each other. Null if there are too few.
     */
    private fun field(weight: Plane): IntArray? {
        val points = weight.data.indices.filter { weight.data[it] > 0.05f }
        if (points.size < 30) return null
        // The part that has the colours is stretched over the circle
        val xs = FloatArray(points.size) { (points[it] % WORK).toFloat() }
        val ys = FloatArray(points.size) { (points[it] / WORK).toFloat() }
        val left = percentile(xs, 1.0)
        val right = percentile(xs, 99.0)
        val top = percentile(ys, 1.0)
        val bottom = percentile(ys, 99.0)
        val side = min(max(max(bottom - top, right - left), WORK * 0.2) * 1.04, WORK.toDouble())
        val k = SMALL * 0.85 / side
        fun small(plane: Plane?): Plane {
            val weighted = if (plane == null) weight else Plane(WORK, WORK, FloatArray(total) { plane.data[it] * weight.data[it] })
            return weighted.blur(max(0.5 / k, 0.6))
                .moved(k, SMALL / 2 - (left + right) / 2 * k, SMALL / 2 - (top + bottom) / 2 * k, SMALL, SMALL, cubic = false)
        }

        val weights = small(null)
        val parts = listOf(l, a, b).map { plane ->
            val part = small(plane)
            Plane(SMALL, SMALL, FloatArray(part.data.size) { part.data[it] / max(weights.data[it], 1e-4f) * weights.data[it] })
        }
        val strength = Plane(SMALL, SMALL, FloatArray(SMALL * SMALL) { length(parts[1].data[it], parts[2].data[it]) })
        // Near colours count most, far ones fill where there is nothing near
        fun blend(plane: Plane): FloatArray {
            val out = FloatArray(plane.data.size)
            for ((sigma, share) in listOf(0.17 to 1f, 0.17 * 2.2 to 0.05f, 0.9 to 0.002f)) {
                val blurred = plane.blur(sigma * SMALL, zeros = true)
                for (i in out.indices) out[i] += blurred.data[i] * share
            }
            return out
        }

        val sum = blend(weights)
        val (sumL, sumA, sumB) = parts.map(::blend)
        val wanted = blend(strength)
        val out = IntArray(SMALL * SMALL) {
            val n = max(sum[it], 1e-9f).toDouble()
            val mixed = Lab(sumL[it] / n, sumA[it] / n, sumB[it] / n)
            // Between two strong colours lies another strong one, not grey
            argb(allowed(mixed.withChroma((wanted[it] / n / max(mixed.chroma, 1e-4)).coerceIn(1.0, 1.9).pow(0.85))))
        }
        val step = SMALL / IconColours.FIELD
        return IntArray(IconColours.FIELD * IconColours.FIELD) { i ->
            val sums = FloatArray(3)
            for (dy in 0 until step) for (dx in 0 until step) {
                val colour = out[(i / IconColours.FIELD * step + dy) * SMALL + i % IconColours.FIELD * step + dx]
                for (c in 0..2) sums[c] += (colour shr (16 - 8 * c) and 255) / (step * step).toFloat()
            }
            pack(sums[0], sums[1], sums[2])
        }
    }

    /** How far the colours of a field are apart. */
    private fun range(field: IntArray): Double {
        val colours = field.map(::oklab)
        fun middle(channel: (Lab) -> Double) = median(FloatArray(colours.size) { channel(colours[it]).toFloat() })
        val middle = Lab(middle { it.l }, middle { it.a }, middle { it.b })
        return percentile(FloatArray(colours.size) { colours[it].distance(middle).toFloat() }, 90.0)
    }

    /** Points of nearly the same colour. The lightness counts a little less: two shades are nearer to each other than two colours. */
    private class Cell {
        var mass = 0.0
        var l = 0.0
        var a = 0.0
        var b = 0.0
        var first = 0.0
        var boost = 1.0
        var left = 0.0

        fun to(other: Cell) = sqrt((l - other.l) * (l - other.l) + (a - other.a) * (a - other.a) + (b - other.b) * (b - other.b))
    }

    /** @param first where the first colour should come from */
    private fun palette(weight: FloatArray, first: Bits): IntArray {
        val points = weight.indices.filter { weight[it] > 0.05f }
        if (points.size < 30) return IntArray(0)
        val cells = HashMap<Int, Cell>()
        fun place(value: Float) = floor(value / 0.025f).toInt() + 100
        for (i in points) {
            val x = l.data[i] * 0.55f
            val cell = cells.getOrPut((place(x) * 1000 + place(a.data[i])) * 1000 + place(b.data[i])) { Cell() }
            val w = weight[i].toDouble()
            cell.mass += w
            cell.l += w * x
            cell.a += w * a.data[i]
            cell.b += w * b.data[i]
            if (first.on[i]) cell.first += w
        }
        for (cell in cells.values) {
            cell.l /= cell.mass
            cell.a /= cell.mass
            cell.b /= cell.mass
            cell.boost = 1 + 5 * cell.first / cell.mass
            // Strong colours count a little more than pale ones
            cell.left = cell.mass * (0.55 + length(cell.a, cell.b) * 3).coerceIn(0.6, 1.2)
        }
        val sorted = cells.values.sortedBy { it.l }
        val sum = sorted.sumOf { it.left }
        val out = ArrayList<Int>()
        while (out.size < 4 && sorted.any { it.left > 0 }) {
            val best = strongest(sorted, boosted = out.isEmpty())
            val near = sorted.filter { it.to(best) < 0.085 }
            if (out.isNotEmpty() && near.sumOf { it.left } / sum < 0.028) break
            mean(points, weight, best)?.let(out::add)
            for (cell in near) cell.left = 0.0
        }
        return out.toIntArray()
    }

    /** The cell with the most around it. [cells] have to be in the order of their lightness. */
    private fun strongest(cells: List<Cell>, boosted: Boolean): Cell {
        val sums = DoubleArray(cells.size)
        for (i in cells.indices) {
            val one = cells[i]
            val mine = one.left * if (boosted) one.boost else 1.0
            sums[i] += mine
            for (k in i + 1 until cells.size) {
                val other = cells[k]
                // From here on nothing is left of the bell curve
                if (other.l - one.l > 0.16) break
                val distance = one.to(other) / 0.035
                if (distance > 4.6) continue
                val near = exp(-distance * distance)
                sums[i] += near * other.left * if (boosted) other.boost else 1.0
                sums[k] += near * mine
            }
        }
        return cells[sums.indices.maxBy { sums[it] }]
    }

    private fun mean(points: List<Int>, weight: FloatArray, cell: Cell): Int? {
        val sums = DoubleArray(3)
        var sum = 0.0
        for (i in points) {
            val x = l.data[i] * 0.55 - cell.l
            val y = a.data[i] - cell.a
            val z = b.data[i] - cell.b
            if (x * x + y * y + z * z >= 0.05 * 0.05) continue
            sum += weight[i]
            for (c in 0..2) sums[c] += weight[i] * (argb[i] shr (16 - 8 * c) and 255).toDouble()
        }
        return if (sum == 0.0) null else pack((sums[0] / sum).toFloat(), (sums[1] / sum).toFloat(), (sums[2] / sum).toFloat())
    }

    private companion object {
        /** px that the field is mixed at. */
        const val SMALL = 96
    }
}
