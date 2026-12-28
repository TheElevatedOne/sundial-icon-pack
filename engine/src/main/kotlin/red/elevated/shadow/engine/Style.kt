package red.elevated.shadow.engine

/** What the background is made of. */
enum class Ground {
    /** The colours about where they are in the real icon. */
    ICON,

    /** The first [Style.groundCount] colours of the app. */
    APP,

    /** [Style.groundColours], exactly as they were picked. */
    OWN,

    /** [Style.darkShade], with [Style.tint] of the app's colour in it. */
    DARK,

    /** [Style.lightShade], with [Style.tint] of the app's colour in it. */
    LIGHT,

    /** [LIGHT] by day and [DARK] at night. */
    DAY_NIGHT,

    /** The colours that Android takes from the wallpaper, from Android 12 on. */
    SYSTEM,
}

/** What the logo is made of. White and dark change places where nobody could see them. */
enum class Logo { WHITE, DARK, AUTO, APP, ICON, OWN, SYSTEM }

/** Form of a gradient. A sweep goes around the middle and ends with the colour it began with. */
enum class Form { LINE, CIRCLE, SWEEP }

/** How the colours of the system are used: strong ones, or pale ones like Android's themed icons. */
enum class SystemLook { STRONG, SOFT }

/** Outline of the icons. With LAUNCHER the start screen cuts its own one (from Android 8 on). */
enum class Shape {
    CIRCLE, SQUIRCLE, ROUNDED, SQUARE, CUT_CORNERS, HEXAGON, OCTAGON, DIAMOND, DROP, LEAF, FLOWER, COOKIE, LAUNCHER
}

enum class Ring { NONE, THIN, THICK }

enum class RingColour { WHITE, DARK, APP, OWN }

/**
 * All settings of the look. The defaults are the look of the pack itself.
 *
 * Where light and shadow fall is no setting: the light comes from the top left, the shadow goes to
 * the bottom right and is always there. Colours are ARGB and always opaque. Values outside of the ranges in [Limits] are
 * moved into them by [checked], [fromJson] and [draw].
 */
data class Style(
    // Background
    val ground: Ground = Ground.ICON,
    /** Number of colours for [Ground.APP] (1 to 4) and [Ground.SYSTEM] (1 to 3). More than one is a gradient. */
    val groundCount: Int = 1,
    /** For [Ground.OWN]: one colour, or 2 to 4 for a gradient. */
    val groundColours: List<Int> = listOf(0xFF3D6FE0.toInt()),
    val darkShade: Int = 0xFF1F2229.toInt(),
    val lightShade: Int = 0xFFE8EAEE.toInt(),
    /** How much of the app's colour is in the dark or light background, 0 to 100 %. */
    val tint: Int = 0,
    val groundForm: Form = Form.LINE,
    /** Where the line runs to, in degrees: 0 right, 45 bottom right, 90 down. For a sweep: where it begins. */
    val groundAngle: Int = 45,
    val groundSwapped: Boolean = false,

    // Logo
    val logo: Logo = Logo.WHITE,
    /** Number of colours for [Logo.APP] (1 to 4) and [Logo.SYSTEM] (1 to 3). */
    val logoCount: Int = 1,
    /** For [Logo.OWN]: one colour, or 2 to 4 for a gradient. */
    val logoColours: List<Int> = listOf(0xFFFFC107.toInt()),
    val logoForm: Form = Form.LINE,
    val logoAngle: Int = 45,
    val logoSwapped: Boolean = false,
    /** In % of the standard size. */
    val logoSize: Int = 100,

    // Colours of the apps
    /** 0 % is grey, 100 % as it is, 200 % the strongest there is. */
    val strength: Int = 100,
    val brightness: Int = 0,
    /** Turns the hue, in degrees. */
    val hue: Int = 0,
    /** For apps that have no colour of their own. */
    val neutral: Int = NEUTRAL_GREY,

    // Colours of the system
    val systemLook: SystemLook = SystemLook.STRONG,

    // Shape and size
    val shape: Shape = Shape.CIRCLE,
    /** Size of the corners of [Shape.ROUNDED] and [Shape.CUT_CORNERS]: 0 is a square, 100 all there is. */
    val corner: Int = 45,
    /** In % of the standard size. */
    val size: Int = 100,
    val ring: Ring = Ring.NONE,
    val ringColour: RingColour = RingColour.WHITE,
    /** For [RingColour.OWN]. */
    val ringOwn: Int = 0xFFFFC107.toInt(),

    // Shadow
    /** Opacity of the long shadow in % of the standard one. */
    val shadow: Int = 100,
) {
    /** Whether [draw] gives another icon at night than by day. */
    val hasNight: Boolean
        get() = ground == Ground.DAY_NIGHT || ground == Ground.SYSTEM || logo == Logo.SYSTEM

    /** The same with every value in its range. */
    fun checked(): Style = copy(
        groundCount = groundCount.coerceIn(Limits.COUNT),
        groundColours = colours(groundColours),
        darkShade = opaque(darkShade),
        lightShade = opaque(lightShade),
        tint = tint.coerceIn(Limits.TINT),
        groundAngle = groundAngle.mod(360),
        logoCount = logoCount.coerceIn(Limits.COUNT),
        logoColours = colours(logoColours),
        logoAngle = logoAngle.mod(360),
        logoSize = logoSize.coerceIn(Limits.LOGO_SIZE),
        strength = strength.coerceIn(Limits.STRENGTH),
        brightness = brightness.coerceIn(Limits.BRIGHTNESS),
        hue = hue.coerceIn(Limits.HUE),
        neutral = opaque(neutral),
        corner = corner.coerceIn(Limits.CORNER),
        size = size.coerceIn(Limits.SIZE),
        ringOwn = opaque(ringOwn),
        shadow = shadow.coerceIn(Limits.SHADOW),
    )

    fun toJson(): String = writeStyle(this)

    companion object {
        /**
         * Reads what [toJson] wrote. What is missing or unknown gets its default, so styles of older
         * and newer versions can be read. Null if the text is no JSON object.
         */
        fun fromJson(text: String): Style? = readStyle(text)

        private fun opaque(colour: Int) = colour or 0xFF000000.toInt()

        private fun colours(list: List<Int>) =
            list.take(Limits.COUNT.last).map(::opaque).ifEmpty { listOf(NEUTRAL_GREY) }
    }
}

/** Ranges of the numbers in [Style], for sliders. */
object Limits {
    /** Colours of the app, own colours. */
    val COUNT = 1..4

    /** Colours of the system. */
    val SYSTEM_COUNT = 1..3
    val TINT = 0..100
    val LOGO_SIZE = 70..130
    val STRENGTH = 0..200
    val BRIGHTNESS = -40..40
    val HUE = -180..180
    val CORNER = 0..100
    val SIZE = 80..112

    /** Never 0: the shadow is what the pack is about. */
    val SHADOW = 25..400
}

/** The slate grey that black, white and grey apps have in the standard look. */
const val NEUTRAL_GREY: Int = 0xFF666C74.toInt()
