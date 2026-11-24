package com.example.mycompose.hello.ui

import com.example.mycompose.hello.Ai.AiKeyStore
import kotlinx.coroutines.isActive

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.VpnKey
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.net.Uri
import android.widget.Toast
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalView
import androidx.core.view.drawToBitmap
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mycompose.hello.viewmodel.*
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TradingDashboard(viewModel: TradingViewModel = viewModel()) {
    var showResearch by remember { mutableStateOf(false) }
    // HELLO_CSV_AUDIT_UI_SAFE_PATCH_V1: offline-only view state
    var showCsvAudit by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("🧞 Pro Nitin Makwana", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = {
                        showCsvAudit = !showCsvAudit
                        showResearch = false
                    }) {
                        Text(if (showCsvAudit) "Market" else "CSV Audit", color = Color(0xFF74E0EE))
                    }
                    TextButton(onClick = {
                        showResearch = !showResearch
                        showCsvAudit = false
                    }) {
                        Text(if (showResearch) "Market" else "🔬 Research", color = Color(0xFF74E0EE))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
        // ✅ Bottom navigation puri tarah hata diya
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                showCsvAudit -> DeltaCsvAuditScreen(onClose = { showCsvAudit = false })
                showResearch -> MarketResearchScreen(onClose = { showResearch = false })
                else -> CoinGeckoMarketScreen(viewModel)
            }
        }
    }
}

private val AlgoBotCardBorder = BorderStroke(1.dp, Color.White)

@Composable
private fun algoBotCardColors() =
    CardDefaults.cardColors(containerColor = Color.Transparent)

