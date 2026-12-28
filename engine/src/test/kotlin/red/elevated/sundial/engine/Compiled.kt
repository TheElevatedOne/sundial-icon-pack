package red.elevated.sundial.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

// Reads compiled files the way Android does, and checks on the way what Android would trip over

/** The texts of a compiled file. They begin at [start], and [end] is where the next part begins. */
class CompiledTexts(private val file: ByteBuffer, private val start: Int) {

    val end = start + file.getInt(start + 4)
    val size = file.getInt(start + 8)
    val sorted = file.getInt(start + 16) and 1 != 0
    val utf8 = file.getInt(start + 16) and 0x100 != 0

    init {
        check(file.getShort(start).toInt() == 1 && file.getShort(start + 2).toInt() == 28 && (end - start) % 4 == 0)
    }

    val all: List<String> by lazy { List(size, ::get) }

    operator fun get(number: Int): String {
        check(number in 0 until size) { "there is no text $number" }
        var at = start + file.getInt(start + 20) + file.getInt(start + 28 + 4 * number)
        if (utf8) {
            fun length(): Int {
                val first = file.get(at++).toInt() and 0xFF
                return if (first and 0x80 == 0) first else (first and 0x7F shl 8) or (file.get(at++).toInt() and 0xFF)
            }
            val units = length()
            val bytes = length()
            check(file.get(at + bytes).toInt() == 0) { "text $number has no end" }
            return String(file.array(), at, bytes, Charsets.UTF_8).also { check(it.length == units) }
        }
        var units = file.getShort(at).toInt() and 0xFFFF
        at += 2
        if (units and 0x8000 != 0) {
            units = (units and 0x7FFF shl 16) or (file.getShort(at).toInt() and 0xFFFF)
            at += 2
        }
        check(file.getShort(at + 2 * units).toInt() == 0) { "text $number has no end" }
        return String(file.array(), at, 2 * units, Charsets.UTF_16LE)
    }
}

/** A compiled XML file. Values are texts as XmlResourceParser.getAttributeValue returns them. */
class CompiledXml(data: ByteArray) : XmlSource {

    class Attribute(val namespace: String?, val name: String, val id: Int, val type: Int, val data: Int, val text: String?)

    private val file = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val texts = CompiledTexts(file, 8)
    private val ids: List<Int>
    private var at: Int
    private val open = ArrayList<String>()

    override var tag = ""
        private set
    var attributes: List<Attribute> = emptyList()
        private set

    init {
        check(file.getShort(0).toInt() == 3 && file.getInt(4) == data.size) { "wrong head" }
        at = texts.end
        ids = if (file.getShort(at).toInt() == 0x0180) List((file.getInt(at + 4) - 8) / 4) { file.getInt(at + 8 + 4 * it) } else emptyList()
        if (ids.isNotEmpty()) at += file.getInt(at + 4)
    }

    override fun next(): Int {
        while (at < file.capacity()) {
            val node = at
            val kind = file.getShort(node).toInt()
            check(file.getShort(node + 2).toInt() == 16) { "wrong head of a node" }
            at += file.getInt(node + 4)
            when (kind) {
                0x0102 -> {
                    tag = texts[file.getInt(node + 20)]
                    open += tag
                    val count = file.getShort(node + 28).toInt()
                    check(at == node + 36 + 20 * count) { "wrong size of $tag" }
                    attributes = List(count) { attribute(node + 36 + 20 * it) }
                    val known = attributes.filter { it.id != 0 }.map { it.id }
                    check(known == known.sorted().distinct()) { "the attributes of $tag are not in order" }
                    return XmlSource.START_TAG
                }
                0x0103 -> {
                    tag = texts[file.getInt(node + 20)]
                    check(open.removeAt(open.lastIndex) == tag) { "$tag was not open" }
                    return XmlSource.END_TAG
                }
                0x0100, 0x0101 -> check(texts[file.getInt(node + 20)] == XmlSource.ANDROID)
                else -> error("unknown node $kind")
            }
        }
        check(at == file.capacity() && open.isEmpty()) { "the file ends too early" }
        return XmlSource.END_DOCUMENT
    }

