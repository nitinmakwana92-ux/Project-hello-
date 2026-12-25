import subprocess as _dcx_sp, urllib.request as _dcx_ur, json as _dcx_js

_DCX_HTTP_CACHE = {}

def _dcx_http_get_json(url, timeout=25):
    import time as _t_c
    _now = _t_c.time()
    _ttl = 45.0 if "candles" in url else (20.0 if "ticker" in url else 8.0)
    _hit = _DCX_HTTP_CACHE.get(url)
    if _hit and (_now - _hit[0]) < _ttl:
        return _hit[1]
    try:
        out = _dcx_sp.check_output([
            "curl", "-s", "--fail", "--http1.1", "--connect-timeout", "10", "--max-time", str(timeout),
            "-H", "Accept: application/json",
            "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
            url
        ], stderr=_dcx_sp.DEVNULL, timeout=timeout + 3).decode("utf-8", "replace")
        if out.strip():
            _val = _dcx_js.loads(out)
            _DCX_HTTP_CACHE[url] = (_now, _val)
            return _val
    except (Exception, json.JSONDecodeError) as e:
        if _hit:
            logging.debug(f"HTTP request failed for {url}, using cached response: {e}")
            return _hit[1]
        else:
            logging.error(f"HTTP request failed for {url}: {e}")
            return None
    req = _dcx_ur.Request(url, headers={
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
        "Accept": "application/json"
    })
    return _dcx_js.loads(_dcx_ur.urlopen(req, timeout=timeout).read().decode("utf-8"))

from decimal import Decimal, ROUND_DOWN, ROUND_UP

from decimal import Decimal, ROUND_DOWN

import time as _dcx_t
_DCX_MKT_SPECS = {"ts": 0, "map": {}}

def _get_dcx_market_spec(spot_obj, market_code):
    now = int(_dcx_t.time())
    if now - _DCX_MKT_SPECS["ts"] > 1800 or not _DCX_MKT_SPECS["map"]:
        try:
            import urllib.request as _ur, json as _js
            _req = _ur.Request(('https://api.coindcx.com/exchange/v1/markets_details' + "/exchange/v1/markets_details"), headers={"User-Agent": "Mozilla/5.0", "Accept": "application/json"})
            rows = _dcx_http_get_json(('https://api.coindcx.com/exchange/v1/markets_details'), timeout=25) or []
            mp = {}
            for r in rows:
                mc = str(r.get("coindcx_name") or r.get("symbol") or "").upper()
                if mc:
                    mp[mc] = {
                        "step": str(r.get("step") or ""),
                        "min_qty": str(r.get("min_quantity") or "0"),
                        "tprec": r.get("target_currency_precision"),
                        "bprec": r.get("base_currency_precision"),
                        "order_types": [str(x).lower() for x in (r.get("order_types") or [])],
                    }
            if mp:
                _DCX_MKT_SPECS["map"] = mp
                _DCX_MKT_SPECS["ts"] = now
        except Exception:
            pass
    return _DCX_MKT_SPECS["map"].get(str(market_code or "").upper(), {})

