package com.example.mycompose.hello.exchanges.private_arch.wazirx

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object WazirXBotsController {
    const val EXCHANGE_ID = "wazirx"
    const val MAX_POSITIONS = 2

    fun toggleBot1(context: Context, enabled: Boolean) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot1Enabled = enabled) }

    fun toggleBot2(context: Context, enabled: Boolean) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot2Enabled = enabled) }
}
