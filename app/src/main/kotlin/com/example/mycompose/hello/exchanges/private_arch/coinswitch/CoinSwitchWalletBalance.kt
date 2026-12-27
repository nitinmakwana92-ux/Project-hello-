package com.example.mycompose.hello.exchanges.private_arch.coinswitch

import java.util.concurrent.ConcurrentHashMap

object CoinSwitchWalletBalance {
    const val EXCHANGE_ID = "coinswitch"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
