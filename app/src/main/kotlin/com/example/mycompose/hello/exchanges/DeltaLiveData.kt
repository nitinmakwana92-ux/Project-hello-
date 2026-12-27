package com.example.mycompose.hello.exchanges
import com.example.mycompose.hello.ui.ExchangeCoin
import kotlinx.coroutines.*; import org.json.JSONObject; import java.util.Locale
object DeltaLiveData {
    suspend fun fetchLiveCoins(): List<ExchangeCoin> = withContext(Dispatchers.IO) {
        val raw = ExchangeLiveHttp.getWithRelay("https://api.india.delta.exchange/v2/tickers") ?: return@withContext emptyList()
        runCatching {
            val arr = JSONObject(raw).optJSONArray("result") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val s = o.optString("symbol", "").trim().uppercase(Locale.US)
                    val px = o.optString("close", "").toDoubleOrNull() ?: o.optDouble("close", 0.0)
                    if (s.isBlank() || px <= 0.0 || !px.isFinite()) continue
                    val q = listOf("USD", "USDT", "INR").firstOrNull { s.endsWith(it) && s.length > it.length } ?: "USD"
                    val b = s.removeSuffix(q)
                    add(ExchangeCoin("DELTA", "$b/$q", b, q, b, null, px, o.optDouble("mark_change_24h", 0.0), o.optDouble("volume", 0.0), s))
                }
            }
        }.getOrDefault(emptyList())
    }
}