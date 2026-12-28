package red.elevated.sundial.engine

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Tells where each point of a path goes. */
internal interface Mapping {
    fun x(x: Double, y: Double): Double
    fun y(x: Double, y: Double): Double
}

/** Moves, turns and scales: x' = a x + c y + e, y' = b x + d y + f. */
internal data class Matrix(
    val a: Double,
    val b: Double,
    val c: Double,
    val d: Double,
    val e: Double,
    val f: Double,
) : Mapping {
    override fun x(x: Double, y: Double) = a * x + c * y + e
    override fun y(x: Double, y: Double) = b * x + d * y + f

    /** How much larger things become. The same in all directions for what is used here. */
    val scale: Double get() = sqrt(kotlin.math.abs(a * d - b * c))

    /** First [inner], then this one. */
    operator fun times(inner: Matrix) = Matrix(
        a * inner.a + c * inner.b,
        b * inner.a + d * inner.b,
        a * inner.c + c * inner.d,
        b * inner.c + d * inner.d,
        x(inner.e, inner.f),
        y(inner.e, inner.f),
    )

    fun inverse(): Matrix {
        val k = 1 / (a * d - b * c)
        return Matrix(d * k, -b * k, -c * k, a * k, (c * f - d * e) * k, (b * e - a * f) * k)
    }

    companion object {
        val SAME = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)

        /** What a group in a vector drawable does. [turn] is in degrees, clockwise. */
        fun group(
            moveX: Double,
            moveY: Double,
            scaleX: Double,
            scaleY: Double,
            turn: Double = 0.0,
            pivotX: Double = 0.0,
            pivotY: Double = 0.0,
        ): Matrix {
            val angle = Math.toRadians(turn)
            val a = cos(angle) * scaleX
            val b = sin(angle) * scaleX
            val c = -sin(angle) * scaleY
            val d = cos(angle) * scaleY
            return Matrix(
                a, b, c, d,
                moveX + pivotX - (a * pivotX + c * pivotY),
                moveY + pivotY - (b * pivotX + d * pivotY),
            )
        }
    }
}
