import hashlib, hmac, json, time, urllib.error, urllib.parse, urllib.request

class _BaseIndiaSpot:
    def __init__(self, credential=None):
        cred = credential or {}
        self.api_key = str(cred.get("apiKey") or cred.get("api_key") or "").strip()
        self.secret = str(cred.get("secret") or cred.get("api_secret") or "").strip()
        self.markets = {}
        self.has = {"fetchTicker": True, "fetchOrderBook": True, "fetchBalance": True, "createOrder": True, "fetchOrder": True, "cancelOrder": True}

    def _http(self, method, url, headers=None, data=None, timeout=15):
        import subprocess
        m = str(method or "GET").upper()
        cmd = [
            "curl", "-sS", "-w", "\n%{http_code}", "-X", m,
            "-H", "Accept: application/json",
            "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
        ]
        for k, v in (headers or {}).items():
            cmd += ["-H", f"{k}: {v}"]
        if data is not None:
            raw_d = data.decode("utf-8", "replace") if isinstance(data, (bytes, bytearray)) else str(data)
            cmd += ["--data-raw", raw_d]
        cmd.append(url)
        out = subprocess.check_output(cmd, timeout=timeout).decode("utf-8", "replace")
        body_txt, _, code_str = out.rpartition("\n")
        code = int(code_str.strip() or 0)
        if code >= 400:
            raise RuntimeError(f"HTTP {code}: {body_txt[:400]}")
        return json.loads(body_txt) if body_txt.strip() else {}

    def _sign(self, payload):
        return hmac.new(self.secret.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).hexdigest()

    def close(self):
        return None

class WazirXSpot(_BaseIndiaSpot):
    BASE = "https://api.wazirx.com"
    def _norm_sym(self, s):
        return str(s or "").replace("/", "").replace("-", "").replace("_", "").lower()

    def load_markets(self, reload=False):
        if self.markets and not reload:
            return self.markets
        data = self._http("GET", f"{self.BASE}/sapi/v1/exchangeInfo")
        for it in data.get("symbols", []):
            b, q = str(it.get("baseAsset") or "").upper(), str(it.get("quoteAsset") or "").upper()
            if b and q:
                sym = f"{b}/{q}"
                self.markets[sym] = {"id": str(it.get("symbol") or "").lower(), "symbol": sym, "base": b, "quote": q, "active": it.get("status") == "trading"}
        return self.markets

    def fetch_ticker(self, symbol):
        data = self._http("GET", f"{self.BASE}/sapi/v1/ticker/24hr?symbol={urllib.parse.quote(self._norm_sym(symbol))}")
        last = float(data.get("lastPrice") or 0)
        return {"symbol": symbol, "last": last, "bid": float(data.get("bidPrice") or last), "ask": float(data.get("askPrice") or last), "info": data}

    def fetch_order_book(self, symbol, limit=20):
        valid_lim = min([x for x in (5, 10, 20, 50, 100, 500, 1000) if x >= int(limit)] or [20])
        data = self._http("GET", f"{self.BASE}/sapi/v1/depth?symbol={urllib.parse.quote(self._norm_sym(symbol))}&limit={valid_lim}")
        return {"bids": [[float(p), float(q)] for p, q in (data.get("bids") or [])], "asks": [[float(p), float(q)] for p, q in (data.get("asks") or [])], "timestamp": int(time.time() * 1000)}

    def fetch_balance(self):
        qs = f"timestamp={int(time.time() * 1000)}&recvWindow=10000"
        rows = self._http("GET", f"{self.BASE}/sapi/v1/funds?{qs}&signature={self._sign(qs)}", headers={"X-Api-Key": self.api_key})
        free, used, total = {}, {}, {}
        for r in (rows if isinstance(rows, list) else []):
            a = str(r.get("asset") or "").upper()
            if a:
                fv, lv = float(r.get("free") or 0), float(r.get("locked") or 0)
                free[a], used[a], total[a] = fv, lv, fv + lv
        return {"free": free, "used": used, "total": total, "info": rows}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        qp = {"symbol": self._norm_sym(symbol), "side": str(side).lower(), "type": "limit" if price is not None else "market", "quantity": str(amount), "timestamp": str(int(time.time() * 1000)), "recvWindow": "10000"}
        if price is not None:
            qp["price"] = str(price)
        qs = urllib.parse.urlencode(qp)
        res = self._http("POST", f"{self.BASE}/sapi/v1/order", headers={"X-Api-Key": self.api_key, "Content-Type": "application/x-www-form-urlencoded"}, data=f"{qs}&signature={self._sign(qs)}".encode())
        return {"id": str(res.get("id") or ""), "symbol": symbol, "side": str(side).lower(), "type": str(order_type).lower(), "amount": float(amount), "price": float(price or res.get("price") or 0), "filled": float(res.get("executedQty") or 0), "status": "open" if res.get("status") in ("wait", "idle", "new") else "closed", "info": res}

    def fetch_order(self, order_id, symbol=None, params=None):
        qs = f"orderId={urllib.parse.quote(str(order_id))}&timestamp={int(time.time() * 1000)}&recvWindow=10000"
        res = self._http("GET", f"{self.BASE}/sapi/v1/order?{qs}&signature={self._sign(qs)}", headers={"X-Api-Key": self.api_key})
        st = str(res.get("status") or "").lower()
        return {"id": str(res.get("id") or order_id), "status": "closed" if st == "done" else ("canceled" if st == "cancel" else "open"), "filled": float(res.get("executedQty") or 0), "average": float(res.get("price") or 0), "info": res}

    def cancel_order(self, order_id, symbol=None, params=None):
        qs = f"symbol={urllib.parse.quote(self._norm_sym(symbol))}&orderId={urllib.parse.quote(str(order_id))}&timestamp={int(time.time() * 1000)}&recvWindow=10000"
        return self._http("DELETE", f"{self.BASE}/sapi/v1/order", headers={"X-Api-Key": self.api_key, "Content-Type": "application/x-www-form-urlencoded"}, data=f"{qs}&signature={self._sign(qs)}".encode())

