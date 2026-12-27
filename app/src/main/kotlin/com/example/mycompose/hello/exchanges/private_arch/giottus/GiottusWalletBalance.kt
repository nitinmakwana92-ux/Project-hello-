package com.example.mycompose.hello.exchanges.private_arch.giottus

import java.util.concurrent.ConcurrentHashMap

object GiottusWalletBalance {
    const val EXCHANGE_ID = "giottus"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