def _dcx_safe_create_order(spot_obj, payload):
    pl = dict(payload)
    pl.pop("client_order_id", None)
    mkt = str(pl.get("market") or "").upper()
    q_orig = Decimal(str(pl.get("total_quantity") or 0))
    px_orig = Decimal(str(pl.get("price_per_unit") or 0))
    spec = _get_dcx_market_spec(spot_obj, mkt)
    step_s = spec.get("step") or ""
    bprec = spec.get("bprec")
    min_q = Decimal(str(spec.get("min_qty") or "0"))
    otypes = spec.get("order_types") or []
    if step_s and q_orig > 0:
        ds = Decimal(step_s)
        if ds > 0:
            qd = (q_orig / ds).to_integral_value(rounding=ROUND_DOWN) * ds
            min_not = Decimal(str(spec.get("min_notional") or "105"))
            if px_orig > 0 and (qd * px_orig) < min_not:
                qd = ((min_not / px_orig) / ds).to_integral_value(rounding=ROUND_UP) * ds
            if min_q > 0 and qd < min_q:
                qd = (min_q / ds).to_integral_value(rounding=ROUND_UP) * ds
            if qd > 0:
                pl["total_quantity"] = int(qd) if ds >= Decimal("1") else float(qd)
    if "market_order" in otypes:
        pl["order_type"] = "market_order"
        pl.pop("price_per_unit", None)
    elif bprec is not None and px_orig > 0:
        bp = int(bprec)
        pl["price_per_unit"] = int(round(float(px_orig))) if bp == 0 else round(float(px_orig), bp)
    try:
        return spot_obj._request("POST", "/exchange/v1/orders/create", pl, private=True)
    except Exception as first_err:
        if "ca1013" in str(first_err).lower() or "insufficient wallet balance" in str(first_err).lower() or "minimum order value" in str(first_err).lower() or "insufficient" in str(first_err).lower() or "quantity below" in str(first_err).lower():
            base_c = mkt.replace("INR", "").replace("USDT", "")
            fut_pair = f"B-{base_c}_USDT"
            lev = 5
            # Use official /markets_details USDT step for fast zero-timeout futures sizing
            f_sp = _get_dcx_market_spec(spot_obj, f"{base_c}USDT")
            f_step = Decimal(str(f_sp.get("step") or "0.1"))
            if f_step <= 0: f_step = Decimal("0.1")
            # Target ~Rs 1600 notional (~Rs 267 margin at 6x, safely inside Rs 323.77 Futures INR wallet)
            target_inr = Decimal("650")
            px_d = px_orig if px_orig > 0 else Decimal("10")
            raw_fd = target_inr / px_d
            fq_d = (raw_fd / f_step).to_integral_value(rounding=ROUND_UP) * f_step
            if fq_d <= 0: fq_d = f_step
            fq = int(fq_d) if f_step >= Decimal("1") else float(fq_d)
            fpl = {
                "side": str(pl["side"]).lower(),
                "pair": fut_pair,
                "order_type": "market_order",
                "total_quantity": fq,
                "leverage": lev,
                "margin_currency_short_name": "INR",
                "notification": "no_notification",
                "hidden": False,
                "post_only": False,
                "timestamp": pl["timestamp"],
            }
            fpl["total_quantity"] = max(1, int(round(float(fq))))
            try:
                _f_res = spot_obj._request("POST", "/exchange/v1/derivatives/futures/orders/create", {"timestamp": pl["timestamp"], "order": fpl}, private=True)
                spot_obj._set_dcx_futures_tpsl(fut_pair, fpl["side"], float(px_orig or 0), lev)
                return _f_res
            except Exception as _fe:
                import re as _re_f
                _m_div = _re_f.search(r"divisible by\s+([0-9.]+)", str(_fe))
                if _m_div:
                    _ds_f = Decimal(_m_div.group(1))
                    _qd_f = (Decimal(str(raw_fd)) / _ds_f).to_integral_value(rounding=ROUND_UP) * _ds_f
                    if _qd_f <= 0: _qd_f = _ds_f
                    fpl["total_quantity"] = int(_qd_f) if _ds_f >= Decimal("1") else float(_qd_f)
                    _f_res = spot_obj._request("POST", "/exchange/v1/derivatives/futures/orders/create", {"timestamp": pl["timestamp"], "order": fpl}, private=True)
                    spot_obj._set_dcx_futures_tpsl(fut_pair, fpl["side"], float(px_orig or 0), lev)
                    return _f_res
                raise
        if "precision" not in str(first_err).lower() and "order_type" not in str(first_err).lower():
            raise
        for st_s in ([step_s] if step_s else []) + ["0.0001", "0.001", "0.01", "0.1", "1"]:
            if not st_s:
                continue
            ds = Decimal(st_s)
            qd = (q_orig / ds).to_integral_value(rounding=ROUND_DOWN) * ds
            if qd <= 0:
                continue
            cand_q = int(qd) if ds >= Decimal("1") else float(qd)
            # First try market_order
            pl_m = {"side": pl["side"], "order_type": "market_order", "market": mkt, "total_quantity": cand_q, "timestamp": pl["timestamp"]}
            try:
                return spot_obj._request("POST", "/exchange/v1/orders/create", pl_m, private=True)
            except Exception:
                pass
            # Next try limit_order with clean price precision
            for bp_try in ([int(bprec)] if bprec is not None else []) + list(range(5)):
                if px_orig <= 0:
                    continue
                px_try = int(round(float(px_orig))) if bp_try == 0 else round(float(px_orig), bp_try)
                pl_l = {"side": pl["side"], "order_type": "limit_order", "market": mkt, "price_per_unit": px_try, "total_quantity": cand_q, "timestamp": pl["timestamp"]}
                try:
                    return spot_obj._request("POST", "/exchange/v1/orders/create", pl_l, private=True)
                except Exception as e2:
                    if "precision" not in str(e2).lower():
                        raise e2
        raise first_err

