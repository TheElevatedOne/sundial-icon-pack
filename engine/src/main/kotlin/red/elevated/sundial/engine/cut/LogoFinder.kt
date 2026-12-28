package red.elevated.sundial.engine.cut

import red.elevated.sundial.engine.Picture
import red.elevated.sundial.engine.RealIcon
import red.elevated.sundial.engine.Redrawn

/** Decides what stands on the circle for an app: its logo, a symbol, or its icon as it is. */
internal class LogoFinder(private val icon: RealIcon) {

    /** Paths on the canvas and the colors of the circle. */
    class Found(val kind: Redrawn.Kind, val logo: String?, val shadow: String, val colours: IconColours, val quality: Double)

    fun find(): Found {
        // Nobody knows better than the maker of the app what its logo is in one color
        icon.themed?.let(::themedLogo)?.let { return found(it, coloursOf(icon.whole), 1.0) }
        val cut = cut(icon.whole)
        // Of 61 cut-outs with three doubts that were looked at only 7 were good
        val quality = if (cut.logo == null || cut.doubts.size > 2) 0.0 else cut.quality(icon.game)
        val symbol = Symbols.find(icon.label)
        // Only a disc or a square says nothing, a symbol does
        val plain = Doubt.PLAIN_PLATE in cut.doubts
        val good = if (symbol == null) USABLE else GOOD
        if (cut.logo != null && quality >= good && (symbol == null || !plain)) return found(cut.logo, cut.colours, quality)

        // The colors of a picture are a jumble: the most important one is enough
        val jumble = cut.doubts.any { it == Doubt.PICTURE || it == Doubt.TOO_MANY_AREAS || it == Doubt.FRAYED }
        val colours = if (!jumble) cut.colours
        else cut.colours.palette.firstOrNull()?.let { IconColours.flat(it, cut.colours.palette) } ?: IconColours.NEUTRAL
        if (symbol != null) return Found(Redrawn.Kind.SYMBOL, symbol.logo, symbol.shadow, colours, quality)
        return Found(Redrawn.Kind.PICTURE, null, pictureShadow(), IconColours(IconColours.NEUTRAL.field, cut.colours.palette), quality)
    }

    private fun found(logo: Plane, colours: IconColours, quality: Double) =
        Found(Redrawn.Kind.LOGO, logo.traced(1.0, least = 6.0), shadow(logo), colours, quality)

    private fun shadow(logo: Plane) = logo.longShadow().traced(2.5, least = 30.0)

    /** The logo in the one-colour layer. Null if there is none in it, but only a plate. */
    private fun themedLogo(layer: Picture): Plane? {
        val size = layer.width
        if (layer.height != size) return null
        // Launchers may show a little more than the inner 72 of the 108 dp
        val edge = size / 8
        val alpha = Plane(size, size, FloatArray(size * size) {
            val x = it % size
            val y = it / size
            if (x < edge || y < edge || x >= size - edge || y >= size - edge) 0f else (layer.argb[it] ushr 24) / 255f
        })
        // Some layers are see-through as a whole
        val most = alpha.data.max()
        if (most < 0.1f) return null
        val logo = alpha.map { it / most }
        val solid = logo.bits { it > 0.5f }
        val shown = size * size * 4 / 9.0
        if (solid.count() !in (0.005 * shown).toInt()..(0.75 * shown).toInt()) return null
        val middle = Bits(WORK, WORK).map {
            solid[(size / 6 + (it % WORK) * (size * 2 / 3) / WORK), (size / 6 + (it / WORK) * (size * 2 / 3) / WORK)]
        }
        if (middle.isPlate(0.0) && middle.edgeLength() < 5.2 * kotlin.math.sqrt(middle.count().toDouble())) return null

        val inside = size * 13 / 72 until size * 59 / 72
        val beyond = solid.on.indices.count { solid.on[it] && !(it % size in inside && it / size in inside) }
        return place(logo, Point(size / 2.0, size / 2.0), size * 2 / 3.0, open = beyond > 60 * (size / 864.0) * (size / 864.0)).logo
    }

    /** The shadow of the real icon itself, as it lies on the circle. */
    private fun pictureShadow(): String {
        val from = Redrawn.PICTURE_START * MASTER / red.elevated.sundial.engine.CANVAS
        val to = Redrawn.PICTURE_END * MASTER / red.elevated.sundial.engine.CANVAS
        val width = icon.whole.width
        val height = icon.whole.height
        val corner = (to - from) * 0.22
        return shadow(Plane(MASTER, MASTER, FloatArray(MASTER * MASTER) {
            val x = it % MASTER
            val y = it / MASTER
            if (x < from || y < from || x >= to || y >= to) return@FloatArray 0f
            // Round corners, as in Redrawn.PICTURE_CLIP
            val outX = maxOf(from + corner - x, x - (to - corner), 0.0)
            val outY = maxOf(from + corner - y, y - (to - corner), 0.0)
            if (outX * outX + outY * outY > corner * corner) return@FloatArray 0f
            (icon.whole.argb[(y - from) * height / (to - from) * width + (x - from) * width / (to - from)] ushr 24) / 255f
        }))
    }

    private companion object {
        /** From this quality on a cut-out comes before a symbol: those often fit the name, but not the app. */
        const val GOOD = 0.6

        /** Cut-outs that are probably worse than this are never used. */
        const val USABLE = 0.5
    }
}
