package dev.local.vizioremote.storage

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encryption may create a key; decryption MUST NOT create a missing replacement key. */
interface TokenKeyProvider {
    fun forEncryption(): SecretKey
    fun forDecryption(): SecretKey
}

data class TokenBinding(val host: String, val port: Int, val fingerprint: String) {
    internal fun aad(): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(1) // domain/version; length-prefixed fields prevent ambiguous bindings
            for (field in listOf("vizioremote.auth", host, fingerprint)) {
                val encoded = field.toByteArray(Charsets.UTF_8)
                out.writeInt(encoded.size)
                out.write(encoded)
            }
            out.writeInt(port)
        }
    }.toByteArray()
}

interface TokenCipher {
    fun encrypt(token: String, binding: TokenBinding): ByteArray
    fun decrypt(encrypted: ByteArray, binding: TokenBinding): String
}

/** Version byte, 12-byte random IV, then AES-GCM ciphertext including the 128-bit tag. */
class AesGcmTokenCipher(private val keys: TokenKeyProvider) : TokenCipher {
    override fun encrypt(token: String, binding: TokenBinding): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Let Android Keystore generate the IV (caller-provided IVs are disallowed).
        cipher.init(Cipher.ENCRYPT_MODE, keys.forEncryption())
        cipher.updateAAD(binding.aad())
        check(cipher.iv.size == 12) { "Unexpected GCM IV size" }
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
    }

    override fun decrypt(encrypted: ByteArray, binding: TokenBinding): String {
        if (encrypted.size < 29 || encrypted[0] != 1.toByte()) {
            throw GeneralSecurityException("Invalid encrypted token format")
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keys.forDecryption(),
            GCMParameterSpec(128, encrypted.copyOfRange(1, 13)))
        cipher.updateAAD(binding.aad())
        return String(cipher.doFinal(encrypted, 13, encrypted.size - 13), Charsets.UTF_8)
    }
}
