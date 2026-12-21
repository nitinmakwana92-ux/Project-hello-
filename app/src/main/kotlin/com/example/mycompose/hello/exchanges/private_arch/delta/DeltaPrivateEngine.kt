package com.example.mycompose.hello.exchanges.private_arch.delta

import android.content.Context
import com.example.mycompose.hello.exchanges.private_arch.ExchangePrivateSnapshot
import com.example.mycompose.hello.exchanges.private_arch.PrivateExchangeStore

object DeltaPrivateEngine {
    const val EXCHANGE_ID = "delta"
    const val LABEL = "Delta Exchange India"
    const val LEVERAGE = 5.0
    const val CAPITAL_INR = "80"
    const val TP_PCT = 3.8
    const val STOP_LOSS_PCT = -1.0
    const val ORDERS_PATH = "/v1/trading/orders?exchange=delta"
    const val BALANCES_PATH = "/v1/trading/balances?exchange=delta"
    const val POSITIONS_PATH = "/v1/trading/delta/positions?exchange=delta"

    fun snapshot(context: Context): ExchangePrivateSnapshot = PrivateExchangeStore.get(context, EXCHANGE_ID)
    fun setBot1(context: Context, enabled: Boolean) = PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot1Enabled = enabled) }
    fun setBot2(context: Context, enabled: Boolean) = PrivateExchangeStore.update(context, EXCHANGE_ID) { it.copy(bot2Enabled = enabled) }
}
