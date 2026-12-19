package com.example.mycompose.hello.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.mycompose.hello.viewmodel.BotTrade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

private fun mapToOfficialTradingViewSymbol(symbol: String, exchange: String): String {
    val raw = symbol.uppercase(Locale.US).replace("/", "").replace("-", "").trim()
    val stockMap = mapOf(
        "SPYBUSD" to "AMEX:SPY", "SPYUSD" to "AMEX:SPY",
        "QQQBUSD" to "NASDAQ:QQQ", "QQQUSD" to "NASDAQ:QQQ",
        "IWMBUSD" to "AMEX:IWM", "IWMUSD" to "AMEX:IWM",
        "EWYBUSD" to "AMEX:EWY", "EWYUSD" to "AMEX:EWY",
        "GLDBUSD" to "AMEX:GLD", "GLDUSD" to "AMEX:GLD",
        "SLVBUSD" to "AMEX:SLV", "SLVUSD" to "AMEX:SLV",
        "TSLABUSD" to "NASDAQ:TSLA", "TSLAUSD" to "NASDAQ:TSLA",
        "AMZNBUSD" to "NASDAQ:AMZN", "AMZNUSD" to "NASDAQ:AMZN",
        "MSFTBUSD" to "NASDAQ:MSFT", "MSFTUSD" to "NASDAQ:MSFT",
        "METABUSD" to "NASDAQ:META", "METAUSD" to "NASDAQ:META",
        "NVDAUSD" to "NASDAQ:NVDA", "NVDABUSD" to "NASDAQ:NVDA",
        "AAPLBUSD" to "NASDAQ:AAPL", "AAPLUSD" to "NASDAQ:AAPL",
        "GOOGLBUSD" to "NASDAQ:GOOGL", "GOOGLUSD" to "NASDAQ:GOOGL",
        "BABABUSD" to "NYSE:BABA", "BABAUSD" to "NYSE:BABA",
        "WDCBUSD" to "NASDAQ:WDC", "WDCUSD" to "NASDAQ:WDC",
        "TSMBUSD" to "NYSE:TSM", "TSMUSD" to "NYSE:TSM",
        "CRCLBUSD" to "NYSE:CRCL", "CRCLUSD" to "NYSE:CRCL"
    )
    if (stockMap.containsKey(raw)) return stockMap[raw] ?: raw
    if (raw.endsWith("BUSD")) return raw.removeSuffix("BUSD")
    if (raw.endsWith("INR")) return "COINDCX:" + raw
    if (raw.endsWith("USDT")) return "BINANCE:" + raw
    if (raw.endsWith("USD")) {
        val base = raw.removeSuffix("USD")
        val cryptoSet = setOf("BTC", "ETH", "SOL", "XRP", "TRX", "ADA", "DOGE", "BNB", "AVAX", "LINK", "DOT", "MATIC", "POL", "LTC", "SUI", "PEPE", "SHIB", "TON", "NEAR", "APT", "ARB", "OP", "ATOM", "UNI", "FIL", "AAVE", "INJ", "RENDER", "FET", "TIA", "RUNE", "SEI", "WIF", "BONK", "FLOKI", "GALA", "SAND", "MANA", "ALGO", "VET", "ICP", "HBAR", "XLM", "JUP", "PYTH", "STRK", "ENA", "ONDO", "WLD", "ORDI", "CRV", "LDO", "MKR", "SNX", "COMP", "SUSHI", "GRT", "IMX", "STX", "KAS", "FTM", "EGLD", "THETA", "AXS", "CHZ", "ENJ", "ZIL", "BAT", "ZEC", "DASH", "XMR", "EOS", "XTZ", "NEO", "IOTA", "KAVA", "ROSE", "ONE", "CELO", "ANKR", "SKL", "STORJ", "1INCH", "DYDX", "GMX", "PENDLE", "BLUR", "MEME", "JTO", "TIA", "ALT", "PIXEL", "PORTAL", "AEVO", "ETHFI", "BOME", "W", "TNSR", "SAGA", "TAO", "OMNI", "REZ", "BB", "NOT", "IO", "ZK", "LISTA", "ZRO", "BLAST", "BANANA", "RENDER", "TON", "DOGS", "CATI", "HMSTR", "EIGEN", "SCR", "GOAT", "ACT", "PNUT", "MOVE", "ME", "USUAL", "PENGU", "BIO", "TRUMP", "MELANIA", "BERA", "IP", "KAITO", "RED", "GPS", "SHELL", "BMT", "FORM", "NIL", "PARTI", "GUN", "BABY", "KERNEL", "WCT", "HYPER", "INIT", "SIGN", "STO", "SYRUP", "NXPC", "SOPH", "HUMA", "RESOLV", "HOME", "SPK", "NEWT", "SAHARA")
        return if (base in cryptoSet) "BINANCE:${base}USDT" else raw
    }
    return "BINANCE:${raw}USDT"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProLiveChartDialog(trade: BotTrade, currentPriceOf: (String) -> Double, onDismiss: () -> Unit) {
    BackHandler { onDismiss() }
    val ctx = LocalContext.current
    val tvSymbol = remember(trade.symbol, trade.exchange) { mapToOfficialTradingViewSymbol(trade.symbol, trade.exchange) }
    val isInr = remember(trade.exchange, trade.symbol) {
        val sy = trade.symbol.uppercase(Locale.US)
        sy.endsWith("INR")
    }
    val ccy = if (isInr) "₹" else "$"
    val isShort = remember(trade.type) { trade.type.equals("SELL", true) || trade.type.equals("SHORT", true) }
    val tpPct = remember(isShort) {
        ctx.getSharedPreferences("trading_bot_prefs", 0)
            .getFloat(if (isShort) "sell_profit_target_pct" else "target_profit_pct", if (isShort) 20.0f else 3.0f)
            .toDouble().coerceIn(1.0, 100.0)
    }
    val chartLev = if (trade.exchange.lowercase(Locale.US) in setOf("coindcx", "delta", "deltaindia", "deltadia")) 5.0 else 1.0
    val latest = trade.exitPrice.takeIf { it > 0.0 } ?: currentPriceOf(trade.symbol).takeIf { it > 0.0 } ?: trade.entryPrice
    val livePnl = if (trade.profitLoss != 0.0) trade.profitLoss else (if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) * trade.quantity
    val livePnlPct = (if (trade.entryPrice > 0.0) ((if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) / trade.entryPrice) * 100.0 else 0.0) * chartLev
    val tpPrice = if (isShort) trade.entryPrice * (1.0 - (tpPct / chartLev) / 100.0) else trade.entryPrice * (1.0 + (tpPct / chartLev) / 100.0)
    val slPrice = if (isShort) trade.entryPrice * (1.0 + (3.0 / chartLev) / 100.0) else trade.entryPrice * (1.0 - (3.0 / chartLev) / 100.0)

    var liveSignalAction by remember { mutableStateOf(if (isShort) "SELL" else "BUY") }
    var liveSignalDetail by remember { mutableStateOf("EMA + MACD + RSI Active") }

    LaunchedEffect(trade.symbol, trade.exchange) {
        withContext(Dispatchers.IO) {
            runCatching {
                val h = listOf("bot", "nitinalgo", "com").joinToString(".")
                val exQ = if (trade.exchange.lowercase(Locale.US).contains("delta")) "delta" else trade.exchange.lowercase(Locale.US).ifBlank { "delta" }
                val u = URL("https", h, "/v1/market/signal?exchange=${URLEncoder.encode(exQ, "UTF-8")}&symbol=${URLEncoder.encode(trade.symbol, "UTF-8")}&timeframe=15m")
                val c = (u.openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 20000; readTimeout = 25000 }
                if (c.responseCode in 200..299) {
                    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val act = j.optString("action", "").uppercase(Locale.US)
                    if (act.isNotBlank()) liveSignalAction = act
                    val rsi = j.optDouble("rsi14", Double.NaN)
                    if (rsi.isFinite()) liveSignalDetail = "RSI ${String.format(Locale.US, "%.1f", rsi)} • MACD + EMA"
                }
                c.disconnect()
            }
        }
    }

    val embedUrl = remember(tvSymbol) {
        val enc = URLEncoder.encode(tvSymbol, "UTF-8")
        val studies = URLEncoder.encode("MASimple@tv-basicstudies", "UTF-8")
        "https://tradingview.com" + "/widgetembed/?frameElementId=tradingview_widget&symbol=$enc&interval=60&hidesidetoolbar=1&symboledit=1&saveimage=0&toolbarbg=131722&studies=$studies&theme=dark&style=1&timezone=Asia%2FKolkata&withdateranges=1&range=3D&locale=en"
    }

    Surface(modifier = Modifier.fillMaxSize().zIndex(999f), color = Color(0xFF131722)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(modifier = Modifier.weight(1f).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = Color(0xFF1E222D), shape = CircleShape, modifier = Modifier.size(28.dp).clickable { onDismiss() }) {
                        Box(contentAlignment = Alignment.Center) { Text("✕", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${trade.symbol.uppercase(Locale.US)} • $tvSymbol", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        val _cFmt = if (trade.entryPrice < 1.0) "%.8f" else "%.4f"
                        Text("Entry: $ccy${String.format(Locale.US, _cFmt, trade.entryPrice)} • Mark: $ccy${String.format(Locale.US, _cFmt, latest)}", color = Color(0xFF90A4AE), fontSize = 9.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                Surface(color = (if (livePnl >= 0.0) Color(0xFF089981) else Color(0xFFF23645)).copy(alpha = 0.20f), shape = RoundedCornerShape(6.dp)) {
                    Text("${if (livePnl >= 0.0) "+" else ""}$ccy${String.format(Locale.US, "%.4f", livePnl)} (${String.format(Locale.US, "%+.2f%%", livePnlPct)})", color = if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 10.5.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp))
                }
            }
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1F2E)).padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    val orderCol = if (isShort) Color(0xFFFF5252) else Color(0xFF00E676)
                    Surface(color = orderCol.copy(alpha = 0.20f), shape = RoundedCornerShape(4.dp)) {
                        Text(text = if (isShort) "ORDER: SELL" else "ORDER: BUY", color = orderCol, fontWeight = FontWeight.Bold, fontSize = 9.5.sp, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                    }
                    val _tpFmt = if (tpPrice < 1.0) "%.8f" else "%.4f"
                    val _slFmt = if (slPrice < 1.0) "%.8f" else "%.4f"
                    Text("TP $ccy${String.format(Locale.US, _tpFmt, tpPrice)}", color = Color(0xFF00E676), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    Text("SL $ccy${String.format(Locale.US, _slFmt, slPrice)}", color = Color(0xFFFF5252), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
                val sigCol = when (liveSignalAction) { "BUY", "LONG" -> Color(0xFF00E676); "SELL", "SHORT" -> Color(0xFFFF5252); else -> Color(0xFFFFD54F) }
                Surface(color = sigCol.copy(alpha = 0.18f), shape = RoundedCornerShape(4.dp)) {
                    Text(text = "IND: $liveSignalAction ($liveSignalDetail)", color = sigCol, fontWeight = FontWeight.Bold, fontSize = 8.5.sp, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        setBackgroundColor(android.graphics.Color.parseColor("#131722"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                        webViewClient = WebViewClient()
                        webChromeClient = WebChromeClient()
                        loadUrl(embedUrl)
                    }
                }
            )
        }
    }
}
