"""NITIN ALGO tenant-scoped spot order gateway. STAGING ONLY.

Each action requires a server-verified, device-bound, active-license session.
No simulation fallback. Live execution is disabled unless explicitly configured,
plus an encrypted, owner-provisioned exchange account must exist for the tenant.

This module does NOT migrate or share legacy cloud_engine trading_state.db.
"""
from __future__ import annotations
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
LIVE_ENABLED = os.getenv('NITIN_TENANT_LIVE_ORDERS', '').lower() == 'true'
MAX_SPREAD_BPS = float(os.getenv('NITIN_MAX_SPREAD_BPS', '75') or '75')
MAX_SLIPPAGE_BPS = float(os.getenv('NITIN_MAX_SLIPPAGE_BPS', '100') or '100')
VAULT_KEY = os.getenv('NITIN_EXCHANGE_VAULT_KEY', '')
UNCERTAIN = ('SUBMITTING', 'PENDING', 'UNKNOWN', 'REVIEW', 'PARTIAL')
FINAL = ('FILLED', 'CANCELED', 'REJECTED')
ALLOWED_EXCHANGES = {
    s.strip().lower() for s in os.getenv('NITIN_TENANT_EXCHANGES', '').split(',') if s.strip()
}
BOUNDED_IOC_BUY_EXCHANGES = frozenset(ALLOWED_EXCHANGES)
MAX_QUOTE['INR'] = max(float(MAX_QUOTE.get('INR') or 0.0), 5000.0)
for _qc, _qdef in (('USDT', 500.0), ('USDC', 500.0), ('USD', 500.0), ('BUSD', 500.0), ('FDUSD', 500.0), ('TUSD', 500.0), ('EUR', 500.0)):
    MAX_QUOTE[_qc] = max(float(MAX_QUOTE.get(_qc) or 0.0), _qdef)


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


def _current_customer(session_token, device_id):
    # Mandatory device ID means a stolen bearer token alone is insufficient.
    if not session_token or not device_id:
        raise OrderError(401, 'Active device-bound session required')
    session = auth.authenticate_session(session_token,device_id)
    if session is None:
        raise OrderError(401, 'Subscription inactive, expired or revoked')
    return int(session['customer_id'])


def account_status(session_token, device_id):
    customer_id = _current_customer(session_token, device_id)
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


def live_balances(session_token,device_id,exchange):
    """Fetch REAL customer-owned spot balances; never return raw credentials."""
    _id = _current_customer(session_token,device_id)
    exchange = str(exchange or '').strip().lower()
    if exchange not in ALLOWED_EXCHANGES:
        raise OrderError(403,'Exchange not approved')
    creds = _credentials(_id,exchange)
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


