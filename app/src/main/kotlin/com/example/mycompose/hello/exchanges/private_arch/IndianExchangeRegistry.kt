package com.example.mycompose.hello.exchanges.private_arch

import java.util.Locale

object IndianExchangeRegistry {
    val ALLOWED_IDS = listOf("coindcx", "delta", "binance", "wazirx", "coinswitch", "mudrex", "zebpay", "giottus", "coinbase", "unocoin", "bitbns")
    val ALLOWED_LABELS = listOf("CoinDCX", "Delta Exchange India", "Binance India", "WazirX", "CoinSwitch", "Mudrex", "ZebPay", "Giottus", "Coinbase India", "Unocoin", "Bitbns")

    fun normalize(name: String): String {
        val k = name.trim().lowercase(Locale.US).replace(" ", "")
        return when (k) {
            "deltadia", "deltaindia", "deltaexchange" -> "delta"
            "binanceindia" -> "binance"
            "coinbaseindia" -> "coinbase"
            else -> k
        }
    }

    fun isIndianExchange(name: String): Boolean = normalize(name) in ALLOWED_IDS
}