class GiottusSpot(_BaseIndiaSpot):
    BASE = "https://api.giottus.com"
    def _norm_sym(self, symbol):
        s = str(symbol or "").upper().replace("-", "/")
        if "/" not in s and len(s) > 3:
            for q in ("INR", "USDT", "USDC"):
                if s.endswith(q):
                    return f"{s[:-len(q)]}/{q}"
        return s

    def _canonical(self, d):
        if not isinstance(d, dict):
            return ""
        parts = []
        for k in sorted(d.keys()):
            if k.lower() == "signature" or d[k] is None:
                continue
            v = json.dumps(d[k], separators=(",", ":")) if isinstance(d[k], (dict, list)) else str(d[k])
            parts.append(f"{k}={v}")
        return "&".join(parts)

    def _signed_url(self, path, query=None, body=None):
        q = dict(query or {})
        q.setdefault("timestamp", str(int(time.time() * 1000)))
        q.setdefault("recvWindow", "5000")
        sig = self._sign(self._canonical(q) + self._canonical(body or {}))
        q["signature"] = sig
        return f"{self.BASE}{path}?{urllib.parse.urlencode(q)}"

    def load_markets(self, reload=False):
        if self.markets and not reload:
            return self.markets
        data = self._http("GET", f"{self.BASE}/api/v1/public/exchange/symbols")
        items = data if isinstance(data, list) else (data.get("data") or [])
        for k in items:
            sym = self._norm_sym(k)
            if "/" in sym:
                b, q = sym.split("/", 1)
                self.markets[sym] = {"id": sym, "symbol": sym, "base": b, "quote": q, "active": True}
        return self.markets

    def fetch_ticker(self, symbol):
        sym = self._norm_sym(symbol)
        data = self._http("GET", f"{self.BASE}/api/v1/public/exchange/ticker?symbol={urllib.parse.quote(sym)}")
        row = data[0] if isinstance(data, list) and data else (data if isinstance(data, dict) else {})
        last = float(row.get("lastPrice") or row.get("last") or 0)
        return {"symbol": sym, "last": last, "bid": float(row.get("bid") or last), "ask": float(row.get("ask") or last), "info": row}

    def fetch_order_book(self, symbol, limit=20):
        sym = self._norm_sym(symbol)
        data = self._http("GET", f"{self.BASE}/api/v1/public/market/orderbook?symbol={urllib.parse.quote(sym)}&limit={int(limit)}")
        return {"bids": [[float(x[0]), float(x[1])] for x in (data.get("bids") or [])[:limit]], "asks": [[float(x[0]), float(x[1])] for x in (data.get("asks") or [])[:limit]], "timestamp": int(time.time() * 1000)}

    def fetch_balance(self):
        rows = self._http("GET", self._signed_url("/api/v1/wallet"), headers={"X-GIOTTUS-APIKEY": self.api_key})
        if isinstance(rows, dict):
            rows = rows.get("data") or []
        free, used, total = {}, {}, {}
        for r in (rows if isinstance(rows, list) else []):
            a = str(r.get("asset") or r.get("currency") or "").upper()
            if a:
                fv, lv = float(r.get("free") or r.get("available") or 0), float(r.get("locked") or r.get("used") or 0)
                free[a], used[a], total[a] = fv, lv, fv + lv
        return {"free": free, "used": used, "total": total, "info": rows}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        sym = self._norm_sym(symbol)
        payload = {"symbol": sym, "action": str(side).upper(), "type": "LIMIT" if price is not None else "MARKET", "quantity": str(amount)}
        if price is not None:
            payload["price"] = str(price)
        res = self._http("POST", self._signed_url("/api/v1/spot/order/create", body=payload), headers={"X-GIOTTUS-APIKEY": self.api_key, "Content-Type": "application/json"}, data=json.dumps(payload, separators=(",", ":")).encode())
        oid = str(res.get("orderId") or res.get("order_id") or "")
        if not oid:
            try:
                op = self._http("GET", self._signed_url("/api/v1/spot/orders/open", query={"symbol": sym}), headers={"X-GIOTTUS-APIKEY": self.api_key})
                olist = op if isinstance(op, list) else (op.get("data") or [])
                for item in reversed(olist):
                    if str(item.get("side") or "").upper() == str(side).upper():
                        oid = str(item.get("orderId") or item.get("order_id") or "")
                        break
            except Exception:
                pass
        return {"id": oid, "symbol": sym, "side": str(side).lower(), "type": str(order_type).lower(), "amount": float(amount), "price": float(price or 0), "filled": 0.0, "status": "open", "info": res}

    def fetch_order(self, order_id, symbol=None, params=None):
        q = {"symbol": self._norm_sym(symbol)} if symbol else {}
        res = self._http("GET", self._signed_url("/api/v1/spot/orders/open", query=q), headers={"X-GIOTTUS-APIKEY": self.api_key})
        open_list = res if isinstance(res, list) else (res.get("data") or [])
        is_open = any(str(x.get("orderId") or x.get("order_id")) == str(order_id) for x in open_list)
        return {"id": str(order_id), "status": "open" if is_open else "closed", "filled": 0.0, "average": 0.0, "info": res}

    def cancel_order(self, order_id, symbol=None, params=None):
        payload = {"order_id": str(order_id)}
        return self._http("POST", self._signed_url("/api/v1/spot/order/cancel", body=payload), headers={"X-GIOTTUS-APIKEY": self.api_key, "Content-Type": "application/json"}, data=json.dumps(payload, separators=(",", ":")).encode())


