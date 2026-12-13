package com.nightshift.tracker.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Settings for photo import, and the API key.
 *
 * The key is encrypted with an AES-GCM key that lives in the Android Keystore
 * and never leaves it. Only the ciphertext is written to this app's private
 * preferences, which are excluded from Android backup (allowBackup=false and
 * the data extraction rules), and the key is never logged, exported or put in
 * the JSON backup.
 */
object ImportPrefs {
    private const val FILE = "ai_import"
    private const val KEY_CIPHER = "api_key_enc"
    private const val KEY_MODEL = "model"
    private const val KEY_MRN_MIN = "mrn_min"
    private const val KEY_MRN_MAX = "mrn_max"
    // A new key, so the photo is kept by default even where the old "off" was saved.
    private const val KEY_KEEP_PHOTO = "keep_photo_until_end"
    private const val KEY_GEMMA = "gemma_on"
    private const val KEY_GEMMA_WIFI = "gemma_wifi_only"
    private const val KEY_LEVEL = "level"
    private const val KEY_SHIFT_TYPE = "shift_type"
    private const val KEY_NUDGES = "nudges_on"
    private const val KEY_AUTO_SAVE = "auto_save_confident"
    private const val ALIAS = "nightshift_api_key"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun model(context: Context): String =
        prefs(context).getString(KEY_MODEL, null)?.takeIf { it in IMPORT_MODELS } ?: DEFAULT_IMPORT_MODEL

    fun setModel(context: Context, model: String) = prefs(context).edit().putString(KEY_MODEL, model).apply()

    fun mrnDigits(context: Context): IntRange {
        val p = prefs(context)
        val min = p.getInt(KEY_MRN_MIN, 6).coerceIn(4, 12)
        val max = p.getInt(KEY_MRN_MAX, 10).coerceIn(min, 12)
        return min..max
    }

    fun setMrnDigits(context: Context, range: IntRange) =
        prefs(context).edit().putInt(KEY_MRN_MIN, range.first).putInt(KEY_MRN_MAX, range.last).apply()

    fun keepPhoto(context: Context): Boolean = prefs(context).getBoolean(KEY_KEEP_PHOTO, true)

    fun setKeepPhoto(context: Context, keep: Boolean) = prefs(context).edit().putBoolean(KEY_KEEP_PHOTO, keep).apply()

    /** Run the on-phone Gemma pass after the rules scrub, when the model is downloaded. */
    fun gemmaOn(context: Context): Boolean = prefs(context).getBoolean(KEY_GEMMA, true)

    fun setGemmaOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_GEMMA, on).apply()

    fun gemmaWifiOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_GEMMA_WIFI, true)

    fun setGemmaWifiOnly(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_GEMMA_WIFI, on).apply()

    /** intern, reg, at or consultant. Null until it has been set once. */
    fun level(context: Context): String? = prefs(context).getString(KEY_LEVEL, null)?.takeIf { it in LEVELS }

    fun setLevel(context: Context, level: String) = prefs(context).edit().putString(KEY_LEVEL, level).apply()

    /** nights, days or weekend. Null until it has been set once. */
    fun shiftType(context: Context): String? = prefs(context).getString(KEY_SHIFT_TYPE, null)?.takeIf { it in SHIFT_TYPES }

    fun setShiftType(context: Context, type: String) = prefs(context).edit().putString(KEY_SHIFT_TYPE, type).apply()

    /** Due-soon and have-you-chased reminders. On unless you turn them off. */
    fun nudgesOn(context: Context): Boolean = prefs(context).getBoolean(KEY_NUDGES, true)

    fun setNudgesOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_NUDGES, on).apply()

    /** Skip the check screen when the import is confident. On by default. */
    fun autoSave(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_SAVE, true)

    fun setAutoSave(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO_SAVE, on).apply()

    fun hasKey(context: Context): Boolean = prefs(context).contains(KEY_CIPHER)

    fun setApiKey(context: Context, value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            prefs(context).edit().remove(KEY_CIPHER).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val sealed = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val stored = b64(cipher.iv) + ":" + b64(sealed)
        prefs(context).edit().putString(KEY_CIPHER, stored).apply()
    }

    /** Blank when not set or when it can't be decrypted (e.g. after a restore). */
    fun apiKey(context: Context): String {
        val stored = prefs(context).getString(KEY_CIPHER, null) ?: return ""
        return runCatching {
            val (iv, sealed) = stored.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec
                .Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
