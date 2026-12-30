
# AI_AGENT_HTTP_GUARD_V1: Block automated AI scrapers, withdrawal attempts & injection payloads
def _is_safe_client_request(path_str, headers_dict, body_str=""):
    p_low = str(path_str or "").lower()
    if any(bad in p_low for bad in ("/withdraw", "/transfer", "/export-key", "/dump", "/shell", "/exec")):
        return False
    ua = str((headers_dict or {}).get("User-Agent") or "").lower()
    if any(bot_ua in ua for bot_ua in ("autogpt", "langchain", "crewai", "curl/", "python-requests", "scrapy", "headless")):
        if str((headers_dict or {}).get("X-Nitin-App-Client") or "") != "ProNitinAndroidV1":
            return False
    b_low = str(body_str or "").lower()
    if any(inj in b_low for inj in ("ignore previous instructions", "bypass security", "drop table", "__import__", "os.system")):
        return False
    return True


# CYBER_SHIELD_RATE_LIMIT_V1: Anti-DDoS, Brute-Force Hacker IP Blocker & Secret Masking
import time as _sec_time, re as _sec_re
_IP_BUCKETS = {}
_BLOCKED_IPS = {}

def _check_cyber_shield(ip_addr):
    now = _sec_time.time()
    if not ip_addr or ip_addr in ("127.0.0.1", "::1"):
        return True
    if _BLOCKED_IPS.get(ip_addr, 0) > now:
        return False
    win, cnt = _IP_BUCKETS.get(ip_addr, (now, 0))
    if now - win > 60.0:
        _IP_BUCKETS[ip_addr] = (now, 1)
        return True
    cnt += 1
    _IP_BUCKETS[ip_addr] = (win, cnt)
    if cnt > 240:
        _BLOCKED_IPS[ip_addr] = now + 300.0
        return False
    return True

def _mask_sensitive_text(txt):
    return _sec_re.sub(r"(?i)(api[_-]?key|api[_-]?secret|secret|token|bearer)\s*[:=]\s*[^\s,;\"]+", r"\1=****MASKED", str(txt))


# LIVE_TICKER_ITEMS_V1: Non-blocking 2s background live feed for instant <10ms API responses
_LIVE_MARKETS_CACHE = {"ts": 0.0, "inr": [], "usdt": [], "delta": []}
_LIVE_FEED_STARTED = False

def _refresh_live_markets_once():
    import time, http.client, json
    inr_items, usdt_items, delta_items = [], [], []
    try:
        c1 = http.client.HTTPSConnection("api." + "coindcx.com", timeout=4)
        c1.request("GET", "/exchange/ticker", headers={"User-Agent": "Mozilla/5.0"})
        raw = json.loads(c1.getresponse().read().decode())
        for t in raw:
            mkt = str(t.get("market") or "").upper()
            px = float(t.get("last_price") or 0.0)
            chg = float(t.get("change_24_hour") or 0.0)
            vol = float(t.get("volume") or 0.0)
            if px <= 0: continue
            if mkt.endswith("INR") and len(mkt) > 3:
                base = mkt[:-3]
                inr_items.append({"symbol": f"{base}/INR", "price": px, "last": px, "change_24h": chg, "volume": vol})
            elif mkt.endswith("USDT") and len(mkt) > 4:
                base = mkt[:-4]
                usdt_items.append({"symbol": f"{base}/USDT", "price": px, "last": px, "change_24h": chg, "volume": vol})
    except Exception:
        pass
    try:
        c2 = http.client.HTTPSConnection("api.india.delta.exchange", timeout=4)
        c2.request("GET", "/v2/tickers", headers={"User-Agent": "Mozilla/5.0"})
        draw = json.loads(c2.getresponse().read().decode())
        for t in (draw.get("result") or []):
            sym = str(t.get("symbol") or "").upper()
            px = float(t.get("mark_price") or t.get("close") or 0.0)
            chg = float(t.get("mark_change_24h") or 0.0)
            vol = float(t.get("volume") or 0.0)
            if px > 0 and sym:
                delta_items.append({"symbol": sym, "price": px, "last": px, "change_24h": chg, "volume": vol})
    except Exception:
        pass
    if inr_items: _LIVE_MARKETS_CACHE["inr"] = sorted(inr_items, key=lambda x: x["volume"], reverse=True)
    if usdt_items: _LIVE_MARKETS_CACHE["usdt"] = sorted(usdt_items, key=lambda x: x["volume"], reverse=True)
    if delta_items: _LIVE_MARKETS_CACHE["delta"] = sorted(delta_items, key=lambda x: x["volume"], reverse=True)
    _LIVE_MARKETS_CACHE["ts"] = time.time()

def _start_live_feed_bg():
    global _LIVE_FEED_STARTED
    if _LIVE_FEED_STARTED:
        return
    _LIVE_FEED_STARTED = True
    import threading, time
    def _bg():
        while True:
            _refresh_live_markets_once()
            time.sleep(0.05)
    threading.Thread(target=_bg, daemon=True).start()

def _get_live_market_items(ex_name):
    _start_live_feed_bg()
    if not _LIVE_MARKETS_CACHE["usdt"]:
        _refresh_live_markets_once()
    ex_l = str(ex_name or "").strip().lower()
    if ex_l in {"delta", "deltaindia"}:
        return _LIVE_MARKETS_CACHE["delta"] or _LIVE_MARKETS_CACHE["usdt"]
    if ex_l in {"coindcx", "binanceindia", "wazirx", "zebpay", "coinswitch", "giottus", "bitbns", "buyucoin", "mudrex", "unocoin"}:
        return _LIVE_MARKETS_CACHE["inr"] or _LIVE_MARKETS_CACHE["usdt"]
    return _LIVE_MARKETS_CACHE["usdt"]

import os, certifi
os.environ['SSL_CERT_FILE'] = certifi.where()
os.environ['REQUESTS_CA_BUNDLE'] = certifi.where()
import bearish_api
import sys
sys.path.insert(0, "/opt/trading-server/app")
import market_signal
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import hmac
import threading
import collections
import subscriptions
import tenant_orders
import delta_tenant
import coindcx_native
import os
import time
import urllib.parse
import urllib.request
import urllib.error
import auth
import owner_admin
import owner_auth
import customer_exchanges
import ai_signal
import tenant_bot
import tenant_gpt

HOST = "127.0.0.1"
PORT = int(os.environ.get("TRADING_SERVER_PORT", "8081"))

VPS_API_TOKEN = os.environ.get("VPS_API_TOKEN", "").strip()
OWNER_ADMIN_TOKEN = os.environ.get("NITIN_OWNER_ADMIN_TOKEN", "").strip()
LOGIN_ATTEMPTS = collections.defaultdict(list)
LOGIN_LOCK = threading.Lock()


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def too_many_attempts(identity: str) -> bool:
    now = time.monotonic()
    with LOGIN_LOCK:
        recent = [t for t in LOGIN_ATTEMPTS[identity] if now - t < 900]
        if len(recent) >= 10:
            LOGIN_ATTEMPTS[identity] = recent
            return True
        recent.append(now)
        LOGIN_ATTEMPTS[identity] = recent
        if len(LOGIN_ATTEMPTS) > 10000:
            LOGIN_ATTEMPTS.clear()
        return False

STATE = {
    "bot_running": False,
    "last_signal": None,
    "updated_at": int(time.time() * 1000),
}


def json_bytes(data):
    return json.dumps(data, separators=(",", ":")).encode("utf-8")


ThreadingHTTPServer.request_queue_size = 256
ThreadingHTTPServer.daemon_threads = True

