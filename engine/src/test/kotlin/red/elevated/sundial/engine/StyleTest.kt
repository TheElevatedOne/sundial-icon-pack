package red.elevated.sundial.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StyleTest {

    private val everything = Style(
        ground = Ground.OWN, groundCount = 3, groundColours = listOf(0xFF112233.toInt(), 0xFF00FF00.toInt()),
        darkShade = 0xFF000001.toInt(), lightShade = 0xFFFFFFFE.toInt(), tint = 33, groundForm = Form.SWEEP,
        groundAngle = 200, groundSwapped = true, logo = Logo.OWN, logoCount = 4, logoColours = listOf(0xFFABCDEF.toInt()),
        logoForm = Form.CIRCLE, logoAngle = 10, logoSwapped = true, logoSize = 130, strength = 0, brightness = -40, hue = -180,
        neutral = 0xFF445566.toInt(), systemLook = SystemLook.SOFT, shape = Shape.FLOWER, corner = 100, size = 80,
        ring = Ring.THICK, ringColour = RingColour.OWN, ringOwn = 0xFF778899.toInt(), shadow = 250,
    )

    @Test
    fun `JSON both ways`() {
        for (style in Presets.all.map { it.style } + everything) assertEquals(style, Style.fromJson(style.toJson()))
    }

    @Test
    fun `every setting is in the JSON`() {
        // A setting that was forgotten would come back with its default
        val names = Style::class.java.declaredFields.map { it.name }.filter { it != "Companion" }
        val json = everything.toJson()
        for (name in names) assert("\"$name\":" in json) { "$name is missing in $json" }
    }

    @Test
    fun `unknown and missing things get their default`() {
        assertEquals(Style(), Style.fromJson("{}"))
        assertEquals(Style(tint = 5), Style.fromJson(""" { "tint" : 5.0, "ground": "GLASS", "later": [1, {"a": null}], "hue": "x" } """))
    }

    @Test
    fun `values out of range are moved into it`() {
        val style = assertNotNull(Style.fromJson("""{"logoSize":999,"groundAngle":-45,"hue":1e9,"groundColours":[],"groundCount":0}"""))
        assertEquals(130, style.logoSize)
        assertEquals(315, style.groundAngle)
        assertEquals(180, style.hue)
        assertEquals(1, style.groundCount)
        assertEquals(Style().groundColours, style.groundColours)
    }

    @Test
    fun `other texts are no style`() {
        for (text in listOf("", "[]", "{", "{\"a\":}", "{} x", "null", "{\"a\":\"\\u12", "[".repeat(5000)))
            assertNull(Style.fromJson(text), text.take(20))
    }

    @Test
    fun `presets have different names and looks`() {
        assertEquals(Presets.all.size, Presets.all.map { it.id }.toSet().size)
        assertEquals(Presets.all.size, Presets.all.map { it.style }.toSet().size)
    }
}
