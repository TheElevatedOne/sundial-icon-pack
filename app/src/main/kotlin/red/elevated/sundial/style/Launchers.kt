package red.elevated.sundial.style

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.jahir.blueprint.data.models.Launcher
import dev.jahir.blueprint.extensions.executeLauncherIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import red.elevated.sundial.R
import java.io.File
import java.io.IOException

/** Opens a page of another app, or says that there is none for it. */
fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        cannotOpen()
    } catch (_: SecurityException) {
        cannotOpen()
    }
}

private fun Context.cannotOpen() = Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show()

/** The id of the start screen, or null if the user has not chosen one yet. */
fun Context.homeId(): String? {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName?.takeIf { it != "android" }
}

/** The start screen of this phone, if Blueprint knows how to give an icon pack to it. */
fun Context.knownLauncher(): Launcher? {
    val id = homeId() ?: return null
    return Launcher.entries.find { it.isActuallySupported && it.hasPackage(id) }
}

/** Tells the start screen to use the own pack. */
fun Context.useOwnPack(launcher: Launcher) {
    sundial.log.add("Own pack for ${launcher.appName}")
    AsOwnPack(this).executeLauncherIntent(launcher)
}

/** Blueprint gives the launcher the id of the context that it is called with. */
private class AsOwnPack(activity: Context) : ContextWrapper(activity) {
    override fun getPackageName(): String = OwnPack.ID
}

/** The settings of the start screen, where the user chooses the icon pack, or the start screen itself. */
fun Context.openLauncherSettings() {
    val settings = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(homeId())
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    open(if (homeId() != null && settings.resolveActivity(packageManager) != null) settings else home)
}

/** Android asks the user first. */
fun Context.removeOwnPack() = open(Intent(Intent.ACTION_DELETE, "package:${OwnPack.ID}".toUri()))

/** Saves [write] as a file that other apps can read, and lets the user choose one of them. */
suspend fun Context.share(name: String, type: String, title: String, write: (File) -> Unit) {
    val send = try {
        withContext(Dispatchers.IO) {
            val file = File(File(cacheDir, "shared").apply { mkdirs() }, name)
            write(file)
            val address = FileProvider.getUriForFile(this@share, "$packageName.fileProvider", file)
            Intent(Intent.ACTION_SEND)
                .setType(type)
                .putExtra(Intent.EXTRA_STREAM, address)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (e: IOException) {
        sundial.log.add("$name cannot be shared", e)
        Toast.makeText(this, R.string.cannot_share, Toast.LENGTH_LONG).show()
        return
    }
    open(Intent.createChooser(send, title))
}

suspend fun Context.shareLog() =
    share("sundial-log.txt", "text/plain", getString(R.string.share_log)) { it.writeText(sundial.log.text()) }
