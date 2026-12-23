import sqlite3
EXCHANGE_ID = "delta"
EXCHANGE_LABEL = "Delta Exchange India"
DEFAULT_SYMBOL = "BTCUSD"
DEFAULT_LEVERAGE = 5.0
DEFAULT_CAPITAL_INR = 80.0
MAX_POSITIONS = 2
AUTH_DB = "/opt/trading-server/app/auth.db"
BEARISH_DB = "/opt/trading-server/bearish_bot/bearish.db"

def set_bot1(customer_id: int, enabled: bool) -> dict:
    val = 1 if enabled else 0
    dc = sqlite3.connect(AUTH_DB, timeout=5.0)
    cur = dc.execute("SELECT rowid FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)=?", (customer_id, EXCHANGE_ID)).fetchone()
    if cur:
        dc.execute("UPDATE tenant_bot_configs SET enabled=?, execution_enabled=?, updated_at=CURRENT_TIMESTAMP WHERE customer_id=? AND lower(exchange)=?", (val, val, customer_id, EXCHANGE_ID))
    else:
        dc.execute("INSERT INTO tenant_bot_configs (customer_id, exchange, symbol, enabled, execution_enabled, trade_quote, updated_at) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)", (customer_id, EXCHANGE_ID, DEFAULT_SYMBOL, val, val, DEFAULT_CAPITAL_INR))
    dc.commit(); dc.close()
    return get_bot_switches(customer_id)

def set_bot2(customer_id: int, enabled: bool) -> dict:
    val = 1 if enabled else 0
    bc = sqlite3.connect(BEARISH_DB, timeout=5.0)
    bc.execute("INSERT INTO bot2_exchange_switches (customer_id, exchange, enabled, updated_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP) ON CONFLICT(customer_id, exchange) DO UPDATE SET enabled=excluded.enabled, updated_at=CURRENT_TIMESTAMP", (customer_id, EXCHANGE_ID, val))
    bc.commit(); bc.close()
    return get_bot_switches(customer_id)

def get_bot_switches(customer_id: int) -> dict:
    dc = sqlite3.connect(AUTH_DB, timeout=5.0)
    bc = sqlite3.connect(BEARISH_DB, timeout=5.0)
    b1 = dc.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)=? AND enabled=1 AND execution_enabled=1", (customer_id, EXCHANGE_ID)).fetchone()[0] > 0
    r2 = bc.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND lower(exchange)=?", (customer_id, EXCHANGE_ID)).fetchone()
    b2 = bool(int(r2[0] or 0)) if r2 else False
    dc.close(); bc.close()
    return {"exchange": EXCHANGE_ID, "label": EXCHANGE_LABEL, "bot1_long": b1, "bot2_short": b2, "leverage": DEFAULT_LEVERAGE, "capital_inr": DEFAULT_CAPITAL_INR, "max_positions": MAX_POSITIONS}
