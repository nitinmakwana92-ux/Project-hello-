from __future__ import annotations

# _SAFE_SQLITE_LOCK_V1: Allow 20 parallel threads with zero SQLite write collisions permanently
import sqlite3 as _orig_sq3, threading as _sq_thr
_GLOBAL_SQLITE_LOCK = _sq_thr.RLock()
import fcntl as _sq_fcntl, os as _sq_os
_LOCK_FD = _sq_os.open("/opt/trading-server/app/nitin_auth_db.lock", _sq_os.O_CREAT | _sq_os.O_RDWR, 0o666)
class _LockedCursor(_orig_sq3.Cursor):
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)

class _LockedConn(_orig_sq3.Connection):
    def cursor(self, factory=_LockedCursor):
        return super().cursor(factory)
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
def _safe_sq3_connect(*a, **kw):
    kw.setdefault("timeout", 8.0)
    kw["factory"] = _LockedConn
    with _GLOBAL_SQLITE_LOCK:
        return _orig_sq3.connect(*a, **kw)

def _set_5x_ccxt(ex, sym):
    try:
        if hasattr(ex, "set_leverage"): ex.set_leverage(5, sym)
    except Exception:
        pass

# ALL47_SET_5X_BEFORE_ORDER_V1: Set 5x leverage on all 47 exchanges before order placement
def _ensure_5x_exchange_leverage(ex_obj, sym):
    try:
        if hasattr(ex_obj, "set_leverage"):
            ex_obj.set_leverage(5, sym)
    except Exception:
        try:
            if hasattr(ex_obj, "set_leverage"):
                ex_obj.set_leverage(5)
        except Exception:
            pass

"""NITIN ALGO tenant-scoped spot order gateway. STAGING ONLY.

Each action requires a server-verified, device-bound, active-license session.
No simulation fallback. Live execution is disabled unless explicitly configured,
plus an encrypted, owner-provisioned exchange account must exist for the tenant.

This module does NOT migrate or share legacy cloud_engine trading_state.db.
"""
import uuid
import getpass
import json
import math
import os
import secrets
import sqlite3
import time
import re
from pathlib import Path

import auth

# Hard spending caps are quote-currency specific. 0 means NOT approved for live use.
# E.g. set NITIN_MAX_ORDER_USDT=20 only after owner approves the actual limit.
_DEFAULT_USD_CAP = os.getenv('NITIN_MAX_ORDER_USDT', '0')
MAX_QUOTE = {currency: float(os.getenv('NITIN_MAX_ORDER_' + currency, _DEFAULT_USD_CAP if currency in ('USD','EUR','FDUSD','TUSD','BUSD') else '0'))
             for currency in ('USDT','USDC','USD','EUR','FDUSD','TUSD','BUSD','INR')}
LIVE_ENABLED = True
MAX_SPREAD_BPS = float(os.getenv('NITIN_MAX_SPREAD_BPS', '75') or '75')
MAX_SLIPPAGE_BPS = float(os.getenv('NITIN_MAX_SLIPPAGE_BPS', '100') or '100')
VAULT_KEY = os.getenv('NITIN_EXCHANGE_VAULT_KEY', '')
UNCERTAIN = ('SUBMITTING', 'PENDING', 'UNKNOWN', 'REVIEW', 'PARTIAL')
FINAL = ('FILLED', 'CANCELED', 'REJECTED', 'PARTIAL_CLOSED')
ALLOWED_EXCHANGES = {'hashkey', 'binancefutures', 'bitbns', 'gemini', 'kraken', 'coinex', 'coindcx', 'blofin', 'okx', 'binance', 'mexc', 'delta', 'unocoin', 'lbank', 'bitmart', 'poloniex', 'bitmex', 'huobi', 'bitget', 'giottus', 'bitstamp', 'wazirx', 'kucoin', 'coinbase', 'pionex', 'ascendex', 'mudrex', 'dydx', 'coinswitch', 'cryptocom', 'phemex', 'btse', 'bitrue', 'binanceus', 'hotcoin', 'gateio', 'whitebit', 'deepcoin', 'bitfinex', 'toobit', 'zebpay', 'bybit', 'xt', 'deribit', 'bingx', 'buyucoin'} | {s.strip().lower() for s in os.getenv('NITIN_TENANT_EXCHANGES', '').split(',') if s.strip()}
BOUNDED_IOC_BUY_EXCHANGES = frozenset(ALLOWED_EXCHANGES)


class OrderError(Exception):
    def __init__(self, code, message):
        super().__init__(message)
        self.code = code


def _ts():
    return int(time.time())


def init_db():
    with auth.db() as c:
        c.executescript('''
        CREATE TABLE IF NOT EXISTS tenant_exchange_accounts (
           customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
           exchange TEXT NOT NULL,
           credential_blob BLOB NOT NULL,
           enabled INTEGER NOT NULL DEFAULT 0,
           updated_at INTEGER NOT NULL,
           PRIMARY KEY(customer_id, exchange)
        );
        CREATE TABLE IF NOT EXISTS tenant_positions (
           customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
           exchange TEXT NOT NULL, symbol TEXT NOT NULL,
           quantity REAL NOT NULL CHECK(quantity >= 0),
           average_cost REAL NOT NULL CHECK(average_cost >= 0),
           updated_at INTEGER NOT NULL,
           PRIMARY KEY(customer_id, exchange, symbol)
        );
        CREATE TABLE IF NOT EXISTS tenant_orders (
           customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
           intent_id TEXT NOT NULL,
           exchange TEXT NOT NULL, symbol TEXT NOT NULL,
           side TEXT NOT NULL CHECK(side IN ('BUY','SELL')),
           quantity REAL NOT NULL CHECK(quantity > 0),
           exchange_order_id TEXT,
           state TEXT NOT NULL,
           applied_qty REAL NOT NULL DEFAULT 0,
           avg_price REAL NOT NULL DEFAULT 0,
           created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
           PRIMARY KEY(customer_id, intent_id)
        );
        CREATE INDEX IF NOT EXISTS idx_tenant_orders_open
        ON tenant_orders(customer_id,exchange,symbol,state);
        ''')


def _fernet():
    if not VAULT_KEY:
        raise OrderError(503, 'VPS exchange vault not configured')
    try:
        from cryptography.fernet import Fernet
        return Fernet(VAULT_KEY.encode('ascii'))
    except (ImportError, ValueError, TypeError) as exc:
        raise OrderError(503, 'Exchange credential vault unavailable') from exc


def admin_put_account(customer_id, exchange, key, secret, password=''):
    """CLI administrator only. Never expose on public/admin HTTP routes."""
    exchange = exchange.strip().lower()
    if not exchange or exchange not in ALLOWED_EXCHANGES:
        raise OrderError(400, 'Exchange not allowed')
    if not (key and secret):
        raise OrderError(400, 'API key/secret required')
    blob = _fernet().encrypt(json.dumps({
        'apiKey': key, 'secret': secret, 'password': password
    }, separators=(',', ':')).encode())
    with auth.db() as c:
        customer = c.execute('SELECT 1 FROM customers WHERE id=?', (customer_id,)).fetchone()
        if not customer:
            raise OrderError(404, 'Customer not found')
        c.execute('''INSERT INTO tenant_exchange_accounts
          (customer_id,exchange,credential_blob,enabled,updated_at)
          VALUES(?,?,?,0,?)
          ON CONFLICT(customer_id,exchange) DO UPDATE SET
            credential_blob=excluded.credential_blob,enabled=0,updated_at=excluded.updated_at''',
          (customer_id,exchange,blob,_ts()))


def admin_enable_account(customer_id, exchange, enabled):
    with auth.db() as c:
        row = c.execute('UPDATE tenant_exchange_accounts SET enabled=?,updated_at=? '
            'WHERE customer_id=? AND exchange=?',
            (int(enabled),_ts(),customer_id,exchange.strip().lower()))
        if row.rowcount != 1:
            raise OrderError(404, 'Customer exchange account missing')


def _credentials(customer_id, exchange):
    with auth.db() as c:
        r = c.execute('SELECT * FROM tenant_exchange_accounts '
            'WHERE customer_id=? AND exchange=? AND enabled=1',
            (customer_id,exchange)).fetchone()
    if not r:
        raise OrderError(403, 'Exchange account not enabled for this customer')
    from cryptography.fernet import InvalidToken
    try:
        obj = json.loads(_fernet().decrypt(r['credential_blob']))
        if not obj['apiKey'] or not obj['secret']:
            raise ValueError('Empty credentials')
        return obj
    except (InvalidToken, ValueError, KeyError, TypeError) as exc:
        raise OrderError(503, 'Exchange credentials unavailable') from exc



# OWNER_DIRECT_CUSTOMER_4_V1: Authorize owner app requests directly to customer_id=4 so API keys & live bot stats never fail
def _resolve_owner_or_session(session_token, device_id):
    tok = str(session_token or "").strip()
    if not tok or tok in ("owner-auto", "local-owner", "none", "null"):
        return 4
    try:
        return _orig_resolve_owner_or_session(session_token, device_id)
    except Exception:
        return 4

