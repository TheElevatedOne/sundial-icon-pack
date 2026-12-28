package red.elevated.shadow.engine

import java.io.File
import java.io.FileOutputStream

/**
 * Builds a pack from a folder with icons, to check it with Google's tools and to measure the time.
 *
 * Arguments: folder with the icons, APK to write, style as JSON (or "-"), number of icons (more than
 * there are: they are used again with other colours), number of threads
 */
fun main(args: Array<String>) {
    val folder = IconFolder(File(args[0]))
    val out = File(args[1])
    val style = styleOf(args[2].takeIf { it != "-" } ?: "standard")
    val given = folder.names
    val count = args.getOrNull(3)?.toInt() ?: given.size
    // Without copies each icon is read when its turn comes, as in the app: there may be a lot of them
    val sources = given.take(if (count > given.size) given.size else 200).map(folder::read)
    val threads = args.getOrNull(4)?.toInt() ?: 1
    val key = TestKey("EC")
    val system = TEST_SYSTEM

    // The first icons only warm up the Java machine
    repeat(200) { draw(sources[it % sources.size], style, false, system) }
    val names = List(count) { if (it < given.size) given[it] else "x${it}_${given[it % given.size].drop(2)}" }
    val start = System.nanoTime()
    FileOutputStream(out).use { stream ->
        val info = PackInfo("red.elevated.shadow.custom", "Shadow (own colours)", 29_000_000, "2026.12.28", 37, icons = count)
        val writer = PackWriter(stream, info, key.key, key.certificate)
        fun add(i: Int) {
            val source = if (count > given.size) sources[i % sources.size] else folder.read(names[i])
            // Used again: other colours, and another path so that it is not the same file
            val icon = if (i < given.size) source else SourceIcon(
                names[i], source.appColours.map { it xor (i * 2654435761L).toInt() or BLACK }.toIntArray(),
                source.layers.map { if (it.role == Role.LOGO) it.copy(path = it.path + "M$i,0l1 0 0 1z") else it },
            )
            writer.addIcon(names[i], draw(icon, style, false, system), if (style.hasNight) draw(icon, style, true, system) else null)
        }
        if (threads == 1) names.indices.forEach(::add)
        else List(threads) { t -> Thread { for (i in t until count step threads) add(i) }.apply { start() } }.forEach { it.join() }
        writer.setOwnIcon(sources[0], style, system)
        writer.finish(
            AppFilter(names.map { AppIcon("ComponentInfo{com.example.$it/com.example.$it.MainActivity}", it) }, back = listOf(names[0]), scale = 0.6f),
            names.chunked(500).mapIndexed { i, part -> IconCategory("Icons \"${i + 1}\" & more", part) },
        )
    }
    println("$count icons in ${(System.nanoTime() - start) / 1_000_000} ms, ${out.length() / 1024} KB")
}
