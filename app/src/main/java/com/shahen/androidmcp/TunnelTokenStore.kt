package com.shahen.androidmcp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class TunnelTokenStore(context: Context) {
    companion object {
        fun extractAndValidate(raw: String): String? {
            val candidate = Regex("""eyJh[A-Za-z0-9+/=_-]{30,}""").find(raw)?.value ?: raw.trim()
            return runCatching {
                val padded = candidate + "=".repeat((4 - candidate.length % 4) % 4)
                val decoded = Base64.decode(padded, Base64.DEFAULT or Base64.URL_SAFE)
                val json = JSONObject(String(decoded, Charsets.UTF_8))
                if (json.optString("a").isNotBlank() &&
                    json.optString("t").isNotBlank() &&
                    json.optString("s").isNotBlank()
                ) candidate else null
            }.getOrNull()
        }
    }

    private val prefs = context.getSharedPreferences("cloudflare_tunnel_secure", Context.MODE_PRIVATE)
    private val alias = "android_mcp_cloudflare_key"

    @Synchronized fun get(): String {
        val cipherText = prefs.getString("token", null) ?: return ""
        val iv = prefs.getString("iv", null) ?: return ""
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrDefault("")
    }

    @Synchronized fun save(token: String) {
        if (token.isBlank()) {
            prefs.edit().remove("token").remove("iv").commit()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.trim().toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("token", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
