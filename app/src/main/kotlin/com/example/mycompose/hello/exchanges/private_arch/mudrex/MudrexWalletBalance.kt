package com.example.mycompose.hello.exchanges.private_arch.mudrex

import java.util.concurrent.ConcurrentHashMap

object MudrexWalletBalance {
    const val EXCHANGE_ID = "mudrex"
    private val balances = ConcurrentHashMap<String, Double>()

    fun updateAsset(asset: String, amount: Double) { balances[asset.uppercase()] = amount }
    fun snapshot(): Map<String, Double> = balances.toMap()
}
