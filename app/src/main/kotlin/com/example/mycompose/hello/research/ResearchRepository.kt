package com.example.mycompose.hello.research

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

/** Research-only public data clients. No exchange credentials and no order submission. */
object ResearchRepository {
    private const val COINGECKO_COOLDOWN_MS = 5 * 60 * 1000L
    @Volatile private var geckoRetryAfterMs: Long = 0L
    @Volatile private var cachedMarkets: Pair<Long, List<MarketSnapshot>>? = null
    @Volatile private var cachedNews: Pair<Long, List<ResearchNews>>? = null
    private val cachedHistory = ConcurrentHashMap<String, Pair<Long, List<HistoryPoint>>>()

    private class HttpFailure(val status: Int) : IllegalStateException("HTTP $status")

    private fun get(url: String, accept: String = "application/json"): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "HelloResearch/1.1")
        connection.connectTimeout = 9_000
        connection.readTimeout = 12_000
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw HttpFailure(status)
            // Bound the response size: the app does not need unlimited RSS/JSON payloads.
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val result = StringBuilder()
                val chars = CharArray(4096)
                while (true) {
                    val n = reader.read(chars)
                    if (n < 0) break
                    if (result.length + n > 2_000_000) throw IllegalStateException("Research response too large")
                    result.append(chars, 0, n)
                }
                return result.toString()
            }
        } finally { connection.disconnect() }
    }

    private fun geckoGet(url: String): String {
        if (System.currentTimeMillis() < geckoRetryAfterMs) {
            throw IllegalStateException("CoinGecko temporarily rate-limited")
        }
        return try { get(url) } catch (e: HttpFailure) {
            if (e.status == 429) geckoRetryAfterMs = System.currentTimeMillis() + COINGECKO_COOLDOWN_MS
            throw e
        }
    }

    suspend fun markets(): List<MarketSnapshot> = withContext(Dispatchers.IO) {
        cachedMarkets?.let { (time, values) ->
            if (System.currentTimeMillis() - time < 90_000) return@withContext values
        }
        val gecko = runCatching {
            val arr = JSONArray(geckoGet(
                "https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&ids=bitcoin,ethereum,solana,ripple,dogecoin,binancecoin,cardano,avalanche-2,chainlink,polkadot,the-open-network,near,sui,aptos,litecoin,bitcoin-cash,uniswap,cosmos,tron,stellar&sparkline=false"))
            (0 until arr.length()).map { i ->
                val a = arr.getJSONObject(i)
                MarketSnapshot(a.optString("id", ""), a.optString("name"), a.optString("symbol"),
                    a.optDouble("current_price", 0.0), a.optDouble("price_change_percentage_24h", Double.NaN),
                    a.optDouble("total_volume", 0.0), a.optDouble("high_24h", 0.0),
                    a.optDouble("low_24h", 0.0))
            }.filter { it.priceUsd.isFinite() && it.priceUsd > 0.0 }
        }
        val result = gecko.getOrNull()?.takeIf { it.isNotEmpty() } ?: run {
            try { krakenMarkets() } catch (kraken: Exception) {
                throw IllegalStateException(
                    "Market providers unavailable. CoinGecko: ${gecko.exceptionOrNull()?.message ?: "incomplete data"}; " +
                        "Kraken: ${kraken.message}")
            }
        }
        cachedMarkets = System.currentTimeMillis() to result
        result
    }

    private fun krakenMarkets(): List<MarketSnapshot> {
        // Kraken Ticker is public. Never manufacture a 24h change when unavailable.
        val root = JSONObject(get("https://api.kraken.com/0/public/Ticker?pair=XBTUSD,ETHUSD,SOLUSD,XRPUSD,XDGUSD"))
        val errors = root.optJSONArray("error")
        if (errors != null && errors.length() > 0) throw IllegalStateException(errors.toString())
        val result = root.getJSONObject("result")
        val ids = listOf(
            Triple("bitcoin", "Bitcoin", "btc"), Triple("ethereum", "Ethereum", "eth"),
            Triple("solana", "Solana", "sol"), Triple("ripple", "XRP", "xrp"),
            Triple("dogecoin", "Dogecoin", "doge")
        )
        val tickets = mutableMapOf<String, JSONObject>()
        val iterator = result.keys()
        while (iterator.hasNext()) {
            val originalKey = iterator.next()
            val key = originalKey.uppercase(Locale.US)
            val id = when {
                "XBT" in key -> "bitcoin"
                "ETH" in key -> "ethereum"
                "SOL" in key -> "solana"
                "XRP" in key -> "ripple"
                "XDG" in key || "DOGE" in key -> "dogecoin"
                else -> null
            }
            if (id != null) tickets[id] = result.getJSONObject(originalKey)
        }
        return ids.mapNotNull { (id, name, symbol) ->
            val t = tickets[id] ?: return@mapNotNull null
            fun field(field: String, index: Int): Double =
                t.optJSONArray(field)?.optString(index)?.toDoubleOrNull() ?: Double.NaN
            val last = field("c", 0)
            if (!last.isFinite() || last <= 0) return@mapNotNull null
            val baseVolume = field("v", 1)
            val weightedAvg = field("p", 1)
            val quoteVolume = if (baseVolume.isFinite() && weightedAvg.isFinite())
                baseVolume * weightedAvg else 0.0
            MarketSnapshot(id, name, symbol, last, Double.NaN, quoteVolume,
                field("h", 1).takeIf { it.isFinite() } ?: 0.0,
                field("l", 1).takeIf { it.isFinite() } ?: 0.0)
        }.also {
            if (it.isEmpty()) throw IllegalStateException("Kraken returned no matching USD market pairs")
        }
    }

    suspend fun history(coinId: String): List<HistoryPoint> = withContext(Dispatchers.IO) {
        require(coinId.isNotBlank())
        cachedHistory[coinId]?.let { (time, values) ->
            if (System.currentTimeMillis() - time < 30 * 60_000L) return@withContext values
        }
        val gecko = runCatching {
            val raw = JSONObject(geckoGet(
                "https://api.coingecko.com/api/v3/coins/$coinId/market_chart?vs_currency=usd&days=365"))
                .getJSONArray("prices")
            (0 until raw.length()).mapNotNull { i ->
                val point = raw.getJSONArray(i)
                val t = point.optLong(0)
                val p = point.optDouble(1)
                if (t > 0 && p.isFinite() && p > 0.0) HistoryPoint(t, p) else null
            }
        }
        // If CoinGecko is limited, get real daily closes from Kraken, not CryptoCompare (401).
        // HELLO_RESEARCH_HISTORY_COMPLETED_DAYS_V1
        // A successful-but-incomplete CoinGecko response is not a usable
        // 30-day history. Fall back to actual Kraken daily closes.
        val geckoPoints = gecko.getOrNull()
        val todayUtc = System.currentTimeMillis() / 86_400_000L
        val enoughCompletedDays = geckoPoints?.asSequence()
            ?.map { it.epochMs / 86_400_000L }
            ?.filter { it < todayUtc }
            ?.distinct()
            ?.take(30)
            ?.count() == 30
        val points = if (enoughCompletedDays) geckoPoints!! else run {
            val pair = mapOf("bitcoin" to "XBTUSD", "ethereum" to "ETHUSD", "solana" to "SOLUSD", "ripple" to "XRPUSD", "dogecoin" to "XDGUSD", "cardano" to "ADAUSD", "avalanche-2" to "AVAXUSD", "chainlink" to "LINKUSD", "polkadot" to "DOTUSD", "litecoin" to "LTCUSD", "bitcoin-cash" to "BCHUSD", "uniswap" to "UNIUSD", "cosmos" to "ATOMUSD", "tron" to "TRXUSD", "stellar" to "XLMUSD").getOrDefault(coinId, "XBTUSD")
            try {
                val root = JSONObject(get("https://api.kraken.com/0/public/OHLC?pair=$pair&interval=1440"))
                val errors = root.optJSONArray("error")
                if (errors != null && errors.length() > 0) throw IllegalStateException(errors.toString())
                val body = root.getJSONObject("result")
                val key = body.keys().asSequence().firstOrNull { it != "last" }
                    ?: throw IllegalStateException("Missing Kraken OHLC pair")
                val raw = body.getJSONArray(key)
                (0 until raw.length()).mapNotNull { i ->
                    val item = raw.getJSONArray(i)
                    val time = item.optLong(0) * 1000L
                    // OHLC indices: time, open, high, low, close, vwap, volume, count.
                    val close = item.optString(4).toDoubleOrNull()
                    if (time > 0 && close != null && close.isFinite() && close > 0.0)
                        HistoryPoint(time, close) else null
                }
            } catch (kraken: Exception) {
                throw IllegalStateException(
                    "History providers unavailable. CoinGecko: ${gecko.exceptionOrNull()?.message}; " +
                        "Kraken: ${kraken.message}")
            }
        }
        val currentUtcDay = System.currentTimeMillis() / 86_400_000L
        val byUtcDay = sortedMapOf<Long, HistoryPoint>()
        points.forEach { point ->
            val day = point.epochMs / 86_400_000L
            if (day < currentUtcDay) byUtcDay[day] = point
        }
        val daily = byUtcDay.values.toList().takeLast(1000)
        if (daily.size < 30) throw IllegalStateException("Insufficient history: ${daily.size} daily closes")
        cachedHistory[coinId] = System.currentTimeMillis() to daily
        daily
    }

    suspend fun news(): List<ResearchNews> = withContext(Dispatchers.IO) {
        cachedNews?.let { (time, values) ->
            if (System.currentTimeMillis() - time < 10 * 60_000L) return@withContext values
        }
        val sources = listOf(
            "CoinDesk" to "https://www.coindesk.com/arc/outboundfeeds/rss/",
            "Cointelegraph" to "https://cointelegraph.com/rss"
        )
        val failures = mutableListOf<String>()
        var articles: List<ResearchNews> = emptyList()
        for ((publisher, url) in sources) {
            try {
                articles = parseRss(get(url, "application/rss+xml, application/xml, text/xml"), publisher)
                if (articles.isNotEmpty()) break
                failures.add("$publisher empty")
            } catch (e: Exception) { failures.add("$publisher: ${e.message}") }
        }
        if (articles.isEmpty()) throw IllegalStateException("News feeds unavailable: ${failures.joinToString("; ")}")
        cachedNews = System.currentTimeMillis() to articles
        articles
    }

    private fun parseRss(xml: String, publisher: String): List<ResearchNews> {
        // HELLO_RSS_PULL_SAFE_V1: no unsupported DOM/SAX feature calls.
        // Reject DTD/ENTITY declarations BEFORE parser construction (fail closed).
        // XmlPullParser does not require external entity resolution.
        require(!Regex("<!\\s*(?:DOCTYPE|ENTITY)\\b", RegexOption.IGNORE_CASE).containsMatchIn(xml)) {
            "RSS document type/entity declarations are not permitted"
        }
        val parser = android.util.Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val result = ArrayList<ResearchNews>()
        var inItem = false
        var title = ""
        var link = ""
        var pubDate = ""
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.size < 30) {
            when (event) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (parser.name) {
                    "item" -> { inItem = true; title = ""; link = ""; pubDate = "" }
                    "title" -> if (inItem) title = parser.nextText().trim()
                    "link" -> if (inItem) link = parser.nextText().trim()
                    "pubDate" -> if (inItem) pubDate = parser.nextText().trim()
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> if (parser.name == "item" && inItem) {
                    if (title.isNotBlank() && link.startsWith("https://")) {
                        val published = runCatching {
                            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
                                .parse(pubDate)?.time?.div(1000L) ?: 0L
                        }.getOrDefault(0L)
                        result.add(ResearchNews(title, publisher, link, published))
                    }
                    inItem = false
                }
            }
            event = parser.next()
        }
        return result
    }

    data class DataLoad(
        val market: MarketSnapshot?, val scans: List<MarketSnapshot>, val history: List<HistoryPoint>,
        val news: List<ResearchNews>, val errors: List<String>
    )

    suspend fun load(coinId: String): DataLoad = coroutineScope {
        val m = async { runCatching { markets() } }
        val h = async { runCatching { history(coinId) } }
        val n = async { runCatching { news() } }
        val mr = m.await(); val hr = h.await(); val nr = n.await()
        DataLoad(mr.getOrNull()?.firstOrNull { it.coinId == coinId }, mr.getOrDefault(emptyList()),
            hr.getOrDefault(emptyList()), nr.getOrDefault(emptyList()),
            listOfNotNull(
                mr.exceptionOrNull()?.let { "Market: ${it.message}" },
                hr.exceptionOrNull()?.let { "History: ${it.message}" },
                nr.exceptionOrNull()?.let { "News: ${it.message}" }
            ))
    }
}
