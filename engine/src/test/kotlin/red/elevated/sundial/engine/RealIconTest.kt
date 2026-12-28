package red.elevated.sundial.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import red.elevated.sundial.engine.cut.Symbols

class RealIconTest {

    private val blue = 0xFF1E60D0.toInt()

    /** A picture from a function of x and y, which go from -1 to 1. Edges are soft. */
    private fun picture(size: Int = 512, colour: (Double, Double) -> Int) = Picture(size, size, IntArray(size * size) { i ->
        val sums = IntArray(4)
        for (k in 0 until 4) {
            val argb = colour(((i % size + 0.25 + k % 2 * 0.5) / size - 0.5) * 2, ((i / size + 0.25 + k / 2 * 0.5) / size - 0.5) * 2)
            for (c in 0..3) sums[c] += argb ushr (24 - 8 * c) and 255
        }
        sums.fold(0) { all, sum -> all shl 8 or sum / 4 }
    })

    private fun star(x: Double, y: Double): Boolean {
        val angle = Math.atan2(y, x)
        return hypot(x, y) < 0.34 + 0.16 * sin(5 * angle)
    }

    @Test
    fun `a white logo on a colour`() {
        val made = RealIcon("Star", picture { x, y -> if (star(x, y)) WHITE else blue }).redraw("star")
        assertEquals(Redrawn.Kind.LOGO, made.kind)
        assertTrue(made.quality > 0.7, "${made.quality}")
        val (ground, light, shadow, logo) = made.icon.layers
        assertEquals(listOf(Role.GROUND, Role.LIGHT, Role.SHADOW, Role.LOGO), listOf(ground, light, shadow, logo).map { it.role })
        assertTrue(oklab((ground.paint as Paint.Flat).argb).distance(oklab(blue)) < 0.03)
        assertEquals(1, made.icon.appColours.size)
        // As large as all logos in the pack, and in the middle
        assertTrue(farthest(logo.path) in 380.0..760.0, "${farthest(logo.path)}")
        assertTrue(farthest(shadow.path) <= 886)
    }

    @Test
    fun `the logo keeps the place that it has in the real icon`() {
        // A disc in the middle with a flap to the left: the disc has to stay in the middle
        val made = RealIcon("x", picture { x, y -> if (hypot(x, y) < 0.4 || x in -0.6..0.0 && y in 0.1..0.3) WHITE else blue }).redraw("x")
        val xs = flattened(made.icon.layers.single { it.role == Role.LOGO }.path).flatten().map { it.x }
        assertEquals(0.6 / 0.4, (1040 - xs.min()) / (xs.max() - 1040), 0.02)
    }

    @Test
    fun `several colours make a gradient`() {
        val made = RealIcon("x", picture { x, y -> if (star(x, y)) WHITE else if (x + y < 0) 0xFFE03030.toInt() else 0xFF3050E0.toInt() }).redraw("x")
        val ground = made.icon.layers.filter { it.role == Role.GROUND }
        assertTrue(ground.size > 1, "$ground")
        assertEquals(2, made.icon.appColours.size)
        // Every part of the circle has a color that stands out on white and on black
        for (x in 300..1700 step 200) for (y in 300..1700 step 200) {
            if (hypot(x - 1040.0, y - 1040.0) > 860) continue
            val l = oklab(ground.fold(BLACK) { under, layer -> blend(under, layer.paint.at(x.toDouble(), y.toDouble())) }).l
            assertTrue(l in 0.42..0.88, "$x, $y: $l")
        }
    }

    @Test
    fun `the layer for themed icons comes first`() {
        val themed = picture(768) { x, y -> if (abs(x) < 0.3 && abs(y) < 0.1 || abs(x) < 0.1 && abs(y) < 0.3) WHITE else 0 }
        val whole = picture { x, y -> if (star(x, y)) WHITE else blue }
        val cross = RealIcon("x", whole, themed).redraw("x")
        assertEquals(Redrawn.Kind.LOGO, cross.kind)
        assertTrue(oklab((cross.icon.layers[0].paint as Paint.Flat).argb).distance(oklab(blue)) < 0.03, "the colour comes from the whole icon")
        val star = RealIcon("x", whole).redraw("x")
        assertTrue(cross.icon.layers.last().path != star.icon.layers.last().path)
        // Only a plate or nothing at all: it is no logo
        for (useless in listOf(picture(768) { _, _ -> 0 }, picture(768) { x, y -> if (hypot(x, y) < 0.6) WHITE else 0 }, picture(768) { _, _ -> WHITE })) {
            assertEquals(star.icon.layers.last().path, RealIcon("x", whole, useless).redraw("x").icon.layers.last().path)
        }
    }

    private val photo = Random(1).let { dice ->
        val spots = List(140) { doubleArrayOf(dice.nextDouble(-1.0, 1.0), dice.nextDouble(-1.0, 1.0), dice.nextDouble(0.05, 0.3)) to (dice.nextInt() or BLACK) }
        picture { x, y -> spots.lastOrNull { (s, _) -> hypot(x - s[0], y - s[1]) < s[2] }?.second ?: blue }
    }

