package red.elevated.shadow.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import red.elevated.shadow.engine.apk.IconXml

class PackWriterTest {

    private companion object {
        val KEY = TestKey("EC")
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
    }

    /** A finished pack, taken apart again. */
    private class Pack(val apk: ByteArray) {
        val files: Map<String, ByteArray> = LinkedHashMap<String, ByteArray>().apply {
            ZipInputStream(ByteArrayInputStream(apk)).use { zip ->
                generateSequence { zip.nextEntry }.forEach { check(put(it.name, zip.readBytes()) == null) { "${it.name} is there twice" } }
            }
        }
        val table = CompiledTable(files.getValue("resources.arsc"))

        fun xml(name: String) = CompiledXml(files.getValue(name))

        fun id(type: String, name: String) = table.entries.first { it.type.startsWith(type) && it.name == name }.id

        /** Reads an icon as a start screen does. */
        fun icon(name: String, night: Boolean = false): SourceIcon = read(name, table.value(id("drawable", name), night), night)

        fun read(name: String, entry: CompiledTable.Entry, night: Boolean): SourceIcon {
            // The files have no names for the roles, so all paths come back as logos
            return SourceIcon.read(name, Resolving(xml(entry.text.orEmpty()), night)) { reference ->
                val value = table.value(reference.drop(1).toInt(), night)
                readPaint(xml(value.text.orEmpty()))
            }
        }

        /** A colour resource that is a plain colour gives its value, as it does on Android. */
        inner class Resolving(private val xml: CompiledXml, private val night: Boolean) : XmlSource by xml {
            override fun value(namespace: String?, attribute: String): String? {
                val text = xml.value(namespace, attribute) ?: return null
                if (attribute != "fillColor" || !text.startsWith("@") || text.drop(1).toInt() ushr 24 != 0x7F) return text
                val value = table.value(text.drop(1).toInt(), night)
                return if (value.valueType == 0x1C) "#" + Integer.toHexString(value.data) else text
            }
        }
    }

    private fun pack(
        icons: Int = 0,
        filter: AppFilter = AppFilter(emptyList()),
        categories: List<IconCategory> = emptyList(),
        content: PackWriter.() -> Unit,
    ): Pack {
        val out = ByteArrayOutputStream()
        val info = PackInfo("shadow.elevated.red.custom", "Own & \"new\" colours ü", 123_456, "1.2", 37, icons = icons)
        PackWriter(out, info, KEY.key, KEY.certificate).apply(content).finish(filter, categories)
        return Pack(out.toByteArray())
    }

    /** What the layers look like on a grid of points, without their roles. */
    private fun assertSameLook(expected: DrawnIcon, actual: SourceIcon, most: Int, what: String) {
        assertEquals(expected.layers.size, actual.layers.size, what)
        for ((wanted, got) in expected.layers.zip(actual.layers)) {
            assertEquals(wanted.evenOdd, got.evenOdd, what)
            for (x in 200..1900 step 170) for (y in 200..1900 step 170) {
                // The scale of a layer became part of the paths and gradients
                val fromX = MIDDLE + (x - MIDDLE) / wanted.scale
                val fromY = MIDDLE + (y - MIDDLE) / wanted.scale
                val one = wanted.paint.at(fromX, fromY)
                val other = got.paint.at(x.toDouble(), y.toDouble())
                val difference = listOf(24, 16, 8, 0).maxOf { abs((one ushr it and 255) - (other ushr it and 255)) }
                assertTrue(difference <= most, "$what: ${wanted.role} at $x, $y: ${one.toUInt().toString(16)} became ${other.toUInt().toString(16)}")
            }
            assertTrue(abs(farthest(wanted.path) * wanted.scale - farthest(got.path)) < 3, "$what: the path of ${wanted.role} changed its size")
        }
    }

    private val styles = Presets.all.map { it.style } + listOf(
        Style(ground = Ground.APP, groundCount = 3, groundForm = Form.SWEEP, logo = Logo.APP, logoCount = 2),
        Style(ground = Ground.APP, groundCount = 2, groundForm = Form.CIRCLE, shape = Shape.HEXAGON, logoSize = 80, logo = Logo.ICON),
        Style(strength = 170, hue = 33, shape = Shape.FLOWER, size = 90, ring = Ring.THICK, ringColour = RingColour.APP, shadow = 300),
    )

    @Test
    fun `icons come back as they were drawn`() {
        for (style in styles) {
            val pack = pack {
                for (icon in TestIcons.all) addIcon(icon.name, draw(icon, style, false), draw(icon, style, true))
            }
            for (icon in TestIcons.all) for (night in listOf(false, true)) {
                assertSameLook(draw(icon, style, night), pack.icon(icon.name, night), 1, "${icon.name}, night $night, ${style.toJson()}")
            }
        }
    }