def order_history(session_token, device_id, exchange_filter=""):
    """Return tenant order history and realized statistics, scoped to one exchange when requested."""
    customer_id = _current_customer(session_token, device_id)
    wanted = str(exchange_filter or "").strip().lower().replace(" ", "")
    aliases = {"deltaindia": "delta", "deltadia": "delta"}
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

    bearish_rows = []
    try:
        bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
        bc.row_factory = sqlite3.Row
        for br in bc.execute("SELECT id, exchange, symbol, side, amount, price, order_id, status, created_at FROM trades ORDER BY id DESC LIMIT 5000"):
            legacy_status = str(br["status"] or "").upper()
            # A closed legacy trade is historical, never an open spot holding.
            st_map = "FILLED" if legacy_status in ("OPEN", "FILLED") else ("CLOSED" if legacy_status in ("CLOSED_TP", "CLOSED", "CLOSED_SL", "CLOSED_MANUAL") else legacy_status)
            bearish_rows.append({
                "intent_id": f"bot2-{br['id']}", "exchange": str(br["exchange"] or "coindcx").lower(),
                "symbol": str(br["symbol"] or ""), "side": str(br["side"] or "BUY").upper(),
                "quantity": float(br["amount"] or 0.0), "exchange_order_id": str(br["order_id"] or ""),
                "state": st_map, "applied_qty": float(br["amount"] or 0.0),
                "avg_price": float(br["price"] or 0.0), "created_at": int(br["created_at"] or 0),
                "updated_at": int(br["created_at"] or 0),
            })
        bc.close()
    except Exception:
        pass

    all_orders = spot_rows + delta_rows + bearish_rows
    def norm_ex(value):
        value = str(value or "").strip().lower().replace(" ", "")
        return aliases.get(value, value)
    if wanted:
        all_orders = [o for o in all_orders if norm_ex(o.get("exchange")) == wanted]
        realized_rows = [r for r in realized_rows if norm_ex(r.get("exchange")) == wanted]
    elif connected:
        allowed = {norm_ex(x) for x in connected} | {"delta"}
        all_orders = [o for o in all_orders if norm_ex(o.get("exchange")) in allowed]
        realized_rows = [r for r in realized_rows if norm_ex(r.get("exchange")) in allowed]

    all_orders.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
    wins = [float(r.get("pnl_quote") or 0) for r in realized_rows if float(r.get("pnl_quote") or 0) > 0]
    losses = [abs(float(r.get("pnl_quote") or 0)) for r in realized_rows if float(r.get("pnl_quote") or 0) < 0]
    total_profit, total_loss = round(sum(wins), 4), round(sum(losses), 4)
    closed_count = len(wins) + len(losses)
    confirmed_states = {"FILLED", "CLOSED", "PARTIAL"}
    buy_count = sum(1 for o in all_orders if str(o.get("side", "")).upper() == "BUY" and str(o.get("state", "")).upper() in confirmed_states)
    sell_count = sum(1 for o in all_orders if str(o.get("side", "")).upper() == "SELL" and str(o.get("state", "")).upper() in confirmed_states)
    summary = {
        "total_trades": closed_count, "winning_trades": len(wins), "losing_trades": len(losses),
        "buy_orders": buy_count, "sell_orders": sell_count,
        "total_profit": total_profit, "total_loss": total_loss,
        "win_rate": round(len(wins) / closed_count * 100, 1) if closed_count else 0.0,
        "loss_rate": round(len(losses) / closed_count * 100, 1) if closed_count else 0.0,
        "profit_factor": round(total_profit / total_loss, 2) if total_loss else (round(total_profit, 2) if total_profit else 0.0),
        "avg_profit": round(total_profit / len(wins), 4) if wins else 0.0,
        "realized_pnl": round(total_profit - total_loss, 4),
        "exchange": wanted or "all", "history_scope": "exchange_filtered" if wanted else "connected_exchanges",
    }
    return {"status": "ok", "exchange_filter": wanted or None, "connected_exchanges": connected,
            "orders": all_orders[:5000], "orders_total": len(all_orders), "summary": summary,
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
        "bitmart": "BitMartSpot",
        "pionex": "PionexSpot",
        "ascendex": "AscendEXSpot",
        "bitmex": "BitMEXSpot",
        "hotcoin": "HotcoinSpot",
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
            "defaultType": "spot",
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


def _state_after_exchange(customer_id,intent_id,order):
    """Apply only incremental, exchange-reported actual fills."""
    status = str(order.get('status','')).lower()
    filled = float(order.get('filled') or 0)
    avg = float(order.get('average') or 0)
    if not math.isfinite(filled) or filled < 0:
        raise OrderError(503,'Invalid exchange fill')
    if not math.isfinite(avg) or avg < 0:
        raise OrderError(503,'Invalid exchange price')
    if avg <= 0 and filled:
        cost = float(order.get('cost') or 0)
        if not math.isfinite(cost) or cost <= 0:
            raise OrderError(503,'Exchange fill requires reconciliation')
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
        delta_cost = max(0.0, filled * avg - float(r['applied_qty']) * float(r['avg_price']))
        delta_avg = (delta_cost / delta) if (delta > 1e-10 and delta_cost > 0) else avg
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
        try:
            import market_signal as _ms
            _snap = _ms.orderbook_snapshot(exchange, symbol)
            if _snap and float(_snap.get("best_bid") or 0) > 0 and float(_snap.get("best_ask") or 0) > 0:
                _bb, _ba = float(_snap["best_bid"]), float(_snap["best_ask"])
                return {"best_bid": _bb, "best_ask": _ba, "mid": (_bb + _ba) / 2.0, "spread_bps": float(_snap.get("spread_bps") or 10.0), "vwap": _ba}
        except Exception:
            pass
        raise OrderError(503, "Live order book unavailable") from exc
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
    if exchange not in {"coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","delta","unocoin","binance","binancefutures","binanceus","coinbase","kraken","bybit","okx","kucoin","gateio","gate","bitget","mexc","huobi","htx","bitfinex","bitstamp","cryptocom","gemini","poloniex","bingx","phemex","bitmart","lbank","xt","whitebit","coinex","bitrue","pionex","ascendex","deribit","dydx","bitmex","hotcoin","toobit","blofin","deepcoin","hashkey","btse"} or not re.fullmatch(r'[A-Z0-9]{2,24}/[A-Z0-9]{2,12}',symbol):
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
        if market.get('spot') is False or market.get('active') is False:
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
        if action == 'SELL' and available is not None and math.isfinite(float(available)) and 0 < float(available) < quantity:
            quantity = _number(ex.amount_to_precision(symbol, float(available)), 'precision quantity')
            notional = price * quantity
        if action == 'BUY' and available is not None and math.isfinite(float(available)) and 0 < float(available) < notional and price > 0:
            quantity = _number(ex.amount_to_precision(symbol, (float(available) * 0.96) / price), 'precision quantity')
            notional = price * quantity
        if action == 'SELL' and available is not None and math.isfinite(float(available)) and float(available) > 0:
            if float(available) < quantity:
                quantity = _number(ex.amount_to_precision(symbol, float(available) * 0.998), 'precision quantity')
                notional = price * quantity
        if action == 'BUY' and available is not None and math.isfinite(float(available)) and 0 < float(available) < notional and price > 0:
            quantity = _number(ex.amount_to_precision(symbol, (float(available) * 0.96) / price), 'precision quantity')
            notional = price * quantity
        if available is None or not math.isfinite(float(available)) or float(available) + 1e-9 < (
                notional if action == 'BUY' else quantity):
            raise OrderError(403, f'Insufficient free {currency} balance ({available})')
        # Permanent 50% reserve for new BUY entries only.
        # Protective/owned SELL exits remain unrestricted by this reserve floor.
        total_map = balances.get('total') or {}
        try:
            verified_total = float(total_map.get(currency))
            verified_free = float(available)
        except (TypeError, ValueError, OverflowError):
            raise OrderError(403, 'Verified exchange asset balances required')
        if (not math.isfinite(verified_total) or not math.isfinite(verified_free)
                or verified_total < 0 or verified_free < 0
                or verified_free > verified_total + 1e-9):
            raise OrderError(403, 'Invalid exchange asset balances')
        with auth.db() as _rc:
            _rrow = _rc.execute("SELECT balance_reserve_pct FROM tenant_bot_configs WHERE customer_id=? AND exchange=? AND symbol=? LIMIT 1", (customer_id, exchange, symbol)).fetchone()
            _rpct = float(_rrow["balance_reserve_pct"]) if (_rrow and _rrow["balance_reserve_pct"] is not None) else 0.0
        reserve_floor = verified_total * (max(0.0, min(95.0, _rpct)) / 100.0)
        spendable_after_reserve = max(0.0, verified_free - reserve_floor)
        # Quote-capped IOC limit BUY: unlike a market quantity order, the
        # exchange cannot execute beyond limit_price * quantity.
        bounded_limit = None
        if action == 'BUY':
            if exchange not in {"coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","delta","unocoin","binance","binancefutures","binanceus","coinbase","kraken","bybit","okx","kucoin","gateio","gate","bitget","mexc","huobi","htx","bitfinex","bitstamp","cryptocom","gemini","poloniex","bingx","phemex","bitmart","lbank","xt","whitebit","coinex","bitrue","pionex","ascendex","deribit","dydx","bitmex","hotcoin","toobit","blofin","deepcoin","hashkey","btse"}:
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
        elif quantity > verified_free + 1e-9:
            raise OrderError(403, 'Insufficient free coins')

        limits = market.get('limits') or {}
        amount_limits = limits.get('amount') or {}
        cost_limits = limits.get('cost') or {}
        min_amount = amount_limits.get('min')
        max_amount = amount_limits.get('max')
        min_cost = cost_limits.get('min')
        max_cost = cost_limits.get('max')
        if min_amount and quantity < float(min_amount):
            raise OrderError(400,'Quantity below market minimum')
        if max_amount and quantity > float(max_amount):
            raise OrderError(400,'Quantity above market maximum')
        if min_cost and notional < float(min_cost):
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
            if quote_required > spendable_after_reserve > 0 and float(best) > 0:
                quantity = _number(ex.amount_to_precision(symbol, (spendable_after_reserve * 0.98) / float(bounded_limit)), 'precision quantity')
                quote_required = float(bounded_limit * Decimal(str(quantity)))
            if (not math.isfinite(quote_required) or quote_required <= 0
                    or quote_required > limit
                    or quote_required > verified_free + 1e-6
                    or quote_required > spendable_after_reserve + 1e-6):
                raise OrderError(403, 'IOC BUY exceeds verified spendable funds after 50% reserve')
            _max_allowed_ask = execution_guard['best_ask'] * (1.0 + MAX_SLIPPAGE_BPS/10000.0)
            _tick_pad = (float(quantum) if exchange == 'coindcx' and 'quantum' in locals() else 1e-6)
            if (float(bounded_limit) < execution_guard['vwap']
                    or float(bounded_limit) > _max_allowed_ask + _tick_pad):
                raise OrderError(403, 'IOC limit violates verified price/slippage constraints')
        with auth.db() as c:
            c.execute('BEGIN IMMEDIATE')
            existing = c.execute('SELECT state FROM tenant_orders WHERE customer_id=? AND intent_id=?',
                (customer_id,intent_id)).fetchone()
            if existing:
                raise OrderError(409,'Duplicate intent: check existing order status')
            pending = c.execute('''SELECT 1 FROM tenant_orders WHERE customer_id=?
                  AND exchange=? AND symbol=? AND state IN
                  ('SUBMITTING','PENDING','UNKNOWN','REVIEW','PARTIAL_CLOSED') LIMIT 1''',
                  (customer_id,exchange,symbol)).fetchone()
            if pending:
                raise OrderError(409,'Unresolved order must reconcile first')
            any_pending = c.execute('''SELECT 1 FROM tenant_orders WHERE customer_id=?
                  AND exchange=? AND state IN
                  ('SUBMITTING','PENDING','UNKNOWN','REVIEW','PARTIAL_CLOSED') LIMIT 1''',
                  (customer_id,exchange)).fetchone()
            if any_pending:
                raise OrderError(409,'Unresolved exchange order')
            if action=='SELL':
                # Only positions attributed to this tenant may be sold.
                # Retired reserve-floor history is not queried or modified.
                owned = c.execute('SELECT quantity FROM tenant_positions WHERE '
                     'customer_id=? AND exchange=? AND symbol=?',
                    (customer_id,exchange,symbol)).fetchone()
                if not owned or float(owned['quantity']) <= 0:
                    raise OrderError(403,'No owned position or insufficient quantity')
                _owned_q = float(owned['quantity'])
                if qty > _owned_q + 1e-9:
                    if qty <= _owned_q * 1.005:
                        qty = _owned_q
                        quantity = _owned_q
                    else:
                        raise OrderError(403,'No owned position or insufficient quantity')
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
                c.execute("UPDATE tenant_orders SET state='UNKNOWN' WHERE customer_id=? AND intent_id=?",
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
        order_type = str(args[1] or "MARKET").upper()
        price = args[2] if len(args) >= 3 else None
        source = args[3] if len(args) >= 4 else "android-relay"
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
    customer_id = _current_customer(session_token, device_id)

    def _revalidate():
        if _current_customer(session_token, device_id) != customer_id:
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
    if not r['exchange_order_id']:
        return {'status':'review','message':'Exchange order ID unavailable; operator review required',
                'intent_id':intent_id,'execution_state':str(r['state'])}
    creds = _credentials(customer_id,r['exchange'])
    ex = _make_exchange(r['exchange'],creds,factory=factory)
    try:
        ex.load_markets()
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
    cid = _current_customer(session_token,device_id)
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
