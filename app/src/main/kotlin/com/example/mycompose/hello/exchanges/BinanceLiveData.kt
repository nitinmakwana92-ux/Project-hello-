package com.example.mycompose.hello.exchanges
import com.example.mycompose.hello.ui.ExchangeCoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import android.util.Log

object BinanceLiveData {
    suspend fun fetchLiveCoins(): List<ExchangeCoin> = withContext(Dispatchers.IO) {
        val raw = ExchangeLiveHttp.getVpsMarketData("binance") ?: return@withContext emptyList<ExchangeCoin>()
        try {
            val r = JSONObject(raw)
            val arr = r.optJSONArray("markets") ?: r.optJSONArray("items") ?: return@withContext emptyList<ExchangeCoin>()
            val out = ArrayList<ExchangeCoin>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sym = o.optString("symbol", "").trim().uppercase(Locale.US)
                val px = o.optDouble("price", o.optDouble("last", 0.0))
                if (!sym.contains("/") || px <= 0.0 || !px.isFinite()) continue
                val p = sym.split("/")
                if (p.size != 2) continue
                out.add(ExchangeCoin("BINANCE", sym, p[0], p[1], p[0], null, px, o.optDouble("change_24h", 0.0), o.optDouble("volume", 0.0), sym))
            }
            out
        } catch (e: IOException) {
            Log.e("BinanceLiveData", "Network error fetching live coins", e)
            return@withContext emptyList<ExchangeCoin>()
        } catch (e: JSONException) {
            Log.e("BinanceLiveData", "JSON parsing error", e)
            return@withContext emptyList<ExchangeCoin>()
        } catch (e: Exception) {
            Log.e("BinanceLiveData", "Unexpected error", e)
            return@withContext emptyList<ExchangeCoin>()
        }
    }
}