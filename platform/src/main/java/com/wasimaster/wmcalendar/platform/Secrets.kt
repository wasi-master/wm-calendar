package com.wasimaster.wmcalendar.platform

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
 * Passwords and tokens, encrypted with a key that lives in the phone's key store and never
 * leaves it. Not part of backups: a restored phone signs in again.
 */
object Secrets {
    private const val ALIAS = "wmcalendar-secrets"

    /** Synchronized: two first uses at once would each make a key, and the second would orphan what the first sealed. */
    @Synchronized
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    /** Drops a key the key store holds but can no longer use. */
    @Synchronized
    private fun dropKey() {
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun seal(value: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(value.toByteArray())
    }

    /**
     * Seals and keeps [value] under [name], or forgets it when null. Throws when the key store
     * cannot seal it; the value kept before is forgotten then, so a changed password that could
     * not be saved is not quietly replaced by the old one.
     */
    fun put(context: Context, name: String, value: String?) {
        if (value == null) {
            prefs(context).edit().remove(name).apply(); return
        }
        val out = try {
            try {
                seal(value)
            } catch (e: java.security.InvalidKeyException) {
                // The key is there but unusable (the key store was reset under it): what it sealed
                // cannot be opened either way, so a new key seals this.
                dropKey()
                seal(value)
            }
        } catch (t: Exception) {
            prefs(context).edit().remove(name).apply()
            throw t
        }
        prefs(context).edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun get(context: Context, name: String): String? = runCatching {
        val raw = Base64.decode(prefs(context).getString(name, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()
}
