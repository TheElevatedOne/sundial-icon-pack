package red.elevated.sundial.engine.apk

import red.elevated.sundial.engine.ADAPTIVE
import red.elevated.sundial.engine.CANVAS
import red.elevated.sundial.engine.DrawnIcon
import red.elevated.sundial.engine.Layer
import red.elevated.sundial.engine.Matrix
import red.elevated.sundial.engine.Paint
import red.elevated.sundial.engine.Role
import red.elevated.sundial.engine.transform
import kotlin.math.atan2

/** Writes a drawn icon as the file of a vector drawable or, for the launcher's own shape, an adaptive icon. */
internal class IconXml(private val paints: PaintFiles, private val lock: Any) {

    private class Look(val layer: Layer, val fade: Fade?, val fill: Value)

    /**
     * @param dark the icon at night. It has to be [sameForm]
     */
    fun write(light: DrawnIcon, dark: DrawnIcon): ByteArray {
        val looks = synchronized(lock) {
            light.layers.zip(dark.layers) { day, night ->
                val fade = Fade.of(day)
                Look(day, fade, paints.value(fade?.paint ?: day.paint, Fade.of(night)?.paint ?: night.paint))
            }
        }
        val xml = BinaryXml(ATTRIBUTES)
        if (!light.adaptive) {
            vector(xml, 48, CANVAS.toFloat(), looks, light.clip)
        } else {
            val (front, back) = looks.partition { it.layer.role == Role.LOGO || it.layer.role == Role.SHADOW }
            xml.open("adaptive-icon")
            // For themed icons, which take only the outline
            val outline = front.filter { it.layer.role == Role.LOGO }.distinctBy { it.layer.path }
                .map { Look(it.layer, null, Value.colour(0xFF000000.toInt())) }
            for ((tag, part) in listOf("background" to back, "foreground" to front, "monochrome" to outline)) {
                xml.open(tag)
                vector(xml, 108, ADAPTIVE_CANVAS, part, clip = null)
                xml.close()
            }
            xml.close()
        }
        return xml.build()
    }

    /** @param canvas width and height that are shown, the middle is always the middle of the standard canvas */
    private fun vector(xml: BinaryXml, dp: Int, canvas: Float, looks: List<Look>, clip: String?) {
        xml.open("vector").set(Attribute.WIDTH, Value.dp(dp)).set(Attribute.HEIGHT, Value.dp(dp))
            .set(Attribute.VIEWPORT_WIDTH, canvas).set(Attribute.VIEWPORT_HEIGHT, canvas)
        val margin = (canvas - CANVAS) / 2
        if (margin != 0f) xml.open("group").set(Attribute.TRANSLATE_X, margin).set(Attribute.TRANSLATE_Y, margin)

        // Layers with the same clip and the same scale share a group
        var clipped = false
        var scale = 1f
        fun change(newClipped: Boolean, newScale: Float) {
            if (scale != 1f && (newScale != scale || newClipped != clipped)) {
                xml.close()
                scale = 1f
            }
            if (clipped && !newClipped) xml.close()
            if (newClipped && !clipped) xml.open("group").open("clip-path").set(Attribute.PATH_DATA, clip.orEmpty()).close()
            clipped = newClipped
            if (newScale != scale) {
                val middle = CANVAS / 2f
                xml.open("group").set(Attribute.PIVOT_X, middle).set(Attribute.PIVOT_Y, middle)
                    .set(Attribute.SCALE_X, newScale).set(Attribute.SCALE_Y, newScale)
                scale = newScale
            }
        }

        for (look in looks) {
            val layer = look.layer
            val cut = layer.clipped && clip != null
            if (look.fade == null) {
                change(cut, layer.scale)
                path(xml, look, layer.path)
            } else {
                // The group of the gradient does the scaling too
                change(cut, 1f)
                val scaling = Matrix.group(0.0, 0.0, layer.scale.toDouble(), layer.scale.toDouble(), pivotX = CANVAS / 2.0, pivotY = CANVAS / 2.0)
                place(xml, scaling * look.fade.place)
                path(xml, look, transform(layer.path, look.fade.place.inverse()))
                xml.close()
            }
        }
        change(newClipped = false, newScale = 1f)
        if (margin != 0f) xml.close()
        xml.close()
    }

    private fun place(xml: BinaryXml, matrix: Matrix) {
        val scale = matrix.scale.toFloat()
        val turn = Math.toDegrees(atan2(matrix.b, matrix.a)).toFloat()
        xml.open("group").set(Attribute.TRANSLATE_X, matrix.e.toFloat()).set(Attribute.TRANSLATE_Y, matrix.f.toFloat())
        if (scale != 1f) xml.set(Attribute.SCALE_X, scale).set(Attribute.SCALE_Y, scale)
        if (turn != 0f) xml.set(Attribute.ROTATION, turn)
    }

    private fun path(xml: BinaryXml, look: Look, data: String) {
        xml.open("path").set(Attribute.PATH_DATA, data).set(Attribute.FILL_COLOR, look.fill)
        if (look.layer.evenOdd) xml.set(Attribute.FILL_TYPE, Value.int(1))
        xml.close()
    }

    companion object {
        private const val ADAPTIVE_CANVAS = ADAPTIVE.toFloat()

        private val ATTRIBUTES = listOf(
            Attribute.HEIGHT, Attribute.WIDTH, Attribute.PIVOT_X, Attribute.PIVOT_Y, Attribute.SCALE_X, Attribute.SCALE_Y,
            Attribute.ROTATION, Attribute.VIEWPORT_WIDTH, Attribute.VIEWPORT_HEIGHT, Attribute.FILL_COLOR, Attribute.PATH_DATA,
            Attribute.TRANSLATE_X, Attribute.TRANSLATE_Y, Attribute.FILL_TYPE,
        )

        /** Whether the two only differ in their colors. Then one file is enough for day and night. */
        fun sameForm(light: DrawnIcon, dark: DrawnIcon): Boolean =
            light.adaptive == dark.adaptive && light.clip == dark.clip && light.layers.size == dark.layers.size &&
                light.layers.zip(dark.layers).all { (day, night) ->
                    day == night.copy(paint = day.paint) && Fade.of(day)?.place == Fade.of(night)?.place
                }
    }
}
