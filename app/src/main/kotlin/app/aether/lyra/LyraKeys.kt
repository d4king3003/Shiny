package app.aether.lyra

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lyra's keys on the phone (Claude's and ElevenLabs'), sealed with the Android Keystore, and the voice and model chosen.
 * They can come from the computer: a file the computer leaves in the app's own folder over the cable
 * (`Android/data/<app>/files/lyra-keys.json`) is read once, sealed here, and deleted at once.
 */
class LyraKeys(context: Context) {
    private val prefs = context.getSharedPreferences("lyra", Context.MODE_PRIVATE)

    init {
        // From the computer, once.
        val handed = context.getExternalFilesDir(null)?.let { File(it, "lyra-keys.json") }
        if (handed != null && handed.isFile) {
            runCatching {
                val o = Json.parseToJsonElement(handed.readText()) as JsonObject
                fun s(k: String) = (o[k] as? JsonPrimitive)?.content?.trim()?.ifBlank { null }
                s("claude")?.let { put(CLAUDE, it) }
                s("eleven")?.let { put(ELEVEN, it) }
                s("voice")?.let { prefs.edit().putString(VOICE, it).apply() }
                s("model")?.let { prefs.edit().putString(MODEL, it).apply() }
            }
            handed.delete()
        }
    }

    val claude: String? get() = get(CLAUDE)
    val eleven: String? get() = get(ELEVEN)
    val voice: String? get() = prefs.getString(VOICE, null)
    val model: String get() = prefs.getString(MODEL, null) ?: "claude-haiku-5-5"

    fun remove(name: String) = prefs.edit().remove(name).apply()

    fun put(name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit().putString(name, Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? = runCatching {
        val sealed = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12)) }
        String(cipher.doFinal(sealed, 12, sealed.size - 12))
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "lyra-keys"
        const val CLAUDE = "claude"
        const val ELEVEN = "eleven"
        const val VOICE = "voice"
        const val MODEL = "model"
    }
}
