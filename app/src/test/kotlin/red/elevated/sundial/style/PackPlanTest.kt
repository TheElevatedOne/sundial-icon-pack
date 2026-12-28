package red.elevated.sundial.style

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import red.elevated.sundial.engine.AppCalendar
import red.elevated.sundial.engine.AppFilter
import red.elevated.sundial.engine.AppIcon

internal fun page(id: String, name: String) = "ComponentInfo{$id/$id.$name}"

class PackPlanTest {

    /** The real lists of the pack. */
    private val entries = File("src/main/assets/icons.tsv").useLines { readIcons(it) }
    private val standard = File("src/main/assets/appfilter.xml").readText().let { text ->
        fun lines(tag: String, icon: String) =
            Regex("<$tag component=\"([^\"]*)\" $icon=\"([^\"]*)\"").findAll(text).map { it.destructured }
        AppFilter(
            icons = lines("item", "drawable").map { (page, icon) -> AppIcon(page, icon) }.toList(),
            calendars = lines("calendar", "prefix").map { (page, prefix) -> AppCalendar(page, prefix) }.toList(),
        )
    }

    @Test
    fun `the own pack has the icon of every app and all that it names`() {
        // A phone with 300 apps that the pack knows. One has a new page, one is not in the pack, and for one the user
        // wants another icon
        val apps = standard.icons.distinctBy { appId(it.component) }.shuffled(Random(1)).take(300).map { it.component }
        val pages = apps + page(appId(standard.calendars[0].component), "New") + page("com.example.unknown", "Main")
        val another = entries.last { !it.isMain }.name
        val chosen = mapOf(appId(apps[0]) to another)
        val mine = standardIcons(pages, entries, standard.icons)
            .map { (page, icon) -> AppIcon(page, chosen[appId(page)] ?: icon) } + AppIcon(pages.last(), "self_drawn_unknown")
        assertEquals(pages.toSet(), mine.mapTo(HashSet()) { it.component })

        for (all in listOf(false, true)) {
            val plan = planPack(pages, mine, chosen, entries, all, standard)
            val names = plan.icons.toHashSet()
            println("${plan.icons.size} icons, ${plan.filter.icons.size} pages, ${plan.filter.calendars.size} calendars")
            assertEquals(plan.icons.size, names.size)
            if (all) assertTrue(names.containsAll(entries.map { it.name }))
            // Every page once, and every icon that a page or a calendar needs
            val icons = plan.filter.icons.associate { it.component to it.drawable }
            assertEquals(plan.filter.icons.size, icons.size)
            assertTrue(names.containsAll(icons.values))
            for ((page, icon) in mine) assertEquals(icon, icons[page])
            for (calendar in plan.filter.calendars) assertTrue((1..31).all { "${calendar.prefix}$it" in names })
            assertTrue(plan.filter.calendars.any { it.component == pages[300] })
            // All pages of the app that has got another icon
            for (entry in plan.filter.icons) if (appId(entry.component) in chosen) assertEquals(another, entry.drawable)
        }
    }

    @Test
    fun `a calendar shows the day unless the user wants another icon`() {
        val known = listOf(
            AppCalendar(page("com.example.days", "Main"), "calendar_blue_"),
            AppCalendar(page("com.example.weeks", "Main"), "calendar_red_"),
            AppCalendar(page("com.example.years", "Main"), "calendar_red_"),
        )
        // Pages of this phone: one that is not known, and two of apps that are no calendars
        val pages = listOf(page("com.example.days", "New"), page("com.example.ab", "Main"), page("com.example.radio", "Main"))
        val chosen = mapOf(
            "com.example.weeks" to "clock",
            "com.example.years" to "calendar_blue_14",
            "com.example.ab" to "calendar_red_3",
            "com.example.radio" to "clock_2",
        )
        assertEquals(
            mapOf(
                page("com.example.days", "Main") to "calendar_blue_",
                page("com.example.days", "New") to "calendar_blue_",
                page("com.example.years", "Main") to "calendar_blue_",
                page("com.example.ab", "Main") to "calendar_red_",
            ),
            calendars(pages, known, chosen).associate { it.component to it.prefix },
        )
    }
}
