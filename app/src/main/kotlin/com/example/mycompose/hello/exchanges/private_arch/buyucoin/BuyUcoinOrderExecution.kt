package com.example.mycompose.hello.exchanges.private_arch.buyucoin

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object BuyUcoinOrderExecution {
    const val EXCHANGE_ID = "buyucoin"
    const val DEFAULT_CAPITAL_INR = "80"

    fun setTradeAmount(context: Context, amountInr: String) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(tradeAmountInr = amountInr) }

    fun getTradeAmount(context: Context): String =
        PrivateExchangeStore.get(context, EXCHANGE_ID).tradeAmountInr
}
