package red.elevated.sundial.engine.apk

import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** A file for the archive, already compressed. Can be made on any thread. */
internal class ZipFile(val name: String, data: ByteArray, length: Int, val stored: Boolean) {

    val plainSize = length
    val crc: Int = CRC32().apply { update(data, 0, length) }.value.toInt()
    val data: ByteArray
    val size: Int

    init {
        if (stored) {
            this.data = data
            size = length
        } else {
            val deflater = Deflater(LEVEL, true)
            try {
                deflater.setInput(data, 0, length)
                deflater.finish()
                var out = ByteArray(length / 2 + 64)
                var filled = 0
                while (!deflater.finished()) {
                    if (filled == out.size) out = out.copyOf(out.size * 2)
                    filled += deflater.deflate(out, filled, out.size - filled)
                }
                this.data = out
                size = filled
            } finally {
                deflater.end()
            }
        }
    }

    private companion object {
        /** More takes twice as long for 2 % less. */
        const val LEVEL = 5
    }
}

/**
 * Writes a zip archive from the beginning to the end, and takes the checksums for the signature on
 * the way. Nothing is kept but the list of the files.
 */
internal class ZipOutput(out: OutputStream) {

    private val out = ContentDigest(out)
    private val list = Bytes(1 shl 14)

    /** Number of files so far. */
    var count = 0
        private set

    /** Files that are not compressed begin at a multiple of 4, so that Android can map them into memory. */
    fun add(file: ZipFile) {
        val name = file.name.toByteArray()
        val at = out.size
        if (at > MOST_BYTES) throw PackTooLargeException("The pack gets larger than 2 GB.")
        var padding = 0
        if (file.stored) {
            val start = at + 30 + name.size
            padding = 6 + (-(start + 6) and 3).toInt()
        }
        val head = Bytes(64 + name.size)
        head.u32(0x04034B50).u16(VERSION)
        fields(head, file, name.size, padding)
        head.bytes(name)
        // A field that only fills up, the same one that Google's own tools write
        if (padding > 0) head.u16(0xD935).u16(padding - 4).u16(4).zeros(padding - 6)
        out.write(head.array, head.size)
        out.write(file.data, file.size)

        list.u32(0x02014B50).u16(VERSION).u16(VERSION)
        fields(list, file, name.size, 0)
        list.u16(0).u16(0).u16(0).u32(0).u32(at.toInt()).bytes(name)
        count++
    }

    /** What stands both before a file and in the list. */
    private fun fields(to: Bytes, file: ZipFile, name: Int, extra: Int) {
        // No flags, the method, and 1980-01-01 as the time: nothing about when it was made
        to.u16(0).u16(if (file.stored) 0 else 8).u16(0).u16(0x21)
        to.u32(file.crc).u32(file.size).u32(file.plainSize).u16(name).u16(extra)
    }

    /** @param block makes the signature block from the digest of the whole archive */
    fun finish(block: (digest: ByteArray) -> ByteArray) {
        check(count <= 0xFFFF) { "too many files for a zip archive" }
        val listAt = out.size

        fun end(listAt: Long) = Bytes(22).u32(0x06054B50).u16(0).u16(0).u16(count).u16(count)
            .u32(list.size).u32(listAt.toInt()).u16(0)

        // The signature lies between the files and the list, and is made as if it were not there
        out.section()
        val signature = block(out.digestWith(list, end(listAt)))
        out.plain(signature)
        out.plain(list.array, list.size)
        out.plain(end(listAt + signature.size).toArray())
        out.flush()
    }

    private companion object {
        const val VERSION = 20
        const val MOST_BYTES = Int.MAX_VALUE - (1 shl 28)
    }
}

/** The pack would be larger than an APK can be. */
class PackTooLargeException(message: String) : Exception(message)
