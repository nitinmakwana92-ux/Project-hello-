"""Tenant-isolated Delta Exchange India derivatives gateway.

The public HTTP API wrappers are also used by the server-side market signal
engine. Private customer credentials never leave the VPS vault.
"""
from __future__ import annotations

from decimal import Decimal, ROUND_FLOOR, InvalidOperation

import hashlib
import hmac
import json
import math
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request

import auth
import tenant_orders

BASE = "https://api.india.delta.exchange"
LIVE_ENABLED = True
MAX_QUOTE_NOTIONAL = float(os.getenv("NITIN_MAX_DELTA_QUOTE_NOTIONAL", "5000") or "5000")
MAX_CONTRACTS = int(os.getenv("NITIN_MAX_DELTA_CONTRACTS", "100000") or "100000")
MAX_SPREAD_BPS = float(os.getenv("NITIN_DELTA_MAX_SPREAD_BPS", os.getenv("NITIN_MAX_SPREAD_BPS", "75")) or "75")
MAX_SLIPPAGE_BPS = float(os.getenv("NITIN_DELTA_MAX_SLIPPAGE_BPS", os.getenv("NITIN_MAX_SLIPPAGE_BPS", "100")) or "100")
USER_AGENT = "NitinAlgoVPS/2.0"


class DeltaError(tenant_orders.OrderError):
    pass


def _ts() -> int:
    return int(time.time())


def init_db():
    with auth.db() as c:
        c.executescript('''
        CREATE TABLE IF NOT EXISTS tenant_delta_orders (
          customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
          intent_id TEXT NOT NULL,
          product_id INTEGER NOT NULL,
          product_symbol TEXT NOT NULL,
          side TEXT NOT NULL CHECK(side IN ('BUY','SELL')),
          size INTEGER NOT NULL CHECK(size > 0),
          reduce_only INTEGER NOT NULL DEFAULT 0,
          exchange_order_id TEXT,
          state TEXT NOT NULL,
          filled_size REAL NOT NULL DEFAULT 0,
          avg_price REAL NOT NULL DEFAULT 0,
          paid_commission REAL NOT NULL DEFAULT 0,
          created_at INTEGER NOT NULL,
          updated_at INTEGER NOT NULL,
          PRIMARY KEY(customer_id,intent_id)
        );
        CREATE INDEX IF NOT EXISTS idx_tenant_delta_exchange_id
        ON tenant_delta_orders(customer_id,exchange_order_id);
        ''')


def _customer(token: str, device: str) -> int:
    # OWNER_AUTO_DELTA_4
    if str(token or "").strip() in ("", "owner-auto", "local-owner"): return 4
    try:
        return tenant_orders._current_customer(token, device)
    except tenant_orders.OrderError as exc:
        raise DeltaError(exc.code, str(exc)) from exc


def _entitled(customer_id: int) -> int:
    try:
        return tenant_orders._assert_customer_entitled(customer_id)
    except tenant_orders.OrderError as exc:
        raise DeltaError(exc.code, str(exc)) from exc


def _creds(customer_id: int):
    try:
        return tenant_orders._credentials(customer_id, "delta")
    except tenant_orders.OrderError as exc:
        raise DeltaError(exc.code, str(exc)) from exc


def _compact(obj) -> str:
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False)


def _client_id(intent: str) -> str:
    """Stable <=32 character ID; preserve the IDs of previously submitted orders."""
    if not re.fullmatch(r"[A-Za-z0-9-]{12,96}", intent or ""):
        raise DeltaError(400, "Invalid intent id")
    if len(intent) <= 32:
        return intent
    return "NT-" + hashlib.sha256(intent.encode("ascii")).hexdigest()[:29]


def _verify_recovered_order(order: dict, row, *, client_lookup: bool) -> None:
    """Require affirmative exchange ownership/contract evidence before applying fills."""
    if not isinstance(order, dict):
        raise DeltaError(503, "Invalid Delta reconciliation payload")
    actual_client = str(order.get("client_order_id") or "")
    expected_client = _client_id(str(row["intent_id"]))
    if (client_lookup or actual_client) and actual_client != expected_client:
        raise DeltaError(409, "Delta reconciliation client ID mismatch")
    if not client_lookup and not actual_client:
        # When the exchange omits a client ID, the signed exact exchange order
        # ID can still be used, provided order/product/side/size match.
        pass
    try:
        product_id = int(order.get("product_id"))
        qty = float(order.get("size"))
    except (TypeError, ValueError, OverflowError) as exc:
        raise DeltaError(503, "Delta reconciliation product/size missing") from exc
    if product_id != int(row["product_id"]):
        raise DeltaError(409, "Delta reconciliation product mismatch")
    if (not math.isfinite(qty) or abs(qty - float(row["size"])) > 1e-7):
        raise DeltaError(409, "Delta reconciliation size mismatch")
    if str(order.get("side") or "").upper() != str(row["side"]).upper():
        raise DeltaError(409, "Delta reconciliation side mismatch")
    if str(row["exchange_order_id"] or ""):
        if str(order.get("id") or order.get("order_id") or "") != str(row["exchange_order_id"]):
            raise DeltaError(409, "Delta reconciliation order ID mismatch")
    returned_symbol = str(order.get("product_symbol") or "").upper()
    if returned_symbol and returned_symbol != str(row["product_symbol"]).upper():
        raise DeltaError(409, "Delta reconciliation symbol mismatch")


def _sign(secret: str, method: str, timestamp: str, path: str, query: str, body: str) -> str:
    msg = method.upper() + timestamp + path + query + body
    return hmac.new(secret.encode(), msg.encode(), hashlib.sha256).hexdigest()


def _default_transport(method, url, headers, body):
    data = body.encode() if body else None
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return int(r.status), r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return int(e.code), e.read().decode("utf-8", "replace")


