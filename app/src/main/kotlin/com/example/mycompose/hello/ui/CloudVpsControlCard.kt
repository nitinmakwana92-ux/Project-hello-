package com.example.mycompose.hello.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mycompose.hello.viewmodel.CloudVpsTradingBridge
import com.example.mycompose.hello.viewmodel.TradingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Cloud VPS remote-control card.
 *
 * Build fix:
 * - Does not require new methods to exist in TradingViewModel.
 * - Uses the existing CloudVpsTradingBridge API directly.
 * - Existing BUY/SELL/AI/exchange code is untouched.
 */
@Composable
fun CloudVpsControlCard(viewModel: TradingViewModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridge = remember { CloudVpsTradingBridge(context) }

    var url by remember { mutableStateOf(bridge.configuredUrl()) }
    var token by remember { mutableStateOf("") }
    var cloudOn by remember { mutableStateOf(bridge.isEnabled()) }
    var status by remember { mutableStateOf("Cloud control ready") }
    var vpsReachable by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(cloudOn) {
        while (isActive) {
            vpsReachable = if (cloudOn && bridge.isConfigured()) bridge.health() else false
            delay(5_000L)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.5.dp, Color(0xFF7C4DFF)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = null,
                        tint = Color(0xFF7C4DFF)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("☁️ Oracle VPS Cloud", fontSize = 18.sp)
                        Text(
                            "24×7 BUY/SELL engine • mobile = remote control",
                            fontSize = 10.sp,
                            color = Color.Gray
                        )
                    }
                }

                Switch(
                    checked = cloudOn,
                    onCheckedChange = { enabled ->
                        cloudOn = enabled
                        bridge.setEnabled(enabled)
                        status = if (enabled) {
                            "🟢 Cloud Primary ON"
                        } else {
                            "⚪ Cloud Primary OFF"
                        }
                    }
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    when (vpsReachable) {
                        true -> "VPS ● CONNECTED"
                        false -> "VPS ● DISCONNECTED"
                        null -> "VPS ● CHECKING"
                    },
                    fontSize = 11.sp,
                    color = if (vpsReachable == true) Color(0xFF00E676) else Color(0xFFFFB74D)
                )
                Text(
                    if (vpsReachable == true) "APP ● STANDBY" else "APP ● BACKUP READY",
                    fontSize = 11.sp,
                    color = if (vpsReachable == true) Color.Gray else Color(0xFFFFB74D)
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
                    val cleanUrl = url.trim()
                    val cleanToken = token.trim()

                    if (!cleanUrl.startsWith("https://")) {
                        status = "❌ HTTPS URL required"
                        return@Button
                    }

                    if (cleanToken.isBlank()) {
                        status = "❌ Cloud control token required"
                        return@Button
                    }

                    runCatching {
                        bridge.saveConfig(cleanUrl, cleanToken, cloudOn)
                    }.onSuccess {
                        status = "⏳ Checking VPS..."
                        scope.launch(Dispatchers.IO) {
                            val healthy = bridge.health()
                            withContext(Dispatchers.Main) {
                                status = if (healthy) {
                                    "🟢 VPS LIVE • 24×7 cloud engine reachable"
                                } else {
                                    "⚠️ VPS saved but health check failed"
                                }
                            }
                        }
                    }.onFailure {
                        status = "❌ Cloud VPS save failed: ${it.message.orEmpty()}"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save & Connect Cloud")
            }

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
