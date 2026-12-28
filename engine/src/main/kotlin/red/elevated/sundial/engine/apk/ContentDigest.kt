package red.elevated.sundial.engine.apk

import java.io.OutputStream
import java.security.MessageDigest

/**
 * Passes everything on to [out], and takes the digest that signatures of APKs are made of: SHA-256
 * of each piece of 1 MB, then SHA-256 of all of these.
 */
internal class ContentDigest(private val out: OutputStream) {

    private val sha = MessageDigest.getInstance("SHA-256")
    private val piece = ByteArray(PIECE)
    private var filled = 0
    private val digests = Bytes(4096)
    private var pieces = 0

    /** Bytes written so far. */
    var size = 0L
        private set

    fun write(data: ByteArray, length: Int) {
        var from = 0
        while (from < length) {
            val part = minOf(length - from, PIECE - filled)
            data.copyInto(piece, filled, from, from + part)
            filled += part
            from += part
            if (filled == PIECE) section()
        }
        size += length
    }

    /** Ends the piece. The next part of the file begins with a new one. */
    fun section() {
        if (filled == 0) return
        digest(piece, 0, filled)
        out.write(piece, 0, filled)
        filled = 0
    }

    /** Digest of what was written, the list of the files and the end of the archive. */
    fun digestWith(list: Bytes, end: Bytes): ByteArray {
        for (part in listOf(list, end)) {
            for (from in 0 until part.size step PIECE) digest(part.array, from, minOf(PIECE, part.size - from))
        }
        sha.update(0x5A)
        sha.update(Bytes(4).u32(pieces).toArray())
        sha.update(digests.array, 0, digests.size)
        return sha.digest()
    }

    /** Without the digest. */
    fun plain(data: ByteArray, length: Int = data.size) {
        out.write(data, 0, length)
        size += length
    }

    fun flush() = out.flush()

    private fun digest(data: ByteArray, from: Int, length: Int) {
        sha.update(0xA5.toByte())
        sha.update(Bytes(4).u32(length).toArray())
        sha.update(data, from, length)
        digests.bytes(sha.digest())
        pieces++
    }

    private companion object {
        const val PIECE = 1 shl 20
    }
}
