package red.elevated.sundial.engine

/** Reads a JSON text into Map, List, String, Double, Boolean and null. */
internal class JsonReader(private val text: String) {

    private var at = 0

    /** @throws IllegalArgumentException if the text is no JSON */
    fun read(): Any? {
        val value = value(0)
        skipSpace()
        require(at == text.length) { "something follows the end at $at" }
        return value
    }

    private fun value(depth: Int): Any? {
        require(depth < 20) { "too many levels" }
        skipSpace()
        return when (peek()) {
            '{' -> {
                val out = LinkedHashMap<String, Any?>()
                items('}') {
                    skipSpace()
                    val key = string()
                    skipSpace()
                    expect(':')
                    out[key] = value(depth + 1)
                }
                out
            }
            '[' -> ArrayList<Any?>().also { out -> items(']') { out += value(depth + 1) } }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private inline fun items(end: Char, item: () -> Unit) {
        at++
        skipSpace()
        if (peek() == end) {
            at++
            return
        }
        while (true) {
            item()
            skipSpace()
            if (peek() == end) break
            expect(',')
        }
        at++
    }

    private fun string(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            val c = peek()
            at++
            when (c) {
                '"' -> return out.toString()
                '\\' -> {
                    val escaped = peek()
                    at++
                    out.append(
                        when (escaped) {
                            'n' -> '\n'
                            't' -> '\t'
                            'r' -> '\r'
                            'b' -> '\b'
                            'f' -> '\u000C'
                            'u' -> {
                                require(at + 4 <= text.length) { "the text ends too early" }
                                val code = requireNotNull(text.substring(at, at + 4).toIntOrNull(16)) { "wrong character at $at" }
                                at += 4
                                code.toChar()
                            }
                            else -> escaped
                        }
                    )
                }
                else -> out.append(c)
            }
        }
    }

    private fun number(): Double {
        val start = at
        while (at < text.length && text[at] in "+-.0123456789eE") at++
        return requireNotNull(text.substring(start, at).toDoubleOrNull()) { "no value at $start" }
    }

    private fun <T> word(word: String, value: T): T {
        require(text.startsWith(word, at)) { "no value at $at" }
        at += word.length
        return value
    }

    private fun skipSpace() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }

    private fun peek(): Char {
        require(at < text.length) { "the text ends too early" }
        return text[at]
    }

    private fun expect(c: Char) {
        require(peek() == c) { "no $c at $at" }
        at++
    }
}