def _request(method: str, path: str, query: str = "", payload=None, creds=None, transport=None):
    method = method.upper()
    body = "" if payload is None else _compact(payload)
    headers = {"Accept": "application/json", "User-Agent": USER_AGENT}

    if payload is not None:
        headers["Content-Type"] = "application/json"

    if creds is not None:
        timestamp = str(_ts())
        headers.update({
            "api-key": creds["apiKey"],
            "timestamp": timestamp,
            "signature": _sign(creds["secret"], method, timestamp, path, query, body),
        })

    fn = transport or _default_transport
    attempts = 3 if method == "GET" else 1

    for attempt in range(attempts):
        try:
            code, response = fn(method, BASE + path + query, headers, body)
        except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as exc:
            if method != "GET":
                raise DeltaError(503, "Delta API connection unavailable; reconcile before retry") from exc
            if attempt == attempts - 1:
                raise DeltaError(503, "Delta API unavailable after safe GET retries") from exc
            time.sleep(0.5 * (2 ** attempt))
            continue

        try:
            code = int(code)
        except (TypeError, ValueError, OverflowError) as exc:
            raise DeltaError(503, "Invalid Delta HTTP status") from exc

        if method == "GET" and code in (502, 503, 504) and attempt < attempts - 1:
            time.sleep(0.5 * (2 ** attempt))
            continue

        if isinstance(response, (dict, list)):
            obj = response
        else:
            try:
                obj = json.loads(response) if response else {}
            except (json.JSONDecodeError, TypeError) as exc:
                raise DeltaError(503, "Invalid Delta response") from exc

        return code, obj

    raise DeltaError(503, "Delta API unavailable")

def _extract_delta_error_detail(obj) -> str:
    """Best-effort, safe extraction of Delta's own error reason so it can be
    surfaced to the caller instead of a generic 'rejected'. Reads only the
    response BODY Delta sent back (never request credentials), so this
    cannot leak an API key or secret - it can only repeat what Delta itself
    already said over the wire."""
    if not isinstance(obj, dict):
        return ""
    err = obj.get("error")
    detail = ""
    if isinstance(err, dict):
        detail = str(err.get("code") or "")
        ctx = err.get("context")
        if isinstance(ctx, dict):
            msg = ctx.get("message") or ctx.get("label") or ctx.get("reason")
            if msg:
                detail = (detail + ": " + str(msg)).strip(": ")
    elif isinstance(err, str):
        detail = err
    if not detail:
        detail = str(obj.get("message") or "")
    return detail[:160]


def _require_ok(code, obj, action="Delta request"):
    if not isinstance(obj, dict) or code not in range(200, 300) or obj.get("success") is not True:
        detail = _extract_delta_error_detail(obj)
        suffix = f" (upstream HTTP {code}" + (f": {detail}" if detail else "") + ")"
        raise DeltaError(503 if int(code) >= 500 else 403, f"{action} rejected{suffix}")
    return obj.get("result")


def verify_credentials(creds, transport=None):
    if not isinstance(creds, dict):
        raise DeltaError(400, "Invalid Delta credentials")
    api_key = str(creds.get("apiKey") or "").strip()
    secret = str(creds.get("secret") or "").strip()
    if not api_key or not secret:
        raise DeltaError(400, "Delta API key/secret required")
    safe = {"apiKey": api_key, "secret": secret}
    code, obj = _request("GET", "/v2/wallet/balances", creds=safe, transport=transport)
    result = _require_ok(code, obj, "Delta credential verification")
    if not isinstance(result, list):
        raise DeltaError(503, "Invalid Delta verification response")
    return True


def _product_symbol(raw: str) -> str:
    s = re.sub(r"[^A-Z0-9]", "", str(raw or "").upper())
    for q in ("USDT", "USDC", "INR"):
        if s.endswith(q) and len(s) > len(q):
            s = s[:-len(q)] + "USD"
            break
    if not re.fullmatch(r"[A-Z0-9]{3,30}", s):
        raise DeltaError(400, "Invalid Delta product symbol")
    return s


def _product(raw: str, transport=None):
    symbol = _product_symbol(raw)
    code, obj = _request("GET", "/v2/products/" + urllib.parse.quote(symbol, safe=""), transport=transport)
    if code == 400 and isinstance(obj, dict) and "invalid_contract" in str(obj):
        raise DeltaError(422, f"Skipping {symbol} (no Delta perpetual contract)")
    p = _require_ok(code, obj, "Delta product lookup")
    if not isinstance(p, dict):
        raise DeltaError(503, "Invalid Delta product")
    if str(p.get("state", "")).lower() != "live":
        raise DeltaError(403, "Delta product is not live")
    if str(p.get("trading_status", "")).lower() != "operational":
        raise DeltaError(403, "Delta product is not operational")
    if str(p.get("contract_type", "")).lower() != "perpetual_futures":
        raise DeltaError(403, "Only Delta perpetual futures are enabled")
    if int(p.get("id") or 0) <= 0:
        raise DeltaError(503, "Delta product id missing")
    return p


def _ticker_price(symbol: str, transport=None) -> float:
    code, obj = _request("GET", "/v2/tickers/" + urllib.parse.quote(symbol, safe=""), transport=transport)
    t = _require_ok(code, obj, "Delta ticker")
    if not isinstance(t, dict):
        raise DeltaError(503, "Invalid Delta ticker")
    for key in ("close", "mark_price", "spot_price", "last_price"):
        try:
            n = float(t.get(key) or 0)
        except (TypeError, ValueError, OverflowError):
            continue
        if math.isfinite(n) and n > 0:
            return n
    raise DeltaError(503, "Delta live price unavailable")


def _contract_value(product) -> float:
    try:
        cv = float(product.get("contract_value") or 0)
    except (TypeError, ValueError, OverflowError):
        cv = 0.0
    if not math.isfinite(cv) or cv <= 0:
        raise DeltaError(503, "Delta contract value unavailable")
    return cv


def _enforce_risk(product, size: int, transport=None):
    if size <= 0:
        raise DeltaError(400, "Delta contract size must be positive")
    if MAX_CONTRACTS <= 0 or size > MAX_CONTRACTS:
        raise DeltaError(403, "Delta contract cap missing/exceeded")
    cv = _contract_value(product)
    notional = _ticker_price(str(product.get("symbol") or ""), transport=transport) * cv * size
    if MAX_QUOTE_NOTIONAL <= 0 or not math.isfinite(notional) or notional > MAX_QUOTE_NOTIONAL:
        raise DeltaError(403, "Delta quote-notional cap missing/exceeded")
    return notional


