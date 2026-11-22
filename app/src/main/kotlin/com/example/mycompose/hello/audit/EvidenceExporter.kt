package com.example.mycompose.hello.audit

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.example.mycompose.hello.database.AppDatabase
import com.example.mycompose.hello.ui.tenantVerifiedCustomerId

/**
 * Exports the current verified tenant's locally journaled order-level fill
 * reports. The app-generated fillId is synthetic, not an exchange execution ID.
 * A valid CSV does not independently authenticate exchange origin.
 */
object EvidenceExporter {
    private val header = listOf(
        "order_id", "side", "filled_size", "avg_price", "status",
        "exchange", "customer_id", "exchange_order_id", "fill_id",
        "symbol", "commission", "timestamp", "record_type"
    )

    suspend fun exportFillLedger(context: Context): String? = runCatching {
        val customerId = tenantVerifiedCustomerId(context)?.toString()
            ?: return@runCatching null
        val fills = AppDatabase.getDatabase(context)
            .exchangeFillDao()
            .getAllFills(customerId)

        val csv = buildString {
            append(header.joinToString(",") { csvField(it) })
            append('\n')
            for (fill in fills) {
                val fields = listOf(
                    fill.exchangeOrderId, fill.side, fill.quantity.toString(),
                    fill.price.toString(), "EXCHANGE_FILL_REPORTED", fill.exchange,
                    fill.customerId, fill.exchangeOrderId, fill.fillId, fill.symbol,
                    fill.commission.toString(), fill.timestamp.toString(),
                    "ORDER_AGGREGATE_SYNTHETIC_FILL_ID"
                )
                append(fields.joinToString(",") { csvField(it) })
                append('\n')
            }
        }

        if (Build.VERSION.SDK_INT < 29) return@runCatching null
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val name = "fill_ledger.csv"
        val existingId = resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=?",
            arrayOf(name),
            null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

        val uri = existingId?.let { ContentUris.withAppendedId(collection, it) }
            ?: resolver.insert(collection, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            }) ?: return@runCatching null

        resolver.openOutputStream(uri, "wt")?.use {
            it.write(csv.toByteArray(Charsets.UTF_8))
        } ?: return@runCatching null
        uri.toString()
    }.getOrNull()

    private fun csvField(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (value.any { it == ',' || it == '\"' || it == '\n' || it == '\r' }) {
            "\"$escaped\""
        } else escaped
    }
}
