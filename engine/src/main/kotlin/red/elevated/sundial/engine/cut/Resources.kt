package red.elevated.sundial.engine.cut

/**
 * Lines of a file in src/main/resources/sundial. The build puts these files into the APK by itself.
 * src/main/python/make_resources.py writes them.
 */
internal fun resource(name: String): List<String> {
    val stream = checkNotNull(Cut::class.java.classLoader?.getResourceAsStream("sundial/$name")) { "sundial/$name is not in the app" }
    return stream.bufferedReader().use { it.readLines() }
}