    private fun attribute(at: Int): Attribute {
        val name = file.getInt(at + 4)
        val type = file.get(at + 15).toInt()
        val data = file.getInt(at + 16)
        check(file.getShort(at + 12).toInt() == 8)
        val text = when (type) {
            0x01 -> "@$data"
            0x03 -> texts[data].also { check(file.getInt(at + 8) == data) }
            0x04 -> java.lang.Float.intBitsToFloat(data).toString()
            0x05 -> "${data shr 8}.0dip".also { check(data and 0xFF == 1) }
            0x10 -> data.toString()
            0x12 -> (data != 0).toString()
            in 0x1C..0x1F -> "#" + Integer.toHexString(data)
            else -> error("unknown type $type")
        }
        return Attribute(file.getInt(at).takeIf { it >= 0 }?.let(texts::get), texts[name], ids.getOrElse(name) { 0 }, type, data, text)
    }

    override fun value(namespace: String?, attribute: String): String? =
        attributes.find { it.namespace == namespace && it.name == attribute }?.text

    /** The whole file as text, one line for each tag. */
    fun print(): String {
        val out = StringBuilder()
        var depth = 0
        while (true) when (next()) {
            XmlSource.START_TAG -> {
                out.append("  ".repeat(depth++)).append(tag)
                for (it in attributes) out.append(' ').append(if (it.namespace != null) "android:" else "").append(it.name).append('=').append(it.text)
                out.append('\n')
            }
            XmlSource.END_TAG -> depth--
            else -> return out.toString()
        }
    }
}

/** resources.arsc. */
class CompiledTable(data: ByteArray) {

    /** @param config the bytes of its description, in which only a few are not 0: place to value */
    class Entry(val id: Int, val type: String, val name: String, val config: Map<Int, Int>, val valueType: Int, val data: Int, val text: String?)

    val packageName: String
    val entries = ArrayList<Entry>()
    val flags = HashMap<Int, Int>()

    init {
        val file = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        check(file.getShort(0).toInt() == 2 && file.getInt(4) == data.size && file.getInt(8) == 1) { "wrong head" }
        val texts = CompiledTexts(file, 12)
        val start = texts.end
        check(file.getShort(start).toInt() == 0x0200 && start + file.getInt(start + 4) == data.size && file.getInt(start + 8) == 0x7F)
        packageName = String(data, start + 12, 256, Charsets.UTF_16LE).trimEnd('\u0000')
        val types = CompiledTexts(file, start + file.getInt(start + 268))
        val keys = CompiledTexts(file, start + file.getInt(start + 276))
        if (keys.sorted) check(keys.all == keys.all.sorted() && !keys.utf8) { "the names are not in order" }
        var at = keys.end
        while (at < data.size) {
            val size = file.getInt(at + 4)
            val type = file.get(at + 8).toInt()
            val count = file.getInt(at + 12)
            when (file.getShort(at).toInt()) {
                0x0202 -> for (i in 0 until count) flags[id(type, i)] = file.getInt(at + 16 + 4 * i)
                0x0201 -> {
                    check(file.getInt(at + 20) == 64)
                    val config = (4 until 64).associateWith { file.get(at + 20 + it).toInt() and 0xFF }.filterValues { it != 0 }
                    val first = at + file.getInt(at + 16)
                    for (i in 0 until count) {
                        val offset = file.getInt(at + 84 + 4 * i)
                        if (offset == -1) continue
                        val entry = first + offset
                        check(file.getShort(entry).toInt() == 8 && file.getShort(entry + 8).toInt() == 8)
                        val valueType = file.get(entry + 11).toInt()
                        val value = file.getInt(entry + 12)
                        entries += Entry(id(type, i), types[type - 1], keys[file.getInt(entry + 4)], config, valueType, value, if (valueType == 3) texts[value] else null)
                    }
                }
                else -> error("unknown part")
            }
            at += size
        }
        check(at == data.size)
    }

    private fun id(type: Int, entry: Int) = 0x7F000000 or (type shl 16) or entry

    /** The value of a resource by day or at night. */
    fun value(id: Int, night: Boolean = false): Entry =
        entries.filter { it.id == id }.let { all -> all.find { night && it.config == mapOf(29 to 0x20) } ?: all.first { it.config.isEmpty() } }
}