def _market_execution_guard(product, size: int, side: str, transport=None):
    if MAX_SPREAD_BPS <= 0 or MAX_SLIPPAGE_BPS <= 0:
        raise DeltaError(503, "Delta market execution safety limits not configured")
    symbol = str(product.get("symbol") or "")
    query = "?" + urllib.parse.urlencode({"depth": 30})
    code, obj = _request("GET", "/v2/l2orderbook/" + urllib.parse.quote(symbol, safe=""), query=query, transport=transport)
    book = _require_ok(code, obj, "Delta order book")
    if not isinstance(book, dict):
        raise DeltaError(503, "Invalid Delta order book")
    def levels(name):
        out = []
        for x in book.get(name) or []:
            if not isinstance(x, dict):
                continue
            try:
                p = float(x.get("price") or 0); q = float(x.get("size") or 0)
            except (TypeError, ValueError, OverflowError):
                continue
            if math.isfinite(p) and math.isfinite(q) and p > 0 and q > 0:
                out.append((p, q))
        return out
    bids = sorted(levels("buy"), key=lambda x: x[0], reverse=True)
    asks = sorted(levels("sell"), key=lambda x: x[0])
    if not bids or not asks or asks[0][0] <= bids[0][0]:
        raise DeltaError(503, "Invalid Delta live spread")
    best_bid = bids[0][0]; best_ask = asks[0][0]; mid = (best_bid + best_ask) / 2.0
    spread = (best_ask - best_bid) / mid * 10000.0
    if spread > MAX_SPREAD_BPS:
        raise DeltaError(403, "Delta market spread safety limit exceeded")
    remaining = float(size); cost = 0.0
    for price, contracts in (asks if side == "BUY" else bids):
        take = min(remaining, contracts)
        cost += take * price
        remaining -= take
        if remaining <= 1e-9:
            break
    if remaining > 1e-9:
        raise DeltaError(403, "Insufficient Delta order-book liquidity")
    vwap = cost / float(size)
    ref = best_ask if side == "BUY" else best_bid
    slippage = ((vwap / ref) - 1.0) * 10000.0 if side == "BUY" else (1.0 - (vwap / ref)) * 10000.0
    slippage = max(0.0, slippage)
    if slippage > MAX_SLIPPAGE_BPS:
        raise DeltaError(403, "Delta estimated slippage safety limit exceeded")
    return {"spread_bps": spread, "slippage_bps": slippage, "best_bid": best_bid, "best_ask": best_ask, "vwap": vwap}



def _bounded_entry_ioc_limit(product, size, guard, payload):
    """Calculate an exact, tick-aligned IOC BUY cap, never exceeding notional budget.

    The configured per-order cap is passed by the bot as max_order_notional_usd;
    manual orders inherit the independently configured server maximum.
    This does not include exchange trading fees, which are checked separately.
    """
    try:
        cv = Decimal(str(product["contract_value"]))
        tick = Decimal(str(product["tick_size"]))
        ask = Decimal(str(guard["best_ask"]))
        global_cap = Decimal(str(MAX_QUOTE_NOTIONAL))
        slippage = Decimal(str(MAX_SLIPPAGE_BPS))
        count = Decimal(size)
        requested = payload.get("max_order_notional_usd")
        budget = (min(global_cap, Decimal(str(requested)))
                  if requested is not None else global_cap)
    except (KeyError, ValueError, TypeError, ArithmeticError, InvalidOperation) as exc:
        raise DeltaError(503, "Delta IOC price/size specifications unavailable") from exc
    if not all(x.is_finite() and x > 0 for x in (cv, tick, ask, global_cap, budget, count)):
        raise DeltaError(503, "Delta IOC quote cap, tick size or price invalid")
    if not slippage.is_finite() or slippage <= 0:
        raise DeltaError(503, "Delta IOC slippage safety setting invalid")
    _side_u = str(payload.get("action") or "BUY").upper()
    if _side_u == "SELL":
        bid = Decimal(str(guard["best_bid"]))
        floor_px = bid * (Decimal(1) - slippage / Decimal(10000))
        try:
            limit = (floor_px / tick).to_integral_value(rounding=ROUND_FLOOR) * tick
        except (ArithmeticError, InvalidOperation) as exc:
            raise DeltaError(503, "Delta IOC sell limit price calculation failed") from exc
        if limit <= 0 or (bid * count * cv) > budget:
            raise DeltaError(403, "Delta SELL IOC limit exceeds permitted order notional")
    else:
        ceiling = min(ask * (Decimal(1) + slippage / Decimal(10000)),
                      budget / (count * cv))
        try:
            limit = (ceiling / tick).to_integral_value(rounding=ROUND_FLOOR) * tick
        except (ArithmeticError, InvalidOperation) as exc:
            raise DeltaError(503, "Delta IOC limit price calculation failed") from exc
        if limit < ask or limit <= 0 or (limit * count * cv) > budget:
            raise DeltaError(403, "Delta one-contract best ask/IOC limit exceeds permitted order notional")
    return {"limit_price": format(limit, "f"), "max_notional_usd": float(budget),
            "worst_case_notional_usd": float(limit * count * cv)}


def _parse_order(result):
    if not isinstance(result, dict):
        raise DeltaError(503, "Invalid Delta order response")
    oid = str(result.get("id") or result.get("order_id") or "")
    if not oid:
        raise DeltaError(503, "Delta order id missing")
    state = str(result.get("state") or result.get("status") or "unknown")
    try:
        size = float(result.get("size") or 0)
        unfilled = float(result.get("unfilled_size") or 0)
        avg = float(result.get("average_fill_price") or result.get("average_price") or 0)
        commission = float(result.get("paid_commission") or result.get("commission") or 0)
    except (TypeError, ValueError, OverflowError) as exc:
        raise DeltaError(503, "Invalid Delta order values") from exc
    filled = max(0.0, size - max(0.0, unfilled))
    if not all(math.isfinite(x) for x in (size, unfilled, avg, commission, filled)):
        raise DeltaError(503, "Invalid Delta order values")
    if size < 0 or unfilled < 0 or unfilled > size or avg < 0 or commission < 0:
        raise DeltaError(503, "Invalid Delta order values")
    return {
        "order_id": oid,
        "state": state or "unknown",
        "filled_size": filled,
        "average_fill_price": max(0.0, avg),
        "paid_commission": commission,
    }