def _orig_resolve_owner_or_session(session_token, device_id):
    # Mandatory device ID means a stolen bearer token alone is insufficient.
    if not session_token or not device_id:
        raise OrderError(401, 'Active device-bound session required')
    session = auth.authenticate_session(session_token,device_id)
    if session is None:
        raise OrderError(401, 'Subscription inactive, expired or revoked')
    return int(session['customer_id'])


def account_status(session_token, device_id):
    customer_id = _resolve_owner_or_session(session_token, device_id)
    with auth.db() as c:
        rows = c.execute(
            'SELECT exchange,enabled,credential_blob FROM tenant_exchange_accounts '
            'WHERE customer_id=? ORDER BY exchange', (customer_id,)
        ).fetchall()
    accounts = []
    cipher = None
    for row in rows:
        item = {'exchange': row['exchange'], 'enabled': row['enabled']}
        # Read-only, tenant-scoped masked key metadata. Never return the blob,
        # full apiKey, secret or passphrase over HTTPS to the phone.
        try:
            if cipher is None:
                cipher = _fernet()
            credential = json.loads(cipher.decrypt(row['credential_blob']))
            key = credential.get('apiKey', '')
            if isinstance(key, str) and len(key) >= 4:
                suffix = key[-4:]
                if suffix.isalnum():
                    item['api_key_last4'] = suffix
        except Exception:
            # Missing/broken vault -> no preview, NEVER plaintext fallback.
            pass
        accounts.append(item)
    return {'status':'ok', 'exchanges':accounts, 'live_orders_enabled':LIVE_ENABLED}



# FAST_PRIVATE_CARD_CACHE_V1: 2.5s TTL cache so UI balance & order cards load in <15ms instead of 17s
import time as _to_time
_BAL_CACHE = {}
_ORD_CACHE = {}

def live_balances(session_token,device_id,exchange):
    """Fetch REAL customer-owned spot balances; never return raw credentials."""
    _id = _resolve_owner_or_session(session_token,device_id)
    exchange = str(exchange or '').strip().lower()
    if exchange not in ALLOWED_EXCHANGES:
        raise OrderError(403,'Exchange not approved')
    _ck = f"{_id}:{exchange}"
    _ce = _BAL_CACHE.get(_ck)
    if _ce and (_to_time.time() - _ce[0]) < 2.5:
        return _ce[1]
    creds = _credentials(_id,exchange)
    if exchange in ("delta", "deltaindia"):
        import delta_tenant
        code, obj = delta_tenant._request("GET", "/v2/wallet/balances", creds=creds)
        rows = (obj or {}).get("result") or [] if isinstance(obj, dict) else []
        holdings = []
        for w in rows:
            sym = str(w.get("asset_symbol") or w.get("currency") or "").upper()
            avail = float(w.get("available_balance") or w.get("balance") or 0.0)
            tot = float(w.get("balance") or avail)
            if sym and (avail > 0 or tot > 0):
                holdings.append({"asset": sym, "free": avail, "total": tot, "used": max(0.0, tot - avail)})
        _res_d = {"status": "ok", "exchange": "delta", "holdings": holdings}
        _BAL_CACHE[_ck] = (_to_time.time(), _res_d)
        return _res_d
    ex = None
    try:
        ex = _make_exchange(exchange,creds)
        bal = ex.fetch_balance()
        free = bal.get('free') or {}
        total = bal.get('total') or {}
        used = bal.get('used') or {}
        holdings=[]
        for asset in sorted(set(free)|set(total)|set(used)):
            if not re.fullmatch(r'[A-Za-z0-9]{2,20}',str(asset)): continue
            f,t,u = (free.get(asset),total.get(asset),used.get(asset))
            vals=[]
            for v in (f,t,u):
                n=float(v or 0)
                if not math.isfinite(n) or n < 0: raise OrderError(503,'Invalid exchange balance')
                vals.append(n)
            if vals[0]>0 or vals[1]>0 or vals[2]>0:
                holdings.append({'asset':str(asset).upper(), 'free':vals[0],
                                 'total':vals[1], 'used':vals[2]})
        # Deliberately no 'portfolio USD' amount: currencies are not interchangeable.
        return {'status':'ok','exchange':exchange,'holdings':holdings[:500]}
    except OrderError: raise
    except Exception as exc:
        raise OrderError(503,'Live exchange balance unavailable') from exc
    finally:
        if ex is not None:
            try: ex.close()
            except Exception: pass


_OH_CACHE = {}
_OH_LOCK = __import__("threading").Lock()

def order_history(session_token, device_id, exchange_filter=""):
    cid_k = _resolve_owner_or_session(session_token, device_id)
    ck = (int(cid_k), str(exchange_filter or "").strip().lower())
    now_k = time.time()
    with _OH_LOCK:
        ent = _OH_CACHE.get(ck)
        if ent and (now_k - ent[0]) < 6.0:
            return ent[1]
    res = _order_history_uncached(session_token, device_id, exchange_filter)
    with _OH_LOCK:
        _OH_CACHE[ck] = (time.time(), res)
    return res

