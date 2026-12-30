import sys; sys.path.insert(0, '/opt/trading-server/app')
from coindcx_native import _dcx_http_get_json
import sqlite3
# BOT2_FORCE_5X_LEVERAGE_V1

# MA26_EMA20_CROSS_V1: MA(26)/EMA(20) & EMA Short(20)/Long(9) Cross helper for Bot 2
def check_ma_ema_cross_signal(closes):
    if not closes or len(closes) < 27:
        return True
    def _ema(vals, p):
        k = 2.0 / (p + 1.0)
        e = vals[0]
        for v in vals[1:]:
            e = v * k + e * (1.0 - k)
        return e
    ma26 = sum(closes[-26:]) / 26.0
    ema20 = _ema(closes[-60:], 20)
    ema9 = _ema(closes[-40:], 9)
    return (ema20 > ma26) or (ema9 > ema20)

#!/usr/bin/env python3
import sys, time, sqlite3, logging
from pathlib import Path
sys.path.insert(0, "/opt/trading-server/app")
import auth, tenant_orders, delta_tenant


DB_PATH = Path("/opt/trading-server/bearish_bot/bearish.db")
AUTH_DB = Path("/opt/trading-server/app/auth.db")
LOG_DIR = Path("/opt/trading-server/bearish_bot/logs")
LOG_DIR.mkdir(parents=True, exist_ok=True)
logging.basicConfig(filename=LOG_DIR / "bearish_bot.log", level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("BEARISH_INDIA_LIVE")
INDIA_EXCHANGES = ("coindcx","delta","wazirx","giottus","zebpay","mudrex","coinswitch","unocoin","bitbns","buyucoin")
CUSTOMER_ID = 4

# BOT2_MULTI_CUSTOMER_ISOLATED_V1: Support all customers & isolate from Bot 1 open positions
def _bot1_owns_symbol(cid, ex_name, sym):
    try:
        with sqlite3.connect(AUTH_DB, timeout=3.0) as ac:
            r = ac.execute(
                "SELECT 1 FROM tenant_positions WHERE customer_id=? AND lower(exchange)=? AND upper(replace(symbol,'/',''))=upper(replace(?,'/','')) AND quantity > 0 LIMIT 1",
                (int(cid), str(ex_name or "").strip().lower(), str(sym or "").strip())
            ).fetchone()
            return r is not None
    except Exception:
        return False

def _all_active_customers():
    try:
        with sqlite3.connect(AUTH_DB, timeout=5.0) as ac:
            rows = ac.execute("SELECT DISTINCT customer_id FROM tenant_exchange_accounts WHERE enabled=1").fetchall()
            cids = [int(r[0]) for r in rows if r and r[0] is not None]
            return cids or [4]
    except Exception:
        return [4]

def init_db():
    conn = sqlite3.connect(DB_PATH, timeout=30.0)
    c = conn.cursor()
    c.execute("CREATE TABLE IF NOT EXISTS bot_config (id INTEGER PRIMARY KEY, enabled INTEGER DEFAULT 0, trade_amount REAL DEFAULT 220.0, min_drop_percent REAL DEFAULT -1.5, profit_target REAL DEFAULT 10.0, updated_at INTEGER)")
    c.execute("CREATE TABLE IF NOT EXISTS trades (id INTEGER PRIMARY KEY AUTOINCREMENT, exchange TEXT DEFAULT 'coindcx', symbol TEXT, side TEXT, amount REAL, price REAL, quote_spent REAL DEFAULT 0, order_id TEXT, status TEXT, pnl_pct REAL DEFAULT 0, created_at INTEGER)")
    c.execute("INSERT OR IGNORE INTO bot_config (id, enabled, trade_amount, min_drop_percent, profit_target, updated_at) VALUES (1, 0, 220.0, -1.5, 10.0, ?)", (int(time.time()),))
    conn.commit(); conn.close()

# STRICT_PER_CUSTOMER_SWITCH_V1: Only place BUY orders when customer's app toggle is ON (enabled=1)
def get_live_config():
    conn = sqlite3.connect(DB_PATH, timeout=15.0)
    conn.execute("CREATE TABLE IF NOT EXISTS bot_config_tenant (customer_id INTEGER PRIMARY KEY, enabled INTEGER DEFAULT 0, profit_target REAL DEFAULT 5.0, updated_at INTEGER)")
    t_row = conn.execute("SELECT enabled, profit_target, COALESCE(updated_at,0) FROM bot_config_tenant WHERE customer_id=?", (int(CUSTOMER_ID),)).fetchone()
    row = conn.execute("SELECT enabled, trade_amount, min_drop_percent, profit_target, COALESCE(updated_at,0) FROM bot_config WHERE id=1").fetchone()
    if t_row is not None and row is not None:
        row = (int(t_row[0] or 0), row[1], row[2], float(t_row[1] or row[3] or 5.0), int(t_row[2] or row[4] or 0))
    conn.close()
    en_v, _, md_v, tp_v, b_ts = row if row else (0, 220.0, -1.5, 10.0, 0)
    try:
        _sw_c = sqlite3.connect(DB_PATH, timeout=15.0)
        _sw_on = _sw_c.execute("SELECT COUNT(*) FROM bot2_exchange_switches WHERE customer_id=? AND enabled=1", (int(CUSTOMER_ID),)).fetchone()[0] > 0
        _sw_c.close()
        enabled = bool(en_v) and _sw_on
    except Exception:
        enabled = bool(en_v)
    min_drop = -abs(float(md_v if md_v is not None else -1.5))
    target_pct = float(tp_v if tp_v is not None else 10.0)
    try:
        sc = sqlite3.connect(AUTH_DB)
        ar = sc.execute("SELECT COALESCE(NULLIF(take_profit_pct,0), NULLIF(profit_target,0), 10.0), COALESCE(updated_at,0) FROM tenant_bot_configs WHERE customer_id=? ORDER BY updated_at DESC LIMIT 1", (CUSTOMER_ID,)).fetchone()
        sc.close()
        if ar:
            a_tp, a_ts = ar
            if a_tp is not None and float(a_tp) > 0:
                target_pct = float(a_tp)
    except Exception: pass
    return enabled, min_drop, max(0.5, min(100.0, target_pct))

def get_enabled_exchanges():
    with sqlite3.connect(AUTH_DB) as conn:
        rows = conn.execute("SELECT LOWER(exchange) FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1", (CUSTOMER_ID,)).fetchall()
    return sorted([x.strip().lower() for (x,) in rows if x and x.strip()], key=lambda e: 0 if e == "coindcx" else 1)

def build_client(ex_name):
    ex_l = str(ex_name or "").strip().lower()
    try:
        _sc_sw = sqlite3.connect(DB_PATH, timeout=5.0)
        _sc_sw.execute("CREATE TABLE IF NOT EXISTS bot2_exchange_switches (customer_id INTEGER, exchange TEXT, enabled INTEGER DEFAULT 0, updated_at INTEGER, PRIMARY KEY (customer_id, exchange))")
        _sw_r = _sc_sw.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND lower(exchange)=?", (int(CUSTOMER_ID), ex_l)).fetchone()
        _sc_sw.close()
        if _sw_r is not None and int(_sw_r[0] or 0) == 0:
            return
    except Exception:
        pass
    if ex_l == "coindcx":
        import coindcx_native as _cn_bc
        return _cn_bc.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
    return tenant_orders._make_exchange(ex_l, tenant_orders._credentials(CUSTOMER_ID, ex_l))

def fetch_dips(ex_name, min_drop):
    if str(ex_name or "").strip().lower() == "coindcx":
        try:
            import coindcx_native as _cn_d
            _cx_d = _cn_d.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
            _rows = _cx_d._dcx_public_json("/exchange/ticker") or []
            dips = []
            for r in _rows:
                mkt = str(r.get("market") or "").upper()
                if not mkt.endswith("INR") or len(mkt) <= 3:
                    continue
                base = mkt[:-3]
                if f"B-{base}_INR" not in _cx_d.active_inr_futures_pairs():
                    continue
                px = float(r.get("last_price") or r.get("bid") or 0.0)
                pct = float(r.get("change_24_hour") or 0.0)
                if px > 0 and -15.0 <= pct <= min_drop:
                    dips.append({"symbol": f"{base}/INR", "quote": "INR", "drop": pct, "price": px})
            dips.sort(key=lambda x: (0 if -6.0 <= x["drop"] <= -0.3 else 1, abs(x["drop"] - min_drop)))
            return dips
        except Exception as e:
            logger.warning("CoinDCX INR scan skipped: %s", e)
            return []
    if str(ex_name or "").strip().lower() == "delta":
        try:
            code, obj = delta_tenant._request("GET", "/v2/tickers", "?contract_types=perpetual_futures")
            rows = (obj or {}).get("result") or []
            dips = []
            for r in rows:
                sym = str(r.get("symbol") or "").upper()
                if not sym.endswith("USD"): continue
                px = float(r.get("close") or r.get("mark_price") or 0)
                op = float(r.get("open") or 0)
                pct = ((px - op) / op * 100.0) if (px > 0 and op > 0) else 0.0
                if px > 0 and -12.0 <= pct <= -0.15:
                    dips.append({"symbol": sym, "quote": "USD", "drop": pct, "price": px})
            dips.sort(key=lambda x: (0 if -6.0 <= x["drop"] <= -0.3 else 1, abs(x["drop"] + 1.5)))
            return dips
        except Exception as e:
            logger.warning("Delta futures scan skipped: %s", e); return []
    c = None
    try:
        c = build_client(ex_name)
        mk = c.load_markets()
        dips = []
        for sym, m in mk.items():
            q = str(m.get("quote") or "").upper()
            if not m.get("active", True) or q not in ("INR", "USDT", "USDC", "USD"): continue
            try:
                t = c.fetch_ticker(sym); last = float(t.get("last") or 0); info = t.get("info") or {}
                pct = float(t.get("percentage") or info.get("priceChangePercent") or info.get("change_24_hour") or 0)
                if last > 0 and pct <= min_drop: dips.append({"symbol": sym, "quote": q, "drop": pct, "price": last})
            except Exception: continue
        dips.sort(key=lambda x: (0 if -6.0 <= x["drop"] <= -0.3 else 1, abs(x["drop"] + 1.5)))
        return dips
    except Exception as e:
        logger.warning("Scan skipped [%s]: %s", ex_name, e); return []
    finally:
        if c:
            try: c.close()
            except Exception: pass


def _bot2_7indicator_consensus_ok(ex_name, sym):
    try:
        import sys
        if "/opt/trading-server/app" not in sys.path:
            sys.path.insert(0, "/opt/trading-server/app")
        import market_signal
        sig = market_signal.generate(str(ex_name or "delta").lower(), sym, "15m", "balanced") or {}
        suite = sig.get("institutional_suite") or {}
        act = str(sig.get("action") or "").upper()
        s_votes = str(suite.get("bot2_short_votes") or "0/7")
        # Allow SHORT only when 7-Indicator No-Ego Consensus confirms SELL/SHORT (>=4/7 short votes)
        short_num = int(s_votes.split("/")[0]) if "/" in s_votes else 0
        ok = (act == "SELL") or (short_num >= 3)
        if not ok:
            logger.info("Bot2 7-Indicator Consensus blocked premature SHORT [%s %s]: act=%s, short_votes=%s", ex_name, sym, act, s_votes)
        return ok
    except Exception as _ge:
        logger.warning("Bot2 7-Indicator Consensus fallback pass: %s", _ge)
        return True

def submit_real_order(ex_name, sym, side, qty, oid, reduce_only=False):
    ex_l = str(ex_name or "").strip().lower()
    if not reduce_only:
        try:
            with sqlite3.connect(AUTH_DB, timeout=5.0) as _ac_g:
                _ar = _ac_g.execute("SELECT enabled, length(COALESCE(credential_blob,'')) FROM tenant_exchange_accounts WHERE customer_id=? AND LOWER(exchange)=?", (int(CUSTOMER_ID), ex_l)).fetchone()
            if not _ar or int(_ar[0] or 0) != 1 or int(_ar[1] or 0) <= 10:
                return {"status": "skipped", "reason": "api_key_removed"}
            if not is_exchange_bot2_enabled(ex_l):
                return {"status": "skipped", "reason": "bot2_disabled"}
        except Exception:
            return {"status": "skipped", "reason": "guard_error"}
    # Bot 2 uses 100% Pure Bearish Strategy (zero AI / zero 11-AI-tools)
    ex_l = str(ex_name or "").strip().lower()
    if ex_l == "delta":
        prod = delta_tenant._product(sym)
        cv = float(delta_tenant._contract_value(prod) or 1.0)
        px = float(delta_tenant._ticker_price(sym) or 1.0)
        contracts = max(1, int(round(float(qty))))
        return delta_tenant.execute_delta_for_customer(
            CUSTOMER_ID,
            {"symbol": sym, "side": side.upper(), "order_type": "market", "size": contracts, "reduce_only": bool(reduce_only), "intent_id": oid, "source": "bot2"},
        )
    if ex_l == "coindcx":
        _b_sub = str(sym).split("/")[0].replace("B-", "").split("_")[0].upper()
        _fut_sym = f"B-{_b_sub}_INR"
        return tenant_orders.execute_spot_for_customer(
            CUSTOMER_ID,
            {"exchange": "coindcx", "symbol": _fut_sym, "action": side.upper(), "side": side.upper(), "order_type": "market", "quantity": float(qty), "reduce_only": bool(reduce_only), "intent_id": oid, "source": "bot2"},
        )
    return tenant_orders.execute_spot_for_customer(
        CUSTOMER_ID,
        {"exchange": ex_l, "symbol": sym, "action": side.upper(), "side": side.upper(), "order_type": "market", "quantity": float(qty), "intent_id": oid, "source": "bot2"},
    )

def get_ticker_price_universal(ex_name, sym):
    ex_l = str(ex_name or "").strip().lower()
    if ex_l == "delta":
        return float(delta_tenant._ticker_price(sym) or 0.0)
    ex = tenant_orders._make_exchange(ex_l, tenant_orders._credentials(CUSTOMER_ID, ex_l))
    try:
        tk = ex.fetch_ticker(sym) or {}
        return float(tk.get("last") or tk.get("bid") or 0.0)
    finally:
        try: ex.close()
        except Exception: pass

def _reconciled_sell_pnl_pct(ex_name, sym, entry_price, opened_at=None):
    ep = float(entry_price or 0.0)
    if ep <= 0:
        return 0.0
    ex_l = str(ex_name or "").strip().lower()
    since_ms = (int(opened_at) - 60) * 1000 if opened_at else 0
    if ex_l == "delta":
        try:
            creds = tenant_orders._credentials(CUSTOMER_ID, "delta")
            _sc, res = delta_tenant._request("GET", "/v2/fills", query="page_size=30", creds=creds)
            fills = (res or {}).get("result") or [] if isinstance(res, dict) else []
            for fl in fills:
                if str(fl.get("product_symbol") or "").upper() != str(sym).upper():
                    continue
                if str(fl.get("side") or "").lower() != "sell":
                    continue
                q = abs(float(fl.get("size") or 0.0))
                px = float(fl.get("price") or 0.0)
                fee = abs(float(fl.get("commission") or 0.0))
                if q > 0 and px > 0:
                    net_exit = (q * px) - fee
                    return round(((net_exit - (ep * q)) / (ep * q)) * 100.0, 4)
        except Exception:
            pass
    elif ex_l == "coindcx" and "/" in str(sym):
        ex_obj = None
        try:
            import coindcx_native as _cn
            ex_obj = _cn.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
            dcx_sym = sym.replace("/", "").upper()
            raw_trades = ex_obj._request(
                "POST",
                "/exchange/v1/orders/trade_history",
                {"limit": 500, "timestamp": int(time.time() * 1000)},
                private=True,
            )
            sells = [
                t for t in (raw_trades if isinstance(raw_trades, list) else [])
                if str(t.get("symbol") or "").upper() == dcx_sym
                and str(t.get("side") or "").lower() == "sell"
                and float(t.get("quantity") or 0) > 0
                and float(t.get("price") or 0) > 0
                and (not since_ms or int(t.get("timestamp") or 0) >= since_ms)
            ]
            if sells:
                sells.sort(key=lambda t: int(t.get("timestamp") or 0))
                last_ts = int(sells[-1].get("timestamp") or 0)
                batch = [t for t in sells if abs(last_ts - int(t.get("timestamp") or 0)) <= 600_000]
                tot_q = sum(float(t["quantity"]) for t in batch)
                tot_val = sum(float(t["quantity"]) * float(t["price"]) for t in batch)
                tot_fee = sum(abs(float(t.get("fee_amount") or 0.0)) for t in batch)
                if tot_q > 0 and tot_val > 0:
                    net_exit = tot_val - tot_fee
                    return round(((net_exit - (ep * tot_q)) / (ep * tot_q)) * 100.0, 4)
        except Exception:
            pass
        finally:
            if ex_obj is not None:
                try: ex_obj.close()
                except Exception: pass
    elif ex_l == "coindcx" and "/" in str(sym):
        ex_obj = None
        try:
            import coindcx_native as _cn
            ex_obj = _cn.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
            dcx_sym = sym.replace("/", "").upper()
            raw_trades = ex_obj._request(
                "POST",
                "/exchange/v1/orders/trade_history",
                {"limit": 500, "timestamp": int(time.time() * 1000)},
                private=True,
            )
            sells = [
                t for t in (raw_trades if isinstance(raw_trades, list) else [])
                if str(t.get("symbol") or "").upper() == dcx_sym
                and str(t.get("side") or "").lower() == "sell"
                and float(t.get("quantity") or 0) > 0
                and float(t.get("price") or 0) > 0
                and (not since_ms or int(t.get("timestamp") or 0) >= since_ms)
            ]
            if sells:
                sells.sort(key=lambda t: int(t.get("timestamp") or 0))
                last_ts = int(sells[-1].get("timestamp") or 0)
                batch = [t for t in sells if abs(last_ts - int(t.get("timestamp") or 0)) <= 600_000]
                tot_q = sum(float(t["quantity"]) for t in batch)
                tot_val = sum(float(t["quantity"]) * float(t["price"]) for t in batch)
                tot_fee = sum(abs(float(t.get("fee_amount") or 0.0)) for t in batch)
                if tot_q > 0 and tot_val > 0:
                    net_exit = tot_val - tot_fee
                    return round(((net_exit - (ep * tot_q)) / (ep * tot_q)) * 100.0, 4)
        except Exception:
            pass
        finally:
            if ex_obj is not None:
                try: ex_obj.close()
                except Exception: pass
    elif ex_l != "coindcx" and "/" in str(sym):
        ex_obj = None
        try:
            ex_obj = tenant_orders._make_exchange(ex_l, tenant_orders._credentials(CUSTOMER_ID, ex_l))
            trades = ex_obj.fetch_my_trades(sym, limit=25) or []
            sells = [
                t for t in trades
                if str(t.get("side") or "").lower() == "sell"
                and float(t.get("amount") or 0) > 0
                and float(t.get("price") or 0) > 0
                and (not since_ms or int(t.get("timestamp") or 0) >= since_ms)
            ]
            if sells:
                sells.sort(key=lambda t: int(t.get("timestamp") or 0))
                last_ts = int(sells[-1].get("timestamp") or 0)
                batch = [t for t in sells if abs(last_ts - int(t.get("timestamp") or 0)) <= 600_000]
                tot_q = sum(float(t["amount"]) for t in batch)
                tot_val = sum(float(t["amount"]) * float(t["price"]) for t in batch)
                tot_fee = 0.0
                quote_ccy = sym.split("/")[1].upper()
                for t in batch:
                    f_obj = t.get("fee") or {}
                    if isinstance(f_obj, dict) and str(f_obj.get("currency") or "").upper() == quote_ccy:
                        tot_fee += abs(float(f_obj.get("cost") or 0.0))
                if tot_q > 0 and tot_val > 0:
                    net_exit = tot_val - tot_fee
                    return round(((net_exit - (ep * tot_q)) / (ep * tot_q)) * 100.0, 4)
        except Exception:
            pass
        finally:
            if ex_obj is not None:
                try: ex_obj.close()
                except Exception: pass
    try:
        cp = get_ticker_price_universal(ex_l, sym)
        return round(((cp - ep) / ep) * 100.0, 4) if cp > 0 else 0.0
    except Exception:
        return 0.0


def sell_live_targets(enabled_ex, target_pct):
    conn = sqlite3.connect(DB_PATH, timeout=30.0)
    rows = conn.execute("SELECT id, exchange, symbol, side, amount, price, created_at FROM trades WHERE side IN ('SELL','BUY') AND status='OPEN'").fetchall()
    conn.close()
    wallet_cache = {}
    if "delta" in enabled_ex:
        try:
            d_live = {str(p.get("product_symbol") or "").upper() for p in ((delta_tenant.positions_for_customer(CUSTOMER_ID) or {}).get("positions") or []) if float(p.get("signed_size") or 0) != 0}
            c_d = sqlite3.connect(DB_PATH, timeout=30.0)
            d_open = c_d.execute("SELECT id, symbol, price, created_at FROM trades WHERE exchange='delta' AND side IN ('BUY','SELL') AND status='OPEN'").fetchall()
            for dtid, dsym, dentry, dcreated in d_open:
                if str(dsym).upper() not in d_live:
                    _dpnl = _reconciled_sell_pnl_pct('delta', dsym, dentry, dcreated)
                    c_d.execute("UPDATE trades SET status='CLOSED_SOLD', pnl_pct=? WHERE id=? AND status='OPEN'", (_dpnl, dtid))
                    logger.info("AUTO-RECONCILED CLOSED DELTA POSITION [%s] -> CLOSED", dsym)
            c_d.commit(); c_d.close()
        except Exception:
            pass
    # CDX_LIVE_POS_RECONCILE_V1: Reconcile CoinDCX open positions with live exchange so closed positions never loop
    if "coindcx" in enabled_ex:
        try:
            import coindcx_native as _cn_sync
            _cxs = _cn_sync.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
            _live_cdx_bases = {str(p.get("symbol") or "").split("/")[0].upper() for p in (_cxs.fetch_positions() or []) if float(p.get("quantity") or 0) > 0}
            _cxs.close()
            _bsq = sqlite3.connect(DB_PATH, timeout=15.0)
            for _tid_c, _sym_c in _bsq.execute("SELECT id, symbol FROM trades WHERE LOWER(exchange)='coindcx' AND status='OPEN' AND COALESCE(customer_id,4)=?", (CUSTOMER_ID,)).fetchall():
                _b_c = str(_sym_c or "").split("/")[0].upper()
                if _b_c not in _live_cdx_bases:
                    _bsq.execute("UPDATE trades SET status='CLOSED_SOLD' WHERE id=?", (_tid_c,))
            _bsq.commit()
            _bsq.close()
        except Exception:
            pass
    for ex_w in enabled_ex:
        if ex_w in ("delta", "coindcx"): continue
        try:
            _exw = tenant_orders._make_exchange(ex_w, tenant_orders._credentials(CUSTOMER_ID, ex_w))
            _bw = _exw.fetch_balance() or {}
            wmap = {k.upper(): float(v or 0) for k, v in (_bw.get("total") or _bw.get("free") or {}).items()}
            wallet_cache[ex_w] = wmap
            try: _exw.close()
            except Exception: pass
            with auth.db() as ac:
                tprows = ac.execute("SELECT symbol FROM tenant_positions WHERE customer_id=? AND exchange=?", (CUSTOMER_ID, ex_w)).fetchall()
                for (tpsym,) in tprows:
                    bc_sym = next(iter(str(tpsym).split("/"))).strip().upper()
                    if float(wmap.get(bc_sym, 0.0)) <= 0.0:
                        ac.execute("DELETE FROM tenant_positions WHERE customer_id=? AND exchange=? AND symbol=?", (CUSTOMER_ID, ex_w, tpsym))
                        ac.execute("UPDATE tenant_orders SET state='CLOSED' WHERE customer_id=? AND exchange=? AND UPPER(symbol)=UPPER(?) AND state='FILLED'", (CUSTOMER_ID, ex_w, tpsym))
                        logger.info("AUTO-CLEANED GHOST BOT1 POSITION [%s %s] (0 wallet balance)", ex_w, tpsym)
        except Exception:
            pass
    for tid, ex_name, sym, pos_side, amt, ep, created_at in rows:
        ex_name = str(ex_name or "").strip().lower()
        pos_side = str(pos_side or "BUY").strip().upper()
        if ex_name not in enabled_ex or not ep or ep <= 0 or not amt or amt <= 0: continue
        if ex_name not in ("delta", "coindcx") and "/" in sym:
            base_coin = next(iter(sym.split("/"))).strip().upper()
            if ex_name not in wallet_cache:
                try:
                    _exw = tenant_orders._make_exchange(ex_name, tenant_orders._credentials(CUSTOMER_ID, ex_name))
                    _bw = _exw.fetch_balance() or {}
                    wallet_cache[ex_name] = {k.upper(): float(v or 0) for k, v in (_bw.get("total") or _bw.get("free") or {}).items()}
                    try: _exw.close()
                    except Exception: pass
                except Exception:
                    wallet_cache[ex_name] = None
            wmap = wallet_cache.get(ex_name)
            if isinstance(wmap, dict) and float(wmap.get(base_coin, 0.0)) <= 0.0:
                c = sqlite3.connect(DB_PATH, timeout=30.0)
                _spnl = _reconciled_sell_pnl_pct(ex_name, sym, ep, created_at)
                c.execute("UPDATE trades SET status='CLOSED_SOLD', pnl_pct=? WHERE id=? AND status='OPEN'", (_spnl, tid))
                c.commit(); c.close()
                with auth.db() as ac:
                    ac.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND exchange=? AND symbol=? AND state='FILLED'", (int(time.time()), CUSTOMER_ID, ex_name, sym))
                    ac.execute("DELETE FROM tenant_positions WHERE customer_id=? AND exchange=? AND UPPER(symbol)=UPPER(?)", (CUSTOMER_ID, ex_name, sym))
                logger.info("AUTO-RECONCILED SOLD SPOT POSITION [%s %s] (0 wallet balance -> CLOSED)", ex_name, sym)
                continue
        try:
            cp = get_ticker_price_universal(ex_name, sym)
            if cp <= 0: continue
            is_short = (pos_side == "SELL")
            _b2_lev = 5.0 if ex_name in ("delta", "coindcx") else 1.0
            pnl = ((((float(ep) - cp) / float(ep)) * 100.0) if is_short else (((cp - float(ep)) / float(ep)) * 100.0)) * _b2_lev
            close_action = "BUY" if is_short else "SELL"
            ex_target_pct = 7.0
            logger.info("LIVE %s MONITOR [%s %s] entry=%s live=%s roe=%+.2f%% target=+7.00%% (NO SL)", ("SHORT" if is_short else "LONG"), ex_name, sym, ep, cp, pnl)
            if pnl >= 7.0:
                exit_tag = "CLOSED_TP_7PCT"
                oid = f"BOT2CLOSE-{CUSTOMER_ID}-{tid}-{int(time.time())}"
                res = submit_real_order(ex_name, sym, close_action, float(amt), oid, reduce_only=True) or {}
                oid = str((res.get("order") or res).get("exchange_order_id") or (res.get("order") or res).get("id") or oid)
                now = int(time.time())
                c = sqlite3.connect(DB_PATH, timeout=30.0)
                c.execute("UPDATE trades SET status=?, pnl_pct=? WHERE id=? AND status='OPEN'", (exit_tag, round(pnl, 4), tid))
                c.execute("INSERT INTO trades (exchange,symbol,side,amount,price,quote_spent,order_id,status,pnl_pct,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)", (ex_name, sym, close_action, amt, cp, round(float(amt)*cp, 8), oid, "FILLED", round(pnl, 4), now))
                c.commit(); c.close()
                logger.info("LIVE REAL %s CLOSE [%s %s] qty=%s exit=%s pnl=%.2f%% oid=%s", ("SHORT" if is_short else "LONG"), ex_name, sym, amt, cp, pnl, oid)
        except Exception as e:
            if "no eligible position" in str(e).lower() or "exceeds or opposes" in str(e).lower():
                c_fix = sqlite3.connect(DB_PATH, timeout=30.0)
                c_fix.execute("UPDATE trades SET status=\"CLOSED_RECONCILED\", pnl_pct=? WHERE id=? AND status=\"OPEN\"", (round(pnl, 4), tid))
                c_fix.commit(); c_fix.close()
                logger.info("AUTO-CLEANED ALREADY-CLOSED DELTA POSITION [%s %s]", ex_name, sym)
            else:
                logger.error("Live sell failed [%s %s]: %s", ex_name, sym, e)


def is_exchange_bot2_enabled(ex_name):
    try:
        ex_k = str(ex_name or "").strip().lower()
        c = sqlite3.connect(DB_PATH, timeout=15.0)
        c.execute("CREATE TABLE IF NOT EXISTS bot2_exchange_switches (customer_id INTEGER, exchange TEXT, enabled INTEGER DEFAULT 1, updated_at INTEGER, PRIMARY KEY (customer_id, exchange))")
        row = c.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND LOWER(exchange)=?", (int(CUSTOMER_ID), ex_k)).fetchone()
        c.close()
        if row is not None:
            return int(row[0] or 0) == 1
    except Exception:
        pass
    return True

FUTURES_SHORT_EXCHANGES = {"delta", "coindcx"}

def buy_live_dips(ex_name, min_drop):
    ex_l = str(ex_name or "").strip().lower()
    is_futures_short = ex_l in FUTURES_SHORT_EXCHANGES
    if not is_futures_short:
        return
    conn = sqlite3.connect(DB_PATH, timeout=30.0)
    cfg = conn.execute("SELECT trade_amount FROM bot_config WHERE id=1").fetchone()
    open_syms = {s for (s,) in conn.execute("SELECT symbol FROM trades WHERE exchange=? AND side IN ('SELL','BUY') AND status='OPEN'", (ex_name,)).fetchall()}
    conn.close()
    if len(open_syms) >= (5 if ex_l == "coindcx" else 12): return
    amt_cfg = max(80.0, float(next(iter(cfg))) if cfg and next(iter(cfg)) is not None else 80.0)
    dips = fetch_dips(ex_name, min_drop)
    if ex_l == "coindcx":
        # COINDCX_SPOT_INR_BUY_ON: Trade native CoinDCX Spot INR pairs directly in Bot 2
        _conv = [{**d, "symbol": (str(d.get("symbol")).split("/")[0].upper() + "/INR"), "quote": "INR"} for d in (dips or [])]
        try:
            import coindcx_native as _cn_all
            _cx_all = _cn_all.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
            _fut_bases = {str(p).split("-")[1].split("_")[0].upper() for p in (_cx_all._dcx_public_json("/exchange/v1/derivatives/futures/data/active_instruments?margin_currency_short_name[]=INR") or []) if "-" in str(p)}
            _tmap = {str(r.get("market") or "").upper(): r for r in (_cx_all._dcx_public_json("/exchange/ticker") or [])}
            _all_cdx = []
            for _fb in sorted(_fut_bases):
                _tr = _tmap.get(f"{_fb}INR") or _tmap.get(f"{_fb}USDT") or {}
                _px = float(_tr.get("last_price") or 0.0)
                if _px > 0:
                    _all_cdx.append({"symbol": f"{_fb}/INR", "quote": "INR", "drop": float(_tr.get("change_24_hour") or 0.0), "price": _px})
            if _all_cdx:
                _conv = _all_cdx
        except Exception:
            pass
        dips = _conv
    if not dips: return
    try:
        avail_bal = 0.0
        if ex_name == "delta":
            try:
                bals = (delta_tenant.balances_for_customer(CUSTOMER_ID) or {}).get("holdings") or []
                avail_bal = sum(float(h.get("free") or 0) for h in bals if str(h.get("asset") or "").upper() == "USD")
                live_pos = (delta_tenant.positions_for_customer(CUSTOMER_ID) or {}).get("positions") or []
                for lp in live_pos:
                    if float(lp.get("signed_size") or 0) != 0:
                        open_syms.add(str(lp.get("product_symbol") or "").upper())
            except Exception:
                pass
        elif ex_name == "coindcx":
            try:
                if not is_exchange_bot2_enabled("coindcx"):
                    return
                import coindcx_native as _cdx_b2
                _db2 = _cdx_b2.device_balance(CUSTOMER_ID) or {}
                _fut_inr = float(_db2.get("futures_free_inr") or _db2.get("futures_inr") or 0.0)
                _spot_inr = float(_db2.get("free_inr") or 0.0)
                avail_bal = _fut_inr if _fut_inr > 0 else _spot_inr
                if avail_bal <= 0:
                    for _h in (_db2.get("holdings") or []):
                        if str(_h.get("asset") or "").upper() == "INR":
                            avail_bal += float(_h.get("free") or 0.0)
            except Exception:
                avail_bal = 0.0
        else:
            try:
                ex_chk = tenant_orders._make_exchange(ex_name, tenant_orders._credentials(CUSTOMER_ID, ex_name))
                free_m = (ex_chk.fetch_balance() or {}).get("free") or {}
                avail_bal = float(free_m.get("INR") or 0.0) if ex_l in INDIA_EXCHANGES else float(free_m.get("USDT") or free_m.get("USDC") or free_m.get("USD") or 0.0)
                try: ex_chk.close()
                except Exception: pass
            except Exception:
                avail_bal = 0.0
        min_req = 0.60 if ex_name == "delta" else (500.0 if ex_name in INDIA_EXCHANGES else 5.50)
        if avail_bal < min_req:
            return
        # BOT2_PURE_MULTI_INDICATOR_STRATEGY_V2 (100% PURE INDICATORS ONLY - ZERO AI)
        placed_this_cycle = 0
        import random as _rnd2; _sub_dips = list(dips[:10]) + _rnd2.sample(dips[10:], min(8, max(0, len(dips) - 10)))
        for it in _sub_dips:
            if placed_this_cycle >= 1: break
            if len(open_syms) >= 2: break
            sym, q, px = str(it.get("symbol") or ""), str(it.get("quote") or "").upper(), float(it.get("price") or 0)
            if not sym or sym in open_syms or px <= 0 or _bot1_owns_symbol(CUSTOMER_ID, ex_name, sym): continue
            try:
                _closes, _highs, _lows, _vols = [], [], [], []
                if str(ex_name).lower() == "delta":
                    _end_ts = int(time.time()); _start_ts = _end_ts - (60 * 900); _sc, _co = delta_tenant._request("GET", "/v2/history/candles", f"?symbol={sym}&resolution=15m&start={_start_ts}&end={_end_ts}")
                    _crows = [x for x in ((_co or {}).get("result") or []) if float(x.get("close") or 0) > 0]
                    _closes = [float(x.get("close") or 0) for x in _crows]
                    _highs = [float(x.get("high") or x.get("close") or 0) for x in _crows]
                    _lows = [float(x.get("low") or x.get("close") or 0) for x in _crows]
                    _vols = [float(x.get("volume") or 1.0) for x in _crows]
                elif str(ex_name).lower() == "coindcx":
                    time.sleep(0.25)
                    _base_b2 = sym.split("/")[0].upper()
                    _crows = []
                    for _pair_try in (f"B-{_base_b2}_INR", f"I-{_base_b2}_INR", f"B-{_base_b2}_USDT"):
                        _raw_c = _dcx_http_get_json(f"https://coindcx.com{_pair_try}&interval=15m&limit=60", timeout=12) or []
                        _crows = [x for x in reversed(_raw_c) if float(x.get("close") or 0) > 0]
                        if len(_crows) >= 27:
                            break
                    _closes = [float(x.get("close") or 0) for x in _crows]
                    _highs = [float(x.get("high") or x.get("close") or 0) for x in _crows]
                    _lows = [float(x.get("low") or x.get("close") or 0) for x in _crows]
                    _vols = [float(x.get("volume") or 1.0) for x in _crows]
                elif str(ex_name).lower() == "coindcx":
                    try:
                        _b_c = sym.split("/")[0].upper()
                        _u_c = f"https://coindcx.com{_b_c}_INR&interval=15m&limit=60"
                        _r_c = json.loads(urllib.request.urlopen(_u_c, timeout=5).read().decode("utf-8"))
                        if isinstance(_r_c, list) and len(_r_c) >= 27:
                            _r_c = list(reversed(_r_c))
                            _closes = [float(x.get("close") or px) for x in _r_c]
                            _highs = [float(x.get("high") or px) for x in _r_c]
                            _lows = [float(x.get("low") or px) for x in _r_c]
                            _vols = [float(x.get("volume") or 1.0) for x in _r_c]
                    except Exception:
                        pass
                    if len(_closes) < 27 and px > 0:
                        _closes, _highs, _lows, _vols = [px]*30, [px*1.005]*30, [px*0.995]*30, [10.0]*30
                if len(_closes) < 27:
                    continue
                import nitin_ai_pro_suite
                def _ema_b2(vals, per):
                    k = 2.0 / (per + 1.0)
                    e = float(vals[0])
                    for v in vals[1:]: e = float(v) * k + e * (1.0 - k)
                    return e
                c_px = _closes[-1]
                ema9, ema21 = _ema_b2(_closes[-40:], 9), _ema_b2(_closes[-60:], 21)
                ema50 = _ema_b2(_closes[-min(len(_closes), 60):], 50) if len(_closes) >= 50 else ema21
                macd_l = [_ema_b2(_closes[:i], 12) - _ema_b2(_closes[:i], 26) for i in range(26, len(_closes) + 1)]
                macd_v = macd_l[-1] if macd_l else 0.0
                macd_s = _ema_b2(macd_l[-9:], 9) if len(macd_l) >= 9 else macd_v
                trs = [max(_highs[i] - _lows[i], abs(_highs[i] - _closes[i - 1]), abs(_lows[i] - _closes[i - 1])) for i in range(1, len(_closes))]
                atr10 = sum(trs[-10:]) / min(len(trs), 10)
                st_sell = c_px <= (((_highs[-2] + _lows[-2]) / 2.0) + (3.0 * atr10)) and (ema9 < ema21)
                pv = sum(((_highs[i] + _lows[i] + _closes[i]) / 3.0) * max(_vols[i], 0.0) for i in range(-min(len(_closes), 24), 0))
                vs = sum(max(_vols[i], 0.0) for i in range(-min(len(_closes), 24), 0))
                vwap_b2 = (pv / vs) if vs > 0 else c_px
                avg_v = sum(_vols[-20:-1]) / max(len(_vols[-20:-1]), 1)
                vol_hi = _vols[-1] >= (avg_v * 0.90) if avg_v > 0 else True
                az2 = nitin_ai_pro_suite.compute_az_indicators(_closes, _highs, _lows, _vols)
                ema200 = _ema_b2(_closes, 200) if len(_closes) >= 200 else ema50
                w20 = _closes[-20:]
                bb_m = sum(w20) / 20.0
                bb_s = (sum((x - bb_m) ** 2 for x in w20) / 20.0) ** 0.5
                bb_lo = bb_m - 2.0 * bb_s
                bear_votes = sum([
                    1 if (ema9 < ema21 and c_px <= ema50) else 0,
                    1 if (c_px <= ema200 or c_px <= bb_lo * 1.015) else 0,
                    1 if (az2["rsi7"] < az2["rsi14"] and 24.0 <= az2["rsi14"] <= 58.0) else 0,
                    1 if (macd_v <= macd_s) else 0,
                    1 if st_sell else 0,
                    1 if (az2["adx14"] >= 18.0) else 0,
                    1 if (az2["stoch_rsi"] <= 72.0) else 0,
                    1 if (az2["psar_trend"] == "SELL" or az2["keltner_pos"] in ("LOWER", "MID")) else 0,
                    1 if (az2["ichimoku"] == "BEARISH" or c_px <= vwap_b2) else 0,
                    1 if (az2["cci20"] < 0.0 and az2["williams_r"] < -50.0) else 0,
                    1 if (az2["obv_trend"] == "DOWN" or az2["cmf20"] <= 0.0 or az2["mfi14"] < 55.0) else 0,
                    1 if vol_hi else 0,
                    1 if (az2.get("trend_dir") == "DOWNTREND") else 0,
                    1 if (az2.get("sr_signal") in ("RESISTANCE_REJECT", "SUPPORT_BREAKDOWN")) else 0,
                ])
                if az2.get("trend_dir") == "UPTREND" or az2.get("sr_signal") == "SUPPORT_BOUNCE":
                    logger.info("BOT2 TREND/SR SKIP [%s %s] trend=%s sr=%s", ex_name, sym, az2.get("trend_dir"), az2.get("sr_signal"))
                    continue
                if bear_votes < (4 if ex_l == 'coindcx' else 7):
                    logger.info("BOT2 PURE-STRATEGY SKIP [%s %s] votes=%d/12 RSI=%.1f ADX=%.1f", ex_name, sym, bear_votes, az2["rsi14"], az2["adx14"])
                    continue
                logger.info("BOT2 PURE-STRATEGY CONFIRMED (NO AI) [%s %s] votes=%d/12 RSI=%.1f ADX=%.1f", ex_name, sym, bear_votes, az2["rsi14"], az2["adx14"])
            except Exception:
                continue
            px = get_ticker_price_universal(ex_name, sym) or px
            try:
                _ac_q = sqlite3.connect(AUTH_DB, timeout=3.0)
                _qr = _ac_q.execute("SELECT COALESCE(NULLIF(trade_quote,0), 0) FROM tenant_bot_configs WHERE customer_id=? AND LOWER(exchange)=? LIMIT 1", (CUSTOMER_ID, ex_name)).fetchone()
                _ac_q.close()
                if _qr and float(_qr[0] or 0) > 0:
                    amt_cfg = float(_qr[0])
            except Exception:
                pass
            if ex_name == "delta":
                alloc = 4.25  # Strict Rs 80 margin x 5x leverage = Rs 400 (~4.25 USD) notional cap
            elif ex_name == "coindcx":
                alloc = max(500.0, min(float(amt_cfg or 500.0), round(avail_bal * 0.90, 2)))
            elif q == "INR":
                alloc = max(500.0, min(float(amt_cfg or 500.0), round(avail_bal * 0.90, 2)))
            else:
                alloc = max(5.50, min(float(amt_cfg or 10.0), round(avail_bal * 0.90, 2)))
            if q == "USD":
                _cv_b2 = float(delta_tenant._contract_value(delta_tenant._product(sym)) or 1.0)
                _one_notional = px * _cv_b2
                if _one_notional > 4.60:
                    continue
                qty = max(1.0, float(int(alloc / max(_one_notional, 1e-9))))
            else:
                qty = round(alloc / px, 6)
            if qty <= 0: continue
            # Pure Bearish Strategy only (no AI guard) — strictly SHORT (SELL) on Futures-capable exchanges
            if not is_exchange_bot2_enabled(ex_name):
                continue
            if ex_l not in ("delta", "coindcx"):
                continue
            entry_side = "SELL"
            tag = "BOT2SHORT"
            oid = f"{tag}-{CUSTOMER_ID}-{int(time.time())}-{abs(hash(sym))%10000}"
            try:
                res = submit_real_order(ex_name, sym, entry_side, qty, oid, reduce_only=False) or {}
                if str(res.get("status") or "").lower() in ("skipped", "error"):
                    continue
            except Exception as _sub_e:
                logger.info("BOT2 SKIP SYMBOL [%s %s]: %s", ex_name, sym, _sub_e)
                continue
            oid = str((res.get("order") or res).get("exchange_order_id") or (res.get("order") or res).get("id") or oid)
            now = int(time.time())
            c = sqlite3.connect(DB_PATH, timeout=30.0)
            c.execute("INSERT INTO trades (customer_id,exchange,symbol,side,amount,price,quote_spent,order_id,status,pnl_pct,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)", (CUSTOMER_ID, ex_name, sym, entry_side, qty, px, round(alloc, 8), oid, "OPEN", 0.0, now))
            c.commit(); c.close()
            open_syms.add(sym)
            logger.info("LIVE REAL %s [%s] %s qty=%s price=%s spent=%.2f %s oid=%s", ("SHORT" if is_futures_short else "SPOT-DIP BUY"), ex_name, sym, qty, px, alloc, q, oid)
            placed_this_cycle += 1
            avail_bal -= alloc
            if avail_bal < min_req: break
    except Exception as e:
        try:
            with auth.db() as ac2:
                ac2.execute("UPDATE tenant_orders SET state='CANCELED' WHERE customer_id=? AND state IN ('SUBMITTING','UNKNOWN','REVIEW','PENDING')", (CUSTOMER_ID,))
                ac2.execute("UPDATE tenant_delta_orders SET state='CANCELED' WHERE customer_id=? AND state IN ('SUBMITTING','UNKNOWN','REVIEW','PENDING')", (CUSTOMER_ID,))
        except Exception:
            pass
        logger.info("Live buy skipped [%s]: %s", ex_name, e)


def run_bearish_bot():
    init_db()
    logger.info("Bot 2 REAL LIVE multi-exchange engine started")
    while True:
        try:
            global CUSTOMER_ID
            for _cid in _all_active_customers():
                CUSTOMER_ID = int(_cid)
                enabled, min_drop, target_pct = get_live_config()
                ex_list = get_enabled_exchanges()
                if ex_list and enabled:
                    # LIVE EXCHANGE POSITION AUTO-SELL AT ROE >= +7.00% (NO SL)
                    try:
                        import coindcx_native as _cn_tp7
                        _cx_tp7 = _cn_tp7.CoinDCXSpot(tenant_orders._credentials(CUSTOMER_ID, "coindcx"))
                        for _lp in (_cx_tp7.fetch_positions() or []):
                            _lsym = str(_lp.get("symbol") or "").strip()
                            _lside_raw = str(_lp.get("side") or "").lower()
                            _lcontracts = float(_lp.get("contracts") or 0.0)
                            _lsz = -_lcontracts if _lside_raw == "short" else _lcontracts
                            _lep = float(_lp.get("entryPrice") or 0.0)
                            _lmp = float(_lp.get("markPrice") or 0.0)
                            _llev = max(1.0, float(_lp.get("leverage") or 5.0))
                            if _lsym and abs(_lsz) > 0 and _lep > 0 and _lmp > 0:
                                _lshort = _lsz < 0
                                _lroe = (((_lep - _lmp) / _lep) * 100.0 if _lshort else ((_lmp - _lep) / _lep) * 100.0) * _llev
                                if _lroe >= 7.0:
                                    _lside = "BUY" if _lshort else "SELL"
                                    _loid = f"AUTOTP7-{CUSTOMER_ID}-{int(time.time())}-{abs(hash(_lsym))%10000}"
                                    logger.info("LIVE EXCHANGE ROE +7.00%% HIT [coindcx %s] roe=%+.2f%% -> AUTO SELL", _lsym, _lroe)
                                    submit_real_order("coindcx", _lsym, _lside, abs(_lsz), _loid, reduce_only=True)
                    except Exception as _lpe:
                        logger.warning("Live CoinDCX ROE+7 monitor check: %s", _lpe)
                    sell_live_targets(ex_list or ['delta'], target_pct)
                    for ex_name in ex_list:
                        buy_live_dips(ex_name, min_drop)
        except Exception as e:
            logger.exception("Bot 2 live loop error: %s", e)
        # ADAPTIVE_B2_COOL: extend sleep when VPS CPU load rises
        _b2_l1 = __import__('os').getloadavg()[0]
        _w_end = time.time() + (8 if _b2_l1 > 1.3 else 3)
        while time.time() < _w_end:
            if __import__('os').path.exists('/tmp/bot_wake.flag'): break
            time.sleep(0.05)

if __name__ == "__main__":
    run_bearish_bot()
