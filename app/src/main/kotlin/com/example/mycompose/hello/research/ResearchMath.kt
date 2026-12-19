package com.example.mycompose.hello.research

import kotlin.math.*
import kotlin.random.Random

/** Pure calculations for EDUCATIONAL paper scenarios. No exchange/order access. */
data class HistoryPoint(val epochMs: Long, val priceUsd: Double)
data class MarketSnapshot(
    val coinId: String, val name: String, val symbol: String,
    val priceUsd: Double, val change24hPct: Double,
    val volume24hUsd: Double, val high24hUsd: Double, val low24hUsd: Double,
    val fetchedAtMs: Long = System.currentTimeMillis()
)
data class ResearchNews(
    val title: String, val source: String, val url: String,
    val epochSeconds: Long
)
data class ResearchPlan(
    val entry: Double, val stop: Double, val target: Double,
    val paperQuantity: Double, val paperNotional: Double,
    val hypotheticalLossUsd: Double, val hypotheticalProfitUsd: Double,
    val riskReward: Double, val rsi14: Double,
    val sma7: Double, val sma21: Double, val dailyVolatilityPct: Double,
    val momentum: String, val historyDays: Int
)
data class BacktestResult(
    val trades: Int, val wins: Int, val netReturnPct: Double,
    val maxDrawdownPct: Double, val observedWinRatePct: Double
)
data class SimulationResult(
    val paths: Int, val horizonDays: Int,
    val medianNetReturnPct: Double, val p05NetReturnPct: Double,
    val p95NetReturnPct: Double, val positivePct: Double,
    val medianMaxDrawdownPct: Double, val historicalBacktest: BacktestResult
)

object ResearchMath {
    /** Prices must be uniformly spaced daily closing samples. */
    fun plan(snapshot: MarketSnapshot, daily: List<HistoryPoint>, paperUsd: Double,
             maxRiskPct: Double): ResearchPlan? {
        val px = daily.map { it.priceUsd }.filter { it.isFinite() && it > 0.0 }
        if (px.size < 30 || !snapshot.priceUsd.isFinite() || snapshot.priceUsd <= 0.0 ||
            !paperUsd.isFinite() || paperUsd <= 0.0 ||
            !maxRiskPct.isFinite() || maxRiskPct !in 0.1..5.0) return null
        val returns = px.zipWithNext { a, b -> b / a - 1.0 }
        val mean = returns.average()
        val std = sqrt(returns.sumOf { (it - mean).pow(2.0) } / returns.size)
        val rsi = rsi(px)
        val short = px.takeLast(7).average()
        val long = px.takeLast(21).average()
        val entry = snapshot.priceUsd
        val downside = (std * 2.0).coerceIn(0.025, 0.20)
        val stop = entry * (1.0 - downside)
        val target = entry * (1.0 + downside * 2.0)
        val distance = entry - stop
        val paperQty = min(paperUsd / entry, (paperUsd * (maxRiskPct / 100.0)) / distance)
        val label = when {
            short > long && rsi < 70.0 -> "Short-term momentum above 21-day average"
            short < long -> "Short-term momentum below 21-day average"
            else -> "Mixed / extended momentum; no timing certainty"
        }
        return ResearchPlan(entry, stop, target, paperQty, paperQty * entry,
            paperQty * distance, paperQty * (target - entry), 2.0,
            rsi, short, long, std * 100.0, label, px.size)
    }

    private fun rsi(p: List<Double>, periods: Int = 14): Double {
        if (p.size <= periods) return 50.0
        val returns = p.takeLast(periods + 1).zipWithNext { a, b -> b - a }
        val gain = returns.sumOf { max(it, 0.0) } / periods
        val loss = returns.sumOf { max(-it, 0.0) } / periods
        if (gain == 0.0 && loss == 0.0) return 50.0
        if (loss == 0.0) return 100.0
        return 100.0 - 100.0 / (1.0 + gain / loss)
    }

    /** SMA crossover: yesterday's signal is executed at today's close to avoid lookahead. */
    fun backtest(daily: List<HistoryPoint>, feePct: Double, slipPct: Double): BacktestResult {
        val prices = daily.map { it.priceUsd }.filter { it.isFinite() && it > 0.0 }
        if (prices.size < 30) return BacktestResult(0, 0, 0.0, 0.0, 0.0)
        val fee = (feePct / 100.0).coerceIn(0.0, 0.1)
        val slip = (slipPct / 100.0).coerceIn(0.0, 0.1)
        var cash = 10_000.0
        var quantity = 0.0
        var invested = 0.0
        var wins = 0
        var trades = 0
        var peak = cash
        var maxDd = 0.0
        for (i in 21 until prices.size) {
            val fast = prices.subList(i - 7, i).average()
            val slow = prices.subList(i - 21, i).average()
            if (fast > slow && quantity == 0.0) {
                invested = cash
                quantity = cash / (prices[i] * (1.0 + slip) * (1.0 + fee))
                cash = 0.0
            } else if (fast < slow && quantity > 0.0) {
                cash = quantity * prices[i] * (1.0 - slip) * (1.0 - fee)
                if (cash > invested) wins++
                trades++
                quantity = 0.0
            }
            val equity = cash + quantity * prices[i] * (1.0 - slip) * (1.0 - fee)
            peak = max(peak, equity)
            maxDd = max(maxDd, (peak - equity) / peak * 100.0)
        }
        if (quantity > 0.0) {
            cash = quantity * prices.last() * (1.0 - slip) * (1.0 - fee)
            if (cash > invested) wins++
            trades++
        }
        return BacktestResult(trades, wins, (cash / 10_000.0 - 1.0) * 100.0,
            maxDd, if (trades > 0) wins * 100.0 / trades else 0.0)
    }

    /** Exactly 10,000 reproducible bootstrap paths, each 30 days long. */
    fun simulate(daily: List<HistoryPoint>, feePct: Double, slipPct: Double,
                 paths: Int = 10_000, horizon: Int = 30): SimulationResult? {
        val prices = daily.map { it.priceUsd }.filter { it.isFinite() && it > 0.0 }
        if (prices.size < 30 || paths !in 1..10_000 || horizon !in 1..365) return null
        val returns = prices.zipWithNext { a, b -> b / a - 1.0 }
        val oneWayCost = ((feePct + slipPct) / 100.0).coerceIn(0.0, 0.2)
        val rng = Random(20261104)
        val results = DoubleArray(paths)
        val drawdowns = DoubleArray(paths)
        var positive = 0
        for (k in 0 until paths) {
            var wealth = 1.0 - oneWayCost
            var peak = wealth
            var dd = 0.0
            for (step in 0 until horizon) {
                wealth *= 1.0 + returns[rng.nextInt(returns.size)]
                peak = max(peak, wealth)
                dd = max(dd, (peak - wealth) / peak * 100.0)
            }
            wealth *= 1.0 - oneWayCost
            results[k] = (wealth - 1.0) * 100.0
            drawdowns[k] = dd
            if (wealth > 1.0) positive++
        }
        results.sort()
        drawdowns.sort()
        fun percentile(a: DoubleArray, p: Double) = a[((a.size - 1) * p).roundToInt()]
        return SimulationResult(paths, horizon,
            percentile(results, 0.50), percentile(results, 0.05),
            percentile(results, 0.95), positive.toDouble() / paths * 100.0,
            percentile(drawdowns, 0.50), backtest(daily, feePct, slipPct))
    }
}