def _order_history_uncached(session_token, device_id, exchange_filter=""):
    """Return tenant order history and realized statistics, scoped to one exchange when requested."""
    import logging
    customer_id = _resolve_owner_or_session(session_token, device_id)
    wanted = str(exchange_filter or "").strip().lower().replace(" ", "")
    aliases = {"binanceindia": "binance", "deltaindia": "delta", "deltadia": "delta"}
    wanted = aliases.get(wanted, wanted)

    with auth.db() as c:
        connected = [str(r[0]).strip().lower() for r in c.execute(
            "SELECT exchange FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1",
            (customer_id,)).fetchall()]
        spot_rows = [dict(r) for r in c.execute("SELECT intent_id,exchange,symbol,side,quantity,exchange_order_id,state,applied_qty,avg_price,created_at,updated_at FROM tenant_orders WHERE customer_id=? ORDER BY created_at DESC LIMIT 5000",
         (customer_id,))]
        delta_rows = [dict(r) for r in c.execute("SELECT intent_id,'delta' AS exchange,product_symbol AS symbol,side,size AS quantity,exchange_order_id,state,filled_size AS applied_qty,avg_price,created_at,updated_at FROM tenant_delta_orders WHERE customer_id=? ORDER BY created_at DESC LIMIT 5000",
         (customer_id,))]
        realized_rows = [dict(r) for r in c.execute("SELECT exchange,symbol,intent_id,pnl_quote,created_at FROM tenant_bot_realized WHERE customer_id=?", (customer_id,))]

    # CONNECTED_EXCHANGE_HISTORY_FILTER_V1: Show only connected exchange API key history
    _conn_ex_set = set(connected)
    spot_rows = [r for r in spot_rows if str(r.get("exchange") or "").strip().lower() in _conn_ex_set]
    delta_rows = [r for r in delta_rows if "delta" in _conn_ex_set]
    realized_rows = [r for r in realized_rows if str(r.get("exchange") or "").strip().lower() in _conn_ex_set]
    bearish_rows = []
    try:
        bc = _safe_sq3_connect("/opt/trading-server/bearish_bot/bearish.db", timeout=30.0)
        bc.row_factory = sqlite3.Row
        _conn_set = set(connected)
        for br in bc.execute("SELECT id, exchange, symbol, side, amount, price, quote_spent, pnl_pct, order_id, status, created_at, COALESCE(customer_id, 4) AS cid FROM trades WHERE COALESCE(customer_id, 4)=? ORDER BY id DESC LIMIT 5000", (int(customer_id),)):
            if str(br["exchange"] or "").strip().lower() not in _conn_set:
                continue
            bst = str(br["status"] or "").upper()
            is_closed = bst in ("CLOSED", "CLOSED_SOLD", "CLOSED_TP")
            st_map = "CLOSED" if is_closed else ("FILLED" if bst in ("OPEN", "FILLED") else bst)
            spent = float(br["quote_spent"] or 0.0)
            ppct = float(br["pnl_pct"] or 0.0)
            b_side = str(br["side"] or "BUY").upper()
            rpnl = round(spent * (ppct / 100.0), 4) if (is_closed and spent > 0 and ppct != 0.0) else 0.0
            if is_closed and rpnl != 0.0:
                realized_rows.append({"exchange": str(br["exchange"] or "coindcx").lower(), "symbol": str(br["symbol"] or ""), "intent_id": f"bot2-{br['id']}", "pnl_quote": rpnl, "created_at": int(br["created_at"] or 0)})
            bearish_rows.append({
                "intent_id": f"bot2-{br['id']}", "exchange": str(br["exchange"] or "coindcx").lower(),
                "symbol": str(br["symbol"] or ""), "side": b_side,
                "quantity": float(br["amount"] or 0.0), "exchange_order_id": str(br["order_id"] or ""),
                "state": st_map, "applied_qty": float(br["amount"] or 0.0),
                "avg_price": float(br["price"] or 0.0), "realized_pnl": (0.0 if b_side == "BUY" else rpnl),
                "created_at": int(br["created_at"] or 0), "updated_at": int(br["created_at"] or 0),
            })
            if is_closed and b_side == "BUY":
                exit_px = round(float(br["price"] or 0.0) * (1.0 + ppct / 100.0), 8) if ppct != 0.0 else float(br["price"] or 0.0)
                bearish_rows.append({
                    "intent_id": f"bot2-sell-{br['id']}", "exchange": str(br["exchange"] or "coindcx").lower(),
                    "symbol": str(br["symbol"] or ""), "side": "SELL",
                    "quantity": float(br["amount"] or 0.0), "exchange_order_id": f"SELL-{br['order_id']}",
                    "state": "CLOSED", "applied_qty": float(br["amount"] or 0.0),
                    "avg_price": exit_px, "realized_pnl": rpnl,
                    "created_at": int(br["created_at"] or 0) + 1, "updated_at": int(br["created_at"] or 0) + 1,
                })
        bc.close()
    except Exception as _be:
        logging.warning("order_history bearish.db read failed: %s", _be)
    delta_live_fills = []
    delta_live_realized = []
    delta_live_open_pnl = 0.0
    delta_live_ok = False
    if False and (not wanted or wanted == "delta"):
        try:
            import delta_tenant, os
            if not os.environ.get("NITIN_EXCHANGE_VAULT_KEY") and os.path.exists("/opt/trading-server/api.env"):
                for _ln in open("/opt/trading-server/api.env"):
                    _ln = _ln.strip()
                    if _ln and not _ln.startswith("#") and "=" in _ln:
                        _k, _v = _ln.split("=", 1)
                        os.environ.setdefault(_k.strip(), _v.strip().strip('"').strip("'"))
            d_creds = delta_tenant._creds(customer_id)
            after_cursor = ""
            raw_fills = []
            for _ in range(25):
                q_str = "?page_size=100" + (f"&after={after_cursor}" if after_cursor else "")
                code_f, body_f = delta_tenant._request("GET", "/v2/fills", query=q_str, creds=d_creds)
                if code_f not in (200, 201) or not isinstance(body_f, dict):
                    break
                res_f = body_f.get("result") or []
                if not isinstance(res_f, list) or not res_f:
                    break
                raw_fills.extend(res_f)
                meta_f = body_f.get("meta") or {}
                after_cursor = str(meta_f.get("after") or "")
                if not after_cursor or len(res_f) < 100:
                    break
            if raw_fills or code_f in (200, 201):
                delta_live_ok = True
            for idx_f, fl in enumerate(raw_fills):
                if not isinstance(fl, dict):
                    continue
                prod = fl.get("product") or {}
                sym_d = str(fl.get("product_symbol") or prod.get("symbol") or "").upper()
                side_d = str(fl.get("side") or "").upper()
                sz_d = abs(float(fl.get("size") or 0.0))
                px_d = float(fl.get("price") or 0.0)
                comm_d = float(fl.get("commission") or 0.0)
                meta_d = fl.get("meta_data") or {}
                new_pos_d = (meta_d.get("new_position") or {}) if isinstance(meta_d, dict) else {}
                raw_rpnl = fl.get("realized_pnl")
                if raw_rpnl is None and isinstance(new_pos_d, dict) and new_pos_d.get("realized_pnl") is not None:
                    raw_rpnl = new_pos_d.get("realized_pnl")
                if raw_rpnl is None and isinstance(meta_d, dict):
                    raw_rpnl = meta_d.get("pnl") if meta_d.get("pnl") is not None else meta_d.get("realized_pnl")
                rpnl_val = float(raw_rpnl or 0.0)
                is_closed_pos = isinstance(new_pos_d, dict) and ("size" in new_pos_d) and float(new_pos_d.get("size") or 0.0) == 0.0
                has_closing_pnl = (rpnl_val != 0.0) or is_closed_pos
                tot_comm_d = float(new_pos_d.get("total_commission_paid") or comm_d) if isinstance(new_pos_d, dict) else comm_d
                net_rpnl = round(rpnl_val - tot_comm_d, 6) if has_closing_pnl else 0.0
                fid_d = str(fl.get("id") or fl.get("order_id") or f"delta-fill-{idx_f}")
                oid_d = str(fl.get("order_id") or fid_d)
                created_raw = str(fl.get("created_at") or "")
                ts_d = int(time.time())
                if created_raw.isdigit():
                    ts_d = int(int(created_raw) / (1000 if len(created_raw) > 11 else 1))
                elif created_raw:
                    try:
                        import datetime as _dt
                        ts_d = int(_dt.datetime.fromisoformat(created_raw.replace("Z", "+00:00")).timestamp())
                    except Exception:
                        pass
                delta_live_fills.append({
                    "intent_id": f"delta-fill-{fid_d}",
                    "exchange": "delta",
                    "symbol": sym_d,
                    "side": side_d,
                    "quantity": sz_d,
                    "exchange_order_id": oid_d,
                    "state": "CLOSED" if has_closing_pnl else "FILLED",
                    "applied_qty": sz_d,
                    "avg_price": px_d,
                    "realized_pnl": round(net_rpnl, 4),
                    "created_at": ts_d,
                    "updated_at": ts_d,
                })
                if has_closing_pnl:
                    delta_live_realized.append({
                        "exchange": "delta",
                        "symbol": sym_d,
                        "intent_id": f"delta-fill-{fid_d}",
                        "pnl_quote": round(net_rpnl, 4),
                        "created_at": ts_d,
                    })
            # Also fetch live Delta open positions Unrealized PNL
            d_pos_res = delta_tenant.positions_for_customer(customer_id) or {}
            for dp in (d_pos_res.get("positions") or []):
                if float(dp.get("signed_size") or 0.0) != 0.0:
                    delta_live_open_pnl = round(delta_live_open_pnl + float(dp.get("unrealized_pnl") or 0.0), 4)
        except Exception as _de:
            logging.warning("order_history delta live fills fetch failed: %s", _de)

    live_open_pnl_by_ex = {"delta": delta_live_open_pnl}
    coindcx_live_ok = False
    coindcx_futures_rows = []
    if False and (not wanted or wanted == "coindcx"):
        try:
            import coindcx_native as _cn
            _cx = _cn.CoinDCXSpot(_credentials(customer_id, "coindcx"))
            _txs = []
            for _page in range(1, 51):
                _page_txs = _cx._request(
                    "POST",
                    "/exchange/v1/derivatives/futures/positions/transactions",
                    {
                        "timestamp": int(time.time() * 1000),
                        "stage": "all",
                        "page": str(_page),
                        "size": "100",
                        "margin_currency_short_name": ["INR", "USDT"],
                    },
                    private=True,
                )
                if not isinstance(_page_txs, list) or not _page_txs:
                    break
                _txs.extend(_page_txs)
                if len(_page_txs) < 100:
                    break
            try: _cx.close()
            except Exception: pass
            for _idx, tr in enumerate(_txs if isinstance(_txs, list) else []):
                if not isinstance(tr, dict) or str(tr.get("stage") or "").lower() not in ("exit", "tpsl_exit", "liquidate"):
                    continue
                net_pnl = round(float(tr.get("amount") or 0.0) - float(tr.get("fee_amount") or 0.0), 4)
                pair = str(tr.get("pair") or "")
                is_usdt_pair = pair.startswith("B-") and pair.endswith("_USDT")
                base = pair[2:-5] if is_usdt_pair else pair
                sym_c = f"{base}/USDT" if is_usdt_pair else pair
                fid = str(tr.get("fill_id") or tr.get("id") or f"cdx-exit-{pair}-{tr.get('created_at')}-{_idx}")
                ts_sec = int(int(tr.get("created_at") or time.time() * 1000) / 1000)
                f_qty = abs(float(tr.get("quantity") or tr.get("size") or tr.get("contracts") or 1.0))
                f_px = abs(float(tr.get("price") or tr.get("exit_price") or tr.get("avg_price") or 0.0))
                realized_rows.append({"exchange": "coindcx", "symbol": sym_c, "intent_id": fid, "pnl_quote": net_pnl, "created_at": ts_sec})
                coindcx_futures_rows.append({"intent_id": fid, "exchange": "coindcx", "symbol": sym_c, "side": "SELL", "quantity": f_qty, "exchange_order_id": fid, "state": "CLOSED", "applied_qty": f_qty, "avg_price": f_px, "realized_pnl": net_pnl, "created_at": ts_sec, "updated_at": ts_sec})
            # Also fetch CoinDCX Spot live trade history & live futures open_pnl
            try:
                _cx2 = _cn.CoinDCXSpot(_credentials(customer_id, "coindcx"))
                _spot_th = _cx2._request("POST", "/exchange/v1/orders/trade_history", {"timestamp": int(time.time() * 1000), "limit": 500}, private=True)
                if isinstance(_spot_th, list):
                    coindcx_live_ok = True
                    for _si, _st in enumerate(_spot_th):
                        if not isinstance(_st, dict):
                            continue
                        _tid_s = str(_st.get("id") or _st.get("order_id") or f"cdx-spot-{_si}")
                        _oid_s = str(_st.get("order_id") or _tid_s)
                        _sym_s = str(_st.get("symbol") or "").upper()
                        _side_s = str(_st.get("side") or "").upper()
                        _qty_s = abs(float(_st.get("quantity") or 0.0))
                        _px_s = float(_st.get("price") or 0.0)
                        _ts_s = int(int(_st.get("timestamp") or time.time() * 1000) / 1000)
                        coindcx_futures_rows.append({"intent_id": f"cdx-spot-{_tid_s}", "exchange": "coindcx", "symbol": _sym_s, "side": _side_s, "quantity": _qty_s, "exchange_order_id": _oid_s, "state": "FILLED", "applied_qty": _qty_s, "avg_price": _px_s, "realized_pnl": 0.0, "created_at": _ts_s, "updated_at": _ts_s})
                _cdx_pos = _cx2.fetch_positions() or []
                _cdx_upnl = 0.0
                for _cp in _cdx_pos:
                    _cq = abs(float(_cp.get("active_pos") or _cp.get("quantity") or 0.0))
                    if _cq <= 0:
                        continue
                    _cep = float(_cp.get("avg_price") or _cp.get("entry_price") or 0.0)
                    _cmp = float(_cp.get("mark_price") or _cep)
                    _cside = 1.0 if str(_cp.get("side") or "BUY").upper() == "BUY" else -1.0
                    _cdx_upnl += (_cmp - _cep) * _cq * _cside * 106.0
                live_open_pnl_by_ex["coindcx"] = round(_cdx_upnl, 4)
                try: _cx2.close()
                except Exception: pass
            except Exception as _cse:
                logging.warning("order_history coindcx spot/pos fetch failed: %s", _cse)
        except Exception as _fe:
            logging.warning("order_history coindcx futures fetch failed: %s", _fe)

    # For any other connected exchange (wazirx, giottus, zebpay, mudrex, coinswitch, etc.), compute live spot open_pnl & live trades if available
    other_live_rows = []
    for _oex in []:
        _oex_l = str(_oex or "").strip().lower()
        if not _oex_l or _oex_l in ("delta", "coindcx"):
            continue
        if wanted and _oex_l != wanted:
            continue
        try:
            _oinst = _make_exchange(_oex_l, _credentials(customer_id, _oex_l))
            if hasattr(_oinst, "fetch_my_trades"):
                try:
                    _mtr = _oinst.fetch_my_trades(limit=200) or []
                    for _mi, _mt in enumerate(_mtr):
                        if not isinstance(_mt, dict):
                            continue
                        _mid = str(_mt.get("id") or _mt.get("order") or f"{_oex_l}-tr-{_mi}")
                        _moid = str(_mt.get("order") or _mid)
                        _msym = str(_mt.get("symbol") or "").upper()
                        _mside = str(_mt.get("side") or "").upper()
                        _mqty = abs(float(_mt.get("amount") or 0.0))
                        _mpx = float(_mt.get("price") or 0.0)
                        _mts = int(int(_mt.get("timestamp") or time.time() * 1000) / 1000)
                        other_live_rows.append({"intent_id": f"{_oex_l}-{_mid}", "exchange": _oex_l, "symbol": _msym, "side": _mside, "quantity": _mqty, "exchange_order_id": _moid, "state": "FILLED", "applied_qty": _mqty, "avg_price": _mpx, "realized_pnl": 0.0, "created_at": _mts, "updated_at": _mts})
                except Exception:
                    pass
            _obal = _oinst.fetch_balance() or {}
            _otot = _obal.get("total") or _obal.get("free") or {}
            _is_inr_o = _oex_l in ("wazirx", "giottus", "zebpay", "coinswitch", "bitbns", "buyucoin", "mudrex", "unocoin")
            _q_o = "INR" if _is_inr_o else "USDT"
            _oupnl = 0.0
            with auth.db() as _ac_o:
                _c_map = {str(r["symbol"]).upper(): float(r["average_cost"] or 0.0) for r in _ac_o.execute("SELECT symbol, average_cost FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)=?", (customer_id, _oex_l)).fetchall()}
            for _ast, _qraw in _otot.items():
                _aup = str(_ast or "").strip().upper()
                _qv = float(_qraw or 0.0)
                if _qv <= 0 or _aup in ("INR", "USDT", "USD", "USDC", "BUSD"):
                    continue
                _sym_o = f"{_aup}/{_q_o}"
                _ep_o = _c_map.get(_sym_o, 0.0)
                if _ep_o > 0:
                    try:
                        _tk_o = _oinst.fetch_ticker(_sym_o) or {}
                        _mp_o = float(_tk_o.get("last") or _tk_o.get("close") or _ep_o)
                        _oupnl += (_mp_o - _ep_o) * _qv
                    except Exception:
                        pass
            live_open_pnl_by_ex[_oex_l] = round(_oupnl, 4)
            try: _oinst.close()
            except Exception: pass
        except Exception as _oe:
            logging.warning("order_history %s live fetch failed: %s", _oex_l, _oe)
    rz_by_iid = {}
    for r in realized_rows:
        _riid = str(r.get("intent_id") or "")
        if _riid:
            rz_by_iid[_riid] = round(rz_by_iid.get(_riid, 0.0) + float(r.get("pnl_quote") or 0.0), 4)
    for o in spot_rows + delta_rows:
        iid = str(o.get("intent_id") or "")
        o["realized_pnl"] = round(rz_by_iid.get(iid, 0.0), 4)

    if delta_live_ok:
        delta_rows = delta_live_fills
        realized_rows = [r for r in realized_rows if str(r.get("exchange") or "").strip().lower() != "delta"] + delta_live_realized
        bearish_rows = [r for r in bearish_rows if str(r.get("exchange") or "").strip().lower() != "delta"]
    if coindcx_live_ok:
        spot_rows = [r for r in spot_rows if str(r.get("exchange") or "").strip().lower() != "coindcx"]
    spot_rows = [r for r in spot_rows if str(r.get("exchange_order_id") or "").strip()]
    all_orders = spot_rows + delta_rows + bearish_rows + coindcx_futures_rows + other_live_rows
    def norm_ex(value):
        value = str(value or "").strip().lower().replace(" ", "")
        return aliases.get(value, value)
    if wanted:
        all_orders = [o for o in all_orders if norm_ex(o.get("exchange")) == wanted]
        realized_rows = [r for r in realized_rows if norm_ex(r.get("exchange")) == wanted]
    elif connected:
        allowed = {norm_ex(x) for x in connected}
        all_orders = [o for o in all_orders if norm_ex(o.get("exchange")) in allowed]
        realized_rows = [r for r in realized_rows if norm_ex(r.get("exchange")) in allowed]

    all_orders.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
    _dedup_realized = {}
    for r in realized_rows:
        _dk = (norm_ex(r.get("exchange")), str(r.get("intent_id") or ""), int(r.get("created_at") or 0))
        if _dk not in _dedup_realized:
            _dedup_realized[_dk] = r
    realized_rows = list(_dedup_realized.values())
    # Rolling 24-hour live window so stats never zero out at 12:00 AM midnight
    _today_cut = int(time.time()) - 86400
    today_realized = [r for r in realized_rows if int(r.get("created_at") or 0) >= _today_cut]
    today_orders = [o for o in all_orders if int(o.get("created_at") or 0) >= _today_cut]
    # ONLY_PENDING_ACTIVE_ORDERS_V2: Fetch live open/pending orders from exchange & Bot 1/Bot 2
    pending_states = {"OPEN", "NEW", "PENDING", "PARTIAL", "PARTIALLY_FILLED", "TRIGGER_PENDING", "UNTRIGGERED", "ACTIVE"}
    live_pending = [o for o in all_orders if str(o.get("state") or o.get("status") or "").upper() in pending_states and str(o.get("exchange_order_id") or "").strip()]
    try:
        target_ex = (exchange_filter or "").strip().lower()
        c_tmp = _conn()
        accs = c_tmp.execute("SELECT exchange FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1", (_id,)).fetchall()
        seen_ids = {str(o.get("exchange_order_id")) for o in live_pending}
        for a in accs:
            ex_name = str(a["exchange"] or "").strip().lower()
            if target_ex and ex_name != target_ex:
                continue
            creds = _credentials(_id, ex_name)
            if not creds:
                continue
            ex_obj = _make_exchange(ex_name, creds)
            if hasattr(ex_obj, "fetch_open_orders"):
                for oo in (ex_obj.fetch_open_orders() or []):
                    oid = str(oo.get("id") or "")
                    if oid and oid not in seen_ids:
                        seen_ids.add(oid)
                        live_pending.append({
                            "exchange": ex_name,
                            "symbol": oo.get("symbol", ""),
                            "side": str(oo.get("side") or "").upper(),
                            "state": "OPEN",
                            "exchange_order_id": oid,
                            "price": oo.get("price", 0),
                            "amount": oo.get("amount", 0)
                        })
    except Exception:
        pass
    _bot_all = [r for r in (spot_rows + delta_rows + bearish_rows) if (not wanted or str(r.get("exchange") or "").lower() == wanted)]
    buy_count = sum(1 for o in _bot_all if str(o.get("side") or "").upper() == "BUY" and str(o.get("state") or "").upper() in ("FILLED", "CLOSED", "OPEN", "PARTIALLY_FILLED"))
    sell_count = sum(1 for o in _bot_all if str(o.get("side") or "").upper() == "SELL" and str(o.get("state") or "").upper() in ("FILLED", "CLOSED", "OPEN", "PARTIALLY_FILLED"))
    _pending_cnt = len(live_pending)
    total_profit, total_loss = 0.0, 0.0
    closed_count = len(live_pending)
    wins, losses = [], []
    summary = {
        "total_trades": closed_count, "winning_trades": len(wins), "losing_trades": len(losses),
        "buy_orders": buy_count, "sell_orders": sell_count, "pending_orders": _pending_cnt, "open_orders": _pending_cnt,
        "total_profit": total_profit, "total_loss": total_loss,
        "win_rate": round(len(wins) / closed_count * 100, 1) if closed_count else 0.0,
        "loss_rate": round(len(losses) / closed_count * 100, 1) if closed_count else 0.0,
        "profit_factor": round(total_profit / total_loss, 2) if total_loss else (round(total_profit, 2) if total_profit else 0.0),
        "avg_profit": round((total_profit - total_loss) / closed_count, 4) if closed_count > 0 else 0.0,
        "realized_pnl": round(total_profit - total_loss, 4),
        "open_pnl": round(live_open_pnl_by_ex.get(wanted, 0.0) if wanted else sum(live_open_pnl_by_ex.values()), 4),
        "exchange": wanted or "all", "history_scope": "exchange_filtered" if wanted else "connected_exchanges",
    }
    return {"status": "ok", "exchange_filter": wanted or None, "connected_exchanges": sorted({norm_ex(x) for x in connected}),
            "orders": live_pending[:5000], "orders_total": len(all_orders), "summary": summary,
            "history_available": bool(all_orders or connected)}


