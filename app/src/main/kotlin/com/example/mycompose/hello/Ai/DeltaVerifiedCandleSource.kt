package com.example.mycompose.hello.Ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * HELLO_DELTA_VERIFIED_WARMUP_20261114
 * Public GET-only OHLC source. No authentication, trading, orders or keys.
 * Strictly accepts unique, completed, chronologically consecutive 1m candles.
 */
object DeltaVerifiedCandleSource {
    data class Candle(val timeMs: Long, val high: Double, val low: Double, val close: Double)

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun closedOneMinute(symbol: String, testnet: Boolean): List<Candle> =
        withContext(Dispatchers.IO) {
            // Fixed public domain and validated product symbol; never accept arbitrary URLs.
            if (!Regex("^[A-Z0-9]{2,24}USD$").matches(symbol)) return@withContext emptyList()
            val minuteMs = 60_000L
            val currentStart = System.currentTimeMillis() / minuteMs * minuteMs
            val newestClosedMs = currentStart - minuteMs
            val oldestMs = newestClosedMs - 299L * minuteMs
            val host = if (testnet) "cdn-ind.testnet.deltaex.org" else "api.india.delta.exchange"
            val url = okhttp3.HttpUrl.Builder()
                .scheme("https")
                .host(host)
                .addPathSegment("v2")
                .addPathSegment("history")
                .addPathSegment("candles")
                .addQueryParameter("resolution", "1m")
                .addQueryParameter("symbol", symbol)
                .addQueryParameter("start", (oldestMs / 1000L).toString())
                .addQueryParameter("end", (newestClosedMs / 1000L).toString())
                .build()
            try {
                client.newCall(Request.Builder().url(url).header("Accept", "application/json").get().build())
                    .execute().use { response ->
                        if (!response.isSuccessful) {
                            Log.w("CANDLE_WARMUP", "$symbol Delta OHLC HTTP=${response.code}")
                            return@use emptyList<Candle>()
                        }
                        val root = JSONObject(response.body?.string().orEmpty())
                        if (!root.optBoolean("success", false)) {
                            Log.w("CANDLE_WARMUP", "$symbol Delta OHLC success=false")
                            return@use emptyList<Candle>()
                        }
                        val rows = root.optJSONArray("result") ?: return@use emptyList<Candle>()
                        val byTime = sortedMapOf<Long, Candle>()
                        for (index in 0 until rows.length()) {
                            val row = rows.optJSONObject(index) ?: continue
                            val rawTs = row.optLong("time", 0L)
                            val ts = if (rawTs > 100_000_000_000L) rawTs else rawTs * 1000L
                            val high = row.optDouble("high", Double.NaN)
                            val low = row.optDouble("low", Double.NaN)
                            val close = row.optDouble("close", Double.NaN)
                            if (ts !in oldestMs..newestClosedMs || ts % minuteMs != 0L ||
                                !high.isFinite() || !low.isFinite() || !close.isFinite() ||
                                low <= 0.0 || low > close || close > high) continue
                            byTime[ts] = Candle(ts, high, low, close)
                        }
                        // Enforce consecutive minute bars: never interpolate missing candles.
                        val mostRecent = byTime.values.toList().takeLast(200)
                        val consecutive = mostRecent.zipWithNext().all { (a, b) ->
                            b.timeMs - a.timeMs == minuteMs
                        }
                        val fresh = mostRecent.lastOrNull()?.let { newestClosedMs - it.timeMs <= 2L * minuteMs } ?: false
                        if (mostRecent.size < 200 || !consecutive || !fresh) {
                            Log.w("CANDLE_WARMUP", "$symbol Delta OHLC unqualified: ${mostRecent.size}/200 contiguous=$consecutive fresh=$fresh")
                            emptyList()
                        } else mostRecent
                    }
            } catch (e: Exception) {
                Log.w("CANDLE_WARMUP", "$symbol Delta OHLC request failed: ${e.javaClass.simpleName}")
                emptyList()
            }
        }
}
