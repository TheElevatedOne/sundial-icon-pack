package red.elevated.shadow.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign

/** The colour with the settings "Colours of the apps". */
internal fun Style.changed(lab: Lab): Lab {
    if (strength == 100 && brightness == 0 && hue == 0) return lab
    val turned = lab.withChroma(strength / 100.0).turned(hue.toDouble())
    return if (brightness == 0) turned else turned.at((lab.l * (1 + brightness / 100.0)).coerceIn(0.0, 1.0))
}

/** The same colour, lighter or darker. */
internal fun Lab.at(lightness: Double): Lab {
    // A dark colour that is made lighter needs more strength to look the same
    val lift = (lightness / max(l, 0.12)).coerceIn(1.0, 2.2)
    // Yellow made darker would be a dirty olive, so it turns to amber
    val yellow = (1 - abs(hue - 95) / 30).coerceIn(0.0, 1.0) * ((l - lightness) / 0.2).coerceIn(0.0, 1.0)
    return Lab(lightness, a, b).withChroma(lift).turned(-32 * yellow)
}

/** The colours of the app for the background, the most important one first. Never empty. */
internal fun groundColours(icon: SourceIcon, style: Style): List<Lab> =
    icon.appColours.map { allowed(style.changed(oklab(it))).inGamut() }.ifEmpty { listOf(oklab(style.neutral)) }

/** The colours of the app as they are, for a logo. Never empty. */
internal fun logoColours(icon: SourceIcon, style: Style): List<Lab> =
    icon.appColours.map { style.changed(oklab(it)) }.ifEmpty { listOf(oklab(style.neutral)) }

/** Lighter ([step] above 0) or darker. In real light the light side is warmer and the dark one colder. */
private fun neighbour(colour: Lab, step: Double): Lab {
    val target = if (step > 0) 100.0 else 280.0
    val way = (target - colour.hue + 180).mod(360.0) - 180
    var turn = sign(way) * minOf(abs(way), abs(step) * 190)
    // A dark orange is brown, so a dark red stays red
    if (colour.hue < 45 && turn > 0) turn = minOf(turn, max(0.0, 34 + (colour.l + step - 0.60) * 260 - colour.hue))
    return Lab(colour.l + step, colour.a, colour.b).turned(turn)
}

/**
 * The first [n] of [colours]. Missing ones are made from those there are: lighter and darker
 * neighbours. [fit] moves a colour into the range that is allowed for this use.
 */
internal fun complete(colours: List<Lab>, n: Int, fit: (Lab) -> Lab): List<Lab> {
    if (colours.size >= n) return colours.take(n)
    if (colours.size == 1) {
        // Evenly around the one colour, moved up or down where there is no room
        val spread = if (n == 2) 0.075 else 0.105
        val colour = colours[0]
        val lowest = fit(colour.copy(l = 0.0)).l
        val highest = fit(colour.copy(l = 1.0)).l
        val room = max(highest - spread, lowest + spread)
        val middle = colour.l.coerceIn(minOf(lowest + spread, room), room)
        return List(n) { fit(neighbour(colour, middle - colour.l + spread * (1 - 2.0 * it / (n - 1)))) }
    }
    val out = colours.toMutableList()
    while (out.size < n) {
        // The neighbour that differs most from everything there is
        out += colours.flatMap { listOf(fit(neighbour(it, 0.12)), fit(neighbour(it, -0.12))) }
            .maxBy { made -> out.minOf { it.distance(made) } }
    }
    return out
}

/** In the order with the least jumps. The light end comes first, because that is where the light is. */
internal fun ordered(colours: List<Lab>): List<Lab> {
    if (colours.size < 2) return colours
    var best = colours
    var least = Double.MAX_VALUE
    fun go(done: List<Lab>, rest: List<Lab>, length: Double) {
        if (length >= least) return
        if (rest.isEmpty()) {
            best = done
            least = length
        }
        for (next in rest) go(done + next, rest - next, length + (done.lastOrNull()?.distance(next) ?: 0.0))
    }
    go(emptyList(), colours, 0.0)
    return if (best.last().l > best.first().l + 0.01) best.reversed() else best
}

private const val STEPS = 4

/**
 * Even steps from each colour to the next. A phone mixes red, green and blue, which gives a dull
 * grey between two strong colours, so there are steps in between that stay strong.
 *
 * @param closed the last colour goes back to the first one
 */
internal fun gradient(colours: List<Lab>, closed: Boolean): List<Lab> {
    val ends = if (closed) colours + colours.first() else colours
    var steps = ends.zipWithNext().flatMap { (from, to) ->
        List(STEPS) {
            val share = it / STEPS.toDouble()
            val mixed = mix(from, to, share)
            val wanted = mix(from.chroma, to.chroma, share)
            mixed.withChroma((wanted / max(mixed.chroma, 1e-4)).coerceIn(1.0, 2.6).pow(0.85))
        }
    } + ends.last()
    // Round off the bends at the middle colours, which would show as bright or dark lines
    if (ends.size > 2) {
        val last = steps.lastIndex
        val old = steps
        steps = old.indices.map { i ->
            val before = if (i > 0) old[i - 1] else if (closed) old[last - 1] else old[0]
            val after = if (i < last) old[i + 1] else if (closed) old[1] else old[last]
            if (!closed && (i == 0 || i == last)) old[i] else mix(old[i], mix(before, after, 0.5), 0.5)
        }
    }
    return steps
}
