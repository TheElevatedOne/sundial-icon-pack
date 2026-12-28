package red.elevated.shadow.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DrawTest {

    private fun draw(icon: String, style: Style, dark: Boolean = false) = draw(TestIcons[icon], style, dark)

    private fun DrawnIcon.paints(role: Role) = layers.filter { it.role == role }.map { it.paint }

    private fun DrawnIcon.logo() = assertIs<Paint.Flat>(paints(Role.LOGO).single()).argb

    /** The colours of the ground where logos are. */
    private fun DrawnIcon.behind() = Backdrop(paints(Role.GROUND))

    /** Places over the whole circle. */
    private val places = (-8..8).flatMap { x -> (-8..8).map { y -> MIDDLE + x * 100 to MIDDLE + y * 100 } }
        .filter { (x, y) -> hypot(x - MIDDLE, y - MIDDLE) < RADIUS }

    private fun List<Paint>.at(place: Pair<Double, Double>) =
        fold(BLACK) { under, paint -> blend(under, paint.at(place.first, place.second)) }

    @Test
    fun `the standard style is the icon as it is`() {
        for (icon in TestIcons.all) {
            val drawn = draw(icon, Style(), dark = false)
            assertEquals(icon.layers.map { it.role to it.paint }, drawn.layers.map { it.role to it.paint }, icon.name)
            assertEquals(icon.layers.filter { it.role == Role.LOGO || it.role == Role.SHADOW }.map { it.path },
                drawn.layers.filter { it.role == Role.LOGO || it.role == Role.SHADOW }.map { it.path })
            assertNull(drawn.clip)
        }
    }

    @Test
    fun `backgrounds with colours of the app are never close to white or black`() {
        for (icon in TestIcons.all) for (count in 1..4) for (form in Form.entries) for (change in listOf(Style(), Style(brightness = 40, strength = 200), Style(brightness = -40, hue = 77))) {
            val drawn = draw(icon, change.copy(ground = Ground.APP, groundCount = count, groundForm = form), dark = false)
            for (place in places) {
                val lab = oklab(drawn.paints(Role.GROUND).at(place))
                assertTrue(lab.l in 0.46..0.87, "${icon.name}, $count, $form: $lab")
            }
        }
    }

    @Test
    fun `more colours are more colours`() {
        for (icon in TestIcons.all) for (count in 2..4) {
            val paint = assertIs<Paint.Linear>(draw(icon, Style(ground = Ground.APP, groundCount = count), false).paints(Role.GROUND).single())
            val labs = paint.stops.map { oklab(it.colour) }
            assertTrue(labs.first().distance(labs.last()) > 0.06, "${icon.name} has no visible gradient: $labs")
            // No jump that would show as an edge
            for ((a, b) in labs.zipWithNext()) assertTrue(a.distance(b) < 0.2, "${icon.name}, $count: jump from $a to $b")
        }
    }

    @Test
    fun `a sweep closes`() {
        for (count in 2..4) for (angle in listOf(0, 45, 90, 200)) {
            val paint = assertIs<Paint.Sweep>(
                draw("four", Style(ground = Ground.APP, groundCount = count, groundForm = Form.SWEEP, groundAngle = angle)).paints(Role.GROUND).single()
            )
            assertEquals(paint.stops.first().colour, paint.stops.last().colour)
            assertEquals(0f, paint.stops.first().offset)
            assertEquals(1f, paint.stops.last().offset)
            assertTrue(paint.stops.zipWithNext().all { (a, b) -> a.offset < b.offset })
        }
    }

    @Test
    fun `accents can be read and keep their hue`() {
        val grounds = listOf(
            Style(ground = Ground.DARK), Style(ground = Ground.DARK, tint = 100), Style(ground = Ground.LIGHT),
            Style(ground = Ground.LIGHT, tint = 100), Style(ground = Ground.APP), Style(ground = Ground.OWN, groundColours = listOf(0xFF808080.toInt())),
        )
        for (icon in TestIcons.all) for (ground in grounds) for (count in 1..4) {
            val drawn = draw(icon, ground.copy(logo = Logo.APP, logoCount = count), false)
            val logo = drawn.paints(Role.LOGO).single()
            for (r in listOf(0.0, 200.0)) for (side in listOf(-1, 1)) {
                val colour = logo.at(MIDDLE + side * r, MIDDLE + side * r)
                assertTrue(drawn.behind().contrast(colour) > 2.7, "${icon.name} on ${ground.ground}: ${drawn.behind().contrast(colour)}")
            }
            if (count > 1 || icon.appColours.isEmpty()) continue
            val was = oklab(icon.appColours[0])
            val now = oklab(drawn.logo())
            val turn = abs((was.hue - now.hue + 180).mod(360.0) - 180)
            // Yellow made darker becomes amber, everything else stays
            assertTrue(turn < if (was.hue in 65.0..125.0) 36 else 8, "${icon.name} on ${ground.ground}: hue ${was.hue} became ${now.hue}")
            assertTrue(drawn.behind().contrast(drawn.logo()) >= 2.95)
        }
    }

    @Test
    fun `white and dark change places when nobody could see them`() {
        assertEquals(WHITE, draw("green_cross", Style(ground = Ground.DARK)).logo())
        assertNotEquals(WHITE, draw("green_cross", Style(ground = Ground.LIGHT)).logo())
        assertEquals(WHITE, draw("yellow_ring", Style()).logo())
        assertEquals(WHITE, draw("green_cross", Style(ground = Ground.DARK, logo = Logo.DARK)).logo())
        assertNotEquals(WHITE, draw("green_cross", Style(logo = Logo.DARK)).logo())
        // An app without colours
        assertEquals(WHITE, draw("grey_cross", Style(ground = Ground.DARK, logo = Logo.APP)).logo())
        assertEquals(0xFFFF00FF.toInt(), draw("grey_cross", Style(ground = Ground.DARK, logo = Logo.APP, neutral = 0xFFFF00FF.toInt())).logo())
    }

    @Test
    fun `own colours are taken exactly`() {
        val style = Style(ground = Ground.OWN, groundColours = listOf(0xFFFEFEFE.toInt()), logo = Logo.OWN, logoColours = listOf(0xFFFDFDFD.toInt()))
        val drawn = draw("four", style)
        assertEquals(listOf<Paint>(Paint.Flat(0xFFFEFEFE.toInt())), drawn.paints(Role.GROUND))
        assertEquals(0xFFFDFDFD.toInt(), drawn.logo())
        val gradient = draw("four", style.copy(groundColours = listOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt()), groundSwapped = true))
        val paint = assertIs<Paint.Linear>(gradient.paints(Role.GROUND).single())
        assertEquals(0xFF0000FF.toInt(), paint.stops.first().colour)
        assertEquals(0xFFFF0000.toInt(), paint.stops.last().colour)
    }

    private fun shadow(style: Style) = assertIs<Paint.Linear>(draw("green_cross", style).paints(Role.SHADOW).single()).stops[0].colour ushr 24

    @Test
    fun `the shadow gets stronger on dark grounds and with its setting`() {
        assertEquals(0x1F, shadow(Style()))
        assertEquals(61, shadow(Style(shadow = 200)), "twice the standard: 0.24")
        assertEquals(0x08, shadow(Style(shadow = 0)), "never off")
        assertTrue(shadow(Style(ground = Ground.DARK)) in 65..87)
        assertEquals(87, shadow(Style(ground = Ground.OWN, groundColours = listOf(BLACK))))
        assertEquals(153, shadow(Style(ground = Ground.DARK, shadow = 400)), "at most 0.6")
    }

    @Test
    fun `day and night`() {
        val style = Style(ground = Ground.DAY_NIGHT)
        assertTrue(style.hasNight)
        assertEquals(listOf<Paint>(Paint.Flat(style.lightShade)), draw("two", style, dark = false).paints(Role.GROUND))
        assertEquals(listOf<Paint>(Paint.Flat(style.darkShade)), draw("two", style, dark = true).paints(Role.GROUND))
        for (preset in Presets.all.filterNot { it.style.hasNight }) assertEquals(draw("two", preset.style, false), draw("two", preset.style, true))
    }

    @Test
    fun `colours of the system are referred to`() {
        val style = Style(ground = Ground.SYSTEM, groundCount = 2, logo = Logo.SYSTEM)
        val phone = SystemColours { 0xFF000000.toInt() or (it and 0xFFFF) * 97 }
        val drawn = draw(TestIcons["two"], style, dark = false, phone)
        val ground = assertIs<Paint.Linear>(drawn.paints(Role.GROUND).single())
        assertEquals(listOf(0x0106003f, 0x01060059), ground.stops.map { it.resource })
        assertIs<Paint.Named>(drawn.paints(Role.LOGO).single())
        // Before Android 12 there are none
        assertTrue(assertIs<Paint.Linear>(draw("two", style).paints(Role.GROUND).single()).stops.all { it.resource == 0 })
    }

    @Test
    fun `no shape leaves the canvas and no logo the shape`() {
        for (shape in Shape.entries) for (size in listOf(80, 100, 112)) for (corner in listOf(0, 45, 100)) for (icon in TestIcons.all) {
            val style = Style(shape = shape, size = size, corner = corner, logoSize = 130, ring = Ring.THICK)
            val outline = Outline(style)
            if (shape != Shape.LAUNCHER) for (angle in 0..62) assertTrue(outline.reach(angle / 10.0) < 1040, "$shape at $size")
            val drawn = draw(icon, style, false)
            val logo = drawn.layers.last { it.role == Role.LOGO }
            val clip = assertNotNull(drawn.clip)
            assertTrue(drawn.layers.filter { it.role == Role.SHADOW }.all { it.clipped }, "$shape: the shadow is not cut")
            if (shape == Shape.LAUNCHER) continue
            // Every point of the logo is inside
            transform(logo.path, object : Mapping {
                override fun x(x: Double, y: Double) = x.also {
                    val px = MIDDLE + (x - MIDDLE) * logo.scale
                    val py = MIDDLE + (y - MIDDLE) * logo.scale
                    val r = hypot(px - MIDDLE, py - MIDDLE)
                    val (rimX, rimY) = outline.rim(MIDDLE, MIDDLE, (px - MIDDLE) / r, (py - MIDDLE) / r)
                    assertTrue(r < hypot(rimX - MIDDLE, rimY - MIDDLE) + 14, "${icon.name} on $shape $size $corner: $px, $py is outside ($clip)")
                }

                override fun y(x: Double, y: Double) = y
            })
        }
    }

    @Test
    fun `an open logo reaches the rim`() {
        assertTrue(TestIcons["blue_stem"].open)
        for (shape in Shape.entries - Shape.LAUNCHER) for (logoSize in listOf(70, 100, 130)) {
            val style = Style(shape = shape, logoSize = logoSize)
            val logo = draw("blue_stem", style).layers.last { it.role == Role.LOGO }
            var lowest = 0.0
            transform(logo.path, object : Mapping {
                override fun x(x: Double, y: Double) = x
                override fun y(x: Double, y: Double) = y.also { lowest = maxOf(lowest, MIDDLE + (y - MIDDLE) * logo.scale) }
            })
            val rim = Outline(style).rim(MIDDLE, MIDDLE, 0.0, 1.0).second
            assertTrue(abs(lowest - rim) < 70, "$shape, $logoSize %: the logo ends at $lowest, the shape at $rim")
        }
    }

    @Test
    fun `any style can be drawn`() {
        val random = Random(7)
        fun <T> List<T>.any() = this[random.nextInt(size)]
        fun colours() = List(random.nextInt(6)) { random.nextInt() }
        repeat(2000) {
            val style = Style(
                Ground.entries.any(), random.nextInt(-1, 7), colours(), random.nextInt(), random.nextInt(), random.nextInt(-20, 130), Form.entries.any(),
                random.nextInt(-400, 400), random.nextBoolean(), Logo.entries.any(), random.nextInt(0, 6), colours(), Form.entries.any(),
                random.nextInt(-400, 400), random.nextBoolean(), random.nextInt(0, 200), random.nextInt(-10, 300), random.nextInt(-60, 60),
                random.nextInt(-300, 300), random.nextInt(), SystemLook.entries.any(), Shape.entries.any(), random.nextInt(-10, 120), random.nextInt(50, 150),
                Ring.entries.any(), RingColour.entries.any(), random.nextInt(), random.nextInt(0, 600),
            )
            val drawn = draw(TestIcons.all.any(), style, random.nextBoolean())
            assertTrue(drawn.layers.count { it.role == Role.LOGO } >= 1)
            for (layer in drawn.layers) {
                assertTrue(layer.path.startsWith("M") && layer.path.endsWith("z"), layer.path)
                val stops = when (val paint = layer.paint) {
                    is Paint.Linear -> paint.stops
                    is Paint.Radial -> paint.stops
                    is Paint.Sweep -> paint.stops
                    else -> continue
                }
                assertTrue(stops.size >= 2 && stops.all { it.offset in 0f..1f } && stops.zipWithNext().all { (a, b) -> a.offset <= b.offset }, "$stops")
            }
        }
    }
}
