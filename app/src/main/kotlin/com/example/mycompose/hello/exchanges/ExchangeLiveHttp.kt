package com.example.mycompose.hello.exchanges

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object ExchangeLiveHttp {
    @Volatile var authToken: String = ""
    @Volatile var deviceId: String = ""

    fun setAuth(token: String, devId: String) {
        if (token.isNotBlank()) authToken = token.trim()
        if (devId.isNotBlank()) deviceId = devId.trim()
    }

    private fun openGet(urlStr: String, timeoutMs: Int = 8000): String? {
        var c: HttpURLConnection? = null
        return try {
            c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-Nitin-App-Client", "ProNitinAndroidV1")
                if (authToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $authToken")
                if (deviceId.isNotBlank()) setRequestProperty("X-Device-ID", deviceId)
            }
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Exception) { null } finally { try { c?.disconnect() } catch (_: Exception) {} }
    }

    fun getWithRelay(urlStr: String, timeoutMs: Int = 8000): String? = get(urlStr, timeoutMs)

    fun get(urlStr: String, timeoutMs: Int = 8000): String? {
        openGet(urlStr, timeoutMs)?.let { return it }
        return try {
            val enc = URLEncoder.encode(urlStr, "UTF-8")
            openGet("https://bot.nitinalgo.com/relay?url=" + enc, timeoutMs + 2000)
        } catch (_: Exception) { null }
    }

    fun getVpsMarketData(exchangeId: String, limit: Int = 150): String? {
        return openGet("https://bot.nitinalgo.com/v1/trading/markets?exchange=" + exchangeId + "&limit=" + limit, 8000)
    }

    fun getAccountsJson(): String? {
        return openGet("https://bot.nitinalgo.com/v1/trading/accounts", 6000)
    }

    @Volatile private var cachedLiveMap: Map<String, Double> = emptyMap()
    @Volatile private var cachedLiveTs: Long = 0L

    fun getAllLivePricesMap(): Map<String, Double> {
        val now = System.currentTimeMillis()
        if (now - cachedLiveTs < 25_000L && cachedLiveMap.isNotEmpty()) return cachedLiveMap
        val out = LinkedHashMap<String, Double>(cachedLiveMap)
        for (ex in listOf("coindcx", "delta")) {
            runCatching {
                val raw = openGet(("https://bot." + "nitinalgo.com" + "/v1/trading/markets?exchange=" + ex + "&limit=80"), 6000)
                if (!raw.isNullOrBlank()) {
                    val obj = org.json.JSONObject(raw)
                    val arr = obj.optJSONArray("items") ?: org.json.JSONArray()
                    for (i in 0 until arr.length()) {
                        val it = arr.optJSONObject(i) ?: continue
                        val sym = it.optString("symbol", "").trim().uppercase(java.util.Locale.US)
                        val px = it.optDouble("price", it.optDouble("last", 0.0))
                        if (sym.isNotBlank() && px > 0.0) {
                            out[sym] = px
                            out[sym.replace("/", "")] = px
                        }
                    }
                }
            }
        }
        if (out.isNotEmpty()) {
            cachedLiveMap = out
            cachedLiveTs = now
        }
        return cachedLiveMap
    }
}
