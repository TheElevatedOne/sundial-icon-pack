package red.elevated.sundial.engine.cut

import java.text.Normalizer

/** A symbol for an app by its name: a rocket for "Space Race". For apps whose own icon is a picture. */
internal object Symbols {

    private val words: List<Pair<String, String>> by lazy {
        resource("words.txt").map { it.substringBefore('\t') to it.substringAfter('\t') }
    }

    private val paths: Map<String, String> by lazy {
        resource("symbols.txt").associate { it.substringBefore('\t') to it.substringAfter('\t') }
    }

    /** The logo and the shadow of a symbol, as paths on the canvas. */
    class Symbol(val logo: String, val shadow: String)

    /** Null if no word of the [label] says what the app is. */
    fun find(label: String): Symbol? {
        val text = plain(label)
        // Special things stand before general ones. A word begins with a space, and most end with one
        val name = words.find { (word) -> word in text }?.second ?: return null
        val (logo, shadow) = paths[name]?.split('\t') ?: return null
        return Symbol(logo, shadow)
    }

    /** Small letters without accents, one space around each word. */
    private fun plain(text: String): String {
        val letters = Normalizer.normalize(text, Normalizer.Form.NFKD).filter { it.code < 128 }.lowercase()
        val out = StringBuilder(" ")
        for (c in letters) {
            if (c in 'a'..'z' || c in '0'..'9' || c == '\'') out.append(c) else if (out.last() != ' ') out.append(' ')
        }
        if (out.last() != ' ') out.append(' ')
        return out.toString()
    }
}
