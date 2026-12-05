package com.example.mycompose.hello.ui

import com.example.mycompose.hello.viewmodel.TradingViewModel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BearishBotCard(viewModel: TradingViewModel) {
    val context = LocalContext.current
    var bearishOn by remember { mutableStateOf(false) }
    var trades by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val sess = activeTenantSession(context)
                    val token = sess?.first.orEmpty()
                    val c1 = (java.net.URL("https", "api.nitinalgo.com", "/v1/bearish/status").openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                    }
                    val on = org.json.JSONObject(c1.inputStream.bufferedReader().readText()).optBoolean("enabled", false)
                    val c2 = (java.net.URL("https", "api.nitinalgo.com", "/v1/bearish/history").openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                    }
                    val arr = org.json.JSONObject(c2.inputStream.bufferedReader().readText()).optJSONArray("trades")
                    val list = mutableListOf<String>()
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val t = arr!!.getJSONObject(i)
                        list.add(t.optString("symbol") + " " + t.optString("side") + " $" + String.format("%.2f", t.optDouble("price")) + " " + t.optString("status") + " " + t.optString("time"))
                    }
                    Pair(on, list.toList())
                }
                bearishOn = res.first
                trades = res.second
            } catch (e: Exception) { }
        }
    }
    LaunchedEffect(Unit) { refresh() }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp).fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Bearish Short Bot", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        if (bearishOn) "Running - Short Sell - Dump = Profit" else "Stopped",
                        color = if (bearishOn) Color(0xFFFF5252) else Color.Gray,
                        fontSize = 13.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = bearishOn,
                    onCheckedChange = { v ->
                        bearishOn = v
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val sess = activeTenantSession(context)
                                    val token = sess?.first.orEmpty()
                                    val conn = (java.net.URL("https", "api.nitinalgo.com", "/v1/bearish/toggle").openConnection() as java.net.HttpURLConnection).apply {
                                        requestMethod = "POST"
                                        connectTimeout = 8000
                                        readTimeout = 8000
                                        doOutput = true
                                        setRequestProperty("Content-Type", "application/json")
                                        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                                    }
                                    conn.outputStream.write(("{\"enabled\":" + v + "}").toByteArray())
                                    conn.responseCode
                                }
                            } catch (e: Exception) { }
                            refresh()
                        }
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("Bearish Trade History", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            if (trades.isEmpty()) {
                Text("No bearish trades yet", color = Color.Gray, fontSize = 11.sp)
            } else {
                trades.take(5).forEach { line ->
                    Text(line, color = Color(0xFFB8B8C2), fontSize = 11.sp)
                }
            }
        }
    }
}
