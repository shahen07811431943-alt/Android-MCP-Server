package com.shahen.androidmcp

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore

/**
 * Cloudflare OAuth public-client flow (Authorization Code + PKCE).
 * A registered Cloudflare OAuth client ID is required; never embed a client secret in the APK.
 */
class CloudflareOAuthClient(private val context: Context) {
    companion object {
        // Set this to the public OAuth client ID registered for this Android app.
        const val OAUTH_CLIENT_ID = "CONFIGURE_CLOUDFLARE_OAUTH_CLIENT_ID"
        const val REDIRECT_URI = "androidmcp://oauth/callback"
        private const val AUTH_ENDPOINT = "https://dash.cloudflare.com/oauth2/auth"
        private const val TOKEN_ENDPOINT = "https://dash.cloudflare.com/oauth2/token"
        private const val API = "https://api.cloudflare.com/client/v4"
        private const val PREFS = "cloudflare_oauth_state"
        private const val KEY_ALIAS = "android_mcp_cloudflare_oauth_key"
        private const val SCOPES = "openid offline_access account:read zone:read cloudflare_tunnel:write dns:write"
    }

    data class Account(val id: String, val name: String)
    data class Zone(val id: String, val name: String)
    data class Tunnel(val id: String, val token: String)

    fun authorizationUri(): Uri {
        check(OAUTH_CLIENT_ID != "CONFIGURE_CLOUDFLARE_OAUTH_CLIENT_ID") {
            "لم يتم إعداد معرف OAuth الخاص بالتطبيق بعد"
        }
        val verifierBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(verifierBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val state = UUID.randomUUID().toString()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("pkce_verifier", verifier).putString("oauth_state", state).apply()
        return Uri.parse(AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", OAUTH_CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
    }

    fun handleRedirect(uri: Uri): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val expected = prefs.getString("oauth_state", null)
        require(uri.scheme == "androidmcp" && uri.host == "oauth" && uri.path == "/callback") {
            "رد OAuth غير صالح"
        }
        require(uri.getQueryParameter("state") == expected && !expected.isNullOrBlank()) {
            "فشل التحقق من OAuth state"
        }
        uri.getQueryParameter("error")?.let { throw IllegalStateException("رفض Cloudflare تسجيل الدخول: $it") }
        val code = uri.getQueryParameter("code") ?: error("لم يرجع Cloudflare رمز التفويض")
        val verifier = prefs.getString("pkce_verifier", null) ?: error("انتهت جلسة تسجيل الدخول؛ أعد المحاولة")
        val body = form(
            "grant_type" to "authorization_code",
            "client_id" to OAUTH_CLIENT_ID,
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "code_verifier" to verifier
        )
        val response = request(TOKEN_ENDPOINT, "POST", body, null)
        val access = response.getString("access_token")
        saveSecret("access_token", access)
        response.optString("refresh_token").takeIf { it.isNotBlank() }?.let { saveSecret("refresh_token", it) }
        prefs.edit().remove("pkce_verifier").remove("oauth_state").apply()
        return access
    }

    fun loadAccounts(accessToken: String): List<Account> =
        apiGet("/accounts", accessToken).getJSONArray("result").let { array ->
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                Account(item.getString("id"), item.optString("name", "Cloudflare account"))
            }
        }

    fun loadZones(accessToken: String, accountId: String): List<Zone> =
        apiGet("/zones?account.id=" + enc(accountId) + "&per_page=50", accessToken)
            .getJSONArray("result").let { array ->
                (0 until array.length()).map { i ->
                    val item = array.getJSONObject(i)
                    Zone(item.getString("id"), item.getString("name"))
                }
            }

    fun createNamedTunnel(accessToken: String, accountId: String, name: String): Tunnel {
        val body = JSONObject().put("name", name).put("config_src", "cloudflare").toString()
        val result = request("$API/accounts/${enc(accountId)}/cfd_tunnel", "POST", body, accessToken)
            .getJSONObject("result")
        return Tunnel(result.getString("id"), result.getString("token"))
    }

    fun configureHostname(accessToken: String, accountId: String, tunnelId: String, hostname: String) {
        val ingress = JSONArray()
            .put(JSONObject().put("hostname", hostname).put("service", "http://127.0.0.1:8765")
                .put("originRequest", JSONObject()))
            .put(JSONObject().put("service", "http_status:404"))
        val body = JSONObject().put("config", JSONObject().put("ingress", ingress)).toString()
        request("$API/accounts/${enc(accountId)}/cfd_tunnel/${enc(tunnelId)}/configurations",
            "PUT", body, accessToken)
    }

    fun createDnsRecord(accessToken: String, zoneId: String, hostname: String, tunnelId: String) {
        val body = JSONObject()
            .put("type", "CNAME")
            .put("name", hostname)
            .put("content", "$tunnelId.cfargotunnel.com")
            .put("proxied", true)
            .toString()
        request("$API/zones/${enc(zoneId)}/dns_records", "POST", body, accessToken)
    }

    fun savedAccessToken(): String? = loadSecret("access_token")

    private fun apiGet(path: String, token: String) = request(API + path, "GET", null, token)

    private fun request(url: String, method: String, body: String?, token: String?): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("Accept", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        val json = runCatching { JSONObject(text) }.getOrElse {
            throw IllegalStateException("استجابة Cloudflare غير مفهومة (HTTP $status)")
        }
        if (status !in 200..299 || !json.optBoolean("success", status in 200..299)) {
            val errors = json.optJSONArray("errors")
            val message = if (errors != null && errors.length() > 0)
                errors.getJSONObject(0).optString("message", "Cloudflare API error")
            else "Cloudflare API error (HTTP $status)"
            throw IllegalStateException(message)
        }
        return json
    }

    private fun form(vararg values: Pair<String, String>) =
        values.joinToString("&") { enc(it.first) + "=" + enc(it.second) }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun saveSecret(name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(value.toByteArray())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$name.enc", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("$name.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).apply()
    }

    private fun loadSecret(name: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString("$name.enc", null) ?: return null
        val iv = prefs.getString("$name.iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrNull()
    }
}
