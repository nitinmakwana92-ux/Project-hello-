package com.example.mycompose.hello.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.mycompose.hello.audit.DeltaCsvOfflineInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Offline-only CSV audit screen. Never accesses exchange accounts or trading gateways. */
@Composable
fun DeltaCsvAuditScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Select a private local CSV to inspect its format and totals.") }
    var summary by remember { mutableStateOf<DeltaCsvOfflineInspector.Summary?>(null) }
    BackHandler { onClose() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            summary = null
            message = "Inspecting local CSV..."
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val stream = context.contentResolver.openInputStream(uri)
                            ?: throw DeltaCsvOfflineInspector.InputError("Unable to open selected document")
                        stream.bufferedReader(Charsets.UTF_8).use { reader ->
                            DeltaCsvOfflineInspector.inspect(reader)
                        }
                    }
                }
                busy = false
                result.fold(
                    onSuccess = { value ->
                        summary = value
                        message = "CSV format valid for this inspector. Origin and actual fills are not verified."
                    },
                    onFailure = { err ->
                        summary = null
                        message = if (err is DeltaCsvOfflineInspector.InputError) err.message.orEmpty()
                                  else "Cannot inspect CSV: unsupported format or unreadable file"
                    }
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onClose) { Text("← Market") }
        Text("Delta CSV Audit", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold)
        Text("Local file only · Read-only · No API requests · No orders")
        Text("This inspector expects: order_id, side, filled_size, avg_price; optional status. " +
            "If the official export has different columns, use the offline VPS matcher with explicit mapping.")
        Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
            Text("Select CSV from phone")
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(message)
        summary?.let { value ->
            HorizontalDivider()
            Text("Parsed rows: ${value.rows}")
            Text("BUY rows: ${value.buyRows}")
            Text("SELL rows: ${value.sellRows}")
            Text("Final-status rows: ${value.finalStateRows}")
            Text("Non-final-status rows: ${value.nonFinalStateRows}")
            Text("No private row values or order IDs are displayed.")
        }
        Text("Warning: Even a correctly formatted CSV does not independently confirm " +
            "exchange fills or open positions. Never treat local CLOSED as exchange-confirmed.")
    }
}
