package com.example.mycompose.hello.exchanges.private_arch.wazirx

import java.util.concurrent.ConcurrentHashMap

object WazirXWalletBalance {
    const val EXCHANGE_ID = "wazirx"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
