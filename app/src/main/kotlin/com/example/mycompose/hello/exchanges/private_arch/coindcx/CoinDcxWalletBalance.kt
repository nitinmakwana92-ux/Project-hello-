package com.example.mycompose.hello.exchanges.private_arch.coindcx

import java.util.concurrent.ConcurrentHashMap

object CoinDcxWalletBalance {
    const val EXCHANGE_ID = "coindcx"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
