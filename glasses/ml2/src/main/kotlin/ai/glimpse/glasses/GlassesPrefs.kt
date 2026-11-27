package ai.glimpse.glasses

import ai.glimpse.devices.TriggerKey
import ai.glimpse.devices.protocol.PairingStore
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.KeyEvent
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings that live on the glasses: identity, learned buttons, optional phone address. */
class GlassesPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("glimpse_glasses", Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    val deviceName: String =
        if (Build.MANUFACTURER.contains("magic", ignoreCase = true) || Build.MODEL.contains("magic", ignoreCase = true)) "Magic Leap 2"
        else "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    val deviceModel: String = "${Build.MANUFACTURER}/${Build.MODEL}/API${Build.VERSION.SDK_INT}"

    /** "192.168.43.1" or "192.168.43.1:47321": used when network discovery can't find the phone. */
    var manualPhoneAddress: String
        get() = prefs.getString("manual_host", "").orEmpty()
        set(v) = prefs.edit().putString("manual_host", v.trim()).apply()

    /** Use the rotation-vector sensor as a compass. Off if the device's heading isn't north-referenced. */
    var useCompass: Boolean
        get() = prefs.getBoolean("use_compass", true)
        set(v) = prefs.edit().putBoolean("use_compass", v).apply()

    fun keyFor(keyCode: Int): TriggerKey? {
        val learned = prefs.getString("key.$keyCode", null)?.let { runCatching { TriggerKey.valueOf(it) }.getOrNull() }
        if (learned != null) return learned
        if (prefs.getBoolean("learned", false)) return null
        return DEFAULTS[keyCode]
    }

    fun saveLearned(map: Map<Int, TriggerKey>) {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("key.") }.forEach(e::remove)
        map.forEach { (code, key) -> e.putString("key.$code", key.name) }
        e.putBoolean("learned", true).apply()
    }

    companion object {
        /**
         * Guesses until the wearer runs "Learn my buttons": Magic Leap 2 controller key codes are
         * not documented, so the client asks the user to press each button once instead.
         * Volume keys are included so a spare phone can act as test glasses.
         */
        val DEFAULTS: Map<Int, TriggerKey> = mapOf(
            KeyEvent.KEYCODE_BUTTON_R1 to TriggerKey.SPEAK,
            KeyEvent.KEYCODE_BUTTON_L1 to TriggerKey.SPEAK,
            KeyEvent.KEYCODE_BUTTON_A to TriggerKey.SPEAK,
            KeyEvent.KEYCODE_VOLUME_DOWN to TriggerKey.SPEAK,
            KeyEvent.KEYCODE_BUTTON_R2 to TriggerKey.LOOK,
            KeyEvent.KEYCODE_BUTTON_L2 to TriggerKey.LOOK,
            KeyEvent.KEYCODE_BUTTON_B to TriggerKey.LOOK,
            KeyEvent.KEYCODE_DPAD_CENTER to TriggerKey.LOOK,
            KeyEvent.KEYCODE_VOLUME_UP to TriggerKey.LOOK,
            KeyEvent.KEYCODE_MENU to TriggerKey.HUSH,
            KeyEvent.KEYCODE_BUTTON_START to TriggerKey.HUSH,
            KeyEvent.KEYCODE_BUTTON_Y to TriggerKey.HUSH,
        )
    }
}

/** The phone's pairing key on the glasses, AES-GCM encrypted with an Android Keystore key. */
class GlassesPairingStore(context: Context) : PairingStore {
    private val prefs = context.applicationContext.getSharedPreferences("glimpse_glasses_pairing", Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    override fun key(peerId: String): ByteArray? = prefs.getString("key.$peerId", null)?.let { stored ->
        runCatching {
            val blob = Base64.getDecoder().decode(stored)
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, blob, 0, 12)) }.doFinal(blob, 12, blob.size - 12)
        }.getOrNull()
    }

    override fun save(peerId: String, peerName: String, key: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val blob = c.iv + c.doFinal(key)
        prefs.edit().putString("key.$peerId", Base64.getEncoder().encodeToString(blob)).putString("name.$peerId", peerName).apply()
    }

    override fun remove(peerId: String) { prefs.edit().remove("key.$peerId").remove("name.$peerId").apply() }

    override fun peers(): Map<String, String> =
        prefs.all.keys.filter { it.startsWith("key.") }.map { it.removePrefix("key.") }.associateWith { prefs.getString("name.$it", "Phone").orEmpty() }

    private companion object { const val ALIAS = "glimpse_glasses_pairing_v1" }
}
