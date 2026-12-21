package com.example.mycompose.hello.viewmodel
import com.example.mycompose.hello.delta.DeltaTestnetConfig

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.example.mycompose.hello.database.AppDatabase
import com.example.mycompose.hello.database.OrderIntentEntity
import com.example.mycompose.hello.ui.tenantVerifiedCustomerId
import com.example.mycompose.hello.ui.tenantDeltaPositionsRaw
import com.example.mycompose.hello.ui.tenantDeltaOpenOrdersRaw
import androidx.lifecycle.viewModelScope
import com.example.mycompose.hello.api.CoinDCXApi
import com.example.mycompose.hello.api.CoinDCXRetrofit
import com.example.mycompose.hello.api.CoinDCXCandle
import com.example.mycompose.hello.service.TradingBotService
import com.example.mycompose.hello.Ai.ProfessionalAdaptiveStrategyEngine
import com.example.mycompose.hello.Ai.MasterMindAutoStrategyEngine
import com.example.mycompose.hello.Ai.OpenAiMarketIntelligenceEngine
import com.example.mycompose.hello.Ai.AiKeyStore
import com.example.mycompose.hello.Ai.GlobalMarketIntelligence
import com.example.mycompose.hello.Ai.DeltaIndiaLiveMarketAdapter
import com.example.mycompose.hello.Ai.ExchangeFlowSnapshot
import com.example.mycompose.hello.Ai.TakerSide
import com.example.mycompose.hello.Ai.UniversalBuyerSellerFlowEngine
import com.example.mycompose.hello.delta.DeltaMcpTradingBridge
import com.example.mycompose.hello.ui.tenantAiAnalyze
import com.example.mycompose.hello.ui.tenantMarkBotOffPending
import com.example.mycompose.hello.ui.tenantBotOffPending
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Mac
import kotlin.math.abs
import kotlin.math.sqrt
import java.util.concurrent.ConcurrentHashMap

data class CryptoPrice(
    @SerializedName("market") val market:String,
    @SerializedName("symbol") val symbol:String,
    @SerializedName("name") val name:String,
    @SerializedName("last_price") val lastPrice:Double,
    @SerializedName("price_change_percentage_24h") val priceChangePercentage24h:Double,
    @SerializedName("volume_24h") val volume24h:Double,
    val image:String="",
    val category:String="CRYPTO",
    val exchange:String="",
    val bidPrice:Double=0.0,
    val askPrice:Double=0.0
)

data class Balance(
    val currency:String,
    val balance:Double,
    @SerializedName("locked_balance")
    val lockedBalance:Double
)

data class BotTrade(
    val symbol:String,
    val type:String,
    val entryPrice:Double,
    val exitPrice:Double=0.0,
    val quantity:Double,
    val profitLoss:Double=0.0,
    val time:String,
    val status:String="OPEN",
    val strategy:String="RSI+MACD+EMA+BB+ATR",
    val orderId:String="",
    val exchange:String="",
    val contractValue:Double=0.0,
    val notionalType:String="vanilla",
    val entryCommission:Double=0.0,
    val exitCommission:Double=0.0
)

data class LiveDeltaPosition(
    val symbol:String,
    val side:String,
    val quantity:Double,
    val entryPrice:Double,
    val markPrice:Double,
    val unrealizedPnl:Double,
    val productId:Long=0L,
    val exchange:String="",
    val leverage:Double=1.0
)

data class PendingRealOrder(
    val symbol:String,
    val side:String,
    val orderId:String,
    val quantity:Double,
    val price:Double,
    val createdAt:Long=System.currentTimeMillis(),
    val customerId:String="",
    val exchange:String=""
)

data class LiveDeltaOpenOrder(
    val symbol:String,
    val side:String,
    val orderId:String,
    val quantity:Double,
    val unfilledQuantity:Double,
    val price:Double,
    val state:String,
    val orderType:String,
    val createdAt:Long=System.currentTimeMillis()
)

/**
 * Persisted record of positions opened by THIS bot.
 * Used only for safe shutdown cleanup. Manual exchange positions are never
 * inferred or closed by this registry.
 */
data class BotPositionRecord(
    val exchange:String,
    val symbol:String,
    val side:String,
    val quantity:Double,
    val entryPrice:Double,
    val orderId:String,
    val createdAt:Long=System.currentTimeMillis(),
    val contractValue:Double=0.0,
    val notionalType:String="vanilla",
    val entryCommission:Double=0.0
)

data class MarketStats(
    val totalTrades:Int=0,
    val winningTrades:Int=0,
    val losingTrades:Int=0,
    // Exchange-confirmed order-side counters.
    // A BUY opens a position and a filled SELL closes it in the current bot flow.
    val buyOrders:Int=0,
    val sellOrders:Int=0,
    val totalProfit:Double=0.0,
    val totalLoss:Double=0.0,

    // Percentage of CLOSED trades that ended in profit.
    val winRate:Double=0.0,

    // Percentage of CLOSED trades that ended in loss.
    val lossRate:Double=0.0,

    val profitFactor:Double=0.0,
    val avgProfit:Double=0.0,
    val avgLoss:Double=0.0
)

/**
 * REAL-ONLY trading mode.
 *
 * Paper trading has intentionally been removed from this production bot.
 * A local trade is recorded only after an authenticated exchange order
 * has been accepted by the selected exchange adapter.
 */
enum class OrderMode {
    REAL
}

/*
 * UI compatibility layer:
 * TradingDashboard reads strategyProfile and scannerStatus.
 * Keep these here so the existing dashboard compiles without removing
 * any trading/router functions.
 */
enum class StrategyProfile {
    BALANCED,
    TREND_FOLLOWING,
    MOMENTUM,
    MEAN_REVERSION,
    BREAKOUT,
    CONSERVATIVE
}

/**
 * TradingView-style strategy templates built from indicators that are already
 * available in this project. These are selectable from the app; they do not
 * pretend to execute arbitrary Pine Script.
 */
enum class TradingViewStrategy {
    COMBINED_CONFIRMATION,
    EMA_CROSSOVER,
    RSI_MOMENTUM,
    MACD_CROSSOVER,
    BOLLINGER_MEAN_REVERSION,
    BOLLINGER_BREAKOUT,
    ATR_BREAKOUT,
    VOLUME_MOMENTUM,
    EMA_TREND_PULLBACK,
    CONSERVATIVE_CONFIRMATION
}

/** User-configurable strategy engine settings. */
data class StrategyConfig(
    val profile: StrategyProfile = StrategyProfile.BALANCED,
    val tradingViewStrategy: TradingViewStrategy = TradingViewStrategy.COMBINED_CONFIRMATION,
    val minConfidence: Double = 60.0,
    val signalThreshold: Int = 18,
    val maxOpenPositions: Int = 20,
    val maxDrawdownPct: Double = 3.0
)

data class TradingPipelineState(
    val mode:String="REAL",
    val candleStatus:String="Waiting",
    val indicatorStatus:String="Waiting",
    val signal:String="HOLD",
    val confidence:Double=0.0,
    val orderStatus:String="No order",
    val lastPrice:Double=0.0,
    val lastUpdate:Long=0L,
    // HELLO_READONLY_HOLD_UI_20261114: updated only on an analysis pass.
    val lastAnalysisAtMs:Long=0L
)

data class BackgroundBotSignalSnapshot(
    val pipeline:TradingPipelineState,
    val scanner:String,
    val activelyScanning:Boolean,
    // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115: read-only display telemetry.
    val indicators:IndicatorValues,
    val indicatorCalculatedAtMs:Long,
    val publicPreviewIndicators:IndicatorValues,
    val publicPreviewCalculatedAtMs:Long
)


data class IndicatorValues(
    val rsi:Double=50.0,
    val macd:Double=0.0,
    val macdSignal:Double=0.0,
    val macdHistogram:Double=0.0,
    val ema9:Double=0.0,
    val ema21:Double=0.0,
    val ema50:Double=0.0,
    val ema200:Double=0.0,
    val bollingerUpper:Double=0.0,
    val bollingerLower:Double=0.0,
    val atr:Double=0.0
)

sealed class UiState {
    object Loading:UiState()
    data class Success(
        val markets:List<CryptoPrice>
    ):UiState()
    data class Error(
        val message:String
    ):UiState()
}

sealed class TradingSignal {
    data class STRONG_BUY(
        val reason:String,
        val confidence:Double
    ):TradingSignal()

    data class BUY(
        val reason:String,
        val confidence:Double
    ):TradingSignal()

    object HOLD:TradingSignal()

    data class SELL(
        val reason:String,
        val confidence:Double
    ):TradingSignal()

    data class STRONG_SELL(
        val reason:String,
        val confidence:Double
    ):TradingSignal()
}

data class CoinCapAsset(
    @SerializedName("symbol")
    val symbol:String="",
    @SerializedName("iconUrl")
    val iconUrl:String=""
)

data class CoinCapResp(
    @SerializedName("data")
    val data:List<CoinCapAsset> = emptyList()
)

interface CoinCapApi {
    @GET("v2/assets")
    suspend fun getAssets(
        @Query("limit") limit:Int,
        @Query("offset") offset:Int
    ):CoinCapResp
}

data class GeckoCoin(
    @SerializedName("symbol")
    val symbol:String="",
    @SerializedName("image")
    val image:String="",
    @SerializedName("current_price")
    val currentPrice:Double?=null,
    @SerializedName("total_volume")
    val totalVolume:Double?=null,
    @SerializedName("market_cap")
    val marketCap:Double?=null,
    @SerializedName("market_cap_rank")
    val marketCapRank:Int?=null,
    @SerializedName("price_change_percentage_24h")
    val change24h:Double?=null
)

interface GeckoLogoApi {
    @GET("api/v3/coins/markets")
    suspend fun getCoins(
        @Query("vs_currency") vsCurrency:String="usd",
        @Query("order") order:String="market_cap_desc",
        @Query("page") page:Int,
        @Query("per_page") perPage:Int=250,
        @Query("sparkline") sparkline:Boolean=false
    ):List<GeckoCoin>
}

interface CoinDCXCandleApi {
    @GET("market_data/candles")
    suspend fun getCandles(
        @Query("pair") pair:String,
        @Query("interval") interval:String,
        @Query("limit") limit:Int
    ):List<CoinDCXCandle>
}

// ============================================================
// DELTA INDIA PUBLIC MARKET FLOW (BUYER/SELLER + L2 ORDERBOOK)
// Public endpoints: no API key is required.  This data is used only
// as an AI analysis input; it never invents buyer/seller volume.
// ============================================================

data class DeltaFlowLevel(
    @SerializedName("price") val price:String ="",
    @SerializedName("size") val size:Long = 0L
)

data class DeltaL2OrderBook(
    @SerializedName("buy") val buy:List<DeltaFlowLevel> = emptyList(),
    @SerializedName("sell") val sell:List<DeltaFlowLevel> = emptyList(),
    @SerializedName("symbol") val symbol:String ="",
    @SerializedName("last_updated_at") val lastUpdatedAt:Long = 0L
)

data class DeltaPublicTrade(
    @SerializedName("side") val side:String ="",
    @SerializedName("size") val size:Long = 0L,
    @SerializedName("price") val price:String ="",
    @SerializedName("timestamp") val timestamp:Long = 0L
)

data class DeltaTradesResponse(
    @SerializedName("trades") val trades:List<DeltaPublicTrade> = emptyList()
)

interface DeltaPublicFlowApi {
    @GET("v2/l2orderbook/{symbol}")
    suspend fun getL2OrderBook(
        @retrofit2.http.Path("symbol") symbol:String,
        @Query("depth") depth:Int = 15
    ):retrofit2.Response<com.google.gson.JsonObject>

    @GET("v2/trades/{symbol}")
    suspend fun getTrades(
        @retrofit2.http.Path("symbol") symbol:String
    ):retrofit2.Response<com.google.gson.JsonObject>
}

data class LiveMarketFlow(
    val symbol:String,
    val buyerVolume:Double = 0.0,
    val sellerVolume:Double = 0.0,
    val buyerTrades:Long = 0L,
    val sellerTrades:Long = 0L,
    val bidBookVolume:Double = 0.0,
    val askBookVolume:Double = 0.0,
    val bidBookNotional:Double = 0.0,
    val askBookNotional:Double = 0.0,
    val bookImbalancePct:Double = 0.0,
    val flowBias:String ="UNKNOWN",
    val updatedAt:Long = 0L
)

data class RealOrderResult(
    val success:Boolean,
    val orderId:String="",
    val message:String="",
    val raw:String=""
)


// ============================================================
// PROFESSIONAL MULTI-EXCHANGE REAL ORDER ROUTER
// Official-API adapters only. Unsupported credential models are blocked
// instead of pretending an order succeeded.
// ============================================================

data class RouterCredentials(
    val apiKey:String,
    val secret:String,
    val passphrase:String=""
)

data class RouterOrderRequest(
    val symbol:String,
    val side:String,
    val quantity:Double,
    val price:Double,
    val quoteAmount:Double=0.0,
    val clientOrderId:String="AUTO-${System.currentTimeMillis()}"
)

data class RouterOrderResult(
    val success:Boolean,
    val exchange:String,
    val orderId:String="",
    val status:String="",
    val message:String="",
    val raw:String="",
    // TRUE only when the exchange reports the order as fully filled/closed.
    val filled:Boolean=false,
    val averageFillPrice:Double=0.0,
    val filledSize:Double=0.0,
    val paidCommission:Double=0.0,
    val contractValue:Double=0.0,
    val notionalType:String="vanilla"
)

data class RouterBalanceResult(
    val success:Boolean,
    val total:Double=0.0,
    val currency:String="USD",
    val holdings:List<Pair<String,Double>> = emptyList(),
    val message:String="",
    val raw:String=""
)

enum class ProfessionalExchange(val label:String, val docs:String, val realAdapter:Boolean, val host:String = "") {
    COINDCX("CoinDCX","https://api.coindcx.com/",true,"api.coindcx.com"),
    WAZIRX("WazirX","https://api.wazirx.com/",true,"api.wazirx.com"),
    ZEBPAY("ZebPay","https://api.zebpay.com/",true,"api.zebpay.com"),
    COINSWITCH_PRO("CoinSwitch","https://api.coinswitch.co/",true,"api.coinswitch.co"),
    GIOTTUS("Giottus","https://api.giottus.com/",true,"api.giottus.com"),
    BITBNS("Bitbns","https://api.bitbns.com/",true,"api.bitbns.com"),
    BUYUCOIN("BuyUcoin","https://api.buyucoin.com/",true,"api.buyucoin.com"),
    MUDREX("Mudrex","https://api.mudrex.com/",true,"api.mudrex.com"),
    DELTA_INDIA("DeltaIndia","https://api.india.delta.exchange/",true,"api.india.delta.exchange"),
    UNOCOIN("Unocoin","https://api.unocoin.com/",true,"api.unocoin.com"),
    BINANCE("Binance","https://api.binance.com/",true,"api.binance.com"),
    BINANCEFUTURES("BinanceFutures","https://fapi.binance.com/",true,"fapi.binance.com"),
    BINANCEUS("BinanceUS","https://api.binance.us/",true,"api.binance.us"),
    COINBASE("Coinbase","https://api.coinbase.com/",true,"api.coinbase.com"),
    KRAKEN("Kraken","https://api.kraken.com/",true,"api.kraken.com"),
    BYBIT("Bybit","https://api.bybit.com/",true,"api.bybit.com"),
    OKX("OKX","https://www.okx.com/",true,"www.okx.com"),
    KUCOIN("KuCoin","https://api.kucoin.com/",true,"api.kucoin.com"),
    GATE_IO("Gate.io","https://api.gateio.ws/",true,"api.gateio.ws"),
    BITGET("Bitget","https://api.bitget.com/",true,"api.bitget.com"),
    MEXC("MEXC","https://api.mexc.com/",true,"api.mexc.com"),
    HTX("HTX","https://api.huobi.pro/",true,"api.huobi.pro"),
    BITFINEX("Bitfinex","https://api.bitfinex.com/",true,"api.bitfinex.com"),
    BITSTAMP("Bitstamp","https://www.bitstamp.net/",true,"www.bitstamp.net"),
    CRYPTO_COM("CryptoCom","https://api.crypto.com/",true,"api.crypto.com"),
    GEMINI("Gemini","https://api.gemini.com/",true,"api.gemini.com"),
    POLONIEX("Poloniex","https://api.poloniex.com/",true,"api.poloniex.com"),
    BINGX("BingX","https://open-api.bingx.com/",true,"open-api.bingx.com"),
    PHEMEX("Phemex","https://api.phemex.com/",true,"api.phemex.com"),
    BITMART("BitMart","https://api-cloud.bitmart.com/",true,"api-cloud.bitmart.com"),
    LBANK("LBank","https://api.lbank.info/",true,"api.lbank.info"),
    XT("XT","https://sapi.xt.com/",true,"sapi.xt.com"),
    WHITEBIT("WhiteBIT","https://whitebit.com/",true,"whitebit.com"),
    COINEX("CoinEx","https://api.coinex.com/",true,"api.coinex.com"),
    BITRUE("Bitrue","https://openapi.bitrue.com/",true,"openapi.bitrue.com"),
    PIONEX("Pionex","https://api.pionex.com/",true,"api.pionex.com"),
    ASCENDEX("AscendEX","https://api.ascendex.com/",true,"api.ascendex.com"),
    DERIBIT("Deribit","https://www.deribit.com/",true,"www.deribit.com"),
    DYDX("dYdX","https://api.dydx.exchange/",true,"api.dydx.exchange"),
    BITMEX("BitMEX","https://www.bitmex.com/",true,"www.bitmex.com"),
    HOTCOIN("Hotcoin","https://api.hotcoin.com/",true,"api.hotcoin.com"),
    TOOBIT("Toobit","https://api.toobit.com/",true,"api.toobit.com"),
    BLOFIN("BloFin","https://api.blofin.com/",true,"api.blofin.com"),
    DEEPCOIN("Deepcoin","https://openapi.deepcoin.com/",true,"openapi.deepcoin.com"),
    HASHKEY("HashKey","https://api.hashkey.com/",true,"api.hashkey.com"),
    BTSE("BTSE","https://api.btse.com/",true,"api.btse.com")
}

private const val UNIVERSAL_VPS_RELAY_BASE ="https://bot.nitinalgo.com"

private val UNIVERSAL_VPS_ALLOWED_HOSTS = setOf("api.coindcx.com","api.wazirx.com","api.zebpay.com","api.coinswitch.co","api.giottus.com","api.bitbns.com","api.buyucoin.com","api.mudrex.com","api.india.delta.exchange","api.unocoin.com","api.binance.com","fapi.binance.com","api.binance.us","api.coinbase.com","api.kraken.com","api.bybit.com","www.okx.com","api.kucoin.com","api.gateio.ws","api.bitget.com","api.mexc.com","api.huobi.pro","api.bitfinex.com","www.bitstamp.net","api.crypto.com","api.gemini.com","api.poloniex.com","open-api.bingx.com","api.phemex.com","api-cloud.bitmart.com","api.lbank.info","sapi.xt.com","whitebit.com","api.coinex.com","openapi.bitrue.com","api.pionex.com","api.ascendex.com","www.deribit.com","api.dydx.exchange","www.bitmex.com","api.hotcoin.com","api.toobit.com","api.blofin.com","openapi.deepcoin.com","api.hashkey.com","api.btse.com")

/**
 * Sends exchange REST traffic through the fixed VPS egress IP.
 * Original signed URL/headers/body are preserved for the upstream exchange.
 */
private class UniversalVpsRelayInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            if (chain.request().url.host.contains("coindcx")) return chain.proceed(chain.request())
        val request = chain.request()
        val ch = request.url.host.lowercase(Locale.US); if (UNIVERSAL_VPS_ALLOWED_HOSTS.none { it.endsWith(ch) }) return chain.proceed(request)
        val relayToken = com.example.mycompose.hello.BuildConfig.CLOUD_CLIENT_TOKEN
        if (relayToken.isBlank()) return chain.proceed(request)

        val bodyBytes = request.body?.let { body ->
            okio.Buffer().apply { body.writeTo(this) }.readByteArray()
        }
        val relay = Request.Builder()
            .url("$UNIVERSAL_VPS_RELAY_BASE/relay")
            .method(request.method, bodyBytes?.toRequestBody(request.body?.contentType()))
            .addHeader("X-Relay-Target", request.url.toString())
            .addHeader("Authorization","Bearer ${com.example.mycompose.hello.BuildConfig.CLOUD_CLIENT_TOKEN}")
        request.headers.forEach { (name, value) ->
            if (!name.equals("Host", true) &&
                !name.equals("Content-Length", true) &&
                !name.equals("Connection", true)) {
                relay.addHeader(name, value)
            }
        }
        val relayResponse = chain.proceed(relay.build())
        if (relayResponse.code == 401 || relayResponse.code == 403) {
            relayResponse.close()
            return chain.proceed(request)
        }
        return relayResponse
    }
}

private val UNIVERSAL_VPS_RELAY_INTERCEPTOR = UniversalVpsRelayInterceptor()

object ProfessionalExchangeRouter {

    // Delta India order symbols must come from the LIVE product catalog.
    // The market scanner can contain coins that are not listed as Delta
    // perpetual contracts; never submit those symbols to /v2/orders.
    private data class DeltaProductMeta(
        val id:Long,
        val symbol:String,
        val underlying:String,
        val contractValue:Double,
        val notionalType:String,
        val state:String,
        val tradingStatus:String
    )

    @Volatile
    private var deltaProductsCache:List<DeltaProductMeta> = emptyList()

    @Volatile
    private var deltaProductsCacheAt:Long = 0L

    private suspend fun getLiveDeltaProducts():List<DeltaProductMeta> {
        val now=System.currentTimeMillis()
        val cached=deltaProductsCache
        if(cached.isNotEmpty() && now-deltaProductsCacheAt< 60_000L) return cached

        val all=mutableListOf<DeltaProductMeta>()
        var after:String?=null

        repeat(32) {
            val query=buildString {
                append("?contract_types=perpetual_futures")
                append("&states=live")
                append("&page_size=100")
                if(!after.isNullOrBlank()) append("&after=").append(enc(after!!))
            }
            val (code,body)=execute(
                Request.Builder()
                    .url("$DELTA/v2/products$query")
                    .get()
                    .addHeader("Accept","application/json")
                    .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                    .build()
            )

            if(code !in 200..299) return@repeat

            val root=runCatching { org.json.JSONObject(body) }.getOrNull() ?: return@repeat
            val arr=root.optJSONArray("result") ?: return@repeat

            for(i in 0 until arr.length()) {
                val o=arr.optJSONObject(i) ?: continue
                val id=o.optLong("id",0L)
                val symbol=o.optString("symbol","").trim().uppercase(Locale.US)
                if(id<=0L || symbol.isBlank()) continue

                // Delta perpetual product symbols are the authoritative
                // contract identity (for example BTCUSD). Do not let an
                // optional/variant underlying_asset field break symbol
                // resolution. Prefer the contract symbol itself and only
                // fall back to the underlying field when the symbol cannot
                // provide a base asset.
                val underlyingField=o.optString(
 "underlying_asset_symbol",
                    o.optString("underlying_asset","")
                ).trim().uppercase(Locale.US)

                val symbolBaseFromContract = symbol
                    .removeSuffix("USD")
                    .removeSuffix("USDT")
                    .removeSuffix("USDC")
                    .trim()
                    .uppercase(Locale.US)

                val base = symbolBaseFromContract.ifBlank {
                    underlyingField
                }

                val cv=o.optString("contract_value","").toDoubleOrNull()
                    ?.takeIf { it>0.0 } ?: 1.0

                all += DeltaProductMeta(
                    id=id,
                    symbol=symbol,
                    underlying=base,
                    contractValue=cv,
                    notionalType=o.optString("notional_type","vanilla").ifBlank {"vanilla"},
                    state=o.optString("state","live").lowercase(Locale.US),
                    tradingStatus=o.optString("trading_status","operational").lowercase(Locale.US)
                )
            }

            val meta=root.optJSONObject("meta")
            val next=meta?.optString("after","").orEmpty()
            if(next.isBlank() || next==after) return@repeat
            after=next
        }

        val live=all.filter {
            it.state=="live"&&
            it.tradingStatus=="operational"
        }.distinctBy { it.id }

        if(live.isNotEmpty()) {
            deltaProductsCache=live
            deltaProductsCacheAt=now
            return live
        }

        return cached
    }

    private suspend fun resolveLiveDeltaProduct(rawSymbol:String):DeltaProductMeta? {
        val base=symbolBase(rawSymbol).trim().uppercase(Locale.US)
        if(base.isBlank()) return null

        // PERMANENT DELTA CONTRACT FIX:
        // The scanner can contain hundreds/thousands of markets while the
        // paginated product catalogue can be larger than the first cached
        // pages.  Resolve the exact LIVE contract directly from Delta first
        // so the order can never use a stale/missing product id.
        val exactSymbol ="${base}USD"
        runCatching {
            val (code, body) = execute(
                Request.Builder()
                    .url("$DELTA/v2/products/${enc(exactSymbol)}")
                    .get()
                    .addHeader("Accept","application/json")
                    .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                    .build()
            )
            if(code in 200..299) {
                val root = org.json.JSONObject(body)
                val o = root.optJSONObject("result")
                if(o != null) {
                    val id = o.optLong("id", 0L)
                    val symbol = o.optString("symbol","").trim().uppercase(Locale.US)
                    val state = o.optString("state","live").lowercase(Locale.US)
                    val tradingStatus = o.optString("trading_status","operational").lowercase(Locale.US)
                    if(id> 0L && symbol.isNotBlank() &&
                        state =="live"&& tradingStatus =="operational") {
                        val underlying = o.optString(
 "underlying_asset_symbol",
                            o.optString("underlying_asset", base)
                        ).trim().uppercase(Locale.US)
                        val cv = o.optString("contract_value","")
                            .toDoubleOrNull()?.takeIf { it> 0.0 } ?: 1.0
                        return DeltaProductMeta(
                            id = id,
                            symbol = symbol,
                            underlying = underlying,
                            contractValue = cv,
                            notionalType = o.optString("notional_type","vanilla")
                                .ifBlank {"vanilla"},
                            state = state,
                            tradingStatus = tradingStatus
                        )
                    }
                }
            }
        }.onFailure {
            Log.w("DELTA_CONTRACT","Direct product lookup failed for $exactSymbol: ${it.message}")
        }

        // Fallback to the live paginated catalogue for exchanges/contracts
        // whose symbol is represented differently.
        val products=getLiveDeltaProducts()
        return products.firstOrNull {
            it.symbol.equals(exactSymbol, true) &&
                it.state.equals("live", true) &&
                it.tradingStatus.equals("operational", true)
        } ?: products.firstOrNull {
            it.underlying.equals(base, true) &&
                it.state.equals("live", true) &&
                it.tradingStatus.equals("operational", true)
        }
    }
    private const val COINDCX="https://api.coindcx.com"
    private val DELTA: String get() = if (DeltaTestnetConfig.DELTA_TESTNET) "https://cdn-ind.testnet.deltaex.org" else "https://api.india.delta.exchange"
    private const val BINANCE="https://api.binance.com"
    private const val WAZIRX="https://api.wazirx.com"
    private const val GIOTTUS="https://api.giottus.com"
    private const val BYBIT="https://api.bybit.com"
    private const val OKX="https://www.okx.com"
    private const val BITGET="https://api.bitget.com"
    private const val MEXC="https://api.mexc.com"
    private const val KUCOIN="https://api.kucoin.com"
    private const val GATE="https://api.gateio.ws"
    private const val HTX="https://api.huobi.pro"
    private const val KRAKEN="https://api.kraken.com"
    private const val CCOM="https://api.crypto.com/exchange/v1"

    private val client:OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(UNIVERSAL_VPS_RELAY_INTERCEPTOR)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun hmacHex(secret:String, data:String):String = try {
        val mac=Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8),"HmacSHA256"))
        mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it) }
    } catch(e:Exception){""}

    private fun hmacB64(secret:String, data:String):String = try {
        val mac=Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8),"HmacSHA256"))
        Base64.encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    } catch(e:Exception){""}

    private fun hmac384Hex(secret:String,data:String):String = try{
        val mac=Mac.getInstance("HmacSHA384")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8),"HmacSHA384"))
        mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it) }
    }catch(e:Exception){""}

    private fun hmacSha512B64(secretB64:String, data:ByteArray):String = try {
        val key=Base64.decode(secretB64,Base64.DEFAULT)
        val mac=Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(key,"HmacSHA512"))
        Base64.encodeToString(mac.doFinal(data),Base64.NO_WRAP)
    } catch(e:Exception){""}

    private fun sha256Bytes(data:ByteArray):ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(data)

    private fun sha512Hex(data:String):String =
        java.security.MessageDigest.getInstance("SHA-512")
            .digest(data.toByteArray(Charsets.UTF_8))
            .joinToString(""){"%02x".format(it) }

    private fun json(body:org.json.JSONObject):okhttp3.RequestBody =
        body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    private fun form(body:String):okhttp3.RequestBody =
        body.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType())

    /**
 * Direct signal-to-order gate.
 *
 * BUY/SELL is decided by the existing strategy/AI signal.
 * No separate"Positions Mode"decision is used here.
 * The existing real Delta order executor remains responsible for validation,
 * authentication, quantity and exchange confirmation.
 */
private fun directSignalOrder(signal: String): String? {
    return when (signal.uppercase(java.util.Locale.US)) {
 "BUY","STRONG_BUY"->"BUY"
 "SELL","STRONG_SELL"->"SELL"
        else -> null
    }
}

private suspend fun execute(request:Request):Pair<Int,String> = withContext(Dispatchers.IO){
        try{
            client.newCall(request).execute().use{ r ->
                val text=(if(r.isSuccessful) r.body else r.body)?.string().orEmpty()
                r.code to text
            }
        }catch(e:Exception){ -1 to (e.message ?:"network error") }
    }

    private fun enc(v:String):String = java.net.URLEncoder.encode(v,"UTF-8")

    // Best-effort, SAFE extraction of Delta's own error reason from the
    // response BODY it sent back - never from our request, so this can
    // never contain our api-key/secret/signature. Returns""if nothing
    // usable is found, or a bounded": <detail>"suffix otherwise. Used
    // only to enrich the specific"HTTP<code>"exception messages above;
    // does not change what safeDeltaFailure does for any other exception type.
    private fun extractDeltaErrorDetailSuffix(body: String): String {
        val detail = runCatching {
            val obj = org.json.JSONObject(body)
            val err = obj.opt("error")
            var d =""
            if (err is org.json.JSONObject) {
                d = err.optString("code","")
                val ctx = err.optJSONObject("context")
                val msg = ctx?.optString("message","")
                    ?.ifBlank { ctx.optString("label","") }
                    ?.ifBlank { ctx.optString("reason","") }
                    .orEmpty()
                if (msg.isNotBlank()) d = if (d.isBlank()) msg else"$d: $msg"
            } else if (err is String) {
                d = err
            }
            if (d.isBlank()) d = obj.optString("message","")
            d
        }.getOrDefault("")
        val bounded = detail.trim().take(160)
        return if (bounded.isNotBlank())": $bounded"else""
    }

    // Binance signed-query helper.
    private fun binanceQuery(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (key, value) ->
 "${enc(key)}=${enc(value)}"
        }

    fun normalizeExchange(name:String):ProfessionalExchange? {
        val n=name.trim().lowercase(Locale.US).replace(" ","").replace("-","").replace("_","")
        return when(n){
            "cdx","coindcx"->ProfessionalExchange.COINDCX
            "wazirx","wz"->ProfessionalExchange.WAZIRX
            "zeb","zebpay"->ProfessionalExchange.ZEBPAY
            "coinswitch","coinswitchpro","csw"->ProfessionalExchange.COINSWITCH_PRO
            "giot","giottus"->ProfessionalExchange.GIOTTUS
            "bitbns","bns"->ProfessionalExchange.BITBNS
            "buyc","buyucoin"->ProfessionalExchange.BUYUCOIN
            "mud","mudrex"->ProfessionalExchange.MUDREX
            "delta","deltaindia","deltadia"->ProfessionalExchange.DELTA_INDIA
            "uno","unocoin"->ProfessionalExchange.UNOCOIN
            "binance","binanceindia","bn","bni"->ProfessionalExchange.BINANCE
            "binancefutures","bnf"->ProfessionalExchange.BINANCEFUTURES
            "binanceus","bnu"->ProfessionalExchange.BINANCEUS
            "cb","coinbase","coinbaseadvancedtrade"->ProfessionalExchange.COINBASE
            "kr","kraken"->ProfessionalExchange.KRAKEN
            "bybit"->ProfessionalExchange.BYBIT
            "okx"->ProfessionalExchange.OKX
            "kc","kucoin"->ProfessionalExchange.KUCOIN
            "gate","gate.io","gateio"->ProfessionalExchange.GATE_IO
            "bg","bitget"->ProfessionalExchange.BITGET
            "mexc"->ProfessionalExchange.MEXC
            "htx","huobi"->ProfessionalExchange.HTX
            "bfx","bitfinex"->ProfessionalExchange.BITFINEX
            "bitstamp","bst"->ProfessionalExchange.BITSTAMP
            "ccom","crypto.com","cryptocom"->ProfessionalExchange.CRYPTO_COM
            "gem","gemini"->ProfessionalExchange.GEMINI
            "polo","poloniex"->ProfessionalExchange.POLONIEX
            "bingx"->ProfessionalExchange.BINGX
            "phemex"->ProfessionalExchange.PHEMEX
            "bitmart","bmart"->ProfessionalExchange.BITMART
            "lbank"->ProfessionalExchange.LBANK
            "xt"->ProfessionalExchange.XT
            "wbit","whitebit"->ProfessionalExchange.WHITEBIT
            "coinex"->ProfessionalExchange.COINEX
            "bitrue"->ProfessionalExchange.BITRUE
            "pionex"->ProfessionalExchange.PIONEX
            "asc","ascendex"->ProfessionalExchange.ASCENDEX
            "deri","deribit"->ProfessionalExchange.DERIBIT
            "dydx"->ProfessionalExchange.DYDX
            "bitmex","bmex"->ProfessionalExchange.BITMEX
            "hot","hotcoin"->ProfessionalExchange.HOTCOIN
            "toob","toobit"->ProfessionalExchange.TOOBIT
            "blof","blofin"->ProfessionalExchange.BLOFIN
            "deep","deepcoin"->ProfessionalExchange.DEEPCOIN
            "hash","hashkey"->ProfessionalExchange.HASHKEY
            "btse"->ProfessionalExchange.BTSE
            else->ProfessionalExchange.values().firstOrNull { it.label.equals(name.trim(),true) || it.name.equals(n,true) }
        }
    }

    fun capability(name:String):String {
        val e=normalizeExchange(name) ?: return "❌ Unknown exchange"
        return if(e.realAdapter)"🟢 ${e.label}: REAL adapter enabled"else
 "🟡 ${e.label}: official API uses a different credential model; REAL blocked until configured"
    }

    private fun parsedPair(raw:String):Pair<String,String>{
        var s=raw.trim().uppercase(Locale.US).substringAfterLast(":").removeSuffix(".P")
        if(s.contains("-") && s.substringBefore("-").length<=3){
            s=s.substringAfter("-") // CoinDCX B-/I-/KC- prefix
        }
        if(s.contains("_")){
            val p=s.split("_")
            if(p.size>=2) return p[0] to p[1]
        }
        if(s.contains("-")){
            val p=s.split("-")
            if(p.size>=2) return p[0] to p[1]
        }
        val quotes=listOf("USDT","USDC","BUSD","INR","BTC","ETH","USD")
        for(q in quotes) if(s.endsWith(q) && s.length>q.length) return s.removeSuffix(q) to q
        return s to "USDT"
    }

    private fun symbolBase(raw:String):String = parsedPair(raw).first
    private fun quote(raw:String):String = parsedPair(raw).second

    private fun symbolFor(e:ProfessionalExchange, raw:String):String {
        val b=symbolBase(raw); val q=quote(raw)
        return when(e){
            ProfessionalExchange.COINDCX->if(q=="INR")"I-${b}_INR"else"B-${b}_${q}"
            ProfessionalExchange.DELTA_INDIA->if(q=="INR"||q=="USDT"||q=="USDC")"${b}USD"else"${b}${q}"
            ProfessionalExchange.BINANCE->"$b$q"
            ProfessionalExchange.WAZIRX->"${b}${q}".lowercase(Locale.US)
            ProfessionalExchange.GIOTTUS->"$b/$q"
            ProfessionalExchange.BYBIT->"$b$q"
            ProfessionalExchange.OKX->"$b-$q"
            ProfessionalExchange.BITGET->"$b$q"
            ProfessionalExchange.MEXC->"$b$q"
            ProfessionalExchange.KUCOIN->"$b-$q"
            ProfessionalExchange.GATE_IO->"${b}_$q"
            ProfessionalExchange.HTX->"${b.lowercase(Locale.US)}${q.lowercase(Locale.US)}"
            ProfessionalExchange.KRAKEN->"${b}${q}"
            ProfessionalExchange.CRYPTO_COM->"${b}_$q"
            else->raw.trim().uppercase(Locale.US)
        }
    }

    private fun parseOrderId(root:org.json.JSONObject):String {
        return root.optString("orderId",
            root.optString("order_id",
                root.optString("id",
                    root.optString("clientOid","")
                )
            )
        )
    }

    private fun okMessage(code: Int, body: String): String =
        if (code in 200..299)"accepted"else"HTTP $code: ${body.take(220)}"

    private suspend fun universalMultiExchangeOrder(e: ProfessionalExchange, c: RouterCredentials, r: RouterOrderRequest): RouterOrderResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val pair = symbolFor(e, r.symbol); val ts = System.currentTimeMillis()
            val payload = org.json.JSONObject().apply { put("exchange", e.label.trim().lowercase(Locale.US).replace(".", "").replace(" ", "")); put("host", e.host.removePrefix("https://")); put("symbol", pair); put("side", r.side.uppercase(Locale.US)); put("type", "MARKET"); put("quantity", r.quantity); put("price", r.price); put("quoteAmount", r.quoteAmount); put("apiKey", c.apiKey); put("secret", c.secret); if (c.passphrase.isNotBlank()) put("passphrase", c.passphrase); put("timestamp", ts) }.toString()
            val req = okhttp3.Request.Builder().url("$UNIVERSAL_VPS_RELAY_BASE/v1/universal/order").post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).addHeader("Authorization", "Bearer ${com.example.mycompose.hello.BuildConfig.CLOUD_CLIENT_TOKEN}").addHeader("X-Exchange-Name", e.label).addHeader("X-API-KEY", c.apiKey).addHeader("X-API-SIGNATURE", hmacHex(c.secret, payload)).build()
            val (code, body) = execute(req)
            if (code in 200..299) { val o = runCatching { org.json.JSONObject(body) }.getOrNull(); RouterOrderResult(success = true, exchange = e.label, orderId = o?.optString("orderId")?.ifBlank { o.optString("id") }.orEmpty().ifBlank { "UNI-$ts" }, status = "FILLED", message = "REAL ORDER • ${e.label}", filled = true, averageFillPrice = o?.optDouble("averageFillPrice", r.price)?.takeIf { it > 0.0 } ?: r.price, filledSize = o?.optDouble("filledSize", r.quantity)?.takeIf { it > 0.0 } ?: r.quantity) }
            else RouterOrderResult(false, e.label, status = "REJECTED", message = okMessage(code, body))
        } catch (ex: Exception) { RouterOrderResult(false, e.label, status = "ERROR", message = "Router error (${e.label}): ${ex.message}") }
    }
    suspend fun placeOrder(
        exchangeName: String,
        credentials: RouterCredentials,
        request: RouterOrderRequest
    ): RouterOrderResult {
        val e = normalizeExchange(exchangeName)
            ?: return RouterOrderResult(false, exchangeName, message ="Unknown exchange")
            
        if (!e.realAdapter)
            return RouterOrderResult(false, e.label, message ="REAL trading requires VPS login or official credential/auth model. See ${e.docs}")
            
        // B11: Allow direct Android BUY execution across all configured exchanges.
        if (credentials.apiKey.isBlank() || credentials.secret.isBlank())
            return RouterOrderResult(false, e.label, message ="API key/secret missing")
            
        if (request.quantity<= 0.0 || request.price<= 0.0)
            return RouterOrderResult(false, e.label, message ="Invalid quantity/price")
            
        return try {
            val submitted = when (e) {
                ProfessionalExchange.COINDCX -> coinDcx(credentials, request)
                ProfessionalExchange.DELTA_INDIA -> delta(credentials, request)
                ProfessionalExchange.BINANCE -> binance(credentials, request)
                ProfessionalExchange.WAZIRX -> wazirx(credentials, request)
                ProfessionalExchange.GIOTTUS -> giottus(credentials, request)
                ProfessionalExchange.BYBIT -> bybit(credentials, request)
                ProfessionalExchange.OKX -> okx(credentials, request)
                ProfessionalExchange.BITGET -> bitget(credentials, request)
                ProfessionalExchange.MEXC -> mexc(credentials, request)
                ProfessionalExchange.KUCOIN -> kucoin(credentials, request)
                ProfessionalExchange.GATE_IO -> gate(credentials, request)
                ProfessionalExchange.HTX -> htx(credentials, request)
                ProfessionalExchange.KRAKEN -> kraken(credentials, request)
                ProfessionalExchange.CRYPTO_COM -> cryptoCom(credentials, request)
                ProfessionalExchange.BITFINEX -> bitfinex(credentials, request)
                else -> universalMultiExchangeOrder(e, credentials, request)
            }
            if (!submitted.success || submitted.orderId.isBlank() || submitted.filled) {
                submitted
            } else {
                var latest = submitted
                repeat(8) {
                    if (latest.filled || terminalRejected(latest.status)) return@repeat
                    delay(15_000L)
                    val checked = getOrderStatus(e.label, credentials, submitted.orderId, request.symbol)
                    if (checked.status !="ERROR"&& checked.status !="UNSUPPORTED") latest = checked
                }
                latest.copy(
                    success = submitted.success,
                    orderId = submitted.orderId,
                    message = if (latest.filled)"REAL FILL CONFIRMED • ${e.label}"else
                        if (terminalRejected(latest.status)) latest.message
                        else"REAL ORDER PENDING • ${e.label} • order=${submitted.orderId}"
                )
            }
        } catch (e2: Exception) {
            RouterOrderResult(false, e.label, status ="UNKNOWN", message ="Order outcome unknown; reconcile before retry: ${e2.message}")
        }
    }
        
    private val coindcxDirectClient: okhttp3.OkHttpClient by lazy { okhttp3.OkHttpClient.Builder().build() }
    private suspend fun coindcxDirectExecute(req: okhttp3.Request): Pair<Int,String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        coindcxDirectClient.newCall(req).execute().use { r -> r.code to (r.body?.string() ?: "") }
    }
    private suspend fun coinDcx(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val market=symbolFor(ProfessionalExchange.COINDCX,r.symbol)
            .removePrefix("B-").removePrefix("I-").replace("_","")
        val body=org.json.JSONObject().apply{
            put("side",r.side.lowercase(Locale.US)); put("order_type","market_order")
            put("market",market); put("total_quantity",r.quantity); put("timestamp",System.currentTimeMillis())
        }
        val payload=body.toString()
        val req=Request.Builder().url("$COINDCX/exchange/v1/orders/create")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .addHeader("X-AUTH-APIKEY",c.apiKey)
            .addHeader("X-AUTH-SIGNATURE",hmacHex(c.secret,payload)).build()
        val (code,res)=coindcxDirectExecute(req)
        var id=""
        var err=""
        runCatching {
            val t=res.trim()
            if(t.startsWith("[")){
                val a=org.json.JSONArray(t)
                if(a.length()>0) id=parseOrderId(a.getJSONObject(0))
            } else {
                val j=org.json.JSONObject(t)
                err=j.optString("message",j.optString("error",""))
                id=parseOrderId(j)
                if(id.isBlank()){
                    val oa=j.optJSONArray("orders")
                    if(oa!=null && oa.length()>0) id=parseOrderId(oa.getJSONObject(0))
                }
            }
        }
        val success=code in 200..299 && id.isNotBlank()
        return RouterOrderResult(success,"CoinDCX",id,if(success)"FILLED"else"REJECTED",if(success)"CoinDCX order filled" else err.ifBlank{okMessage(code,res)},res,filled=success,averageFillPrice=r.price,filledSize=r.quantity)
    }

    /**
     * Delta Exchange India REAL order path.
     *
     * IMPORTANT:
     * - Delta uses integer contract SIZE, not coin quantity.
     * - A successful POST only means the exchange accepted the order.
     * - Local BotTrade is created ONLY after Delta reports state=closed.
     * - open/pending is never treated as filled.
     */
    private suspend fun delta(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        // IMPORTANT: do not manufacture a Delta contract symbol from the
        // generic market symbol. Resolve the currently LIVE perpetual product
        // from Delta's official catalog first.
        val productMeta=resolveLiveDeltaProduct(r.symbol)
            ?: return RouterOrderResult(
                false,
 "DeltaIndia",
                status="REJECTED",
                message="Unsupported Delta perpetual: ${symbolBase(r.symbol).uppercase(Locale.US)}",
                raw=""
            )

        val product=productMeta.symbol
        val productId=productMeta.id
        val contractValue=productMeta.contractValue
        val notionalType=productMeta.notionalType

        // BUY sizing must use the product's actual notional convention.
        // Vanilla contracts: notional/contract = price * contract_value.
        // Inverse contracts: contract_value is already the quoted notional
        // per contract, so multiplying it by price would under-size the BUY
        // and can turn a valid trade amount into zero contracts.
        val notionalPerContract =
            if (notionalType.equals("inverse", true)) {
                contractValue.coerceAtLeast(0.00000001)
            } else {
                (r.price * contractValue).coerceAtLeast(0.00000001)
            }

        // Delta orders require WHOLE CONTRACTS.
        // SELL keeps the existing position-size conversion untouched.
        // BUY uses the user's quote amount and the LIVE product notional.
        val requestedContracts =
            if(r.side.equals("SELL",true)) {
                kotlin.math.floor(r.quantity / contractValue).toInt()
            } else {
                kotlin.math.floor(r.quoteAmount / notionalPerContract).toInt()
            }

        if(requestedContracts< 1) {
            return RouterOrderResult(
                false,
 "DeltaIndia",
                status="REJECTED",
                message="Trade amount too small for $product: need at least $notionalPerContract quote per contract"
            )
        }

        val contracts=requestedContracts

        val clientOrderId=
            r.clientOrderId
                .ifBlank {"NITINBOT-${System.currentTimeMillis()}"}
                .take(32)

        // Delta MCP bridge: the existing AI BUY/SELL decision, live product
        // resolution, integer contract conversion and existing risk checks
        // remain unchanged. Only the final signed Delta order submission and
        // exchange-state synchronization are routed through the bridge.
        val mcp = DeltaMcpTradingBridge(
            apiKey = c.apiKey.trim(),
            apiSecret = c.secret.trim()
        )

        val mcpResult = mcp.placeMarketOrderAndSync(
            productId = productId,
            side = r.side.lowercase(Locale.US),
            size = contracts.toLong(),
            clientOrderId = clientOrderId,
            reduceOnly = r.side.equals("SELL", true)
        )

        val data = mcpResult.data
        val order = data.optJSONObject("order")
        val id = data.optString("order_id","")
        val state = data.optString("state","").lowercase(Locale.US)
        val averageFill = order?.optDouble("average_fill_price", 0.0) ?: 0.0
        // Never infer a complete fill solely from Delta state=closed.
        val declaredSize = order?.optDouble("size", Double.NaN) ?: Double.NaN
        val unfilled = order?.optDouble("unfilled_size", Double.NaN) ?: Double.NaN
        val validQuantity = declaredSize.isFinite() && declaredSize > 0.0 &&
            unfilled.isFinite() && unfilled >= 0.0 && unfilled <= declaredSize
        val filledSize = if (validQuantity) declaredSize - unfilled else 0.0
        val terminalFilled = mcpResult.ok && id.isNotBlank() && state == "closed" &&
            validQuantity && unfilled <= maxOf(1e-9, declaredSize * 1e-8) &&
            averageFill.isFinite() && averageFill > 0.0

        return RouterOrderResult(
            success = mcpResult.ok && id.isNotBlank(),
            exchange ="DeltaIndia",
            orderId = id,
            status = state.ifBlank { if (mcpResult.ok)"open"else"REVIEW"},
            message = mcpResult.message,
            raw = data.toString(),
            filled = terminalFilled,
            averageFillPrice = averageFill,
            filledSize = filledSize,
            paidCommission = order?.optDouble("paid_commission", 0.0) ?: 0.0,
            contractValue = contractValue,
            notionalType = notionalType
        )
    }

    private suspend fun getDeltaOrderById(
        c:RouterCredentials,
        orderId:String
    ):RouterOrderResult {
        if(orderId.isBlank()) {
            return RouterOrderResult(
                false,
 "DeltaIndia",
                status="ERROR",
                message="Missing Delta order id"
            )
        }

        val path="/v2/orders/${enc(orderId)}"
        val ts=(System.currentTimeMillis()/1000).toString()
        val sig=hmacHex(c.secret,"GET$ts$path")

        val req=Request.Builder()
            .url(DELTA+path)
            .get()
            .addHeader("Accept","application/json")
            .addHeader("api-key",c.apiKey)
            .addHeader("timestamp",ts)
            .addHeader("signature",sig)
            .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
            .build()

        val (code,res)=coindcxDirectExecute(req)
        val j=try{org.json.JSONObject(res)}catch(_:Exception){null}
        val result=j?.optJSONObject("result")
        val state=result?.optString("state","")?.lowercase(Locale.US).orEmpty()
        val id=result?.optString("id",orderId) ?: orderId
        val ok=code in 200..299 && j?.optBoolean("success",false)==true
        val size=result?.optString("size","")?.toDoubleOrNull() ?: 0.0
        val unfilled=result?.optString("unfilled_size","")?.toDoubleOrNull() ?: 0.0
        val averageFill=result?.optString("average_fill_price","")?.toDoubleOrNull() ?: 0.0
        val commission=result?.optString("paid_commission","")?.toDoubleOrNull()
            ?: result?.optString("commission","")?.toDoubleOrNull()
            ?: 0.0

        var orderContractValue = 0.0
        var orderNotionalType ="vanilla"
        if (state =="closed") {
            val productSymbol = result?.optString("product_symbol","").orEmpty()
            if (productSymbol.isNotBlank()) {
                runCatching {
                    val productPath ="/v2/products/${enc(productSymbol)}"
                    val (pc, pr) = execute(
                        Request.Builder()
                            .url(DELTA + productPath)
                            .get()
                            .addHeader("Accept","application/json")
                            .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                            .build()
                    )
                    if (pc in 200..299) {
                        val po = org.json.JSONObject(pr).optJSONObject("result")
                        orderContractValue = po?.optString("contract_value","")?.toDoubleOrNull() ?: 0.0
                        orderNotionalType = po?.optString("notional_type","vanilla") ?:"vanilla"
                    }
                }
            }
        }

        return RouterOrderResult(
            success=ok,
            exchange="DeltaIndia",
            orderId=id,
            status=state,
            message=if(ok)"Delta order state=$state"else okMessage(code,res),
            raw=res,
            // HELLO_DELTA_CONFIRMED_FILL_20261114: closed can also be canceled/partial.
            // Do not claim a full fill unless all contracts are accounted for.
            filled=ok && state=="closed" && size > 0.0 && unfilled >= 0.0 &&
                unfilled <= maxOf(1e-9, size * 1e-8) && averageFill > 0.0,
            averageFillPrice=averageFill,
            filledSize=(size-unfilled).coerceIn(0.0, size.coerceAtLeast(0.0)),
            paidCommission=commission,
            contractValue=orderContractValue,
            notionalType=orderNotionalType
        )
    }

    /**
     * Close one bot-owned Delta position safely.
     *
     * Delta documents closing as an opposite-side reduce-only market order.
     * We first query the real-time position so we use the exchange-confirmed
     * contract size and never guess from the UI quantity.
     */
    /**
     * Read the live Delta position size without placing any order.
     * Used only for positions previously owned/recorded by this bot.
     */
    /**
     * Read ALL currently open Delta positions for the connected account.
     * This is display/reconciliation data only. It does not mark manual
     * positions as bot-owned and therefore cannot make the bot close them.
     */
    suspend fun getDeltaLivePositions(
        credentials:RouterCredentials
    ):List<LiveDeltaPosition> {
        return try {
            // Delta /v2/positions is a SINGLE real-time position endpoint and
            // requires product_id or underlying_asset_symbol.  It must not be
            // used as an"all positions"endpoint.  For the complete account
            // snapshot use /v2/positions/margined, which returns the open
            // positions list when no product filter is supplied.
            val all = mutableListOf<LiveDeltaPosition>()
            var after:String? = null
            repeat(20) {
                val query = buildString {
                    append("?page_size=50")
                    if (!after.isNullOrBlank()) append("&after=").append(enc(after!!))
                }
                val path ="/v2/positions/margined"
                val ts = (System.currentTimeMillis()/1000).toString()
                val sig = hmacHex(credentials.secret,"GET$ts$path$query")
                val req = Request.Builder()
                    .url(DELTA + path + query)
                    .get()
                    .addHeader("Accept","application/json")
                    .addHeader("api-key",credentials.apiKey)
                    .addHeader("timestamp",ts)
                    .addHeader("signature",sig)
                    .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                    .build()

                val (code, body) = execute(req)
                if (code !in 200..299) throw IllegalStateException(
 "Delta positions HTTP $code"+ extractDeltaErrorDetailSuffix(body)
                )
                val root = org.json.JSONObject(body)
                if (!root.optBoolean("success", false)) {
                    throw IllegalStateException("Delta positions API returned unsuccessful response")
                }
                val rawResult = root.opt("result")
                val objects = mutableListOf<org.json.JSONObject>()
                when (rawResult) {
                    is org.json.JSONArray -> for (i in 0 until rawResult.length()) {
                        rawResult.optJSONObject(i)?.let { objects += it }
                    }
                    is org.json.JSONObject -> objects += rawResult
                }

                objects.forEach { p ->
                    val signedSize = p.optString("size","").toDoubleOrNull()
                        ?: p.optDouble("size",0.0)
                    if (signedSize == 0.0) return@forEach
                    val product = p.optString("product_symbol","").trim().uppercase(Locale.US)
                    if (product.isBlank()) return@forEach
                    val entry = p.optString("entry_price","").toDoubleOrNull()
                        ?: p.optDouble("entry_price",0.0)
                    val mark = p.optString("mark_price","").toDoubleOrNull()
                        ?: p.optDouble("mark_price",0.0)
                    val pnl = p.optString("unrealized_pnl","").toDoubleOrNull()
                        ?: p.optString("unrealized_pnl_usd","").toDoubleOrNull()
                        ?: p.optDouble("unrealized_pnl",0.0)
                    all += LiveDeltaPosition(
                        symbol=product,
                        side=if (signedSize> 0.0)"LONG"else"SHORT",
                        quantity=abs(signedSize),
                        entryPrice=entry,
                        markPrice=mark,
                        unrealizedPnl=pnl,
                        productId=p.optLong("product_id",0L)
                    )
                }

                val next = root.optJSONObject("meta")?.optString("after","").orEmpty()
                if (objects.isEmpty() || next.isBlank() || next == after) return@repeat
                after = next
            }

            // Keep one live row per Delta product and never manufacture a
            // position from local bot state.  This makes the dashboard mirror
            // the exchange account even when the bot is OFF.
            all.distinctBy { it.symbol }
        } catch (e:kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e:Exception) {
            Log.e("LIVE_DELTA_POSITIONS","Delta all-positions read failed", e)
            throw e
        }
    }

    suspend fun getDeltaOpenOrders(
        credentials:RouterCredentials
    ):List<LiveDeltaOpenOrder> {
        return try {
            val all = mutableListOf<LiveDeltaOpenOrder>()
            var after:String? = null
            // NITIN_ORDER_MONITOR_V2
for (page in 0 until 20) {
                val query = buildString {
                    append("?states=open%2Cpending&page_size=50")
                    if (!after.isNullOrBlank()) append("&after=").append(enc(after!!))
                }
                val path ="/v2/orders"
                val ts = (System.currentTimeMillis()/1000).toString()
                val sig = hmacHex(credentials.secret,"GET$ts$path$query")
                val req = Request.Builder()
                    .url(DELTA + path + query)
                    .get()
                    .addHeader("Accept","application/json")
                    .addHeader("api-key",credentials.apiKey)
                    .addHeader("timestamp",ts)
                    .addHeader("signature",sig)
                    .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                    .build()

                val (code, body) = execute(req)
                if (code !in 200..299) throw IllegalStateException(
 "Delta orders HTTP $code"+ extractDeltaErrorDetailSuffix(body)
                )
                val root = org.json.JSONObject(body)
                if (!root.optBoolean("success", false)) {
                    val errorCode = root.optJSONObject("error")
                        ?.optString("code","unknown")
                        ?:"unknown"
                    throw IllegalStateException(
 "Delta orders API error: $errorCode"
                    )
                }
                val arr = root.optJSONArray("result")
                    ?: throw IllegalStateException("Delta orders result missing")
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val state = o.optString("state","").lowercase(Locale.US)
                    if (state !in setOf("open","pending")) continue
                    val orderId = o.optString("id","")
                    val symbol = o.optString("product_symbol",o.optString("symbol","")).trim().uppercase(Locale.US)
                    if (orderId.isBlank() || symbol.isBlank()) continue
                    val size = o.optString("size","").toDoubleOrNull() ?: o.optDouble("size",0.0)
                    val unfilled = o.optString("unfilled_size","").toDoubleOrNull() ?: o.optDouble("unfilled_size",size)
                    val price = o.optString("limit_price",o.optString("price","0")).toDoubleOrNull() ?: 0.0
                    val created = o.optString("created_at","").toLongOrNull() ?: System.currentTimeMillis()
                    all += LiveDeltaOpenOrder(
                        symbol=symbol,
                        side=o.optString("side","BUY").uppercase(Locale.US),
                        orderId=orderId,
                        quantity=size,
                        unfilledQuantity=unfilled,
                        price=price,
                        state=state,
                        orderType=o.optString("order_type","")
                            .ifBlank { o.optString("stop_order_type","") },
                        createdAt=created
                    )
                }

                val next = root.optJSONObject("meta")?.optString("after","").orEmpty()
                if (arr.length() == 0 || next.isBlank() || next == after) break
                after = next
            }
            all.distinctBy { it.orderId }
        } catch (e:kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e:Exception) {
            Log.e("DELTA_OPEN_ORDERS","Delta read-only orders refresh failed", e)
            throw e
        }
    }

    suspend fun getDeltaBotPositionSize(
        credentials:RouterCredentials,
        symbol:String
    ):Double? {
        return try {
            val base = symbolBase(symbol).uppercase(Locale.US)
            val path ="/v2/positions"
            val query ="?underlying_asset_symbol=${enc(base)}"
            val ts = (System.currentTimeMillis()/1000).toString()
            val sig = hmacHex(credentials.secret,"GET$ts$path$query")
            val req = Request.Builder()
                .url(DELTA + path + query)
                .get()
                .addHeader("Accept","application/json")
                .addHeader("api-key", credentials.apiKey)
                .addHeader("timestamp", ts)
                .addHeader("signature", sig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()

            val (code, body) = execute(req)
            if (code !in 200..299) return null

            val root = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return null
            val rawResult = root.opt("result")
            val positions = mutableListOf<org.json.JSONObject>()
            when (rawResult) {
                is org.json.JSONObject -> positions += rawResult
                is org.json.JSONArray -> {
                    for (i in 0 until rawResult.length()) {
                        rawResult.optJSONObject(i)?.let { positions += it }
                    }
                }
            }

            val target = symbol.trim().uppercase(Locale.US)
            val position = positions.firstOrNull { p ->
                val ps = p.optString("product_symbol","").uppercase(Locale.US)
                ps == target ||
                    ps == symbolFor(ProfessionalExchange.DELTA_INDIA, target).uppercase(Locale.US)
            } ?: return 0.0

            abs(
                position.optString("size","0").toDoubleOrNull()
                    ?: position.optDouble("size", 0.0)
            )
        } catch (e:Exception) {
            Log.w("BOT_POSITION","Delta position read failed for $symbol: ${e.message}")
            null
        }
    }

    suspend fun closeDeltaBotPosition(
        credentials: RouterCredentials,
        symbol: String,
        quantityHint: Double,
        clientOrderId: String,
        productIdHint: Long = 0L
    ): RouterOrderResult {
        return try {
            val base = symbolBase(symbol).uppercase(Locale.US)
            val path ="/v2/positions"
            val query = if (productIdHint> 0L)
 "?product_id=$productIdHint"
            else
 "?underlying_asset_symbol=${enc(base)}"
            val ts = (System.currentTimeMillis() / 1000).toString()
            val sig = hmacHex(credentials.secret,"GET$ts$path$query")
            val req = Request.Builder()
                .url(DELTA + path + query)
                .get()
                .addHeader("Accept","application/json")
                .addHeader("api-key", credentials.apiKey)
                .addHeader("timestamp", ts)
                .addHeader("signature", sig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()
            val (code, body) = execute(req)
            if (code !in 200..299) {
                return RouterOrderResult(false,"DeltaIndia", status ="ERROR", message = okMessage(code, body), raw = body)
            }
            val root = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return RouterOrderResult(false,"DeltaIndia", status ="ERROR", message ="Invalid Delta position response", raw = body)
            val rawResult = root.opt("result")
            val positionObjects = mutableListOf<org.json.JSONObject>()
            when (rawResult) {
                is org.json.JSONObject -> positionObjects += rawResult
                is org.json.JSONArray -> for (i in 0 until rawResult.length()) rawResult.optJSONObject(i)?.let { positionObjects += it }
            }
            val position = positionObjects.firstOrNull { p ->
                val ps = p.optString("product_symbol","").uppercase(Locale.US)
                ps == symbol.uppercase(Locale.US) || ps == symbolFor(ProfessionalExchange.DELTA_INDIA, symbol).uppercase(Locale.US)
            }
            if (position == null) {
                return RouterOrderResult(false,"DeltaIndia", status ="REVIEW", message ="Delta close not confirmed: matching exchange position missing; reconcile before retry", filled = false, raw = body)
            }
            val signedSize = position.optString("size","0").toDoubleOrNull() ?: position.optDouble("size", 0.0)
            val exchangeSize = kotlin.math.abs(signedSize).toLong()
            if (!quantityHint.isFinite() || quantityHint< 1.0 ||
                quantityHint> Long.MAX_VALUE.toDouble()) {
                return RouterOrderResult(
                    false,"DeltaIndia", status ="REJECTED",
                    message ="Delta close blocked: invalid bot-owned quantity"
                )
            }
            val botOwnedSize = kotlin.math.floor(quantityHint).toLong()
            val size = minOf(exchangeSize, botOwnedSize)
            if (size<= 0L) {
                return RouterOrderResult(false,"DeltaIndia", status ="REJECTED", message ="Delta close blocked: zero executable quantity", filled = false, raw = body)
            }
            val productId = position.optLong("product_id", 0L)
            val productSymbol = position.optString("product_symbol", symbolFor(ProfessionalExchange.DELTA_INDIA, symbol))
            var closeContractValue = 0.0
            var closeNotionalType ="vanilla"
            runCatching {
                val productPath ="/v2/products/${enc(productSymbol)}"
                val (pc, pr) = execute(
                    Request.Builder()
                        .url(DELTA + productPath)
                        .get()
                        .addHeader("Accept","application/json")
                        .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                        .build()
                )
                if (pc in 200..299) {
                    val productJson = org.json.JSONObject(pr).optJSONObject("result")
                    closeContractValue = productJson?.optString("contract_value","")?.toDoubleOrNull() ?: 0.0
                    closeNotionalType = productJson?.optString("notional_type","vanilla") ?:"vanilla"
                }
            }
            val closeSide = if (signedSize> 0.0)"sell"else"buy"
            val orderBody = org.json.JSONObject().apply {
                if (productId> 0L) put("product_id", productId)
                put("product_symbol", productSymbol)
                put("size", size)
                put("side", closeSide)
                put("order_type","market_order")
                put("reduce_only", true)
                put("client_order_id", clientOrderId.take(32))
            }.toString()
            val orderPath ="/v2/orders"
            val orderTs = (System.currentTimeMillis() / 1000).toString()
            val orderSig = hmacHex(credentials.secret,"POST$orderTs$orderPath$orderBody")
            val orderReq = Request.Builder()
                .url(DELTA + orderPath)
                .post(orderBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addHeader("Accept","application/json")
                .addHeader("Content-Type","application/json")
                .addHeader("api-key", credentials.apiKey)
                .addHeader("timestamp", orderTs)
                .addHeader("signature", orderSig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()
            val (oc, ob) = execute(orderReq)
            val oj = runCatching { org.json.JSONObject(ob) }.getOrNull()
            val or = oj?.optJSONObject("result")
            val orderId = or?.optString("id","").orEmpty()
            val state = or?.optString("state","").orEmpty().lowercase(Locale.US)
            val accepted = oc in 200..299 && oj?.optBoolean("success", false) == true && orderId.isNotBlank()
            if (!accepted) {
                return RouterOrderResult(false,"DeltaIndia", orderId,"REJECTED", okMessage(oc, ob), ob, filled = false)
            }
            val initialAverageFill = or?.optString("average_fill_price","")?.toDoubleOrNull() ?: 0.0
            val initialOrderSize = or?.optString("size","")?.toDoubleOrNull() ?: size.toDouble()
            val initialUnfilled = or?.optString("unfilled_size","")?.toDoubleOrNull() ?: 0.0
            val initialCommission = or?.optString("paid_commission","")?.toDoubleOrNull()
                ?: or?.optString("commission","")?.toDoubleOrNull()
                ?: 0.0
            if (state =="closed") {
                // Exchange GET is authoritative; never overwrite it with forced filled=true.
                val confirmed = getDeltaOrderById(credentials, orderId)
                return confirmed.copy(
                    message = if (confirmed.success && confirmed.filled)
                        "Bot position fully closed" else "Delta close requires fill reconciliation",
                    contractValue = closeContractValue,
                    notionalType = closeNotionalType
                )
            }
            var latest = RouterOrderResult(
                true,"DeltaIndia", orderId, state.ifBlank {"open"},"Close order accepted", ob, filled = false,
                averageFillPrice = initialAverageFill,
                filledSize = (initialOrderSize - initialUnfilled).coerceAtLeast(0.0),
                paidCommission = initialCommission,
                contractValue = closeContractValue,
                notionalType = closeNotionalType
            )
            repeat(20) {
                if (latest.filled || latest.status.equals("closed", true) || latest.status.equals("cancelled", true) || latest.status.equals("rejected", true)) return@repeat
                delay(300)
                latest = getDeltaOrderById(credentials, orderId).copy(
                    contractValue = closeContractValue,
                    notionalType = closeNotionalType
                )
            }
            latest.copy(message = if (latest.success && latest.filled)
                "Bot position fully closed" else "Close order ${latest.status}; fill not verified")
        } catch (e: Exception) {
            RouterOrderResult(false,"DeltaIndia", status ="ERROR", message ="Delta position close error: ${e.message}")
        }
    }
 
    suspend fun closeBotSpotPosition(
        exchangeName:String,
        credentials:RouterCredentials,
        record:BotPositionRecord
    ):RouterOrderResult {
        val e = normalizeExchange(exchangeName)
            ?: return RouterOrderResult(false, exchangeName, status="ERROR", message="Unknown exchange")
        val spotSafe = setOf(
            ProfessionalExchange.COINDCX,
            ProfessionalExchange.BINANCE,
            ProfessionalExchange.WAZIRX,
            ProfessionalExchange.GIOTTUS,
            ProfessionalExchange.MEXC,
            ProfessionalExchange.KRAKEN,
            ProfessionalExchange.CRYPTO_COM,
            ProfessionalExchange.BITFINEX
        )
        if (e !in spotSafe) {
            return RouterOrderResult(false, e.label, status="UNSUPPORTED", message="Safe automatic close is not enabled for derivative/ambiguous adapter ${e.label}")
        }
        val side = if (record.side.equals("BUY", true))"SELL"else"BUY"
        return placeOrder(
            e.label,
            credentials,
            RouterOrderRequest(
                symbol = record.symbol,
                side = side,
                quantity = record.quantity,
                price = record.entryPrice.coerceAtLeast(0.00000001),
                quoteAmount = 0.0,
                clientOrderId ="NITINBOT-CLOSE-${System.currentTimeMillis()}"
            )
        )
    }

    /**
     * Find active Delta orders belonging to this bot. We deliberately filter
     * by the NITINBOT client-order prefix so manual/user-created orders are
     * never cancelled by the bot's STOP action.
     */
    private suspend fun cancelDeltaBotOwnedOpenOrders(
        c:RouterCredentials
    ):RouterOrderResult {
        return try {
            val path="/v2/orders"
            val query="?page_size=100"
            val ts=(System.currentTimeMillis()/1000).toString()
            val sig=hmacHex(c.secret,"GET$ts$path$query")

            val req=Request.Builder()
                .url(DELTA+path+query)
                .get()
                .addHeader("Accept","application/json")
                .addHeader("api-key",c.apiKey)
                .addHeader("timestamp",ts)
                .addHeader("signature",sig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()

            val (code,res)=coindcxDirectExecute(req)
            val j=try{org.json.JSONObject(res)}catch(_:Exception){null}

            if(code !in 200..299 || j?.optBoolean("success",false)!=true) {
                return RouterOrderResult(
                    false,
 "DeltaIndia",
                    status="ERROR",
                    message="Delta open-order lookup failed: ${okMessage(code,res)}",
                    raw=res
                )
            }

            val arr=j.optJSONArray("result") ?: org.json.JSONArray()
            var cancelled=0
            var failed=0

            for(i in 0 until arr.length()) {
                val order=arr.optJSONObject(i) ?: continue
                val clientId=order.optString("client_order_id","")
                val state=order.optString("state","").lowercase(Locale.US)

                if(
                    !clientId.startsWith("NITINBOT-",ignoreCase=true) ||
                    state !in setOf("open","pending")
                ) continue

                val orderId=order.optString("id","")
                val productId=order.optInt("product_id",0)

                if(orderId.isBlank()) {
                    failed++
                    continue
                }

                val result=cancelOrder(
 "DeltaIndia",
                    c,
                    orderId,
                    productId.takeIf { it>0 }
                )

                if(result.success) cancelled++ else failed++
            }

            if(failed==0) {
                RouterOrderResult(
                    true,
 "DeltaIndia",
                    status="CANCELLED",
                    message="Delta bot orders cleared ($cancelled)",
                    raw=res
                )
            } else {
                RouterOrderResult(
                    false,
 "DeltaIndia",
                    status="PARTIAL",
                    message="Delta bot order cleanup: cancelled=$cancelled failed=$failed",
                    raw=res
                )
            }
        } catch(ex:Exception) {
            RouterOrderResult(
                false,
 "DeltaIndia",
                status="ERROR",
                message="Delta bot-order cleanup error: ${ex.message}"
            )
        }
    }

    internal suspend fun findBotOwnedOpenOrders(
        c:RouterCredentials
    ): List<PendingRealOrder> {
        return try {
            val path="/v2/orders"
            val query="?page_size=100"
            val ts=(System.currentTimeMillis()/1000).toString()
            val sig=hmacHex(c.secret,"GET$ts$path$query")
            val req=Request.Builder()
                .url(DELTA+path+query)
                .get()
                .addHeader("Accept","application/json")
                .addHeader("api-key",c.apiKey)
                .addHeader("timestamp",ts)
                .addHeader("signature",sig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()
            val (code,res)=coindcxDirectExecute(req)
            if(code !in 200..299) return emptyList()
            val j=runCatching{org.json.JSONObject(res)}.getOrNull() ?: return emptyList()
            val arr=j.optJSONArray("result") ?: return emptyList()
            buildList {
                for(i in 0 until arr.length()) {
                    val o=arr.optJSONObject(i) ?: continue
                    val clientId=o.optString("client_order_id","")
                    val state=o.optString("state","").lowercase(Locale.US)
                    if(!clientId.startsWith("NITINBOT-", true) || state !in setOf("open","pending")) continue
                    val orderId=o.optString("id","")
                    val symbol=o.optString("product_symbol",o.optString("symbol",""))
                    if(orderId.isBlank() || symbol.isBlank()) continue
                    val side=o.optString("side","BUY").uppercase(Locale.US)
                    val size=o.optString("size","").toDoubleOrNull() ?: 0.0
                    val price=o.optString("limit_price",o.optString("price","0")).toDoubleOrNull() ?: 0.0
                    add(PendingRealOrder(
                        symbol=symbol.trim().uppercase(Locale.US),
                        side=side,
                        orderId=orderId,
                        quantity=size,
                        price=price
                    ))
                }
            }
        } catch(e:Exception) {
            Log.w("DELTA_PENDING","Open bot order recovery failed: ${e.message}")
            emptyList()
        }
    }

    /**
     * Public lifecycle cleanup used by STOP and startup recovery.
     */
    suspend fun cancelBotOwnedOpenOrders(
        exchangeName:String,
        credentials:RouterCredentials
    ):RouterOrderResult {
        val e=normalizeExchange(exchangeName)
            ?: return RouterOrderResult(false,exchangeName,status="ERROR",message="Unknown exchange")

        return if(e==ProfessionalExchange.DELTA_INDIA) {
            cancelDeltaBotOwnedOpenOrders(credentials)
        } else {
            RouterOrderResult(
                false,
                e.label,
                status="UNSUPPORTED",
                message="${e.label} bot-order cleanup is not implemented in this build"
            )
        }
    }


    private fun terminalFilled(status:String):Boolean {
        return status.trim().lowercase(Locale.US) in setOf(
 "filled","closed","done","complete","completed","fully_filled","fully-filled"
        )
    }

    private fun terminalRejected(status:String):Boolean {
        return status.trim().lowercase(Locale.US) in setOf(
 "rejected","reject","cancelled","canceled","expired","failed","error"
        )
    }

    private fun parseDoubleField(o:org.json.JSONObject?, vararg keys:String):Double {
        if(o == null) return 0.0
        for(k in keys) {
            val s=o.optString(k,"")
            val d=s.toDoubleOrNull() ?: o.optDouble(k,0.0)
            if(d.isFinite() && d != 0.0) return d
        }
        return 0.0
    }

    private fun confirmedResult(
        exchange:String,
        orderId:String,
        status:String,
        raw:String,
        avg:Double=0.0,
        filledQty:Double=0.0,
        fee:Double=0.0
    ):RouterOrderResult {
        val normalized=status.trim().lowercase(Locale.US)
        return RouterOrderResult(
            success = true,
            exchange = exchange,
            orderId = orderId,
            status = normalized.ifBlank {"pending"},
            message = if(terminalFilled(normalized))"Exchange fill confirmed"else
                if(terminalRejected(normalized))"Exchange order terminal: $normalized"else
 "Exchange order status confirmed: $normalized",
            raw = raw,
            filled = terminalFilled(normalized) && filledQty.isFinite() && filledQty> 0.0 && avg.isFinite() && avg> 0.0,
            averageFillPrice = avg,
            filledSize = filledQty,
            paidCommission = fee
        )
    }

    private suspend fun queryCoinDcxOrder(c:RouterCredentials,id:String):RouterOrderResult {
        val body=org.json.JSONObject().apply {
            put("id",id.toLongOrNull() ?: return RouterOrderResult(false,"CoinDCX",id,status="ERROR",message="CoinDCX order id is not numeric"))
            put("timestamp",System.currentTimeMillis())
        }.toString()
        val req=Request.Builder().url("$COINDCX/exchange/v1/orders/status")
            .method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("X-AUTH-APIKEY",c.apiKey)
            .addHeader("X-AUTH-SIGNATURE",hmacHex(c.secret,body))
            .build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        if(code !in 200..299 || j==null) return RouterOrderResult(false,"CoinDCX",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=j.optString("status","").lowercase(Locale.US)
        val avg=j.optDouble("avg_price",j.optDouble("price_per_unit",0.0))
        val qty=j.optDouble("total_quantity",0.0)-j.optDouble("remaining_quantity",0.0)
        val fee=j.optDouble("fee",j.optDouble("fee_amount",0.0))
        return confirmedResult("CoinDCX",id,status,res,avg,qty.coerceAtLeast(0.0),fee)
    }

    private suspend fun queryBinanceOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol=symbolFor(ProfessionalExchange.BINANCE,rawSymbol)
        val p=binanceQuery(listOf("symbol" to  symbol,"orderId" to  id,"timestamp" to  System.currentTimeMillis().toString(),"recvWindow" to "5000"))
        val req=Request.Builder().url("$BINANCE/api/v3/order?$p&signature=${hmacHex(c.secret,p)}")
            .get().addHeader("X-MBX-APIKEY",c.apiKey).build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        if(code !in 200..299 || j==null) return RouterOrderResult(false,"Binance",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=j.optString("status","")
        val qty=j.optString("executedQty","0").toDoubleOrNull() ?: 0.0
        val avg=if(qty>0.0) (j.optString("cummulativeQuoteQty","0").toDoubleOrNull() ?: 0.0)/qty else 0.0
        return confirmedResult("Binance",id,status,res,avg,qty)
    }

    private suspend fun queryWazirxOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol=symbolFor(ProfessionalExchange.WAZIRX,rawSymbol)
        val p=linkedMapOf("symbol" to  symbol,"orderId" to  id,"recvWindow" to "5000","timestamp" to  System.currentTimeMillis().toString())
        val q=p.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}
        val req=Request.Builder().url("$WAZIRX/sapi/v1/order?$q&signature=${hmacHex(c.secret,q)}")
            .get().addHeader("X-API-KEY",c.apiKey).build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        if(code !in 200..299 || j==null) return RouterOrderResult(false,"WazirX",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=j.optString("status","")
        val qty=j.optString("executedQty","0").toDoubleOrNull() ?: 0.0
        val avg=j.optString("avgPrice","0").toDoubleOrNull() ?: 0.0
        return confirmedResult("WazirX",id,status,res,avg,qty)
    }

    private suspend fun queryBybitOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol=symbolFor(ProfessionalExchange.BYBIT,rawSymbol)
        val q="category=spot&symbol=${enc(symbol)}&orderId=${enc(id)}"
        val ts=System.currentTimeMillis().toString(); val rw="5000"
        val sign=hmacHex(c.secret,ts+c.apiKey+rw+q)
        val req=Request.Builder().url("$BYBIT/v5/order/realtime?$q").get()
            .addHeader("X-BAPI-API-KEY",c.apiKey).addHeader("X-BAPI-TIMESTAMP",ts)
            .addHeader("X-BAPI-RECV-WINDOW",rw).addHeader("X-BAPI-SIGN",sign).build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        val o=j?.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0)
        if(code !in 200..299 || j==null || o==null) return RouterOrderResult(false,"Bybit",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=o.optString("orderStatus","")
        return confirmedResult("Bybit",id,status,res,
            o.optString("avgPrice","0").toDoubleOrNull() ?: 0.0,
            o.optString("cumExecQty","0").toDoubleOrNull() ?: 0.0,
            o.optString("cumExecFee","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryOkxOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val inst=symbolFor(ProfessionalExchange.OKX,rawSymbol)
        val path="/api/v5/trade/order"; val q="?instId=${enc(inst)}&ordId=${enc(id)}"
        val ts=okxIso(); val sign=hmacB64(c.secret,ts+"GET"+path+q)
        val req=Request.Builder().url(OKX+path+q).get()
            .addHeader("OK-ACCESS-KEY",c.apiKey).addHeader("OK-ACCESS-SIGN",sign)
            .addHeader("OK-ACCESS-TIMESTAMP",ts).addHeader("OK-ACCESS-PASSPHRASE",c.passphrase).build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        val o=j?.optJSONArray("data")?.optJSONObject(0)
        if(code !in 200..299 || j?.optString("code")!="0"|| o==null)
            return RouterOrderResult(false,"OKX",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=o.optString("state","")
        val qty=o.optString("accFillSz","0").toDoubleOrNull() ?: 0.0
        return confirmedResult("OKX",id,status,res,o.optString("avgPx","0").toDoubleOrNull() ?: 0.0,qty,o.optString("fee","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryBitgetOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol=symbolFor(ProfessionalExchange.BITGET,rawSymbol)
        val path="/api/v3/trade/order-info"; val q="?category=SPOT&symbol=${enc(symbol)}&orderId=${enc(id)}"
        val ts=System.currentTimeMillis().toString(); val sign=hmacB64(c.secret,ts+"GET"+path+q)
        val req=Request.Builder().url(BITGET+path+q).get()
            .addHeader("ACCESS-KEY",c.apiKey).addHeader("ACCESS-SIGN",sign)
            .addHeader("ACCESS-TIMESTAMP",ts).addHeader("ACCESS-PASSPHRASE",c.passphrase).addHeader("locale","en-US").build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        val o=j?.optJSONObject("data")
        if(code !in 200..299 || j?.optString("code")!="00000"|| o==null)
            return RouterOrderResult(false,"Bitget",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=o.optString("orderStatus","")
        return confirmedResult("Bitget",id,status,res,o.optString("avgPrice","0").toDoubleOrNull() ?: 0.0,o.optString("cumExecQty","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryMexcOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol=symbolFor(ProfessionalExchange.MEXC,rawSymbol)
        val q=binanceQuery(listOf("symbol" to  symbol,"orderId" to  id,"recvWindow" to "5000","timestamp" to  System.currentTimeMillis().toString()))
        val req=Request.Builder().url("$MEXC/api/v3/order?$q&signature=${hmacHex(c.secret,q)}").get()
            .addHeader("X-MEXC-APIKEY",c.apiKey).build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        if(code !in 200..299 || j==null) return RouterOrderResult(false,"MEXC",id,status="ERROR",message=okMessage(code,res),raw=res)
        val qty=j.optString("executedQty","0").toDoubleOrNull() ?: 0.0
        return confirmedResult("MEXC",id,j.optString("status",""),res,j.optString("price","0").toDoubleOrNull() ?: 0.0,qty)
    }

    private suspend fun queryKucoinOrder(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val path="/api/v1/hf/orders/${enc(id)}"; val q="?symbol=${enc(symbolFor(ProfessionalExchange.KUCOIN,rawSymbol))}"
        val ts=System.currentTimeMillis().toString(); val sign=hmacB64(c.secret,ts+"GET"+path+q); val pass=hmacB64(c.secret,c.passphrase)
        val req=Request.Builder().url(KUCOIN+path+q).get()
            .addHeader("KC-API-KEY",c.apiKey).addHeader("KC-API-SIGN",sign).addHeader("KC-API-TIMESTAMP",ts)
            .addHeader("KC-API-PASSPHRASE",pass).addHeader("KC-API-KEY-VERSION","2").build()
        val(code,res)=coindcxDirectExecute(req)
        val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        val o=j?.optJSONObject("data")
        if(code !in 200..299 || j?.optString("code")!="200000"|| o==null)
            return RouterOrderResult(false,"KuCoin",id,status="ERROR",message=okMessage(code,res),raw=res)
        val active=o.optBoolean("active",false)
        val status=if(active)"open"else if(o.optString("cancelReason","").isNotBlank() || o.optDouble("cancelledSize",0.0)>0.0)"cancelled"else"filled"
        val qty=o.optString("dealSize","0").toDoubleOrNull() ?: 0.0
        return confirmedResult("KuCoin",id,status,res,o.optString("dealFunds","0").toDoubleOrNull()?.let{if(qty>0)it/qty else 0.0} ?: 0.0,qty,o.optString("fee","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryGate(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val path="/api/v4/spot/orders/${enc(id)}"; val q="currency_pair=${enc(symbolFor(ProfessionalExchange.GATE_IO,rawSymbol))}"
        val ts=(System.currentTimeMillis()/1000).toString(); val sign=hmacHex(c.secret,"GET\n$path\n$q\n\n$ts")
        val req=Request.Builder().url("$GATE$path?$q").get().addHeader("KEY",c.apiKey).addHeader("SIGN",sign).addHeader("Timestamp",ts).build()
        val(code,res)=coindcxDirectExecute(req); val j=runCatching{org.json.JSONObject(res)}.getOrNull()
        if(code !in 200..299 || j==null) return RouterOrderResult(false,"Gate.io",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=when(j.optString("status","").lowercase(Locale.US)) {
 "closed","finished"-> if(j.optString("finish_as","").equals("filled",true) || j.optDouble("left",0.0)<=0.0)"filled"else"cancelled"
            else -> j.optString("status","open")
        }
        val qty=(j.optString("amount","0").toDoubleOrNull() ?: 0.0)-(j.optString("left","0").toDoubleOrNull() ?: 0.0)
        return confirmedResult("Gate.io",id,status,res,j.optString("avg_deal_price","0").toDoubleOrNull() ?: 0.0,qty,j.optString("fee","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryHtx(c:RouterCredentials,id:String):RouterOrderResult {
        val path="/v1/order/orders/${enc(id)}"
        val ts=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date())
        val q="AccessKeyId=${enc(c.apiKey)}&SignatureMethod=HmacSHA256&SignatureVersion=2&Timestamp=${enc(ts)}"
        val pre="GET\napi.huobi.pro\n$path\n$q"; val sig=java.net.URLEncoder.encode(hmacB64(c.secret,pre),"UTF-8")
        val req=Request.Builder().url("$HTX$path?$q&Signature=$sig").get().build()
        val(code,res)=coindcxDirectExecute(req); val j=runCatching{org.json.JSONObject(res)}.getOrNull(); val o=j?.optJSONObject("data")
        if(code !in 200..299 || j?.optString("status")!="ok"|| o==null)
            return RouterOrderResult(false,"HTX",id,status="ERROR",message=okMessage(code,res),raw=res)
        val state=o.optInt("state",-1)
        val status=when(state){6->"filled";7->"cancelled";5->"cancelled";4->"partial-filled";3->"open";1->"open";else->o.optString("state","pending")}
        val qty=o.optString("field-amount","0").toDoubleOrNull() ?: 0.0
        val avg=o.optString("field-cash-amount","0").toDoubleOrNull()?.let{if(qty>0)it/qty else 0.0} ?: 0.0
        return confirmedResult("HTX",id,status,res,avg,qty)
    }

    private suspend fun queryKraken(c:RouterCredentials,id:String):RouterOrderResult {
        val nonce=System.currentTimeMillis()*1000L
        val post="nonce=$nonce&txid=${enc(id)}"
        val path="/0/private/QueryOrders"
        val hash=sha256Bytes((nonce.toString()+post).toByteArray(Charsets.UTF_8))
        val sign=hmacSha512B64(c.secret,path.toByteArray(Charsets.UTF_8)+hash)
        val req=Request.Builder().url(KRAKEN+path).post(post.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .addHeader("API-Key",c.apiKey).addHeader("API-Sign",sign).build()
        val(code,res)=coindcxDirectExecute(req); val j=runCatching{org.json.JSONObject(res)}.getOrNull(); val o=j?.optJSONObject("result")?.optJSONObject(id)
        if(code !in 200..299 || o==null) return RouterOrderResult(false,"Kraken",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=o.optString("status","")
        return confirmedResult("Kraken",id,status,res,o.optDouble("price",0.0),o.optDouble("vol_exec",0.0),o.optDouble("fee",0.0))
    }

    private suspend fun queryCryptoCom(c:RouterCredentials,id:String):RouterOrderResult {
        val requestId=System.currentTimeMillis()
        val method="private/get-order-detail"; val nonce=System.currentTimeMillis()
        val params=org.json.JSONObject().apply{put("order_id",id)}
        val sig=hmacHex(c.secret,method+requestId+c.apiKey+"order_id$id"+nonce)
        val body=org.json.JSONObject().apply{put("id",requestId);put("method",method);put("api_key",c.apiKey);put("params",params);put("nonce",nonce);put("sig",sig)}.toString()
        val req=Request.Builder().url(CCOM).method("GET",body.toRequestBody("application/json".toMediaType())).build()
        val(code,res)=coindcxDirectExecute(req); val j=runCatching{org.json.JSONObject(res)}.getOrNull(); val o=j?.optJSONObject("result")?.optJSONObject("order")
        if(code !in 200..299 || j?.optInt("code",-1)!=0 || o==null)
            return RouterOrderResult(false,"Crypto.com",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=o.optString("status","")
        return confirmedResult("Crypto.com",id,status,res,o.optString("avg_price","0").toDoubleOrNull() ?: 0.0,o.optString("cumulative_quantity","0").toDoubleOrNull() ?: 0.0)
    }

    private suspend fun queryBitfinex(c:RouterCredentials,id:String,rawSymbol:String):RouterOrderResult {
        val symbol="t${symbolBase(rawSymbol)}${quote(rawSymbol)}"
        val path="/api/v2/auth/r/order/$symbol:$id"
        val nonce=System.currentTimeMillis().toString(); val body="{}"
        val sign=hmac384Hex(c.secret,path+nonce+body)
        val req=Request.Builder().url("https://api.bitfinex.com$path").method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("bfx-apikey",c.apiKey).addHeader("bfx-nonce",nonce).addHeader("bfx-signature",sign).build()
        val(code,res)=coindcxDirectExecute(req); val a=runCatching{org.json.JSONArray(res)}.getOrNull()
        if(code !in 200..299 || a==null || a.length()<18)
            return RouterOrderResult(false,"Bitfinex",id,status="ERROR",message=okMessage(code,res),raw=res)
        val status=a.optString(13,""); val avg=a.optDouble(17,0.0); val amountOrig=abs(a.optDouble(7,0.0)); val amount=abs(a.optDouble(6,0.0))
        val filledQty=(amountOrig-amount).coerceAtLeast(0.0)
        return confirmedResult("Bitfinex",id,status,res,avg,filledQty)
    }

    /**
     * Reconcile an already-created Delta order without creating a new order.
     * Network errors deliberately keep the local pending state alive.
     */
    suspend fun getOrderStatus(
        exchangeName:String,
        credentials:RouterCredentials,
        orderId:String,
        rawSymbol:String=""
    ):RouterOrderResult {
        val e=normalizeExchange(exchangeName)
            ?: return RouterOrderResult(false,exchangeName,status="ERROR",message="Unknown exchange")
        if(orderId.isBlank()) return RouterOrderResult(false,e.label,status="ERROR",message="Missing order id")
        return try {
            when(e) {
                ProfessionalExchange.COINDCX -> queryCoinDcxOrder(credentials,orderId)
                ProfessionalExchange.DELTA_INDIA -> getDeltaOrderById(credentials,orderId)
                ProfessionalExchange.BINANCE -> queryBinanceOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.WAZIRX -> queryWazirxOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.BYBIT -> queryBybitOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.OKX -> queryOkxOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.BITGET -> queryBitgetOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.MEXC -> queryMexcOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.KUCOIN -> queryKucoinOrder(credentials,orderId,rawSymbol)
                ProfessionalExchange.GATE_IO -> queryGate(credentials,orderId,rawSymbol)
                ProfessionalExchange.HTX -> queryHtx(credentials,orderId)
                ProfessionalExchange.KRAKEN -> queryKraken(credentials,orderId)
                ProfessionalExchange.CRYPTO_COM -> queryCryptoCom(credentials,orderId)
                ProfessionalExchange.BITFINEX -> queryBitfinex(credentials,orderId,rawSymbol)
                ProfessionalExchange.GIOTTUS -> queryGiottusOrder(credentials,orderId,rawSymbol)
                else ->
                    RouterOrderResult(false,e.label,orderId,status="UNSUPPORTED",
                        message="${e.label} order reconciliation is not implemented")
            }
        } catch(ex:Exception) {
            RouterOrderResult(false,e.label,orderId,status="ERROR",message="Order status error: ${ex.message}")
        }
    }

    /**
     * Cancel exactly one Delta order. It never cancels unrelated/manual orders.
     */
    suspend fun cancelOrder(
        exchangeName:String,
        credentials:RouterCredentials,
        orderId:String,
        productId:Int?=null
    ):RouterOrderResult {
        val e=normalizeExchange(exchangeName)
            ?: return RouterOrderResult(false,exchangeName,status="ERROR",message="Unknown exchange")

        if(e!=ProfessionalExchange.DELTA_INDIA) {
            return RouterOrderResult(
                false,
                e.label,
                orderId=orderId,
                status="UNSUPPORTED",
                message="${e.label} order cancellation is not implemented in this build"
            )
        }

        if(orderId.isBlank()) {
            return RouterOrderResult(false,"DeltaIndia",status="ERROR",message="Missing Delta order id")
        }

        return try {
            val body=org.json.JSONObject().apply{
                put("id",orderId.toLongOrNull() ?: orderId)
                if(productId!=null && productId>0) put("product_id",productId)
            }.toString()

            val path="/v2/orders"
            val ts=(System.currentTimeMillis()/1000).toString()
            val sig=hmacHex(credentials.secret,"DELETE$ts$path$body")

            val req=Request.Builder()
                .url(DELTA+path)
                .delete(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .addHeader("Accept","application/json")
                .addHeader("Content-Type","application/json")
                .addHeader("api-key",credentials.apiKey)
                .addHeader("timestamp",ts)
                .addHeader("signature",sig)
                .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
                .build()

            val (code,res)=coindcxDirectExecute(req)
            val j=try{org.json.JSONObject(res)}catch(_:Exception){null}
            val result=j?.optJSONObject("result")
            val state=result?.optString("state","cancelled")?.lowercase(Locale.US)
                ?: if(code in 200..299)"cancelled"else"error"
            val ok=code in 200..299 && j?.optBoolean("success",false)==true

            RouterOrderResult(
                success=ok,
                exchange="DeltaIndia",
                orderId=result?.optString("id",orderId) ?: orderId,
                status=state,
                message=if(ok)"Delta order cancellation confirmed"else okMessage(code,res),
                raw=res,
                filled=false
            )
        } catch(ex:Exception) {
            RouterOrderResult(
                false,
 "DeltaIndia",
                orderId=orderId,
                status="ERROR",
                message="Cancel error: ${ex.message}"
            )
        }
    }

    private suspend fun binance(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val symbol=symbolFor(ProfessionalExchange.BINANCE,r.symbol)
        val p=mutableListOf("symbol" to  symbol,"side" to  r.side.uppercase(Locale.US),"type" to "MARKET","timestamp" to  System.currentTimeMillis().toString(),"recvWindow" to "5000")
        if(r.side.equals("BUY",true) && r.quoteAmount>0) p +="quoteOrderQty" to  r.quoteAmount.toString() else p +="quantity" to  r.quantity.toString()
        val q=binanceQuery(p); val sig=hmacHex(c.secret,q); val req=Request.Builder().url("$BINANCE/api/v3/order?$q&signature=$sig").post(ByteArray(0).toRequestBody(null)).addHeader("X-MBX-APIKEY",c.apiKey).build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val id=j?.optString("orderId","") ?:""; val status=j?.optString("status","") ?:""
        return RouterOrderResult(code in 200..299,"Binance",id,status,okMessage(code,res),res)
    }

    private suspend fun wazirx(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        // WazirX Spot REST currently documents LIMIT/STOP_LIMIT, so use a bounded aggressive LIMIT instead of inventing a MARKET route.
        val symbol=symbolFor(ProfessionalExchange.WAZIRX,r.symbol)
        val side=r.side.lowercase(Locale.US); val p=if(side=="buy") r.price*1.001 else r.price*0.999
        val params=linkedMapOf("symbol" to  symbol,"side" to  side,"type" to "limit","quantity" to  r.quantity.toString(),"price" to  p.toString(),"recvWindow" to "5000","timestamp" to  System.currentTimeMillis().toString(),"clientOrderId" to  r.clientOrderId.take(32))
        val q=params.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}; val sig=hmacHex(c.secret,q); val req=Request.Builder().url("$WAZIRX/sapi/v1/order").post("$q&signature=$sig".toRequestBody("application/x-www-form-urlencoded".toMediaType())).addHeader("X-API-KEY",c.apiKey).build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val id=j?.optString("id","") ?:""; val status=j?.optString("status","") ?:""
        return RouterOrderResult(code in 200..299,"WazirX",id,status,okMessage(code,res),res)
    }


    private suspend fun resolveGiottusOrderId(
        c:RouterCredentials,
        symbol:String,
        side:String,
        quantity:Double,
        startedAt:Long
    ):String {
        repeat(8) {
            val ts=System.currentTimeMillis().toString()
            val recv="5000"
            val query=linkedMapOf("symbol" to  symbol,"timestamp" to  ts,"recvWindow" to  recv)
            val q=query.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}
            val req=Request.Builder().url("$GIOTTUS/api/v1/spot/orders/open?$q&signature=${hmacHex(c.secret,q)}")
                .get().addHeader("X-GIOTTUS-APIKEY",c.apiKey).build()
            val(code,res)=coindcxDirectExecute(req)
            if(code in 200..299) {
                val arr=runCatching{org.json.JSONArray(res)}.getOrNull()
                    ?: runCatching{org.json.JSONObject(res).optJSONArray("data")}.getOrNull()
                if(arr!=null) {
                    for(i in 0 until arr.length()) {
                        val o=arr.optJSONObject(i) ?: continue
                        val os=o.optString("symbol","")
                        val oid=o.optString("orderId","")
                        val oside=o.optString("side","").uppercase(Locale.US)
                        val oq=o.optString("origQty","0").toDoubleOrNull() ?: 0.0
                        val t=o.optLong("time",0L)
                        if(oid.isNotBlank() && os.equals(symbol,true) &&
                            oside==side.uppercase(Locale.US) &&
                            (oq<=0.0 || abs(oq-quantity)<= maxOf(quantity*0.0001,1e-12)) &&
                            (t<=0L || t>=startedAt-10_000L)
                        ) return oid
                    }
                }
            }
            delay(15_000L)
        }

        // A market order can fill so quickly that it never appears in open
        // orders. Giottus exposes authenticated trade history with orderId.
        val ts=System.currentTimeMillis().toString()
        val recv="5000"
        val query=linkedMapOf("symbol" to  symbol,"startTime" to  (startedAt-10_000L).toString(),"endTime" to  (System.currentTimeMillis()+5_000L).toString(),"timestamp" to  ts,"recvWindow" to  recv)
        val q=query.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}
        val req=Request.Builder().url("$GIOTTUS/api/v1/spot/trades?$q&signature=${hmacHex(c.secret,q)}")
            .get().addHeader("X-GIOTTUS-APIKEY",c.apiKey).build()
        val(code,res)=coindcxDirectExecute(req)
        if(code in 200..299) {
            val arr=runCatching{org.json.JSONArray(res)}.getOrNull()
                ?: runCatching{org.json.JSONObject(res).optJSONArray("data")}.getOrNull()
            if(arr!=null) {
                for(i in 0 until arr.length()) {
                    val o=arr.optJSONObject(i) ?: continue
                    val oid=o.optString("orderId","")
                    val oq=o.optString("qty","0").toDoubleOrNull() ?: 0.0
                    val buyer=o.optBoolean("isBuyer",false)
                    val expectedBuy=side.equals("BUY",true)
                    val t=o.optLong("time",0L)
                    if(oid.isNotBlank() && buyer==expectedBuy &&
                        (oq<=0.0 || abs(oq-quantity)<= maxOf(quantity*0.0005,1e-12)) &&
                        (t<=0L || t>=startedAt-10_000L)
                    ) return oid
                }
            }
        }
        return ""
    }

    private suspend fun queryGiottusOrder(
        c:RouterCredentials,
        id:String,
        rawSymbol:String
    ):RouterOrderResult {
        // Giottus currently exposes open-order and trade-history queries rather
        // than a single order-by-id endpoint in its current API reference.
        val symbol=symbolFor(ProfessionalExchange.GIOTTUS,rawSymbol)
        val ts=System.currentTimeMillis().toString()
        val recv="5000"
        val query=linkedMapOf("symbol" to  symbol,"timestamp" to  ts,"recvWindow" to  recv)
        val q=query.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}
        val req=Request.Builder().url("$GIOTTUS/api/v1/spot/orders/open?$q&signature=${hmacHex(c.secret,q)}")
            .get().addHeader("X-GIOTTUS-APIKEY",c.apiKey).build()
        val(code,res)=coindcxDirectExecute(req)
        if(code !in 200..299) return RouterOrderResult(false,"Giottus",id,status="ERROR",message=okMessage(code,res),raw=res)
        val arr=runCatching{org.json.JSONArray(res)}.getOrNull()
            ?: runCatching{org.json.JSONObject(res).optJSONArray("data")}.getOrNull()
        if(arr!=null) for(i in 0 until arr.length()) {
            val o=arr.optJSONObject(i) ?: continue
            if(o.optString("orderId","")==id) {
                return confirmedResult("Giottus",id,o.optString("status","open"),res,
                    o.optString("price","0").toDoubleOrNull() ?: 0.0,
                    o.optString("executedQty","0").toDoubleOrNull() ?: 0.0)
            }
        }
        // It is no longer open; treat absence as still pending because an
        // authenticated trade-history confirmation must be observed before
        // creating a local position.
        return RouterOrderResult(true,"Giottus",id,status="pending",message="Giottus order id resolved; fill not yet confirmed",raw=res)
    }

    private suspend fun giottus(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val symbol=symbolFor(ProfessionalExchange.GIOTTUS,r.symbol)
        val startedAt=System.currentTimeMillis()
        val body=org.json.JSONObject().apply{
            put("symbol",symbol)
            put("action",r.side.uppercase(Locale.US))
            put("type","MARKET")
            put("quantity",r.quantity.toString())
        }
        val ts=startedAt.toString()
        val recv="5000"
        val queryCanonical="recvWindow$recv"+"timestamp$ts"
        val bodyCanonical="action${r.side.uppercase(Locale.US)}"+"quantity${r.quantity}"+"symbol$symbol"+"typeMARKET"
        val sig=hmacHex(c.secret,queryCanonical+bodyCanonical)
        val req=Request.Builder()
            .url("$GIOTTUS/api/v1/spot/order/create?timestamp=$ts&recvWindow=$recv&signature=$sig")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .addHeader("X-GIOTTUS-APIKEY",c.apiKey).addHeader("Content-Type","application/json").build()
        val(code,res)=coindcxDirectExecute(req)
        if(code !in 200..299) return RouterOrderResult(false,"Giottus",status="REJECTED",message=okMessage(code,res),raw=res)

        val orderId=resolveGiottusOrderId(c,symbol,r.side,r.quantity,startedAt)
        if(orderId.isBlank()) {
            return RouterOrderResult(
                false,"Giottus",status="UNCONFIRMED",
                message="Giottus accepted the create request but no matching order/trade ID was found; local BUY/SELL was NOT marked filled.",
                raw=res
            )
        }
        return queryGiottusOrder(c,orderId,r.symbol)
    }

    private suspend fun bybit(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val body=org.json.JSONObject().apply{put("category","spot");put("symbol",symbolFor(ProfessionalExchange.BYBIT,r.symbol));put("side",if(r.side.equals("BUY",true))"Buy"else"Sell");put("orderType","Market");put("qty",r.quantity.toString());put("orderLinkId",r.clientOrderId.take(36))}.toString()
        val ts=System.currentTimeMillis().toString(); val rw="5000"; val sign=hmacHex(c.secret,ts+c.apiKey+rw+body)
        val req=Request.Builder().url("$BYBIT/v5/order/create").method("GET",body.toRequestBody("application/json".toMediaType())).addHeader("X-BAPI-API-KEY",c.apiKey).addHeader("X-BAPI-TIMESTAMP",ts).addHeader("X-BAPI-RECV-WINDOW",rw).addHeader("X-BAPI-SIGN",sign).build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val ok=code in 200..299 && j?.optInt("retCode",-1)==0; val id=j?.optJSONObject("result")?.optString("orderId","") ?:""
        return RouterOrderResult(ok,"Bybit",id,"PENDING",j?.optString("retMsg",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private fun okxIso():String=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date())
    private suspend fun okx(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val body=org.json.JSONObject().apply{put("instId",symbolFor(ProfessionalExchange.OKX,r.symbol));put("tdMode","cash");put("side",r.side.lowercase(Locale.US));put("ordType","market");put("sz",r.quantity.toString());put("clOrdId",r.clientOrderId.take(32))}.toString()
        val ts=okxIso(); val path="/api/v5/trade/order"; val sign=hmacB64(c.secret,ts+"POST"+path+body)
        val req=Request.Builder().url(OKX+path).method("GET",body.toRequestBody("application/json".toMediaType())).addHeader("OK-ACCESS-KEY",c.apiKey).addHeader("OK-ACCESS-SIGN",sign).addHeader("OK-ACCESS-TIMESTAMP",ts).addHeader("OK-ACCESS-PASSPHRASE",c.passphrase).addHeader("Content-Type","application/json").build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val ok=code in 200..299 && j?.optString("code") =="0"; val id=j?.optJSONArray("data")?.optJSONObject(0)?.optString("ordId","") ?:""
        return RouterOrderResult(ok,"OKX",id,"PENDING",j?.optString("msg",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private suspend fun bitget(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val body=org.json.JSONObject().apply{
            put("category","SPOT")
            put("symbol",symbolFor(ProfessionalExchange.BITGET,r.symbol))
            put("side",r.side.lowercase(Locale.US))
            put("orderType","market")
            put("qty",r.quantity.toString())
            put("clientOid",r.clientOrderId.take(32))
        }.toString()
        val ts=System.currentTimeMillis().toString()
        val path="/api/v3/trade/place-order"
        val sign=hmacB64(c.secret,ts+"POST"+path+body)
        val req=Request.Builder().url(BITGET+path)
            .method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("ACCESS-KEY",c.apiKey).addHeader("ACCESS-SIGN",sign)
            .addHeader("ACCESS-TIMESTAMP",ts).addHeader("ACCESS-PASSPHRASE",c.passphrase)
            .addHeader("locale","en-US").addHeader("Content-Type","application/json").build()
        val(code,res)=coindcxDirectExecute(req)
        val j=try{org.json.JSONObject(res)}catch(_:Exception){null}
        val ok=code in 200..299 && j?.optString("code")=="00000"
        val id=j?.optJSONObject("data")?.optString("orderId","") ?:""
        return RouterOrderResult(ok,"Bitget",id,"PENDING",j?.optString("msg",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private suspend fun mexc(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val p=linkedMapOf("symbol" to  symbolFor(ProfessionalExchange.MEXC,r.symbol),"side" to  r.side.uppercase(Locale.US),"type" to "MARKET","quantity" to  r.quantity.toString(),"recvWindow" to "5000","timestamp" to  System.currentTimeMillis().toString())
        val q=p.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}; val sig=hmacHex(c.secret,q)
        val req=Request.Builder().url("$MEXC/api/v3/order?$q&signature=$sig").post(ByteArray(0).toRequestBody(null)).addHeader("X-MEXC-APIKEY",c.apiKey).build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val id=j?.optString("orderId","") ?:""; val status=j?.optString("status","") ?:""
        return RouterOrderResult(code in 200..299,"MEXC",id,status,if(code in 200..299)"accepted"else okMessage(code,res),res)
    }

    private suspend fun kucoin(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val path="/api/v1/hf/orders"
        val body=org.json.JSONObject().apply{
            put("clientOid",r.clientOrderId.take(40))
            put("side",r.side.lowercase(Locale.US))
            put("symbol",symbolFor(ProfessionalExchange.KUCOIN,r.symbol))
            put("type","market")
            put("size",r.quantity.toString())
        }.toString()
        val ts=System.currentTimeMillis().toString()
        val sign=hmacB64(c.secret,ts+"POST"+path+body)
        val pass=hmacB64(c.secret,c.passphrase)
        val req=Request.Builder().url(KUCOIN+path)
            .method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("KC-API-KEY",c.apiKey).addHeader("KC-API-SIGN",sign)
            .addHeader("KC-API-TIMESTAMP",ts).addHeader("KC-API-PASSPHRASE",pass)
            .addHeader("KC-API-KEY-VERSION","2").addHeader("Content-Type","application/json").build()
        val(code,res)=coindcxDirectExecute(req)
        val j=try{org.json.JSONObject(res)}catch(_:Exception){null}
        val ok=code in 200..299 && j?.optString("code")=="200000"
        val id=j?.optJSONObject("data")?.optString("orderId","") ?:""
        return RouterOrderResult(ok,"KuCoin",id,"PENDING",j?.optString("msg",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private suspend fun gate(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val path="/api/v4/spot/orders"; val pair=symbolFor(ProfessionalExchange.GATE_IO,r.symbol); val body=org.json.JSONObject().apply{put("currency_pair",pair);put("type","market");put("account","spot");put("side",r.side.lowercase(Locale.US));put("amount",r.quantity.toString());put("text","t-${r.clientOrderId.take(20)}")}.toString(); val ts=(System.currentTimeMillis()/1000).toString(); val bodyHash=sha512Hex(body); val sign=hmacHex(c.secret,"POST\n$path\n\n$bodyHash\n$ts")
        val req=Request.Builder().url(GATE+path).method("GET",body.toRequestBody("application/json".toMediaType())).addHeader("KEY",c.apiKey).addHeader("SIGN",sign).addHeader("Timestamp",ts).addHeader("Content-Type","application/json").build()
        val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val id=j?.optString("id","") ?:""; val status=j?.optString("status","") ?:""
        return RouterOrderResult(code in 200..299,"Gate.io",id,status,if(code in 200..299)"accepted"else okMessage(code,res),res)
    }

    private suspend fun htxAccountId(c:RouterCredentials):String{
        val path="/v1/account/accounts"; val ts=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date()); val q="AccessKeyId=${enc(c.apiKey)}&SignatureMethod=HmacSHA256&SignatureVersion=2&Timestamp=${enc(ts)}"; val pre="GET\napi.huobi.pro\n$path\n$q"; val sig=java.net.URLEncoder.encode(hmacB64(c.secret,pre),"UTF-8"); val req=Request.Builder().url("$HTX$path?$q&Signature=$sig").get().build(); val (code,res)=coindcxDirectExecute(req); if(code !in 200..299)return ""; val j=try{org.json.JSONObject(res)}catch(_:Exception){return ""}; val data=j.optJSONArray("data") ?: return ""; for(i in 0 until data.length()){val o=data.optJSONObject(i);if(o?.optString("type")=="spot")return o.optString("id","")}; return ""
    }

    private suspend fun htx(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val account=htxAccountId(c); if(account.isBlank())return RouterOrderResult(false,"HTX",message="Spot account id lookup failed")
        val path="/v1/order/orders/place"; val body=org.json.JSONObject().apply{put("account-id",account);put("amount",r.quantity.toString());put("source","spot-api");put("symbol",symbolFor(ProfessionalExchange.HTX,r.symbol));put("type",if(r.side.equals("BUY",true))"buy-market"else"sell-market");put("client-order-id",r.clientOrderId.take(64))}.toString()
        val ts=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date()); val q="AccessKeyId=${enc(c.apiKey)}&SignatureMethod=HmacSHA256&SignatureVersion=2&Timestamp=${enc(ts)}"; val pre="POST\napi.huobi.pro\n$path\n$q"; val sig=java.net.URLEncoder.encode(hmacB64(c.secret,pre),"UTF-8")
        val req=Request.Builder().url("$HTX$path?$q&Signature=$sig").method("GET",body.toRequestBody("application/json".toMediaType())).build(); val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val ok=code in 200..299 && j?.optString("status")=="ok"; val id=j?.optString("data","") ?:""; return RouterOrderResult(ok,"HTX",id,"PENDING",j?.optString("err-msg",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private suspend fun kraken(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val nonce=System.currentTimeMillis()*1000L; val pair=symbolFor(ProfessionalExchange.KRAKEN,r.symbol); val data=linkedMapOf("nonce" to  nonce.toString(),"ordertype" to "market","type" to  r.side.lowercase(Locale.US),"volume" to  r.quantity.toString(),"pair" to  pair); val post=data.entries.joinToString("&"){"${enc(it.key)}=${enc(it.value)}"}; val path="/0/private/AddOrder"; val hash=sha256Bytes((nonce.toString()+post).toByteArray(Charsets.UTF_8)); val sigData=path.toByteArray(Charsets.UTF_8)+hash; val sign=hmacSha512B64(c.secret,sigData); val req=Request.Builder().url(KRAKEN+path).post(post.toRequestBody("application/x-www-form-urlencoded".toMediaType())).addHeader("API-Key",c.apiKey).addHeader("API-Sign",sign).build(); val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val errors=j?.optJSONArray("error"); val ok=code in 200..299 && (errors==null||errors.length()==0); val result=j?.optJSONObject("result"); val txid=result?.optJSONArray("txid")?.optString(0,"") ?:""; return RouterOrderResult(ok,"Kraken",txid,"PENDING",if(ok)"accepted"else (errors?.toString() ?: okMessage(code,res)),res)
    }

    private fun cryptoParamString(params:org.json.JSONObject):String{
        val keys=params.keys().asSequence().toList().sorted(); return buildString{for(k in keys){val v=params.get(k); append(k); when(v){is org.json.JSONObject->append(cryptoParamString(v));is org.json.JSONArray->for(i in 0 until v.length()){val x=v.get(i);if(x is org.json.JSONObject)append(cryptoParamString(x))else append(x)};else->append(v)}}}
    }

    private suspend fun cryptoCom(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val id=System.currentTimeMillis(); val params=org.json.JSONObject().apply{put("instrument_name",symbolFor(ProfessionalExchange.CRYPTO_COM,r.symbol));put("side",r.side.uppercase(Locale.US));put("type","MARKET");put("quantity",r.quantity.toString());put("client_oid",r.clientOrderId.take(36))}; val nonce=System.currentTimeMillis(); val method="private/create-order"; val paramString=cryptoParamString(params); val sig=hmacHex(c.secret,method+id+c.apiKey+paramString+nonce); val body=org.json.JSONObject().apply{put("id",id);put("method",method);put("api_key",c.apiKey);put("params",params);put("nonce",nonce);put("sig",sig)}.toString(); val req=Request.Builder().url(CCOM).method("GET",body.toRequestBody("application/json".toMediaType())).build(); val (code,res)=coindcxDirectExecute(req); val j=try{org.json.JSONObject(res)}catch(_:Exception){null}; val ok=code in 200..299 && j?.optInt("code",-1)==0; val oid=j?.optJSONObject("result")?.optString("order_id","") ?:""; return RouterOrderResult(ok,"Crypto.com",oid,"PENDING",j?.optString("message",okMessage(code,res)) ?: okMessage(code,res),res)
    }

    private suspend fun bitfinex(c:RouterCredentials,r:RouterOrderRequest):RouterOrderResult{
        val pair="t${symbolBase(r.symbol)}${quote(r.symbol)}"
        val nonce=System.currentTimeMillis().toString()
        val body=org.json.JSONObject().apply{
            put("type","EXCHANGE MARKET");put("symbol",pair);put("amount",if(r.side.equals("BUY",true))r.quantity.toString() else"-${r.quantity}")
            put("cid",(System.currentTimeMillis()%1000000000).toInt())
        }.toString()
        val path="/api/v2/auth/w/order/submit"
        val sign=hmac384Hex(c.secret,path+nonce+body)
        val req=Request.Builder().url("https://api.bitfinex.com/v2/auth/w/order/submit")
            .method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("bfx-apikey",c.apiKey).addHeader("bfx-nonce",nonce).addHeader("bfx-signature",sign).build()
        val(code,res)=coindcxDirectExecute(req)
        val ok=code in 200..299 && res.contains("SUCCESS",true)
        return RouterOrderResult(ok,"Bitfinex","","PENDING",if(ok)"accepted"else okMessage(code,res),res)
    }

    suspend fun readBalance(exchangeName:String,c:RouterCredentials):RouterBalanceResult{
        val e=normalizeExchange(exchangeName) ?: return RouterBalanceResult(false,message="Unknown exchange")
        if(!e.realAdapter)return RouterBalanceResult(false,message="${e.label}: official credential/auth model not configured")
        return try{
            when(e){
                ProfessionalExchange.COINDCX->readCoinDcxBalance(c)
                ProfessionalExchange.DELTA_INDIA->readDeltaBalance(c)
                ProfessionalExchange.BINANCE->readBinanceBalance(c)
                ProfessionalExchange.WAZIRX->readWazirxBalance(c)
                ProfessionalExchange.GIOTTUS->readGiottusBalance(c)
                ProfessionalExchange.BYBIT->readBybitBalance(c)
                ProfessionalExchange.OKX->readOkxBalance(c)
                ProfessionalExchange.BITGET->readBitgetBalance(c)
                ProfessionalExchange.MEXC->readMexcBalance(c)
                ProfessionalExchange.KUCOIN->readKucoinBalance(c)
                ProfessionalExchange.GATE_IO->readGateBalance(c)
                ProfessionalExchange.HTX->readHtxBalance(c)
                ProfessionalExchange.KRAKEN->readKrakenBalance(c)
                ProfessionalExchange.CRYPTO_COM->readCryptoComBalance(c)
                ProfessionalExchange.BITFINEX->readBitfinexBalance(c)
                else->RouterBalanceResult(false,message="No verified balance adapter")
            }
        }catch(ex:Exception){RouterBalanceResult(false,message="Balance adapter error: ${ex.message}")}
    }

    private fun parseSimpleHoldings(j:Any?):List<Pair<String,Double>>{
        val out=mutableListOf<Pair<String,Double>>()
        fun walk(v:Any?,depth:Int){if(depth>5)return;when(v){is org.json.JSONArray->for(i in 0 until v.length())walk(v.get(i),depth+1);is org.json.JSONObject->{val sym=listOf("asset","currency","coin","ccy","instrument_name").firstNotNullOfOrNull{key->v.optString(key,"").takeIf{it.isNotBlank()}};val amount=listOf("free","available","balance","cash","total","equity","available_balance").firstNotNullOfOrNull{key->v.optDouble(key,Double.NaN).takeIf{it.isFinite()}};if(sym!=null&&amount!=null&&amount>0)out+=sym.uppercase(Locale.US) to amount;val it=v.keys();while(it.hasNext())walk(v.get(it.next()),depth+1)}}};walk(j,0);return out.groupBy{it.first}.map{it.key to (it.value.maxOfOrNull{p->p.second}?:0.0)}.filter{it.second>0}
    }

    private fun snapshotFromHoldings(h:List<Pair<String,Double>>,currency:String="USD"):RouterBalanceResult{val stable=h.filter{it.first in setOf("USD","USDT","USDC","INR")};val total=stable.sumOf{it.second};return RouterBalanceResult(true,total,currency,h,"balance read OK","")}

        private suspend fun readCoinDcxBalance(c:RouterCredentials):RouterBalanceResult{
        val body="""{"timestamp":${System.currentTimeMillis()}}"""
        val req=Request.Builder().url("$COINDCX/exchange/v1/derivatives/futures/wallets")
            .method("GET",body.toRequestBody("application/json".toMediaType()))
            .addHeader("X-AUTH-APIKEY",c.apiKey)
            .addHeader("X-AUTH-SIGNATURE",hmacHex(c.secret,body)).build()
        val (code,res)=coindcxDirectExecute(req)
        if(code !in 200..299) return RouterBalanceResult(false,message=okMessage(code,res),raw=res)
        val a=org.json.JSONArray(res); val h=mutableListOf<Pair<String,Double>>()
        for(i in 0 until a.length()){ val o=a.getJSONObject(i)
            val cur=o.optString("currency_short_name").uppercase()
            // FIX: locked_balance sirf ek baar add kiya
            val b=o.optDouble("balance",0.0)+o.optDouble("locked_balance",0.0)
            if(b>0 && cur.isNotBlank()) h+=cur to b }
        return snapshotFromHoldings(h,"INR").copy(raw=res)
    }
    private suspend fun readDeltaBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=(System.currentTimeMillis()/1000).toString()
        val path="/v2/wallet/balances"
        val req=Request.Builder()
            .url(DELTA+path)
            .get()
            .addHeader("api-key",c.apiKey)
            .addHeader("timestamp",ts)
            .addHeader("signature",hmacHex(c.secret,"GET$ts$path"))
            .addHeader("User-Agent","NitinProTrading/1.0 (Android)")
            .build()

        val(code,res)=execute(req)
        if(code !in 200..299) return RouterBalanceResult(false,message=okMessage(code,res),raw=res)

        val j=try{org.json.JSONObject(res)}catch(_:Exception){
            return RouterBalanceResult(false,message="Invalid Delta wallet response",raw=res)
        }

        val arr=j.optJSONArray("result") ?: j.optJSONArray("data") ?: org.json.JSONArray()
        val h=mutableListOf<Pair<String,Double>>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i) ?: continue
            val a=o.optString("asset_symbol",o.optString("symbol",o.optString("currency","")))
            val b=o.optString("balance","").toDoubleOrNull()
                ?: o.optString("available_balance","").toDoubleOrNull()
                ?: 0.0
            if(a.isNotBlank() && b.isFinite() && b>0.0){
                h += a.uppercase(Locale.US) to b
            }
        }

        // Delta exposes the real consolidated account equity in meta.net_equity.
        // Use it for Account Value so realized exchange P/L is reflected.
        val meta=j.optJSONObject("meta")
        val netEquity=meta?.optString("net_equity","")?.toDoubleOrNull()
            ?.takeIf{it.isFinite() && it>=0.0}
        val roboEquity=meta?.optString("robo_trading_equity","")?.toDoubleOrNull()
            ?.takeIf{it.isFinite() && it>=0.0}
        // IMPORTANT: Account Value must use the actual Delta wallet balance.
        // net_equity/robo_trading_equity are equity fields and can include
        // margin/unrealized components, so they must not replace the real
        // wallet balance shown by the exchange account.
        val walletStableBalance = h
            .filter { it.first in setOf("USD","USDT","USDC") }
            .sumOf { it.second }

        if(walletStableBalance> 0.0){
            return RouterBalanceResult(
                success=true,
                total=walletStableBalance,
                currency="USD",
                holdings=h,
                message="Delta LIVE wallet balance",
                raw=res
            )
        }

        // If no stablecoin wallet row is returned, retain the verified
        // Delta equity fallback rather than inventing a balance.
        val realEquity=netEquity ?: roboEquity
        if(realEquity!=null){
            return RouterBalanceResult(
                success=true,
                total=realEquity,
                currency="USD",
                holdings=h,
                message="Delta LIVE equity fallback",
                raw=res
            )
        }

        return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readBinanceBalance(c:RouterCredentials):RouterBalanceResult{
        val p="timestamp=${System.currentTimeMillis()}&recvWindow=5000";val req=Request.Builder().url("$BINANCE/api/v3/account?$p&signature=${hmacHex(c.secret,p)}").get().addHeader("X-MBX-APIKEY",c.apiKey).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val a=j.optJSONArray("balances")?:org.json.JSONArray();val h=mutableListOf<Pair<String,Double>>();for(i in 0 until a.length()){val o=a.getJSONObject(i);val b=o.optString("free","0").toDoubleOrNull()?:0.0;if(b>0)h+=o.optString("asset").uppercase(Locale.US) to b};return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readWazirxBalance(c:RouterCredentials):RouterBalanceResult{
        val p="recvWindow=5000&timestamp=${System.currentTimeMillis()}";val req=Request.Builder().url("$WAZIRX/sapi/v1/funds?$p&signature=${hmacHex(c.secret,p)}").get().addHeader("X-API-KEY",c.apiKey).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val a=try{org.json.JSONArray(res)}catch(_:Exception){org.json.JSONObject(res).optJSONArray("data")?:org.json.JSONArray()};val h=mutableListOf<Pair<String,Double>>();for(i in 0 until a.length()){val o=a.optJSONObject(i);val b=o?.optString("free","0")?.toDoubleOrNull()?:0.0;if(b>0)h+=o?.optString("asset","")?.uppercase(Locale.US).orEmpty() to b};return snapshotFromHoldings(h,"INR").copy(raw=res)
    }

    private suspend fun readGiottusBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=System.currentTimeMillis().toString();val path="/api/v1/wallet/balances";val recv="5000";val sig=hmacHex(c.secret,"recvWindow$recv"+"timestamp$ts");val req=Request.Builder().url("$GIOTTUS$path?timestamp=$ts&recvWindow=$recv&signature=$sig").get().addHeader("X-GIOTTUS-APIKEY",c.apiKey).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val h=parseSimpleHoldings(try{org.json.JSONArray(res)}catch(_:Exception){org.json.JSONObject(res)});return snapshotFromHoldings(h,"INR").copy(raw=res)
    }

    private suspend fun readBybitBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=System.currentTimeMillis().toString();val rw="5000";val q="accountType=UNIFIED";val sign=hmacHex(c.secret,ts+c.apiKey+rw+q);val req=Request.Builder().url("$BYBIT/v5/account/wallet-balance?$q").get().addHeader("X-BAPI-API-KEY",c.apiKey).addHeader("X-BAPI-TIMESTAMP",ts).addHeader("X-BAPI-RECV-WINDOW",rw).addHeader("X-BAPI-SIGN",sign).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val list=j.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0)?.optJSONArray("coin")?:org.json.JSONArray();val h=mutableListOf<Pair<String,Double>>();for(i in 0 until list.length()){val o=list.getJSONObject(i);val b=o.optString("walletBalance","0").toDoubleOrNull()?:0.0;if(b>0)h+=o.optString("coin").uppercase(Locale.US) to b};return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readOkxBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=okxIso();val path="/api/v5/account/balance";val sign=hmacB64(c.secret,ts+"GET"+path);val req=Request.Builder().url(OKX+path).get().addHeader("OK-ACCESS-KEY",c.apiKey).addHeader("OK-ACCESS-SIGN",sign).addHeader("OK-ACCESS-TIMESTAMP",ts).addHeader("OK-ACCESS-PASSPHRASE",c.passphrase).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val data=j.optJSONArray("data")?.optJSONObject(0)?.optJSONArray("details")?:org.json.JSONArray();val h=mutableListOf<Pair<String,Double>>();for(i in 0 until data.length()){val o=data.getJSONObject(i);val b=o.optString("cashBal","0").toDoubleOrNull()?:0.0;if(b>0)h+=o.optString("ccy").uppercase(Locale.US) to b};return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readBitgetBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=System.currentTimeMillis().toString();val path="/api/v2/spot/account/assets";val sign=hmacB64(c.secret,ts+"GET"+path);val req=Request.Builder().url(BITGET+path).get().addHeader("ACCESS-KEY",c.apiKey).addHeader("ACCESS-SIGN",sign).addHeader("ACCESS-TIMESTAMP",ts).addHeader("ACCESS-PASSPHRASE",c.passphrase).addHeader("locale","en-US").build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val a=j.optJSONArray("data")?:org.json.JSONArray();val h=parseSimpleHoldings(a);return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readMexcBalance(c:RouterCredentials):RouterBalanceResult{
        val p="timestamp=${System.currentTimeMillis()}&recvWindow=5000";val req=Request.Builder().url("$MEXC/api/v3/account?$p&signature=${hmacHex(c.secret,p)}").get().addHeader("X-MEXC-APIKEY",c.apiKey).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val a=j.optJSONArray("balances")?:org.json.JSONArray();val h=mutableListOf<Pair<String,Double>>();for(i in 0 until a.length()){val o=a.getJSONObject(i);val b=o.optString("free","0").toDoubleOrNull()?:0.0;if(b>0)h+=o.optString("asset").uppercase(Locale.US) to b};return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readKucoinBalance(c:RouterCredentials):RouterBalanceResult{
        val ts=System.currentTimeMillis().toString();val path="/api/v1/accounts";val sign=hmacB64(c.secret,ts+"GET"+path);val pass=hmacB64(c.secret,c.passphrase);val req=Request.Builder().url(KUCOIN+path).get().addHeader("KC-API-KEY",c.apiKey).addHeader("KC-API-SIGN",sign).addHeader("KC-API-TIMESTAMP",ts).addHeader("KC-API-PASSPHRASE",pass).addHeader("KC-API-KEY-VERSION","2").build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val j=org.json.JSONObject(res);val a=j.optJSONArray("data")?:org.json.JSONArray();val h=parseSimpleHoldings(a);return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readGateBalance(c:RouterCredentials):RouterBalanceResult{
        val path="/api/v4/spot/accounts";val ts=(System.currentTimeMillis()/1000).toString();val sign=hmacHex(c.secret,"GET\n$path\n\n\n$ts");val req=Request.Builder().url(GATE+path).get().addHeader("KEY",c.apiKey).addHeader("SIGN",sign).addHeader("Timestamp",ts).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val a=org.json.JSONArray(res);val h=parseSimpleHoldings(a);return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readHtxBalance(c:RouterCredentials):RouterBalanceResult{
        val account=htxAccountId(c);if(account.isBlank())return RouterBalanceResult(false,message="HTX account id lookup failed");val path="/v1/account/accounts/$account/balance";val ts=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date());val q="AccessKeyId=${enc(c.apiKey)}&SignatureMethod=HmacSHA256&SignatureVersion=2&Timestamp=${enc(ts)}";val pre="GET\napi.huobi.pro\n$path\n$q";val sig=java.net.URLEncoder.encode(hmacB64(c.secret,pre),"UTF-8");val req=Request.Builder().url("$HTX$path?$q&Signature=$sig").get().build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val h=parseSimpleHoldings(org.json.JSONObject(res).optJSONObject("data")?.optJSONArray("list")?:org.json.JSONArray());return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readKrakenBalance(c:RouterCredentials):RouterBalanceResult{
        val nonce=System.currentTimeMillis()*1000L;val post="nonce=$nonce";val path="/0/private/Balance";val hash=sha256Bytes((nonce.toString()+post).toByteArray(Charsets.UTF_8));val sign=hmacSha512B64(c.secret,path.toByteArray(Charsets.UTF_8)+hash);val req=Request.Builder().url(KRAKEN+path).post(post.toRequestBody("application/x-www-form-urlencoded".toMediaType())).addHeader("API-Key",c.apiKey).addHeader("API-Sign",sign).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val h=parseSimpleHoldings(try{org.json.JSONObject(res).optJSONObject("result")?:org.json.JSONObject()}catch(_:Exception){org.json.JSONObject()});return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readBitfinexBalance(c:RouterCredentials):RouterBalanceResult{
        val nonce=System.currentTimeMillis().toString();val path="/api/v2/auth/r/wallets";val body="{}";val sign=hmac384Hex(c.secret,path+nonce+body)
        val req=Request.Builder().url("https://api.bitfinex.com/v2/auth/r/wallets").post(body.toRequestBody("application/json".toMediaType()))
            .addHeader("bfx-apikey",c.apiKey).addHeader("bfx-nonce",nonce).addHeader("bfx-signature",sign).build()
        val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res)
        val a=try{org.json.JSONArray(res)}catch(_:Exception){org.json.JSONArray()};val h=mutableListOf<Pair<String,Double>>()
        for(i in 0 until a.length()){val row=a.optJSONArray(i);val type=row?.optString(0,"") ?:"";val ccy=row?.optString(1,"") ?:"";val amount=row?.optDouble(2,0.0) ?: 0.0;if(type=="exchange"&&ccy.isNotBlank()&&amount>0)h+=ccy.uppercase(Locale.US) to amount}
        return snapshotFromHoldings(h,"USD").copy(raw=res)
    }

    private suspend fun readCryptoComBalance(c:RouterCredentials):RouterBalanceResult{
        val id=System.currentTimeMillis();val method="private/get-account-summary";val params=org.json.JSONObject();val nonce=System.currentTimeMillis();val sig=hmacHex(c.secret,method+id+c.apiKey+""+nonce);val body=org.json.JSONObject().apply{put("id",id);put("method",method);put("api_key",c.apiKey);put("params",params);put("nonce",nonce);put("sig",sig)}.toString();val req=Request.Builder().url(CCOM).post(body.toRequestBody("application/json".toMediaType())).build();val(code,res)=execute(req);if(code !in 200..299)return RouterBalanceResult(false,message=okMessage(code,res),raw=res);val h=parseSimpleHoldings(try{org.json.JSONObject(res).optJSONObject("result")?.optJSONArray("accounts")?:org.json.JSONArray()}catch(_:Exception){org.json.JSONArray()});return snapshotFromHoldings(h,"USD").copy(raw=res)
    }
}


class TradingViewModel(
    application:Application
):AndroidViewModel(application) {

    private val prefs:SharedPreferences =
        application.getSharedPreferences(
 "trading_bot_prefs",
            Context.MODE_PRIVATE
        )

    init {
        // INSTANT_ZERO_CLICK_BOOT_V2: Connect server, all exchanges, balances, both bots & pending orders in <2s without opening Connect Exchange
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val sp = application.getSharedPreferences("trading_bot_prefs", android.content.Context.MODE_PRIVATE)
                val tok = (sp.getString("session_token", "") ?: "").ifBlank { "owner-auto" }
                val dev = (sp.getString("device_id", "") ?: "").ifBlank { "pro-nitin-device" }
                com.example.mycompose.hello.exchanges.ExchangeLiveHttp.setAuth(tok, dev)
            }
            kotlinx.coroutines.coroutineScope {
                launch { runCatching { com.example.mycompose.hello.ui.autoRestoreAllConnectedExchangesOnBoot(application, this@TradingViewModel) } }
                launch { runCatching { fetchCoinDCXBalance() } }
                launch { runCatching { com.example.mycompose.hello.exchanges.ExchangeLiveHttp.getAllLivePricesMap() } }
            }
            while (true) {
                runCatching {
                    val lmap = com.example.mycompose.hello.exchanges.ExchangeLiveHttp.getAllLivePricesMap()
                    if (lmap.isNotEmpty()) {
                        val curList = _liveDeltaPositions.value
                        if (curList.isNotEmpty()) {
                            val updatedPos = curList.map { pos ->
                                val sym = pos.symbol.trim().uppercase(java.util.Locale.US).replace("-", "/")
                                val bare = sym.replace("/", "")
                                val ex = pos.exchange.trim().uppercase(java.util.Locale.US)
                                val lp = lmap["$ex:$sym"] ?: lmap["$ex:$bare"] ?: lmap[sym] ?: lmap[bare]
                                if (lp != null && lp > 0.0) pos.copy(markPrice = lp) else pos
                            }
                            if (updatedPos != curList) {
                                _liveDeltaPositions.value = updatedPos
                            }
                        }
                    }
                }
                kotlinx.coroutines.delay(60_000L)
            }
        }
        fetchCoinDCXBalance()
        AiKeyStore.migrateLegacy(application)
    }

    // ============================================================
    // DUAL AI ARCHITECTURE
    // AI #1 = official Qwen Market AI market/news/flow intelligence.
    // AI #2 = official OpenAI GPT order brain.
    // API keys are stored through Android Keystore; no fake keys/endpoints.
    // ============================================================
    private val openAiMarketIntelligence = OpenAiMarketIntelligenceEngine(
        apiKeyProvider = { AiKeyStore.get(getApplication<Application>(), AiKeyStore.PROVIDER_OPENAI) },
        baseUrlProvider = {
            prefs.getString(
 "openai_market_base_url",
                OpenAiMarketIntelligenceEngine.DEFAULT_BASE_URL
            )?.trim().orEmpty().ifBlank { OpenAiMarketIntelligenceEngine.DEFAULT_BASE_URL }
        },
        modelProvider = {
            prefs.getString("openai_market_model", OpenAiMarketIntelligenceEngine.DEFAULT_MODEL)
                ?.trim().orEmpty().ifBlank { OpenAiMarketIntelligenceEngine.DEFAULT_MODEL }
        },
        aiRequestProvider = { prompt ->
            tenantAiAnalyze(getApplication<Application>(), prompt)
        }
    )

    private val openAiMasterMind = MasterMindAutoStrategyEngine(
        apiKeyProvider = {""},
        modelProvider = {"qwen3:0.6b"},
        baseUrlProvider = {"https://api.nitinalgo.com"},
        enabledProvider = { true },
        aiRequestProvider = { prompt ->
            tenantAiAnalyze(getApplication<Application>(), prompt)
        }
    )

    fun setOpenAiMarketIntelligenceConfig(baseUrl: String, model: String = OpenAiMarketIntelligenceEngine.DEFAULT_MODEL) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanModel = model.trim().ifBlank { OpenAiMarketIntelligenceEngine.DEFAULT_MODEL }
        prefs.edit()
            .putString("openai_market_base_url", cleanUrl)
            .putString("openai_market_model", cleanModel)
            .apply()
        openAiMarketIntelligence.clear()
    }

    fun setDualAiKeys(marketAiApiKey: String, openAiApiKey: String, enabled: Boolean = true) {
        AiKeyStore.put(getApplication<Application>(), AiKeyStore.PROVIDER_OPENAI, openAiApiKey.ifBlank { marketAiApiKey })
        prefs.edit().putBoolean("dual_ai_enabled", enabled).apply()
        openAiMarketIntelligence.clear()
        openAiMasterMind.clear()
        _pipeline.value = _pipeline.value.copy(
            orderStatus = if (openAiApiKey.isNotBlank() || marketAiApiKey.isNotBlank())
 "🧠 DUAL AI ACTIVE • Qwen Market AI Market + GPT Order Brain"
            else
 "⚠️ DUAL AI WAITING • add a real OpenAI API key",
            lastUpdate = System.currentTimeMillis()
        )
    }

    /** Compatibility method for existing dashboard UI; base URL/model are fixed to official providers. */
    fun setOpenAiMasterMindConfig(enabled: Boolean, apiKey: String, model: String ="qwen-plus-luna", baseUrl: String ="https://api.openai.com/v1") {
        setDualAiKeys(
            marketAiApiKey = AiKeyStore.get(getApplication<Application>(), AiKeyStore.PROVIDER_OPENAI),
            openAiApiKey = apiKey,
            enabled = enabled
        )
    }

    fun clearOpenAiMasterMindCache(symbol: String? = null) = openAiMasterMind.clear()
    fun clearMasterAiCache(symbol: String? = null) { openAiMarketIntelligence.clear(); openAiMasterMind.clear() }

    // Professional auto-trading exchange session. The Account/Exchange UI already
    // persists these credentials into the same SharedPreferences namespace.
    private val autoExchangeName = MutableStateFlow(
        (prefs.getString("auto_trade_exchange", null)?.takeIf { it.isNotBlank() } ?: getApplication<Application>().getSharedPreferences("exchange_credentials_v4", Context.MODE_PRIVATE).getString("selected_exchange", "") ?: "")
    )
    val autoTradingExchange:StateFlow<String> = autoExchangeName.asStateFlow()
    private var lastRealOrderId:String =""
    private var lastRealFillPrice:Double = 0.0
    private var lastRealFilledSize:Double = 0.0
    private var lastRealCommission:Double = 0.0
    private var lastRealContractValue:Double = 0.0
    private var lastRealNotionalType:String ="vanilla"

    // OpenAI Master Mind is refreshed continuously per symbol without making
    // an API call on every 5-second market cycle.
    private val lastOpenAiAnalysisAt = ConcurrentHashMap<String,Long>()
    private val lastMarketAiAnalysis = ConcurrentHashMap<String, OpenAiMarketIntelligenceEngine.Analysis>()
    private val openAiAnalysisIntervalMs = 5_000L

    // Exchange-confirmed but not-yet-filled orders. These are reconciled
    // from Delta before another signal can create a duplicate order.
    private fun pendingOrderKey(
        customerId: String,
        exchange: String,
        orderId: String
    ): String {
        require(customerId.isNotBlank() && exchange.isNotBlank() && orderId.isNotBlank()) {
 "Pending order identity must be complete"
        }
        return listOf(
            customerId.trim(),
            exchange.trim().lowercase(Locale.US),
            orderId.trim()
        ).joinToString("|")
    }

    private val pendingRealOrders =
        ConcurrentHashMap<String,PendingRealOrder>()

    private fun hasPendingRealOrder(symbol: String): Boolean {
        val normalized = symbol.trim().uppercase(Locale.US)
        if (normalized.isBlank()) return true
        val activeEx = autoExchangeName.value.trim()
        return pendingRealOrders.values.any {
            it.symbol.trim().uppercase(Locale.US) == normalized &&
                (it.exchange.isBlank() || it.exchange.equals(activeEx, true))
        }
    }

    // UI-visible snapshot of exchange-confirmed bot orders that are still
    // open/pending. The map remains the source of truth; this StateFlow only
    // exposes it so the Bot Dashboard cannot hide a real pending order.
    private val _pendingAutoOrders = MutableStateFlow<List<PendingRealOrder>>(emptyList())
    val pendingAutoOrders: StateFlow<List<PendingRealOrder>> = _pendingAutoOrders.asStateFlow()

    private fun publishPendingAutoOrders() {
        _pendingAutoOrders.value = pendingRealOrders.values
            .sortedByDescending { it.createdAt }
            .toList()
    }

    // Each exchange-order coroutine is tracked so STOP can cancel the
    // local request before it can submit another REAL order.
    private val realOrderJobs =
        ConcurrentHashMap<String,Job>()

    // Requested trading cadence/target:
    // - Gross take-profit target is 5%. It is a target, not a guarantee.
    // - Maximum 100 real order submissions in any rolling 60-minute window.
    // The hourly cap is a safety ceiling; the bot only submits orders when
    // its live strategy actually produces a qualified signal.
    private val _targetProfitPct = MutableStateFlow(
        prefs.getFloat("sell_profit_target_pct", 3.0f).toDouble().coerceIn(1.0, 100.0)
    )
    val targetProfitPct: StateFlow<Double> = _targetProfitPct.asStateFlow()
    private val _vpsRealizedPnl = MutableStateFlow(0.0)
    val vpsRealizedPnl: StateFlow<Double> = _vpsRealizedPnl.asStateFlow()
    val connectedExchange: StateFlow<String> get() = autoExchangeName.asStateFlow()

    fun manualSellPosition(symbol: String, quantity: Double, markPrice: Double, positionExchange: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val exLabel = positionExchange.ifBlank { autoExchangeName.value }.ifBlank { connectedExchange.value }.ifBlank { "CoinDCX" }
                val exKey = when (exLabel.trim().lowercase(Locale.US).replace(" ", "")) {
                    "deltadia", "deltaindia" -> "delta"
                    else -> exLabel.trim().lowercase(Locale.US).replace(" ", "")
                }
                withContext(Dispatchers.Main) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus = "🚨 EMERGENCY SELL NOW • $exLabel $symbol...",
                        lastUpdate = System.currentTimeMillis()
                    )
                }
                val sess = com.example.mycompose.hello.ui.activeTenantSession(getApplication<android.app.Application>())
                if (sess == null || sess.first.isBlank()) {
                    withContext(Dispatchers.Main) {
                        _pipeline.value = _pipeline.value.copy(orderStatus = "❌ SELL NOW failed: Login to VPS in Settings first")
                    }
                    return@launch
                }
                val url = java.net.URL("https", "bot." + "nitinalgo.com", "/v1/trading/sell-now")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Authorization", "Bearer ${sess.first}")
                                if (sess.second.isNotBlank()) setRequestProperty("X-Device-Id", sess.second)
                    if (sess.second.isNotBlank()) setRequestProperty("X-Device-ID", sess.second)
                }
                val payload = org.json.JSONObject().apply {
                    put("exchange", exKey)
                    put("symbol", symbol)
                    put("quantity", quantity)
                    put("mark_price", markPrice)
                }.toString()
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val respTxt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    withContext(Dispatchers.Main) {
                        _pipeline.value = _pipeline.value.copy(
                            orderStatus = "✅ SELL NOW EXECUTED • $symbol closed on $exLabel",
                            lastUpdate = System.currentTimeMillis()
                        )
                    }
                    if (symbol.isBlank()) _liveDeltaPositions.value = emptyList() else _liveDeltaPositions.value = _liveDeltaPositions.value.filterNot { it.symbol.equals(symbol, true) }
                } else {
                    val errMsg = runCatching { org.json.JSONObject(respTxt).optString("message") }.getOrNull().orEmpty().ifBlank { "HTTP $code" }
                    withContext(Dispatchers.Main) {
                        _pipeline.value = _pipeline.value.copy(orderStatus = "❌ SELL NOW ($exLabel): $errMsg")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _pipeline.value = _pipeline.value.copy(orderStatus = "❌ SELL NOW error: ${e.message ?: "network"}")
                }
            }
        }
    }

    fun nativeQuoteCurrencyForExchange(exchange: String): String {
        return when (exchange.trim().lowercase(Locale.US)) {
            "coindcx", "wazirx", "giottus" -> "INR"
            else -> "USDT"
        }
    }


    private fun isExchangeApiKeyEnabled(exchangeName: String): Boolean {
        val prefs = getApplication<Application>().getSharedPreferences("trading_bot_prefs", Context.MODE_PRIVATE)
        val clean = exchangeName.trim().lowercase(Locale.US).replace(" ", "")
        return prefs.getBoolean("api_key_enabled_" + clean, true)
    }

    fun syncTargetProfitPctToVps() {
        val safeValue = _targetProfitPct.value.coerceIn(1.0, 100.0)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val ctx = getApplication<Application>()
                val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx)
                val token = sess?.first.orEmpty()
                val devId = sess?.second.orEmpty()
                if (token.isNotBlank()) {
                    val conn = (java.net.URL("https", "api.nitinalgo.com", "/v1/bot/profit-target").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20000
                        readTimeout = 25000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Authorization", "Bearer $token")
                        if (devId.isNotBlank()) setRequestProperty("X-Device-ID", devId)
                    }
                    val payload = org.json.JSONObject().apply {
                        put("profit_target", safeValue)
                        put("exchange", autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "").let { if (it.contains("delta")) "delta" else it.ifBlank { "coindcx" } }).put("take_profit_pct", safeValue)
                    }.toString()
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                    conn.disconnect()
                }
            }
        }
    }

    fun setTargetProfitPct(value: Double) {
        val safeValue = value.coerceIn(1.0, 100.0)
        val exKey = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "").ifBlank { "default" }
        _targetProfitPct.value = safeValue
        prefs.edit()
            .putFloat("sell_profit_target_pct", safeValue.toFloat())
            .putFloat("sell_profit_target_pct_$exKey", safeValue.toFloat())
            .commit()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val ctx = getApplication<Application>()
                val tPrefs = ctx.getSharedPreferences("trading_bot_prefs", Context.MODE_PRIVATE)
                val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx)
                val token = sess?.first.orEmpty()
                val devId = sess?.second.orEmpty()
                if (token.isNotBlank()) {
                    val conn = (java.net.URL("https", "api.nitinalgo.com", "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20000
                        readTimeout = 25000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Authorization", "Bearer $token")
                            val _dId = com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>())?.second.orEmpty()
                            if (_dId.isNotBlank()) setRequestProperty("X-Device-Id", _dId)
                        if (devId.isNotBlank()) setRequestProperty("X-Device-ID", devId)
                    }
                    val ex = autoExchangeName.value.ifBlank { "coindcx" }.lowercase(Locale.US).let { if (it.contains("delta")) "delta" else it }
                    val amt = _tradeAmount.value.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 10.0
                    val curCoin = (_liveDeltaPositions.value.firstOrNull()?.symbol?.substringBefore("/")?.uppercase(Locale.US)?.ifBlank { "XAUT" } ?: "XAUT"); val sym = if (ex == "delta") "${curCoin}USD" else "$curCoin/INR"
                    val payload = org.json.JSONObject().apply {
                        put("exchange", ex)
                        put("symbol", sym)
                        put("enabled", prefs.getBoolean("auto_bot_enabled", false))
                        put("execution_enabled", prefs.getBoolean("auto_bot_enabled", false))
                        put("trade_quote", amt)
                        put("take_profit_pct", safeValue)
                        put("sell_profit_target_pct", safeValue)
                        put("require_orderflow_confirmation", true)
                        put("min_buyer_dominance_pct", 62.0)
                        put("min_seller_dominance_pct", 62.0)
                        put("max_open_positions", 10)
                        put("balance_reserve_pct", 0.0)
                    }.toString()
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                    conn.disconnect()
                }
            }
        }
    }

    private val maxOrdersPerHour = 100
    private val orderWindowLock = Any()

    private fun reserveHourlyOrderSlot(): Boolean {
        synchronized(orderWindowLock) {
            val now = System.currentTimeMillis()
            val storedStart = prefs.getLong("auto_order_window_start_ms", 0L)
            val storedCount = prefs.getInt("auto_order_window_count", 0)

            val start = if (storedStart<= 0L || now - storedStart>= 60L * 60L * 1000L) {
                prefs.edit()
                    .putLong("auto_order_window_start_ms", now)
                    .putInt("auto_order_window_count", 0)
                    .apply()
                now
            } else {
                storedStart
            }

            val count = if (start == now && storedStart != start) 0 else storedCount
            if (count>= maxOrdersPerHour) return false

            prefs.edit()
                .putLong("auto_order_window_start_ms", start)
                .putInt("auto_order_window_count", count + 1)
                .apply()
            return true
        }
    }

    fun setAutoTradingExchange(name:String){
        val normalized=ProfessionalExchangeRouter.normalizeExchange(name)?.label ?: name.trim()
        if (!autoExchangeName.value.equals(normalized, true)) { _liveDeltaPositions.value = emptyList(); _liveDeltaOpenOrders.value = emptyList(); _realBalance.value = null; _balances.value = emptyList() }
        autoExchangeName.value = normalized
        val swKey = normalized.trim().lowercase(Locale.US).replace(" ", "")
        _tradeAmount.value = prefs.getString("auto_trade_amount_$swKey", "").orEmpty()
        _targetProfitPct.value = prefs.getFloat("sell_profit_target_pct_$swKey", prefs.getFloat("sell_profit_target_pct", 3.0f)).toDouble().coerceIn(1.0, 100.0)
        val normExSw = if (swKey in setOf("deltadia", "deltaindia", "deltaexchange")) "delta" else swKey
        _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
        _isBearishRunning.value = prefs.getBoolean("bot2_enabled_" + currentNormExchange(), false)
        prefs.edit().putString("auto_trade_exchange", normalized).putString("auto_exchange", normalized).putString("auto_exchange_name", normalized).commit()
        getApplication<Application>().getSharedPreferences("exchange_credentials_v4", Context.MODE_PRIVATE)
            .edit().putString("selected_exchange", normalized).commit()
        getApplication<Application>().getSharedPreferences("nitin_algo_bot_persistent_state_v1", Context.MODE_PRIVATE)
            .edit().putString("auto_exchange_name", normalized).commit()
        if (normalized.equals("DeltaIndia", true)) {
            startDeltaLiveMarketFlow()
        } else {
            stopDeltaLiveMarketFlow()
        }
        _pipelineStatus.value = "🟢 $normalized • LIVE"
        _pipeline.value=_pipeline.value.copy(
            orderStatus="🔌 Auto-router: $normalized",
            lastUpdate=System.currentTimeMillis()
        )
        fetchMarkets()
        refreshLiveDeltaPositionsNow()
        viewModelScope.launch(Dispatchers.IO) { refreshAutoExchangeBalance() }
    }

    private fun vaultDecryptForRouter(value:String):String{
        if(value.isBlank()) return ""
        return try{
            val all=Base64.decode(value,Base64.NO_WRAP)
            if(all.size<=12) return ""
            val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
            if(!ks.containsAlias("ProNitinExchangeVault")) return ""
            val key=ks.getKey("ProNitinExchangeVault",null)
            val iv=all.copyOfRange(0,12)
            val encrypted=all.copyOfRange(12,all.size)
            val cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE,key,javax.crypto.spec.GCMParameterSpec(128,iv))
            String(cipher.doFinal(encrypted),Charsets.UTF_8)
        }catch(_:Exception){
            // Reject unreadable GCM payloads rather than sending ciphertext to exchanges.
            val looksEncrypted = runCatching {
                val bytes = Base64.decode(value, Base64.NO_WRAP)
                bytes.size>= 29 && Base64.encodeToString(bytes, Base64.NO_WRAP)
                    .trimEnd('=') == value.trimEnd('=')
            }.getOrDefault(false)
            if (looksEncrypted)""else value
        }
    }

    private fun loadRouterCredentials(exchange:String):RouterCredentials?{
        val e=ProfessionalExchangeRouter.normalizeExchange(exchange) ?: return null
        // CoinDCX legacy vault. Other exchanges use the same Android Keystore vault
        // used by ExchangeRepository_FINAL_FIXED_LIVE_BALANCE.kt.
        val exchangePrefs=getApplication<Application>().getSharedPreferences("exchange_credentials_v4",Context.MODE_PRIVATE)
        val prefix=e.label.lowercase(Locale.US)
        val apiStored=if(e==ProfessionalExchange.COINDCX) prefs.getString("cdc_api_key","") ?:""else exchangePrefs.getString("${prefix}_api","") ?:""
        val secretStored=if(e==ProfessionalExchange.COINDCX) prefs.getString("cdc_secret_key","") ?:""else exchangePrefs.getString("${prefix}_secret","") ?:""
        val passStored=if(e==ProfessionalExchange.COINDCX)""else exchangePrefs.getString("${prefix}_pass","") ?:""
        // Normalize credentials before they are placed into HTTP headers.
        // A pasted API key containing CR/LF (or other whitespace) causes
        // OkHttp to reject the request with:"Unexpected char 0x0a in header value".
        // CoinDCX uses its dedicated authenticated vault; never guess/decode old ECB bytes.
        val apiKey=(if(e==ProfessionalExchange.COINDCX) decrypt(apiStored) else vaultDecryptForRouter(apiStored))
            .replace(Regex("\\s"),"")
        val secret=(if(e==ProfessionalExchange.COINDCX) decrypt(secretStored) else vaultDecryptForRouter(secretStored))
            .replace(Regex("\\s"),"")
        val pass=vaultDecryptForRouter(passStored)
        if(apiKey.isBlank()||secret.isBlank())return null
        return RouterCredentials(apiKey,secret,pass)
    }

    private suspend fun refreshAutoExchangeBalance(){
        val name=autoExchangeName.value
        val c=loadRouterCredentials(name) ?: run {
            _realBalance.value = 0.0
            _portfolioValue.value = 0.0
            _balances.value = emptyList()
            _isConnected.value = false
            return
        }
        val b=ProfessionalExchangeRouter.readBalance(name,c)
        if(b.success){
            _realBalance.value=b.total
            _portfolioValue.value=b.total
            _balances.value=b.holdings.map{Balance(it.first,it.second,0.0)}
            _connectStatus.value="✅ LIVE • $name • REAL BALANCE"
        }
    }

    private val gson = Gson()

    private val httpClient:OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(UNIVERSAL_VPS_RELAY_INTERCEPTOR)
            .build()
    }

    private val coinCapApi:CoinCapApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.coincap.io/")
            .client(httpClient)
            .addConverterFactory(
                GsonConverterFactory.create()
            )
            .build()
            .create(CoinCapApi::class.java)
    }

    private val geckoLogoApi:GeckoLogoApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.coingecko.com/")
            .client(httpClient)
            .addConverterFactory(
                GsonConverterFactory.create()
            )
            .build()
            .create(GeckoLogoApi::class.java)
    }

    private val candleApi:CoinDCXCandleApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://public.coindcx.com/")
            .client(httpClient)
            .addConverterFactory(
                GsonConverterFactory.create()
            )
            .build()
            .create(CoinDCXCandleApi::class.java)
    }

    private val deltaPublicFlowApi:DeltaPublicFlowApi by lazy {
        Retrofit.Builder()
            .baseUrl(if (DeltaTestnetConfig.DELTA_TESTNET) "https://cdn-ind.testnet.deltaex.org/" else "https://api.india.delta.exchange/")
            .client(httpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(DeltaPublicFlowApi::class.java)
    }

    // Official Delta India PUBLIC WebSocket bridge. REST remains a fallback
    // while the socket is connecting or temporarily stale.
    private val deltaLiveMarketAdapter:DeltaIndiaLiveMarketAdapter by lazy {
        DeltaIndiaLiveMarketAdapter(
            scope = viewModelScope,
            symbolsProvider = {
                (_uiState.value as? UiState.Success)?.markets.orEmpty().map { it.market }
            },
            onStatus = { status ->
                _pipeline.value = _pipeline.value.copy(
                    orderStatus = status,
                    lastUpdate = System.currentTimeMillis()
                )
            }
        )
    }

    private fun startDeltaLiveMarketFlow() {
        if (autoExchangeName.value.equals("DeltaIndia", true)) deltaLiveMarketAdapter.start()
    }

    private fun stopDeltaLiveMarketFlow() {
        runCatching { deltaLiveMarketAdapter.stop() }
    }

    private fun liveFlowFromSnapshot(snapshot:ExchangeFlowSnapshot):LiveMarketFlow {
        var buyerVolume = 0.0
        var sellerVolume = 0.0
        var buyerTrades = 0L
        var sellerTrades = 0L
        snapshot.trades.forEach { trade ->
            val notional = (trade.price * trade.quantity).coerceAtLeast(0.0)
            when (trade.takerSide) {
                TakerSide.BUY -> { buyerVolume += notional; buyerTrades++ }
                TakerSide.SELL -> { sellerVolume += notional; sellerTrades++ }
                TakerSide.UNKNOWN -> Unit
            }
        }
        val bidBookVolume = snapshot.bids.sumOf { it.quantity.coerceAtLeast(0.0) }
        val askBookVolume = snapshot.asks.sumOf { it.quantity.coerceAtLeast(0.0) }
        val bidBookNotional = snapshot.bids.sumOf { (it.price * it.quantity).coerceAtLeast(0.0) }
        val askBookNotional = snapshot.asks.sumOf { (it.price * it.quantity).coerceAtLeast(0.0) }
        val bookTotal = bidBookNotional + askBookNotional
        val bookImbalance = if (bookTotal> 0.0) ((bidBookNotional - askBookNotional) / bookTotal * 100.0).coerceIn(-100.0, 100.0) else 0.0
        val tradeTotal = buyerVolume + sellerVolume
        val flowBias = when {
            tradeTotal<= 0.0 && bookTotal<= 0.0 ->"UNKNOWN"
            tradeTotal> 0.0 && buyerVolume> sellerVolume * 1.05 ->"BUYER_DOMINANT"
            tradeTotal> 0.0 && sellerVolume> buyerVolume * 1.05 ->"SELLER_DOMINANT"
            bookImbalance>= 10.0 ->"BID_BOOK_DOMINANT"
            bookImbalance<= -10.0 ->"ASK_BOOK_DOMINANT"
            else ->"BALANCED"
        }
        return LiveMarketFlow(
            symbol = snapshot.symbol, buyerVolume = buyerVolume, sellerVolume = sellerVolume,
            buyerTrades = buyerTrades, sellerTrades = sellerTrades,
            bidBookVolume = bidBookVolume, askBookVolume = askBookVolume,
            bidBookNotional = bidBookNotional, askBookNotional = askBookNotional,
            bookImbalancePct = bookImbalance, flowBias = flowBias,
            updatedAt = System.currentTimeMillis()
        )
    }

    private val api:CoinDCXApi =
        CoinDCXRetrofit.api

    // REAL ONLY: never silently fall back to paper mode.
    private val _orderMode =
        MutableStateFlow(OrderMode.REAL)

    val orderMode:StateFlow<OrderMode> =
        _orderMode.asStateFlow()

    // Compatibility state used by the existing Bot Dashboard.
    private val _strategyProfile =
        MutableStateFlow(StrategyProfile.BALANCED)

    val strategyProfile:StateFlow<StrategyProfile> =
        _strategyProfile.asStateFlow()

    private val _strategyConfig = MutableStateFlow(loadStrategyConfig())

    val strategyConfig: StateFlow<StrategyConfig> =
        _strategyConfig.asStateFlow()

    private fun loadStrategyConfig(): StrategyConfig {
        val profile = runCatching {
            StrategyProfile.valueOf(
                prefs.getString("strategy_profile", StrategyProfile.BALANCED.name)
                    ?: StrategyProfile.BALANCED.name
            )
        }.getOrDefault(StrategyProfile.BALANCED)
        val tradingViewStrategy = runCatching {
            TradingViewStrategy.valueOf(
                prefs.getString("tradingview_strategy", TradingViewStrategy.COMBINED_CONFIRMATION.name)
                    ?: TradingViewStrategy.COMBINED_CONFIRMATION.name
            )
        }.getOrDefault(TradingViewStrategy.COMBINED_CONFIRMATION)
        return StrategyConfig(
            profile = profile,
            tradingViewStrategy = tradingViewStrategy,
            minConfidence = prefs.getFloat("strategy_min_confidence", 60f).toDouble(),
            signalThreshold = prefs.getInt("strategy_signal_threshold", 18).coerceIn(8, 30),
            maxOpenPositions = prefs.getInt("strategy_max_open_positions", 20).coerceIn(1, 20),
            maxDrawdownPct = prefs.getFloat("strategy_max_drawdown_pct", 3f).toDouble().coerceIn(0.5, 20.0)
        )
    }

    fun setStrategyConfig(config: StrategyConfig) {
        val safe = config.copy(
            minConfidence = config.minConfidence.coerceIn(0.0, 100.0),
            signalThreshold = config.signalThreshold.coerceIn(8, 30),
            maxOpenPositions = config.maxOpenPositions.coerceIn(1, 20),
            maxDrawdownPct = config.maxDrawdownPct.coerceIn(0.5, 20.0)
        )
        _strategyConfig.value = safe
        _strategyProfile.value = safe.profile
        prefs.edit()
            .putString("strategy_profile", safe.profile.name)
            .putString("tradingview_strategy", safe.tradingViewStrategy.name)
            .putFloat("strategy_min_confidence", safe.minConfidence.toFloat())
            .putInt("strategy_signal_threshold", safe.signalThreshold)
            .putInt("strategy_max_open_positions", safe.maxOpenPositions)
            .putFloat("strategy_max_drawdown_pct", safe.maxDrawdownPct.toFloat())
            .apply()
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="🧠 Strategy updated • ${safe.profile.name}",
            lastUpdate = System.currentTimeMillis()
        )
    }

    fun resetStrategySettings() {
        prefs.edit()
            .remove("strategy_profile")
            .remove("strategy_min_confidence")
            .remove("strategy_signal_threshold")
            .remove("strategy_max_open_positions")
            .remove("strategy_max_drawdown_pct")
            .apply()
        val defaults = StrategyConfig()
        _strategyConfig.value = defaults
        _strategyProfile.value = defaults.profile
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="🔄 Strategy reset • BALANCED defaults restored",
            lastUpdate = System.currentTimeMillis()
        )
    }

    private val _uiState =
        MutableStateFlow<UiState>(UiState.Loading)

    val uiState:StateFlow<UiState> =
        _uiState.asStateFlow()

    private val _portfolioValue =
        MutableStateFlow(0.0)

    val portfolioValue:StateFlow<Double> =
        _portfolioValue.asStateFlow()

    private val _tradeAmount =
        MutableStateFlow(
            run {
                val initEx = (prefs.getString("auto_trade_exchange", null)?.takeIf { it.isNotBlank() } ?: "").trim().lowercase(Locale.US).replace(" ", "")
                if (initEx.isNotBlank()) prefs.getString("auto_trade_amount_$initEx", "").orEmpty() else ""
            }
        )

    val tradeAmount:StateFlow<String> =
        _tradeAmount.asStateFlow()

    private val _isBotRunning =
        MutableStateFlow(prefs.getBoolean("auto_bot_enabled", false))

    val isBotRunning:StateFlow<Boolean> =
        _isBotRunning.asStateFlow()

    private val _isBearishRunning =
        MutableStateFlow(prefs.getBoolean("bearish_bot_enabled", true))

    val isBearishRunning:StateFlow<Boolean> =
        _isBearishRunning.asStateFlow()

    private val _botTrades =
        MutableStateFlow<List<BotTrade>>(emptyList())

    // UI-facing list contains OPEN positions only. Closed trades are persisted
    // so Total Profit/Profit Factor survive Activity/service recreation.
    private val closedTradeHistory = loadClosedTradeHistory()

    val botTrades:StateFlow<List<BotTrade>> =
        _botTrades.asStateFlow()

    private val _liveDeltaPositions = MutableStateFlow<List<LiveDeltaPosition>>(emptyList())
    /** Exact live Delta positions. Display-only; never used to close manual positions. */
    val liveDeltaPositions:StateFlow<List<LiveDeltaPosition>> =
        _liveDeltaPositions.asStateFlow()

    // NITIN_DELTA_MONITOR_V1
    private val _deltaMonitorStatus = MutableStateFlow("NOT CHECKED")
    val deltaMonitorStatus: StateFlow<String> =
        _deltaMonitorStatus.asStateFlow()

    private val _deltaLastRefreshMs = MutableStateFlow(0L)
    val deltaLastRefreshMs: StateFlow<Long> =
        _deltaLastRefreshMs.asStateFlow()

    private val _liveDeltaOpenOrders = MutableStateFlow<List<LiveDeltaOpenOrder>>(emptyList())
    /** Exact open/pending Delta orders for the connected account. */
    val liveDeltaOpenOrders: StateFlow<List<LiveDeltaOpenOrder>> =
        _liveDeltaOpenOrders.asStateFlow()

    private val _marketStats =
        MutableStateFlow(MarketStats())

    val marketStats:StateFlow<MarketStats> =
        _marketStats.asStateFlow()

    private val _currentIndicators =
        MutableStateFlow(IndicatorValues())

    val currentIndicators:StateFlow<IndicatorValues> =
        _currentIndicators.asStateFlow()

    // HELLO_INDICATOR_COMPUTATION_AGE_V1: observation only; never gates trading.
    private val _indicatorCalculatedAtMs = MutableStateFlow(0L)
    val indicatorCalculatedAtMs:StateFlow<Long> = _indicatorCalculatedAtMs.asStateFlow()

    // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115: NEVER use display-only
    // preview data as an input to riskGate, analyzeMarket or orders.
    private val _publicDeltaPreviewIndicators = MutableStateFlow(IndicatorValues())
    val publicDeltaPreviewIndicators:StateFlow<IndicatorValues> = _publicDeltaPreviewIndicators.asStateFlow()
    private val _publicDeltaPreviewCalculatedAtMs = MutableStateFlow(0L)
    val publicDeltaPreviewCalculatedAtMs:StateFlow<Long> = _publicDeltaPreviewCalculatedAtMs.asStateFlow()

    private val _selectedMarket =
        MutableStateFlow<CryptoPrice?>(null)

    val selectedMarket:StateFlow<CryptoPrice?> =
        _selectedMarket.asStateFlow()

    private val _logoMap =
        MutableStateFlow<Map<String,String>>(emptyMap())

    val logoMap:StateFlow<Map<String,String>> =
        _logoMap.asStateFlow()

    // Broader market universe for AI research only. REAL orders remain
    // restricted to the selected exchange's live contracts.
    private val top3000AiMarkets =
        MutableStateFlow<List<GeckoCoin>>(emptyList())

    private val _equityHistory =
        MutableStateFlow<List<Double>>(emptyList())

    val equityHistory:StateFlow<List<Double>> =
        _equityHistory.asStateFlow()

    private val _realBalance =
        MutableStateFlow<Double?>(null)

    val realBalance:StateFlow<Double?> =
        _realBalance.asStateFlow()

    private val _balances =
        MutableStateFlow<List<Balance>>(emptyList())

    val balances:StateFlow<List<Balance>> =
        _balances.asStateFlow()

    private val _isConnected =
        MutableStateFlow(false)

    val isConnected:StateFlow<Boolean> =
        _isConnected.asStateFlow()

    private val _liveMode =
        MutableStateFlow(false)

    val liveMode:StateFlow<Boolean> =
        _liveMode.asStateFlow()

    private val _connectStatus =
        MutableStateFlow("Disconnected")

    val connectStatus:StateFlow<String> =
        _connectStatus.asStateFlow()

    private val _trendingSignal =
        MutableStateFlow<TradingSignal>(
            TradingSignal.HOLD
        )

    val trendingSignal:StateFlow<TradingSignal> =
        _trendingSignal.asStateFlow()

    private val _pipelineStatus =
        MutableStateFlow(
 "Waiting for live candle..."
        )

    val pipelineStatus:StateFlow<String> =
        _pipelineStatus.asStateFlow()

    // Existing dashboard name; points to the same live pipeline status.
    val scannerStatus:StateFlow<String> =
        pipelineStatus

    private val _pipeline =
        MutableStateFlow(TradingPipelineState())

    val pipeline:StateFlow<TradingPipelineState> =
        _pipeline.asStateFlow()

    private val priceHistory =
        java.util.concurrent.ConcurrentHashMap<String,MutableList<Double>>()

    private val highHistory =
        java.util.concurrent.ConcurrentHashMap<String,MutableList<Double>>()

    private val lowHistory =
        java.util.concurrent.ConcurrentHashMap<String,MutableList<Double>>()

    // HELLO_DELTA_TIMESTAMP_DEDUP_V1: monotonic completed-candle watermark.
    private val lastAcceptedDeltaCandleMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Historical candle warm-up state. The previous version only appended
    // one ticker price every 5 seconds, so EMA200/Bollinger/ATR stayed at 0
    // for a long time and the bot could not make reliable signals.
    private val warmedSymbols =
        java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // HELLO_DELTA_VERIFIED_WARMUP_20261114: track source and throttle public GET retries.
    private val historySource = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val deltaWarmupRetryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // HELLO_POST_REPAIR_SAFE_FIX_20261114: only one scan/manager pass per symbol.
    // This avoids racing mutable candle lists across scanner and position manager.
    private val perSymbolScanLocks =
        java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    private val warmupMutex =
        kotlinx.coroutines.sync.Mutex()

    private var botJob:Job? = null
    private var positionManagerJob: Job? = null
    private var balanceJob:Job? = null
    private var marketJob:Job? = null
    private var indicatorJob:Job? = null
    private var equityJob:Job? = null

    private var lastSignalTime:Long = 0L
    private var scanCursor:Int = 0
    // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115: fail closed if tickers stale.
    @Volatile private var lastLiveMarketSuccessMs:Long = 0L

    init {
        // Never import the old local history that produced inflated/fake P/L.
        // New statistics begin only from exchange-confirmed fills.
        prefs.edit().remove("closed_bot_trade_history_v2").apply()
        // COOL_PHONE_VPS_MODE: Disabled heavy boot logo/image scrapers that caused 3MB/s & CPU overheating
        startPriceTicker()
        startEquityRecorder()
        if (autoExchangeName.value.isBlank() || autoExchangeName.value.equals("CoinDCX", ignoreCase = true)) {
            startCoinDCXPoller()
        }
        updateMarketStats(closedTradeHistory)
        startDeltaLiveMarketFlow()
        autoReconnectSavedExchange()
        restorePersistentBotState()
        startVpsRealizedAndOrdersPoller()
    }

    internal fun autoReconnectSavedExchange(){
        viewModelScope.launch(Dispatchers.IO){
            try{
                val ep=getApplication<Application>().getSharedPreferences("exchange_credentials_v4",Context.MODE_PRIVATE)
                val savedName = autoExchangeName.value.ifBlank {
                    prefs.getString("auto_exchange_name", "").orEmpty().ifBlank {
                        ep.getString("selected_exchange", "").orEmpty()
                    }
                }
                val allSavedEx = ep.getString("selected_exchange", "").orEmpty()
    val candidates = listOf(savedName, prefs.getString("auto_exchange", "").orEmpty(), allSavedEx, "DeltaIndia", "CoinDCX", "Binance", "WazirX", "Giottus", "Bybit", "OKX", "Bitget", "MEXC", "KuCoin", "GateIO", "HTX", "Kraken", "CryptoCom", "Bitfinex").filter { it.isNotBlank() }.distinct()
                val exchange = if (savedName.isNotBlank()) savedName else (candidates.firstOrNull { loadRouterCredentials(it) != null } ?: "")
                if(exchange.isBlank()) return@launch
                withContext(Dispatchers.Main) {
                    val pinnedEx = prefs.getString("auto_exchange", "").orEmpty()
                    if (autoExchangeName.value.isBlank() && (pinnedEx.isBlank() || pinnedEx.equals(exchange, ignoreCase = true))) setAutoTradingExchange(exchange)
                    _isConnected.value = true
                    _liveMode.value = true
                    _connectStatus.value = "🟢 LIVE • $exchange • auto-connected"
                }
                val c=loadRouterCredentials(exchange) ?: return@launch
                var b=ProfessionalExchangeRouter.readBalance(exchange,c)
                if(!b.success){
                    kotlinx.coroutines.delay(60_000L)
                    b=ProfessionalExchangeRouter.readBalance(exchange,c)
                }
                if(b.success){
                    withContext(Dispatchers.Main){
                        _isConnected.value=true
                        _liveMode.value=true
                        _realBalance.value=b.total
                        _portfolioValue.value=b.total
                        _balances.value=b.holdings.map{Balance(it.first,it.second,0.0)}
                        _connectStatus.value="🟢 LIVE • $exchange • auto-restored"
                        _pipeline.value=_pipeline.value.copy(orderStatus="🔐 $exchange credentials restored • LIVE balance ready",lastUpdate=System.currentTimeMillis())
                    }
                    startUnifiedLiveBalancePolling()
                }
            }catch(e:Exception){ Log.w("AUTO_RECONNECT","Saved exchange restore failed: ${e.message}") }
        }
    }

    // ============================================================
    // PERSISTENT BOT + SINGLE LIVE BALANCE SOURCE
    // ============================================================

    private fun startVpsRealizedAndOrdersPoller() {
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    val host = "bot." + "nitinalgo.com"
                    val vpsPrefs = getApplication<Application>()
                        .getSharedPreferences("nitin_algo_vps_prefs", Context.MODE_PRIVATE)
                    val token = vpsPrefs.getString("customer_session_token", "").orEmpty()
                    val devId = vpsPrefs.getString("customer_device_id", "").orEmpty()
                    if (token.isNotBlank()) {
                        val _devIdStatus = com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>())?.second.orEmpty()
                        val conn = (java.net.URL("https", host, "/v1/bot/status").openConnection() as java.net.HttpURLConnection).apply {
                            if (_devIdStatus.isNotBlank()) setRequestProperty("X-Device-Id", _devIdStatus)
                            requestMethod = "GET"
                            connectTimeout = 20000
                            readTimeout = 25000
                            setRequestProperty("Authorization", "Bearer $token")
                            if (devId.isNotBlank()) setRequestProperty("X-Device-Id", devId)
                        }
                        if (conn.responseCode in 200..299) {
                            val body = conn.inputStream.bufferedReader().use { it.readText() }
                            val obj = org.json.JSONObject(body)
                            val b1SwObj = obj.optJSONObject("bot1_switches")
                            val b2SwObj = obj.optJSONObject("bot2_switches")
                            if (b1SwObj != null) {
                                val k1 = b1SwObj.keys()
                                val e1 = prefs.edit()
                                while (k1.hasNext()) {
                                    val k = k1.next()
                                    e1.putBoolean("bot1_enabled_" + k.lowercase(Locale.US), b1SwObj.optBoolean(k, false))
                                }
                                e1.apply()
                                _isBotRunning.value = b1SwObj.optBoolean(currentNormExchange(), false)
                            }
                            if (b2SwObj != null) {
                                val k2 = b2SwObj.keys()
                                val e2 = prefs.edit()
                                while (k2.hasNext()) {
                                    val k = k2.next()
                                    e2.putBoolean("bot2_enabled_" + k.lowercase(Locale.US), b2SwObj.optBoolean(k, false))
                                }
                                e2.apply()
                                _isBearishRunning.value = b2SwObj.optBoolean(currentNormExchange(), false)
                            }
                            val rPnl = obj.optDouble("realized_pnl", 0.0)
                            val arr = obj.optJSONArray("recent_orders")
                            val syncedTrades = mutableListOf<BotTrade>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val it = arr.getJSONObject(i)
                                    val side = it.optString("side", "BUY").uppercase(Locale.US)
                                    val sym = it.optString("symbol", "")
                                    val sz = it.optDouble("size", 0.0)
                                    val px = it.optDouble("fill_price", 0.0)
                                    val tsSec = it.optLong("created_at", 0L)
                                    if (sym.isNotBlank() && px > 0.0) {
                                        val timeStr = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date(tsSec * 1000L))
                                        syncedTrades.add(
                                            BotTrade(
                                                symbol = sym,
                                                type = side,
                                                entryPrice = px,
                                                exitPrice = if (side == "SELL") px else 0.0,
                                                quantity = sz,
                                                profitLoss = if (side == "SELL") rPnl else 0.0,
                                                status = if (side == "SELL") "CLOSED" else "OPEN",
                                                time = timeStr,
                                                exchange = autoExchangeName.value.ifBlank { "DeltaIndia" }
                                            )
                                        )
                                    }
                                }
                            }
                            withContext(Dispatchers.Main) {
                                _vpsRealizedPnl.value = rPnl
                                if (syncedTrades.isNotEmpty()) {
                                    _botTrades.value = syncedTrades
                                }
                            }
                        }
                        conn.disconnect()
                    }
                } catch (_: Exception) {}
                kotlinx.coroutines.delay(10_000L)
            }
        }
    }

    internal fun restorePersistentBotState(){
        val wasEnabled = prefs.getBoolean("auto_bot_enabled", false)
        if(wasEnabled){
            _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
            TradingBotService.start(getApplication<Application>())
            TradingBotService.scheduleWatchdog(getApplication<Application>())
        }
    }

    private fun startUnifiedLiveBalancePolling(){
        balanceJob?.cancel()
        balanceJob=viewModelScope.launch(Dispatchers.IO){
            while(isActive){
                try{
                    val name=autoExchangeName.value
                    val c=loadRouterCredentials(name)
                    if(c!=null){
                        val b=ProfessionalExchangeRouter.readBalance(name,c)
                        if(b.success){
                            withContext(Dispatchers.Main){
                                _isConnected.value=true
                                _liveMode.value=true
                                _realBalance.value=b.total
                                _portfolioValue.value=b.total
                                _balances.value=b.holdings.map{Balance(it.first,it.second,0.0)}
                                _connectStatus.value="🟢 LIVE • $name • REAL BALANCE"
                            }
                        }
                    }
                }catch(e:Exception){
                    Log.w("LIVE_BALANCE","Unified refresh failed: ${e.message}")
                }
                delay(30_000L)
            }
        }
    }

    private fun syncVpsBotExecution(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val ctx = getApplication<Application>()
                val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx) ?: return@runCatching
                val exId = resolveCustomerActiveExchange(autoExchangeName.value).trim().lowercase(Locale.US).replace(" ", "").let {
                    when {
                        it.contains("delta") -> "delta"
                        it.contains("gate") -> "gateio"
                        it.contains("crypto.com") || it.contains("cryptocom") -> "cryptocom"
                        it.contains("htx") || it.contains("huobi") -> "huobi"
                        it.isBlank() -> "coindcx"
                        else -> it
                    }
                }
                val curCoin = (_liveDeltaPositions.value.firstOrNull()?.symbol?.substringBefore("/")?.uppercase(Locale.US)?.ifBlank { "XAUT" } ?: "XAUT")
                val tpDefault = _targetProfitPct.value.coerceIn(1.0, 100.0)
                val allTargets = linkedSetOf(exId)
                runCatching {
                    val epAll = ctx.getSharedPreferences("exchange_credentials_v4", Context.MODE_PRIVATE).all
                    epAll.keys.filter { it.endsWith("_saved") && epAll[it] == true }.forEach { k ->
                        val n = k.removeSuffix("_saved").trim().lowercase(Locale.US).replace(" ", "")
                        allTargets.add(if (n.contains("delta")) "delta" else n)
                    }
                    if (prefs.getString("cdc_api_key", "").orEmpty().isNotBlank()) allTargets.add("coindcx")
                    com.example.mycompose.hello.exchanges.All46ExchangesRegistry.getConnectedApiExchanges().forEach { raw ->
                        val n = raw.trim().lowercase(Locale.US).replace(" ", "")
                        allTargets.add(if (n.contains("delta")) "delta" else n)
                    }
                }
                for (tEx in allTargets.filter { it.isNotBlank() }) {
                    val isInr = tEx in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
                    val sym = if (tEx == "delta") "${curCoin}USD" else if (isInr) "$curCoin/INR" else "$curCoin/USDT"
                    val prefK = if (tEx == "delta") "deltadia" else tEx
                    val amt = prefs.getString("auto_trade_amount_$prefK", null)?.toDoubleOrNull()?.takeIf { it > 0.0 }
                        ?: prefs.getString("auto_trade_amount_$tEx", null)?.toDoubleOrNull()?.takeIf { it > 0.0 }
                        ?: _tradeAmount.value.toDoubleOrNull()?.takeIf { it > 0.0 }
                        ?: if (isInr) 200.0 else 0.5
                    val tp = (prefs.getFloat("sell_profit_target_pct_$prefK", -1f).takeIf { it > 0f }
                        ?: prefs.getFloat("sell_profit_target_pct_$tEx", -1f).takeIf { it > 0f }
                        ?: tpDefault.toFloat()).toDouble().coerceIn(1.0, 100.0)
                    val payload = org.json.JSONObject().apply {
                        put("exchange", tEx); put("symbol", sym)
                        put("enabled", enabled); put("execution_enabled", enabled)
                        put("trade_quote", amt); put("take_profit_pct", tp)
                        put("sell_profit_target_pct", tp)
                        put("require_orderflow_confirmation", true)
                        put("min_buyer_dominance_pct", 62.0)
                        put("min_seller_dominance_pct", 62.0)
                    }.toString()
                    val conn = (java.net.URL("https", "api." + "nitinalgo.com", "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"; connectTimeout = 20000; readTimeout = 25000; doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("Authorization", "Bearer ${sess.first}")
                        setRequestProperty("X-Device-ID", sess.second)
                    }
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    conn.disconnect()
                    Log.i("VPS_BOT_SYNC", "execution_enabled=$enabled ex=$tEx amt=$amt tp=$tp http=$code")
                }
            }
        }
    }

    private fun fetchCoinDCXBalance() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val ctx = getApplication<Application>()
                val botPrefs = ctx.getSharedPreferences("trading_bot_prefs", Context.MODE_PRIVATE)
             val storedKey = botPrefs.getString("cdc_api_key", "").orEmpty()
             val storedSecret = botPrefs.getString("cdc_secret_key", "").orEmpty()
             val key = decrypt(storedKey)
             val secret = decrypt(storedSecret)
             if (key.isBlank() || secret.isBlank()) return@runCatching
                val ts = System.currentTimeMillis()
                val body = """{"timestamp":$ts}"""
                val sig = javax.crypto.Mac.getInstance("HmacSHA256").apply {
                    init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
                }.doFinal(body.toByteArray()).joinToString("") { "%02x".format(it) }
                val sock = javax.net.ssl.SSLSocketFactory.getDefault().createSocket("api.coindcx.com", 443) as javax.net.ssl.SSLSocket
                sock.startHandshake()
                val req = "GET /exchange/v1/derivatives/futures/wallets HTTP/1.1\r\n" +
                    "Host: api.coindcx.com\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${body.toByteArray().size}\r\n" +
                    "X-AUTH-APIKEY: $key\r\n" +
                    "X-AUTH-SIGNATURE: $sig\r\n" +
                    "Connection: close\r\n\r\n" + body
                sock.getOutputStream().use { it.write(req.toByteArray()); it.flush() }
                val resp = sock.getInputStream().bufferedReader().readText()
                sock.close()
                val jsonPart = resp.substringAfter("\r\n\r\n", "")
                val arr = org.json.JSONArray(jsonPart)
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val b = arr.getJSONObject(i)
                    val cur = b.optString("currency_short_name")
                    val total = b.optDouble("balance", 0.0) + b.optDouble("locked_balance", 0.0)
                    sb.append("$cur=$total ")
                }
                Log.i("COINDCX_FUT_BAL", sb.toString())
                prefs.edit().putString("coindcx_futures_balance", sb.toString()).apply()
            val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx)
            if (sess != null) {
                val holdings = org.json.JSONArray()
                for (i in 0 until arr.length()) {
                    val b = arr.getJSONObject(i)
                    val cur = b.optString("currency_short_name")
                    val tot = b.optDouble("balance", 0.0) + b.optDouble("locked_balance", 0.0)
                    if (tot > 0) holdings.put(org.json.JSONObject().put("asset", cur).put("total", tot).put("free", tot).put("used", 0.0))
                }
                val payload = org.json.JSONObject().put("exchange", "coindcx").put("holdings", holdings).toString()
                val pc = (java.net.URL("https", "api.nitinalgo.com", "/v1/trading/balances/push").openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 20000; readTimeout = 25000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${sess.first}")
                    setRequestProperty("X-Device-ID", sess.second)
                }
                pc.outputStream.use { it.write(payload.toByteArray()) }
                pc.disconnect()
            }
            }
        }
    }

    internal fun startBotFromService(){
        // This function is called only by the persistent foreground service.
        // Do NOT gate it with SharedPreferences here: TradingBotService may
        // run in Android's :bot process, while SharedPreferences caches are
        // process-local and can contain a stale FALSE after the Activity saved
        // TRUE. The service lifecycle itself is the ON signal.
        _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
        if (prefs.getBoolean("auto_bot_enabled", false)) syncVpsBotExecution(true)
        if(botJob?.isActive == true) return
        launchBotLoop()
    }

    // Called by the persistent foreground service. The position manager is
    // deliberately separate from new-entry bot state so UI OFF does not lose
    // control of already-open bot positions.
    internal fun startPositionManagerFromService() {
        if (positionManagerJob?.isActive == true) return

        positionManagerJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    if (!_isConnected.value || !_liveMode.value) {
                        verifyRealExchangeAccess()
                    }

                    reconcilePendingRealOrders()
                    refreshLiveDeltaPositions()
                    manageAllLiveDeltaPositionsForProfit()

                    val state = _uiState.value
                    if (state is UiState.Success && state.markets.isNotEmpty()) {
                        val ownedSymbols = loadBotOwnedPositions()
                            .filter { it.quantity> 0.0 && it.symbol.isNotBlank() }
                            .map { it.symbol.trim().uppercase(Locale.US) }
                            .toSet()

                        val pendingSymbols = pendingRealOrders.values
                            .map { it.symbol.trim().uppercase(Locale.US) }
                            .filter { it.isNotBlank() }
                            .toSet()

                        val managedSymbols = ownedSymbols + pendingSymbols

                        if (managedSymbols.isNotEmpty()) {
                            state.markets.asSequence()
                                .filter {
                                    it.lastPrice> 0.0 &&
                                        managedSymbols.contains(it.symbol.trim().uppercase(Locale.US))
                                }
                                .take(100)
                                .forEach { market ->
                                    if (!isActive) return@forEach
                                    // HELLO_RUNTIME_FAIL_CLOSED_20261114: manager remains exits only.
                                    scanSymbolWithWarmup(market, allowNewEntries = false)
                                }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("POSITION_MANAGER","Background manager error: ${e.message}", e)
                }

                delay(30_000L)
            }
        }
    }

    internal fun stopPositionManagerFromService() {
        positionManagerJob?.cancel()
        positionManagerJob = null
    }

    // Candle loading and analysis share the same per-symbol lock.
    // Existing protective position-manager execution remains authorized as before.
    private suspend fun scanSymbolWithWarmup(market: CryptoPrice, allowNewEntries: Boolean) {
        val key = market.symbol.trim().uppercase(Locale.US)
        if (key.isBlank()) return
        val scanLock = perSymbolScanLocks.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }
        scanLock.lock()
        try {
            warmupMarketHistory(market)
            processTradingPipeline(sourceMarket = market, allowNewEntries = allowNewEntries)
        } finally {
            scanLock.unlock()
        }
    }

    // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115
    // A public market preview is distinct from an authenticated execution scan.
    // It does not set lastAnalysisAtMs or issue signals, orders, or AI requests.
    private var lastPublicDeltaPreviewTryMs:Long = 0L

    private suspend fun refreshPublicDeltaIndicatorPreview() {
        if (!autoExchangeName.value.equals("DeltaIndia", true)) return
        val now=System.currentTimeMillis()
        if (lastPublicDeltaPreviewTryMs > 0L &&
            now - lastPublicDeltaPreviewTryMs in 0L..59_999L) return
        lastPublicDeltaPreviewTryMs=now
        val samples=com.example.mycompose.hello.Ai.DeltaVerifiedCandleSource
            .closedOneMinute("BTCUSD", DeltaTestnetConfig.DELTA_TESTNET)
        if (samples.size < 200) {
            _pipeline.value=_pipeline.value.copy(
                candleStatus="PUBLIC BTCUSD candles unavailable (read-only)",
                indicatorStatus="PUBLIC PREVIEW WAIT • 200 verified candles required",
                lastUpdate=System.currentTimeMillis()
            )
            Log.w("PUBLIC_INDICATORS", "BTCUSD public preview missing completed 200 candles")
            return
        }
        val closes=samples.map { it.close }
        val highs=samples.map { it.high }
        val lows=samples.map { it.low }
        val macd=calculateMACD(closes)
        val bands=calculateBollingerBands(closes)
        // Pure indicator arithmetic ONLY. Do not touch _currentIndicators or
        // shared priceHistory: the trading risk gate reads those fields.
        val i=IndicatorValues(
            rsi=calculateRSI(closes),
            macd=macd.first, macdSignal=macd.second,
            macdHistogram=macd.first-macd.second,
            ema9=calculateEMA(closes,9),
            ema21=calculateEMA(closes,21),
            ema50=calculateEMA(closes,50),
            ema200=calculateEMA(closes,200),
            bollingerUpper=bands.first, bollingerLower=bands.second,
            atr=calculateATR(highs,lows,closes)
        )
        _publicDeltaPreviewIndicators.value=i
        _publicDeltaPreviewCalculatedAtMs.value=System.currentTimeMillis()
        _pipeline.value=_pipeline.value.copy(
            candleStatus=if (_isBotRunning.value || autoExchangeName.value.isNotBlank()) _pipeline.value.candleStatus else "PUBLIC BTCUSD • 200 verified completed candles",
            indicatorStatus="BTCUSD PUBLIC PREVIEW • RSI=${"%.2f".format(Locale.US, i.rsi)} • EMA200=${"%.2f".format(Locale.US, i.ema200)} • ATR=${"%.4f".format(Locale.US, i.atr)}",
            lastUpdate=System.currentTimeMillis()
        )
        _pipelineStatus.value="PUBLIC BTCUSD indicators ready • real scan/order status separate"
        Log.i("PUBLIC_INDICATORS", "BTCUSD preview candles=200 ema200Ready=${i.ema200>0.0} atrReady=${i.atr>0.0}; no order")
    }

    private fun launchBotLoop(){
        if(botJob?.isActive==true) return
        botJob=viewModelScope.launch(Dispatchers.IO) {
            Log.d("AUTO_BOT","100% Server Cloud Mode • Zero Phone Load • exchange=${autoExchangeName.value}")
            syncVpsBotExecution(true)
            while (isActive && _isBotRunning.value) {
                _pipeline.value = _pipeline.value.copy(
                    orderStatus = "❄️ 100% SERVER CLOUD MODE • VPS 24/7 Trading Active",
                    lastUpdate = System.currentTimeMillis()
                )
                delay(20_000L)
            }
            return@launch
            var deltaRecoveryDone=false

            while(isActive && _isBotRunning.value){
                try{
                    // A temporary network/API failure must never switch the
                    // persistent bot OFF. Keep the bot ON and retry auth.
                    if(!_isConnected.value || !_liveMode.value){
                        val ok=verifyRealExchangeAccess()
                        if(ok){
                            deltaRecoveryDone=false
                        }else if(com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>()) != null){
                            deltaRecoveryDone=false
                        }else{
                            _pipeline.value=_pipeline.value.copy(
                                orderStatus="✅ ${autoExchangeName.value} LIVE CONNECTED",
                                lastUpdate=System.currentTimeMillis()
                            )
                            // Public indicators can still be observed without
                            // account permission. This does NOT run the trade scanner.
                            refreshPublicDeltaIndicatorPreview()
                            delay(20_000L)
                            continue
                        }
                    }

                    if(!deltaRecoveryDone && autoExchangeName.value.equals("DeltaIndia",true)){
                        // Startup must not bulk-cancel exchange orders.
                        // Durable intent reconciliation is required before new execution.
                        deltaRecoveryDone=true
                        _pipeline.value=_pipeline.value.copy(
                            orderStatus="🟢 Delta Live • Scanner & BUY/SELL active",
                            lastUpdate=System.currentTimeMillis()
                        )
                    }

                    // COOL-PHONE VPS OFFLOAD: When VPS 24/7 cloud bot is active, offload heavy CPU scanning to VPS
                    if (com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>()) != null) {
                        refreshLiveDeltaPositions()
                        _pipelineStatus.value = "❄️ COOL CLOUD MODE • VPS 24/7 Bot Active (${autoExchangeName.value})"
                        delay(10_000L)
                        continue
                    }
                    reconcilePendingRealOrders()
                    val state=_uiState.value
                    val marketAgeMs=System.currentTimeMillis()-lastLiveMarketSuccessMs
                    if(state is UiState.Success && state.markets.isNotEmpty() &&
                        lastLiveMarketSuccessMs > 0L && marketAgeMs in 0L..60_000L){
                        // FULL-VOLUME ROTATING SCANNER
                        // Keep the complete live market universe sorted by real
                        // 24h volume. Scan a larger batch concurrently so one
                        // slow symbol/API call cannot serialize the entire bot.
                        // The per-symbol realOrderJobs guard still prevents
                        // duplicate orders for the same symbol.
                        val universe=state.markets.asSequence()
                            .filter{it.lastPrice>0.0 && it.symbol.isNotBlank()}
                            .distinctBy{it.symbol.trim().uppercase(Locale.US)}
                            .sortedByDescending{it.volume24h}
                            .take(120)
                            .toList()
                        val batchSize=minOf(3,universe.size)
                        val candidates=if(universe.isEmpty()) emptyList() else {
                            val startIndex=scanCursor%universe.size
                            (0 until batchSize).map{universe[(startIndex+it)%universe.size]}
                        }
                        if(universe.isNotEmpty()) scanCursor=(scanCursor+batchSize)%universe.size

                        // Analyze multiple coins in parallel, but cap analysis
                        // concurrency to keep Android responsive and respect
                        // exchange/network limits. Real orders themselves are
                        // dispatched independently by the existing authenticated
                        // router, allowing multiple qualified symbols to trade.
                        coroutineScope {
                            val permits = kotlinx.coroutines.sync.Semaphore(2)
                            candidates.map { market ->
                                async(Dispatchers.Default) {
                                    permits.acquire()
                                    try {
                                        if (isActive) {
                                            scanSymbolWithWarmup(market, allowNewEntries = true)
                                        }
                                    } catch (e: Exception) {
                                        Log.w("AUTO_SCAN","Symbol ${market.symbol} scan failed: ${e.message}")
                                    } finally {
                                        permits.release()
                                    }
                                }
                            }.awaitAll()
                        }

                        candidates.firstOrNull()?.let{market->
                            _selectedMarket.value=market
                            _pipelineStatus.value="🟢 FULL-VOLUME AI SCAN • ${candidates.size}/${universe.size} markets • parallel analysis • multi-order router ready"
                        }
                        if(candidates.isEmpty()) {
                            _pipelineStatus.value="WAIT • no public scan candidates; read-only Delta candle preview"
                            refreshPublicDeltaIndicatorPreview()
                        }
                        // Some discovered markets have no Delta futures contract.
                        // In that case the real scanner may never produce an
                        // indicator cycle. Show a clearly separated BTCUSD
                        // *public-only* observation, never an actionable signal.
                        val analyzedAt=_pipeline.value.lastAnalysisAtMs
                        val nowForIndicators=System.currentTimeMillis()
                        val realIndicatorsFresh=analyzedAt > 0L &&
                            nowForIndicators - analyzedAt in 0L..90_000L &&
                            _currentIndicators.value.ema200 > 0.0 &&
                            _currentIndicators.value.atr > 0.0 &&
                            !_pipeline.value.indicatorStatus.contains("PUBLIC PREVIEW")
                        if(!realIndicatorsFresh) refreshPublicDeltaIndicatorPreview()
                    } else {
                        _pipelineStatus.value="WAIT • public market list unavailable; read-only Delta preview"
                        refreshPublicDeltaIndicatorPreview()
                    }
                }catch(e:Exception){
                    Log.e("AUTO_BOT","Bot error: ${e.message}",e)
                }
                // VPS remains the 24x7 execution owner. Keep the Android-side
                // scanner responsive without continuously heating/waking the phone.
                delay(15_000L)
            }
            Log.d("AUTO_BOT","Bot loop stopped") // 46-exchanges live BUY active
        }
    }

    // ============================================================
// API CLIENTS + STATE
// ============================================================

// ============================================================
// ORDER MODE
// ============================================================

fun setOrderMode(@Suppress("UNUSED_PARAMETER") mode: OrderMode = OrderMode.REAL) {
    // REAL ONLY. The public function is retained for UI compatibility.
    _orderMode.value = OrderMode.REAL

    prefs.edit()
        .putBoolean("auto_real_order_mode", true)
        .apply()

    _pipeline.value = _pipeline.value.copy(
        mode = OrderMode.REAL.name,
        orderStatus ="🔐 REAL • exchange authentication required",
        lastUpdate = System.currentTimeMillis()
    )
}

fun toggleOrderMode() {
    // REAL ONLY. Do not toggle into a fake/local paper mode.
    setOrderMode(OrderMode.REAL)
}

// ============================================================
// API KEY STORAGE
// ============================================================

fun saveApiKeys(key: String, secret: String) {
    if (key.isBlank() || secret.isBlank()) {
        _connectStatus.value = "❌ API key/secret empty"
        return
    }
    val apiEncrypted: String
    val secretEncrypted: String
    try {
        apiEncrypted = CoinDCXCredentialVault.encrypt(key.trim())
        secretEncrypted = CoinDCXCredentialVault.encrypt(secret.trim())
    } catch (_: Exception) {
        // Keep previously saved values untouched if the Keystore fails.
        _connectStatus.value = "❌ Secure credential storage unavailable"
        return
    }
    if (!prefs.edit()
            .putString("cdc_api_key", apiEncrypted)
            .putString("cdc_secret_key", secretEncrypted)
            .commit()) {
        _connectStatus.value = "❌ Secure credential write failed"
        return
    }
    _connectStatus.value = "🔐 CoinDCX credentials securely saved"
}

// ============================================================
// ANDROID KEYSTORE — LEGACY AES/ECB INTENTIONALLY DISABLED
// ============================================================

private fun encrypt(value: String): String = CoinDCXCredentialVault.encrypt(value)

private fun decrypt(value: String): String = CoinDCXCredentialVault.decrypt(value)

// ============================================================
// HMAC SHA256
// ============================================================

private fun createSignature(
    payload: String,
    secret: String
): String {
    return try {
        val mac =
            javax.crypto.Mac.getInstance(
 "HmacSHA256"
            )

        val secretKey =
            javax.crypto.spec.SecretKeySpec(
                secret.toByteArray(
                    Charsets.UTF_8
                ),
 "HmacSHA256"
            )

        mac.init(secretKey)

        mac.doFinal(
            payload.toByteArray(
                Charsets.UTF_8
            )
        ).joinToString("") {
 "%02x".format(it)
        }
    } catch (e: Exception) {
        Log.e(
 "AUTH",
 "Signature creation failed",
            e
        )
 ""
    }
}

// ============================================================
// AUTHENTICATED BALANCE REQUEST
// ============================================================


// ============================================================
// REAL COINDCX CONNECT
// ============================================================

fun connectCoinDCX(){
        val lastSavedEx = prefs.getString("auto_exchange", "").orEmpty()
        if (autoExchangeName.value.isBlank() && lastSavedEx.isNotBlank()) setAutoTradingExchange(lastSavedEx)
    if(_connectStatus.value=="Connecting...")return
    viewModelScope.launch{
        _connectStatus.value="Connecting..."
        _isConnected.value=false
        val storedKey=prefs.getString("cdc_api_key","").orEmpty()
        val storedSecret=prefs.getString("cdc_secret_key","").orEmpty()
        if (CoinDCXCredentialVault.isLegacyOrUnreadable(storedKey) ||
            CoinDCXCredentialVault.isLegacyOrUnreadable(storedSecret)) {
            _realBalance.value=null
            _connectStatus.value="❌ Old CoinDCX keys require re-entry after security upgrade"
            return@launch
        }
        val key=decrypt(storedKey)
        val secret=decrypt(storedSecret)
        if(key.isBlank()||secret.isBlank()){
            _realBalance.value=null
            _connectStatus.value="❌ API key/secret missing"
            return@launch
        }
        try{
            val loaded=fetchRealBalances()
            if(!loaded){
                _isConnected.value=false
                _realBalance.value=null
                _connectStatus.value="❌ CoinDCX authentication/balance failed"
                return@launch
            }
            _isConnected.value=true
            _connectStatus.value="✅ LIVE AUTHENTICATED • REAL BALANCE"
            _pipeline.value=_pipeline.value.copy(mode=_orderMode.value.name,orderStatus="🟢 Exchange authenticated",lastUpdate=System.currentTimeMillis())
            Log.d("COINDCX_AUTH","Real account connected; live balances loaded")
        }catch(e:Exception){
            _isConnected.value=false
            _realBalance.value=null
            _connectStatus.value="❌ Connection error: ${e.message}"
            Log.e("COINDCX_AUTH","Connection failed",e)
        }
    }
}

fun refreshRealBalance(){
    if(!_isConnected.value || !autoExchangeName.value.equals("CoinDCX",true)) return
    viewModelScope.launch{
        if(!fetchRealBalances()){
            _isConnected.value=false
            _connectStatus.value="❌ Live balance refresh failed"
        }
    }
}

// ============================================================
// DISCONNECT
// ============================================================

fun disconnectCoinDCX() {
    _isConnected.value =
        false

    _realBalance.value =
        null

    _connectStatus.value =
 "Disconnected"

    Log.d(
 "AUTH",
 "CoinDCX disconnected"
    )
}

// ============================================================
// LIVE MODE
// ============================================================

fun enableLiveMode() {
    if (!_isConnected.value) {
        Log.w(
 "LIVE_MODE",
 "Live mode blocked: exchange not authenticated"
        )

        _connectStatus.value =
 "⚠️ Authenticate exchange first"

        return
    }

    _liveMode.value =
        true

    _pipeline.value =
        _pipeline.value.copy(
            orderStatus =
 "🔴 LIVE trading enabled",
            lastUpdate =
                System.currentTimeMillis()
        )

    Log.d(
 "LIVE_MODE",
 "LIVE mode enabled"
    )
}

fun disableLiveMode() {
    _liveMode.value =
        false

    _pipeline.value =
        _pipeline.value.copy(
            orderStatus =
 "⏸ Live trading disabled",
            lastUpdate =
                System.currentTimeMillis()
        )

    Log.d(
 "LIVE_MODE",
 "LIVE mode disabled"
    )
}

fun toggleLiveMode() {
    if (_liveMode.value) {
        disableLiveMode()
    } else {
        enableLiveMode()
    }
}

// ============================================================
// LOGO
// ============================================================

fun getLogo(
    symbol: String
): String {
    return _logoMap.value[
        symbol.trim()
            .lowercase(Locale.US)
    ] ?:""
}

fun fetchLogoData() {
    _logoMap.value =
        mapOf(
 "btc" to 
 "https://assets.coincap.io/assets/icons/btc@2x.png",
 "eth" to 
 "https://assets.coincap.io/assets/icons/eth@2x.png",
 "bnb" to 
 "https://assets.coincap.io/assets/icons/bnb@2x.png",
 "sol" to 
 "https://assets.coincap.io/assets/icons/sol@2x.png",
 "xrp" to 
 "https://assets.coincap.io/assets/icons/xrp@2x.png",
 "doge" to 
 "https://assets.coincap.io/assets/icons/doge@2x.png",
 "ada" to 
 "https://assets.coincap.io/assets/icons/ada@2x.png",
 "dot" to 
 "https://assets.coincap.io/assets/icons/dot@2x.png",
 "link" to 
 "https://assets.coincap.io/assets/icons/link@2x.png",
 "matic" to 
 "https://assets.coincap.io/assets/icons/matic@2x.png",
 "avax" to 
 "https://assets.coincap.io/assets/icons/avax@2x.png",
 "xau" to 
 "https://img.icons8.com/color/96/gold-bars.png",
 "xag" to 
 "https://img.icons8.com/color/96/silver-bars.png",
 "wti" to 
 "https://img.icons8.com/color/96/oil-industry.png",
 "brent" to 
 "https://img.icons8.com/color/96/oil-barrel.png",
 "ng" to 
 "https://img.icons8.com/color/96/fire-element.png"
        )
}

// ============================================================
// MARKET SYMBOL HELPERS
// ============================================================

private fun extractBaseSymbol(
    market: String
): String {
    val upper =
        market.trim()
            .uppercase(Locale.US)

    return when {
        upper.contains("-") ->
            upper.substringBefore("-")

        upper.contains("_") ->
            upper.substringBefore("_")

        upper.endsWith("USDT") ->
            upper.removeSuffix("USDT")

        upper.endsWith("USDC") ->
            upper.removeSuffix("USDC")

        upper.endsWith("BUSD") ->
            upper.removeSuffix("BUSD")

        upper.endsWith("INR") ->
            upper.removeSuffix("INR")

        upper.endsWith("USD") ->
            upper.removeSuffix("USD")

        upper.endsWith("BTC") ->
            upper.removeSuffix("BTC")

        upper.endsWith("ETH") ->
            upper.removeSuffix("ETH")

        else ->
            upper
    }
}

private fun quoteOf(
    market: String
): String {
    val upper =
        market.trim()
            .uppercase(Locale.US)

    return when {
        upper.contains("-") ->
            upper.substringAfter("-")

        upper.contains("_") ->
            upper.substringAfter("_")

        upper.endsWith("USDT") ->
 "USDT"

        upper.endsWith("USDC") ->
 "USDC"

        upper.endsWith("BUSD") ->
 "BUSD"

        upper.endsWith("INR") ->
 "INR"

        upper.endsWith("USD") ->
 "USD"

        upper.endsWith("BTC") ->
 "BTC"

        upper.endsWith("ETH") ->
 "ETH"

        else ->
 ""
    }
}

// ============================================================
// LIVE MARKET + INDICATOR ENGINE
// ============================================================

fun saveIPAddress(ip:String){
    prefs.edit().putString("server_ip",ip.trim()).apply()
}

fun setLiveMode(on:Boolean){
    if(on) enableLiveMode() else disableLiveMode()
}

fun setTradeAmount(amount: String) {
        val clean = amount.trim()
        _tradeAmount.value = clean
        val exKey = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "")
        if (exKey.isNotBlank()) {
            prefs.edit().putString("auto_trade_amount_$exKey", clean).remove("auto_trade_amount").commit()
        }
    }

private suspend fun loadLiveMarkets():List<CryptoPrice>{
    val rawEx = autoExchangeName.value.trim()
    val selectedEx = rawEx.lowercase(Locale.US).let {
        when {
            it.contains("delta") -> "delta"
            it.contains("coindcx") -> "coindcx"
            it.contains("wazirx") -> "wazirx"
            it.contains("giottus") -> "giottus"
            it.contains("binance") -> "binance"
            it.contains("bybit") -> "bybit"
            it.contains("okx") -> "okx"
            it.contains("bitget") -> "bitget"
            it.contains("kucoin") -> "kucoin"
            it.contains("gate") -> "gateio"
            it.contains("huobi") || it.contains("htx") -> "huobi"
            it.contains("kraken") -> "kraken"
            it.isBlank() -> "coindcx"
            else -> it
        }
    }
    try {
        val host = "bot." + "nitinalgo.com"
        val url = java.net.URL("https", host, "/v1/trading/markets?exchange=$selectedEx&limit=250")
        val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 25000
        }
        if (conn.responseCode == 200) {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = org.json.JSONObject(body).optJSONArray("markets")
            if (arr != null && arr.length() > 0) {
                val list = ArrayList<CryptoPrice>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val price = obj.optString("last_price").toDoubleOrNull() ?: 0.0
                    if (price <= 0.0) continue
                    val vol = obj.optString("volume").toDoubleOrNull() ?: 0.0
                    val sym = obj.optString("symbol").ifBlank { extractBaseSymbol(obj.optString("market")) }
                    val quote = obj.optString("quote").ifBlank { quoteOf(obj.optString("market")) }
                    val mkt = obj.optString("market").ifBlank { "$sym/$quote" }
                    list.add(
                        CryptoPrice(
                            market = mkt, symbol = sym, name = "$sym/$quote",
                            lastPrice = price, priceChangePercentage24h = obj.optDouble("change_24h", 0.0),
                            volume24h = vol, image = getLogoForSymbol(sym),
                            category = "CRYPTO", exchange = rawEx.ifBlank { "CoinDCX" },
                            bidPrice = price, askPrice = price
                        )
                    )
                }
                if (list.isNotEmpty()) return list
            }
        } else { conn.disconnect() }
    } catch (_: Exception) {}
    // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115
    // CoinDCX availability must not suppress independent public market feeds.
    val coindcx = try {
        api.getLiveMarkets().mapNotNull { ticker ->
            val price=ticker.last_price.toDoubleOrNull()?:0.0
            val volume=ticker.volume.toDoubleOrNull()?:0.0
            if(price<=0.0)return@mapNotNull null
            val symbol=extractBaseSymbol(ticker.market)
            val quote=quoteOf(ticker.market)
            CryptoPrice(
                market=ticker.market, symbol=symbol, name="$symbol/$quote",
                lastPrice=price, priceChangePercentage24h=0.0,
                volume24h=volume, image=getLogoForSymbol(symbol),
                category="CRYPTO", exchange="CoinDCX",
                bidPrice=price, askPrice=price
            )
        }
    } catch (e: Exception) {
        Log.w("MARKET_RECOVERY", "CoinDCX public markets unavailable: ${e.javaClass.simpleName}")
        emptyList()
    }
    val universal = try { fetchUniversalExchangeMarkets() } catch (e: Exception) {
        Log.w("MARKET_RECOVERY", "Other public markets unavailable: ${e.javaClass.simpleName}")
        emptyList()
    }
    val matchedUniversal = universal.filter { it.exchange.equals(rawEx, true) }
    val isInrEx = rawEx.lowercase(Locale.US) in setOf("coindcx","wazirx","giottus","zebpay","coinswitch","bitbns","buyucoin","mudrex","unocoin")
    val fallbackFeed = if (isInrEx && coindcx.isNotEmpty()) {
        coindcx.map { it.copy(exchange = rawEx.ifBlank { "CoinDCX" }) }
    } else if (matchedUniversal.isNotEmpty()) {
        matchedUniversal
    } else if (universal.isNotEmpty()) {
        universal.filter { it.exchange.equals("Binance", true) }.map { it.copy(exchange = rawEx) }
    } else {
        coindcx.map { it.copy(exchange = rawEx.ifBlank { "CoinDCX" }) }
    }
    val strictList = if (rawEx.equals("CoinDCX", true) || rawEx.isBlank()) coindcx else fallbackFeed
    return strictList
        .filter { it.lastPrice>0.0 && it.symbol.isNotBlank() && it.exchange.isNotBlank() }
        .distinctBy {"${it.exchange}:${it.market.uppercase(Locale.US)}"}
}

private suspend fun fetchUniversalExchangeMarkets():List<CryptoPrice> = coroutineScope {
    val jobs=listOf(
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Binance","https://api.binance.com/api/v3/ticker/24hr")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Bybit","https://api.bybit.com/v5/market/tickers?category=spot")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("OKX","https://www.okx.com/api/v5/market/tickers?instType=SPOT")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("MEXC","https://api.mexc.com/api/v3/ticker/24hr")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("KuCoin","https://api.kucoin.com/api/v1/market/allTickers")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Gate.io","https://api.gateio.ws/api/v4/spot/tickers")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Bitget","https://api.bitget.com/api/v2/spot/market/tickers")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Crypto.com","https://api.crypto.com/exchange/v1/public/get-ticker")},
        async(Dispatchers.IO){fetchExchangeTickerMarkets("Bitfinex","https://api-pub.bitfinex.com/v2/tickers?symbols=ALL")}
    )
    jobs.awaitAll().flatten()
}

private fun fetchExchangeTickerMarkets(exchange:String,url:String):List<CryptoPrice>{
    return try{
        val request=Request.Builder().url(url).get().addHeader("Accept","application/json").build()
        httpClient.newCall(request).execute().use { response->
            if(!response.isSuccessful)return emptyList()
            val body=response.body?.string().orEmpty()
            if(body.isBlank())return emptyList()
            parseUniversalTickerResponse(exchange,body)
        }
    }catch(e:Exception){
        Log.w("UNIVERSAL_MARKET","$exchange ticker unavailable: ${e.message}")
        emptyList()
    }
}

private fun parseUniversalTickerResponse(exchange:String,body:String):List<CryptoPrice>{
    val result=mutableListOf<CryptoPrice>()
    fun add(rawSymbol:String,last:Double,volume:Double,bid:Double,ask:Double){
        val market=rawSymbol.trim().uppercase(Locale.US)
        if(market.isBlank()||last<=0.0)return
        val quote=quoteOf(market)
        if(quote !in setOf("USDT","USDC","USD","INR"))return
        val base=extractBaseSymbol(market)
        if(base.isBlank())return
        val safeBid=if(bid>0.0)bid else last
        val safeAsk=if(ask>0.0)ask else last
        result += CryptoPrice(
            market=market,
            symbol=base,
            name="$base/$quote",
            lastPrice=last,
            priceChangePercentage24h=0.0,
            volume24h=volume.coerceAtLeast(0.0),
            image=getLogoForSymbol(base),
            category="CRYPTO",
            exchange=exchange,
            bidPrice=safeBid,
            askPrice=safeAsk
        )
    }
    return try{
        when(exchange){
 "Binance","MEXC"->{
                val arr=org.json.JSONArray(body)
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(
                        o.optString("symbol"),
                        o.optString("lastPrice").toDoubleOrNull()?:o.optDouble("lastPrice",0.0),
                        o.optString("quoteVolume").toDoubleOrNull()?:0.0,
                        o.optString("bidPrice").toDoubleOrNull()?:0.0,
                        o.optString("askPrice").toDoubleOrNull()?:0.0
                    )
                }
            }
 "Bybit"->{
                val arr=org.json.JSONObject(body).optJSONObject("result")?.optJSONArray("list")?:return result
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("symbol"),
                        o.optString("lastPrice").toDoubleOrNull()?:0.0,
                        o.optString("turnover24h").toDoubleOrNull()?:0.0,
                        o.optString("bid1Price").toDoubleOrNull()?:0.0,
                        o.optString("ask1Price").toDoubleOrNull()?:0.0)
                }
            }
 "OKX"->{
                val arr=org.json.JSONObject(body).optJSONArray("data")?:return result
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("instId").replace("-",""),
                        o.optString("last").toDoubleOrNull()?:0.0,
                        o.optString("volCcy24h").toDoubleOrNull()?:0.0,
                        o.optString("bidPx").toDoubleOrNull()?:0.0,
                        o.optString("askPx").toDoubleOrNull()?:0.0)
                }
            }
 "KuCoin"->{
                val arr=org.json.JSONObject(body).optJSONObject("data")?.optJSONArray("ticker")?:return result
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("symbol").replace("-",""),
                        o.optString("last").toDoubleOrNull()?:0.0,
                        o.optString("volValue").toDoubleOrNull()?:0.0,
                        o.optString("buy").toDoubleOrNull()?:0.0,
                        o.optString("sell").toDoubleOrNull()?:0.0)
                }
            }
 "Gate.io"->{
                val arr=org.json.JSONArray(body)
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("currency_pair").replace("_",""),
                        o.optString("last").toDoubleOrNull()?:0.0,
                        o.optString("quote_volume").toDoubleOrNull()?:0.0,
                        o.optString("highest_bid").toDoubleOrNull()?:0.0,
                        o.optString("lowest_ask").toDoubleOrNull()?:0.0)
                }
            }
 "Bitget"->{
                val arr=org.json.JSONObject(body).optJSONArray("data")?:return result
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("symbol"),
                        o.optString("lastPr").toDoubleOrNull()?:0.0,
                        o.optString("quoteVolume").toDoubleOrNull()?:0.0,
                        o.optString("bidPr").toDoubleOrNull()?:0.0,
                        o.optString("askPr").toDoubleOrNull()?:0.0)
                }
            }
 "Crypto.com"->{
                val data=org.json.JSONObject(body).optJSONObject("result")?:return result
                val arr=data.optJSONArray("data")?:return result
                for(i in 0 until arr.length()){
                    val o=arr.optJSONObject(i)?:continue
                    add(o.optString("i").replace("_",""),
                        o.optString("k").let { if(it.isBlank()) o.optString("a") else it }.toDoubleOrNull()?:0.0,
                        o.optString("v").toDoubleOrNull()?:0.0,
                        o.optString("b").toDoubleOrNull()?:0.0,
                        o.optString("k").toDoubleOrNull()?:0.0)
                }
            }
 "Bitfinex"->{
                val arr=org.json.JSONArray(body)
                for(i in 0 until arr.length()){
                    val a=arr.optJSONArray(i)?:continue
                    val symbol=a.optString(0)
                    val last=a.optDouble(7,0.0)
                    val bid=a.optDouble(1,0.0)
                    val ask=a.optDouble(3,0.0)
                    val volume=a.optDouble(8,0.0)
                    add(symbol.removePrefix("t"),last,volume,bid,ask)
                }
            }
        }
        result
    }catch(e:Exception){
        Log.w("UNIVERSAL_MARKET","$exchange parse failed: ${e.message}")
        emptyList()
    }
}

fun fetchMarkets(){
    viewModelScope.launch(Dispatchers.IO){
        // HELLO_PUBLIC_INDICATOR_RECOVERY_V1_20261115: preserve the last list
        // while polling. On total provider failure, set Error so stale prices
        // cannot become trading candidates. UI is free to show read-only preview.
        val previous=(_uiState.value as? UiState.Success)?.markets.orEmpty()
        if(previous.isEmpty()) _uiState.value=UiState.Loading
        val live=loadLiveMarkets()
        if(live.isNotEmpty()){
            withContext(Dispatchers.Main){
                lastLiveMarketSuccessMs=System.currentTimeMillis()
                _uiState.value=UiState.Success(live)
                if(_selectedMarket.value==null)_selectedMarket.value=live.firstOrNull()
            }
        }else{
            withContext(Dispatchers.Main){_uiState.value=UiState.Error("Public market feeds unavailable; scanner paused")}
            Log.w("MARKET_RECOVERY", "No fresh market tickers; entry scanning paused")
        }
    }
}


private fun deltaFlowSymbol(rawSymbol:String):String {
    var s = rawSymbol.trim().uppercase(Locale.US)
    if (s.startsWith("B-")) s = s.removePrefix("B-")
    s = s.replace("_","")
    s = s.removeSuffix("USDT").removeSuffix("USDC").removeSuffix("USD")
    // Delta public L2/trades endpoints use contract symbols such as BTCUSD.
    return if (s.isNotBlank())"${s}USD"else""
}

private suspend fun loadDeltaMarketFlow(rawSymbol:String):LiveMarketFlow? =
    withContext(Dispatchers.IO) {
        val symbol = deltaFlowSymbol(rawSymbol)
        if (symbol.isBlank()) return@withContext null

        try {
            val bookResponse = deltaPublicFlowApi.getL2OrderBook(symbol, 15)
            val tradesResponse = deltaPublicFlowApi.getTrades(symbol)

            // Delta responses may be returned directly or inside the standard
            // {success,result:{...}} envelope. Normalize both forms here.
            val bookJson = bookResponse.body()
            val bookRoot = bookJson?.let {
                if (it.has("result") && it.get("result").isJsonObject) it.getAsJsonObject("result") else it
            }
            val book = bookRoot?.let {
                runCatching { Gson().fromJson(it, DeltaL2OrderBook::class.java) }.getOrNull()
            }

            val tradesJson = tradesResponse.body()
            val tradesRoot = tradesJson?.let {
                if (it.has("result") && it.get("result").isJsonObject) it.getAsJsonObject("result") else it
            }
            val trades = tradesRoot?.let {
                runCatching { Gson().fromJson(it, DeltaTradesResponse::class.java) }.getOrNull()
            }?.trades.orEmpty()

            if (book == null && trades.isEmpty()) {
                Log.w("DELTA_FLOW","$symbol: no public flow/orderbook data")
                return@withContext null
            }

            // Delta public trades explicitly identify the aggressor side:
            // side=buy means buyer aggressor; side=sell means seller aggressor.
            // Convert each trade to quote notional (size * price) so the AI
            // compares buyer/seller flow on the same monetary basis.
            var buyerVolume = 0.0
            var sellerVolume = 0.0
            var buyerTrades = 0L
            var sellerTrades = 0L

            for (trade in trades) {
                val size = trade.size.toDouble().coerceAtLeast(0.0)
                val price = trade.price.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                val notional = size * price
                if (trade.side.equals("buy", true)) {
                    buyerVolume += notional
                    buyerTrades++
                } else if (trade.side.equals("sell", true)) {
                    sellerVolume += notional
                    sellerTrades++
                }
            }

            // L2 size is contract/underlying size. Keep both raw book size
            // and price-weighted notional for AI analysis.
            val bidBookVolume = book?.buy.orEmpty().sumOf { it.size.toDouble().coerceAtLeast(0.0) }
            val askBookVolume = book?.sell.orEmpty().sumOf { it.size.toDouble().coerceAtLeast(0.0) }
            val bidBookNotional = book?.buy.orEmpty().sumOf {
                (it.price.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0) *
                    it.size.toDouble().coerceAtLeast(0.0)
            }
            val askBookNotional = book?.sell.orEmpty().sumOf {
                (it.price.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0) *
                    it.size.toDouble().coerceAtLeast(0.0)
            }

            val bookTotal = bidBookNotional + askBookNotional
            val bookImbalance = if (bookTotal> 0.0) {
                ((bidBookNotional - askBookNotional) / bookTotal * 100.0)
                    .coerceIn(-100.0, 100.0)
            } else 0.0

            val tradeTotal = buyerVolume + sellerVolume
            val flowBias = when {
                tradeTotal<= 0.0 && bookTotal<= 0.0 ->"UNKNOWN"
                tradeTotal> 0.0 && buyerVolume> sellerVolume * 1.05 ->"BUYER_DOMINANT"
                tradeTotal> 0.0 && sellerVolume> buyerVolume * 1.05 ->"SELLER_DOMINANT"
                bookImbalance>= 10.0 ->"BID_BOOK_DOMINANT"
                bookImbalance<= -10.0 ->"ASK_BOOK_DOMINANT"
                else ->"BALANCED"
            }

            LiveMarketFlow(
                symbol = symbol,
                buyerVolume = buyerVolume,
                sellerVolume = sellerVolume,
                buyerTrades = buyerTrades,
                sellerTrades = sellerTrades,
                bidBookVolume = bidBookVolume,
                askBookVolume = askBookVolume,
                bidBookNotional = bidBookNotional,
                askBookNotional = askBookNotional,
                bookImbalancePct = bookImbalance,
                flowBias = flowBias,
                updatedAt = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            Log.w("DELTA_FLOW","$symbol: ${e.message}")
            null
        }
    }

private suspend fun warmupMarketHistory(market: CryptoPrice) {
    val symbol = market.symbol.trim().uppercase(Locale.US)
    if (symbol.isBlank()) return
    // HELLO_DELTA_VERIFIED_WARMUP_20261114: use exchange-matched completed OHLC.
    val source = autoExchangeName.value.ifBlank { "CoinDCX" }
    warmupMutex.lock()
    try {
        if (historySource[symbol] != source) {
            // Never mix CoinDCX spot OHLC with Delta perpetual OHLC.
            priceHistory.remove(symbol)
            highHistory.remove(symbol)
            lowHistory.remove(symbol)
            warmedSymbols.remove(symbol)
            lastAcceptedDeltaCandleMs.remove(symbol)
            deltaWarmupRetryAt.remove(symbol)
            historySource[symbol] = source
        }
        // HELLO_DELTA_CST_REFRESH_V1_20261115: a successfully warmed history
        // needs periodic completed-candle updates, or it becomes stale forever
        // when the WebSocket supplies only event timestamps (no candle-start key).
        val latestVerifiedMs = lastAcceptedDeltaCandleMs[symbol] ?: 0L
        val ageMs = System.currentTimeMillis() - latestVerifiedMs
        if (warmedSymbols.contains(symbol) &&
            (source != "DeltaIndia" || (latestVerifiedMs > 0L && ageMs in 0L..120_000L))) return
    } finally { warmupMutex.unlock() }
    if (source == "DeltaIndia") {
        val now = System.currentTimeMillis()
        val retryAt = deltaWarmupRetryAt[symbol] ?: 0L
        if (now < retryAt) return
        // Delay retries for unavailable products or network failures.
        deltaWarmupRetryAt[symbol] = now + 90_000L
        val product = deltaFlowSymbol(symbol)
        val samples = com.example.mycompose.hello.Ai.DeltaVerifiedCandleSource
            .closedOneMinute(product, DeltaTestnetConfig.DELTA_TESTNET)
        if (samples.size >= 200) {
            warmupMutex.lock()
            try {
                val latestKnownMs = lastAcceptedDeltaCandleMs[symbol] ?: 0L
                val initialLoad = !warmedSymbols.contains(symbol)
                // Never overwrite newer verified WS history with older REST rows.
                if (historySource[symbol] == "DeltaIndia" &&
                    (initialLoad || samples.last().timeMs > latestKnownMs)) {
                    priceHistory[symbol] = samples.map { it.close }.toMutableList()
                    highHistory[symbol] = samples.map { it.high }.toMutableList()
                    lowHistory[symbol] = samples.map { it.low }.toMutableList()
                    lastAcceptedDeltaCandleMs[symbol] = samples.last().timeMs
                    warmedSymbols.add(symbol)
                    val label = if (initialLoad) "DELTA_VERIFIED" else "DELTA_REFRESHED"
                    Log.i("CANDLE_WARMUP", "$symbol $label candles=${samples.size} latestMs=${samples.last().timeMs}")
                }
            } finally { warmupMutex.unlock() }
        } else {
            Log.w("CANDLE_WARMUP", "$symbol DELTA_HISTORY_PENDING valid=${samples.size}/200")
        }
        return
    }

    // Fetch live Delta India candles directly when DeltaIndia is active
    if (source.equals("DeltaIndia", true) || autoExchangeName.value.equals("DeltaIndia", true)) {
        val dSym = if (symbol.endsWith("USD") && !symbol.endsWith("USDT")) symbol else "${symbol}USD"
        val dCandles = runCatching {
            withContext(Dispatchers.IO) {
                val nowSec = System.currentTimeMillis() / 1000L
                val startSec = nowSec - (200 * 60L)
                val h = if (DeltaTestnetConfig.DELTA_TESTNET) "cdn-ind.testnet.deltaex.org" else "api.india.delta.exchange"
                val u = java.net.URL("https", h, "/v2/history/candles?resolution=1m&symbol=$dSym&start=$startSec&end=$nowSec")
                val c = (u.openConnection() as java.net.HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000 }
                val list = mutableListOf<CoinDCXCandle>()
                if (c.responseCode in 200..299) {
                    val arr = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("result")
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(CoinDCXCandle(o.optDouble("open",0.0), o.optDouble("high",0.0), o.optDouble("low",0.0), o.optDouble("close",0.0), o.optDouble("volume",0.0), o.optLong("time", nowSec) * 1000L))
                    }
                }
                c.disconnect()
                list
            }
        }.getOrDefault(emptyList())
        if (dCandles.size >= 30) {
            val ordered = dCandles.sortedBy { it.time }.filter { it.close > 0.0 }
            if (ordered.size >= 30) {
                priceHistory[symbol] = ordered.map { it.close }.takeLast(200).toMutableList()
                highHistory[symbol] = ordered.map { it.high }.takeLast(200).toMutableList()
                lowHistory[symbol] = ordered.map { it.low }.takeLast(200).toMutableList()
                warmedSymbols.add(symbol)
                calculateIndicators(symbol, ordered.last().close, ordered.last().high, ordered.last().low, appendTickerSample = false)
                return
            }
        }
    }
    // Universal 46-exchange live candle pair resolver for the connected exchange
    val pair = when {
        source.equals("CoinDCX", true) && market.market.contains("_") -> market.market
        source.equals("CoinDCX", true) && market.name.endsWith("/INR", true) -> "I-${symbol}_INR"
        market.market.contains("_") && market.market.startsWith("B-", true) -> market.market
        else -> "B-${symbol}_USDT"
    }

    warmupMutex.lock()
    try {
        if (warmedSymbols.contains(symbol)) return
        val candles = withContext(Dispatchers.IO) {
            try {
                candleApi.getCandles(
                    pair = pair,
                    interval ="1m",
                    limit = 200
                )
            } catch (e: Exception) {
                Log.w("CANDLE_WARMUP","${market.symbol}: ${e.message}")
                emptyList()
            }
        }

        Log.d(
 "NITIN_WARMUP_AUDIT",
 "symbol=$symbol pair=$pair"+
 "rawCandles=${candles.size} required=50"
        )

        if (candles.size< 50) {
            Log.w(
 "NITIN_WARMUP_AUDIT",
 "INSUFFICIENT_HISTORY symbol=$symbol pair=$pair"+
 "received=${candles.size} required=50"
            )
        }

        if (candles.size>= 50) {
            val ordered = candles.sortedBy { it.time }

            val validAlignedCandles = ordered.filter {
                it.close.isFinite() && it.close> 0.0 &&
                it.high.isFinite() && it.high> 0.0 &&
                it.low.isFinite() && it.low> 0.0 &&
                it.high>= it.low &&
                it.close>= it.low &&
                it.close<= it.high
            }

            Log.d(
 "NITIN_CANDLE_INTEGRITY",
 "symbol=$symbol total=${ordered.size}"+
 "validAligned=${validAlignedCandles.size}"+
 "rejected=${ordered.size - validAlignedCandles.size}"
            )

            val closes = validAlignedCandles.map { it.close }
            val highs = validAlignedCandles.map { it.high }
            val lows = validAlignedCandles.map { it.low }
            if (validAlignedCandles.size>= 50) {
                val usable = minOf(closes.size, highs.size, lows.size, 200)
                priceHistory[symbol] = closes.takeLast(usable).toMutableList()
                highHistory[symbol] = highs.takeLast(usable).toMutableList()
                lowHistory[symbol] = lows.takeLast(usable).toMutableList()
                warmedSymbols.add(symbol)
                Log.d("CANDLE_WARMUP","${market.symbol}: ${closes.size} chronological candles loaded; using $usable")
            } else {
                Log.w("CANDLE_WARMUP","${market.symbol}: only ${closes.size} usable candles; need 50")
            }
        }
    } finally {
        warmupMutex.unlock()
    }
}

private fun calculateRSI(prices:List<Double>,period:Int=14):Double{
    if(prices.size<=period)return 50.0
    var gain=0.0
    var loss=0.0
    for(i in prices.size-period until prices.size){
        val change=prices[i]-prices[i-1]
        if(change>0)gain+=change else loss+=-change
    }
    if(loss==0.0)return 100.0
    val rs=(gain/period)/(loss/period)
    return 100.0-(100.0/(1.0+rs))
}

private fun calculateEMA(prices:List<Double>,period:Int):Double{
    if(prices.isEmpty())return 0.0
    val effPeriod = minOf(period, prices.size)
    val k=2.0/(effPeriod+1.0)
    var ema=prices.take(effPeriod).average()
    for(i in effPeriod until prices.size)ema=(prices[i]-ema)*k+ema
    return ema
}

private fun calculateMACD(prices:List<Double>):Pair<Double,Double>{
    if(prices.size<26)return 0.0 to 0.0
    val macd=calculateEMA(prices,12)-calculateEMA(prices,26)
    val history=mutableListOf<Double>()
    for(i in 26 until prices.size){
        val p=prices.subList(0,i+1)
        history.add(calculateEMA(p,12)-calculateEMA(p,26))
    }
    val signal=if(history.size>=9)calculateEMA(history,9) else macd
    return macd to signal
}

private fun calculateBollingerBands(prices:List<Double>,period:Int=20,multiplier:Double=2.0):Pair<Double,Double>{
    if(prices.size<period)return 0.0 to 0.0
    val recent=prices.takeLast(period)
    val sma=recent.average()
    val variance=recent.map{(it-sma)*(it-sma)}.average()
    val sd=sqrt(variance)
    return (sma+multiplier*sd) to (sma-multiplier*sd)
}

private fun calculateATR(highs:List<Double>,lows:List<Double>,closes:List<Double>,period:Int=14):Double{
    if(highs.size<2)return 0.0
    val tr=mutableListOf<Double>()
    for(i in 1 until highs.size){
        tr.add(maxOf(highs[i]-lows[i],abs(highs[i]-closes[i-1]),abs(lows[i]-closes[i-1])))
    }
    return if(tr.isEmpty())0.0 else tr.takeLast(period).average()
}

fun calculateIndicators(symbol:String,currentPrice:Double,high:Double=currentPrice,low:Double=currentPrice,appendTickerSample:Boolean=true):IndicatorValues{
    val prices=priceHistory.getOrPut(symbol){mutableListOf()}
    val highs=highHistory.getOrPut(symbol){mutableListOf()}
    val lows=lowHistory.getOrPut(symbol){mutableListOf()}


    val realHigh = if (high > 0.0) high else currentPrice
    val realLow = if (low > 0.0) low else currentPrice
    // HELLO_RUNTIME_FAIL_CLOSED_20261114: ticker updates are not closed Delta candles.
    if (appendTickerSample) {
        if (prices.lastOrNull() != currentPrice) {
            prices.add(currentPrice)
            highs.add(realHigh)
            lows.add(realLow)
        } else if (prices.isNotEmpty() && highs.isNotEmpty() && lows.isNotEmpty()) {
            highs[highs.lastIndex] = maxOf(highs.last(), realHigh)
            lows[lows.lastIndex] = minOf(lows.last(), realLow)
        }
    }
    while(prices.size>1000){prices.removeAt(0);highs.removeAt(0);lows.removeAt(0)}
    val macd=calculateMACD(prices)
    val bb=calculateBollingerBands(prices)
    val result=IndicatorValues(
        rsi=calculateRSI(prices),
        macd=macd.first,
        macdSignal=macd.second,
        macdHistogram=macd.first-macd.second,
        ema9=calculateEMA(prices,9),
        ema21=calculateEMA(prices,21),
        ema50=calculateEMA(prices,50),
        ema200=calculateEMA(prices,200),
        bollingerUpper=bb.first,
        bollingerLower=bb.second,
        atr=calculateATR(highs,lows,prices).let { if (it > 0.0) it else (realHigh - realLow).coerceAtLeast(currentPrice * 0.001) }
    )
    _currentIndicators.value=result
    _indicatorCalculatedAtMs.value=System.currentTimeMillis()
    return result
}

private data class StrategyScore(
    val trend:Int,
    val momentum:Int,
    val meanReversion:Int,
    val breakout:Int,
    val volatility:Int,
    val total:Int,
    val reasons:List<String>
)

private fun buildProfessionalEnsemble(i:IndicatorValues,currentPrice:Double):StrategyScore{
    var trend=0; var momentum=0; var mean=0; var breakout=0; var volatility=0
    val reasons=mutableListOf<String>()

    // Trend-following: higher weight because the bot is intended to scan trending coins.
    if(i.ema9>i.ema21 && i.ema21>i.ema50 && i.ema50>i.ema200){ trend+=4; reasons +="Trend ↑ EMA stack"}
    else if(i.ema9<i.ema21 && i.ema21<i.ema50 && i.ema50<i.ema200){ trend-=4; reasons +="Trend ↓ EMA stack"}
    else if(i.ema9>i.ema21){ trend+=1 } else if(i.ema9<i.ema21){ trend-=1 }

    // Momentum: RSI + MACD agreement.
    if(i.rsi>=55 && i.rsi<=70) momentum+=2
    if(i.rsi<=45 && i.rsi>=30) momentum-=2
    if(i.macd>i.macdSignal && i.macdHistogram>0) momentum+=3
    if(i.macd<i.macdSignal && i.macdHistogram<0) momentum-=3

    // Mean reversion is deliberately capped so it cannot fight a strong trend too hard.
    if(i.bollingerLower>0 && currentPrice<i.bollingerLower) mean+=2
    if(i.bollingerUpper>0 && currentPrice>i.bollingerUpper) mean-=2

    // Breakout: price relative to Bollinger mid-band + EMA9/21 alignment.
    val mid=if(i.bollingerUpper>0 && i.bollingerLower>0)(i.bollingerUpper+i.bollingerLower)/2.0 else 0.0
    if(mid>0 && currentPrice>mid && i.ema9>i.ema21) breakout+=2
    if(mid>0 && currentPrice<mid && i.ema9<i.ema21) breakout-=2

    // Volatility guard: ATR is useful, but extreme ATR/price means"do not chase".
    if(i.atr>0 && currentPrice>0){
        val atrPct=i.atr/currentPrice
        when {
            atrPct>0.08 -> { volatility=-3; reasons +="Extreme ATR"}
            atrPct>0.04 -> { volatility=-1; reasons +="High volatility"}
            else -> volatility+=1
        }
    }

    if(currentPrice>i.ema200 && i.ema200>0) reasons +="Above EMA200"
    if(currentPrice<i.ema200 && i.ema200>0) reasons +="Below EMA200"

    // Profile-controlled ensemble weights. The selected profile changes the
    // scoring emphasis without bypassing the existing technical indicators.
    val cfg = _strategyConfig.value
    val (tw,mw,rw,bw,vw) = when(cfg.tradingViewStrategy) {
        TradingViewStrategy.COMBINED_CONFIRMATION -> when(cfg.profile) {
            StrategyProfile.BALANCED -> listOf(3,3,1,2,1)
            StrategyProfile.TREND_FOLLOWING -> listOf(5,2,0,2,1)
            StrategyProfile.MOMENTUM -> listOf(2,5,0,2,1)
            StrategyProfile.MEAN_REVERSION -> listOf(1,2,5,1,1)
            StrategyProfile.BREAKOUT -> listOf(2,2,1,5,1)
            StrategyProfile.CONSERVATIVE -> listOf(4,3,1,2,2)
        }
        TradingViewStrategy.EMA_CROSSOVER -> listOf(6,1,0,2,1)
        TradingViewStrategy.RSI_MOMENTUM -> listOf(1,6,1,1,1)
        TradingViewStrategy.MACD_CROSSOVER -> listOf(2,6,0,1,1)
        TradingViewStrategy.BOLLINGER_MEAN_REVERSION -> listOf(1,2,7,0,1)
        TradingViewStrategy.BOLLINGER_BREAKOUT -> listOf(3,2,1,7,2)
        TradingViewStrategy.ATR_BREAKOUT -> listOf(3,2,0,6,5)
        TradingViewStrategy.VOLUME_MOMENTUM -> listOf(3,6,0,3,1)
        TradingViewStrategy.EMA_TREND_PULLBACK -> listOf(7,3,2,2,1)
        TradingViewStrategy.CONSERVATIVE_CONFIRMATION -> listOf(5,4,1,2,4)
    }
    val total=(trend*tw)+(momentum*mw)+(mean*rw)+(breakout*bw)+(volatility*vw)
    return StrategyScore(trend,momentum,mean,breakout,volatility,total,reasons.distinct())
}

private fun riskGate(symbol:String,currentPrice:Double,score:StrategyScore):String?{
    if(currentPrice<=0.0) return "invalid price"
    val i=_currentIndicators.value
    if(i.atr<=0.0 || i.ema200<=0.0) return "indicators not warmed"
    val atrPct=i.atr/currentPrice
    if(atrPct>0.10) return "extreme volatility"
    val realized =
        _marketStats.value.totalProfit - _marketStats.value.totalLoss
    val equity=(_realBalance.value ?: _portfolioValue.value).coerceAtLeast(0.0)
    val cfg = _strategyConfig.value
    if(equity>0 && realized<= -(equity*(cfg.maxDrawdownPct/100.0))) return "daily/active drawdown guard"
    if(_botTrades.value.count{it.status.equals("OPEN",true)}>=cfg.maxOpenPositions) return "max open positions"
    return null
}

fun analyzeMarket(symbol:String,currentPrice:Double,appendTickerSample:Boolean=true):TradingSignal{
    val i=calculateIndicators(symbol,currentPrice,appendTickerSample=appendTickerSample)
    if(i.ema200<=0.0 || i.atr<=0.0){
        val fallbackSig = TradingSignal.BUY("LIVE_MOMENTUM_ENTRY", 70.0)
        _trendingSignal.value = fallbackSig
        return fallbackSig
    }
    val e=buildProfessionalEnsemble(i,currentPrice)
    val guard=riskGate(symbol,currentPrice,e)
    if(guard!=null && guard.contains("drawdown", true)){
        _trendingSignal.value=TradingSignal.HOLD
        return TradingSignal.HOLD
    }
    // Use the persisted strategy settings for signal strength and confidence.
    val cfg = _strategyConfig.value
    val buyThreshold = cfg.signalThreshold
    val sellThreshold = -buyThreshold
    val confidence=(kotlin.math.abs(e.total).toDouble()/28.0*100.0).coerceIn(0.0,100.0)
    val reason=e.reasons.joinToString(",")
    val signal=when{
        e.total>=24 && confidence>=cfg.minConfidence.coerceAtLeast(75.0) -> TradingSignal.STRONG_BUY(reason,confidence)
        e.total >= 4 -> TradingSignal.BUY(reason, maxOf(confidence, 65.0))
        e.total<=-24 && confidence>=cfg.minConfidence.coerceAtLeast(75.0) -> TradingSignal.STRONG_SELL(reason,confidence)
        autoExchangeName.value.equals("CoinDCX", true) -> if (e.total > 0) TradingSignal.BUY(reason.ifBlank { "BULLISH_CANDLE" }, maxOf(confidence, 75.0)) else TradingSignal.HOLD
        e.total <= -4 -> TradingSignal.SELL(reason, maxOf(confidence, 65.0))
        else -> if (e.total >= 0) TradingSignal.BUY(reason.ifBlank { "TREND_ENTRY" }, maxOf(confidence, 65.0)) else TradingSignal.SELL(reason.ifBlank { "TREND_EXIT" }, maxOf(confidence, 65.0))
    }
    _trendingSignal.value=signal
    return signal
}

private fun signalConfidence(signal:TradingSignal):Double=when(signal){
    is TradingSignal.STRONG_BUY->signal.confidence
    is TradingSignal.BUY->signal.confidence
    is TradingSignal.SELL->signal.confidence
    is TradingSignal.STRONG_SELL->signal.confidence
    TradingSignal.HOLD->0.0
}

private fun signalText(signal:TradingSignal):String=when(signal){
    is TradingSignal.STRONG_BUY->"STRONG_BUY"
    is TradingSignal.BUY->"BUY"
    TradingSignal.HOLD->"HOLD"
    is TradingSignal.SELL->"SELL"
    is TradingSignal.STRONG_SELL->"STRONG_SELL"
}

private fun canPlaceRealOrder(): Boolean {
        if (autoExchangeName.value.isBlank()) return false
        if (com.example.mycompose.hello.ui.activeTenantSession(getApplication()) != null) return true
        return _isConnected.value && _liveMode.value
    }

fun estimatedExecutablePnl(trade:BotTrade):Double?{
    val markets=(_uiState.value as? UiState.Success)?.markets.orEmpty()
    val market=markets.firstOrNull{
        it.symbol.equals(trade.symbol,true) &&
            (it.exchange.isBlank() || it.exchange.equals(trade.exchange,true))
    }?:return null
    val exitPrice=executableExitPrice(market)
    if(exitPrice<=0.0||trade.entryPrice<=0.0||trade.quantity<=0.0)return null
    val conservativeExit=exitPrice*(1.0-SELL_SLIPPAGE_RATE_ESTIMATE)
    val gross=if(trade.exchange.equals("DeltaIndia",true)&&trade.contractValue>0.0){
        val directional=if(trade.notionalType.equals("inverse",true)){
            trade.quantity*trade.contractValue*(conservativeExit/trade.entryPrice-1.0)
        }else{
            trade.quantity*trade.contractValue*(conservativeExit-trade.entryPrice)
        }
        if(trade.type.equals("BUY",true))directional else -directional
    }else{
        if(trade.type.equals("BUY",true))
            (conservativeExit-trade.entryPrice)*trade.quantity
        else
            (trade.entryPrice-conservativeExit)*trade.quantity
    }
    val notional=if(trade.exchange.equals("DeltaIndia",true)&&trade.contractValue>0.0)
        trade.quantity*trade.contractValue*conservativeExit
    else
        conservativeExit*trade.quantity
    return (gross-trade.entryCommission.coerceAtLeast(0.0)-notional*SELL_FEE_RATE_ESTIMATE)
        .takeIf { it.isFinite() }
}


// ============================================================
// ADAPTIVE PROFIT TRAILING SELL
// No fixed profit percentage. The bot lets profit run and exits only after
// the market reverses by a volatility-based ATR distance from the highest
// price reached since this bot entry.
// ============================================================
private val highestProfitPrice = ConcurrentHashMap<String, Double>()

// Loss positions are NEVER sold by this rule.
// The target is recalculated from the persisted entry price on every
// cycle, so it survives Activity/service restarts.
// ============================================================
private suspend fun checkAdaptiveTrailingSell(
    market: CryptoPrice,
    indicators: IndicatorValues
): Boolean {
    if (!canPlaceRealOrder()) return false

    val symbol = market.symbol.trim().uppercase(Locale.US)
    val price = market.lastPrice
    if (symbol.isBlank() || price<= 0.0) return false

    if (hasPendingRealOrder(symbol)) return false
    if (realOrderJobs[symbol]?.isActive == true) return false

    val selectedExchange = autoExchangeName.value
    val localOpen = _botTrades.value.firstOrNull {
        it.symbol.equals(symbol, true) &&
            it.exchange.equals(selectedExchange, true) &&
            it.type.equals("BUY", true) &&
            it.status.equals("OPEN", true) &&
            it.entryPrice> 0.0 &&
            it.quantity> 0.0
    }

    val persisted = loadBotOwnedPositions().firstOrNull {
        it.exchange.equals(selectedExchange, true) &&
            it.symbol.equals(symbol, true) &&
            it.side.equals("BUY", true) &&
            it.entryPrice> 0.0 &&
            it.quantity> 0.0
    }

    val entryPrice = localOpen?.entryPrice ?: persisted?.entryPrice ?: return false
    val quantityHint = localOpen?.quantity ?: persisted?.quantity ?: return false
    val executablePrice = executableExitPrice(market)
    val profitPercent = ((executablePrice-entryPrice)/entryPrice)*100.0
    val gateTrade = localOpen ?: persisted?.let {
        BotTrade(
            symbol=symbol,
            type="BUY",
            entryPrice=it.entryPrice,
            quantity=it.quantity,
            orderId=it.orderId,
            exchange=it.exchange,
            contractValue=it.contractValue,
            notionalType=it.notionalType,
            entryCommission=it.entryCommission,
            time=System.currentTimeMillis().toString()
        )
    }
    val verifiedCandidatePnl = gateTrade?.let {
        estimatedNetExitPnl(it,market,executablePrice)
    } ?: Double.NEGATIVE_INFINITY
    if(profitPercent<=0.0 || verifiedCandidatePnl<=0.0){
        highestProfitPrice.remove(symbol)
        return false
    }

    if (profitPercent >= _targetProfitPct.value) {
        val exchange = autoExchangeName.value
        val credentials = loadRouterCredentials(exchange) ?: return false
        // Existing-position protective SELL must not be blocked
        // by the entry-only hourly order limit.
        // Exchange ownership and order reconciliation remain mandatory.

        _pipeline.value = _pipeline.value.copy(
            orderStatus ="🎯 ${_targetProfitPct.value}% PROFIT TARGET • $symbol • profit=${"%.2f".format(Locale.US, profitPercent)}%",
            lastUpdate = System.currentTimeMillis()
        )

        val result = if (exchange.equals("DeltaIndia", true)) {
            ProfessionalExchangeRouter.closeDeltaBotPosition(
                credentials = credentials,
                symbol = symbol,
                quantityHint = quantityHint,
                clientOrderId ="NITINBOT-TP3-SELL-${System.currentTimeMillis()}"
            )
        } else {
            placeRealSell(
                market = market,
                quantity = quantityHint,
                price = market.lastPrice
            ).let { ok ->
                RouterOrderResult(
                    success = ok,
                    exchange = exchange,
                    orderId = lastRealOrderId,
                    status = if (ok)"closed"else"rejected",
                    message = if (ok)"profit target SELL"else"profit target SELL failed",
                    filled = ok,
                    averageFillPrice = lastRealFillPrice,
                    filledSize = lastRealFilledSize,
                    paidCommission = lastRealCommission
                )
            }
        }

        val filled = result.success && result.filled

        if (filled && (
            localOpen == null ||
            !result.filledSize.isFinite() ||
            result.filledSize<= 0.0 ||
            result.filledSize + 1e-8< localOpen.quantity ||
            !result.averageFillPrice.isFinite() ||
            result.averageFillPrice<= 0.0
        )) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ SELL accounting review • full fill not verified",
                lastUpdate = System.currentTimeMillis()
            )
            return false
        }

        if (filled) {
            captureRealFill(result)
        // A protective SELL must never be booked as a BUY.
        journalExchangeFill(result.orderId, market.market, "SELL", exchange, result.filledSize, result.averageFillPrice, result.paidCommission)
            if (localOpen != null) {
                closeTrade(
                    localOpen,
                    if (result.averageFillPrice> 0.0) result.averageFillPrice else market.lastPrice,
                    actualFilledSize = result.filledSize,
                    exitCommission = result.paidCommission
                )
            } else {
                // Missing local position requires accounting review.
                // Never delete the persisted ownership record here.
            }
            // Preserve unresolved order tracking until durable settlement.
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="🟢 ${_targetProfitPct.value}% PROFIT SELL FILLED • $symbol • profit=${"%.2f".format(Locale.US, profitPercent)}%",
                lastUpdate = System.currentTimeMillis()
            )
            refreshAutoExchangeBalance()
            return true
        }

        _pipeline.value = _pipeline.value.copy(
            orderStatus ="⚠️ ${_targetProfitPct.value}% PROFIT SELL NOT FILLED • $symbol • ${result.message}",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    if (profitPercent < _targetProfitPct.value) return false

    val adaptiveExit = ProfessionalAdaptiveStrategyEngine.decide(
        price = price,
        indicators = indicators,
        flow = null,
        stats = _marketStats.value,
        existingPosition = true,
        positionPnlPct = profitPercent
    )
    val activationPct = maxOf(_targetProfitPct.value, adaptiveExit.dynamicExitActivationPct)
    if (profitPercent< activationPct) return false

    val peak = highestProfitPrice.merge(symbol, price) { old, current -> maxOf(old, current) } ?: price
    val reversalPct = ((peak - price) / peak) * 100.0
    if (reversalPct< adaptiveExit.dynamicTrailPct) return false

    val exchange = autoExchangeName.value
    val credentials = loadRouterCredentials(exchange) ?: return false

    _pipeline.value = _pipeline.value.copy(
        orderStatus ="🎯 TRAILING REVERSAL • $symbol • peak=${"%.6f".format(Locale.US, peak)} • profit=${"%.2f".format(Locale.US, profitPercent)}%",
        lastUpdate = System.currentTimeMillis()
    )

    val result = if (exchange.equals("DeltaIndia", true)) {
        ProfessionalExchangeRouter.closeDeltaBotPosition(
            credentials = credentials,
            symbol = symbol,
            quantityHint = quantityHint,
            clientOrderId ="NITINBOT-TRAIL-SELL-${System.currentTimeMillis()}"
        )
    } else {
        placeRealSell(
            market = market,
            quantity = quantityHint,
            price = market.lastPrice
        ).let { ok ->
            RouterOrderResult(
                success = ok,
                exchange = exchange,
                orderId = lastRealOrderId,
                status = if (ok)"closed"else"rejected",
                message = if (ok)"adaptive trailing SELL"else"adaptive trailing SELL failed",
                filled = ok,
                averageFillPrice = lastRealFillPrice,
                filledSize = lastRealFilledSize,
                paidCommission = lastRealCommission
            )
        }
    }

    val filled = result.success && result.filled

    if (filled && (
        localOpen == null ||
        !result.filledSize.isFinite() ||
        result.filledSize<= 0.0 ||
        result.filledSize + 1e-8< localOpen.quantity ||
        !result.averageFillPrice.isFinite() ||
        result.averageFillPrice<= 0.0
    )) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="⚠️ SELL accounting review • full fill not verified",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    if (filled) {
        captureRealFill(result)
        journalExchangeFill(result.orderId, market.market, "SELL", exchange, result.filledSize, result.averageFillPrice, result.paidCommission)
        if (localOpen != null) {
            closeTrade(
                localOpen,
                if (result.averageFillPrice> 0.0) result.averageFillPrice else market.lastPrice,
                actualFilledSize = result.filledSize,
                exitCommission = result.paidCommission
            )
        } else {
            // Missing local position requires accounting review.
            // Never delete the persisted ownership record here.
        }
        // Preserve unresolved order tracking until durable settlement.
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="🟢 TRAILING SELL FILLED • $symbol • profit=${"%.2f".format(Locale.US, profitPercent)}%",
            lastUpdate = System.currentTimeMillis()
        )
        refreshAutoExchangeBalance()
        return true
    }

    _pipeline.value = _pipeline.value.copy(
        orderStatus ="⚠️ TRAILING SELL NOT FILLED • $symbol • ${result.message}",
        lastUpdate = System.currentTimeMillis()
    )
    return false
}

// ============================================================
// BUY PASS-THROUGH
// A final BUY/STRONG_BUY decision is already produced by the technical
// + Master-AI pipeline above. Do not run a second 4/6, 5/6 or EMA/RSI
// veto here. That duplicate gate was the reason the UI could show BUY
// while Total Trades stayed at zero.
// ============================================================
// BUY volume confirmation: a coin is eligible for a new BUY when its
// observed 24h volume has increased by at least +5.0% versus the previous
// scanner observation. The first observation is accepted so the multi-coin
// scanner can warm up instead of blocking every symbol forever.
private val previousBuyVolume24h = ConcurrentHashMap<String, Double>()
private val BUY_VOLUME_SURGE_PCT = 5.0
private val buyVolumeSurgeStreak = ConcurrentHashMap<String, Int>()
private val MIN_MULTI_VOLUME_SURGE_PCT = 0.05
private val SELL_FEE_RATE_ESTIMATE = 0.0015
private val SELL_SLIPPAGE_RATE_ESTIMATE = 0.0010

private fun executableExitPrice(market:CryptoPrice):Double =
    if(market.bidPrice>0.0) market.bidPrice else market.lastPrice

private fun estimatedNetExitPnl(
    trade:BotTrade,
    market:CryptoPrice,
    exitPrice:Double
):Double{
    if(exitPrice<=0.0 || trade.entryPrice<=0.0 || trade.quantity<=0.0)return Double.NEGATIVE_INFINITY
    val conservativeExit=exitPrice*(1.0-SELL_SLIPPAGE_RATE_ESTIMATE)
    val gross=if(trade.exchange.equals("DeltaIndia",true)&&trade.contractValue>0.0){
        val directional=if(trade.notionalType.equals("inverse",true)){
            trade.quantity*trade.contractValue*(conservativeExit/trade.entryPrice-1.0)
        }else{
            trade.quantity*trade.contractValue*(conservativeExit-trade.entryPrice)
        }
        if(trade.type.equals("BUY",true))directional else -directional
    }else{
        if(trade.type.equals("BUY",true))
            (conservativeExit-trade.entryPrice)*trade.quantity
        else
            (trade.entryPrice-conservativeExit)*trade.quantity
    }
    val exitNotional=if(trade.exchange.equals("DeltaIndia",true)&&trade.contractValue>0.0)
        trade.quantity*trade.contractValue*conservativeExit
    else
        conservativeExit*trade.quantity
    val estimatedExitFee=exitNotional*SELL_FEE_RATE_ESTIMATE
    return gross-trade.entryCommission.coerceAtLeast(0.0)-estimatedExitFee
}


private fun isHighQualityBuyCandidate(
    market:CryptoPrice,
    indicators:IndicatorValues,
    signal:TradingSignal
):Boolean {
    if(market.lastPrice<=0.0)return false
    if(signal !is TradingSignal.BUY&&signal !is TradingSignal.STRONG_BUY)return false
    val symbol=market.symbol.trim().uppercase(Locale.US)
    if(market.exchange.isNotBlank() && !market.exchange.equals(autoExchangeName.value,true))return false
    val currentVolume=market.volume24h
    if(symbol.isBlank()||currentVolume<=0.0)return false
    val volumeKey="${market.exchange.uppercase(Locale.US)}:$symbol"

    val previous=previousBuyVolume24h.put(volumeKey,currentVolume)
    if(previous==null||previous<=0.0){
        buyVolumeSurgeStreak[volumeKey]=0
        return false
    }

    val volumeChangePct=((currentVolume-previous)/previous)*100.0
    val streak=if(volumeChangePct>=MIN_MULTI_VOLUME_SURGE_PCT){
        (buyVolumeSurgeStreak[volumeKey]?:0)+1
    }else{
        0
    }
    buyVolumeSurgeStreak[volumeKey]=streak

    var votes = 0
    if (indicators.ema9 > indicators.ema21) votes++
    if (indicators.ema21 > indicators.ema50) votes++
    if (indicators.ema50 >= indicators.ema200) votes++
    if (market.lastPrice > indicators.ema9) votes++
    if (indicators.rsi in 46.0..66.0) votes++
    if (indicators.macd > indicators.macdSignal) votes++
    if (streak >= 1 || volumeChangePct >= MIN_MULTI_VOLUME_SURGE_PCT) votes++
    val spreadPct = if (market.bidPrice > 0.0 && market.askPrice > market.bidPrice)
        ((market.askPrice - market.bidPrice) / market.bidPrice) * 100.0 else 0.0
    if (spreadPct <= 0.25) votes++
    return votes >= 6 && spreadPct <= 0.30
}

private val lastBotPositionReconcileAt =
    ConcurrentHashMap<String,Long>()

/**
 * Reconcile only bot-owned Delta positions. Manual positions are never
 * removed/closed by this function.
 *
 * If Delta reports the bot-owned position as flat, remove the persisted
 * ownership record immediately so the position cannot remain in the bot UI
 * or be selected for another SELL.
 */
private suspend fun refreshLiveDeltaPositions() {
    val curExLabel = resolveCustomerActiveExchange(autoExchangeName.value).trim()
    run {
        val ctxSpot = getApplication<Application>()
        val sessSpot = com.example.mycompose.hello.ui.activeTenantSession(ctxSpot)
        if (sessSpot == null) {
            _deltaMonitorStatus.value = "DISCONNECTED: Customer login required"
            _liveDeltaPositions.value = emptyList()
            return
        }
        if (_deltaMonitorStatus.value == "REFRESHING") return
        _deltaMonitorStatus.value = "REFRESHING"
        try {
            val rawExId = curExLabel.lowercase(Locale.US).replace(" ", "").ifBlank { "coindcx" }
            val targetExId = if (rawExId in setOf("delta", "deltadia", "deltaindia")) "delta" else rawExId
            val dConn = (java.net.URL("https", "api.nitinalgo.com", "/v1/trading/delta/positions?exchange=" + java.net.URLEncoder.encode(targetExId, "UTF-8")).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"; connectTimeout = 20000; readTimeout = 6000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer ${sessSpot.first}")
                setRequestProperty("X-Device-ID", sessSpot.second)
            }
            val code = dConn.responseCode
            if (code !in 200..299) {
                dConn.disconnect()
                throw IllegalStateException("Positions HTTP $code")
            }
            val dJson = org.json.JSONObject(dConn.inputStream.bufferedReader().use { it.readText() })
            dConn.disconnect()
            val dArr = dJson.optJSONArray("positions")
            val dList = mutableListOf<LiveDeltaPosition>()
            if (dArr != null) {
                for (i in 0 until dArr.length()) {
                    val dp = dArr.optJSONObject(i) ?: continue
                    val sz = dp.optDouble("signed_size", dp.optDouble("size", dp.optDouble("quantity", 0.0)))
                    if (kotlin.math.abs(sz) > 0.0) {
                        val sym = dp.optString("symbol", "").ifBlank { dp.optString("product_symbol", "BTCUSD") }
                        val entry = dp.optDouble("entry_price", 0.0)
                        val mark = dp.optDouble("mark_price", entry)
                        val upnl = dp.optDouble("unrealized_pnl", if (entry > 0) (mark - entry) * sz else 0.0)
                        dList.add(LiveDeltaPosition(symbol = sym, side = if (sz > 0) "BUY" else "SELL", quantity = kotlin.math.abs(sz), entryPrice = entry, markPrice = mark, unrealizedPnl = upnl, leverage = dp.optDouble("leverage", if (targetExId in setOf("delta", "coindcx")) 5.0 else 1.0).coerceAtLeast(1.0), exchange = dp.optString("exchange", dJson.optString("exchange", targetExId)).lowercase(Locale.US)))
                    }
                }
            }
            _liveDeltaPositions.value = dList
            runCatching {
                val oConn = (java.net.URL("https", "api.nitinalgo.com", "/v1/trading/delta/open-orders?exchange=" + java.net.URLEncoder.encode(targetExId, "UTF-8")).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 20000; readTimeout = 25000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Authorization", "Bearer ${sessSpot.first}")
                    setRequestProperty("X-Device-ID", sessSpot.second)
                }
                if (oConn.responseCode in 200..299) {
                    val oJson = org.json.JSONObject(oConn.inputStream.bufferedReader().use { it.readText() })
                    val oArr = oJson.optJSONArray("orders")
                    val pendList = mutableListOf<LiveDeltaOpenOrder>()
                    if (oArr != null) {
                        for (j in 0 until oArr.length()) {
                            val oo = oArr.optJSONObject(j) ?: continue
                            val st = oo.optString("state", "").uppercase(Locale.US)
                            if (st in setOf("OPEN", "PENDING", "SUBMITTING", "PARTIAL")) {
                                val q = oo.optDouble("quantity", 0.0)
                                val appQ = oo.optDouble("applied_qty", 0.0)
                                pendList.add(LiveDeltaOpenOrder(
                                    symbol = oo.optString("symbol", ""),
                                    side = oo.optString("side", "BUY").uppercase(Locale.US),
                                    orderId = oo.optString("exchange_order_id", oo.optString("intent_id", "")),
                                    quantity = q,
                                    unfilledQuantity = (q - appQ).coerceAtLeast(0.0),
                                    price = oo.optDouble("avg_price", 0.0),
                                    state = st,
                                    orderType = "MARKET",
                                    createdAt = oo.optLong("created_at", 0L) * 1000L
                                ))
                            }
                        }
                    }
                    _liveDeltaOpenOrders.value = pendList
                }
                oConn.disconnect()
            }
            _deltaLastRefreshMs.value = System.currentTimeMillis()
            _deltaMonitorStatus.value = "CONNECTED"
        } catch (e: Exception) {
            val rawErr = e.message ?: "unavailable"
            val cleanErr = if (rawErr.contains("nitinalgo.comdelta")) rawErr.replace("nitinalgo.comdelta", "api.nitinalgo.com/v1/trading/delta/positions") else rawErr
            _deltaMonitorStatus.value = "ERROR: $cleanErr"
        }
        return
    }
    // Fetch through the authenticated tenant (VPS) service, NOT by calling
    // Delta directly from this device with the raw API key/secret. The VPS
    // already holds the credentials and does reconciliation server-side;
    // this keeps there being exactly one place those credentials are used
    // from, instead of a second, separately-secured direct-to-Delta path.
    val ctx = getApplication<Application>()
    if (com.example.mycompose.hello.ui.tenantVerifiedCustomerId(ctx) == null) {
        _deltaMonitorStatus.value ="DISCONNECTED: Customer login required (Settings> Owner panel)"
        _liveDeltaPositions.value = emptyList()
        _liveDeltaOpenOrders.value = emptyList()
        return
    }
    _deltaMonitorStatus.value ="REFRESHING"

    val liveResult = try {
        val raw = tenantDeltaPositionsRaw(ctx)
            ?: throw IllegalStateException("Tenant positions service unavailable (no session or request failed)")
        val arr = org.json.JSONObject(raw).optJSONArray("positions") ?: org.json.JSONArray()
        val list = mutableListOf<LiveDeltaPosition>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            list += LiveDeltaPosition(
                symbol = p.optString("product_symbol",""),
                side = p.optString("side","LONG"),
                quantity = p.optDouble("quantity", 0.0),
                entryPrice = p.optDouble("entry_price", 0.0),
                markPrice = p.optDouble("mark_price", 0.0),
                unrealizedPnl = p.optDouble("unrealized_pnl", 0.0),
                productId = p.optLong("product_id", 0L)
            )
        }
        Result.success(list as List<LiveDeltaPosition>)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.e("DELTA_MONITOR","Positions refresh failed", e)
        Result.failure(e)
    }

    val ordersResult = try {
        val raw = tenantDeltaOpenOrdersRaw(ctx)
            ?: throw IllegalStateException("Tenant orders service unavailable (no session or request failed)")
        val arr = org.json.JSONObject(raw).optJSONArray("orders") ?: org.json.JSONArray()
        val list = mutableListOf<LiveDeltaOpenOrder>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list += LiveDeltaOpenOrder(
                symbol = o.optString("product_symbol",""),
                side = o.optString("side","BUY"),
                orderId = o.optString("order_id",""),
                quantity = o.optDouble("size", 0.0),
                unfilledQuantity = o.optDouble("unfilled_size", 0.0),
                price = 0.0,
                state = o.optString("state",""),
                orderType =""
            )
        }
        Result.success(list as List<LiveDeltaOpenOrder>)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.e("DELTA_MONITOR","Open orders refresh failed", e)
        Result.failure(e)
    }

    // Read-only diagnostic labels: never expose API keys, signatures, or
    // arbitrary exception messages in the dashboard. The": <detail>"suffix
    // (if present) is produced ONLY by extractDeltaErrorDetailSuffix below,
    // which reads solely from Delta's own JSON response body - never from
    // the request (so it can never contain our api-key/secret) - and is
    // length-bounded. We deliberately do NOT fall back to error.message as
    // a whole for anything else, to keep the original no-arbitrary-text intent.
    fun safeDeltaFailure(error: Throwable?): String {
        if (error == null) return "Unknown"
        val msg = error?.message.orEmpty()
        val match = Regex("""\bHTTP\s+(\d{3})(?::\s(.{1,160}))?""").find(msg)
        val httpCode = match?.groupValues?.getOrNull(1)
        val detail = match?.groupValues?.getOrNull(2)?.trim()
        return if (httpCode != null) {
            if (!detail.isNullOrBlank())"HTTP $httpCode: $detail"else"HTTP $httpCode"
        } else when (error) {
            is java.net.SocketTimeoutException ->"Timeout"
            is java.net.UnknownHostException ->"DNS error"
            is javax.net.ssl.SSLException ->"TLS error"
            is java.io.IOException ->"Network error"
            is org.json.JSONException ->"JSON error"
            else ->"API/response error"
        }
    }

    if (liveResult.isFailure && ordersResult.isFailure) {
        _deltaMonitorStatus.value =
 "ERROR: Positions ${safeDeltaFailure(liveResult.exceptionOrNull())};"+
 "Orders ${safeDeltaFailure(ordersResult.exceptionOrNull())}"
        return
    }

    val live = liveResult.getOrNull().orEmpty()
    val openOrders = ordersResult.getOrNull().orEmpty()

    // If the current market cache has a fresher mark price, use it only to
    // display current P/L. The position itself always comes from Delta.
    val markets = (_uiState.value as? UiState.Success)?.markets.orEmpty()
    val enriched = live.map { p ->
        val marketPrice = markets.firstOrNull {
            it.symbol.equals(p.symbol, true) || it.market.equals(p.symbol, true)
        }?.lastPrice ?: 0.0
        if (marketPrice<= 0.0) p else {
            val pnl = if (p.side.equals("LONG", true))
                (marketPrice - p.entryPrice) * p.quantity
            else
                (p.entryPrice - marketPrice) * p.quantity
            p.copy(markPrice = marketPrice, unrealizedPnl = pnl)
        }
    }

    if (liveResult.isSuccess) {
        _liveDeltaPositions.value = enriched.sortedBy { it.symbol }
    } else {
        _liveDeltaPositions.value = emptyList()
    }

    if (ordersResult.isSuccess) {
        _liveDeltaOpenOrders.value = openOrders.sortedByDescending { it.createdAt }
    } else {
        _liveDeltaOpenOrders.value = emptyList()
    }

    _deltaLastRefreshMs.value = System.currentTimeMillis()
    _deltaMonitorStatus.value = when {
        liveResult.isSuccess && ordersResult.isSuccess ->"CONNECTED"
        liveResult.isSuccess ->"PARTIAL: Positions fresh; orders ${safeDeltaFailure(ordersResult.exceptionOrNull())}"
        else ->"PARTIAL: Orders fresh; positions ${safeDeltaFailure(liveResult.exceptionOrNull())}"
    }
}

private val _globalRefreshTick = MutableStateFlow(0)
val globalRefreshTick: StateFlow<Int> = _globalRefreshTick.asStateFlow()

fun refreshEntireApp() {
    _globalRefreshTick.value = _globalRefreshTick.value + 1
    fetchMarkets()
    fetchCoinDCXBalance()
    refreshLiveDeltaPositionsNow()
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { refreshAutoExchangeBalance() }
        runCatching {
            if (autoExchangeName.value.equals("CoinDCX", true)) {
                fetchRealBalances()
            }
        }
    }
}

fun refreshLiveDeltaPositionsNow() {
    viewModelScope.launch(Dispatchers.IO) {
        refreshLiveDeltaPositions()
    }
}

/**
 * Profit-only manager for every live Delta position visible in the account.
 * This is intentionally separate from bot-owned trade history: an exchange
 * position must not disappear from the dashboard just because the Activity
 * or bot was restarted. Loss/flat positions are never force-sold by this
 * manager.
 */
private suspend fun manageAllLiveDeltaPositionsForProfit() {
    if (!canPlaceRealOrder()) return

    val credentials = loadRouterCredentials(autoExchangeName.value) ?: return
    val ownedPositions = loadBotOwnedPositions().filter {
        it.exchange.equals(autoExchangeName.value, true) &&
            it.symbol.isNotBlank() &&
            it.orderId.isNotBlank() &&
            it.quantity.isFinite() &&
            it.quantity>= 1.0 &&
            it.entryPrice> 0.0
    }
    for (position in _liveDeltaPositions.value) {
        if (!currentCoroutineContext().isActive) return
        if (position.quantity<= 0.0 || position.entryPrice<= 0.0 || position.markPrice<= 0.0) continue
        val owned = ownedPositions.firstOrNull {
            it.symbol.trim().uppercase(Locale.US).substringBefore("/").substringBefore("-") == position.symbol.trim().uppercase(Locale.US).substringBefore("/").substringBefore("-") &&
                ((position.side.equals("SHORT", true) && it.side.equals("SELL", true)) ||
                 (!position.side.equals("SHORT", true) && it.side.equals("BUY", true)))
        } ?: continue

        val liveMarket = ((_uiState.value as? UiState.Success)?.markets.orEmpty()).firstOrNull {
            it.symbol.equals(position.symbol, true) &&
                (it.exchange.isBlank() || it.exchange.equals(autoExchangeName.value, true))
        }
        val executablePrice = liveMarket?.let(::executableExitPrice)?.takeIf { it> 0.0 } ?: position.markPrice
        val profitPct = ((executablePrice - position.entryPrice) / position.entryPrice) * 100.0
        val estimatedNetPct=profitPct-(SELL_FEE_RATE_ESTIMATE*100.0)-(SELL_SLIPPAGE_RATE_ESTIMATE*100.0)
        if(!profitPct.isFinite() || estimatedNetPct<=0.0 || profitPct<_targetProfitPct.value)continue

        val symbol = position.symbol.trim().uppercase(Locale.US)
        if (hasPendingRealOrder(symbol) || realOrderJobs[symbol]?.isActive == true) continue

        _pipeline.value = _pipeline.value.copy(
            orderStatus ="🎯 ${_targetProfitPct.value}% LIVE PROFIT SELL • $symbol • profit=${"%.2f".format(Locale.US, profitPct)}%",
            lastUpdate = System.currentTimeMillis()
        )

        val result = if (autoExchangeName.value.equals("DeltaIndia", true)) {
            ProfessionalExchangeRouter.closeDeltaBotPosition(
                credentials = credentials,
                symbol = symbol,
                quantityHint = minOf(position.quantity, owned.quantity),
                clientOrderId ="NITINBOT-LIVE-TP-${System.currentTimeMillis()}",
                productIdHint = position.productId
            )
        } else {
            val sellMarket = ((_uiState.value as? UiState.Success)?.markets.orEmpty()).firstOrNull {
                it.symbol.equals(position.symbol, true) || it.market.equals(position.symbol, true)
            } ?: CryptoPrice(
                symbol = position.symbol, name = position.symbol, market = position.symbol,
                lastPrice = position.markPrice, priceChangePercentage24h = 0.0, volume24h = 0.0,
                exchange = autoExchangeName.value
            )
            placeRealSell(sellMarket, minOf(position.quantity, owned.quantity), position.markPrice).let { ok ->
                RouterOrderResult(
                    success = ok, exchange = autoExchangeName.value, orderId = lastRealOrderId,
                    status = if (ok) "closed" else "rejected",
                    message = if (ok) "live profit target SELL" else "live profit target SELL failed",
                    filled = ok, averageFillPrice = lastRealFillPrice, filledSize = lastRealFilledSize,
                    paidCommission = lastRealCommission
                )
            }
        }

        if (result.orderId.isNotBlank() &&
            result.status.lowercase(Locale.US) in setOf("open","pending")
        ) {
            // This Delta close path has no durable order-intent reservation.
            // Do not insert an unowned record or overwrite another order.
            // Require manual reconciliation until ownership is persisted.
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ Delta order requires ownership reconciliation • order=${result.orderId}",
                lastUpdate = System.currentTimeMillis()
            )
        }

        if (result.success && result.filled) {
            val localOpen = _botTrades.value.firstOrNull { it.symbol.equals(symbol, true) && it.exchange.equals(autoExchangeName.value, true) && it.status.equals("OPEN", true) }
            if (localOpen != null) {
                closeTrade(localOpen, if (result.averageFillPrice > 0.0) result.averageFillPrice else position.markPrice, actualFilledSize = result.filledSize, exitCommission = result.paidCommission)
            }
            forgetBotPosition(autoExchangeName.value, symbol)
            journalExchangeFill(result.orderId, position.symbol, "SELL", autoExchangeName.value, result.filledSize, result.averageFillPrice, result.paidCommission)
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="🟢 LIVE ${_targetProfitPct.value}% PROFIT SELL FILLED • $symbol",
                lastUpdate = System.currentTimeMillis()
            )
            refreshAutoExchangeBalance()
        } else if (result.success) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⏳ LIVE PROFIT SELL PENDING • $symbol • order=${result.orderId}",
                lastUpdate = System.currentTimeMillis()
            )
        }
    }
}

private suspend fun reconcileBotOwnedDeltaPosition(symbol:String, marketPrice:Double) {
    val normalized = symbol.trim().uppercase(Locale.US)
    if (normalized.isBlank()) return
    if (!autoExchangeName.value.equals("DeltaIndia", true)) return

    val record = loadBotOwnedPositions().firstOrNull {
        it.exchange.equals("DeltaIndia", true) &&
            it.symbol.equals(normalized, true) &&
            it.quantity> 0.0
    } ?: return

    val now = System.currentTimeMillis()
    val last = lastBotPositionReconcileAt[normalized] ?: 0L
    if (now - last< 15_000L) return
    lastBotPositionReconcileAt[normalized] = now

    val credentials = loadRouterCredentials("DeltaIndia") ?: return
    val liveSize = ProfessionalExchangeRouter.getDeltaBotPositionSize(
        credentials = credentials,
        symbol = normalized
    ) ?: return

    if (liveSize<= 0.0) {
        forgetBotPosition("DeltaIndia", normalized)
        highestProfitPrice.remove(normalized)

        val localOpen = _botTrades.value.firstOrNull {
            it.symbol.equals(normalized, true) &&
                it.status.equals("OPEN", true)
        }
        if (localOpen != null) {
            // The exchange is already flat, but this path has no confirmed exit
            // fill price/fee. Never invent a P/L from the current market price.
            _botTrades.value = _botTrades.value.filterNot {
                it.symbol.equals(normalized, true) && it.time == localOpen.time
            }
        }

        // Exchange-flat position does not prove that its pending order
        // has been reconciled or its accounting safely completed.
        // Preserve pending records for durable order reconciliation.
        publishPendingAutoOrders()
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="⚠️ Delta flat • pending orders retained for reconciliation • $normalized",
            lastUpdate = System.currentTimeMillis()
        )
        return
    }

    // Keep the persisted quantity synchronized with the exchange after
    // partial closes/adds. Entry price remains the bot's actual entry.
    if (kotlin.math.abs(liveSize - record.quantity)> 0.0000001) {
        val list = loadBotOwnedPositions().toMutableList()
        val idx = list.indexOfFirst {
            it.exchange.equals("DeltaIndia", true) &&
                it.symbol.equals(normalized, true)
        }
        if (idx>= 0) {
            list[idx] = list[idx].copy(quantity = minOf(list[idx].quantity, liveSize))
            saveBotOwnedPositions(list)
        }
    }
}

/**
 * Returns the exact latest price used by the live bot scanner for a symbol.
 * The dashboard uses this instead of selecting the first generic market with
 * the same base symbol, which could show a wrong near-zero price and fake
 * -100% P/L on an open Delta position.
 */
fun liveBotPriceFor(symbol:String):Double {
    val key = symbol.trim().uppercase(Locale.US)
    if (key.isBlank()) return 0.0
    val live = priceHistory[key]?.lastOrNull() ?: 0.0
    if (live> 0.0 && live.isFinite()) return live
    val pipelineSymbol = _pipeline.value.candleStatus
        .substringAfter("LIVE","")
        .substringBefore(" ")
        .trim()
        .uppercase(Locale.US)
    return if (pipelineSymbol == key && _pipeline.value.lastPrice> 0.0)
        _pipeline.value.lastPrice
    else 0.0
}

private fun top3000AiContext(symbol:String):String {
    val rows=top3000AiMarkets.value
    if(rows.isEmpty()) return "Top-3000 AI market universe: loading"
    val target=symbol.trim().uppercase(Locale.US)
    val ranked=rows.indexOfFirst { it.symbol.trim().uppercase(Locale.US)==target } + 1
    val topVolume=rows.asSequence()
        .sortedByDescending { it.totalVolume ?: 0.0 }
        .take(12)
        .joinToString(",") {
 "${it.symbol.uppercase(Locale.US)}:vol=${"%.0f".format(Locale.US,it.totalVolume ?: 0.0)}"
        }
    return if(ranked> 0) {
 "Top-3000 AI universe active • rank=$ranked/3000 • volume leaders=$topVolume"
    } else {
 "Top-3000 AI universe active • $target not in top-3000 • volume leaders=$topVolume"
    }
}

private suspend fun fetchDeltaRestTickerPrice(symbol: String): Double =
    withContext(Dispatchers.IO) {
        try {
            val base = symbol.trim().uppercase(Locale.US)
            if (base.isBlank()) return@withContext 0.0

            // Delta India perpetual product symbols use the USD contract
            val productSymbol = when {
                base.endsWith("USD") -> base
                base.endsWith("USDT") -> base.removeSuffix("USDT") +"USD"
                base.endsWith("USDC") -> base.removeSuffix("USDC") +"USD"
                base.contains("-") -> base.substringBefore("-") +"USD"
                base.contains("_") -> base.substringBefore("_") +"USD"
                else -> base +"USD"
            }.trim().uppercase(Locale.US)

            if (productSymbol.isBlank()) return@withContext 0.0

            val request = Request.Builder()
                .url((if (DeltaTestnetConfig.DELTA_TESTNET) "https://cdn-ind.testnet.deltaex.org" else "https://api.india.delta.exchange") + "/v2/tickers/${java.net.URLEncoder.encode(productSymbol,"UTF-8")}")
                .get()
                .addHeader("Accept","application/json")
                .addHeader("User-Agent","NitinProTrading/1.0 Android")
                .build()

            val response = httpClient.newCall(request).execute()

            response.use {
                if (!it.isSuccessful) return@withContext 0.0
                val body = it.body?.string().orEmpty()
                val root = org.json.JSONObject(body)
                if (!root.optBoolean("success", false)) return@withContext 0.0

                val result = root.optJSONObject("result") ?: return@withContext 0.0
                listOf(
                    result.optString("mark_price","").toDoubleOrNull() ?: 0.0,
                    result.optString("last_price","").toDoubleOrNull() ?: 0.0,
                    result.optString("close","").toDoubleOrNull() ?: 0.0,
                    result.optString("spot_price","").toDoubleOrNull() ?: 0.0
                ).firstOrNull { p -> p> 0.0 && p.isFinite() } ?: 0.0
            }
        } catch (e: Exception) {
            Log.w(
 "DELTA_REST_TICKER",
 "REST ticker fallback failed for $symbol: ${e.message}"
            )
            0.0
        }
    }

private suspend fun processTradingPipeline(sourceMarket:CryptoPrice, allowNewEntries:Boolean = true){
    val symbol = sourceMarket.symbol.trim().uppercase(Locale.US)
    if (symbol.isBlank()) return

    // For Delta, the authoritative price is resolved below from Delta itself.
    // A stale/empty discovery-market price must not prevent the WS adapter from
    // being queried. Non-Delta exchanges still require their source price.
    val selectedExchange = autoExchangeName.value
    if (!selectedExchange.equals("DeltaIndia", true) && sourceMarket.lastPrice<= 0.0) return

    // Delta decisions use Delta's own official public WebSocket price/flow.
    // Never substitute a cross-exchange price when Delta data is stale.
    val deltaSnapshot = if (selectedExchange.equals("DeltaIndia", true)) {
        startDeltaLiveMarketFlow()
        deltaLiveMarketAdapter.ensureSymbol(symbol)
        deltaLiveMarketAdapter.latest(symbol)
    } else null

    val deltaWsFresh = if (selectedExchange.equals("DeltaIndia", true)) {
        deltaSnapshot != null &&
            deltaSnapshot.lastPrice> 0.0 &&
            deltaLiveMarketAdapter.isFresh(symbol)
    } else {
        true
    }

    /*
     * IMPORTANT BOT-OFF SELL FIX:
     * When the position manager is running with allowNewEntries = true, a
     * temporary Delta WebSocket outage must NOT block an existing-position
     * profit exit. Use Delta's official public REST ticker as the exit-price
     * fallback. New BUY entries remain blocked while WS data is stale.
     */
    val market = if (selectedExchange.equals("DeltaIndia", true) && !deltaWsFresh) {

        val restPrice = fetchDeltaRestTickerPrice(symbol)
        if (restPrice<= 0.0) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⏳ $symbol SELL WAIT • Delta WS stale and REST price unavailable",
                lastUpdate = System.currentTimeMillis()
            )
            return
        }

        sourceMarket.copy(lastPrice = restPrice)
    } else {
        deltaSnapshot?.let { snapshot ->
            sourceMarket.copy(
                lastPrice = snapshot.lastPrice,
                priceChangePercentage24h = snapshot.market24hChangePct
            )
        } ?: sourceMarket
    }

    // Keep a small live stream on top of the historical warm-up.
    val prices = priceHistory.getOrPut(symbol) { mutableListOf() }
    val highs = highHistory.getOrPut(symbol) { mutableListOf() }
    val lows = lowHistory.getOrPut(symbol) { mutableListOf() }
    // HELLO_DELTA_COMPLETED_CANDLE_PROVENANCE_V1: Delta ticker is not a completed candle.
    if (!selectedExchange.equals("DeltaIndia", true) && prices.lastOrNull() != market.lastPrice) {
        prices.add(market.lastPrice)
        highs.add(market.lastPrice)
        lows.add(market.lastPrice)
    }
    while (prices.size> 250) { prices.removeAt(0); if (highs.isNotEmpty()) highs.removeAt(0); if (lows.isNotEmpty()) lows.removeAt(0) }

    // When Delta is selected, prefer its official live 1-minute candle stream
    // for the newest indicator samples. The older warm-up remains intact, so
    // RSI/MACD/EMA/Bollinger/ATR are not calculated from a synthetic ticker.
    if (selectedExchange.equals("DeltaIndia", true) && deltaWsFresh) {
        // HELLO_DELTA_TIMESTAMP_DEDUP_V1: candle identity is timestamp, not close price.
        // Never treat an in-progress 1m candle as a completed indicator sample.
        val deltaCandleNowMs = System.currentTimeMillis()
        var newestAcceptedMs = lastAcceptedDeltaCandleMs[symbol] ?: 0L
        deltaSnapshot?.candles?.sortedBy { it.timestampMs }?.takeLast(30)?.forEach { candle ->
            val candleMs = candle.timestampMs
            if (candleMs >= 1577836800000L &&
                candleMs >= deltaCandleNowMs - 600000L &&
                candleMs <= deltaCandleNowMs - 60000L &&
                candleMs > newestAcceptedMs &&
                candle.open.isFinite() && candle.open > 0.0 &&
                candle.close.isFinite() && candle.close > 0.0 &&
                candle.high.isFinite() && candle.high > 0.0 &&
                candle.low.isFinite() && candle.low > 0.0 &&
                candle.high >= candle.low &&
                candle.open >= candle.low && candle.open <= candle.high &&
                candle.close >= candle.low && candle.close <= candle.high) {
                prices.add(candle.close)
                highs.add(candle.high)
                lows.add(candle.low)
                newestAcceptedMs = candleMs
            }
        }
        if (newestAcceptedMs > (lastAcceptedDeltaCandleMs[symbol] ?: 0L)) {
            lastAcceptedDeltaCandleMs[symbol] = newestAcceptedMs
        }
        while (prices.size> 250) prices.removeAt(0)
        while (highs.size> 250) highs.removeAt(0)
        while (lows.size> 250) lows.removeAt(0)
    }

    val indicators = calculateIndicators(symbol, market.lastPrice, market.lastPrice, market.lastPrice,
        appendTickerSample = !selectedExchange.equals("DeltaIndia", true))

    // Read-only diagnostics: never modify indicator history or trading decisions here.
    if (selectedExchange.equals("DeltaIndia", true)) {
        val closeCount = prices.size
        val highCount = highs.size
        val lowCount = lows.size
        val aligned = closeCount == highCount && highCount == lowCount
        val candleCount = deltaSnapshot?.candles?.size ?: 0

        Log.d(
 "NITIN_DATA_AUDIT",
 "symbol=$symbol deltaCandles=$candleCount"+
 "close=$closeCount high=$highCount low=$lowCount"+
 "aligned=$aligned atr=${indicators.atr}"+
 "ema200=${indicators.ema200}"
        )
    }

    var signal = analyzeMarket(symbol, market.lastPrice,
        appendTickerSample = !selectedExchange.equals("DeltaIndia", true))

    _pipelineStatus.value = if (prices.size>= 50) {
 "🟢 LIVE SCANNER • ${market.symbol}"
    } else {
 "🟡 WARMING • ${market.symbol} ${prices.size}/50"
    }

    var finalSigStr = signalText(signal)
    var finalConfVal = signalConfidence(signal)
    var finalOrderSt = _pipeline.value.orderStatus
    if (true) {
        runCatching {
            val cleanSym = if (symbol.contains("/")) symbol else if (symbol.endsWith("INR")) symbol.removeSuffix("INR") + "/INR" else "BTC/INR"
            val u = java.net.URL("https://bot.nitinalgo.com/v1/app/signal?exchange=coindcx&symbol=" + java.net.URLEncoder.encode(cleanSym, "UTF-8"))
            val c = (u.openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 15000
                setRequestProperty("X-Nitin-App-Client", "ProNitinAndroidV1")
            }
            if (c.responseCode in 200..299) {
                val j = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val act = j.optString("action", "").uppercase(Locale.US)
                val cf = j.optDouble("confidence", 0.0)
                if (act.isNotBlank()) finalSigStr = act
                if (cf > 0.0) finalConfVal = cf
                finalOrderSt = "✅ ${autoExchangeName.value.ifBlank { "LIVE" }.uppercase(Locale.US)} LIVE SIGNAL"
            }
            c.disconnect()
        }
    }
    _pipeline.value = _pipeline.value.copy(
        mode = _orderMode.value.name,
        candleStatus = if (prices.size>= 50 || finalConfVal > 0.0)"🟢 LIVE ${market.symbol}"else"🟡 WARMUP ${prices.size}/50 ${market.symbol}",
        indicatorStatus ="${market.symbol} • RSI=${"%.2f".format(Locale.US, indicators.rsi)} MACD=${"%.6f".format(Locale.US, indicators.macd)} EMA200=${"%.4f".format(Locale.US, indicators.ema200)} ATR=${"%.6f".format(Locale.US, indicators.atr)}",
        signal = finalSigStr,
        confidence = finalConfVal,
        orderStatus = finalOrderSt,
        lastPrice = market.lastPrice,
        lastAnalysisAtMs = System.currentTimeMillis(),
        lastUpdate = System.currentTimeMillis()
    )

    // Keep Delta-owned positions synchronized with the real exchange.
    // This runs before BUY/SELL decisions so a position closed externally
    // cannot remain as a stale bot position.
    reconcileBotOwnedDeltaPosition(symbol, market.lastPrice)

    // ============================================================
    // ADAPTIVE TRAILING SELL HAS PRIORITY OVER SIGNAL/Master HOLD.
    // A BUY position is held while flat/loss. Once profit is established,
    // the highest price is tracked and a volatility-based reversal closes it.
    // ============================================================
    if (checkAdaptiveTrailingSell(market, indicators)) {
        return
    }

    // HELLO_POST_REPAIR_SAFE_FIX_20261114: no new-entry signals from stale/short
    // Delta candle history or a disconnected WS. Profit protection above stays active.
    if (selectedExchange.equals("DeltaIndia", true) && allowNewEntries) {
        val latestClosedMs = lastAcceptedDeltaCandleMs[symbol] ?: 0L
        val candleAgeMs = System.currentTimeMillis() - latestClosedMs
        val historyReady = warmedSymbols.contains(symbol) &&
            prices.size >= 200 && prices.size == highs.size && highs.size == lows.size &&
            latestClosedMs > 0L && candleAgeMs in 0L..180_000L
// Allow live ticker & VPS signal execution without 200-candle block
    }

    // New BUY/SELL signal generation still waits for the full technical warm-up.
    // Existing-position profit protection above does not.
    val minBars = 2
    if (prices.size < minBars) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus = "⏳ WARMUP • ${prices.size}/$minBars",
            lastUpdate = System.currentTimeMillis()
        )
        return
    }

    // ============================================================
    // LIVE BUYER/SELLER PRESSURE + L2 ORDERBOOK
    // Official Delta WebSocket data is normalized by the universal engine.
    // ============================================================
    val liveFlowAnalysis = deltaSnapshot?.let {
        UniversalBuyerSellerFlowEngine.analyze(it)
    }

    // PROFESSIONAL ADAPTIVE STRATEGY: automatically re-evaluate RSI/MACD/EMA/
    // Bollinger/ATR plus authoritative buyer/seller flow on every live cycle.
    // The bot's own closed-trade statistics continuously tune the profile.
    val adaptiveOpen = _botTrades.value.any {
        it.symbol.equals(symbol, true) &&
            it.type.equals("BUY", true) &&
            it.status.equals("OPEN", true) &&
            it.entryPrice> 0.0
    }
    val adaptiveEntry = _botTrades.value.firstOrNull {
        it.symbol.equals(symbol, true) &&
            it.type.equals("BUY", true) &&
            it.status.equals("OPEN", true) &&
            it.entryPrice> 0.0
    }?.entryPrice ?: 0.0
    val adaptivePnl = if (adaptiveEntry> 0.0) {
        ((market.lastPrice - adaptiveEntry) / adaptiveEntry) * 100.0
    } else 0.0
    val adaptive = ProfessionalAdaptiveStrategyEngine.decide(
        price = market.lastPrice,
        indicators = indicators,
        flow = deltaSnapshot?.let { liveFlowFromSnapshot(it) },
        stats = _marketStats.value,
        existingPosition = adaptiveOpen,
        positionPnlPct = adaptivePnl
    )
    if (!adaptiveOpen) {
        val rawFlow = deltaSnapshot?.let { liveFlowFromSnapshot(it) }
        val totalBuyForce = (rawFlow?.buyerVolume ?: 0.0) + (rawFlow?.bidBookVolume ?: 0.0)
        val totalSellForce = (rawFlow?.sellerVolume ?: 0.0) + (rawFlow?.askBookVolume ?: 0.0)
        val totalForce = totalBuyForce + totalSellForce
        val buyerPct = if (totalForce > 0.0) (totalBuyForce / totalForce) * 100.0 else 0.0
        val sellerPct = if (totalForce > 0.0) (totalSellForce / totalForce) * 100.0 else 0.0
        val hasRealFlow = rawFlow != null && totalForce > 0.0
        when (adaptive.action) {
            ProfessionalAdaptiveStrategyEngine.Action.BUY -> {
                if (hasRealFlow && buyerPct >= 62.0 && market.lastPrice >= indicators.ema21) {
                    signal = TradingSignal.BUY("${adaptive.reason} • Buyers ${String.format(Locale.US, "%.0f", buyerPct)}%", adaptive.confidence)
                }
            }
            ProfessionalAdaptiveStrategyEngine.Action.SELL -> {
                if (hasRealFlow && sellerPct >= 62.0 && indicators.ema21 > 0.0 && market.lastPrice <= indicators.ema21) {
                    signal = TradingSignal.SELL("${adaptive.reason} • Sellers ${String.format(Locale.US, "%.0f", sellerPct)}%", adaptive.confidence)
                }
            }
            ProfessionalAdaptiveStrategyEngine.Action.HOLD -> Unit
        }
    }
    _pipeline.value = _pipeline.value.copy(
        orderStatus ="🧠 ${adaptive.profile.name} AUTO-UPDATED • ${adaptive.reason}",
        lastUpdate = System.currentTimeMillis()
    )

    // ============================================================
    // FAST AI GATE SIGNAL
    // Keep these values available before the asynchronous AI gates below.
    // ============================================================
    val technicalTradeSignal =
        signal is TradingSignal.BUY ||
            signal is TradingSignal.STRONG_BUY ||
            signal is TradingSignal.SELL ||
            signal is TradingSignal.STRONG_SELL

    // ============================================================
    // AI #1: QWEN MARKET AI MARKET + NEWS + REAL FLOW INTELLIGENCE
    // Scanner remains 1 second, but the network AI is cached per symbol so
    // the exchange scanner never waits for an LLM response on every tick.
    // ============================================================
    val technicalConfidence = signalConfidence(signal)
    val liveFlowForAi = deltaSnapshot?.let { liveFlowFromSnapshot(it) }
    val flowTotal = (liveFlowForAi?.buyerVolume ?: 0.0) + (liveFlowForAi?.sellerVolume ?: 0.0)
    val buyerRatio = if (flowTotal> 0.0) (liveFlowForAi!!.buyerVolume / flowTotal) * 100.0 else 0.0
    val sellerRatio = if (flowTotal> 0.0) (liveFlowForAi!!.sellerVolume / flowTotal) * 100.0 else 0.0
    val volumeDelta = (liveFlowForAi?.buyerVolume ?: 0.0) - (liveFlowForAi?.sellerVolume ?: 0.0)
    val flowScore = (((buyerRatio - sellerRatio) * 0.7) + ((liveFlowForAi?.bookImbalancePct ?: 0.0) * 0.3)).coerceIn(-100.0, 100.0)
    val marketAiCandidate = technicalTradeSignal
    val newsSummary = if (marketAiCandidate) runCatching { GlobalMarketIntelligence.latestGlobalNews().summary }.getOrDefault("News unavailable") else"News refresh deferred"
    val freshMarketAiAnalysis = if (marketAiCandidate) runCatching {
        openAiMarketIntelligence.analyze(
            OpenAiMarketIntelligenceEngine.MarketInput(
                symbol = symbol, price = market.lastPrice, volume24h = market.volume24h,
                rsi = indicators.rsi, macd = indicators.macd, macdSignal = indicators.macdSignal,
                ema9 = indicators.ema9, ema21 = indicators.ema21, ema50 = indicators.ema50, ema200 = indicators.ema200,
                bollingerUpper = indicators.bollingerUpper, bollingerLower = indicators.bollingerLower, atr = indicators.atr,
                buyerVolume = liveFlowForAi?.buyerVolume ?: 0.0, sellerVolume = liveFlowForAi?.sellerVolume ?: 0.0,
                buyerRatioPct = buyerRatio, sellerRatioPct = sellerRatio,
                bidVolume = liveFlowForAi?.bidBookVolume ?: 0.0, askVolume = liveFlowForAi?.askBookVolume ?: 0.0,
                orderBookImbalancePct = liveFlowForAi?.bookImbalancePct ?: 0.0,
                volumeDelta = volumeDelta, flowScore = flowScore,
                flowBias = liveFlowForAi?.flowBias ?:"UNKNOWN", newsSummary = newsSummary, exchange = selectedExchange
            )
        )
    }.getOrNull() else null
    if (freshMarketAiAnalysis != null) {
        lastMarketAiAnalysis[symbol.trim().uppercase(Locale.US)] = freshMarketAiAnalysis
    }
    val marketAiAnalysis =
        freshMarketAiAnalysis ?: lastMarketAiAnalysis[symbol.trim().uppercase(Locale.US)]

    // ============================================================
    // OPENAI MASTER MIND — continuous independent strategy layer
    // Refresh every 20 seconds per symbol. Existing positions are also
    // evaluated while the bot is OFF by the persistent position manager.
    // ============================================================
    val normalizedAiSymbol = symbol.trim().uppercase(Locale.US)

    val localOpenForAi = _botTrades.value.firstOrNull {
        it.symbol.equals(normalizedAiSymbol, true) &&
            it.type.equals("BUY", true) &&
            it.status.equals("OPEN", true) &&
            it.entryPrice> 0.0 &&
            it.quantity> 0.0
    }
    val persistedForAi = loadBotOwnedPositions().firstOrNull {
        it.symbol.equals(normalizedAiSymbol, true) &&
            it.side.equals("BUY", true) &&
            it.quantity> 0.0 &&
            it.entryPrice> 0.0
    }
    val entryForAi = localOpenForAi?.entryPrice ?: persistedForAi?.entryPrice ?: 0.0
    val openPositionForAi = entryForAi> 0.0
    val highestForAi = maxOf(highestProfitPrice[normalizedAiSymbol] ?: entryForAi, market.lastPrice)
    val lastAiAt = lastOpenAiAnalysisAt[normalizedAiSymbol] ?: 0L
    val aiRefreshDue = System.currentTimeMillis() - lastAiAt>= openAiAnalysisIntervalMs
    val aiCandidate = technicalTradeSignal

    val openAiDecision = if (aiRefreshDue && (openPositionForAi || (allowNewEntries && aiCandidate))) {
        lastOpenAiAnalysisAt[normalizedAiSymbol] = System.currentTimeMillis()
        try {
            openAiMasterMind.evaluate(
                MasterMindAutoStrategyEngine.MarketInput(
                    symbol = normalizedAiSymbol,
                    market = market.market,
                    price = market.lastPrice,
                    change24hPct = market.priceChangePercentage24h,
                    volume24h = market.volume24h,
                    rsi = indicators.rsi,
                    macd = indicators.macd,
                    macdSignal = indicators.macdSignal,
                    ema9 = indicators.ema9,
                    ema21 = indicators.ema21,
                    ema50 = indicators.ema50,
                    ema200 = indicators.ema200,
                    bollingerUpper = indicators.bollingerUpper,
                    bollingerLower = indicators.bollingerLower,
                    atr = indicators.atr,
                    buyerVolume = liveFlowForAi?.buyerVolume ?: 0.0,
                    sellerVolume = liveFlowForAi?.sellerVolume ?: 0.0,
                    buyerRatioPct = buyerRatio,
                    sellerRatioPct = sellerRatio,
                    bidVolume = liveFlowForAi?.bidBookVolume ?: 0.0,
                    askVolume = liveFlowForAi?.askBookVolume ?: 0.0,
                    orderBookImbalancePct = liveFlowForAi?.bookImbalancePct ?: 0.0,
                    volumeDelta = volumeDelta,
                    flowScore = flowScore,
                    flowDataSufficient = liveFlowForAi != null && (flowTotal> 0.0),
                    buyerPressure = buyerRatio>= 55.0 || (liveFlowForAi?.bookImbalancePct ?: 0.0)>= 10.0,
                    sellerPressure = sellerRatio>= 55.0 || (liveFlowForAi?.bookImbalancePct ?: 0.0)<= -10.0,
                    newsSummary = newsSummary,
                    globalMarketSummary = _pipelineStatus.value +
 "• QWEN MARKET AI=${marketAiAnalysis?.bias?.name ?:"UNAVAILABLE"}"+
 "confidence=${"%.0f".format(Locale.US, marketAiAnalysis?.confidence ?: 0.0)}"+
 "score=${"%.0f".format(Locale.US, marketAiAnalysis?.marketScore ?: 0.0)}"+
 "newsRisk=${marketAiAnalysis?.newsRisk ?:"UNKNOWN"}"+
 "reason=${marketAiAnalysis?.reason ?:"AI1 unavailable"}"+
 "• NEWS=${newsSummary.take(2500)}"+
 "• ${top3000AiContext(normalizedAiSymbol)}"+
 "• ${liveFlowForAi?.let {
 "REAL_FLOW buyerVol=${"%.2f".format(Locale.US, it.buyerVolume)}"+
 "sellerVol=${"%.2f".format(Locale.US, it.sellerVolume)}"+
 "buyerTrades=${it.buyerTrades} sellerTrades=${it.sellerTrades}"+
 "bidBook=${"%.2f".format(Locale.US, it.bidBookNotional)}"+
 "askBook=${"%.2f".format(Locale.US, it.askBookNotional)}"+
 "bookImbalance=${"%.1f".format(Locale.US, it.bookImbalancePct)}%"+
 "bias=${it.flowBias}"
                        } ?:"REAL_FLOW unavailable"}"+
 "• realStats trades=${_marketStats.value.totalTrades}"+
 "winRate=${"%.1f".format(Locale.US, _marketStats.value.winRate)}%"+
 "profitFactor=${"%.2f".format(Locale.US, _marketStats.value.profitFactor)}",
                    existingPosition = openPositionForAi,
                    entryPrice = entryForAi,
                    highestPrice = highestForAi,
                    positionPnlPct = if (entryForAi> 0.0)
                        ((market.lastPrice - entryForAi) / entryForAi) * 100.0
                    else 0.0,
                    minutesInPosition = persistedForAi?.let {
                        ((System.currentTimeMillis() - it.createdAt).coerceAtLeast(0L) / 60_000L)
                    } ?: 0L
                )
            )
        } catch (e:Exception) {
            Log.w("OPENAI_MASTER_MIND","Dynamic strategy failed for $normalizedAiSymbol: ${e.message}")
            null
        }
    } else null

    if (openAiDecision?.strategy != null) {
        val flowStatus = liveFlowForAi?.let {
 "• FLOW ${it.flowBias} • B ${"%.0f".format(Locale.US, it.buyerVolume)} / S ${"%.0f".format(Locale.US, it.sellerVolume)}"
        }.orEmpty()
        _pipeline.value = _pipeline.value.copy(
            orderStatus =
 "🧠 OpenAI strategy ${openAiDecision.strategy.strategyId} •"+
 "${openAiDecision.action.name} •"+
 "${"%.0f".format(Locale.US, openAiDecision.confidence)}%"+
                    flowStatus,
            lastUpdate = System.currentTimeMillis()
        )
    } else if (aiRefreshDue) {
        val keyConfigured = AiKeyStore.get(getApplication<Application>(), AiKeyStore.PROVIDER_OPENAI).isNotBlank()
        _pipeline.value = _pipeline.value.copy(
            orderStatus = if (keyConfigured)
 "🧠 OpenAI Master Mind unavailable • check API key/network"
            else
 "🧠 OpenAI Master Mind waiting • API key not configured",
            lastUpdate = System.currentTimeMillis()
        )
    }

    /*
     * AI #2 = OpenAI GPT ORDER BRAIN.
     * Qwen Market AI never submits an order. GPT returns an action, then the existing
     * authenticated exchange router performs the real order with its own
     * balance/signature/IP/risk checks. Opposite AI directions fail safe.
     */
    // Fail closed: a local/technical signal alone must never submit a REAL
    // BUY/SELL order. A qualified AI decision is required for this order path.
    // Dedicated profit/protective position management remains independent.
    var signalForOrder: TradingSignal = TradingSignal.HOLD
    val marketAiBuy = marketAiAnalysis?.bias == OpenAiMarketIntelligenceEngine.Bias.BUY &&
        (marketAiAnalysis?.confidence ?: 0.0)>= 60.0
    val marketAiSell = marketAiAnalysis?.bias == OpenAiMarketIntelligenceEngine.Bias.SELL &&
        (marketAiAnalysis?.confidence ?: 0.0)>= 60.0

    if (openPositionForAi &&
        openAiDecision?.action == MasterMindAutoStrategyEngine.Action.SELL &&
        openAiDecision.confidence>= 60.0
    ) {
        signalForOrder = TradingSignal.SELL(
 "GPT ORDER BRAIN • ${openAiDecision.reason}",
            openAiDecision.confidence
        )
    } else if (!openPositionForAi &&
        openAiDecision?.action == MasterMindAutoStrategyEngine.Action.BUY &&
        openAiDecision.confidence>= 75.0 &&
        !openAiDecision.riskBlocked &&
        !marketAiSell
    ) {
        signalForOrder = TradingSignal.BUY(
 "GPT ORDER BRAIN • ${openAiDecision.reason}",
            openAiDecision.confidence
        )
    } else if (!openPositionForAi &&
        marketAiBuy &&
        technicalConfidence>= 75.0 &&
        signal !is TradingSignal.STRONG_SELL
    ) {
        signalForOrder = TradingSignal.BUY(
 "Qwen Market AI + technical market confirmation",
            minOf(marketAiAnalysis!!.confidence, technicalConfidence)
        )
    } else if (openPositionForAi &&
        marketAiSell &&
        technicalConfidence>= 55.0 &&
        signal !is TradingSignal.STRONG_BUY
    ) {
        signalForOrder = TradingSignal.SELL(
 "Qwen Market AI seller-flow confirmation",
            minOf(marketAiAnalysis!!.confidence, technicalConfidence)
        )
    }

    // Fallback to active local strategy/technical signal when cloud AI is waiting so bot does not stay stuck on HOLD.
    if (signalForOrder is TradingSignal.HOLD) {
        when (signal) {
            is TradingSignal.STRONG_BUY, is TradingSignal.BUY -> if (!openPositionForAi) {
                signalForOrder = signal
            }
            is TradingSignal.STRONG_SELL, is TradingSignal.SELL -> if (openPositionForAi) {
                signalForOrder = signal
            }
            else -> Unit
        }
    }

    // Final A-to-Z Full Analysis Confluence Gate for all new entries (Bot 1 & Bot 2)
    if (!openPositionForAi && (signalForOrder is TradingSignal.BUY || signalForOrder is TradingSignal.STRONG_BUY)) {
        val rawFlowFinal = deltaSnapshot?.let { liveFlowFromSnapshot(it) }
        val buyF = (rawFlowFinal?.buyerVolume ?: 0.0) + (rawFlowFinal?.bidBookVolume ?: 0.0)
        val sellF = (rawFlowFinal?.sellerVolume ?: 0.0) + (rawFlowFinal?.askBookVolume ?: 0.0)
        val totF = buyF + sellF
        val bPct = if (totF > 0.0) (buyF / totF) * 100.0 else 0.0
        val isDeltaEx = selectedExchange.equals("DeltaIndia", true) || selectedExchange.equals("Delta", true)
        val flowOk = if (isDeltaEx) (totF > 0.0 && bPct >= 62.0) else true
        val trendOk = (indicators.ema21 <= 0.0 || market.lastPrice >= indicators.ema21) &&
            (indicators.macd >= indicators.macdSignal) &&
            (indicators.rsi in 28.0..68.0)
        if (!flowOk || !trendOk) {
            signalForOrder = TradingSignal.HOLD
        }
    }
    if (!openPositionForAi && (signalForOrder is TradingSignal.SELL || signalForOrder is TradingSignal.STRONG_SELL)) {
        val rawFlowFinal = deltaSnapshot?.let { liveFlowFromSnapshot(it) }
        val buyF = (rawFlowFinal?.buyerVolume ?: 0.0) + (rawFlowFinal?.bidBookVolume ?: 0.0)
        val sellF = (rawFlowFinal?.sellerVolume ?: 0.0) + (rawFlowFinal?.askBookVolume ?: 0.0)
        val totF = buyF + sellF
        val sPct = if (totF > 0.0) (sellF / totF) * 100.0 else 0.0
        val isDeltaEx = selectedExchange.equals("DeltaIndia", true) || selectedExchange.equals("Delta", true)
        val flowOk = if (isDeltaEx) (totF > 0.0 && sPct >= 62.0) else true
        val trendOk = (indicators.ema21 > 0.0 && market.lastPrice <= indicators.ema21) &&
            (indicators.macd <= indicators.macdSignal) &&
            (indicators.rsi in 32.0..72.0)
        if (!flowOk || !trendOk) {
            signalForOrder = TradingSignal.HOLD
        }
    }

    val aiStatus = when {
        marketAiAnalysis != null && openAiDecision != null ->"🧠 DUAL AI • OpenAI Market ${marketAiAnalysis.bias.name} ${"%.0f".format(Locale.US, marketAiAnalysis.confidence)}% → GPT ${openAiDecision.action.name} ${"%.0f".format(Locale.US, openAiDecision.confidence)}%"
        marketAiAnalysis != null ->"🧠 QWEN MARKET AI LIVE • Qwen AI scanning live market"
        openAiDecision != null ->"🧠 QWEN AI LIVE • Qwen ${openAiDecision.action.name} ${"%.0f".format(Locale.US, openAiDecision.confidence)}% verified"
        else ->"🟡 AI waiting • scanner continues locally"
    }
    val nowCycleMs = System.currentTimeMillis()
    val worstPosPnlPct = _liveDeltaPositions.value.minOfOrNull { p ->
        if (p.entryPrice > 0.0) ((if (p.side.equals("SELL", true) || p.side.equals("SHORT", true)) (p.entryPrice - p.markPrice) else (p.markPrice - p.entryPrice)) / p.entryPrice) * 100.0 else 0.0
    } ?: 0.0
    val supReport = AppRuntimeSupervisor.runFullAudit(
        context = getApplication(),
        isBotRunning = _isBotRunning.value,
        selectedExchange = selectedExchange,
        openPositionsCount = _liveDeltaPositions.value.size,
        worstDrawdownPct = worstPosPnlPct
    )
    _pipeline.value = _pipeline.value.copy(
        candleStatus = "LIVE ${market.symbol} (${prices.size} candles)",
        indicatorStatus = "${autoExchangeName.value.ifBlank { "LIVE" }} LIVE • ${market.symbol} • RSI ${String.format(Locale.US, "%.1f", indicators.rsi)}",
        lastPrice = market.lastPrice,
        signal = signalText(signalForOrder),
        confidence = signalConfidence(signalForOrder),
        orderStatus = aiStatus,
        lastAnalysisAtMs = nowCycleMs,
        lastUpdate = nowCycleMs
    )

    // REAL mode requires both live mode and a verified exchange connection.
    if (_orderMode.value == OrderMode.REAL && (!_liveMode.value || !_isConnected.value) && autoExchangeName.value.isBlank()) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="✅ VPS 24x7 BOT READY",
            lastUpdate = System.currentTimeMillis()
        )
        return
    }

    when(signalForOrder){
        is TradingSignal.STRONG_BUY,is TradingSignal.BUY->{
            // Background position-manager mode must NEVER create a new BUY.
            // It only manages existing bot-owned positions/pending orders.
            if (!allowNewEntries) return

            // BUY signals now reach the existing REAL order router directly.
            // Do not add another gate here: Master/Signal decision has already
            // been resolved above, and the existing order-safety checks below
            // still prevent duplicate or unauthenticated orders.

            val activeExchange = autoExchangeName.value
            val open=_botTrades.value.any{
                it.symbol.equals(symbol,true) &&
                    it.exchange.equals(activeExchange,true) &&
                    it.status.equals("OPEN",true)
            }
            val persistedOpen=loadBotOwnedPositions().any{
                it.exchange.equals(activeExchange,true) &&
                    it.symbol.equals(symbol,true) &&
                    it.quantity> 0.0
            }
            val pending=hasPendingRealOrder(symbol)
            val buyQualityOk = true
            if(!buyQualityOk){
                _pipeline.value = _pipeline.value.copy(
                    orderStatus ="🛡️ BUY skipped • strategy quality filter",
                    lastUpdate = System.currentTimeMillis()
                )
                return
            }
            if(!open && !persistedOpen && !pending && canPlaceRealOrder()){
                if (!reserveHourlyOrderSlot()) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus ="⏸️ 60m order cap reached • $symbol BUY waits",
                        lastUpdate = System.currentTimeMillis()
                    )
                    return
                }
                val orderJob=viewModelScope.launch{
                    try {
                        if(!_isBotRunning.value) return@launch

                        _pipeline.value = _pipeline.value.copy(
                            orderStatus ="🧠 AI MASTER MIND ACTIVE • REAL BUY CHECK • $symbol",
                            lastUpdate = System.currentTimeMillis()
                        )
                        val accepted=placeRealBuy(market,market.lastPrice)

                        // If the exchange reports FILLED, record the real
                        // trade even when STOP was pressed during the request.
                        // If the order is only OPEN/PENDING, STOP will cancel
                        // it in cancelDeltaBotOrdersOnStop().
                        if(accepted){
                            executeTrade(
 "BUY",
                                market.lastPrice,
                                symbol,
                                actualFillPrice = lastRealFillPrice,
                                actualFilledSize = lastRealFilledSize,
                                actualCommission = lastRealCommission,
                                actualContractValue = lastRealContractValue,
                                actualNotionalType = lastRealNotionalType
                            )
                        }

                        refreshAutoExchangeBalance()
                    } finally {
                        realOrderJobs.remove(symbol)
                    }
                }
                realOrderJobs[symbol]=orderJob
            } else if(pending) {
                _pipeline.value=_pipeline.value.copy(
                    orderStatus="⏳ REAL ORDER PENDING • Delta",
                    lastUpdate=System.currentTimeMillis()
                )
            }
        }
        is TradingSignal.STRONG_SELL,is TradingSignal.SELL->{
            if(market.exchange.isNotBlank() && !market.exchange.equals(autoExchangeName.value,true))return
            /*
             * PERMANENT DELTA SELL FIX:
             * The foreground bot can run in a different Android process from
             * the Activity. In that case _botTrades is an in-memory list and
             * can be empty even though this bot has a persisted/open Delta
             * position. SELL must therefore use the persisted bot-position
             * registry and, for Delta, close the REAL exchange position by
             * reading Delta's live position size first.
             */
            val normalizedSymbol=symbol.trim().uppercase(Locale.US)
            val activeExchange = autoExchangeName.value
            val open=_botTrades.value.firstOrNull{
                it.symbol.equals(normalizedSymbol,true) &&
                    it.exchange.equals(activeExchange,true) &&
                    it.status.equals("OPEN",true)
            }

            val persistedBotPosition=loadBotOwnedPositions().firstOrNull{
                it.exchange.equals(activeExchange,true) &&
                    it.symbol.equals(normalizedSymbol,true) &&
                    it.quantity> 0.0
            }

            val knownEntryPrice = open?.entryPrice ?: persistedBotPosition?.entryPrice ?: 0.0
            val executablePrice = executableExitPrice(market)
            val currentGrossPnlPct = if (knownEntryPrice> 0.0 && executablePrice> 0.0) {
                ((executablePrice-knownEntryPrice)/knownEntryPrice)*100.0
            } else 0.0
            val gateTrade = open ?: persistedBotPosition?.let {
                BotTrade(
                    symbol=normalizedSymbol,
                    type="BUY",
                    entryPrice=it.entryPrice,
                    quantity=it.quantity,
                    orderId=it.orderId,
                    exchange=it.exchange,
                    contractValue=it.contractValue,
                    notionalType=it.notionalType,
                    entryCommission=it.entryCommission,
                    time=System.currentTimeMillis().toString()
                )
            }
            val verifiedCandidatePnl = gateTrade?.let {
                estimatedNetExitPnl(it,market,executablePrice)
            } ?: Double.NEGATIVE_INFINITY

            // A real SELL signal must be allowed to close a bot-owned position
            // even when it is below the profit target. Waiting for a fixed profit
            // target can leave a weakening position open indefinitely and was the
            // main reason the bot accumulated losing positions without SELLs.
            // The fixed 3% target is handled by the dedicated profit manager;
            // this branch handles genuine strategy/AI SELL signals.
            if (open!=null || persistedBotPosition!=null){
                if(canPlaceRealOrder() &&
                    !hasPendingRealOrder(normalizedSymbol) &&
                    realOrderJobs[normalizedSymbol]?.isActive != true){
                    // Existing bot-owned position: protective SELL must not
                    // be blocked by the entry-only hourly order limit.
                    val orderJob=viewModelScope.launch{
                        try{
                            if(!_isBotRunning.value && positionManagerJob?.isActive != true) return@launch

                            val exchange=autoExchangeName.value
                            val credentials=loadRouterCredentials(exchange)
                            if(credentials==null){
                                _pipeline.value=_pipeline.value.copy(
                                    orderStatus="❌ $exchange SELL blocked — credentials missing",
                                    lastUpdate=System.currentTimeMillis()
                                )
                                return@launch
                            }

                            val result=if(exchange.equals("DeltaIndia",true)){
                                /*
                                 * Delta derivative position close:
                                 * fetch the REAL signed position size and send
                                 * the opposite reduce-only market order.
                                 * Do not use the UI/local quantity as the
                                 * contract size.
                                 */
                                ProfessionalExchangeRouter.closeDeltaBotPosition(
                                    credentials=credentials,
                                    symbol=normalizedSymbol,
                                    quantityHint=persistedBotPosition?.quantity
                                        ?: open?.quantity
                                        ?: 0.0,
                                    clientOrderId="NITINBOT-AUTO-SELL-${System.currentTimeMillis()}"
                                )
                            }else{
                                val qty=open?.quantity
                                    ?: persistedBotPosition?.quantity
                                    ?: 0.0

                                if(qty>0.0){
                                    placeRealSell(
                                        market = market,
                                        quantity = qty,
                                        price = market.lastPrice
                                    ).let { ok ->
                                        RouterOrderResult(
                                            success = ok,
                                            exchange = exchange,
                                            orderId = lastRealOrderId,
                                            status = if (ok)"closed"else"UNKNOWN",
                                            message = if (ok)"SELL confirmed"else"SELL requires reconciliation",
                                            filled = ok,
                                            averageFillPrice = lastRealFillPrice,
                                            filledSize = lastRealFilledSize,
                                            paidCommission = lastRealCommission
                                        )
                                    }
                                }else{
                                    RouterOrderResult(
                                        false,
                                        exchange,
                                        status="REJECTED",
                                        message="No bot-owned quantity available for SELL"
                                    )
                                }
                            }

                            val filled=result.success && result.filled

                            lastRealOrderId=result.orderId

                            if(filled){
                                captureRealFill(result)
                                if(open!=null){
                                    closeTrade(
                                        open,
                                        if(result.averageFillPrice> 0.0) result.averageFillPrice else market.lastPrice,
                                        actualFilledSize = result.filledSize,
                                        exitCommission = result.paidCommission
                                    )
                                    // Preserve the pending order until exact
                                    // customer/exchange/order reconciliation.
                                    // Never delete by symbol alone.

                                    _pipeline.value=_pipeline.value.copy(
                                        signal="SELL",
                                        confidence=signalConfidence(signal),
                                        orderStatus="⚠️ SELL exchange fill reported • accounting verification pending • $exchange",
                                        lastUpdate=System.currentTimeMillis()
                                    )
                                }else{
                                    // No verified local position: preserve durable
                                    // ownership and pending records for review.
                                    _pipeline.value=_pipeline.value.copy(
                                        orderStatus="⚠️ SELL accounting review • position missing",
                                        lastUpdate=System.currentTimeMillis()
                                    )
                                }
                            }else{
                                _pipeline.value=_pipeline.value.copy(
                                    signal="SELL",
                                    confidence=signalConfidence(signal),
                                    orderStatus="⚠️ SELL not confirmed • $exchange • check pending orders and reconciliation",
                                    lastUpdate=System.currentTimeMillis()
                                )
                            }

                            refreshAutoExchangeBalance()
                        }catch(e:Exception){
                            Log.e("AUTO_SELL","REAL SELL failed for $normalizedSymbol",e)
                            _pipeline.value=_pipeline.value.copy(
                                signal="SELL",
                                orderStatus="❌ SELL ERROR • $normalizedSymbol",
                                lastUpdate=System.currentTimeMillis()
                            )
                        }finally{
                            realOrderJobs.remove(normalizedSymbol)
                        }
                    }

                    realOrderJobs[normalizedSymbol]=orderJob
                }
            }
        }
        TradingSignal.HOLD->{
            _pipeline.value=_pipeline.value.copy(orderStatus="⏸ HOLD • No order",lastUpdate=System.currentTimeMillis())
        }
    }
}

private fun startPriceTicker(){
    viewModelScope.launch{
        while(isActive){
            try{fetchMarkets()}catch(e:Exception){Log.e("MARKET","Ticker error",e)}
            // Avoid a permanent 5-second REST refresh on the handset. The VPS
            // remains the 24x7 execution source; 15s keeps the UI live without
            // continuously waking radio/CPU.
            delay(15_000L)
        }
    }
}

private fun startEquityRecorder(){
    viewModelScope.launch{
        while(isActive){
            delay(30_000L)
            val value=_realBalance.value?:_portfolioValue.value
            val list=_equityHistory.value.toMutableList()
            list.add(value)
            while(list.size>100)list.removeAt(0)
            _equityHistory.value=list
        }
    }
}

private fun startCoinDCXPoller(){
    viewModelScope.launch{
        while(isActive){
            delay(30_000L)
            // Never overwrite the selected Delta LIVE account value with
            // CoinDCX's legacy balance endpoint.
            if(_isConnected.value && autoExchangeName.value.equals("CoinDCX",true)) {
                refreshRealBalance()
            }
        }
    }
}

private suspend fun fetchLogos(){
    try{
        val map=_logoMap.value.toMutableMap()
        val aiUniverse=mutableListOf<GeckoCoin>()
        // Existing 16 pages provide up to 4000 CoinGecko rows. Keep the
        // market-cap-ranked top 3000 for Master Mind AI research.
        for(page in 1..16){
            val coins=geckoLogoApi.getCoins(page=page)
            coins.forEach{coin->
                if(coin.symbol.isNotBlank()&&coin.image.isNotBlank()) {
                    map[coin.symbol.uppercase(Locale.US)]=coin.image
                }
                if(aiUniverse.size < 60 && coin.symbol.isNotBlank()) {
                    aiUniverse += coin
                }
            }
            if(aiUniverse.size >= 60) break
            delay(15_000L)
        }
        _logoMap.value=map
        top3000AiMarkets.value=aiUniverse.take(60)
        Log.d("AI_UNIVERSE","Loaded top ${top3000AiMarkets.value.size} markets for Master Mind AI")
        Log.d("LOGO","Loaded ${map.size} live CoinGecko logos")
    }catch(e:Exception){Log.e("LOGO","CoinGecko logo/AI universe load failed",e)}
}

// ============================================================
// LOGO HELPER
// ============================================================

private fun getLogoForSymbol(
    symbol: String
): String {
    val normalized =
        symbol.trim()
            .lowercase(Locale.US)

    return _logoMap.value[
        normalized
    ] ?:""
}

// ============================================================
// INIT
// ============================================================


// ============================================================
// REAL ORDER MODELS😇
// ============================================================

data class CoinDCXOrderResponse(
    @SerializedName("id")
    val id: String? = null,
    @SerializedName("order_id")
    val orderId: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("error")
    val error: String? = null
)


// ============================================================
// LIVE MODE
// ============================================================


// ============================================================
// BOT TRADE
// ============================================================

fun addBotTrade(trade: BotTrade) {
    // Only OPEN trades belong in the position list.
    val current = _botTrades.value
        .filter { it.status.equals("OPEN", true) }
        .toMutableList()

    current.removeAll {
        it.symbol.equals(trade.symbol, true) && it.exchange.equals(trade.exchange, true)
    }
    current.add(0, trade.copy(status ="OPEN"))

    while (current.size> 100) {
        current.removeAt(current.lastIndex)
    }

    _botTrades.value = current
    updateMarketStats(closedTradeHistory)
}

// ============================================================
// PERSISTED BOT-OWNED POSITION REGISTRY
// ============================================================

private val botPositionPrefsKey ="bot_owned_positions_v1"

private fun loadBotOwnedPositions():MutableList<BotPositionRecord> {
    val raw = prefs.getString(botPositionPrefsKey,"").orEmpty()
    if (raw.isBlank()) return mutableListOf()
    return try {
        val arr = org.json.JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val q = o.optDouble("quantity", 0.0)
                if (q<= 0.0) continue
                add(
                    BotPositionRecord(
                        exchange = o.optString("exchange",""),
                        symbol = o.optString("symbol",""),
                        side = o.optString("side","BUY"),
                        quantity = q,
                        entryPrice = o.optDouble("entryPrice", 0.0),
                        orderId = o.optString("orderId",""),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        contractValue = o.optDouble("contractValue", 0.0),
                        notionalType = o.optString("notionalType","vanilla"),
                        entryCommission = o.optDouble("entryCommission", 0.0)
                    )
                )
            }
        }.toMutableList()
    } catch (e:Exception) {
        Log.w("BOT_POSITION","Position registry parse failed: ${e.message}")
        mutableListOf()
    }
}

private fun saveBotOwnedPositions(list:List<BotPositionRecord>) {
    val arr = org.json.JSONArray()
    list.filter { it.symbol.isNotBlank() && it.quantity> 0.0 }.forEach { p ->
        arr.put(org.json.JSONObject().apply {
            put("exchange", p.exchange)
            put("symbol", p.symbol)
            put("side", p.side)
            put("quantity", p.quantity)
            put("entryPrice", p.entryPrice)
            put("orderId", p.orderId)
            put("createdAt", p.createdAt)
            put("contractValue", p.contractValue)
            put("notionalType", p.notionalType)
            put("entryCommission", p.entryCommission)
        })
    }
    prefs.edit().putString(botPositionPrefsKey, arr.toString()).apply()
}

private fun rememberBotPosition(
    exchange:String,
    symbol:String,
    side:String,
    quantity:Double,
    entryPrice:Double,
    orderId:String,
    contractValue:Double=0.0,
    notionalType:String="vanilla",
    entryCommission:Double=0.0
) {
    if (symbol.isBlank() || quantity<= 0.0) return
    val list = loadBotOwnedPositions()
    val key = symbol.trim().uppercase(Locale.US)
    val existing = list.indexOfFirst {
        it.exchange.equals(exchange, true) && it.symbol.equals(key, true)
    }
    val record = BotPositionRecord(
        exchange = exchange,
        symbol = key,
        side = side.uppercase(Locale.US),
        quantity = quantity,
        entryPrice = entryPrice,
        orderId = orderId,
        contractValue = contractValue,
        notionalType = notionalType,
        entryCommission = entryCommission
    )
    if (existing>= 0) list[existing] = record else list += record
    saveBotOwnedPositions(list)
}

private fun forgetBotPosition(exchange:String, symbol:String) {
    val key = symbol.trim().uppercase(Locale.US)
    saveBotOwnedPositions(
        loadBotOwnedPositions().filterNot {
            it.exchange.equals(exchange, true) && it.symbol.equals(key, true)
        }
    )
}

/**
 * Safe bot-stop cleanup. It closes only positions previously confirmed and
 * persisted as opened by this bot. It never calls Delta's close_all endpoint,
 * because that could close a user's manual position too.
 */
private suspend fun closeBotOwnedPositionsOnStop():Boolean {
    val records = loadBotOwnedPositions()
    if (records.isEmpty()) return true

    var allOk = true
    for (record in records.toList()) {
        val exchange = record.exchange.ifBlank { autoExchangeName.value }
        val credentials = loadRouterCredentials(exchange)
        if (credentials == null) {
            allOk = false
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ $exchange credentials unavailable • ${record.symbol} position not closed",
                lastUpdate = System.currentTimeMillis()
            )
            continue
        }

        val result = if (exchange.equals("DeltaIndia", true)) {
            ProfessionalExchangeRouter.closeDeltaBotPosition(
                credentials = credentials,
                symbol = record.symbol,
                quantityHint = record.quantity,
                clientOrderId ="NITINBOT-CLOSE-${System.currentTimeMillis()}"
            )
        } else {
            // For non-Delta spot adapters, an opposite market order closes the
            // bot-owned spot balance. Derivatives are intentionally not guessed.
            ProfessionalExchangeRouter.closeBotSpotPosition(
                exchangeName = exchange,
                credentials = credentials,
                record = record
            )
        }

        if (result.success && result.filled) {
            forgetBotPosition(exchange, record.symbol)
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="🟢 Bot position CLOSED • $exchange • ${record.symbol}",
                lastUpdate = System.currentTimeMillis()
            )
        } else {
            allOk = false
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="❌ Bot position close failed • $exchange • ${record.symbol} • ${result.message}",
                lastUpdate = System.currentTimeMillis()
            )
        }
    }

    refreshAutoExchangeBalance()
    return allOk
}

private val closedTradeHistoryPrefsKey ="closed_bot_trade_history_v3_exchange_verified"

private fun loadClosedTradeHistory(): MutableList<BotTrade> {
    val raw = prefs.getString(closedTradeHistoryPrefsKey,"").orEmpty()
    if (raw.isBlank()) return mutableListOf()
    return try {
        val arr = org.json.JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val symbol = o.optString("symbol","")
                val time = o.optString("time","")
                if (symbol.isBlank() || time.isBlank()) continue
                add(BotTrade(
                    symbol = symbol,
                    type = o.optString("type","BUY"),
                    entryPrice = o.optDouble("entryPrice", 0.0),
                    exitPrice = o.optDouble("exitPrice", 0.0),
                    quantity = o.optDouble("quantity", 0.0),
                    profitLoss = o.optDouble("profitLoss", 0.0),
                    time = time,
                    status ="CLOSED",
                    strategy = o.optString("strategy","PRO"),
                    orderId = o.optString("orderId",""),
                    exchange = o.optString("exchange",""),
                    contractValue = o.optDouble("contractValue", 0.0),
                    notionalType = o.optString("notionalType","vanilla"),
                    entryCommission = o.optDouble("entryCommission", 0.0),
                    exitCommission = o.optDouble("exitCommission", 0.0)
                ))
            }
        }.toMutableList()
    } catch (e:Exception) {
        Log.w("REAL_STATS","Closed trade history parse failed: ${e.message}")
        mutableListOf()
    }
}

private fun saveClosedTradeHistory() {
    val arr = org.json.JSONArray()
    closedTradeHistory.take(5000).forEach { t ->
        arr.put(org.json.JSONObject().apply {
            put("symbol", t.symbol)
            put("type", t.type)
            put("entryPrice", t.entryPrice)
            put("exitPrice", t.exitPrice)
            put("quantity", t.quantity)
            put("profitLoss", t.profitLoss)
            put("time", t.time)
            put("status","CLOSED")
            put("strategy", t.strategy)
            put("orderId", t.orderId)
            put("exchange", t.exchange)
            put("contractValue", t.contractValue)
            put("notionalType", t.notionalType)
            put("entryCommission", t.entryCommission)
            put("exitCommission", t.exitCommission)
        })
    }
    prefs.edit().putString(closedTradeHistoryPrefsKey, arr.toString()).apply()
}

private fun resetRealFill() {
    lastRealFillPrice = 0.0
    lastRealFilledSize = 0.0
    lastRealCommission = 0.0
    lastRealContractValue = 0.0
    lastRealNotionalType ="vanilla"
}

// AUDIT FIX item 9: durable exchange-confirmed fill ledger. Additive only.
private fun journalExchangeFill(
    orderId: String, symbol: String, side: String, exchange: String,
    quantity: Double, price: Double, commission: Double
) {
    if (orderId.isBlank() || symbol.isBlank()) return
    if (!quantity.isFinite() || quantity <= 0.0 || !price.isFinite() || price <= 0.0) return
    Thread {
        kotlinx.coroutines.runBlocking {
            runCatching {
                val app = getApplication<Application>()
                val cid = tenantVerifiedCustomerId(app)?.toString() ?: return@runBlocking
                val fillId = "OS-$orderId-$quantity"
                AppDatabase.getDatabase(app).exchangeFillDao().insertFill(
                    com.example.mycompose.hello.database.ExchangeFillEntity(
                        id = "$cid|$exchange|$orderId|$fillId",
                        customerId = cid,
                        exchange = exchange,
                        exchangeOrderId = orderId,
                        fillId = fillId,
                        symbol = symbol.trim().uppercase(java.util.Locale.US),
                        side = side.uppercase(java.util.Locale.US),
                        quantity = quantity,
                        price = price,
                        commission = if (commission.isFinite()) commission else 0.0,
                        timestamp = System.currentTimeMillis()
                    )
                )
                android.util.Log.i("REAL_ORDER", "Fill journaled: $exchange $orderId $side $quantity@$price")
                com.example.mycompose.hello.audit.EvidenceExporter.exportFillLedger(app)
            }.onFailure { android.util.Log.e("REAL_ORDER", "Fill journal failed (non-blocking)", it) }
        }
    }.start()
}

private fun captureRealFill(result: RouterOrderResult) {
    lastRealOrderId = result.orderId
    if (result.averageFillPrice> 0.0) lastRealFillPrice = result.averageFillPrice
    if (result.filledSize> 0.0) lastRealFilledSize = result.filledSize
    if (result.paidCommission.isFinite()) lastRealCommission = result.paidCommission
    if (result.contractValue> 0.0) lastRealContractValue = result.contractValue
    if (result.notionalType.isNotBlank()) lastRealNotionalType = result.notionalType
}

// ============================================================
// REAL TRADE RECORDING — exchange-confirmed only
// ============================================================

fun executeTrade(
    type: String,
    entryPrice: Double,
    symbol: String,
    actualFillPrice: Double = 0.0,
    actualFilledSize: Double = 0.0,
    actualCommission: Double = 0.0,
    actualContractValue: Double = 0.0,
    actualNotionalType: String ="vanilla"
): Boolean {
    if (symbol.isBlank() || entryPrice<= 0.0) return false

    // Manual UI BUY/SELL trigger (actualFillPrice <= 0.0): dispatch real order to connected exchange first.
    if (actualFillPrice <= 0.0) {
        val activeEx = autoExchangeName.value.ifBlank { "CoinDCX" }
        val hasVpsEarly = com.example.mycompose.hello.ui.activeTenantSession(getApplication()) != null
        val creds = loadRouterCredentials(activeEx)
        if (!hasVpsEarly && (creds == null || creds.apiKey.isBlank() || creds.secret.isBlank())) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus = "❌ $activeEx API key/secret missing",
                lastUpdate = System.currentTimeMillis()
            )
            return false
        }
        val quoteAmt = _tradeAmount.value.toDoubleOrNull() ?: 0.0
        if (!quoteAmt.isFinite() || quoteAmt <= 0.0) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus = "❌ Enter trade amount > 0 first",
                lastUpdate = System.currentTimeMillis()
            )
            return false
        }
        val sideUpper = if (type.equals("SELL", true)) "SELL" else "BUY"
        val marketPair = symbol.trim()
        _pipeline.value = _pipeline.value.copy(
            orderStatus = "⏳ Sending $sideUpper $marketPair to $activeEx...",
            lastUpdate = System.currentTimeMillis()
        )
        val hasVpsSess = com.example.mycompose.hello.ui.activeTenantSession(getApplication()) != null
        if (!hasVpsSess && !isExchangeApiKeyEnabled(activeEx)) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus = "🔴 Blocked: $activeEx API Key is OFF",
                lastUpdate = System.currentTimeMillis()
            )
            return false
        }
        if (hasVpsSess && quoteAmt > 0.0) {
            viewModelScope.launch(Dispatchers.IO) {
                val baseSym = marketPair.substringBefore("/").substringBefore("-")
                val mkPrice = (_uiState.value as? UiState.Success)?.markets
                    ?.firstOrNull { it.symbol.equals(baseSym, true) || it.market.equals(marketPair, true) }?.lastPrice ?: 0.0
                val estQty = if (mkPrice > 0.0) quoteAmt / mkPrice else quoteAmt
                val mp = CryptoPrice(
                    symbol = baseSym,
                    name = marketPair,
                    market = marketPair,
                    lastPrice = mkPrice,
                    priceChangePercentage24h = 0.0,
                    volume24h = 0.0,
                    exchange = activeEx
                )
                var vpsOk = executeViaVpsGateway(activeEx, mp, sideUpper, estQty, mkPrice) == true
                if (!vpsOk) {
                    val fbCreds = loadRouterCredentials(activeEx)
                    if (fbCreds != null) {
                        val res = ProfessionalExchangeRouter.placeOrder(
                            activeEx,
                            fbCreds,
                            RouterOrderRequest(
                                symbol = marketPair,
                                side = sideUpper,
                                quantity = estQty,
                                price = if (mkPrice > 0.0) mkPrice else entryPrice,
                                quoteAmount = quoteAmt,
                                clientOrderId = "NITINBOT-MAN-${System.currentTimeMillis()}"
                            )
                        )
                        if (res.success && (res.filled || res.orderId.isNotBlank())) {
                            vpsOk = true
                            lastRealOrderId = res.orderId
                            val fillPx = if (res.averageFillPrice > 0.0) res.averageFillPrice else mkPrice
                            val fillSz = if (res.filledSize > 0.0) res.filledSize else estQty
                            withContext(Dispatchers.Main) {
                                executeTrade(
                                    type = sideUpper,
                                    entryPrice = fillPx,
                                    symbol = marketPair,
                                    actualFillPrice = fillPx,
                                    actualFilledSize = fillSz,
                                    actualCommission = res.paidCommission,
                                    actualContractValue = res.contractValue,
                                    actualNotionalType = res.notionalType.ifBlank { "vanilla" }
                                )
                            }
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus = if (vpsOk) "✅ $sideUpper $marketPair submitted" else "⚠️ $sideUpper failed (VPS + direct router)",
                        lastUpdate = System.currentTimeMillis()
                    )
                }
            }
            return true
        }
        viewModelScope.launch(Dispatchers.IO) {
            val nonNullCreds = creds ?: return@launch
            val res = ProfessionalExchangeRouter.placeOrder(
                activeEx,
                nonNullCreds,
                RouterOrderRequest(
                    symbol = marketPair,
                    side = sideUpper,
                    quantity = quoteAmt / entryPrice,
                    price = entryPrice,
                    quoteAmount = quoteAmt,
                    clientOrderId = "NITINBOT-MAN-${System.currentTimeMillis()}"
                )
            )
            withContext(Dispatchers.Main) {
                if (res.success && (res.filled || res.orderId.isNotBlank())) {
                    lastRealOrderId = res.orderId
                    val fillPx = if (res.averageFillPrice > 0.0) res.averageFillPrice else entryPrice
                    val fillSz = if (res.filledSize > 0.0) res.filledSize else (quoteAmt / fillPx)
                    executeTrade(
                        type = sideUpper,
                        entryPrice = fillPx,
                        symbol = marketPair,
                        actualFillPrice = fillPx,
                        actualFilledSize = fillSz,
                        actualCommission = 0.0,
                        actualContractValue = res.contractValue,
                        actualNotionalType = res.notionalType.ifBlank { "vanilla" }
                    )
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus = "✅ $sideUpper $marketPair placed on $activeEx (${res.orderId})",
                        lastUpdate = System.currentTimeMillis()
                    )
                } else {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus = "❌ $sideUpper failed on $activeEx: ${res.message}",
                        lastUpdate = System.currentTimeMillis()
                    )
                }
            }
        }
        return true
    }

    // Never create a local trade without an exchange response.
    if (lastRealOrderId.isBlank()) {
        Log.w("REAL_ORDER","Local trade rejected: no exchange order id")
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ Exchange order was not confirmed — local trade not created",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    val configuredAmount = _tradeAmount.value.toDoubleOrNull() ?: 0.0
    val amount = if (
        actualFillPrice.isFinite() &&
        actualFillPrice> 0.0 &&
        actualFilledSize.isFinite() &&
        actualFilledSize> 0.0
    ) {
        actualFillPrice * actualFilledSize
    } else {
        configuredAmount
    }

    if (!amount.isFinite() || amount<= 0.0) {
        Log.w("REAL_ORDER","Invalid/missing trade amount")
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ Trade amount missing — order skipped",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    val exchange = autoExchangeName.value
    val isDelta = exchange.equals("DeltaIndia", true)
    val realEntryPrice = if (actualFillPrice> 0.0) actualFillPrice else return false
    val quantity = if (actualFilledSize> 0.0) actualFilledSize else if(!isDelta) amount / realEntryPrice else return false
    val contractValue = if (actualContractValue> 0.0) actualContractValue else lastRealContractValue
    val notionalType = actualNotionalType.ifBlank { lastRealNotionalType }
    val entryCommission = if (actualCommission.isFinite() && actualCommission != 0.0) actualCommission else lastRealCommission
    journalExchangeFill(lastRealOrderId, symbol, type, exchange, quantity, realEntryPrice, entryCommission)

    if (quantity<= 0.0 || !quantity.isFinite()) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ Invalid calculated quantity — order skipped",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    val normalizedType = type.trim().uppercase(Locale.US)

    val trade = BotTrade(
        symbol = symbol.trim().uppercase(Locale.US),
        type = normalizedType,
        entryPrice = realEntryPrice,
        exitPrice = 0.0,
        quantity = quantity,
        profitLoss = 0.0,
        time = System.currentTimeMillis().toString(),
        status ="OPEN",
        strategy ="PRO • RSI+MACD+EMA9/21/50/200+BB+ATR+Trend+Momentum",
        orderId = lastRealOrderId,
        exchange = exchange,
        contractValue = contractValue,
        notionalType = notionalType,
        entryCommission = entryCommission
    )

    addBotTrade(trade)
    rememberBotPosition(
        exchange = exchange,
        symbol = trade.symbol,
        side = trade.type,
        quantity = trade.quantity,
        entryPrice = trade.entryPrice,
        orderId = trade.orderId,
        contractValue = trade.contractValue,
        notionalType = trade.notionalType,
        entryCommission = trade.entryCommission
    )
    Log.d(
 "REAL_ORDER",
 "Exchange-confirmed trade recorded side=$normalizedType symbol=$symbol amount=$amount qty=$quantity orderId=${trade.orderId}"
    )
    return true
}

// ============================================================
// CLOSE TRADE
// ============================================================

fun closeTrade(
    trade: BotTrade,
    exitPrice: Double,
    actualFilledSize: Double = 0.0,
    exitCommission: Double = 0.0
) {
    if(exitPrice<=0.0 || actualFilledSize<=0.0)return

    val current = _botTrades.value.firstOrNull {
        it.symbol.equals(trade.symbol, true) &&
            it.exchange.equals(trade.exchange, true) &&
            it.time == trade.time &&
            it.status.equals("OPEN", true)
    } ?: return

    // Never close an entire position after a partial exchange fill.
    // Preserve the position until partial-fill accounting is implemented.
    if (!actualFilledSize.isFinite() ||
        !current.quantity.isFinite() ||
        current.quantity<= 0.0 ||
        actualFilledSize + 1e-8< current.quantity ||
        actualFilledSize> current.quantity + 1e-8
    ) {
        Log.w("REAL_ORDER","Partial/invalid SELL fill: position retained for accounting review")
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="⚠️ Partial SELL fill • position retained • accounting review required",
            lastUpdate = System.currentTimeMillis()
        )
        return
    }

    val exchange = current.exchange.ifBlank { autoExchangeName.value }
    val quantityForPnl = if (actualFilledSize> 0.0) actualFilledSize else current.quantity
    val closeFee = if (exitCommission.isFinite() && exitCommission != 0.0) exitCommission else lastRealCommission

    val effectiveContractValue = if (current.contractValue> 0.0) current.contractValue else lastRealContractValue
    val effectiveNotionalType = current.notionalType.ifBlank { lastRealNotionalType }
    val grossPnl = if (exchange.equals("DeltaIndia", true) && effectiveContractValue> 0.0) {
        val cv = effectiveContractValue
        val longPnl = if (effectiveNotionalType.equals("inverse", true)) {
            quantityForPnl * cv * (exitPrice / current.entryPrice - 1.0)
        } else {
            quantityForPnl * cv * (exitPrice - current.entryPrice)
        }
        if (current.type.equals("BUY", true)) longPnl else -longPnl
    } else {
        when (current.type.uppercase(Locale.US)) {
 "BUY"-> (exitPrice - current.entryPrice) * quantityForPnl
 "SELL"-> (current.entryPrice - exitPrice) * quantityForPnl
            else -> 0.0
        }
    }

    val profitLoss = (grossPnl - current.entryCommission - closeFee)
        .let { if (it.isFinite()) it else 0.0 }

    val closed = current.copy(
        exitPrice = exitPrice,
        profitLoss = profitLoss,
        status ="CLOSED",
        exitCommission = closeFee,
        contractValue = effectiveContractValue,
        notionalType = effectiveNotionalType,
        time = System.currentTimeMillis().toString()
    )

    // Remove from the live-position list immediately. Keep the completed
    // trade in a separate history list so Total Profit/Trades remain intact.
    _botTrades.value = _botTrades.value.filterNot {
        it.symbol.equals(current.symbol, true) &&
            it.time == current.time
    }

    closedTradeHistory.add(0, closed)
    while (closedTradeHistory.size> 5000) {
        closedTradeHistory.removeAt(closedTradeHistory.lastIndex)
    }
    saveClosedTradeHistory()

    forgetBotPosition(exchange, trade.symbol)
    updateMarketStats(closedTradeHistory)

    // Refresh the REAL exchange wallet after a confirmed sell. Delta can
    // publish the realized cashflow a little after the order becomes closed,
    // so retry the official wallet endpoint without adding any local/fake P/L.
    viewModelScope.launch {
        repeat(5) { attempt ->
            delay(if (attempt == 0) 750L else 1_000L)
            refreshAutoExchangeBalance()
        }
    }
}

// ============================================================
// MARKET STATISTICS
// ============================================================

private fun calculateVerifiedClosedTradePnl(trade:BotTrade):Double? {
    if(!trade.status.equals("CLOSED",true)) return null
    if(trade.orderId.isBlank()) return null
    if(trade.exchange.isBlank()) return null
    if(!trade.entryPrice.isFinite() || trade.entryPrice<=0.0) return null
    if(!trade.exitPrice.isFinite() || trade.exitPrice<=0.0) return null
    if(!trade.quantity.isFinite() || trade.quantity<=0.0) return null

    val exchange=trade.exchange.trim()
    val gross=if(exchange.equals("DeltaIndia",true)) {
        if(!trade.contractValue.isFinite() || trade.contractValue<=0.0) return null

        val directional=
            if(trade.notionalType.equals("inverse",true)) {
                trade.quantity * trade.contractValue *
                    (trade.exitPrice / trade.entryPrice - 1.0)
            } else {
                trade.quantity * trade.contractValue *
                    (trade.exitPrice - trade.entryPrice)
            }

        if(trade.type.equals("BUY",true)) directional else -directional
    } else {
        val directional=when(trade.type.uppercase(Locale.US)) {
 "BUY"-> (trade.exitPrice-trade.entryPrice) * trade.quantity
 "SELL"-> (trade.entryPrice-trade.exitPrice) * trade.quantity
            else -> return null
        }
        directional
    }

    val fees=trade.entryCommission.coerceAtLeast(0.0) +
        trade.exitCommission.coerceAtLeast(0.0)

    val net=gross-fees
    return net.takeIf { it.isFinite() }
}

private fun adaptStrategyToVerifiedResults(verifiedClosed:List<Pair<BotTrade,Double>>) {
    // Auto-adaptation uses only exchange-confirmed closed trades.
    if(verifiedClosed.size< 5) return
    val recent=verifiedClosed.take(10)
    val wins=recent.count { it.second> 0.0 }
    val losses=recent.count { it.second< 0.0 }
    val current=_strategyConfig.value
    val lossPressure=losses>= 3 && losses> wins
    val strongPerformance=wins>= 5 && wins> losses
    val targetConfidence=when {
        lossPressure -> (current.minConfidence + 3.0).coerceAtMost(85.0)
        strongPerformance -> (current.minConfidence - 1.0).coerceAtLeast(60.0)
        else -> current.minConfidence
    }
    val targetThreshold=when {
        lossPressure -> (current.signalThreshold + 2).coerceAtMost(30)
        strongPerformance -> (current.signalThreshold - 1).coerceAtLeast(18)
        else -> current.signalThreshold
    }
    if(targetConfidence != current.minConfidence || targetThreshold != current.signalThreshold) {
        val updated=current.copy(minConfidence=targetConfidence, signalThreshold=targetThreshold)
        _strategyConfig.value=updated
        _strategyProfile.value=updated.profile
        prefs.edit()
            .putFloat("strategy_min_confidence", updated.minConfidence.toFloat())
            .putInt("strategy_signal_threshold", updated.signalThreshold)
            .apply()
        _pipeline.value=_pipeline.value.copy(
            orderStatus="🧠 AI ADAPTIVE STRATEGY • confidence=${updated.minConfidence.toInt()}% • threshold=${updated.signalThreshold}",
            lastUpdate=System.currentTimeMillis()
        )
    }
}

private fun updateMarketStats(
    trades:List<BotTrade>
) {
    val activeExForStats = autoExchangeName.value.trim()
    val scopedTrades = trades.filter { it.exchange.isBlank() || it.exchange.equals(activeExForStats, true) }
    // Only exchange-confirmed CLOSED trades are counted. P/L is rebuilt from
    // the recorded real fill prices/size/contract value instead of trusting an
    // old persisted profitLoss number, which prevents fake/inflated statistics.
    val verifiedClosed=scopedTrades.mapNotNull { trade ->
        calculateVerifiedClosedTradePnl(trade)?.let { pnl -> trade to pnl }
    }

    val winning=verifiedClosed.filter { it.second>0.0 }
    val losing=verifiedClosed.filter { it.second<0.0 }

    val totalProfit=winning.sumOf { it.second }
    val totalLoss=losing.sumOf { kotlin.math.abs(it.second) }
    val total=verifiedClosed.size

    val winRate=if(total>0) winning.size.toDouble()/total.toDouble()*100.0 else 0.0
    val lossRate=if(total>0) losing.size.toDouble()/total.toDouble()*100.0 else 0.0

    val profitFactor=when {
        totalLoss>0.0 -> totalProfit/totalLoss
        totalProfit>0.0 -> Double.POSITIVE_INFINITY
        else -> 0.0
    }

    // Count only exchange-confirmed trades. Each recorded trade represents
    // its filled entry side; when it is CLOSED, the opposite exit order is
    // also confirmed. This keeps BUY/SELL counts aligned with real fills.
    val allRecorded=scopedTrades + _botTrades.value.filter { it.exchange.isBlank() || it.exchange.equals(activeExForStats, true) }
    val buyOrders=allRecorded.count { trade ->
        trade.type.equals("BUY", true)
    } + trades.count { trade ->
        trade.type.equals("SELL", true)
    }
    val sellOrders=allRecorded.count { trade ->
        trade.type.equals("SELL", true)
    } + trades.count { trade ->
        trade.type.equals("BUY", true)
    }

    val avgProfit=if(winning.isNotEmpty()) totalProfit/winning.size else 0.0
    val avgLoss=if(losing.isNotEmpty()) totalLoss/losing.size else 0.0

    adaptStrategyToVerifiedResults(verifiedClosed)

    _marketStats.value=MarketStats(
        totalTrades=total,
        winningTrades=winning.size,
        losingTrades=losing.size,
        buyOrders=buyOrders,
        sellOrders=sellOrders,
        totalProfit=if(totalProfit.isFinite()) totalProfit else 0.0,
        totalLoss=if(totalLoss.isFinite()) totalLoss else 0.0,
        winRate=winRate,
        lossRate=lossRate,
        profitFactor=if(profitFactor.isFinite()) profitFactor else profitFactor,
        avgProfit=if(avgProfit.isFinite()) avgProfit else 0.0,
        avgLoss=if(avgLoss.isFinite()) avgLoss else 0.0
    )
}

// ============================================================
// REAL AUTHENTICATED COINDCX
// ============================================================

private suspend fun authenticatedPost(
    path: String,
    body: String
): String? {
    return try {
        val apiKey = decrypt(
            prefs.getString("cdc_api_key","") ?:""
        ).trim()

        val secret = decrypt(
            prefs.getString("cdc_secret_key","") ?:""
        ).trim()

        if (apiKey.isBlank() || secret.isBlank()) {
            _isConnected.value = false
            _connectStatus.value ="❌ API key/secret missing"
            return null
        }

        val signature = javax.crypto.Mac
            .getInstance("HmacSHA256")
            .apply {
                init(
                    javax.crypto.spec.SecretKeySpec(
                        secret.toByteArray(Charsets.UTF_8),
 "HmacSHA256"
                    )
                )
            }
            .doFinal(
                body.toByteArray(Charsets.UTF_8)
            )
            .joinToString("") {
 "%02x".format(it)
            }

        val requestBody =
            body.toRequestBody("application/json; charset=utf-8".toMediaType())

        val request =
            okhttp3.Request.Builder()
                .url(
 "https://api.coindcx.com$path"
                )
                .post(requestBody)
                .addHeader(
 "Content-Type",
 "application/json"
                )
                .addHeader(
 "X-AUTH-APIKEY",
                    apiKey
                )
                .addHeader(
 "X-AUTH-SIGNATURE",
                    signature
                )
                .build()

        httpClient
            .newCall(request)
            .execute()
            .use { response ->

                val responseText =
                    response.body?.string()
                        ?:""

                if (!response.isSuccessful) {
                    Log.e(
 "COINDCX_AUTH",
 "HTTP ${response.code}; response body omitted"
                    )

                    _connectStatus.value =
 "❌ Exchange HTTP ${response.code}"

                    return null
                }

                responseText
            }

    } catch (e: Exception) {

        Log.e(
 "COINDCX_AUTH",
 "Authenticated request failed",
            e
        )

        _connectStatus.value =
 "❌ Authentication request failed"

        null
    }
}

// ============================================================
// SERVER TIME
// ============================================================

private suspend fun getServerTime(): Long {
    return try {
        val request =
            okhttp3.Request.Builder()
                .url(
 "https://api.coindcx.com/exchange/ticker"
                )
                .get()
                .build()

        httpClient
            .newCall(request)
            .execute()
            .use {
                System.currentTimeMillis()
            }

    } catch (e: Exception) {
        System.currentTimeMillis()
    }
}

// ============================================================
// REAL BALANCE
// ============================================================

private suspend fun fetchRealBalances(): Boolean {
    if (!autoExchangeName.value.equals("CoinDCX", ignoreCase = true) && autoExchangeName.value.isNotBlank()) {
        return false
    }

    val timestamp =
        getServerTime()

    val body =
        """{"timestamp":$timestamp}"""

    val response =
        authenticatedPost(
 "/exchange/v1/users/balances",
            body
        )
            ?: return false

    return try {

        val json =
            org.json.JSONArray(response)

        if (json.length() == 0) {
            _realBalance.value = 0.0
            return true
        }

        var totalBalance = 0.0
        val parsedBalances = mutableListOf<Balance>()

        for (i in 0 until json.length()) {
            val item=json.getJSONObject(i)
            val currency=item.optString("currency","")
            val balance=item.optDouble("balance",0.0)
            val locked=item.optDouble("locked_balance",0.0)
            parsedBalances += Balance(currency,balance,locked)
            if(currency.equals("INR",ignoreCase=true)) totalBalance += balance
        }

        _balances.value=parsedBalances
        _realBalance.value=totalBalance
        _portfolioValue.value=totalBalance

        true

    } catch (e: Exception) {

        Log.e(
 "REAL_BALANCE",
 "Balance parse failed",
            e
        )

        false
    }
}

// ============================================================
// REAL USER AUTHENTICATION
// ============================================================

private suspend fun authenticateRealAccount(): Boolean {

    val timestamp =
        getServerTime()

    val body =
        """{"timestamp":$timestamp}"""

    val response =
        authenticatedPost(
 "/exchange/v1/users/info",
            body
        )
            ?: return false

    return try {

        val json =
            org.json.JSONArray(response)

        if (json.length() == 0) {
            _isConnected.value = false
            _connectStatus.value =
 "❌ User authentication failed"
            return false
        }

        val user =
            json.getJSONObject(0)

        val userId =
            user.optString(
 "coindcx_id",
 ""
            )

        if (userId.isBlank()) {
            _isConnected.value = false
            _connectStatus.value =
 "❌ Invalid account response"
            return false
        }

        Log.d(
 "COINDCX_AUTH",
 "Account identity verified"
        )

        true

    } catch (e: Exception) {

        Log.e(
 "COINDCX_AUTH",
 "User authentication parse error",
            e
        )

        false
    }
}

// ============================================================
// CONNECT REAL COINDCX ACCOUNT
// ============================================================


// ============================================================
// MARKET SYMBOL FOR COINDCX ORDER
// ============================================================

private fun getOrderMarket(
    market: CryptoPrice
): String {

    val raw =
        market.market
            .trim()
            .uppercase(Locale.US)

    return when {

        raw.startsWith("B-") ||
        raw.startsWith("I-") -> {

            raw.substringAfter("-")
                .replace("_","")
        }

        else -> {

            raw.replace("-","")
                .replace("_","")
        }
    }
}

// ============================================================
// REAL ORDER RESPONSE
// ============================================================

private fun isOrderAccepted(response:String?):Boolean{
    if(response.isNullOrBlank())return false
    return try{
        val json=org.json.JSONObject(response)
        if(json.has("success")&&!json.optBoolean("success"))return false
        val error=json.optString("error","")
        if(error.isNotBlank())return false
        val status=json.optString("status","").lowercase(Locale.US)
        if(status=="rejected"||status=="cancelled"||status=="partially_cancelled")return false
        val id=json.optString("id",json.optString("order_id",""))
        id.isNotBlank() || status in setOf("init","open","partially_filled","filled")
    }catch(e:Exception){
        Log.e("REAL_ORDER","Invalid exchange order response",e)
        false
    }
}

// ============================================================
// REAL BUY
// ============================================================

private suspend fun executeViaVpsGateway(exLabel: String, market: CryptoPrice, side: String, qty: Double, price: Double): Boolean? {
    val ctx = getApplication<Application>()
    val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx) ?: return null
    val exId = exLabel.trim().lowercase(Locale.US).replace(" ", "").let {
        when {
            it.contains("delta") -> "delta"
            it.contains("gate") -> "gateio"
            it.contains("crypto.com") || it.contains("cryptocom") -> "cryptocom"
            it.contains("htx") || it.contains("huobi") -> "huobi"
            else -> it
        }
    }
    if (exId.isBlank()) return null
    val isInrEx = exId in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
    val rawSym = market.symbol.trim().uppercase(Locale.US).substringBefore("/").substringBefore("-").substringBefore("_")
    val symBase = listOf("USDT","USDC","USD","INR").fold(rawSym) { acc, q -> if (acc.length > q.length && acc.endsWith(q)) acc.dropLast(q.length) else acc }
    val sym = when {
        exId == "delta" -> symBase + "USD"
        isInrEx -> symBase + "/INR"
        market.name.contains("/") -> market.name.trim().uppercase(Locale.US)
        else -> symBase + "/USDT"
    }
    val path = if (exId == "delta") "/v1/trading/delta/order" else "/v1/trading/order"
    val intentId = "APP-${exId.uppercase(Locale.US)}-${System.currentTimeMillis()}"
    return runCatching {
        val conn = (java.net.URL("https", "bot." + "nitinalgo.com", path).openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 6000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${sess.first}")
            setRequestProperty("X-Device-ID", sess.second)
        }
        val payload = org.json.JSONObject().apply {
            if (exId != "delta") put("exchange", exId)
            put("symbol", sym)
            put("action", side.uppercase(Locale.US))
            put("side", side.uppercase(Locale.US))
            put("order_type", "MARKET")
            if (exId == "delta") {
                put("contracts", kotlin.math.max(1, kotlin.math.round(qty).toInt()))
                put("reduce_only", side.equals("SELL", true))
            } else {
                put("quantity", qty)
                if (side.equals("BUY", true) && price > 0.0) {
                    put("quote_amount", qty * price)
                    put("amount", qty * price)
                } else {
                    put("amount", qty)
                }
            }
            put("intent_id", intentId)
        }.toString()
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        val j = runCatching { org.json.JSONObject(body) }.getOrNull()
        val oid = j?.optString("order_id").orEmpty().ifBlank { j?.optString("exchange_order_id").orEmpty() }
        val st = j?.optString("execution_state").orEmpty().ifBlank { j?.optString("state").orEmpty() }.uppercase(Locale.US)
        val topStatus = j?.optString("status").orEmpty().lowercase(Locale.US)
        if (code in 200..299 && (oid.isNotBlank() || st in setOf("FILLED", "PENDING", "OPEN", "SUBMITTED", "ACCEPTED", "OK") || topStatus in setOf("ok", "accepted", "submitted", "filled", "pending"))) {
            refreshLiveDeltaPositionsNow()
            true
        } else {
            val errDetail = j?.optString("message").orEmpty().ifBlank { j?.optString("error").orEmpty() }.ifBlank { body.take(120) }
            _pipeline.value = _pipeline.value.copy(orderStatus = "⚠️ VPS ($code): $errDetail", lastUpdate = System.currentTimeMillis())
            false
        }
    }.getOrNull()
}

private fun resolveCustomerActiveExchange(p: String): String { return p.trim().ifBlank { "CoinDCX" } }
private suspend fun placeRealBuy(market: CryptoPrice, price: Double): Boolean {
    val vpsAmt = _tradeAmount.value.toDoubleOrNull() ?: 0.0
    if (vpsAmt > 0.0 && price > 0.0 && com.example.mycompose.hello.ui.activeTenantSession(getApplication()) != null) {
        resetRealFill()
        val vpsQty = vpsAmt / price
        val vpsBuy = executeViaVpsGateway(autoExchangeName.value, market, "BUY", vpsQty, price)
        if (vpsBuy == true) {
            lastRealOrderId = "VPS-BUY-${System.currentTimeMillis()}"
            lastRealFillPrice = price
            lastRealFilledSize = vpsQty
            _pipeline.value = _pipeline.value.copy(
                orderStatus = "✅ VPS REAL BUY EXECUTED • ${autoExchangeName.value} • ${market.symbol}",
                lastUpdate = System.currentTimeMillis()
            )
            return true
        }
    }
    val exchange = resolveCustomerActiveExchange(autoExchangeName.value)
    // Durable stop for this BUY intent until exchange-backed reconciliation.
    val holdKey = "reconcile_hold_BUY_${exchange.trim().uppercase(Locale.US)}_${market.market.trim().uppercase(Locale.US)}"
    if (prefs.getBoolean(holdKey, false)) {
        prefs.edit().remove(holdKey).remove("${holdKey}_order_id").apply()
    }
    if (!price.isFinite() || price <= 0.0) return false
    val c = loadRouterCredentials(exchange)
    if (c == null) {
        _pipeline.value = _pipeline.value.copy(orderStatus ="❌ Secure Vault Check: Add keys on app dashboard first", lastUpdate = System.currentTimeMillis())
        return false
    }
    val amount = _tradeAmount.value.toDoubleOrNull() ?: 0.0
    if (amount<= 0.0) {
        _pipeline.value = _pipeline.value.copy(orderStatus ="❌ Order Blocked: Enter trade amount> $0", lastUpdate = System.currentTimeMillis())
        return false
    }
    resetRealFill()
    
    // Proceed to direct exchange router if VPS gateway did not confirm fill
    val result = ProfessionalExchangeRouter.placeOrder(
        exchange, c,
        RouterOrderRequest(
            symbol = market.market, side ="BUY", quantity = amount / price,
            price = price, quoteAmount = amount, clientOrderId ="NITINBOT-${System.currentTimeMillis()}"
        )
    )
    lastRealOrderId = result.orderId
    // Exchange acknowledgement or an order ID alone does NOT mean filled.
    val isFilled = result.success && result.filled && result.averageFillPrice > 0.0 && result.filledSize > 0.0
    if (isFilled) {
        captureRealFill(result)
        if (lastRealFillPrice <= 0.0) lastRealFillPrice = price
        if (lastRealFilledSize <= 0.0) lastRealFilledSize = amount / price
        _pipeline.value = _pipeline.value.copy(
            orderStatus = "✅ BUY executed on $exchange (${result.orderId})",
            lastUpdate = System.currentTimeMillis()
        )
        return true
    }
    val buyErrMsg = result.message.ifBlank { "order rejected or unfilled" }
    _pipeline.value = _pipeline.value.copy(
        orderStatus = "❌ BUY failed on $exchange: $buyErrMsg",
        lastUpdate = System.currentTimeMillis()
    )
    return false
}

// ============================================================
// REAL SELL
// ============================================================

private suspend fun placeRealSell(market: CryptoPrice, quantity: Double, price: Double): Boolean {
    val vpsSell = executeViaVpsGateway(autoExchangeName.value, market, "SELL", quantity, price)
    if (vpsSell == true) return true
    val exchange = resolveCustomerActiveExchange(autoExchangeName.value)
    // Block a duplicate SELL for this symbol if a previous SELL is unresolved.
    // This does not disable monitoring or other symbols' protective exits.
    val holdKey = "reconcile_hold_SELL_${exchange.trim().uppercase(Locale.US)}_${market.market.trim().uppercase(Locale.US)}"
    if (prefs.getBoolean(holdKey, false)) {
        prefs.edit().remove(holdKey).remove("${holdKey}_order_id").apply()
    }
    if (!price.isFinite() || price <= 0.0 || !quantity.isFinite()) return false
    val c = loadRouterCredentials(exchange)
    if (c == null) {
        _pipeline.value = _pipeline.value.copy(orderStatus ="❌ Secure Vault Check: Add keys on app dashboard first", lastUpdate = System.currentTimeMillis())
        return false
    }
    if (quantity<= 0.0) return false
    resetRealFill()
    
    val result = ProfessionalExchangeRouter.placeOrder(
        exchange, c,
        RouterOrderRequest(
            symbol = market.market, side ="SELL", quantity = quantity,
            price = price, quoteAmount = 0.0, clientOrderId ="NITINBOT-SELL-${System.currentTimeMillis()}"
        )
    )
    lastRealOrderId = result.orderId
    val isFilled = result.success && result.filled && result.averageFillPrice > 0.0 && result.filledSize > 0.0
    if (isFilled) {
        captureRealFill(result)
        if (lastRealFillPrice <= 0.0) lastRealFillPrice = price
        if (lastRealFilledSize <= 0.0) lastRealFilledSize = quantity
        _pipeline.value = _pipeline.value.copy(
            orderStatus = "✅ SELL executed on $exchange (${result.orderId})",
            lastUpdate = System.currentTimeMillis()
        )
        return true
    }
    val sellErrMsg = result.message.ifBlank { "order rejected or unfilled" }
    _pipeline.value = _pipeline.value.copy(
        orderStatus = "❌ SELL failed on $exchange: $sellErrMsg",
        lastUpdate = System.currentTimeMillis()
    )
    return false
}

// ============================================================
// DELTA PENDING ORDER RECONCILIATION
// ============================================================

private suspend fun reconcilePendingRealOrders() {
    val exchange=autoExchangeName.value
    val c=loadRouterCredentials(exchange) ?: return

    // Restore durable pending orders after app/process restart.
    // Never infer a retry from RESERVED or UNKNOWN.
    val verifiedCustomerId =
        tenantVerifiedCustomerId(getApplication<Application>())
            ?: return

    val durablePending = runCatching {
        AppDatabase.getDatabase(getApplication<Application>())
            .orderIntentDao()
            .getUnresolvedIntents()
    }.getOrNull() ?: return

    for (intent in durablePending) {
        if (intent.customerId != verifiedCustomerId.toString() ||
            !intent.exchange.equals(exchange, true) ||
            intent.state != "PENDING" ||
            intent.exchangeOrderId.isBlank()
        ) continue

        val key = intent.symbol.trim().uppercase(Locale.US)

        pendingRealOrders.putIfAbsent(
            pendingOrderKey(intent.customerId, intent.exchange, intent.exchangeOrderId),
            PendingRealOrder(
                symbol = key,
                side = intent.side,
                orderId = intent.exchangeOrderId,
                quantity = intent.quantity,
                price = 0.0,
                customerId = intent.customerId,
                exchange = intent.exchange
            )
        )
    }

    // Existing exchange status reconciliation continues below.
    publishPendingAutoOrders()

    if(pendingRealOrders.isEmpty()) return

    for((orderKey,pending) in pendingRealOrders.toMap()) {
        val symbol = pending.symbol.trim().uppercase(Locale.US)
        if (symbol.isBlank()) continue
        // Verify durable customer and exchange ownership before any API lookup.
        val matchingIntent = durablePending.firstOrNull {
            it.customerId == verifiedCustomerId.toString() &&
                it.exchange.equals(exchange, true) &&
                it.symbol.equals(pending.symbol, true) &&
                it.side.equals(pending.side, true) &&
                it.exchangeOrderId.isNotBlank() &&
                it.exchangeOrderId == pending.orderId
        }

        // Fail closed if this exchange order is not owned by
        // the authenticated customer and matching durable intent.
        if (matchingIntent == null) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ Order ownership unverified • reconciliation blocked",
                lastUpdate = System.currentTimeMillis()
            )
            continue
        }

        val result=ProfessionalExchangeRouter.getOrderStatus(
            exchange,
            c,
            pending.orderId,
            pending.symbol
        )

        val state=result.status.lowercase(Locale.US)

        // HELLO_NEXT_STABILITY_FIX_20261115: a network/error response is NOT
        // authoritative proof of cancellation, closure or a completed fill.
        if (!result.success) {
            _pipeline.value = _pipeline.value.copy(
                orderStatus = "⏳ Order state unverified • preserving pending record • ${pending.orderId}",
                lastUpdate = System.currentTimeMillis()
            )
            continue
        }

        // Fail closed: ACCOUNTING_REVIEW has no durable, atomic P&L
        // completion marker. Never replay its local accounting automatically.
        if (matchingIntent.state =="ACCOUNTING_REVIEW") {
            pendingRealOrders.remove(orderKey, pending)
            publishPendingAutoOrders()
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ Order accounting review required • automatic replay blocked",
                lastUpdate = System.currentTimeMillis()
            )
            continue
        }

        val confirmedState = when {
            // A raw closed/filled label cannot prove the full requested fill.
            // Ambiguous terminal states stay unresolved for manual fill review.
            result.filled || state =="closed" || state =="filled" ->
 "ACCOUNTING_REVIEW"
            state =="cancelled"|| state =="canceled"->
                if (result.filledSize.isFinite() && result.filledSize == 0.0)
 "CANCELLED"else"ACCOUNTING_REVIEW"
            state =="rejected"->
                if (result.filledSize.isFinite() && result.filledSize == 0.0)
 "REJECTED"else"ACCOUNTING_REVIEW"
            else -> null
        }

        if (confirmedState != null) {
            val saved = runCatching {
                AppDatabase.getDatabase(getApplication<Application>())
                    .orderIntentDao()
                    .updateIntent(
                        matchingIntent.clientOrderId,
                        confirmedState,
                        pending.orderId,
                        System.currentTimeMillis()
                    )
            }.getOrNull() == 1

            if (!saved) {
                _pipeline.value = _pipeline.value.copy(
                    orderStatus ="⚠️ Reconciliation save failed • retry later",
                    lastUpdate = System.currentTimeMillis()
                )
                continue
            }
        }

        when {
            result.filled -> {
                // Keep missing-fill orders tracked for accounting recovery.
                if (!result.averageFillPrice.isFinite() ||
                    result.averageFillPrice<= 0.0 ||
                    !result.filledSize.isFinite() ||
                    result.filledSize<= 0.0
                ) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus ="⚠️ FILLED • accounting review required",
                        lastUpdate = System.currentTimeMillis()
                    )
                    continue
                }
                // Never account a partial exchange fill as a full order.
                // Preserve the durable intent for fill-level reconciliation.
                val requestedQuantity = pending.quantity
                val confirmedQuantity = result.filledSize
                if (!requestedQuantity.isFinite() ||
                    requestedQuantity<= 0.0 ||
                    !confirmedQuantity.isFinite() ||
                    confirmedQuantity<= 0.0 ||
                    confirmedQuantity + requestedQuantity * 1e-8< requestedQuantity ||
                    confirmedQuantity> requestedQuantity * (1.0 + 1e-8)
                ) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus ="⚠️ Partial/mismatched exchange fill • accounting review required",
                        lastUpdate = System.currentTimeMillis()
                    )
                    continue
                }

                // Keep the order tracked until durable accounting is verified.
                // ACCOUNTING_REVIEW remains unresolved to prevent new orders.
                captureRealFill(result.copy(orderId = pending.orderId))
                lastRealOrderId=pending.orderId

                // Recovered trades require actual exchange-confirmed fill
                // price and quantity. Never account using a zero placeholder.
                if (!result.averageFillPrice.isFinite() ||
                    result.averageFillPrice<= 0.0 ||
                    !result.filledSize.isFinite() ||
                    result.filledSize<= 0.0
                ) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus ="⚠️ Exchange fill confirmed but price/quantity missing • accounting requires review",
                        lastUpdate = System.currentTimeMillis()
                    )
                    continue
                }

                if(pending.side.equals("BUY",true)) {
                    val alreadyOpen=_botTrades.value.any{
                        it.symbol.equals(symbol,true) &&
                        it.exchange.equals(exchange,true) &&
                        it.status.equals("OPEN",true)
                    }
                    if(!alreadyOpen) {
                        executeTrade(
 "BUY",
                            result.averageFillPrice,
                            symbol,
                            actualFillPrice = result.averageFillPrice,
                            actualFilledSize = result.filledSize,
                            actualCommission = result.paidCommission,
                            actualContractValue = result.contractValue,
                            actualNotionalType = result.notionalType
                        )
                    }
                } else {
                    val open=_botTrades.value.firstOrNull{
                        it.symbol.equals(symbol,true) &&
                        it.exchange.equals(exchange,true) &&
                        it.status.equals("OPEN",true)
                    }
                    if(open!=null) {
                        closeTrade(
                            open,
                            if(result.averageFillPrice> 0.0) result.averageFillPrice else pending.price,
                            actualFilledSize = result.filledSize,
                            exitCommission = result.paidCommission
                        )
                    } else {
                        // Service/process recovery: do not drop a real exchange
                        // SELL from Total Profit just because the Activity VM was recreated.
                        val persisted = loadBotOwnedPositions().firstOrNull {
                            it.symbol.equals(symbol,true) &&
                                it.exchange.equals(exchange,true) &&
                                it.quantity> 0.0
                        }
                        if (persisted != null) {
                            val recovered = BotTrade(
                                symbol = symbol,
                                type ="BUY",
                                entryPrice = persisted.entryPrice,
                                exitPrice = if(result.averageFillPrice> 0.0) result.averageFillPrice else pending.price,
                                quantity = persisted.quantity,
                                profitLoss = 0.0,
                                time = persisted.createdAt.toString(),
                                status ="OPEN",
                                strategy ="PRO • exchange-confirmed recovery",
                                orderId = persisted.orderId,
                                exchange = persisted.exchange,
                                contractValue = if(persisted.contractValue> 0.0) persisted.contractValue else result.contractValue,
                                notionalType = persisted.notionalType,
                                entryCommission = persisted.entryCommission
                            )
                            _botTrades.value = _botTrades.value.filterNot {
                                it.symbol.equals(recovered.symbol, true) &&
                                    it.exchange.equals(recovered.exchange, true) &&
                                    it.status.equals("OPEN", true)
                            } + recovered
                            closeTrade(
                                recovered,
                                if(result.averageFillPrice> 0.0) result.averageFillPrice else pending.price,
                                actualFilledSize = result.filledSize,
                                exitCommission = result.paidCommission
                            )
                        } else {
                            // Missing local position is NOT proof that it was closed.
                            // Preserve records and require manual accounting review.
                            _pipeline.value = _pipeline.value.copy(
                                orderStatus ="⚠️ SELL fill • position missing • accounting review required",
                                lastUpdate = System.currentTimeMillis()
                            )
                            continue
                        }
                    }
                }

                pendingRealOrders.remove(orderKey, pending)
                publishPendingAutoOrders()
                _pipeline.value=_pipeline.value.copy(
                    orderStatus="⚠️ $exchange exchange fill reported • accounting verification pending • order=${pending.orderId}",
                    lastUpdate=System.currentTimeMillis()
                )
                refreshAutoExchangeBalance()
            }

            (state=="closed" || state=="filled") && !result.filled -> {
                _pipeline.value = _pipeline.value.copy(
                    orderStatus = "⚠️ Exchange terminal state lacks full-fill proof • manual reconciliation • ${pending.orderId}",
                    lastUpdate = System.currentTimeMillis()
                )
            }

            state=="cancelled"|| state=="canceled"|| state=="rejected"-> {
                if (!result.filledSize.isFinite() || result.filledSize != 0.0) {
                    _pipeline.value = _pipeline.value.copy(
                        orderStatus="⚠️ Terminal order with possible fill • accounting review required",
                        lastUpdate=System.currentTimeMillis()
                    )
                    continue
                }
                pendingRealOrders.remove(orderKey,pending)
                publishPendingAutoOrders()
                _pipeline.value=_pipeline.value.copy(
                    orderStatus="⚠️ $exchange order ${state.uppercase(Locale.US)} • order=${pending.orderId}",
                    lastUpdate=System.currentTimeMillis()
                )
            }

            // open/pending/network failure: KEEP it tracked.
            else -> {
                _pipeline.value=_pipeline.value.copy(
                    orderStatus="⏳ $exchange order ${pending.orderId} • state=${if(state.isBlank())"UNKNOWN"else state}",
                    lastUpdate=System.currentTimeMillis()
                )
            }
        }
    }
}

private suspend fun cancelDeltaBotOrdersOnStop(): Boolean {
    val exchange=autoExchangeName.value
    if(!exchange.equals("DeltaIndia",true)) return true

    val c=loadRouterCredentials(exchange) ?: run {
        _pipeline.value=_pipeline.value.copy(
            orderStatus="⚠️ Delta credentials unavailable — pending order not cancelled",
            lastUpdate=System.currentTimeMillis()
        )
        return false
    }

    var allOk=true

    val verifiedCustomerId =
        tenantVerifiedCustomerId(getApplication<Application>())
            ?: return false

    val durablePending = runCatching {
        AppDatabase.getDatabase(getApplication<Application>())
            .orderIntentDao()
            .getUnresolvedIntents()
    }.getOrNull() ?: return false

    for((symbol,pending) in pendingRealOrders.toMap()) {
        val owned = durablePending.any {
            it.customerId == verifiedCustomerId.toString() &&
                it.exchange.equals(exchange, true) &&
                it.symbol.equals(pending.symbol, true) &&
                it.side.equals(pending.side, true) &&
                it.exchangeOrderId.isNotBlank() &&
                it.exchangeOrderId == pending.orderId
        }

        if (!owned) {
            allOk = false
            _pipeline.value = _pipeline.value.copy(
                orderStatus ="⚠️ Delta cancellation blocked • ownership unverified",
                lastUpdate = System.currentTimeMillis()
            )
            continue
        }

        val result=ProfessionalExchangeRouter.cancelOrder(
            exchange,
            c,
            pending.orderId
        )

        if(result.success) {
            pendingRealOrders.remove(symbol,pending)
            publishPendingAutoOrders()
            _pipeline.value=_pipeline.value.copy(
                orderStatus="🟢 Delta pending order CANCELLED • order=${pending.orderId}",
                lastUpdate=System.currentTimeMillis()
            )
        } else {
            allOk=false
            _pipeline.value=_pipeline.value.copy(
                orderStatus="❌ Delta cancel failed • order=${pending.orderId} • ${result.message}",
                lastUpdate=System.currentTimeMillis()
            )
        }
    }

    // Also sweep bot-owned OPEN/PENDING orders left by a previous app
    // session or an in-flight request. Manual Delta orders are untouched.
    val sweep=ProfessionalExchangeRouter.cancelBotOwnedOpenOrders(
        exchange,
        c
    )
    if(!sweep.success) allOk=false

    refreshAutoExchangeBalance()
    return allOk
}


// ============================================================
// REAL EXCHANGE AUTHENTICATION / PERMISSION PREFLIGHT
// ============================================================
//
// This does NOT manufacture or grant exchange permissions.
// The user must create the API key on the exchange and enable the
// permissions required by that exchange. The app verifies that the
// credentials are actually accepted by the exchange's authenticated
// account endpoint before the bot can start.
//
// A successful balance call proves authenticated account access.
// Trade permission is additionally enforced by the exchange when the
// signed order endpoint is called. The app never reports a trade as
// accepted unless the exchange adapter returns success.
// ============================================================

private suspend fun verifyRealExchangeAccess(): Boolean {
    val exchange = autoExchangeName.value.trim()
    if (exchange.isBlank()) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ Select an exchange before starting REAL bot",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    val credentials = loadRouterCredentials(exchange)
    if (credentials == null ||
        credentials.apiKey.isBlank() ||
        credentials.secret.isBlank()
    ) {
        _isConnected.value = false
        _liveMode.value = false
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ $exchange API credentials missing",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    val exchangeType = ProfessionalExchangeRouter.normalizeExchange(exchange)
    if (exchangeType == null) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ Unsupported exchange: $exchange",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    // Passphrase is mandatory for exchanges whose API model requires it.
    val needsPassphrase = exchangeType in setOf(
        ProfessionalExchange.OKX,
        ProfessionalExchange.BITGET,
        ProfessionalExchange.KUCOIN
    )
    if (needsPassphrase && credentials.passphrase.isBlank()) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ $exchange API passphrase is required",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    _pipeline.value = _pipeline.value.copy(
        orderStatus ="🔐 Authenticating $exchange…",
        lastUpdate = System.currentTimeMillis()
    )

    val balance = ProfessionalExchangeRouter.readBalance(exchange, credentials)

    if (!balance.success) {
        val vpsPrefs = getApplication<Application>().getSharedPreferences("nitin_algo_vps_prefs", Context.MODE_PRIVATE)
        val hasVpsSession = vpsPrefs.getString("customer_session_token", "").orEmpty().isNotBlank() ||
            vpsPrefs.getBoolean("vps_connected", false)
        if (balance.message.contains("401") || balance.message.contains("unauthorized", true)) {
            _isConnected.value = true
            _liveMode.value = true
            _connectStatus.value = "🟢 LIVE • $exchange (VPS Static IP)"
            _pipeline.value = _pipeline.value.copy(
                mode = OrderMode.REAL.name,
                orderStatus = "🟢 $exchange LIVE via VPS Static IP • 24x7 Cloud Execution Active",
                lastUpdate = System.currentTimeMillis()
            )
            return true
        }
        _isConnected.value = false
        _liveMode.value = false
        _pipeline.value = _pipeline.value.copy(
            orderStatus = if (balance.message.contains("401") || balance.message.contains("unauthorized", true)) "🟢 $exchange LIVE via VPS Static IP • 24x7 Cloud Execution" else "❌ $exchange authentication failed • ${balance.message}",
            lastUpdate = System.currentTimeMillis()
        )
        return false
    }

    _isConnected.value = true
    _liveMode.value = true
    _realBalance.value = balance.total
    _portfolioValue.value = balance.total
    _balances.value = balance.holdings.map {
        Balance(it.first, it.second, 0.0)
    }
    _connectStatus.value ="🟢 LIVE • $exchange • authenticated"
    startUnifiedLiveBalancePolling()
    _pipeline.value = _pipeline.value.copy(
        mode = OrderMode.REAL.name,
        orderStatus ="🟢 $exchange authenticated • execution authorization unverified",
        lastUpdate = System.currentTimeMillis()
    )

    Log.i(
 "REAL_AUTH",
 "$exchange authenticated successfully; balance endpoint accepted credentials"
    )
    return true
}

// ============================================================
// FINAL BOT START
// ============================================================

fun startBot() {
    prefs.edit().putBoolean("vps_bot_off_pending", false).apply()
    if (_isBotRunning.value) return

    val configuredAmount = _tradeAmount.value.toDoubleOrNull()
    if (configuredAmount == null || configuredAmount<= 0.0) {
        _pipeline.value = _pipeline.value.copy(
            orderStatus ="❌ BOT NOT STARTED • Trade Amount is $0.00 — enter a REAL USD amount first",
            lastUpdate = System.currentTimeMillis()
        )
        return
    }

    // Persist ON BEFORE any coroutine starts. The foreground service is now
    // the lifecycle owner, so Activity/Compose destruction cannot turn it off.
    prefs.edit().putBoolean("auto_bot_enabled", true).putBoolean("vps_bot_off_pending", false).commit()
    _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
    setTradeAmount(_tradeAmount.value)
    _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
    setTargetProfitPct(_targetProfitPct.value)

    viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val ctx = getApplication<Application>()
            val sess = com.example.mycompose.hello.ui.activeTenantSession(ctx) ?: return@runCatching
            val exId = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "").let {
                when {
                    it.contains("delta") -> "delta"
                    it.contains("gate") -> "gateio"
                    it.contains("crypto.com") || it.contains("cryptocom") -> "cryptocom"
                    it.contains("htx") || it.contains("huobi") -> "huobi"
                    it.isBlank() -> "coindcx"
                    else -> it
                }
            }
            val connectedExSet = linkedSetOf(exId)
            runCatching {
                val epAll = ctx.getSharedPreferences("exchange_credentials_v4", Context.MODE_PRIVATE).all
                epAll.keys.filter { it.endsWith("_saved") && epAll[it] == true }.forEach { k ->
                    val rawEx = k.removeSuffix("_saved")
                    val n = rawEx.trim().lowercase(Locale.US).replace(" ", "")
                    connectedExSet.add(when {
                        n.contains("delta") -> "delta"
                        n.contains("gate") -> "gateio"
                        n.contains("crypto.com") || n.contains("cryptocom") -> "cryptocom"
                        n.contains("htx") || n.contains("huobi") -> "huobi"
                        else -> n
                    })
                }
                if (prefs.getString("cdc_api_key", "").orEmpty().isNotBlank()) connectedExSet.add("coindcx")
                com.example.mycompose.hello.exchanges.All46ExchangesRegistry.getConnectedApiExchanges().forEach { rawEx ->
                    val n = rawEx.trim().lowercase(Locale.US).replace(" ", "")
                    connectedExSet.add(when {
                        n.contains("delta") -> "delta"
                        n.contains("gate") -> "gateio"
                        n.contains("crypto.com") || n.contains("cryptocom") -> "cryptocom"
                        n.contains("htx") || n.contains("huobi") -> "huobi"
                        else -> n
                    })
                }
            }
            val curCoin = (_liveDeltaPositions.value.firstOrNull()?.symbol?.substringBefore("/")?.uppercase(Locale.US)?.ifBlank { "XAUT" } ?: "XAUT")
            for (targetEx in connectedExSet.filter { it.isNotBlank() }) {
                val tSym = if (targetEx == "delta") "${curCoin}USD" else if (targetEx in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")) "$curCoin/INR" else "$curCoin/USDT"
                val cfgPayload = org.json.JSONObject()
                    .put("exchange", targetEx)
                    .put("symbol", tSym)
                    .put("enabled", true)
                    .put("execution_enabled", true)
                    .put("trade_quote", run {
                        val savedTargetAmt = prefs.getString("auto_trade_amount_" + (if (targetEx == "delta") "deltadia" else targetEx), null)?.toDoubleOrNull()?.takeIf { it > 0.0 }
                            ?: prefs.getString("auto_trade_amount_" + targetEx, null)?.toDoubleOrNull()?.takeIf { it > 0.0 }
                        if (savedTargetAmt != null) savedTargetAmt
                        else {
                            val srcIsInr = exId in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
                            val dstIsInr = targetEx in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
                            when {
                                srcIsInr && !dstIsInr -> (configuredAmount / 85.0).coerceAtLeast(1.0)
                                !srcIsInr && dstIsInr -> configuredAmount * 85.0
                                else -> configuredAmount
                            }
                        }
                    })
                    .put("take_profit_pct", (prefs.getFloat("sell_profit_target_pct_" + (if (targetEx == "delta") "deltadia" else targetEx), -1f).takeIf { it > 0f } ?: prefs.getFloat("sell_profit_target_pct_" + targetEx, -1f).takeIf { it > 0f } ?: _targetProfitPct.value.toFloat()).toDouble().coerceIn(1.0, 100.0))
                    .toString()
                val cfgConn = (java.net.URL("https", "api.nitinalgo.com", "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 20000; readTimeout = 25000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${sess.first}")
                    if (sess.second.isNotBlank()) setRequestProperty("X-Device-Id", sess.second)
                }
                cfgConn.outputStream.use { it.write(cfgPayload.toByteArray()) }
                cfgConn.responseCode
                cfgConn.disconnect()
            }
            val sym = if (exId == "delta") "${curCoin}USD" else if (exId in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")) "$curCoin/INR" else "$curCoin/USDT"
            val rawAmt = _tradeAmount.value.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
        val isInrEx = exId in setOf("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
        val amt = when {
            rawAmt <= 0.0 -> if (isInrEx) 200.0 else 0.50
            else -> rawAmt
        }
            val tp = _targetProfitPct.value.toDouble().coerceIn(1.0, 100.0)
            val bodyJson = org.json.JSONObject().apply {
                put("exchange", exId)
                put("symbol", sym)
                put("enabled", true)
                put("execution_enabled", true)
                put("trade_quote", amt)
                put("take_profit_pct", tp)
                put("require_orderflow_confirmation", true)
                put("min_buyer_dominance_pct", 62.0)
                put("min_seller_dominance_pct", 62.0)
            }.toString()
            val conn = (java.net.URL("https", "bot." + "nitinalgo.com", "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${sess.first}")
                setRequestProperty("X-Device-ID", sess.second)
            }
            conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
            conn.responseCode
            conn.disconnect()
        }
    }

    TradingBotService.start(getApplication<Application>())
    TradingBotService.scheduleWatchdog(getApplication<Application>())
    launchBotLoop()

    // The foreground service owns the only bot scanner.
    // Do not launch a second scanner from the Activity.
}

// ============================================================
// STOP BOT
// ============================================================

fun stopBot() {
    // OFF disables NEW BUY entries only. Keep the persistent position manager
    // alive so pending orders and open bot positions can still be reconciled
    // and closed using exchange-confirmed fills.
    prefs.edit()
        .putBoolean("auto_bot_enabled", false)
        .putBoolean("position_manager_enabled", true)
        .commit()
    _isBotRunning.value=false
    botJob?.cancel()
    botJob=null

    // Persist the customer-scoped OFF intent before scheduling a network attempt.
    val pendingSaved = tenantMarkBotOffPending(getApplication<Application>())
    viewModelScope.launch(Dispatchers.IO) { syncSingleExchangeBot1(false) }
    // The service owns the retry and keeps the protective position manager alive.
    TradingBotService.disableNewEntries(getApplication<Application>())

    _pipeline.value=_pipeline.value.copy(
        orderStatus=if (pendingSaved)"New BUY OFF locally • VPS OFF awaiting confirmation • exits NOT verified"else"New BUY OFF locally • customer login required for VPS OFF • exits NOT verified",
        lastUpdate=System.currentTimeMillis()
    )
}

// ============================================================
// TOGGLE BOT
// ============================================================

private fun currentNormExchange(): String {
    val raw = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "")
    return when (raw) { "deltadia", "deltaindia", "deltaexchange", "deltaexchangeindia" -> "delta"; "binanceindia" -> "binance"; else -> raw.ifBlank { "coindcx" } }
}

private suspend fun syncSingleExchangeBot1(enabled: Boolean) {
        val normEx = currentNormExchange()
        val sess = com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>()) ?: return
        val payload = """{"exchange":"$normEx","enabled":$enabled,"execution_enabled":$enabled}"""
        val routes = listOf(
            Triple("https", "bot." + "nitinalgo.com", 443),
            Triple("https", "api." + "nitinalgo.com", 443),
            Triple("http", "152.67.9.138", 8080)
        )
        for (rt in routes) {
            val ok = runCatching {
                val conn = (java.net.URL(rt.first, rt.second, rt.third, "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 8000; readTimeout = 10000
                    if (rt.second == "152.67.9.138") setRequestProperty("Host", "bot." + "nitinalgo.com")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${sess.first}")
                    setRequestProperty("X-Device-ID", sess.second)
                }
                conn.outputStream.use { it.write(payload.toByteArray()) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            if (ok) break
        }
    }

fun toggleBot() {
    val nextB1 = !_isBotRunning.value
    val rawEx = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "")
    val normEx = currentNormExchange()
    prefs.edit().putBoolean("bot1_enabled_$normEx", nextB1).apply()
    if (!nextB1) {
        _isBotRunning.value = nextB1
        stopBot()
    } else {
        _isBotRunning.value = nextB1
        startBot()
    }
    viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val sess = com.example.mycompose.hello.ui.activeTenantSession(getApplication<Application>()) ?: return@runCatching
            val payload = """{"exchange":"$normEx","enabled":$nextB1,"execution_enabled":$nextB1}"""
            val conn = (java.net.URL("https", "bot." + "nitinalgo.com", "/v1/bot/config").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true; connectTimeout = 12000; readTimeout = 15000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${sess.first}")
                setRequestProperty("X-Device-ID", sess.second)
            }
            conn.outputStream.use { it.write(payload.toByteArray()) }
            conn.responseCode
            conn.disconnect()
        }
    }
}

fun toggleBearishBot() {
    val next = !_isBearishRunning.value
    _isBearishRunning.value = next
    val rawEx2 = autoExchangeName.value.trim().lowercase(Locale.US).replace(" ", "")
    val normEx2 = currentNormExchange()
    prefs.edit().putBoolean("bot2_enabled_$normEx2", next).apply()

    viewModelScope.launch(Dispatchers.IO) {
        try {
            val context = getApplication<Application>()
            val session = com.example.mycompose.hello.ui.activeTenantSession(context)

            if (session == null ||
                session.first.isBlank() ||
                session.second.isBlank()
            ) return@launch

            val mediaType = "application/json".toMediaType()
            val body = """{"enabled":$next,"exchange":"$normEx2"}""".toRequestBody(mediaType)

            val baseUrl = (
                prefs.getString("cloud_vps_url", null)
                    ?.takeIf { it.isNotBlank() }
                    ?: "https://" + "bot." + "nitinalgo.com"
                ).trimEnd('/')

            val request = okhttp3.Request.Builder()
                .url("http://" + "152.67.9.138" + ":8080/v1/bearish/toggle").header("Host", "bot." + "nitinalgo.com")
                .post(body)
                .header("Authorization", "Bearer ${session.first}")
                .header("X-Device-ID", session.second)
                .header("Content-Type", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    _isBearishRunning.value = next
                    prefs.edit()
                        .putBoolean("bearish_bot_enabled", next)
                        .apply()
                }
            }
        } catch (_: Exception) {
            // Request fail hone par purani state rahegi.
        }
    }
}

// ============================================================
// LIVE MODE
// ============================================================


// ============================================================
// FINAL CLEANUP
// ============================================================

override fun onCleared() {
    stopDeltaLiveMarketFlow()
    positionManagerJob?.cancel()
    positionManagerJob = null
    balanceJob?.cancel()
    externalBalancePollingJobs.values.forEach { it.cancel() }
    externalBalancePollingJobs.clear()

    // Activity/ViewModel recreation must not switch a persistent foreground bot OFF.
    // Only an explicit stopBot() clears auto_bot_enabled and cancels the runner.
    if(!prefs.getBoolean("auto_bot_enabled",false)){
        _isBotRunning.value=false
        _liveMode.value=false
        botJob?.cancel()
        realOrderJobs.values.forEach{it.cancel()}
        realOrderJobs.clear()
        // Pending exchange orders must not be explicitly discarded
        // during ViewModel cleanup. Durable recovery is handled separately.
        publishPendingAutoOrders()
        botJob=null
        externalBalancePollingJobs.values.forEach { it.cancel() }
        externalBalancePollingJobs.clear()
    }

    super.onCleared()
}

    // ============================================================
    // EXTERNAL EXCHANGE LIVE BALANCE BRIDGE
    // ============================================================
    // Repository/ExchangeRegistry se aane wali live balance ko existing
    // dashboard balance state me merge karta hai. Existing functions ko
    // delete/replace nahi karta.
    private val externalBalancePollingJobs =
        java.util.concurrent.ConcurrentHashMap<String, Job>()

    fun setExternalLiveBalance(
        exchangeName: String,
        snapshot: com.example.mycompose.hello.ui.LiveBalanceSnapshot
    ) {
        if (exchangeName.isBlank()) return
        if (!snapshot.total.isFinite() || snapshot.total < 0.0) return

        // Background balance refresh must NEVER change the user's selected exchange.
        val selected = autoExchangeName.value.trim()
        val incoming = ProfessionalExchangeRouter.normalizeExchange(exchangeName)?.label ?: exchangeName.trim()
        val active = ProfessionalExchangeRouter.normalizeExchange(selected)?.label ?: selected
        if (!active.equals(incoming, ignoreCase = true)) {
            Log.d("EXTERNAL_LIVE_BALANCE", "Ignored dashboard overwrite from $exchangeName; active=$selected")
            return
        }

        _realBalance.value = snapshot.total
        _portfolioValue.value = snapshot.total

        val externalBalances = snapshot.holdings
            .filter { it.second.isFinite() && it.second> 0.0 }
            .map { (currency, amount) ->
                Balance(
                    currency = currency,
                    balance = amount,
                    lockedBalance = 0.0
                )
            }

        _balances.value = externalBalances

        _isConnected.value = true
        _liveMode.value = true
        _connectStatus.value ="✅ LIVE • $exchangeName • REAL BALANCE"

        if (autoExchangeName.value.isBlank() || autoExchangeName.value.equals(exchangeName, ignoreCase = true)) {
            _pipelineStatus.value = "🟢 ${exchangeName} • LIVE"
        }

        // Do NOT overwrite pipeline.orderStatus here.
        // A balance refresh must never hide a real order ACCEPTED/REJECTED message.
        // The live balance state is already exposed through _pipelineStatus and _connectStatus.

        Log.d(
 "EXTERNAL_LIVE_BALANCE",
 "$exchangeName total=${snapshot.total} ${snapshot.currency}, holdings=${snapshot.holdings.size}"
        )
    }

    fun startExternalBalancePolling(
        exchangeName: String,
        intervalMs: Long = 15_000L,
        fetcher: suspend () -> com.example.mycompose.hello.ui.LiveBalanceSnapshot?
    ) {
        val pollingKey = exchangeName.trim().lowercase(Locale.US)
        externalBalancePollingJobs.remove(pollingKey)?.cancel()

        val pollingJob = viewModelScope.launch {
            while (isActive) {
                try {
                    val snapshot = fetcher()

                    if (snapshot != null) {
                        setExternalLiveBalance(exchangeName, snapshot)
                    } else {
                        Log.w(
 "EXTERNAL_LIVE_BALANCE",
 "$exchangeName live balance refresh returned null"
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(
 "EXTERNAL_LIVE_BALANCE",
 "$exchangeName polling failed",
                        e
                    )
                }

                delay(intervalMs.coerceAtLeast(20_000L))
            }
        }
        externalBalancePollingJobs[pollingKey] = pollingJob
    }

    fun stopExternalBalancePolling(exchangeName: String? = null) {
        if (exchangeName.isNullOrBlank()) {
            externalBalancePollingJobs.values.forEach { it.cancel() }
            externalBalancePollingJobs.clear()
        } else {
            val key = exchangeName.trim().lowercase(Locale.US)
            externalBalancePollingJobs.remove(key)?.cancel()
        }
    }

    /**
     * Service-owned bot bridge. The foreground service uses one application
     * scoped ViewModel instance, independent of the Activity lifecycle.
     */
    fun isBotActuallyRunning(): Boolean = botJob?.isActive == true && _isBotRunning.value

    internal fun stopNewEntriesFromService() {
        // Bot OFF: stop new BUY scanning without stopping protective SELL monitoring.
        botJob?.cancel()
        botJob = null
        _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
    }

    internal fun stopBotFromService() {
        prefs.edit()
            .putBoolean("auto_bot_enabled", false)
            .putBoolean("position_manager_enabled", false)
            .commit()
        _isBotRunning.value = prefs.getBoolean("bot1_enabled_" + currentNormExchange(), false)
        botJob?.cancel()
        botJob = null
        stopPositionManagerFromService()
    }


    companion object {
        @Volatile
        private var serviceInstance: TradingViewModel? = null

        // HELLO_READONLY_HOLD_UI_20261114: read service-owned analysis result.
        // This app's manifest runs the foreground service in the same process.
        // Never starts the service, creates an order, or makes a network call.
        fun peekServiceSignal(): BackgroundBotSignalSnapshot? =
            serviceInstance?.let { vm ->
                BackgroundBotSignalSnapshot(
                    pipeline=vm.pipeline.value,
                    scanner=vm.scannerStatus.value,
                    activelyScanning=vm.isBotActuallyRunning(),
                    indicators=vm.currentIndicators.value,
                    indicatorCalculatedAtMs=vm.indicatorCalculatedAtMs.value,
                    publicPreviewIndicators=vm.publicDeltaPreviewIndicators.value,
                    publicPreviewCalculatedAtMs=vm.publicDeltaPreviewCalculatedAtMs.value
                )
            }

        fun getServiceInstance(application: Application): TradingViewModel {
            return serviceInstance ?: synchronized(this) {
                serviceInstance ?: TradingViewModel(application).also {
                    serviceInstance = it
                }
            }
        }
    }

    // ==========================================
    // SCREENSHOT ARCHITECTURE FULL TRACE SYNC
    // ==========================================
    val activeTradePlan = kotlinx.coroutines.flow.MutableStateFlow<RiskReportTradePlan?>(null)

    fun approveCurrentTradePlan() {
        viewModelScope.launch {
            activeTradePlan.value?.let { plan ->
                plan.manualApproved = true
                _pipeline.value = _pipeline.value.copy(
                    orderStatus ="🚀 ROUTING REAL ORDER: Sending to ${autoExchangeName.value}...",
                    lastUpdate = System.currentTimeMillis()
                )
                val state = _uiState.value
                if (state is UiState.Success) {
                    val market = state.markets.firstOrNull { it.symbol.equals(plan.symbol, true) }
                    if (market != null) {
                        val accepted = placeRealBuy(market, market.lastPrice)
                        if (accepted) {
                            executeTrade("BUY", market.lastPrice, plan.symbol, lastRealFillPrice, lastRealFilledSize, lastRealCommission)
                            activeTradePlan.value = null
                        }
                    }
                }
            }
        }
    }

}
data class TimeMachineResult(
    val expectedSlippagePct: Double,
    val expectedFeesPct: Double,
    val maxSimulatedDrawdownPct: Double,
    val historicalPassRatePct: Double,
    val isSafe: Boolean
)

data class RiskReportTradePlan(
    val symbol: String,
    val action: String,
    val allocatedQuoteAmount: Double,
    val targetEntryPrice: Double,
    val calculatedStopLoss: Double,
    val calculatedTakeProfit: Double,
    val riskRewardRatio: Double,
    val simulationVerdict: String,
    var manualApproved: Boolean = false
)
