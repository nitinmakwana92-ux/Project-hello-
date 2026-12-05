package com.example.mycompose.hello.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.mycompose.hello.viewmodel.BotTrade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ProCandle(val ts: Long, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double)

@Composable
fun ProLiveChartDialog(trade: BotTrade, currentPriceOf: (String) -> Double, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val isInr = remember(trade.exchange, trade.symbol) {
        val ex = trade.exchange.lowercase(Locale.US); val sy = trade.symbol.uppercase(Locale.US)
        ex in setOf("coindcx", "wazirx", "giottus", "zebpay", "coinswitch", "unocoin", "bitbns", "buyucoin", "mudrex") || sy.endsWith("INR")
    }
    val ccy = if (isInr) "₹" else "$"
    val isShort = remember(trade.type) { trade.type.equals("SELL", true) || trade.type.equals("SHORT", true) }
    var tpPct by remember { mutableStateOf(ctx.getSharedPreferences("trading_bot_prefs", 0).getFloat(if (isShort) "sell_profit_target_pct" else "target_profit_pct", if (isShort) 20.0f else 3.0f).toDouble().coerceIn(1.0, 100.0)) }
    var slPct by remember { mutableStateOf(3.0) }
    var tf by remember { mutableStateOf("15m") }
    var showEma by remember { mutableStateOf(true) }
    var bars by remember { mutableStateOf<List<ProCandle>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }
    var visibleCount by remember { mutableStateOf(48f) }
    var panOffset by remember { mutableStateOf(0f) }
    var crossIdx by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(trade.symbol, trade.exchange, tf) {
        while (currentCoroutineContext().isActive) {
            withContext(Dispatchers.IO) {
                var loaded = emptyList<ProCandle>()
                runCatching {
                    val host = listOf("api", "nitinalgo", "com").joinToString(".")
                    val exQ = if (trade.exchange.lowercase(Locale.US).contains("delta")) "delta" else trade.exchange.lowercase(Locale.US).ifBlank { "delta" }
                    val u = URL("https", host, "/v1/market/candles?exchange=${URLEncoder.encode(exQ, "UTF-8")}&symbol=${URLEncoder.encode(trade.symbol, "UTF-8")}&timeframe=$tf&limit=120")
                    val c = (u.openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000 }
                    if (c.responseCode in 200..299) {
                        val arr = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("candles")
                        if (arr != null && arr.length() > 0) {
                            val list = (0 until arr.length()).mapNotNull { i ->
                                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                val op = o.optDouble("open", 0.0); val hi = o.optDouble("high", 0.0)
                                val lo = o.optDouble("low", 0.0); val cl = o.optDouble("close", 0.0)
                                if (op > 0 && hi > 0 && lo > 0 && cl > 0) ProCandle(o.optLong("time", 0L), op, hi, lo, cl, o.optDouble("volume", 0.0)) else null
                            }
                            if (list.size >= 3) loaded = list.takeLast(120)
                        }
                    }
                    c.disconnect()
                }
                if (loaded.size < 3) {
                    runCatching {
                        val sym = trade.symbol.uppercase(Locale.US).replace("/", "").replace("-", "")
                        val sec = when (tf) { "1m" -> 60L; "5m" -> 300L; "15m" -> 900L; "1h" -> 3600L; "4h" -> 14400L; else -> 86400L }
                        val endTs = System.currentTimeMillis() / 1000L
                        val dHost = listOf("api", "india", "delta", "exchange").joinToString(".")
                        val du = URL("https", dHost, "/v2/history/candles?resolution=$tf&symbol=${URLEncoder.encode(sym, "UTF-8")}&start=${endTs - 125L * sec}&end=$endTs")
                        val dc = (du.openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000 }
                        if (dc.responseCode in 200..299) {
                            val resArr = JSONObject(dc.inputStream.bufferedReader().use { it.readText() }).optJSONArray("result")
                            if (resArr != null && resArr.length() > 0) {
                                val list = (0 until resArr.length()).mapNotNull { i ->
                                    val o = resArr.optJSONObject(i) ?: return@mapNotNull null
                                    val op = o.optDouble("open", 0.0); val hi = o.optDouble("high", 0.0)
                                    val lo = o.optDouble("low", 0.0); val cl = o.optDouble("close", 0.0)
                                    if (op > 0 && hi > 0 && lo > 0 && cl > 0) ProCandle(o.optLong("time", 0L), op, hi, lo, cl, o.optDouble("volume", 0.0)) else null
                                }
                                if (list.size >= 3) loaded = list.sortedBy { it.ts }.takeLast(120)
                            }
                        }
                        dc.disconnect()
                    }
                }
                if (loaded.size >= 3) bars = loaded
            }
            tick++; delay(2500L)
        }
    }

    val latest = remember(tick, bars, trade.exitPrice) {
        currentPriceOf(trade.symbol).takeIf { it > 0.0 } ?: bars.lastOrNull()?.close?.takeIf { it > 0.0 } ?: trade.exitPrice.takeIf { it > 0.0 } ?: trade.entryPrice
    }
    val livePnl = remember(latest, trade.profitLoss) {
        if (trade.profitLoss != 0.0) trade.profitLoss else (if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) * trade.quantity
    }
    val livePnlPct = remember(latest, trade.entryPrice, isShort) {
        if (trade.entryPrice > 0.0) ((if (isShort) (trade.entryPrice - latest) else (latest - trade.entryPrice)) / trade.entryPrice) * 100.0 else 0.0
    }
    val tpPrice = if (isShort) trade.entryPrice * (1.0 - tpPct / 100.0) else trade.entryPrice * (1.0 + tpPct / 100.0)
    val slPrice = if (isShort) trade.entryPrice * (1.0 + slPct / 100.0) else trade.entryPrice * (1.0 - slPct / 100.0)
    val liveSeries = remember(bars, latest, trade.entryPrice) {
        if (bars.isNotEmpty()) {
            val last = bars.last()
            bars.dropLast(1) + listOf(last.copy(high = max(last.high, latest), low = min(last.low, latest), close = latest))
        } else {
            val e = if (trade.entryPrice > 0.0) trade.entryPrice else latest
            listOf(ProCandle(System.currentTimeMillis() / 1000L, e, max(e, latest), min(e, latest), latest, 1.0))
        }
    }
    fun calcEma(vals: List<Double>, p: Int): List<Double> {
        if (vals.isEmpty()) return emptyList()
        val k = 2.0 / (p + 1.0); val out = MutableList(vals.size) { vals[0] }
        for (i in 1 until vals.size) out[i] = vals[i] * k + out[i - 1] * (1.0 - k)
        return out
    }
    val ema9All = remember(liveSeries) { calcEma(liveSeries.map { it.close }, 9) }
    val ema21All = remember(liveSeries) { calcEma(liveSeries.map { it.close }, 21) }
    val ema50All = remember(liveSeries) { calcEma(liveSeries.map { it.close }, 50) }
    val total = liveSeries.size
    val count = visibleCount.toInt().coerceIn(10, max(10, total))
    val maxPan = max(0, total - count)
    val startIdx = (total - count - panOffset.toInt().coerceIn(0, maxPan)).coerceIn(0, max(0, total - 1))
    val endIdx = (startIdx + count).coerceIn(startIdx + 1, total)
    val viewBars = liveSeries.subList(startIdx, endIdx)
    val viewEma9 = ema9All.subList(startIdx, endIdx)
    val viewEma21 = ema21All.subList(startIdx, endIdx)
    val viewEma50 = ema50All.subList(startIdx, endIdx)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(modifier = Modifier.fillMaxSize().background(Color(0xFF131722)).statusBarsPadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = Color(0xFF1E222D), shape = CircleShape, modifier = Modifier.size(32.dp).clickable { onDismiss() }) {
                        Box(contentAlignment = Alignment.Center) { Text("✕", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(trade.symbol.uppercase(Locale.US), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Surface(color = Color(0xFF2962FF).copy(alpha = 0.22f), shape = RoundedCornerShape(4.dp)) {
                                Text(trade.exchange.ifBlank { "DELTA" }.uppercase(Locale.US), color = Color(0xFF82B1FF), fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                        }
                        val firstOpen = viewBars.firstOrNull()?.open ?: trade.entryPrice
                        val chg = latest - firstOpen; val chgPct = if (firstOpen > 0.0) (chg / firstOpen) * 100.0 else 0.0
                        val chgCol = if (chg >= 0.0) Color(0xFF089981) else Color(0xFFF23645)
                        Text("${String.format(Locale.US, if (latest < 1.0) "%.5f" else "%.2f", latest)}  ${String.format(Locale.US, "%+.2f", chg)} (${String.format(Locale.US, "%+.2f%%", chgPct)})", color = chgCol, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(color = (if (livePnl >= 0.0) Color(0xFF089981) else Color(0xFFF23645)).copy(alpha = 0.20f), shape = RoundedCornerShape(6.dp)) {
                    Text("${if (livePnl >= 0.0) "+" else ""}$ccy${String.format(Locale.US, "%.4f", livePnl)}\n(${String.format(Locale.US, "%+.2f%%", livePnlPct)})", color = if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1E29)).padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val activeBar = crossIdx?.let { viewBars.getOrNull(it) } ?: viewBars.lastOrNull()
                if (activeBar != null) {
                    Text("O ${String.format(Locale.US, "%.2f", activeBar.open)}  H ${String.format(Locale.US, "%.2f", activeBar.high)}  L ${String.format(Locale.US, "%.2f", activeBar.low)}  C ${String.format(Locale.US, "%.2f", activeBar.close)}", color = Color(0xFFB2B5BE), fontSize = 10.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("TP +${tpPct.toInt()}%", color = Color(0xFF089981), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { tpPct = if (tpPct >= 25.0) 3.0 else tpPct + 2.0 })
                    Text("SL -${slPct.toInt()}%", color = Color(0xFFF23645), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { slPct = if (slPct >= 10.0) 2.0 else slPct + 1.0 })
                }
            }
            Canvas(
                modifier = Modifier.fillMaxWidth().weight(1f).background(Color(0xFF131722))
                    .pointerInput(viewBars.size) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            if (zoom != 1f) visibleCount = (visibleCount / zoom).coerceIn(14f, 120f)
                            if (pan.x != 0f) { val px = (size.width / visibleCount).coerceAtLeast(4f); panOffset = (panOffset + pan.x / px).coerceIn(0f, maxPan.toFloat()) }
                            val cw = (size.width - 66.dp.toPx()).coerceAtLeast(1f)
                            crossIdx = ((centroid.x / cw) * viewBars.size).toInt().coerceIn(0, max(0, viewBars.size - 1))
                        }
                    }
            ) {
                val axisW = 66.dp.toPx(); val dateAxisH = 22.dp.toPx(); val w = (size.width - axisW).coerceAtLeast(10f); val chartH = (size.height - dateAxisH).coerceAtLeast(10f)
                val volH = chartH * 0.16f; val priceH = chartH - volH
                val visibleHigh = viewBars.maxOfOrNull { it.high } ?: latest; val visibleLow = viewBars.minOfOrNull { it.low } ?: latest
                val allPrices = buildList { add(visibleHigh); add(visibleLow); add(latest); add(trade.entryPrice); add(tpPrice); add(slPrice); if (showEma) { addAll(viewEma9); addAll(viewEma21); addAll(viewEma50) } }.filter { it.isFinite() && it > 0.0 }
                val rawMin = allPrices.minOrNull() ?: 0.0; val rawMax = allPrices.maxOrNull() ?: 1.0
                val span0 = (rawMax - rawMin).takeIf { it > 0.0 } ?: (rawMax * 0.01).coerceAtLeast(0.0001)
                val minP = rawMin - span0 * 0.07; val maxP = rawMax + span0 * 0.07; val span = (maxP - minP).coerceAtLeast(0.0001)
                fun yOf(p: Double): Float = (priceH * (1.0 - (p - minP) / span)).toFloat().coerceIn(4f, priceH - 4f)
                val gridPaint = Paint().apply { color = android.graphics.Color.rgb(178, 181, 190); textSize = 10.sp.toPx(); isAntiAlias = true }
                for (g in 1..7) {
                    val gy = chartH * g / 8f; drawLine(Color(0xFF1E222D), Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
                    val gp = maxP - (span * (gy / priceH))
                    if (gp > 0.0) drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, if (gp < 1.0) "%.5f" else "%.2f", gp), w + 6.dp.toPx(), gy + 3.dp.toPx(), gridPaint)
                }
                drawLine(Color(0xFF2A2E39), Offset(w, 0f), Offset(w, chartH), 1.dp.toPx()); drawLine(Color(0xFF2A2E39), Offset(0f, chartH), Offset(size.width, chartH), 1.dp.toPx())
                val n = viewBars.size.coerceAtLeast(1); val step = w / n.toFloat(); val bw = (step * 0.68f).coerceIn(2.5.dp.toPx(), 12.dp.toPx())
                val maxVol = (viewBars.maxOfOrNull { it.volume } ?: 1.0).coerceAtLeast(0.0001)
                val dateFmt = SimpleDateFormat(if (tf == "1d") "dd MMM" else "HH:mm", Locale.US)
                viewBars.forEachIndexed { idx, b ->
                    val x = idx * step + step * 0.5f; val up = b.close >= b.open; val col = if (up) Color(0xFF089981) else Color(0xFFF23645)
                    if (idx % max(1, n / 5) == 0 && b.ts > 0L) {
                        drawLine(Color(0xFF1E222D), Offset(x, 0f), Offset(x, chartH), 1.dp.toPx())
                        val ms = if (b.ts > 10_000_000_000L) b.ts else b.ts * 1000L
                        drawContext.canvas.nativeCanvas.drawText(dateFmt.format(Date(ms)), (x - 14.dp.toPx()).coerceIn(4f, w - 32.dp.toPx()), chartH + 15.dp.toPx(), gridPaint)
                    }
                    drawLine(col, Offset(x, yOf(b.high)), Offset(x, yOf(b.low)), 1.3.dp.toPx())
                    val yO = yOf(b.open); val yC = yOf(b.close)
                    drawRect(col, Offset(x - bw / 2f, min(yO, yC)), Size(bw, abs(yC - yO).coerceAtLeast(2.dp.toPx())))
                    val vh = ((b.volume / maxVol) * volH).toFloat().coerceIn(2.dp.toPx(), volH)
                    drawRect(col.copy(alpha = 0.38f), Offset(x - bw / 2f, chartH - vh), Size(bw, vh))
                }
                if (showEma && viewBars.size >= 2) {
                    fun drawEma(vals: List<Double>, col: Color) {
                        val path = Path(); vals.forEachIndexed { idx, v -> val x = idx * step + step * 0.5f; val y = yOf(v); if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                        drawPath(path, col, style = Stroke(width = 1.3.dp.toPx()))
                    }
                    drawEma(viewEma9, Color(0xFF2962FF)); drawEma(viewEma21, Color(0xFFFF9800)); drawEma(viewEma50, Color(0xFFAB47BC))
                }
                fun drawAxisPill(price: Double, bgCol: Int, text: String, dashed: Boolean) {
                    if (!price.isFinite() || price <= 0.0) return
                    val y = yOf(price); val c = Color(bgCol)
                    drawLine(c, Offset(0f, y), Offset(w, y), 1.2.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) else null)
                    val bgP = Paint().apply { color = bgCol }
                    val txP = Paint().apply { color = android.graphics.Color.WHITE; textSize = 9.sp.toPx(); isFakeBoldText = true; isAntiAlias = true }
                    val topY = (y - 9.dp.toPx()).coerceIn(2f, chartH - 18.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawRoundRect(w + 2.dp.toPx(), topY, w + axisW - 2.dp.toPx(), topY + 18.dp.toPx(), 4f, 4f, bgP)
                    drawContext.canvas.nativeCanvas.drawText(text, w + 5.dp.toPx(), topY + 12.dp.toPx(), txP)
                }
                val fmt = if (latest < 1.0) "%.4f" else "%.2f"
                drawAxisPill(visibleHigh, android.graphics.Color.rgb(41, 98, 255), "H ${String.format(Locale.US, fmt, visibleHigh)}", true)
                drawAxisPill(visibleLow, android.graphics.Color.rgb(41, 98, 255), "L ${String.format(Locale.US, fmt, visibleLow)}", true)
                drawAxisPill(tpPrice, android.graphics.Color.rgb(8, 153, 129), "TP ${String.format(Locale.US, fmt, tpPrice)}", true)
                drawAxisPill(slPrice, android.graphics.Color.rgb(242, 54, 69), "SL ${String.format(Locale.US, fmt, slPrice)}", true)
                drawAxisPill(trade.entryPrice, android.graphics.Color.rgb(0, 184, 212), "IN ${String.format(Locale.US, fmt, trade.entryPrice)}", false)
                val lastUp = (viewBars.lastOrNull()?.let { it.close >= it.open }) ?: true
                drawAxisPill(latest, if (lastUp) android.graphics.Color.rgb(8, 153, 129) else android.graphics.Color.rgb(242, 54, 69), String.format(Locale.US, fmt, latest), false)
                crossIdx?.let { ci ->
                    if (ci in viewBars.indices) {
                        val cx = ci * step + step * 0.5f; val cy = yOf(viewBars[ci].close)
                        drawLine(Color.White.copy(alpha = 0.5f), Offset(cx, 0f), Offset(cx, chartH), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f))
                        drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, cy), Offset(w, cy), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f))
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF131722)).padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("1m", "5m", "15m", "1h", "4h", "1d").forEach { item ->
                        val active = tf == item
                        Surface(color = if (active) Color(0xFF2962FF) else Color(0xFF1E222D), shape = RoundedCornerShape(5.dp), modifier = Modifier.clickable { tf = item; panOffset = 0f; crossIdx = null }) {
                            Text(item.uppercase(Locale.US), color = if (active) Color.White else Color(0xFFB2B5BE), fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                Surface(color = if (showEma) Color(0xFFFF9800).copy(alpha = 0.22f) else Color(0xFF1E222D), shape = RoundedCornerShape(5.dp), modifier = Modifier.clickable { showEma = !showEma }) {
                    Text("EMA", color = if (showEma) Color(0xFFFFB74D) else Color(0xFFB2B5BE), fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
    }
}
