package com.example.mycompose.hello.exchanges.private_arch.coinswitch

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.ExchangePrivateSnapshot
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object CoinSwitchPrivateEngine {
    const val EXCHANGE_ID = "coinswitch"
    const val LABEL = "CoinSwitch"
    const val LEVERAGE = 1.0
    const val CAPITAL_INR = "80"
    const val STOP_LOSS_PCT = -5.0

    fun snapshot(context: Context): ExchangePrivateSnapshot = PrivateExchangeStore.get(context, EXCHANGE_ID)
    fun setBot1(context: Context, enabled: Boolean) = PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot1Enabled = enabled) }
    fun setBot2(context: Context, enabled: Boolean) = PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot2Enabled = enabled) }
}
