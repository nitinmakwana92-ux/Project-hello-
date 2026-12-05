package com.example.mycompose.hello.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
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
    var feedSource by remember { mutableStateOf("Connecting live exchange...") }
    var tick by remember { mutableStateOf(0) }
    var visibleCount by remember { mutableStateOf(42f) }
    var panOffset by remember { mutableStateOf(0f) }
    var crossIdx by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(trade.symbol, trade.exchange, tf) {
        while (currentCoroutineContext().isActive) {
            withContext(Dispatchers.IO) {
                var loaded = emptyList<ProCandle>()
                runCatching {
                    val host = listOf("api", "nitinalgo", "com").joinToString(".")
                    val exQ = if (trade.exchange.lowercase(Locale.US).contains("delta")) "delta" else trade.exchange.lowercase(Locale.US).ifBlank { "delta" }
                    val u = URL("https", host, "/v1/market/candles?exchange=${URLEncoder.encode(exQ, "UTF-8")}&symbol=${URLEncoder.encode(trade.symbol, "UTF-8")}&timeframe=$tf&limit=100")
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
                            if (list.size >= 3) { loaded = list.takeLast(100); feedSource = "LIVE VPS + Exchange (${loaded.size} bars)" }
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
                        val du = URL("https", dHost, "/v2/history/candles?resolution=$tf&symbol=${URLEncoder.encode(sym, "UTF-8")}&start=${endTs - 110L * sec}&end=$endTs")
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
                                if (list.size >= 3) { loaded = list.sortedBy { it.ts }.takeLast(100); feedSource = "LIVE Delta OHLCV (${loaded.size} bars)" }
                            }
                        }
                        dc.disconnect()
                    }
                }
                if (loaded.size >= 3) bars = loaded
            }
            tick++; delay(3000L)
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("📈 ${trade.symbol.uppercase(Locale.US)}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
                    Text("${if (isShort) "SHORT" else "LONG"} • ${trade.exchange.ifBlank { "DELTA" }.uppercase(Locale.US)}", color = Color(0xFF90A4AE), fontSize = 10.sp)
                }
                Surface(color = (if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252)).copy(alpha = 0.16f), shape = RoundedCornerShape(7.dp)) {
                    Text("${if (livePnl >= 0.0) "+" else ""}$ccy${String.format(Locale.US, "%.4f", livePnl)} (${String.format(Locale.US, "%+.2f%%", livePnlPct)})", color = if (livePnl >= 0.0) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("1m", "5m", "15m", "1h", "4h", "1d").forEach { item ->
                            val active = tf == item
                            Surface(color = if (active) Color(0xFF00E5FF).copy(alpha = 0.22f) else Color(0xFF141A24), shape = RoundedCornerShape(4.dp), modifier = Modifier.clickable { tf = item; panOffset = 0f; crossIdx = null }) {
                                Text(item.uppercase(Locale.US), color = if (active) Color(0xFF00E5FF) else Color.Gray, fontWeight = FontWeight.Bold, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp))
                            }
                        }
                    }
                    Surface(color = if (showEma) Color(0xFFFF9800).copy(alpha = 0.20f) else Color(0xFF141A24), shape = RoundedCornerShape(4.dp), modifier = Modifier.clickable { showEma = !showEma }) {
                        Text("EMA 9/21/50", color = if (showEma) Color(0xFFFFB74D) else Color.Gray, fontWeight = FontWeight.Bold, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TP (+${tpPct.toInt()}%): $ccy${String.format(Locale.US, "%.4f", tpPrice)}", color = Color(0xFF00E676), fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp)
                    Row {
                        Text(" [ - ] ", color = Color(0xFF00E676), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { tpPct = (tpPct - 1.0).coerceIn(1.0, 100.0) })
                        Text(" [ + ] ", color = Color(0xFF00E676), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { tpPct = (tpPct + 1.0).coerceIn(1.0, 100.0) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 1.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("SL (-${slPct.toInt()}%): $ccy${String.format(Locale.US, "%.4f", slPrice)}", color = Color(0xFFFF5252), fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp)
                    Row {
                        Text(" [ - ] ", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { slPct = (slPct - 1.0).coerceIn(1.0, 50.0) })
                        Text(" [ + ] ", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { slPct = (slPct + 1.0).coerceIn(1.0, 50.0) })
                    }
                }
                val activeBar = crossIdx?.let { viewBars.getOrNull(it) } ?: viewBars.lastOrNull()
                if (activeBar != null) {
                    val tStr = if (activeBar.ts > 0L) SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(if (activeBar.ts > 10_000_000_000L) activeBar.ts else activeBar.ts * 1000L)) else "LIVE"
                    Text("$tStr • O:${String.format(Locale.US, "%.4f", activeBar.open)} H:${String.format(Locale.US, "%.4f", activeBar.high)} L:${String.format(Locale.US, "%.4f", activeBar.low)} C:${String.format(Locale.US, "%.4f", activeBar.close)}", color = Color(0xFFB0BEC5), fontSize = 8.5.sp, modifier = Modifier.padding(top = 3.dp, bottom = 2.dp))
                }
                Canvas(
                    modifier = Modifier.fillMaxWidth().height(295.dp).background(Color(0xFF0A0E17), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF1E293B), RoundedCornerShape(8.dp))
                        .pointerInput(viewBars.size) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                if (zoom != 1f) visibleCount = (visibleCount / zoom).coerceIn(12f, 100f)
                                if (pan.x != 0f) { val px = (size.width / visibleCount).coerceAtLeast(4f); panOffset = (panOffset + pan.x / px).coerceIn(0f, maxPan.toFloat()) }
                                val cw = (size.width - 56.dp.toPx()).coerceAtLeast(1f)
                                crossIdx = ((centroid.x / cw) * viewBars.size).toInt().coerceIn(0, max(0, viewBars.size - 1))
                            }
                        }.padding(6.dp)
                ) {
                    val axisW = 54.dp.toPx(); val w = (size.width - axisW).coerceAtLeast(10f); val totalH = size.height; val volH = totalH * 0.18f; val priceH = totalH - volH - 6.dp.toPx()
                    val allPrices = buildList { add(trade.entryPrice); add(tpPrice); add(slPrice); add(latest); viewBars.forEach { add(it.high); add(it.low) }; if (showEma) { addAll(viewEma9); addAll(viewEma21); addAll(viewEma50) } }.filter { it.isFinite() && it > 0.0 }
                    val rawMin = allPrices.minOrNull() ?: 0.0; val rawMax = allPrices.maxOrNull() ?: 1.0
                    val span0 = (rawMax - rawMin).takeIf { it > 0.0 } ?: (rawMax * 0.01).coerceAtLeast(0.0001)
                    val minP = rawMin - span0 * 0.06; val maxP = rawMax + span0 * 0.06; val span = (maxP - minP).coerceAtLeast(0.0001)
                    fun yOf(p: Double): Float = (priceH * (1.0 - (p - minP) / span)).toFloat().coerceIn(2f, priceH - 2f)
                    val axisPaint = Paint().apply { color = android.graphics.Color.rgb(144, 164, 174); textSize = 8.5.sp.toPx(); isAntiAlias = true }
                    for (g in 0..4) {
                        val gy = priceH * g / 4f; drawLine(Color(0xFF151C28), Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
                        val gp = maxP - (span * g / 4.0)
                        drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, if (gp < 1.0) "%.5f" else "%.2f", gp), w + 4.dp.toPx(), (gy + 3.dp.toPx()).coerceIn(9.dp.toPx(), priceH), axisPaint)
                    }
                    val n = viewBars.size.coerceAtLeast(1); val step = w / n.toFloat(); val bw = (step * 0.64f).coerceIn(2.dp.toPx(), 10.dp.toPx())
                    val maxVol = (viewBars.maxOfOrNull { it.volume } ?: 1.0).coerceAtLeast(0.0001)
                    viewBars.forEachIndexed { idx, b ->
                        val x = idx * step + step * 0.5f; val up = b.close >= b.open; val col = if (up) Color(0xFF00E676) else Color(0xFFFF5252)
                        drawLine(col, Offset(x, yOf(b.high)), Offset(x, yOf(b.low)), 1.2.dp.toPx())
                        val yO = yOf(b.open); val yC = yOf(b.close)
                        drawRect(col, Offset(x - bw / 2f, min(yO, yC)), Size(bw, abs(yC - yO).coerceAtLeast(1.8.dp.toPx())))
                        val vh = ((b.volume / maxVol) * volH).toFloat().coerceIn(2.dp.toPx(), volH)
                        drawRect(col.copy(alpha = 0.35f), Offset(x - bw / 2f, totalH - vh), Size(bw, vh))
                    }
                    if (showEma && viewBars.size >= 2) {
                        fun drawEmaCurve(vals: List<Double>, col: Color) {
                            val path = Path(); vals.forEachIndexed { idx, v -> val x = idx * step + step * 0.5f; val y = yOf(v); if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                            drawPath(path, col, style = Stroke(width = 1.2.dp.toPx()))
                        }
                        drawEmaCurve(viewEma9, Color(0xFF29B6F6)); drawEmaCurve(viewEma21, Color(0xFFFFA726)); drawEmaCurve(viewEma50, Color(0xFFAB47BC))
                    }
                    fun drawTag(price: Double, col: Color, label: String, dashed: Boolean) {
                        if (!price.isFinite() || price <= 0.0) return
                        val y = yOf(price)
                        drawLine(col, Offset(0f, y), Offset(w, y), 1.4.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f) else null)
                        val bg = Paint().apply { color = android.graphics.Color.rgb((col.red * 255).toInt(), (col.green * 255).toInt(), (col.blue * 255).toInt()) }
                        val tx = Paint().apply { color = android.graphics.Color.BLACK; textSize = 7.5.sp.toPx(); isFakeBoldText = true; isAntiAlias = true }
                        val topY = (y - 6.dp.toPx()).coerceIn(0f, priceH - 12.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawRoundRect(w + 2.dp.toPx(), topY, w + axisW, topY + 12.dp.toPx(), 4f, 4f, bg)
                        drawContext.canvas.nativeCanvas.drawText(label, w + 4.dp.toPx(), topY + 9.dp.toPx(), tx)
                    }
                    drawTag(tpPrice, Color(0xFF00E676), "TP", true); drawTag(slPrice, Color(0xFFFF5252), "SL", true)
                    drawTag(trade.entryPrice, Color(0xFF00E5FF), "ENTRY", false); drawTag(latest, Color(0xFFFFD54F), "MARK", false)
                    crossIdx?.let { ci -> if (ci in viewBars.indices) { val cx = ci * step + step * 0.5f; val cy = yOf(viewBars[ci].close); drawLine(Color.White.copy(alpha = 0.45f), Offset(cx, 0f), Offset(cx, totalH), 1.dp.toPx()); drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, cy), Offset(w, cy), 1.dp.toPx()) } }
                }
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(feedSource, color = Color(0xFF78909C), fontSize = 9.sp)
                    Text("Pinch/Drag to Zoom & Pan", color = Color(0xFF00E5FF), fontSize = 9.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
