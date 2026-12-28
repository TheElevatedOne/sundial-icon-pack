package red.elevated.sundial.style

import red.elevated.sundial.engine.AppCalendar
import red.elevated.sundial.engine.AppFilter
import red.elevated.sundial.engine.AppIcon

/** The icon that launchers put behind apps without one. */
internal const val BACK = "icon_back"

/** These are always in the own pack. */
private val ALWAYS = setOf(IconEntry.FOLDERS, IconEntry.CALENDAR, IconEntry.DRAWER)

/** What the own pack consists of. */
internal class PackPlan(
    /** Names of the drawables. */
    val icons: List<String>,
    val filter: AppFilter,
    /** The same drawables by the categories of icons.tsv, for users who choose an icon in the launcher. */
    val categories: Map<String, List<String>>,
)

/**
 * @param pages what the apps on this phone open with, as in appfilter.xml
 * @param mine the icons for them, as far as there are any
 * @param chosen app id to drawable, where the user wants another icon than the standard one
 * @param entries the icons of the pack, and whether [all] of them are wanted
 * @param standard what the appfilter.xml of the pack says
 */
internal fun planPack(
    pages: List<String>,
    mine: List<AppIcon>,
    chosen: Map<String, String>,
    entries: List<IconEntry>,
    all: Boolean,
    standard: AppFilter,
): PackPlan {
    val wanted = HashSet<String>()
    val categories = LinkedHashMap<String, MutableList<String>>()
    fun take(category: String, name: String) {
        // The own pack makes its background by itself
        if (name != BACK && wanted.add(name)) categories.getOrPut(category) { ArrayList() } += name
    }
    for (icon in mine) take(IconEntry.APPS, icon.drawable)
    for (entry in entries) if (all || entry.category in ALWAYS) take(entry.category, entry.name)

    // The other pages that the pack knows. An app may open with one of them after an update
    val known = mine.mapTo(HashSet()) { it.component }
    val iconOfApp = HashMap<String, String>()
    for (icon in mine) iconOfApp.putIfAbsent(appId(icon.component), icon.drawable)
    val rest = standard.icons.filter { it.component !in known }.mapNotNull { entry ->
        val id = appId(entry.component)
        if (id !in chosen && entry.drawable in wanted) entry else iconOfApp[id]?.let { AppIcon(entry.component, it) }
    }
    val filter = AppFilter(
        icons = mine + rest,
        calendars = calendars(pages, standard.calendars, chosen).filter { "${it.prefix}1" in wanted },
        back = listOf(BACK),
        scale = standard.scale,
    )
    return PackPlan(categories.values.flatten(), filter, categories)
}

/**
 * The pages that get another icon every day.
 *
 * @param pages of the apps on this phone
 * @param known what appfilter.xml says
 * @param chosen app id to drawable, where the user wants another icon. If that is one day of a
 * calendar, the app gets all of its days
 */
internal fun calendars(pages: List<String>, known: List<AppCalendar>, chosen: Map<String, String>): List<AppCalendar> {
    val days = known.mapTo(HashSet()) { it.prefix }
    val ofApp = known.associate { appId(it.component) to it.prefix }
    return (known.map { it.component } + pages).distinct().mapNotNull { page ->
        val id = appId(page)
        val icon = chosen[id]
        val prefix = if (icon == null) ofApp[id] else icon.trimEnd { it.isDigit() }.takeIf { it in days }
        prefix?.let { AppCalendar(page, it) }
    }
}