    @Test
    fun `day and night share one file`() {
        val style = Style(ground = Ground.DAY_NIGHT, logo = Logo.ICON)
        val pack = pack { for (icon in TestIcons.all) addIcon(icon.name, draw(icon, style, false), draw(icon, style, true)) }
        assertEquals(TestIcons.all.size, pack.files.keys.count { it.startsWith("res/drawable/") })
        assertTrue(pack.files.keys.none { "night" in it })
        // Android has to know that these colours change with the night
        val colours = pack.table.entries.filter { it.type == "color" && it.config == mapOf(29 to 0x20) }.map { it.id }
        assertTrue(colours.isNotEmpty() && colours.all { pack.table.flags[it] == 0x0200 })
    }

    @Test
    fun `no style needs two files for an icon`() {
        // A pack with all icons only fits into an APK with one file for each
        val phone = SystemColours { id -> (255 - (id - 0x01060037) % 13 * 21) * 0x010101 or BLACK }
        for (ground in Ground.entries) for (logo in Logo.entries) for (count in 1..4) for (form in Form.entries) for (colour in RingColour.entries) {
            val style = Style(
                ground = ground, groundCount = count, groundForm = form, tint = 25 * count, logo = logo, logoCount = count, logoForm = form,
                ring = Ring.THIN, ringColour = colour, systemLook = if (count % 2 == 0) SystemLook.SOFT else SystemLook.STRONG,
                shape = Shape.entries[(count + form.ordinal * 4) % Shape.entries.size],
            )
            if (!style.hasNight) continue
            for (icon in TestIcons.all) for (system in listOf(phone, SystemColours.NONE)) {
                assertTrue(IconXml.sameForm(draw(icon, style, false, system), draw(icon, style, true, system)), "${icon.name} in $style")
            }
        }
    }

    @Test
    fun `another form at night is a file of its own`() {
        val pack = pack { addIcon("x", draw(TestIcons["two"], Style(), false), draw(TestIcons["four"], Style(shape = Shape.SQUARE), false)) }
        assertEquals("res/drawable-night/x.xml", pack.table.value(pack.id("drawable", "x"), night = true).text)
        assertSameLook(draw(TestIcons["four"], Style(shape = Shape.SQUARE), false), pack.icon("x", true), 1, "night")
        assertSameLook(draw(TestIcons["two"], Style(), false), pack.icon("x", false), 1, "day")
    }

    @Test
    fun `equal files and gradients are there once`() {
        val pack = pack {
            for (i in 1..20) for (icon in TestIcons.all) addIcon("${icon.name}_$i", draw(icon, Style(), false))
        }
        assertEquals(TestIcons.all.size, pack.files.keys.count { it.startsWith("res/drawable/") })
        // light, shadow, spot and ramp
        assertEquals(4, pack.files.keys.count { it.startsWith("res/color/") })
        assertEquals(20 * TestIcons.all.size, pack.table.entries.count { it.type == "drawable" })
    }

    @Test
    fun `colours of the system are references`() {
        val style = Style(ground = Ground.SYSTEM, groundCount = 2, logo = Logo.SYSTEM, systemLook = SystemLook.SOFT)
        // Each family goes from white to black in 13 steps
        val phone = SystemColours { id -> (255 - (id - 0x01060037) % 13 * 21) * 0x010101 or BLACK }
        val pack = pack { addIcon("x", draw(TestIcons["two"], style, false, phone), draw(TestIcons["two"], style, true, phone)) }
        val gradients = pack.files.filterKeys { it.startsWith("res/color/") }.values.joinToString { CompiledXml(it).print() }
        assertTrue("android:color=@${0x0106003A}" in gradients && "android:color=@${0x01060041}" in gradients, gradients)
        val logo = pack.table.entries.filter { it.type == "color" && it.valueType == 1 }.map { it.data }
        assertEquals(listOf(0x01060040, 0x0106003B), logo, "accent1_700 by day, 200 at night")
    }

