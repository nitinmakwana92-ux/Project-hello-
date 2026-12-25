package com.example.mycompose.hello.ui

import android.annotation.SuppressLint
import android.net.Uri
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.*
import com.example.mycompose.hello.viewmodel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.*

// ============================================================
// SCROLL THUMB — MANUAL SETTINGS (A to Z)
// Change these values to manually tune the coin-list thumb.

// ... (the rest of the original file continues)

// ---------------------------------------------------
// LAUNCHED EFFECT: Background polling for live delta positions
// ---------------------------------------------------
LaunchedEffect(Unit) {
    // Background polling on IO dispatcher
    val pollJob = launch(viewModelScope.coroutineContext + SupervisorJob()) {
        while (viewModelScope.isActive) {
            viewModel.refreshLiveDeltaPositionsNow()
            delay(60_000L)
        }
    }
    onDispose { pollJob.cancel() }
}

// ---------------------------------------------------
// LOAD DATA FUNCTION
// ---------------------------------------------------
fun loadData() {
    error = null

    scope.launch {
        error = null

        try {
            // FAST INITIAL LOAD: fetch the first five CoinGecko market pages
            // in parallel and render them within a 5-second startup window.
            // The remaining pages continue loading in the background, so the
            // list eventually contains the full live CoinGecko universe.
            // Start CoinGecko and live-exchange fallback together. The UI
            // gets a real live universe within the startup window even when
            // CoinGecko is temporarily rate-limited.
            val initialResult =
                withTimeoutOrNull(5_000L) {
                    coroutineScope {
                        val gecko = async(Dispatchers.IO) {
                            fetchCoinGeckoPagesParallel(1, 5, concurrency = 4)
                        }
                        val exchange = async(Dispatchers.IO) {
                            fetchLiveExchangeFallbackCoins()
                        }

                        // Whichever live source responds first wins. This
                        // prevents a slow/rate-limited CoinGecko request
                        // from consuming the complete 5-second startup.
                        select<List<CoinGeckoCoin>> {
                            gecko.onAwait { data ->
                                if (data.any { it.currentPrice > 0.0 }) {
                                    data
                                } else {
                                    exchange.await()
                                }
                        }
                        exchange.onAwait { data ->
                            if (data.any { it.currentPrice > 0.0 }) {
                                data
                            } else {
                                gecko.await()
                            }
                        }
                    }
                }.orEmpty()
            runCatching {
                val sp = appContext.getSharedPreferences("trading_bot_prefs", android.content.Context.MODE_PRIVATE)
                com.example.mycompose.hello.exchanges.ExchangeLiveHttp.setAuth(sp.getString("session_token", "") ?: "", sp.getString("device_id", "") ?: "")
                // LIVE_2S_MARKET_TICKER_V1
                val directExchangeRows = fetchAllExchangeCoinRows()
                if (directExchangeRows.isNotEmpty()) {
                    coins = directExchangeRows
                    coins = coins.distinctBy { norm(it.symbol) }; saveCoinListCache(appContext, coins.toList())
                }
                scope.launch {
                    while (true) {
                        kotlinx.coroutines.delay(60_000L)
                        val _pm = appContext.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                        if (_pm != null && !_pm.isInteractive) continue
                        val lmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.example.mycompose.hello.exchanges.ExchangeLiveHttp.getAllLivePricesMap()
                        }
                        if (lmap.isNotEmpty() && coins.isNotEmpty()) {
                            coins = coins.map { item ->
                                val symU = item.symbol.trim().uppercase(java.util.Locale.US)
                                val baseU = symU.substringBefore("/")
                                val px = lmap[symU] ?: lmap["$baseU/INR"] ?: lmap["$baseU/USDT"] ?: lmap[baseU + "USD"]
                                if (px != null && px > 0.0 && px != item.currentPrice) item.copy(currentPrice = px) else item
                            }
                        }
                    }
                }
                if (initialResult.isNotEmpty()) {
                    coins = initialResult
                    scope.launch {
                        val exchangeRows = fetchAllExchangeCoinRows()
                        if (exchangeRows.isNotEmpty()) {
                            val merged = LinkedHashMap<String, CoinGeckoCoin>(coins.size + exchangeRows.size)
                            coins.forEach { merged[it.id] = it }
                            exchangeRows.forEach { merged[it.id] = it }
                            coins = merged.values.toList()
                            saveCoinListCache(appContext, coins.toList())
                        }
                    }
                    sparkCoins = enrichSparklines(
                        initialResult.sortedByDescending { it.totalVolume }
                    ).take(5)
                    lastGeckoRefresh = System.currentTimeMillis()
                }
            } catch (_: Exception) {
                error = "Live data nahi aa raha. Retry karo."
            }

            initialLoadFinished = true
            loading = false
        }
    }
}

// Move the periodic refresh loop to a background coroutine on IO dispatcher
// to avoid blocking the UI thread.
LaunchedEffect(Unit) {
    // Background refresh on IO dispatcher
    val refreshJob = launch(viewModelScope.coroutineContext + SupervisorJob()) {
        while (viewModelScope.isActive) {
            if (initialLoadFinished && !loading) {
                try {
                    val gecko = fetchCoinGeckoPagesParallel(1, 5, concurrency = 3)
                    if (gecko.any { it.currentPrice > 0 }) {
                        val freshById = gecko.associateBy { it.id }
                        coins = coins.map { old -> freshById[old.id] ?: old } +
                                gecko.filter { fresh -> coins.none { it.id == fresh.id } }

                        sparkCoins = enrichSparklines(
                            coins.sortedByDescending { it.totalVolume }
                        ).take(5)

                        val refreshSnapshot = coins.toList()
                        scope.launch(Dispatchers.IO) {
                            saveCoinListCache(appContext, refreshSnapshot)
                        }
                        lastGeckoRefresh = System.currentTimeMillis()
                    }
                } catch (_: Exception) {
                    // ignore
                }
                delay(60_000L)
            }
        }
    }
    onDispose { refreshJob.cancel() }
}

// ---------------------------------------------------
// LAUNCH loadData ONCE
// ---------------------------------------------------
LaunchedEffect(Unit) {
    loadData()
}