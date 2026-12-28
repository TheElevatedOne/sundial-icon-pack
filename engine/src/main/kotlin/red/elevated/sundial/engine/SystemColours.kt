package red.elevated.sundial.engine

/**
 * The colours that Android takes from the wallpaper.
 *
 * On Android 12 and later: `SystemColours { id -> context.getColor(id) }`. Before that: [NONE], then
 * [draw] uses fixed blue ones.
 *
 * @param colour value of a colour resource of the system, as ARGB
 */
class SystemColours(private val colour: (Int) -> Int) {

    internal val exist: Boolean get() = this !== NONE

    /** family: 1 to 3. tone: 0 (white), 10, 50, 100, 200 to 900, 1000 (black). */
    internal fun accent(family: Int, tone: Int): Paint {
        val step = TONES.indexOf(tone)
        require(family in 1..3 && step >= 0) { "accent$family has no tone $tone" }
        val id = ACCENT1_0 + (family - 1) * TONES.size + step
        return if (exist) Paint.Named(id, colour(id)) else Paint.Flat(FIXED[family - 1][step])
    }

    companion object {
        /** For Android before 12, which has no such colors. */
        val NONE = SystemColours { 0 }

        private const val ACCENT1_0 = 0x01060037 // @android:color/system_accent1_0
        private val TONES = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)

        // What Android itself has there before a wallpaper was looked at
        private val FIXED = listOf(
            intArrayOf(
                0xFFFFFF, 0xFEFBFF, 0xEEF0FF, 0xD9E2FF, 0xB0C6FF, 0x94AAE4, 0x7A90C8,
                0x6076AC, 0x475D92, 0x2F4578, 0x152E60, 0x001945, 0x000000,
            ),
            intArrayOf(
                0xFFFFFF, 0xFEFBFF, 0xEEF0FF, 0xDCE2F9, 0xC0C6DC, 0xA4ABC1, 0x8A90A5,
                0x70778B, 0x575E71, 0x404659, 0x2A3042, 0x151B2C, 0x000000,
            ),
            intArrayOf(
                0xFFFFFF, 0xFFFBFF, 0xFFEBFA, 0xFDD7FA, 0xE0BBDD, 0xC3A0C1, 0xA886A6,
                0x8C6D8C, 0x725572, 0x593D59, 0x412742, 0x2A122C, 0x000000,
            ),
        ).map { family -> IntArray(family.size) { family[it] or 0xFF000000.toInt() } }
    }
}
