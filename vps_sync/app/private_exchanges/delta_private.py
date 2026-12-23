import sqlite3, time, delta_tenant, market_signal

EXCHANGE_ID = "delta"
DEFAULT_LEVERAGE = 5.0
MARGIN_INR = 80.0
MAX_OPEN_POSITIONS = 2
STOP_LOSS_PCT = -5.0
DEFAULT_PROFIT_TARGET_PCT = 2.5

def get_state(customer_id: int) -> dict:
    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
    b1_on = dc.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)='delta' AND enabled=1 AND execution_enabled=1", (customer_id,)).fetchone()[0] > 0
    r2 = bc.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND lower(exchange)='delta'", (customer_id,)).fetchone()
    b2_on = bool(int(r2[0] or 0)) if r2 else False
    pt_r = dc.execute("SELECT take_profit_pct FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)='delta' LIMIT 1", (customer_id,)).fetchone()
    pt_val = float(pt_r[0]) if (pt_r and pt_r[0] is not None and float(pt_r[0]) > 0) else DEFAULT_PROFIT_TARGET_PCT
    dc.close(); bc.close()
    return {"exchange": EXCHANGE_ID, "bot1_on": b1_on, "bot2_on": b2_on, "leverage": DEFAULT_LEVERAGE, "margin_inr": MARGIN_INR, "max_positions": MAX_OPEN_POSITIONS, "sl_pct": STOP_LOSS_PCT, "take_profit_pct": pt_val}

def get_live_balance(customer_id: int) -> dict:
    return delta_tenant.balances_for_customer(customer_id)

def get_order_cards(customer_id: int) -> dict:
    return delta_tenant.positions_for_customer(customer_id)

def get_ai_signal(symbol: str, timeframe: str = "15m", strategy: str = "trend_following") -> dict:
    return market_signal.generate("delta", symbol, timeframe, strategy)

def place_live_order(customer_id: int, payload: dict) -> dict:
    pl = dict(payload or {})
    pl["exchange"] = "delta"
    if str(pl.get("side") or "").upper() == "SELL" and not bool(pl.get("reduce_only")) and str(pl.get("source") or "").lower() != "bot2":
        pl["reduce_only"] = True
    return delta_tenant.execute_delta_for_customer(customer_id, pl)
