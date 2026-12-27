package com.example.mycompose.hello.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mycompose.hello.viewmodel.TradingViewModel

@Composable
fun ScreenshotPipelineStatusCard(viewModel: TradingViewModel) {
    val pipelineState by viewModel.pipeline.collectAsState()

    Card(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1116)),
        border = BorderStroke(1.dp, Color(0xFF222A35))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "AUTOMATED MULTI-LAYER PIPELINE TRACE",
                color = Color(0xFFFF8A1E),
                fontSize = 10.sp,
                letterSpacing = 2.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("📡 Layer 1 (Live Data): ${pipelineState.candleStatus}", color = Color.White, fontSize = 12.sp)
                Text("🧠 Layer 2 (AI Cloud Analysis): ${pipelineState.indicatorStatus}", color = Color.LightGray, fontSize = 12.sp)
                Text("⚡ Signal Engine State: ${pipelineState.signal} (${pipelineState.confidence}%)", color = Color(0xFFFFEA00), fontSize = 12.sp)
            }
        }
    }
}
