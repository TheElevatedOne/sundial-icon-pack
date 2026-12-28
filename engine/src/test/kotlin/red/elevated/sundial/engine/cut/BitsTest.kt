package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BitsTest {

    private fun picture(vararg rows: String) =
        Bits(rows[0].length, rows.size, BooleanArray(rows[0].length * rows.size) { rows[it / rows[0].length][it % rows[0].length] == '#' })

    private fun Bits.rows() = List(height) { y -> String(CharArray(width) { if (this[it, y]) '#' else '.' }) }

    private fun noise(width: Int, height: Int, share: Double, seed: Int) =
        Random(seed).let { dice -> Bits(width, height).map { _ -> dice.nextDouble() < share } }

    @Test
    fun `nearest point`() {
        for (seed in 1..20) {
            val bits = noise(23, 17, doubleArrayOf(0.02, 0.1, 0.5)[seed % 3], seed)
            val points = bits.on.indices.filter { bits.on[it] }
            val away = bits.away()
            for (i in bits.on.indices) {
                val expected = points.minOfOrNull { hypot((it % 23 - i % 23).toDouble(), (it / 23 - i / 23).toDouble()) } ?: Bits.FAR.toDouble()
                assertEquals(expected, away.data[i].toDouble(), 1e-3, "seed $seed, point $i")
            }
        }
    }

    @Test
    fun `growing and shrinking`() {
        val dot = picture(".......", ".......", ".......", "...#...", ".......", ".......", ".......")
        assertEquals(picture(".......", ".#####.", ".#####.", ".#####.", ".#####.", ".#####.", ".......").rows(), dot.grown(2).rows())
        assertEquals(picture(".......", "...#...", ".#####.", ".#####.", ".#####.", "...#...", ".......").rows(), dot.grownRound(5).rows())
        assertEquals(dot.rows(), dot.grown(2).shrunk(2, open = true).rows())
        val full = Bits(5, 5).map { true }
        assertEquals(full.rows(), full.shrunk(1, open = false).rows())
        assertEquals(picture(".....", ".###.", ".###.", ".###.", ".....").rows(), full.shrunk(1, open = true).rows())
    }

    @Test
    fun `growing a noise`() {
        val bits = noise(31, 20, 0.05, 3)
        val grown = bits.grown(3)
        for (i in bits.on.indices) {
            val expected = bits.on.indices.any { bits.on[it] && abs(it % 31 - i % 31) <= 3 && abs(it / 31 - i / 31) <= 3 }
            assertEquals(expected, grown.on[i])
        }
    }

    @Test
    fun `holes and pieces`() {
        val bits = picture(
            "####....",
            "#..#..#.",
            "#.##.#..",
            "####....",
            ".......#",
        )
        assertEquals(listOf("####....", "####..#.", "####.#..", "####....", ".......#"), bits.filled().rows())
        val pieces = bits.pieces(diagonal = true)
        assertEquals(listOf(0, 13, 2, 1), pieces.area.toList())
        assertEquals(5, bits.pieces(diagonal = false).count)
        assertEquals(listOf(5, 1, 7, 3), pieces.box[2].run { listOf(left, top, right, bottom) })
    }

    @Test
    fun `pieces of a noise`() {
        for (seed in 1..12) for (diagonal in listOf(false, true)) {
            val bits = noise(29, 21, 0.3 + 0.03 * seed, seed)
            // The slow way: from each point to its neighbors
            val number = IntArray(bits.size)
            val boxes = ArrayList<List<Int>>()
            for (start in bits.on.indices) {
                if (!bits.on[start] || number[start] != 0) continue
                val found = arrayListOf(start)
                number[start] = boxes.size + 1
                var next = 0
                while (next < found.size) {
                    val i = found[next++]
                    for (other in bits.on.indices) {
                        val dx = abs(other % 29 - i % 29)
                        val dy = abs(other / 29 - i / 29)
                        if (!bits.on[other] || number[other] != 0 || dx > 1 || dy > 1 || !diagonal && dx + dy > 1) continue
                        number[other] = number[start]
                        found += other
                    }
                }
                boxes += listOf(found.size, start, found.minOf { it % 29 }, found.minOf { it / 29 }, found.maxOf { it % 29 } + 1, found.maxOf { it / 29 } + 1)
            }
            val pieces = bits.pieces(diagonal)
            assertEquals(number.toList(), pieces.number.toList())
            assertEquals(boxes, (1 until pieces.count).map { with(pieces.box[it]) { listOf(pieces.area[it], pieces.first[it], left, top, right, bottom) } })
        }
    }

    @Test
    fun `edges`() {
        val square = Bits(20, 20).map { it % 20 in 5..14 && it / 20 in 5..14 }
        assertEquals(36.0, square.edgeLength())
        assertEquals(36, square.outerEdge().size)
        // The edge of the hole runs through the points around it
        val hole = square.map { square.on[it] && !(it % 20 in 8..11 && it / 20 in 8..11) }
        assertEquals(36 + 4 * 3 + 4 * Math.sqrt(2.0), hole.edgeLength(), 1e-9)
        assertEquals(36, hole.outerEdge().size)
        assertEquals(0.0, Bits(5, 5).map { it == 12 }.edgeLength())
    }

    @Test
    fun `hull and circles`() {
        val disc = Bits(100, 100).map { hypot(it % 100 - 48.0, it / 100 - 52.0) <= 30 }
        val hull = hull(disc.outerEdge())
        assertEquals(Math.PI * 900, area(hull), 40.0)
        for (middle in listOf(circleAround(hull), centre(hull), roundPart(disc.outerEdge())?.middle)) {
            assertTrue(middle != null && middle.to(Point(48.0, 52.0)) < 0.3, "$middle")
        }
        // A flap at one side does not move the circle
        val flap = disc.map { disc.on[it] || it % 100 in 5..48 && it / 100 in 48..55 }
        val round = roundPart(flap.outerEdge())
        assertTrue(round != null && round.middle.to(Point(48.0, 52.0)) < 0.5 && round.share > 0.8 && round.drawn > 0.7)
        // Bars that end on a circle touch it, but it is not drawn
        val bars = disc.map { disc.on[it] && (it % 100 - 20) % 12 < 6 }
        assertTrue(roundPart(bars.outerEdge()).let { it == null || it.drawn < 0.6 })
        assertEquals(0.0, distance(Point(48.0, 52.0), hull))
        assertEquals(12.0, distance(Point(48.0, 10.0), hull), 0.01)
    }
}