    @Test
    fun `adaptive icons`() {
        val style = Style(shape = Shape.LAUNCHER, ground = Ground.APP, groundCount = 2)
        val pack = pack { addIcon("x", draw(TestIcons["two"], style, false)) }
        val text = pack.xml("res/drawable/x.xml").print().lines()
        assertEquals("adaptive-icon", text[0])
        assertEquals(listOf("  background", "  foreground", "  monochrome"), text.filter { it.startsWith("  ") && it[2] != ' ' })
        assertEquals(3, text.count { it == "    vector android:height=108.0dip android:width=108.0dip android:viewportWidth=2646.0 android:viewportHeight=2646.0" })
        assertEquals(3, text.count { it == "      group android:translateX=283.0 android:translateY=283.0" })
        // Ground and light, shadow and logo, logo
        assertEquals(5, text.count { it.trim().startsWith("path ") })
        assertTrue("fillColor=#ff000000" in text.last { it.trim().startsWith("path ") })
    }

    @Test
    fun `lists for the start screens`() {
        val filter = AppFilter(
            listOf(AppIcon("ComponentInfo{a.b/a.b.Main}", "x")), listOf(AppCalendar("ComponentInfo{c/d}", "calendar_")),
            listOf("back1", "back2"), scale = 0.6f,
        )
        val pack = pack(filter = filter, categories = listOf(IconCategory("Music & \"more\" <3", listOf("x", "y")))) { addIcon("x", draw(TestIcons["two"], Style(), false)) }
        for (xml in listOf(pack.xml("res/xml/appfilter.xml"), TextXml(pack.files.getValue("assets/appfilter.xml").decodeToString()))) {
            val read = AppFilter.read(xml)
            assertEquals(filter.icons, read.icons)
            assertEquals(filter.calendars, read.calendars)
            assertEquals(filter.back, read.back)
            assertEquals(filter.scale, read.scale)
        }
        assertEquals("resources\n  category title=Music & \"more\" <3\n  item drawable=x\n  item drawable=y\n", pack.xml("res/xml/drawable.xml").print())
        assertTrue("<category title=\"Music &amp; &quot;more&quot; &lt;3\"/>" in pack.files.getValue("assets/drawable.xml").decodeToString())
        assertEquals("res/xml/appfilter.xml", pack.table.value(pack.id("xml", "appfilter")).text)
    }

    @Test
    fun `manifest and own icon`() {
        val pack = pack { }
        val text = pack.xml("AndroidManifest.xml").print()
        val icon = pack.id("mipmap", "ic_launcher")
        for (line in listOf(
            "manifest android:versionCode=123456 android:versionName=1.2 package=shadow.elevated.red.custom",
            "uses-sdk android:minSdkVersion=24 android:targetSdkVersion=37",
            "application android:label=Own & \"new\" colours ü android:icon=@$icon android:hasCode=false android:allowBackup=false",
            "activity android:label=Own & \"new\" colours ü android:name=android.app.Activity android:exported=true",
            "category android:name=com.teslacoilsw.launcher.THEME",
        )) assertTrue(text.lines().any { it.trim() == line }, "$line is missing in\n$text")
        assertEquals("shadow.elevated.red.custom", pack.table.packageName)
        val files = pack.table.entries.filter { it.id == icon }.associate { it.config to it.text }
        assertEquals(mapOf(emptyMap<Int, Int>() to "res/mipmap/ic_launcher.xml", mapOf(24 to 26) to "res/mipmap-anydpi-v26/ic_launcher.xml"), files)
        assertTrue(pack.xml("res/mipmap-anydpi-v26/ic_launcher.xml").print().startsWith("adaptive-icon"))
    }

    @Test
    fun `pictures`() {
        val dark = PNG + 4
        val pack = pack {
            addPicture("photo", PNG)
            addPicture("two", PNG + 5, dark)
        }
        val entry = pack.table.entries.single { it.name == "photo" }
        assertEquals("res/drawable-nodpi/photo.png", entry.text)
        assertEquals(mapOf(14 to 0xFF, 15 to 0xFF), entry.config)
        assertContentEquals(PNG, pack.files["res/drawable-nodpi/photo.png"])

        val (day, night) = pack.table.entries.filter { it.name == "two" }
        assertEquals("res/drawable-nodpi/two.png" to "res/drawable-night-nodpi/two.png", day.text to night.text)
        assertEquals(entry.config to entry.config + (29 to 0x20), day.config to night.config)
        assertContentEquals(dark, pack.files[night.text])
        assertEquals(0 to 0x0200, pack.table.flags[entry.id] to pack.table.flags[day.id])
    }

    @Test
    fun `wrong names`() {
        pack {
            for (name in listOf("", "Big", "1st", "a-b", "ä", "a b")) assertFailsWith<IllegalArgumentException>(name) { addPicture(name, PNG) }
            addPicture("x", PNG)
            assertFailsWith<IllegalArgumentException> { addPicture("x", PNG) }
            // Apps whose name begins with a digit
            addPicture("_10_minute_school", PNG)
        }
    }

