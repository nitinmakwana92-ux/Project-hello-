import json
import os
import time
import threading
import tenant_orders

STATE_FILE = "/var/lib/trading-server/ai/ai_state.json"
MAX_AGE_MS = 300000

_WD_CACHE = {"ts": 0.0, "data": {"vps_ok": True, "services": {"trading-server": "active", "nitin-tenant-bot": "active", "nitin-bearish-bot": "active", "nitin-watchdog": "active"}, "code_bugs": [], "bot_diagnostics": []}}
_WD_LOCK = threading.Lock()

def _refresh_wd_async():
    try:
        import tenant_bot
        d = tenant_bot._build_watchdog_health(4)
        if isinstance(d, dict):
            with _WD_LOCK:
                _WD_CACHE["data"] = d
                _WD_CACHE["ts"] = time.time()
    except Exception:
        pass

def get_cached_watchdog_health():
    now = time.time()
    if now - _WD_CACHE["ts"] > 30.0:
        _WD_CACHE["ts"] = now
        threading.Thread(target=_refresh_wd_async, daemon=True).start()
    with _WD_LOCK:
        return dict(_WD_CACHE["data"])

def current_signal():
    try:
        if not os.path.isfile(STATE_FILE):
            raise tenant_orders.OrderError(503, "AI signal unavailable")

        with open(STATE_FILE, "r", encoding="utf-8") as f:
            s = json.load(f)

        if not isinstance(s, dict) or s.get("status") != "ok":
            raise tenant_orders.OrderError(503, "Invalid AI signal")

        action = str(s.get("action", "")).upper()
        if action not in ("BUY", "SELL", "HOLD"):
            raise tenant_orders.OrderError(503, "Invalid AI action")

        generated = int(s.get("generated_at") or 0)
        age = int(time.time() * 1000) - generated
        if generated <= 0 or age < -60000 or age > MAX_AGE_MS:
            raise tenant_orders.OrderError(503, "AI signal stale")

        if s.get("execution_enabled") is not False:
            raise tenant_orders.OrderError(503, "AI execution mode rejected")

        return {
            "status": "ok",
            "mode": "SIGNAL_ONLY",
            "execution_enabled": False,
            "exchange": s.get("exchange"),
            "symbol": s.get("symbol"),
            "interval": s.get("interval"),
            "action": action,
            "confidence": s.get("confidence"),
            "price": s.get("price"),
            "rsi14": s.get("rsi14"),
            "ema9": s.get("ema9"),
            "ema21": s.get("ema21"),
            "reason": s.get("reason"),
            "candle_time": s.get("candle_time"),
            "generated_at": generated,
            "age_ms": age,
            "watchdog_health": get_cached_watchdog_health(),
        }
    except tenant_orders.OrderError:
        raise
    except Exception as e:
        raise tenant_orders.OrderError(503, f"AI signal error: {e}")

threading.Thread(target=_refresh_wd_async, daemon=True).start()