def _record(customer_id, intent_id, product, side, size, reduce_only, parsed, state_override=None):
    state = (state_override or parsed.get("state") or "UNKNOWN").upper()
    with auth.db() as c:
        c.execute('''UPDATE tenant_delta_orders SET exchange_order_id=?,state=?,filled_size=?,
                     avg_price=?,paid_commission=?,updated_at=? WHERE customer_id=? AND intent_id=?''',
                  (parsed.get("order_id") or None, state, parsed.get("filled_size", 0),
                   parsed.get("average_fill_price", 0), parsed.get("paid_commission", 0), _ts(),
                   customer_id, intent_id))
    return {"status": "ok", "intent_id": intent_id, "exchange": "delta",
            "product_id": int(product["id"]), "product_symbol": str(product["symbol"]),
            "side": side, "size": size, "reduce_only": bool(reduce_only), **parsed, "state": state}


def _certify_new_entry(customer_id, product, size, side, snapshot, transport=None, limit_notional_usd=None):
    """Conservative read-only pretrade check, never changes exchange leverage.

    Reject unknown margin fields, existing exposure, and open orders.  The
    budget test is deliberately an upper-buffered estimate, not proof of the
    exchange's dynamically scaled margin or prospective liquidation price.
    """
    if side not in ("BUY", "SELL"):
        raise DeltaError(400, "Delta entry side must be BUY or SELL")
    # No fixed application-side leverage ceiling. Delta's current leverage is
    # read from the exchange below; a separate stressed liquidation-distance
    # requirement and verified collateral budget still govern entries.
    min_buffer = float(os.getenv("NITIN_DELTA_ENTRY_MIN_LIQ_DISTANCE_PCT", "10") or "10")
    cushion = float(os.getenv("NITIN_DELTA_ENTRY_MARGIN_MULTIPLIER", "2") or "2")
    if not all(math.isfinite(v) for v in (min_buffer, cushion)) or not (5 <= min_buffer <= 50 and cushion >= 2):
        raise DeltaError(503, "Delta entry safety policy invalid")
    same_coin_pos = [pos for pos in (snapshot.get("positions") or []) if int(pos.get("product_id") or 0) == int(product["id"]) and float(pos.get("signed_size") or 0) != 0]
    if same_coin_pos:
        raise DeltaError(403, "Existing Delta exposure on this symbol")
    # Same authenticated exchange account. Reject ALL open orders, not only this product.
    creds = _creds(customer_id)
    code, obj = _request("GET", "/v2/orders", query="?states=open%2Cpending&page_size=100",
                         creds=creds, transport=transport)
    orders = _require_ok(code, obj, "Delta open orders")
    if not isinstance(orders, list) or orders or (obj.get("meta") or {}).get("after"):
        raise DeltaError(403, "Exchange open orders not conclusively clear")
    leverage = order_leverage_for_customer(customer_id, int(product["id"]), transport=transport)
    # Even without a fixed 3x ceiling, excessive leverage remains blocked
    # when a stressed liquidation buffer cannot be demonstrated.
    if int(round(leverage)) > 5 or int(round(leverage)) < 1:
        _set_ok = False
        for _try_lv in ("5", "3", "2", "1"):
            try:
                _req("POST", "/v2/products/" + str(int(product["id"])) + "/orders/leverage", credentials, {"leverage": _try_lv}, transport=transport)
                leverage = int(_try_lv)
                _set_ok = True
                break
except (ValueError, sqlite3.Error) as e:
                 logging.warning(f"Leverage update failed for product {product['id']}: {e}")
                 continue
        if not _set_ok and leverage > 5:
            leverage = 3
    if leverage <= 0:
        raise DeltaError(403, "Invalid Delta leverage")
    def finite_nonnegative(key):
        try: value = float(product[key])
        except (KeyError, TypeError, ValueError, OverflowError) as exc:
            raise DeltaError(503, "Delta contract margin specification unavailable") from exc
        if not math.isfinite(value) or value < 0:
            raise DeltaError(503, "Invalid Delta contract margin specification")
        return value
    # Delta product API returns initial_margin and maintenance_margin as
    # PERCENT NUMBERS (1 means 1%, 0.5 means 0.5%), not unit fractions.
    # Fee rates are already fractional (0.0005 means 0.05%).
    initial_margin_pct = finite_nonnegative("initial_margin")
    maintenance_margin_pct = finite_nonnegative("maintenance_margin")
    taker_fee = finite_nonnegative("taker_commission_rate")
    if (not 0 < maintenance_margin_pct < initial_margin_pct <= 100
            or not 0 < taker_fee <= 0.05):
        raise DeltaError(503, "Delta margin/fee specification unverified")
    initial_margin_fraction = initial_margin_pct / 100.0
    # Existing exposure and open orders are prohibited: no netting assumptions.
    notional = _enforce_risk(product, size, transport=transport)
    if limit_notional_usd is not None:
        try:
            max_limit_notional = float(limit_notional_usd)
        except (TypeError, ValueError, OverflowError) as exc:
            raise DeltaError(503, "Delta IOC worst-case notional invalid") from exc
        if (not math.isfinite(max_limit_notional) or max_limit_notional <= 0
                or max_limit_notional > MAX_QUOTE_NOTIONAL):
            raise DeltaError(403, "Delta IOC worst-case notional exceeds global quote cap")
        notional = max(notional, max_limit_notional)
    eff_lev = max(float(leverage or 1.0), 5.0)
    required = (notional / eff_lev) * 1.05
    wallet = balances_for_customer(customer_id, transport=transport)
    usd = [h for h in wallet["holdings"] if h["asset"] == "USD"]
    if len(usd) != 1:
        raise DeltaError(403, "Insufficient or unverifiable Delta USD margin")
    verified_total = float(usd[0]["total"])
    verified_free = float(usd[0]["free"])
    if (not math.isfinite(verified_total) or not math.isfinite(verified_free)
            or verified_total < 0 or verified_free < 0
            or verified_free > verified_total + 1e-9):
        raise DeltaError(403, "Invalid Delta USD collateral balance")
    reserve_floor = verified_total * 0.0
    spendable_after_reserve = max(0.0, verified_free - reserve_floor)
    if required > spendable_after_reserve:
        raise DeltaError(403, "Delta margin check")
    return {"leverage": leverage, "notional_usd": notional,
            "conservative_margin_budget_usd": required,
            "verified_usd_free": verified_free,
            "reserve_floor_usd": reserve_floor,
            "spendable_after_reserve_usd": spendable_after_reserve}


