package com.example.mycompose.hello.exchanges
import com.example.mycompose.hello.ui.ExchangeCoin
import kotlinx.coroutines.*; import org.json.JSONArray; import java.util.Locale
object CoinDCXLiveData {
    suspend fun fetchLiveCoins(): List<ExchangeCoin> = withContext(Dispatchers.IO) {
        val raw = ExchangeLiveHttp.getWithRelay("https://api.coindcx.com/exchange/ticker") ?: return@withContext emptyList()
        runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val m = o.optString("market", "").trim().uppercase(Locale.US)
                    val px = o.optString("last_price", "").toDoubleOrNull() ?: o.optDouble("last_price", 0.0)
                    if (m.isBlank() || px <= 0.0 || !px.isFinite()) continue
                    val q = listOf("INR", "USDT", "USDC", "BTC").firstOrNull { m.endsWith(it) && m.length > it.length } ?: continue
                    val b = m.removeSuffix(q)
                    val chg = o.optString("change_24_hour", "").toDoubleOrNull() ?: o.optDouble("change_24_hour", 0.0)
                    val vol = o.optString("volume", "").toDoubleOrNull() ?: o.optDouble("volume", 0.0)
                    add(ExchangeCoin("COINDCX", "$b/$q", b, q, b, null, px, if (chg.isFinite()) chg else 0.0, if (vol.isFinite()) vol else 0.0, m))
                }
            }
        }.getOrDefault(emptyList())
    }
}