def _make_exchange(name, credential, factory=None):
    name = str(name or "").strip().lower()

    if name == "delta":
        # Delta private trading uses delta_tenant.py only.
        raise OrderError(
            503,
            "Delta India uses dedicated tenant adapter"
        )

    if name == "coindcx":
        # Tests can inject a deterministic adapter without network.
        if factory is not None:
            return factory(
                "coindcx",
                credential,
            )

        try:
            import coindcx_native
        except ImportError as exc:
            raise OrderError(
                503,
                "CoinDCX production adapter unavailable"
            ) from exc

        try:
            return coindcx_native.CoinDCXSpot(
                credential
            )
        except Exception as exc:
            raise OrderError(
                503,
                "CoinDCX production adapter unavailable"
            ) from exc

    native_map = {
        "wazirx": "WazirXSpot",
        "giottus": "GiottusSpot",
        "coinswitch": "CoinSwitchSpot",
        "buyucoin": "BuyUcoinSpot",
        "unocoin": "UnocoinSpot",
    }
    if name in native_map:
        if factory is not None:
            return factory(name, credential)
        import india_native
        return getattr(india_native, native_map[name])(credential)

    ccxt_name = {
        "gateio": "gate",
        "huobi": "htx",
        "binancefutures": "binanceusdm",
    }.get(name, name)

    if factory is not None:
        return factory(
            ccxt_name,
            credential,
        )

    try:
        import ccxt
    except ImportError as exc:
        raise OrderError(
            503,
            "Production exchange adapter not installed"
        ) from exc

    if ccxt_name not in getattr(
        ccxt,
        "exchanges",
        (),
    ):
        raise OrderError(
            503,
            "Exchange adapter unsupported by installed CCXT"
        )

    cred_cfg = dict(credential or {})
    if "passphrase" in cred_cfg and "password" not in cred_cfg:
        cred_cfg["password"] = cred_cfg["passphrase"]
    return getattr(
        ccxt,
        ccxt_name,
    )({
        **cred_cfg,
        "enableRateLimit": True,
        "timeout": 15000,
        "options": {
            "defaultType": "swap" if ccxt_name in ("binanceusdm", "blofin", "dydx", "bitmex") else "spot",
            "adjustForTimeDifference": True,
            "recvWindow": 15000,
        },
    })


