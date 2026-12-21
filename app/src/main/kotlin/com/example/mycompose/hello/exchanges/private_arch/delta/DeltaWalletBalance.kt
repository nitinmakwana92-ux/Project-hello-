package com.example.mycompose.hello.exchanges.private_arch.delta

import java.util.concurrent.ConcurrentHashMap

object DeltaWalletBalance {
    const val EXCHANGE_ID = "delta"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
