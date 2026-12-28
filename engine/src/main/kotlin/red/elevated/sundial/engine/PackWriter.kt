package red.elevated.sundial.engine

import java.io.OutputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import red.elevated.sundial.engine.apk.ApkSignature
import red.elevated.sundial.engine.apk.Config
import red.elevated.sundial.engine.apk.IconXml
import red.elevated.sundial.engine.apk.ListFile
import red.elevated.sundial.engine.apk.PaintFiles
import red.elevated.sundial.engine.apk.ResourceTable
import red.elevated.sundial.engine.apk.Value
import red.elevated.sundial.engine.apk.ZipFile
import red.elevated.sundial.engine.apk.ZipOutput
import red.elevated.sundial.engine.apk.manifest
import red.elevated.sundial.engine.apk.shared
import red.elevated.sundial.engine.apk.withOnly

/**
 * What the second APK is called.
 *
 * @param versionCode has to grow with every new pack, or Android does not install it over the old one
 * @param icons about how many icons will come. Only needed for more than 12,000: an APK holds a
 * limited number of files, and with this the writer knows when icons have to share gradients
 */
class PackInfo(
    val packageName: String,
    val label: String,
    val versionCode: Int,
    val versionName: String,
    val targetSdk: Int,
    val minSdk: Int = 24,
    val icons: Int = 0,
)

/** The pack would get more files than an APK can hold. */
class PackFullException(message: String) : Exception(message)

/**
 * Writes an icon pack as a signed APK.
 *
 * Every icon goes to [out] at once and is then forgotten, so the pack can be far larger than the
 * memory. To stop, just stop calling and delete the file: without [finish] it is no APK.
 *
 * addIcon and addPicture may be called from several threads at the same time.
 *
 * @param out is not closed. A FileOutputStream needs no buffer around it
 * @param key an EC or RSA key, on Android one from the AndroidKeyStore
 */