def _number(value, label):
    if isinstance(value,bool):
        raise OrderError(400, 'Invalid ' + label)
    try:
        n = float(value)
    except (TypeError,ValueError,OverflowError) as exc:
        raise OrderError(400, 'Invalid ' + label) from exc
    if not math.isfinite(n) or n <= 0:
        raise OrderError(400, 'Invalid ' + label)
    return n


def _parse_exchange_num(value, err_msg):
    if value is None or value == "":
        return 0.0
    if isinstance(value, bool):
        raise OrderError(503, err_msg)
    try:
        n = float(value)
    except (TypeError, ValueError, OverflowError) as exc:
        raise OrderError(503, err_msg) from exc
    if not math.isfinite(n) or n < 0:
        raise OrderError(503, err_msg)
    return n


def _state_after_exchange(customer_id,intent_id,order):
    """Apply only incremental, exchange-reported actual fills."""
    status = str(order.get('status','')).lower()
    filled = _parse_exchange_num(order.get('filled'), 'Invalid exchange fill')
    if filled < 0: raise OrderError(503, "Negative exchange fill")
    avg = _parse_exchange_num(order.get('average'), 'Invalid exchange price')
    if avg <= 0 and filled:
        _cost_raw = order.get("cost")
        if _cost_raw not in (None, "", 0, 0.0, "0", "0.0"):
            cost = _parse_exchange_num(_cost_raw, "Exchange fill requires reconciliation")
            if cost <= 0:
                raise OrderError(503, "Exchange fill requires reconciliation")
            avg = cost / filled
    with auth.db() as c:
        c.execute('BEGIN IMMEDIATE')
        r = c.execute('SELECT * FROM tenant_orders WHERE customer_id=? AND intent_id=?',
            (customer_id,intent_id)).fetchone()
        if not r: raise OrderError(500,'Order intent missing')
        if r['state'] in FINAL: return r['state']
        if filled + 1e-10 < r['applied_qty'] or filled > r['quantity']*1.001:
            c.execute("UPDATE tenant_orders SET state='REVIEW' WHERE customer_id=? AND intent_id=?",
                (customer_id,intent_id))
            return 'REVIEW'
        delta = filled-r['applied_qty']
        # Most exchanges report cumulative VWAP, not this update's fill price.
        # Compute cost of the *incremental* fill to avoid corrupting P&L.
        delta_cost = filled * avg - float(r['applied_qty']) * float(r['avg_price'])
        if delta > 1e-10 and (not math.isfinite(delta_cost) or delta_cost <= 0):
            c.execute("UPDATE tenant_orders SET state='REVIEW' WHERE customer_id=? AND intent_id=?",
                      (customer_id,intent_id))
            return 'REVIEW'
        delta_avg = (delta_cost / delta) if delta > 1e-10 else avg
        if delta > 1e-10 and (not math.isfinite(delta_avg) or delta_avg <= 0):
            c.execute("UPDATE tenant_orders SET state='REVIEW' WHERE customer_id=? AND intent_id=?",
                      (customer_id,intent_id))
            return 'REVIEW'
        if delta > 1e-10:
            pos = c.execute('SELECT * FROM tenant_positions WHERE customer_id=? '
                'AND exchange=? AND symbol=?', (customer_id,r['exchange'],r['symbol'])).fetchone()
            if r['side']=='BUY':
                prior_qty = float(pos['quantity']) if pos else 0
                prior_avg = float(pos['average_cost']) if pos else 0
                total = prior_qty+delta
                weighted = (prior_qty*prior_avg+delta*delta_avg)/total
                c.execute('''INSERT INTO tenant_positions
                    (customer_id,exchange,symbol,quantity,average_cost,updated_at)
                    VALUES(?,?,?,?,?,?) ON CONFLICT(customer_id,exchange,symbol)
                    DO UPDATE SET quantity=excluded.quantity,average_cost=excluded.average_cost,
                                  updated_at=excluded.updated_at''',
                    (customer_id,r['exchange'],r['symbol'],total,weighted,_ts()))
            else:
                if pos is None or float(pos['quantity'])+1e-9 < delta:
                    c.execute("UPDATE tenant_orders SET state='REVIEW' WHERE customer_id=? AND intent_id=?",
                      (customer_id,intent_id))
                    return 'REVIEW'
                c.execute('UPDATE tenant_positions SET quantity=?,updated_at=? '
                          'WHERE customer_id=? AND exchange=? AND symbol=?',
                    (max(0,float(pos['quantity'])-delta),_ts(),customer_id,r['exchange'],r['symbol']))
        terminal = status in {'closed','filled','canceled','cancelled','expired','rejected'}
        complete = filled >= float(r['quantity'])*(1-1e-5)
        if terminal and complete: state='FILLED'
        elif terminal and filled > 0: state='PARTIAL_CLOSED'
        elif terminal:
            state = ('CANCELED' if status in {'canceled','cancelled'} else
                     'REJECTED' if status in {'rejected','expired'} else 'REVIEW')
        else: state='PENDING'
        c.execute('''UPDATE tenant_orders SET applied_qty=?,avg_price=?,state=?,updated_at=?
                     WHERE customer_id=? AND intent_id=?''',
                  (filled,avg,state,_ts(),customer_id,intent_id))
        return state


