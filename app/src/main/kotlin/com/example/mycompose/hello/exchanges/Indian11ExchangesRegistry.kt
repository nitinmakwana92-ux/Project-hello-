package com.example.mycompose.hello.exchanges

import com.example.mycompose.hello.ui.ExchangeCoin
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

object Indian11ExchangesRegistry {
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

    suspend fun fetchAll11IndianLiveCoins(): List<ExchangeCoin> = coroutineScope {
        val connected = getConnectedApiExchanges()
        val jobs = listOf(
            async { try { BinanceIndiaLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinDCXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { CoinSwitchLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { ZebPayLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { MudrexLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { GiottusLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { WazirXLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { UnocoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { BuyUcoinLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
            async { try { DeltaLiveData.fetchLiveCoins() } catch (_: Exception) { emptyList<ExchangeCoin>() } },
        )
        jobs.awaitAll().flatten()
            .filter { it.price > 0.0 && (connected.isEmpty() || it.exchange.uppercase(java.util.Locale.US) in connected) }
            .distinctBy { it.exchange + ":" + it.symbol }
    }
}
