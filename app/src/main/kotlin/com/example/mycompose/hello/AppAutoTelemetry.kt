package com.example.mycompose.hello

import android.content.Context

object AppAutoTelemetry {
    fun install(context: Context) {}
    fun recordNonFatal(tag: String, message: String) {}
}