    @Test
    fun `a painting becomes a symbol or stays a picture`() {
        val symbol = RealIcon("Chess Free", photo).redraw("x")
        assertEquals(Redrawn.Kind.SYMBOL, symbol.kind, "quality ${symbol.quality}")
        assertEquals(1, symbol.icon.layers.count { it.role == Role.GROUND }, "one colour is enough")
        val picture = RealIcon("Qwrtz", photo).redraw("x")
        assertEquals(Redrawn.Kind.PICTURE, picture.kind)
        assertTrue(picture.icon.layers.none { it.role == Role.LOGO })
        // Both can be drawn in every style
        for (preset in Presets.all) for (made in listOf(symbol, picture)) draw(made.icon, preset.style, false)
        assertEquals(1f, draw(picture.icon, Style(), false).layers.single { it.role == Role.SHADOW }.scale)
    }

    @Test
    fun `a light shape with a dark line around it is solid`() {
        fun ghost(x: Double, y: Double, more: Double) = hypot(x, y + 0.1) < 0.4 + more || abs(x) < 0.4 + more && y in -0.1..0.4 + more
        fun eye(x: Double, y: Double) = hypot(abs(x) - 0.15, y + 0.12) < 0.07
        val made = RealIcon("x", picture { x, y -> if (ghost(x, y, 0.0)) (if (eye(x, y)) BLACK else WHITE) else if (ghost(x, y, 0.05)) BLACK else blue }).redraw("x")
        assertEquals(Redrawn.Kind.LOGO, made.kind)
        val logo = filled(made.icon.layers.last().path, 208)
        // The body with two eyes, and not the line around it
        assertTrue(logo[104, 120], "the body is white")
        assertEquals(1, logo.pieces(diagonal = true).count - 1)
        assertEquals(2, (!logo).pieces(diagonal = false).count - 2, "eyes")
    }

    @Test
    fun `only a square is no logo if the name says more`() {
        val square = picture { x, y -> if (abs(x) < 0.4 && abs(y) < 0.4) WHITE else blue }
        val themes = RealIcon("Themes", square).redraw("x")
        assertEquals(Redrawn.Kind.SYMBOL, themes.kind)
        assertTrue(oklab((themes.icon.layers[0].paint as Paint.Flat).argb).distance(oklab(blue)) < 0.03, "in the colour of the icon")
        assertEquals(Redrawn.Kind.LOGO, RealIcon("Qwrtz", square).redraw("x").kind)
    }

    @Test
    fun `symbols by name`() {
        fun symbol(label: String) = Symbols.find(label)?.logo
        assertNotNull(symbol("Chess"))
        assertEquals(symbol("chess"), symbol("Schach für Kinder"))
        assertEquals(symbol("camera"), symbol("CÁMERA"))
        assertEquals(symbol("music"), symbol("Music Player"), "two words say more than one")
        assertTrue(symbol("SIM Toolkit") != symbol("city"))
        assertNull(symbol("Chessington"), "only whole words count")
        assertNull(symbol(""))
        assertNull(symbol("東京"))
    }

    @Test
    fun `strange pictures`() {
        for (icon in listOf(
            picture { _, _ -> 0 }, picture { _, _ -> WHITE }, picture { _, _ -> BLACK }, picture(1) { _, _ -> blue }, picture(48) { x, y -> if (star(x, y)) WHITE else blue },
            Picture(300, 100, IntArray(30_000) { blue }), picture(700) { x, _ -> if (x < 0) WHITE else blue },
            picture { x, y -> if (star(x, y)) blue else 0 }, picture { x, y -> if (star(x, y)) 0x40FF0000 else 0 },
        )) {
            val made = RealIcon("Qwrtz", icon).redraw("x")
            assertTrue(made.icon.layers.first().role == Role.GROUND)
            draw(made.icon, Style(), false)
        }
    }

    @Test
    fun `as text and back`() {
        for (made in listOf(
            RealIcon("x", picture { x, y -> if (star(x, y)) WHITE else if (x < 0) 0xFFE03030.toInt() else 0xFF30A0E0.toInt() }).redraw("some_name"),
            RealIcon("Qwrtz", photo).redraw("other"),
        )) {
            val back = assertNotNull(Redrawn.fromText(made.toText()))
            assertEquals(made.icon.layers, back.icon.layers)
            assertEquals(made.icon.appColours.toList(), back.icon.appColours.toList())
            assertEquals(listOf(made.kind, made.quality, made.icon.name), listOf(back.kind, back.quality, back.icon.name))
            for (cut in listOf(0, 3, 40, made.toText().length / 2)) Redrawn.fromText(made.toText().take(cut))
            assertNull(Redrawn.fromText("0" + made.toText().drop(1)), "from another version")
        }
        assertNull(Redrawn.fromText(""))
        assertNull(Redrawn.fromText("nonsense\nof two lines"))
        assertNull(Redrawn.fromText("2 LOGO 1.0 x\n\nGROUND zz"))
    }
}
