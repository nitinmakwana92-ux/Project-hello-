import sqlite3
import json, sqlite3

DB = "/opt/trading-server/bearish_bot/bearish.db"
AUTH_DB = "/opt/trading-server/app/auth.db"
INDIA_EX = ("coindcx", "delta", "wazirx", "giottus", "zebpay", "mudrex", "coinswitch", "unocoin", "bitbns", "buyucoin")

def status(self):
    try:
        conn = sqlite3.connect(DB)
        conn.row_factory = sqlite3.Row
        from urllib.parse import urlparse, parse_qs
        _qs = parse_qs(urlparse(getattr(self, "path", "")).query)
        _qex = str((_qs.get("exchange") or [""])[0]).strip().lower()
        if _qex in ("deltadia", "deltaindia", "deltaexchange"):
            _qex = "delta"
        row = conn.cursor().execute("SELECT enabled, profit_target FROM bot_config WHERE id=1").fetchone()
        if _qex:
            conn.execute("CREATE TABLE IF NOT EXISTS bot2_exchange_switches (customer_id INTEGER, exchange TEXT, enabled INTEGER DEFAULT 0, updated_at INTEGER, PRIMARY KEY (customer_id, exchange))")
            _erow = conn.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=4 AND lower(exchange)=?", (_qex,)).fetchone()
            if _erow is not None and row is not None:
                row = (int(_erow[0] or 0), row[1])
        open_live = conn.cursor().execute(
            "SELECT COUNT(*) FROM trades WHERE side='BUY' AND status='OPEN'"
        ).fetchone()[0]
        total_live = conn.cursor().execute(
            "SELECT COUNT(*) FROM trades WHERE COALESCE(order_id,'') NOT LIKE 'PAPER-%'"
        ).fetchone()[0]
        conn.close()
        target_pct = float(row["profit_target"] or 20.0) if row else 20.0
        ex_list = []
try:
            ac = sqlite3.connect(AUTH_DB)
            ac.row_factory = sqlite3.Row
            ar = ac.cursor().execute("SELECT COALESCE(NULLIF(take_profit_pct,0), NULLIF(profit_target,0), 20.0) AS tp FROM tenant_bot_configs WHERE customer_id=4 ORDER BY updated_at DESC LIMIT 1").fetchone()
            if ar and ar["tp"] is not None:
                target_pct = float(ar["tp"])
            for er in ac.cursor().execute("SELECT LOWER(exchange) AS ex FROM tenant_exchange_accounts WHERE customer_id=4 AND enabled=1").fetchall():
                if er["ex"] in INDIA_EX:
                    ex_list.append(er["ex"].upper())
        except sqlite3.Error as e:
            logging.error(f"Database error in bearish_api: {e}", exc_info=True)
        except Exception as e:
            logging.error(f"Unexpected error in bearish_api: {e}", exc_info=True)
        self.send_json(200, {
            "enabled": bool(row["enabled"]) if row else False,
            "mode": "LIVE",
            "live_orders_enabled": True,
            "target_pct": max(1.0, min(100.0, target_pct)),
            "open_orders": int(open_live or 0),
            "total_orders": int(total_live or 0),
            "exchanges": ex_list
        })
    except Exception as e:
        self.send_json(500, {"error": str(e)})

def toggle(self):
    try:
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length).decode() if length > 0 else "{}"
        _payload = json.loads(body)
        enabled = _payload.get("enabled", False)
        _ex_target = str(_payload.get("exchange") or "").strip().lower()
        if _ex_target in ("deltadia", "deltaindia", "deltaexchange"):
            _ex_target = "delta"
        if not isinstance(enabled, bool):
            raise ValueError("enabled must be a boolean")
        conn = sqlite3.connect(DB)
        conn.execute("CREATE TABLE IF NOT EXISTS bot2_exchange_switches (customer_id INTEGER, exchange TEXT, enabled INTEGER DEFAULT 0, updated_at INTEGER, PRIMARY KEY (customer_id, exchange))")
        if _ex_target:
            conn.execute("INSERT OR REPLACE INTO bot2_exchange_switches (customer_id, exchange, enabled, updated_at) VALUES (4, ?, ?, strftime('%s','now'))", (_ex_target, 1 if enabled else 0))
            _any_on = conn.execute("SELECT COUNT(*) FROM bot2_exchange_switches WHERE customer_id=4 AND enabled=1").fetchone()[0]
            conn.execute("UPDATE bot_config SET enabled=? WHERE id=1", (1 if _any_on > 0 else 0,))
            conn.execute("INSERT OR REPLACE INTO bot_config_tenant (customer_id, enabled, profit_target, updated_at) VALUES (4, ?, 2.2, strftime('%s','now'))", (1 if _any_on > 0 else 0,))
        else:
            conn.cursor().execute("UPDATE bot_config SET enabled=? WHERE id=1", (1 if enabled else 0,))
        conn.commit()
        conn.close()
        self.send_json(200, {"success": True, "enabled": enabled, "mode": "LIVE", "live_orders_enabled": True})
    except Exception as e:
        self.send_json(500, {"error": str(e)})

def history(self):
    try:
        conn = sqlite3.connect(DB)
        conn.row_factory = sqlite3.Row
        rows = conn.cursor().execute(
            """SELECT exchange, symbol, side, amount, price, quote_spent, status, pnl_pct,
                      'LIVE' AS mode, datetime(created_at, 'unixepoch') AS tm
               FROM trades WHERE COALESCE(order_id,'') NOT LIKE 'PAPER-%' ORDER BY id DESC LIMIT 100"""
        ).fetchall()
        conn.close()
        out = [{
            "exchange": r["exchange"], "symbol": r["symbol"], "side": r["side"],
            "amount": r["amount"], "price": r["price"], "quote_spent": r["quote_spent"],
            "status": r["status"], "pnl_pct": r["pnl_pct"], "mode": "LIVE",
            "position_type": ("SHORT" if str(r["side"]).upper() == "SELL" else "LONG"), "time": r["tm"]
        } for r in rows]
        self.send_json(200, {"mode": "LIVE", "live_orders_enabled": True, "trades": out})
    except Exception as e:
        self.send_json(500, {"error": str(e)})