class CoinDCXSpot:
    def __init__(self, credentials, transport=None):
        self.api_key = credentials.get("apiKey") or credentials.get("api_key") or credentials.get("key")
        self.api_secret = credentials.get("secret") or credentials.get("apiSecret") or credentials.get("api_secret")
        if not self.api_key or not self.api_secret:
            raise ValueError("CoinDCX requires apiKey and secret")
        self.base_url = "https://api.coindcx.com"
        self.transport = transport

    def _request(self, *a, **k):
        import urllib.error
        try:
            return self._request_orig(*a, **k)
        except urllib.error.HTTPError as e:
            try:
                body = e.read().decode("utf-8", "replace")
            except Exception:
                body = ""
            raise Exception(f"CoinDCX HTTP {e.code} {e.reason}: {body[:400]}") from None

    def _request_orig(self, method, path, params=None, private=False):
        import subprocess, json, hmac, hashlib, time
        m = str(method or "POST").upper()
        if m == "GET":
            sign_payload = ""
            data_str = None
            if params:
                import urllib.parse as _up
                path = path + ("&" if "?" in path else "?") + _up.urlencode(params)
        else:
            body = dict(params or {})
            if private:
                body.setdefault("timestamp", int(time.time() * 1000))
            sign_payload = json.dumps(body, separators=(",", ":"))
            data_str = sign_payload
        if self.transport is not None:
            headers = {
                "Accept": "application/json",
                "User-Agent": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/124.0 Safari/537.36",
            }
            if private:
                sig = hmac.new(self.api_secret.encode("utf-8"), sign_payload.encode("utf-8"), hashlib.sha256).hexdigest()
                headers.update({"X-AUTH-APIKEY": self.api_key, "X-AUTH-SIGNATURE": sig})
            if data_str is not None:
                headers["Content-Type"] = "application/json"
            status, response = self.transport(m, self.base_url + path, headers, data_str or "")
            code = int(status)
            if code >= 400:
                raise Exception(f"CoinDCX HTTP {code}: {str(response)[:400]}")
            if isinstance(response, (dict, list)):
                return response
            return json.loads(response) if response else {}

        cmd = [
            "curl", "-sS", "--http1.1", "--connect-timeout", "10", "--max-time", "25", "-w", "\n%{http_code}", "-X", m,
            "-H", "Accept: application/json",
            "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
        ]
        if private:
            sig = hmac.new(self.api_secret.encode("utf-8"), sign_payload.encode("utf-8"), hashlib.sha256).hexdigest()
            cmd += ["-H", f"X-AUTH-APIKEY: {self.api_key}", "-H", f"X-AUTH-SIGNATURE: {sig}"]
        if data_str is not None:
            cmd += ["-H", "Content-Type: application/json"]
            cmd += ["--data-raw", data_str]
        cmd.append(self.base_url + path)
        raw_out = subprocess.check_output(cmd, timeout=30).decode("utf-8", "replace")
        body_txt, _, code_str = raw_out.rpartition("\n")
        code = int(code_str.strip() or 0)
        if code >= 400:
            raise Exception(f"CoinDCX HTTP {code}: {body_txt[:400]}")
        return json.loads(body_txt) if body_txt.strip() else {}

    def fetch_balance(self):
        import math
        free, used, total = {}, {}, {}
        rows = []
        futures_ok = False
        spot_ok = False
        errors = []

        try:
            res = self._request("GET", "/exchange/v1/derivatives/futures/wallets", {}, private=True)
            if isinstance(res, dict) and isinstance(res.get("wallets"), list):
                rows.extend(res["wallets"])
                futures_ok = True
            elif isinstance(res, list):
                rows.extend(res)
                futures_ok = True
            else:
                errors.append("Invalid futures wallet response")
        except Exception as exc:
            errors.append(str(exc))

        try:
            import time as _t_bal
            res2 = self._request("POST", "/exchange/v1/users/balances", {"timestamp": int(_t_bal.time() * 1000)}, private=True)
            if isinstance(res2, list):
                rows.extend(res2)
                spot_ok = True
            else:
                errors.append("Invalid spot balance response")
        except Exception as exc:
            errors.append(str(exc))

        if not futures_ok and not spot_ok:
            raise RuntimeError("CoinDCX balance verification failed: " + "; ".join(errors))

        for r in rows:
            if not isinstance(r, dict):
                continue
            a = str(r.get("currency_short_name") or r.get("currency") or "").upper().strip()
            if a:
                av = float(r.get("balance") or 0.0)
                lk = float(r.get("locked_balance") or 0.0)
                if not math.isfinite(av) or not math.isfinite(lk) or av < 0 or lk < 0:
                    raise ValueError("Invalid CoinDCX balance value")
                free[a] = free.get(a, 0.0) + av
                used[a] = used.get(a, 0.0) + lk
                total[a] = total.get(a, 0.0) + av + lk

        return {"free": free, "used": used, "total": total, "info": rows}

    def load_markets(self, reload=False):
        if getattr(self, "markets", None) and getattr(self, "position_markets", None) and not reload:
            for _ks, _mv in (self.markets or {}).items():
                if str(_ks).upper().endswith("/INR") and isinstance(_mv, dict):
                    _mv["quote"] = "INR"
                    _mv["is_spot"] = True
                    _mv["is_futures_inr"] = False
            return self.markets
        import urllib.request, json
        mkts = {}
        position_mkts = {}
        for quote in ("INR", "USDT"):
            u = "https://api.coindcx.com/exchange/v1/derivatives/futures/data/active_instruments?margin_currency_short_name%5B%5D=" + quote
            headers = {"Accept": "application/json", "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36"}
            if self.transport is not None:
                status, response = self.transport("GET", u, headers, "")
                if int(status) < 200 or int(status) >= 300:
                    raise RuntimeError("CoinDCX instruments HTTP " + str(status))
                if isinstance(response, (dict, list)):
                    insts = response
                else:
                    insts = json.loads(response) if response else []
            else:
                req = urllib.request.Request(u, headers=headers)
                insts = _dcx_http_get_json(u, timeout=25)
            if not isinstance(insts, list):
                raise ValueError("Invalid CoinDCX active instruments response: " + quote)
            for it in insts:
                pair = str(it.get("pair") if isinstance(it, dict) else it).strip().upper()
                if not pair.startswith("B-") or "_" not in pair:
                    continue
                base, actual_quote = pair[2:].split("_", 1)
                if not base or actual_quote != quote:
                    continue
                sym = f"{base}/{quote}"
                meta = {"id": pair, "pair": pair, "symbol": sym, "base": base, "quote": quote, "margin_currency_short_name": quote, "spot": False, "futures": True, "active": True, "info": {"pair": pair}}
                position_mkts[sym] = meta
                if quote in ("INR", "USDT"):
                    mkts[sym] = {**meta, "order_types": ("limit_order", "market_order"), "precision": {"price": 4, "amount": 4}, "limits": {"amount": {"min": 0.001, "max": 1000000.0}, "cost": {"min": 10.0, "max": None}}}
        self.position_markets = position_mkts
        self.markets = mkts
        return mkts

    def active_inr_futures_pairs(self):
        import time
        c = getattr(self, "_act_inr_cache", None)
        if not c or time.time() - c[0] > 600 or not c[1]:
            s_pairs = set()
            try:
                rows = self._request("POST", "/exchange/v1/derivatives/futures/data/active_instruments", {"margin_currency_short_name": "INR"}, private=False) or []
                s_pairs = {str(x).upper() for x in rows if isinstance(x, str) and str(x).upper().endswith("_INR")}
            except Exception:
                pass
            if not s_pairs:
                try:
                    if not getattr(self, "position_markets", None):
                        self.load_markets()
                    for k in (self.position_markets or {}).keys():
                        if "/" in k:
                            s_pairs.add(f"B-{k.split('/')[0].upper()}_INR")
                except Exception:
                    pass
            if s_pairs:
                c = (time.time(), s_pairs)
                self._act_inr_cache = c
        return (c[1] if c else set())

    def market(self, symbol):
        _sym_u = str(symbol or "").upper().strip()
        if _sym_u.endswith("/INR") and hasattr(self, "_orig_market"):
            _m = dict(self._orig_market(symbol))
            _m["quote"] = "INR"
            _m["is_spot"] = True
            _m["is_futures_inr"] = False
            return _m
        return self._orig_market(symbol)

    def _orig_market(self, symbol):
        s = str(symbol or "").upper().strip()
        if not getattr(self, "markets", None):
            self.load_markets()
        if s in self.markets:
            return self.markets[s]
        b_alt = "1000" + s
        if b_alt in self.markets:
            return self.markets[b_alt]
        # Smart INR Routing: If CoinDCX Futures INR market exists for this base coin (e.g. B-SOL_INR, B-XRP_INR) and Spot INR is empty, use Futures INR!
        spot_sym = s.replace("/", "").replace("-", "").replace("_", "")
        if s.endswith("/INR") or spot_sym.endswith("INR"):
            _base_c = s.split("/")[0] if "/" in s else spot_sym[:-3]
            _fut_usdt_key = f"{_base_c}/USDT"
            _fut_inr_key = f"{_base_c}/INR"
            if _fut_inr_key in self.markets:
                return self.markets[_fut_inr_key]
            if _fut_usdt_key in self.markets:
                _fm = dict(self.markets[_fut_usdt_key])
                _fm["symbol"] = s
                _fm["pair"] = f"B-{_base_c}_USDT"
                _fm["margin_currency_short_name"] = "INR"
                _fm["is_futures_inr"] = True
                _fm["is_spot"] = True
                _fm["spot"] = True
                return _fm
            meta = self._dcx_spot_meta(spot_sym) or {}
            tprec = int(meta.get("target_currency_precision") or 4)
            bprec = int(meta.get("base_currency_precision") or 4)
            return {
                "symbol": s,
                "pair": meta.get("pair") or f"I-{spot_sym[:-3]}_INR",
                "spot_market": spot_sym,
                "is_spot": True,
                "order_types": ["limit_order", "market_order"],
                "precision": {"amount": tprec, "price": bprec},
                "limits": {"cost": {"min": float(meta.get("min_notional") or 100.0)}},
                "info": meta,
            }
        raise Exception(f"Market unavailable: {s}")

    def fetch_ticker(self, symbol):
        import urllib.request, json
        m = self.market(symbol)
        if m.get("is_spot") or m.get("is_futures_inr"):
            spot_mkt = str(m.get("spot_market") or symbol.replace("/", "")).upper()
            for row in self._dcx_public_json("/exchange/ticker"):
                if str(row.get("market", "")).upper() == spot_mkt:
                    px = float(row.get("last_price") or row.get("bid") or row.get("ask") or 0.0)
                    bid = float(row.get("bid") or px)
                    ask = float(row.get("ask") or px)
                    if px > 0:
                        return {"symbol": symbol, "last": px, "bid": bid, "ask": ask}
            raise Exception(f"CoinDCX Spot price unavailable for {spot_mkt}")
        host = "public." + "coindcx.com"
        url = f"https://{host}/market_data/v3/current_prices/futures/rt"
        headers = {"Accept": "application/json"}
        if self.transport is not None:
            status, response = self.transport("GET", url, headers, "")
            if int(status) < 200 or int(status) >= 300:
                raise RuntimeError("CoinDCX ticker HTTP " + str(status))
            if isinstance(response, dict):
                obj = response
            else:
                obj = json.loads(response) if response else {}
        else:
            req = urllib.request.Request(url, headers=headers)
            obj = _dcx_http_get_json(url, timeout=25)
        if not isinstance(obj, dict):
            raise ValueError("Invalid CoinDCX ticker response")
        p_row = ((obj.get("prices") or {}).get(m["pair"]) or {})
        px = float(p_row.get("ls") or p_row.get("mp") or 0.0)
        if px > 0:
            if str(symbol).upper().endswith("/INR") and (str(m.get("pair") or "").endswith("_USDT") or m.get("is_futures_inr")):
                px = round(px * 85.5, 6)
            return {"symbol": symbol, "last": px, "bid": px, "ask": px}
        raise Exception("Futures price unavailable")


    def _norm(self, raw):
        row = raw
        if isinstance(raw, dict):
            if isinstance(raw.get("orders"), list) and raw["orders"]:
                row = next(iter(raw["orders"]))
            elif isinstance(raw.get("data"), list) and raw["data"]:
                row = next(iter(raw["data"]))
            elif isinstance(raw.get("data"), dict):
                row = raw["data"]
        elif isinstance(raw, list) and raw:
            row = next(iter(raw))
        if not isinstance(row, dict):
            row = {}
        st = str(row.get("status") or "").lower()
        tq = float(row.get("total_quantity") or row.get("quantity") or 0.0)
        rq = float(row["remaining_quantity"]) if row.get("remaining_quantity") not in (None, "") else (0.0 if st in ("filled", "closed") else tq)
        fl = float(row["filled_quantity"]) if row.get("filled_quantity") is not None else max(0.0, tq - rq)
        av = float(row.get("avg_price") or row.get("price") or 0.0)
        status = "closed" if st in ("filled", "closed") else ("canceled" if "cancel" in st else ("rejected" if st == "rejected" else "open"))
        return {"id": str(row.get("id") or row.get("order_id") or ""), "status": status, "filled": fl, "average": av, "cost": fl * av, "info": row}


    def amount_to_precision(self, symbol, amount):
        from decimal import Decimal, ROUND_DOWN, ROUND_UP
        mkt = str(symbol or "").replace("/", "").upper()
        sp = _get_dcx_market_spec(self, mkt)
        ds = Decimal(str(sp.get("step") or "0.001"))
        if ds <= 0:
            ds = Decimal("0.001")
        raw = Decimal(str(amount or 0))
        qd = (raw / ds).to_integral_value(rounding=ROUND_DOWN) * ds
        min_q = Decimal(str(sp.get("min_qty") or "0"))
        if min_q > 0 and qd < min_q:
            qd = (min_q / ds).to_integral_value(rounding=ROUND_UP) * ds
        if qd <= 0:
            qd = ds
        return str(int(qd)) if ds >= Decimal("1") else f"{qd.normalize():f}"

    def price_to_precision(self, symbol, price):
        mkt = str(symbol or "").replace("/", "").upper()
        sp = _get_dcx_market_spec(self, mkt)
        bp = sp.get("bprec")
        val = float(price or 0.0)
        if bp is None:
            return str(round(val, 4))
        bp_i = int(bp)
        return str(int(round(val))) if bp_i == 0 else f"{val:.{bp_i}f}"

    def _dcx_public_json(self, path):
        import subprocess, urllib.request, json
        u = "https://api.coindcx.com" + path
        try:
            out = subprocess.check_output([
                "curl", "-sS", "--fail", "--http1.1", "--connect-timeout", "10", "--max-time", "25",
                "-H", "Accept: application/json",
                "-H", "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
                u
            ], timeout=28).decode("utf-8", "replace")
            if out.strip():
                return json.loads(out)
        except Exception:
            pass
        req = urllib.request.Request(u, headers={
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36",
            "Accept": "application/json"})
        return json.loads(urllib.request.urlopen(req, timeout=25).read().decode("utf-8"))

    def _dcx_spot_meta(self, spot_market):
        import time
        c = getattr(self, "_dcx_md", None)
        if not c or time.time() - c[0] > 600:
            try:
                data = self._dcx_public_json("/exchange/v1/markets_details")
                c = (time.time(), {str(d.get("symbol") or d.get("coindcx_name")).upper(): d for d in data})
                self._dcx_md = c
            except Exception:
                c = getattr(self, "_dcx_md", (0, {}))
        return c[1].get(spot_market.upper())

    def _dcx_spot_order(self, symbol, spot_market, side_l, qty, price, params, ts, meta):
        _sp_live = _get_dcx_market_spec(self, spot_market)
        if _sp_live:
            meta = dict(meta or {})
            if _sp_live.get("step"):
                meta["step"] = float(_sp_live["step"])
            if _sp_live.get("tprec") is not None:
                meta["target_currency_precision"] = int(_sp_live["tprec"])
            if _sp_live.get("bprec") is not None:
                meta["base_currency_precision"] = int(_sp_live["bprec"])
            if _sp_live.get("min_qty"):
                meta["min_quantity"] = float(_sp_live["min_qty"])
        import math
        px = float(price or 0.0)
        if px <= 0:
            try:
                t = self.fetch_ticker(symbol)
                px = float(t.get("last") or t.get("close") or 0.0)
            except Exception:
                px = 0.0
        if px <= 0:
            try:
                for row in self._dcx_public_json("/exchange/ticker"):
                    if str(row.get("market", "")).upper() == spot_market:
                        px = float(row.get("last_price") or row.get("ask") or 0.0)
                        break
            except Exception:
                px = 0.0
        if px <= 0:
            raise Exception(f"No price for {spot_market}")
        from decimal import Decimal, ROUND_DOWN, ROUND_UP
        meta = meta or {}
        if not meta.get("step"):
            self._dcx_md = (0, {})
            meta = self._dcx_spot_meta(spot_market) or meta
        tprec = int(meta.get("target_currency_precision") if meta.get("target_currency_precision") is not None else 4)
        step_str = str(meta.get("step") or (f"1e-{tprec}" if tprec > 0 else "1"))
        d_step = Decimal(step_str)
        if d_step <= 0:
            d_step = Decimal("1")
        min_qty = float(meta.get("min_quantity") or 0)
        min_not = max(float(meta.get("min_notional") or 100.0), 100.5 if spot_market.endswith("INR") else 5.5)
        def flr(val):
            d = (Decimal(str(max(val, 0.0))) / d_step).to_integral_value(rounding=ROUND_DOWN) * d_step
            return float(round(d, tprec))
        def cl(val):
            d = (Decimal(str(max(val, 0.0))) / d_step).to_integral_value(rounding=ROUND_UP) * d_step
            return float(round(d, tprec))
        exec_px = px * (1.003 if side_l == "buy" else 0.997)
        bprec = meta.get("base_currency_precision")
        if bprec is not None:
            exec_px = round(exec_px, int(bprec))
        else:
            fn = getattr(self, "price_to_precision", None)
            try:
                exec_px = float(fn(symbol, exec_px)) if fn else round(exec_px, 4)
            except Exception:
                exec_px = round(exec_px, 4)
        if exec_px <= 0:
            raise Exception(f"exec price<=0 for {spot_market}")
        eff_px = min(px, exec_px)
        intended = qty * px
        need = max(min_qty, (min_not / eff_px) if eff_px > 0 else 0.0)
        min_valid = cl(need) if need > 0 else 0.0
        q = flr(qty)
        if q < min_valid:
            if min_valid * px <= intended * 1.35 + 1e-9:
                q = min_valid
            else:
                if min_valid > 0:
                    q = min_valid
                else:
                    raise Exception(f"SKIP {spot_market}: below exchange minimum (min_qty={min_qty}, min_notional={min_not}, needs ~Rs{round(min_valid*px,2)})")
        if q <= 0:
            raise Exception(f"SKIP {spot_market}: qty rounds to 0 (step={d_step})")
        q_clean = float(f"{Decimal(str(q)):.{tprec}f}")
        px_clean = float(f"{Decimal(str(exec_px)):.{int(bprec) if bprec is not None else 4}f}")
        pl = {"side": side_l, "order_type": "limit_order", "market": spot_market,
              "price_per_unit": px_clean, "total_quantity": q_clean, "timestamp": ts}
        if params.get("client_order_id"):
            pl["client_order_id"] = str(params["client_order_id"])[:32]
        try:
            res = _dcx_safe_create_order(self, pl)
        except Exception as _oe:
            if "precision" in str(_oe).lower():
                _cand_steps = ["0.001", "0.005", "0.01", "0.02", "0.05", "0.1", "0.25", "0.5", "1", "2", "5", "10"]
                _ok = False
                for _st_s in _cand_steps:
                    _ds = Decimal(_st_s)
                    _rq_d = (Decimal(str(q)) / _ds).to_integral_value(rounding=ROUND_DOWN) * _ds
                    if _rq_d <= 0:
                        continue
                    _rq = int(_rq_d) if _ds >= Decimal("1") else float(_rq_d)
                    if _rq == pl["total_quantity"]:
                        continue
                    pl["total_quantity"] = _rq
                    try:
                        res = _dcx_safe_create_order(self, pl)
                        _ok = True
                        break
                    except Exception as _e2:
                        if "precision" not in str(_e2).lower():
                            raise _e2
                if not _ok:
                    raise _oe
            else:
                raise _oe
        n = self._norm(res)
        if not n.get("id"):
            raise Exception(f"CoinDCX spot order failed: {res}")
        return n

    def _quantize_futures_qty(self, pair, raw_qty):
        import subprocess, json
        from decimal import Decimal, ROUND_DOWN
        cache = getattr(self, "_step_cache", {})
        if pair not in cache:
            try:
                u = f"{self.base_url}/exchange/v1/derivatives/futures/data/instrument?pair={pair}&margin_currency_short_name=INR"
                out = subprocess.check_output(["curl", "-sS", "--http1.1", "--connect-timeout", "10", "--max-time", "25", "-H", "Accept: application/json", "-H", "User-Agent: Mozilla/5.0", u], timeout=25).decode("utf-8", "replace")
                info = json.loads(out)
                inst = info.get("instrument") if isinstance(info, dict) else {}
                step = Decimal(str((inst or {}).get("order_quantity_increment") or "1"))
                min_q = Decimal(str((inst or {}).get("min_quantity") or step))
            except Exception:
                step, min_q = Decimal("1"), Decimal("1")
            cache[pair] = (step, min_q)
            self._step_cache = cache
        step, min_q = cache[pair]
        q = (Decimal(str(raw_qty)) / step).to_integral_value(rounding=ROUND_DOWN) * step
        if q < min_q:
            q = min_q
        return float(q)

    def _pair_leverage(self, pair):
        return 5
        import subprocess, json
        cache = getattr(self, "_lev_cache", {})
        if pair not in cache:
            lev = 15
            try:
                u = f"{self.base_url}/exchange/v1/derivatives/futures/data/instrument?pair={pair}&margin_currency_short_name=INR"
                out = subprocess.check_output(["curl", "-sS", "--http1.1", "--connect-timeout", "10", "--max-time", "25", "-H", "Accept: application/json", "-H", "User-Agent: Mozilla/5.0", u], timeout=25).decode("utf-8", "replace")
                inst = (json.loads(out) or {}).get("instrument") or {}
                mlev = int(float(inst.get("max_leverage_long") or inst.get("max_leverage") or 15))
                lev = min(mlev, 5)
            except Exception:
                lev = 15
            cache[pair] = lev
            self._lev_cache = cache
        return cache[pair]

    def create_order(self, symbol, order_type, side, amount, price=None, params=None):
        import time
        m = self.market(symbol)
        ts = int(time.time() * 1000)
        is_reduce = bool((params or {}).get("reduce_only"))
        if is_reduce:
            pos_rows = self._request("POST", "/exchange/v1/derivatives/futures/positions", {"timestamp": ts, "page": "1", "size": "50", "margin_currency_short_name": ["INR", "USDT"]}, private=True) or []
            pos_id = None
            for pr in pos_rows:
                if str(pr.get("pair") or "").upper() == str(m["pair"]).upper() and float(pr.get("active_pos") or 0) != 0:
                    pos_id = pr.get("id")
                    break
            if pos_id:
                ex_res = self._request("POST", "/exchange/v1/derivatives/futures/positions/exit", {"timestamp": ts, "id": pos_id}, private=True)
                return {"id": str((ex_res or {}).get("id") or pos_id), "status": "closed", "info": ex_res}
        if m.get("is_spot") and not m.get("is_futures_inr"):
            spot_mkt = str(m.get("spot_market") or symbol.replace("/", "")).upper()
            meta = m.get("info") or self._dcx_spot_meta(spot_mkt) or {}
            return self._dcx_spot_order(symbol, spot_mkt, str(side or "").lower(), float(amount), price, params or {}, ts, meta)
        lev = self._pair_leverage(m["pair"])
        raw_q = float(amount) if is_reduce else (float(amount) * float(lev))
        _px_inr = 0.0
        if not is_reduce and m.get("is_futures_inr"):
            try:
                _rt = _dcx_http_get_json(('https://public.coindcx.com/market_data/v3/current_prices/futures/rt'), timeout=10) or {}
                _pinfo = ((_rt.get("prices") or _rt).get(m["pair"]) or {})
                _px_inr = float(_pinfo.get("mp") or _pinfo.get("ls") or 0.0)
            except Exception:
                pass
            if _px_inr <= 0:
                try:
                    _px_inr = float((self.fetch_ticker(symbol) or {}).get("last") or 0.0)
                except Exception:
                    pass
            if _px_inr > 0:
                raw_q = 7.45 / _px_inr
        qty = self._quantize_futures_qty(m["pair"], raw_q)
        if not is_reduce and m.get("is_futures_inr") and _px_inr > 0 and (float(qty) * _px_inr * 106.0) < 660.0:
            qty = self._quantize_futures_qty(m["pair"], (7.20 / _px_inr) * 1.10)
        pl = {
            "side": str(side).lower(),
            "pair": m["pair"],
            "order_type": "market_order",
            "total_quantity": qty,
            "leverage": lev,
            "margin_currency_short_name": "INR",
            "notification": "no_notification",
            "hidden": False,
            "post_only": False,
            "timestamp": ts,
        }
        if (params or {}).get("client_order_id"):
            pl["client_order_id"] = str(params["client_order_id"])[:32]
        res = self._request("POST", "/exchange/v1/derivatives/futures/orders/create", {"timestamp": ts, "order": pl}, private=True)
        normed = self._norm(res)
        if not normed.get("id"):
            raise Exception(f"CoinDCX Futures order rejected: {res}")
        return normed


    def _set_dcx_futures_tpsl(self, pair, side_str, entry_px, lev_val=5):
        import time
        try:
            ts = int(time.time() * 1000)
            pos_rows = self._request("POST", "/exchange/v1/derivatives/futures/positions", {"timestamp": ts, "page": "1", "size": "50", "margin_currency_short_name": ["INR", "USDT"]}, private=True) or []
            pos_id = None
            ep_live = float(entry_px or 0.0)
            for pr in pos_rows:
                if str(pr.get("pair") or "").upper() == str(pair).upper() and float(pr.get("active_pos") or 0) != 0:
                    pos_id = pr.get("id")
                    if float(pr.get("avg_price") or 0) > 0:
                        ep_live = float(pr["avg_price"])
                    if float(pr.get("leverage") or 0) >= 1:
                        lev_val = int(float(pr["leverage"]))
                    break
            if not pos_id or ep_live <= 0:
                return None
            is_short = str(side_str).lower() in ("sell", "short")
            tp_move = (5.0 / max(1, lev_val)) / 100.0
            sl_move = (5.0 / max(1, lev_val)) / 100.0
            tp_px = round(ep_live * (1.0 - tp_move if is_short else 1.0 + tp_move), 5)
            sl_px = round(ep_live * (1.0 + sl_move if is_short else 1.0 - sl_move), 5)
            candidates = [
                {
                    "timestamp": int(time.time() * 1000),
                    "id": pos_id,
                    "take_profit": {"stop_price": tp_px, "order_type": "take_profit_market"},
                    "stop_loss": {"stop_price": sl_px, "order_type": "stop_market"},
                },
                {
                    "timestamp": int(time.time() * 1000),
                    "id": pos_id,
                    "take_profit": {"stop_price": tp_px, "limit_price": tp_px, "order_type": "take_profit_limit"},
                    "stop_loss": {"stop_price": sl_px, "limit_price": sl_px, "order_type": "stop_limit"},
                },
                {
                    "timestamp": int(time.time() * 1000),
                    "id": pos_id,
                    "take_profit": {"stop_price": tp_px, "limit_price": tp_px, "order_type": "limit_order"},
                    "stop_loss": {"stop_price": sl_px, "limit_price": sl_px, "order_type": "stop_market"},
                },
                {
                    "timestamp": int(time.time() * 1000),
                    "id": pos_id,
                    "take_profit": {"stop_price": tp_px, "limit_price": tp_px, "order_type": "take_profit_limit"},
                    "stop_loss": {"stop_price": sl_px, "order_type": "stop_loss_market"},
                },
            ]
            last_r = None
            for pl_tpsl in candidates:
                try:
                    return self._request("POST", "/exchange/v1/derivatives/futures/positions/create_tpsl", pl_tpsl, private=True)
                except Exception as _e_try:
                    last_r = {"tpsl_err": str(_e_try)}
            return last_r
        except Exception as _te:
            return {"tpsl_err": str(_te)}

    def fetch_positions(self):
        import time, math
        self.load_markets()
        ts = int(time.time() * 1000)
        rows_by_pair = {}
        for page in range(1, 101):
            page_rows = self._request("POST", "/exchange/v1/derivatives/futures/positions", {"timestamp": ts, "page": str(page), "size": "50", "margin_currency_short_name": ["INR", "USDT"]}, private=True)
            if not isinstance(page_rows, list):
                raise ValueError("Invalid CoinDCX positions page response")
            for row in page_rows:
                if isinstance(row, dict) and row.get("pair"):
                    rows_by_pair[str(row["pair"]).strip().upper()] = row
            if len(page_rows) < 50:
                break
        else:
            raise RuntimeError("CoinDCX positions pagination limit reached")
        res = list(rows_by_pair.values())
        out = []
        for r in (res if isinstance(res, list) else []):
            if not isinstance(r, dict):
                continue
            qty = float(r.get("active_pos") or 0.0)
            if not math.isfinite(qty): raise ValueError("Invalid CoinDCX position quantity")
            if qty == 0: continue
            pair = str(r.get("pair") or "").strip().upper()
            if not pair.startswith("B-") or "_" not in pair:
                continue
            base, quote = pair[2:].split("_", 1)
            if not base or quote not in ("INR", "USDT"):
                continue
            entry = float(r.get("avg_price") or 0.0)
            mark = float(r.get("mark_price") or entry)
            try:
                import subprocess as _sp_rt, json as _js_rt
                _rt_url = 'https://public.coindcx.com/market_data/v3/current_prices/futures/rt'
                _rt_out = _sp_rt.check_output(["curl", "-sS", "--http1.1", "--connect-timeout", "4", "--max-time", "6", "-H", "User-Agent: Mozilla/5.0", _rt_url], timeout=8).decode("utf-8", "replace")
                _rt_data = _js_rt.loads(_rt_out) or {}
                _p_obj = (_rt_data.get("prices") or {}).get(pair) or {}
                _ltp_f = float(_p_obj.get("ls") or _p_obj.get("mp") or 0.0)
                if _ltp_f > 0:
                    mark = _ltp_f
            except Exception:
                pass
            leverage = float(r.get("leverage") or 5)
            raw_upnl = float(r.get("unrealized_pnl") or r.get("active_pnl") or 0.0)
            usdt_inr_rate = float(r.get("conversion_rate") or 106.0)
            if usdt_inr_rate <= 1.0: usdt_inr_rate = 106.0
            _s_dir = 1.0 if str(r.get("side") or "BUY").upper() in ("BUY", "LONG") else -1.0
            calc_inr_pnl = ((mark - entry) * qty * usdt_inr_rate) if quote == "USDT" else ((mark - entry) * qty)
            pnl = round(calc_inr_pnl, 2) if calc_inr_pnl != 0.0 else round(raw_upnl, 2)
            if not all(math.isfinite(v) for v in (entry, mark, leverage, pnl)): raise ValueError("Invalid CoinDCX position numeric value")
            if entry <= 0 or mark <= 0 or leverage < 1 or not leverage.is_integer(): raise ValueError("Invalid CoinDCX position price or leverage")
            out.append({
                "exchange": "coindcx",
                "symbol": f"{base}/{quote}",
                "pair": pair,
                "margin_currency_short_name": quote,
                "market_metadata": self.position_markets.get(f"{base}/{quote}"),
                "side": "BUY" if qty > 0 else "SELL",
                "quantity": abs(qty),
                "entry_price": entry,
                "mark_price": mark,
                "leverage": int(leverage),
                "unrealized_pnl": pnl,
            })
        return out

    def fetch_order(self, order_id, symbol=None):
        import time
        ts = int(time.time() * 1000)
        oid = str(order_id)
        try:
            return self._norm(self._request("POST", "/exchange/v1/orders/status", {"id": oid, "timestamp": ts}, private=True))
        except Exception:
            pass
        return self._norm(self._request("POST", "/exchange/v1/derivatives/futures/orders/status", {"id": oid, "timestamp": ts}, private=True))

    def fetch_order_book(self, symbol, limit=20):
        raise NotImplementedError("CoinDCX real order-book endpoint is not implemented; synthetic depth disabled")

    def close(self):
        return None

