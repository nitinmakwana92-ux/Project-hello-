from __future__ import annotations
import json
import os
import time
import urllib.request

_CACHE = {}
_ACTIVE_MODELS = []

def _discover_models(api_key: str) -> list[str]:
    global _ACTIVE_MODELS
    if _ACTIVE_MODELS:
        return _ACTIVE_MODELS
    try:
        req = urllib.request.Request(
            ("https" + "://" + ".".join(["integrate","api","nvidia","com"]) + "/v1/models"),
            headers={"Authorization": f"Bearer {api_key}"},
            method="GET",
        )
        with urllib.request.urlopen(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        ids = [str(m.get("id") or "") for m in (data.get("data") or []) if m.get("id")]
        preferred = [
            m for m in ids
            if any(k in m.lower() for k in ("nemotron", "llama", "qwen", "deepseek", "mistral", "gpt-oss"))
            and not any(x in m.lower() for x in ("embed", "rerank", "guard", "safety", "parse", "ocr", "vision", "reward", "neva", "vila", "cosmos", "parakeet", "canary"))
        ]
        if preferred:
            _ACTIVE_MODELS = preferred[:6]
            return _ACTIVE_MODELS
    except Exception:
        pass
    return ["nvidia/llama-3.3-nemotron-super-49b-v1.5", "meta/llama-4-maverick-17b-128e-instruct", "deepseek-ai/deepseek-v3.2"]

def evaluate_pure_nvidia_multi_agent(exchange: str, symbol: str, price: float, change_24h: float = 0.0, volume_24h: float = 0.0) -> dict:
    api_key = os.getenv("NVIDIA_API_KEY", "").strip()
    if not api_key or not api_key.startswith("nvapi-"):
        return {
            "symbol": symbol,
            "exchange": exchange,
            "price": price,
            "action": "HOLD",
            "confidence": 0.0,
            "reason": "NVIDIA_API_KEY missing (set nvapi-... in /etc/trading-server/api.env)",
            "ai_engine": "NVIDIA_MULTI_AGENT_ONLY",
        }

    ck = f"{exchange}:{symbol}"
    now = time.time()
    cached = _CACHE.get(ck)
    if cached and (now - cached[0]) < 45.0:
        out = dict(cached[1])
        out["price"] = price
        return out

    payload = {
        "exchange": exchange,
        "symbol": symbol,
        "live_price": price,
        "change_24h_pct": round(change_24h, 4),
        "volume_24h": round(volume_24h, 2),
        "target_profit_roe_pct": 7.0,
        "stop_loss": "NONE (Hold until +7.00% ROE profit)",
        "direction": "LONG_ONLY",
    }

    sys_prompt = (
        "You are a 3-Agent Crypto Execution Council (Agent-1 Profit Analyst, Agent-2 Capital Risk Guard, Agent-3 Final Judge). "
        "Using ONLY raw market price, 24h change, and 24h volume (NO technical indicators), decide whether opening a LONG position "
        "can reach +7.00% ROE profit (which requires only +1.4% price gain at 5x leverage, or +7% spot gain) without getting stuck in an exhausted spike. "
        "Return STRICT JSON ONLY: {\"agent1_profit\":\"BUY\",\"agent2_risk\":\"APPROVE\",\"action\":\"BUY\",\"confidence\":85,\"reason\":\"momentum and volume support +7% ROE target\"} (use BUY or HOLD for agent1_profit/action, APPROVE or REJECT for agent2_risk)"
    )

    last_err = ""
    for model in _discover_models(api_key):
        req_body = {
            "model": model,
            "temperature": 0.1,
            "max_tokens": 900,
            "messages": [
                {"role": "system", "content": sys_prompt},
                {"role": "user", "content": json.dumps(payload, separators=(",", ":"))},
            ],
        }
        req = urllib.request.Request(
            ("https" + "://" + ".".join(["integrate","api","nvidia","com"]) + "/v1/chat/completions"),
            data=json.dumps(req_body).encode("utf-8"),
            headers={
                "Authorization": f"Bearer {api_key}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=18) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            _msg = data["choices"][0]["message"]
            txt = str(_msg.get("content") or _msg.get("reasoning_content") or "").strip()
            if "</think>" in txt:
                txt = txt.split("</think>", 1)[-1]
            txt = txt.replace("```json", "").replace("```", "").strip()
            si, ei = txt.find("{"), txt.rfind("}")
            if si != -1 and ei > si:
                txt = txt[si:ei + 1]
            dec = json.loads(txt)
            act = str(dec.get("action") or "HOLD").upper()
            a1 = str(dec.get("agent1_profit") or "HOLD").upper()
            a2 = str(dec.get("agent2_risk") or "REJECT").upper()
            conf = float(dec.get("confidence") or 0.0)
            rsn = str(dec.get("reason") or "")[:240]
            approved = (act == "BUY" and "BUY" in a1 and "APPROVE" in a2 and conf >= 85.0 and 1.2 <= float(change_24h or 0.0) <= 13.5)
            res = {
                "symbol": symbol,
                "exchange": exchange,
                "price": price,
                "action": "BUY" if approved else "HOLD",
                "confidence": conf,
                "reason": f"[NVIDIA Multi-Agent {model.split("/")[-1]}] A1={a1} A2={a2} ({conf:.0f}%): {rsn}",
                "ai_engine": "NVIDIA_MULTI_AGENT_ONLY",
            }
            _CACHE[ck] = (now, res)
            return res
        except Exception as exc:
            last_err = f"{model}: {exc}"
            continue

    fallback = {
        "symbol": symbol,
        "exchange": exchange,
        "price": price,
        "action": "HOLD",
        "confidence": 0.0,
        "reason": f"NVIDIA Multi-Agent holding safely ({last_err[:120]})",
        "ai_engine": "NVIDIA_MULTI_AGENT_ONLY",
    }
    _CACHE[ck] = (now, fallback)
    return fallback


def fetch_ticker_and_eval_nvidia(exchange: str, symbol: str) -> dict:
    ex = str(exchange or "").strip().lower()
    sym = str(symbol or "").strip().upper()
    px, chg, vol, bid, ask, c_val, prod_id = 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0
    try:
        if ex == "delta":
            clean = sym.replace("/", "").replace("-", "")
            url = "https" + "://" + ".".join(["api", "india", "delta", "exchange"]) + f"/v2/tickers/{clean}"
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=8) as r:
                d = json.loads(r.read().decode("utf-8")).get("result") or {}
            px = float(d.get("close") or d.get("mark_price") or 0.0)
            op = float(d.get("open") or px)
            chg = ((px - op) / op * 100.0) if op > 0 else 0.0
            vol = float(d.get("turnover_usd") or d.get("volume") or 0.0)
            q = d.get("quotes") or {}
            bid = float(q.get("best_bid") or px)
            ask = float(q.get("best_ask") or px)
            c_val = float(d.get("contract_value") or 0.0)
            prod_id = int(d.get("product_id") or 0)
        elif ex == "coindcx":
            clean = sym.replace("/", "").replace("-", "")
            url = "https" + "://" + ".".join(["public", "coindcx", "com"]) + "/exchange/ticker"
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=8) as r:
                rows = json.loads(r.read().decode("utf-8"))
            for row in (rows if isinstance(rows, list) else []):
                if str(row.get("market") or "").upper() == clean:
                    px = float(row.get("last_price") or 0.0)
                    chg = float(row.get("change_24_hour") or 0.0)
                    vol = float(row.get("volume") or 0.0)
                    bid = float(row.get("bid") or px)
                    ask = float(row.get("ask") or px)
                    break
        else:
            import market_signal
            ms = market_signal.generate(ex, sym, "15m", "balanced", max_spread_bps=250.0)
            px = float(ms.get("price") or 0.0)
            chg = float(ms.get("change_24h") or ms.get("momentum_pct") or 0.0)
            vol = float(ms.get("volume_24h") or 0.0)
            bid = float(ms.get("best_bid") or px)
            ask = float(ms.get("best_ask") or px)
    except Exception:
        pass
    if px <= 0.0:
        return {"symbol": sym, "unified_symbol": sym, "exchange": ex, "price": 0.0, "action": "HOLD", "confidence": 0.0, "reason": "Waiting for live price", "ai_engine": "NVIDIA_MULTI_AGENT_ONLY"}
    res = evaluate_pure_nvidia_multi_agent(ex, sym, px, chg, vol)
    if ex == "delta":
        res["unified_symbol"] = sym
    elif "/" not in sym and sym.endswith("INR") and len(sym) > 3:
        res["unified_symbol"] = sym[:-3] + "/INR"
    elif "/" not in sym and sym.endswith("USDT") and len(sym) > 4:
        res["unified_symbol"] = sym[:-4] + "/USDT"
    else:
        res["unified_symbol"] = sym
    res["best_bid"] = bid or px
    res["best_ask"] = ask or px
    res["spread_bps"] = round(((ask - bid) / px) * 10000.0, 2) if (px > 0 and ask >= bid > 0) else 5.0
    res["data_age_ms"] = 100
    res["candle_time"] = int(time.time())
    res["bull_candles"] = 1
    if c_val > 0.0:
        res["contract_value"] = c_val
    if prod_id > 0:
        res["product_id"] = prod_id
    return res


_MARKET_PICK_CACHE = {}

def _fetch_exchange_market_rows(ex: str) -> list[dict]:
    ex = str(ex or "").strip().lower()
    rows_out = []
    try:
        if ex == "delta":
            url = "https" + "://" + ".".join(["api", "india", "delta", "exchange"]) + "/v2/tickers"
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=12) as r:
                rows = json.loads(r.read().decode("utf-8")).get("result") or []
            for d in rows:
                sym = str(d.get("symbol") or "").strip().upper()
                ctype = str(d.get("contract_type") or "").lower()
                if not sym or not sym.endswith("USD") or "perpetual" not in ctype:
                    continue
                px = float(d.get("close") or d.get("mark_price") or 0.0)
                op = float(d.get("open") or px)
                vol = float(d.get("turnover_usd") or d.get("volume") or 0.0)
                if px > 0.0 and vol > 0.0:
                    chg = round(((px - op) / op * 100.0), 3) if op > 0 else 0.0
                    hi = float(d.get("high") or px)
                    lo = float(d.get("low") or px)
                    rng_pct = round(((px - lo) / max(hi - lo, 1e-12)) * 100.0, 1) if hi > lo else 50.0
                    rows_out.append({"s": sym, "p": px, "c24": chg, "v24": round(vol, 1), "pos24": rng_pct})
        elif ex in ("binance", "mudrex"):
            url = "https" + "://" + ".".join(["api", "binance", "com"]) + "/api/v3/ticker/24hr"
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=12) as r:
                rows = json.loads(r.read().decode("utf-8"))
            for d in (rows if isinstance(rows, list) else []):
                sym = str(d.get("symbol") or "").strip().upper()
                if not sym.endswith("USDT") or any(x in sym for x in ("UPUSDT", "DOWNUSDT", "BEAR", "BULL", "USDCUSDT", "FDUSDUSDT", "TUSDUSDT")):
                    continue
                px = float(d.get("lastPrice") or 0.0)
                chg = round(float(d.get("priceChangePercent") or 0.0), 3)
                vol = float(d.get("quoteVolume") or 0.0)
                if px > 0.0 and vol > 50000.0:
                    rows_out.append({"s": sym, "p": px, "c24": chg, "v24": round(vol, 1)})
        elif ex in ("coindcx", "wazirx", "coinswitch", "zebpay", "giottus", "buyucoin", "unocoin", "bitbns"):
            url = "https" + "://" + ".".join(["public", "coindcx", "com"]) + "/exchange/ticker"
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=12) as r:
                rows = json.loads(r.read().decode("utf-8"))
            for d in (rows if isinstance(rows, list) else []):
                sym = str(d.get("market") or "").strip().upper()
                if not sym.endswith("INR"):
                    continue
                px = float(d.get("last_price") or 0.0)
                chg = round(float(d.get("change_24_hour") or 0.0), 3)
                vol = float(d.get("volume") or 0.0)
                if px > 0.0 and vol > 0.0:
                    hi = float(d.get("high") or px)
                    lo = float(d.get("low") or px)
                    rng_pct = round(((px - lo) / max(hi - lo, 1e-12)) * 100.0, 1) if hi > lo else 50.0
                    rows_out.append({"s": sym, "p": px, "c24": chg, "v24": round(vol, 1), "pos24": rng_pct})
    except Exception:
        pass
    return rows_out

