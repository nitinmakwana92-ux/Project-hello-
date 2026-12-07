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
        if (now - cachedLiveTs < 1800L && cachedLiveMap.isNotEmpty()) return cachedLiveMap
        val out = LinkedHashMap<String, Double>(cachedLiveMap)
        runCatching {
            val raw = get("https://api.coindcx.com/exchange/ticker", 5000)
            if (!raw.isNullOrBlank()) {
                val arr = org.json.JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val m = o.optString("market", "").trim().uppercase(java.util.Locale.US)
                    val px = o.optDouble("last_price", 0.0)
                    if (px > 0.0 && px.isFinite() && m.isNotEmpty()) {
                        out[m] = px
                        if (m.endsWith("INR") && m.length > 3) {
                            val b = m.dropLast(3)
                            out["$b/INR"] = px
                            out["COINDCX:$b/INR"] = px
                            out["BINANCEINDIA:$b/INR"] = px
                        } else if (m.endsWith("USDT") && m.length > 4) {
                            val b = m.dropLast(4)
                            out["$b/USDT"] = px
                            out["$b" + "USD"] = px
                            out["COINDCX:$b/USDT"] = px
                            out["BINANCE:$b/USDT"] = px
                        }
                    }
                }
            }
        }
        runCatching {
            val rawD = get("https://api.india.delta.exchange/v2/tickers", 5000)
            if (!rawD.isNullOrBlank()) {
                val arr = org.json.JSONObject(rawD).optJSONArray("result")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val sym = o.optString("symbol", "").trim().uppercase(java.util.Locale.US)
                        val px = o.optDouble("mark_price", o.optDouble("close", 0.0))
                        if (px > 0.0 && px.isFinite() && sym.isNotEmpty()) {
                            out[sym] = px
                            out["DELTA:$sym"] = px
                            if (sym.endsWith("USD") && !sym.endsWith("USDT")) {
                                val b = sym.dropLast(3)
                                out["$b/USDT"] = px
                                out["$b/USD"] = px
                            }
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
