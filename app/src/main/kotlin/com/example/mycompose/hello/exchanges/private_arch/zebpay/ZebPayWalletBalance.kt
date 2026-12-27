package com.example.mycompose.hello.exchanges.private_arch.zebpay

import java.util.concurrent.ConcurrentHashMap

object ZebPayWalletBalance {
    const val EXCHANGE_ID = "zebpay"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