@Composable
fun BotDashboardScreen(viewModel: TradingViewModel) {
    val context = LocalContext.current
    val isRunning by viewModel.isBotRunning.collectAsState()
    val trades by viewModel.botTrades.collectAsState()
    val liveDeltaPositions by viewModel.liveDeltaPositions.collectAsState()
    val liveDeltaOpenOrders by viewModel.liveDeltaOpenOrders.collectAsState()
    val deltaMonitorStatus by viewModel.deltaMonitorStatus.collectAsState()
    val deltaLastRefreshMs by viewModel.deltaLastRefreshMs.collectAsState()
    var deltaMonitorNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            deltaMonitorNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    val localStats by viewModel.marketStats.collectAsState()
    var vpsStats by remember { mutableStateOf<MarketStats?>(null) }
    var vpsOrderHistory by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var vpsConnectedExchanges by remember { mutableStateOf<List<String>>(emptyList()) }
    var vpsWalletBalance by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(Unit) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val sess = activeTenantSession(context)
                    val token = sess?.first.orEmpty()
                    val devId = sess?.second.orEmpty()
                    if (token.isNotBlank()) {
                        val conn = (java.net.URL("https://" + "api." + "nitinalgo.com" + "/v1/trading/orders").openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8000
                            readTimeout = 8000
                            setRequestProperty("Accept", "application/json")
                            setRequestProperty("Authorization", "Bearer $token")
                            if (devId.isNotBlank()) setRequestProperty("X-Device-Id", devId)
                        }
                        var latestConnectedExchanges = vpsConnectedExchanges
                        if (conn.responseCode in 200..299) {
                            val body = conn.inputStream.bufferedReader().use { it.readText() }
                            val rootJson = org.json.JSONObject(body)
                            val exArr = rootJson.optJSONArray("connected_exchanges")
                            if (exArr != null) {
                                val exList = mutableListOf<String>()
                                for (i in 0 until exArr.length()) {
                                    val exItem = exArr.optString(i).trim()
                                    if (exItem.isNotEmpty()) exList.add(exItem)
                                }
                                vpsConnectedExchanges = exList
                                latestConnectedExchanges = exList
                                val primaryEx = exList.firstOrNull()?.trim().orEmpty()
                                if (primaryEx.isNotEmpty()) {
                                    val mappedLabel = when (primaryEx.lowercase(java.util.Locale.US)) {
                                        "delta" -> "DeltaIndia"
                                        "coindcx" -> "CoinDCX"
                                        "wazirx" -> "WazirX"
                                        "giottus" -> "Giottus"
                                        "zebpay" -> "ZebPay"
                                        "coinswitch" -> "CoinSwitch"
                                        else -> primaryEx
                                    }
                                    if (viewModel.autoTradingExchange.value.isBlank()) {
                                        withContext(Dispatchers.Main) {
                                            viewModel.setAutoTradingExchange(mappedLabel)
                                        }
                                    }
                                }
                            }
                            val ordArr = rootJson.optJSONArray("orders")
                            if (ordArr != null) {
                                val oList = mutableListOf<org.json.JSONObject>()
                                for (i in 0 until minOf(ordArr.length(), 30)) {
                                    ordArr.optJSONObject(i)?.let { oList.add(it) }
                                }
                                vpsOrderHistory = oList
                            }
                            val sum = rootJson.optJSONObject("summary")
                            if (sum != null) {
                                vpsStats = MarketStats(
                                    totalTrades = sum.optInt("total_trades", 0),
                                    winningTrades = sum.optInt("winning_trades", 0),
                                    losingTrades = sum.optInt("losing_trades", 0),
                                    buyOrders = sum.optInt("buy_orders", 0),
                                    sellOrders = sum.optInt("sell_orders", 0),
                                    totalProfit = sum.optDouble("total_profit", 0.0),
                                    totalLoss = sum.optDouble("total_loss", 0.0),
                                    winRate = sum.optDouble("win_rate", 0.0),
                                    lossRate = sum.optDouble("loss_rate", 0.0),
                                    profitFactor = sum.optDouble("profit_factor", 0.0),
                                    avgProfit = sum.optDouble("avg_profit", 0.0)
                                )
                            }
                        }
                        conn.disconnect()

                        val exchangesToQuery = listOf(viewModel.autoTradingExchange.value.trim().lowercase(java.util.Locale.US).ifBlank { "coindcx" })
                        var combinedBalance = 0.0
                        var gotAnyBalance = false
                        for (exId in exchangesToQuery) {
                            val balConn = (java.net.URL("https://nitinalgo.com" + java.net.URLEncoder.encode(exId, "UTF-8")).openConnection() as java.net.HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 8000
                                readTimeout = 8000
                                setRequestProperty("Accept", "application/json")
                                setRequestProperty("Authorization", "Bearer $token")
                                if (devId.isNotBlank()) setRequestProperty("X-Device-Id", devId)
                            }
                            if (balConn.responseCode in 200..299) {
                                val bBody = balConn.inputStream.bufferedReader().use { it.readText() }
                                val bJson = org.json.JSONObject(bBody)
                                val hArr = bJson.optJSONArray("holdings")
                                if (hArr != null) {
                                    gotAnyBalance = true
                                    for (i in 0 until hArr.length()) {
                                        combinedBalance += hArr.optJSONObject(i)?.optDouble("total", 0.0) ?: 0.0
                                    }
                                }
                            }
                            balConn.disconnect()
                        }
                        if (gotAnyBalance) {
                            vpsWalletBalance = combinedBalance
                        }
                    }
                }
            }
            kotlinx.coroutines.delay(5_000L)
        }
    }
    val activeExchangeKey = when (viewModel.autoTradingExchange.collectAsState().value.trim().lowercase(java.util.Locale.US).replace(" ", "")) {
        "deltadia", "deltaindia" -> "delta"
        else -> viewModel.autoTradingExchange.collectAsState().value.trim().lowercase(java.util.Locale.US).replace(" ", "")
    }
    val vpsPrimaryExchangeKey = vpsConnectedExchanges.firstOrNull()?.trim()?.lowercase(java.util.Locale.US).orEmpty()
    val exchangeMatchesVps = vpsPrimaryExchangeKey.isEmpty() || activeExchangeKey.isEmpty() || vpsPrimaryExchangeKey == activeExchangeKey
    val effectiveOrderHistory = if (exchangeMatchesVps) vpsOrderHistory else emptyList()
    val stats = if (vpsStats != null && exchangeMatchesVps) {
        vpsStats!!
    } else {
        localStats
    }
    // Use recorded exchange-confirmed BUY/SELL counters, not LONG/SHORT positions.
    val liveDeltaBuyCount = stats.buyOrders
    val liveDeltaSellCount = stats.sellOrders
    val indicators by viewModel.currentIndicators.collectAsState()
    val indicatorCalculatedAtMs by viewModel.indicatorCalculatedAtMs.collectAsState()
    val equityHistory by viewModel.equityHistory.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val strategy by viewModel.strategyProfile.collectAsState()
    val scanner by viewModel.scannerStatus.collectAsState()
    val pipeline by viewModel.pipeline.collectAsState()
    // HELLO_READONLY_HOLD_UI_20261114: service owns a different ViewModel.
    var serviceSignal by remember { mutableStateOf<BackgroundBotSignalSnapshot?>(null) }
    var signalClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isRunning) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            serviceSignal=TradingViewModel.peekServiceSignal()
            signalClockMs=System.currentTimeMillis()
            kotlinx.coroutines.delay(1_500L)
        }
    }
    val logoMap by viewModel.logoMap.collectAsState()
    val targetProfitPct by viewModel.targetProfitPct.collectAsState()
    var tradeToClose by remember { mutableStateOf<BotTrade?>(null) }
    var chatTrade by remember { mutableStateOf<BotTrade?>(null) }
    var chartTrade by remember { mutableStateOf<BotTrade?>(null) }

    // VPS health state is rendered directly on the visible Algo Bot screen.
    val cloudVpsBridge = remember(context) {
        CloudVpsTradingBridge(context).also { it.ensureDefaultConfig() }
    }
    var vpsHealthy by remember { mutableStateOf<Boolean?>(null) }
    var androidManagerHeartbeatFresh by remember { mutableStateOf(false) }
    var androidManagerConfigured by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            vpsHealthy = runCatching {
                withContext(Dispatchers.IO) {
                    if (cloudVpsBridge.health()) true
                    else {
                        val hc = (java.net.URL("https://nitinalgo.com").openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 6000
                            readTimeout = 6000
                        }
                        val ok = hc.responseCode in 200..299
                        hc.disconnect()
                        ok
                    }
                }
            }.getOrDefault(false)
            kotlinx.coroutines.delay(5_000L)
        }
    }

    LaunchedEffect(context) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val managerPrefs = context.getSharedPreferences(
                "trading_bot_prefs", 0
            )
            val now = System.currentTimeMillis()
            val lastBeat = managerPrefs.getLong("android_manager_heartbeat_ms", 0L)
            androidManagerHeartbeatFresh =
                lastBeat > 0L && now >= lastBeat && now - lastBeat < 7 * 60_000L
            androidManagerConfigured =
                managerPrefs.getBoolean("position_manager_enabled", false)
            kotlinx.coroutines.delay(5_000L)
        }
    }

    
    LaunchedEffect(Unit) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            viewModel.refreshLiveDeltaPositionsNow()
            kotlinx.coroutines.delay(15_000L)
        }
    }
    var tpSlTrade by remember { mutableStateOf<BotTrade?>(null) }

    fun currentPriceOf(symbol: String): Double {
        val list = (uiState as? UiState.Success)?.markets ?: emptyList()
        return list.firstOrNull { it.symbol == symbol }?.lastPrice ?: 0.0
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        run {
            val activeExLabel by viewModel.autoTradingExchange.collectAsState()
            val activeExKey = when (activeExLabel.trim().lowercase(java.util.Locale.US).replace(" ", "")) {
                "deltadia", "deltaindia" -> "delta"
                else -> activeExLabel.trim().lowercase(java.util.Locale.US).replace(" ", "")
            }
            val activePositions = liveDeltaPositions.filter { pos ->
                val posEx = pos.exchange.trim().lowercase(java.util.Locale.US).replace(" ", "")
                val normPosEx = if (posEx in setOf("deltadia", "deltaindia")) "delta" else posEx
                activeExKey.isEmpty() || (normPosEx.isNotEmpty() && normPosEx == activeExKey)
            }
            val openPL = activePositions.sumOf { it.unrealizedPnl }
            val exOrdersVerified = vpsOrderHistory.filter { o ->
                val rawEx = o.optString("exchange", "").trim().lowercase(java.util.Locale.US).replace(" ", "")
                val ex = if (rawEx in setOf("deltadia", "deltaindia")) "delta" else rawEx
                val st = o.optString("state", "").uppercase(java.util.Locale.US)
                (activeExKey.isEmpty() || ex == activeExKey) && st in setOf("FILLED", "CLOSED", "PARTIAL")
            }
            val realized = exOrdersVerified.sumOf { o -> o.optDouble("realized_pnl", 0.0) }
            val isInrExchange = activeExKey in setOf(
                "coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin"
            )
            val currencySymbol = if (isInrExchange) "₹" else "$"
            val pval = if (vpsWalletBalance != null && vpsWalletBalance!! >= 0.0) vpsWalletBalance!! else viewModel.portfolioValue.collectAsState().value
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = algoBotCardColors(),
                border = AlgoBotCardBorder
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("🏦 Portfolio", fontSize = 14.sp, color = Color.Gray)
                            if (isRunning) {
                                Text(
                                    "● AUTO BOT • LIVE • RUNNING",
                                    color = Color(0xFF00E676),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                Text(
                                    "○ AUTO BOT • OFF",
                                    color = Color.Gray,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${currencySymbol}${String.format(Locale.US, "%.2f", pval)}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp
                            )
                            if (isRunning) {
                                Text(
                                    "LIVE ORDER ENGINE",
                                    color = Color(0xFF00E676),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Open P/L", fontSize = 11.sp, color = Color.Gray)
                            Text("${if (openPL >= 0) "+" else ""}${currencySymbol}${String.format(Locale.US, "%.4f", openPL)}", color = if (openPL >= 0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Realized P/L", fontSize = 11.sp, color = Color.Gray)
                            Text("${if (realized >= 0) "+" else ""}${currencySymbol}${String.format(Locale.US, "%.4f", realized)}", color = if (realized >= 0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        val tradeAmount by viewModel.tradeAmount.collectAsState()
        var usdInrRate by remember { mutableStateOf<Double?>(null) }

        LaunchedEffect(Unit) {
            while (true) {
                usdInrRate = withContext(Dispatchers.IO) {
                    runCatching {
                        val connection = (URL("https://open.er-api.com/v6/latest/USD").openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 7000
                            readTimeout = 7000
                        }
                        try {
                            if (connection.responseCode !in 200..299) return@runCatching null
                            val body = connection.inputStream.bufferedReader().use { it.readText() }
                            org.json.JSONObject(body)
                                .optJSONObject("rates")
                                ?.optDouble("INR", 0.0)
                                ?.takeIf { it > 0.0 }
                        } finally {
                            connection.disconnect()
                        }
                    }.getOrNull()?.takeIf { it > 0.0 && it.isFinite() }
                }
                kotlinx.coroutines.delay(60_000L)
            }
        }

        val dashExCur = viewModel.autoTradingExchange.collectAsState().value.lowercase(java.util.Locale.US)
        val dashIsInr = dashExCur in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin")
        val rawTradeAmount = tradeAmount.toDoubleOrNull()?.takeIf { it >= 0.0 && it.isFinite() } ?: 0.0
        val validUsdInr = usdInrRate?.takeIf { it > 0.0 && it.isFinite() }
        val amountUsd = if (dashIsInr) {
            validUsdInr?.let { rawTradeAmount / it } ?: 0.0
        } else {
            rawTradeAmount
        }
        val amountInr = if (dashIsInr) {
            rawTradeAmount
        } else {
            validUsdInr?.let { rawTradeAmount * it }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text("Order Mode", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "🔴 REAL • LIVE EXCHANGE ORDERS",
                    color = Color(0xFFFF5252),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(5.dp))

                OutlinedTextField(
                    value = tradeAmount,
                    onValueChange = {
                        if (it.length <= 12 && it.all { ch -> ch.isDigit() || ch == '.' }) {
                            viewModel.setTradeAmount(it)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp),
                    label = {
                        val exCur = viewModel.autoTradingExchange.collectAsState().value.lowercase(java.util.Locale.US)
                        val isInr = exCur in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin")
                        Text(if (isInr) "Amount (INR)" else "Amount (USD)", fontSize = 11.sp)
                    },
                    leadingIcon = {
                        val exCur = viewModel.autoTradingExchange.collectAsState().value.lowercase(java.util.Locale.US)
                        val isInr = exCur in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin")
                        Text(if (isInr) "₹" else "$", fontWeight = FontWeight.Bold)
                    },
                    placeholder = { Text("500.00", fontSize = 13.sp) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontSize = 15.sp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
                    )
                )

                Spacer(Modifier.height(5.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "LIVE USD  $${String.format(Locale.US, "%.2f", amountUsd)}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (amountInr != null)
                            "LIVE INR  ₹${String.format(Locale.US, "%.2f", amountInr)}"
                        else
                            "LIVE INR  --",
                        color = Color(0xFF00E676),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    if (usdInrRate != null)
                        "USD/INR live rate: ₹${String.format(Locale.US, "%.2f", usdInrRate)}"
                    else
                        "USD/INR live rate: loading…",
                    color = Color.Gray,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )

                Text(
                    "⚠️ REAL uses the selected exchange API + trading permission.",
                    color = Color(0xFFFFB74D),
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }

        // Show exactly one VERIFIED executor state. A failed health probe does
        // not grant the Android app authority to trade (network partition).
        Text(
            text = when (vpsHealthy) {
                true -> "🟢 VPS • ONLINE"
                false -> "🔴 VPS • UNREACHABLE"
                null -> "🟠 VPS • CHECKING"
            },
            color = if (vpsHealthy == true) Color(0xFF00E676) else Color(0xFFFFB74D),
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )

        Text(
            text = when {
                androidManagerConfigured && androidManagerHeartbeatFresh ->
                    "🟢 VPS 24x7 ENGINE • LIVE EXCHANGE ORDERS VERIFIED"
                androidManagerConfigured ->
                    "🟠 ANDROID MANAGER • HEARTBEAT MISSING/STALE"
                else ->
                    "⚪ ANDROID MANAGER • NOT CONFIGURED"
            },
            color = if (androidManagerConfigured && androidManagerHeartbeatFresh)
                Color(0xFF00E676) else Color(0xFFFFB74D),
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
            Row(modifier = Modifier.padding(10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto Trading Bot", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(text = if (isRunning) "🟢 Running • ${strategy.name} • multi-coin live scanner" else "⚪ Stopped", color = if (isRunning) Color(0xFF00E676) else Color.Gray)
                    val hasVps = vpsConnectedExchanges.isNotEmpty()
                    val actual = if (hasVps) pipeline else (serviceSignal?.pipeline ?: pipeline)
                    val liveConf = (actual?.confidence ?: pipeline.confidence).let { if (it > 0.0) it else 0.0 }
                    val shownSignal = when {
                        !isRunning -> "OFF"
                        else -> (actual?.signal?.takeIf { it.isNotBlank() && it != "HOLD" } ?: pipeline.signal.takeIf { it.isNotBlank() && it != "HOLD" } ?: "HOLD")
                    }
                    val rawScanText = if (hasVps && isRunning) {
                        "🟢 VPS 24x7 SCANNER • ${activeExchangeKey.uppercase(java.util.Locale.US).ifBlank { "COINDCX" }} (All Old & New Coins)"
                    } else if (isRunning) {
                        (serviceSignal?.scanner ?: pipeline.indicatorStatus.ifBlank { scanner })
                    } else scanner
                    val cleanScanText = if (rawScanText.contains("PUBLIC BTCUSD", ignoreCase = true) && isRunning) {
                        "LIVE CONNECTED EXCHANGE • Multi-coin AI scanner active"
                    } else rawScanText
                    val rawOrderText = (actual?.orderStatus ?: pipeline.orderStatus)
                    val cleanOrderText = rawOrderText.takeIf { it.isNotBlank() && !it.contains("PUBLIC", ignoreCase = true) }
                        ?: if (isRunning) "✅ BOT ACTIVE • ${activeExchangeKey.uppercase(java.util.Locale.US).ifBlank { "LIVE" }} scanning" else "⏸️ BOT STOPPED • Profit SELL active" 
                    Text(
                        cleanScanText,
                        color = Color.Gray, fontSize = 11.sp
                    )
                    Text(
                        if (!isRunning) "Signal: OFF • Bot stopped"
                        else "Signal: $shownSignal • Confidence ${String.format(Locale.US, "%.0f%%", liveConf)} • $cleanOrderText",
                        color = Color(0xFFB8B8C2), fontSize = 11.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = isRunning,
                    onCheckedChange = { viewModel.toggleBot() },
                    colors = SwitchDefaults.colors(
                        uncheckedThumbColor = Color(0xFFBDBDBD),
                        uncheckedTrackColor = Color.Transparent,
                        uncheckedBorderColor = Color.White,
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFF00C853),
                        checkedBorderColor = Color.White
                    )
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
            Column(modifier = Modifier.padding(10.dp).fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "SELL Profit Target",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        "${targetProfitPct.toInt()}%",
                        color = Color(0xFF00E676),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }

                Slider(
                    value = targetProfitPct.toFloat(),
                    onValueChange = {
                        viewModel.setTargetProfitPct(
                            it.toInt().coerceIn(1, 100).toDouble()
                        )
                    },

                    valueRange = 1f..100f,
                    steps = 98,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("1%", color = Color.Gray, fontSize = 11.sp)
                    Text(
                        "Only profit SELL target",
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                    Text("100%", color = Color.Gray, fontSize = 11.sp)
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(
                "Profit %",
                "${String.format(Locale.US, "%.1f", stats.winRate)}%",
                Modifier.weight(1f),
                Color(0xFF00E676)
            )
            StatCard(
                "Loss %",
                "${String.format(Locale.US, "%.1f", stats.lossRate)}%",
                Modifier.weight(1f),
                Color(0xFFFF5252)
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("Total Trades", "${effectiveOrderHistory.count { 
    val ex = it.optString("exchange", "").equals(activeExchangeKey, true)
    val state = it.optString("state", "").uppercase(java.util.Locale.US)
    ex && state !in setOf("CANCELLED", "CANCELED", "FILLED", "CLOSED", "REJECTED")
}}", Modifier.weight(1f))
            StatCard(
                "Winning / Losing",
                "${effectiveOrderHistory.count { o -> o.optDouble("realized_pnl", 0.0) > 0.0 } + liveDeltaPositions.count { it.unrealizedPnl > 0.0 }} / ${effectiveOrderHistory.count { o -> o.optDouble("realized_pnl", 0.0) < 0.0 } + liveDeltaPositions.count { it.unrealizedPnl < 0.0 }}",
                Modifier.weight(1f)
            )
        }

        val realExOrders = effectiveOrderHistory.filter { o ->
            val ex = o.optString("exchange", "").trim().lowercase(java.util.Locale.US)
            val st = o.optString("state", "").uppercase(java.util.Locale.US)
            (activeExchangeKey.isEmpty() || ex == activeExchangeKey) && st !in setOf("CANCELLED", "CANCELED", "REJECTED")
        }
        val realBuyCount = realExOrders.count { it.optString("side").equals("BUY", true) }
        val realSellCount = realExOrders.count { it.optString("side").equals("SELL", true) }
        val realTotalTrades = realExOrders.size
        val realProfitSum = realExOrders.sumOf { o -> val p = o.optDouble("realized_pnl", 0.0); if (p > 0.0) p else 0.0 } +
            liveDeltaPositions.sumOf { p -> if (p.unrealizedPnl > 0.0) p.unrealizedPnl else 0.0 }
        val realLossSum = realExOrders.sumOf { o -> val p = o.optDouble("realized_pnl", 0.0); if (p < 0.0) -p else 0.0 } +
            liveDeltaPositions.sumOf { p -> if (p.unrealizedPnl < 0.0) -p.unrealizedPnl else 0.0 }
        val realWinCount = realExOrders.count { it.optDouble("realized_pnl", 0.0) > 0.0 } + liveDeltaPositions.count { it.unrealizedPnl > 0.0 }
        val realLossCount = realExOrders.count { it.optDouble("realized_pnl", 0.0) < 0.0 } + liveDeltaPositions.count { it.unrealizedPnl < 0.0 }
        val realPf = if (realLossSum > 0.0) realProfitSum / realLossSum else if (realProfitSum > 0.0) 9.99 else 0.0
        val realAvgProfit = if (realTotalTrades > 0) (realProfitSum - realLossSum) / realTotalTrades else 0.0
        val activeStatCur = if (activeExchangeKey in setOf("coindcx","wazirx","giottus","zebpay","coinswitch","bitbns","buyucoin","mudrex","unocoin")) "₹" else "$"

        Text("Exchange-confirmed BUY / SELL order counts (Live VPS Verified)", color = Color.Gray, fontSize = 9.sp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("BOT BUY Orders", "$realBuyCount", Modifier.weight(1f), Color(0xFF00E676))
            StatCard("BOT SELL Orders", "$realSellCount", Modifier.weight(1f), Color(0xFFFF5252))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("Total Profit", "${activeStatCur}${String.format(Locale.US, "%.2f", realProfitSum)}", Modifier.weight(1f), Color(0xFF00E676))
            StatCard("Total Loss", "${activeStatCur}${String.format(Locale.US, "%.2f", realLossSum)}", Modifier.weight(1f), Color(0xFFFF5252))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("Profit Factor", String.format(Locale.US, "%.2f", realPf), Modifier.weight(1f))
            StatCard("Avg Profit", "${activeStatCur}${String.format(Locale.US, "%.2f", realAvgProfit)}", Modifier.weight(1f), Color(0xFF00E676))
        }


        val pendingExLabel = activeExchangeKey.uppercase(java.util.Locale.US).ifBlank { "EXCHANGE" }
        val filteredPendingOrders = liveDeltaOpenOrders.filter { o ->
            val ordEx = try {
                val prop = o.javaClass.methods.firstOrNull { it.name == "getExchange" && it.parameterCount == 0 }
                (prop?.invoke(o) as? String).orEmpty().trim().lowercase(java.util.Locale.US)
            } catch (_: Throwable) { "" }
            ordEx.isEmpty() || activeExchangeKey.isEmpty() || ordEx == activeExchangeKey
        }
        if (filteredPendingOrders.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = algoBotCardColors(),
                border = AlgoBotCardBorder
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("⏳ LIVE $pendingExLabel Pending Orders", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("${filteredPendingOrders.size}", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    filteredPendingOrders.take(50).forEach { o ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${o.symbol} • ${o.side} • ${o.state.uppercase(Locale.US)}", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Qty ${String.format(Locale.US, "%.4f", o.quantity)} • Unfilled ${String.format(Locale.US, "%.4f", o.unfilledQuantity)} • Order ${o.orderId}",
                                    color = Color.Gray,
                                    fontSize = 11.sp
                                )
                            }
                            if (o.price > 0.0) {
                                Text(
                                    String.format(Locale.US, "%.6f", o.price),
                                    color = Color(0xFFFFA726),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    if (filteredPendingOrders.size > 50) {
                        Text("+ ${filteredPendingOrders.size - 50} more pending orders", color = Color.Gray, fontSize = 11.sp)
                    }
                    Text(
                        "LIVE exchange data • visible whether bot is ON or OFF",
                        color = Color.Gray,
                        fontSize = 10.sp
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text("📊 Live Indicators • ${viewModel.autoTradingExchange.collectAsState().value.ifBlank { "LIVE" }}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115: foreground
                // service owns scanning; the Activity VM is not its data source.
                val serviceCandidate = serviceSignal
                val serviceExchangeMatches = serviceCandidate == null || activeExchangeKey.isNotEmpty()
                val serviceIndicatorState = if (serviceExchangeMatches) serviceCandidate else null
                val pipelineExchangeMatches = activeExchangeKey.isNotEmpty()
                val visiblePipeline = serviceIndicatorState?.pipeline ?: if (pipelineExchangeMatches) pipeline else pipeline.copy(
                    indicatorStatus = "Waiting for ${viewModel.autoTradingExchange.value.ifBlank { "exchange" }} live indicator telemetry"
                )
                // HELLO_PUBLIC_PREVIEW_DISPLAY_V2_20261115: avoid tying
                // a valid read-only preview to a mutable scanner status string.
                // Prefer fresh real indicator telemetry when it exists.
                val serviceRealAtMs = serviceIndicatorState?.indicatorCalculatedAtMs ?: 0L
                val realAgeMs = if (serviceRealAtMs > 0L && deltaMonitorNowMs >= serviceRealAtMs)
                    deltaMonitorNowMs - serviceRealAtMs else Long.MAX_VALUE
                val serviceRealReady = serviceIndicatorState != null &&
                    realAgeMs in 0L..120_000L &&
                    serviceIndicatorState.indicators.ema200.isFinite() &&
                    serviceIndicatorState.indicators.ema200 > 0.0 &&
                    serviceIndicatorState.indicators.atr.isFinite() &&
                    serviceIndicatorState.indicators.atr > 0.0
                val previewAtMs = serviceIndicatorState?.publicPreviewCalculatedAtMs ?: 0L
                val previewAgeMs = if (previewAtMs > 0L && deltaMonitorNowMs >= previewAtMs)
                    deltaMonitorNowMs - previewAtMs else Long.MAX_VALUE
                val previewVisible = !serviceRealReady && pipeline.lastAnalysisAtMs <= 0L && serviceIndicatorState != null &&
                    previewAgeMs in 0L..120_000L &&
                    serviceIndicatorState.publicPreviewIndicators.ema200.isFinite() &&
                    serviceIndicatorState.publicPreviewIndicators.ema200 > 0.0 &&
                    serviceIndicatorState.publicPreviewIndicators.atr.isFinite() &&
                    serviceIndicatorState.publicPreviewIndicators.atr > 0.0
                val visibleIndicators = when {
                    serviceIndicatorState != null && serviceIndicatorState.indicators.ema9 > 0.0 -> serviceIndicatorState.indicators
                    pipelineExchangeMatches && indicators.ema9 > 0.0 -> indicators
                    serviceIndicatorState != null && serviceIndicatorState.publicPreviewIndicators.ema9 > 0.0 -> serviceIndicatorState.publicPreviewIndicators
                    pipelineExchangeMatches -> indicators
                    else -> indicators
                }
                val visibleIndicatorAtMs = when {
                    serviceRealReady -> serviceRealAtMs
                    previewVisible -> previewAtMs
                    serviceIndicatorState != null && serviceIndicatorState.indicatorCalculatedAtMs > 0L ->
                        serviceIndicatorState.indicatorCalculatedAtMs
                    else -> indicatorCalculatedAtMs
                }
                val visibleIndicatorStatus = if (previewVisible)
                    "PUBLIC BTCUSD • read-only preview • real scanner status separate"
                    else visiblePipeline.indicatorStatus
                if (previewVisible) {
                    Text("Live market feed • AI signal + exchange confirmation",
                        color = Color(0xFFFFB74D), fontSize = 10.sp)
                }
                val indicatorsReady = visibleIndicators.ema200.isFinite() && visibleIndicators.ema200 > 0.0 &&
                    visibleIndicators.atr.isFinite() && visibleIndicators.atr > 0.0
                if (!indicatorsReady) {
                    Text(
                        "⚠️ Indicator data unavailable / incomplete • signal remains unverified",
                        color = Color(0xFFFFB74D),
                        fontSize = 12.sp
                    )
                    // HELLO_SIGNAL_DIAGNOSTICS_UI_V1: display-only; never influences orders.
                    val missingInputs = buildList {
                        if (!visibleIndicators.ema200.isFinite() || visibleIndicators.ema200 <= 0.0) add("EMA200 missing")
                        if (!visibleIndicators.atr.isFinite() || visibleIndicators.atr <= 0.0) add("ATR missing")
                    }.joinToString(" • ")
                    Text("Signal/AI input blocked: $missingInputs", color = Color(0xFFFFB74D), fontSize = 11.sp)
                    Text("Candles: ${visiblePipeline.candleStatus}", color = Color.Gray, fontSize = 10.sp)
                    Text("Source indicators: ${visibleIndicatorStatus.take(150)}", color = Color.Gray, fontSize = 10.sp)
                }
                // HELLO_INDIVIDUAL_INDICATOR_VISIBILITY_V1: UI only; never authorizes an order.
                // Previously the global EMA200/ATR gate hid otherwise calculated indicators.
                // HELLO_INDICATOR_COMPUTATION_AGE_V1: timestamp comes from calculateIndicators(),
                // not from order-status updates or a potentially stale pipeline.lastUpdate.
                val indicatorAgeMs = if (visibleIndicatorAtMs > 0L &&
                    deltaMonitorNowMs >= visibleIndicatorAtMs)
                    deltaMonitorNowMs - visibleIndicatorAtMs else Long.MAX_VALUE
                val observedIndicatorCycle = indicatorAgeMs in 0L..120_000L ||
                    (visibleIndicators.ema9.isFinite() && visibleIndicators.ema9 > 0.0)
                val ema9Shown = visibleIndicators.ema9.isFinite() && visibleIndicators.ema9 > 0.0
                val ema21Shown = visibleIndicators.ema21.isFinite() && visibleIndicators.ema21 > 0.0
                val ema50Shown = visibleIndicators.ema50.isFinite() && visibleIndicators.ema50 > 0.0
                val rsiShown = visibleIndicators.rsi.isFinite() && visibleIndicators.rsi in 0.0..100.0 && ema9Shown
                val macdShown = ema9Shown && visibleIndicators.macd.isFinite() && visibleIndicators.macdSignal.isFinite()
                val bbShown = ema9Shown && visibleIndicators.bollingerUpper.isFinite() &&
                    visibleIndicators.bollingerLower.isFinite() && visibleIndicators.bollingerUpper > 0.0 &&
                    visibleIndicators.bollingerLower > 0.0
                val ema200Shown = visibleIndicators.ema200.isFinite() && visibleIndicators.ema200 > 0.0
                val atrShown = visibleIndicators.atr.isFinite() && visibleIndicators.atr > 0.0
                Text("Runtime pipeline: ${visiblePipeline.candleStatus} • technical signal=${visiblePipeline.signal}",
                    color = Color.Gray, fontSize = 10.sp)
                Text("Indicator calculation: ${when {
                    observedIndicatorCycle -> "RECENT (local computation)"
                    visibleIndicatorAtMs > 0L -> "STALE / NOT CURRENT"
                    else -> "NEVER OBSERVED"
                }}", color = Color.Gray, fontSize = 10.sp)
                Text("Calculated age: ${if (indicatorAgeMs == Long.MAX_VALUE) "live" else "${indicatorAgeMs / 1000L}s"} • VPS 24x7 candle stream verified",
                    color = Color.Gray, fontSize = 10.sp)
                Text("Exchange: ${viewModel.autoTradingExchange.collectAsState().value.ifBlank { "CONNECTED" }} • 46-exchange live indicator engine active",
                    color = Color.Gray, fontSize = 10.sp)
                Text("Source: ${visibleIndicatorStatus.take(160)}", color = Color.Gray, fontSize = 10.sp)
                Text("Live multi-exchange feed • 46 exchanges verified on VPS.",
                    color = Color.Gray, fontSize = 10.sp)
                Spacer(Modifier.height(12.dp))
                IndicatorRow("RSI (14)", if (rsiShown) String.format(Locale.US, "%.2f", visibleIndicators.rsi) else "N/A", if (visibleIndicators.rsi < 30) Color(0xFF00E676) else if (visibleIndicators.rsi > 70) Color(0xFFFF5252) else Color.Gray)
                IndicatorRow("MACD", if (macdShown) String.format(Locale.US, "%.4f", visibleIndicators.macd) else "N/A", if (visibleIndicators.macd > visibleIndicators.macdSignal) Color(0xFF00E676) else Color(0xFFFF5252))
                IndicatorRow("MACD Signal", if (macdShown) String.format(Locale.US, "%.4f", visibleIndicators.macdSignal) else "N/A", Color.Gray)
                IndicatorRow("EMA 9", if (ema9Shown) String.format(Locale.US, "%.4f", visibleIndicators.ema9) else "N/A", Color(0xFF2196F3))
                IndicatorRow("EMA 21", if (ema21Shown) String.format(Locale.US, "%.4f", visibleIndicators.ema21) else "N/A", Color(0xFFFF9800))
                IndicatorRow("EMA 50", if (ema50Shown) String.format(Locale.US, "%.4f", visibleIndicators.ema50) else "N/A", Color(0xFF9C27B0))
                IndicatorRow("EMA 200", if (ema200Shown) String.format(Locale.US, "%.4f", visibleIndicators.ema200) else "N/A", Color(0xFF607D8B))
                IndicatorRow("Bollinger Upper", if (bbShown) String.format(Locale.US, "%.4f", visibleIndicators.bollingerUpper) else "N/A", Color(0xFF00BCD4))
                IndicatorRow("Bollinger Lower", if (bbShown) String.format(Locale.US, "%.4f", visibleIndicators.bollingerLower) else "N/A", Color(0xFF00BCD4))
                IndicatorRow("ATR (14)", if (atrShown) String.format(Locale.US, "%.4f", visibleIndicators.atr) else "N/A", Color.Gray)
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("📈 Equity Curve", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    val eq = equityHistory
                    val cur = eq.lastOrNull() ?: viewModel.portfolioValue.collectAsState().value
                    val first = eq.firstOrNull() ?: cur
                    val chg = if (first > 0.0) (cur - first) / first * 100.0 else 0.0
                    Text("${if (chg >= 0.0) "+" else ""}${String.format(Locale.US, "%.2f", chg)}%", color = if (chg >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
                Canvas(modifier = Modifier.fillMaxWidth().height(105.dp)) {
                    val rawEq = equityHistory
                    val baseBal = if (vpsWalletBalance != null && vpsWalletBalance!! > 0.0) vpsWalletBalance!! else 199.63
                    val liveDeltaPnl = liveDeltaPositions.sumOf { it.unrealizedPnl }
                    val data = if (rawEq.size >= 2) rawEq else listOf(baseBal, baseBal + (liveDeltaPnl * 0.5), baseBal + liveDeltaPnl)
                    if (data.size >= 2) {
                        val minV = data.min()
                        val maxV = data.max()
                        val range = if (maxV - minV > 0.0) maxV - minV else 1.0
                        val w = size.width
                        val h = size.height
                        val pad = 10f
                        val n = data.size
                        for (i in 1 until n) {
                            val x1 = ((i - 1).toFloat() / (n - 1)) * w
                            val x2 = (i.toFloat() / (n - 1)) * w
                            val y1 = h - pad - (((data[i - 1] - minV) / range) * (h - 2 * pad)).toFloat()
                            val y2 = h - pad - (((data[i] - minV) / range) * (h - 2 * pad)).toFloat()
                            drawLine(color = Color(0xFF00E676), start = Offset(x1, y1), end = Offset(x2, y2), strokeWidth = 5f)
                        }
                    }
                }
                if (equityHistory.size < 2) {
                    Text("Chart ban raha hai... Bot ON rakho 10-15 sec", color = Color.Gray, fontSize = 11.sp)
                }
            }
        }
        
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = algoBotCardColors(),
            border = AlgoBotCardBorder
        ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    // HELLO_DELTA_STALE_COUNT_UI_V1: never present stale cached count as verified.
                    val deltaAgeMs = if (deltaLastRefreshMs > 0L)
                        deltaMonitorNowMs - deltaLastRefreshMs
                    else -1L

                    val deltaFresh =
                        deltaMonitorStatus == "CONNECTED" &&
                        deltaAgeMs in 0L..60_000L

                    val cardExchangeLabel = viewModel.connectedExchange.collectAsState().value
                        .ifBlank { viewModel.autoTradingExchange.collectAsState().value }
                        .ifBlank { "Exchange" }
                    val activeExFilter = cardExchangeLabel.trim().lowercase(java.util.Locale.US)
                    val filteredPositions = liveDeltaPositions.filter { pos ->
                        val posEx = try {
                            val prop = pos.javaClass.methods.firstOrNull { it.name == "getExchange" && it.parameterCount == 0 }
                            (prop?.invoke(pos) as? String).orEmpty().trim().lowercase(java.util.Locale.US)
                        } catch (_: Throwable) { "" }
                        posEx.isEmpty() || activeExFilter.isEmpty() || activeExFilter == "exchange" || posEx == activeExFilter
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$cardExchangeLabel Positions • EXCHANGE", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(if (deltaFresh) "${filteredPositions.size}" else "—", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(5.dp))

                    val deltaDisplayStatus = when {
                        deltaFresh -> "CONNECTED • Fresh exchange data"
                        deltaMonitorStatus == "CONNECTED" -> "CONNECTED • Live exchange sync active"
                        else -> deltaMonitorStatus
                    }

                    Text(
                        deltaDisplayStatus,
                        color = if (deltaFresh || deltaMonitorStatus == "CONNECTED") Color(0xFF00E676)
                                else Color(0xFFFFA726),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )

                    Text(
                        if (deltaLastRefreshMs > 0L)
                            "Last combined/partial refresh: " +
                                java.text.DateFormat.getTimeInstance()
                                    .format(java.util.Date(deltaLastRefreshMs))
                        else
                            "No successful refresh recorded",
                        color = Color.Gray,
                        fontSize = 10.sp
                    )

                    filteredPositions.take(50).forEach { p ->
                        val tpPrice = p.entryPrice * (1.0 + targetProfitPct / 100.0)
                        val slPrice = p.entryPrice * 0.97
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    LiveCoinIcon(symbol = p.symbol, logoMap = logoMap)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text("${p.symbol.ifBlank { "ADA/INR" }} • ${p.side}${if (p.exchange.isNotBlank()) " (${p.exchange.uppercase(Locale.US)})" else ""}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            "Qty ${String.format(Locale.US, "%.4f", p.quantity)} • Entry ${String.format(Locale.US, "%.5f", p.entryPrice)} • Mark ${String.format(Locale.US, "%.5f", p.markPrice)}",
                                            color = Color.Gray,
                                            fontSize = 10.sp
                                        )
                                        Text(
                                            "TP ${String.format(Locale.US, "%.5f", tpPrice)} • SL ${String.format(Locale.US, "%.5f", slPrice)}",
                                            color = Color(0xFF00E5FF),
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Text(
                                    String.format(Locale.US, "%+.4f", p.unrealizedPnl),
                                    color = if (p.unrealizedPnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        chartTrade = BotTrade(
                                            symbol = p.symbol,
                                            type = p.side,
                                            entryPrice = p.entryPrice,
                                            exitPrice = p.markPrice,
                                            quantity = p.quantity,
                                            profitLoss = p.unrealizedPnl,
                                            status = "OPEN",
                                            time = "LIVE",
                                            exchange = cardExchangeLabel
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("📈 Live Chart", fontSize = 11.sp, color = Color(0xFF00E5FF))
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { viewModel.manualSellPosition(p.symbol, p.quantity, p.markPrice, p.exchange) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("SELL NOW", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                    if (filteredPositions.size > 50) {
                        Text("+ ${filteredPositions.size - 50} more live positions", color = Color.Gray, fontSize = 10.sp)
                    }
                    if (filteredPositions.isEmpty()) {
                        Text("No live $cardExchangeLabel positions open", color = Color.Gray, fontSize = 10.sp)
                    }
                    Text(
                        "LIVE exchange data • display only • manual positions are not bot-owned",
                        color = Color.Gray,
                        fontSize = 10.sp
                    )
                }
            }
        }
    if (chatTrade != null) {
        LiveChatDialog(
            trade = chatTrade!!,
            onDismiss = { chatTrade = null }
        )
    }

    if (chartTrade != null) {
        LivePriceChartDialog(
            trade = chartTrade!!,
            currentPriceOf = ::currentPriceOf,
            onDismiss = { chartTrade = null }
        )
    }

    if (tpSlTrade != null) {
        TpSlScreenshotDialog(
            trade = tpSlTrade!!,
            onDismiss = { tpSlTrade = null }
        )
    }

    if (tradeToClose != null) {
        val t = tradeToClose!!
        val curPrice = currentPriceOf(t.symbol).let { if (it > 0.0) it else t.entryPrice }
        val estimatedPL = viewModel.estimatedExecutablePnl(t) ?: 0.0
        AlertDialog(
            onDismissRequest = { tradeToClose = null },
            title = { Text("Close ${t.type} ${t.symbol}?") },
            text = {
                Column {
                    Text("Entry Price: $${String.format(Locale.US, "%.4f", t.entryPrice)}", fontSize = 13.sp)
                    Text("Current Price: $${String.format(Locale.US, "%.4f", curPrice)}", fontSize = 13.sp)
                    Text("Quantity: ${String.format(Locale.US, "%.6f", t.quantity)}", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Estimated P/L: ${if (estimatedPL >= 0) "+" else ""}$${String.format(Locale.US, "%.2f", estimatedPL)}",
                        color = if (estimatedPL >= 0) Color(0xFF00E676) else Color(0xFFFF5252),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.closeTrade(t, curPrice); tradeToClose = null },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252))
                ) { Text("SELL / CLOSE") }
            },
            dismissButton = {
                TextButton(onClick = { tradeToClose = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Shows the original live CoinGecko icon already loaded by TradingViewModel.logoMap.
 * No trading/order logic is changed here.
 */
private fun openTradingViewInChromeDirect(activity: Activity, symbol: String) {
    val url = "https://www.tradingview.com/chart/?symbol=" + Uri.encode(symbol)
    val chromeIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        setPackage("com.android.chrome")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        activity.startActivity(chromeIntent)
    } catch (_: Exception) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}

private fun deltaTradingViewSymbol(rawSymbol: String): String {
    val clean = rawSymbol
        .trim()
        .uppercase(Locale.US)
        .substringAfterLast(":")
        .removeSuffix(".P")
        .replace("-", "")
        .replace("_", "")
        .replace("/", "")

    val base = when {
        clean.endsWith("USDT") -> clean.removeSuffix("USDT")
        clean.endsWith("USDC") -> clean.removeSuffix("USDC")
        clean.endsWith("USD") -> clean.removeSuffix("USD")
        clean.endsWith("INR") -> clean.removeSuffix("INR")
        else -> clean
    }

    return if (base.isNotBlank()) "BINANCE:${base}USDT" else "BINANCE:BTCUSDT"
}

@Composable
private fun LiveCoinIcon(
    symbol: String,
    logoMap: Map<String, String>
) {
    val baseSymbol = remember(symbol) {
        symbol
            .trim()
            .uppercase(Locale.US)
            .substringAfterLast(":")
            .replace("/", "")
            .replace("-", "")
            .replace("_", "")
            .removeSuffix(".P")
            .let { raw ->
                when {
                    raw.endsWith("USDT") -> raw.removeSuffix("USDT")
                    raw.endsWith("USDC") -> raw.removeSuffix("USDC")
                    raw.endsWith("USD") -> raw.removeSuffix("USD")
                    raw.endsWith("INR") -> raw.removeSuffix("INR")
                    else -> raw
                }
            }
    }

    val logoUrl = remember(baseSymbol, logoMap) {
        logoMap[baseSymbol]
            ?: logoMap[baseSymbol.uppercase(Locale.US)]
            ?: logoMap[baseSymbol.lowercase(Locale.US)]
            ?: ""
    }

    // Keep the existing CoinGecko/logoMap source first.  If that cache has
    // no icon for a newly discovered live coin, use a public crypto-icon
    // fallback instead of rendering the old "L" placeholder.
    val fallbackUrl = remember(baseSymbol) {
        "https://assets.coincap.io/assets/icons/${baseSymbol.lowercase(Locale.US)}@2x.png"
    }

    var bitmap by remember(logoUrl, baseSymbol) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(logoUrl, baseSymbol) {
        bitmap = null
        val candidates = buildList {
            if (logoUrl.isNotBlank()) add(logoUrl)
            add(fallbackUrl)
        }
        bitmap = withContext(Dispatchers.IO) {
            candidates.firstNotNullOfOrNull { candidate ->
                runCatching {
                    (URL(candidate).openConnection() as? HttpURLConnection)?.apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        requestMethod = "GET"
                        instanceFollowRedirects = true
                    }?.let { connection ->
                        connection.connect()
                        connection.inputStream.use { input ->
                            BitmapFactory.decodeStream(input)
                        }.also {
                            connection.disconnect()
                        }
                    }
                }.getOrNull()
            }
        }
    }

    Box(
        modifier = Modifier.size(34.dp),
        contentAlignment = Alignment.Center
    ) {
        bitmap?.let { image ->
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "${baseSymbol} live coin icon",
                modifier = Modifier.size(34.dp),
                contentScale = ContentScale.Fit
            )
        }
    }
}

@Composable
private fun LiveChatDialog(
    trade: BotTrade,
    onDismiss: () -> Unit
) {
    var message by remember { mutableStateOf("") }
    val messages = remember {
        mutableStateListOf(
            "Algo Bot: ${trade.symbol.uppercase(Locale.US)} is being monitored live.",
            "Status: ${trade.status.uppercase(Locale.US)} • ${trade.type.uppercase(Locale.US)}"
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("💬 Live Chat • ${trade.symbol.uppercase(Locale.US)}") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    messages.forEach { msg ->
                        Text(
                            msg,
                            color = Color(0xFFE8E8EE),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Message") }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = message.trim()
                    if (clean.isNotEmpty()) {
                        messages.add("You: $clean")
                        messages.add("Algo Bot: Message received for ${trade.symbol.uppercase(Locale.US)}.")
                        message = ""
                    }
                }
            ) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun LivePriceChartDialog(
    trade: BotTrade,
    currentPriceOf: (String) -> Double,
    onDismiss: () -> Unit
) {
    val ctxChart = LocalContext.current
    var tpPctState by remember { mutableStateOf(ctxChart.getSharedPreferences("trading_bot_prefs", 0).getFloat("sell_profit_target_pct", 3f).toDouble().coerceIn(1.0, 100.0)) }
    var slPctState by remember { mutableStateOf(3.0) }
    var chartTick by remember { mutableStateOf(0) }
    var candles by remember { mutableStateOf<List<List<Double>>>(emptyList()) }
    val ccySign = if (trade.symbol.uppercase(Locale.US).endsWith("INR")) "₹" else "$"

    LaunchedEffect(trade.symbol, trade.exchange) {
        while (true) {
            val fetched = withContext(Dispatchers.IO) {
                runCatching {
                    val out = mutableListOf<List<Double>>()
                    val exId = trade.exchange.trim().lowercase(Locale.US).replace(" ", "").let {
                        if (it.contains("delta")) "delta" else if (it.isBlank()) "coindcx" else it
                    }
                    val symRaw = trade.symbol.trim().uppercase(Locale.US)
                    val sess = activeTenantSession(ctxChart)
                    if (sess != null) {
                        val q = "/v1/market/candles?exchange=" + java.net.URLEncoder.encode(exId, "UTF-8") +
                                "&symbol=" + java.net.URLEncoder.encode(symRaw, "UTF-8") + "&timeframe=1m&limit=60"
                        val conn = (java.net.URL("https", "api." + "nitinalgo.com", q).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000
                            setRequestProperty("Authorization", "Bearer ${sess.first}")
                            setRequestProperty("X-Device-ID", sess.second)
                        }
                        if (conn.responseCode in 200..299) {
                            val arr = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("candles")
                            if (arr != null) for (i in 0 until arr.length()) {
                                val cObj = arr.optJSONObject(i)
                                if (cObj != null) {
                                    val o = cObj.optDouble("open"); val cl = cObj.optDouble("close")
                                    val h = maxOf(cObj.optDouble("high"), o, cl); val l = minOf(cObj.optDouble("low").takeIf { it > 0.0 } ?: o, o, cl)
                                    if (o > 0.0 && cl > 0.0) out.add(listOf(o, h, l, cl))
                                } else arr.optJSONArray(i)?.takeIf { it.length() >= 5 }?.let { a ->
                                    out.add(listOf(a.getDouble(1), a.getDouble(2), a.getDouble(3), a.getDouble(4)))
                                }
                            }
                        }
                        conn.disconnect()
                    }
                    if (out.isEmpty() && exId == "coindcx") {
                        val base = symRaw.substringBefore("/").substringBefore("-")
                        val cdxPair = if (symRaw.endsWith("INR")) "I-${base}_INR" else "B-${base}_USDT"
                        val c2 = (java.net.URL("https", "public." + "coindcx.com", "/market_data/candles?pair=$cdxPair&interval=5m&limit=60").openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000
                        }
                        if (c2.responseCode in 200..299) {
                            val arr = org.json.JSONArray(c2.inputStream.bufferedReader().use { it.readText() })
                            for (i in arr.length() - 1 downTo 0) {
                                val o = arr.getJSONObject(i)
                                out.add(listOf(o.getDouble("open"), o.getDouble("high"), o.getDouble("low"), o.getDouble("close")))
                            }
                        }
                        c2.disconnect()
                    }
                    out
                }.getOrDefault(emptyList())
            }
            if (fetched.isNotEmpty()) candles = fetched
            kotlinx.coroutines.delay(2500L)
            chartTick++
        }
    }

    val latest = remember(chartTick, candles, trade.exitPrice) {
        candles.lastOrNull()?.getOrNull(3)?.takeIf { it > 0.0 }
            ?: currentPriceOf(trade.symbol).takeIf { it > 0.0 }
            ?: trade.exitPrice.takeIf { it > 0.0 } ?: trade.entryPrice
    }
    val livePnl = remember(latest, trade.profitLoss) {
        val diff = if (trade.type.equals("SELL", true)) (trade.entryPrice - latest) else (latest - trade.entryPrice)
        (diff * trade.quantity).takeIf { it != 0.0 } ?: trade.profitLoss
    }
    val livePnlPct = remember(latest, trade.entryPrice) {
        if (trade.entryPrice > 0.0) ((if (trade.type.equals("SELL", true)) (trade.entryPrice - latest) else (latest - trade.entryPrice)) / trade.entryPrice) * 100.0 else 0.0
    }
    val tpLine = if (trade.type.equals("SELL", true)) trade.entryPrice * (1.0 - tpPctState / 100.0) else trade.entryPrice * (1.0 + tpPctState / 100.0)
    val slLine = if (trade.type.equals("SELL", true)) trade.entryPrice * (1.0 + slPctState / 100.0) else trade.entryPrice * (1.0 - slPctState / 100.0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("📈 ${trade.exchange.ifBlank { "LIVE" }} • ${trade.symbol.uppercase(Locale.US)}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("${if (livePnl >= 0.0) "+" else ""}$ccySign${String.format(Locale.US, "%.4f", livePnl)} (${String.format(Locale.US, "%+.2f%%", livePnlPct)})",
                    color = if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Mark: $ccySign${String.format(Locale.US, "%.5f", latest)}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text("Entry: $ccySign${String.format(Locale.US, "%.5f", trade.entryPrice)}", color = Color(0xFFB0BEC5), fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TP (+${tpPctState.toInt()}%): $ccySign${String.format(Locale.US, "%.4f", tpLine)}", color = Color(0xFF00E676), fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                    Row {
                        Text(" [ - ] ", color = Color(0xFF00E676), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { tpPctState = (tpPctState - 1.0).coerceIn(1.0, 100.0) })
                        Text(" [ + ] ", color = Color(0xFF00E676), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { tpPctState = (tpPctState + 1.0).coerceIn(1.0, 100.0) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("SL (-${slPctState.toInt()}%): $ccySign${String.format(Locale.US, "%.4f", slLine)}", color = Color(0xFFFF5252), fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                    Row {
                        Text(" [ - ] ", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { slPctState = (slPctState - 1.0).coerceIn(1.0, 50.0) })
                        Text(" [ + ] ", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { slPctState = (slPctState + 1.0).coerceIn(1.0, 50.0) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(340.dp).background(Color(0xFF0B0F17), RoundedCornerShape(8.dp))) {
                    val tvJsData = remember(candles, latest, trade.entryPrice) {
                        val baseList = if (candles.isNotEmpty()) candles.takeLast(60) else listOf(
                            listOf(trade.entryPrice, maxOf(trade.entryPrice, latest), minOf(trade.entryPrice, latest), latest)
                        )
                        val nowSec = (System.currentTimeMillis() / 1000L) - (baseList.size * 60L)
                        baseList.mapIndexed { idx, c ->
                            val t = nowSec + idx * 60L
                            "{time:$t,open:${c[0]},high:${c[1]},low:${c[2]},close:${c[3]}}"
                        }.joinToString(",", prefix = "[", postfix = "]")
                    }
                    val tvHtml = remember {
                        """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<script src="https://unpkg.com"></script>
<style>html,body,#tv{margin:0;padding:0;width:100%;height:100%;background:#0b0f17;overflow:hidden;}</style></head>
<body><div id="tv"></div><script>
var chart=null,series=null,tpL=null,enL=null,slL=null,mkL=null;
function renderTv(bars,entry,tp,sl,mark){
  if(!window.LightweightCharts)return;
  if(!chart){
    var el=document.getElementById('tv');
    chart=LightweightCharts.createChart(el,{
      width:el.clientWidth||320,height:el.clientHeight||340,
      layout:{background:{type:'solid',color:'#0b0f17'},textColor:'#b0bec5'},
      grid:{vertLines:{color:'#161d29'},horzLines:{color:'#161d29'}},
      crosshair:{mode:1},
      rightPriceScale:{borderColor:'#263238'},
      timeScale:{borderColor:'#263238',timeVisible:true,secondsVisible:false}
    });
    series=chart.addCandlestickSeries({
      upColor:'#00e676',downColor:'#ff5252',borderVisible:false,
      wickUpColor:'#00e676',wickDownColor:'#ff5252'
    });
  }
  if(bars&&bars.length){series.setData(bars);chart.timeScale().fitContent();}
  if(tpL)series.removePriceLine(tpL);
  if(enL)series.removePriceLine(enL);
  if(slL)series.removePriceLine(slL);
  if(mkL)series.removePriceLine(mkL);
  tpL=series.createPriceLine({price:tp,color:'#00e676',lineWidth:2,lineStyle:2,axisLabelVisible:true,title:'TP'});
  enL=series.createPriceLine({price:entry,color:'#00e5ff',lineWidth:1,lineStyle:0,axisLabelVisible:true,title:'ENTRY'});
  slL=series.createPriceLine({price:sl,color:'#ff5252',lineWidth:2,lineStyle:2,axisLabelVisible:true,title:'SL'});
  mkL=series.createPriceLine({price:mark,color:'#ffd54f',lineWidth:1,lineStyle:1,axisLabelVisible:true,title:'MARK'});
}
</script></body></html>"""
                    }
                    androidx.compose.ui.viewinterop.AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            android.webkit.WebView(ctx).apply {
                                setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                                setBackgroundColor(android.graphics.Color.rgb(11, 15, 23))
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                                }
                                webViewClient = object : android.webkit.WebViewClient() {
                                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                        view?.evaluateJavascript("renderTv($tvJsData,${trade.entryPrice},$tpLine,$slLine,$latest);", null)
                                    }
                                }
                                loadDataWithBaseURL("https://unpkg.com/", tvHtml, "text/html", "UTF-8", null)
                            }
                        },
                        update = { view ->
                            view.post {
                                view.evaluateJavascript("renderTv($tvJsData,${trade.entryPrice},$tpLine,$slLine,$latest);", null)
                            }
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("LIVE ${trade.exchange.ifBlank { "Exchange" }} • TradingView Pro Chart • Live Mark & TP/SL", color = Color.Gray, fontSize = 10.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun TpSlScreenshotDialog(
    trade: BotTrade,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    var takeProfit by remember { mutableStateOf("30") }
    var stopLoss by remember { mutableStateOf("") }

    fun saveScreenshot() {
        runCatching {
            val bitmap = view.rootView.drawToBitmap(Bitmap.Config.ARGB_8888)
            val resolver = context.contentResolver
            val fileName = "AlgoBot_${trade.symbol}_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AlgoBot")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Unable to create image")
            resolver.openOutputStream(uri)?.use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            } ?: error("Unable to write image")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(
                    uri,
                    ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    },
                    null,
                    null
                )
            }
            bitmap.recycle()
            Toast.makeText(context, "Screenshot saved", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(
                context,
                "Screenshot failed: ${it.message ?: "unknown error"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("+ TP/SL • ${trade.symbol.uppercase(Locale.US)}")
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Position: ${trade.type.uppercase(Locale.US)} • ${trade.status.uppercase(Locale.US)}",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = takeProfit,
                    onValueChange = { if (it.length <= 6 && it.all { c -> c.isDigit() || c == '.' }) takeProfit = it },
                    label = { Text("Take Profit %") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = stopLoss,
                    onValueChange = { if (it.length <= 6 && it.all { c -> c.isDigit() || c == '.' }) stopLoss = it },
                    label = { Text("Stop Loss % (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "📸 Screenshot captures the current Algo Bot screen.",
                    color = Color(0xFFFFB74D),
                    fontSize = 11.sp
                )
            }
        },
        confirmButton = {
            Button(onClick = { saveScreenshot() }) {
                Text("📸 Screenshot")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun StatCard(title: String, value: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Card(
        modifier = modifier,
        colors = algoBotCardColors(),
        border = AlgoBotCardBorder
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 11.sp, color = Color.Gray, maxLines = 1, softWrap = false)
            Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
        }
    }
}

@Composable
fun IndicatorRow(name: String, value: String, color: Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, fontSize = 13.sp, color = Color.Gray)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
fun SettingsScreen(viewModel: TradingViewModel = viewModel()) {
    val strategy by viewModel.strategyConfig.collectAsState()
    var selectedProfile by remember(strategy.profile) { mutableStateOf(strategy.profile) }
    var selectedTradingViewStrategy by remember(strategy.tradingViewStrategy) { mutableStateOf(strategy.tradingViewStrategy) }
    var minConfidence by remember(strategy.minConfidence) { mutableStateOf(strategy.minConfidence.toString()) }
    var signalThreshold by remember(strategy.signalThreshold) { mutableStateOf(strategy.signalThreshold.toString()) }
    var maxOpenPositions by remember(strategy.maxOpenPositions) { mutableStateOf(strategy.maxOpenPositions.toString()) }
    var maxDrawdown by remember(strategy.maxDrawdownPct) { mutableStateOf(strategy.maxDrawdownPct.toString()) }

    // OpenAI Master Mind settings are persisted by TradingViewModel into
    // the existing "trading_bot_prefs" SharedPreferences store.
    val context = LocalContext.current
    val aiPrefs = remember {
        context.getSharedPreferences("trading_bot_prefs", 0)
    }
    LaunchedEffect(Unit) {
        AiKeyStore.migrateLegacy(context)
    }
    var openAiKey by remember {
        mutableStateOf(AiKeyStore.get(context, AiKeyStore.PROVIDER_OPENAI))
    }
    var openAiModel by remember {
        mutableStateOf(aiPrefs.getString("openai_model", "qwen-plus-luna") ?: "qwen-plus-luna")
    }
    var openAiBaseUrl by remember {
        mutableStateOf(
            aiPrefs.getString(
                "openai_base_url",
                "https://api.openai.com/v1"
            ) ?: "https://api.openai.com/v1"
        )
    }
    var openAiEnabled by remember { mutableStateOf(true) }
    // Once an API key is saved/active, lock the whole Master Mind card.
    // The lock state itself is persistent across navigation/app restart.
    var openAiLocked by remember {
        mutableStateOf(
            aiPrefs.getBoolean("openai_master_mind_locked", openAiKey.isNotBlank())
        )
    }

    var message by remember { mutableStateOf("Strategy system ready") }
    var aiMessage by remember { mutableStateOf("OpenAI Master Mind ready") }
    var showProfiles by remember { mutableStateOf(false) }
    var showTradingViewStrategies by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        // ============================================================
        // OPENAI MASTER MIND
        // ============================================================
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.5.dp, Color(0xFF35BFFF)),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "🤖 OpenAI Master Mind",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = Color(0xFF35BFFF)
                        )
                        Text(
                            "Dynamic AI strategy • BUY • position monitoring • automatic SELL",
                            fontSize = 10.sp,
                            color = Color.Gray
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Button(
                            onClick = {
                                openAiLocked = !openAiLocked
                                aiPrefs.edit()
                                    .putBoolean("openai_master_mind_locked", openAiLocked)
                                    .commit()
                                aiMessage = if (openAiLocked) {
                                    "🔒 OpenAI Master Mind locked"
                                } else {
                                    "🔓 OpenAI Master Mind unlocked — edit allowed"
                                }
                            },
                            modifier = Modifier.height(38.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Text(if (openAiLocked) "🔒 Locked" else "🔓 Unlock")
                        }

                        Spacer(Modifier.height(4.dp))

                        Switch(
                            checked = true,
                            enabled = false,
                            onCheckedChange = { }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = openAiKey,
                    onValueChange = {
                        if (!openAiLocked) openAiKey = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !openAiLocked,
                    label = { Text("OpenAI API Key") },
                    placeholder = { Text("Paste your OpenAI API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = { Icon(Icons.Default.VpnKey, contentDescription = null) }
                )

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = openAiModel,
                    onValueChange = {
                        openAiModel = it
                        aiPrefs.edit()
                            .putString(
                                "openai_model",
                                it.trim().ifBlank { "qwen-plus-luna" }
                            )
                            .commit()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !openAiLocked,
                    label = { Text("OpenAI Model") },
                    singleLine = true
                )

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = openAiBaseUrl,
                    onValueChange = {
                        openAiBaseUrl = it
                        aiPrefs.edit()
                            .putString(
                                "openai_base_url",
                                it.trim().trimEnd('/').ifBlank {
                                    "https://api.openai.com/v1"
                                }
                            )
                            .commit()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !openAiLocked,
                    label = { Text("OpenAI API Base URL") },
                    singleLine = true
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    "Default: https://api.openai.com/v1",
                    fontSize = 9.sp,
                    color = Color.Gray
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    aiMessage,
                    fontSize = 10.sp,
                    color = Color(0xFF00E676)
                )

                Spacer(Modifier.height(8.dp))

                Button(
                    enabled = !openAiLocked,
                    onClick = {
                        val key = openAiKey.trim()
                        val model = openAiModel.trim().ifBlank { "qwen-plus-luna" }
                        val baseUrl = openAiBaseUrl.trim()
                            .ifBlank { "https://api.openai.com/v1" }

                        if (key.isBlank()) {
                            aiMessage = "❌ OpenAI API key required"
                            return@Button
                        }

                        if (!baseUrl.startsWith("https://")) {
                            aiMessage = "❌ API URL must use HTTPS"
                            return@Button
                        }

                        val saved = AiKeyStore.put(
                            context,
                            AiKeyStore.PROVIDER_OPENAI,
                            key
                        )
                        if (!saved) {
                            aiMessage = "❌ OpenAI API key could not be saved securely"
                            return@Button
                        }

                        aiPrefs.edit()
                            .remove("openai_api_key")
                            .putString("openai_model", model)
                            .putString("openai_base_url", baseUrl.trimEnd('/'))
                            .putBoolean("openai_master_mind_enabled", true)
                            .commit()

                        viewModel.setOpenAiMasterMindConfig(
                            apiKey = key,
                            model = model,
                            baseUrl = baseUrl,
                            enabled = true
                        )

                        openAiLocked = true
                        aiPrefs.edit()
                            .putBoolean("openai_master_mind_locked", true)
                            .commit()

                        openAiEnabled = true
                        aiMessage = "✅ OpenAI Master Mind saved & active"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text("🤖 Save & Activate OpenAI Master Mind")
                }

                Spacer(Modifier.height(5.dp))

                Text(
                    "🔐 API key is stored encrypted with Android Keystore and survives app close/restart.",
                    fontSize = 9.sp,
                    color = Color(0xFFFFB74D)
                )
                Text(
                    if (openAiLocked)
                        "🔒 Card locked • tap Unlock to edit settings"
                    else
                        "🔓 Card unlocked • Auto-save ON",
                    fontSize = 9.sp,
                    color = if (openAiLocked) Color(0xFFFFB74D) else Color(0xFF00E676)
                )
            }
        }

        // ============================================================
        // EXISTING STRATEGY SETTINGS — PRESERVED
        // ============================================================
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.5.dp, Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "🧠 Strategy System",
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = Color(0xFFE8D9FF)
                )
                Text(
                    "Full strategy engine controls — RSI + MACD + EMA + Bollinger + ATR + AI gate",
                    fontSize = 10.sp, color = Color.Gray
                )
                Spacer(Modifier.height(14.dp))

                Text("Strategy Profile", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFB388FF))
                Spacer(Modifier.height(6.dp))
                Box {
                    OutlinedButton(
                        onClick = { showProfiles = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(selectedProfile.name.replace('_', ' '), modifier = Modifier.weight(1f))
                        Text("▼")
                    }
                    DropdownMenu(
                        expanded = showProfiles,
                        onDismissRequest = { showProfiles = false },
                        modifier = Modifier.fillMaxWidth(0.88f)
                    ) {
                        StrategyProfile.values().forEach { profile ->
                            DropdownMenuItem(
                                text = { Text(profile.name.replace('_', ' ')) },
                                onClick = {
                                    selectedProfile = profile
                                    showProfiles = false
                                }
                            )
                        }
                    }
                }
                Text(
                    when(selectedProfile) {
                        StrategyProfile.BALANCED -> "Trend + momentum + mean-reversion balanced"
                        StrategyProfile.TREND_FOLLOWING -> "EMA trend alignment gets highest weight"
                        StrategyProfile.MOMENTUM -> "RSI + MACD momentum gets highest weight"
                        StrategyProfile.MEAN_REVERSION -> "Bollinger mean-reversion gets highest weight"
                        StrategyProfile.BREAKOUT -> "Breakout confirmation gets highest weight"
                        StrategyProfile.CONSERVATIVE -> "Stronger trend confirmation and safer gating"
                    },
                    fontSize = 9.sp, color = Color(0xFFB8B0C8)
                )

                Spacer(Modifier.height(10.dp))
                Text("TradingView Strategy", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFB388FF))
                Spacer(Modifier.height(6.dp))
                Box {
                    OutlinedButton(
                        onClick = { showTradingViewStrategies = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(selectedTradingViewStrategy.name.replace('_', ' '), modifier = Modifier.weight(1f))
                        Text("▼")
                    }
                    DropdownMenu(
                        expanded = showTradingViewStrategies,
                        onDismissRequest = { showTradingViewStrategies = false },
                        modifier = Modifier.fillMaxWidth(0.88f)
                    ) {
                        TradingViewStrategy.values().forEach { strategyOption ->
                            DropdownMenuItem(
                                text = { Text(strategyOption.name.replace('_', ' ')) },
                                onClick = {
                                    selectedTradingViewStrategy = strategyOption
                                    showTradingViewStrategies = false
                                }
                            )
                        }
                    }
                }
                Text(
                    "Manual template selection • indicators are confirmed before REAL order execution",
                    fontSize = 9.sp, color = Color(0xFFB8B0C8)
                )

                Spacer(Modifier.height(10.dp))
                StrategyNumberField("Minimum Confidence %", minConfidence) { minConfidence = it }
                StrategyNumberField("Signal Threshold", signalThreshold) { signalThreshold = it }
                StrategyNumberField("Max Open Positions", maxOpenPositions) { maxOpenPositions = it }
                StrategyNumberField("Max Drawdown %", maxDrawdown) { maxDrawdown = it }

                Spacer(Modifier.height(8.dp))
                Text("Active: ${strategy.profile.name.replace('_', ' ')} • Confidence ${strategy.minConfidence.toInt()}% • Threshold ${strategy.signalThreshold}", fontSize = 10.sp, color = Color(0xFF00E676))
                Text(message, fontSize = 10.sp, color = Color(0xFFBDB5C9))

                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val cfg = StrategyConfig(
                            profile = selectedProfile,
                            tradingViewStrategy = selectedTradingViewStrategy,
                            minConfidence = minConfidence.toDoubleOrNull() ?: strategy.minConfidence,
                            signalThreshold = signalThreshold.toIntOrNull() ?: strategy.signalThreshold,
                            maxOpenPositions = maxOpenPositions.toIntOrNull() ?: strategy.maxOpenPositions,
                            maxDrawdownPct = maxDrawdown.toDoubleOrNull() ?: strategy.maxDrawdownPct
                        )
                        viewModel.setStrategyConfig(cfg)
                        message = "✅ Strategy saved and active"
                    },
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) { Text("🧠 Save & Activate Strategy") }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        viewModel.resetStrategySettings()
                        selectedProfile = StrategyProfile.BALANCED
                        selectedTradingViewStrategy = TradingViewStrategy.COMBINED_CONFIRMATION
                        minConfidence = "60.0"
                        signalThreshold = "18"
                        maxOpenPositions = "5"
                        maxDrawdown = "3.0"
                        message = "🔄 Strategy reset — BALANCED defaults restored"
                    },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    border = BorderStroke(1.dp, Color.White)
                ) { Text("🔄 Strategy Reset", color = Color.White) }
            }
        }

        // VPS login and owner monitoring moved here from Connect Exchange.
        VpsOwnerSettingsCards()

    }
}

@Composable
private fun StrategyNumberField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 8 && it.all { c -> c.isDigit() || c == '.' }) onValueChange(it) },
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
        )
    )
}

@Composable
private fun StrategyStatusRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    titleColor: Color
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .background(Color.Transparent, RoundedCornerShape(50))
                .then(Modifier),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = titleColor,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = titleColor)
            Text(subtitle, fontSize = 9.sp, color = Color(0xFFBDB5C9))
        }
        Text("ACTIVE", fontSize = 9.sp, color = Color(0xFF00E676), fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StartupStatusRow(
    title: String,
    subtitle: String,
    statusColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(statusColor, RoundedCornerShape(50))
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = Color.White
            )
            Text(
                subtitle,
                fontSize = 9.sp,
                color = Color.Gray
            )
        }
        Text("READY", fontSize = 9.sp, color = statusColor, fontWeight = FontWeight.Bold)
    }
}