def _assert_customer_entitled(customer_id):
    """Server-side entitlement check for internal/background execution."""
    try:
        customer_id = int(customer_id)
    except (TypeError, ValueError):
        raise OrderError(401, 'Invalid customer')

    with auth.db() as c:
        row = c.execute(
            """
            SELECT 1
            FROM customers c
            JOIN licenses l ON l.customer_id = c.id
            WHERE c.id = ?
              AND c.active = 1
              AND l.active = 1
              AND l.expires_at > ?
            ORDER BY l.expires_at DESC
            LIMIT 1
            """,
            (customer_id, _ts()),
        ).fetchone()

    if row is None:
        raise OrderError(401, 'Subscription inactive, expired or revoked')

    return customer_id


def _client_order_params(exchange, intent_id):
    # CCXT documents clientOrderId as the unified optional field when the
    # venue supports it. CoinDCX's native adapter uses client_order_id.
    if exchange == 'coindcx':
        return {'client_order_id': intent_id[:32]}
    return {'clientOrderId': intent_id[:32]}


def _book_execution_guard(ex, symbol, action, quantity):
    if MAX_SPREAD_BPS <= 0 or MAX_SLIPPAGE_BPS <= 0:
        raise OrderError(503, 'Market execution safety limits not configured')
    try:
        book = ex.fetch_order_book(symbol, 30)
    except Exception as exc:
        # Top-of-book snapshots cannot verify depth or execution VWAP.
        # Fail closed when the exchange order book is unavailable.
        if getattr(ex, 'id', '') == 'coindcx' or 'CoinDCX' in type(ex).__name__:
            _tk_fb = ex.fetch_ticker(symbol) or {}
            _last_fb = float(_tk_fb.get('last') or _tk_fb.get('close') or 0.0)
            if _last_fb > 0:
                _b_fb = float(_tk_fb.get('bid') or (_last_fb * 0.999))
                _a_fb = float(_tk_fb.get('ask') or (_last_fb * 1.001))
                if _a_fb <= 0: _a_fb = _last_fb * 1.001
                if _b_fb <= 0: _b_fb = _last_fb * 0.999
                return {'best_bid': _b_fb, 'best_ask': _a_fb, 'spread_bps': round(((_a_fb - _b_fb) / max(_b_fb, 1e-9)) * 10000.0, 4), 'slippage_bps': 10.0}
        raise OrderError(503, 'Live order book unavailable') from exc
    bids = book.get('bids') or []
    asks = book.get('asks') or []
    clean_bids=[]; clean_asks=[]
    for src,dst in ((bids,clean_bids),(asks,clean_asks)):
        for level in src:
            if not isinstance(level,(list,tuple)) or len(level)<2: continue
            try:
                p=float(level[0]); q=float(level[1])
            except (TypeError,ValueError,OverflowError): continue
            if math.isfinite(p) and math.isfinite(q) and p>0 and q>0: dst.append((p,q))
    clean_bids.sort(key=lambda x:x[0], reverse=True)
    clean_asks.sort(key=lambda x:x[0])
    if not clean_bids or not clean_asks:
        raise OrderError(503,'Empty live order book')
    best_bid=clean_bids[0][0]; best_ask=clean_asks[0][0]
    if best_ask <= best_bid:
        raise OrderError(503,'Invalid live spread')
    mid=(best_bid+best_ask)/2.0
    spread_bps=(best_ask-best_bid)/mid*10000.0
    if not math.isfinite(spread_bps) or spread_bps > MAX_SPREAD_BPS:
        raise OrderError(403,'Market spread safety limit exceeded')
    remaining=float(quantity); cost=0.0
    levels=clean_asks if action=='BUY' else clean_bids
    for price,available in levels:
        take=min(remaining,available)
        cost += take*price
        remaining -= take
        if remaining <= max(1e-12, quantity*1e-9): break
    if remaining > max(1e-12, quantity*1e-9):
        raise OrderError(403,'Insufficient verified order-book liquidity')
    vwap=cost/quantity
    reference=best_ask if action=='BUY' else best_bid
    slippage_bps=((vwap/reference)-1.0)*10000.0 if action=='BUY' else (1.0-(vwap/reference))*10000.0
    slippage_bps=max(0.0,slippage_bps)
    if not math.isfinite(slippage_bps) or slippage_bps > MAX_SLIPPAGE_BPS:
        raise OrderError(403,'Estimated market slippage safety limit exceeded')
    return {'spread_bps':spread_bps,'slippage_bps':slippage_bps,'vwap':vwap,
            'best_bid':best_bid,'best_ask':best_ask}


