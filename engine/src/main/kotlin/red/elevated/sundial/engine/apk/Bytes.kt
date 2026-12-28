package red.elevated.sundial.engine.apk

/** A growing row of bytes. Numbers are little-endian, as everywhere in Android's files. */
internal class Bytes(room: Int = 256) {

    var array = ByteArray(room)
        private set
    var size = 0
        private set

    fun u8(value: Int): Bytes = apply {
        grow(1)
        array[size++] = value.toByte()
    }

    fun u16(value: Int): Bytes = apply {
        grow(2)
        array[size++] = value.toByte()
        array[size++] = (value shr 8).toByte()
    }

    fun u32(value: Int): Bytes = apply {
        grow(4)
        set32(size, value)
        size += 4
    }

    fun u64(value: Long): Bytes = u32(value.toInt()).u32((value ushr 32).toInt())

    fun bytes(from: ByteArray, length: Int = from.size): Bytes = apply {
        grow(length)
        from.copyInto(array, size, 0, length)
        size += length
    }

    fun bytes(from: Bytes): Bytes = bytes(from.array, from.size)

    fun zeros(count: Int): Bytes = apply {
        grow(count)
        array.fill(0, size, size + count)
        size += count
    }

    /** Up to the next multiple of 4. */
    fun align(): Bytes = zeros(-size and 3)

    fun set32(at: Int, value: Int) {
        array[at] = value.toByte()
        array[at + 1] = (value shr 8).toByte()
        array[at + 2] = (value shr 16).toByte()
        array[at + 3] = (value shr 24).toByte()
    }

    fun toArray(): ByteArray = array.copyOf(size)

    private fun grow(by: Int) {
        if (size + by > array.size) array = array.copyOf(maxOf(array.size * 2, size + by))
    }
}
