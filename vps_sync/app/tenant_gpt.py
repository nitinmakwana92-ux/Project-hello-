"""Authenticated bot-gated local AI analysis. Never submits trades."""
import json
import os
import urllib.error
import urllib.request

import market_signal
import tenant_bot
import tenant_orders


def analyze(token, device, payload):
    customer_id = tenant_bot._current_customer(token, device)
    if not isinstance(payload, dict):
        payload = {}

    symbol = str(payload.get("symbol") or "BTCUSD").strip().upper()
    exchange = str(payload.get("exchange") or "delta").strip().lower()
    timeframe = str(payload.get("timeframe") or "1m").strip()

    def bot_is_on():
        with tenant_bot.auth.db() as connection:
            row = connection.execute(
                """SELECT 1 FROM tenant_bot_configs
                   WHERE customer_id=? AND enabled=1 AND execution_enabled=1 LIMIT 1""",
                (customer_id,),
            ).fetchone()
        return bool(row) and tenant_bot.GLOBAL_EXECUTION and not tenant_bot._customer_emergency_stop(customer_id)

    if not bot_is_on():
        raise tenant_orders.OrderError(403, "Bot OFF - AI OFF")

    prompt = str(payload.get("prompt") or "").strip()
    sig = {}
    try:
        sig = market_signal.generate(exchange, symbol, timeframe, "balanced")
    except Exception:
        sig = {}

    if not prompt:
        prompt = f"Analyze {symbol} ({timeframe}) on {exchange}. Market facts: " + json.dumps(sig, separators=(",", ":"))
    if len(prompt) > 2000:
        prompt = prompt[:2000]

    model = os.environ.get("LOCAL_AI_MODEL", "qwen3:0.6b").strip()
    body = json.dumps({
        "model": model,
        "prompt": (
            "Provide concise 2-line crypto trading analysis (Action: BUY/SELL/HOLD, Confidence %, Reason) using these facts. "
            "Never claim an order was executed.\n\n" + prompt
        ),
        "stream": False,
        "think": False,
        "options": {"num_predict": 110}
    }).encode("utf-8")

    request = urllib.request.Request(
        "http://127.0.0.1:11434/api/generate",
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST"
    )

    ai_text = ""
    try:
        with urllib.request.urlopen(request, timeout=12) as response:
            data = json.load(response)
            ai_text = str(data.get("response") or "").strip()
            if "</think>" in ai_text:
                ai_text = ai_text.split("</think>", 1)[-1].strip()
    except Exception:
        ai_text = ""

    action = str(sig.get("action") or "HOLD").upper()
    conf = float(sig.get("confidence") or 50.0)
    reason = str(sig.get("reason") or "Live market scan active")
    if not ai_text:
        ai_text = f"Signal: {action} ({conf:.1f}%) - {reason}"

    return {
        "status": "ok",
        "ai_enabled": True,
        "mode": "ANALYSIS_ONLY",
        "execution_enabled": False,
        "provider": "LOCAL_OLLAMA",
        "model": model,
        "symbol": symbol,
        "action": action,
        "confidence": conf,
        "analysis": ai_text
    }