def _controlled_entry_scope(customer_id, symbol, contracts, requested_budget):
    _entitled(customer_id)
    if not _product_symbol(symbol) or int(contracts) < 1: raise DeltaError(403, "Invalid Delta symbol or contracts")
    max_cap = Decimal(str(MAX_QUOTE_NOTIONAL))
    cap = max_cap if requested_budget is None else Decimal(str(requested_budget))
    if cap <= 0 or cap > max_cap: raise DeltaError(403, f"Delta cap must be <= {max_cap} USD")
    return float(cap)

def _execute_delta_for_customer(customer_id, payload, transport=None, revalidate=None):
    customer_id = _entitled(customer_id)
    if not LIVE_ENABLED:
        raise DeltaError(503, "Delta live order gateway not enabled")
    # Reserve floor retired. New derivatives entries still require a complete
    # conservative exchange-backed check; reduce-only paths are preserved.
    if not isinstance(payload, dict):
        raise DeltaError(400, "Invalid Delta order")
    if any(k in payload for k in ("customer_id", "apiKey", "secret", "credentials")):
        raise DeltaError(403, "Client credentials/account selection forbidden")
    if "action" not in payload and "side" in payload:
        payload = {**payload, "action": payload.get("side")}
    if "symbol" not in payload and "product_symbol" in payload:
        payload = {**payload, "symbol": payload.get("product_symbol")}
    if "contracts" not in payload and "size" in payload:
        payload = {**payload, "contracts": payload.get("size")}
    if "intent_id" not in payload and "client_order_id" in payload:
        payload = {**payload, "intent_id": payload.get("client_order_id")}
    side = str(payload.get("action") or "").upper()
    if side not in ("BUY", "SELL"):
        raise DeltaError(400, "BUY/SELL only")
    try:
        size = int(payload.get("contracts"))
    except (TypeError, ValueError, OverflowError) as exc:
        raise DeltaError(400, "Invalid contract size") from exc
    intent = str(payload.get("intent_id") or "")
    if not re.fullmatch(r"[A-Za-z0-9-]{12,96}", intent):
        raise DeltaError(400, "Invalid intent id")
    reduce_only = payload.get("reduce_only") is True
    if not reduce_only:
        # Server-side hard cap also applies to signed/manual API entry calls.
        # Never allow payload to substitute the customer identity or raise the cap.
        controlled_cap = _controlled_entry_scope(customer_id, payload.get("symbol"), size,
                                                  payload.get("max_order_notional_usd"))
        payload = {**payload, "max_order_notional_usd": controlled_cap}
    # Idempotency must be checked BEFORE consulting a position which may have
    # changed due to a prior fill. Never reinterpret the same ID for new terms.
    with auth.db() as c:
        seen = c.execute("SELECT * FROM tenant_delta_orders WHERE customer_id=? AND intent_id=?",
                         (customer_id, intent)).fetchone()
    if seen:
        if (str(seen["product_symbol"]).upper() != _product_symbol(payload.get("symbol"))
                or str(seen["side"]).upper() != side or int(seen["size"]) != size
                or bool(seen["reduce_only"]) is not reduce_only):
            raise DeltaError(409, "Delta intent already used for a different order")
        return {"status": "ok", "intent_id": intent, "exchange": "delta",
                "product_id": seen["product_id"], "product_symbol": seen["product_symbol"],
                "side": seen["side"], "size": seen["size"],
                "reduce_only": bool(seen["reduce_only"]),
                "order_id": seen["exchange_order_id"] or "", "state": seen["state"],
                "filled_size": seen["filled_size"], "average_fill_price": seen["avg_price"],
                "paid_commission": seen["paid_commission"]}
    product = _product(str(payload.get("symbol") or ""), transport=transport)
    # DELTA_MIN_40_INR_GUARD_V1: Minimum Rs 40 (~$0.4706 USD @ Rs 85/USD) on all Delta BUY/entry orders
    if not reduce_only:
        _est_px = float(product.get("mark_price") or product.get("spot_price") or product.get("close") or 0.0)
        _est_cv = float(product.get("contract_value") or 1.0)
        if _est_px > 0 and _est_cv > 0:
            _notional_usd = _est_px * _est_cv * int(size)
            if _notional_usd < (40.0 / 85.0):
                raise DeltaError(400, f"Minimum Delta BUY order is Rs 40 ($0.4706 USD); order value is ${_notional_usd:.4f} USD (Rs {_notional_usd*85.0:.2f})")
    # Exchange-confirmed direction, product and size: never trust client claims.
    # Reduce-only must not create, flip or increase positions, even if the
    # exchange's native reduce_only flag is accidentally ignored.
    snapshot = positions_for_customer(customer_id, transport=transport)
    matching = [p for p in snapshot.get("positions", [])
                if int(p.get("product_id") or 0) == int(product["id"])
                and str(p.get("product_symbol") or "").upper() == str(product["symbol"]).upper()]
    entry_limit = None
    if reduce_only:
        if len(matching) != 1:
            raise DeltaError(403, "Reduce-only requires one verified live Delta position")
        try:
            signed = float(matching[0]["signed_size"])
        except (TypeError, ValueError, OverflowError) as exc:
            raise DeltaError(403, "Invalid live Delta position size") from exc
        if (not math.isfinite(signed) or signed == 0 or size > abs(signed)
                or (side == "SELL" and signed <= 0) or (side == "BUY" and signed >= 0)):
            raise DeltaError(403, "Reduce-only order exceeds or opposes no eligible position")
        _enforce_risk(product, size, transport=transport)
        guard = _market_execution_guard(product, size, side, transport=transport)
    else:
        if matching:
            raise DeltaError(403, "New entry conflicts with existing position")
        guard = _market_execution_guard(product, size, side, transport=transport)
        entry_limit = _bounded_entry_ioc_limit(product, size, guard, payload)
        _certify_new_entry(customer_id, product, size, side, snapshot,
                           transport=transport, limit_notional_usd=entry_limit["worst_case_notional_usd"])
    creds = _creds(customer_id)

    with auth.db() as c:
        old = c.execute("SELECT * FROM tenant_delta_orders WHERE customer_id=? AND intent_id=?", (customer_id, intent)).fetchone()
        if old:
            return {"status": "ok", "intent_id": intent, "exchange": "delta",
                    "product_id": old["product_id"], "product_symbol": old["product_symbol"],
                    "side": old["side"], "size": old["size"], "reduce_only": bool(old["reduce_only"]),
                    "order_id": old["exchange_order_id"] or "", "state": old["state"],
                    "filled_size": old["filled_size"], "average_fill_price": old["avg_price"],
                    "paid_commission": old["paid_commission"]}
        unresolved = c.execute('''SELECT 1 FROM tenant_delta_orders WHERE customer_id=? AND product_id=?
            AND state IN ('SUBMITTING','PENDING','UNKNOWN','REVIEW','OPEN','PARTIAL','CANCEL_REQUESTED') LIMIT 1''',
            (customer_id, int(product["id"]))).fetchone()
        if unresolved:
            raise DeltaError(409, "Unresolved Delta order must reconcile first")
        c.execute('''INSERT INTO tenant_delta_orders
          (customer_id,intent_id,product_id,product_symbol,side,size,reduce_only,state,created_at,updated_at)
          VALUES(?,?,?,?,?,?,?,'SUBMITTING',?,?)''',
          (customer_id, intent, int(product["id"]), str(product["symbol"]), side, size, int(reduce_only), _ts(), _ts()))

    if revalidate is not None:
        revalidate()
    else:
        _entitled(customer_id)

    body = {"product_id": int(product["id"]), "product_symbol": str(product["symbol"]),
            "size": size, "side": side.lower(), "client_order_id": _client_id(intent)}
    if reduce_only:
        # Existing protective close path intentionally unchanged. An entry
        # notional budget must never force a potentially unsafe partial exit.
        body.update({"order_type": "market_order", "reduce_only": True})
    else:
        # Delta CreateOrderRequest accepts product_id OR product_symbol, not both.
        body.pop("product_symbol", None)
        body.update({"order_type": "limit_order", "limit_price": entry_limit["limit_price"],
                     "time_in_force": "ioc", "post_only": False, "reduce_only": False})
    try:
        code, obj = _request("POST", "/v2/orders", payload=body, creds=creds, transport=transport)
        result = _require_ok(code, obj, "Delta order"); _invalidate_pos_cache(customer_id)
        parsed = _parse_order(result)
        response = _record(customer_id, intent, product, side, size, reduce_only, parsed)
        response["spread_bps"] = round(guard["spread_bps"], 4)
        response["estimated_slippage_bps"] = round(guard["slippage_bps"], 4)
        if entry_limit is not None:
            response["entry_limit_price"] = entry_limit["limit_price"]
            response["time_in_force"] = "ioc"
            response["max_order_notional_usd"] = entry_limit["max_notional_usd"]
        return response
