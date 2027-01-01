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
        "can reliably reach +7.00% ROE profit without getting stuck in a pump-and-dump. "
        "Return STRICT JSON ONLY: {\"agent1_profit\":\"BUY|HOLD\",\"agent2_risk\":\"APPROVE|REJECT\",\"action\":\"BUY|HOLD\",\"confidence\":85,\"reason\":\"short reason\"}"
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
            approved = (act == "BUY" and a1 == "BUY" and a2 == "APPROVE" and conf >= 80.0)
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
