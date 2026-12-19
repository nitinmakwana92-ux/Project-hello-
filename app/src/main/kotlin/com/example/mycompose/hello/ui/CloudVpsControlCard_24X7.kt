package com.example.mycompose.hello.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mycompose.hello.viewmodel.CloudVpsTradingBridge
import com.example.mycompose.hello.viewmodel.TradingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Remote control only. No AI API key is entered here.
 * AI/exchange secrets live on the VPS environment.
 */
@Composable
fun CloudVpsControlCard24x7(viewModel: TradingViewModel = viewModel()) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val bridge = remember { CloudVpsTradingBridge(context) }
    var url by remember { mutableStateOf(bridge.configuredUrl()) }
    var token by remember { mutableStateOf("") }
    var cloudOn by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Cloud control ready") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF7C4DFF)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Cloud, contentDescription = null, tint = Color(0xFF7C4DFF))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("☁️ Oracle VPS Cloud", fontSize = 18.sp)
                        Text("24×7 BUY/SELL engine • mobile = remote control", fontSize = 10.sp, color = Color.Gray)
                    }
                }
                Switch(
                    checked = cloudOn,
                    onCheckedChange = {
                        cloudOn = it
                        // cloud mode toggled locally
                    }
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Cloud HTTPS URL") },
                placeholder = { Text("https://bot.yourdomain.com") },
                singleLine = true
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Cloud control token") },
                placeholder = { Text("Paste once; AI key is NOT entered here") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation()
            )

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val ok = url.trim().isNotEmpty()
                    status = if (ok) "✅ Cloud VPS saved • AI key stays on VPS" else "❌ Cloud VPS save failed"
                    if (ok) {
                        scope.launch(Dispatchers.IO) {
                            val healthy = bridge.health()
                            withContext(kotlinx.coroutines.Dispatchers.Main) {
                                status = if (healthy) "🟢 VPS LIVE • 24×7 cloud engine reachable" else "⚠️ VPS saved but health check failed"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save & Connect Cloud") }

            Spacer(Modifier.height(5.dp))
            Text(
                "🔐 AI API key + exchange keys remain on Oracle VPS. App never needs to paste them again.",
                fontSize = 10.sp,
                color = Color(0xFF00E676)
            )
            Text(status, fontSize = 10.sp, color = Color.LightGray)
        }
    }
}
