package red.elevated.shadow.engine.cut

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import red.elevated.shadow.engine.CANVAS
import red.elevated.shadow.engine.Paint
import red.elevated.shadow.engine.Stop

/**
 * The colours of the circle as a vector file can show them: one flat colour with a few gradients
 * over it, each of a single colour that fades. This is tools/gradients.py.
 */
internal fun groundPaints(field: IntArray): List<Paint> = GroundFit(field).paints()

private class GroundFit(field: IntArray) {

    /** One place of the field that the circle shows. */
    private val x: DoubleArray
    private val y: DoubleArray

    /** Its colour: red, green and blue. */
    private val wanted: Array<DoubleArray>
    private val mean: DoubleArray
    private val middle: DoubleArray

    init {
        val n = IconColours.FIELD
        val places = field.indices.filter { length((it % n + 0.5) / n - 0.5, (it / n + 0.5) / n - 0.5) < RADIUS + 0.5 / n }
        x = DoubleArray(places.size) { (places[it] % n + 0.5) / n }
        y = DoubleArray(places.size) { (places[it] / n + 0.5) / n }
        wanted = Array(3) { c -> DoubleArray(places.size) { (field[places[it]] shr (16 - 8 * c) and 255).toDouble() } }
        mean = DoubleArray(3) { wanted[it].average() }
        middle = DoubleArray(3) { c -> median(FloatArray(places.size) { wanted[c][it].toFloat() }) }
    }

    fun paints(): List<Paint> {
        val flat = Paint.Flat(colour(middle))
        if ((0..2).all { c -> wanted[c].all { abs(it - middle[c]) < 2 } }) return listOf(flat)
        val line = line()
        if (line.error < GOOD) return line.paints()
        var best = line.error * 0.8
        var paints = line.paints()
        for (count in 2..4) {
            val spots = spots(count)
            if (spots.error < best) {
                best = spots.error
                paints = spots.paints()
            }
            if (spots.error < GOOD) break
        }
        return paints
    }

    /** Colours for given shares. A little pull to the mean keeps sensible what is badly covered. */
    private fun colours(shares: Array<DoubleArray>): Array<DoubleArray> {
        val left = Array(shares.size) { i ->
            DoubleArray(shares.size) { k -> x.indices.sumOf { shares[i][it] * shares[k][it] } + if (i == k) 0.03 * x.size / 40 else 0.0 }
        }
        return Array(3) { c ->
            val right = DoubleArray(shares.size) { i -> x.indices.sumOf { shares[i][it] * (wanted[c][it] - mean[c]) } }
            solve(left, right).also { for (i in it.indices) it[i] = (it[i] + mean[c]).coerceIn(0.0, 255.0) }
        }
    }

    /** What is left to the wanted colours, red after green after blue. */
    private fun rest(shares: Array<DoubleArray>, colours: Array<DoubleArray>) =
        DoubleArray(3 * x.size) { i ->
            val c = i / x.size
            shares.indices.sumOf { shares[it][i % x.size] * colours[c][it] } - wanted[c][i % x.size]
        }

    private fun error(rest: DoubleArray) = sqrt(rest.sumOf { it * it } / rest.size)

    // One gradient from one side to the other

    private inner class Line(val angle: Double, val at: DoubleArray) {
        private val shares = Array(at.size) { i -> DoubleArray(x.size) { hat(along(it), i) } }
        val colours = colours(shares)
        val error = error(rest(shares, colours))

        private fun along(i: Int) = (((x[i] - 0.5) * cos(angle) + (y[i] - 0.5) * sin(angle)) / (2 * RADIUS) + 0.5).coerceIn(0.0, 1.0)

        /** 1 at the stop, falling to 0 at the ones beside it. */
        private fun hat(t: Double, i: Int): Double = when {
            t == at[i] -> 1.0
            t < at[i] -> if (i == 0) 1.0 else max(0.0, (t - at[i - 1]) / (at[i] - at[i - 1]))
            else -> if (i == at.lastIndex) 1.0 else max(0.0, (at[i + 1] - t) / (at[i + 1] - at[i]))
        }

        fun stop(i: Int) = colour(DoubleArray(3) { colours[it][i] })

        fun paints(): List<Paint> {
            fun placeX(t: Double) = ((0.5 + (2 * t - 1) * RADIUS * cos(angle)) * CANVAS).toFloat()
            fun placeY(t: Double) = ((0.5 + (2 * t - 1) * RADIUS * sin(angle)) * CANVAS).toFloat()
            return listOf<Paint>(Paint.Flat(stop(0))) + (1 until at.size).map {
                Paint.Linear(placeX(at[it - 1]), placeY(at[it - 1]), placeX(at[it]), placeY(at[it]), fading(stop(it), doubleArrayOf(0.0, 1.0), doubleArrayOf(0.0, 1.0)))
            }
        }
    }

    private fun line(): Line {
        var best = (0 until 24).map { Line(it * PI / 24, STOPS) }.minBy { it.error }
        val error = best.error
        // Fewer stops where the colour runs evenly
        while (best.at.size > 2) {
            val fewer = (1 until best.at.lastIndex).map { i -> Line(best.angle, best.at.filterIndexed { k, _ -> k != i }.toDoubleArray()) }.minBy { it.error }
            if (fewer.error > error + 1) break
            best = fewer
        }
        return best
    }

