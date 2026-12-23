import json, sqlite3, urllib.request, time
import coindcx_native, tenant_orders

EXCHANGE_ID = "coindcx"
ACTIVE_COINDCX_INR_PAIRS = ["BTC/INR", "ETH/INR", "SOL/INR", "XRP/INR", "DOGE/INR", "ADA/INR", "AVAX/INR", "LINK/INR", "SUI/INR", "TRX/INR"]
DEFAULT_TP_PCT = 3.8
DEFAULT_SL_PCT = -1.0

def _live_coindcx_tickers() -> dict:
    out = {}
    try:
        u = "https://" + "api.coindcx" + ".com/exchange/ticker"
        req = urllib.request.Request(u, headers={"User-Agent": "NitinAlgo/1.0"})
        with urllib.request.urlopen(req, timeout=5) as resp:
            arr = json.loads(resp.read().decode("utf-8"))
            if isinstance(arr, list):
                for item in arr:
                    mkt = str(item.get("market") or "").strip().upper()
                    px = float(item.get("last_price") or item.get("bid") or 0.0)
                    if mkt and px > 0:
                        out[mkt] = px
                        if mkt.endswith("INR"): out[mkt[:-3] + "/INR"] = px
                        elif mkt.endswith("USDT"): out[mkt[:-4] + "/USDT"] = px
    except Exception:
        pass
    return out

def build_coindcx_same_to_same_orders(customer_id: int, base_orders: list) -> dict:
    tickers = _live_coindcx_tickers()
    live_pos = []
    live_book = []
    try:
        cdx = coindcx_native.CoinDCXSpot(tenant_orders._credentials(customer_id, "coindcx"))
        live_pos = cdx.fetch_positions() or []
        live_book = cdx.fetch_order_book("BTC/INR", limit=20) or []
        try: cdx.close()
        except Exception: pass
    except Exception:
        pass

    dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
    realized_rows = dc.execute("SELECT symbol, pnl_quote, created_at FROM tenant_bot_realized WHERE customer_id=? AND lower(exchange)='coindcx'", (customer_id,)).fetchall()
    dc.close()

    enriched = []
    buy_c = sell_c = b1_buy = b2_sell = win_c = loss_c = 0
    tot_prof = tot_loss = real_pnl = open_pnl = 0.0

    for p in live_pos:
        q = float(p.get("quantity") or 0.0)
        if abs(q) <= 0: continue
        sym_u = str(p.get("symbol") or "BTC/INR").upper()
        ep = float(p.get("entry_price") or 0.0)
        mp = float(tickers.get(sym_u) or tickers.get(sym_u.replace("/", "")) or p.get("mark_price") or ep)
        is_long = str(p.get("side") or "BUY").upper() == "BUY"
        upnl = round((mp - ep) * q * (1.0 if is_long else -1.0), 4) if (ep > 0 and mp > 0) else 0.0
        open_pnl += upnl
        if is_long: buy_c += 1; b1_buy += 1
        else: sell_c += 1; b2_sell += 1
        pct = round(((mp - ep) / ep * 100.0 * (1 if is_long else -1)), 2) if ep > 0 else 0.0
        enriched.append({"intent_id": f"cdx-live-{sym_u}", "exchange_order_id": f"CDX-LIVE-{sym_u}", "exchange": "coindcx", "symbol": sym_u, "side": "BUY" if is_long else "SELL", "direction": "LONG" if is_long else "SHORT", "quantity": abs(q), "applied_qty": abs(q), "entry_price": ep, "avg_price": ep, "mark_price": mp, "tp_price": round(ep * (1.038 if is_long else 0.962), 6), "sl_price": round(ep * (0.99 if is_long else 1.01), 6), "profit_pct": max(0.0, pct), "loss_pct": abs(min(0.0, pct)), "unrealized_pnl": upnl, "realized_pnl": 0.0, "state": "FILLED", "source": "bot1_long" if is_long else "bot2_short", "created_at": int(time.time())})

    seen = set()
    for o in (live_book or []) + (base_orders or []):
        if str(o.get("exchange") or "coindcx").lower() != "coindcx": continue
        oid = str(o.get("id") or o.get("exchange_order_id") or o.get("intent_id") or "")
        if not oid or oid in seen: continue
        seen.add(oid)
        st = str(o.get("status") or o.get("state") or "FILLED").upper()
        if st not in ("FILLED", "CLOSED", "PARTIAL", "OPEN"): continue
        sd = str(o.get("side") or "BUY").upper()
        if sd == "BUY": buy_c += 1; b1_buy += 1
        else: sell_c += 1; b2_sell += 1
        ep = float(o.get("price") or o.get("avg_price") or o.get("entry_price") or 0.0)
        su = str(o.get("symbol") or "BTC/INR").upper()
        mp = float(tickers.get(su) or tickers.get(su.replace("/", "")) or ep)
        rpnl = float(o.get("realized_pnl") or 0.0)
        if rpnl > 0: win_c += 1; tot_prof += rpnl
        elif rpnl < 0: loss_c += 1; tot_loss += abs(rpnl)
        real_pnl += rpnl
        enriched.append({"intent_id": oid, "exchange_order_id": oid, "exchange": "coindcx", "symbol": su, "side": sd, "direction": "LONG" if sd == "BUY" else "SHORT", "quantity": float(o.get("amount") or o.get("quantity") or 0.0), "applied_qty": float(o.get("filled") or o.get("quantity") or 0.0), "entry_price": ep, "avg_price": ep, "mark_price": mp, "tp_price": round(ep * (1.038 if sd == "BUY" else 0.962), 6) if ep > 0 else 0.0, "sl_price": round(ep * (0.99 if sd == "BUY" else 1.01), 6) if ep > 0 else 0.0, "realized_pnl": rpnl, "state": "FILLED" if st in ("FILLED", "OPEN", "PARTIAL") else "CLOSED", "source": "bot1_long" if sd == "BUY" else "bot2_short", "created_at": int(o.get("timestamp") or o.get("created_at") or time.time())})

    for sym, pq, ts in realized_rows:
        v = float(pq or 0.0); real_pnl += v
        if v > 0: win_c += 1; tot_prof += v
        elif v < 0: loss_c += 1; tot_loss += abs(v)

    tot_t = win_c + loss_c
    return {"status": "ok", "exchange": "coindcx", "connected_exchanges": ["coindcx"], "active_pairs": ACTIVE_COINDCX_INR_PAIRS, "orders": enriched[:60], "summary": {"exchange": "coindcx", "total_trades": tot_t, "winning_trades": win_c, "losing_trades": loss_c, "buy_orders": buy_c, "sell_orders": sell_c, "bot1_buy_orders": b1_buy, "bot2_sell_orders": b2_sell, "total_profit": round(tot_prof, 4), "total_loss": round(tot_loss, 4), "win_rate": round((win_c / tot_t * 100.0), 1) if tot_t > 0 else 0.0, "loss_rate": round((loss_c / tot_t * 100.0), 1) if tot_t > 0 else 0.0, "profit_factor": round((tot_prof / tot_loss), 2) if tot_loss > 0 else round(tot_prof, 2), "avg_profit": round((real_pnl / tot_t), 4) if tot_t > 0 else 0.0, "realized_pnl": round(real_pnl, 4), "open_pnl": round(open_pnl, 4), "tp_pct": DEFAULT_TP_PCT, "sl_pct": DEFAULT_SL_PCT}}
