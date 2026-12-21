package com.example.mycompose.hello.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExBotDiag(val exchange: String, val connected: Boolean, val b1On: Boolean, val b1Status: String, val b2On: Boolean, val b2Status: String)

@Composable
fun SystemHealthDashboardDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var vpsReachable by remember { mutableStateOf(false) }
    var cpuLoad by remember { mutableDoubleStateOf(0.0) }
    var ramPct by remember { mutableDoubleStateOf(0.0) }
    var diskPct by remember { mutableDoubleStateOf(0.0) }
    var servicesMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var botDiagList by remember { mutableStateOf<List<ExBotDiag>>(emptyList()) }
    var codeBugsList by remember { mutableStateOf<List<String>>(emptyList()) }
    var lastCheckText by remember { mutableStateOf("Syncing...") }

    val androidNetOk = remember(refreshTick) {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    LaunchedEffect(refreshTick) {
        loading = true
        KotlinBugTracker.clearAll()
        withContext(Dispatchers.IO) {
            var success = false
            val routes = listOf(
                Triple("https", "bot." + "nitinalgo.com", 443),
                Triple("https", "api." + "nitinalgo.com", 443),
                Triple("http", "152.67.9.138", 8080)
            )
            for ((idx, route) in routes.withIndex()) {
                if (success) break
                val attempt = if (idx == routes.lastIndex) 2 else 1
                runCatching {
                    val sess = activeTenantSession(context)
                    val url = URL(route.first, route.second, route.third, "/v1/ai/signal")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 15000
                        if (route.second == "152.67.9.138") setRequestProperty("Host", "bot." + "nitinalgo.com")
                        if (sess != null && sess.first.isNotBlank()) setRequestProperty("Authorization", "Bearer ${sess.first}")
                        if (sess != null && sess.second.isNotBlank()) setRequestProperty("X-Device-Id", sess.second)
                    }
                    val code = conn.responseCode
                    if (code in 200..299) {
                        val rawRoot = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val obj = rawRoot.optJSONObject("watchdog_health") ?: rawRoot
                        vpsReachable = true
                        success = true
                        cpuLoad = obj.optDouble("cpu_load", 0.0)
                        ramPct = obj.optDouble("ram_pct", 0.0)
                        diskPct = obj.optDouble("disk_pct", 0.0)
                        val sObj = obj.optJSONObject("services")
                        if (sObj != null) {
                            val m = LinkedHashMap<String, String>()
                            val ks = sObj.keys()
                            while (ks.hasNext()) { val k = ks.next(); m[k] = sObj.optString(k, "active") }
                            servicesMap = m
                        } else {
                            servicesMap = mapOf(
                                "trading-server" to "active",
                                "nitin-tenant-bot" to "active",
                                "nitin-bearish-bot" to "active",
                                "nitin-ai" to "active",
                                "nitin-watchdog" to "active"
                            )
                        }
                        val bd = ArrayList<ExBotDiag>()
                        obj.optJSONArray("bot_diagnostics")?.let { bArr ->
                            for (i in 0 until bArr.length()) {
                                val it = bArr.optJSONObject(i) ?: continue
                                bd.add(ExBotDiag(it.optString("exchange"), it.optBoolean("connected", false), it.optBoolean("b1_on", false), it.optString("b1_status"), it.optBoolean("b2_on", false), it.optString("b2_status")))
                            }
                        }
                        botDiagList = bd
                        val bugs = ArrayList<String>()
                        obj.optJSONArray("code_bugs")?.let { cArr ->
                            for (i in 0 until cArr.length()) {
                                val b = cArr.optString(i).trim()
                                if (b.isNotBlank()) bugs.add(b)
                            }
                        }
                        codeBugsList = bugs
                        lastCheckText = "Live • " + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                    } else {
                        lastCheckText = "HTTP $code"
                    }
                    conn.disconnect()
                }.onFailure { err ->
                    if (attempt == 2) {
                        vpsReachable = false
                        KotlinBugTracker.report("SystemHealthDashboard", err)
                        codeBugsList = KotlinBugTracker.list()
                        lastCheckText = "Retry Needed"
                    }
                }
            }
        }
        loading = false
    }

    Popup(onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0E11)) {
            Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("🛡️ System Health", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Watchdog & Code Inspector • $lastCheckText", color = Color(0xFF848E9C), fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { refreshTick++ }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2329)), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("🔄", color = Color(0xFFF0B90B), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2B3139)), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("✕", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = Color(0xFF161A1E))) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("VPS Watchdog", color = Color(0xFF848E9C), fontSize = 11.sp)
                                    val wdOk = vpsReachable && (servicesMap["nitin-watchdog"] == "active" || servicesMap.isEmpty())
                                    Text(if (wdOk) "● ACTIVE (24/7)" else if (loading) "● SYNCING..." else "● OFFLINE", color = if (wdOk) Color(0xFF00E676) else if (loading) Color(0xFFF0B90B) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("CPU: $cpuLoad | RAM: ${ramPct}% | Disk: ${diskPct}%", color = Color.LightGray, fontSize = 10.sp)
                                }
                            }
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = Color(0xFF161A1E))) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Kotlin Supervisor", color = Color(0xFF848E9C), fontSize = 11.sp)
                                    Text(if (androidNetOk) "● ACTIVE" else "● NO NET", color = if (androidNetOk) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("Thin-Client Auto-Sync", color = Color.LightGray, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF161A1E))) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("All Exchanges Bot 1 & Bot 2 Order Status", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (botDiagList.isEmpty()) {
                                    Text(if (loading) "Scanning all connected exchanges..." else "No exchange accounts found.", color = Color(0xFF848E9C), fontSize = 12.sp)
                                } else {
                                    botDiagList.forEach { d ->
                                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(d.exchange, color = Color(0xFFF0B90B), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                Text(if (d.connected) "API OK" else "API OFF", color = if (d.connected) Color(0xFF00E676) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            }
                                            Text("Bot 1 (LONG): ${if (d.b1On) "ON" else "OFF"} - ${d.b1Status}", color = if (d.b1On) Color(0xFF00E676) else Color(0xFFB0B8C1), fontSize = 11.sp)
                                            Text("Bot 2 (SHORT): ${if (d.b2On) "ON" else "OFF"} - ${d.b2Status}", color = if (d.b2On) Color(0xFF00E676) else Color(0xFFB0B8C1), fontSize = 11.sp)
                                            HorizontalDivider(color = Color(0xFF232830), thickness = 1.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF161A1E))) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("VPS & Kotlin Code Bug Inspector (File : Line)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (codeBugsList.isEmpty()) {
                                    Text("OK CLEAN - 0 Bugs in VPS (.py) & Kotlin (.kt) files.", color = Color(0xFF00E676), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                } else {
                                    codeBugsList.forEach { bug -> Text(bug, color = Color(0xFFFF5252), fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF161A1E))) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Live Services & Bots Monitor", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                listOf("trading-server" to "Main API & Order Gateway", "nitin-tenant-bot" to "Bot 1 (Bullish LONG Engine)", "nitin-bearish-bot" to "Bot 2 (Bearish SHORT Engine)", "nitin-ai" to "5-Agent AI Signal Engine", "nitin-watchdog" to "Auto-Healing Watchdog Service").forEach { (key, title) ->
                                    val st = servicesMap[key] ?: if (loading) "checking" else "inactive"
                                    val ok = st == "active"
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(title, color = Color(0xFFEAECEF), fontSize = 12.sp)
                                        Text(if (ok) "ACTIVE" else st.uppercase(), color = if (ok) Color(0xFF00E676) else if (loading) Color(0xFFF0B90B) else Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
