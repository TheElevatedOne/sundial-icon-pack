package red.elevated.sundial.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.Signature
import java.util.zip.ZipFile
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks the archive and its signatures step by step as the descriptions on source.android.com say. */
class SignatureTest {

    private fun ByteBuffer.part(): ByteBuffer {
        val length = getInt()
        val part = slice().order(ByteOrder.LITTLE_ENDIAN)
        part.limit(length)
        position(position() + length)
        return part
    }

    private fun ByteBuffer.rest() = ByteArray(remaining()).also { duplicate().get(it) }

    private fun digest(sections: List<ByteArray>): ByteArray {
        fun number(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
        val pieces = sections.flatMap { section -> (section.indices step (1 shl 20)).map { section.copyOfRange(it, minOf(section.size, it + (1 shl 20))) } }
        val sha = MessageDigest.getInstance("SHA-256")
        val all = pieces.map { sha.digest(byteArrayOf(0xA5.toByte()) + number(it.size) + it) }
        return sha.digest(byteArrayOf(0x5A) + number(pieces.size) + all.fold(ByteArray(0)) { a, b -> a + b })
    }

    private fun check(key: TestKey, apk: ByteArray, algorithm: Int, name: String) {
        val file = ByteBuffer.wrap(apk).order(ByteOrder.LITTLE_ENDIAN)
        val end = apk.size - 22
        assertEquals(0x06054B50, file.getInt(end))
        val list = file.getInt(end + 16)
        assertEquals(end, list + file.getInt(end + 12), "nothing between the list and the end")
        assertEquals("APK Sig Block 42", String(apk, list - 16, 16))
        val size = file.getLong(list - 24).toInt()
        val block = list - size - 8
        assertEquals(size.toLong(), file.getLong(block))

        val signatures = HashMap<Int, ByteBuffer>()
        var at = block + 8
        while (at < list - 24) {
            val length = file.getLong(at).toInt()
            signatures[file.getInt(at + 8)] = ByteBuffer.wrap(apk, at + 12, length - 4).slice().order(ByteOrder.LITTLE_ENDIAN)
            at += 8 + length
        }
        assertEquals(setOf(0x7109871A, 0xF05368C0.toInt()), signatures.keys)

        // The end of the archive as if there were no signature
        val plainEnd = apk.copyOfRange(end, apk.size).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(16, block) }
        val expected = digest(listOf(apk.copyOfRange(0, block), apk.copyOfRange(list, end), plainEnd))
        for ((scheme, value) in signatures) {
            val signer = value.part().part()
            val signed = signer.part()
            if (scheme != 0x7109871A) assertEquals(28 to Int.MAX_VALUE, signer.getInt() to signer.getInt())
            val signature = signer.part().part()
            assertEquals(algorithm, signature.getInt())
            assertContentEquals(key.certificate.publicKey.encoded, signer.part().rest())
            assertTrue(!signer.hasRemaining())
            assertTrue(Signature.getInstance(name).run {
                initVerify(key.certificate)
                update(signed.rest())
                verify(signature.part().rest())
            })
            val digest = signed.part().part()
            assertEquals(algorithm, digest.getInt())
            assertContentEquals(expected, digest.part().rest())
            assertContentEquals(key.certificate.encoded, signed.part().part().rest())
            if (scheme != 0x7109871A) assertEquals(28 to Int.MAX_VALUE, signed.getInt() to signed.getInt())
            val attributes = signed.part()
            if (scheme == 0x7109871A) assertEquals(0xBEEFF00D.toInt() to 3, attributes.part().let { it.getInt() to it.getInt() })
            assertTrue(!attributes.hasRemaining() && !signed.hasRemaining())
        }
    }

    private fun pack(key: TestKey, bytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = PackWriter(out, PackInfo("a.b", "Test", 1, "1", 37), key.key, key.certificate)
        writer.addIcon("two", draw(TestIcons["two"], Style(), false))
        writer.addPicture("noise", Random(1).nextBytes(bytes))
        writer.finish(AppFilter(emptyList()), emptyList())
        return out.toByteArray()
    }

    @Test
    fun `EC key`() {
        val key = TestKey("EC")
        // Less than one piece of 1 MB, and several
        for (size in listOf(100, 3_500_001)) check(key, pack(key, size), 0x0201, "SHA256withECDSA")
    }

    @Test
    fun `RSA key`() = TestKey("RSA").let { check(it, pack(it, 5000), 0x0103, "SHA256withRSA") }

    @Test
    fun `uncompressed files begin at a multiple of 4`() {
        val apk = pack(TestKey("EC"), 5000)
        val file = createTempFile("pack", ".apk")
        try {
            file.writeBytes(apk)
            ZipFile(file.toFile()).use { zip ->
                // Opening every file checks its length and its checksum
                for (entry in zip.entries()) assertEquals(entry.size.toInt(), zip.getInputStream(entry).use { it.readBytes() }.size)
            }
        } finally {
            file.deleteIfExists()
        }
        val data = ByteBuffer.wrap(apk).order(ByteOrder.LITTLE_ENDIAN)
        var at = 0
        var stored = 0
        while (data.getInt(at) == 0x04034B50) {
            val start = at + 30 + data.getShort(at + 26) + data.getShort(at + 28)
            if (data.getShort(at + 8).toInt() == 0) {
                assertEquals(0, start % 4)
                stored++
            }
            at = start + data.getInt(at + 18)
        }
        assertEquals(2, stored, "the picture and resources.arsc")
    }
}
