package red.elevated.sundial.engine.apk

/**
 * Writes an XML file the way it is in an APK.
 *
 * @param attributes the attributes of Android that can occur in the file, in ascending order
 */
internal class BinaryXml(private val attributes: List<Attribute>, utf16: Boolean = false) {

    private class Field(val attribute: Attribute?, val name: Int, val value: Value)

    private val strings = StringPool(utf16)
    private val nodes = Bytes(2048)
    private val open = ArrayList<Int>()

    // Of the tag that has been opened last and still can get attributes
    private val fields = ArrayList<Field>()
    private var pending = false

    // The names of these attributes have to be the first texts: Android looks them up by number
    private val names = attributes.associateWith { strings.number(it.text) }
    private val prefix = if (attributes.isEmpty()) NONE else strings.number("android")
    private val uri = if (attributes.isEmpty()) NONE else strings.number("http://schemas.android.com/apk/res/android")

    init {
        if (attributes.isNotEmpty()) node(0x0100, 24).u32(prefix).u32(uri)
    }

    fun open(tag: String): BinaryXml = apply {
        flush()
        open += strings.number(tag)
        pending = true
    }

    fun close(): BinaryXml = apply {
        flush()
        node(0x0103, 24).u32(NONE).u32(open.removeAt(open.lastIndex))
    }

    fun set(attribute: Attribute, value: Value): BinaryXml =
        apply { fields += Field(attribute, names.getValue(attribute), value) }

    fun set(attribute: Attribute, text: String): BinaryXml = set(attribute, Value.string(strings.number(text)))

    fun set(attribute: Attribute, value: Float): BinaryXml = set(attribute, Value.float(value))

    /** An attribute without a namespace. */
    fun set(name: String, text: String): BinaryXml =
        apply { fields += Field(null, strings.number(name), Value.string(strings.number(text))) }

    fun build(): ByteArray {
        check(open.isEmpty()) { "a tag was not closed" }
        if (attributes.isNotEmpty()) node(0x0101, 24).u32(prefix).u32(uri)
        val out = Bytes(nodes.size + 4096)
        out.u16(0x0003).u16(8).u32(0)
        strings.writeTo(out)
        if (attributes.isNotEmpty()) {
            out.u16(0x0180).u16(8).u32(8 + 4 * attributes.size)
            for (attribute in attributes) out.u32(attribute.id)
        }
        out.bytes(nodes)
        out.set32(4, out.size)
        return out.toArray()
    }

    private fun flush() {
        if (!pending) return
        pending = false
        // Android walks through its attributes in the order of their numbers
        fields.sortBy { it.attribute?.id ?: Int.MAX_VALUE }
        node(0x0102, 36 + 20 * fields.size).u32(NONE).u32(open.last())
            .u16(20).u16(20).u16(fields.size).u16(0).u16(0).u16(0)
        for (field in fields) {
            nodes.u32(if (field.attribute == null) NONE else uri).u32(field.name)
                .u32(if (field.value.type == Value.STRING) field.value.data else NONE)
                .u16(8).u8(0).u8(field.value.type).u32(field.value.data)
        }
        fields.clear()
    }

    /** Head of a node: kind, size, line 1, no comment. */
    private fun node(kind: Int, size: Int): Bytes = nodes.u16(kind).u16(16).u32(size).u32(1).u32(NONE)

    private companion object {
        const val NONE = -1
    }
}