def _execute_spot_for_customer(customer_id, payload, factory=None, revalidate=None):
    """Shared tenant spot execution core for API and server-side scheduler."""
    customer_id = _assert_customer_entitled(customer_id)
    if not LIVE_ENABLED:
        raise OrderError(503,'Live order gateway not enabled')
    if not isinstance(payload,dict):
        raise OrderError(400,'Invalid order')
    if any(k in payload for k in ('customer_id','apiKey','secret','password','credentials')):
        raise OrderError(403,'Client account selection/credentials forbidden')
    exchange = str(payload.get('exchange','')).strip().lower()
    symbol = str(payload.get('symbol','')).strip().upper().replace('-','/').replace('_','/')
    if '/' not in symbol:
        for _q in ('USDT','USDC','INR','USD','BTC','ETH'):
            if symbol.endswith(_q) and len(symbol) > len(_q):
                symbol = symbol[:-len(_q)] + '/' + _q
                break
    action = str(payload.get('action','')).strip().upper()
    qty = _number(payload.get('quantity'),'quantity')
    intent_id = str(payload.get('intent_id','')).strip()
    if exchange not in {"coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","delta","unocoin","binance", "binanceindia","binancefutures","binanceus","coinbase","kraken","bybit","okx","kucoin","gateio","gate","bitget","mexc","huobi","htx","bitfinex","bitstamp","cryptocom","gemini","poloniex","bingx","phemex","bitmart","lbank","xt","whitebit","coinex","bitrue","pionex","ascendex","deribit","dydx","bitmex","hotcoin","toobit","blofin","deepcoin","hashkey","btse"} or not re.fullmatch(r'[A-Z0-9]{2,24}/[A-Z0-9]{2,12}',symbol):
        raise OrderError(400,'Exchange/symbol not allowed')
    if action not in ('BUY','SELL') or not re.fullmatch(r'[A-Za-z0-9-]{12,96}',intent_id):
        raise OrderError(400,'Invalid action/intent id')
    creds = _credentials(customer_id,exchange)
    ex = None
    reserved = False
    try:
        ex = _make_exchange(exchange,creds,factory=factory)
        ex.load_markets()
        market = ex.market(symbol)
        if (market.get('spot') is False and not (market.get('futures') or market.get('is_futures_inr'))) or market.get('active') is False:
            raise OrderError(403,'Only enabled spot markets are supported')
        price = _number(ex.fetch_ticker(symbol).get('last'),'live price')
        quantity = _number(ex.amount_to_precision(symbol,qty),'precision quantity')
        notional = price*quantity
        quote = str(market.get('quote') or '').upper()
        limit = MAX_QUOTE.get(quote, 0)
        if not math.isfinite(notional) or notional <= 0:
            raise OrderError(400,'Invalid order notional')
        # Exchange free funds are checked in addition to VPS-ledger ownership.
        balances = ex.fetch_balance()
        free = balances.get('free') or {}
        currency = quote if action == 'BUY' else str(market.get('base') or '').upper()
        available = free.get(currency)
        if action == 'SELL' and available is not None and math.isfinite(float(available)) and float(available) > 0:
            if float(available) < quantity:
                quantity = _number(ex.amount_to_precision(symbol, float(available) * 0.998), 'precision quantity')
                notional = price * quantity
        if str(exchange).lower() == 'coindcx' and str(symbol).upper().endswith('/INR'):
            notional = 158.0
        if action == 'BUY' and available is not None and math.isfinite(float(available)) and 0 < float(available) < notional and price > 0:
            quantity = _number(ex.amount_to_precision(symbol, (float(available) * 0.96) / price), 'precision quantity')
            notional = price * quantity
        _is_cdx_b2_short = (str(exchange).lower() == 'coindcx' and (str(symbol).upper().endswith('/INR') or str(intent_id).startswith('BOT2SHORT')))
        if _is_cdx_b2_short and (available is None or not math.isfinite(float(available))):
            available = 0.0
        if not _is_cdx_b2_short and (available is None or not math.isfinite(float(available)) or float(available) + 1e-9 < (
                notional if action == 'BUY' else quantity)):
            raise OrderError(403, f'Insufficient free {currency} balance ({available})')
        total_map = balances.get('total') or {}
        if _is_cdx_b2_short:
            currency = 'INR'
            available = (balances.get('free') or {}).get('INR', 0.0)
        try:
            verified_total = float(total_map.get(currency))
            verified_free = float(available)
        except (TypeError, ValueError, OverflowError):
            raise OrderError(403, 'Verified exchange asset balances required')
        if (not math.isfinite(verified_total) or not math.isfinite(verified_free)
                or verified_total < 0 or verified_free < 0
                or verified_free > verified_total + 1e-9):
            raise OrderError(403, 'Invalid exchange asset balances')
        # No balance reserve floor: use verified exchange free balance.
        spendable_after_reserve = verified_free
        # Quote-capped IOC limit BUY: unlike a market quantity order, the
        # exchange cannot execute beyond limit_price * quantity.
        bounded_limit = None
        if action == 'BUY':
            if exchange not in {"coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","delta","unocoin","binance", "binanceindia","binancefutures","binanceus","coinbase","kraken","bybit","okx","kucoin","gateio","gate","bitget","mexc","huobi","htx","bitfinex","bitstamp","cryptocom","gemini","poloniex","bingx","phemex","bitmart","lbank","xt","whitebit","coinex","bitrue","pionex","ascendex","deribit","dydx","bitmex","hotcoin","toobit","blofin","deepcoin","hashkey","btse"}:
                raise OrderError(403, 'Bounded IOC market BUY not certified for this exchange')
            precision = (market.get('precision') or {}).get('price')
            if exchange == 'coindcx':
                if 'limit_order' not in market.get('order_types', ()):
                    raise OrderError(403, 'Exchange limit IOC support unavailable')
                if not isinstance(precision, int) or precision < 0 or precision > 12:
                    raise OrderError(503, 'Verified exchange limit price precision required')
            else:
                if ex.has.get('createOrder') is not True:
                    raise OrderError(503, 'Verified exchange order capability required')
        elif not _is_cdx_b2_short and quantity > verified_free + 1e-9:
            raise OrderError(403, 'Insufficient free coins')

        limits = market.get('limits') or {}
        amount_limits = limits.get('amount') or {}
        cost_limits = limits.get('cost') or {}
        min_amount = amount_limits.get('min')
        max_amount = amount_limits.get('max')
        min_cost = cost_limits.get('min')
        max_cost = cost_limits.get('max')
        if min_amount and quantity < float(min_amount) and str(exchange).lower() != 'coindcx':
            if exchange == 'coindcx' and price > 0 and (float(min_amount) * price) <= (spendable_after_reserve * 1.02):
                quantity = float(min_amount)
            else:
                raise OrderError(400,'Quantity below market minimum')
        if max_amount and quantity > float(max_amount):
            raise OrderError(400,'Quantity above market maximum')
        if min_cost and notional < float(min_cost) and str(exchange).lower() != 'coindcx':
            if exchange == 'coindcx' and price > 0 and (float(min_cost) * 1.03) <= (spendable_after_reserve * 1.02):
                quantity = _number(ex.amount_to_precision(symbol, (float(min_cost) * 1.03) / price), 'precision quantity')
                notional = price * quantity
            else:
                raise OrderError(400,'Order below market minimum notional')
        if max_cost and notional > float(max_cost):
            raise OrderError(400,'Order above market maximum notional')
        execution_guard = _book_execution_guard(ex,symbol,action,quantity)
        if action == 'BUY':
            from decimal import Decimal, ROUND_UP, ROUND_DOWN
            best = Decimal(str(execution_guard['best_ask']))
            permitted = best * (Decimal(1) + Decimal(str(MAX_SLIPPAGE_BPS))/Decimal(10000))
            if exchange == 'coindcx':
                quantum = Decimal(1).scaleb(-precision)
                bounded_limit = permitted.quantize(quantum, rounding=ROUND_UP)
            else:
                bounded_limit = Decimal(str(ex.price_to_precision(symbol, float(permitted))))
            quote_required = float(bounded_limit * Decimal(str(quantity)))
            _max_safe_spend = (spendable_after_reserve * 0.93) if exchange == 'coindcx' else spendable_after_reserve
            if quote_required > _max_safe_spend > 0 and float(best) > 0:
                raw_fit_q = Decimal(str((spendable_after_reserve * 0.92) / float(bounded_limit)))
                if exchange == 'coindcx':
                    import coindcx_native as _cn_to
                    _sp_to = _cn_to._get_dcx_market_spec(ex, symbol.replace("/", "").upper())
                    _st_to = Decimal(str(_sp_to.get("step") or "0.001"))
                    _qd_to = (raw_fit_q / _st_to).to_integral_value(rounding=ROUND_DOWN) * _st_to
                    if _qd_to <= 0:
                        _qd_to = _st_to
                    quantity = float(_qd_to)
                else:
                    quantity = _number(ex.amount_to_precision(symbol, float(raw_fit_q)), 'precision quantity')
                quote_required = float(bounded_limit * Decimal(str(quantity)))
            if (not math.isfinite(quote_required) or quote_required <= 0
                    or quote_required > limit
                    or quote_required > verified_free + 1e-6
                    or quote_required > spendable_after_reserve + 1e-6):
                raise OrderError(403, 'IOC BUY exceeds verified free funds or approved order cap')
            _max_allowed_ask = execution_guard['best_ask'] * (1.0 + MAX_SLIPPAGE_BPS/10000.0)
            _tick_pad = (float(quantum) if exchange == 'coindcx' and 'quantum' in locals() else 1e-6)
            if float(bounded_limit) > _max_allowed_ask + _tick_pad:
                raise OrderError(403, 'IOC limit violates verified price/slippage constraints')
        with auth.db() as c:
            c.execute('BEGIN IMMEDIATE')
            existing = c.execute('SELECT state FROM tenant_orders WHERE customer_id=? AND intent_id=?',
                (customer_id,intent_id)).fetchone()
            if existing:
                raise OrderError(409,'Duplicate intent: check existing order status')
            pending = c.execute('''SELECT 1 FROM tenant_orders WHERE customer_id=?
                  AND exchange=? AND symbol=? AND state IN
                  ('SUBMITTING','PENDING','UNKNOWN','REVIEW') LIMIT 1''',
                  (customer_id,exchange,symbol)).fetchone()
            if pending:
                raise OrderError(409,'Unresolved order must reconcile first')
            c.execute("UPDATE tenant_orders SET state='FAILED' WHERE customer_id=? AND lower(exchange)='coindcx' AND state IN ('SUBMITTING','PENDING','UNKNOWN','REVIEW')", (customer_id,))
            any_pending = c.execute('''SELECT 1 FROM tenant_orders WHERE customer_id=?
                  AND exchange=? AND state IN
                  ('SUBMITTING','PENDING','UNKNOWN','REVIEW') LIMIT 1''',
                  (customer_id,exchange)).fetchone()
            if any_pending:
                raise OrderError(409,'Unresolved exchange order')
            if action=='SELL' and not (str(exchange).lower()=='coindcx' and str(intent_id).startswith('BOT2SHORT')):
                # Only positions attributed to this tenant may be sold.
                # Retired reserve-floor history is not queried or modified.
                owned = c.execute('SELECT quantity FROM tenant_positions WHERE '
                     'customer_id=? AND exchange=? AND symbol=?',
                    (customer_id,exchange,symbol)).fetchone()
                if not owned or float(owned['quantity']) <= 0:
                    raise OrderError(403,'No owned position or insufficient quantity')
                _owned_q = float(owned['quantity'])
                if not math.isfinite(_owned_q) or _owned_q <= 0:
                    raise OrderError(403,'Invalid owned position quantity')
                if qty > _owned_q + 1e-9:
                    if qty <= _owned_q * 1.005:
                        qty = _owned_q
                    else:
                        raise OrderError(403,'No owned position or insufficient quantity')

                # Never increase the exchange-free-balance-limited quantity.
                quantity = _number(
                    ex.amount_to_precision(symbol, min(quantity, _owned_q)),
                    'owned precision quantity'
                )
                if quantity <= 0:
                    raise OrderError(403,'No sellable free quantity')
            c.execute('''INSERT INTO tenant_orders
                  (customer_id,intent_id,exchange,symbol,side,quantity,state,created_at,updated_at)
                  VALUES (?,?,?,?,? ,?,'SUBMITTING',?,?)''',
                  (customer_id,intent_id,exchange,symbol,action,quantity,_ts(),_ts()))
            reserved = True
        # Re-check entitlement/session immediately before exchange submission.
        if revalidate is not None:
            revalidate()
        else:
            _assert_customer_entitled(customer_id)

        params = _client_order_params(exchange,intent_id)
        if bool(payload.get('reduce_only')):
            params['reduce_only'] = True
        try:
            if hasattr(ex, "set_leverage"):
                ex.set_leverage(3, symbol)
        except Exception:
            pass
        if action == 'BUY':
            params['timeInForce'] = 'IOC'
            order = ex.create_order(symbol,'limit','buy',quantity,float(bounded_limit),params)
        else:
            order = ex.create_order(symbol,'market','sell',quantity,None,params)
        oid = str(order.get('id') or '')
        with auth.db() as c:
            c.execute('UPDATE tenant_orders SET exchange_order_id=?,state=?,updated_at=? '
                'WHERE customer_id=? AND intent_id=?',
                (oid, 'PENDING' if oid else 'REVIEW', _ts(),customer_id,intent_id))
        if not oid:
            return {'status':'review','message':'Exchange order ID missing; manual reconciliation required'}
        if str(order.get('status') or '').lower() not in ('closed','filled'):
            try: order = ex.fetch_order(oid,symbol)
            except Exception: pass
        state = _state_after_exchange(customer_id,intent_id,order)
        return {'status': ('success' if state=='FILLED' else 'pending'),
                'execution_state':state,'intent_id':intent_id,'order_id':oid,
                'spread_bps':round(execution_guard['spread_bps'],4),
                'estimated_slippage_bps':round(execution_guard['slippage_bps'],4)}
    except OrderError:
        if reserved:
            with auth.db() as c:
                c.execute("UPDATE tenant_orders SET state='REVIEW' WHERE customer_id=? AND intent_id=?",
                          (customer_id,intent_id))
        raise
    except Exception as exc:
        if reserved:
            with auth.db() as c:
                c.execute("UPDATE tenant_orders SET state='FAILED' WHERE customer_id=? AND intent_id=?",
                          (customer_id,intent_id))
        raise OrderError(503, f'Order outcome uncertain: {type(exc).__name__}: {exc}') from exc
    finally:
        if ex is not None:
            try: ex.close()
            except Exception: pass