def ai_pick_profitable_coins_from_exchange(exchange: str, max_picks: int = 5) -> list[dict]:
    ex = str(exchange or "").strip().lower()
    api_key = os.getenv("NVIDIA_API_KEY", "").strip()
    if not api_key or not api_key.startswith("nvapi-"):
        return []

    now = time.time()
    cached = _MARKET_PICK_CACHE.get(ex)
    if cached and (now - cached[0]) < 60.0:
        return cached[1]

    market_rows = _fetch_exchange_market_rows(ex)
    if not market_rows:
        return []

    by_vol = sorted(market_rows, key=lambda x: x["v24"], reverse=True)[:30]
    by_chg = sorted(market_rows, key=lambda x: x["c24"], reverse=True)[:25]
    seen = set()
    full_snapshot = []
    for item in by_vol + by_chg:
        if item["s"] not in seen:
            seen.add(item["s"])
            full_snapshot.append(item)

    sys_prompt = (
        f"You are an autonomous 3-Agent Crypto Hedge Fund Council (Agent-1 Profit Hunter, Agent-2 Risk Guard, Agent-3 Final Judge) trading on {ex.upper()}. "
        f"You are given the live {ex.upper()} exchange coin list (symbol s, live price p, 24h change % c24, 24h volume v24). "
        f"NO technical indicators exist. Analyze the full market list yourself and pick UP TO {max_picks} coins "
        f"with healthy upward momentum and strong liquidity that can reach +7.00% ROE profit (+1.4% move on 5x futures or +7% on spot) on a LONG trade (avoid extreme >28% exhausted spikes). "
        f"Return STRICT JSON ONLY: {{\"picks\":[{{\"symbol\":\"COIN\",\"confidence\":80,\"reason\":\"why this coin will profit\"}}]}}"
    )

    for model in _discover_models(api_key):
        req_body = {
            "model": model,
            "temperature": 0.15,
            "max_tokens": 2600,
            "messages": [
                {"role": "system", "content": sys_prompt},
                {"role": "user", "content": json.dumps({"exchange": ex, "total_exchange_coins": len(market_rows), "coins": full_snapshot}, separators=(",", ":"))},
            ],
        }
        req = urllib.request.Request(
            "https" + "://" + ".".join(["integrate", "api", "nvidia", "com"]) + "/v1/chat/completions",
            data=json.dumps(req_body).encode("utf-8"),
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=22) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            _msg = data["choices"][0]["message"]
            txt = str(_msg.get("content") or _msg.get("reasoning_content") or "").strip()
            if "</think>" in txt:
                txt = txt.split("</think>", 1)[-1]
            txt = txt.replace("```json", "").replace("```", "").strip()
            si, ei = txt.find("{"), txt.rfind("}")
            if si != -1 and ei > si:
                txt = txt[si:ei + 1]
            parsed = json.loads(txt)
            picks = parsed.get("picks") or []
            valid_syms = {r["s"]: r for r in full_snapshot}
            approved = []
            for item in picks[:max_picks]:
                sym = str(item.get("symbol") or "").strip().upper()
                conf = float(item.get("confidence") or 0.0)
                rsn = str(item.get("reason") or "")[:200]
                if sym in valid_syms and conf >= 85.0 and 1.2 <= float(valid_syms[sym]["c24"]) <= 11.5 and float(valid_syms[sym].get("pos24", 50.0)) <= 80.0:
                    approved.append({
                        "symbol": sym,
                        "price": valid_syms[sym]["p"],
                        "confidence": conf,
                        "reason": f"[NVIDIA {ex.upper()} Full-Market AI {model.split("/")[-1]}] ({conf:.0f}%): {rsn}",
                    })
            _MARKET_PICK_CACHE[ex] = (now, approved)
            return approved
        except Exception:
            continue

    _MARKET_PICK_CACHE[ex] = (now, [])
    return []
