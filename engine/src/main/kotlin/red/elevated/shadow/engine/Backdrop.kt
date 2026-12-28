package red.elevated.shadow.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Colour of a gradient at one point, with its alpha. */
internal fun Paint.at(x: Double, y: Double): Int {
    fun of(stops: List<Stop>, place: Double): Int {
        val next = stops.indexOfFirst { it.offset >= place }
        if (next < 0) return stops.last().colour
        if (next == 0) return stops[0].colour
        val from = stops[next - 1]
        val to = stops[next]
        val share = (place - from.offset) / max(1e-6, (to.offset - from.offset).toDouble())
        var out = 0
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val value = mix((from.colour ushr shift and 255).toDouble(), (to.colour ushr shift and 255).toDouble(), share)
            out = out shl 8 or (value + 0.5).toInt()
        }
        return out
    }
    return when (this) {
        is Paint.Flat -> argb
        is Paint.Named -> fallback
        is Paint.Linear -> {
            val dx = (x1 - x0).toDouble()
            val dy = (y1 - y0).toDouble()
            of(stops, ((x - x0) * dx + (y - y0) * dy) / max(1e-6, dx * dx + dy * dy))
        }
        is Paint.Radial -> of(stops, hypot(x - cx, y - cy) / r)
        is Paint.Sweep -> of(stops, (atan2(y - cy, x - cx) / (2 * PI)).mod(1.0))
    }
}

/** What lies behind the logo: colours from all over the area where logos are. */
internal class Backdrop(ground: List<Paint>) {

    private val brightness: List<Double>

    /** OKLab lightness, on average. */
    val lightness: Double

    init {
        val colours = PLACES.map { (x, y) -> ground.fold(BLACK) { under, paint -> blend(under, paint.at(x, y)) } }
        brightness = colours.map(::luminance)
        lightness = colours.sumOf { oklab(it).l } / colours.size
    }

    /** Whether something dark reads better on it than white. */
    val light: Boolean get() = lightness > 0.73

    /** Contrast where it is worst. */
    fun contrast(argb: Int): Double {
        val own = luminance(argb)
        return brightness.minOf { contrast(it, own) }
    }

    /**
     * Colours of one logo, each made lighter or darker just as far as needed to be read here: a
     * contrast of 3, and 4 on something dark, where thin logos look weaker. All of them go to the
     * same side, or a gradient between them would cross the colour of the ground.
     */
    fun readable(colours: List<Lab>): List<Int> {
        val least = if (lightness < 0.4) 4.0 else 3.0
        val white = contrast(WHITE)
        val black = contrast(BLACK)
        val lighter = colours.map { reach(it, least, up = true) }
        val darker = colours.map { reach(it, least, up = false) }
        fun cost(moved: List<Lab>) = colours.zip(moved).sumOf { (from, to) -> abs(to.l - from.l) }
        val up = when {
            black < least -> white >= least || white > black
            white < least -> false
            // Light logos fit the pack better, so dark ones only if they are much nearer
            else -> cost(lighter) * 0.4 <= cost(darker)
        }
        return (if (up) lighter else darker).map(::argb)
    }

    /** The colour nearest to this one that has the contrast, on one side of the ground. */
    private fun reach(colour: Lab, least: Double, up: Boolean): Lab {
        fun good(lab: Lab): Boolean {
            val argb = argb(lab)
            val own = luminance(argb)
            return contrast(argb) >= least && brightness.all { if (up) own > it else own < it }
        }
        if (good(colour)) return colour
        var near = colour.l
        var far = if (up) 1.0 else 0.0
        repeat(10) {
            val middle = (near + far) / 2
            if (good(colour.at(middle))) far = middle else near = middle
        }
        return colour.at(far)
    }

    private companion object {
        /** The middle and two rings around it. */
        val PLACES = listOf(MIDDLE to MIDDLE) + listOf(260.0, 480.0).flatMap { r ->
            List(8) {
                val angle = PI * it / 4
                MIDDLE + r * cos(angle) to MIDDLE + r * sin(angle)
            }
        }
    }
}
