package red.elevated.sundial.engine

/**
 * Which app gets which icon, as start screens read it from appfilter.xml.
 *
 * @param icons the icon of each app
 * @param calendars apps with one icon for each day of the month
 * @param back icons that a start screen may put behind the icon of an app without one of its own
 * @param mask cuts such an icon, [upon] is laid over it, [scale] is its size
 */
class AppFilter(
    val icons: List<AppIcon>,
    val calendars: List<AppCalendar> = emptyList(),
    val back: List<String> = emptyList(),
    val mask: String? = null,
    val upon: String? = null,
    val scale: Float? = null,
) {
    companion object {
        /** Reads the pack's own res/xml/appfilter.xml. */
        fun read(xml: XmlSource): AppFilter = readAppFilter(xml)
    }
}

/** @param component as in the file: "ComponentInfo{app.id/app.id.Activity}" */
data class AppIcon(val component: String, val drawable: String)

/** @param prefix the icons are named prefix1 to prefix31 */
data class AppCalendar(val component: String, val prefix: String)

/** A heading in the list from which the user picks icons in the start screen. */
class IconCategory(val title: String, val drawables: List<String>)
