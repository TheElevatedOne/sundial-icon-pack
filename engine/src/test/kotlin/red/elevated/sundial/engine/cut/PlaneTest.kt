package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import red.elevated.sundial.engine.farthest
import red.elevated.sundial.engine.filled

class PlaneTest {

    @Test
    fun `blur`() {
        val dot = Plane(41, 41).also { it.data[20 * 41 + 20] = 1f }.blur(3.0)
        assertEquals(1.0, dot.sum(), 1e-5)
        assertEquals(1 / (2 * Math.PI * 9), dot[20, 20].toDouble(), 1e-5)
        assertEquals(dot[17, 20], dot[20, 23])
        val even = Plane(9, 7, FloatArray(63) { 5f })
        assertTrue(even.blur(4.0).data.all { abs(it - 5) < 1e-4 }, "mirrored at the edges")
        assertTrue(even.blur(4.0, zeros = true)[0, 0] < 2.5)
    }

    @Test
    fun `other sizes`() {
        val slope = Plane(60, 40, FloatArray(2400) { it % 60 + 0.5f })
        val small = slope.resized(20, 13)
        for (x in 0 until 20) assertEquals(x * 3 + 1.5f, small[x, 5], 1e-3f)
        val moved = slope.moved(2.0, 0.5, 0.5, 120, 80, cubic = true, edge = true)
        for (x in 10 until 110) assertEquals((x + 0.5f) / 2, moved[x, 40], 0.06f)
        assertEquals(slope.sum() * 4, moved.sum(), slope.sum() * 0.01)
    }

    /** A disc with a soft edge, as logos have. */
    private fun disc(x: Double, y: Double, radius: Double, soft: Double = 4.0) = Plane(512, 512, FloatArray(512 * 512) {
        ((radius - hypot(it % 512 + 0.5 - x, it / 512 + 0.5 - y)) / soft + 0.5).toFloat().coerceIn(0f, 1f)
    })

    private fun check(path: String, plane: Plane, tolerance: Double) {
        val got = filled(path, plane.width)
        val wrong = plane.data.indices.count { got.on[it] != plane.data[it] > 0.5f }
        assertTrue(wrong <= tolerance, "$wrong points are wrong")
    }

    @Test
    fun `a wide blur is as wide as asked`() {
        // The square of sigma is the mean square of the distance: for one point it can be read off
        for (sigma in listOf(3.0, 4.5, 9.0, 14.0)) {
            val spot = Plane(161, 150)
            spot.data[70 * 161 + 80] = 1f
            val soft = spot.blur(sigma)
            assertEquals(1.0, soft.sum(), 0.01)
            val spread = soft.data.indices.sumOf { soft.data[it].toDouble() * (it % 161 - 80) * (it % 161 - 80) }
            assertEquals(sigma * sigma, spread, sigma * sigma * 0.02, "sigma $sigma")
        }
        // Outside is nothing, or it goes on like a mirror
        val full = Plane(131, 90, FloatArray(131 * 90) { 1f })
        assertTrue(full.blur(8.0).data.all { abs(it - 1) < 1e-3 })
        val open = full.blur(8.0, zeros = true)
        assertEquals(0.53, open[0, 45].toDouble(), 0.03)
        assertEquals(0.53, open[130, 45].toDouble(), 0.03)
        assertEquals(1.0, open[65, 45].toDouble(), 0.01)
    }

    @Test
    fun `tracing a disc`() {
        val disc = disc(250.0, 200.0, 130.0)
        val path = disc.traced(1.0, 6.0)
        assertTrue(path.length < 260, path)
        check(path, disc, 160.0)
    }

    @Test
    fun `tracing corners and holes`() {
        val hole = disc(320.0, 240.0, 50.0)
        val square = Plane(512, 512, FloatArray(512 * 512) {
            val x = it % 512
            val y = it / 512
            if (x in 80..399 && y in 120..359 && !(x in 160..239 && y in 180..299)) 1 - hole.data[it] else 0f
        })
        val path = square.traced(1.0, 6.0)
        assertEquals(3, path.count { it == 'M' })
        assertTrue(path.length < 420, path)
        // A corner may lose its last points
        check(path, square, 60.0)
        assertEquals("", square.traced(1.0, 1e6))
    }

    @Test
    fun `tracing noise`() {
        val dice = Random(4)
        val noise = Plane(128, 128, FloatArray(128 * 128) { dice.nextFloat() }).blur(4.0).map { (it - 0.5f) * 20 + 0.5f }.map { it.coerceIn(0f, 1f) }
        check(noise.traced(0.5, 0.0), noise, 128 * 128 * 0.004)
    }

    @Test
    fun `long shadow`() {
        val logo = Plane(MASTER, MASTER, FloatArray(MASTER * MASTER) { if (it % MASTER in 400..500 && it / MASTER in 400..500) 1f else 0f })
        val shadow = logo.longShadow()
        assertEquals(1f, shadow[600, 600])
        assertEquals(1f, shadow[650, 560])
        assertEquals(0f, shadow[399, 600])
        assertEquals(0f, shadow[700, 550])
        assertEquals(0f, shadow[760, 760], "the shadow has faded out here")
        val path = shadow.traced(2.5, 30.0)
        assertTrue(path.length < 200 && farthest(path) < 760, path)
    }

}
