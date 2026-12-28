package red.elevated.sundial.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class PathDataTest {

    private fun number(value: Double, decimals: Int) = StringBuilder().number(value, decimals).toString()

    @Test
    fun `numbers are short`() {
        assertEquals("12", number(12.0, 2))
        assertEquals("12.3", number(12.3000001, 2))
        assertEquals("-0.05", number(-0.05, 2))
        assertEquals("0", number(-0.004, 2))
        assertEquals("1.0673", number(1.06731, 4))
        assertEquals("3", number(2.6, 0))
    }

    @Test
    fun `the same path without a move`() {
        val path = "M1040,158a882,882 0 1 0 1,0zm5 5l-3 4 5 6c1 2 3 4 5-6z"
        assertEquals("M1040,158a882,882 0 1 0 1,0zM1045,163l-3 4 5 6c1 2 3 4 5-6z", transform(path, Matrix.SAME))
    }

    @Test
    fun `move, scale and turn`() {
        val matrix = Matrix.group(10.0, 20.0, 2.0, 2.0, 90.0)
        // 1 to the right becomes 2 down
        assertEquals("M10,20l0 2-2 0z", transform("M0 0H1V1Z", matrix))
        assertEquals("M10,20a4,4 90 1 0 0,2z", transform("M0,0A2 2 0 101 0z", matrix))
    }

    @Test
    fun `mirrored handles`() {
        assertEquals("M0,0c1 1 2 2 3 0 1-2 2-2 3 0q1 1 2 0 1-1 2 0", transform("M0,0C1,1 2,2 3,0S5,-2 6,0Q7,1 8,0T10,0", Matrix.SAME))
        // Without a curve before them the handle is where the pen is
        assertEquals("M1,1c0 0 1 1 2 0", transform("M1,1s1,1 2,0", Matrix.SAME))
    }

    @Test
    fun `there and back is the same`() {
        val path = "M412,377l-96 41c-14 6-20 20-13 33l5 9 121 236c9 17 30 20 44 7z"
        val matrix = Matrix.group(1836.0, 503.0, 0.31, 0.31, 37.5)
        assertEquals(path, transform(transform(path, matrix, 3), matrix.inverse(), 0))
    }
}
