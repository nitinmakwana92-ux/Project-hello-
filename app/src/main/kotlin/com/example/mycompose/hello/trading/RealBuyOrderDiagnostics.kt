package com.example.mycompose.hello.trading

/** Mobile-side interpretation of VPS order rejections. Does not place or enable orders. */
object RealBuyOrderDiagnostics {
    data class Result(val allowed: Boolean, val message: String)

    fun explain(
        botEnabled: Boolean,
        liveOrdersEnabled: Boolean,
        sessionAuthenticated: Boolean,
        exchangeConnected: Boolean,
        orderAmount: Double,
        maxOrderAmount: Double,
        serverError: String? = null
    ): Result {
        if (!botEnabled) return Result(false, "Automatic BUY blocked: bot is OFF")
        if (!liveOrdersEnabled) return Result(false, "Live BUY disabled on VPS: check NITIN_TENANT_LIVE_ORDERS")
        if (!sessionAuthenticated) return Result(false, "VPS session not authenticated")
        if (!exchangeConnected) return Result(false, "Exchange API connection unavailable")
        if (!orderAmount.isFinite() || orderAmount <= 0.0) return Result(false, "Invalid BUY order amount")
        if (!maxOrderAmount.isFinite() || maxOrderAmount <= 0.0) return Result(false, "VPS maximum order limit is zero or invalid")
        if (orderAmount > maxOrderAmount) return Result(false, "BUY amount exceeds VPS maximum order limit")
        if (!serverError.isNullOrBlank()) return Result(false, "VPS rejected BUY: ${serverError.take(300)}")
        return Result(true, "Local pre-check passed; exchange execution is not confirmed")
    }
}
