package red.elevated.sundial.engine

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReadIconTest {

    @Test
    fun `layers, colours and paints`() {
        val icon = TestIcons["four"]
        assertContentEquals(intArrayOf(0xE84435, 0x4285F4, 0xFBBC04, 0x34A853).map { it or BLACK }.toIntArray(), icon.appColours)
        assertEquals(listOf(Role.GROUND, Role.GROUND, Role.GROUND, Role.LIGHT, Role.SHADOW, Role.LOGO), icon.layers.map { it.role })
        assertEquals(Paint.Flat(0xFFE84435.toInt()), icon.layers[0].paint)
        assertEquals(1, icon.layers.filter { it.role == Role.GROUND }.map { it.path }.distinct().size, "every ground has the same path")
        val light = assertIs<Paint.Radial>(icon.layers[3].paint)
        assertEquals(listOf(Stop(0f, 0x2BFFFFFF), Stop(1f, 0x00FFFFFF)), light.stops)
    }

    @Test
    fun `gradients in groups are at their real place`() {
        val spot = assertIs<Paint.Radial>(TestIcons["four"].layers[1].paint)
        assertEquals(listOf(500f, 400f, 900f), listOf(spot.cx, spot.cy, spot.r))
        assertEquals(0xFFFF8800.toInt(), spot.stops[0].colour)
        val ramp = assertIs<Paint.Linear>(TestIcons["four"].layers[2].paint)
        assertEquals(listOf(300f, 1040f), listOf(ramp.x0, ramp.y0))
        // 1500 units long, turned by 30 degrees
        assertTrue(abs(ramp.x1 - 1599.04) < 0.1 && abs(ramp.y1 - 1790) < 0.1, "$ramp")
    }

    @Test
    fun `an app without a colour has none`() = assertEquals(0, TestIcons["grey_cross"].appColours.size)

    @Test
    fun `paths in groups and other canvas sizes`() {
        val ns = "xmlns:android=\"http://schemas.android.com/apk/res/android\""
        val icon = SourceIcon.read(
            "x",
            TextXml(
                "<vector $ns android:viewportWidth=\"104\" android:viewportHeight=\"104\"><group android:translateX=\"2\" android:pivotX=\"10\"" +
                    " android:pivotY=\"10\" android:rotation=\"180\"><path android:pathData=\"M0,0h10v10z\" android:fillType=\"evenOdd\" android:fillColor=\"#80123456\"/></group></vector>"
            ),
        ) { error("no gradient here") }
        // (0, 0) turned around (10, 10) is (20, 20), 2 to the right, times 20
        assertEquals(Layer(Role.LOGO, "M440,400l-200 0 0-200z", Paint.Flat(0x80123456.toInt()), evenOdd = true), icon.layers.single())
    }

    @Test
    fun `appfilter`() {
        val filter = AppFilter.read(
            TextXml(
                """<resources><iconback img1="back" img2="back2"/><scale factor="0.6"/>
                <calendar component="ComponentInfo{a/b}" prefix="calendar_"/>
                <item component="ComponentInfo{c/d}" drawable="camera"/><item component="broken"/></resources>"""
            )
        )
        assertEquals(listOf(AppIcon("ComponentInfo{c/d}", "camera")), filter.icons)
        assertEquals(listOf(AppCalendar("ComponentInfo{a/b}", "calendar_")), filter.calendars)
        assertEquals(listOf("back", "back2"), filter.back)
        assertEquals(0.6f, filter.scale)
        assertEquals(null, filter.mask)
    }
}
