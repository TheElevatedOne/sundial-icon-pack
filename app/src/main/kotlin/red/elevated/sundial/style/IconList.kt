package red.elevated.sundial.style

import android.content.Context
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line of assets/icons.tsv. */
class IconEntry(
    /** Name of the drawable. */
    val name: String,
    val title: String,
    val category: String,
    /** The icon that this one is an alternative of. The same as [name] for a main icon. */
    val main: String,
    /** Ids of the apps it was made for. */
    val apps: List<String>,
    known: Int = 0,
) {
    val isMain: Boolean get() = main == name

    /**
     * How well known the app is, 0 to about 104: 30 with a thousand installs, 90 with a billion. An
     * alternative has the number of its main icon.
     */
    var known: Int = known
        internal set

    /** Title and app ids, [plain]. The title ends at [titleEnd]. */
    internal class Searched(val text: String, val titleEnd: Int)

    // Takes longer than the rest of an entry, and only the search needs it
    private var made: Searched? = null

    private val searched: Searched
        get() = made ?: prepare()

    internal fun prepare(): Searched {
        val start = plain(title)
        val text = if (apps.isEmpty()) start else "$start ${plain(apps.joinToString(" "))}"
        return Searched(text, start.length).also { made = it }
    }

    /**
     * How well it fits what the user typed, more is better. Null if it does not fit at all.
     *
     * @param words what the user typed, [plain], and [whole] the same in one text
     * @param here [plain] name of the app if it is on this phone, there it may have another one than [title]
     */
    fun points(words: List<String>, whole: String, here: String?): Int? {
        val mine = searched
        val place = max(
            place(mine.text, mine.titleEnd, words, whole),
            if (here == null) NOWHERE else place(here, here.length, words, whole),
        )
        return if (place == NOWHERE) null else points(place, here)
    }

    /** The same for a word with a typing mistake, or in a similar language: "kalendar" finds "Calendar". */
    fun pointsIfSimilar(words: List<String>, here: String?): Int? =
        if (words.all { it in searched.text || (it.length >= 5 && similarTo(it)) }) points(ANYWHERE, here) else null

    /** The place counts first, then alternatives come last, apps on this phone first, and the best known ones before others. */
    private fun points(place: Int, here: String?) =
        place * 1000 + (if (isMain) 500 else 0) + (if (here != null) 200 else 0) + known

    private fun place(text: String, titleEnd: Int, words: List<String>, whole: String): Int {
        if (!words.all { it in text }) return NOWHERE
        val at = text.indexOf(whole)
        return when {
            at !in 0 until titleEnd -> ANYWHERE
            at == 0 -> if (titleEnd == whole.length) WHOLE_NAME else START_OF_NAME
            !text[at - 1].isLetterOrDigit() -> START_OF_WORD
            else -> IN_A_WORD
        }
    }

    private fun similarTo(word: String): Boolean {
        val mine = searched
        var start = 0
        while (start < mine.titleEnd) {
            if (beginsLike(word, mine.text, start)) return true
            start = mine.text.indexOf(' ', start) + 1
            if (start == 0) break
        }
        return false
    }

    /** Whether [text] goes on from [start] like [word], with one letter wrong, missing, too many, or two swapped. */
    private fun beginsLike(word: String, text: String, start: Int): Boolean {
        var i = 0
        while (i < word.length && start + i < text.length && word[i] == text[start + i]) i++
        fun same(inWord: Int, inText: Int) =
            word.regionMatches(i + inWord, text, start + i + inText, (word.length - i - inWord).coerceAtLeast(0))
        return same(1, 1) || same(1, 0) || same(0, 1) ||
            (i + 1 < word.length && start + i + 1 < text.length &&
                word[i] == text[start + i + 1] && word[i + 1] == text[start + i] && same(2, 2))
    }

    companion object {
        const val APPS = "apps"
        const val ALTERNATIVES = "alternatives"
        const val FOLDERS = "folders"
        const val CALENDAR = "calendar"
        const val SYMBOLS = "symbols"
        const val LETTERS = "letters"
        const val DRAWER = "drawer"

        // Where the text stands that the user typed
        private const val NOWHERE = -1
        private const val ANYWHERE = 0 // Not in one piece, or only in the app id
        private const val IN_A_WORD = 1
        private const val START_OF_WORD = 2
        private const val START_OF_NAME = 3
        private const val WHOLE_NAME = 4
    }
}

