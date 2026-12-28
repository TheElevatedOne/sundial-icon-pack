package red.elevated.sundial.engine.cut

import kotlin.math.abs
import kotlin.math.floor

/** Solves left * x = right. Gives 0 for what the equations say nothing about. */
internal fun solve(left: Array<DoubleArray>, right: DoubleArray): DoubleArray {
    val n = right.size
    val a = Array(n) { left[it] + right[it] }
    val most = left.maxOf { row -> row.maxOf { abs(it) } }
    for (i in 0 until n) {
        val best = (i until n).maxByOrNull { abs(a[it][i]) } ?: i
        a[i] = a[best].also { a[best] = a[i] }
        if (abs(a[i][i]) <= 1e-13 * most) continue
        for (row in 0 until n) {
            if (row == i) continue
            val factor = a[row][i] / a[i][i]
            if (factor != 0.0) for (k in i..n) a[row][k] -= factor * a[i][k]
        }
    }
    return DoubleArray(n) { if (abs(a[it][it]) <= 1e-13 * most) 0.0 else a[it][n] / a[it][it] }
}

/** The x for which each of the [rows] times x comes as near to its value as possible. */
internal fun leastSquares(rows: List<DoubleArray>, values: DoubleArray): DoubleArray {
    val n = rows[0].size
    // Numbers of one size, or the large ones would drown the small ones
    val scale = DoubleArray(n) { i -> rows.maxOf { abs(it[i]) }.coerceAtLeast(1e-12) }
    val left = Array(n) { DoubleArray(n) }
    val right = DoubleArray(n)
    for ((k, row) in rows.withIndex()) for (i in 0 until n) {
        right[i] += row[i] / scale[i] * values[k]
        for (j in 0 until n) left[i][j] += row[i] / scale[i] * row[j] / scale[j]
    }
    return solve(left, right).also { for (i in 0 until n) it[i] /= scale[i] }
}

/** The value that [percent] of the values lie below. Sorts the array. */
internal fun percentile(values: FloatArray, percent: Double, count: Int = values.size): Double {
    java.util.Arrays.sort(values, 0, count)
    val at = (count - 1) * percent / 100
    val i = floor(at).toInt()
    val next = values[minOf(i + 1, count - 1)]
    return values[i] + (at - i) * (next - values[i])
}

internal fun median(values: FloatArray, count: Int = values.size): Double = percentile(values, 50.0, count)
