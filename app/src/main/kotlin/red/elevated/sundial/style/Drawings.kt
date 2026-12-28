package red.elevated.sundial.style

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import red.elevated.sundial.engine.Picture
import red.elevated.sundial.engine.RealIcon
import red.elevated.sundial.engine.Redrawn
import red.elevated.sundial.engine.SourceIcon
import red.elevated.sundial.engine.redraw

/**
 * An icon that this phone has drawn.
 *
 * @param whole the app's own icon, which stands on the circle if no logo could be cut out of it
 */
class Drawing(val icon: SourceIcon, val whole: Bitmap?)

/**
 * Icons for the apps on this phone that the pack does not know, drawn from the icons that they
 * bring. Each takes about a second, so they are kept in files until the app gets an update.
 */
class Drawings(private val context: Context, private val log: AppLog) {

    private val folder = File(context.noBackupFilesDir, "drawn")

    /** Up to 20 MB. */
    private val open = object : LruCache<String, Drawing>(20_000) {
        override fun sizeOf(key: String, value: Drawing) = 20 + (value.whole?.allocationByteCount ?: 0) / 1000
    }

    /** Each needs about 60 MB of memory, and small phones give an app 256 MB at most. */
    private val fewAtOnce = Semaphore(if (Runtime.getRuntime().maxMemory() > 300_000_000) 2 else 1)

    /** The icon for this version of the app if it is there already. */
    fun ready(app: ComponentName): String? {
        val name = nameOf(app)
        val version = version(app) ?: return null
        return name.takeIf { load(name, version) != null }
    }

    /** Draws the icon of an app. Gives back its name, or null if it did not work. */
    suspend fun make(app: PhoneApp): String? = withContext(Dispatchers.Default) {
        fewAtOnce.withPermit {
            val name = nameOf(app.component)
            try {
                val version = version(app.component) ?: return@withPermit null
                val real = realIcon(app)
                val drawn = real.redraw(name)
                val whole = real.whole.takeIf { drawn.kind == Redrawn.Kind.PICTURE }?.let {
                    Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888)
                }
                save(name, version, drawn, whole)
                open.put(name, Drawing(drawn.icon, whole))
                name
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Even too little memory: one strange icon may not stop all the others
                log.add("No icon could be drawn for ${app.id}", e)
                null
            }
        }
    }

    /** @param name as [make] gave it */
    fun drawing(name: String): Drawing? = open[name] ?: load(name, null)

    /** Throws away the icons of apps that are gone. */
    fun tidy(apps: Collection<ComponentName>) {
        val names = apps.mapTo(HashSet(), ::nameOf)
        folder.listFiles()?.forEach { if (it.nameWithoutExtension !in names) it.delete() }
    }

    private fun save(name: String, version: Long, drawn: Redrawn, whole: Bitmap?) {
        folder.mkdirs()
        if (whole == null) File(folder, "$name.png").delete()
        else write("$name.png") { whole.compress(Bitmap.CompressFormat.PNG, 100, it) }
        write("$name.txt") { it.write("$version\n${drawn.toText()}".toByteArray()) }
    }

    /** Under another name first, so that a full storage never leaves half a file. */
    private fun write(name: String, content: (OutputStream) -> Unit) {
        val part = File(folder, "$name.part")
        part.outputStream().use(content)
        if (!part.renameTo(File(folder, name))) throw IOException("$name cannot be renamed")
    }

    /** @param version of the app that the icon has to be for, or null if any will do */
    private fun load(name: String, version: Long?): Drawing? {
        val file = File(folder, "$name.txt")
        if (!file.exists()) return null
        val text = try {
            file.readText()
        } catch (e: IOException) {
            log.add("$name cannot be read", e)
            return null
        }
        if (version != null && text.substringBefore('\n') != version.toString()) return null
        val drawn = Redrawn.fromText(text.substringAfter('\n')) ?: return null
        val whole = if (drawn.kind != Redrawn.Kind.PICTURE) null
        else BitmapFactory.decodeFile(File(folder, "$name.png").path) ?: return null
        return Drawing(drawn.icon, whole).also { open.put(name, it) }
    }

    /** Changes with every update of the app. Null if it is gone. */
    private fun version(app: ComponentName): Long? = try {
        context.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun realIcon(app: PhoneApp): RealIcon {
        val icon = context.packageManager.getActivityIcon(app.component)
        val game = isGame(app.id)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || icon !is AdaptiveIconDrawable) {
            return RealIcon(app.label, picture(512) {
                icon.setBounds(0, 0, 512, 512)
                icon.draw(it)
            }, game = game)
        }
        // Launchers show the inner 72 of the 108 dp of such an icon
        val whole = picture(512) { canvas ->
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-128, -128, 640, 640)
                layer.draw(canvas)
            }
        }
        val themed = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null else icon.monochrome?.let { layer ->
            picture(768) {
                layer.setBounds(0, 0, 768, 768)
                layer.draw(it)
            }
        }
        return RealIcon(app.label, whole, themed, game)
    }

    private fun isGame(id: String): Boolean {
        val info = context.packageManager.getApplicationInfo(id, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) return true
        @Suppress("DEPRECATION") // Until Android 7 there was only this, and many games still say only this
        return info.flags and ApplicationInfo.FLAG_IS_GAME != 0
    }

    private fun picture(size: Int, draw: (Canvas) -> Unit): Picture {
        val bitmap = createBitmap(size, size)
        draw(Canvas(bitmap))
        val argb = IntArray(size * size)
        bitmap.getPixels(argb, 0, size, 0, 0, size, size)
        bitmap.recycle()
        return Picture(size, size, argb)
    }

    companion object {
        private const val PREFIX = "self_drawn_"

        /** A drawable can only have a-z, 0-9 and _ in its name. The number at the end tells the pages of an app apart. */
        private fun nameOf(app: ComponentName): String {
            val id = app.packageName.lowercase(Locale.ROOT).map { if (it in 'a'..'z' || it in '0'..'9') it else '_' }
            return PREFIX + id.joinToString("") + "_" + Integer.toHexString(app.flattenToString().hashCode())
        }

        fun isDrawing(name: String): Boolean = name.startsWith(PREFIX)
    }
}
