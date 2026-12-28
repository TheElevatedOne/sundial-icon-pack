package red.elevated.sundial.style

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue
import red.elevated.sundial.engine.AppIcon

class IconListTest {

    private val few = readIcons(
        sequenceOf(
            "ab_clock\tAB Clock\tapps\tab_clock\tcom.example.ab\t90",
            "clock_2\tClock 2\talternatives\tclock\tcom.example.clock\t0",
            "clock\tClock\tapps\tclock\tcom.example.clock org.example.deskclock\t60",
            "clock_radio\tClock Radio\tapps\tclock_radio\tcom.example.radio\t30",
            "clockwork\tClockwork\tapps\tclockwork\tcom.example.robots\t80",
            "zaluzie\tŽalúzie\tapps\tzaluzie\tsk.example.blinds",
            "calendar\tCalendar\tapps\tcalendar\tcom.example.days\t10",
            "letter_a_red\tA red\tletters\tletter_a_red\t",
            "clock\tThe same drawable again\tapps\tclock\t",
            "a line that is not finished\t",
        )
    )

    private fun names(query: String, here: Map<String, String> = emptyMap()) = search(few, query, here).map { it.name }

    @Test
    fun `leaves out broken lines and names that are there twice`() {
        assertEquals(
            listOf("ab_clock", "clock_2", "clock", "clock_radio", "clockwork", "zaluzie", "calendar", "letter_a_red"),
            few.map { it.name },
        )
        assertEquals(listOf("com.example.clock", "org.example.deskclock"), few[2].apps)
        assertTrue(few.last().apps.isEmpty())
    }

    @Test
    fun `an alternative is as well known as its main icon`() {
        assertEquals(60, few[1].known)
        assertEquals(0, few[5].known)
    }

    @Test
    fun `shows the best icon first`() {
        // The very name, then what begins with it, the best known one first, then what has it further back
        assertEquals(listOf("clock", "clockwork", "clock_radio", "clock_2", "ab_clock"), names("clock"))
        assertEquals(listOf("clock_2"), names("2 clo"))
    }

    @Test
    fun `knows the names that apps have on this phone`() {
        assertEquals(listOf("ab_clock"), names("Hodiny", mapOf("ab_clock" to "hodiny")))
        assertEquals("clock_radio", names("clo", mapOf("clock_radio" to "radio")).first())
    }

    @Test
    fun `finds app ids and names without accents`() {
        assertEquals(listOf("zaluzie"), names(" ZALUZIE"))
        assertEquals(listOf("zaluzie"), names("žalú"))
        assertEquals(listOf("clock"), names("deskclock"))
        assertEquals(emptyList(), names("clock blinds"))
        assertEquals(few.map { it.name }, names("  "))
    }

    @Test
    fun `an app gets the icon of its page, or else that of its id`() {
        val filter = listOf(
            AppIcon(page("com.example.ab", "Main"), "ab_clock"),
            AppIcon(page("com.example.ab", "Radio"), "clock_radio"),
            AppIcon(page("com.example.filter", "Main"), "calendar"),
        )
        val icons = mapOf(
            page("com.example.ab", "Radio") to "clock_radio",
            // Pages that appfilter.xml does not know: the id is in icons.tsv, or only in appfilter.xml
            page("com.example.ab", "New") to "ab_clock",
            page("sk.example.blinds", "Main") to "zaluzie",
            page("com.example.filter", "New") to "calendar",
        )
        assertEquals(icons, standardIcons(icons.keys + page("com.example.unknown", "Main"), few, filter))
    }

    @Test
    fun `forgives one typing mistake`() {
        for (query in listOf("kalendar", "callendar", "calndar", "claendar", "kalend")) assertEquals(listOf("calendar"), names(query), query)
        assertEquals(emptyList(), names("kalemdar"))
        assertEquals(emptyList(), names("kale"))
    }

    @Test
    fun `finds the best known app first`() {
        val icons = readIcons(File("src/main/assets/icons.tsv").readLines().asSequence())
        fun hits(query: String) = search(icons, query).also { hits ->
            println("$query, ${hits.size} hits: ${hits.take(5).joinToString { "${it.title} (${it.name})" }}")
        }
        for ((query, name) in listOf("disc" to "discord", "discord" to "discord", "gmail" to "gmail", "spoti" to "spotify", "face" to "facebook")) {
            assertEquals(name, hits(query).first().name)
        }
        // First the apps that have this word in their own name, then the best known one that is written like it
        assertEquals("google_calendar", hits("kalendar").first { "kalendar" !in plain(it.title) }.name)
        assertTrue(hits("7").first().title.startsWith("7"))
    }

    @Test
    fun `is quick with as many icons as an APK can hold`() {
        val real = File("src/main/assets/icons.tsv").readLines()
        val lines = List(60_000) { i ->
            val field = real[i % real.size].split('\t')
            "icon_$i\t${field[1]} $i\t${field[2]}\ticon_${i - i % 3}\t${field.getOrElse(4) { "" }}\t${i % 100}"
        }
        val (icons, loading) = measureTimedValue { readIcons(lines.asSequence()) }
        assertEquals(60_000, icons.size)
        println("Reading ${icons.size} icons: $loading")
        for (query in listOf("c", "calc", "android 5", "nothing has this name")) {
            // The first time also warms up
            val times = List(5) { measureTimedValue { search(icons, query) } }
            println("Searching \"$query\": ${times.first().duration}, then ${times.last().duration}, ${times.last().value.size} found")
            assertTrue(times.last().duration < 1.seconds)
        }
        assertTrue(loading < 5.seconds)
    }
}
