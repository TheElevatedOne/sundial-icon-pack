package red.elevated.shadow.engine.cut

import java.util.BitSet
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Divides a picture into areas between which the colour jumps. Slow changes, such as a gradient or a
 * soft shadow, stay one area.
 *
 * @param step the least change from one point to the next that counts as a jump
 * @return the number of the area of each point, 0 for what is transparent
 */
internal fun areas(lab: CieLab, opaque: Bits, step: Double): IntArray {
    val width = opaque.width
    val size = opaque.size
    val soft = lab.map { it.blur(0.9) }
    fun jump(a: Int, b: Int): Float {
        val l = soft.l.data[a] - soft.l.data[b]
        val x = soft.a.data[a] - soft.a.data[b]
        val y = soft.b.data[a] - soft.b.data[b]
        return l * l + x * x + y * y
    }
    val least = (step * step).toFloat()
    val calm = opaque.map {
        opaque.on[it] && (it % width == width - 1 || jump(it, it + 1) < least) && (it >= size - width || jump(it, it + width) < least)
    }
    val pieces = calm.pieces(diagonal = false)
    val seeds = IntArray(size) { pieces.number[it].let { piece -> if (piece > 0 && pieces.area[piece] >= 24) piece else 0 } }
    if (seeds.none { it > 0 }) return IntArray(size) { if (opaque.on[it]) 1 else 0 }

    // Every point of an edge goes to the area that is nearest to it
    val nearest = Bits(width, opaque.height, BooleanArray(size) { seeds[it] > 0 }).nearest()
    val out = IntArray(size) { if (opaque.on[it]) seeds[nearest[it]] else 0 }
    addThin(out, seeds, lab, opaque)
    return renumbered(out).also { if (opaque.on.all { on -> on }) for (i in it.indices) it[i]++ }
}

/** Thin lines have no calm middle and went to the area around them. What differs clearly from it is an area of its own. */
private fun addThin(out: IntArray, seeds: IntArray, lab: CieLab, opaque: Bits) {
    val width = opaque.width
    val height = opaque.height
    val count = out.max() + 1
    val sizes = IntArray(count)
    for (area in out) sizes[area]++
    val total = Plane(width, height, FloatArray(out.size) { if (seeds[it] > 0) 1f else 0f }).blur(14.0)
    val difference = FloatArray(out.size)
    for (plane in listOf(lab.l, lab.a, lab.b)) {
        val sums = DoubleArray(count)
        for (i in out.indices) sums[out[i]] += plane.data[i].toDouble()
        val mean = FloatArray(count) { (sums[it] / max(sizes[it], 1)).toFloat() }
        // The colour of the area around the point if there is one, else its mean
        val away = Plane(width, height, FloatArray(out.size) { if (seeds[it] > 0) plane.data[it] - mean[seeds[it]] else 0f }).blur(14.0)
        for (i in out.indices) {
            val expected = mean[out[i]] + away.data[i] / max(total.data[i], 0.05f)
            difference[i] += (plane.data[i] - expected).let { it * it }
        }
    }
    val strange = opaque.map { opaque.on[it] && seeds[it] == 0 && difference[it] > 24f * 24f }
    val extra = strange.pieces(diagonal = true)
    for (i in 1 until extra.count) {
        if (extra.area[i] < 14) continue
        // An edge between two areas is strange too, but it lies along both of them
        val box = extra.box[i]
        val left = max(box.left - 2, 0)
        val top = max(box.top - 2, 0)
        val right = min(box.right + 2, width)
        val bottom = min(box.bottom + 2, height)
        val mine = Bits(right - left, bottom - top).map { extra.number[(top + it / (right - left)) * width + left + it % (right - left)] == i }
        val around = mine.grown(2) - mine
        val hosts = HashMap<Int, Int>()
        for (k in around.on.indices) if (around.on[k]) {
            val host = out[(top + k / mine.width) * width + left + k % mine.width]
            hosts[host] = (hosts[host] ?: 0) + 1
        }
        if ((hosts.values.maxOrNull() ?: 0) <= 0.72 * hosts.values.sum()) continue
        for (k in mine.on.indices) if (mine.on[k]) out[(top + k / mine.width) * width + left + k % mine.width] = count + i
    }
}

/** The same areas with numbers from 0 without gaps. */
private fun renumbered(areas: IntArray): IntArray {
    val used = BitSet()
    for (area in areas) used.set(area)
    val numbers = IntArray(used.length())
    var next = 0
    for (i in numbers.indices) if (used[i]) numbers[i] = next++
    return IntArray(areas.size) { numbers[areas[it]] }
}

/** The areas of a picture with their size, their colour and their neighbours. */
internal class AreaMap(var number: IntArray, private val lab: CieLab, private val hasOutside: Boolean) {

    /** Two areas side by side: [length] of their border in points, [jump] of the colour there. */
    private class Border(val a: Int, val b: Int) {
        var length = 0.0
        var jump = 0.0
    }

