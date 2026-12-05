package com.example.mycompose.hello

import android.util.Log
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object AppAutoTelemetry {
    private var installed = false

    fun reportNonFatal(tag: String, detail: String) {
        Thread {
            try {
                val url = URL("https://api.nitinalgo.com/v1/app/crash-report")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4000
                    readTimeout = 4000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val clean = detail.take(2000).replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                val body = "{\"thread\":\"NON_FATAL:$tag\",\"stacktrace\":\"$clean\"}"
                OutputStreamWriter(conn.outputStream).use { it.write(body) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {}
        }.start()
    }

    fun install() {
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = Log.getStackTraceString(throwable).take(2500)
                Thread {
                    try {
                        val url = URL("https://api.nitinalgo.com/v1/app/crash-report")
                        val conn = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 4000
                            readTimeout = 4000
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                        }
                        val escaped = trace.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                        val body = """{"thread":"${thread.name}","stacktrace":"$escaped"}"""
                        OutputStreamWriter(conn.outputStream).use { it.write(body) }
                        conn.responseCode
                        conn.disconnect()
                    } catch (_: Exception) {}
                }.start()
                Thread.sleep(400)
            } catch (_: Exception) {}
            prev?.uncaughtException(thread, throwable)
        }
    }
}
