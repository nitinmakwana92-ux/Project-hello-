import sqlite3
EXCHANGE_ID = "coinswitch"
DEFAULT_SYMBOL = "BTC/INR"
LEVERAGE = 1.0
CAPITAL_INR = 80.0

def _resolve_session(customer_id: int):
    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    row = dc.execute("SELECT token, device_id FROM sessions WHERE customer_id=? ORDER BY rowid DESC LIMIT 1", (customer_id,)).fetchone()
    dc.close()
    if row and row[0]:
        return str(row[0]), str(row[1] or "vps-device")
    return "", "vps-device"

def build_bot1_long_order(symbol: str = DEFAULT_SYMBOL, amount_inr: float = CAPITAL_INR) -> dict:
    return {
        "exchange": EXCHANGE_ID,
        "bot": "bot1",
        "direction": "LONG",
        "side": "buy",
        "symbol": symbol or DEFAULT_SYMBOL,
        "amount_inr": float(amount_inr or CAPITAL_INR),
        "quote_amount": float(amount_inr or CAPITAL_INR),
        "leverage": LEVERAGE,
    }

def build_bot2_short_order(symbol: str = DEFAULT_SYMBOL, amount_inr: float = CAPITAL_INR) -> dict:
    return {
        "exchange": EXCHANGE_ID,
        "bot": "bot2",
        "direction": "SHORT",
        "side": "sell",
        "symbol": symbol or DEFAULT_SYMBOL,
        "amount_inr": float(amount_inr or CAPITAL_INR),
        "quote_amount": float(amount_inr or CAPITAL_INR),
        "leverage": LEVERAGE,
    }

def execute_order(customer_id: int, payload: dict) -> dict:
    pl = dict(payload or {})
    bot_tag = str(pl.get("bot") or "").strip().lower()
    direction = str(pl.get("direction") or "").strip().upper()
    if bot_tag == "bot1" or direction == "LONG":
        pl.update(build_bot1_long_order(pl.get("symbol") or DEFAULT_SYMBOL, pl.get("amount_inr") or CAPITAL_INR))
    elif bot_tag == "bot2" or direction == "SHORT":
        pl.update(build_bot2_short_order(pl.get("symbol") or DEFAULT_SYMBOL, pl.get("amount_inr") or CAPITAL_INR))
    else:
        pl["exchange"] = EXCHANGE_ID

    if pl.get("dry_run"):
        return {"ok": True, "dry_run": True, "order": pl}
    if EXCHANGE_ID == "delta":
        import delta_tenant
        return delta_tenant.execute_delta_for_customer(customer_id, pl)
    import tenant_orders
    tok, dev = _resolve_session(customer_id)
    if hasattr(tenant_orders, "execute_spot_for_customer"):
        return tenant_orders.execute_spot_for_customer(customer_id, pl)
    return tenant_orders.place_order(tok, dev, pl)
