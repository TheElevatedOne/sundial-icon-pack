package red.elevated.sundial.engine

import java.awt.image.BufferedImage
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.imageio.ImageIO
import red.elevated.sundial.engine.cut.Plane
import red.elevated.sundial.engine.cut.cut
import red.elevated.sundial.engine.cut.quality

fun readPicture(file: File): Picture {
    val image = ImageIO.read(file)
    return Picture(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
}

/** What this thread used of the processor, in ns: the same however busy the computer is. */
fun cpuTime(): Long = ManagementFactory.getThreadMXBean().currentThreadCpuTime

private fun Plane.save(file: File) {
    val image = BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)
    image.raster.setSamples(0, 0, width, height, 0, IntArray(data.size) { (data[it] * 255 + 0.5f).toInt() })
    ImageIO.write(image, "png", file)
}

/**
 * Cuts the logos out of all pictures of a folder, for the comparison with tools/cutout.py.
 *
 * Arguments: folder with PNG files, folder to write to, number of threads, and perhaps the only
 * names to do. Writes a mask for each and a line of JSON in cut.jsonl
 */
fun main(args: Array<String>) {
    val (from, to) = args.map(::File)
    val only = args.drop(3).toSet()
    val files = from.listFiles { file -> file.extension == "png" && (only.isEmpty() || file.nameWithoutExtension in only) }.orEmpty().sorted()
    to.mkdirs()
    val pool = Executors.newFixedThreadPool(args[2].toInt())
    val lines: List<Future<String>> = files.map { file ->
        pool.submit<String> {
            val picture = readPicture(file)
            val start = cpuTime()
            val cut = cut(picture)
            val time = (cpuTime() - start) / 1_000_000
            cut.logo?.save(File(to, file.name))
            val m = cut.measures
            val numbers = mapOf(
                "areas" to m.areas, "outline" to m.outline, "pieces" to m.pieces, "busy" to m.busy, "thick" to m.thick, "share" to m.share,
                "lost" to m.lost, "off" to m.off, "k" to m.scale, "plates" to m.plates, "at_rim" to m.atRim, "matted" to m.matted, "gaps" to m.gaps,
                "free" to m.free,
            ).entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
            fun colours(list: IntArray) = list.joinToString(",", "[", "]") { "\"${(it and 0xFFFFFF).toString(16).padStart(6, '0')}\"" }
            "{\"id\":\"${file.nameWithoutExtension}\",\"ms\":$time,\"rate\":${cut.quality(false)},\"game\":${cut.quality(true)},\"doubts\":${cut.doubts.map { "\"$it\"" }}," +
                "\"info\":$numbers,\"palette\":${colours(cut.colours.palette)},\"field\":${colours(cut.colours.field)}}\n"
        }
    }
    File(to, "cut.jsonl").bufferedWriter().use { out -> lines.forEach { out.write(it.get()) } }
    pool.shutdown()
}
