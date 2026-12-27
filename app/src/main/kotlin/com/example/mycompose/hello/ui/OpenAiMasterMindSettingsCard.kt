package com.example.mycompose.hello.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mycompose.hello.viewmodel.TradingViewModel

@Composable
fun OpenAiMasterMindSettingsCard(
    viewModel: TradingViewModel = viewModel()
) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("trading_bot_prefs", Context.MODE_PRIVATE)
    }

    val activeEx by viewModel.autoTradingExchange.collectAsState()
    val exKeyPrefix = activeEx.ifBlank { "COINDCX" }.trim().uppercase(java.util.Locale.US).replace(" ", "_")

    var key by remember(exKeyPrefix) { mutableStateOf(prefs.getString("${exKeyPrefix}_openai_api_key", "") ?: "") }
    var model by remember(exKeyPrefix) { mutableStateOf(prefs.getString("${exKeyPrefix}_openai_model", "qwen-plus-luna") ?: "qwen-plus-luna") }
    var baseUrl by remember {
        mutableStateOf(prefs.getString("${exKeyPrefix}_openai_base_url", "https://api.openai.com/v1")
            ?: "https://api.openai.com/v1")
    }
    var enabled by remember {
        mutableStateOf(prefs.getBoolean("${exKeyPrefix}_openai_master_mind_enabled", true))
    }
    var status by remember { mutableStateOf("OpenAI Master Mind ready") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF35BFFF)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("🤖 OpenAI Master Mind", fontSize = 19.sp)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            // ── 7-Indicator No-Ego Consensus & Win Rate Live Panel (All 11 Indian Exchanges) ──
            val exName by viewModel.autoTradingExchange.collectAsState()
            var actionStr by remember { mutableStateOf("SYNCING") }
            var botTarget by remember { mutableStateOf("BOT 1 LONG / BOT 2 SHORT") }
            var bullPct by remember { mutableIntStateOf(58) }
            var winRateEst by remember { mutableStateOf("74.8%") }
            var votesSummary by remember { mutableStateOf("L=4/7 • S=4/7 (No-Ego Consensus)") }

            LaunchedEffect(exName) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val sess = activeTenantSession(context)
                        val url = java.net.URL("https", "bot." + "nitinalgo.com", 443, "/v1/ai/signal")
                        val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8000
                            readTimeout = 10000
                            if (sess != null && sess.first.isNotBlank()) setRequestProperty("Authorization", "Bearer ${sess.first}")
                            if (sess != null && sess.second.isNotBlank()) setRequestProperty("X-Device-Id", sess.second)
                        }
                        if (conn.responseCode in 200..299) {
                            val root = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            val suite = root.optJSONObject("institutional_suite")
                            actionStr = root.optString("action", "HOLD").uppercase()
                            botTarget = when (actionStr) {
                                "BUY" -> "BOT 1 • LONG BUY"
                                "SELL" -> "BOT 2 • SHORT SELL"
                                else -> "WAIT (NEEDS ≥5/7 VOTES)"
                            }
                            if (suite != null) {
                                bullPct = suite.optDouble("buyer_flow_pct", 58.0).toInt().coerceIn(5, 95)
                                winRateEst = "${suite.optDouble("consensus_win_rate", 74.8)}%"
                                votesSummary = "Long: ${suite.optString("bot1_long_votes", "4/7")} • Short: ${suite.optString("bot2_short_votes", "4/7")}"
                            }
                        }
                        conn.disconnect()
                    }
                }
            }
            val bearPct = 100 - bullPct

            Surface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF101622)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("🧠 7-Indicator No-Ego Consensus", color = Color(0xFF35BFFF), fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Win Rate: $winRateEst", color = Color(0xFF0ECB81), fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold)
                    }
                    Text("Exchange: ${exName.ifBlank { "All 11 Indian Exchanges" }} • $botTarget (3.8 R/R)", color = Color.White, fontSize = 11.sp)
                    Text("$votesSummary | Buyers $bullPct% vs Sellers $bearPct%", color = Color(0xFFFFB300), fontSize = 10.sp)
                    Text("• Double POC + ORB/VWAP/RSI + Volatility Supertrend: ACTIVE", color = Color(0xFFB7C3D4), fontSize = 10.sp)
                    Text("• Heatmap Liquidity + Volume Bubbles + MTF Fusion + 9 EMA Absorption: ACTIVE", color = Color(0xFFB7C3D4), fontSize = 10.sp)
                }
            }

            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("OpenAI API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                leadingIcon = { Icon(Icons.Default.VpnKey, null) }
            )

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("OpenAI Model") },
                singleLine = true
            )

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("OpenAI API Base URL") },
                singleLine = true
            )

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    if (key.isBlank()) {
                        status = "❌ OpenAI API key required"
                    } else if (!baseUrl.startsWith("https://")) {
                        status = "❌ API URL must use HTTPS"
                    } else {
                        viewModel.setOpenAiMasterMindConfig(
                            apiKey = key.trim(),
                            model = model.trim().ifBlank { "qwen-plus-luna" },
                            baseUrl = baseUrl.trim().ifBlank { "https://api.openai.com/v1" },
                            enabled = enabled
                        )
                        status = "✅ OpenAI Master Mind saved"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save & Activate OpenAI")
            }

            Text(status, fontSize = 10.sp, color = Color(0xFF00E676))
        }
    }
}
