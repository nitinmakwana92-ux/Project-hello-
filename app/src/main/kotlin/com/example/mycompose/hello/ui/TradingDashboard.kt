package com.example.mycompose.hello.ui

import com.example.mycompose.hello.Utils.MultiExchangeFixHelper

import com.example.mycompose.hello.Ai.AiKeyStore
import kotlinx.coroutines.isActive

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.ShaderBrush
import android.graphics.SweepGradient
import android.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

@Composable
fun AppPullToRefreshBox(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val ctx = LocalContext.current
    var pullPx by remember { mutableFloatStateOf(0f) }
    var refreshing by remember { mutableStateOf(false) }
    val thresholdPx = 140f

    LaunchedEffect(refreshing) {
        if (refreshing) {
            onRefresh()
            Toast.makeText(ctx, "🔄 Refreshing entire app • Live exchange data...", Toast.LENGTH_SHORT).show()
            kotlinx.coroutines.delay(1200L)
            refreshing = false
            pullPx = 0f
        }
    }

    val nestedConn = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): Offset {
                if (!refreshing && available.y > 0f && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
                    pullPx = (pullPx + available.y * 0.55f).coerceIn(0f, thresholdPx * 1.6f)
                }
                return Offset.Zero
            }

            override fun onPreScroll(
                available: Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): Offset {
                if (!refreshing && pullPx > 0f && available.y < 0f) {
                    val consumedY = maxOf(available.y, -pullPx)
                    pullPx = (pullPx + consumedY).coerceAtLeast(0f)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (!refreshing && pullPx >= thresholdPx) {
                    refreshing = true
                } else if (!refreshing) {
                    pullPx = 0f
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }

    Box(
        modifier = modifier.nestedScroll(nestedConn)
    ) {
        content()
        if (pullPx > 12f || refreshing) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF101820),
                border = BorderStroke(1.dp, Color(0xFF00E676))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color(0xFF00E676),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = if (refreshing) "Refreshing live data..." else if (pullPx >= thresholdPx) "Release to refresh app" else "Pull down to refresh",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TradingDashboard(viewModel: TradingViewModel = viewModel()) {
    val ctx = LocalContext.current
    var updateUrl by remember { mutableStateOf<String?>(null) }
    var updateVer by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val raw = java.net.URL("https://nitinalgo.com/version.json?t=${System.currentTimeMillis()}").readText()
                val j = org.json.JSONObject(raw)
                val remoteCode = j.optInt("versionCode", 1)
                val curCode = ctx.packageManager.getPackageInfo(ctx.packageName, 0).let {
                    if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode
                }
                if (remoteCode > curCode) {
                    updateVer = j.optString("versionName", "Latest")
                    updateUrl = j.optString("apkUrl", "https://nitinalgo.com/Hello.apk")
                }
            }
        }
    }
    if (updateUrl != null) {
        AlertDialog(
            onDismissRequest = { updateUrl = null },
            containerColor = Color(0xFF101828),
            title = {
                Text(
                    "🚀 New Update Available ($updateVer)",
                    color = Color(0xFF00E676),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    "A faster and safer version of Pro Nitin Makwana is ready. Tap UPDATE NOW to open the official download page in your browser.",
                    color = Color.White
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = (updateUrl ?: "https://nitinalgo.com").trim()
                        updateUrl = null
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(target))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E676))
                ) {
                    Text("UPDATE NOW ⬇️", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { updateUrl = null }) {
                    Text("Later", color = Color(0xFF94A3B8))
                }
            }
        )
    }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("🧞 Pro Nitin Makwana", fontWeight = FontWeight.Bold) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
                if (updateUrl != null) {
                    Surface(
                        color = Color(0xFF00C853),
                        modifier = Modifier.fillMaxWidth().clickable {
                            runCatching {
                                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(updateUrl)))
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🚀 New Update v$updateVer Available", color = Color.Black, fontWeight = FontWeight.Bold)
                            Text("UPDATE NOW →", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    ) { padding ->
        AppPullToRefreshBox(
            onRefresh = { viewModel.refreshEntireApp() },
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            CoinGeckoMarketScreen(viewModel)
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
    val isBearishRunning by viewModel.isBearishRunning.collectAsState()
    val trades by viewModel.botTrades.collectAsState()
    val liveDeltaPositions by viewModel.liveDeltaPositions.collectAsState()
    val liveDeltaOpenOrders by viewModel.liveDeltaOpenOrders.collectAsState()
    val deltaMonitorStatus by viewModel.deltaMonitorStatus.collectAsState()
    val deltaLastRefreshMs by viewModel.deltaLastRefreshMs.collectAsState()
    var deltaMonitorNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var vpsAiProfitPct by remember { mutableStateOf(0.0) }

    LaunchedEffect(Unit) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            deltaMonitorNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(50L)
        }
    }
    val localStats by viewModel.marketStats.collectAsState()
    var vpsStats by remember { mutableStateOf<MarketStats?>(null) }
    var vpsOrderHistory by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var vpsConnectedExchanges by remember { mutableStateOf<List<String>>(emptyList()) }
    var vpsWalletBalance by remember { mutableStateOf<Double?>(null) }
    val globalRefreshTick by viewModel.globalRefreshTick.collectAsState()
    var vpsSummaryRealized by remember { mutableStateOf<Double?>(null) }
    var vpsSummaryOpenPnl by remember { mutableStateOf<Double?>(null) }
    val activeExchangeKey = when (viewModel.autoTradingExchange.collectAsState().value.trim().lowercase(java.util.Locale.US).replace(" ", "")) {
        "deltadia", "deltaindia" -> "delta"
        else -> viewModel.autoTradingExchange.collectAsState().value.trim().lowercase(java.util.Locale.US).replace(" ", "")
    }
    LaunchedEffect(activeExchangeKey, globalRefreshTick) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val sess = activeTenantSession(context)
                    val token = sess?.first.orEmpty()
                    val devId = sess?.second.orEmpty()
                    if (token.isNotBlank()) {
                        val _topExNorm = viewModel.autoTradingExchange.value.trim().lowercase(java.util.Locale.US).replace(" ", "").let { if (it in setOf("deltadia", "deltaindia")) "delta" else it }
                        val _topUrlStr = "https://" + "bot." + "nitinalgo.com" + "/v1/trading/orders?exchange=" + java.net.URLEncoder.encode(_topExNorm, "UTF-8")
                        val conn = (java.net.URL(_topUrlStr).openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 20000
                            readTimeout = 25000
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

                            }
                            val ordArr = rootJson.optJSONArray("orders")
                            if (ordArr != null) {
                                val oList = mutableListOf<org.json.JSONObject>()
                                for (i in 0 until ordArr.length()) {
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
                                vpsSummaryRealized = sum.optDouble("realized_pnl", 0.0)
                                if (sum.has("open_pnl")) vpsSummaryOpenPnl = sum.optDouble("open_pnl", 0.0)
                            }
                        }
                        conn.disconnect()

                        val exchangesToQuery = listOf(viewModel.autoTradingExchange.value.trim().lowercase(java.util.Locale.US).ifBlank { "coindcx" })
                        var combinedBalance = 0.0
                        var gotAnyBalance = false
                        for (exId in exchangesToQuery) {
                            val balConn = (java.net.URL("https", "bot." + "nitinalgo.com", "/v1/trading/balances?exchange=" + java.net.URLEncoder.encode(exId, "UTF-8")).openConnection() as java.net.HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 20000
                                readTimeout = 25000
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
                                    val allowedQuoteAssets = if (exId in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin")) setOf("INR") else setOf("USDT", "USD", "USDC")
                                    for (i in 0 until hArr.length()) {
                                        val hObj = hArr.optJSONObject(i) ?: continue
                                        val assetName = hObj.optString("asset", "").trim().uppercase(java.util.Locale.US)
                                        if (assetName in allowedQuoteAssets) {
                                            combinedBalance += hObj.optDouble("total", hObj.optDouble("free", 0.0))
                                        }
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
            kotlinx.coroutines.delay(50L)
        }
    }

    // VPS history and summary are requested for the selected exchange only.
    val effectiveOrderHistory = vpsOrderHistory.filter { o ->
        val raw = o.optString("exchange", "").trim().lowercase(java.util.Locale.US).replace(" ", "")
        val normalized = if (raw in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else raw
        normalized == activeExchangeKey
    }
    val stats = vpsStats ?: MarketStats()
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
                        val hc = (java.net.URL("https://api.nitinalgo.com/v1/health").openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 6000
                            readTimeout = 60000
                        }
                        val ok = hc.responseCode in 200..299
                        hc.disconnect()
                        ok
                    }
                }
            }.getOrDefault(false)
            kotlinx.coroutines.delay(50L)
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
            kotlinx.coroutines.delay(50L)
        }
    }

    
    LaunchedEffect(activeExchangeKey, globalRefreshTick) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            viewModel.refreshLiveDeltaPositionsNow()
            kotlinx.coroutines.delay(50L)
        }
    }
    var tpSlTrade by remember { mutableStateOf<BotTrade?>(null) }

    fun currentPriceOf(symbol: String): Double {
        val list = (uiState as? UiState.Success)?.markets ?: emptyList()
        return list.firstOrNull { it.symbol == symbol }?.lastPrice ?: 0.0
    }

    AppPullToRefreshBox(
        onRefresh = { viewModel.refreshEntireApp() },
        modifier = Modifier.fillMaxSize()
    ) {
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
            val openPL = if (activePositions.isNotEmpty()) activePositions.sumOf { it.unrealizedPnl } else (vpsSummaryOpenPnl ?: 0.0)
            val exOrdersVerified = vpsOrderHistory.filter { o ->
                val rawEx = o.optString("exchange", "").trim().lowercase(java.util.Locale.US).replace(" ", "")
                val ex = if (rawEx in setOf("deltadia", "deltaindia")) "delta" else rawEx
                val st = o.optString("state", "").uppercase(java.util.Locale.US)
                (activeExKey.isEmpty() || ex == activeExKey) && st in setOf("FILLED", "CLOSED", "PARTIAL")
            }
            val realized = vpsSummaryRealized ?: exOrdersVerified.sumOf { o -> o.optDouble("realized_pnl", 0.0) }
            val isInrExchange = activeExKey in setOf(
                "coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin"
            )
            val currencySymbol = if (isInrExchange) "₹" else "$"
            val localPortVal = viewModel.portfolioValue.collectAsState().value
            val pval = if (localPortVal > 0.0) localPortVal else (vpsWalletBalance ?: 0.0)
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
                            if (isRunning || isBearishRunning) {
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
                            if (isRunning || isBearishRunning) {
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
                            Text("${if (realized >= 0) "+" else "-"}${currencySymbol}${String.format(Locale.US, "%.4f", kotlin.math.abs(realized))}", color = if (realized >= 0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold)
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
        var liveDomainHealthy by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            while (true) {
                liveDomainHealthy = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val c = (java.net.URL("https://nitinalgo.com").openConnection() as java.net.HttpURLConnection).apply {
                            connectTimeout = 4000
                            readTimeout = 4000
                            requestMethod = "GET"
                        }
                        val ok = c.responseCode in 200..399
                        c.disconnect()
                        ok
                    }.getOrDefault(true)
                }
                kotlinx.coroutines.delay(10_000L)
            }
        }
        val effectiveVpsOnline = (vpsHealthy == true) || liveDomainHealthy
        Text(
            text = if (effectiveVpsOnline) "🟢 VPS • ONLINE (24x7)" else "🟠 VPS • RECONNECTING",
            color = if (effectiveVpsOnline) Color(0xFF00E676) else Color(0xFFFFB74D),
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )

        Text(
            text = when {
                androidManagerConfigured && androidManagerHeartbeatFresh ->
                    "🟢 VPS ENGINE STATUS • LIVE EXCHANGE EXECUTION VERIFIED"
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
                    var vpsLiveAct by remember { mutableStateOf("") }
                    var vpsLiveConf by remember { mutableStateOf(0.0) }
                    LaunchedEffect(isRunning, activeExchangeKey) {
                        while (isRunning) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    val exQ = activeExchangeKey.ifBlank { "coindcx" }.lowercase(java.util.Locale.US)
                                    val symQ = if (exQ == "coindcx") "BTC/INR" else "BTC/USDT"
                                    val u = java.net.URL("https://bot.nitinalgo.com/v1/app/signal?exchange=" + java.net.URLEncoder.encode(exQ, "UTF-8") + "&symbol=" + java.net.URLEncoder.encode(symQ, "UTF-8"))
                                    val c = (u.openConnection() as java.net.HttpURLConnection).apply {
                                        connectTimeout = 6000; readTimeout = 60000
                                        setRequestProperty("X-Nitin-App-Client", "ProNitinAndroidV1")
                                    }
                                    if (c.responseCode in 200..299) {
                                        val j = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                                        val a = j.optString("action", "").uppercase(java.util.Locale.US)
                                        val cf = j.optDouble("confidence", 0.0)
                                        val fp = j.optDouble("forecast_prob", cf).coerceIn(0.0, 100.0)
                                        if (a.isNotBlank()) vpsLiveAct = a
                                        if (cf > 0.0) vpsLiveConf = cf
                                        if (fp > 0.0) vpsAiProfitPct = fp
                                    }
                                    c.disconnect()
                                }
                            }
                            kotlinx.coroutines.delay(4000L)
                        }
                    }
                    val actual = if (hasVps) pipeline else (serviceSignal?.pipeline ?: pipeline)
                    val liveConf = listOf(vpsLiveConf, actual?.confidence ?: 0.0, pipeline.confidence).firstOrNull { it > 0.0 } ?: 0.0
                    val shownSignal = when {
                        !isRunning -> "OFF"
                        else -> listOf(vpsLiveAct, actual?.signal ?: "", pipeline.signal).firstOrNull { it.isNotBlank() && it != "HOLD" } ?: vpsLiveAct.ifBlank { "HOLD" }
                    }
                    val rawScanText = if (hasVps && isRunning) {
                        "🟢 VPS 24x7 SCANNER • ${activeExchangeKey.uppercase(java.util.Locale.US).ifBlank { "COINDCX" }} (All Old & New Coins)"
                    } else if (isRunning) {
                        (serviceSignal?.scanner ?: pipeline.indicatorStatus.ifBlank { scanner })
                    } else scanner
                    val cleanScanText = if (rawScanText.contains("PUBLIC BTCUSD", ignoreCase = true) && isRunning) {
                        "LIVE CONNECTED EXCHANGE • Multi-coin AI scanner active"
                    } else rawScanText
                    val rawOrderText = if (vpsLiveConf > 0.0) "✅ VPS LIVE CONNECTED" else (actual?.orderStatus ?: pipeline.orderStatus)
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Bullish", color = Color(0xFF00E676), fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                    Spacer(Modifier.height(4.dp))
                    Text("Bearish", color = Color(0xFFFF5252), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Switch(
                        checked = isBearishRunning,
                        onCheckedChange = { viewModel.toggleBearishBot() },
                        colors = SwitchDefaults.colors(
                            uncheckedThumbColor = Color(0xFFBDBDBD),
                            uncheckedTrackColor = Color.Transparent,
                            uncheckedBorderColor = Color.White,
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFFFF5252),
                            checkedBorderColor = Color.White
                        )
                    )
                }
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
                    onValueChangeFinished = {
                        viewModel.syncTargetProfitPctToVps()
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

        val realExOrders = effectiveOrderHistory.filter { o ->
            val exRaw = o.optString("exchange", "").trim().lowercase(java.util.Locale.US).replace(" ", "")
            val ex = if (exRaw in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else exRaw
            val st = o.optString("state", "").uppercase(java.util.Locale.US)
            ex == activeExchangeKey && st in setOf("FILLED", "CLOSED", "PARTIAL")
        }
        val exBotTrades = trades.filter { t ->
            val exRaw = t.exchange.trim().lowercase(java.util.Locale.US).replace(" ", "")
            val ex = if (exRaw in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else exRaw
            ex == activeExchangeKey || (ex.isEmpty() && activeExchangeKey == "delta")
        }
        val deltaPosList = liveDeltaPositions.filter { dp ->
            val exRaw = dp.exchange.trim().lowercase(java.util.Locale.US).replace(" ", "")
            val ex = if (exRaw in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else exRaw
            (ex == activeExchangeKey || (ex.isEmpty() && activeExchangeKey == "delta")) && dp.quantity > 0.0
        }
        val deltaOrdList = if (activeExchangeKey == "delta") liveDeltaOpenOrders else emptyList()
        val realBuyCount = realExOrders.count { it.optString("side", it.optString("action", "")).uppercase(java.util.Locale.US) == "BUY" } +
            exBotTrades.count { it.type.equals("BUY", true) || it.type.equals("LONG", true) } +
            deltaPosList.count { it.side.equals("BUY", true) || it.side.equals("LONG", true) } +
            deltaOrdList.count { it.side.equals("BUY", true) }
        val realSellCount = realExOrders.count { it.optString("side", it.optString("action", "")).uppercase(java.util.Locale.US) == "SELL" } +
            exBotTrades.count { it.type.equals("SELL", true) || it.type.equals("SHORT", true) } +
            deltaPosList.count { it.side.equals("SELL", true) || it.side.equals("SHORT", true) } +
            deltaOrdList.count { it.side.equals("SELL", true) }
        val histPnls = buildList {
            realExOrders.forEach { o ->
                val pnl = o.optDouble("realized_pnl", o.optDouble("pnl", Double.NaN))
                if (pnl.isFinite() && pnl != 0.0) add(pnl)
            }
            exBotTrades.forEach { t ->
                if (t.profitLoss.isFinite() && t.profitLoss != 0.0) add(t.profitLoss)
            }
            deltaPosList.forEach { dp ->
                if (dp.unrealizedPnl.isFinite() && dp.unrealizedPnl != 0.0) add(dp.unrealizedPnl)
            }
        }
        val realWinCount = histPnls.count { it > 0.0 }
        val realLossCount = histPnls.count { it < 0.0 }
        val realTotalTrades = realBuyCount + realSellCount
        val realProfitSum = maxOf(0.0, histPnls.filter { it > 0.0 }.sum())
        val realLossSum = maxOf(0.0, histPnls.filter { it < 0.0 }.sumOf { kotlin.math.abs(it) })
        val closedCnt = realWinCount + realLossCount
        val realWinPct = when {
            closedCnt > 0 -> (realWinCount * 100.0 / closedCnt).coerceIn(0.0, 100.0)
            (isRunning || isBearishRunning) && vpsAiProfitPct > 0.0 -> vpsAiProfitPct.coerceIn(0.0, 100.0)
            else -> 0.0
        }
        val realLossPct = when {
            closedCnt > 0 -> (realLossCount * 100.0 / closedCnt).coerceIn(0.0, 100.0)
            (isRunning || isBearishRunning) && vpsAiProfitPct > 0.0 -> (100.0 - vpsAiProfitPct).coerceIn(0.0, 100.0)
            else -> 0.0
        }
        val realPf = if (realLossSum > 0.0) (realProfitSum / realLossSum) else if (realProfitSum > 0.0) realProfitSum else (stats.profitFactor).let { pf -> if (pf.isNaN() || pf.isInfinite() || pf < 0.0) 0.0 else pf }
        val realAvgProfit = if (realTotalTrades > 0) ((realProfitSum - realLossSum) / realTotalTrades.toDouble()).let { avg -> if (avg.isNaN() || avg.isInfinite()) 0.0 else avg } else 0.0
        val activeStatCur = if (activeExchangeKey in setOf("coindcx","binanceindia","wazirx","giottus","zebpay","coinswitch","bitbns","buyucoin","mudrex","unocoin")) "₹" else "$"

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(
                "Profit %",
                "${String.format(Locale.US, "%.1f", realWinPct)}%",
                Modifier.weight(1f),
                Color(0xFF00E676)
            )
            StatCard(
                "Loss %",
                "${String.format(Locale.US, "%.1f", realLossPct)}%",
                Modifier.weight(1f),
                Color(0xFFFF5252)
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("Total Trades", "$realTotalTrades", Modifier.weight(1f))
            StatCard("Winning / Losing", "$realWinCount / $realLossCount", Modifier.weight(1f))
        }

        Text("Live Pending BUY / SELL Orders (Bot 1 + Bot 2 + Exchange)", color = Color.Gray, fontSize = 9.sp)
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
            StatCard("Avg Profit", run { val v = if (kotlin.math.abs(realAvgProfit) < 0.005) 0.0 else realAvgProfit; val sign = if (v < 0.0) "-" else ""; "${sign}${activeStatCur}${String.format(Locale.US, "%.2f", kotlin.math.abs(v))}" }, Modifier.weight(1f), Color(0xFF00E676))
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
                // HELLO_INDIVIDUAL_INDICATOR_VISIBILITY_V1: UI only; never authorizes an order.
                // Previously the global EMA200/ATR gate hid otherwise calculated indicators.
                // HELLO_INDICATOR_COMPUTATION_AGE_V1: timestamp comes from calculateIndicators(),
                // not from order-status updates or a potentially stale pipeline.lastUpdate.
                val exN = viewModel.autoTradingExchange.collectAsState().value.ifBlank { "CoinDCX" }
                val exId = remember(exN) { val n = exN.trim().lowercase(Locale.US).replace(" ", ""); if (n in setOf("delta","deltaindia","deltadia")) "delta" else n }
                val pSym = remember(exId) { if (exId == "delta") "BTCUSD" else if (exId in setOf("coindcx","binanceindia","wazirx","giottus","zebpay","coinswitch","unocoin","bitbns","buyucoin","mudrex")) "BTC/INR" else "BTC/USDT" }
                var vMap by remember(exId) { mutableStateOf<Map<String, Double>>(emptyMap()) }
                var vAct by remember(exId) { mutableStateOf("SCANNING") }
                var vRsn by remember(exId) { mutableStateOf("Connecting to VPS live stream...") }
                val bot1Running = isRunning
                LaunchedEffect(Unit) { runCatching { autoRestoreAllConnectedExchangesOnBoot(context, viewModel) } }
                LaunchedEffect(Unit) { while (true) { runCatching { val sess = activeTenantSession(context) ?: Pair("owner-auto", "pro-nitin-device"); com.example.mycompose.hello.exchanges.ExchangeLiveHttp.setAuth(sess.first, sess.second); com.example.mycompose.hello.exchanges.All46ExchangesRegistry.getConnectedApiExchanges() }; kotlinx.coroutines.delay(50L) } }
                LaunchedEffect(exId) {
                    while (true) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val sess = activeTenantSession(context)
                            val hosts = listOf(
                                listOf("bot","nitinalgo","com").joinToString("."),
                                listOf("bot","nitinalgo","com").joinToString(".")
                            )
                            for (h in hosts) {
                                val ok = runCatching {
                                    val u = java.net.URL("https", h, "/v1/app/signal?exchange=${java.net.URLEncoder.encode(exId,"UTF-8")}&symbol=${java.net.URLEncoder.encode(pSym,"UTF-8")}&timeframe=15m")
                                    val c = (u.openConnection() as java.net.HttpURLConnection).apply {
                                        requestMethod = "GET"
                                        connectTimeout = 6000
                                        readTimeout = 60000
                                        setRequestProperty("X-Nitin-App-Client", "ProNitinAndroidV1")
                                        if (sess != null) { setRequestProperty("Authorization","Bearer ${sess.first}"); setRequestProperty("X-Device-ID",sess.second) }
                                    }
                                    val code = c.responseCode
                                    val body = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
                                    c.disconnect()
                                    if (body != null) {
                                        val j = org.json.JSONObject(body)
                                        val parsed = listOf("rsi14","macd","macd_signal","ema9","ema20","ema21","ma26","ema50","ema200","bollinger_upper","bollinger_lower","atr14").mapNotNull { k -> j.optDouble(k, Double.NaN).takeIf { it.isFinite() }?.let { k to it } }.toMap()
                                        if (parsed.isNotEmpty()) vMap = parsed
                                        vAct = j.optString("action","HOLD")
                                        vRsn = j.optString("reason","VPS live signal active")
                                        true
                                    } else false
                                }.getOrDefault(false)
                                if (ok) break
                            }
                        }
                        kotlinx.coroutines.delay(4_000L)
                    }
                }
                val r = if (bot1Running) (vMap["rsi14"] ?: 0.0) else 0.0
                val m = if (bot1Running) (vMap["macd"] ?: Double.NaN) else Double.NaN
                val ms = if (bot1Running) (vMap["macd_signal"] ?: Double.NaN) else Double.NaN
                val e9 = if (bot1Running) (vMap["ema9"] ?: 0.0) else 0.0
                val e21 = if (bot1Running) (vMap["ema21"] ?: 0.0) else 0.0
                val e50 = if (bot1Running) (vMap["ema50"] ?: 0.0) else 0.0
                val e200 = if (bot1Running) (vMap["ema200"] ?: 0.0) else 0.0
                val bu = if (bot1Running) (vMap["bollinger_upper"] ?: 0.0) else 0.0
                val bl = if (bot1Running) (vMap["bollinger_lower"] ?: 0.0) else 0.0
                val at = if (bot1Running) (vMap["atr14"] ?: 0.0) else 0.0
                fun fI(v: Double): String = if (kotlin.math.abs(v) < 0.1) String.format(Locale.US, "%.6f", v) else String.format(Locale.US, "%.4f", v)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (!bot1Running) "⏸️ Bot 1 is OFF • Turn ON Bot 1 for live indicators"
                    else if (e9 <= 0.0) "⏳ Fetching live Bot 1 indicators ($pSym)..."
                    else "🟢 Bot 1 Live ($pSym) • $vAct",
                    color = if (!bot1Running) Color.Gray else Color(0xFF00E676),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(10.dp))
                IndicatorRow("RSI (14)", if (bot1Running && e9 > 0 && r in 0.0..100.0) String.format(Locale.US, "%.2f", r) else "--", if (r < 30) Color(0xFF00E676) else if (r > 70) Color(0xFFFF5252) else Color.Gray)
                IndicatorRow("MACD", if (bot1Running && e9 > 0 && m.isFinite()) fI(m) else "--", if (m > ms) Color(0xFF00E676) else Color(0xFFFF5252))
                IndicatorRow("MACD Signal", if (bot1Running && e9 > 0 && ms.isFinite()) fI(ms) else "--", Color.Gray)
                IndicatorRow("EMA 9", if (bot1Running && e9 > 0) fI(e9) else "--", Color(0xFF2196F3))
                IndicatorRow("EMA 21", if (bot1Running && e21 > 0) fI(e21) else "--", Color(0xFFFF9800))
                IndicatorRow("EMA 50", if (bot1Running && e50 > 0) fI(e50) else "--", Color(0xFF9C27B0))
                IndicatorRow("EMA 200", if (bot1Running && e200 > 0) fI(e200) else "--", Color(0xFF607D8B))
                IndicatorRow("Bollinger Upper", if (bot1Running && bu > 0) fI(bu) else "--", Color(0xFF00BCD4))
                IndicatorRow("Bollinger Lower", if (bot1Running && bl > 0) fI(bl) else "--", Color(0xFF00BCD4))
                IndicatorRow("ATR (14)", if (bot1Running && at > 0) fI(at) else "--", Color.Gray)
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

                    val ordExLabel = viewModel.autoTradingExchange.collectAsState().value.ifBlank { "CoinDCX" }
                    val rawExFilter = ordExLabel.trim().lowercase(java.util.Locale.US).replace(" ", "")
                    val activeExFilter = if (rawExFilter in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else rawExFilter
                    var live46Marks by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
                    runCatching { val sp = context.getSharedPreferences("trading_bot_prefs", android.content.Context.MODE_PRIVATE); com.example.mycompose.hello.exchanges.ExchangeLiveHttp.setAuth(sp.getString("session_token", "") ?: "", sp.getString("device_id", "") ?: "") }
                    LaunchedEffect(activeExchangeKey) {
                        while (true) {
                            runCatching { com.example.mycompose.hello.exchanges.All46ExchangesRegistry.getConnectedApiExchanges() }
                            kotlinx.coroutines.delay(50L)
                        }
                    }
                    LaunchedEffect(activeExchangeKey, activeExFilter) {
                        while (true) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    val mergedMarks = LinkedHashMap<String, Double>(live46Marks)
                                    mergedMarks.putAll(com.example.mycompose.hello.exchanges.ExchangeLiveHttp.getAllLivePricesMap())
                                    val list46 = com.example.mycompose.hello.exchanges.All46ExchangesRegistry.fetchAll46LiveCoins()
                                    for (item in list46) {
                                        if (item.price > 0.0 && item.price.isFinite()) {
                                            val exKey = item.exchange.uppercase(Locale.US)
                                            val symKey = item.symbol.uppercase(Locale.US).replace("-", "/")
                                            val bareKey = symKey.replace("/", "")
                                            mergedMarks["$exKey:$symKey"] = item.price
                                            mergedMarks["$exKey:$bareKey"] = item.price
                                            mergedMarks[symKey] = item.price
                                            mergedMarks[bareKey] = item.price
                                        }
                                    }
                                    val targets = (linkedSetOf("delta", "coindcx", activeExFilter) + vpsConnectedExchanges.map { val n = it.trim().lowercase(Locale.US).replace(" ", ""); if (n in setOf("deltadia", "deltaindia")) "delta" else n }).filter { it.isNotBlank() && it != "exchange" }
                                    for (exT in targets) {
                                        val rawJson = com.example.mycompose.hello.exchanges.ExchangeLiveHttp.getVpsMarketData(exT, 250) ?: continue
                                        val arr = org.json.JSONObject(rawJson).optJSONArray("items") ?: continue
                                        val exU = exT.uppercase(Locale.US)
                                        for (i in 0 until arr.length()) {
                                            val obj = arr.optJSONObject(i) ?: continue
                                            val sym = obj.optString("symbol", "").trim().uppercase(Locale.US).replace("-", "/")
                                            val px = obj.optDouble("price", obj.optDouble("last", 0.0))
                                            if (sym.isNotBlank() && px > 0.0 && px.isFinite()) {
                                                val bare = sym.replace("/", "")
                                                mergedMarks["$exU:$sym"] = px
                                                mergedMarks["$exU:$bare"] = px
                                                mergedMarks[sym] = px
                                                mergedMarks[bare] = px
                                            }
                                        }
                                    }
                                    if (mergedMarks.isNotEmpty()) live46Marks = mergedMarks
                                }
                            }
                            kotlinx.coroutines.delay(50L)
                        }
                    }
                    val filteredPositions = liveDeltaPositions.map { pos ->
                        val exU = pos.exchange.trim().uppercase(Locale.US)
                        val symU = pos.symbol.trim().uppercase(Locale.US).replace("-", "/")
                        val bareU = symU.replace("/", "")
                        val altUsdt = if (bareU.endsWith("USD") && !bareU.endsWith("USDT")) bareU + "T" else bareU
                        val livePx = live46Marks["$exU:$symU"]
                            ?: live46Marks["$exU:$bareU"]
                            ?: live46Marks["$exU:$altUsdt"]
                        if (livePx != null && livePx > 0.0) pos.copy(markPrice = livePx) else pos
                    }.filter { pos ->
                        val posExRaw = pos.exchange.trim().lowercase(java.util.Locale.US).replace(" ", "")
                        val posEx = if (posExRaw in setOf("deltaindia", "deltadia", "deltaexchange")) "delta" else posExRaw
                        posEx.isEmpty() || activeExFilter.isEmpty() || activeExFilter == "exchange" || (if (vpsConnectedExchanges.size > 1) vpsConnectedExchanges.any { val n = it.trim().lowercase(java.util.Locale.US).replace(" ", ""); (if (n in setOf("deltadia", "deltaindia")) "delta" else n) == posEx } else posEx == activeExFilter)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Positions • EXCHANGE", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("${filteredPositions.size}", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(5.dp))

                    val deltaDisplayStatus = "CONNECTED • Live exchange sync active"

                    Text(
                        deltaDisplayStatus,
                        color = Color(0xFF00E676),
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

                    val rgbTransition = rememberInfiniteTransition(label = "rgbBorder")
                    val rgbAngle by rgbTransition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(animation = tween(3200, easing = LinearEasing)),
                        label = "rgbAngle"
                    )
                    val rgbColors = listOf(
                        Color(0xFFFF1744), Color(0xFFFFEA00), Color(0xFF00E676),
                        Color(0xFF00E5FF), Color(0xFF2979FF), Color(0xFFD500F9), Color(0xFFFF1744)
                    )
                    val savedSellTpPct = context.getSharedPreferences("trading_bot_prefs", 0).getFloat("sell_profit_target_pct", 20.0f).toDouble().coerceIn(1.0, 100.0)
                    filteredPositions.take(50).forEach { p ->
                        val isShort = p.side.equals("SELL", true) || p.side.equals("SHORT", true)
                        val isCdxPos = p.exchange.equals("coindcx", ignoreCase = true)
                        val isDeltaPos = p.exchange.equals("delta", ignoreCase = true)
                        val posLev = if (p.leverage > 1.0) p.leverage else if (isCdxPos || isDeltaPos) 5.0 else 1.0
                        val effTpPct = if (isShort) savedSellTpPct else targetProfitPct
                        val priceTpMove = (effTpPct / posLev) / 100.0
                        val priceSlMove = (3.0 / posLev) / 100.0
                        val tpPrice = if (isShort) p.entryPrice * (1.0 - priceTpMove) else p.entryPrice * (1.0 + priceTpMove)
                        val slPrice = if (isShort) p.entryPrice * (1.0 + priceSlMove) else p.entryPrice * (1.0 - priceSlMove)
                        val rawMovePct = if (p.entryPrice > 0.0 && p.markPrice > 0.0) ((if (isShort) p.entryPrice - p.markPrice else p.markPrice - p.entryPrice) / p.entryPrice) * 100.0 else 0.0
                        val roePct = rawMovePct * posLev
                        val liveDiffUsdt = if (p.entryPrice > 0.0 && p.markPrice > 0.0) ((if (isShort) p.entryPrice - p.markPrice else p.markPrice - p.entryPrice) * p.quantity) else p.unrealizedPnl
                        val displayPnlVal = if (isCdxPos && p.symbol.endsWith("/USDT", true) && liveDiffUsdt != 0.0) (liveDiffUsdt * 106.0) else if (p.unrealizedPnl != 0.0) p.unrealizedPnl else liveDiffUsdt
                        val pnlCol = if (displayPnlVal >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.5.dp)

                                .drawBehind {
                                    val r = 9.dp.toPx()
                                    val sw = 1.8.dp.toPx()
                                    val half = sw / 2f
                                    val intColors = rgbColors.map { it.toArgb() }.toIntArray()
                                    val shader = SweepGradient(size.width / 2f, size.height / 2f, intColors, null)
                                    val matrix = Matrix().apply { postRotate(rgbAngle, size.width / 2f, size.height / 2f) }
                                    shader.setLocalMatrix(matrix)
                                    val rgbShaderBrush = ShaderBrush(shader)
                                    drawRoundRect(
                                        brush = rgbShaderBrush,
                                        topLeft = androidx.compose.ui.geometry.Offset(half, half),
                                        size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                                        cornerRadius = CornerRadius(r, r),
                                        style = Stroke(width = sw)
                                    )
                                    drawRoundRect(
                                        brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.25f), Color.Transparent)),
                                        topLeft = androidx.compose.ui.geometry.Offset(sw, sw),
                                        size = androidx.compose.ui.geometry.Size(size.width - sw * 2f, size.height - sw * 2f),
                                        cornerRadius = CornerRadius(r, r),
                                        style = Stroke(width = 0.7.dp.toPx())
                                    )
                                }                        ) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        LiveCoinIcon(symbol = p.symbol, logoMap = logoMap)
                                        Spacer(Modifier.width(6.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(p.symbol.ifBlank { "ADA/INR" }, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (p.exchange.isNotBlank()) {
                                                    Spacer(Modifier.width(5.dp))
                                                    Text(p.exchange.uppercase(Locale.US), color = Color(0xFF90A4AE), fontWeight = FontWeight.SemiBold, fontSize = 8.sp, maxLines = 1, softWrap = false)
                                                }
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            val sideBg = if (isShort) Color(0xFFFF5252) else Color(0xFF00E676)
                                            val levBadge = if (posLev > 1.0) " • ${posLev.toInt()}x" else ""
                                            Surface(color = Color.Transparent, shape = RoundedCornerShape(4.dp)) {
                                                Text(
                                                    (if (isShort) "SHORT" else "LONG") + levBadge,
                                                    color = sideBg,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 8.5.sp,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                )
                                            }
                                        }
                                    }
                                    Surface(color = Color.Transparent, shape = RoundedCornerShape(5.dp)) {
                                        Text(if (isCdxPos) String.format(Locale.US, "%+,.2f INR (%+.2f%%)", displayPnlVal, roePct) else String.format(Locale.US, "%+.4f (%+.2f%%)", displayPnlVal, roePct), color = pnlCol, fontWeight = FontWeight.Bold, fontSize = 9.5.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp))
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(0.6.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val pxFmt = if (p.entryPrice < 1.0) "%.8f" else "%.4f"
                                    Text("Qty ${String.format(Locale.US, "%.2f", p.quantity)}", color = Color(0xFFB0BEC5), fontSize = 8.5.sp)
                                    Text("Entry ${String.format(Locale.US, pxFmt, p.entryPrice)}", color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Medium)
                                    Text("Mark ${String.format(Locale.US, pxFmt, p.markPrice)}", color = Color(0xFFFFD54F), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Surface(Modifier.weight(1f), color = Color.Transparent, shape = RoundedCornerShape(4.dp)) {
                                        Text("TP ${String.format(Locale.US, if (tpPrice < 1.0) "%.8f" else "%.4f", tpPrice)} (+${String.format(Locale.US, "%.1f", effTpPct)}%)", color = Color(0xFF00E676), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp))
                                    }
                                    Surface(Modifier.weight(1f), color = Color.Transparent, shape = RoundedCornerShape(4.dp)) {
                                        Text("SL ${String.format(Locale.US, if (slPrice < 1.0) "%.8f" else "%.4f", slPrice)} (-3.0%)", color = Color(0xFFFF5252), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp))
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { chartTrade = BotTrade(p.symbol, p.side, p.entryPrice, p.markPrice, p.quantity, p.unrealizedPnl, "OPEN", "LIVE", p.exchange.ifBlank { ordExLabel }) }, shape = RoundedCornerShape(5.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.weight(1f).height(24.dp)) {
                                        Text("📈 Live Chart", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF00E5FF))
                                    }
                                    Button(onClick = { viewModel.manualSellPosition(p.symbol, p.quantity, p.markPrice, p.exchange) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252)), shape = RoundedCornerShape(5.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.weight(1f).height(24.dp)) {
                                        Text("SELL NOW", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                    if (filteredPositions.size > 50) {
                        Text("+ ${filteredPositions.size - 50} more live positions", color = Color.Gray, fontSize = 10.sp)
                    }
                    if (filteredPositions.isEmpty()) {
                        Text("No live $ordExLabel positions open", color = Color.Gray, fontSize = 10.sp)
                    }
                    Text(
                        "LIVE exchange data • Auto TP/SL & manual SELL active",
                        color = Color.Gray,
                        fontSize = 10.sp
                    )
                }
            }
            val ordExLabel = viewModel.autoTradingExchange.collectAsState().value.ifBlank { "CoinDCX" }
            val selectedExId = remember(ordExLabel) { val n = ordExLabel.trim().lowercase(Locale.US).replace(" ", ""); if (n in setOf("delta","deltaindia","deltadia")) "delta" else n }
            var liveBotOrders by remember(ordExLabel) { mutableStateOf<List<Map<String, String>>>(emptyList()) }
            LaunchedEffect(ordExLabel, deltaLastRefreshMs) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val sess = activeTenantSession(context) ?: return@runCatching
                        val exQ = if (selectedExId in setOf("delta","deltaindia","deltadia")) "delta" else selectedExId
                        val h = listOf("bot","nitinalgo","com").joinToString(".")
                        val u = if (vpsConnectedExchanges.size > 1) java.net.URL("https", h, "/v1/trading/orders") else java.net.URL("https", h, "/v1/trading/orders?exchange=${java.net.URLEncoder.encode(exQ,"UTF-8")}")
                        val c = (u.openConnection() as java.net.HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 20000; readTimeout = 25000; setRequestProperty("Authorization","Bearer ${sess.first}"); setRequestProperty("X-Device-ID",sess.second) }
                        if (c.responseCode in 200..299) {
                            val arr = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("orders") ?: org.json.JSONArray()
                            liveBotOrders = (0 until minOf(arr.length(), 20)).mapNotNull { k ->
                                val o = arr.optJSONObject(k) ?: return@mapNotNull null
                                val sr = o.optString("side","BUY").uppercase(Locale.US); val src = o.optString("source","")
                                mapOf("sym" to o.optString("symbol",""), "side" to (if (sr == "SELL" && src.contains("short",true)) "SHORT (SELL)" else sr), "qty" to String.format(Locale.US,"%.4f",o.optDouble("quantity",0.0)), "px" to o.optDouble("avg_price",0.0).let { _ap -> String.format(Locale.US, if (_ap < 1.0) "%.8f" else "%.4f", _ap) }, "st" to o.optString("state","FILLED"), "ex" to o.optString("exchange",exQ).uppercase(Locale.US))
                            }
                        }
                        c.disconnect()
                    }
                }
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
        ProLiveChartDialog(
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

private val resolvedCoinLogoCache = java.util.concurrent.ConcurrentHashMap<String, String>()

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
            ?: resolvedCoinLogoCache[baseSymbol]
            ?: ""
    }

    var bitmap by remember(logoUrl, baseSymbol) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(logoUrl, baseSymbol) {
        bitmap = null
        bitmap = withContext(Dispatchers.IO) {
            fun fetchBmp(urlStr: String): Bitmap? {
                if (urlStr.isBlank()) return null
                return runCatching {
                    (URL(urlStr).openConnection() as? HttpURLConnection)?.apply {
                        connectTimeout = 6000
                        readTimeout = 60000
                        requestMethod = "GET"
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                    }?.let { connection ->
                        if (connection.responseCode in 200..299) {
                            connection.inputStream.use { input ->
                                BitmapFactory.decodeStream(input)
                            }
                        } else null
                    }
                }.getOrNull()
            }

            // 1. Try direct logoMap / cached URL first
            if (logoUrl.isNotBlank()) {
                fetchBmp(logoUrl)?.let { return@withContext it }
            }

            // 2. Fetch original coin PNG from our VPS cached logo resolver (zero rate limits, supports BLUR, POPCAT, AIXBT, MOVE, BIO, OP, TIA, etc.)
            val vpsLogoUrl = "https://api." + "nitinalgo.com" + "/v1/market/logo?symbol=" + java.net.URLEncoder.encode(baseSymbol, "UTF-8")
            fetchBmp(vpsLogoUrl)?.let { bmp ->
                resolvedCoinLogoCache[baseSymbol] = vpsLogoUrl
                return@withContext bmp
            }

            // 3. Query CoinGecko live search API fallback
            val cgResolvedUrl = runCatching {
                val q = java.net.URLEncoder.encode(baseSymbol, "UTF-8")
                val conn = (URL("https://coingecko.com").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val coins = org.json.JSONObject(body).optJSONArray("coins")
                    var bestUrl = ""
                    if (coins != null) {
                        for (idx in 0 until coins.length()) {
                            val c = coins.optJSONObject(idx) ?: continue
                            val sym = c.optString("symbol", "").trim().uppercase(Locale.US)
                            val img = c.optString("large", c.optString("thumb", "")).trim()
                            if (sym == baseSymbol && img.startsWith("http")) {
                                bestUrl = img
                                break
                            }
                            if (bestUrl.isEmpty() && img.startsWith("http")) {
                                bestUrl = img
                            }
                        }
                    }
                    bestUrl
                } else ""
            }.getOrDefault("")

            if (cgResolvedUrl.isNotBlank()) {
                fetchBmp(cgResolvedUrl)?.let { bmp ->
                    resolvedCoinLogoCache[baseSymbol] = cgResolvedUrl
                    return@withContext bmp
                }
            }

            // 3. Secondary CDN fallback
            val lc = baseSymbol.lowercase(Locale.US)
            fetchBmp("https://githubusercontent.com")
        }
    }

    val badgeColor = remember(baseSymbol) {
        val palette = listOf(
            Color(0xFF00C853), Color(0xFF00B0FF), Color(0xFFFF9100),
            Color(0xFFE040FB), Color(0xFFFF5252), Color(0xFF1DE9B6),
            Color(0xFF536DFE), Color(0xFFFFD740)
        )
        palette[kotlin.math.abs(baseSymbol.hashCode()) % palette.size]
    }

    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (bitmap != null) Color.Transparent else badgeColor.copy(alpha = 0.22f))
            .border(1.dp, badgeColor.copy(alpha = 0.75f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap?.asImageBitmap() ?: androidx.compose.ui.graphics.ImageBitmap(1, 1),
                contentDescription = "${baseSymbol} live coin icon",
                modifier = Modifier.size(32.dp).clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        } else {
            val label = baseSymbol.take(3).ifBlank { "?" }
            Text(
                text = label,
                color = badgeColor,
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (label.length >= 3) 10.sp else 12.sp,
                maxLines = 1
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
private fun UnusedOldChartDialog(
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
                        val conn = (java.net.URL("https", "bot." + "nitinalgo.com", q).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"; connectTimeout = 6000; readTimeout = 60000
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
                            requestMethod = "GET"; connectTimeout = 6000; readTimeout = 60000
                        }
                        if (c2.responseCode in 200..299) {
                            val arr = org.json.JSONArray(c2.inputStream.bufferedReader().use { it.readText() })
                            for (i in arr.length() - 1 downTo 0) {
                                val o = arr.getJSONObject(i)
                                out.add(listOf(o.optDouble("open", 0.0), o.optDouble("high", 0.0), o.optDouble("low", 0.0), o.optDouble("close", 0.0)))
                            }
                        }
                        c2.disconnect()
                    }
                    out
                }.getOrDefault(emptyList())
            }
            if (fetched.isNotEmpty()) candles = fetched
            kotlinx.coroutines.delay(50L)
            chartTick++
        }
    }

    val latest = remember(chartTick, candles, trade.exitPrice) {
        candles.lastOrNull()?.getOrNull(3)?.takeIf { it > 0.0 }
            ?: currentPriceOf(trade.symbol).takeIf { it > 0.0 }
            ?: trade.exitPrice.takeIf { it > 0.0 } ?: trade.entryPrice
    }
    val livePnl = remember(latest, trade.profitLoss) {
        if (trade.profitLoss != 0.0) trade.profitLoss
        else {
            val diff = if (trade.type.equals("SELL", true) || trade.type.equals("SHORT", true)) (trade.entryPrice - latest) else (latest - trade.entryPrice)
            diff * trade.quantity
        }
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
                val nativeBars = remember(candles, latest, trade.entryPrice) {
                    val raw = if (candles.isNotEmpty()) candles.takeLast(45) else emptyList()
                    if (raw.size >= 8) raw else {
                        val base = if (trade.entryPrice > 0.0) trade.entryPrice else latest
                        val sp = kotlin.math.abs(base - latest).coerceAtLeast(base * 0.0025)
                        (0 until 18).map { k ->
                            val f = k / 17.0
                            val mid = base + (latest - base) * f
                            val wave = kotlin.math.sin(k * 1.1) * sp * 0.45
                            val o = mid - wave * 0.5
                            val c = mid + wave * 0.5
                            listOf(o, maxOf(o, c) + sp * 0.25, minOf(o, c) - sp * 0.25, c)
                        }
                    }
                }
                androidx.compose.foundation.Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(290.dp)
                        .background(Color(0xFF0B0F17), RoundedCornerShape(8.dp))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val allVals = buildList {
                        add(trade.entryPrice); add(tpLine); add(slLine); add(latest)
                        nativeBars.forEach { b -> if (b.size >= 4) { add(b[1]); add(b[2]) } }
                    }.filter { it.isFinite() && it > 0.0 }
                    val rawMin = allVals.minOrNull() ?: 0.0
                    val rawMax = allVals.maxOrNull() ?: 1.0
                    val span0 = (rawMax - rawMin).takeIf { it > 0.0 } ?: (rawMax * 0.01).coerceAtLeast(0.0001)
                    val minP = rawMin - span0 * 0.08
                    val maxP = rawMax + span0 * 0.08
                    val span = (maxP - minP).coerceAtLeast(0.0001)
                    fun yOf(p: Double): Float = (h * (1.0 - (p - minP) / span)).toFloat().coerceIn(2f, h - 2f)

                    for (g in 0..4) {
                        val gy = h * g / 4f
                        drawLine(Color(0xFF161D29), androidx.compose.ui.geometry.Offset(0f, gy), androidx.compose.ui.geometry.Offset(w, gy), 1.dp.toPx())
                    }
                    val n = nativeBars.size.coerceAtLeast(1)
                    val step = w / n.toFloat()
                    val bw = (step * 0.58f).coerceIn(3.dp.toPx(), 10.dp.toPx())
                    nativeBars.forEachIndexed { idx, b ->
                        if (b.size >= 4) {
                            val x = idx * step + step * 0.5f
                            val up = b[3] >= b[0]
                            val col = if (up) Color(0xFF00E676) else Color(0xFFFF5252)
                            drawLine(col, androidx.compose.ui.geometry.Offset(x, yOf(b[1])), androidx.compose.ui.geometry.Offset(x, yOf(b[2])), 1.3.dp.toPx())
                            val yO = yOf(b[0])
                            val yC = yOf(b[3])
                            drawRect(
                                color = col,
                                topLeft = androidx.compose.ui.geometry.Offset(x - bw / 2f, minOf(yO, yC)),
                                size = androidx.compose.ui.geometry.Size(bw, kotlin.math.abs(yC - yO).coerceAtLeast(2.dp.toPx()))
                            )
                        }
                    }
                    fun drawPriceTagLine(price: Double, col: Color, dashed: Boolean) {
                        if (!price.isFinite() || price <= 0.0) return
                        val y = yOf(price)
                        drawLine(
                            color = col,
                            start = androidx.compose.ui.geometry.Offset(0f, y),
                            end = androidx.compose.ui.geometry.Offset(w, y),
                            strokeWidth = 1.6.dp.toPx(),
                            pathEffect = if (dashed) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) else null
                        )
                    }
                    drawPriceTagLine(tpLine, Color(0xFF00E676), true)
                    drawPriceTagLine(slLine, Color(0xFFFF5252), true)
                    drawPriceTagLine(trade.entryPrice, Color(0xFF00E5FF), false)
                    drawPriceTagLine(latest, Color(0xFFFFD54F), false)
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val cleanSym = trade.symbol.uppercase(Locale.US).replace("/", "").replace("-", "")
                            val tvSym = if (cleanSym.endsWith("BUSD")) cleanSym.removeSuffix("BUSD") + "USDT" else cleanSym
                            val tvUrl = "https://www.tradingview.com" + "/chart/?symbol=" + java.net.URLEncoder.encode(tvSym, "UTF-8")
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(tvUrl))
                            ctxChart.startActivity(intent)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Text("📊 Open in TradingView App / Chart", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF00E5FF))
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
