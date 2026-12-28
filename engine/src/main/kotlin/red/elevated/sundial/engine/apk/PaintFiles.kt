package red.elevated.sundial.engine.apk

import red.elevated.sundial.engine.Paint
import red.elevated.sundial.engine.Stop

/**
 * Colours and gradients of the icons as resources. A gradient has to be a file of its own, so equal
 * ones are written only once.
 *
 * @param write puts a file into the APK and returns its path as a value
 */
internal class PaintFiles(private val table: ResourceTable, private val write: (String, ByteArray) -> Value) {

    private val files = HashMap<Paint, Value>()

    /** The colors of all fades, by what they look like in black. */
    private val fades = HashMap<Paint, HashSet<Int>>()
    private val ids = HashMap<Pair<Paint, Paint>, Value>()
    private var type = table.type("color")

    /** Number of gradients. */
    val size: Int get() = files.size

    fun knows(paint: Paint): Boolean = paint in files

    /** The fade that is there already and comes nearest to this one. Null if there is none like it. */
    fun nearest(fade: Paint): Paint? {
        if (fade in files) return fade
        val colour = fade.fadeColour() ?: return null
        val near = fades[fade.inColour(0)]?.minByOrNull { other ->
            intArrayOf(16, 8, 0).sumOf { ((other shr it and 255) - (colour shr it and 255)).let { d -> d * d } }
        }
        return near?.let(fade::inColour)
    }

    /**
     * What stands in the file of the icon for a paint.
     *
     * @param dark the paint at night. If it is another one, the colour becomes a resource with two values
     */
    fun value(light: Paint, dark: Paint): Value = when {
        light != dark || light is Paint.Linear || light is Paint.Radial || light is Paint.Sweep ->
            ids.getOrPut(light to dark) {
                // The part after the point is free, so that Google's tools still know what it is
                if (table.full(type)) type = table.type("color.${ids.size}")
                val id = table.add(type, "c${ids.size}")
                table.set(id, Config.ALWAYS, content(light))
                if (light != dark) table.set(id, Config.NIGHT, content(dark))
                Value.reference(id)
            }
        else -> content(light)
    }

    private fun content(paint: Paint): Value = when (paint) {
        is Paint.Flat -> Value.colour(paint.argb)
        is Paint.Named -> Value.reference(paint.resource)
        else -> files.getOrPut(paint) {
            paint.fadeColour()?.let { fades.getOrPut(paint.inColour(0), ::HashSet) += it }
            write("res/color/g${files.size}.xml", gradient(paint))
        }
    }

    private fun gradient(paint: Paint): ByteArray {
        val xml = BinaryXml(ATTRIBUTES).open("gradient")
        val stops: List<Stop> = when (paint) {
            is Paint.Linear -> {
                xml.set(Attribute.TYPE, Value.int(0))
                    .set(Attribute.START_X, paint.x0).set(Attribute.START_Y, paint.y0)
                    .set(Attribute.END_X, paint.x1).set(Attribute.END_Y, paint.y1)
                paint.stops
            }
            is Paint.Radial -> {
                xml.set(Attribute.TYPE, Value.int(1))
                    .set(Attribute.CENTER_X, paint.cx).set(Attribute.CENTER_Y, paint.cy)
                    .set(Attribute.GRADIENT_RADIUS, paint.r)
                paint.stops
            }
            is Paint.Sweep -> {
                xml.set(Attribute.TYPE, Value.int(2)).set(Attribute.CENTER_X, paint.cx).set(Attribute.CENTER_Y, paint.cy)
                paint.stops
            }
            is Paint.Flat, is Paint.Named -> error("no gradient")
        }
        for (stop in stops) {
            xml.open("item").set(Attribute.OFFSET, stop.offset)
                .set(Attribute.COLOR, if (stop.resource != 0) Value.reference(stop.resource) else Value.colour(stop.colour))
                .close()
        }
        return xml.close().build()
    }

    private companion object {
        val ATTRIBUTES = listOf(
            Attribute.TYPE, Attribute.CENTER_X, Attribute.CENTER_Y, Attribute.GRADIENT_RADIUS, Attribute.COLOR,
            Attribute.START_X, Attribute.START_Y, Attribute.END_X, Attribute.END_Y, Attribute.OFFSET,
        )
    }
}
