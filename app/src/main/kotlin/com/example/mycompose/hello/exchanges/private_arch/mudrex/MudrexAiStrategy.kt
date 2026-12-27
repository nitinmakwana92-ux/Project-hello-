package com.example.mycompose.hello.exchanges.private_arch.mudrex

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object MudrexAiStrategy {
    const val EXCHANGE_ID = "mudrex"
    const val DEFAULT_PROFIT_TARGET_PCT = 2.5
    const val STOP_LOSS_PCT = -5.0

    fun setProfitTarget(context: Context, targetPct: Double) =
        PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(profitTargetPct = targetPct) }

    fun getProfitTarget(context: Context): Double =
        PrivateExchangeStore.get(context, EXCHANGE_ID).profitTargetPct
}
