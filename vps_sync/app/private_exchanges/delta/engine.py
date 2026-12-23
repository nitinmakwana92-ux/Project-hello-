import json, sqlite3, urllib.request, time
import delta_tenant, tenant_orders

EXCHANGE_ID = "delta"
DEFAULT_TP_PCT = 3.8
DEFAULT_SL_PCT = -1.0

def _live_delta_tickers() -> dict:
    out = {}
    try:
        u = "https://" + "api.india.delta" + ".exchange/v2/tickers"
        req = urllib.request.Request(u, headers={"User-Agent": "NitinAlgo/1.0"})
        with urllib.request.urlopen(req, timeout=5) as resp:
            obj = json.loads(resp.read().decode("utf-8"))
            for item in (obj.get("result") or []):
                sym = str(item.get("symbol") or "").strip().upper()
                px = float(item.get("mark_price") or item.get("close") or 0.0)
                if sym and px > 0:
                    out[sym] = px
    except Exception:
        pass
    return out

def build_delta_same_to_same_orders(customer_id: int, base_orders: list) -> dict:
    tickers = _live_delta_tickers()
    live_pos = []
    try:
        pr = delta_tenant.positions_for_customer(customer_id) or {}
        live_pos = pr.get("positions") or []
    except Exception:
        live_pos = []

    fills = []
    try:
        creds = tenant_orders._credentials(customer_id, "delta")
        sc, res = delta_tenant._request("GET", "/v2/fills", query="page_size=60", creds=creds)
        if sc in (200, 201) and isinstance(res, dict):
            fills = res.get("result") or []
    except Exception:
        fills = []

    enriched = []
    buy_c = sell_c = b1_buy = b2_sell = win_c = loss_c = 0
    tot_prof = tot_loss = real_pnl = open_pnl = 0.0

    for p in live_pos:
        sz = float(p.get("signed_size") or p.get("size") or 0.0)
        if abs(sz) <= 0: continue
        sym = str(p.get("product_symbol") or p.get("symbol") or "BTCUSD").upper()
        ep = float(p.get("entry_price") or 0.0)
        mp = float(tickers.get(sym) or p.get("mark_price") or ep)
        upnl = float(p.get("unrealized_pnl") or 0.0)
        open_pnl += upnl
        is_long = sz > 0
        if is_long: buy_c += 1; b1_buy += 1
        else: sell_c += 1; b2_sell += 1
        pct = round(((mp - ep) / ep * 100.0 * (1 if is_long else -1)), 2) if ep > 0 else 0.0
        enriched.append({"intent_id": f"delta-pos-{sym}", "exchange_order_id": f"DELTA-POS-{sym}", "exchange": "delta", "symbol": sym, "side": "BUY" if is_long else "SELL", "direction": "LONG" if is_long else "SHORT", "quantity": abs(sz), "applied_qty": abs(sz), "entry_price": ep, "avg_price": ep, "mark_price": mp, "tp_price": round(ep * (1.038 if is_long else 0.962), 6), "sl_price": round(ep * (0.99 if is_long else 1.01), 6), "profit_pct": max(0.0, pct), "loss_pct": abs(min(0.0, pct)), "unrealized_pnl": round(upnl, 4), "realized_pnl": 0.0, "state": "FILLED", "source": "bot1_long" if is_long else "bot2_short", "created_at": int(time.time())})

    seen = set()
    for fl in fills:
        oid_s = str(fl.get("order_id") or fl.get("id") or "")
        if oid_s in seen: continue
        seen.add(oid_s)
        sd = str(fl.get("side") or "BUY").upper()
        if sd == "BUY": buy_c += 1; b1_buy += 1
        else: sell_c += 1; b2_sell += 1
        ep = float(fl.get("price") or 0.0)
        su = str(fl.get("product_symbol") or "BTCUSD").upper()
        mp = float(tickers.get(su) or ep)
        meta = fl.get("meta_data") or {}
        rpnl = float(fl.get("realized_pnl") or meta.get("pnl") or 0.0)
        if rpnl > 0: win_c += 1; tot_prof += rpnl
        elif rpnl < 0: loss_c += 1; tot_loss += abs(rpnl)
        real_pnl += rpnl
        enriched.append({"intent_id": oid_s, "exchange_order_id": oid_s, "exchange": "delta", "symbol": su, "side": sd, "direction": "LONG" if sd == "BUY" else "SHORT", "quantity": abs(float(fl.get("size") or 0.0)), "applied_qty": abs(float(fl.get("size") or 0.0)), "entry_price": ep, "avg_price": ep, "mark_price": mp, "tp_price": round(ep * (1.038 if sd == "BUY" else 0.962), 6), "sl_price": round(ep * (0.99 if sd == "BUY" else 1.01), 6), "realized_pnl": round(rpnl, 4), "state": "FILLED", "source": "bot1_long" if sd == "BUY" else "bot2_short", "created_at": int(time.time())})

    for o in (base_orders or []):
        oid_s = str(o.get("exchange_order_id") or o.get("intent_id") or "")
        if not oid_s or oid_s in seen: continue
        seen.add(oid_s)
        sd = str(o.get("side") or "BUY").upper()
        if sd == "BUY": buy_c += 1; b1_buy += 1
        else: sell_c += 1; b2_sell += 1
        enriched.append(o)

    tot_t = win_c + loss_c
    return {"status": "ok", "exchange": "delta", "connected_exchanges": ["delta"], "orders": enriched[:60], "summary": {"exchange": "delta", "total_trades": tot_t, "winning_trades": win_c, "losing_trades": loss_c, "buy_orders": buy_c, "sell_orders": sell_c, "bot1_buy_orders": b1_buy, "bot2_sell_orders": b2_sell, "winning_bot": "BOT 1 (LONG)" if b1_buy >= b2_sell else "BOT 2 (SHORT)", "losing_bot": "BOT 2 (SHORT)" if b1_buy >= b2_sell else "BOT 1 (LONG)", "total_profit": round(tot_prof, 4), "total_loss": round(tot_loss, 4), "win_rate": round((win_c / tot_t * 100.0), 1) if tot_t > 0 else 0.0, "loss_rate": round((loss_c / tot_t * 100.0), 1) if tot_t > 0 else 0.0, "profit_factor": round((tot_prof / tot_loss), 2) if tot_loss > 0 else round(tot_prof, 2), "avg_profit": round((real_pnl / tot_t), 4) if tot_t > 0 else 0.0, "realized_pnl": round(real_pnl, 4), "open_pnl": round(open_pnl, 4), "tp_pct": DEFAULT_TP_PCT, "sl_pct": DEFAULT_SL_PCT}}
