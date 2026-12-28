package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class PlacingTest {
    private fun placed(inside: (Double, Double) -> Boolean): Box {
        val n = 400
        val mask = Plane(n, n, FloatArray(n * n) { if (inside((it % n + 0.5) / n * 2 - 1, (it / n + 0.5) / n * 2 - 1)) 1f else 0f })
        return checkNotNull(place(mask, Point(n / 2.0, n / 2.0), n.toDouble(), false).logo.bits { it > 0.5f }.box())
    }

    private fun Box.units() = longest * 208.0 / 1024

    @Test
    fun `a square is smaller than a circle`() {
        val square = placed { x, y -> abs(x) < 0.5 && abs(y) < 0.5 }.units()
        val circle = placed { x, y -> x * x + y * y < 0.25 }.units()
        assertTrue(square in 77.0..83.0, "square $square")
        assertTrue(circle in 87.0..93.0, "circle $circle")
    }

    @Test
    fun `a triangle is not larger than a circle`() {
        val triangle = placed { x, y -> y < 0.45 && y > 2 * abs(x) - 0.55 }.units()
        assertTrue(triangle in 70.0..90.0, "triangle $triangle")
    }

    @Test
    fun `a long logo that lies askew keeps its length`() {
        val bar = placed { x, y -> abs(x - y) < 0.2 && abs(x + y) < 0.9 }.units()
        assertTrue(bar > 88, "bar $bar")
    }
}
