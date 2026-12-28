package red.elevated.sundial.engine.cut

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.min

/**
 * How likely a cut-out is good, 0 to 1. Learned from icons that were judged by eye: this is
 * tools/quality.py, and quality.txt holds the numbers of tools/quality.json.
 *
 * @param game the icons of games are pictures more often
 */
internal fun Cut.quality(game: Boolean): Double {
    if (logo == null) return 0.0
    val asked = listOf(
        Doubt.TOO_MANY_AREAS, Doubt.FRAYED, Doubt.MANY_PIECES, Doubt.PICTURE, Doubt.CUT_OFF, Doubt.TOO_THIN, Doubt.TOO_FULL, Doubt.PLAIN_PLATE,
    )
    fun number(yes: Boolean) = if (yes) 1.0 else 0.0
    val a = with(measures) {
        doubleArrayOf(
            ln1p(areas.toDouble()), outline / 30, ln1p(pieces.toDouble()), busy, thick * 5, share * 3, min(lost, 0.6) * 3, min(off, 20.0) / 10,
            colours.palette.size / 4.0, number(atRim), number(matted), number(gaps), plates / 2.0, number(free), min(scale, 8.0) / 4,
        )
    }
    val features = listOf(number(game)) + asked.map { number(it in doubts) } + a.toList() +
        listOf(a[0] * a[0], a[1] * a[1], a[3] * a[3], a[5] * a[5], a[0] * a[3], a[1] * a[5], a[3] * a[11])
    val sum = NUMBERS.weights[0] + features.indices.sumOf { (features[it] - NUMBERS.middle[it]) / NUMBERS.spread[it] * NUMBERS.weights[it + 1] }
    return 1 / (1 + exp(-sum))
}

private class Numbers(val weights: List<Double>, val middle: List<Double>, val spread: List<Double>)

private val NUMBERS: Numbers by lazy {
    val lines = resource("quality.txt").associate { line -> line.substringBefore(' ') to line.substringAfter(' ').split(' ').map(String::toDouble) }
    Numbers(lines.getValue("weights"), lines.getValue("middle"), lines.getValue("spread"))
}
