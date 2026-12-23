import sqlite3
EXCHANGE_ID = "delta"
EXCHANGE_LABEL = "Delta Exchange India"
AUTH_DB = "/opt/trading-server/app/auth.db"

def connect_api_keys(customer_id: int, api_key: str, api_secret: str) -> dict:
    k = (api_key or "").strip()
    s = (api_secret or "").strip()
    if not k or not s:
        return {"ok": False, "exchange": EXCHANGE_ID, "connected": False, "error": "missing_key_or_secret"}
    dc = sqlite3.connect(AUTH_DB, timeout=5.0)
    dc.execute("""INSERT INTO exchange_api_keys (customer_id, exchange, api_key, api_secret, connected, updated_at)
                  VALUES (?, ?, ?, ?, 1, CURRENT_TIMESTAMP)
                  ON CONFLICT(customer_id, exchange) DO UPDATE SET
                  api_key=excluded.api_key, api_secret=excluded.api_secret, connected=1, updated_at=CURRENT_TIMESTAMP""",
               (customer_id, EXCHANGE_ID, k, s))
    dc.commit(); dc.close()
    return get_api_status(customer_id)

def get_api_status(customer_id: int) -> dict:
    dc = sqlite3.connect(AUTH_DB, timeout=5.0)
    row = dc.execute("SELECT api_key, connected FROM exchange_api_keys WHERE customer_id=? AND lower(exchange)=?", (customer_id, EXCHANGE_ID)).fetchone()
    # Also check legacy tenant_credentials table if present
    leg = None
    try:
        leg = dc.execute("SELECT COUNT(*) FROM tenant_credentials WHERE customer_id=? AND lower(exchange)=?", (customer_id, EXCHANGE_ID)).fetchone()[0]
    except Exception:
        leg = 0
    dc.close()
    has_key = bool(row and row[0] and int(row[1] or 0) == 1) or bool(leg and leg > 0)
    masked = (row[0][:4] + "***" + row[0][-3:]) if (row and row[0] and len(row[0]) >= 7) else ("LEGACY_CONNECTED" if leg else "NOT_SET")
    return {"ok": True, "exchange": EXCHANGE_ID, "label": EXCHANGE_LABEL, "connected": has_key, "masked_key": masked}