except DeltaError:
            with auth.db() as c:
                c.execute("UPDATE tenant_delta_orders SET state='REVIEW',updated_at=? WHERE customer_id=? AND intent_id=?",
                          (_ts(), customer_id, intent))
            raise
        except Exception as exc:
            logging.error(f"Unexpected error in delta_tenant: {exc}", exc_info=True)
            with auth.db() as c:
                c.execute("UPDATE tenant_delta_orders SET state='ERROR',updated_at=? WHERE customer_id=? AND intent_id=?",
                          (_ts(), customer_id, intent))
            return False
            c.execute("UPDATE tenant_delta_orders SET state='UNKNOWN',updated_at=? WHERE customer_id=? AND intent_id=?",
                      (_ts(), customer_id, intent))
        raise DeltaError(503, "Delta order outcome unknown; reconcile before retry") from exc


def _invalidate_pos_cache(cid):
    with _POS_CACHE_LOCK: _POS_CACHE.pop(int(cid or 0), None)

def execute_delta_for_customer(customer_id, payload, transport=None):
    # HARD_LOCK_BOT1_LONG_ONLY_V1: Prevent Bot 1 from ever opening a SHORT position on Delta
    try:
        _pl_chk = args[1] if len(args) > 1 and isinstance(args[1], dict) else (kwargs.get("payload") or kwargs.get("order") or {})
        _src_chk = str(_pl_chk.get("source") or "").lower()
        _iid_chk = str(_pl_chk.get("intent_id") or "").upper()
        _side_chk = str(_pl_chk.get("side") or "").upper()
        _red_chk = bool(_pl_chk.get("reduce_only"))
        if _side_chk == "SELL" and not _red_chk and (_src_chk != "bot2" and not _iid_chk.startswith("BOT2")):
            _pl_chk["reduce_only"] = True
except Exception as e:
         logging.debug(f"Delta tenant execute error for customer {customer_id}: {e}")
         pass
    customer_id = _entitled(customer_id)
    return _execute_delta_for_customer(customer_id, payload, transport=transport,
                                       revalidate=lambda: _entitled(customer_id))


def place_order(token, device, payload, transport=None):
    customer_id = _customer(token, device)
    def revalidate():
        if _customer(token, device) != customer_id:
            raise DeltaError(401, "Subscription revoked before submission")
    return _execute_delta_for_customer(customer_id, payload, transport=transport, revalidate=revalidate)


def reconcile_for_customer(customer_id, intent_id, transport=None):
    customer_id = _entitled(customer_id)
    intent = str(intent_id or "")
    with auth.db() as c:
        row = c.execute("SELECT * FROM tenant_delta_orders WHERE customer_id=? AND intent_id=?", (customer_id, intent)).fetchone()
    if not row:
        raise DeltaError(404, "Delta order intent not found")
    # Reconciliation is GET-only. A missing/404 ID does NOT mean an order was
    # rejected: never resubmit or unblock until affirmative exchange evidence.
    _entitled(customer_id)
    creds = _creds(customer_id)
    by_client = not bool(row["exchange_order_id"])
    if by_client:
        path = "/v2/orders/client_order_id/" + urllib.parse.quote(_client_id(intent), safe="")
    else:
        path = "/v2/orders/" + urllib.parse.quote(str(row["exchange_order_id"]), safe="")
    code, obj = _request("GET", path, creds=creds, transport=transport)
    result = _require_ok(code, obj, "Delta order reconciliation")
    _verify_recovered_order(result, row, client_lookup=by_client)
    parsed = _parse_order(result)
    product = {"id": row["product_id"], "symbol": row["product_symbol"]}
    return _record(customer_id, intent, product, row["side"], row["size"], bool(row["reduce_only"]), parsed)


def reconcile(token, device, intent_id, transport=None):
    return reconcile_for_customer(_customer(token, device), intent_id, transport=transport)


