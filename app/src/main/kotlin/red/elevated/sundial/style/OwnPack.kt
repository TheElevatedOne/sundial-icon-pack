package red.elevated.sundial.style

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.storage.StorageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.content.pm.PackageInfoCompat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.atomic.AtomicInteger
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import red.elevated.sundial.BuildConfig
import red.elevated.sundial.R
import red.elevated.sundial.engine.AppIcon
import red.elevated.sundial.engine.DrawnIcon
import red.elevated.sundial.engine.IconCategory
import red.elevated.sundial.engine.Layer
import red.elevated.sundial.engine.NEUTRAL_GREY
import red.elevated.sundial.engine.PackInfo
import red.elevated.sundial.engine.PackWriter
import red.elevated.sundial.engine.Paint
import red.elevated.sundial.engine.Role
import red.elevated.sundial.engine.SourceIcon
import red.elevated.sundial.engine.Style
import red.elevated.sundial.engine.draw

sealed interface PackState {
    data object Idle : PackState

    /** @param count 0 as long as it is not known */
    data class Working(val done: Int, val count: Int) : PackState

    /** The pack is written. Android wants to ask the user, and [question] opens that window. */
    class Question(val question: Intent) : PackState {
        /** It opens by itself once. After that there is a button for it. */
        var shown = false
    }

    data object Installing : PackState
    data object Installed : PackState

    /** @param otherKey the pack on the phone is from an installation that is gone, and has to be removed first */
    data class Failed(val text: String, val otherKey: Boolean = false) : PackState
}

/**
 * The second app: an icon pack with the look that the user has chosen.
 *
 * A launcher can only read finished drawables out of an installed app. So the icons are written in
 * the chosen colors into a small app without code, signed with a key that is made on the phone and
 * never leaves it, and given to Android's installer.
 */
class OwnPack(private val context: Context, private val sundial: Sundial) {

    private val now = MutableStateFlow<PackState>(PackState.Idle)
    val state: StateFlow<PackState> = now.asStateFlow()

    /** The installer's number for the newest pack, or null if this app was started again since then. */
    @Volatile
    private var newest: Int? = null

    /** Whether the own pack is on the phone. */
    val exists: Boolean get() = version != null

