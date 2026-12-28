package red.elevated.sundial.engine.apk

import kotlin.math.atan2
import kotlin.math.hypot
import red.elevated.sundial.engine.DrawnIcon
import red.elevated.sundial.engine.Layer
import red.elevated.sundial.engine.Matrix
import red.elevated.sundial.engine.Paint
import red.elevated.sundial.engine.Role
import red.elevated.sundial.engine.Stop

/**
 * A gradient of one single color that only fades, somewhere on the canvas.
 *
 * An APK can hold 65,535 files, and each gradient is one. So such a gradient is written 1000 units
 * large at the origin, one file for all icons with this color, and in the icon a group moves, turns
 * and scales it to its [place].
 */
internal class Fade(val place: Matrix, val paint: Paint) {

    companion object {
        /** Null if [layer] has another kind of paint. Light and shadow are at the same place in all icons. */
        fun of(layer: Layer): Fade? {
            if (layer.role != Role.GROUND && layer.role != Role.LOGO) return null
            return when (val paint = layer.paint) {
                is Paint.Flat, is Paint.Named -> null
                is Paint.Linear -> {
                    if (paint.fadeColour() == null) return null
                    val dx = (paint.x1 - paint.x0).toDouble()
                    val dy = (paint.y1 - paint.y0).toDouble()
                    val scale = hypot(dx, dy) / SIZE
                    if (scale == 0.0) return null
                    val turn = Math.toDegrees(atan2(dy, dx))
                    Fade(Matrix.group(paint.x0.toDouble(), paint.y0.toDouble(), scale, scale, turn), Paint.Linear(0f, 0f, SIZE, 0f, paint.stops))
                }
                is Paint.Radial -> {
                    if (paint.fadeColour() == null || paint.r <= 0) return null
                    val scale = paint.r.toDouble() / SIZE
                    Fade(Matrix.group(paint.cx.toDouble(), paint.cy.toDouble(), scale, scale), Paint.Radial(0f, 0f, SIZE, paint.stops))
                }
                is Paint.Sweep -> {
                    if (paint.fadeColour() == null) return null
                    Fade(Matrix.group(paint.cx.toDouble(), paint.cy.toDouble(), 1.0, 1.0), Paint.Sweep(0f, 0f, paint.stops))
                }
            }
        }

        private const val SIZE = 1000f
    }
}

private val Paint.stops: List<Stop>
    get() = when (this) {
        is Paint.Linear -> stops
        is Paint.Radial -> stops
        is Paint.Sweep -> stops
        is Paint.Flat, is Paint.Named -> emptyList()
    }

/** The one color of a gradient that only fades, null for all other paints. */
internal fun Paint.fadeColour(): Int? {
    val colour = stops.firstOrNull()?.let { it.colour and 0xFFFFFF } ?: return null
    return colour.takeIf { stops.all { it.resource == 0 && it.colour and 0xFFFFFF == colour } && stops.any { it.colour ushr 24 < 255 } }
}

/** The same fade in another color. */
internal fun Paint.inColour(rgb: Int): Paint = with(stops.map { it.copy(colour = it.colour and 0xFF000000.toInt() or rgb) })

/**
 * The same icon with gradients that many icons can share, for packs with very many of them: each
 * gradient becomes a flat colour with fades over it, in 4 bits for red, green and blue each.
 *
 * @param keep gradients that exist already can stay as they are
 */
internal fun DrawnIcon.shared(keep: (Paint) -> Boolean): DrawnIcon = copy(
    layers = layers.flatMap { layer ->
        val paint = layer.paint
        val stops = paint.stops
        if (stops.isEmpty()) return@flatMap listOf(layer)
        when {
            layer.role != Role.GROUND && layer.role != Role.LOGO || keep(paint) || stops.any { it.resource != 0 } -> listOf(layer)
            Fade.of(layer) != null -> listOf(layer.copy(paint = paint.with(stops.map { it.copy(colour = coarse(it.colour)) })))
            else -> (listOf(Paint.Flat(stops[0].colour)) + fades(paint, stops)).map { layer.copy(paint = it) }
        }
    }
)

/**
 * The same icon for a pack in which no file is left for another gradient.
 *
 * @param nearest finds a fade that is there already. If there is none, only the colour below it stays
 */
internal fun DrawnIcon.withOnly(nearest: (Paint) -> Paint?): DrawnIcon = copy(
    layers = layers.mapNotNull { layer ->
        val fade = Fade.of(layer) ?: return@mapNotNull layer
        nearest(fade.paint)?.fadeColour()?.let { layer.copy(paint = layer.paint.inColour(it)) }
    }
)

private fun fades(paint: Paint, stops: List<Stop>): List<Paint> = when (paint) {
    is Paint.Linear -> {
        // One ramp after the other, each one covers what was before
        val count = minOf(5, stops.size / 2 + 1)
        val main = List(count) { stops[it * stops.lastIndex / (count - 1)] }
        main.zipWithNext().map { (from, to) ->
            fun x(offset: Float) = paint.x0 + (paint.x1 - paint.x0) * offset
            fun y(offset: Float) = paint.y0 + (paint.y1 - paint.y0) * offset
            Paint.Linear(x(from.offset), y(from.offset), x(to.offset), y(to.offset), fading(to.colour, 0f, 1f))
        }
    }
    // Only two colors, for more of them each place would need a gradient of its own
    is Paint.Radial -> listOf(paint.copy(stops = fading(stops.last().colour, 0f, 1f)))
    is Paint.Sweep -> listOf(paint.copy(stops = fading(stops[stops.size / 2].colour, 0f, 0.5f) + Stop(1f, coarse(stops[stops.size / 2].colour) and 0xFFFFFF)))
    is Paint.Flat, is Paint.Named -> emptyList()
}

private fun fading(colour: Int, from: Float, to: Float) =
    listOf(Stop(from, coarse(colour) and 0xFFFFFF), Stop(to, coarse(colour) or 0xFF000000.toInt()))

private fun Paint.with(stops: List<Stop>): Paint = when (this) {
    is Paint.Linear -> copy(stops = stops)
    is Paint.Radial -> copy(stops = stops)
    is Paint.Sweep -> copy(stops = stops)
    is Paint.Flat, is Paint.Named -> this
}

/** The nearest color with 4 bits for each channel. */
private fun coarse(argb: Int): Int {
    var out = argb ushr 24
    for (shift in intArrayOf(16, 8, 0)) out = out shl 8 or ((argb shr shift and 255) + 8) / 17 * 17
    return out
}
