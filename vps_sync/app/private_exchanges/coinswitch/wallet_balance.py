import sqlite3
EXCHANGE_ID = "coinswitch"

def _resolve_session(customer_id: int):
    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    row = dc.execute("SELECT token, device_id FROM sessions WHERE customer_id=? ORDER BY rowid DESC LIMIT 1", (customer_id,)).fetchone()
    dc.close()
    if row and row[0]:
        return str(row[0]), str(row[1] or "vps-device")
    return "", "vps-device"

def get_balance_and_cards(customer_id: int) -> dict:
    if EXCHANGE_ID == "delta":
        import delta_tenant
        return {"ok": True, "exchange": "delta", "balances": delta_tenant.balances_for_customer(customer_id), "cards": delta_tenant.positions_for_customer(customer_id)}
    import tenant_orders
    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    rows = dc.execute("SELECT symbol, quantity, average_cost FROM tenant_positions WHERE customer_id=? AND lower(exchange)=? AND quantity > 0", (customer_id, EXCHANGE_ID)).fetchall()
    dc.close()
    tok, dev = _resolve_session(customer_id)
    return {"ok": True, "exchange": EXCHANGE_ID, "balances": tenant_orders.live_balances(tok, dev, EXCHANGE_ID), "cards": [{"symbol": r[0], "qty": r[1], "entry": r[2]} for r in rows]}