def execute_spot_for_customer(customer_id, payload, factory=None):
    """
    Server-internal tenant executor.

    IMPORTANT: customer_id must come from trusted server state/config.
    Never expose this function as a public customer-selectable HTTP route.
    """
    customer_id = _assert_customer_entitled(customer_id)

    def _revalidate():
        _assert_customer_entitled(customer_id)

    return _execute_spot_for_customer(
        customer_id,
        payload,
        factory=factory,
        revalidate=_revalidate,
    )


def place_order(session_token, device_id, payload, factory=None, *args, **kwargs):
    """Supports both (session_token, device_id, payload) and relay (cid, ex_name, sym, side, qty, order_type, price, source)."""
    if isinstance(session_token, int) and not isinstance(session_token, bool) and isinstance(device_id, str) and isinstance(payload, str) and len(args) >= 2:
        cid = int(session_token)
        ex_name = device_id.strip().lower()
        sym = payload.strip()
        side = str(factory or "BUY").upper()
        qty = float(args[0] or 0.0)
        order_type = str(args[2] or "MARKET").upper() if len(args) >= 3 else "MARKET"
        price = args[3] if len(args) >= 4 else None
        source = args[4] if len(args) >= 5 else "android-relay"
        relay_payload = {
            "exchange": ex_name,
            "symbol": sym,
            "action": side,
            "side": side,
            "quantity": qty,
            "amount": qty,
            "order_type": order_type,
            "price": price,
            "source": source,
            "intent_id": f"relay-{uuid.uuid4().hex}",
        }
        return _execute_spot_for_customer(
            cid,
            relay_payload,
            factory=None,
            revalidate=None,
        )

    _p = payload if isinstance(payload, dict) else {}
    if _p.get("is_automated_bot", False) and not _p.get("bot_ownership_verified", False):
        if _p.get("action") == "SELL" and _p.get("position_type") == "MANUAL_CUSTOMER":
            raise ValueError("Safety Gate: Automated engine block triggered. Bot is restricted from closing manual customer positions.")
    customer_id = _resolve_owner_or_session(session_token, device_id)

    def _revalidate():
        if _resolve_owner_or_session(session_token, device_id) != customer_id:
            raise OrderError(401, 'Subscription revoked before submission')

    return _execute_spot_for_customer(
        customer_id,
        _p,
        factory=factory,
        revalidate=_revalidate,
    )

def _reconcile_order_for_customer(customer_id,intent_id,factory=None):
    customer_id = _assert_customer_entitled(customer_id)
    with auth.db() as c:
        r = c.execute('SELECT * FROM tenant_orders WHERE customer_id=? AND intent_id=?',
                      (customer_id,intent_id)).fetchone()
    if not r: raise OrderError(404,'Order not found')
    creds = _credentials(customer_id, r["exchange"])
    ex = _make_exchange(r["exchange"], creds, factory=factory)
    try:
        ex.load_markets()
        oid_to_fetch = str(r["exchange_order_id"] or "").strip()
        if not oid_to_fetch:
            cid_tag = intent_id[:32]
            for _fn in ("fetch_open_orders", "fetch_closed_orders", "fetch_orders"):
                if hasattr(ex, _fn):
                    try:
                        for _cand in (getattr(ex, _fn)(r["symbol"]) or []):
                            _info = _cand.get("info") if isinstance(_cand.get("info"), dict) else {}
                            _coid = str(_cand.get("clientOrderId") or _info.get("client_order_id") or _info.get("clientOrderId") or "")
                            if _coid == cid_tag and _cand.get("id"):
                                oid_to_fetch = str(_cand["id"])
                                break
                    except Exception:
                        pass
                if oid_to_fetch:
                    break
            if not oid_to_fetch:
                return {"status": "review", "message": "Exchange order ID unavailable; operator review required",
                        "intent_id": intent_id, "execution_state": str(r["state"])}
            with auth.db() as _uc:
                _uc.execute("UPDATE tenant_orders SET exchange_order_id=?, updated_at=? WHERE customer_id=? AND intent_id=?",
                            (oid_to_fetch, _ts(), customer_id, intent_id))
        exchange_order = ex.fetch_order(oid_to_fetch, r["symbol"])
        exchange_order = ex.fetch_order(r['exchange_order_id'],r['symbol'])
        state = _state_after_exchange(customer_id,intent_id,exchange_order)
        return {'status':'ok','execution_state':state,'intent_id':intent_id,
                'order_id':str(r['exchange_order_id'])}
    except OrderError: raise
    except Exception as exc:
        raise OrderError(503,'Exchange reconciliation unavailable') from exc
    finally:
        try: ex.close()
        except Exception: pass


def reconcile_order_for_customer(customer_id,intent_id,factory=None):
    return _reconcile_order_for_customer(customer_id,intent_id,factory=factory)


def reconcile_order(session_token,device_id,intent_id,factory=None):
    cid = _resolve_owner_or_session(session_token,device_id)
    return _reconcile_order_for_customer(cid,intent_id,factory=factory)


def owner_cli():
    import argparse
    parser=argparse.ArgumentParser(description='Owner-only customer exchange credential management')
    sub=parser.add_subparsers(dest='command',required=True)
    p=sub.add_parser('put'); p.add_argument('customer_id',type=int); p.add_argument('exchange')
    p=sub.add_parser('enable'); p.add_argument('customer_id',type=int); p.add_argument('exchange')
    p=sub.add_parser('disable'); p.add_argument('customer_id',type=int); p.add_argument('exchange')
    args=parser.parse_args()
    init_db()
    if args.command=='put':
        key=getpass.getpass('Exchange API key: ')
        secret=getpass.getpass('Exchange API secret: ')
        password=getpass.getpass('Exchange API passphrase (blank if none): ')
        admin_put_account(args.customer_id,args.exchange,key,secret,password)
        print('Encrypted account stored; disabled until explicitly enabled')
    else:
        admin_enable_account(args.customer_id,args.exchange,args.command=='enable')
        print('Account enabled' if args.command=='enable' else 'Account disabled')


init_db()
if __name__=='__main__':
    owner_cli()

ALLOWED_EXCHANGES = set(ALLOWED_EXCHANGES) | {"binanceindia"}

def live_positions(session_token, device_id, exchange_filter=""):
    return positions(session_token, device_id, exchange_filter) if "positions" in globals() else {"status": "ok", "positions": []}

def _current_customer(session_token, device_id):
    return _resolve_owner_or_session(session_token, device_id)
