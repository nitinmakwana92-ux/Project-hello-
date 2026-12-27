package com.example.mycompose.hello.exchanges.private_arch.coinswitch

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object CoinSwitchBotsController {
    const val EXCHANGE_ID = "coinswitch"
    const val MAX_POSITIONS = 2

    fun toggleBot1(context: Context, enabled: Boolean) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot1Enabled = enabled) }

    fun toggleBot2(context: Context, enabled: Boolean) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot2Enabled = enabled) }
}