/** All icons of the pack, as the scripts wrote them to assets/icons.tsv. */
class IconList(private val context: Context, scope: CoroutineScope, private val log: AppLog) {

    // Read once, when somebody asks for it first
    private val entries = scope.async(Dispatchers.IO, CoroutineStart.LAZY) {
        read().also { list -> scope.launch { list.forEach { it.prepare() } } }
    }

    suspend fun all(): List<IconEntry> = entries.await()

    /** How many there are. Takes much less time than [all]. */
    suspend fun count(): Int = withContext(Dispatchers.IO) {
        try {
            context.assets.open(FILE).bufferedReader().useLines { it.count() }
        } catch (e: IOException) {
            log.add("assets/$FILE cannot be read", e)
            0
        }
    }

    private fun read(): List<IconEntry> = try {
        context.assets.open(FILE).bufferedReader().useLines(::readIcons)
    } catch (e: IOException) {
        log.add("assets/$FILE cannot be read", e)
        emptyList()
    }

    private companion object {
        const val FILE = "icons.tsv"
    }
}

internal fun readIcons(lines: Sequence<String>): List<IconEntry> {
    val list = ArrayList<IconEntry>(60_000)
    val names = HashSet<String>(80_000)
    for (line in lines) {
        val field = line.split('\t')
        if (field.size < 4 || field[0].isEmpty() || !names.add(field[0])) continue
        val apps = field.getOrElse(4) { "" }.split(' ').filter { it.isNotEmpty() }
        // The same few categories stand in thousands of lines
        list += IconEntry(field[0], field[1], field[2].intern(), field[3], apps, field.getOrNull(5)?.toIntOrNull() ?: 0)
    }
    val known = HashMap<String, Int>(60_000)
    for (icon in list) if (icon.isMain) known[icon.name] = icon.known
    for (icon in list) if (!icon.isMain) known[icon.main]?.let { icon.known = it }
    return list
}

/**
 * The entries of [list] that contain every word of [query], the best and best known ones first. An
 * empty query gives the list as it is.
 *
 * @param here [plain] names of the apps on this phone, by the name of their icon
 */
fun search(list: List<IconEntry>, query: String, here: Map<String, String> = emptyMap()): List<IconEntry> {
    val words = plain(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return list
    val whole = words.joinToString(" ")
    // For each hit a number that gets sorted: the points first, then the place in the list
    val hits = LongArray(list.size)
    var count = 0
    fun find(points: (IconEntry) -> Int?) = list.forEachIndexed { i, icon ->
        points(icon)?.let { hits[count++] = (10_000L - it) shl 32 or i.toLong() }
    }
    find { it.points(words, whole, here[it.name]) }
    if (count < FEW && words.any { it.length >= 5 }) {
        count = 0
        find { icon ->
            val name = here[icon.name]
            icon.points(words, whole, name) ?: icon.pointsIfSimilar(words, name)
        }
    }
    hits.sort(0, count)
    return List(count) { list[hits[it].toInt()] }
}

/** With fewer hits the search looks for typing mistakes too. */
private const val FEW = 8

/** Lower case and without accents, so that "zaluzie" finds "Žalúzie". */
internal fun plain(text: String): String {
    val lower = text.lowercase(Locale.ROOT).trim()
    if (lower.all { it < '\u0080' }) return lower
    return buildString(lower.length) {
        for (char in Normalizer.normalize(lower, Normalizer.Form.NFKD)) {
            when (char) {
                'ł' -> append('l')
                'ø' -> append('o')
                'đ' -> append('d')
                'ı' -> append('i')
                'ß' -> append("ss")
                'æ' -> append("ae")
                'œ' -> append("oe")
                else -> if (Character.getType(char) != Character.NON_SPACING_MARK.toInt()) append(char)
            }
        }
    }
}