class PackWriter(
    out: OutputStream,
    private val info: PackInfo,
    private val key: PrivateKey,
    private val certificate: X509Certificate,
) {
    private val zip = ZipOutput(out)
    private val table = ResourceTable(info.packageName) // Also the lock for everything that is shared
    private val drawables = table.type("drawable")
    private val mipmaps = table.type("mipmap")
    private val lists = table.type("xml")
    private val paints = PaintFiles(table) { path, data -> file(path, data) }
    private val icons = IconXml(paints, table)

    private val names = HashSet<String>()
    private val written = HashMap<Digest, Value>()
    private var hasOwnIcon = false

    /** So many gradients can be written before icons have to share them. */
    private val gradients = if (info.icons <= 0) 12_000 else maxOf(0, MOST_FILES - SHARED_FILES - info.icons)

    /**
     * @param name of the drawable: a-z, 0-9 and _, not beginning with a digit
     * @param dark the same icon at night, if it looks different
     */
    fun addIcon(name: String, light: DrawnIcon, dark: DrawnIcon? = null) {
        val id = drawable(name)
        write(id, "res/drawable", name, light, dark ?: light)
    }

    /**
     * A picture instead of a drawing, for apps whose logo could not be drawn.
     *
     * @param dark the same at night, if it looks different
     */
    fun addPicture(name: String, png: ByteArray, dark: ByteArray? = null) {
        val id = drawable(name)
        val day = file("res/drawable-nodpi/$name.png", png, stored = true)
        val night = dark?.let { file("res/drawable-night-nodpi/$name.png", it, stored = true) }
        synchronized(table) {
            table.set(id, Config.NO_DENSITY, day)
            if (night != null) table.set(id, Config.NIGHT_NO_DENSITY, night)
        }
    }

    /** The icon that the pack itself has in the list of apps, in the same look as its icons. */
    fun setOwnIcon(icon: SourceIcon, style: Style, system: SystemColours = SystemColours.NONE) {
        val id = synchronized(table) {
            check(!hasOwnIcon) { "the pack has its own icon already" }
            hasOwnIcon = true
            table.add(mipmaps, "ic_launcher")
        }
        val shape = if (style.shape == Shape.LAUNCHER) Shape.CIRCLE else style.shape
        for ((folder, config, look) in listOf(
            Triple("res/mipmap", Config.ALWAYS, style.copy(shape = shape)),
            Triple("res/mipmap-anydpi-v26", Config.FROM_ANDROID_8, style.copy(shape = Shape.LAUNCHER)),
        )) {
            write(id, folder, "ic_launcher", draw(icon, look, false, system), draw(icon, look, true, system), config)
        }
    }

    /** Writes the lists, the manifest and the signature. After that the file is complete. */
    fun finish(filter: AppFilter, categories: List<IconCategory>) {
        if (!hasOwnIcon) setOwnIcon(OwnIcon.plain, Style())
        list("appfilter") {
            tag("iconback", filter.back.mapIndexed { i, name -> "img${i + 1}" to name })
            tag("iconmask", listOfNotNull(filter.mask?.let { "img1" to it }))
            tag("iconupon", listOfNotNull(filter.upon?.let { "img1" to it }))
            tag("scale", listOfNotNull(filter.scale?.let { "factor" to it.toString() }))
            for (it in filter.calendars) tag("calendar", listOf("component" to it.component, "prefix" to it.prefix))
            for (it in filter.icons) tag("item", listOf("component" to it.component, "drawable" to it.drawable))
        }
        list("drawable") {
            for (category in categories) {
                tag("category", listOf("title" to category.title))
                for (name in category.drawables) tag("item", listOf("drawable" to name))
            }
        }
        file("AndroidManifest.xml", manifest(info, ResourceTable.id(mipmaps, 0)))
        // Android 11 and later only install a pack whose resources are not compressed
        table.build().let { zip.add(ZipFile("resources.arsc", it.array, it.size, stored = true)) }
        zip.finish(ApkSignature(key, certificate)::block)
    }

    private fun drawable(name: String): Int {
        require(name.isNotEmpty() && name[0] !in '0'..'9' && name.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }) {
            "\"$name\" cannot be the name of a drawable"
        }
        return synchronized(table) {
            require(names.add(name)) { "the drawable $name is there twice" }
            if (table.full(drawables)) throw full()
            table.add(drawables, name)
        }
    }

    private fun write(id: Int, folder: String, name: String, light: DrawnIcon, dark: DrawnIcon, config: Config = Config.ALWAYS) {
        var day = light
        var night = dark
        fun change(how: (DrawnIcon) -> DrawnIcon) {
            day = how(day)
            night = if (light === dark) day else how(night)
        }
        // Every icon that is still to come needs a file
        val full = synchronized(table) { zip.count + maxOf(0, info.icons - names.size) } >= MOST_FILES - OTHER_FILES
        if (full || synchronized(table) { paints.size } >= gradients) {
            val known = synchronized(table) { (day.layers + night.layers).map { it.paint }.filterTo(HashSet(), paints::knows) }
            change { it.shared(known::contains) }
        }
        if (full) synchronized(table) { change { it.withOnly(paints::nearest) } }
        val oneFile = IconXml.sameForm(day, night)
        val file = file("$folder/$name.xml", icons.write(day, if (oneFile) night else day))
        synchronized(table) { table.set(id, config, file) }
        if (oneFile) return
        check(config == Config.ALWAYS) { "$name looks too different at night" }
        val second = file("$folder-night/$name.xml", icons.write(night, night))
        synchronized(table) { table.set(id, Config.NIGHT, second) }
    }

    /** Puts a file into the APK, or finds the same one that is there already. Returns its path. */
    private fun file(path: String, data: ByteArray, stored: Boolean = false): Value {
        val digest = Digest(MessageDigest.getInstance("SHA-256").digest(data))
        synchronized(table) { written[digest] }?.let { return it }
        val file = ZipFile(path, data, data.size, stored)
        return synchronized(table) {
            written.getOrPut(digest) {
                if (zip.count >= MOST_FILES) throw full()
                zip.add(file)
                table.text(path)
            }
        }
    }

    /** A list for the start screens: some read the resource, some the text file in the assets. */
    private fun list(name: String, content: ListFile.() -> Unit) {
        val list = ListFile().apply(content)
        val file = file("res/xml/$name.xml", list.compiled())
        synchronized(table) { table.set(table.add(lists, name), Config.ALWAYS, file) }
        file("assets/$name.xml", list.text())
    }

    private fun full() =
        PackFullException("The icon pack is full: an APK can hold $MOST_FILES files. Choose fewer icons.")

    private class Digest(private val bytes: ByteArray) {
        override fun equals(other: Any?) = other is Digest && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
    }

    companion object {
        /** An APK can hold 65,535 files. Some room is left for what a signing tool may add. */
        const val MOST_FILES = 65_300

        /** The few files that every pack has, and those that other threads are writing just now. */
        private const val OTHER_FILES = 100

        /** Gradients with 4 bits per color: two kinds of them. */
        private const val SHARED_FILES = 2 * 4096 + OTHER_FILES
    }
}