    @Test
    fun `very many icons share their gradients`() {
        val style = Style(ground = Ground.APP, groundCount = 3, logo = Logo.APP, logoCount = 2, logoSize = 90)
        // Room for only 8 gradients of their own
        val icons = 2500
        fun icon(i: Int) = TestIcons["two"].let { SourceIcon("i$i", intArrayOf(i * 7919 or BLACK, i * 104_729 or BLACK, i * 611_953 or BLACK), it.layers) }
        val pack = pack(icons = PackWriter.MOST_FILES - 8292 - 8) { for (i in 0 until icons) addIcon("i$i", draw(icon(i), style, false)) }
        val gradients = pack.files.filterKeys { it.startsWith("res/color/") }.values.map { readPaint(CompiledXml(it)) }
        assertTrue(gradients.count { it is Paint.Linear && it.stops.size > 2 } <= 10)
        assertTrue(gradients.size < 4096 + 20, "${gradients.size} gradients for $icons icons")
        // The colours are a little coarser, but at the same places
        var worst = 0
        for (i in 100 until 150) {
            val wanted = draw(icon(i), style, false).layers.filter { it.role == Role.GROUND }.map { it.paint }
            val got = pack.icon("i$i").layers.dropLast(3).map { it.paint }
            for (step in -8..8) {
                val place = MIDDLE + step * 70.0
                fun List<Paint>.look() = fold(BLACK) { under, paint -> blend(under, paint.at(place, place)) }
                worst = max(worst, listOf(16, 8, 0).maxOf { abs((wanted.look() ushr it and 255) - (got.look() ushr it and 255)) })
            }
        }
        assertTrue(worst < 75, "a colour is off by $worst")
    }

    @Test
    fun `an APK cannot hold more than 65535 files`() {
        val error = assertFailsWith<PackFullException> {
            pack(icons = 70_000) { for (i in 0..PackWriter.MOST_FILES) addPicture("p$i", i.toString().toByteArray()) }
        }
        assertTrue("65300" in error.message.orEmpty())
    }

    @Test
    fun `gradients are used again when no file is left`() {
        val style = Style(ground = Ground.APP, groundCount = 2)
        val icons = 1500
        fun icon(i: Int) = TestIcons["two"].let { SourceIcon("i$i", intArrayOf(i * 7919 or BLACK, i * 104_729 or BLACK), it.layers) }
        // All icons together leave only 200 files
        val pack = pack(icons = PackWriter.MOST_FILES - 300) { for (i in 0 until icons) addIcon("i$i", draw(icon(i), style, false)) }
        val gradients = pack.files.keys.count { it.startsWith("res/color/") }
        assertTrue(gradients in 150..210, "$gradients gradients")
        for (i in 1000 until 1100) {
            val wanted = draw(icon(i), style, false).layers.filter { it.role == Role.GROUND }.map { it.paint }
            val got = pack.icon("i$i").layers.filter { it.path == draw(icon(i), style, false).layers[0].path }.map { it.paint }
            assertTrue(got.size > 1, "a gradient too")
            // Where it begins it has exactly its colour, and at the other end one that is near
            fun List<Paint>.look(at: Double) = oklab(fold(BLACK) { under, paint -> blend(under, paint.at(at, at)) })
            assertTrue(wanted.look(420.0).distance(got.look(420.0)) < 0.1 && wanted.look(1660.0).distance(got.look(1660.0)) < 0.2, "$i")
        }
    }

    @Test
    fun `several threads`() {
        val pack = pack {
            List(8) { t ->
                Thread {
                    for (i in 0 until 100) for (icon in TestIcons.all) addIcon("t${t}_${i}_${icon.name}", draw(icon, Style(hue = i), false))
                }.apply { start() }
            }.forEach { it.join() }
        }
        for (icon in TestIcons.all) assertSameLook(draw(icon, Style(hue = 50), false), pack.icon("t3_50_${icon.name}"), 1, icon.name)
        assertEquals(800 * TestIcons.all.size, pack.table.entries.count { it.type == "drawable" })
    }

    @Test
    fun `long paths`() {
        // Longer than the 32,767 characters a text in UTF-8 may have
        val long = "M1040,600" + "l1 2-1-2".repeat(6000) + "z"
        val pack = pack { addIcon("x", DrawnIcon(null, listOf(Layer(Role.LOGO, long, Paint.Flat(WHITE))))) }
        assertEquals(long, pack.icon("x").layers.single().path)
        assertIs<Paint.Flat>(pack.icon("x").layers.single().paint)
    }
}
