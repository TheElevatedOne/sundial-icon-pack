package red.elevated.sundial.engine.apk

/** When a value of a resource counts: at night, for a density of the screen, from a version of Android on. */
internal enum class Config(private val mode: Int = 0, private val density: Int = 0, private val sdk: Int = 0) {
    ALWAYS,
    NIGHT(mode = 0x20),
    NO_DENSITY(density = 0xFFFF),
    NIGHT_NO_DENSITY(mode = 0x20, density = 0xFFFF),
    FROM_ANDROID_8(sdk = 26),
    ;

    /** Tells Android which changes of the phone can make another value count. */
    fun difference(other: Config): Int =
        (if (mode != other.mode) 0x0200 else 0) or (if (density != other.density) 0x0100 else 0) or (if (sdk != other.sdk) 0x0400 else 0)

    fun writeTo(out: Bytes) {
        out.u32(SIZE).zeros(10).u16(density).zeros(8).u16(sdk).zeros(3).u8(mode).zeros(SIZE - 30)
    }

    companion object {
        const val SIZE = 64
    }
}

/** resources.arsc: which file or value belongs to which resource. */
internal class ResourceTable(private val packageName: String) {

    private class Column(val config: Config) {
        var values = arrayOfNulls<Value>(64)

        operator fun set(entry: Int, value: Value) {
            if (entry >= values.size) values = values.copyOf(maxOf(values.size * 2, entry + 1))
            values[entry] = value
        }

        operator fun get(entry: Int) = values.getOrNull(entry)
    }

    private class Type(val name: String) {
        val names = ArrayList<String>()
        val columns = ArrayList<Column>()
    }

    private val types = ArrayList<Type>()
    private val strings = StringPool()

    /** Text of a value, for example the path of a file. */
    fun text(text: String): Value = Value.string(strings.number(text))

    /** Room for [ROOM] more entries under this name. Returns the number of the type. */
    fun type(name: String): Int {
        types += Type(name)
        return types.size - 1
    }

    fun full(type: Int): Boolean = types[type].names.size >= ROOM

    /** A new resource. Returns its id. */
    fun add(type: Int, name: String): Int {
        val names = types[type].names
        check(names.size < ROOM) { "too many resources of the type ${types[type].name}" }
        names += name
        return id(type, names.size - 1)
    }

    fun set(id: Int, config: Config, value: Value) {
        val columns = types[(id shr 16 and 0xFF) - 1].columns
        val column = columns.find { it.config == config } ?: Column(config).also { columns += it }
        column[id and 0xFFFF] = value
    }

    fun build(): Bytes {
        // In order and with a mark, or start screens would search through all names for each app.
        // In UTF-16, because Android 7 writes beyond a buffer when it searches sorted UTF-8 texts
        val names = types.flatMap { it.names }.toSortedSet()
        val keys = StringPool(utf16 = true)
        for (name in names) keys.number(name)

        val out = Bytes(1 shl 16)
        out.u16(0x0002).u16(12).u32(0).u32(1)
        strings.writeTo(out)

        val start = out.size
        out.u16(0x0200).u16(PACKAGE_HEADER).u32(0).u32(0x7F)
        require(packageName.length < 128) { "the name of the package is too long" }
        for (i in 0 until 128) out.u16(packageName.getOrNull(i)?.code ?: 0)
        val fields = out.size
        out.u32(0).u32(0).u32(0).u32(0).u32(0)

        out.set32(fields, out.size - start)
        StringPool(utf16 = true).apply { for (type in types) number(type.name) }.writeTo(out)
        out.set32(fields + 8, out.size - start)
        keys.writeTo(out, sorted = true)

        types.forEachIndexed { i, type -> if (type.names.isNotEmpty()) write(out, i + 1, type, keys) }
        out.set32(start + 4, out.size - start)
        out.set32(4, out.size)
        return out
    }

    private fun write(out: Bytes, number: Int, type: Type, keys: StringPool) {
        val count = type.names.size
        out.u16(0x0202).u16(16).u32(16 + 4 * count).u8(number).u8(0).u16(type.columns.size).u32(count)
        for (entry in 0 until count) {
            val configs = type.columns.filter { it[entry] != null }.map { it.config }
            out.u32(configs.fold(0) { all, one -> configs.fold(all) { more, other -> more or one.difference(other) } })
        }
        for (column in type.columns) {
            val start = out.size
            val head = 20 + Config.SIZE
            out.u16(0x0201).u16(head).u32(0).u8(number).u8(0).u16(0).u32(count).u32(head + 4 * count)
            column.config.writeTo(out)
            val offsets = out.size
            out.zeros(4 * count)
            val entries = out.size
            for (entry in 0 until count) {
                val value = column[entry]
                out.set32(offsets + 4 * entry, if (value == null) -1 else out.size - entries)
                if (value == null) continue
                out.u16(8).u16(0).u32(keys.number(type.names[entry]))
                out.u16(8).u8(0).u8(value.type).u32(value.data)
            }
            out.set32(start + 4, out.size - start)
        }
    }

    companion object {
        /** An entry has a number of 16 bits. A few are left free. */
        const val ROOM = 65_000
        private const val PACKAGE_HEADER = 288

        fun id(type: Int, entry: Int): Int = 0x7F000000 or (type + 1 shl 16) or entry
    }
}