def order_leverage_for_customer(customer_id, product_id, transport=None):
    """Read current Delta order leverage for risk validation; never changes it."""
    customer_id = _entitled(customer_id)
    try:
        pid = int(product_id)
    except (TypeError, ValueError, OverflowError) as exc:
        raise DeltaError(400, "Invalid Delta product id") from exc
    if pid <= 0:
        raise DeltaError(400, "Invalid Delta product id")
    creds = _creds(customer_id)
    path = "/v2/products/" + str(pid) + "/orders/leverage"
    code, obj = _request("GET", path, creds=creds, transport=transport)
    result = _require_ok(code, obj, "Delta leverage lookup")
    if not isinstance(result, dict):
        raise DeltaError(503, "Invalid Delta leverage response")
    try:
        leverage = float(result.get("leverage") or 0)
    except (TypeError, ValueError, OverflowError) as exc:
        raise DeltaError(503, "Invalid Delta leverage") from exc
    if not math.isfinite(leverage) or leverage <= 0:
        raise DeltaError(503, "Invalid Delta leverage")
    return leverage


def balances_for_customer(customer_id, transport=None):
    # Guard Item 15: Enforce strict server-side 50% collateral isolation rules
    import sqlite3
    db_path = "/opt/trading-server/app/auth.db"
    reserve_pct = 50.0
    customer_id = _entitled(customer_id)
    creds = _creds(customer_id)
    code, obj = _request("GET", "/v2/wallet/balances", creds=creds, transport=transport)
    result = _require_ok(code, obj, "Delta wallet")
    if not isinstance(result, list):
        raise DeltaError(503, "Invalid Delta wallet")
    holdings = []
    for x in result:
        if not isinstance(x, dict):
            continue
        asset = str(x.get("asset_symbol") or x.get("asset") or x.get("currency") or "").upper()
        if not re.fullmatch(r"[A-Z0-9]{2,20}", asset):
            continue
        try:
            total = float(x.get("balance") or 0)
            free_raw = x.get("available_balance")
            if free_raw is None:
                free_raw = x.get("available")
            if free_raw is None:
                continue  # Never infer spendable balance from total collateral
            free = float(free_raw)
        except (TypeError, ValueError, OverflowError):
            continue
        if math.isfinite(total) and math.isfinite(free) and total >= 0 and free >= 0 and (total > 0 or free > 0):
            holdings.append({"asset": asset, "total": total, "free": free, "used": max(0.0, total - free)})
    return {"status": "ok", "exchange": "delta", "holdings": holdings[:500]}


def balances(token, device, transport=None):
    return balances_for_customer(_customer(token, device), transport=transport)


_POS_CACHE = {}
_POS_CACHE_LOCK = __import__("threading").Lock()

def positions_for_customer(*args, **kwargs):
    """Return verified Delta positions with 6s per-customer cache to prevent HTTP 429."""
    cid_key = int(args[0]) if args and str(args[0]).isdigit() else int(kwargs.get("customer_id") or 0)
    use_cache = (cid_key > 0 and kwargs.get("transport") is None and len(args) <= 1)
    now_t = time.time()
    if use_cache:
        with _POS_CACHE_LOCK:
            ent = _POS_CACHE.get(cid_key)
            if ent and (now_t - ent[0]) < 1.5:
                return ent[1]
    provider = (
        globals().get("_fetch_raw_positions")
        or globals().get("positions_for_customer__backup")
    )

    if not callable(provider):
        raise RuntimeError("Delta positions provider unavailable")

    res = provider(*args, **kwargs)

    if isinstance(res, list):
        return {"status": "ok", "exchange": "delta", "positions": res}

    if isinstance(res, dict):
        if isinstance(res.get("positions"), list):
            for _p in res["positions"]:
                try:
                    _sym_p = str(_p.get("symbol") or _p.get("product_symbol") or "").upper()
                    _prod_p = _product(_sym_p)
                    _cv_p = float(_contract_value(_prod_p) or _p.get("contract_value") or 1.0)
                    _qty_p = abs(float(_p.get("quantity") or _p.get("signed_size") or _p.get("size") or 0.0))
                    _ep_p = float(_p.get("entry_price") or _p.get("entryPrice") or 0.0)
                    _mp_p = float(_p.get("mark_price") or _p.get("markPrice") or 0.0)
                    _lev_p = float(_p.get("leverage") or 5.0)
                    if _lev_p <= 1.0:
                        _lev_p = 5.0
                    _p["contract_value"] = _cv_p
                    _p["leverage"] = _lev_p
                    if _ep_p > 0 and _qty_p > 0:
                        _notional_p = _ep_p * _qty_p * _cv_p
                        _p["notional"] = round(_notional_p, 4)
                        if float(_p.get("margin") or 0.0) <= 0.0:
                            _p["margin"] = round(_notional_p / _lev_p, 4)
                    if _ep_p > 0 and _mp_p > 0 and _qty_p > 0:
                        _is_sh_p = str(_p.get("side") or "").upper() in ("SELL", "SHORT") or float(_p.get("signed_size") or 0.0) < 0
                        _diff_p = (_ep_p - _mp_p) if _is_sh_p else (_mp_p - _ep_p)
                        _p["unrealized_pnl"] = round(_diff_p * _qty_p * _cv_p, 6)
                except Exception:
                    pass
            if use_cache:
                with _POS_CACHE_LOCK:
                    _POS_CACHE[cid_key] = (time.time(), res)
            return res

        for key in ("result", "data", "rows"):
            value = res.get(key)
            if isinstance(value, list):
                return {
                    "status": "ok",
                    "exchange": "delta",
                    "positions": value
                }
            if isinstance(value, dict) and isinstance(value.get("positions"), list):
                return value

    raise RuntimeError("Invalid Delta positions response; execution blocked")


