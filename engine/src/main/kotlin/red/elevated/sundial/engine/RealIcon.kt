package red.elevated.sundial.engine

import red.elevated.sundial.engine.cut.LogoFinder
import red.elevated.sundial.engine.cut.groundPaints

/** A picture as Bitmap.getPixels gives it: the color (ARGB) of each point, row by row. */
class Picture(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size >= width * height) { "a picture of $width x $height with ${argb.size} points" }
    }
}

/**
 * The icon that an app brings itself.
 *
 * @param label name of the app as the start screen shows it
 * @param whole the icon before the launcher cuts it into its shape. Of an adaptive icon: the
 * foreground on the background, only the inner 72 of their 108 dp. 512 x 512 px are best
 * @param themed the one-colour layer of an adaptive icon (Android 13 and later), all of its 108 dp.
 * 768 x 768 px are best
 * @param game whether the system calls the app a game. Their icons are pictures more often
 */
class RealIcon(val label: String, val whole: Picture, val themed: Picture? = null, val game: Boolean = false)

/**
 * An icon in the look of the pack for an app that no list knows, see [redraw].
 *
 * @param icon draw() and PackWriter.addIcon take it like any other
 * @param kind what stands on the circle
 * @param quality how good the logo probably is, 0 to 1
 */
class Redrawn(val icon: SourceIcon, val kind: Kind, val quality: Float) {

    enum class Kind {
        /** The logo, cut out of the real icon. */
        LOGO,

        /** A symbol that fits the name of the app, because the real icon is a photo or a painting. */
        SYMBOL,

        /**
         * Nothing. [icon] only has the circle, the light and the shadow of the real icon. Whoever
         * shows it draws [RealIcon.whole] over it: into the square from [PICTURE_START] to
         * [PICTURE_END], cut to [PICTURE_CLIP]
         */
        PICTURE,
    }

    /** As text, to keep it in a file: making it takes about a second on a phone. */
    fun toText(): String = buildString {
        append(VERSION).append(' ').append(kind.name).append(' ').append(quality).append(' ').append(icon.name).append('\n')
        append(icon.appColours.joinToString(" ", transform = ::hex)).append('\n')
        for (layer in icon.layers) {
            val paint = layer.paint
            when (layer.role) {
                Role.GROUND -> append("GROUND ").append(
                    when (paint) {
                        is Paint.Linear -> "${paint.x0} ${paint.y0} ${paint.x1} ${paint.y1}" + text(paint.stops)
                        is Paint.Radial -> "${paint.cx} ${paint.cy} ${paint.r}" + text(paint.stops)
                        is Paint.Flat -> hex(paint.argb)
                        is Paint.Named, is Paint.Sweep -> error("no paint of a redrawn icon")
                    }
                )
                Role.SHADOW, Role.LOGO -> append(layer.role.name).append(' ').append(layer.path)
                Role.LIGHT, Role.RING -> continue
            }
            append('\n')
        }
    }

    private fun text(stops: List<Stop>) = stops.joinToString("") { " ${it.offset} ${hex(it.colour)}" }

    private fun hex(argb: Int) = argb.toUInt().toString(16)

    companion object {
        /** 58 % of the canvas, so that the corners stay clear of the rim. */
        const val PICTURE_START = 437
        const val PICTURE_END = 1643
        const val PICTURE_CLIP =
            "M702,437l676 0c146 0 265 119 265 265l0 676c0 146-119 265-265 265l-676 0c-146 0-265-119-265-265l0-676c0-146 119-265 265-265z"

        /** Has to grow when redraw() makes something else than before. */
        private const val VERSION = 2

        /** Null if [text] is not from [toText], or from an older version of this library. */
        fun fromText(text: String): Redrawn? = try {
            val lines = text.trim().lines()
            val (version, kind, quality, name) = lines[0].split(' ')
            val colours = lines[1].split(' ').filter { it.isNotEmpty() }.map(::colour)
            val ground = ArrayList<Paint>()
            val paths = LinkedHashMap<Role, String>()
            for (line in lines.drop(2)) {
                val content = line.substringAfter(' ')
                when (val role = Role.valueOf(line.substringBefore(' '))) {
                    Role.GROUND -> ground += paint(content.split(' '))
                    else -> paths[role] = content
                }
            }
            if (version != VERSION.toString()) null
            else Redrawn(sourceIcon(name, colours.toIntArray(), ground, paths[Role.SHADOW], paths[Role.LOGO]), Kind.valueOf(kind), quality.toFloat())
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        }

        private fun colour(text: String) = text.toUInt(16).toInt()

        private fun paint(words: List<String>): Paint {
            fun stops(from: Int) = words.drop(from).chunked(2).map { (offset, colour) -> Stop(offset.toFloat(), colour(colour)) }
            fun number(i: Int) = words[i].toFloat()
            // Offset and color of each stop follow: with four numbers before them the count is even
            return when {
                words.size == 1 -> Paint.Flat(colour(words[0]))
                words.size % 2 == 0 -> Paint.Linear(number(0), number(1), number(2), number(3), stops(4))
                else -> Paint.Radial(number(0), number(1), number(2), stops(3))
            }
        }
    }
}

/**
 * Redraws the icon of an app in the look of the pack. Slow, so not on the main thread; several at
 * the same time are fine, each needs about 40 MB.
 *
 * @param name of the drawable
 */
fun RealIcon.redraw(name: String): Redrawn {
    val found = LogoFinder(this).find()
    val icon = sourceIcon(name, found.colours.palette, groundPaints(found.colours.field), found.shadow, found.logo)
    return Redrawn(icon, found.kind, found.quality.toFloat())
}

private const val CIRCLE = "M1040,158a882,882 0 1 0 1,0z"

/** Light and shadow are the same for all icons, see the files icon_light and icon_shadow of the pack. */
private fun sourceIcon(name: String, colours: IntArray, ground: List<Paint>, shadow: String?, logo: String?) = SourceIcon(
    name, colours,
    ground.map { Layer(Role.GROUND, CIRCLE, it) } +
        Layer(Role.LIGHT, CIRCLE, Paint.Radial(412f, 412f, 897f, listOf(Stop(0f, 0x2BFFFFFF), Stop(1f, 0xFFFFFF)))) +
        listOfNotNull(
            shadow?.let { Layer(Role.SHADOW, it, Paint.Linear(1040f, 1040f, 1508f, 1508f, listOf(Stop(0f, 0x1F000000), Stop(1f, 0)))) },
            logo?.let { Layer(Role.LOGO, it, Paint.Flat(WHITE)) },
        ),
)
