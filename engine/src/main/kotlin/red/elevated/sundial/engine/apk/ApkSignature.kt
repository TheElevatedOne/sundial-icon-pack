package red.elevated.sundial.engine.apk

import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate

/**
 * The block with the signatures of an APK: scheme v2 for Android 7 and 8, v3 from Android 9 on.
 * The format is described on source.android.com under "APK Signature Scheme v2" and "v3".
 */
internal class ApkSignature(private val key: PrivateKey, private val certificate: X509Certificate) {

    private val algorithm = when (certificate.publicKey.algorithm) {
        "EC" -> EC_SHA256 to "SHA256withECDSA"
        "RSA" -> RSA_SHA256 to "SHA256withRSA"
        else -> throw IllegalArgumentException("a key of the kind ${certificate.publicKey.algorithm} cannot sign an APK")
    }

    fun block(digest: ByteArray): ByteArray {
        // Tells Android 9 and later that the v3 signature was there, should somebody remove it
        val stripping = part(Bytes().u32(0xBEEFF00D.toInt()).u32(3))
        val v2 = signer(digest, versions = null, attributes = stripping)
        val v3 = signer(digest, versions = Bytes().u32(ANDROID_9).u32(Int.MAX_VALUE), attributes = Bytes())

        val pairs = Bytes()
        for ((id, value) in listOf(0x7109871A to v2, 0xF05368C0.toInt() to v3)) {
            pairs.u64(4L + value.size).u32(id).bytes(value)
        }
        val size = pairs.size + 8L + 16
        return Bytes(pairs.size + 32).u64(size).bytes(pairs).u64(size).bytes("APK Sig Block 42".toByteArray()).toArray()
    }

    /** Both schemes look the same but for the versions of Android that v3 is for. */
    private fun signer(digest: ByteArray, versions: Bytes?, attributes: Bytes): Bytes {
        val signed = Bytes()
            .bytes(part(part(Bytes().u32(algorithm.first).bytes(part(digest)))))
            .bytes(part(part(certificate.encoded)))
        versions?.let(signed::bytes)
        signed.bytes(part(attributes))

        val signature = Signature.getInstance(algorithm.second).run {
            initSign(key)
            update(signed.array, 0, signed.size)
            sign()
        }
        val signer = Bytes().bytes(part(signed))
        versions?.let(signer::bytes)
        signer.bytes(part(part(Bytes().u32(algorithm.first).bytes(part(signature)))))
            .bytes(part(certificate.publicKey.encoded))
        return part(part(signer))
    }

    /** With its length before it. */
    private fun part(data: Bytes): Bytes = Bytes(data.size + 4).u32(data.size).bytes(data)

    private fun part(data: ByteArray): Bytes = Bytes(data.size + 4).u32(data.size).bytes(data)

    private companion object {
        const val RSA_SHA256 = 0x0103
        const val EC_SHA256 = 0x0201
        const val ANDROID_9 = 28
    }
}
