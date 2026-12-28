package red.elevated.shadow.engine

/** A colour at one place of a gradient. [resource] is a colour of the system as in [Paint.Named], or 0. */
data class Stop(val offset: Float, val colour: Int, val resource: Int = 0)

/** What a path is filled with. Colours are ARGB, places are on the canvas of 2080 x 2080. */
sealed interface Paint {

    data class Flat(val argb: Int) : Paint

    /**
     * A colour of the system, such as @android:color/system_accent1_600. The pack refers to it, so
     * it follows the wallpaper. [fallback] is its value right now, for the preview.
     */
    data class Named(val resource: Int, val fallback: Int) : Paint

    data class Linear(
        val x0: Float,
        val y0: Float,
        val x1: Float,
        val y1: Float,
        val stops: List<Stop>,
    ) : Paint

    data class Radial(val cx: Float, val cy: Float, val r: Float, val stops: List<Stop>) : Paint

    /** Once around the centre, clockwise, beginning at its right hand side. */
    data class Sweep(val cx: Float, val cy: Float, val stops: List<Stop>) : Paint
}
