package org.byosreal.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import byosreal.SavedSession
import byosreal.SessionStorage
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json

internal class AndroidSessions(context: Context) : SessionStorage {
    private val preferences = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val alias = "byosreal.session"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val purpose = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(alias, purpose)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    override fun load(): SavedSession? {
        val data = preferences.getString("session", null) ?: return null
        return try {
            val encoded = Base64.decode(data, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encoded, 0, 12))
            val plain = cipher.doFinal(encoded, 12, encoded.size - 12)
            Json.decodeFromString<SavedSession>(plain.decodeToString())
        } catch (_: Exception) {
            save(null)
            null
        }
    }

    override fun save(session: SavedSession?) {
        if (session == null) {
            preferences.edit().clear().apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val data = cipher.iv + cipher.doFinal(Json.encodeToString(session).encodeToByteArray())
        preferences.edit().putString("session", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }
}
