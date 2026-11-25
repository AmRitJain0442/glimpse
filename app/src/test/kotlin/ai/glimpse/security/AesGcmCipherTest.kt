package ai.glimpse.security

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@DisplayName("AesGcmCipher")
class AesGcmCipherTest {

    private fun generateTestKey(): SecretKey {
        val gen = KeyGenerator.getInstance("AES")
        gen.init(256)
        return gen.generateKey()
    }

    @Test
    fun `encrypts and decrypts UTF-8 key material with distinct IVs`() {
        val key = generateTestKey()
        val cipher = AesGcmCipher { key }
        val secret = "AIzaSyTestKeyMaterial12345".toByteArray(Charsets.UTF_8)

        val enc1 = cipher.encrypt(secret)
        val enc2 = cipher.encrypt(secret)

        // Randomized IV ensures identical plaintext produces different ciphertexts
        assertFalse(enc1.contentEquals(enc2))
        assertArrayEquals(secret, cipher.decrypt(enc1))
        assertArrayEquals(secret, cipher.decrypt(enc2))
    }

    @Test
    fun `tampered ciphertext fails GCM authentication tag check`() {
        val key = generateTestKey()
        val cipher = AesGcmCipher { key }
        val encrypted = cipher.encrypt("wf-secret-token".toByteArray(Charsets.UTF_8))

        // Flip a bit in the ciphertext body
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0x01).toByte()

        assertThrows(AEADBadTagException::class.java) {
            cipher.decrypt(encrypted)
        }
    }
}
