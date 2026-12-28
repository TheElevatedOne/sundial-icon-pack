package red.elevated.sundial.style

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import red.elevated.sundial.R
import red.elevated.sundial.engine.AppFilter
import red.elevated.sundial.engine.AppIcon

/** An entry in the app drawer of this phone. */
class PhoneApp(
    val component: ComponentName,
    val label: String,
    /** The icon that the pack has for it, or that was drawn on this phone. Null if there is none yet. */
    val icon: String?,
) {
    /** The app id. */
    val id: String get() = component.packageName

    /**
     * The icon that it gets in the own pack, or null if it keeps its own one.
     *
     * @param picks what the user has chosen for some apps
     * @param drawn whether icons that were drawn on this phone count
     */
    fun iconWith(picks: Map<String, String>, drawn: Boolean): String? =
        picks[id] ?: icon?.takeIf { drawn || !Drawings.isDrawing(it) }
}

/** The apps on this phone. */
class PhoneApps(
    private val context: Context,
    private val scope: CoroutineScope,
    private val icons: IconList,
    private val drawings: Drawings,
    private val log: AppLog,
) {

    private val known = MutableStateFlow<List<PhoneApp>?>(null)
    private val lock = Mutex()

    /** See [drawMissing]. */
    @Volatile
    private var drawing: Job? = null
    private val failed = ConcurrentHashMap.newKeySet<ComponentName>()

    /** Sorted by name. Null until [refresh] has run. */
    val apps: StateFlow<List<PhoneApp>?> = known.asStateFlow()

    /** Looks which apps there are now. Quick if nothing has changed. */
    suspend fun refresh(): List<PhoneApp> = withContext(Dispatchers.IO) {
        lock.withLock {
            val found = launchable().associateBy { it.component() }
            val old = known.value
            // Every phone has apps, so with none something went wrong
            if (found.isEmpty()) return@withLock old ?: emptyList<PhoneApp>().also { known.value = it }
            if (old != null && old.size == found.size && old.all { it.component in found }) return@withLock old
            val standard = standardIcons(found.keys.map { it.inFilter() }, icons.all(), filter().icons)
            val collator = Collator.getInstance()
            drawing?.cancel()
            drawings.tidy(found.keys)
            failed.retainAll(found.keys)
            found.map { (component, info) ->
                val label = info.loadLabel(context.packageManager).toString()
                PhoneApp(component, label, standard[component.inFilter()] ?: drawings.ready(component))
            }.sortedWith { a, b -> collator.compare(a.label, b.label) }.also { list ->
                known.value = list
                val drawn = list.count { it.icon != null } - standard.size
                log.add("Apps on this phone: ${list.size}, ${standard.size} in the pack, $drawn drawn before")
            }
        }
    }

    /**
     * Like [refresh]. After that it draws icons for the apps that the pack does not know. They come
     * into [apps] one by one, and the drawing goes on when nobody waits for it any more.
     */
    suspend fun drawMissing(): List<PhoneApp> {
        do {
            refresh()
            val job = lock.withLock { drawing?.takeIf { it.isActive } ?: startDrawing().also { drawing = it } }
            job.join()
            // [refresh] has stopped it if there are other apps now
        } while (job.isCancelled)
        return known.value.orEmpty()
    }

    private fun startDrawing(): Job {
        val missing = known.value.orEmpty().filter { it.icon == null && it.component !in failed }
        return scope.launch {
            if (missing.isEmpty()) return@launch
            val start = System.currentTimeMillis()
            coroutineScope { for (app in missing) launch { draw(app) } }
            val good = missing.count { it.component !in failed }
            log.add("Drew $good of ${missing.size} missing icons in ${System.currentTimeMillis() - start} ms")
        }
    }

    private suspend fun draw(app: PhoneApp) {
        val icon = drawings.make(app)
        if (icon == null) failed += app.component
        else known.update { now ->
            now?.map { if (it.component == app.component) PhoneApp(it.component, it.label, icon) else it }
        }
    }

    /** All that appfilter.xml says. A large list, so nobody keeps it. */
    fun filter(): AppFilter = context.resources.getXml(R.xml.appfilter).use { AppFilter.read(ResourceXml(it)) }

    private fun launchable(): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packages.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                packages.queryIntentActivities(intent, 0)
            }
        } catch (e: RuntimeException) {
            // What Android throws when its answer is too large or a part of it has just crashed
            log.add("The apps on this phone cannot be read", e)
            emptyList()
        }
    }

    private fun ResolveInfo.component() = ComponentName(activityInfo.packageName, activityInfo.name)
}

/**
 * The icon for each page that an app opens with, as far as the pack has one.
 *
 * appfilter.xml names these pages. But apps change them from time to time, and for some apps nobody
 * knows them. So an app whose page is not in there gets the icon of its id.
 *
 * @param pages as in appfilter.xml
 */
internal fun standardIcons(pages: Collection<String>, list: List<IconEntry>, filter: List<AppIcon>): Map<String, String> {
    val wanted = pages.toHashSet()
    val ids = pages.mapTo(HashSet(), ::appId)
    val byPage = HashMap<String, String>()
    val byId = HashMap<String, String>()
    for (entry in list) if (entry.isMain) for (id in entry.apps) if (id in ids) byId.putIfAbsent(id, entry.name)
    for (entry in filter) {
        if (entry.component in wanted) byPage.putIfAbsent(entry.component, entry.drawable)
        val id = appId(entry.component)
        if (id in ids) byId.putIfAbsent(id, entry.drawable)
    }
    val icons = HashMap<String, String>()
    for (page in pages) (byPage[page] ?: byId[appId(page)])?.let { icons[page] = it }
    return icons
}

/** As appfilter.xml writes it. */
fun ComponentName.inFilter(): String = "ComponentInfo{$packageName/$className}"

/** The app id in it. */
internal fun appId(page: String): String = page.substringAfter('{').substringBefore('/')