    private var borders: List<Border> = emptyList()
    var count = 0
        private set
    var size = IntArray(0)
        private set
    var mean: Array<Tone> = emptyArray()
        private set

    init {
        measure()
    }

    fun part(test: (Int) -> Boolean): Bits {
        val chosen = BooleanArray(count, test)
        return Bits(WORK, WORK, BooleanArray(number.size) { chosen[number[it]] })
    }

    /** The areas that have points in a part of the picture. What is transparent is none. */
    fun areasIn(part: Bits): List<Int> {
        val there = BooleanArray(count)
        for (i in number.indices) if (part.on[i]) there[number[i]] = true
        return (1 until count).filter { there[it] }
    }

    /** Neighbours of an area with the length of the border, in order. */
    fun neighbours(area: Int): Map<Int, Double> {
        val out = LinkedHashMap<Int, Double>()
        for (border in borders) {
            if (border.a == area) out[border.b] = border.length else if (border.b == area) out[border.a] = border.length
        }
        return out
    }

    fun neighbours(): List<Triple<Int, Int, Double>> = borders.map { Triple(it.a, it.b, it.length) }

    private fun measure() {
        count = number.max() + 1
        size = IntArray(count)
        val l = DoubleArray(count)
        val a = DoubleArray(count)
        val b = DoubleArray(count)
        for (i in number.indices) {
            val area = number[i]
            size[area]++
            l[area] += lab.l.data[i].toDouble()
            a[area] += lab.a.data[i].toDouble()
            b[area] += lab.b.data[i].toDouble()
        }
        mean = Array(count) { max(size[it], 1).let { n -> Tone(l[it] / n, a[it] / n, b[it] / n) } }

        // Points three apart, because a border is about that wide. So each border is counted three times
        val found = HashMap<Long, Border>()
        fun compare(i: Int, k: Int) {
            val one = number[i]
            val other = number[k]
            if (one == other) return
            val border = found.getOrPut(min(one, other).toLong() * count + max(one, other)) { Border(min(one, other), max(one, other)) }
            val dl = lab.l.data[i] - lab.l.data[k]
            val da = lab.a.data[i] - lab.a.data[k]
            val db = lab.b.data[i] - lab.b.data[k]
            border.length++
            border.jump += sqrt(dl * dl + da * da + db * db).toDouble()
        }
        for (i in 0 until number.size - 3 * WORK) compare(i, i + 3 * WORK)
        for (i in number.indices) if (i % WORK < WORK - 3) compare(i, i + 3)
        borders = found.entries.sortedBy { it.key }.map { it.value }
        for (border in borders) {
            border.jump /= border.length
            border.length /= 3
        }
    }

    /** Joins areas smaller than [small] to a neighbour, and neighbours whose colours differ by less than [contrast]. */
    fun join(small: Double, contrast: Double) {
        repeat(12) {
            val alone = alone(small)
            val pairs = ArrayList<Pair<Double, Border>>()
            for (border in borders) {
                if (border.a == 0 && hasOutside) continue
                val difference = mean[border.a].to(mean[border.b])
                if (min(size[border.a], size[border.b]) < small && border.a !in alone && border.b !in alone) {
                    pairs += difference + 1 / max(border.length, 1.0) to border
                } else if (min(difference, border.jump) < contrast) {
                    pairs += difference - 100 to border
                }
            }
            pairs.sortWith(compareBy({ it.first }, { it.second.a }, { it.second.b }))
            val touched = BooleanArray(count)
            val parent = IntArray(count) { area -> area }
            for ((_, border) in pairs) {
                if (touched[border.a] || touched[border.b]) continue
                parent[border.b] = border.a
                touched[border.a] = true
                touched[border.b] = true
            }
            if (touched.none { it }) return
            val numbers = IntArray(count)
            var next = 0
            for (i in 0 until count) if (parent[i] == i) numbers[i] = next++
            var least = Int.MAX_VALUE
            for (i in number.indices) {
                number[i] = numbers[parent[number[i]]]
                least = min(least, number[i])
            }
            // 0 stays free for what is transparent
            if (!hasOutside) for (i in number.indices) number[i] += 1 - least
            measure()
        }
    }

    /** Small areas that lie alone on another one and stand out from it: letters and dots. */
    private fun alone(small: Double): Set<Int> {
        val around = HashMap<Int, ArrayList<Pair<Int, Double>>>()
        for (border in borders) for ((own, other) in listOf(border.a to border.b, border.b to border.a)) {
            if (size[own] >= small * 0.25 && size[own] < small) around.getOrPut(own) { ArrayList() } += other to border.length
        }
        return around.filter { (own, near) ->
            val (other, length) = near.maxBy { it.second }
            length > 0.85 * near.sumOf { it.second } && mean[own].to(mean[other]) > 32
        }.keys
    }
}
