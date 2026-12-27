package com.greeac.mobile.gree

import android.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encryption used by the Gree Wi-Fi module. V1 = AES-ECB (old firmware), V2 = AES-GCM (V2.x/V3.x). */
enum class CipherVersion { V1, V2 }

class GreeCipher(val version: CipherVersion, key: String? = null) {
    val key: String = key ?: if (version == CipherVersion.V1) GENERIC_V1 else GENERIC_V2
    private val spec = SecretKeySpec(this.key.toByteArray(Charsets.US_ASCII), "AES")

    /** Returns the Base64 pack and, for V2, the Base64 GCM tag. */
    fun encrypt(json: String): Pair<String, String?> {
        val plain = json.toByteArray(Charsets.UTF_8)
        return when (version) {
            CipherVersion.V1 -> {
                val c = Cipher.getInstance("AES/ECB/PKCS5Padding")
                c.init(Cipher.ENCRYPT_MODE, spec)
                b64(c.doFinal(plain)) to null
            }
            CipherVersion.V2 -> {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, spec, GCMParameterSpec(TAG_BITS, NONCE))
                c.updateAAD(AAD)
                val out = c.doFinal(plain)
                val cut = out.size - TAG_BITS / 8
                b64(out.copyOfRange(0, cut)) to b64(out.copyOfRange(cut, out.size))
            }
        }
    }

    fun decrypt(pack: String, tag: String?): String {
        val data = Base64.decode(pack, Base64.DEFAULT)
        val plain = when (version) {
            CipherVersion.V1 -> {
                val c = Cipher.getInstance("AES/ECB/NoPadding")
                c.init(Cipher.DECRYPT_MODE, spec)
                c.doFinal(data)
            }
            CipherVersion.V2 -> {
                requireNotNull(tag) { "GCM reply without tag" }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, spec, GCMParameterSpec(TAG_BITS, NONCE))
                c.updateAAD(AAD)
                c.doFinal(data + Base64.decode(tag, Base64.DEFAULT))
            }
        }
        // The module pads with junk after the closing brace.
        val text = String(plain, Charsets.UTF_8)
        val end = text.lastIndexOf('}')
        require(end >= 0) { "Decrypted payload is not JSON" }
        return text.substring(0, end + 1)
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        const val GENERIC_V1 = "a3K8Bx%2r8Y7#xDh"
        const val GENERIC_V2 = "{yxAHAY_Lm6pbC/<"
        private const val TAG_BITS = 128
        private val NONCE = byteArrayOf(0x54, 0x40, 0x78, 0x44, 0x49, 0x67, 0x5a, 0x51, 0x6c, 0x5e, 0x63, 0x13)
        private val AAD = "qualcomm-test".toByteArray(Charsets.US_ASCII)
    }
}
