package com.example.mycompose.hello.exchanges
import com.example.mycompose.hello.ui.ExchangeCoin
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
            async { try { AscendEXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BTSELiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BinanceFuturesLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BinanceIndiaLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BinanceLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BinanceUSLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BingXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitMEXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitMartLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitbnsLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitfinexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitgetLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitrueLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BitstampLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BloFinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BuyUcoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BybitLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinDCXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinExLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinSwitchLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinbaseLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CryptoComLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { DYdXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { DeepcoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { DeltaLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { DeribitLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { GateIOLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { GeminiLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { GiottusLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { HTXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { HashKeyLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { HotcoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { KrakenLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { KuCoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { LBankLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { MEXCLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { MudrexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { OKXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { PhemexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { PionexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { PoloniexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { ToobitLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { UnocoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { WazirXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { WhiteBITLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { XTLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { ZebPayLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
        )
        jobs.awaitAll().flatten().filter { it.price > 0.0 && (connected.isEmpty() || it.exchange.uppercase(java.util.Locale.US) in connected) }.distinctBy { it.exchange + ":" + it.symbol }
    }
}
