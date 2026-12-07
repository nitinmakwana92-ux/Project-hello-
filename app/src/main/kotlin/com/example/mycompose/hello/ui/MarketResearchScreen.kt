package com.example.mycompose.hello.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mycompose.hello.research.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val paperColors = listOf(
    "Market Scanner", "News Tracker", "Entry Timing Analyzer", "Stop-Loss Planner",
    "Target Planner", "Position Size Calculator", "AI Trade Plan", "Time Machine"
)
private val descriptions = listOf(
    "5-coin prices and trends", "Recent crypto news with original sources",
    "SMA / RSI historical comparison", "Hypothetical downside scenario",
    "Risk/reward scenario", "Paper-trading quantity only",
    "Consolidated report + optional VPS AI", "10,000 bootstrapped price paths"
)
private val surface = Color(0xFF22242B)
private val cyan = Color(0xFF74E0EE)
private val muted = Color(0xFFB0B4BD)
private fun money(value: Double): String = String.format(Locale.US, "$%,.4f", value)
private fun pct(value: Double): String = if (value.isFinite()) String.format(Locale.US, "%.2f%%", value) else "N/A"

/** Self-contained education/research screen: no external order router. */
@Composable
fun MarketResearchScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { onClose() }
    val newsPrefs = remember(ctx) { ctx.getSharedPreferences("research_news_alerts", android.content.Context.MODE_PRIVATE) }
    var lastSeenNews by remember { mutableLongStateOf(newsPrefs.getLong("last_seen", 0L)) }
    val scope = rememberCoroutineScope()
    var coin by rememberSaveable { mutableStateOf("bitcoin") }
    var nonce by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf<ResearchRepository.DataLoad?>(null) }
    var lastRefreshDoneAt by remember { mutableLongStateOf(0L) }
    var loading by remember { mutableStateOf(true) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var paperUsd by rememberSaveable { mutableStateOf("10000") }
    var riskPct by rememberSaveable { mutableStateOf("1") }
    var feePct by rememberSaveable { mutableStateOf("0.1") }
    var slipPct by rememberSaveable { mutableStateOf("0.1") }
    var simulation by remember { mutableStateOf<SimulationResult?>(null) }
    var calculating by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiAnswer by remember { mutableStateOf<String?>(null) }
    var approvedAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(coin, nonce) {
        loading = true
        loaded = null
        simulation = null
        aiAnswer = null
        approvedAt = 0L
        loaded = ResearchRepository.load(coin)
        val topBullish = loaded?.scans?.filter { it.change24hPct > 0.0 }?.maxByOrNull { it.change24hPct }
        if (topBullish != null && coin == "bitcoin" && topBullish.coinId != "bitcoin") {
            val bullishLoad = ResearchRepository.load(topBullish.coinId)
            if (bullishLoad.market != null) {
                loaded = bullishLoad
            }
        }
        val hist = loaded?.history.orEmpty()
        if (hist.size >= 5 && simulation == null) {
            simulation = ResearchMath.simulate(hist, 0.1, 0.1)
        }
        lastRefreshDoneAt = System.currentTimeMillis()
        loading = false
    }
    val snapshot = loaded?.market
    val history = loaded?.history.orEmpty()
    val paper = paperUsd.toDoubleOrNull()
    val risk = riskPct.toDoubleOrNull()
    val fee = feePct.toDoubleOrNull()
    val slip = slipPct.toDoubleOrNull()
    val settingsValid = paper != null && paper.isFinite() && paper > 0.0 &&
        risk != null && risk.isFinite() && risk in 0.1..5.0 &&
        fee != null && fee.isFinite() && fee in 0.0..10.0 &&
        slip != null && slip.isFinite() && slip in 0.0..10.0
    val plan = if (settingsValid && snapshot != null)
        ResearchMath.plan(snapshot, history, paper, risk) else null

    fun shareReport() {
        val m = snapshot ?: return
        val p = plan ?: return
        val text = buildString {
            appendLine("EDUCATIONAL RESEARCH REPORT — NOT AN ORDER")
            appendLine("${m.name} (${m.symbol.uppercase(Locale.US)})")
            appendLine("Observed ${money(m.priceUsd)} | 24h ${pct(m.change24hPct)}")
            appendLine("Sample: ${p.historyDays} historical days")
            appendLine("Hypothetical entry ${money(p.entry)}, stop ${money(p.stop)}, target ${money(p.target)}")
            appendLine("Paper quantity ${p.paperQuantity}, paper notional ${money(p.paperNotional)}")
            appendLine("Risk/reward 1:${String.format(Locale.US, "%.1f", p.riskReward)}")
            appendLine("RSI ${String.format(Locale.US, "%.1f", p.rsi14)}; ${p.momentum}")
            simulation?.let { s ->
                appendLine("10,000 simulated 30d paths, median ${pct(s.medianNetReturnPct)},")
                appendLine("5th/95th: ${pct(s.p05NetReturnPct)} / ${pct(s.p95NetReturnPct)}")
                appendLine("Historical SMA backtest: ${s.historicalBacktest.trades} closed paper trades")
            }
            appendLine("Manual research approval: ${if (approvedAt != 0L) "YES" else "NO"}")
            appendLine("Simulation does not forecast returns. No live trades sent.")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        ctx.startActivity(Intent.createChooser(intent, "Share research report"))
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0E1015))
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("← Market", color = cyan) }
            Spacer(Modifier.weight(1f))
            Text("Research Lab", fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { nonce++ }, enabled = !loading) { Text("Refresh", color = cyan) }
        }
        Text("Live Market Data + News → Analysis → 10,000 Simulations → Risk Report",
            color = muted, fontSize = 12.sp)
        Text("Research/paper trading only. No exchange order placement.", color = Color(0xFFFFCC80), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("bitcoin" to "BTC", "ethereum" to "ETH", "solana" to "SOL", "ripple" to "XRP", "dogecoin" to "DOGE", "binancecoin" to "BNB", "cardano" to "ADA", "avalanche-2" to "AVAX", "chainlink" to "LINK", "polkadot" to "DOT", "the-open-network" to "TON", "near" to "NEAR", "sui" to "SUI", "aptos" to "APT", "litecoin" to "LTC", "bitcoin-cash" to "BCH", "uniswap" to "UNI", "cosmos" to "ATOM", "tron" to "TRX", "stellar" to "XLM").forEach { (id, label) ->
                FilterChip(selected = coin == id, onClick = { coin = id },
                    label = { Text(label, fontSize = 10.sp) },
                    modifier = Modifier.weight(1f))
            }
        }
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        loaded?.errors?.forEach { Text(it, color = Color(0xFFFFB4AB), fontSize = 12.sp) }
        snapshot?.let { market ->
            ResearchPanel {
                Text("${market.name} • ${market.symbol.uppercase(Locale.US)}", fontWeight = FontWeight.Bold)
                Text(money(market.priceUsd), fontWeight = FontWeight.Bold, fontSize = 25.sp)
                Text("24h ${pct(market.change24hPct)}  |  Volume ${money(market.volume24hUsd)}",
                    fontSize = 12.sp, color = muted)
                Text("Updated ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(market.fetchedAtMs))}",
                    fontSize = 11.sp, color = muted)
                if (history.size >= 2) HistoryGraph(history)
            }
        }
        Text("RESEARCH MODULES - DEVICE STATUS",
            fontWeight = FontWeight.Bold, fontSize = 12.sp, color = cyan)
        if (loaded != null) {
            val scansCount = loaded?.scans?.size ?: 0
            val newsCount = loaded?.news?.size ?: 0
            val dailyCount = history.size
            ResearchPanel {
                Text("Last data refresh: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastRefreshDoneAt))}",
                    fontSize = 12.sp, color = muted)
                KeyValue("Market Scanner",
                    if (scansCount >= 15) "$scansCount/20 BULLISH SCANNER LIVE"
                    else if (scansCount > 0) "$scansCount/5 COINS (PARTIAL)"
                    else "UNAVAILABLE")
                KeyValue("News Tracker",
                    if (newsCount > 0) "DATA RECEIVED ($newsCount headlines)"
                    else "UNAVAILABLE")
                KeyValue("Historical Feed",
                    if (dailyCount >= 30) "READY ($dailyCount daily closes)"
                    else "INSUFFICIENT DATA")
                KeyValue("Entry / Stop / Target / Size",
                    if (plan != null) "CALCULATED" else "NOT READY")
                KeyValue("VPS AI", when {
                    aiAnswer == null -> "NOT TESTED"
                    (aiAnswer?.startsWith("VPS AI unavailable") == true) ->
                        "UNAVAILABLE / SIGN-IN REQUIRED"
                    else -> "RESPONSE RECEIVED"
                })
                KeyValue("Time Machine",
                    if (simulation == null) "NOT RUN"
                    else "${simulation?.paths ?: 0} PATHS COMPUTED")
                Text("These are research checks, not exchange or order-fill verification.",
                    fontSize = 11.sp, color = Color(0xFFFFCC80))
            }
        }
        Text("8 RESEARCH MODULES",
            fontWeight = FontWeight.Bold, fontSize = 12.sp, color = cyan)
        paperColors.forEachIndexed { index, title ->
            ResearchPanel {
                Row(modifier = Modifier.fillMaxWidth().clickable {
                    selected = if (selected == index + 1) 0 else index + 1
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", fontWeight = FontWeight.Bold, color = cyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.SemiBold)
                        Text(descriptions[index], fontSize = 11.sp, color = muted)
                    }
                    Text(if (selected == index + 1) "−" else "+", fontSize = 22.sp)
                }
                if (selected == index + 1) {
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    when (index + 1) {
                        1 -> {
                            if (loaded?.scans.isNullOrEmpty()) Text("Live scanner unavailable", color = muted)
                            loaded?.scans?.forEach { c ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    val trendTag = when {
                                        c.change24hPct >= 3.0 -> "STRONG BULLISH [BUY]"
                                        c.change24hPct > 0.0 -> "BULLISH [BUY]"
                                        c.change24hPct <= -3.0 -> "STRONG BEARISH [AVOID]"
                                        else -> "BEARISH [WAIT]"
                                    }
                                    Text("${c.symbol.uppercase(Locale.US)}: ${money(c.priceUsd)} ($trendTag)", fontSize = 11.sp)
                                    Text(pct(c.change24hPct), fontSize = 12.sp,
                                        color = if (c.change24hPct >= 0) Color(0xFF81C784) else Color(0xFFFF8A80))
                                }
                            }
                            Text("Source: CoinGecko, refreshed on demand; not exchange tick data.", fontSize = 11.sp, color = muted)
                        }
                        2 -> {
                            val recentCount = loaded?.news?.count { it.epochSeconds > lastSeenNews } ?: 0
                            if (recentCount > 0 && lastSeenNews > 0L) {
                                Text("$recentCount headlines new since last review", color = cyan)
                            }
                            OutlinedButton(onClick = {
                                val latest = loaded?.news?.maxOfOrNull { it.epochSeconds } ?: 0L
                                if (latest > lastSeenNews) {
                                    lastSeenNews = latest
                                    newsPrefs.edit().putLong("last_seen", latest).apply()
                                }
                            }, enabled = !loaded?.news.isNullOrEmpty()) { Text("Mark news as reviewed") }
                            if (loaded?.news.isNullOrEmpty()) Text("Latest headlines unavailable", color = muted)
                            loaded?.news?.take(12)?.forEach { item ->
                                Column(Modifier.fillMaxWidth().clickable {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)))
                                }.padding(vertical = 7.dp)) {
                                    Text(item.title, color = cyan, fontSize = 13.sp)
                                    Text("${item.source} • ${DateFormat.getDateInstance().format(Date(item.epochSeconds * 1000L))}",
                                        color = muted, fontSize = 11.sp)
                                }
                            }
                            Text("New-headline count refreshes when you open/refresh this screen; no background push notifications.", fontSize = 11.sp, color = muted)
                        }
                        3 -> {
                            if (plan != null) {
                                KeyValue("Historical RSI (14)", String.format(Locale.US, "%.1f", plan.rsi14))
                                KeyValue("7-day average", money(plan.sma7))
                                KeyValue("21-day average", money(plan.sma21))
                                KeyValue("Observed 24h move", pct(snapshot?.change24hPct ?: 0.0))
                                Text(plan.momentum, color = cyan, fontSize = 12.sp)
                            } else Text("30+ days of market history required", color = muted)
                        }
                        4 -> if (plan != null) {
                            KeyValue("Illustrative entry", money(plan.entry))
                            KeyValue("Illustrative stop", money(plan.stop))
                            KeyValue("Daily return volatility", pct(plan.dailyVolatilityPct))
                            KeyValue("Paper position downside", money(plan.hypotheticalLossUsd))
                            Text("Volatility-based hypothetical level, not a live stop order.", fontSize = 11.sp, color = muted)
                        } else Text("Enter valid paper assumptions and load history", color = muted)
                        5 -> if (plan != null) {
                            KeyValue("Illustrative target", money(plan.target))
                            KeyValue("Illustrative reward", money(plan.hypotheticalProfitUsd))
                            KeyValue("Reward/risk", "${String.format(Locale.US, "%.1f", plan.riskReward)} : 1")
                        } else Text("Historical data needed", color = muted)
                        6 -> {
                            SettingsInputs(paperUsd, { paperUsd = it; approvedAt = 0L }, riskPct, { riskPct = it; approvedAt = 0L },
                                feePct, { feePct = it; simulation = null; approvedAt = 0L }, slipPct, { slipPct = it; simulation = null; approvedAt = 0L })
                            if (!settingsValid) Text("Enter positive capital, 0.1–5% paper risk, fees/slippage 0–10%.",
                                color = Color(0xFFFFB4AB), fontSize = 12.sp)
                            if (plan != null) {
                                KeyValue("Paper-only quantity", String.format(Locale.US, "%.8f ${snapshot?.symbol.orEmpty().uppercase(Locale.US)}", plan.paperQuantity))
                                KeyValue("Illustrative notional", money(plan.paperNotional))
                                KeyValue("Illustrative loss to stop", money(plan.hypotheticalLossUsd))
                            }
                        }
                        7 -> {
                            if (plan != null) {
                                Text("Historical research summary", fontWeight = FontWeight.Bold)
                                Text(plan.momentum)
                                KeyValue("Scenario entry / stop / target", "${money(plan.entry)} / ${money(plan.stop)} / ${money(plan.target)}")
                                KeyValue("Paper quantity", String.format(Locale.US, "%.8f", plan.paperQuantity))
                                Text("Data points: ${history.size}. Headlines: ${loaded?.news?.size ?: 0}.", fontSize = 11.sp, color = muted)
                                Button(onClick = {
                                    scope.launch {
                                        aiBusy = true
                                        val recent = loaded?.news?.take(3)?.joinToString("; ") { it.title }.orEmpty()
                                        val prompt = """
                                            Provide only educational market analysis; do not place or authorize orders.
                                            Use supplied data only, state uncertainty. No invented metrics.
                                            ${snapshot?.name} USD price=${plan.entry}; 24h change=${snapshot?.change24hPct}%.
                                            RSI14=${plan.rsi14}; SMA7=${plan.sma7}; SMA21=${plan.sma21}.
                                            Daily volatility=${plan.dailyVolatilityPct}%; illustrative stop=${plan.stop} target=${plan.target}.
                                            Recent headlines: $recent
                                            Summarize risk factors and data limitations in 120 words.
                                        """.trimIndent().take(2000)
                                        val result = runCatching { tenantAiAnalyze(ctx, prompt) }.getOrNull()
                                        aiAnswer = result ?: "VPS AI unavailable. Sign in to your customer session and ensure the AI analysis service is active. No result was fabricated."
                                        aiBusy = false
                                    }
                                }, enabled = !aiBusy) {
                                    Text(if (aiBusy) "Analyzing..." else "Run authenticated VPS AI analysis")
                                }
                                aiAnswer?.let { Text(it, fontSize = 13.sp, color = cyan) }
                                Text("VPS AI access is conditional on its existing session and enablement controls.",
                                    color = muted, fontSize = 11.sp)
                                Button(onClick = { approvedAt = System.currentTimeMillis() }) {
                                    Text("Approve research report (not trade)")
                                }
                                Text(if (approvedAt == 0L) "Manual review pending" else "Research reviewed/approved locally",
                                    color = if (approvedAt == 0L) muted else Color(0xFF81C784), fontSize = 12.sp)
                                OutlinedButton(onClick = { shareReport() }) { Text("Share report") }
                            } else Text("Load data to generate a research report", color = muted)
                        }
                        8 -> {
                            SettingsInputs(paperUsd, { paperUsd = it; approvedAt = 0L }, riskPct, { riskPct = it; approvedAt = 0L },
                                feePct, { feePct = it; simulation = null; approvedAt = 0L }, slipPct, { slipPct = it; simulation = null; approvedAt = 0L })
                            Button(onClick = {
                                if (settingsValid) scope.launch {
                                    calculating = true
                                    simulation = withContext(Dispatchers.Default) {
                                        ResearchMath.simulate(history, fee, slip)
                                    }
                                    calculating = false
                                }
                            }, enabled = !calculating && settingsValid && history.size >= 30) {
                                Text(if (calculating) "Calculating..." else "Run 10,000 simulations")
                            }
                            simulation?.let { s ->
                                KeyValue("Simulated paths × days", "${s.paths} × ${s.horizonDays}")
                                KeyValue("Median 30-day return (net)", pct(s.medianNetReturnPct))
                                KeyValue("5th–95th percentile", "${pct(s.p05NetReturnPct)} to ${pct(s.p95NetReturnPct)}")
                                KeyValue("Positive simulated outcomes", pct(s.positivePct))
                                KeyValue("Median max drawdown", pct(s.medianMaxDrawdownPct))
                                HorizontalDivider()
                                Text("Historical 7/21 SMA crossover paper backtest", fontWeight = FontWeight.Bold)
                                KeyValue("Closed paper trades", "${s.historicalBacktest.trades}")
                                KeyValue("Historical win rate", if (s.historicalBacktest.trades == 0) "N/A" else pct(s.historicalBacktest.observedWinRatePct))
                                KeyValue("Net historical return", pct(s.historicalBacktest.netReturnPct))
                                KeyValue("Historical max drawdown", pct(s.historicalBacktest.maxDrawdownPct))
                            }
                            Text("Bootstrap resamples historical daily returns; fees + slippage included. Simulations are not predictions. The short sample cannot establish strategy reliability.",
                                fontSize = 11.sp, color = muted)
                        }
                    }
                }
            }
        }
        Text("Data: CoinGecko market, CoinGecko/CryptoCompare history, CryptoCompare news. Network, API limits, and VPS login may affect availability. " +
            "The new screen cannot place BUY/SELL orders.", fontSize = 11.sp, color = muted)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ResearchPanel(content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = surface),
        border = BorderStroke(1.dp, Color(0xFF343842))) {
        Column(Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top) {
        Text(key, fontSize = 12.sp, color = muted, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, fontWeight = FontWeight.Medium, fontSize = 12.sp,
            modifier = Modifier.weight(1.2f))
    }
}