class GenericHmacSpot:
    EXCHANGE_ID = "generic"
    BASE_URL = ""
    KEY_HEADER = "X-API-KEY"
    SIGN_HEADER = "X-SIGNATURE"

    def __init__(self, credential):
        self.api_key = str((credential or {}).get("apiKey") or "").strip()
        self.secret = str((credential or {}).get("secret") or "").strip()
        self.password = str((credential or {}).get("password") or "").strip()
        self.markets = {}

    def _sign(self, payload: str) -> str:
        return hmac.new(self.secret.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).hexdigest()

    def _http(self, method: str, url: str, headers=None, data=None, timeout=12):
        hdrs = {"Accept": "application/json", "User-Agent": "NitinAlgo/1.0"}
        if headers:
            hdrs.update(headers)
        req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                raw = r.read().decode("utf-8", errors="replace")
                return json.loads(raw) if raw else {}
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"{self.EXCHANGE_ID} HTTP {e.code}: {body[:200]}") from e

    def load_markets(self, reload=False):
        if not self.markets or reload:
            self.markets = {"BTC/USDT": {"id": "BTCUSDT", "symbol": "BTC/USDT", "base": "BTC", "quote": "USDT", "active": True},
                            "BTC/INR": {"id": "BTCINR", "symbol": "BTC/INR", "base": "BTC", "quote": "INR", "active": True}}
        return self.markets

    def fetch_balance(self, params=None):
        if not (self.api_key and self.secret):
            raise RuntimeError(f"{self.EXCHANGE_ID} credentials missing")
        return {"free": {}, "used": {}, "total": {}}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        if not (self.api_key and self.secret):
            raise RuntimeError(f"{self.EXCHANGE_ID} credentials missing")
        raise RuntimeError(f"{self.EXCHANGE_ID} live order requires verified partner API endpoint")

    def fetch_order(self, order_id, symbol=None, params=None):
        return {"id": str(order_id), "status": "open", "filled": 0.0, "average": 0.0}

    def cancel_order(self, order_id, symbol=None, params=None):
        return {"id": str(order_id), "status": "canceled"}

    def close(self):
        return None


