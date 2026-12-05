package com.example.mycompose.hello.Utils

import kotlin.math.abs

data class ExchangeTradeStats(
    val totalTrades: Int,
    val winningTrades: Int,
    val losingTrades: Int,
    val breakEvenTrades: Int,
    val profitPct: Double,
    val lossPct: Double,
    val totalProfit: Double,
    val totalLoss: Double,
    val profitFactor: Double,
    val avgProfit: Double,
    val realizedPnl: Double,
    val openPnl: Double
)

object MultiExchangeFixHelper {

    fun canonicalExchange(raw: String?): String {
        val k = (raw ?: "").trim().lowercase()
        return when {
            k.contains("delta") -> "delta"
            k.contains("coindcx") || k.contains("dcx") -> "coindcx"
            k.contains("binance") -> "binance"
            k.contains("bybit") -> "bybit"
            k.isBlank() -> "all"
            else -> k.replace(Regex("[^a-z0-9_-]"), "")
        }
    }

    /**
     * Prevents broken host concatenation like "nitinalgo.com/delta" across all exchanges.
     */
    fun buildSafeExchangeUrl(
        rawBaseUrlOrHost: String,
        exchangeName: String,
        path: String = "positions"
    ): String {
        val exKey = canonicalExchange(exchangeName)
        var base = rawBaseUrlOrHost.trim()
        if (base.isEmpty()) base = "https://api.nitinalgo.com"
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://$base"
        }

        // Split scheme + host + existing path
        val schemeSplit = base.split("://", limit = 2)
        val scheme = schemeSplit[0]
        val rest = schemeSplit.getOrElse(1) { "" }
        val firstSlash = rest.indexOf('/')
        var host = if (firstSlash >= 0) rest.substring(0, firstSlash) else rest
        val existingPath = if (firstSlash >= 0) rest.substring(firstSlash) else ""

        // Strip accidentally glued exchange name at end of host (e.g. nitinalgo.com/delta)
        val knownSuffixes = listOf("deltaindia", "delta", "coindcx", "binance", "bybit")
        for (suf in knownSuffixes) {
            if (host.lowercase().endsWith(suf) && host.length > suf.length) {
                val candidate = host.substring(0, host.length - suf.length)
                if (candidate.contains(".")) {
                    host = candidate
                    break
                }
            }
        }

        val cleanPath = path.trim('/')
        val prefixPath = existingPath.trim('/')
        val combinedPath = listOf(prefixPath, cleanPath).filter { it.isNotEmpty() }.joinToString("/")
        val sep = if (combinedPath.contains("?")) "&" else "?"
        return "$scheme://$host/$combinedPath${sep}exchange=$exKey"
    }

    fun calculateConsistentStats(
        closedTradePnls: List<Double>,
        openPnl: Double,
        explicitTotalTrades: Int? = null
    ): ExchangeTradeStats {
        val wins = closedTradePnls.count { it > 0.0 }
        val losses = closedTradePnls.count { it < 0.0 }
        val breakEven = closedTradePnls.count { it == 0.0 }
        val computedTotal = wins + losses + breakEven
        val totalTrades = explicitTotalTrades?.coerceAtLeast(computedTotal) ?: computedTotal

        val totalProfit = closedTradePnls.filter { it > 0.0 }.sum()
        val totalLoss = abs(closedTradePnls.filter { it < 0.0 }.sum())
        val realizedPnl = totalProfit - totalLoss

        val denom = (wins + losses).coerceAtLeast(1)
        val profitPct = if (wins + losses > 0) (wins.toDouble() / denom.toDouble()) * 100.0 else 0.0
        val lossPct = if (wins + losses > 0) (losses.toDouble() / denom.toDouble()) * 100.0 else 0.0

        val profitFactor = when {
            totalLoss > 0.0 -> totalProfit / totalLoss
            totalProfit > 0.0 -> totalProfit
            else -> 0.0
        }

        val avgProfit = if (totalTrades > 0) realizedPnl / totalTrades.toDouble() else 0.0

        return ExchangeTradeStats(
            totalTrades = totalTrades,
            winningTrades = wins,
            losingTrades = losses,
            breakEvenTrades = breakEven,
            profitPct = profitPct,
            lossPct = lossPct,
            totalProfit = totalProfit,
            totalLoss = totalLoss,
            profitFactor = profitFactor,
            avgProfit = avgProfit,
            realizedPnl = realizedPnl,
            openPnl = openPnl
        )
    }
}
