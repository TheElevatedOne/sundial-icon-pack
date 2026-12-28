package red.elevated.sundial.engine

/** Width and height of the canvas that all paths and paints are made for. */
const val CANVAS = 2080

enum class Role { GROUND, LIGHT, SHADOW, LOGO, RING }

/**
 * One filled path.
 *
 * To draw it: clip to [DrawnIcon.clip] if [clipped], then scale by [scale] around the middle of the
 * canvas (1040, 1040), then fill [path] with [paint]. The scale counts for the paint too, but not
 * for the clip.
 */
data class Layer(
    val role: Role,
    val path: String,
    val paint: Paint,
    val evenOdd: Boolean = false,
    val scale: Float = 1f,
    val clipped: Boolean = false,
)

/**
 * An icon as it is in the app's own resources.
 *
 * @param appColours colours of the real app icon as ARGB, the most important one first. Empty for
 * an app without a colour of its own (black, white, grey)
 * @param layers from the bottom to the top, paints at their final place on the canvas
 */
class SourceIcon(val name: String, val appColours: IntArray, val layers: List<Layer>) {

    /** How far the logo goes from the middle at most. */
    internal val reach: Double by lazy {
        layers.filter { it.role == Role.LOGO }.maxOfOrNull { farthest(it.path) } ?: 0.0
    }

    /** Whether the logo runs out of the icon at the rim, like the f of Facebook. */
    internal val open: Boolean get() = reach >= OPEN

    companion object {
        /**
         * Reads a vector file.
         *
         * @param paint gives the gradient for a reference. The reference is the text that
         * [XmlSource.value] returned: "@" and the resource id as a decimal number on Android,
         * "@color/name" in a text file. [PaintCache] is such a function
         */
        fun read(name: String, xml: XmlSource, paint: (String) -> Paint): SourceIcon =
            readIcon(name, xml, paint)
    }
}

/**
 * An icon in the chosen look, ready to be shown or written.
 *
 * @param clip the shape that layers with [Layer.clipped] are cut to
 * @param adaptive the launcher cuts the shape. The ground then reaches beyond the canvas on all
 * sides, and [clip] is a circle as an example for the preview
 */
data class DrawnIcon(val clip: String?, val layers: List<Layer>, val adaptive: Boolean = false)