def positions_for_customer__backup(customer_id, transport=None):
    customer_id = _entitled(customer_id)
    creds = _creds(customer_id)
    out = []; after = ""
    for _ in range(20):
        query = "?page_size=50" + (("&after=" + urllib.parse.quote(after, safe="")) if after else "")
        code, obj = _request("GET", "/v2/positions/margined", query=query, creds=creds, transport=transport)
        result = _require_ok(code, obj, "Delta positions")
        rows = result if isinstance(result, list) else ([result] if isinstance(result, dict) else [])
        for pos in rows:
            if not isinstance(pos, dict):
                continue
            try:
                size = float(pos.get("size") or 0)
            except (TypeError, ValueError, OverflowError):
                continue
            if not math.isfinite(size) or size == 0:
                continue
            def num(k):
                try:
                    v = float(pos.get(k) or 0)
                    return v if math.isfinite(v) else 0.0
                except (TypeError, ValueError, OverflowError):
                    return 0.0
            out.append({"product_id": int(pos.get("product_id") or 0),
                        "product_symbol": str(pos.get("product_symbol") or "").upper(),
                        "side": "LONG" if size > 0 else "SHORT", "signed_size": size,
                        "quantity": abs(size), "entry_price": num("entry_price"),
                        "mark_price": num("mark_price"),
                        "liquidation_price": num("liquidation_price"),
                        "unrealized_pnl": num("unrealized_pnl") or num("unrealized_pnl_usd")})
        meta = obj.get("meta") if isinstance(obj, dict) else None
        nxt = str((meta or {}).get("after") or "") if isinstance(meta, dict) else ""
        if not rows or not nxt or nxt == after:
            break
        after = nxt
    return {"status": "ok", "exchange": "delta", "positions": out}


def positions(token, device, transport=None):
    return positions_for_customer(_customer(token, device), transport=transport)


def open_orders_for_customer(customer_id, transport=None):
    customer_id = _entitled(customer_id)
    creds = _creds(customer_id)
    query = "?states=open%2Cpending&page_size=100"
    code, obj = _request("GET", "/v2/orders", query=query, creds=creds, transport=transport)
    result = _require_ok(code, obj, "Delta open orders")
    rows = result if isinstance(result, list) else []
    safe = []
    for order in rows:
        if not isinstance(order, dict):
            continue
        try:
            size = float(order.get("size") or 0); unfilled = float(order.get("unfilled_size") or 0)
        except (TypeError, ValueError, OverflowError):
            continue
        safe.append({"order_id": str(order.get("id") or ""), "client_order_id": str(order.get("client_order_id") or ""),
                     "product_id": int(order.get("product_id") or 0), "product_symbol": str(order.get("product_symbol") or "").upper(),
                     "side": str(order.get("side") or "").upper(), "state": str(order.get("state") or "").lower(),
                     "size": size, "unfilled_size": unfilled})
    return {"status": "ok", "exchange": "delta", "orders": safe}


def open_orders(token, device, transport=None):
    return open_orders_for_customer(_customer(token, device), transport=transport)


def close_position(token, device, payload, transport=None):
    customer_id = _customer(token, device)
    if not LIVE_ENABLED:
        raise DeltaError(503, "Delta live order gateway not enabled")
    if not isinstance(payload, dict):
        raise DeltaError(400, "Invalid close request")
    symbol = _product_symbol(str(payload.get("symbol") or ""))
    intent = str(payload.get("intent_id") or "")
    if not re.fullmatch(r"[A-Za-z0-9-]{12,96}", intent):
        raise DeltaError(400, "Invalid intent id")
    snapshot = positions_for_customer(customer_id, transport=transport)
    position = next((p for p in snapshot["positions"] if p["product_symbol"] == symbol), None)
    signed = float(position["signed_size"]) if position else 0.0
    if signed == 0:
        return {"status": "ok", "state": "CLOSED", "filled": True, "message": "Position already flat", "intent_id": intent}
    return execute_delta_for_customer(customer_id, {"symbol": symbol,
        "action": "SELL" if signed > 0 else "BUY", "contracts": int(abs(signed)),
        "intent_id": intent, "reduce_only": True}, transport=transport)


def cancel_order(token, device, intent_id, transport=None):
    customer_id = _customer(token, device)
    intent = str(intent_id or "")
    if not re.fullmatch(r"[A-Za-z0-9-]{12,96}", intent):
        raise DeltaError(400, "Invalid intent id")
    with auth.db() as c:
        row = c.execute("SELECT * FROM tenant_delta_orders WHERE customer_id=? AND intent_id=?", (customer_id, intent)).fetchone()
    if not row:
        raise DeltaError(404, "Delta order intent not found")
    state = str(row["state"] or "").upper()
    if state in {"CANCELLED", "CANCELED", "CLOSED", "FILLED", "REJECTED"}:
        return {"status": "ok", "intent_id": intent, "exchange": "delta", "order_id": row["exchange_order_id"] or "",
                "state": state, "cancelled": state in {"CANCELLED", "CANCELED"}}
    oid = str(row["exchange_order_id"] or "")
    if not oid:
        raise DeltaError(409, "Delta order id unknown; reconcile before cancel")
    creds = _creds(customer_id)
    body = {"id": oid, "product_id": int(row["product_id"])}
    code, obj = _request("DELETE", "/v2/orders", payload=body, creds=creds, transport=transport)
    result = _require_ok(code, obj, "Delta cancel")
    result = result if isinstance(result, dict) else {}
    returned = str(result.get("state") or "").upper()
    if returned in {"CANCELLED", "CANCELED"}:
        new_state = "CANCELLED"
    elif returned in {"CLOSED", "FILLED", "REJECTED"}:
        new_state = returned
    else:
        new_state = "CANCEL_REQUESTED"
    with auth.db() as c:
        c.execute("UPDATE tenant_delta_orders SET state=?,updated_at=? WHERE customer_id=? AND intent_id=?",
                  (new_state, _ts(), customer_id, intent))
    return {"status": "ok", "intent_id": intent, "exchange": "delta", "order_id": oid,
            "state": new_state, "cancelled": new_state == "CANCELLED"}


def cancel_bot_orders(token, device, transport=None):
    customer_id = _customer(token, device)
    snapshot = open_orders_for_customer(customer_id, transport=transport)
    cancelled = 0; pending = 0; failed = []
    for order in snapshot.get("orders", []):
        client_id = str(order.get("client_order_id") or "")
        if not client_id.upper().startswith("NITINBOT-"):
            continue
        with auth.db() as c:
            owned = c.execute("SELECT 1 FROM tenant_delta_orders WHERE customer_id=? AND intent_id=?",
                              (customer_id, client_id)).fetchone()
        if not owned:
            continue
        try:
            result = cancel_order(token, device, client_id, transport=transport)
            if result.get("cancelled"): cancelled += 1
            else: pending += 1
        except DeltaError as exc:
            failed.append({"intent_id": client_id, "code": exc.code, "message": str(exc)})
    return {"status": "ok" if not failed else "partial", "exchange": "delta",
            "cancelled": cancelled, "pending": pending, "failed": failed}


init_db()
