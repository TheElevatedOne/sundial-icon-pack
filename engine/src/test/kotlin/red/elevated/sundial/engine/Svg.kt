package red.elevated.sundial.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A drawn icon as SVG, to look at it on a computer. */
fun DrawnIcon.toSvg(): String {
    val defs = StringBuilder()
    val body = StringBuilder()
    clip?.let { defs.append("<clipPath id=\"clip\"><path d=\"$it\"/></clipPath>") }

    fun colour(argb: Int) = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')
    fun stops(stops: List<Stop>) = stops.joinToString("") {
        "<stop offset=\"${it.offset}\" stop-color=\"${colour(it.colour)}\" stop-opacity=\"${(it.colour ushr 24) / 255.0}\"/>"
    }

    layers.forEachIndexed { i, layer ->
        val rule = if (layer.evenOdd) " fill-rule=\"evenodd\"" else ""
        val units = "gradientUnits=\"userSpaceOnUse\""
        val fill = when (val paint = layer.paint) {
            is Paint.Flat -> "<path d=\"${layer.path}\"$rule fill=\"${colour(paint.argb)}\" fill-opacity=\"${(paint.argb ushr 24) / 255.0}\"/>"
            is Paint.Named -> "<path d=\"${layer.path}\"$rule fill=\"${colour(paint.fallback)}\"/>"
            is Paint.Linear -> {
                defs.append("<linearGradient id=\"g$i\" $units x1=\"${paint.x0}\" y1=\"${paint.y0}\" x2=\"${paint.x1}\" y2=\"${paint.y1}\">${stops(paint.stops)}</linearGradient>")
                "<path d=\"${layer.path}\"$rule fill=\"url(#g$i)\"/>"
            }
            is Paint.Radial -> {
                defs.append("<radialGradient id=\"g$i\" $units cx=\"${paint.cx}\" cy=\"${paint.cy}\" r=\"${paint.r}\">${stops(paint.stops)}</radialGradient>")
                "<path d=\"${layer.path}\"$rule fill=\"url(#g$i)\"/>"
            }
            is Paint.Sweep -> {
                // SVG has no such gradient: thin slices, cut to the path
                defs.append("<clipPath id=\"s$i\"><path d=\"${layer.path}\"${rule.replace("fill", "clip")}/></clipPath>")
                val n = 360
                val slices = (0 until n).joinToString("") {
                    val a = 2 * PI * it / n
                    val b = 2 * PI * (it + 1.6) / n
                    val middle = 2 * PI * (it + 0.5) / n
                    val c = paint.at(paint.cx + cos(middle), paint.cy + sin(middle))
                    "<path d=\"M${paint.cx} ${paint.cy}L${paint.cx + 3000 * cos(a)} ${paint.cy + 3000 * sin(a)}L${paint.cx + 3000 * cos(b)} ${paint.cy + 3000 * sin(b)}z\" fill=\"${colour(c)}\"/>"
                }
                "<g clip-path=\"url(#s$i)\">$slices</g>"
            }
        }
        val scaled = if (layer.scale == 1f) fill
        else "<g transform=\"translate(1040 1040) scale(${layer.scale}) translate(-1040 -1040)\">$fill</g>"
        body.append(if (layer.clipped) "<g clip-path=\"url(#clip)\">$scaled</g>" else scaled)
    }
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 2080 2080\"><defs>$defs</defs>$body</svg>"
}
