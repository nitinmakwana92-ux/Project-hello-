from __future__ import annotations
import json
import os
import time
import urllib.request

_CACHE = {}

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

    models = [
        "nvidia/llama-3.3-nemotron-super-49b-v1.5",
        "meta/llama-4-maverick-17b-128e-instruct",
        "qwen/qwen3-235b-a22b",
        "deepseek-ai/deepseek-v3.2",
        "nvidia/nemotron-3-nano-30b-a3b",
    ]
    for model in models:
        req_body = {
            "model": model,
            "temperature": 0.1,
            "max_tokens": 220,
            "messages": [
                {"role": "system", "content": sys_prompt},
                {"role": "user", "content": json.dumps(payload, separators=(",", ":"))},
            ],
        }
        req = urllib.request.Request(
            'https://integrate.api.nvidia.com/v1/chat/completions',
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
            txt = data["choices"][0]["message"]["content"].strip()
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
        except Exception:
            continue

    fallback = {
        "symbol": symbol,
        "exchange": exchange,
        "price": price,
        "action": "HOLD",
        "confidence": 0.0,
        "reason": "NVIDIA Multi-Agent API unreachable — holding safely (zero indicator fallback)",
        "ai_engine": "NVIDIA_MULTI_AGENT_ONLY",
    }
    _CACHE[ck] = (now, fallback)
    return fallback
