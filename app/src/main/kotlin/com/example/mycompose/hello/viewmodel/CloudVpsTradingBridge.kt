package com.example.mycompose.hello.viewmodel

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Mobile is a remote dashboard/control plane only when Cloud Mode is enabled.
 * The VPS owns AI keys, exchange secrets, scanners, BUY/SELL and position exits.
 *
 * SECURITY:
 * - Only HTTPS cloud URLs are accepted.
 * - AI/exchange secrets are never sent from the Android app.
 * - The mobile token is only a cloud-control bearer token.
 */
class CloudVpsTradingBridge(private val context: Context) {
    companion object {
        private const val PREFS = "hello_cloud_vps"
        private const val KEY_URL = "url"
        private const val KEY_TOKEN = "token"
        private const val KEY_ENABLED = "enabled"
        private const val TAG = "CloudVpsBridge"
        private const val DEFAULT_URL = "https://api.nitinalgo.com"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun saveConfig(url: String, token: String, enabled: Boolean = true) {
        val cleanUrl = url.trim().trimEnd('/')
        require(cleanUrl.startsWith("https://")) { "Cloud VPS URL must use HTTPS" }
        require(token.trim().isNotBlank()) { "Cloud VPS token is required" }
        prefs.edit()
            .putString(KEY_URL, cleanUrl)
            .putString(KEY_TOKEN, token.trim())
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun clearConfig() {
        prefs.edit().clear().apply()
    }

    fun isConfigured(): Boolean =
        prefs.getBoolean(KEY_ENABLED, false) &&
            prefs.getString(KEY_URL, "").orEmpty().startsWith("https://") &&
            prefs.getString(KEY_TOKEN, "").orEmpty().isNotBlank()

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun configuredUrl(): String = prefs.getString(KEY_URL, DEFAULT_URL).orEmpty()

    fun ensureDefaultConfig(): Boolean {
        if (prefs.getString(KEY_URL, "").orEmpty().isNotBlank()) return isConfigured()
        val token = com.example.mycompose.hello.BuildConfig.CLOUD_CLIENT_TOKEN.trim()
        if (token.isBlank()) return false
        saveConfig(DEFAULT_URL, token, true)
        return true
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Read-only public health check: does not require a cloud-control token. */
    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        val url = configuredUrl().trimEnd('/') + "/health"
        runCatching {
            val request = Request.Builder().url(url)
                .get().addHeader("Accept", "application/json").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val raw = response.body?.string().orEmpty()
                val status = JSONObject(raw).optString("status")
                status.equals("ok", ignoreCase = true) || status.equals("healthy", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    suspend fun status(): JSONObject? = withContext(Dispatchers.IO) {
        requestJson("/v1/status", "GET")
    }

    /**
     * Cloud Bot ON/OFF controls NEW BUY entries only.
     * Existing cloud positions remain under the VPS position manager.
     */
    suspend fun setCloudNewEntries(enabled: Boolean): JSONObject? = withContext(Dispatchers.IO) {
        postJson(
            "/v1/control",
            JSONObject().put("engine_enabled", true).put("new_entries_enabled", enabled)
        )
    }

    /** Full cloud engine start/stop. Normally keep engine_enabled=true permanently. */
    suspend fun setCloudEngine(enabled: Boolean): JSONObject? = withContext(Dispatchers.IO) {
        postJson(
            "/v1/control",
            JSONObject().put("engine_enabled", enabled)
                .put("new_entries_enabled", enabled)
        )
    }

    /**
     * Compatibility signal endpoint. It is not required for autonomous scanning;
     * the VPS engine can generate its own signals while the mobile app is offline.
     */
    suspend fun sendSignal(
        symbol: String,
        action: String,
        strategy: String,
        confidence: Double,
        price: Double,
        timestamp: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isConfigured() || symbol.isBlank() || price <= 0.0) return@withContext false
        runCatching {
            val body = JSONObject()
                .put("symbol", symbol)
                .put("action", action.uppercase())
                .put("strategy", strategy)
                .put("confidence", confidence.coerceIn(0.0, 100.0))
                .put("price", price)
                .put("timestamp", timestamp)
                .toString()
            postJson("/v1/signal", JSONObject(body)) != null
        }.getOrElse {
            Log.w(TAG, "Cloud signal failed: ${it.message}")
            false
        }
    }

    private fun requestJson(path: String, method: String): JSONObject? {
        if (!isConfigured()) return null
        return runCatching {
            val url = prefs.getString(KEY_URL, "").orEmpty() + path
            val token = prefs.getString(KEY_TOKEN, "").orEmpty()
            val request = Request.Builder()
                .url(url)
                .method(method, null)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.w(TAG, "Cloud $path HTTP ${response.code}: ${raw.take(300)}")
                    return null
                }
                JSONObject(raw)
            }
        }.getOrElse {
            Log.w(TAG, "Cloud $path failed: ${it.message}")
            null
        }
    }

    private fun postJson(path: String, body: JSONObject): JSONObject? {
        if (!isConfigured()) return null
        return runCatching {
            val url = prefs.getString(KEY_URL, "").orEmpty() + path
            val token = prefs.getString(KEY_TOKEN, "").orEmpty()
            val request = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Content-Type", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.w(TAG, "Cloud $path HTTP ${response.code}: ${raw.take(300)}")
                    return null
                }
                JSONObject(raw)
            }
        }.getOrElse {
            Log.w(TAG, "Cloud $path failed: ${it.message}")
            null
        }
    }
}