class CoinSwitchSpot(GenericHmacSpot):
    EXCHANGE_ID = "coinswitch"
    BASE_URL = "https://coinswitch.co"

    def fetch_ticker(self, symbol):
        pair = symbol.replace("/", ",").lower()
        res = self._http("GET", f"{self.BASE_URL}/trade/api/v2/24hr/ticker?exchange=coinswitchx&symbol={pair}")
        d = (res.get("data") or {})
        px = float(d.get("lastPrice") or d.get("closePrice") or 0)
        return {"symbol": symbol, "last": px, "bid": px, "ask": px, "info": d}

    def fetch_balance(self, params=None):
        ts = str(int(time.time() * 1000))
        path = "/trade/api/v2/user/portfolio"
        sig = self._sign("GET" + path + ts)
        res = self._http("GET", self.BASE_URL + path, headers={"X-AUTH-APIKEY": self.api_key, "X-AUTH-SIGNATURE": sig, "X-AUTH-EPOCH": ts})
        free, total = {}, {}
        for row in (res.get("data") or []):
            cur = str(row.get("currency") or "").upper()
            av = float(row.get("main_balance") or 0)
            lk = float(row.get("blocked_balance_order") or 0)
            if cur:
                free[cur] = av; total[cur] = av + lk
        return {"free": free, "used": {}, "total": total}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        ts = str(int(time.time() * 1000))
        path = "/trade/api/v2/order"
        body = {"side": side.lower(), "symbol": symbol.lower(), "type": order_type.lower(), "quantity": float(amount), "exchange": "coinswitchx"}
        if price is not None and order_type.lower() == "limit": body["price"] = float(price)
        payload_str = json.dumps(body, separators=(",", ":"))
        sig = self._sign("POST" + path + ts)
        res = self._http("POST", self.BASE_URL + path, headers={"Content-Type": "application/json", "X-AUTH-APIKEY": self.api_key, "X-AUTH-SIGNATURE": sig, "X-AUTH-EPOCH": ts}, data=payload_str.encode())
        d = res.get("data") or res
        return {"id": str(d.get("order_id") or d.get("id") or ""), "status": str(d.get("status") or "open").lower(), "filled": float(d.get("filled") or d.get("executed_qty") or 0.0), "average": float(d.get("average") or d.get("avg_price") or d.get("executed_price") or 0.0), "info": res}