    /** The version code of the own pack on the phone. */
    private val version: Long?
        get() = try {
            PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(ID, 0))
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    /** Starts [BuildService], which calls [build]. So it goes on when the user leaves the app. */
    fun start() {
        if (now.value is PackState.Working || now.value is PackState.Installing) return
        now.value = PackState.Working(0, 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, BuildService::class.java))
        } catch (e: IllegalStateException) {
            // Since Android 12 only an app that the user is looking at may do this
            failed(R.string.pack_failed, e)
        }
    }

    /**
     * For a pack that was ready while the user was not there. If Android has ended this app meanwhile,
     * the question is gone, but the installer still has the pack.
     */
    fun askAgain() {
        if (now.value != PackState.Idle) return
        sundial.scope.launch(Dispatchers.IO) {
            try {
                if (PackInstall.again(context)) sundial.log.add("Own pack: the installer asks again")
            } catch (e: Exception) {
                // Then the user can only make a new one
                sundial.log.add("Own pack: the installer does not ask again", e)
            }
        }
    }

    /** Whether an answer of the installer is about the pack that was made last. */
    internal fun isNewest(session: Int): Boolean = newest.let { it == null || it == session }

    fun cancel() {
        context.startService(Intent(context, BuildService::class.java).setAction(BuildService.CANCEL))
    }

    /** Back to the button, after a message has been read. */
    fun clear() {
        if (now.value !is PackState.Working) now.value = PackState.Idle
    }

    internal fun set(state: PackState) {
        now.value = state
    }

    internal suspend fun build() {
        val choices = sundial.choices
        val style = choices.style.value
        val all = choices.all.value
        val start = System.currentTimeMillis()
        try {
            now.value = PackState.Working(0, 0)
            val phone = if (choices.drawn.value) sundial.phone.drawMissing() else sundial.phone.refresh()
            val plan = withContext(Dispatchers.Default) { plan(phone, all, choices.picks.value) }
            sundial.log.add("Own pack: ${plan.icons.size} icons, ${plan.filter.icons.size} apps, all=$all, ${style.toJson()}")
            withContext(Dispatchers.IO) {
                // The older ones are thrown away now, and what the installer says about them does not count
                newest = -1
                PackInstall(context, ID).use { install ->
                    newest = install.number
                    install.write { out ->
                        val bytes = write(plan, style, out)
                        sundial.log.add("Own pack: $bytes bytes after ${System.currentTimeMillis() - start} ms, session ${install.number}")
                    }
                    choices.offer(Made(phone.mapTo(HashSet()) { it.component.inFilter() }, plan.icons.size, style, all))
                    now.value = PackState.Installing
                    install.commit()
                }
            }
        } catch (e: CancellationException) {
            now.value = PackState.Idle
            throw e
        } catch (e: IOException) {
            failed(R.string.pack_failed_storage, e)
        } catch (e: GeneralSecurityException) {
            forgetKey()
            failed(R.string.pack_failed_key, e)
        } catch (e: Exception) {
            failed(R.string.pack_failed, e)
        } catch (e: OutOfMemoryError) {
            failed(R.string.pack_failed_memory, e)
        }
    }

    private fun failed(text: Int, error: Throwable) {
        sundial.log.add("Own pack failed", error)
        now.value = PackState.Failed(context.getString(text, error.message ?: error.javaClass.simpleName))
    }

    private suspend fun plan(phone: List<PhoneApp>, all: Boolean, picks: Map<String, String>): PackPlan {
        val entries = sundial.icons.all()
        val standard = withContext(Dispatchers.IO) { sundial.phone.filter() }
        val drawn = sundial.choices.drawn.value
        // An icon that the user has chosen may be gone after an update of this app
        val names = entries.mapTo(HashSet()) { it.name }
        val chosen = picks.filterValues { it in names || sundial.drawings.drawing(it) != null }
        // Under the page that each app really opens with
        val mine = phone.mapNotNull { app -> app.iconWith(chosen, drawn)?.let { AppIcon(app.component.inFilter(), it) } }
        return planPack(phone.map { it.component.inFilter() }, mine, chosen, entries, all, standard)
    }

    /** Gives back how many bytes it wrote. */
    private suspend fun write(plan: PackPlan, style: Style, out: OutputStream): Long = withContext(Dispatchers.Default) {
        // An icon needs 1,400 to 3,500 bytes. Those that this phone has drawn may be pictures
        val need = plan.icons.size * 3_600L + plan.icons.count(Drawings::isDrawing) * 500_000L
        if (context.freeSpace() < need) {
            throw IOException(context.getString(R.string.pack_no_space, (need / 1_000_000).toInt()))
        }
        val (key, certificate) = key()
        val ids = if (plan.icons.size > 2000) drawableIds(context.resources) else emptyMap()
        val info = PackInfo(
            packageName = ID,
            label = sundial.choices.label.value.ifBlank { context.getString(R.string.own_pack_label) },
            // Minutes since 1970. Android refuses a lower number than before, whatever the clock says
            versionCode = maxOf(System.currentTimeMillis() / 60_000, (version ?: 0) + 1).toInt(),
            versionName = BuildConfig.VERSION_NAME,
            targetSdk = context.applicationInfo.targetSdkVersion,
            icons = plan.icons.size,
        )
        val counted = CountingStream(out)
        val writer = PackWriter(counted, info, key, certificate)
        val painter = sundial.painter
        fun look(icon: SourceIcon, dark: Boolean) = draw(icon, style, dark, painter.system)
        fun add(icon: SourceIcon) {
            val light = look(icon, false)
            val dark = if (style.hasNight) look(icon, true) else null
            val whole = painter.whole(icon.name)
            if (whole == null) writer.addIcon(icon.name, light, dark)
            else writer.addPicture(icon.name, png(light, whole), dark?.let { png(it, whole) })
        }

        val next = AtomicInteger()
        val done = AtomicInteger()
        coroutineScope {
            repeat(Runtime.getRuntime().availableProcessors().coerceIn(1, 8)) {
                launch {
                    while (true) {
                        ensureActive()
                        val name = plan.icons.getOrNull(next.getAndIncrement()) ?: break
                        painter.source(name, ids[name] ?: 0)?.let(::add)
                        val count = done.incrementAndGet()
                        if (count % 20 == 0) now.value = PackState.Working(count, plan.icons.size)
                    }
                }
            }
        }
        add(back())
        painter.source(OWN_ICON)?.let { writer.setOwnIcon(it, style, painter.system) }
        writer.finish(plan.filter, plan.categories.map { (id, names) -> IconCategory(context.getString(categoryName(id)), names) })
        counted.bytes
    }

    /** 432 px is the size of an icon on the sharpest screens, with some room for large ones. */
    private fun png(icon: DrawnIcon, whole: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        picture(icon, 432, whole).compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private class CountingStream(private val out: OutputStream) : OutputStream() {
        var bytes = 0L
            private set

        override fun write(byte: Int) {
            out.write(byte)
            bytes++
        }

        override fun write(data: ByteArray, from: Int, count: Int) {
            out.write(data, from, count)
            bytes += count
        }

        override fun flush() = out.flush()
    }

    /** An icon without a logo, which launchers put behind apps that the pack does not know. */
    private fun back() = SourceIcon(
        BACK, IntArray(0), listOf(Layer(Role.GROUND, CIRCLE, Paint.Flat(NEUTRAL_GREY))),
    )

    /** The key that signs the pack. Android keeps it, and it is always the same one, so that a new pack replaces the old. */
    private fun key(): Pair<PrivateKey, X509Certificate> {
        val store = keyStore()
        if (!store.containsAlias(KEY)) {
            sundial.log.add("Own pack: makes a new key")
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEY_STORE).apply {
                initialize(
                    KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setCertificateSubject(X500Principal("CN=Sundial"))
                        .build()
                )
            }.generateKeyPair()
        }
        val key = store.getKey(KEY, null) as? PrivateKey
        val certificate = store.getCertificate(KEY) as? X509Certificate
        if (key == null || certificate == null) throw GeneralSecurityException("The key is gone")
        return key to certificate
    }

    /** A damaged key would fail every time, so the next pack gets a new one. */
    private fun forgetKey() = try {
        keyStore().deleteEntry(KEY)
    } catch (e: Exception) {
        sundial.log.add("Own pack: the key cannot be deleted", e)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }

    companion object {
        /** The app id of the own pack. */
        const val ID = "${BuildConfig.APPLICATION_ID}.custom"

        /** If the pack has an icon with this name, the own pack wears it in the drawer. */
        private const val OWN_ICON = "sundial_icon_pack"
        private const val CIRCLE = "M1040,158a882,882 0 1 0 1,0z"
        private const val KEY_STORE = "AndroidKeyStore"
        private const val KEY = "own_pack"
    }
}

/** In bytes, with what Android can throw away for this app. */
internal fun Context.freeSpace(): Long {
    val storage = getSystemService<StorageManager>()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || storage == null) return filesDir.usableSpace
    return try {
        storage.getAllocatableBytes(storage.getUuidForPath(filesDir))
    } catch (_: IOException) {
        filesDir.usableSpace
    }
}
