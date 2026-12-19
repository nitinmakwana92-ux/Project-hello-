package com.example.mycompose.hello.audit

import java.io.PushbackReader
import java.io.Reader
import java.math.BigDecimal
import java.util.Locale

/**
 * Read-only CSV format inspector. Accepts HELLO's canonical export headers
 * and legacy aliases. Valid CSV syntax does not prove exchange authenticity.
 */
object DeltaCsvOfflineInspector {
    data class Summary(
        val rows: Int,
        val buyRows: Int,
        val sellRows: Int,
        val finalStateRows: Int,
        val nonFinalStateRows: Int
    )

    class InputError(message: String) : IllegalArgumentException(message)

    fun inspect(input: Reader, maxRows: Int = 100_000, maxCharacters: Int = 25_000_000): Summary {
        require(maxRows in 1..100_000 && maxCharacters in 1..25_000_000)
        val reader = CsvRows(input, maxCharacters)
        val header = reader.nextRow() ?: throw InputError("Empty CSV")
        val names = header.map { it.trim().removePrefix("\uFEFF").lowercase(Locale.US) }
        if (names.distinct().size != names.size) throw InputError("Duplicate CSV headers")

        fun requiredIndex(vararg aliases: String): Int {
            for (alias in aliases) {
                val index = names.indexOf(alias)
                if (index >= 0) return index
            }
            throw InputError("Required CSV column missing: ${aliases.joinToString("/")}")
        }

        val orderIndex = requiredIndex("order_id", "exchangeorderid")
        val sideIndex = requiredIndex("side")
        val qtyIndex = requiredIndex("filled_size", "quantity")
        val priceIndex = requiredIndex("avg_price", "price")
        val stateIndex = names.indexOf("status")
        var rows = 0
        var buys = 0
        var sells = 0
        var finalRows = 0
        var nonFinalRows = 0
        val finalStatuses = setOf("FILLED", "FULLY_FILLED", "CLOSED", "COMPLETED", "EXECUTED", "DONE")

        while (true) {
            val record = reader.nextRow() ?: break
            if (record.size != names.size) throw InputError("CSV column-count mismatch")
            rows++
            if (rows > maxRows) throw InputError("CSV too many rows")
            if (record[orderIndex].isBlank()) throw InputError("Missing order ID")
            when (record[sideIndex].trim().uppercase(Locale.US)) {
                "BUY" -> buys++
                "SELL" -> sells++
                else -> throw InputError("Unsupported order side")
            }
            for (i in listOf(qtyIndex, priceIndex)) {
                val number = try { BigDecimal(record[i].trim()) }
                catch (_: NumberFormatException) { throw InputError("Invalid numeric field") }
                if (number <= BigDecimal.ZERO) throw InputError("Nonpositive amount or price")
            }
            if (stateIndex >= 0) {
                if (record[stateIndex].trim().uppercase(Locale.US) in finalStatuses) finalRows++
                else nonFinalRows++
            }
        }
        return Summary(rows, buys, sells, finalRows, nonFinalRows)
    }

    private class CsvRows(input: Reader, private val limit: Int) {
        private val r = PushbackReader(input, 2)
        private var count = 0
        private var done = false
        private fun nextChar(): Int {
            val x = r.read()
            if (x >= 0) {
                count++
                if (count > limit) throw InputError("CSV character limit exceeded")
            }
            return x
        }
        private fun pushback(c: Int) { if (c >= 0) r.unread(c) }
        fun nextRow(): List<String>? {
            if (done) return null
            val fields = ArrayList<String>()
            val field = StringBuilder()
            var quoted = false
            var afterQuote = false
            var any = false
            while (true) {
                val n = nextChar()
                if (n < 0) {
                    done = true
                    if (quoted) throw InputError("Unclosed CSV quoted field")
                    if (!any && fields.isEmpty() && field.isEmpty()) return null
                    fields.add(field.toString())
                    return fields
                }
                val c = n.toChar()
                any = true
                if (quoted) {
                    if (c == '\"') {
                        val peek = nextChar()
                        if (peek == '\"'.code) field.append('\"')
                        else { pushback(peek); quoted = false; afterQuote = true }
                    } else field.append(c)
                    continue
                }
                when (c) {
                    ',' -> { fields.add(field.toString()); field.clear(); afterQuote = false }
                    '\r', '\n' -> {
                        if (c == '\r') { val peek = nextChar(); if (peek != '\n'.code) pushback(peek) }
                        fields.add(field.toString())
                        return fields
                    }
                    '\"' -> {
                        if (field.isNotEmpty() || afterQuote) throw InputError("Invalid CSV quote")
                        quoted = true
                    }
                    else -> {
                        if (afterQuote) throw InputError("Unexpected text after CSV quote")
                        field.append(c)
                    }
                }
                if (fields.size > 100) throw InputError("CSV too many fields")
            }
        }
    }
}
