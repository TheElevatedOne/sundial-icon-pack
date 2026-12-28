package red.elevated.sundial.engine

import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** A key and a certificate that exist only as long as the test runs. */
class TestKey(kind: String) {

    private val pair = KeyPairGenerator.getInstance(kind).apply { initialize(if (kind == "EC") 256 else 2048) }.generateKeyPair()

    val key: PrivateKey = pair.private

    /** The JDK has no way to make a certificate, so this writes the smallest one there is. */
    val certificate: X509Certificate = run {
        val algorithm = der(
            0x30,
            if (kind == "EC") hex("06082A8648CE3D040302") else hex("06092A864886F70D01010B0500"),
        )
        val name = der(0x30, der(0x31, der(0x30, hex("0603550403"), der(0x0C, "Test".toByteArray()))))
        val years = der(0x30, der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray()))
        val content = der(0x30, hex("020101"), algorithm, name, years, name, pair.public.encoded)
        val signature = Signature.getInstance(if (kind == "EC") "SHA256withECDSA" else "SHA256withRSA").run {
            initSign(key)
            update(content)
            sign()
        }
        val whole = der(0x30, content, algorithm, der(0x03, byteArrayOf(0) + signature))
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(whole)) as X509Certificate
    }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
        val content = parts.fold(ByteArray(0)) { all, part -> all + part }
        val length = when {
            content.size < 0x80 -> byteArrayOf(content.size.toByte())
            content.size < 0x100 -> byteArrayOf(0x81.toByte(), content.size.toByte())
            else -> byteArrayOf(0x82.toByte(), (content.size shr 8).toByte(), content.size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + content
    }
}
