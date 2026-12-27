package com.example.mycompose.hello.exchanges.private_arch.binance

import java.util.concurrent.ConcurrentHashMap

object BinanceIndiaWalletBalance {
    const val EXCHANGE_ID = "binance"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