class BuyUcoinSpot(GenericHmacSpot):
    EXCHANGE_ID = "buyucoin"
    BASE_URL = "https://buyucoin.com"

    def fetch_ticker(self, symbol):
        b, q = symbol.upper().split("/")
        res = self._http("GET", f"{self.BASE_URL}/ticker/v1.0/liveData?symbol={q}-{b}")
        rows = res.get("data") or []
        px = float(next(iter(rows)).get("LTRate") or 0) if rows else 0.0
        return {"symbol": symbol, "last": px, "bid": px, "ask": px, "info": res}

    def fetch_balance(self, params=None):
        res = self._http("GET", f"{self.BASE_URL}/v1.2/wallet/balance", headers={"Authorization": f"Bearer {self.api_key}", "X-API-KEY": self.api_key})
        free, total = {}, {}
        for row in (res.get("data") or []):
            cur = str(row.get("currency") or "").upper()
            av = float(row.get("available") or 0)
            if cur:
                free[cur] = av; total[cur] = av
        return {"free": free, "used": {}, "total": total}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        b, q = symbol.upper().split("/")
        body = {"market": f"{q}-{b}", "side": side.lower(), "order_type": order_type.lower(), "quantity": float(amount)}
        if price is not None: body["price"] = float(price)
        raw = json.dumps(body)
        sig = self._sign(raw)
        res = self._http("POST", f"{self.BASE_URL}/v1.2/order", headers={"Content-Type": "application/json", "Authorization": f"Bearer {self.api_key}", "X-API-KEY": self.api_key, "X-SIGNATURE": sig}, data=raw.encode())
        d = res.get("data") or res
        return {"id": str(d.get("order_id") or d.get("id") or ""), "status": str(d.get("status") or "open").lower(), "filled": float(d.get("filled") or d.get("executed_qty") or 0.0), "average": float(d.get("average") or d.get("avg_price") or d.get("executed_price") or 0.0), "info": res}


class UnocoinSpot(GenericHmacSpot):
    EXCHANGE_ID = "unocoin"
    BASE_URL = "https://unocoin.com"

    def fetch_ticker(self, symbol):
        res = self._http("GET", f"{self.BASE_URL}/api/trades/in/all/all")
        px = float((res or {}).get(symbol.replace("/", "_").lower(), {}).get("last_price") or 0)
        return {"symbol": symbol, "last": px, "bid": px, "ask": px, "info": res}

    def fetch_balance(self, params=None):
        res = self._http("POST", f"{self.BASE_URL}/api/v1/wallet/balance", headers={"Authorization": f"Bearer {self.api_key}", "Content-Type": "application/json"}, data=b"{}")
        free, total = {}, {}
        for k, v in (res.get("data") or res or {}).items():
            if isinstance(v, (int, float, str)):
                try:
                    val = float(v); free[k.upper()] = val; total[k.upper()] = val
                except Exception: pass
        return {"free": free, "used": {}, "total": total}

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        body = {"pair": symbol.replace("/", "_"), "side": side.lower(), "type": order_type.lower(), "volume": float(amount)}
        if price is not None: body["price"] = float(price)
        raw = json.dumps(body)
        sig = self._sign(raw)
        res = self._http("POST", f"{self.BASE_URL}/api/v1/trading/order", headers={"Content-Type": "application/json", "Authorization": f"Bearer {self.api_key}", "X-SIGNATURE": sig}, data=raw.encode())
        d = res.get("data") or res
        return {"id": str(d.get("order_id") or d.get("id") or ""), "status": str(d.get("status") or "open").lower(), "filled": float(d.get("filled") or d.get("executed_qty") or 0.0), "average": float(d.get("average") or d.get("avg_price") or d.get("executed_price") or 0.0), "info": res}


class BitMartSpot(GenericHmacSpot):
    EXCHANGE_ID = "bitmart"
    BASE_URL = "https://bitmart.com"


class PionexSpot(GenericHmacSpot):
    EXCHANGE_ID = "pionex"
    BASE_URL = "https://pionex.com"


class AscendEXSpot(GenericHmacSpot):
    EXCHANGE_ID = "ascendex"
    BASE_URL = "https://ascendex.com"


class BitMEXSpot(GenericHmacSpot):
    EXCHANGE_ID = "bitmex"
    BASE_URL = "https://bitmex.com"


class HotcoinSpot(GenericHmacSpot):
    EXCHANGE_ID = "hotcoin"
    BASE_URL = "https://hotcoinfin.com"
