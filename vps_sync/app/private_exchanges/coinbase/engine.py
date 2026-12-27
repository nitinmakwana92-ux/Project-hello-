import sqlite3, market_signal

EXCHANGE_ID = "coinbase"
EXCHANGE_LABEL = "Coinbase India"
DEFAULT_LEVERAGE = 1.0
CAPITAL_INR = 80.0
MAX_OPEN_POSITIONS = 2
STOP_LOSS_PCT = -5.0

def get_state(customer_id: int) -> dict:
    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
    b1_on = dc.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)=? AND enabled=1 AND execution_enabled=1", (customer_id, EXCHANGE_ID)).fetchone()[0] > 0
    r2 = bc.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND lower(exchange)=?", (customer_id, EXCHANGE_ID)).fetchone()
    b2_on = bool(int(r2[0] or 0)) if r2 else False
    dc.close(); bc.close()
    return {"exchange": EXCHANGE_ID, "label": EXCHANGE_LABEL, "bot1_on": b1_on, "bot2_on": b2_on, "leverage": DEFAULT_LEVERAGE, "capital_inr": CAPITAL_INR, "max_positions": MAX_OPEN_POSITIONS, "sl_pct": STOP_LOSS_PCT}

def get_ai_signal(symbol: str, timeframe: str = "15m", strategy: str = "trend_following") -> dict:
    return market_signal.generate(EXCHANGE_ID, symbol, timeframe, strategy)
