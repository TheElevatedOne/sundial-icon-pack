package red.elevated.sundial.style

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import red.elevated.sundial.R
import red.elevated.sundial.engine.Style

/** A look that the user has saved under a name. */
data class SavedLook(val name: String, val style: Style)

/** What the own pack on the phone was made of. */
data class Made(
    /** The apps that were on the phone, as in appfilter.xml. */
    val apps: Set<String>,
    val icons: Int,
    val style: Style,
    val all: Boolean,
)

/** Everything the user has set on the pages "Icons" and "Colors", stored on the phone. */
@OptIn(FlowPreview::class)
class Choices(private val context: Context, private val scope: CoroutineScope) {

    private val store: SharedPreferences = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** The look. A slider changes it many times a second, so it is stored a moment later. */
    val style = MutableStateFlow(store.getString(STYLE, null)?.let(Style::fromJson) ?: Style())

    private val savedLooks = MutableStateFlow(readLooks())
    val looks: StateFlow<List<SavedLook>> = savedLooks.asStateFlow()

    private val chosenIcons = MutableStateFlow(readPicks())

    /** App id to drawable, where the user wants another icon than the standard one. */
    val picks: StateFlow<Map<String, String>> = chosenIcons.asStateFlow()

    /** Whether all icons go into the own pack, not only those for apps on this phone. */
    val all = MutableStateFlow(store.getBoolean(ALL, false))

    /** Whether apps that the pack does not know get an icon that was drawn on this phone. */
    val drawn = MutableStateFlow(store.getBoolean(DRAWN, true))

    /** Name of the own pack in the launcher. */
    val label = MutableStateFlow(store.getString(LABEL, null) ?: context.getString(R.string.own_pack_label))

    /** Dark wallpaper and night colors in the preview. Null as long as nobody has switched it. */
    val darkPreview = MutableStateFlow<Boolean?>(null)

    private val lastMade = MutableStateFlow(readMade())
    val made: StateFlow<Made?> = lastMade.asStateFlow()

    init {
        scope.launch { style.drop(1).debounce(300).collect { store.edit { putString(STYLE, it.toJson()) } } }
        scope.launch { label.drop(1).debounce(300).collect { store.edit { putString(LABEL, it) } } }
        scope.launch { all.drop(1).collect { store.edit { putBoolean(ALL, it) } } }
        scope.launch { drawn.drop(1).collect { store.edit { putBoolean(DRAWN, it) } } }
    }

    fun change(how: Style.() -> Style) = style.update { it.how() }

    /** A look with the same name is replaced. */
    fun save(name: String) {
        val look = SavedLook(name, style.value)
        savedLooks.update { list -> list.filter { it.name != name } + look }
        storeLooks()
    }

    fun remove(look: SavedLook) {
        savedLooks.update { it - look }
        storeLooks()
    }

    /** @param drawable null for the standard icon */
    fun pick(appId: String, drawable: String?) {
        chosenIcons.update { if (drawable == null) it - appId else it + (appId to drawable) }
        storePicks()
    }

    /** After an update of this app an icon may be [gone] that the user has chosen. The app gets the standard one again. */
    fun forget(gone: (String) -> Boolean) {
        val apps = chosenIcons.value.filterValues(gone).keys
        if (apps.isEmpty()) return
        chosenIcons.update { it - apps }
        storePicks()
    }

    private fun storePicks() = store.edit { putString(PICKS, JSONObject(chosenIcons.value).toString()) }

    /** A new pack was given to Android's installer. The user may still refuse it. */
    fun offer(pack: Made) {
        val json = JSONObject()
            .put("apps", JSONArray(pack.apps))
            .put("icons", pack.icons)
            .put("style", pack.style.toJson())
            .put("all", pack.all)
        store.edit { putString(OFFERED, json.toString()) }
    }

    /** Android has installed what was offered last. */
    fun installed() {
        store.edit { putString(MADE, store.getString(OFFERED, null)) }
        lastMade.value = readMade()
    }

    private fun storeLooks() {
        val json = JSONArray()
        for (look in savedLooks.value) json.put(JSONObject().put("name", look.name).put("style", look.style.toJson()))
        store.edit { putString(LOOKS, json.toString()) }
    }

    private fun readLooks(): List<SavedLook> = read(LOOKS, emptyList()) { text ->
        val json = JSONArray(text)
        (0 until json.length()).mapNotNull { i ->
            val look = json.getJSONObject(i)
            Style.fromJson(look.getString("style"))?.let { SavedLook(look.getString("name"), it) }
        }
    }

    private fun readPicks(): Map<String, String> = read(PICKS, emptyMap()) { text ->
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun readMade(): Made? = read(MADE, null) { text ->
        val json = JSONObject(text)
        val apps = json.getJSONArray("apps")
        Made(
            apps = (0 until apps.length()).mapTo(HashSet()) { apps.getString(it) },
            icons = json.getInt("icons"),
            style = Style.fromJson(json.getString("style")) ?: Style(),
            all = json.getBoolean("all"),
        )
    }

    private fun <T> read(key: String, default: T, parse: (String) -> T): T = try {
        store.getString(key, null)?.let(parse) ?: default
    } catch (_: JSONException) {
        default
    }

    private companion object {
        const val STYLE = "style"
        const val LOOKS = "looks"
        const val PICKS = "picks"
        const val ALL = "all"
        const val DRAWN = "drawn"
        const val LABEL = "label"
        const val OFFERED = "offered"
        const val MADE = "made"
    }
}
