package red.elevated.sundial.style

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import red.elevated.sundial.MyApplication

/** What the pages "Icons" and "Colors" share with the maker of the own pack. The app has one. */
class Sundial(context: Context, val log: AppLog) {

    /** Lives as long as the app, for work that goes on when a page is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val choices = Choices(context, scope)
    val icons = IconList(context, scope, log)
    val drawings = Drawings(context, log)
    val phone = PhoneApps(context, scope, icons, drawings, log)
    val painter = IconPainter(context, log, drawings)
    val pack = OwnPack(context, this)

    /** The pages need this. It takes a second or two, so it begins before anybody opens them. */
    suspend fun prepare() = withContext(Dispatchers.Default) {
        phone.refresh()
        if (choices.picks.value.isEmpty()) return@withContext
        val names = icons.all().mapTo(HashSet()) { it.name }
        // Without a list something else is wrong, and that is no reason to forget what the user has chosen
        if (names.isNotEmpty()) choices.forget { it !in names && drawings.drawing(it) == null }
    }
}

val Context.sundial: Sundial
    get() = (applicationContext as MyApplication).sundial
