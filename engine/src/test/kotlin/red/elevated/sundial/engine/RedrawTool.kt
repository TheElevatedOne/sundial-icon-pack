package red.elevated.sundial.engine

import java.io.File
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Redraws icons as the app does it for apps that no list knows. src/test/python/sheet.py makes a
 * picture of the result.
 *
 * Arguments: folder with NAME.png (512 px) and perhaps NAME.themed.png (768 px, 108 dp), names.tsv
 * with NAME, tab, label of the app, and perhaps tab, "game"; the file to write, number of threads, icons in a row, style,
 * folder for the icons as text, which PackTool and Sheet can read
 */
fun main(args: Array<String>) {
    val folder = File(args[0])
    val style = styleOf(args.getOrNull(5) ?: "standard")
    val texts = args.getOrNull(6)?.let { File(it, "redrawn") }
    texts?.mkdirs()
    val pool = Executors.newFixedThreadPool(args[3].toInt())
    val done: List<Future<String>> = File(args[1]).readLines().mapIndexed { i, line ->
        val (name, label, kind) = "$line\t".split('\t')
        pool.submit<String> {
            val file = File(folder, "$name.png")
            val themed = File(folder, "$name.themed.png").takeIf { it.exists() }?.let(::readPicture)
            val start = cpuTime()
            val made = RealIcon(label, readPicture(file), themed, kind == "game").redraw("x$i")
            val time = (cpuTime() - start) / 1_000_000
            println("$name\t${made.kind}\t${made.quality}\t${if (themed != null) "themed" else "-"}\t$time ms\t${made.toText().length} characters")
            texts?.let { File(it, "x$i.txt").writeText(made.toText()) }
            val drawn = draw(made.icon, style, false)
            var svg = drawn.toSvg()
            if (made.kind == Redrawn.Kind.PICTURE) {
                val data = Base64.getEncoder().encodeToString(file.readBytes())
                val size = Redrawn.PICTURE_END - Redrawn.PICTURE_START
                svg = svg.replace(
                    "</svg>",
                    "<clipPath id=\"p\"><path d=\"${Redrawn.PICTURE_CLIP}\"/></clipPath><image clip-path=\"url(#p)\" x=\"${Redrawn.PICTURE_START}\" " +
                        "y=\"${Redrawn.PICTURE_START}\" width=\"$size\" height=\"$size\" href=\"data:image/png;base64,$data\"/></svg>",
                )
            }
            "row ${i / args[4].toInt() + 1}\tlight\t$name\t$svg\n"
        }
    }
    File(args[2]).bufferedWriter().use { out -> done.forEach { out.write(it.get()) } }
    pool.shutdown()
}
