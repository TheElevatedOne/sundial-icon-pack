package red.elevated.shadow.engine.cut

/**
 * Lines of a file in src/main/resources/shadow. The build puts these files into the APK by itself.
 * src/main/python/make_resources.py writes them.
 */
internal fun resource(name: String): List<String> {
    val stream = checkNotNull(Cut::class.java.classLoader?.getResourceAsStream("shadow/$name")) { "shadow/$name is not in the app" }
    return stream.bufferedReader().use { it.readLines() }
}
