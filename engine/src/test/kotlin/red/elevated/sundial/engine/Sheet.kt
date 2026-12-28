package red.elevated.sundial.engine

import java.io.File

/** Icons from a folder: files of the pack in drawable/ and color/, or icons in redrawn/ as RedrawTool writes them. */
class IconFolder(private val folder: File) {

    private val paints = PaintCache { TextXml(File(folder, "color/${it.removePrefix("@color/")}.xml").readText()) }
    private val redrawn = list("redrawn", ".txt")

    val names: List<String> = (list("drawable", ".xml") + redrawn).sorted()

    private fun list(kind: String, ending: String): Set<String> =
        File(folder, kind).list().orEmpty().filter { it.endsWith(ending) }.map { it.removeSuffix(ending) }.toSet()

    fun read(name: String): SourceIcon =
        if (name in redrawn) requireNotNull(Redrawn.fromText(File(folder, "redrawn/$name.txt").readText())) { "$name.txt" }.icon
        else SourceIcon.read(name, TextXml(File(folder, "drawable/$name.xml").readText()), paints)
}

/** Colors as Android 12 gives them, here another one for each resource. check_pack.py works them out in the same way. */
val TEST_SYSTEM = SystemColours { BLACK or it * 40503 }

/** A style as JSON, or the name of a ready-made one. */
fun styleOf(text: String): Style =
    Presets.all.find { it.id == text }?.style ?: requireNotNull(Style.fromJson(text)) { "no style: $text" }

/**
 * Writes icons in many styles for src/test/python/sheet.py, which makes a picture of them.
 *
 * Arguments: folder with the icons, file to write, file with the lines "label, tab, dark or light,
 * tab, style as JSON", then the names of the icons (all if there are none).
 */
fun main(args: Array<String>) {
    val icons = IconFolder(File(args[0])).run { args.drop(3).ifEmpty { names }.map(::read) }
    File(args[1]).bufferedWriter().use { out ->
        for (line in File(args[2]).readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (label, wallpaper, json) = line.split('\t')
            val style = styleOf(json)
            for (icon in icons) {
                val svg = draw(icon, style, dark = wallpaper == "dark", system = TEST_SYSTEM).toSvg()
                out.write("$label\t$wallpaper\t${icon.name}\t$svg\n")
            }
        }
    }
}