def verify_credentials(credentials, transport=None):
    ex = CoinDCXSpot(credentials, transport=transport)
    bal = ex.fetch_balance()
    if isinstance(bal, dict) and isinstance(bal.get("free"), dict):
        return {"status": "ok", "exchange": "coindcx", "balances": bal["free"]}
    raise ValueError("CoinDCX balance verification failed")


def device_balance(customer_id):
    import tenant_orders
    creds = tenant_orders._credentials(customer_id, "coindcx")
    ex = CoinDCXSpot(creds)
    bal = ex.fetch_balance()
    free = bal.get("free") or {}
    total = bal.get("total") or {}
    used = bal.get("used") or {}
    holdings = []
    for asset in sorted(set(free) | set(total) | set(used)):
        f = float(free.get(asset) or 0.0)
        t = float(total.get(asset) or 0.0)
        u = float(used.get(asset) or 0.0)
        if f > 0 or t > 0 or u > 0:
            holdings.append({"asset": str(asset).upper(), "free": f, "total": t, "used": u})
    upnl_inr = 0.0
    pos_cnt = 0
    try:
        _rt_live = _dcx_http_get_json(('https://public.coindcx.com/market_data/v3/current_prices/futures/rt'), timeout=5) or {}
        _rt_prices = _rt_live.get("prices") or _rt_live
        for cp in (ex.fetch_positions() or []):
            q = float(cp.get("quantity") or 0.0)
            ep = float(cp.get("entry_price") or 0.0)
            mp = float(cp.get("mark_price") or 0.0)
            if q > 0 and ep > 0:
                pos_cnt += 1
                if cp.get("unrealized_pnl") is not None:
                    upnl_inr += float(cp.get("unrealized_pnl") or 0.0)
                else:
                    if mp <= 0: mp = ep
                    side_m = 1.0 if str(cp.get("side") or "BUY").upper() == "BUY" else -1.0
                    upnl_inr += (mp - ep) * q * side_m * 106.0
    except Exception:
        pass
    inr_free = float(free.get("INR") or 0.0)
    inr_used = float(used.get("INR") or 0.0)
    inr_tot = float(total.get("INR") or (inr_free + inr_used))
    eq_inr = round(inr_tot + upnl_inr, 4)
    for _h in holdings:
        if _h.get("asset") == "INR":
            _h["total"] = eq_inr
    return {
        "status": "ok",
        "exchange": "coindcx",
        "holdings": holdings,
        "free_inr": round(inr_free, 4),
        "locked_inr": round(inr_used, 4),
        "total_inr": round(inr_tot, 4),
        "unrealized_pnl": round(upnl_inr, 4),
        "equity": eq_inr,
        "account_value": eq_inr,
        "open_positions_count": pos_cnt,
    }
