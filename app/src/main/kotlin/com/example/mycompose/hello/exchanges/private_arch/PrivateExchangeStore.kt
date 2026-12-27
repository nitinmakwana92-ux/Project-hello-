package com.example.mycompose.hello.exchanges.private_arch

import android.content.Context
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class ExchangePrivateSnapshot(
    val exchangeId: String,
    val bot1Enabled: Boolean = false,
    val bot2Enabled: Boolean = false,
    val profitTargetPct: Double = 2.5,
    val stopLossPct: Double = -5.0,
    val tradeAmountInr: String = "80",
    val leverage: Double = 5.0
)

object PrivateExchangeStore {
    private val cache = ConcurrentHashMap<String, ExchangePrivateSnapshot>()

    fun norm(exchange: String): String {
        val k = exchange.trim().lowercase(Locale.US).replace(" ", "")
        return if (k in setOf("deltadia", "deltaindia", "deltaexchange")) "delta" else k.ifBlank { "coindcx" }
    }

    fun get(context: Context, exchange: String): ExchangePrivateSnapshot {
        val id = norm(exchange)
        return cache.getOrPut(id) {
            val prefs = context.getSharedPreferences("nitin_private_ex_$id", Context.MODE_PRIVATE)
            ExchangePrivateSnapshot(
                exchangeId = id,
                bot1Enabled = prefs.getBoolean("bot1_on", false),
                bot2Enabled = prefs.getBoolean("bot2_on", false),
                profitTargetPct = prefs.getFloat("profit_target_pct", 2.5f).toDouble(),
                stopLossPct = -5.0,
                tradeAmountInr = prefs.getString("trade_amount_inr", "80").orEmpty(),
                leverage = if (id == "delta") 5.0 else 1.0
            )
        }
    }

    fun update(context: Context, exchange: String, transform: (ExchangePrivateSnapshot) -> ExchangePrivateSnapshot): ExchangePrivateSnapshot {
        val id = norm(exchange)
        val next = transform(get(context, id))
        cache[id] = next
        context.getSharedPreferences("nitin_private_ex_$id", Context.MODE_PRIVATE).edit()
            .putBoolean("bot1_on", next.bot1Enabled)
            .putBoolean("bot2_on", next.bot2Enabled)
            .putFloat("profit_target_pct", next.profitTargetPct.toFloat())
            .putString("trade_amount_inr", next.tradeAmountInr)
            .apply()
        return next
    }
}
