import sqlite3, market_signal
EXCHANGE_ID = "buyucoin"
EXCHANGE_LABEL = "BuyUcoin"
DEFAULT_LEVERAGE = 1.0
CAPITAL_INR = 80.0
MAX_OPEN_POSITIONS = 2
STOP_LOSS_PCT = -5.0
def get_state(customer_id: int) -> dict:
    return {"exchange": EXCHANGE_ID, "label": EXCHANGE_LABEL, "bot1_on": False, "bot2_on": False, "leverage": 1.0, "capital_inr": 80.0, "max_positions": 2, "sl_pct": -5.0}
def get_ai_signal(symbol: str, timeframe: str = "15m", strategy: str = "trend_following") -> dict:
    return market_signal.generate(EXCHANGE_ID, symbol, timeframe, strategy)