@Composable
private fun SettingsInputs(
    capital: String, onCapital: (String) -> Unit,
    risk: String, onRisk: (String) -> Unit,
    fee: String, onFee: (String) -> Unit,
    slip: String, onSlip: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(capital, onCapital, Modifier.weight(1f), label = { Text("Paper $", fontSize = 11.sp) },
            singleLine = true)
        OutlinedTextField(risk, onRisk, Modifier.weight(1f), label = { Text("Risk %", fontSize = 11.sp) },
            singleLine = true)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(fee, onFee, Modifier.weight(1f), label = { Text("Fee % / side", fontSize = 11.sp) },
            singleLine = true)
        OutlinedTextField(slip, onSlip, Modifier.weight(1f), label = { Text("Slip % / side", fontSize = 11.sp) },
            singleLine = true)
    }
}

@Composable
private fun HistoryGraph(history: List<HistoryPoint>) {
    val prices = remember(history) { history.map { it.priceUsd }.filter { it.isFinite() && it > 0.0 } }
    if (prices.size < 2) return
    val low = prices.minOrNull() ?: return
    val high = prices.maxOrNull() ?: return
    Canvas(Modifier.fillMaxWidth().height(100.dp)) {
        val spread = (high - low).coerceAtLeast(0.00000001)
        val curve = Path()
        prices.forEachIndexed { i, price ->
            val x = size.width * i / (prices.size - 1)
            val y = size.height - (price - low).toFloat() / spread.toFloat() * size.height
            if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
        }
        drawPath(curve, cyan, style = Stroke(width = 2.5.dp.toPx()))
    }
    Text("Historical daily close (up to 180 days), not intraday candles", fontSize = 11.sp, color = muted)
}