    // Soft spots over a flat colour

    private inner class Spots(val places: DoubleArray) {
        private val shares: Array<DoubleArray>
        val colours: Array<DoubleArray>
        val rest: DoubleArray
        val error: Double

        init {
            val count = places.size / 3
            val left = DoubleArray(x.size) { 1.0 }
            shares = Array(count + 1) { left }
            // The last one lies above all others
            for (i in count downTo 1) {
                val (cx, cy, r) = places.copyOfRange(3 * i - 3, 3 * i)
                shares[i] = DoubleArray(x.size) {
                    val cover = bump(length(x[it] - cx, y[it] - cy) / max(r, 0.05))
                    (left[it] * cover).also { _ -> left[it] *= 1 - cover }
                }
            }
            colours = colours(shares)
            rest = rest(shares, colours)
            error = error(rest)
        }

        fun paints(): List<Paint> = listOf<Paint>(Paint.Flat(colour(DoubleArray(3) { colours[it][0] }))) + (1 until shares.size).map { i ->
            val (cx, cy, r) = places.copyOfRange(3 * i - 3, 3 * i).map { (it * CANVAS).toFloat() }
            Paint.Radial(cx, cy, r, fading(colour(DoubleArray(3) { colours[it][i] }), STOPS, BUMP))
        }
    }

    private fun spots(count: Int): Spots {
        // Start where the colour differs most from the mean, away from the spots there are
        var places = DoubleArray(0)
        var rest = DoubleArray(3 * x.size) { mean[it / x.size] - wanted[it / x.size][it % x.size] }
        repeat(count) {
            val soft = DoubleArray(x.size) { i ->
                val sums = DoubleArray(3)
                var sum = 0.0
                for (k in x.indices) {
                    val near = exp(-((x[i] - x[k]) * (x[i] - x[k]) + (y[i] - y[k]) * (y[i] - y[k])) / 0.02)
                    sum += near
                    for (c in 0..2) sums[c] += near * rest[c * x.size + k]
                }
                sums.sumOf { it * it } / (sum * sum)
            }
            val i = soft.indices.maxBy { soft[it] }
            places += doubleArrayOf(x[i], y[i], 0.45)
            rest = Spots(places).rest
        }
        // Then move them until nothing gets better (Levenberg-Marquardt)
        var best = Spots(places)
        var calm = 0.01
        repeat(14) {
            val slopes = Array(places.size) { i ->
                val step = 0.02 * max(abs(best.places[i]), 0.05)
                val other = Spots(best.places.copyOf().also { it[i] += step })
                DoubleArray(best.rest.size) { (other.rest[it] - best.rest[it]) / step }
            }
            val left = Array(places.size) { i -> DoubleArray(places.size) { k -> slopes[i].indices.sumOf { slopes[i][it] * slopes[k][it] } } }
            val right = DoubleArray(places.size) { i -> -slopes[i].indices.sumOf { slopes[i][it] * best.rest[it] } }
            var better: Spots? = null
            for (attempt in 0 until 5) {
                val move = solve(Array(left.size) { i -> left[i].copyOf().also { it[i] = it[i] * (1 + calm) + 1e-9 } }, right)
                val next = Spots(DoubleArray(places.size) { (best.places[it] + move[it]).coerceIn(if (it % 3 == 2) 0.18 else -0.1, if (it % 3 == 2) 1.0 else 1.1) })
                if (next.error < best.error) {
                    better = next
                    calm = max(calm / 5, 1e-7)
                    break
                }
                calm *= 8
            }
            val done = better == null || best.error - better.error < 0.002 * best.error
            best = better ?: best
            if (done) return best
        }
        return best
    }

    private companion object {
        /** Radius of the circle on a canvas from 0 to 1. */
        const val RADIUS = CIRCLE / UNIT

        /** Mean error (of 255) at which a simpler form is good enough. */
        const val GOOD = 4.0
        val STOPS = doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)

        /** How a soft spot fades from its middle to its rim. */
        val BUMP = DoubleArray(STOPS.size) { (1 + cos(PI * STOPS[it])) / 2 }

        fun bump(t: Double): Double {
            if (t >= 1) return 0.0
            val i = floor(t * 4).toInt()
            return BUMP[i] + (t * 4 - i) * (BUMP[i + 1] - BUMP[i])
        }

        fun colour(rgb: DoubleArray): Int = rgb.fold(255) { all, c -> all shl 8 or min(255, (c + 0.5).toInt()) }

        /** 4 bits for red, green and blue each, so that many icons can share a gradient. */
        fun fading(argb: Int, at: DoubleArray, alpha: DoubleArray): List<Stop> {
            val coarse = intArrayOf(16, 8, 0).fold(0) { all, shift -> all shl 8 or ((argb shr shift and 255) + 8) / 17 * 17 }
            return at.indices.map { Stop(at[it].toFloat(), (alpha[it] * 255 + 0.5).toInt() shl 24 or coarse) }
        }
    }
}
