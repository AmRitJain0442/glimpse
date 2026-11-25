package ai.glimpse.security

import ai.glimpse.audit.AuditCipher
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure AES-GCM payload encryption/decryption using a [SecretKey] provider.
 * Payload layout: `[1-byte ivLength][iv bytes][ciphertext + 128-bit GCM auth tag]`.
 */
class AesGcmCipher(
    private val keyProvider: () -> SecretKey,
) : AuditCipher {

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        require(iv.size in 1..127) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)

        val output = ByteArray(1 + iv.size + ciphertext.size)
        output[0] = iv.size.toByte()
        iv.copyInto(output, destinationOffset = 1)
        ciphertext.copyInto(output, destinationOffset = 1 + iv.size)
        return output
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= 2) { "Encrypted payload too short" }
        val ivLength = ciphertext[0].toInt() and 0xff
        require(ivLength in 1..127) { "Invalid IV length: $ivLength" }
        require(ciphertext.size > 1 + ivLength) { "Encrypted payload missing ciphertext" }

        val iv = ciphertext.copyOfRange(1, 1 + ivLength)
        val encryptedBytes = ciphertext.copyOfRange(1 + ivLength, ciphertext.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encryptedBytes)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Android Keystore-backed AES-256-GCM cipher implementing [AuditCipher] and used
 * to encrypt API keys stored in DataStore without deprecated `security-crypto`.
 */
object KeystoreAesGcmCipher : AuditCipher {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val DEFAULT_KEY_ALIAS = "glimpse_master_aes_gcm_key"

    private val delegate = AesGcmCipher { getOrCreateKey(DEFAULT_KEY_ALIAS) }

    override fun encrypt(plaintext: ByteArray): ByteArray = delegate.encrypt(plaintext)

    override fun decrypt(ciphertext: ByteArray): ByteArray = delegate.decrypt(ciphertext)

    @Synchronized
    internal fun getOrCreateKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) {
            return existing
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
