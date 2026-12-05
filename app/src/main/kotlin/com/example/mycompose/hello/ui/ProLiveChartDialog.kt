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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.mycompose.hello.viewmodel.BotTrade
import java.net.URLEncoder
import java.util.Locale

private fun mapToOfficialTradingViewSymbol(symbol: String, exchange: String): String {
    val raw = symbol.uppercase(Locale.US).replace("/", "").replace("-", "").trim()
    val stockMap = mapOf(
        "SPYBUSD" to "AMEX:SPY", "SPYUSD" to "AMEX:SPY",
        "QQQBUSD" to "NASDAQ:QQQ", "QQQUSD" to "NASDAQ:QQQ",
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
    if (stockMap.containsKey(raw)) return stockMap[raw]!!
    if (raw.endsWith("BUSD")) return "NASDAQ:" + raw.removeSuffix("BUSD")
    if (raw.endsWith("INR")) return "COINDCX:" + raw
    if (raw.endsWith("USDT")) return "BINANCE:" + raw
    if (raw.endsWith("USD")) {
        val base = raw.removeSuffix("USD")
        val cryptoSet = setOf(
            "BTC", "ETH", "SOL", "XRP", "TRX", "ADA", "DOGE", "BNB", "AVAX", "LINK",
            "DOT", "MATIC", "POL", "LTC", "SUI", "PEPE", "SHIB", "TON", "NEAR", "APT",
            "ARB", "OP", "ATOM", "UNI", "FIL", "AAVE", "INJ", "RENDER", "FET", "TIA"
        )
        return if (base in cryptoSet) "BINANCE:${base}USDT" else "CRYPTO:${raw}"
    }
    return "BINANCE:${raw}USDT"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProLiveChartDialog(trade: BotTrade, currentPriceOf: (String) -> Double, onDismiss: () -> Unit) {
    BackHandler { onDismiss() }
    val tvSymbol = remember(trade.symbol, trade.exchange) {
        mapToOfficialTradingViewSymbol(trade.symbol, trade.exchange)
    }
    val isInr = remember(trade.exchange, trade.symbol) {
        val ex = trade.exchange.lowercase(Locale.US); val sy = trade.symbol.uppercase(Locale.US)
        ex in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "unocoin", "bitbns", "buyucoin", "mudrex") || sy.endsWith("INR")
    }
    val ccy = if (isInr) "₹" else "$"
    val isShort = remember(trade.type) { trade.type.equals("SELL", true) || trade.type.equals("SHORT", true) }
    val latest = currentPriceOf(trade.symbol).takeIf { it > 0.0 } ?: trade.exitPrice.takeIf { it > 0.0 } ?: trade.entryPrice
    val livePnl = if (trade.profitLoss != 0.0) trade.profitLoss else (if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) * trade.quantity
    val livePnlPct = if (trade.entryPrice > 0.0) ((if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) / trade.entryPrice) * 100.0 else 0.0

    val embedUrl = remember(tvSymbol) {
        val enc = URLEncoder.encode(tvSymbol, "UTF-8")
        "https://tradingview.com" + "/widgetembed/?frameElementId=tradingview_widget&symbol=$enc&interval=15&hidesidetoolbar=0&symboledit=1&saveimage=0&toolbarbg=131722&studies=MASimple%40tv-basicstudies&theme=dark&style=1&timezone=Asia%2FKolkata&withdateranges=1&locale=en"
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(999f),
        color = Color(0xFF131722)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = Color(0xFF1E222D), shape = CircleShape, modifier = Modifier.size(30.dp).clickable { onDismiss() }) {
                        Box(contentAlignment = Alignment.Center) { Text("✕", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("${trade.symbol.uppercase(Locale.US)} • $tvSymbol", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("Entry: $ccy${String.format(Locale.US, "%.4f", trade.entryPrice)}  •  Mark: $ccy${String.format(Locale.US, "%.4f", latest)}", color = Color(0xFF90A4AE), fontSize = 10.sp)
                    }
                }
                Surface(color = (if (livePnl >= 0.0) Color(0xFF089981) else Color(0xFFF23645)).copy(alpha = 0.20f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        "${if (livePnl >= 0.0) "+" else ""}$ccy${String.format(Locale.US, "%.4f", livePnl)} (${String.format(Locale.US, "%+.2f%%", livePnlPct)})",
                        color = if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252),
                        fontWeight = FontWeight.Bold, fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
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
                        settings.databaseEnabled = true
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
