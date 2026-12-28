package red.elevated.sundial.engine.apk

/** The texts of a compiled file. Everything else refers to them by their number. */
internal class StringPool(private val utf16: Boolean = false) {

    private val numbers = HashMap<String, Int>()
    private val strings = ArrayList<String>()

    fun number(text: String): Int = numbers.getOrPut(text) {
        strings += text
        strings.size - 1
    }

    /** @param sorted Android then finds a text quickly. The texts have to be in order of their UTF-16 units */
    fun writeTo(out: Bytes, sorted: Boolean = false) {
        // In UTF-8 a length has 15 bits
        val wide = utf16 || strings.any { it.length > LONGEST / 3 && (it.length > LONGEST || it.toByteArray().size > LONGEST) }
        val start = out.size
        val head = HEADER + 4 * strings.size
        out.u16(STRING_POOL).u16(HEADER).u32(0)
            .u32(strings.size).u32(0)
            .u32((if (wide) 0 else UTF8) or (if (sorted) SORTED else 0))
            .u32(head).u32(0)
        val offsets = out.size
        out.zeros(4 * strings.size)
        val texts = out.size
        strings.forEachIndexed { i, text ->
            out.set32(offsets + 4 * i, out.size - texts)
            if (wide) {
                if (text.length > LONGEST) out.u16(text.length shr 16 or 0x8000)
                out.u16(text.length)
                for (c in text) out.u16(c.code)
                out.u16(0)
            } else {
                val bytes = text.toByteArray()
                // The length in UTF-16 units, then in bytes
                for (length in intArrayOf(text.length, bytes.size)) {
                    if (length > 0x7F) out.u8(length shr 8 or 0x80)
                    out.u8(length)
                }
                out.bytes(bytes).u8(0)
            }
        }
        while ((out.size - start) % 4 != 0) out.u8(0)
        out.set32(start + 4, out.size - start)
    }

    private companion object {
        const val STRING_POOL = 0x0001
        const val HEADER = 28
        const val SORTED = 0x001
        const val UTF8 = 0x100
        const val LONGEST = 0x7FFF
    }
}
