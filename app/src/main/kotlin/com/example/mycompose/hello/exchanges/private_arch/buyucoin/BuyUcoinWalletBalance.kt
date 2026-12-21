package com.example.mycompose.hello.exchanges.private_arch.buyucoin

import java.util.concurrent.ConcurrentHashMap

object BuyUcoinWalletBalance {
    const val EXCHANGE_ID = "buyucoin"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
