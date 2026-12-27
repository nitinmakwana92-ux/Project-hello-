import market_signal
EXCHANGE_ID = "binance"
QUOTE_CURRENCY = "USDT"

def fetch_candles(symbol: str, timeframe: str = "15m", limit: int = 60):
    return market_signal.get_candles(EXCHANGE_ID, symbol, timeframe, limit)
