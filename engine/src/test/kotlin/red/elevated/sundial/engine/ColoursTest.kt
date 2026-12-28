package red.elevated.sundial.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColoursTest {

    private class Line(val colour: Int, val lab: Lab, val allowed: Int, val strong: Int)

    /** Written by src/test/python/colour_values.py. */
    private val lines = javaClass.getResource("/colours.tsv")!!.readText().lines()
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            val (colour, lab, allowed, strong) = line.split('\t')
            val (l, a, b) = lab.split(' ').map(String::toDouble)
            Line(colour.toInt(16) or BLACK, Lab(l, a, b), allowed.toInt(16) or BLACK, strong.toInt(16) or BLACK)
        }

    /** The largest difference in red, green and blue. */
    private fun difference(one: Int, other: Int) =
        listOf(16, 8, 0).fold(0) { most, shift -> max(most, abs((one shr shift and 255) - (other shr shift and 255))) }

    private fun assertNear(expected: Int, actual: Int, what: String) =
        assertTrue(difference(expected, actual) <= 1, "$what: ${expected.toString(16)} expected, was ${actual.toString(16)}")

    @Test
    fun `same OKLab as the Python code`() {
        assertTrue(lines.size > 200)
        for (line in lines) assertTrue(line.lab.distance(oklab(line.colour)) < 3e-5, "${line.colour.toString(16)} ${oklab(line.colour)}")
    }

    @Test
    fun `same allowed colours as the Python code`() {
        for (line in lines) assertNear(line.allowed, argb(allowed(oklab(line.colour))), "allowed ${line.colour.toString(16)}")
    }

    @Test
    fun `same limit of the strength as the Python code`() {
        for (line in lines) assertNear(line.strong, argb(oklab(line.colour).withChroma(2.0)), "strong ${line.colour.toString(16)}")
    }

    @Test
    fun `every colour survives the way to OKLab and back`() {
        for (line in lines) assertEquals(line.colour, argb(oklab(line.colour)))
    }

    @Test
    fun `neutral grey is the one of the Python code`() = assertEquals(NEUTRAL_GREY, argb(NEUTRAL))

    @Test
    fun `contrast as in the WCAG`() {
        assertEquals(21.0, contrast(luminance(WHITE), luminance(BLACK)), 1e-9)
        assertEquals(4.54, contrast(luminance(WHITE), luminance(0xFF767676.toInt())), 0.01)
    }

    @Test
    fun `blends like a screen`() {
        assertEquals(0xFF808080.toInt(), blend(BLACK, 0x80FFFFFF.toInt()))
        assertEquals(WHITE, blend(BLACK, WHITE))
        assertEquals(0xFF123456.toInt(), blend(0xFF123456.toInt(), 0x00FFFFFF))
    }
}