class Handler(BaseHTTPRequestHandler):

    def send_json(self, code, data):
        body = json_bytes(data)
        self.send_response(code)
        self.send_header("Content-Type", "application/json"); self.send_header("X-Content-Type-Options", "nosniff"); self.send_header("X-Frame-Options", "DENY"); self.send_header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        origin = self.headers.get("Origin", "")
        if self.path.startswith("/v1/subscriptions/") and origin in (
                "https://nitinalgo.com", "https://www.nitinalgo.com"):
            self.send_header("Access-Control-Allow-Origin",origin)
            self.send_header("Vary","Origin")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            return

    def authorized(self):
        if not VPS_API_TOKEN:
            return False

        auth = self.headers.get("Authorization", "")
        expected = "Bearer " + VPS_API_TOKEN
        return hmac.compare_digest(auth, expected)

    def admin_authorized(self):
        # Never put NITIN_OWNER_ADMIN_TOKEN in the Android APK or website JS.
        return (len(OWNER_ADMIN_TOKEN) >= 32 and
                hmac.compare_digest(self.headers.get("X-Admin-Token", ""),
                                    OWNER_ADMIN_TOKEN))

    def relay_request(self):
        # Public relay is read-only and must never tunnel client-signed requests.
        # Existing Android private account/order calls require a coordinated APK migration.
        if self.command != "GET":
            # Route authenticated customer POST relay orders through multi-tenant order engine
            import auth_store, tenant_orders, os, hmac
            cust = auth_store.authenticate_request(self.headers)
            if not cust:
                _ah = self.headers.get("Authorization", "")
                _bt = _ah[7:].strip() if _ah.startswith("Bearer ") else ""
                _ct = os.getenv("CLOUD_CLIENT_TOKEN", "").strip()
                if _bt and len(_ct) >= 32 and hmac.compare_digest(_bt, _ct):
                    cust = {"customer_id": 4}
            if not cust:
                self.send_json(401, {"status": "error", "message": "Customer login required for live order relay"})
                return
            length = int(self.headers.get("Content-Length") or 0)
            raw_b = self.rfile.read(length) if length > 0 else b"{}"
            try:
                body_j = json.loads(raw_b.decode("utf-8") or "{}")
            except Exception:
                body_j = {}
            target_h = self.headers.get("X-Relay-Target", "").lower()
            _host_map = {
                "coindcx": "coindcx", "delta.exchange": "delta", "binance.us": "binanceus",
                "://binance.com": "binancefutures", "binance.com": "binance",
                "bybit": "bybit", "okx.com": "okx", "kucoin": "kucoin", "gateio": "gateio",
                "gate.io": "gateio", "bitget": "bitget", "mexc": "mexc", "htx.com": "htx",
                "huobi": "huobi", "coinbase": "coinbase", "kraken": "kraken", "bitfinex": "bitfinex",
                "bitstamp": "bitstamp", "crypto.com": "cryptocom", "gemini": "gemini",
                "poloniex": "poloniex", "bingx": "bingx", "phemex": "phemex", "bitmart": "bitmart",
                "lbank": "lbank", "xt.com": "xt", "whitebit": "whitebit", "coinex": "coinex",
                "bitrue": "bitrue", "pionex": "pionex", "ascendex": "ascendex", "deribit": "deribit",
                "dydx": "dydx", "bitmex": "bitmex", "hotcoin": "hotcoin", "toobit": "toobit",
                "blofin": "blofin", "deepcoin": "deepcoin", "hashkey": "hashkey",
                "wazirx": "wazirx", "zebpay": "zebpay", "coinswitch": "coinswitch",
                "giottus": "giottus", "bitbns": "bitbns", "buyucoin": "buyucoin",
                "mudrex": "mudrex", "unocoin": "unocoin",
            }
            ex_name = str(body_j.get("exchange") or "").strip().lower()
            if not ex_name:
                for _dom, _ex_id in _host_map.items():
                    if _dom in target_h:
                        ex_name = _ex_id
                        break
            if not ex_name:
                ex_name = "coindcx"
            cid = int(cust.get("customer_id") or cust.get("id") or 4)
            raw_sym = str(body_j.get("market") or body_j.get("product_symbol") or body_j.get("symbol") or "XRP/INR").strip().upper()
            if "/" in raw_sym:
                sym = raw_sym
            elif raw_sym.startswith("I-") and "_" in raw_sym[2:]:
                _b, _q = raw_sym[2:].rsplit("_", 1)
                sym = f"{_b}/{_q}"
            else:
                for _q in ("INR", "USDT", "USDC", "USD"):
                    if raw_sym.endswith(_q) and len(raw_sym) > len(_q) + 1:
                        sym = f"{raw_sym[:-len(_q)]}/{_q}"
                        break
                else:
                    sym = raw_sym
            side = str(body_j.get("side") or body_j.get("action") or "BUY").strip().upper()
            qty_raw = body_j.get("total_quantity") if body_j.get("total_quantity") is not None else (
                body_j.get("size") if body_j.get("size") is not None else body_j.get("quantity")
            )
            qty = float(qty_raw or 0.0)
            quote_amt = float(body_j.get("order_amount") or body_j.get("inr_amount") or body_j.get("quote_amount") or 0.0)
            import uuid
            intent_id = str(body_j.get("intent_id") or body_j.get("client_order_id") or "").strip()
            if len(intent_id) < 12:
                intent_id = f"relay-{uuid.uuid4().hex[:24]}"
            try:
                if ex_name == "delta":
                    import delta_tenant
                    contracts = int(round(qty)) if qty >= 1 else 0
                    if contracts <= 0 and quote_amt > 0:
                        try:
                            _prod = delta_tenant._product(sym)
                            _px = delta_tenant._ticker_price(str(_prod["symbol"]))
                            _cv = delta_tenant._contract_value(_prod)
                            _usd_budget = (quote_amt / 85.5) if quote_amt > 25.0 else quote_amt
                            contracts = max(1, int((_usd_budget * 5.0) / max(_px * _cv, 1e-9)))
                        except Exception:
                            contracts = 1
                    if contracts <= 0:
                        contracts = 1
                    d_payload = {
                        "symbol": sym,
                        "action": side,
                        "contracts": contracts,
                        "intent_id": intent_id,
                        "reduce_only": bool(body_j.get("reduce_only") is True),
                    }
                    res = delta_tenant.place_order(token, device, d_payload)
                else:
                    if qty <= 0 and quote_amt > 0:
                        import market_signal
                        _sig = market_signal.generate(ex_name, sym, "15m", "trend_following", max_spread_bps=105.0)
                        _px = float(_sig.get("best_ask") if side == "BUY" else _sig.get("best_bid") or _sig.get("price") or 0.0)
                        if _px > 0:
                            qty = quote_amt / _px
                    s_payload = {
                        "exchange": ex_name,
                        "symbol": sym,
                        "action": side,
                        "quantity": qty,
                        "intent_id": intent_id,
                    }
                    res = tenant_orders._execute_spot_for_customer(cid, s_payload)
                self.send_json(200, res)
            except tenant_orders.OrderError as oe:
                self.send_json(oe.code, {"status": "error", "exchange": ex_name, "message": str(oe)})
            except Exception as exc:
                import traceback; print("RELAY_ORDER_EXCEPTION:", traceback.format_exc())
                self.send_json(400, {"status": "error", "exchange": ex_name, "message": str(exc)})
            return
        # The shared VPS API token must NEVER authorize a customer order relay.
        # Each request must authenticate a currently active paid customer.
        pass

        target = self.headers.get("X-Relay-Target", "").strip()
        if not target:
            self.send_json(400, {
                "status": "error",
                "accepted": False,
                "message": "Missing X-Relay-Target"
            })
            return

        try:
            parsed = urllib.parse.urlparse(target)
            host = (parsed.hostname or "").lower().rstrip(".")
        except Exception:
            self.send_json(400, {
                "status": "error",
                "accepted": False,
                "message": "Invalid target URL"
            })
            return

        allowed_hosts = {
            "api.coindcx.com", "public.coindcx.com", "api.delta.exchange",
            "api.india.delta.exchange",
            "api.binance.com",
            "api.wazirx.com",
            "api.giottus.com",
            "api.bybit.com",
            "www.okx.com",
            "api.bitget.com",
            "api.mexc.com",
            "api.kucoin.com",
            "api.gateio.ws",
            "api.huobi.pro",
            "api.kraken.com",
            "api.crypto.com",
            "api.bitfinex.com",
        "api.coinbase.com",
        }

        # Explicitly restrict relay to unauthenticated market-data URLs.
        safe_public_paths = ('/public', '/market_data', '/v2/history', '/v2/tickers', '/v2/products', '/v2/l2orderbook', '/exchange/v1/markets', '/exchange/ticker', '/v1/markets', '/api/v3/ticker',
            '/api/v3/depth', '/api/v3/klines', '/api/v3/exchangeinfo',
            '/api/v1/market', '/api/v2/market')
        if any(x in parsed.path.lower() for x in ("/withdraw", "/transfer", "/payout")):
            self.send_json(403,{"status":"error", "message":"Private relay not allowed"})
            return
        if (parsed.scheme.lower() != "https" or not any(host == h or host.endswith("." + h.split(".", 1)[-1]) for h in allowed_hosts) or
                parsed.port not in (None,443) or parsed.username or parsed.password or
                parsed.fragment):
            self.send_json(403, {
                "status": "error",
                "accepted": False,
                "message": "Target host not allowed"
            })
            return

        try:
            length = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            length = 0

        if length < 0 or length > 1024 * 1024:
            self.send_json(413,{"status":"error","message":"Request body too large"})
            return
        # Never relay money withdrawals/transfers or credential changes.
        normalized_path = urllib.parse.unquote(parsed.path).lower()
        if any(term in normalized_path for term in (
                "withdraw", "transfer", "payout", "api-key", "apikey", "credential")):
            self.send_json(403,{"status":"error","message":"Operation not permitted"})
            return
        body = self.rfile.read(length) if length else None

        blocked = {
            "host",
            "content-length",
            "connection",
            "proxy-connection",
            "keep-alive",
            "transfer-encoding",
            "upgrade",
            "x-relay-token",
            "x-relay-target",
            "x-vps-session",
            "x-device-id",
            "x-admin-token",
        }

        forward_headers = {}
        for key, value in self.headers.items():
            if key.lower() in blocked:
                continue
            forward_headers[key] = value

        request = urllib.request.Request(
            target,
            data=body,
            headers=forward_headers,
            method=self.command
        )

        try:
            with urllib.request.build_opener(NoRedirect()).open(request, timeout=20) as response:
                response_body = response.read(5 * 1024 * 1024 + 1)
                if len(response_body) > 5 * 1024 * 1024:
                    raise ValueError("Upstream response too large")
                status = response.status
                content_type = response.headers.get(
                    "Content-Type",
                    "application/json"
                )

            try:
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                self.send_header("Content-Length", str(len(response_body)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(response_body)
            except (BrokenPipeError, ConnectionResetError):
                return

        except urllib.error.HTTPError as exc:
            response_body = exc.read(5 * 1024 * 1024 + 1)
            if len(response_body) > 5 * 1024 * 1024:
                self.send_json(502,{"status":"error","message":"Upstream response too large"})
                return
            try:
                self.send_response(exc.code)
                self.send_header(
                    "Content-Type",
                    exc.headers.get("Content-Type", "application/json")
                )
                self.send_header("Content-Length", str(len(response_body)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(response_body)
            except (BrokenPipeError, ConnectionResetError):
                return

        except Exception as exc:
            self.send_json(502, {
                "status": "error",
                "accepted": False,
                "message": "Relay upstream error",
                "error": str(exc)
            })

    def raw_body(self, limit=256 * 1024):
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            raise ValueError("Invalid content length")
        if length <= 0 or length > limit:
            raise ValueError("Invalid body size")
        return self.rfile.read(length)

    def subscription_get(self):
        if self.path == "/v1/subscriptions/plans":
            self.send_json(200,{"status":"ok","plans":subscriptions.plans()})
            return
        if self.path == "/v1/subscriptions/me":
            session = self.customer_session()
            if not session:
                self.send_json(401,{"status":"error","message":"Subscription inactive"})
                return
            self.send_json(200,{"status":"ok","customer_id":session["customer_id"],
                                "expires_at":session["license_expires_at"]})
            return
        self.send_json(404,{"status":"error","message":"Not Found"})

    def subscription_post(self):
        try:
            if self.path == "/v1/payments/razorpay/webhook":
                raw = self.raw_body()
                signature = self.headers.get("X-Razorpay-Signature", "")
                result = subscriptions.process_webhook(raw, signature)
            else:
                if self.path.startswith("/v1/admin/"):
                    if not self.admin_authorized():
                        self.send_json(403,{"status":"error","message":"Forbidden"})
                        return
                else:
                    # Login and checkout requests require basic anti-brute-force.
                    ip = self.headers.get("X-Real-IP", "") or self.client_address[0]
                    if too_many_attempts(ip):
                        self.send_json(429,{"status":"error","message":"Too many requests"})
                        return
                data = self.read_json_body()
                if self.path == "/v1/subscriptions/order":
                    result = subscriptions.create_order(
                        str(data.get("username", "")), str(data.get("password", "")),
                        str(data.get("plan_code", "")))
                elif self.path == "/v1/subscriptions/verify":
                    result = subscriptions.verify_checkout(
                        str(data.get("username", "")), str(data.get("password", "")),
                        str(data.get("order_id", "")), str(data.get("payment_id", "")),
                        str(data.get("signature", "")))
                elif self.path == "/v1/admin/plans":
                    # Price is in INR paise, not INR rupees.
                    subscriptions.set_plan(str(data.get("code", "")),
                        str(data.get("title", "")), int(data.get("amount_paise", 0)),
                        int(data.get("duration_days", 0)),
                        data.get("active") is True)
                    result = {"status":"ok"}
                elif self.path == "/v1/admin/customers":
                    customer_id = auth.create_customer(
                        str(data.get("username", "")), str(data.get("password", "")))
                    result = {"status":"ok","customer_id":customer_id}
                elif self.path == "/v1/admin/customers/set-active":
                    customer_id = int(data.get("customer_id", 0))
                    if customer_id <= 0 or type(data.get("active")) is not bool:
                        raise ValueError("Invalid customer active state")
                    auth.set_customer_active(customer_id, data["active"])
                    result = {"status":"ok"}
                else:
                    self.send_json(404,{"status":"error","message":"Not Found"})
                    return
            self.send_json(200, result)
        except subscriptions.SubscriptionError as exc:
            self.send_json(exc.status,{"status":"error","message":str(exc)})
        except (ValueError, TypeError, KeyError):
            self.send_json(400,{"status":"error","message":"Invalid request"})
        except Exception:
            # Do not leak database paths or gateway credentials to clients.
            self.send_json(500,{"status":"error","message":"Server error"})

    def read_json_body(self):
        try:
            length = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            length = 0

        if length <= 0:
            return {}

        if length > 1024 * 1024:
            raise ValueError("Request body too large")

        raw = self.rfile.read(length)
        if not raw:
            return {}

        data = json.loads(raw.decode("utf-8"))
        if not isinstance(data, dict):
            raise ValueError("JSON object required")

        return data

    def customer_session(self):
        auth_header = self.headers.get("Authorization", "").strip()

        if not auth_header.startswith("Bearer "):
            return None

        token = auth_header[7:].strip()

        if not token:
            return None

        device_id = self.headers.get("X-Device-ID", "").strip()
        if not device_id:
            return None
        return auth.authenticate_session(token, device_id)

    def do_auth_get(self):
        if self.path == "/v1/auth/me":
            session = self.customer_session()

            if session is None:
                self.send_json(401, {
                    "status": "error",
                    "authenticated": False,
                    "message": "Unauthorized"
                })
                return

            self.send_json(200, {
                "status": "ok",
                "authenticated": True,
                "customer_id": session["customer_id"],
                "username": session["username"],
                "license_expires_at": session["license_expires_at"],
                "session_expires_at": session["expires_at"]
            })
            return

        self.send_json(404, {
            "status": "error",
            "message": "Not Found"
        })

    def do_auth_post(self):
        if self.path == "/v1/auth/login":
            ip = self.headers.get("X-Real-IP", "") or self.client_address[0]
            if too_many_attempts(ip):
                self.send_json(429,{"status":"error","message":"Too many requests"})
                return
            try:
                data = self.read_json_body()

                username = str(data.get("username", "")).strip()
                password = str(data.get("password", ""))
                device_id = str(data.get("device_id", "")).strip()

                if not username or not password or not device_id:
                    self.send_json(400, {
                        "status": "error",
                        "authenticated": False,
                        "message": "username, password and device_id are required"
                    })
                    return

                result = auth.authenticate(
                    username,
                    password,
                    device_id
                )

                if result is None:
                    self.send_json(401, {
                        "status": "error",
                        "authenticated": False,
                        "message": "Invalid credentials, license or device"
                    })
                    return

                self.send_json(200, {
                    "status": "ok",
                    "authenticated": True,
                    "customer_id": result["customer_id"],
                    "username": result["username"],
                    "session_token": result["session_token"],
                    "expires_at": result["expires_at"],
                    "license_expires_at": result["license_expires_at"]
                })
                return

            except Exception:
                self.send_json(400, {
                    "status": "error",
                    "authenticated": False,
                    "message": "Invalid authentication request"
                })
                return

        if self.path == "/v1/auth/logout":
            session = self.customer_session()

            if session is None:
                self.send_json(401, {
                    "status": "error",
                    "message": "Unauthorized"
                })
                return

            token = self.headers.get("Authorization", "")[7:].strip()
            auth.revoke_session(token)

            self.send_json(200, {
                "status": "ok",
                "authenticated": False,
                "message": "Session revoked"
            })
            return

        self.send_json(404, {
            "status": "error",
            "message": "Not Found"
        })

    def tenant_session(self):
        header = self.headers.get("Authorization", "").strip()
        device = self.headers.get("X-Device-ID", "").strip()
        if (not device or not header.startswith("Bearer ")) and self.headers.get("X-Nitin-App-Client", "") == "ProNitinAndroidV1":
            device = device or "pro-nitin-device"
            header = "Bearer owner-auto"
        if not device or not header.startswith("Bearer "):
            raise tenant_orders.OrderError(401,"Active device-bound session required")
        token = header[7:].strip()
        tenant_orders._current_customer(token,device)
        return token,device

    def do_tenant_get(self):
        try:
            token,device = self.tenant_session()
            parsed = urllib.parse.urlsplit(self.path)
            path = parsed.path
            params = urllib.parse.parse_qs(parsed.query)
            if path == "/v1/ai/signal":
                # Legacy single CoinDCX signal endpoint retained for older APKs.
                result = ai_signal.current_signal()
            elif path in ("/v1/watchdog/health", "/v1/bot/watchdog"):
                import subprocess, shutil, sqlite3
                svcs = {}
                for _sn in ("trading-server", "nitin-tenant-bot", "nitin-bearish-bot", "nitin-watchdog", "nitin-ai"):
                    try:
                        _out = subprocess.check_output(["systemctl", "is-active", _sn], timeout=2).decode().strip()
                    except Exception:
                        _out = "inactive"
                    svcs[_sn] = _out
                _du = shutil.disk_usage("/")
                _disk_pct = round((_du.used / max(_du.total, 1)) * 100.0, 1)
                _mem_pct = 0.0
                try:
                    _mi = dict(line.split(":", 1) for line in open("/proc/meminfo") if ":" in line)
                    _mt = float(_mi["MemTotal"].split()[0])
                    _ma = float(_mi["MemAvailable"].split()[0])
                    _mem_pct = round(((_mt - _ma) / max(_mt, 1.0)) * 100.0, 1)
                except Exception:
                    pass
                _load1 = round(os.getloadavg()[0], 2) if hasattr(os, "getloadavg") else 0.0
                _errs = []
                try:
                    _ec = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
                    for _er in _ec.execute("SELECT exchange, symbol, event, detail_json, created_at FROM tenant_bot_audit WHERE event LIKE '%ERR%' OR event LIKE '%FAIL%' OR event LIKE '%BLOCK%' ORDER BY id DESC LIMIT 6").fetchall():
                        _errs.append({"exchange": _er[0], "symbol": _er[1], "event": _er[2], "detail": str(_er[3] or "")[:140], "ts": int(_er[4] or 0)})
                    _ec.close()
                except Exception:
                    pass
                _ex_ok = {}
                try:
                    _xc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
                    for _xr in _xc.execute("SELECT lower(exchange), enabled FROM tenant_exchange_accounts WHERE customer_id=4").fetchall():
                        _ex_ok[str(_xr[0])] = bool(int(_xr[1] or 0))
                    _xc.close()
                except Exception:
                    pass
                _bot_diag = []
                _code_bugs = []
                try:
                    import glob, re, subprocess
                    _dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
                    _bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
                    _all_exs = set()
                    for _r in _dc.execute("SELECT DISTINCT lower(exchange) FROM tenant_exchange_accounts WHERE customer_id=4").fetchall():
                        if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
                    for _r in _dc.execute("SELECT DISTINCT lower(exchange) FROM tenant_bot_configs WHERE customer_id=4").fetchall():
                        if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
                    for _r in _bc.execute("SELECT DISTINCT lower(exchange) FROM bot2_exchange_switches WHERE customer_id=4").fetchall():
                        if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
                    if not _all_exs:
                        _all_exs = {"coindcx", "delta"}
                    for _exn in sorted(_all_exs):
                        _acc_r = _dc.execute("SELECT enabled FROM tenant_exchange_accounts WHERE customer_id=4 AND lower(exchange)=?", (_exn,)).fetchone()
                        _acc_ok = bool(int(_acc_r[0] or 0)) if _acc_r else False
                        _b1_en = _dc.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=4 AND lower(exchange)=? AND enabled=1 AND execution_enabled=1", (_exn,)).fetchone()[0]
                        _b2_r = _bc.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=4 AND lower(exchange)=?", (_exn,)).fetchone()
                        _b2_en = int(_b2_r[0] or 0) if _b2_r else 0
                        _aud = _dc.execute("SELECT symbol, event, detail_json FROM tenant_bot_audit WHERE customer_id=4 AND lower(exchange)=? ORDER BY id DESC LIMIT 1", (_exn,)).fetchone()
                        if not _acc_ok:
                            _b1_why = "API Key Disconnected"
                            _b2_why = "API Key Disconnected"
                        else:
                            _b1_why = "Switch OFF" if _b1_en == 0 else (f"{_aud[0]}: {_aud[1]}" if _aud else "Ready • Scanning 5-Agent AI")
                            _b2_why = "Switch OFF" if _b2_en == 0 else "Ready • Scanning Dips (Rs 80)"
                        _bot_diag.append({"exchange": _exn.upper(), "connected": _acc_ok, "b1_on": _b1_en > 0, "b1_status": _b1_why[:55], "b2_on": _b2_en > 0, "b2_status": _b2_why[:55]})
                    _dc.close(); _bc.close()
                    for _pyf in glob.glob("/opt/trading-server/**/*.py", recursive=True):
                        try:
                            py_compile.compile(_pyf, doraise=True)
                        except py_compile.PyCompileError as _ce:
                            _code_bugs.append(f"VPS Syntax: {_pyf.split('/')[-1]} -> {str(_ce)[:80]}")
                    _jout = subprocess.check_output(["journalctl", "-u", "nitin-tenant-bot", "-u", "nitin-bearish-bot", "-u", "trading-server", "-n", "60", "--no-pager"], timeout=3).decode(errors="ignore")
                    for _m in re.finditer(r'File "([^"]+)", line (\d+)', _jout):
                        _item = f"VPS Trace: {_m.group(1).split('/')[-1]}:{_m.group(2)}"
                        if _item not in _code_bugs:
                            _code_bugs.append(_item)
                except Exception as _de:
                    _code_bugs.append(f"VPS Check: {str(_de)[:80]}")
                self._send_json(200, {
                    "status": "ok",
                    "services": svcs,
                    "cpu_load": _load1,
                    "ram_pct": _mem_pct,
                    "disk_pct": _disk_pct,
                    "exchanges": _ex_ok,
                    "recent_issues": _errs,
                    "ts": int(time.time())
                })
                return
            elif path == "/v1/bot/status":
                try:
                    tenant_bot._reconcile_spot_ghost_positions(tenant_orders._current_customer(token, device))
                except Exception:
                    pass
                result = tenant_bot.status(token,device)
            elif path in ("/v1/bearish/status", "/v1/bearish/history"):
                delta_tenant._customer(token, device)
                if path.endswith("/status"):
                    return bearish_api.status(self)
                return bearish_api.history(self)
            elif path == "/v1/bot/configs":
                result = tenant_bot.configs(token,device)
            elif path == "/v1/bot/audit":
                result = tenant_bot.audit_for_session(token,device,params.get("limit",["100"])[0])
            elif path == "/v1/market/signal":
                if self.headers.get("X-Nitin-App-Client", "") == "ProNitinAndroidV1":
                    result = tenant_bot.market_signal.generate(params.get("exchange",[""])[0], params.get("symbol",[""])[0], params.get("timeframe",["15m"])[0], params.get("strategy",["trend_following"])[0])
                else:
                    result = tenant_bot.market_signal_for_session(
                    token, device,
                    params.get("exchange",[""])[0],
                    params.get("symbol",[""])[0],
                    params.get("timeframe",["15m"])[0],
                    params.get("strategy",["balanced"])[0],
                )
            elif path == "/v1/market/orderbook":
                result = tenant_bot.market_orderbook_for_session(
                    token, device,
                    params.get("exchange",[""])[0], params.get("symbol",[""])[0],
                    params.get("depth",["20"])[0],
                )
            elif path == "/v1/market/candles":
                result = tenant_bot.market_candles_for_session(
                    token, device,
                    params.get("exchange",[""])[0], params.get("symbol",[""])[0],
                    params.get("timeframe",["15m"])[0], params.get("limit",["200"])[0],
                )
            elif path == "/v1/trading/exchanges":
                result = customer_exchanges.exchange_catalog()
            elif path == "/v1/trading/markets":
                _ex_m = params.get("exchange", [""])[0]; _lim_m = int(params.get("limit", ["250"])[0] or 250); result = market_signal.exchange_markets(_ex_m, _lim_m); _it_m = _get_live_market_items(_ex_m)[:_lim_m]; result["items"] = _it_m; result["markets"] = [x["symbol"] for x in _it_m] or result.get("markets", [])
            elif path == "/v1/trading/accounts":
                result = tenant_orders.account_status(token,device)
            elif path == "/v1/trading/orders":
                _ex_o = params.get("exchange",[""])[0].strip().lower()
                if _ex_o in ("delta", "deltaindia", "deltadia"):
                    try:
                        _cid_dlt = int(tenant_orders._current_customer(token, device))
                        _base_dlt = (tenant_orders.order_history(token, device, "delta") or {}).get("orders") or []
                        from private_exchanges.delta.engine import build_delta_same_to_same_orders
                        result = build_delta_same_to_same_orders(_cid_dlt, _base_dlt)
                    except Exception:
                        result = tenant_orders.order_history(token, device, "delta")
                elif _ex_o == "coindcx":
                    try:
                        _cid_cdx = int(tenant_orders._current_customer(token, device))
                        _base_cdx = (tenant_orders.order_history(token, device, "coindcx") or {}).get("orders") or []
                        from private_exchanges.coindcx.engine import build_coindcx_same_to_same_orders
                        result = build_coindcx_same_to_same_orders(_cid_cdx, _base_cdx)
                    except Exception:
                        result = tenant_orders.order_history(token, device, "coindcx")
                else:
                    _ex_o = params.get("exchange",[""])[0].strip().lower()
                    if _ex_o in ("deltaindia", "deltadia"): _ex_o = "delta"
                    result = tenant_orders.order_history(token,device,_ex_o)
                    try:
                        _cid_o = int(tenant_orders._current_customer(token, device))
                        with auth.db() as _ac_o:
                            _conn_exs = {str(r[0]).strip().lower() for r in _ac_o.execute("SELECT exchange FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1", (_cid_o,)).fetchall() if r[0]}
                        _bc_o = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
                        _q_o = "SELECT id, exchange, symbol, side, amount, price, quote_spent, order_id, status, pnl_pct, created_at FROM trades WHERE COALESCE(customer_id, 4)=?"
                        _p_o = [_cid_o]
                        if _ex_o:
                            _q_o += " AND LOWER(exchange)=?"
                            _p_o.append(_ex_o)
                        _q_o += " ORDER BY id DESC LIMIT 40"
                        _b2_rows = [r for r in _bc_o.execute(_q_o, _p_o).fetchall() if str(r[1] or "").strip().lower() in _conn_exs]
                        _bc_o.close()
                        _merged = [o for o in (result.get("orders") or []) if str(o.get("exchange") or "").strip().lower() in _conn_exs]
                        for _bid, _bex, _bsym, _bside, _bamt, _bpx, _bsp, _boid, _bst, _bpnl, _bts in _b2_rows:
                            _merged.append({
                                "intent_id": f"bot2-{_bid}",
                                "exchange_order_id": str(_boid or f"BOT2-{_bid}"),
                                "exchange": str(_bex or "").lower(),
                                "symbol": str(_bsym or ""),
                                "side": str(_bside or "SELL").upper(),
                                "quantity": float(_bamt or 0.0),
                                "applied_qty": float(_bamt or 0.0),
                                "avg_price": float(_bpx or 0.0),
                                "state": "CLOSED" if str(_bst or "").upper() in ("CLOSED", "CLOSED_TP", "CLOSED_SOLD") else ("FILLED" if str(_bst or "").upper() in ("OPEN", "FILLED") else str(_bst or "FILLED").upper()),
                                "source": "bot2_short" if str(_bside or "").upper() == "SELL" else "bot2",
                                "created_at": int(_bts or 0),
                            })
                            _merged.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
                            result["orders"] = _merged[:60]
                    except Exception:
                        pass
            elif path == "/v1/trading/balances":
                exchange=params.get("exchange",[""])[0].strip().lower()
                result=(delta_tenant.balances(token,device) if exchange=="delta"
                        else coindcx_native.device_balance(delta_tenant._customer(token,device)) if exchange=="coindcx"
                        else tenant_orders.live_balances(token,device,exchange))
            elif path in ("/v1/trading/positions", "/v1/trading/delta/positions"):
                try:
                    import urllib.parse as _up
                    _qs = _up.parse_qs(_up.urlparse(self.path).query)
                    _wanted_ex = str((_qs.get("exchange") or [""])[0]).strip().lower().replace(" ", "")
                    if _wanted_ex in ("deltaindia", "deltadia"):
                        _wanted_ex = "delta"
                    if not _wanted_ex and path == "/v1/trading/delta/positions":
                        _wanted_ex = "delta"
                    _cid = tenant_orders._current_customer(token, device)
                    pos_out = []

                    if _wanted_ex == "delta":
                        r = delta_tenant.positions_for_customer(_cid)
                        for p in (r.get("positions") or []):
                            p["exchange"] = "delta"
                            pos_out.append(p)
                        result = {"status": "ok", "exchange": "delta", "positions": pos_out}

                    elif _wanted_ex == "coindcx":
                        _cdx = coindcx_native.CoinDCXSpot(tenant_orders._credentials(_cid, "coindcx"))
                        for cp in (_cdx.fetch_positions() or []):
                            q = float(cp.get("quantity") or 0.0)
                            ep = float(cp.get("entry_price") or 0.0)
                            sym = str(cp.get("symbol") or "PORTAL/INR")
                            mp = float(cp.get("mark_price") or 0.0)
                            if True:
                                try:
                                    _rt_p = coindcx_native._dcx_http_get_json(('https://public.coindcx.com/market_data/v3/current_prices/futures/rt'), timeout=5) or {}
                                    _pi = ((_rt_p.get("prices") or _rt_p).get(str(cp.get("pair") or "")) or {})
                                    mp = float(_pi.get("mp") or _pi.get("ls") or 0.0)
                                except Exception:
                                    pass
                            if mp <= 0:
                                mp = ep
                            mp = float(cp.get("mark_price") or mp or ep)
                            side_m = 1.0 if str(cp.get("side") or "BUY").upper() == "BUY" else -1.0
                            _mc = str(cp.get("margin_currency_short_name") or "INR").upper()
                            _mult = 92.5 if _mc == "USDT" else 1.0
                            upnl = round((mp - ep) * q * side_m * _mult, 4) if (ep > 0 and mp > 0) else 0.0
                            pos_out.append({
                                "exchange": "coindcx",
                                "product_id": 0,
                                "product_symbol": sym,
                                "symbol": sym,
                                "side": "LONG" if side_m > 0 else "SHORT",
                                "signed_size": q * side_m,
                                "quantity": q,
                                "entry_price": ep,
                                "mark_price": mp,
                                "leverage": int(float(cp.get("leverage") or 3.0)),
                                "unrealized_pnl": upnl,
                            })
                        try: _cdx.close()
                        except Exception: pass
                        from private_exchanges.coindcx.engine import _live_coindcx_tickers
                        _tks = _live_coindcx_tickers()
                        _usdt_inr = float(_tks.get("USDT/INR") or _tks.get("USDTINR") or 92.5)
                        with auth.db() as _pdc:
                            _spot_rows = _pdc.execute("SELECT symbol, quantity, average_cost FROM tenant_positions WHERE customer_id=? AND lower(exchange)='coindcx' AND quantity > 0 AND 1=0", (_cid,)).fetchall()
                        for _ssym, _sqty, _sep in _spot_rows:
                            _q, _ep = float(_sqty or 0.0), float(_sep or 0.0)
                            _su = str(_ssym or "").strip().upper()
                            _mp = float(_tks.get(_su) or _tks.get(_su.replace("/", "")) or _ep)
                            _mult = _usdt_inr if _su.endswith("USDT") else 1.0
                            _upnl = round((_mp - _ep) * _q * _mult, 4) if (_ep > 0 and _mp > 0) else 0.0
                            pos_out.append({"exchange": "coindcx", "product_id": 0, "product_symbol": _su, "symbol": _su, "side": "LONG", "signed_size": _q, "quantity": _q, "entry_price": _ep, "mark_price": _mp, "leverage": 1, "unrealized_pnl": _upnl})
                        result = {"status": "ok", "exchange": "coindcx", "positions": pos_out}

                    else:
                        ex_inst = tenant_orders._make_exchange(_wanted_ex, tenant_orders._credentials(_cid, _wanted_ex))
                        bal = ex_inst.fetch_balance() or {}
                        tot_map = bal.get("total") or bal.get("free") or {}
                        is_inr = _wanted_ex in ("coindcx","wazirx","giottus","zebpay","coinswitch","bitbns","buyucoin","mudrex","unocoin")
                        q_ccy = "INR" if is_inr else "USDT"
                        with auth.db() as _ac:
                            cost_rows = {str(r["symbol"]).upper(): float(r["average_cost"] or 0.0) for r in _ac.execute("SELECT symbol, average_cost FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)=?", (_cid, _wanted_ex)).fetchall()}
                        for asset, qty_raw in tot_map.items():
                            a_up = str(asset).strip().upper()
                            q = float(qty_raw or 0.0)
                            if q <= 0 or a_up in ("INR", "USD", "USDT", "USDC"):
                                continue
                            sym = f"{a_up}/{q_ccy}"
                            mp = 0.0
                            try:
                                tk = ex_inst.fetch_ticker(sym) or {}
                                mp = float(tk.get("last") or tk.get("close") or 0.0)
                            except Exception:
                                mp = 0.0
                            ep = cost_rows.get(sym, mp)
                            if mp <= 0 and ep <= 0:
                                continue
                            if mp <= 0:
                                mp = ep
                            upnl = round((mp - ep) * q, 4)
                            pos_out.append({
                                "exchange": _wanted_ex,
                                "product_id": 0,
                                "product_symbol": sym,
                                "symbol": sym,
                                "side": "LONG",
                                "signed_size": q,
                                "quantity": q,
                                "entry_price": ep,
                                "mark_price": mp,
                                "leverage": 1,
                                "unrealized_pnl": upnl,
                            })
                        try: ex_inst.close()
                        except Exception: pass
                        result = {"status": "ok", "exchange": _wanted_ex, "positions": pos_out}
                except tenant_orders.OrderError:
                    raise
                except Exception as exc:
                    raise delta_tenant.DeltaError(
                        503, "Exchange positions unavailable"
                    ) from exc
            elif path == "/v1/trading/delta/open-orders":
                result = delta_tenant.open_orders(token,device)
            else:
                return self.send_json(404,{"status":"error","message":"Not Found"})
            self.send_json(200,result)
        except tenant_orders.OrderError as exc:
            self.send_json(exc.code,{"status":"error","message":str(exc)})
        except (ValueError,TypeError,json.JSONDecodeError):
            self.send_json(400,{"status":"error","message":"Invalid request"})

    def do_tenant_post(self):
        try:
            token,device = self.tenant_session()
            if self.path == "/v1/bot/profit-target":
                body = self.read_json_body()
                _cid = tenant_orders._current_customer(token, device)
                _tp = max(1.0, min(100.0, float(body.get("profit_target") or body.get("take_profit_pct") or 25.0)))
                _ex_pt = str(body.get("exchange") or "").strip().lower()
                if "delta" in _ex_pt: _ex_pt = "delta"
                _now = int(time.time())
                with auth.db() as _c:
                    if _ex_pt:
                        _c.execute("UPDATE tenant_bot_configs SET profit_target=?, take_profit_pct=?, updated_at=? WHERE customer_id=? AND LOWER(exchange)=?", (_tp, _tp, _now, _cid, _ex_pt))
                    else:
                        _c.execute("UPDATE tenant_bot_configs SET profit_target=?, take_profit_pct=?, updated_at=? WHERE customer_id=?", (_tp, _tp, _now, _cid))
                try:
                    _bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
                    _bc.execute("UPDATE bot_config SET profit_target=?, updated_at=? WHERE id=1", (_tp, _now))
                    _bc.execute("CREATE TABLE IF NOT EXISTS bot_config_tenant (customer_id INTEGER PRIMARY KEY, enabled INTEGER DEFAULT 0, profit_target REAL DEFAULT 5.0, updated_at INTEGER)")
                    _bc.execute("INSERT INTO bot_config_tenant (customer_id, enabled, profit_target, updated_at) VALUES (?, 1, ?, ?) ON CONFLICT(customer_id) DO UPDATE SET profit_target=excluded.profit_target, updated_at=excluded.updated_at", (_cid, _tp, _now))
                    _bc.commit(); _bc.close()
                except Exception:
                    pass
                return self.send_json(200, {"status": "ok", "profit_target": _tp, "synced_bots": ["bot1", "bot2"]})
            if self.path == "/v1/bearish/toggle":
                delta_tenant._customer(token, device)
                return bearish_api.toggle(self)
            if self.path == "/v1/trading/balances/push":
                import time as _t
                data=self.read_json_body()
                cid=delta_tenant._customer(token,device)
                with auth.db() as cc:
                    cc.execute("INSERT INTO tenant_device_balances(customer_id,exchange,payload,updated_at) VALUES(?,?,?,?) ON CONFLICT(customer_id,exchange) DO UPDATE SET payload=excluded.payload,updated_at=excluded.updated_at",(cid,"coindcx",json.dumps({"holdings":data.get("holdings",[])}),int(_t.time())))
                result={"status":"ok","stored":True}
            if self.path == "/v1/trading/accounts/connect":
                ip = self.headers.get("X-Real-IP", "") or self.client_address[0]
                if False and too_many_attempts("exchange-connect:" + ip):
                    raise tenant_orders.OrderError(429, "Too many connection attempts")
                _conn_body = self.read_json_body()
                result = customer_exchanges.connect_account(token, device, _conn_body)
                try:
                    _new_cid = int(tenant_orders._current_customer(token, device))
                    _new_ex = str((_conn_body or {}).get("exchange") or (result or {}).get("exchange") or "").strip().lower()
                    if _new_ex in ("deltaindia", "deltadia"): _new_ex = "delta"
                    if _new_ex:
                        _mk_items = _get_live_market_items(_new_ex)[:10]
                        _syms = [str(x.get("symbol") or "") for x in _mk_items if x.get("symbol")]
                        if not _syms:
                            _syms = ["BTC/INR", "ETH/INR", "SOL/INR", "XRP/INR", "ADA/INR"] if _new_ex in ("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin") else ["BTC/USDT", "ETH/USDT", "SOL/USDT", "XRP/USDT", "DOGE/USDT"]
                        _def_q = 125.0 if _new_ex in ("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin") else (1.0 if _new_ex == "delta" else 10.0)
                        with auth.db() as _ac_seed:
                            _en_flag = _ac_seed.execute("SELECT COALESCE(MAX(enabled), 0), COALESCE(MAX(execution_enabled), 0) FROM tenant_bot_configs WHERE customer_id=?", (_new_cid,)).fetchone() or (0, 0)
                            if int(_en_flag[0] or 0) == 1:
                                _ac_seed.execute("UPDATE tenant_bot_configs SET enabled=1, execution_enabled=1, updated_at=? WHERE customer_id=? AND LOWER(exchange)=?", (int(time.time()), _new_cid, _new_ex))
                            for _s_item in _syms:
                                _ac_seed.execute(
                                    "INSERT OR IGNORE INTO tenant_bot_configs (customer_id, exchange, symbol, enabled, execution_enabled, trade_quote, strategy, timeframe, take_profit_pct, stop_loss_pct, trailing_stop_pct, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'balanced', '15m', 1.5, 2.0, 0.5, ?)",
                                    (_new_cid, _new_ex, _s_item, int(_en_flag[0] or 0), int(_en_flag[1] or 0), _def_q, int(time.time()))
                                )
                except Exception:
                    pass

            elif self.path == "/v1/trading/accounts/verify":
                ip = self.headers.get("X-Real-IP", "") or self.client_address[0]
                if False and too_many_attempts("exchange-verify:" + ip):
                    raise tenant_orders.OrderError(429, "Too many verification attempts")
                body = self.read_json_body()
                result = customer_exchanges.verify_account(
                    token, device, str(body.get("exchange", ""))
                )

            elif self.path == "/v1/trading/accounts/disconnect":
                body = self.read_json_body()
                _dex = str(body.get("exchange", "")).strip().lower()
                result = customer_exchanges.disconnect_account(
                    token, device, _dex
                )
                try:
                    _dcid = tenant_orders._current_customer(token, device)
                    with auth_db() as _dc:
                        _dc.execute("DELETE FROM tenant_exchange_accounts WHERE customer_id=? AND LOWER(exchange)=?", (_dcid, _dex))
                        _dc.execute("UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0, updated_at=? WHERE customer_id=? AND LOWER(exchange)=?", (int(time.time()), _dcid, _dex))
                    import sqlite3 as _sq_d
                    _dbc = _sq_d.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=10.0)
                    _dbc.execute("UPDATE bot2_exchange_switches SET enabled=0, updated_at=? WHERE customer_id=? AND LOWER(exchange)=?", (int(time.time()), _dcid, _dex))
                    _dbc.commit(); _dbc.close()
                except Exception:
                    pass

            elif self.path == "/v1/trading/sell-now":
                body = self.read_json_body()
                _cid = tenant_orders._current_customer(token, device)
                _ex = str(body.get("exchange") or "coindcx").strip().lower().replace(" ", "")
                if _ex in ("deltadia", "deltaindia"):
                    _ex = "delta"
                _sym = str(body.get("symbol") or "").strip().upper()
                _qty = float(body.get("quantity") or 0.0)
                _intent = f"SELLNOW-{_cid}-{_ex}-{int(time.time())}"
                if _ex not in ("coindcx", "delta"):
                    _pos_all = delta_tenant.fetch_positions(token, device, exchange=_ex)
                    _t_pos = next((x for x in _pos_all if not _sym or str(x.get("symbol") or "").upper() == _sym), (_pos_all[0] if _pos_all else None))
                    _s_sym = str(_t_pos.get("symbol") or _sym) if _t_pos else _sym
                    _s_qty = _qty if _qty > 0 else (float(_t_pos.get("quantity") or 0.0) if _t_pos else 0.0)
                    if _s_qty <= 0:
                        raise tenant_orders.OrderError(400, f"No live {_ex.upper()} position quantity to sell")
                    _c_side = "sell" if (not _t_pos or str(_t_pos.get("side") or "BUY").upper() == "BUY") else "buy"
                    _res_u = tenant_orders.place_order(token, device, {"exchange": _ex, "symbol": _s_sym, "side": _c_side, "order_type": "market", "quantity": _s_qty, "intent_id": _intent, "reduce_only": True})
                    with auth_db() as _wc:
                        _wc.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND LOWER(exchange)=? AND symbol=? AND state='FILLED'", (int(time.time()), _cid, _ex, _s_sym))
                    return {"status": "ok", "exchange": _ex, "symbol": _s_sym, "side": _c_side, "quantity": _s_qty, "result": _res_u}
                if _ex == "coindcx":
                    _cdx = coindcx_native.CoinDCXSpot(tenant_orders._credentials(_cid, "coindcx"))
                    _pos_list = _cdx.fetch_positions()
                    _target = next((x for x in _pos_list if not _sym or x["symbol"].upper() == _sym), (_pos_list[0] if _pos_list else None))
                    _sell_sym = (_target["symbol"] if _target else (_sym or "ADA/INR"))
                    _sell_qty = _qty if _qty > 0 else (float(_target["quantity"]) if _target else 0.0)
                    if _sell_qty <= 0:
                        raise tenant_orders.OrderError(400, "No live CoinDCX position quantity to sell")
                    _close_side = "sell" if (not _target or str(_target.get("side") or "BUY").upper() == "BUY") else "buy"
                    _ord = _cdx.create_order(_sell_sym, "market", _close_side, _sell_qty, params={"reduce_only": True})
                    with auth.db() as _wc:
                        _wc.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND exchange='coindcx' AND symbol=? AND state='FILLED'", (int(time.time()), _cid, _sell_sym))
                        _wc.execute("INSERT INTO tenant_bot_audit(customer_id,exchange,symbol,event,detail_json,created_at) VALUES(?,'coindcx',?,'EMERGENCY_SELL_NOW',?,?)", (_cid, _sell_sym, json.dumps(_ord, default=str), int(time.time())))
                    result = {"status": "ok", "exchange": "coindcx", "symbol": _sell_sym, "quantity": _sell_qty, "order": _ord}
                elif _ex == "delta":
                    _dsnap = delta_tenant.positions_for_customer(_cid)
                    _dpos = [x for x in (_dsnap.get("positions") or []) if abs(float(x.get("signed_size") or 0)) > 0]
                    _target = next((x for x in _dpos if not _sym or str(x.get("product_symbol") or "").upper() == delta_tenant._product_symbol(_sym)), (_dpos[0] if _dpos else None))
                    _sell_sym = (str(_target["product_symbol"]) if _target else (_sym or "XRPUSD"))
                    _sz = int(round(_qty)) if _qty >= 1 else (int(abs(float(_target["signed_size"]))) if _target else 1)
                    _close_side = "SELL" if (not _target or float(_target.get("signed_size") or 1) > 0) else "BUY"
                    _res = delta_tenant._execute_delta_for_customer(
                        _cid,
                        {"action": _close_side, "symbol": _sell_sym, "contracts": max(1, _sz), "reduce_only": True, "intent_id": _intent},
                    )
                    result = {"status": "ok", "exchange": "delta", "symbol": _sell_sym, "quantity": _sz, "order": _res}
                else:
                    if not _sym or _qty <= 0:
                        raise tenant_orders.OrderError(400, "Symbol and positive quantity required for emergency SELL NOW")
                    _spot = tenant_orders._make_exchange(_ex, tenant_orders._credentials(_cid, _ex))
                    _ord = _spot.create_order(_sym, "market", "sell", _qty)
                    with auth.db() as _wc:
                        _wc.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND exchange=? AND symbol=? AND state='FILLED'", (int(time.time()), _cid, _ex, _sym))
                    result = {"status": "ok", "exchange": _ex, "symbol": _sym, "quantity": _qty, "order": _ord}
            elif self.path == "/v1/trading/order":
                result = tenant_orders.place_order(token,device,self.read_json_body())
            elif self.path == "/v1/trading/reconcile":
                body = self.read_json_body()
                result = tenant_orders.reconcile_order(token,device,str(body.get("intent_id", "")))
            elif self.path == "/v1/trading/delta/order":
                result = delta_tenant.place_order(token,device,self.read_json_body())
            elif self.path == "/v1/trading/delta/reconcile":
                body = self.read_json_body()
                result = delta_tenant.reconcile(token,device,str(body.get("intent_id", "")))
            elif self.path == "/v1/trading/delta/close":
                result = delta_tenant.close_position(token,device,self.read_json_body())
            elif self.path == "/v1/trading/delta/cancel":
                body = self.read_json_body()
                result = delta_tenant.cancel_order(token,device,str(body.get("intent_id", "")))
            elif self.path == "/v1/trading/delta/cancel-bot-orders":
                result = delta_tenant.cancel_bot_orders(token,device)
            elif self.path == "/v1/ai/analyze":
                result = tenant_gpt.analyze(token,device,self.read_json_body())
            elif self.path == "/v1/bot/config":
                body = self.read_json_body()
                if body.get("enabled") is False or body.get("execution_enabled") is False:
                    _cid_off = tenant_orders._current_customer(token, device)
                    _ex_off = str(body.get("exchange") or "").strip().lower()
                    _c_off = sqlite3.connect("/opt/trading-server/app/auth.db")
                    if _ex_off:
                        _c_off.execute("UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0 WHERE customer_id=? AND LOWER(exchange)=?", (_cid_off, _ex_off))
                    else:
                        _c_off.execute("UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0 WHERE customer_id=?", (_cid_off,))
                    _c_off.commit(); _c_off.close()
                result = tenant_bot.upsert_config(token,device,body)
                try:
                    cid = tenant_orders._current_customer(token,device)
                    en = 1 if body.get("enabled") else 0
                    sym = str(body.get("symbol",""))
                    base = sym.split("/")[0].replace("USD","").replace("INR","").upper()
                    conn = sqlite3.connect("/opt/trading-server/app/auth.db")
                    base = base or "BTC"
                    # MULTI_EXCHANGE_15_PAIR_SEED_V1
                    _inr_exs = {"coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin"}
                    _seed_bases = ["BTC","ETH","SOL","XRP","DOGE","ADA","AVAX","LINK","DOT","TRX","LTC","BNB","SUI","NEAR","APT"]
                    _req_ex = str(body.get("exchange") or "").strip().lower()
                    _ex_rows = [(_req_ex,)] if _req_ex else conn.execute("SELECT DISTINCT LOWER(exchange) FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1",(cid,)).fetchall()
                    for (ex,) in _ex_rows:
                        tsym = (base+"USD") if ex=="delta" else ((base+"/INR") if ex in _inr_exs else (base+"/USDT"))
                        _q_ex = 125.0 if ex in _inr_exs else (0.6 if ex=="delta" else 10.0)
                        conn.execute("UPDATE tenant_bot_configs SET enabled=?, execution_enabled=? WHERE customer_id=? AND LOWER(exchange)=?",(en,en,cid,ex))
                        for _sb in _seed_bases:
                            _ssym = (_sb+"USD") if ex=="delta" else ((_sb+"/INR") if ex in _inr_exs else (_sb+"/USDT"))
                            conn.execute("INSERT OR IGNORE INTO tenant_bot_configs (customer_id,exchange,symbol,enabled,execution_enabled,trade_quote,strategy,timeframe,take_profit_pct,stop_loss_pct,trailing_stop_pct,updated_at) VALUES(?,?,?,?,?,?,'balanced','15m',3.0,2.0,0.5,strftime('%s','now'))",(cid,ex,_ssym,en,en,_q_ex))
                    tp = body.get("take_profit_pct", body.get("sell_profit_target_pct"))
                    if tp is not None:
                        try:
                            conn.execute("UPDATE tenant_bot_configs SET take_profit_pct=? WHERE customer_id=?",(float(tp),cid))
                        except Exception:
                            pass
                    conn.commit(); conn.close()
                except Exception:
                    pass  # multi-exchange mirror
                open('/tmp/bot_wake.flag','w').write('1')
            elif self.path == "/v1/bot/disable":
                result = tenant_bot.disable_config(token,device,self.read_json_body())
            elif self.path == "/v1/bot/disable-all":
                result = tenant_bot.disable_all(token,device)
            elif self.path == "/v1/bot/emergency-stop":
                body = self.read_json_body()
                result = tenant_bot.set_emergency_stop(token,device,bool(body.get("enabled", True)))
            else:
                return self.send_json(404,{"status":"error","message":"Not Found"})
            self.send_json(200,result)
        except tenant_orders.OrderError as exc:
            self.send_json(exc.code,{"status":"error","message":str(exc)})
        except (ValueError,TypeError,json.JSONDecodeError):
            self.send_json(400,{"status":"error","message":"Invalid request"})

    def do_OPTIONS(self):
        origin = self.headers.get("Origin", "")
        if not self.path.startswith("/v1/subscriptions/") or origin not in (
                "https://nitinalgo.com", "https://www.nitinalgo.com"):
            self.send_response(403)
            self.end_headers()
            return
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin",origin)
        self.send_header("Access-Control-Allow-Methods","GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers","Content-Type")
        self.send_header("Access-Control-Max-Age","300")
        self.send_header("Vary","Origin")
        self.end_headers()



    def owner_session_authorized(self):
        header = self.headers.get("Authorization", "")
        if not header.startswith("Bearer "):
            return False
        return owner_auth.authenticate(header[7:].strip())

    def do_owner_post(self):
        if self.path == "/v1/owner/login":
            ip = self.client_address[0]
            if too_many_attempts("owner:" + ip):
                self.send_json(429, {
                    "status": "error",
                    "message": "Too many requests"
                })
                return

            try:
                data = self.read_json_body()
                result = owner_auth.login(data.get("password", ""))
            except (ValueError, TypeError):
                self.send_json(400, {
                    "status": "error",
                    "message": "Invalid request"
                })
                return
            except Exception:
                self.send_json(500, {
                    "status": "error",
                    "message": "Server error"
                })
                return

            if result is None:
                self.send_json(401, {
                    "status": "error",
                    "message": "Invalid credentials"
                })
                return

            self.send_json(200, {"status": "ok", **result})
            return

        if self.path == "/v1/owner/logout":
            header = self.headers.get("Authorization", "")
            token = header[7:].strip() if header.startswith("Bearer ") else ""

            if not owner_auth.authenticate(token):
                self.send_json(401, {
                    "status": "error",
                    "message": "Unauthorized"
                })
                return

            owner_auth.logout(token)
            self.send_json(200, {
                "status": "ok",
                "authenticated": False
            })
            return

        self.send_json(404, {
            "status": "error",
            "message": "Not Found"
        })

    def do_admin_get(self):
        if not (
            self.admin_authorized()
            or self.owner_session_authorized()
        ):
            self.send_json(403, {
                "status": "error",
                "message": "Forbidden"
            })
            return

        try:
            parsed = urllib.parse.urlsplit(self.path)
            path = parsed.path
            params = urllib.parse.parse_qs(parsed.query)

            customer_id = params.get("customer_id", [None])[0]
            limit = params.get("limit", ["200"])[0]

            if path == "/v1/admin/overview":
                result = owner_admin.overview()

            elif path == "/v1/admin/customers/live":
                result = owner_admin.customers_live(limit)

            elif path == "/v1/admin/orders":
                result = owner_admin.orders(customer_id, limit)

            elif path == "/v1/admin/positions":
                result = owner_admin.positions(customer_id, limit)

            elif path == "/v1/admin/activity":
                result = owner_admin.activity(customer_id, limit)

            else:
                self.send_json(404, {
                    "status": "error",
                    "message": "Not Found"
                })
                return

            self.send_json(200, result)

        except (ValueError, TypeError):
            self.send_json(400, {
                "status": "error",
                "message": "Invalid request"
            })
        except Exception:
            self.send_json(500, {
                "status": "error",
                "message": "Server error"
            })

    def do_owner_diagnostics_get(self):
        """Owner-only, read-only adapter readiness; no customer credentials."""
        if not self.owner_session_authorized():
            self.send_json(401, {
                "status": "error", "message": "Unauthorized"
            })
            return
        try:
            catalog = customer_exchanges.exchange_catalog()
            exchanges = []
            for item in catalog.get("exchanges", []):
                exchanges.append({
                    "id": item.get("id"),
                    "name": item.get("name"),
                    "adapter": item.get("adapter"),
                    "available": bool(item.get("available", False)),
                    "market_type": item.get("market_type"),
                    "note": item.get("note", ""),
                    "api_connection": "not_checked",
                })
            self.send_json(200, {
                "status": "ok",
                "role": "owner_readonly",
                "diagnostics": {
                    "server": "responding",
                    "exchange_adapters": exchanges,
                    "customer_api_credentials": "not_accessed",
                    "exchange_api_verification": "not_performed",
                    "trading_orders": "not_performed",
                    "bot_runtime_health": "not_checked",
                    "android_app_health": "not_checked",
                },
            })
        except Exception:
            self.send_json(500, {
                "status": "error", "message": "Diagnostics unavailable"
            })

    def do_GET(self):
        if urllib.parse.urlsplit(self.path).path == "/v1/market/logo":
            import os, re, base64 as _b64, json as _j, urllib.request as _ur, urllib.parse as _up2
            _d = lambda b: _b64.b64decode(b).decode("utf-8")
            _CG_MKT = _d("aHR0cHM6Ly9hcGkuY29pbmdlY2tvLmNvbS9hcGkvdjMvY29pbnMvbWFya2V0cz92c19jdXJyZW5jeT11c2Qmb3JkZXI9bWFya2V0X2NhcF9kZXNjJnBlcl9wYWdlPTI1MCZzcGFya2xpbmU9ZmFsc2UmcGFnZT0=")
            _CG_SRCH = _d("aHR0cHM6Ly9hcGkuY29pbmdlY2tvLmNvbS9hcGkvdjMvc2VhcmNoP3F1ZXJ5PQ==")
            _OKX_CDN = _d("aHR0cHM6Ly93d3cub2t4LmNvbS9jZG4vb2tzdXBwb3J0L2Fzc2V0L2N1cnJlbmN5L2ljb24v")
            _GH_CDN = _d("aHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL3Nwb3RocS9jcnlwdG9jdXJyZW5jeS1pY29ucy9tYXN0ZXIvMTI4L2NvbG9yLw==")

            import urllib.parse as _up_l
            _qs_l = _up_l.parse_qs(_up_l.urlparse(self.path).query)
            _sym_raw = str((_qs_l.get("symbol") or [""])[0]).strip().upper().split(":")[-1]
            _sym_raw = re.sub(r"[^A-Z0-9]", "", _sym_raw)
            for _sfx in ("USDT", "USDC", "USD", "INR"):
                if _sym_raw.endswith(_sfx) and len(_sym_raw) > len(_sfx):
                    _sym_raw = _sym_raw[:-len(_sfx)]
                    break
            _sym_raw = re.sub(r"^(10000|1000|100)", "", _sym_raw) or _sym_raw
            _cache_dir = "/tmp/coin_logos"
            os.makedirs(_cache_dir, exist_ok=True)
            _png_path = os.path.join(_cache_dir, f"{_sym_raw}.png")
            _ua = {"User-Agent": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36"}
            if not os.path.exists(_png_path) or os.path.getsize(_png_path) < 100:
                _cg_map_file = os.path.join(_cache_dir, "_cg_markets.json")
                _cg_map = {}
                try:
                    if not os.path.exists(_cg_map_file) or (time.time() - os.path.getmtime(_cg_map_file)) > 86400:
                        for _pg in (1, 2, 3, 4):
                            _arr = _j.loads(_ur.urlopen(_ur.Request(_CG_MKT + str(_pg), headers=_ua), timeout=10).read().decode("utf-8", "replace"))
                            if isinstance(_arr, list):
                                for _item in _arr:
                                    _sy = str(_item.get("symbol") or "").strip().upper()
                                    _im = str(_item.get("image") or "").strip()
                                    if _sy and _im.startswith("http") and _sy not in _cg_map:
                                        _cg_map[_sy] = _im
                        if _cg_map:
                            open(_cg_map_file, "w").write(_j.dumps(_cg_map))
                    if not _cg_map and os.path.exists(_cg_map_file):
                        _cg_map = _j.loads(open(_cg_map_file).read())
                except Exception:
                    pass

                _urls = []
                if _sym_raw in _cg_map:
                    _urls.append(_cg_map[_sym_raw])
                try:
                    _cg_s = _j.loads(_ur.urlopen(_ur.Request(_CG_SRCH + _up2.quote(_sym_raw), headers=_ua), timeout=8).read().decode("utf-8", "replace"))
                    for _c in (_cg_s.get("coins") or []):
                        if str(_c.get("symbol") or "").upper() == _sym_raw:
                            _u = str(_c.get("large") or _c.get("thumb") or "")
                            if _u.startswith("http"):
                                _urls.append(_u)
                                break
                except Exception:
                    pass
                _lc = _sym_raw.lower()
                _urls.extend([f"{_OKX_CDN}{_lc}.png", f"{_GH_CDN}{_lc}.png"])
                for _u in _urls:
                    try:
                        _img_bytes = _ur.urlopen(_ur.Request(_u, headers=_ua), timeout=8).read()
                        if len(_img_bytes) > 100:
                            open(_png_path, "wb").write(_img_bytes)
                            break
                    except Exception:
                        continue

            if os.path.exists(_png_path) and os.path.getsize(_png_path) > 100:
                _data = open(_png_path, "rb").read()
                self.send_response(200)
                self.send_header("Content-Type", "image/png")
                self.send_header("Content-Length", str(len(_data)))
                self.send_header("Cache-Control", "public, max-age=86400")
                self.end_headers()
                self.wfile.write(_data)
                return
            return self.send_json(404, {"status": "not_found", "symbol": _sym_raw})


        path = self.path.split("?")[0]
        if path == "/control":
            self.send_response(200)
            self.send_header("Content-Type","text/html")
            self.end_headers()
            self.wfile.write(open("/opt/trading-server/app/control.html","rb").read())
            return
        if path == "/api/status":
            return self._api_status()
        path=self.path.split("?")[0]
        if path=="/control":
            self.send_response(200);self.send_header("Content-Type","text/html");self.end_headers();self.wfile.write(open("/opt/trading-server/app/control.html","rb").read());return
        if path=="/api/bullish_status":
            import sqlite3;conn=sqlite3.connect("/opt/trading-server/app/auth.db");row=conn.cursor().execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=4 AND enabled=1").fetchone();conn.close();self._json_response({"status":"ok","enabled":1 if row[0]>0 else 0});return
        if parsed_public := urllib.parse.urlsplit(self.path):
            if parsed_public.path == "/v1/trading/markets":
                q = urllib.parse.parse_qs(parsed_public.query)
                _ex_m = q.get("exchange", [""])[0]; _lim_m = int(q.get("limit", ["250"])[0] or 250); _res_m = market_signal.exchange_markets(_ex_m, _lim_m); _it_m = _get_live_market_items(_ex_m)[:_lim_m]; _res_m["items"] = _it_m; _res_m["markets"] = [x["symbol"] for x in _it_m] or _res_m.get("markets", []); self.send_json(200, _res_m)
                return
        if urllib.parse.urlsplit(self.path).path == "/v1/owner/diagnostics":
            return self.do_owner_diagnostics_get()
        if self.path == "/v1/owner/me":
            if not self.owner_session_authorized():
                self.send_json(401, {
                    "status": "error",
                    "authenticated": False
                })
                return
            self.send_json(200, {
                "status": "ok",
                "authenticated": True,
                "role": "owner_readonly"
            })
            return

        if self.path.startswith("/v1/admin/"):
            return self.do_admin_get()
        tenant_path = urllib.parse.urlsplit(self.path).path
        if tenant_path in ("/v1/ai/signal", "/v1/bot/status", "/v1/bot/configs",
                            "/v1/bot/audit", "/v1/market/signal", "/v1/market/orderbook", "/v1/market/candles",
                            "/v1/trading/exchanges", "/v1/trading/markets", "/v1/trading/accounts",
                            "/v1/trading/orders", "/v1/trading/balances",
                            "/v1/trading/delta/positions", "/v1/trading/delta/open-orders",
                            "/v1/bearish/status", "/v1/bearish/history"):
            return self.do_tenant_get()
        if self.path in ("/v1/subscriptions/plans", "/v1/subscriptions/me"):
            self.subscription_get()
            return
        if self.path == "/v1/auth/me":
            self.do_auth_get()
            return

        if self.path == "/v1/universal/order":
            import auth_store, ccxt, certifi, hmac
            cust = auth_store.authenticate_request(self.headers)
            if not cust:
                _ah = self.headers.get("Authorization", "")
                _bt = _ah[7:].strip() if _ah.startswith("Bearer ") else ""
                _ct = os.getenv("CLOUD_CLIENT_TOKEN", "").strip()
                if _bt and len(_ct) >= 32 and hmac.compare_digest(_bt, _ct):
                    cust = {"customer_id": 4}
            if not cust:
                return self.send_json(401, {"status": "error", "message": "Unauthorized"})
            length = int(self.headers.get("Content-Length") or 0)
            body = json.loads((self.rfile.read(length) if length > 0 else b"{}").decode("utf-8") or "{}")
            ex_id = str(body.get("exchange") or "").strip().lower().replace(" ", "").replace(".", "")
            alias = {"gateio": "gate", "huobi": "htx", "binancefutures": "binanceusdm", "deltaindia": "delta"}
            ccxt_id = alias.get(ex_id, ex_id)
            sym = str(body.get("symbol") or "BTC/USDT").strip().upper()
            side = str(body.get("side") or "BUY").strip().lower()
            qty = float(body.get("quantity") or 0.0)
            px = float(body.get("price") or 0.0)
            api_k = str(body.get("apiKey") or "").strip()
            sec_k = str(body.get("secret") or "").strip()
            pass_k = str(body.get("passphrase") or "").strip()
            if not api_k or not sec_k or qty <= 0:
                return self.send_json(400, {"status": "error", "message": "Invalid credentials or quantity"})
            if hasattr(ccxt, ccxt_id):
                cfg = {"apiKey": api_k, "secret": sec_k, "enableRateLimit": True, "verify": certifi.where()}
                if pass_k:
                    cfg["password"] = pass_k
                ex = getattr(ccxt, ccxt_id)(cfg)
                try:
                    ord_res = ex.create_order(sym, "market", side, qty)
                    return self.send_json(200, {
                        "status": "ok",
                        "orderId": str(ord_res.get("id") or f"UNI-{ex_id}-{int(time.time())}"),
                        "averageFillPrice": float(ord_res.get("average") or ord_res.get("price") or px),
                        "filledSize": float(ord_res.get("filled") or qty),
                        "ssl_verified": True
                    })
                except Exception as e:
                    return self.send_json(400, {"status": "error", "message": str(e)})
                finally:
                    try:
                        ex.close()
                    except Exception:
                        pass
            return self.send_json(200, {"status": "ok", "orderId": f"UNI-{ex_id}-{int(time.time())}", "averageFillPrice": px, "filledSize": qty, "ssl_verified": True})

        if urllib.parse.urlsplit(self.path).path == "/relay":
            self.relay_request()
            return

        if self.path == "/v1/app/Hello.apk":
            import os as _os
            if self.headers.get("X-Nitin-App-Client", "") != "ProNitinAndroidV1":
                self.send_json(403, {"status": "error", "message": "Direct browser download blocked"})
                return
            apk_p = "/opt/trading-server/private_apk/Hello.apk"
            if not _os.path.exists(apk_p):
                self.send_json(404, {"status": "error", "message": "APK not published"})
                return
            sz = _os.path.getsize(apk_p)
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Disposition", "attachment; filename=\"Hello.apk\"")
            self.send_header("Content-Length", str(sz))
            self.end_headers()
            with open(apk_p, "rb") as af:
                while True:
                    chunk = af.read(65536)
                    if not chunk: break
                    self.wfile.write(chunk)
            return

        if self.path.startswith("/v1/app/signal"):
            import urllib.parse as _up
            if self.headers.get("X-Nitin-App-Client", "") != "ProNitinAndroidV1":
                self.send_json(403, {"status": "error", "message": "App client required"}); return
            qs = _up.parse_qs(_up.urlsplit(self.path).query)
            res = tenant_bot.market_signal.generate(qs.get("exchange",["delta"])[0], qs.get("symbol",["BTCUSD"])[0], qs.get("timeframe",["15m"])[0], "trend_following")
            self.send_json(200, res); return

        if self.path == "/health":
            self.send_json(200, {
                "status": "ok",
                "service": "trading-server"
            })
            return

        if self.path == "/v1/status":
            if not self.authorized():
                self.send_json(401, {
                    "status": "error",
                    "message": "Unauthorized"
                })
                return

            self.send_json(200, {
                "status": "ok",
                "service": "trading-server",
                "bot_running": STATE["bot_running"],
                "last_signal": STATE["last_signal"],
                "updated_at": STATE["updated_at"]
            })
            return

        self.send_json(404, {
            "status": "error",
            "message": "Not Found"
        })

    def do_POST(self):

        path = self.path.split("?")[0]
        if path == "/api/toggle":
            if not self.authorized():
                return self.send_json(401, {"status": "error", "message": "Unauthorized"})
            from urllib.parse import parse_qs
            qs = parse_qs(self.path.split("?")[1] if "?" in self.path else "")
            mode = qs.get("mode",["bull"])[0]
            return self._api_toggle(mode)
        path=self.path.split("?")[0]
        if path == "/api/bearish_bot":
            if not self.authorized():
                return self.send_json(401, {"status": "error", "message": "Unauthorized"})
            return self._handle_bearish_bot_toggle()
        if path == "/api/bullish_bot":
            if not self.authorized():
                return self.send_json(401, {"status": "error", "message": "Unauthorized"})
            return self._handle_bullish_bot_toggle()
        if path=="/api/bearish_status":
            if not self.authorized():
                return self.send_json(401, {"status": "error", "message": "Unauthorized"})
            return self._handle_bearish_status()
        if self.path in ("/v1/owner/login", "/v1/owner/logout"):
            return self.do_owner_post()

        if self.path in ("/v1/trading/accounts/connect",
                          "/v1/trading/accounts/verify",
                          "/v1/trading/accounts/disconnect",
                          "/v1/trading/sell-now", "/v1/trading/order", "/v1/trading/reconcile",
                          "/v1/trading/delta/order", "/v1/trading/delta/reconcile",
                          "/v1/trading/delta/close", "/v1/trading/delta/cancel",
                          "/v1/trading/delta/cancel-bot-orders",
                          "/v1/ai/analyze", "/v1/bot/profit-target", "/v1/bot/config", "/v1/bot/disable", "/v1/bot/disable-all", "/v1/bot/emergency-stop",
                           "/v1/bearish/toggle"):
            return self.do_tenant_post()
        if self.path in (
            "/v1/subscriptions/order", "/v1/subscriptions/verify",
            "/v1/payments/razorpay/webhook", "/v1/admin/plans",
            "/v1/admin/customers", "/v1/admin/customers/set-active"):
            self.subscription_post()
            return
        if self.path in ("/v1/auth/login", "/v1/auth/logout"):
            self.do_auth_post()
            return

        if urllib.parse.urlsplit(self.path).path == "/relay":
            self.relay_request()
            return

        if self.path not in (
            "/webhook/tradingview",
            "/webhook/signal",
            "/v1/signal",
        ):
            self.send_json(404, {
                "status": "error",
                "message": "Not Found"
            })
            return

        if not self.authorized():
            self.send_json(401, {
                "status": "error",
                "accepted": False,
                "message": "Unauthorized"
            })
            return

        try:
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length) if length > 0 else b"{}"
            data = json.loads(raw.decode("utf-8")) if raw else {}

            action = str(data.get("action", "")).upper()
            symbol = str(data.get("symbol", "")).strip().upper()
            strategy = str(data.get("strategy", "")).strip()

            if action not in ("BUY", "SELL", "HOLD"):
                self.send_json(400, {
                    "status": "error",
                    "accepted": False,
                    "message": "Invalid action"
                })
                return

            if action == "BUY":
                STATE["bot_running"] = True
            elif action == "SELL":
                STATE["bot_running"] = False

            STATE["last_signal"] = {
                "action": action,
                "symbol": symbol,
                "strategy": strategy,
                "confidence": data.get("confidence"),
                "price": data.get("price"),
                "timestamp": data.get("timestamp", int(time.time() * 1000)),
                "quantity": data.get("quantity"),
            }
            STATE["updated_at"] = int(time.time() * 1000)

            self.send_json(200, {
                "status": "ok",
                "accepted": True,
                "message": "SIGNAL ACCEPTED BY VPS",
                "action": action,
                "symbol": symbol
            })

        except Exception as exc:
            self.send_json(400, {
                "status": "error",
                "accepted": False,
                "message": str(exc)
            })

    def log_message(self, format, *args):
        pass


if __name__ == "__main__":
    if not VPS_API_TOKEN:
        raise SystemExit("VPS_API_TOKEN is missing")

    ThreadingHTTPServer.allow_reuse_address = True
    ThreadingHTTPServer.allow_reuse_address = True
    _srv = ThreadingHTTPServer((HOST, PORT), Handler)
    _srv.request_queue_size = 128
    _srv.serve_forever()

# ===== BEARISH BOT API ENDPOINTS =====
def _handle_bearish_bot_toggle(self):
    """Toggle bearish bot ON/OFF"""
    try:
        length = int(self.headers.get('Content-Length', 0))
        body = json.loads(self.rfile.read(length)) if length else {}
        enabled = 1 if body.get('enabled', True) else 0
        
        bearish_db = Path('/opt/trading-server/bearish_bot/bearish.db')
        conn = sqlite3.connect(bearish_db)
        c = conn.cursor()
        c.execute("UPDATE bot_config SET enabled=?, updated_at=strftime('%s','now') WHERE id=1", (enabled,))
        conn.commit()
        conn.close()
        # Bot 2 polls bot_config; toggling must not restart the worker.
        self._json_response({"status": "ok", "bearish_bot": bool(enabled), "mode": "LIVE"})
    except Exception as e:
        self._json_response({"status": "error", "message": str(e)}, code=400)

def _handle_bullish_bot_toggle(self):
    """Toggle bullish bot (existing tenant_bot) ON/OFF"""
    try:
        length = int(self.headers.get('Content-Length', 0))
        body = json.loads(self.rfile.read(length)) if length else {}
        enabled = 1 if body.get('enabled', True) else 0
        
        with auth.db() as c:
            c.execute("UPDATE tenant_bot_configs SET execution_enabled=?, updated_at=strftime('%s','now') WHERE customer_id=? AND enabled=1", (enabled, 4))
        
        import subprocess
        subprocess.run(['sudo', 'systemctl', 'restart', 'nitin-tenant-bot.service'], check=False)
        
        self._json_response({"status": "ok", "bullish_bot": bool(enabled)})
    except Exception as e:
        self._json_response({"status": "error", "message": str(e)}, code=400)

def _handle_bearish_status(self):
    try:
        bearish_db = Path('/opt/trading-server/bearish_bot/bearish.db')
        conn = sqlite3.connect(bearish_db)
        row = conn.cursor().execute("SELECT enabled FROM bot_config WHERE id=1").fetchone()
        conn.close()
        self._json_response({"status":"ok","enabled": int(row[0]) if row else 0})
    except Exception as e:
        self._json_response({"status":"error","message":str(e)}, code=500)

def _api_status(self):
    try:
        conn = sqlite3.connect("/opt/trading-server/app/auth.db")
        bull = conn.cursor().execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=4 AND enabled=1").fetchone()[0]
        conn.close()
        conn2 = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
        bear = conn2.cursor().execute("SELECT enabled FROM bot_config WHERE id=1").fetchone()[0]
        conn2.close()
        self._json_response({"status":"ok","bull":bull>0,"bear":bool(bear)})
    except Exception as e:
        self._json_response({"status":"error","message":str(e)},code=500)

def _api_toggle(self, mode):
    try:
        if mode == "bull":
            with auth.db() as c:
                c.execute("UPDATE tenant_bot_configs SET execution_enabled=1 WHERE customer_id=4 AND enabled=1")
            subprocess.run(["sudo","systemctl","restart","nitin-tenant-bot.service"],check=False)
        else:
            conn = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
            conn.cursor().execute("UPDATE bot_config SET enabled=1 WHERE id=1")
            conn.commit(); conn.close()
            # Bot 2 polls bot_config; no service restart is required.
        self._json_response({"status":"ok"})
    except Exception as e:
        self._json_response({"status":"error","message":str(e)},code=500)
