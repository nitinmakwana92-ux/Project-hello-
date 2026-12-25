package com.example.mycompose.hello.exchanges
import com.example.mycompose.hello.ui.ExchangeCoin
import com.example.mycompose.hello.exchanges.ExchangeLiveHttp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import android.util.Log
import java.io.IOException
import org.json.JSONException

object All46ExchangesRegistry {
    suspend fun getConnectedApiExchanges(): Set<String> {
        val raw = ExchangeLiveHttp.getAccountsJson() ?: return emptySet()
        return runCatching {
            val j = org.json.JSONObject(raw)
            val arr = j.optJSONArray("accounts") ?: j.optJSONArray("exchanges") ?: org.json.JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val item = arr.opt(i)
                val ex = if (item is org.json.JSONObject) item.optString("exchange", "") else item?.toString().orEmpty()
                ex.trim().uppercase(java.util.Locale.US).takeIf { it.isNotBlank() }
            }.toSet()
        }.getOrDefault(emptySet())
    }

    suspend fun fetchAll46LiveCoins(): List<ExchangeCoin> = coroutineScope {
        val connected = getConnectedApiExchanges()
        val jobs = listOf(
            async {
                try {
                    AscendEXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching AscendEXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in AscendEXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in AscendEXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BTSELiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BTSELiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BTSELiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BTSELiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BinanceFuturesLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BinanceFuturesLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BinanceFuturesLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BinanceFuturesLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BinanceIndiaLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BinanceIndiaLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BinanceIndiaLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BinanceIndiaLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BinanceLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BinanceLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BinanceLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BinanceLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BinanceUSLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BinanceUSLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BinanceUSLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BinanceUSLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BingXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BingXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BingXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BingXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitMEXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitMEXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitMEXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitMEXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitMartLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitMartLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitMartLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitMartLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitbnsLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitbnsLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitbnsLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitbnsLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitfinexLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitfinexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitfinexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitfinexLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitgetLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitgetLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitgetLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitgetLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitrueLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitrueLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitrueLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitrueLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BitstampLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BitstampLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BitstampLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BitstampLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BloFinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BloFinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BloFinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BloFinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BuyUcoinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BuyUcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BuyUcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BuyUcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    BybitLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching BybitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in BybitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in BybitLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    CoinDCXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching CoinDCXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in CoinDCXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in CoinDCXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    CoinExLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching CoinExLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in CoinExLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in CoinExLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    CoinSwitchLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching CoinSwitchLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in CoinSwitchLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in CoinSwitchLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    CoinbaseLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching CoinbaseLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in CoinbaseLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in CoinbaseLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    CryptoComLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching CryptoComLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in CryptoComLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in CryptoComLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    DYdXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching DYdXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in DYdXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in DYdXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    DeepcoinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching DeepcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in DeepcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in DeepcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    DeltaLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching DeltaLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in DeltaLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in DeltaLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    DeribitLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching DeribitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in DeribitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in DeribitLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    GateIOLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching GateIOLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in GateIOLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in GateIOLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    GeminiLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching GeminiLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in GeminiLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in GeminiLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    GiottusLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching GiottusLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in GiottusLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in GiottusLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    HTXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching HTXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in HTXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in HTXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    HashKeyLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching HashKeyLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in HashKeyLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in HashKeyLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    HotcoinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching HotcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in HotcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in HotcoinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    KrakenLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching KrakenLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in KrakenLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in KrakenLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    KuCoinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching KuCoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in KuCoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in KuCoinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    LBankLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching LBankLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in LBankLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in LBankLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    MEXCLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching MEXCLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in MEXCLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in MEXCLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    MudrexLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching MudrexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in MudrexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in MudrexLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    OKXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching OKXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in OKXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in OKXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    PhemexLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching PhemexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in PhemexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in PhemexLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    PionexLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching PionexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in PionexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in PionexLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    PoloniexLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching PoloniexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in PoloniexLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in PoloniexLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    ToobitLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching ToobitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in ToobitLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in ToobitLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    UnocoinLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching UnocoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in UnocoinLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in UnocoinLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    WazirXLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching WazirXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in WazirXLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in WazirXLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    WhiteBITLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching WhiteBITLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in WhiteBITLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in WhiteBITLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    XTLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching XTLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in XTLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in XTLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            },
            async {
                try {
                    ZebPayLiveData.fetchLiveCoins()
                } catch (e: IOException) {
                    Log.e("All46ExchangesRegistry", "Network error fetching ZebPayLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: JSONException) {
                    Log.e("All46ExchangesRegistry", "JSON parsing error in ZebPayLiveData", e)
                    emptyList<ExchangeCoin>()
                } catch (e: Exception) {
                    Log.e("All46ExchangesRegistry", "Unexpected error in ZebPayLiveData", e)
                    emptyList<ExchangeCoin>()
                }
            }
        )
        jobs.awaitAll().flatten().filter { it.price > 0.0 && (connected.isEmpty() || it.exchange.uppercase(java.util.Locale.US) in connected) }.distinctBy { it.exchange + ":" + it.symbol }
    }
}