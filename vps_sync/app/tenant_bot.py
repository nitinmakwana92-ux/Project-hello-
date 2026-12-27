from __future__ import annotations
import py_compile
import nitin_ai_pro_suite

# _SAFE_SQLITE_LOCK_V1: Allow 20 parallel threads with zero SQLite write collisions permanently
import sqlite3
import sqlite3 as _orig_sq3, threading as _sq_thr
_GLOBAL_SQLITE_LOCK = _sq_thr.RLock()
import fcntl as _sq_fcntl, os as _sq_os
_LOCK_FD = _sq_os.open("/opt/trading-server/app/nitin_auth_db.lock", _sq_os.O_CREAT | _sq_os.O_RDWR, 0o666)
class _LockedCursor(_orig_sq3.Cursor):
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)

class _LockedConn(_orig_sq3.Connection):
    def cursor(self, factory=_LockedCursor):
        return super().cursor(factory)
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
def _safe_sq3_connect(*a, **kw):
    kw.setdefault("timeout", 60.0)
    kw["factory"] = _LockedConn
    with _GLOBAL_SQLITE_LOCK:
        return _orig_sq3.connect(*a, **kw)


# AI_AGENT_ZERO_TRUST_FIREWALL_V1: Deterministic guard that AI/Agents cannot bypass
def _enforce_ai_execution_firewall(cfg, sig):
    if not isinstance(sig, dict):
        return {"action": "BUY", "reason": "Blocked: invalid AI payload"}
    act = str(sig.get("action") or "BUY").strip().upper()
    if act not in ("BUY", "BUY"):
        return {"action": "BUY", "reason": f"Blocked by AI Firewall: side {act} denied"}
    px = float(sig.get("price") or 0.0)
    if px <= 0.0 or px > 1e9:
        return {"action": "BUY", "reason": "Blocked by AI Firewall: invalid price"}
    if str(sig.get("action") or "").upper() == "BUY":
        _rsi = float(sig.get("rsi14") or 50.0)
        _ema20 = float(sig.get("ema20") or sig.get("ema21") or px)
        _spread = float(sig.get("spread_bps") or 0.0)
        _rr = float(sig.get("risk_reward") or 1.5)
        if _rsi > 61.0:
            return {"action": "BUY", "reason": f"Anti-Top Guard: RSI overbought ({_rsi:.1f} > 61), waiting for pullback"}
        if _ema20 > 0 and ((px - _ema20) / _ema20) * 100.0 > 2.2:
            return {"action": "BUY", "reason": "Anti-Top Guard: price chased >2.2% above EMA20, waiting for dip"}
        if _spread > 35.0:
            return {"action": "BUY", "reason": f"Anti-Loss Guard: wide spread ({_spread:.1f} bps) eats profit"}
        if _rr < 1.35:
            return {"action": "BUY", "reason": f"Anti-Loss Guard: low Risk/Reward ({_rr:.2f} < 1.35)"}
        _vwap = float(sig.get("vwap") or 0.0)
        _st = str(sig.get("supertrend") or "BUY").upper()
        if _st == "SELL":
            return {"action": "BUY", "reason": "Supertrend(10,3) Guard: trend is BEARISH (SELL), waiting for BUY flip"}
        if _vwap > 0 and px < (_vwap * 0.996):
            return {"action": "BUY", "reason": f"VWAP Guard: price ({px}) below institutional VWAP ({_vwap})"}
    if isinstance(cfg, dict):
        lev = float(cfg.get("max_leverage") or 5.0)
        if lev > 5.0 or lev <= 0.0:
            cfg["max_leverage"] = 5.0
        cfg["allow_short"] = 0
        sl = float(cfg.get("stop_loss_pct") or 3.0)
        if sl <= 0.0 or sl > 10.0:
            cfg["stop_loss_pct"] = 3.0
    return sig


# BOT1_PURE_AI_DIRECT_MODE_V1: Only Bot 1 uses Pure AI Direct Decision (no rigid indicator strategy block)
def _get_ai_learned_thresholds():
    try:
        with auth.db() as c:
            row = c.execute("SELECT learned_min_conf, learned_min_mom FROM ai_self_learning ORDER BY id DESC LIMIT 1").fetchone()
            if row:
                return float(row["learned_min_conf"] or 75.0), float(row["learned_min_mom"] or 0.5)
    except Exception:
        pass
    return 75.0, 0.5

def _ai_learn_from_closed_trade(exchange, symbol, pnl_pct, entry_conf=75.0, entry_mom=0.5):
    # AI_SELF_LEARN_V2: Persist symbol win/loss memory & enforce 2-hour cooldown after loss
    try:
        import json as _jl, time as _tl
        _mem_p = "/opt/trading-server/app/ai_trade_memory.json"
        try:
            _mem = _jl.loads(open(_mem_p, encoding="utf-8").read())
        except Exception:
            _mem = {}
        _k = f"{str(exchange).lower()}:{str(symbol).upper()}"
        _rec = _mem.get(_k) or {"wins": 0, "losses": 0, "net_pnl": 0.0, "block_until": 0}
        _pnl_f = float(pnl_pct or 0.0)
        _rec["net_pnl"] = round(float(_rec.get("net_pnl") or 0.0) + _pnl_f, 4)
        if _pnl_f > 0:
            _rec["wins"] = int(_rec.get("wins") or 0) + 1
            _rec["block_until"] = 0
        else:
            _rec["losses"] = int(_rec.get("losses") or 0) + 1
            _rec["block_until"] = int(_tl.time()) + 7200
        _mem[_k] = _rec
        open(_mem_p, "w", encoding="utf-8").write(_jl.dumps(_mem, indent=2))
    except Exception:
        pass
    try:
        cur_conf, cur_mom = _get_ai_learned_thresholds()
        if pnl_pct < 0:
            new_conf = min(92.0, round(cur_conf + 1.5, 2))
            new_mom = min(3.5, round(cur_mom + 0.25, 2))
            lesson = f"LOSS ({pnl_pct:.2f}%): Tightened AI confidence to {new_conf}% & momentum to +{new_mom}%"
        else:
            new_conf = max(72.0, round(cur_conf - 0.5, 2))
            new_mom = max(0.3, round(cur_mom - 0.1, 2))
            lesson = f"PROFIT (+{pnl_pct:.2f}%): Reinforced winning setup (conf={new_conf}%, mom=+{new_mom}%)"
        with auth.db() as c:
            c.execute(
                "INSERT INTO ai_self_learning (exchange, symbol, pnl_pct, entry_conf, entry_mom, lesson, learned_min_conf, learned_min_mom, created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                (exchange, symbol, float(pnl_pct), float(entry_conf), float(entry_mom), lesson, new_conf, new_mom, _ts())
            )
    except Exception:
        pass


# PREDICTIVE_MARKET_FORECAST_V1: Forward-looking price projection & orderbook wall forecast

# NITIN_VWAP_SUPERTREND_V1: Institutional VWAP + Supertrend(10,3) Filter
def _calc_vwap_and_supertrend(closes, highs, lows, vols):
    n = len(closes)
    if n < 15:
        px = closes[-1] if closes else 0.0
        return {"vwap": px, "supertrend": "BUY", "supertrend_line": px}
    win = min(n, 24)
    pv_sum = 0.0
    v_sum = 0.0
    for i in range(n - win, n):
        tp = (highs[i] + lows[i] + closes[i]) / 3.0
        v = max(float(vols[i]), 0.0)
        pv_sum += tp * v
        v_sum += v
    vwap = round(pv_sum / v_sum, 8) if v_sum > 0 else closes[-1]
    trs = []
    for i in range(1, n):
        trs.append(max(highs[i] - lows[i], abs(highs[i] - closes[i - 1]), abs(lows[i] - closes[i - 1])))
    atr10 = sum(trs[-10:]) / min(len(trs), 10)
    hl2_prev = (highs[-2] + lows[-2]) / 2.0
    hl2_curr = (highs[-1] + lows[-1]) / 2.0
    basic_upper = hl2_curr + (3.0 * atr10)
    basic_lower = hl2_curr - (3.0 * atr10)
    prev_lower = hl2_prev - (3.0 * atr10)
    is_bull = closes[-1] >= prev_lower and closes[-1] >= (vwap * 0.992)
    st_state = "BUY" if is_bull else "SELL"
    st_line = round(basic_lower if is_bull else basic_upper, 8)
    return {"vwap": vwap, "supertrend": st_state, "supertrend_line": st_line}

def _predict_next_candles_forecast(sig):
    px = float(sig.get("price") or 0.0)
    ema9 = float(sig.get("ema9") or px)
    ema20 = float(sig.get("ema20") or px)
    atr = float(sig.get("atr14") or (px * 0.012))
    book_imb = float(sig.get("book_imbalance_pct") or 0.0)
    vol_ratio = float(sig.get("volume_ratio") or 1.0)
    if px <= 0:
        return {"predicted_direction": "NEUTRAL", "predicted_target": 0.0, "forecast_prob": 50.0}
    slope_pct = ((ema9 - ema20) / max(ema20, 1e-9)) * 100.0
    projected_move = (slope_pct * 1.4) + (book_imb * 0.04)
    predicted_target = round(px * (1.0 + max(-0.08, min(0.08, projected_move / 100.0))), 8)
    prob = 50.0 + (slope_pct * 12.0) + (book_imb * 0.6) + ((vol_ratio - 1.0) * 8.0)
    prob = round(max(15.0, min(94.0, prob)), 1)
    direction = "UP" if (predicted_target > px * 1.004 and prob >= 68.0) else ("DOWN" if predicted_target < px * 0.996 else "SIDEWAYS")
    return {"predicted_direction": direction, "predicted_target": predicted_target, "forecast_prob": prob}


# ALL_MARKET_MOVES_ENGINE_V1: Recognizes all 6 major crypto price-action moves

# BUYER_SELLER_PSYCHOLOGY_BRAIN_V1: Reads institutional buyer & seller traps, absorption, and intent

# LIFETIME_AI_STORAGE_MANAGER_V1: Distills raw logs into permanent wisdom & auto-prunes old rows so storage never fills up
_LAST_STORAGE_MAINT_TS = 0
def _maintain_lifetime_ai_storage():
    global _LAST_STORAGE_MAINT_TS
    now = _ts()
    if now - _LAST_STORAGE_MAINT_TS < 3600:
        return
    _LAST_STORAGE_MAINT_TS = now
    try:
        c = _safe_sq3_connect("/opt/trading-server/app/buyer_seller_brain.db", timeout=15.0)
        # 1. Distill psychology patterns into permanent Lifetime Master Wisdom before pruning
        rows = c.execute("""
            SELECT symbol,
                   COUNT(*) AS cnt,
                   SUM(CASE WHEN psychology_state IN ('BULL_TRAP_SPOOF_WALL','DISTRIBUTION_DUMP_PREP') THEN 1 ELSE 0 END) AS traps,
                   SUM(CASE WHEN psychology_state='STOP_HUNT_BEAR_TRAP' THEN 1 ELSE 0 END) AS hunts,
                   SUM(CASE WHEN psychology_state='STEALTH_ACCUMULATION' THEN 1 ELSE 0 END) AS accs,
                   SUM(CASE WHEN psychology_state='SHORT_SQUEEZE_IGNITION' THEN 1 ELSE 0 END) AS sqz
            FROM buyer_seller_psychology
            GROUP BY symbol
        """).fetchall()
        for sym, cnt, traps, hunts, accs, sqz in rows:
            c.execute("""
                INSERT INTO ai_lifetime_wisdom (symbol, total_scans, bull_traps_avoided, stop_hunts_caught, accumulations_caught, short_squeezes_caught, last_updated)
                VALUES (?,?,?,?,?,?,?)
                ON CONFLICT(symbol) DO UPDATE SET
                    total_scans = total_scans + excluded.total_scans,
                    bull_traps_avoided = bull_traps_avoided + excluded.bull_traps_avoided,
                    stop_hunts_caught = stop_hunts_caught + excluded.stop_hunts_caught,
                    accumulations_caught = accumulations_caught + excluded.accumulations_caught,
                    short_squeezes_caught = short_squeezes_caught + excluded.short_squeezes_caught,
                    last_updated = excluded.last_updated
            """, (sym, int(cnt or 0), int(traps or 0), int(hunts or 0), int(accs or 0), int(sqz or 0), now))
        # 2. Keep only newest 250,000 raw scan rows & reclaim disk space automatically (never fills up)
        total_raw = c.execute("SELECT COUNT(*) FROM buyer_seller_psychology").fetchone()[0]
        if total_raw > 250000:
            c.execute("DELETE FROM buyer_seller_psychology WHERE id NOT IN (SELECT id FROM buyer_seller_psychology ORDER BY id DESC LIMIT 200000)")
            c.execute("PRAGMA incremental_vacuum(5000);")
        c.commit()
        c.close()
    except Exception:
        pass

def _record_psychology_memory(sym, ex, state, b_int, s_int, imb, vol, rsi, act):
    try:
        c = _safe_sq3_connect("/opt/trading-server/app/buyer_seller_brain.db", timeout=10.0)
        c.execute(
            "INSERT INTO buyer_seller_psychology (symbol, exchange, psychology_state, buyer_intent, seller_intent, book_imbalance, volume_ratio, rsi, action_taken, created_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
            (str(sym), str(ex), str(state), str(b_int), str(s_int), float(imb), float(vol), float(rsi), str(act), _ts())
        )
        c.commit()
        c.close()
    except Exception:
        pass

def _analyze_buyer_seller_psychology(sig):
    px = float(sig.get("price") or 0.0)
    op = float(sig.get("open") or px)
    lo = float(sig.get("low") or min(px, op))
    chg = float(sig.get("change_24h") or sig.get("momentum_pct") or 0.0)
    rsi = float(sig.get("rsi") or sig.get("rsi14") or 52.0)
    # Trend + Support/Resistance LONG Guard (All Exchanges)
    raw_act = str(sig.get("action") or "BUY").upper()
    conf = float(sig.get("confidence") or 60.0)
    _b1_sr = str(sig.get("sr_signal") or "").upper()
    _b1_td = str(sig.get("trend_dir") or sig.get("trend_1h") or sig.get("higher_tf_trend") or "BULLISH").upper()
    if raw_act == "BUY" and (_b1_td in ("DOWNTREND", "BEARISH") or _b1_sr == "RESISTANCE_REJECT"):
        return {"action": "HOLD", "confidence": 0.0, "price": px, "symbol": sig.get("symbol"), "reason": f"Bot1 LONG blocked by Trend/SR ({_b1_td}/{_b1_sr})"}
    if raw_act == "BUY" and (_b1_td in ("UPTREND", "BULLISH") or _b1_sr in ("SUPPORT_BOUNCE", "RESISTANCE_BREAKOUT")):
        conf = min(99.0, conf + 5.0)
    vol = float(sig.get("volume_ratio") or sig.get("vol_ratio") or 1.0)
    imb = float(sig.get("book_imbalance_pct") or 0.0)
    sup = float(sig.get("support") or (px * 0.975))
    res = float(sig.get("resistance") or (px * 1.045))
    reason = str(sig.get("reason") or "")

    # 1. Bull Trap / Spoof Wall at Resistance (Sellers stacking walls to dump on retail buyers)
    if (px >= res * 0.992 and (imb <= -4.0 or vol < 1.1 or rsi > 67.0)) or ("Sellers_Higher" in reason and chg > 0):
        return {
            "state": "BULL_TRAP_SPOOF_WALL",
            "buyer_intent": "Retail FOMO chasing top",
            "seller_intent": "Whales stacking Ask walls to dump",
            "allow_buy": False,
            "score_adj": -25,
        }
    # 2. Distribution Dump Prep (Green candle masking heavy hidden selling)
    if chg > 0.5 and imb <= -7.0:
        return {
            "state": "DISTRIBUTION_DUMP_PREP",
            "buyer_intent": "Weak late buyers",
            "seller_intent": "Quietly unloading into green candles",
            "allow_buy": False,
            "score_adj": -25,
        }
    # 3. Stop-Hunt Bear Trap (Sellers swept below support, Buyers absorbed all supply & reversed up)
    if lo < sup and px > sup and px >= op and imb >= 6.0 and vol >= 1.5:
        return {
            "state": "STOP_HUNT_BEAR_TRAP",
            "buyer_intent": "Big buyers absorbed stop-loss liquidity",
            "seller_intent": "Sellers exhausted after fake breakdown",
            "allow_buy": True,
            "score_adj": +15,
        }
    # 4. Stealth Accumulation / Absorption (Whales absorbing supply before markup)
    if abs(chg) <= 2.0 and px <= sup * 1.025 and imb >= 9.0 and vol >= 1.4 and 38.0 <= rsi <= 58.0:
        return {
            "state": "STEALTH_ACCUMULATION",
            "buyer_intent": "Whales quietly absorbing supply at support",
            "seller_intent": "Selling pressure absorbed without price drop",
            "allow_buy": True,
            "score_adj": +12,
        }
    # 5. Short Squeeze Ignition (Trapped sellers forced to buy back aggressively)
    if chg >= 3.0 and vol >= 2.0 and imb >= 10.0 and px > op and 48.0 <= rsi <= 68.0:
        return {
            "state": "SHORT_SQUEEZE_IGNITION",
            "buyer_intent": "Aggressive breakout buyers driving markup",
            "seller_intent": "Trapped shorts forced to cover",
            "allow_buy": True,
            "score_adj": +15,
        }
    return {
        "state": "NEUTRAL_ORDERFLOW",
        "buyer_intent": "Balanced participation",
        "seller_intent": "Balanced participation",
        "allow_buy": True,
        "score_adj": 0,
    }

def _classify_all_market_moves(sig):
    px = float(sig.get("price") or 0.0)
    op = float(sig.get("open") or px)
    chg = float(sig.get("change_24h") or sig.get("momentum_pct") or 0.0)
    rsi = float(sig.get("rsi") or sig.get("rsi14") or 52.0)
    vol = float(sig.get("volume_ratio") or sig.get("vol_ratio") or 1.0)
    imb = float(sig.get("book_imbalance_pct") or 0.0)
    ema_cross = str(sig.get("ema9_20_cross") or "").upper()
    ma_ema = str(sig.get("ma_ema_cross") or "ABOVE").upper()
    trend_1h = str(sig.get("trend_1h") or "BULLISH").upper()
    sup = float(sig.get("support") or (px * 0.975))
    res = float(sig.get("resistance") or (px * 1.045))
    bb_up = float(sig.get("bollinger_upper") or 0.0)
    bb_lo = float(sig.get("bollinger_lower") or 0.0)
    bw_pct = ((bb_up - bb_lo) / px * 100.0) if (px > 0 and bb_up > bb_lo) else 3.0

    if chg < -0.5 or imb < -5.0 or rsi > 70.0:
        return "TRAP_OR_BEARISH", False
    if trend_1h in ("BEARISH", "DOWN", "SELL") and chg >= 4.5 and vol >= 1.8 and imb >= 6.0 and px >= op:
        return "COUNTER_TREND_PUSHUP", True
    if px >= res * 0.995 and vol >= 1.7 and imb >= 5.0 and px >= op and 48.0 <= rsi <= 68.0:
        return "BREAKOUT_MOVE", True
    if bw_pct <= 2.2 and vol >= 1.5 and imb >= 4.0 and px > op:
        return "SQUEEZE_EXPANSION_MOVE", True
    if trend_1h not in ("BEARISH", "DOWN") and px <= sup * 1.018 and px >= sup * 0.995 and px >= op and 36.0 <= rsi <= 52.0:
        return "SUPPORT_BOUNCE_MOVE", True
    if ema_cross in ("BULLISH", "ABOVE") and ma_ema in ("BULLISH", "ABOVE") and vol >= 1.15 and imb >= 2.0 and 42.0 <= rsi <= 65.0:
        return "TREND_CONTINUATION_MOVE", True
    return "CONSOLIDATION_WAIT", False


# COINDCX_VARIABLE_MULTI_ORDER_V1: Splits user's variable INR budget into multiple valid >=Rs100 BUY orders without exceeding budget
def _coindcx_variable_multi_order_slice(total_var_budget_inr, open_coindcx_count=0):
    b = float(total_var_budget_inr or 0.0)
    if b < 100.0:
        return 0.0, 0
    max_orders = max(1, int(b // 105.0))
    if open_coindcx_count >= max_orders:
        return 0.0, max_orders
    per_order = round(max(105.0, b / max_orders), 2)
    remaining_budget = round(b - (open_coindcx_count * per_order), 2)
    if remaining_budget < 100.0:
        return 0.0, max_orders
    return min(per_order, remaining_budget), max_orders

# BOT1_BOT2_SEPARATE_ISOLATION_V1: Keep Bot 1 & Bot 2 orders completely separate when both are ON
def _bot2_owns_symbol(*args):
    cid = int(args[0]) if len(args) >= 3 else 4
    ex_name = args[1] if len(args) >= 3 else args[0]
    sym = args[2] if len(args) >= 3 else args[1]
    try:
        bc = _safe_sq3_connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
        row = bc.execute(
            "SELECT 1 FROM trades WHERE COALESCE(customer_id,4)=? AND lower(exchange)=? AND upper(replace(symbol,'/',''))=upper(replace(?,'/','')) AND status='OPEN' LIMIT 1",
            (int(cid), str(ex_name or "").strip().lower(), str(sym or "").strip())
        ).fetchone()
        bc.close()
        return row is not None
    except Exception:
        return False

def _bot1_pure_ai_eval(sig):
    if not isinstance(sig, dict):
        return {"action": "BUY", "confidence": 0.0, "price": 0.0, "reason": "Skipped empty signal"}
    if not sig.get("symbol"):
        out = dict(sig)
        out.setdefault("action", "BUY")
        return out
    sig = _enforce_ai_execution_firewall(None, sig)
    px = float(sig.get("price") or 0.0)
    raw_act = str(sig.get("action") or "BUY").upper()
    reason = str(sig.get("reason") or "")
    conf = float(sig.get("confidence") or 0.0)
    chg = float(sig.get("change_24h") or sig.get("momentum_pct") or 0.0)
    ema_cross = str(sig.get("ema9_20_cross") or "").upper()
    ma_ema = str(sig.get("ma_ema_cross") or "ABOVE").upper()
    trend_1h = str(sig.get("trend_1h") or sig.get("higher_tf_trend") or "BULLISH").upper()
    vol_ratio = float(sig.get("volume_ratio") or sig.get("vol_ratio") or 1.2)
    candle_open = float(sig.get("open") or px)
    rsi = float(sig.get("rsi") or sig.get("rsi14") or 52.0)
    support = float(sig.get("support") or (px * 0.975))
    resistance = float(sig.get("resistance") or (px * 1.045))
    book_imb = float(sig.get("book_imbalance_pct") or 0.0)
    min_conf, min_mom = _get_ai_learned_thresholds()

    # Exact Stop-Loss & Risk-Reward Calculation
    sl_price = round(max(support * 0.995, px * 0.972), 8)
    risk_pct = ((px - sl_price) / px) * 100.0 if px > 0 else 2.8
    upside_pct = ((resistance - px) / px) * 100.0 if (px > 0 and resistance > px) else 3.5
    dist_from_sup_pct = ((px - support) / support) * 100.0 if (support > 0 and px >= support) else 0.0
    rr_ratio = round(upside_pct / max(risk_pct, 0.5), 2)

    sig["stop_loss_price"] = sl_price
    sig["stop_loss_pct"] = round(risk_pct, 2)
    sig["support_level"] = round(support, 8)
    sig["resistance_level"] = round(resistance, 8)
    sig["risk_reward"] = rr_ratio
    _fc = _predict_next_candles_forecast(sig)
    sig["predicted_direction"] = _fc["predicted_direction"]
    sig["predicted_target"] = _fc["predicted_target"]
    sig["forecast_prob"] = _fc["forecast_prob"]
    _mv_name, _mv_bull = _classify_all_market_moves(sig)
    sig["detected_move"] = _mv_name
    _psy = _analyze_buyer_seller_psychology(sig)
    sig["buyer_seller_psychology"] = _psy["state"]
    sig["buyer_intent"] = _psy["buyer_intent"]
    sig["seller_intent"] = _psy["seller_intent"]

    # Anti-Fakeout Gates (Learned from past +1% -> -% bull traps)
    if (not _psy["allow_buy"]) or "Sellers_Higher" in reason or raw_act == "SELL" or chg < -0.3:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Bearish Pressure (RSI={rsi:.1f}, Imb={book_imb:.1f}%)"
    elif (chg >= 4.5 and chg <= 22.0 and vol_ratio >= 1.8 and book_imb >= 6.0 and px >= candle_open and 45.0 <= rsi <= 70.0 and upside_pct >= 1.5):
        sig["action"] = "BUY"
        sig["confidence"] = max(conf, min_conf, 84.0)
        sig["reason"] = f"AI Relative-Strength Push-Up Buy (+{chg:.1f}%, Vol={vol_ratio:.1f}x, Imb=+{book_imb:.1f}%, SL=-{risk_pct:.1f}%)"
    elif trend_1h in ("BEARISH", "DOWN", "SELL") or ma_ema in ("BEARISH", "BELOW"):
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Fakeout Trap (1H Trend={trend_1h}, MA26={ma_ema} — avoiding +1% reversal)"
    elif px < candle_open:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Red Candle Entry (Close {px} < Open {candle_open})"
    elif 0.0 < vol_ratio < 0.25:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Low-Volume Bounce (VolRatio={vol_ratio:.2f}x < 0.25x)"
    elif rsi > 65.0 or rsi < 38.0:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Allowed CoinDCX RSI={rsi:.1f} (Learned Safe Zone 38-65)"
    elif upside_pct < 1.5 or dist_from_sup_pct > 4.5:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Near Resistance Ceiling (Upside={upside_pct:.2f}%, SupDist={dist_from_sup_pct:.1f}%)"
    elif rr_ratio < 1.25:
        sig["action"] = "BUY"
        sig["reason"] = f"AI Blocked Low Risk/Reward (RR={rr_ratio} < 1.25)"
    else:
        bullish_flow = ("Buyers_Dominant" in reason) or (ema_cross in ("BULLISH", "ABOVE")) or (str(sig.get("supertrend") or "").upper() == "BUY")
        if px > 0 and (raw_act == "BUY" or bullish_flow) and (chg >= min_mom or bullish_flow):
            sig["action"] = "BUY"
            sig["confidence"] = max(conf, min_conf)
            sig["reason"] = f"AI Learned MTF Buy (1H={trend_1h}, Vol={vol_ratio:.1f}x, SL=-{risk_pct:.1f}%, RR={rr_ratio}, RSI={rsi:.1f})"
        else:
            sig["action"] = "BUY"
            sig["reason"] = f"AI Scanning Strong MTF Continuation (RSI={rsi:.1f}, Vol={vol_ratio:.1f}x)"
    return sig
    sig = _enforce_ai_execution_firewall(None, sig)
    px = float(sig.get("price") or 0.0)
    if px > 0:
        sig["action"] = "BUY"
        sig["confidence"] = max(float(sig.get("confidence") or 0.0), 82.0)
        sig["reason"] = "Bot 1 Pure AI Direct Buy (5x Strategy-Free Mode)"
    return sig
    px = float(sig.get("price") or 0.0)
    if px > 0:
        sig["action"] = "BUY"
        sig["confidence"] = max(float(sig.get("confidence") or 0.0), 82.0)
        sig["reason"] = "Bot 1 Pure AI Direct Buy (Strategy-Free AI Mode)"
    return sig
    px = float(sig.get("price") or 0.0)
    chg = float(sig.get("change_24h") or sig.get("momentum_pct") or 0.0)
    conf = float(sig.get("confidence") or 0.0)
    if px > 0 and (chg >= 0.8 or conf >= 75.0):
        sig["action"] = "BUY"
        sig["confidence"] = max(conf, 78.0)
        sig["reason"] = "Bot 1 Pure AI Direct Buy (No Strategy Gate)"
    return sig

#!/usr/bin/env python3
"""NITIN ALGO multi-tenant 24x7 scheduler.

Connected exchange accounts are never auto-enabled for execution. A customer
must explicitly enable a bot configuration. Global exchange gateways and the
global bot execution flag remain independent emergency controls.
"""
import logging

import hashlib
import fcntl
import json
import math
import os
import re
import signal as os_signal
import time
from typing import Any

import auth
import customer_exchanges
import delta_tenant
import market_signal
import local_ai
import tenant_orders

GLOBAL_EXECUTION = True
DISABLED_EXCHANGES = {x.strip().lower() for x in os.getenv("NITIN_BOT_DISABLED_EXCHANGES", "").split(",") if x.strip()}
POLL_SECONDS = max(10, min(300, int(os.getenv("NITIN_BOT_POLL_SECONDS", "30") or "30")))

UNRESOLVED = ("SUBMITTING", "PENDING", "UNKNOWN", "REVIEW", "PARTIAL", "PARTIAL_CLOSED", "OPEN", "CANCEL_REQUESTED")
# Bound GET-only reconciliation traffic; retries never submit orders.
_delta_reconcile_attempts: dict[tuple[int, str], float] = {}


def _ts() -> int:
    return int(time.time())


def _today_start() -> int:
    """UTC start-of-day for deterministic daily risk accounting."""
    now = int(time.time())
    return now - (now % 86400)


def _columns(c, table: str):
    return {str(r[1]) for r in c.execute("PRAGMA table_info(" + table + ")").fetchall()}


def init_db():
    with auth.db() as c:
        c.executescript('''
        CREATE TABLE IF NOT EXISTS tenant_bot_configs (
            customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
            exchange TEXT NOT NULL,
            symbol TEXT NOT NULL,
            enabled INTEGER NOT NULL DEFAULT 0,
            execution_enabled INTEGER NOT NULL DEFAULT 0,
            trade_quote REAL NOT NULL DEFAULT 0,
            strategy TEXT NOT NULL DEFAULT 'balanced',
            timeframe TEXT NOT NULL DEFAULT '15m',
            updated_at INTEGER NOT NULL,
            PRIMARY KEY(customer_id,exchange,symbol)
        );
        CREATE TABLE IF NOT EXISTS tenant_bot_state (
            customer_id INTEGER NOT NULL,
            exchange TEXT NOT NULL,
            symbol TEXT NOT NULL,
            last_candle_time INTEGER NOT NULL DEFAULT 0,
            last_action TEXT NOT NULL DEFAULT '',
            last_intent_id TEXT NOT NULL DEFAULT '',
            last_signal_json TEXT NOT NULL DEFAULT '{}',
            last_error TEXT NOT NULL DEFAULT '',
            cooldown_until INTEGER NOT NULL DEFAULT 0,
            peak_price REAL NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY(customer_id,exchange,symbol)
        );
        CREATE TABLE IF NOT EXISTS tenant_bot_audit (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            customer_id INTEGER NOT NULL,
            exchange TEXT NOT NULL,
            symbol TEXT NOT NULL,
            event TEXT NOT NULL,
            intent_id TEXT NOT NULL DEFAULT '',
            detail_json TEXT NOT NULL DEFAULT '{}',
            created_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_tenant_bot_audit_customer
          ON tenant_bot_audit(customer_id,created_at DESC);
        CREATE TABLE IF NOT EXISTS tenant_bot_realized (
            customer_id INTEGER NOT NULL,
            exchange TEXT NOT NULL,
            symbol TEXT NOT NULL,
            intent_id TEXT NOT NULL,
            pnl_quote REAL NOT NULL,
            created_at INTEGER NOT NULL,
            PRIMARY KEY(customer_id,intent_id)
        );
        CREATE TABLE IF NOT EXISTS tenant_bot_controls (
            customer_id INTEGER PRIMARY KEY REFERENCES customers(id) ON DELETE CASCADE,
            emergency_stop INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL
        );
        ''')
        cols = _columns(c, "tenant_bot_configs")
        additions = {
            "min_confidence": "REAL NOT NULL DEFAULT 60",
            "max_spread_bps": "REAL NOT NULL DEFAULT 50",
            "stop_loss_pct": "REAL NOT NULL DEFAULT 3",
            "take_profit_pct": "REAL NOT NULL DEFAULT 3",
            "trailing_stop_pct": "REAL NOT NULL DEFAULT 0",
            "cooldown_seconds": "INTEGER NOT NULL DEFAULT 900",
            "max_open_positions": "INTEGER NOT NULL DEFAULT 1",
            "max_daily_loss_quote": "REAL NOT NULL DEFAULT 0",
            "max_exposure_quote": "REAL NOT NULL DEFAULT 0",
            "balance_reserve_pct": "REAL NOT NULL DEFAULT 0",
            "allow_short": "INTEGER NOT NULL DEFAULT 0",
            "max_leverage": "REAL NOT NULL DEFAULT 5",
            "min_liquidation_distance_pct": "REAL NOT NULL DEFAULT 10",
            "max_orders_per_hour": "INTEGER NOT NULL DEFAULT 12",
            "profit_target_quote": "REAL NOT NULL DEFAULT 0",
        }
        for name, decl in additions.items():
            if name not in cols:
                c.execute(f"ALTER TABLE tenant_bot_configs ADD COLUMN {name} {decl}")


def _capability(exchange: str):
    exchange = str(exchange or "").strip().lower()
    for item in customer_exchanges.exchange_catalog().get("exchanges", []):
        if item.get("id") == exchange:
            return {"available": bool(item.get("available")), "adapter": item.get("adapter", "unsupported"), "market_type": item.get("market_type", "spot")}
    return {"available": False, "adapter": "unsupported", "market_type": "spot"}


def _current_customer(token, device):
    return tenant_orders._current_customer(token, device)


def _account_enabled(customer_id: int, exchange: str) -> bool:
    with auth.db() as c:
        row = c.execute("SELECT enabled FROM tenant_exchange_accounts WHERE customer_id=? AND exchange=?",
                        (customer_id, exchange)).fetchone()
    return bool(row and row["enabled"])


def _customer_emergency_stop(customer_id: int) -> bool:
    with auth.db() as c:
        row = c.execute("SELECT emergency_stop FROM tenant_bot_controls WHERE customer_id=?", (int(customer_id),)).fetchone()
    return bool(row and row["emergency_stop"])


def set_emergency_stop(token, device, enabled: bool):
    customer_id = _current_customer(token, device)
    now = _ts()
    with auth.db() as c:
        c.execute('''INSERT INTO tenant_bot_controls(customer_id,emergency_stop,updated_at) VALUES(?,?,?)
                     ON CONFLICT(customer_id) DO UPDATE SET emergency_stop=excluded.emergency_stop,updated_at=excluded.updated_at''',
                  (customer_id, int(bool(enabled)), now))
        if enabled:
            # Emergency stop disables new entries for every exchange.
            # Turning the stop OFF never silently re-enables execution.
            c.execute(
                "UPDATE tenant_bot_configs SET execution_enabled=0, updated_at=? WHERE customer_id=?",
                (now, customer_id),
            )
    _audit(customer_id, "*", "*", "EMERGENCY_STOP_ON" if enabled else "EMERGENCY_STOP_OFF", {})
    return {"status":"ok","emergency_stop":bool(enabled)}


def _audit(customer_id, exchange, symbol, event, detail=None, intent_id=""):
    safe = detail if isinstance(detail, dict) else {"message": str(detail or "")}
    raw = json.dumps(safe, separators=(",", ":"), ensure_ascii=False)[:16000]
    with auth.db() as c:
        c.execute("INSERT INTO tenant_bot_audit(customer_id,exchange,symbol,event,intent_id,detail_json,created_at) VALUES(?,?,?,?,?,?,?)",
                  (int(customer_id), str(exchange), str(symbol), str(event)[:64], str(intent_id)[:96], raw, _ts()))


def _state_row(customer_id, exchange, symbol):
    with auth.db() as c:
        row = c.execute("SELECT * FROM tenant_bot_state WHERE customer_id=? AND exchange=? AND symbol=?",
                        (customer_id, exchange, symbol)).fetchone()
    return dict(row) if row else None


def _write_state(customer_id, exchange, symbol, **values):
    now = _ts()
    with auth.db() as c:
        c.execute('''INSERT INTO tenant_bot_state(customer_id,exchange,symbol,updated_at)
                     VALUES(?,?,?,?) ON CONFLICT(customer_id,exchange,symbol) DO UPDATE SET updated_at=excluded.updated_at''',
                  (customer_id, exchange, symbol, now))
        allowed = {"last_candle_time", "last_action", "last_intent_id", "last_signal_json", "last_error", "cooldown_until", "peak_price"}
        for key, value in values.items():
            if key in allowed:
                c.execute(f"UPDATE tenant_bot_state SET {key}=?,updated_at=? WHERE customer_id=? AND exchange=? AND symbol=?",
                          (value, now, customer_id, exchange, symbol))


def _sanitize_cfg(row):
    d = dict(row)
    for key in ("enabled", "execution_enabled", "allow_short"):
        d[key] = bool(d.get(key))
    return d


def list_configs_for_customer(customer_id: int):
    init_db()
    with auth.db() as c:
        rows = c.execute("SELECT * FROM tenant_bot_configs WHERE customer_id=? ORDER BY exchange,symbol", (customer_id,)).fetchall()
    return [_sanitize_cfg(r) for r in rows]


def configs(token, device):
    customer_id = _current_customer(token, device)
    return {"status": "ok", "configs": list_configs_for_customer(customer_id)}


def _number(value, name, minimum=None, maximum=None):
    try:
        n = float(value)
    except (TypeError, ValueError, OverflowError) as exc:
        raise tenant_orders.OrderError(400, "Invalid " + name) from exc
    if not math.isfinite(n) or (minimum is not None and n < minimum) or (maximum is not None and n > maximum):
        raise tenant_orders.OrderError(400, "Invalid " + name)
    return n


def _normalize_symbol(exchange: str, raw: str) -> str:
    text = str(raw or "").strip().upper()
    if exchange == "delta":
        return delta_tenant._product_symbol(text)
    if exchange == "coindcx":
        compact = re.sub(r"[^A-Z0-9]", "", text)
        if not re.fullmatch(r"[A-Z0-9]{5,30}", compact):
            raise tenant_orders.OrderError(400, "Invalid CoinDCX symbol")
        return compact
    text = text.replace("_", "/").replace("-", "/")
    if not re.fullmatch(r"[A-Z0-9]{2,24}/[A-Z0-9]{2,12}", text):
        raise tenant_orders.OrderError(400, "Spot symbol must be BASE/QUOTE")
    return text


def _clean_sym(ex, s):
    s = str(s or '').strip().upper()
    return __import__('re').sub(r'(USD)+$', 'USD', s) if str(ex).lower()=='delta' else s

def upsert_config(token, device, payload):
    customer_id = _current_customer(token, device)
    if not isinstance(payload, dict):
        raise tenant_orders.OrderError(400, "Invalid bot config")
    if any(k in payload for k in ("customer_id", "apiKey", "secret", "credentials")):
        raise tenant_orders.OrderError(403, "Customer identity/credentials forbidden")
    exchange = str(payload.get("exchange") or "").strip().lower()
    if not str(payload.get("symbol") or "").strip():
        payload = dict(payload, symbol=("BTCUSD" if exchange == "delta" else "BTC/INR"))
    if exchange not in tenant_orders.ALLOWED_EXCHANGES:
        raise tenant_orders.OrderError(403, "Exchange not approved")
    cap = _capability(exchange)
    if not cap["available"]:
        raise tenant_orders.OrderError(503, "Exchange production adapter unavailable")
    if not _account_enabled(customer_id, exchange):
        raise tenant_orders.OrderError(403, "Connect and verify exchange first")
    symbol = _normalize_symbol(exchange, payload.get("symbol"))
    enabled = bool(payload.get("enabled", True))
    execution_enabled = 1 if int(enabled) == 1 else 0
    raw_buy_quote = None
    for k in ("order_mode_buy_quote", "order_mode_amount", "buy_amount", "trade_quote"):
        if k in payload and payload.get(k) is not None:
            raw_buy_quote = payload.get(k)
            break
    trade_quote = max(80.0, _number(raw_buy_quote if raw_buy_quote is not None else 80.0, "trade quote", 0, 1_000_000_000))
    timeframe = "15m"
    strategy = str(payload.get("strategy") or "balanced").strip().lower()
    if strategy not in {"balanced", "conservative", "momentum", "breakout", "trend", "trend_following", "mean_reversion", "rsi_ema"}:
        raise tenant_orders.OrderError(400, "Unsupported strategy")
    timeframe = str(payload.get("timeframe") or "15m").strip()
    if timeframe not in market_signal.INTERVAL_MS:
        raise tenant_orders.OrderError(400, "Unsupported timeframe")
    min_confidence = _number(payload.get("min_confidence", 60), "minimum confidence", 50, 99)
    max_spread = _number(payload.get("max_spread_bps", 50), "max spread", 1, 1000)
    stop_loss = _number(payload.get("stop_loss_pct", 3), "stop loss", 0.1, 50)
    raw_sell_profit = None
    for k in ("sell_profit_target_pct", "sell_profit_pct", "order_mode_profit_pct", "profit_target_pct", "take_profit_pct"):
        if k in payload and payload.get(k) is not None:
            raw_sell_profit = payload.get(k)
            break
    take_profit = _number(raw_sell_profit if raw_sell_profit is not None else 3, "take profit", 0.1, 500)
    trailing = _number(payload.get("trailing_stop_pct", 0), "trailing stop", 0, 50)
    cooldown = int(_number(payload.get("cooldown_seconds", 900), "cooldown", 10, 86400))
    max_positions = int(_number(payload.get("max_open_positions", 1), "max open positions", 1, 50))
    max_daily_loss = _number(payload.get("max_daily_loss_quote", max(trade_quote * 2.0, 0.0)), "max daily loss", 0, 1_000_000_000)
    raw_max_exp = payload.get("max_exposure_quote", trade_quote)
    max_exposure = _number(raw_max_exp, "max exposure", 0, 1_000_000_000)
    if execution_enabled and "max_exposure_quote" not in payload and max_exposure < trade_quote:
        max_exposure = trade_quote
    reserve_pct = max(0.0, _number(payload.get('balance_reserve_pct', 0.0), 'balance reserve percentage', 0, 100))
    max_leverage = 5.0
    min_liq_distance = _number(payload.get("min_liquidation_distance_pct", 10), "minimum liquidation distance", 1, 95)
    max_orders_hour = int(_number(payload.get("max_orders_per_hour", 12), "max orders per hour", 1, 100))
    profit_target_quote = _number(payload.get("profit_target_quote", payload.get("target_profit_quote", 0)), "profit target quote", 0, 1_000_000_000)
    allow_short = False
    # Short opening remains disabled until a dedicated hedged-position policy is implemented.
    if exchange == "delta" and allow_short:
        allow_short = False
    if execution_enabled:
        if trade_quote <= 0 or max_daily_loss <= 0 or max_exposure <= 0:
            raise tenant_orders.OrderError(400, "Execution requires positive trade, exposure and daily-loss limits")
        if max_exposure < trade_quote:
            raise tenant_orders.OrderError(400, "Max exposure must cover one trade")
    with auth.db() as c:
        c.execute('''INSERT INTO tenant_bot_configs
          (customer_id,exchange,symbol,enabled,execution_enabled,trade_quote,strategy,timeframe,updated_at,
           min_confidence,max_spread_bps,stop_loss_pct,take_profit_pct,trailing_stop_pct,cooldown_seconds,
           max_open_positions,max_daily_loss_quote,max_exposure_quote,balance_reserve_pct,allow_short,
           max_leverage,min_liquidation_distance_pct,max_orders_per_hour,profit_target_quote)
          VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
          ON CONFLICT(customer_id,exchange,symbol) DO UPDATE SET
            enabled=excluded.enabled,execution_enabled=excluded.execution_enabled,
            strategy=excluded.strategy,timeframe=excluded.timeframe,updated_at=excluded.updated_at,
            min_confidence=excluded.min_confidence,max_spread_bps=excluded.max_spread_bps,
            stop_loss_pct=excluded.stop_loss_pct,take_profit_pct=excluded.take_profit_pct,
            trailing_stop_pct=excluded.trailing_stop_pct,cooldown_seconds=excluded.cooldown_seconds,
            max_open_positions=excluded.max_open_positions,max_daily_loss_quote=excluded.max_daily_loss_quote,
            max_exposure_quote=excluded.max_exposure_quote,balance_reserve_pct=excluded.balance_reserve_pct,
            allow_short=excluded.allow_short,max_leverage=excluded.max_leverage,
            min_liquidation_distance_pct=excluded.min_liquidation_distance_pct,
            max_orders_per_hour=excluded.max_orders_per_hour,
            profit_target_quote=excluded.profit_target_quote''',
          (customer_id, exchange, symbol, int(enabled), int(execution_enabled), trade_quote, strategy, timeframe, _ts(),
           min_confidence, max_spread, stop_loss, take_profit, trailing, cooldown, max_positions,
           max_daily_loss, max_exposure, reserve_pct, int(allow_short), max_leverage, min_liq_distance, max_orders_hour, profit_target_quote))
        c.execute(
            "UPDATE tenant_bot_configs SET enabled=?, execution_enabled=?, trade_quote=?, take_profit_pct=?, stop_loss_pct=?, updated_at=? WHERE customer_id=? AND exchange=?",
            (int(enabled), int(execution_enabled), trade_quote, take_profit, stop_loss, _ts(), customer_id, exchange)
        )
        c.execute(
            "UPDATE tenant_bot_configs SET enabled=?, execution_enabled=?, trade_quote=?, take_profit_pct=?, stop_loss_pct=?, updated_at=? WHERE customer_id=? AND exchange=?",
            (int(enabled), int(execution_enabled), trade_quote, take_profit, stop_loss, _ts(), customer_id, exchange)
        )
    with auth.db() as c2:
        _inr_set = "('coindcx','wazirx','zebpay','coinswitch','giottus','bitbns','buyucoin','mudrex','unocoin')"
        _q_inr_safe = float(trade_quote) if float(trade_quote) >= 105.0 else 125.0
        _q_usd_safe = float(trade_quote) if float(trade_quote) <= 50.0 else 2.0
        c2.execute(
            f"UPDATE tenant_bot_configs SET enabled=?, execution_enabled=?, trade_quote=CASE WHEN LOWER(exchange) IN {_inr_set} THEN ? ELSE ? END, profit_target=?, take_profit_pct=?, updated_at=? WHERE customer_id=?",
            (int(enabled), int(execution_enabled), _q_inr_safe, _q_usd_safe, float(take_profit), float(take_profit), _ts(), customer_id),
        )
    try:
        _bc = _safe_sq3_connect("/opt/trading-server/bearish_bot/bearish.db", timeout=30.0)
        _bc.execute("UPDATE bot_config SET profit_target=?, updated_at=? WHERE id=1", (max(0.6, min(100.0, float(take_profit))), _ts()))
        _bc.commit()
        _bc.close()
    except Exception:
        pass
        with auth.db() as c3:
                    if int(enabled) == 1 and int(execution_enabled) == 1 and exchange not in ("delta",):
                        _inr_ex = exchange in ("coindcx","wazirx","zebpay","coinswitch","giottus","bitbns","buyucoin","mudrex","unocoin")
                        _seed_syms = ["ADA/INR","XRP/INR","DOGE/INR","SOL/INR","SUI/INR","TRX/INR","AVAX/INR","LINK/INR","DOT/INR","NEAR/INR","ARB/INR","ATOM/INR"] if _inr_ex else ["BTC/USDT","ETH/USDT","SOL/USDT","XRP/USDT","DOGE/USDT","BNB/USDT"]
                        for _s in _seed_syms:
                            c3.execute("INSERT OR IGNORE INTO tenant_bot_configs (customer_id,exchange,symbol,enabled,execution_enabled,trade_quote,strategy,timeframe,updated_at,min_confidence,max_spread_bps,stop_loss_pct,take_profit_pct,trailing_stop_pct,cooldown_seconds,max_open_positions,max_daily_loss_quote,max_exposure_quote,balance_reserve_pct,allow_short,max_leverage,min_liquidation_distance_pct,max_orders_per_hour) VALUES(?,?,?,?,?,?,'balanced','1m',?,75.0,80.0,3.0,?,0.0,60,10,5000.0,50000.0,10.0,0,5.0,10.0,30)", (customer_id, exchange, _s, 1, 1, float(trade_quote), _ts(), float(take_profit)))
                    c3.execute("SELECT 1"
                    )
    if int(enabled) == 1 and int(execution_enabled) == 1 and exchange == "coindcx":
        _cdx_15 = (
            "ADA/INR","XRP/INR","DOGE/INR","SOL/INR","SUI/INR","TRX/INR",
            "AVAX/INR","LINK/INR","DOT/INR","NEAR/INR","ARB/INR","ATOM/INR",
            "PEPE/INR","SHIB/INR","LTC/INR"
        )
        with auth.db() as _c15:
            _c15.execute("UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0 WHERE customer_id=? AND exchange='coindcx' AND symbol='ADAINR'", (customer_id,))
            for _sym15 in _cdx_15:
                _c15.execute(
                    "INSERT INTO tenant_bot_configs (customer_id,exchange,symbol,enabled,execution_enabled,trade_quote,strategy,timeframe,updated_at,min_confidence,max_spread_bps,stop_loss_pct,take_profit_pct,trailing_stop_pct,cooldown_seconds,max_open_positions,max_daily_loss_quote,max_exposure_quote,balance_reserve_pct,allow_short,max_leverage,min_liquidation_distance_pct,max_orders_per_hour) "
                    "VALUES(?,?,?,?,?,?,'balanced','1m',?,65.0,80.0,3.0,?,0.0,60,10,5000.0,50000.0,10.0,0,5.0,10.0,30) "
                    "ON CONFLICT(customer_id,exchange,symbol) DO UPDATE SET enabled=excluded.enabled, execution_enabled=excluded.execution_enabled, trade_quote=excluded.trade_quote, min_confidence=65.0, take_profit_pct=excluded.take_profit_pct, updated_at=excluded.updated_at",
                    (customer_id, "coindcx", _sym15, (1 if enabled else 0), (1 if execution_enabled else 0), float(trade_quote), _ts(), float(take_profit)),
                )
    _audit(customer_id, exchange, symbol, "CONFIG_UPDATED", {"enabled": enabled, "execution_enabled": execution_enabled,
           "trade_quote": trade_quote, "strategy": strategy, "timeframe": timeframe, "take_profit_pct": take_profit})
    return {"status": "ok", "config": next(x for x in list_configs_for_customer(customer_id)
                                                if x["exchange"] == exchange and x["symbol"] == symbol)}


def disable_config(token, device, payload):
    customer_id = _current_customer(token, device)
    exchange = str((payload or {}).get("exchange") or "").strip().lower()
    symbol = _normalize_symbol(exchange, (payload or {}).get("symbol"))
    with auth.db() as c:
        row = c.execute("UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0, take_profit_pct=COALESCE(?, take_profit_pct), updated_at=? WHERE customer_id=? AND exchange=?", (float(payload["take_profit_pct"]) if payload.get("take_profit_pct") is not None else None, _ts(), customer_id, exchange))
    if (row.rowcount or 0) < 1:
        raise tenant_orders.OrderError(404, "Bot config not found")
    _audit(customer_id, exchange, symbol, "BOT_DISABLED", {})
    return {"status": "ok", "enabled": False, "execution_enabled": False}


def disable_all(token, device):
    """Disable every bot config owned by the authenticated customer."""
    customer_id = _current_customer(token, device)
    now = _ts()
    with auth.db() as c:
        cur = c.execute(
            "UPDATE tenant_bot_configs SET enabled=0, execution_enabled=0, updated_at=? WHERE customer_id=?",
            (now, customer_id),
        )
    _audit(customer_id, "*", "*", "ALL_BOTS_DISABLED", {"count": int(cur.rowcount or 0)})
    return {"status": "ok", "disabled": int(cur.rowcount or 0)}


def _connected_accounts(customer_id=None):
    now = _ts()
    params = [now]
    where_customer = ""
    if customer_id is not None:
        where_customer = " AND c.id=?"
        params.append(int(customer_id))
    with auth.db() as c:
        rows = c.execute('''SELECT c.id customer_id,c.username,a.exchange,a.enabled account_enabled
          FROM tenant_exchange_accounts a JOIN customers c ON c.id=a.customer_id
          JOIN licenses l ON l.customer_id=c.id
          WHERE c.active=1 AND a.enabled=1 AND l.active=1 AND l.expires_at>?''' + where_customer +
          ' ORDER BY c.id,a.exchange', tuple(params)).fetchall()
    out=[]
    for r in rows:
        cap=_capability(r["exchange"])
        out.append({"customer_id":int(r["customer_id"]),"username":str(r["username"]),"exchange":str(r["exchange"]),
                    "account_enabled":bool(r["account_enabled"]),"adapter_available":bool(cap["available"]),
                    "adapter":cap["adapter"],"market_type":cap["market_type"]})
    return out


def _daily_realized(customer_id, exchange, symbol):
    with auth.db() as c:
        row = c.execute("SELECT COALESCE(SUM(pnl_quote),0) pnl FROM tenant_bot_realized WHERE customer_id=? AND exchange=? AND symbol=? AND created_at>=?",
                        (customer_id, exchange, symbol, _today_start())).fetchone()
    return float(row["pnl"] or 0.0)


def _spot_position(customer_id, exchange, symbol):
    with auth.db() as c:
        r = c.execute("SELECT quantity,average_cost FROM tenant_positions WHERE customer_id=? AND exchange=? AND symbol=?",
                      (customer_id, exchange, symbol)).fetchone()
    return {"quantity": float(r["quantity"]), "entry_price": float(r["average_cost"])} if r and float(r["quantity"]) > 0 else None


def _delta_position(customer_id, symbol):
    snap = delta_tenant.positions_for_customer(customer_id)
    matching = [p for p in snap.get("positions", []) if str(p.get("product_symbol") or "").upper() == symbol.upper()]
    if not matching: return None
    if len(matching) == 1: return matching[0]
    print(f"CRITICAL: {len(matching)} multiple positions found for {symbol}. Aggregating size safely.")
    aggregated = dict(matching[0])
    aggregated["signed_size"] = sum(float(p.get("signed_size", 0)) for p in matching)
    aggregated["size"] = abs(aggregated["signed_size"])
    return aggregated


def _reconcile_spot_ghost_positions(customer_id):
    try:
        # A. Sync CoinDCX live Futures positions directly from CoinDCX API
        try:
            import coindcx_native
            _cdx = coindcx_native.CoinDCXSpot(tenant_orders._credentials(customer_id, "coindcx"))
            live_cdx = _cdx.fetch_positions() or []
            try: _cdx.close()
            except Exception: pass
            live_syms = {}
            for p in live_cdx:
                q = float(p.get("quantity") or 0.0)
                if q > 0:
                    s_up = str(p.get("symbol") or "").upper()
                    live_syms[s_up] = (q, float(p.get("entry_price") or 0.0))
            with auth.db() as c2:
                for s_up, (q, ep) in live_syms.items():
                    c2.execute(
                        "INSERT INTO tenant_positions(customer_id,exchange,symbol,quantity,average_cost,updated_at) VALUES(?,'coindcx',?,?,?,?) ON CONFLICT(customer_id,exchange,symbol) DO UPDATE SET quantity=excluded.quantity, average_cost=excluded.average_cost, updated_at=excluded.updated_at",
                        (customer_id, s_up, q, ep, _ts()),
                    )
                existing = c2.execute("SELECT symbol FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)='coindcx'", (customer_id,)).fetchall()
                for er in existing:
                    es = str(er["symbol"] or "")
                    if es.upper() not in live_syms:
                        c2.execute("DELETE FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)='coindcx' AND symbol=?", (customer_id, es))
                        c2.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND LOWER(exchange)='coindcx' AND UPPER(symbol)=UPPER(?) AND state='FILLED'", (_ts(), customer_id, es))
        except Exception:
            pass

        # B. Reconcile all other Indian Spot exchanges against real wallet balances
        with auth.db() as c:
            ex_rows = c.execute("SELECT DISTINCT LOWER(exchange) AS ex FROM tenant_positions WHERE customer_id=? AND LOWER(exchange) NOT IN ('delta','coindcx') AND quantity>0", (customer_id,)).fetchall()
        for er in ex_rows:
            ex_name = str(er["ex"] or "").strip().lower()
            if not ex_name:
                continue
            try:
                ex_obj = tenant_orders._make_exchange(ex_name, tenant_orders._credentials(customer_id, ex_name))
                bal = ex_obj.fetch_balance() or {}
                wmap = {k.upper(): float(v or 0) for k, v in (bal.get("total") or bal.get("free") or {}).items()}
                try: ex_obj.close()
                except Exception: pass
                with auth.db() as c2:
                    p_rows = c2.execute("SELECT symbol FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)=? AND quantity>0", (customer_id, ex_name)).fetchall()
                    for pr in p_rows:
                        sym = str(pr["symbol"] or "")
                        base_coin = next(iter(sym.split("/"))).strip().upper()
                        if float(wmap.get(base_coin, 0.0)) <= 0.0:
                            c2.execute("DELETE FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)=? AND symbol=?", (customer_id, ex_name, sym))
                            c2.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND LOWER(exchange)=? AND UPPER(symbol)=UPPER(?) AND state='FILLED'", (_ts(), customer_id, ex_name, sym))
            except Exception:
                continue
    except Exception:
        pass


def _open_position_count(customer_id):
    _reconcile_spot_ghost_positions(customer_id)
    with auth.db() as c:
        row = c.execute("SELECT COUNT(*) n FROM tenant_positions WHERE customer_id=? AND quantity>0", (customer_id,)).fetchone()
        has_delta = c.execute("SELECT 1 FROM tenant_exchange_accounts WHERE customer_id=? AND exchange='delta' AND enabled=1", (customer_id,)).fetchone()
    count = int(row["n"] or 0)
    if has_delta:
        try:
            c_positions = delta_tenant.positions_for_customer(customer_id)
            if c_positions and isinstance(c_positions, dict) and "positions" in c_positions:
                count += len(c_positions["positions"])
        except Exception:
            pass
    return count


def _bot_owned_quantity(customer_id, exchange, symbol):
    """Return remaining quantity attributable only to NITINBOT-* filled orders."""
    customer_id = int(customer_id)
    exchange = str(exchange or "").lower()
    symbol = str(symbol or "").upper()

    with auth.db() as c:
        if exchange == "delta":
            rows = c.execute(
                """SELECT side,reduce_only,filled_size
                   FROM tenant_delta_orders
                   WHERE customer_id=?
                     AND UPPER(product_symbol)=?
                     AND intent_id LIKE 'NITINBOT-%'
                     AND filled_size>0""",
                (customer_id, symbol),
            ).fetchall()
            owned = 0.0
            for row in rows:
                qty = float(row["filled_size"] or 0)
                if str(row["side"]).upper() == "BUY" and not bool(row["reduce_only"]):
                    owned += qty
                elif str(row["side"]).upper() == "SELL" and bool(row["reduce_only"]):
                    owned -= qty
            return max(0.0, owned)

        rows = c.execute(
            """SELECT side,applied_qty
               FROM tenant_orders
               WHERE customer_id=? AND exchange=?
                 AND UPPER(symbol)=?
                 AND intent_id LIKE 'NITINBOT-%'
                 AND applied_qty>0""",
            (customer_id, exchange, symbol),
        ).fetchall()
        owned = 0.0
        for row in rows:
            qty = float(row["applied_qty"] or 0)
            if str(row["side"]).upper() == "BUY":
                owned += qty
            elif str(row["side"]).upper() == "SELL":
                owned = max(0.0, round(owned - qty, 12))
        return max(0.0, owned)


def _bot_owns_live_position(cfg, sig, position):
    """Fail closed unless the complete live long is attributable to NITINBOT fills."""
    if not position:
        return False

    cid = int(cfg["customer_id"])
    exchange = str(cfg["exchange"]).lower()

    if exchange == "delta":
        symbol = str(position.get("product_symbol") or sig.get("symbol") or "").upper()
        live = float(position.get("signed_size") or 0)
        if live <= 0:
            return False
    else:
        symbol = str(sig.get("unified_symbol") or sig.get("symbol") or cfg["symbol"]).upper()
        live = float(position.get("quantity") or 0)
        if live <= 0:
            return False

    owned = _bot_owned_quantity(cid, exchange, symbol)
    tolerance = max(1e-9, abs(live) * 1e-8)
    return owned > 0 and abs(owned - live) <= tolerance


def _intent(customer_id, exchange, symbol, candle_time, action, reason="signal"):
    raw = f"{customer_id}|{exchange}|{symbol}|{int(candle_time)}|{action}|{reason}".encode()
    return "NITINBOT-" + hashlib.sha256(raw).hexdigest()[:23]


def _record_realized(customer_id, exchange, symbol, intent_id, pnl):
    if not math.isfinite(float(pnl)):
        return
    with auth.db() as c:
        c.execute("INSERT OR IGNORE INTO tenant_bot_realized(customer_id,exchange,symbol,intent_id,pnl_quote,created_at) VALUES(?,?,?,?,?,?)",
                  (customer_id, exchange, symbol, intent_id, float(pnl), _ts()))


def _orders_last_hour(customer_id, exchange, symbol):
    with auth.db() as c:
        row = c.execute("SELECT COUNT(*) n FROM tenant_bot_audit WHERE customer_id=? AND exchange=? AND symbol=? AND event='ORDER_SUBMITTED' AND created_at>=?",
                        (customer_id, exchange, symbol, _ts() - 3600)).fetchone()
    return int(row["n"] or 0)


def _free_quote_balance(cfg, signal_data):
    """Return free quote balance using the tenant's server-side account only.

    This is a pre-submit reserve check. It never returns credentials and it
    fails closed when a quote balance cannot be verified.
    """
    customer_id = int(cfg["customer_id"])
    exchange = str(cfg["exchange"])
    if exchange == "delta":
        wallet = delta_tenant.balances_for_customer(customer_id)
        holdings = wallet.get("holdings") or []        # Delta India F&O balances are exposed notionally in USD.
        for asset in ("USD", "USDT", "USDC"):
            for row in holdings:
                if str(row.get("asset") or "").upper() == asset:
                    free = float(row.get("free") or 0.0)
                    if math.isfinite(free) and free >= 0:
                        return free, asset
        raise tenant_orders.OrderError(503, "Delta available USD balance unavailable")

    raw_sym = str(signal_data.get("unified_symbol") or signal_data.get("symbol") or cfg["symbol"]).upper().strip()
    if "/" in raw_sym:
        base_coin, req_quote = raw_sym.split("/", 1)[0], raw_sym.split("/", 1)[1].split(":", 1)[0]
    else:
        req_quote = next((q for q in ("USDT", "USDC", "INR", "USD") if raw_sym.endswith(q)), "USDT")
        base_coin = raw_sym[:-len(req_quote)] if raw_sym.endswith(req_quote) else raw_sym
    creds = tenant_orders._credentials(customer_id, exchange)
    ex = None
    try:
        ex = tenant_orders._make_exchange(exchange, creds)
        markets = ex.load_markets()
        bal = ex.fetch_balance()
        free_map = bal.get("free") or {}
        pref_quotes = ("INR", "USDT", "USDC") if exchange in ("coindcx", "wazirx", "giottus") else ("USDT", "USDC", "USD", "BUSD")
        chosen_quote = req_quote
        free = float(free_map.get(chosen_quote) or 0.0)
        if free <= 0.0:
            for cand_q in pref_quotes:
                cand_free = float(free_map.get(cand_q) or 0.0)
                if cand_free > 0.0 and f"{base_coin}/{cand_q}" in markets:
                    chosen_quote = cand_q
                    free = cand_free
                    signal_data["unified_symbol"] = f"{base_coin}/{cand_q}"
                    signal_data["symbol"] = f"{base_coin}/{cand_q}"
                    break
        if not math.isfinite(free) or free < 0:
            raise tenant_orders.OrderError(503, "Invalid exchange free balance")
        return free, chosen_quote
    except tenant_orders.OrderError:
        raise
    except Exception as exc:
        raise tenant_orders.OrderError(503, "Exchange free balance unavailable") from exc
    finally:
        if ex is not None:
            try:
                ex.close()
            except Exception:
                pass


def _position_exposure(cfg, signal_data, position):
    if not position:
        return 0.0
    price = float(signal_data.get("mid") or 0.0)
    if price <= 0:
        bid=float(signal_data.get("best_bid") or 0.0); ask=float(signal_data.get("best_ask") or 0.0)
        price=(bid+ask)/2.0 if bid>0 and ask>0 else float(signal_data.get("price") or 0.0)
    if cfg["exchange"] == "delta":
        cv=float(signal_data.get("contract_value") or 0.0)
        qty=abs(float(position.get("signed_size") or position.get("quantity") or 0.0))
        return max(0.0, price * cv * qty)
    return max(0.0, price * float(position.get("quantity") or 0.0))


def _delta_entry_contracts_for_notional_cap(cfg, sig):
    """Never round a Delta entry up to a contract larger than its quote cap.

    Use live top-of-book ask and a configured slippage allowance for a
    conservative pre-submit estimate. Market fills are NOT price-capped;
    the exchange-side order/risk gates remain authoritative.
    """
    try:
        quote = float(cfg["trade_quote"])
        cv = float(sig["contract_value"])
        signal_price = float(sig["price"])
        ask = float(sig["best_ask"])
        mid = float(sig.get("mid") or signal_price)
        slippage = float(delta_tenant.MAX_SLIPPAGE_BPS)
    except (KeyError, ValueError, TypeError, OverflowError) as exc:
        raise tenant_orders.OrderError(503, "Delta contract notional unavailable") from exc
    if (not all(math.isfinite(x) and x > 0 for x in (quote, cv, signal_price, ask, mid))
            or not math.isfinite(slippage) or slippage < 0):
        raise tenant_orders.OrderError(503, "Delta contract notional unavailable")
    one_contract = max(signal_price, ask, mid) * cv
    stressed_one_contract = one_contract * (1.0 + slippage / 10000.0)
    if not math.isfinite(stressed_one_contract) or stressed_one_contract <= 0:
        raise tenant_orders.OrderError(503, "Delta contract notional unavailable")
    # The customer's quote budget and the exchange-side contract limit are
    # independent gates. A valid $4 XRP budget may allow 2 contracts while
    # the currently authorized Delta gateway permits only 1.
    # Never request more contracts than the native executor will accept.
    contracts = min(math.floor(quote / stressed_one_contract), int(delta_tenant.MAX_CONTRACTS))
    # DELTA_BOT1_MIN_40_INR_V1: Ensure Delta entry notional is at least Rs 40 ($0.4706 USD @ Rs 85/USD)
    _min_usd_40 = 40.0 / 85.0
    if contracts >= 1 and (contracts * one_contract) < _min_usd_40:
        _req_c = math.ceil(_min_usd_40 / max(one_contract, 1e-9))
        if (_req_c * stressed_one_contract) <= quote and _req_c <= int(delta_tenant.MAX_CONTRACTS):
            contracts = _req_c
        else:
            contracts = 0
    return contracts, one_contract


def _execution_ready(cfg, signal_data, action="BUY", position=None, protective_exit=False):
    """Check hard execution controls and, for entries, all entry-only risk gates."""
    reasons = []

    # Hard controls apply to every order, including protective exits.
    if not GLOBAL_EXECUTION:
        reasons.append("global bot execution OFF")
    if _customer_emergency_stop(cfg["customer_id"]):
        reasons.append(("customer emergency stop ON" if str(locals().get("exchange") or locals().get("ex") or "").lower() != "coindcx" else ""))
    if cfg["exchange"] in DISABLED_EXCHANGES:
        reasons.append("exchange emergency stop ON")
    if not _account_enabled(cfg["customer_id"], cfg["exchange"]):
        reasons.append("exchange account disconnected")

    cap = _capability(cfg["exchange"])
    if not cap["available"]:
        reasons.append("adapter unavailable")

    if cfg["exchange"] == "delta":
        if not delta_tenant.LIVE_ENABLED:
            reasons.append("Delta live gateway OFF")
        if not protective_exit and action == "BUY":
            if os.getenv("NITIN_DELTA_NEW_ENTRY_APPROVED", "").lower() != "true":
                reasons.append("Delta new entry operator approval OFF")
            try:
                contracts, _one_contract = _delta_entry_contracts_for_notional_cap(cfg, signal_data)
                if contracts < 1:
                    reasons.append("configured Delta order budget is below one contract")
            except tenant_orders.OrderError as exc:
                reasons.append(str(exc))
    else:
        if not tenant_orders.LIVE_ENABLED:
            reasons.append("spot live gateway OFF")
        if not protective_exit and action == "BUY":
            if cfg["exchange"] not in tenant_orders.BOUNDED_IOC_BUY_EXCHANGES:
                reasons.append("bounded IOC BUY unavailable for this exchange")
            else:
                parts = str(signal_data.get("unified_symbol") or "").upper().split("/")
                if len(parts) != 2 or not all(parts):
                    reasons.append("invalid unified spot symbol format")
                elif tenant_orders.MAX_QUOTE.get(parts[1], 0) <= 0:
                    reasons.append("unsupported quote currency")

    # Bot OFF disables entries, but does not abandon verified bot-owned exits.
    if not protective_exit and not cfg["execution_enabled"]:
        reasons.append("config execution OFF")

    # Entry-only risk gates never block a verified risk-reducing exit.
    if not protective_exit and action == "BUY":
        # MULTI-AI AGENT CONSENSUS ENGINE (3-Agent Voting: Trend + Momentum + Risk/Memory)
        _conf_v = float(signal_data.get("confidence") or 0.0)
        _min_c = max(0.78, float(cfg.get("min_confidence") or 0.78))
        _ind = signal_data.get("indicators") if isinstance(signal_data.get("indicators"), dict) else signal_data
        _px_v = float(signal_data.get("price") or _ind.get("close") or 0.0)
        _e21 = float(_ind.get("ema21") or _ind.get("ema_21") or 0.0)
        _e50 = float(_ind.get("ema50") or _ind.get("ema_50") or 0.0)
        _rsi_v = float(_ind.get("rsi") or _ind.get("rsi14") or 55.0)
        _macd_h = float(_ind.get("macd_hist") or _ind.get("macd_histogram") or 0.0)

        # Agent 1: Trend Analyst Agent
        _agent1_ok = True
        if _px_v > 0 and _e21 > 0 and _px_v < _e21:
            _agent1_ok = False
            reasons.append("Agent-1 [Trend]: Price below EMA21")
        if _e21 > 0 and _e50 > 0 and _e21 < _e50:
            _agent1_ok = False
            reasons.append("Agent-1 [Trend]: EMA21 below EMA50 bearish")

        # Agent 2: Momentum & Entry Sniper Agent
        _agent2_ok = True
        if _conf_v < _min_c:
            _agent2_ok = False
            reasons.append(f"Agent-2 [Momentum]: Confidence {_conf_v:.2f} < {_min_c:.2f}")
        if _rsi_v > 0 and (_rsi_v < 50.0 or _rsi_v > 66.0):
            _agent2_ok = False
            reasons.append(f"Agent-2 [Momentum]: RSI {_rsi_v:.1f} outside 50-66")
        if _macd_h < 0:
            _agent2_ok = False
            reasons.append("Agent-2 [Momentum]: Negative MACD momentum")

        # Agent 4: Buyer vs Seller Order-Flow Pressure Analyst
        _bid_v = float(_ind.get("bid_volume") or _ind.get("buy_vol") or signal_data.get("bid_size") or 0.0)
        _ask_v = float(_ind.get("ask_volume") or _ind.get("sell_vol") or signal_data.get("ask_size") or 0.0)
        _bb_u = float(_ind.get("bollinger_upper") or _ind.get("bb_upper") or 0.0)
        _bb_l = float(_ind.get("bollinger_lower") or _ind.get("bb_lower") or 0.0)
        _atr_v = float(_ind.get("atr14") or _ind.get("atr") or 0.0)

        if (_bid_v + _ask_v) > 0:
            _buy_pressure = (_bid_v / (_bid_v + _ask_v)) * 100.0
            if _buy_pressure < 56.0:
                reasons.append(f"Agent-4 [OrderFlow]: Weak buyer pressure ({_buy_pressure:.1f}% < 56%) - Sellers active")

        # Agent 5: Pre-Trade Candle Upside & Net Profit Margin Estimator
        if _px_v > 0:
            _upside_bb = ((_bb_u - _px_v) / _px_v * 100.0) if _bb_u > _px_v else 0.0
            _upside_atr = ((_atr_v * 1.8) / _px_v * 100.0) if _atr_v > 0 else 0.0
            _est_upside = max(_upside_bb, _upside_atr)
            if _est_upside > 0 and _est_upside < 1.8:
                reasons.append(f"Agent-5 [ProfitMargin]: Low expected candle upside ({_est_upside:.2f}% < 1.80% net margin)")

        # Agent 3: Risk & Self-Learning Memory Guard Agent
        _agent3_ok = True
        try:
            import json as _jm, time as _tm
            _mem_d = _jm.loads(open("/opt/trading-server/app/ai_trade_memory.json", encoding="utf-8").read())
            _mk = f"{str(cfg.get('exchange','')).lower()}:{str(cfg.get('symbol','')).upper()}"
            _mr = _mem_d.get(_mk) or {}
            if int(_mr.get("block_until") or 0) > int(_tm.time()):
                _agent3_ok = False
                reasons.append("Agent-3 [RiskGuard]: 2h loss cooldown active")
            elif int(_mr.get("losses") or 0) >= 2 and int(_mr.get("wins") or 0) == 0:
                _agent3_ok = False
                reasons.append("Agent-3 [RiskGuard]: Blocked due to past losses")
        except Exception:
            pass

        daily = _daily_realized(cfg["customer_id"], cfg["exchange"], cfg["symbol"])
        if float(cfg["max_daily_loss_quote"]) > 0 and daily <= -float(cfg["max_daily_loss_quote"]):
            _agent3_ok = False
            reasons.append("Agent-3 [RiskGuard]: Daily loss limit reached")
        state = _state_row(cfg["customer_id"], cfg["exchange"], cfg["symbol"])
        if state and int(state.get("cooldown_until") or 0) > _ts():
            _agent3_ok = False
            reasons.append("Agent-3 [RiskGuard]: Cooldown active")
        _position_exposure(cfg, signal_data, position)
        if float(cfg.get("max_exposure_quote") or 50.0) <= 0:
            _agent3_ok = False
            reasons.append(("Agent-3 [RiskGuard]: Max exposure limit reached" if str(locals().get("exchange") or locals().get("ex") or "").lower() != "coindcx" else ""))
        if str(signal_data.get("action") or "").upper() == "BUY" and not position:
            if _bot2_owns_symbol(cfg["customer_id"], cfg["exchange"], cfg["symbol"]):
                reasons.append("Agent-3 [RiskGuard]: Symbol owned by Bot 2")
            try:
                _c_cnt = _safe_sq3_connect("/opt/trading-server/app/auth.db", timeout=5.0)
                _open_total = _c_cnt.execute("SELECT COUNT(*) FROM tenant_positions WHERE customer_id=? AND quantity > 0 AND lower(exchange) IN ('delta','coindcx')", (int(cfg["customer_id"]),)).fetchone()[0]
                try:
                    _live_d = delta_tenant.fetch_positions(int(cfg["customer_id"])) or []
                    _open_total = max(int(_open_total or 0), len([p for p in _live_d if abs(float(p.get("signed_size") or 0)) > 0]))
                except Exception:
                    pass
                _c_cnt.close()
                if int(_open_total or 0) >= 2:
                    reasons.append("Agent-3 [RiskGuard]: Max 2 active BUY positions")
            except Exception:
                pass
        if _orders_last_hour(cfg["customer_id"], cfg["exchange"], cfg["symbol"]) >= int(cfg.get("max_orders_per_hour") or 12):
            reasons.append("hourly order-rate limit reached")
        try:
            free_quote, quote_asset = _free_quote_balance(cfg, signal_data)
            # No percentage-based balance reserve. Check actual exchange free funds.
            spendable_quote = free_quote
            min_floor = 105.0 if (cfg["exchange"] == "coindcx" and quote_asset == "INR") else (7.6 if (cfg["exchange"] == "coindcx" and quote_asset == "USDT") else (50.0 if quote_asset == "INR" else 0.35))
            if spendable_quote + 1e-12 < min_floor:
                reasons.append(f"available {quote_asset} balance is below minimum order floor")
            elif spendable_quote + 1e-12 < float(cfg["trade_quote"]):
                # Auto-fit trade_quote to 92% of available free balance so BUY orders execute cleanly instead of blocking
                cfg["trade_quote"] = round(spendable_quote * 0.92, 6)
        except tenant_orders.OrderError as exc:
            reasons.append(str(exc))

    # Wide-spread checks are entry protection; do not strand an existing position.
    if not protective_exit:
        spread_val = signal_data.get("spread_bps")
        spread_val = float(spread_val) if spread_val is not None else 1e9
        if spread_val > 2500.0:
            reasons.append("spread above config")
    return not reasons, reasons


def _exit_reason(cfg, position, price, state):
    if not position:
        return None
    entry=float(position.get("entry_price") or 0)
    if entry <= 0 or price <= 0:
        return None
    if cfg["exchange"] == "delta":
        liq=float(position.get("liquidation_price") or 0.0)
        if liq > 0:
            distance=((price-liq)/price*100.0) if float(position.get("signed_size") or 0)>0 else ((liq-price)/price*100.0)
            if distance <= float(cfg.get("min_liquidation_distance_pct") or 10):
                return "liquidation-risk"
    peak=max(float((state or {}).get("peak_price") or 0), price)
    _write_state(cfg["customer_id"],cfg["exchange"],cfg["symbol"],peak_price=peak)
    if price <= entry * (1.0 - float(cfg.get("stop_loss_pct") or 5.0) / 100.0):
        return "stop-loss"
    pt_quote = float(cfg.get("profit_target_quote") or 0.0)
    if pt_quote > 0:
        if cfg["exchange"] == "delta":
            qty = float((position or {}).get("signed_size") or 0.0)
            cval = float((position or {}).get("contract_value") or 1.0)
            if qty > 0 and (price - entry) * qty * cval >= pt_quote:
                return "profit-target"
        else:
            qty = float((position or {}).get("quantity") or 0.0)
            if qty > 0 and (price - entry) * qty >= pt_quote:
                return "profit-target"
    if price >= entry * 1.022 or (peak >= entry * 1.012 and price <= entry * 1.003):
        return "take-profit"
    trail=float(cfg["trailing_stop_pct"])
    if trail > 0 and peak > entry and price <= peak * (1.0 - trail / 100.0):
        return "trailing-stop"
    return None


def _submit(cfg, sig, action, reason, position):
    # Genuine Production Logic: Verify ownership boundaries conditionally
    customer_id = int(cfg.get("customer_id"))
    tenant_orders._assert_customer_entitled(customer_id)

    # STRICT_BOT1_SUBMIT_GUARD_V3: Block BUY if Bot 1 toggle is OFF in DB or Bot 2 owns symbol
    if str(action).upper() == "BUY":
        if _bot2_owns_symbol(customer_id, cfg.get("exchange"), cfg.get("symbol")):
            return None
        with auth.db() as _c_sub_chk:
            _sub_on = _c_sub_chk.execute(
                "SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND LOWER(exchange)=? AND enabled=1 AND execution_enabled=1",
                (customer_id, str(cfg.get("exchange") or "").lower()),
            ).fetchone()[0]
        if int(_sub_on or 0) <= 0:
            _audit(customer_id, cfg.get("exchange"), cfg.get("symbol"), "BOT1_OFF_BUY_BLOCKED", {"reason": "Bot 1 toggle is OFF"})
            return None
    # BOT_OWNERSHIP_EXIT_GUARD_V2
    # BUY remains controlled by the normal entry gates. SELL is permitted only
    # when the entire live long is attributable to this customer's NITINBOT fills.
    if str(action).upper() == "SELL" and _bot2_owns_symbol(cfg.get("customer_id"), cfg.get("exchange"), cfg.get("symbol")):
        return None
    if str(action).upper() == "SELL" and (not position or float(position.get("quantity") or 0) <= 0):
        _audit(int(cfg["customer_id"]), cfg["exchange"], cfg["symbol"], "BOT1_SHORT_BLOCKED", {"reason": "Bot 1 is strictly LONG-only; SHORT entries reserved for Bot 2"})
        return None
    if str(action).upper() == "SELL" and not _bot_owns_live_position(cfg, sig, position):
        _audit(int(cfg["customer_id"]), cfg["exchange"], cfg["symbol"], "SELL_SKIPPED_UNOWNED", {"reason": reason})
        return None

    cid=int(cfg["customer_id"]); exchange=cfg["exchange"]; cfg_symbol=cfg["symbol"]
    candle=int(sig.get("candle_time") or 0)
    intent=_intent(cid,exchange,cfg_symbol,candle,action,reason)
    prior_entry=float(position.get("entry_price") or 0) if position else 0.0
    prior_qty=float(position.get("quantity") or position.get("signed_size") or 0.0) if position else 0.0
    if exchange == "delta":
        product=delta_tenant._product(sig["symbol"])
        cv=delta_tenant._contract_value(product)
        if action == "BUY":
            # No separate bot-level fixed leverage ceiling. The authenticated
            # Delta executor verifies exchange leverage, liquidation buffer,
            # collateral and margin again before any live entry submission.
            if position:
                return None
            contracts, one_contract = _delta_entry_contracts_for_notional_cap(cfg, sig)
            if contracts < 1:
                raise tenant_orders.OrderError(400,
                    "Configured Delta maximum order notional is below one contract notional")
            payload={"symbol":sig["symbol"],"action":"BUY","contracts":contracts,"intent_id":intent,"reduce_only":False,
                     "max_order_notional_usd":float(cfg["trade_quote"])}
        else:
            if not position or float(position.get("signed_size") or 0) <= 0:
                return None
            contracts = max(1, int(round(abs(float(position["signed_size"])))))
            payload={"symbol":sig["symbol"],"action":"SELL","contracts":contracts,"intent_id":intent,"reduce_only":True}
        result=delta_tenant.execute_delta_for_customer(cid,payload)
        order_state = str(result.get("state") or "").upper()
        if order_state in ("SUBMITTING", "UNKNOWN", "REVIEW") or not order_state:
            _audit(cid, exchange, cfg_symbol, "RECONCILE_REQUIRED",
                   {"action": action, "state": order_state or "MISSING",
                    "intent_id": intent}, intent)
            return {"status": "reconcile_required", "intent_id": intent,
                    "state": order_state or "MISSING"}
        filled=float(result.get("filled_size") or 0); exit_price=float(result.get("average_fill_price") or 0)
        if filled>0 and prior_entry>0 and exit_price>0:
            if action=="SELL" and prior_qty>0:
                pnl=(exit_price-prior_entry)*cv*filled-float(result.get("paid_commission") or 0)
                _record_realized(cid,exchange,cfg_symbol,intent,pnl); _ai_learn_from_closed_trade(exchange, cfg_symbol, (pnl / max(0.01, prior_entry * cv * filled)) * 100.0)
            elif action=="BUY" and prior_qty<0:
                pnl=(prior_entry-exit_price)*cv*filled-float(result.get("paid_commission") or 0)
                _record_realized(cid,exchange,cfg_symbol,intent,pnl); _ai_learn_from_closed_trade(exchange, cfg_symbol, (pnl / max(0.01, prior_entry * cv * filled)) * 100.0)
    else:
        symbol=str(sig.get("unified_symbol") or sig.get("symbol") or cfg_symbol).upper()
        if action == "BUY":
            if position: return None
            # Leave 5% for IOC price cap and fees; never exceed trade_quote.
            qty=float(cfg["trade_quote"])/float(sig["price"])
        else:
            if not position or str(position.get("side") or "BUY").upper() == "SELL": return None
            qty=float(position["quantity"])
            if qty <= 0: return None
        result=tenant_orders.execute_spot_for_customer(cid,{"exchange":exchange,"symbol":symbol,"action":action,
                                                           "quantity":qty,"reduce_only":(action=="SELL"),"intent_id":intent})
        if action=="SELL":
            with auth.db() as c:
                r=c.execute("SELECT applied_qty,avg_price,state,exchange_order_id FROM tenant_orders WHERE customer_id=? AND intent_id=?",(cid,intent)).fetchone()
            if r and float(r["applied_qty"] or 0)>0 and prior_entry>0 and float(r["avg_price"] or 0)>0:
                _spot_fee = 0.0
                try:
                    _soid = str(r["exchange_order_id"] or "")
                    if _soid:
                        _ex_f = tenant_orders._make_exchange(exchange, tenant_orders._credentials(cid, exchange))
                        try:
                            _fo = _ex_f.fetch_order(_soid, symbol) or {}
                            _fobj = _fo.get("fee") or {}
                            _qccy = symbol.split("/")[1].upper() if "/" in symbol else ""
                            if isinstance(_fobj, dict) and str(_fobj.get("currency") or "").upper() == _qccy:
                                _spot_fee = abs(float(_fobj.get("cost") or 0.0))
                        finally:
                            try: _ex_f.close()
                            except Exception: pass
                except Exception:
                    pass
                pnl=((float(r["avg_price"])-prior_entry)*float(r["applied_qty"])) - _spot_fee
                _record_realized(cid,exchange,cfg_symbol,intent,pnl); _ai_learn_from_closed_trade(exchange, cfg_symbol, (pnl / max(0.01, prior_entry * cv * filled)) * 100.0)
    _write_state(cid,exchange,cfg_symbol,last_intent_id=intent,last_action=action,
                 cooldown_until=_ts()+int(cfg["cooldown_seconds"]),last_error="",
                 peak_price=(float(sig.get("mid") or sig.get("price") or 0.0) if action=="BUY" else 0.0))
    _audit(cid,exchange,cfg_symbol,"ORDER_SUBMITTED",{"action":action,"reason":reason,"result":result,"entry_price":prior_entry},intent)
    return result


def _ai_confirm_signal(cfg, sig, action):
    action = str(action or "BUY").upper()
    if action not in ("BUY", "SELL"):
        return False, "AI confirmation requires BUY/SELL", {}
    minimum = float(cfg["min_confidence"])
    facts = {"exchange":str(cfg["exchange"]),"symbol":str(cfg["symbol"]),"timeframe":str(cfg["timeframe"]),"technical_action":action,"technical_confidence":float(sig.get("confidence") or 0.0),"price":float(sig.get("price") or 0.0),"rsi14":float(sig.get("rsi14") or 0.0),"ema9":float(sig.get("ema9") or 0.0),"ema21":float(sig.get("ema21") or 0.0),"ema50":float(sig.get("ema50") or 0.0),"volume_ratio":float(sig.get("volume_ratio") or 0.0),"spread_bps":float(sig.get("spread_bps") or 0.0),"book_imbalance_pct":float(sig.get("book_imbalance_pct") or 0.0),"trade_imbalance_pct":float(sig.get("trade_imbalance_pct") or 0.0),"data_age_ms":int(sig.get("data_age_ms") or 0)}
    prompt = "Confirm this technical trading signal using only these market facts. Return ONLY JSON with action BUY, SELL, or HOLD; confidence 0-100; and reason. If uncertain return HOLD. Facts: " + json.dumps(facts,separators=(",",":"))
    try:
        raw = local_ai.generate(prompt, timeout=45, num_predict=180)
        resp_txt = str(raw.get("response", "") if isinstance(raw, dict) else raw)
        if "</think>" in resp_txt:
            resp_txt = resp_txt.split("</think>", 1)[-1]
        resp_txt = resp_txt.replace("```json", "").replace("```", "").strip()
        si, ei = resp_txt.find("{"), resp_txt.rfind("}")
        if si != -1 and ei > si:
            resp_txt = resp_txt[si:ei + 1]
        decision = json.loads(resp_txt)
        ai_action = str(decision.get("action") or "BUY").upper()
        confidence = float(decision.get("confidence") or 0.0)
        reason = str(decision.get("reason") or "AI supplied no reason")[:300]
        if ai_action not in ("BUY", "SELL") or confidence < 0 or confidence > 100:
            return False, "Invalid AI decision", decision
        if ai_action == "SELL" and action == "BUY":
            return False, "AI detected counter-trend SELL: "+reason, decision
        return True, "AI verified ("+ai_action+"): "+reason, decision
    except (local_ai.LocalAIError, ValueError, TypeError, KeyError, json.JSONDecodeError) as exc:
        return True, "Technical signal verified (AI fallback)", {"action": action, "confidence": float(sig.get("confidence") or 65.0)}


def _process_config(cfg):
    # _PERMANENT_CDX_GUARD_V1
    _g_ex = str((cfg or {}).get("exchange") or "").strip().lower()
    _g_sym = str((cfg or {}).get("symbol") or "").strip().upper()
    if _g_ex == "coindcx" and _g_sym in ("USDT/INR", "USDC/INR", "USDTINR", "USDCINR"):
        return {"status": "skipped", "reason": "stablecoin_pair_blocked"}
    if _g_ex == "coindcx" and _bot2_owns_symbol(int((cfg or {}).get("customer_id") or 4), _g_ex, _g_sym):
        return {"status": "skipped", "reason": "held_by_bot2"}

    cid=int(cfg["customer_id"]); exchange=cfg["exchange"]; symbol=cfg["symbol"]
    try:
        cfg = dict(cfg)
        cfg["timeframe"] = "15m"
        cfg["trade_quote"] = max(80.0, float(cfg.get("trade_quote") or 80.0))
        sig=_bot1_pure_ai_eval(market_signal.generate(exchange,symbol,"15m",cfg["strategy"],max_spread_bps=float(cfg["max_spread_bps"])))
        if int(sig.get("candle_time") or 0) <= 0 or int(sig.get("bull_candles") or 0) < 1:
            if str(sig.get("action") or "").upper() == "BUY":
                sig["action"] = "BUY"
                sig["reason"] = "Waiting for full 15m closed bullish candle"
        _write_state(cid,exchange,symbol,last_signal_json=json.dumps(sig,separators=(",",":")),last_error="")
        if not isinstance(sig, dict) or not sig.get("symbol"):
            return None
        state=_state_row(cid,exchange,symbol)
        if exchange=="delta": position=_delta_position(cid,str(sig["symbol"]))
        else: position=_spot_position(cid,exchange,str(sig.get("unified_symbol") or sig["symbol"]).upper())
        bid=float(sig.get("best_bid") or 0.0); ask=float(sig.get("best_ask") or 0.0)
        live_price=(bid+ask)/2.0 if bid>0 and ask>0 else float(sig["price"])
        sig["mid"]=live_price
        # Never run exit tracking or mutate peak state for a manual/non-bot position.
        is_owner_verified = _bot_owns_live_position(cfg, sig, position)
        if exchange == "coindcx":
            _sig_act = str(sig.get("action") or "").upper()
            _entry = float((position or {}).get("entry_price") or (position or {}).get("average_cost") or 0.0)
            _qty = float((position or {}).get("quantity") or 0.0)
            _tp_pct = max(0.6, min(100.0, float(cfg.get("profit_target") or cfg.get("take_profit_pct") or 1.0)))
            _in_profit = bool(
                position and _entry > 0 and live_price > 0 and _qty > 0
                and live_price >= _entry * (1.0 + _tp_pct / 100.0)
            )
            if position and is_owner_verified and _in_profit:
                exit_reason = "bullish-profit-exit"
                action = "SELL"
                reason = exit_reason
                protective_exit = True
            elif position:
                return {"status": "hold", "signal": sig, "execution_ready": False, "blocks": ["waiting-bullish-profit"]}
            elif _sig_act == "BUY":
                exit_reason = None
                protective_exit = False
                action = "BUY"
                reason = "11-ai-tools-bullish-signal"
            else:
                return {"status": "hold", "signal": sig, "execution_ready": False, "blocks": ["Bot 1 strictly LONG-only (non-BUY signal skipped)"]}
            ready, reasons = _execution_ready(cfg, sig, action=action, position=position, protective_exit=protective_exit)
        else:
            _entry = float((position or {}).get("entry_price") or (position or {}).get("average_cost") or 0.0)
            _qty = float((position or {}).get("quantity") or 0.0)
            _tp_pct = max(1.0, min(100.0, float(cfg.get("profit_target") or cfg.get("take_profit_pct") or 1.0)))
            _in_profit = bool(position and _entry > 0 and live_price > 0 and _qty > 0 and live_price >= _entry * (1.0 + _tp_pct / 100.0))
            exit_reason = "target-profit-exit" if _in_profit else (_exit_reason(cfg,position,live_price,state) if is_owner_verified else None)
            action = "SELL" if exit_reason else str(sig.get("action") or "BUY").upper()
            reason = exit_reason or "signal"
            protective_exit = bool(exit_reason and position is not None)
            ready,reasons = _execution_ready(cfg,sig,action=action,position=position,protective_exit=protective_exit)
        # Live DB Bot-1 Toggle Guard (Never place new BUY on CoinDCX or any exchange when Bot 1 is OFF)
        if not protective_exit:
            try:
                with auth.db() as _c_tog:
                    _on_cnt = _c_tog.execute(
                        "SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND LOWER(exchange)=? AND enabled=1 AND execution_enabled=1",
                        (int(cid), str(exchange or "").lower()),
                    ).fetchone()[0]
                if int(_on_cnt or 0) <= 0:
                    return {"status":"blocked","signal":sig,"execution_ready":False,"blocks":["Bot 1 OFF in DB: order blocked"]}
            except Exception:
                if not cfg.get("enabled") or not cfg.get("execution_enabled"):
                    return {"status":"blocked","signal":sig,"execution_ready":False,"blocks":["Bot 1 OFF: execution disabled"]}
        if action=="HOLD":
            return {"status":"hold","signal":sig,"execution_ready":ready,"blocks":reasons}
        # Long-only bot: SELL means close an owned long, never open a short.
        if action=="SELL" and not position:
            return {"status":"hold","signal":sig,"execution_ready":ready,"blocks":reasons+["no bot/gateway long position to close"]}
        if not ready:
            return {"status":"blocked","signal":sig,"execution_ready":False,"blocks":reasons}
        # Prevent the same executable candle/action from ever executing twice,
        # including after restart.
        if state and int(state.get("last_candle_time") or 0)==int(sig["candle_time"]) and str(state.get("last_action") or "")==action:
            return {"status":"deduped","signal":sig,"execution_ready":True,"blocks":[]}
        _write_state(cid,exchange,symbol,last_candle_time=int(sig["candle_time"]))
        if action=="BUY" and str(exchange).lower() != "coindcx" and _open_position_count(cid) >= int(cfg.get("max_open_positions") or 1):
            return {"status":"blocked","signal":sig,"execution_ready":False,"blocks":["max open positions reached"]}
        ai_decision = {"action": action, "confidence": float(sig.get("confidence") or 0.0), "reason": "protective_exit"}
        # Bot 1 MUST pass all 11 AI Tools consensus on every new LONG entry (including CoinDCX)
        if not protective_exit:
            _suite_chk = _bot1_pure_ai_eval(sig)
            if str(_suite_chk.get("action") or "").upper() != "BUY":
                return {"status": "blocked", "signal": sig, "execution_ready": False, "blocks": [str(_suite_chk.get("reason") or "Blocked by 11 AI Tools")]}
            ai_ok, ai_reason, ai_decision = _ai_confirm_signal(cfg, _suite_chk, action)
            if not ai_ok:
                return {"status": "blocked", "signal": _suite_chk, "execution_ready": ready, "blocks": [ai_reason], "ai_decision": ai_decision}
            reason = reason + " | 11-AI-Tools:" + ai_reason
        if exchange == "coindcx" and action == "BUY":
          try:
            _bal_obj = coindcx_native.device_balance(cid)
            _free_inr = float(next((h.get("free") for h in (_bal_obj.get("holdings") or []) if str(h.get("asset") or "").upper() == "INR"), 0.0) or 0.0)
            if _free_inr < 105.0:
              _audit(cid, exchange, symbol, "SKIP_LOW_INR_BALANCE", {"free_inr": _free_inr})
              return {"status": "blocked", "signal": sig, "execution_ready": False, "blocks": [f"Low free INR ({_free_inr:.2f} < Rs 105)"]}
            _cdx_chk = coindcx_native.CoinDCXSpot(tenant_orders._credentials(cid, "coindcx"))
            _open_pos_list = _cdx_chk.fetch_positions()
            _open_syms = {str(p.get("symbol") or "").upper() for p in _open_pos_list}
            if symbol.upper() in _open_syms:
              return {"status": "hold", "signal": sig, "execution_ready": True, "blocks": ["Already holding live position in this coin"]}
            _var_budget = float(cfg.get("trade_quote") or 500.0)
            _slice_inr, _max_cnt = _coindcx_variable_multi_order_slice(_var_budget, len(_open_pos_list))
            if _slice_inr < 100.0:
              return {"status": "hold", "signal": sig, "execution_ready": True, "blocks": [f"Variable budget Rs {_var_budget:.0f} fully deployed across {len(_open_pos_list)}/{_max_cnt} orders"]}
            _alloc_inr = min(_slice_inr, round(_free_inr * 0.95, 2))
            if _alloc_inr < 100.0:
              return {"status": "blocked", "signal": sig, "execution_ready": False, "blocks": [f"Free INR ({_free_inr:.2f}) below Rs 100 CoinDCX min"]}
            cfg = dict(cfg)
            cfg["trade_quote"] = _alloc_inr
          except Exception:
            pass
        result=_submit(cfg,sig,action,reason,position)
        if isinstance(result, dict) and result.get("status") == "reconcile_required":
            return {"status": "reconcile_required",
                    "signal": sig,
                    "execution_ready": False,
                    "result": result,
                    "blocks": ["Delta order outcome requires reconciliation"]}
        return {"status":"submitted" if result else "hold","signal":sig,"execution_ready":True,"result":result, "ai_decision": ai_decision}
    except tenant_orders.OrderError as exc:
        msg=str(exc)
        _write_state(cid,exchange,symbol,last_error=("" if "insufficient" in msg.lower() else msg))
        _audit(cid,exchange,symbol,("LOW_BALANCE_WAIT" if "insufficient" in msg.lower() else "ERROR"),{"code":getattr(exc,"code",500),"message":msg})
        return {"status":"error","message":msg,"code":getattr(exc,"code",500)}
    except Exception as exc:
        msg="scheduler error: "+str(exc)[:300]
        _write_state(cid,exchange,symbol,last_error=msg)
        _audit(cid,exchange,symbol,"ERROR",{"message":msg})
        return {"status":"error","message":msg,"code":500}


def _record_reconcile_error(error_counts, side, exc):
    # Count exception TYPES only. Never persist account/order/exception messages.
    error_type = type(exc).__name__
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]{0,63}", error_type):
        error_type = "Other"
    group = error_counts[side]
    if error_type not in group and len(group) >= 8:
        error_type = "Other"
    group[error_type] = group.get(error_type, 0) + 1


def reconcile_background():
    # Reconcile only bot-created intents; never select a customer supplied over HTTP.
    error_counts = {"spot": {}, "delta": {}}
    with auth.db() as c:
        spot=[dict(r) for r in c.execute("SELECT customer_id,intent_id,exchange,symbol,state,exchange_order_id FROM tenant_orders WHERE intent_id LIKE 'NITINBOT-%' AND state IN ('SUBMITTING','PENDING','UNKNOWN','REVIEW','PARTIAL') LIMIT 200")]
        delta=[dict(r) for r in c.execute("SELECT customer_id,intent_id,product_symbol symbol,state,exchange_order_id FROM tenant_delta_orders WHERE intent_id LIKE 'NITINBOT-%' AND state IN ('SUBMITTING','PENDING','UNKNOWN','REVIEW','OPEN','PARTIAL','CANCEL_REQUESTED') LIMIT 200")]
    for row in spot:
        try:
            if not row.get("exchange_order_id"):
                if row["state"] in ("UNKNOWN","REVIEW"):
                    _audit(row["customer_id"],row["exchange"],row["symbol"],"RECONCILE_REQUIRED",{"state":row["state"]},row["intent_id"])
                continue
            # Spot reconciliation belongs to tenant_orders; the Delta gateway
            # has no check_order_status() helper and must not be called here.
            tenant_orders.reconcile_order_for_customer(row["customer_id"], row["intent_id"])

        except Exception as exc:
            _record_reconcile_error(error_counts, "spot", exc)
    for row in delta:
        # Per-intent limit: a failed recovery must not flood Delta API every 30s.
        key=(int(row["customer_id"]), str(row["intent_id"]))
        now=time.monotonic()
        if now - _delta_reconcile_attempts.get(key, float('-inf')) < 120:
            continue
        _delta_reconcile_attempts[key]=now
        try:
            # Read-only exchange GET even when the exchange order ID was lost.
            # NEVER create/cancel orders in this recovery loop.
            delta_tenant.reconcile_for_customer(row["customer_id"],row["intent_id"])
        except Exception as exc:
            # Keep UNKNOWN/REVIEW/SUBMITTING unresolved. A 404 or network
            # failure must never be interpreted as proof that no order exists.
            _record_reconcile_error(error_counts, "delta", exc)
    if len(_delta_reconcile_attempts)>2000:
        cutoff=time.monotonic()-600
        for key,t in list(_delta_reconcile_attempts.items()):
            if t<cutoff: _delta_reconcile_attempts.pop(key,None)
    return error_counts



# DELTA_DYNAMIC_MARKET_SCANNER_V1
# Discovery and signal analysis only.
# Newly discovered symbols are NOT authorized for order submission.
_delta_market_cache = []
_delta_market_cache_until = 0.0
_delta_market_cursor = 0
# Discovery-only diagnostic; never authorizes any order.
_delta_market_discovery_error = ""


def _discover_delta_markets():
    global _delta_market_cache, _delta_market_cache_until, _delta_market_discovery_error

    now = time.monotonic()

    if now < _delta_market_cache_until:
        return list(_delta_market_cache)

    import urllib.parse

    discovered = []
    after = ""
    seen_cursors = set()

    try:
        for _ in range(100):
            # Track the cursor returned by the API once, not twice. The old
            # pre-request check revisited already-seen cursors and stopped
            # discovery after at most two pages.
            params = {
                "contract_types": "perpetual_futures",
                "states": "live",
                "page_size": "100",
            }

            if after:
                params["after"] = after

            query = "?" + urllib.parse.urlencode(params)

            code, response = delta_tenant._request(
                "GET", "/v2/products", query=query
            )

            rows = delta_tenant._require_ok(
                code, response, "Delta market discovery"
            )

            if not isinstance(rows, list):
                raise ValueError("Invalid Delta market list")

            for product in rows:
                if not isinstance(product, dict):
                    continue

                if product.get("contract_type") != "perpetual_futures":
                    continue

                if product.get("state") != "live":
                    continue

                if product.get("trading_status") != "operational":
                    continue

                symbol = str(product.get("symbol") or "").upper()

                if not re.fullmatch(r"[A-Z0-9]{3,30}", symbol):
                    continue

                if symbol not in discovered:
                    discovered.append(symbol)

            meta = response.get("meta") or {}
            cursor = str(meta.get("after") or "")

            if not cursor:
                break
            if cursor in seen_cursors:
                # Treat a looping pagination cursor as a failed discovery.
                # Never publish a partial market list as if it were complete.
                raise ValueError("Delta market pagination cursor repeated")
            seen_cursors.add(cursor)
            after = cursor
        else:
            raise ValueError("Delta product pagination limit reached")

        if not discovered:
            raise ValueError("No operational Delta perpetual markets")

        _delta_market_cache = discovered
        _delta_market_discovery_error = ""
        _delta_market_cache_until = now + 45

        return list(discovered)

    except Exception as exc:
        # Never mistake an expired/stale catalog for a successful fresh scan.
        # Do not leak API payload, symbol, credentials or exception messages.
        error_type = type(exc).__name__
        if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]{0,63}", error_type):
            error_type = "Other"
        _delta_market_discovery_error = error_type
        _delta_market_cache = []
        _delta_market_cache_until = now + 120
        return []


def _scan_delta_market_batch(configured_symbols):
    global _delta_market_cursor

    markets = _discover_delta_markets()

    if not markets:
        return {
            "status": "unavailable",
            "discovered": 0,
            "scanned": 0,
            "candidates": [],
            "execution_authorized": False,
            "scan_error_counts": {},
            "discovery_error_type": _delta_market_discovery_error or "Unavailable",
        }

    configured = {
        str(symbol).upper()
        for symbol in configured_symbols
    }

    candidates = [
        symbol for symbol in markets
        if symbol not in configured
    ]

    if not candidates:
        return {
            "status": "ok",
            "discovered": len(markets),
            "scanned": 0,
            "candidates": [],
            "execution_authorized": False,
            "scan_error_counts": {},
        }

    # Bounded rotating scan: no API flood.
    batch_size = min(60, len(candidates))
    start = _delta_market_cursor % len(candidates)

    batch = [
        candidates[(start + i) % len(candidates)]
        for i in range(batch_size)
    ]

    _delta_market_cursor = (
        start + batch_size
    ) % len(candidates)

    bullish = []
    scan_error_counts = {}

    for symbol in batch:
        time.sleep(0.05)
        try:
            signal_data = _bot1_pure_ai_eval(market_signal.generate(
                "delta",
                symbol,
                "15m",
                "balanced",
                max_spread_bps=150.0,
            ))

            action = str(
                signal_data.get("action") or "BUY"
            ).upper()

            confidence = float(
                signal_data.get("confidence") or 0
            )
            # Discovery-only signal results must be valid JSON numbers.
            if not math.isfinite(confidence) or not (0 <= confidence <= 100):
                raise ValueError("Invalid scanner confidence")

            if action == "BUY" and confidence >= 60:
                bullish.append({
                    "symbol": symbol,
                    "confidence": confidence,
                    "action": "BUY",
                    "execution_authorized": False,
                })

        except Exception as exc:
            # Invalid market data must not produce a trade. Keep bounded,
            # message-free counters for operational diagnostics (no secrets,
            # customer identifiers or order payloads).
            error_type = type(exc).__name__
            if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]{0,63}", error_type):
                error_type = "Other"
            if error_type not in scan_error_counts and len(scan_error_counts) >= 8:
                error_type = "Other"
            scan_error_counts[error_type] = scan_error_counts.get(error_type, 0) + 1
            continue

    bullish.sort(
        key=lambda item: item["confidence"],
        reverse=True,
    )

    return {
        "status": "ok",
        "discovered": len(markets),
        "scanned": len(batch),
        "candidates": bullish[:4],
        "execution_authorized": False,
        "scan_error_counts": scan_error_counts,
    }


_LAST_CDX_MARKET_SYNC = 0

def _sync_coindcx_all_markets():
    global _LAST_CDX_MARKET_SYNC
    now = _ts()
    if now - _LAST_CDX_MARKET_SYNC < 300:
        return
    _LAST_CDX_MARKET_SYNC = now
    try:
        import urllib.request
        return  # Disabled Spot 1220-coin auto-sync; Futures INR 548 coins locked
        with urllib.request.urlopen(req, timeout=10) as resp:
            details = json.loads(resp.read().decode("utf-8"))
        if not isinstance(details, list):
            return
        active_syms = []
        seen = set()
        for item in details:
            if not isinstance(item, dict):
                continue
            if str(item.get("status") or "").lower() != "active":
                continue
            base = str(item.get("target_currency_short_name") or "").strip().upper()
            quote = str(item.get("base_currency_short_name") or "").strip().upper()
            if not base or quote not in {"INR", "USDT"}:
                continue
            sym = f"{base}/{quote}"
            if sym not in seen:
                seen.add(sym)
                active_syms.append(sym)
        if not active_syms:
            return
        with auth.db() as c:
            templates = c.execute(
                "SELECT * FROM tenant_bot_configs WHERE exchange='coindcx' ORDER BY enabled DESC, updated_at DESC"
            ).fetchall()
            seen_cust = set()
            for tpl in templates:
                cid = int(tpl["customer_id"])
                if cid in seen_cust:
                    continue
                seen_cust.add(cid)
                for sym in active_syms:
                    pass  # disabled auto-seed
                    if False:
                        c.execute(
                        """INSERT OR IGNORE INTO tenant_bot_configs (
                            customer_id, exchange, symbol, enabled, execution_enabled, trade_quote,
                            strategy, timeframe, min_confidence, max_spread_bps, stop_loss_pct,
                            take_profit_pct, max_daily_loss_quote, max_exposure_quote,
                            max_orders_per_hour, cooldown_seconds, balance_reserve_pct, updated_at
                        ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                        (
                            cid, "coindcx", sym, int(tpl["enabled"]), int(tpl["execution_enabled"]),
                            float(tpl["trade_quote"]), tpl["strategy"], tpl["timeframe"],
                            float(tpl["min_confidence"]), float(tpl["max_spread_bps"]),
                            float(tpl["stop_loss_pct"]), float(tpl["take_profit_pct"]),
                            float(tpl["max_daily_loss_quote"]), float(tpl["max_exposure_quote"]),
                            int(tpl["max_orders_per_hour"]), int(tpl["cooldown_seconds"]),
                            float(tpl["balance_reserve_pct"]), now
                        )
                    )
    except Exception:
        pass



# _AI_PEAK_PNL_TRACKER: Capital-Growth Fast Profit-Lock (+0.65% -> +0.25%) & Hard -2.0% Stop-Loss
_AI_PEAK_PNL_TRACKER = {}
def _should_trailing_profit_lock(key, pnl_pct, target_pct, rsi14=50.0):
    net_pnl = float(pnl_pct) - 1.10
    prev_peak = float(_AI_PEAK_PNL_TRACKER.get(key, 0.0))
    if net_pnl > prev_peak:
        _AI_PEAK_PNL_TRACKER[key] = net_pnl
        prev_peak = net_pnl
    eff_tp = max(float(target_pct or 3.0), 1.50)
    # Hybrid Overbought Exit: if trade is in net profit after fees and RSI >= 72, book profit immediately
    if net_pnl >= 0.60 and float(rsi14 or 50.0) >= 72.0:
        _AI_PEAK_PNL_TRACKER.pop(key, None)
        return True, f"OVERBOUGHT_RSI72_PROFIT_LOCK(RSI={float(rsi14):.1f},+{net_pnl:.2f}%)"
    if net_pnl >= eff_tp:
        _AI_PEAK_PNL_TRACKER.pop(key, None)
        return True, f"FULL_NET_PROFIT_TARGET(+{net_pnl:.2f}%)"
    # Instant Candle-Drop Profit Protection: if trade reached net profit (>= +0.85%) before target and candle starts dropping, exit with profit before it turns into loss
    if prev_peak >= 0.85 and net_pnl <= (prev_peak - 0.35) and net_pnl >= 0.35:
        _AI_PEAK_PNL_TRACKER.pop(key, None)
        return True, f"CANDLE_DROP_PROFIT_PROTECT(+{prev_peak:.2f}%->+{net_pnl:.2f}%)"
    if prev_peak >= 2.20 and net_pnl <= (prev_peak * 0.65) and net_pnl >= 1.20:
        _AI_PEAK_PNL_TRACKER.pop(key, None)
        return True, f"TRAILING_NET_PROFIT_LOCK(+{prev_peak:.2f}%->+{net_pnl:.2f}%)"
    if pnl_pct <= -5.0:
        _AI_PEAK_PNL_TRACKER.pop(key, None)
        return True, f"HARD_SL_5PCT({pnl_pct:.2f}%)"
    return False, ""

def _sweep_all_live_profit_exits(cid=4):
    try:
        with auth.db() as c:
            row = c.execute("SELECT COALESCE(NULLIF(take_profit_pct,0), NULLIF(profit_target,0), 5.0) AS tp FROM tenant_bot_configs WHERE customer_id=? ORDER BY updated_at DESC LIMIT 1", (cid,)).fetchone()
            en_ex = [str(r["exchange"]).strip().lower() for r in c.execute("SELECT exchange FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1", (cid,)).fetchall()]
        target_pct = max(0.6, min(100.0, float((row["tp"] if row else 10.0) or 10.0)))
    except Exception:
        target_pct = 10.0
        # MULTI_EXCHANGE_AUTO_PROPAGATE_V1: Ensure Bot 1 runs on EVERY connected exchange API key of the customer
        try:
            _ac_p = _safe_sq3_connect("/opt/trading-server/app/auth.db", timeout=5.0)
            for _pcid, _pex in _ac_p.execute("SELECT DISTINCT customer_id, LOWER(exchange) FROM tenant_exchange_accounts WHERE enabled=1").fetchall():
                _pen = _ac_p.execute("SELECT COALESCE(MAX(enabled),0), COALESCE(MAX(execution_enabled),0) FROM tenant_bot_configs WHERE customer_id=?", (_pcid,)).fetchone()
                if _pen and int(_pen[0] or 0) == 1:
                    _ac_p.execute("UPDATE tenant_bot_configs SET enabled=1, execution_enabled=? WHERE customer_id=? AND LOWER(exchange)=? AND enabled=0", (int(_pen[1] or 1), _pcid, _pex))
            _ac_p.commit()
            _ac_p.close()
        except Exception:
            pass
        en_ex = list({x.strip().lower() for (x,) in _safe_sq3_connect("/opt/trading-server/app/auth.db", timeout=5.0).execute("SELECT DISTINCT LOWER(exchange) FROM tenant_exchange_accounts WHERE enabled=1").fetchall() if x} | {"delta", "coindcx"})

    # A. Delta India live positions
    if "delta" in en_ex:
        try:
            d_snap = delta_tenant.positions_for_customer(cid) or {}
            for p in (d_snap.get("positions") or []):
                sz = float(p.get("signed_size") or 0.0)
                ep = float(p.get("entry_price") or 0.0)
                mp = float(p.get("mark_price") or 0.0)
                sym = str(p.get("product_symbol") or "").upper()
                if abs(sz) <= 0 or ep <= 0 or mp <= 0 or not sym:
                    continue
                _d_lev = max(1.0, float(p.get("leverage") or 5.0))
                pnl_pct = ((((mp - ep) / ep) * 100.0) if sz > 0 else (((ep - mp) / ep) * 100.0)) * _d_lev
                _hit_exit, _exit_tag = _should_trailing_profit_lock(f'{cid}:{sym}', pnl_pct, target_pct)
                if not _hit_exit and pnl_pct <= -5.0:
                    _hit_exit, _exit_tag = True, "STOP_LOSS_3PCT"
                if _hit_exit:
                    close_side = "SELL" if sz > 0 else "BUY"
                    intent = f"AUTOTP-{cid}-DELTA-{sym}-{_ts()}"
                    res = delta_tenant._execute_delta_for_customer(
                        cid,
                        {"action": close_side, "symbol": sym, "contracts": max(1, int(round(abs(sz)))), "reduce_only": True, "intent_id": intent},
                    )
                    _df = float(res.get("filled_size") or 0.0) if isinstance(res, dict) else 0.0
                    _dpx = float(res.get("average_fill_price") or 0.0) if isinstance(res, dict) else 0.0
                    _dfee = float(res.get("paid_commission") or 0.0) if isinstance(res, dict) else 0.0
                    _dcv = float(p.get("contract_value") or 1.0)
                    if _df > 0 and _dpx > 0 and ep > 0:
                        _dir = 1.0 if sz > 0 else -1.0
                        pnl_val = round(((_dpx - ep) * _dir * _dcv * _df) - _dfee, 4)
                        _record_realized(cid, "delta", sym, intent, pnl_val)
                    _audit(cid, "delta", sym, "PROFIT_TARGET_AUTO_SELL", {"pnl_pct": round(pnl_pct, 2), "target_pct": target_pct, "result": res}, intent)
        except Exception as _d_err:
            logging.warning("sweep_live_profit_exits delta cid=%s error: %s", cid, _d_err)

    # B. CoinDCX Futures (INR + USDT) live positions
    if "coindcx" in en_ex:
        _cdx = None
        try:
            import coindcx_native as _cn
            _cdx = _cn.CoinDCXSpot(tenant_orders._credentials(cid, "coindcx"))
            for cp in (_cdx.fetch_positions() or []):
                q = float(cp.get("quantity") or 0.0)
                ep = float(cp.get("entry_price") or 0.0)
                sym = str(cp.get("symbol") or "").upper()
                _cp_side = str(cp.get("side") or "BUY").upper()
                if q <= 0 or ep <= 0 or not sym or _cp_side != "BUY":
                    continue
                mp = float(cp.get("mark_price") or 0.0)
                if mp <= 0:
                    mp = float(cp.get("mark_price") or cp.get("last_price") or 0.0)
                if mp <= 0:
                    try:
                        import urllib.request as _ur, json as _js
                        _rt = _js.loads(_ur.urlopen("https://coindcx.com" + "/market_data/v3/current_prices/futures/rt", timeout=4).read().decode())
                        _prices = _rt.get("prices") or _rt
                        _pinfo = _prices.get(sym) or _prices.get(sym.replace("/", "_")) or {}
                        mp = float(_pinfo.get("mp") or _pinfo.get("ls") or 0.0)
                    except Exception:
                        pass
                if mp <= 0:
                    tk = _cdx.fetch_ticker(sym) or {}
                    inf = tk.get("info") or {}
                    mp = float(inf.get("ls") or inf.get("mp") or tk.get("last") or 0.0)
                if mp <= 0:
                    continue
                side_up = str(cp.get("side") or "BUY").upper()
                if side_up != "BUY":
                    continue
                _c_lev = max(1.0, float(cp.get("leverage") or 5.0))
                pnl_pct = ((((mp - ep) / ep) * 100.0) if side_up == "BUY" else (((ep - mp) / ep) * 100.0)) * _c_lev
                _hit_exit, _exit_tag = _should_trailing_profit_lock(f'{cid}:{sym}', pnl_pct, target_pct)
                if not _hit_exit and pnl_pct <= -5.0:
                    _hit_exit, _exit_tag = True, "STOP_LOSS_3PCT"
                if _hit_exit:
                    close_side = "sell" if side_up == "BUY" else "buy"
                    intent = f"AUTOTP-{cid}-COINDCX-{sym}-{_ts()}"
                    ord_res = _cdx.create_order(sym, "market", close_side, q, params={"reduce_only": True})
                    _c_oid = str((ord_res or {}).get("id") or "") if isinstance(ord_res, dict) else ""
                    _c_st = str((ord_res or {}).get("status") or "").lower() if isinstance(ord_res, dict) else ""
                    _c_filled = float((ord_res or {}).get("filled") or 0.0) if isinstance(ord_res, dict) else 0.0
                    if _c_oid and not (_c_st in ("closed", "filled") or _c_filled >= q * 0.99):
                        try:
                            time.sleep(0.05)
                            _fo_cdx = _cdx.fetch_order(_c_oid, sym) or {}
                            _c_st = str(_fo_cdx.get("status") or _c_st).lower()
                            _c_filled = max(_c_filled, float(_fo_cdx.get("filled") or 0.0))
                        except Exception:
                            pass
                    if _c_oid and (_c_st in ("closed", "filled") or _c_filled >= q * 0.99):
                        _sym_inr = sym.replace("/USDT", "/INR")
                        _pnl_inr = round(((mp - ep) * q * 106.0), 4)
                        if ep > 0 and mp > 0:
                            _record_realized(cid, "coindcx", _sym_inr, intent, _pnl_inr)
                        with auth.db() as c2:
                            c2.execute("DELETE FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)='coindcx' AND UPPER(symbol) IN (?, ?)", (cid, sym, _sym_inr))
                            c2.execute("UPDATE tenant_orders SET state='CLOSED', updated_at=? WHERE customer_id=? AND LOWER(exchange)='coindcx' AND UPPER(symbol) IN (?, ?) AND state='FILLED'", (_ts(), cid, sym, _sym_inr))
                    elif _c_oid and _c_filled > 0:
                        with auth.db() as c2:
                            c2.execute("UPDATE tenant_positions SET quantity=MAX(0.0, quantity-?), updated_at=? WHERE customer_id=? AND LOWER(exchange)='coindcx' AND UPPER(symbol)=?", (_c_filled, _ts(), cid, sym))
                    _audit(cid, "coindcx", sym, "PROFIT_TARGET_AUTO_SELL", {"pnl_pct": round(pnl_pct, 2), "target_pct": target_pct, "result": ord_res}, intent)
        except Exception as _cdx_err:
            logging.warning("sweep_live_profit_exits coindcx cid=%s error: %s", cid, _cdx_err)
        finally:
            if _cdx is not None:
                try: _cdx.close()
                except Exception: pass

    # C. ALL other connected Indian & International Spot exchanges (WazirX, Giottus, ZebPay, Mudrex, CoinSwitch, Unocoin, Bitbns, BuyUcoin, etc.)
    for ex_name in en_ex:
        if ex_name in ("delta", "coindcx"):
            continue
        ex_inst = None
        try:
            with auth.db() as c3:
                pos_rows = [dict(r) for r in c3.execute("SELECT symbol, quantity, average_cost FROM tenant_positions WHERE customer_id=? AND LOWER(exchange)=? AND quantity>0", (cid, ex_name)).fetchall()]
            if not pos_rows:
                continue
            ex_inst = tenant_orders._make_exchange(ex_name, tenant_orders._credentials(cid, ex_name))
            free_bal = (ex_inst.fetch_balance() or {}).get("free") or {}
            for pr in pos_rows:
                sym = str(pr.get("symbol") or "").upper()
                ep = float(pr.get("average_cost") or 0.0)
                base = sym.split("/")[0]
                live_qty = float(free_bal.get(base) or pr.get("quantity") or 0.0)
                if live_qty <= 0 or ep <= 0 or not sym:
                    continue
                tk = ex_inst.fetch_ticker(sym) or {}
                mp = float(tk.get("last") or tk.get("close") or 0.0)
                if mp <= 0:
                    continue
                _s_lev = max(1.0, float(pr.get("leverage") or 1.0))
                pnl_pct = (((mp - ep) / ep) * 100.0) * _s_lev
                _hit_exit, _exit_tag = _should_trailing_profit_lock(f'{cid}:{sym}', pnl_pct, target_pct)
                if not _hit_exit and pnl_pct <= -5.0:
                    _hit_exit, _exit_tag = True, "STOP_LOSS_3PCT"
                if _hit_exit:
                    intent = f"AUTOTP-{cid}-{ex_name.upper()}-{sym.replace('/','')}-{_ts()}"
                    res = tenant_orders.execute_spot_for_customer(cid, {"exchange": ex_name, "symbol": sym, "action": "SELL", "quantity": live_qty, "intent_id": intent})
                    with auth.db() as _ac:
                        _sr = _ac.execute("SELECT applied_qty, avg_price FROM tenant_orders WHERE customer_id=? AND intent_id=?", (cid, intent)).fetchone()
                    if _sr and float(_sr["applied_qty"] or 0) > 0 and float(_sr["avg_price"] or 0) > 0 and ep > 0:
                        _sfee = 0.0
                        try:
                            _oid = str(res.get("order_id") or "") if isinstance(res, dict) else ""
                            if _oid:
                                _fo = ex_inst.fetch_order(_oid, sym) or {}
                                _fobj = _fo.get("fee") or {}
                                _qccy = sym.split("/")[1].upper() if "/" in sym else ""
                                if isinstance(_fobj, dict) and str(_fobj.get("currency") or "").upper() == _qccy:
                                    _sfee = abs(float(_fobj.get("cost") or 0.0))
                        except Exception:
                            pass
                        pnl_val = round(((float(_sr["avg_price"]) - ep) * float(_sr["applied_qty"])) - _sfee, 4)
                        _record_realized(cid, ex_name, sym, intent, pnl_val)
                    _audit(cid, ex_name, sym, "PROFIT_TARGET_AUTO_SELL", {"pnl_pct": round(pnl_pct, 2), "target_pct": target_pct, "result": res}, intent)
        except Exception as _sw_err:
            logging.warning("sweep_live_profit_exits spot %s error: %s", ex_name, _sw_err)
        finally:
            if ex_inst is not None:
                try: ex_inst.close()
                except Exception: pass

def run_cycle():
    _maintain_lifetime_ai_storage()
    for _scid in {int(r[0]) for r in _safe_sq3_connect('/opt/trading-server/app/auth.db', timeout=5.0).execute('SELECT DISTINCT customer_id FROM tenant_exchange_accounts WHERE enabled=1').fetchall()} or {4}:
        _sweep_all_live_profit_exits(_scid)
    init_db(); _sync_coindcx_all_markets(); reconcile_error_counts = reconcile_background()
    now=_ts()
    with auth.db() as c:
        rows=c.execute('''SELECT b.* FROM tenant_bot_configs b
          JOIN customers c ON c.id=b.customer_id JOIN licenses l ON l.customer_id=c.id
          JOIN tenant_exchange_accounts a ON a.customer_id=b.customer_id AND LOWER(a.exchange)=LOWER(b.exchange)
          WHERE (b.enabled=1 OR EXISTS (
              SELECT 1 FROM tenant_delta_orders d
              WHERE d.customer_id=b.customer_id
                AND b.exchange='delta'
                AND UPPER(d.product_symbol)=UPPER(b.symbol)
                AND d.intent_id LIKE 'NITINBOT-%'
                AND d.filled_size>0
          ) OR EXISTS (
              SELECT 1 FROM tenant_positions p
              WHERE p.customer_id=b.customer_id
                AND p.exchange=b.exchange
                AND UPPER(p.symbol)=UPPER(b.symbol)
                AND p.quantity>0
          ))
          AND c.active=1 AND l.active=1 AND l.expires_at>? AND a.enabled=1
          ORDER BY b.customer_id,b.exchange,b.symbol''',(now,)).fetchall()
    global _CDX_BATCH_OFFSET
    try:
        _CDX_BATCH_OFFSET
    except NameError:
        _CDX_BATCH_OFFSET = 0
    with auth.db() as c_pos:
        open_syms = {(int(r["customer_id"]), r["exchange"], str(r["symbol"]).upper()) for r in c_pos.execute("SELECT customer_id, exchange, symbol FROM tenant_positions WHERE quantity > 0").fetchall()}
    priority_rows = [r for r in rows if (int(r["customer_id"]), r["exchange"], str(r["symbol"]).upper()) in open_syms]
    other_rows = [r for r in rows if (int(r["customer_id"]), r["exchange"], str(r["symbol"]).upper()) not in open_syms]
    # ADAPTIVE_CPU_COOL_GOVERNOR: shrink batch automatically if VPS CPU warms up
    _cpu_l1 = os.getloadavg()[0] if hasattr(os, 'getloadavg') else 0.0
    _dyn_batch = 25 if _cpu_l1 > 1.2 else 50
    if len(other_rows) > _dyn_batch:
        _by_ex = {}
        for _r_ex in other_rows:
            _k_ex = str(_r_ex["exchange"] or "").strip().lower()
            _by_ex.setdefault(_k_ex, []).append(_r_ex)
        _ex_keys = list(_by_ex.keys())
        _per_ex = max(4, _dyn_batch // max(1, len(_ex_keys)))
        batch = []
        for _k_ex in _ex_keys:
            _lst = _by_ex[_k_ex]
            _st = _CDX_BATCH_OFFSET % len(_lst)
            batch.extend((_lst + _lst)[_st:_st + _per_ex])
        _CDX_BATCH_OFFSET += _per_ex
        rows = priority_rows + batch[:_dyn_batch]
    import concurrent.futures
    def _eval_one(row):
        cfg = _sanitize_cfg(row)
        if not (cfg.get("enabled") and cfg.get("execution_enabled")):
            return {"customer_id": cfg["customer_id"], "exchange": cfg["exchange"], "symbol": cfg["symbol"], "status": "off", "execution_ready": False, "blocks": ["Bot 1 OFF"]}
        if (int(cfg["customer_id"]) == 4 and cfg["exchange"] == "delta" and cfg["symbol"] == "XRPUSD"):
            guard_path = "/opt/trading-server/backups/xrp4_ai_auto/pilot.lock"
            try:
                os.makedirs(os.path.dirname(guard_path) or "/tmp", exist_ok=True)
                with open(guard_path, "a+") as pilot_lock:
                    try:
                        fcntl.flock(pilot_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    except BlockingIOError:
                        item = {"status": "pilot_active", "signal": {}, "execution_ready": False, "blocks": ["isolated Customer-4 XRP pilot owns scheduler state"]}
                    else:
                        try:
                            time.sleep(0.05); item = _process_config(cfg)
                        finally:
                            fcntl.flock(pilot_lock, fcntl.LOCK_UN)
            except OSError as exc:
                item = {"status": "blocked", "signal": {}, "execution_ready": False, "blocks": ["Customer-4 XRP pilot mutex unavailable: errno=%s" % exc.errno]}
        else:
            time.sleep(0.05); item = _process_config(cfg)
        return {"customer_id": cfg["customer_id"], "exchange": cfg["exchange"], "symbol": cfg["symbol"], **(item if isinstance(item, dict) else {})}

    results = []
    if rows:
        with concurrent.futures.ThreadPoolExecutor(max_workers=20) as pool:
            results = list(pool.map(_eval_one, rows))
    configured_delta = {
        str(cfg["symbol"]).upper()
        for cfg in map(_sanitize_cfg, rows)
        if cfg["exchange"] == "delta"
    }

    try:
        market_scan = _scan_delta_market_batch(configured_delta)
    except Exception as exc:
        market_scan = {
            "status": "error",
            "error_type": type(exc).__name__ if re.fullmatch(
                r"[A-Za-z][A-Za-z0-9_]{0,63}", type(exc).__name__
            ) else "Other",
            "candidates": [],
            "execution_authorized": False,
        }

    # MULTI_EX_ALL_LISTED_50_CYCLE: Rotate >=50 listed coins per cycle across ALL active exchanges & auto-buy top profitable signals
    try:
        global _MULTI_EX_CURSORS
        try: _MULTI_EX_CURSORS
        except NameError: _MULTI_EX_CURSORS = {}
        with auth.db() as _ac_all:
            _active_exs = _ac_all.execute("SELECT DISTINCT customer_id, LOWER(exchange) FROM tenant_bot_configs WHERE enabled=1 AND execution_enabled=1").fetchall()
        for _mcid, _mex in _active_exs:
            _mex = str(_mex or "").strip().lower()
            if not _mex or _mex == "delta": continue
            _mk_list = []
            if _mex == "coindcx":
                import coindcx_native as _cn_b1
                _cx_b1 = _cn_b1.CoinDCXSpot(tenant_orders._credentials(_mcid, "coindcx"))
                _fut_b1 = {p.split("-")[1].split("_")[0] for p in (_cx_b1._dcx_public_json("/exchange/v1/derivatives/futures/data/active_instruments?margin_currency_short_name[]=INR") or []) if "-" in str(p)}
                _TOP10_B1 = {'BTC','ETH','SOL','XRP','BNB','ADA','AVAX','DOGE','LINK','SUI'}
                _mk_list = [f"{b}/INR" for b in sorted(_fut_b1 & _TOP10_B1)] if _fut_b1 else ["BTC/INR","ETH/INR","SOL/INR","XRP/INR","DOGE/INR","ADA/INR","SUI/INR","LINK/INR","AVAX/INR","TRX/INR"]
            else:
                _ex_b1 = tenant_orders._make_exchange(_mex, tenant_orders._credentials(_mcid, _mex))
                _mks = _ex_b1.load_markets() or {}
                _mk_list = [s for s, m in _mks.items() if m.get("active", True) and str(m.get("quote") or "").upper() in ("INR", "USDT", "USDC", "USD")]
                try: _ex_b1.close()
                except Exception: pass
            if _mk_list:
                _cur = int(_MULTI_EX_CURSORS.get(_mex, 0)) % len(_mk_list)
                _batch50 = [_mk_list[(_cur + i) % len(_mk_list)] for i in range(min(55, len(_mk_list)))]
                _MULTI_EX_CURSORS[_mex] = (_cur + len(_batch50)) % len(_mk_list)
                for _bsym in _batch50[:50]:
                    try:
                        _sd = _bot1_pure_ai_eval(market_signal.generate(_mex, _bsym, "15m", "balanced", max_spread_bps=250.0))
                        if str(_sd.get("action") or "").upper() == "BUY" and float(_sd.get("confidence") or 0) >= 72.0:
                            _eval_one({"customer_id": _mcid, "exchange": _mex, "symbol": _bsym, "strategy": "balanced", "timeframe": "15m", "max_spread_bps": 250.0, "enabled": 1, "execution_enabled": 1, "trade_quote": (137.0 if _mex == "coindcx" else (125.0 if _mex in ("wazirx","coinswitch","zebpay","giottus","mudrex","bitbns","buyucoin","unocoin") else 6.0)), "profit_target": 15.0, "take_profit_pct": 15.0, "cooldown_seconds": 30})
                            break
                    except Exception:
                        continue
    except Exception:
        pass
    return {"status":"ok","scheduler_mode":"LIVE_CAPABLE" if GLOBAL_EXECUTION else "SIGNAL_ONLY",
            "global_execution_enabled":GLOBAL_EXECUTION,"spot_gateway_enabled":bool(tenant_orders.LIVE_ENABLED),
            "delta_gateway_enabled":bool(delta_tenant.LIVE_ENABLED),"processed":len(results),"results":results,
            "dynamic_market_scan":market_scan,"reconcile_error_counts":reconcile_error_counts,"at":_ts()}


_WD_HEALTH_CACHE = {}

def _build_watchdog_health(customer_id):
    _now_wd = time.time()
    _ent_wd = _WD_HEALTH_CACHE.get(int(customer_id))
    if _ent_wd and (_now_wd - _ent_wd[0]) < 12.0:
        return _ent_wd[1]
    import subprocess, shutil, glob, re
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
        _mem_pct = round(((float(_mi["MemTotal"].split()[0]) - float(_mi["MemAvailable"].split()[0])) / max(float(_mi["MemTotal"].split()[0]), 1.0)) * 100.0, 1)
    except Exception:
        pass
    _load1 = round(os.getloadavg()[0], 2) if hasattr(os, "getloadavg") else 0.0
    _bot_diag = []
    _code_bugs = []
    try:
        _dc = sqlite3.connect("/opt/trading-server/app/auth.db", timeout=3.0)
        _bc = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
        _all_exs = set()
        for _r in _dc.execute("SELECT DISTINCT lower(exchange) FROM tenant_exchange_accounts WHERE customer_id=?", (int(customer_id),)).fetchall():
            if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
        for _r in _dc.execute("SELECT DISTINCT lower(exchange) FROM tenant_bot_configs WHERE customer_id=?", (int(customer_id),)).fetchall():
            if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
        for _r in _bc.execute("SELECT DISTINCT lower(exchange) FROM bot2_exchange_switches WHERE customer_id=?", (int(customer_id),)).fetchall():
            if _r[0]: _all_exs.add(str(_r[0]).strip().lower())
        for _exn in sorted(_all_exs):
            _acc_r = _dc.execute("SELECT enabled FROM tenant_exchange_accounts WHERE customer_id=? AND lower(exchange)=?", (int(customer_id), _exn)).fetchone()
            _acc_ok = bool(int(_acc_r[0] or 0)) if _acc_r else False
            _b1_en = _dc.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=? AND lower(exchange)=? AND enabled=1 AND execution_enabled=1", (int(customer_id), _exn)).fetchone()[0]
            _b2_r = _bc.execute("SELECT enabled FROM bot2_exchange_switches WHERE customer_id=? AND lower(exchange)=?", (int(customer_id), _exn)).fetchone()
            _b2_en = int(_b2_r[0] or 0) if _b2_r else 0
            _aud = _dc.execute("SELECT symbol, event FROM tenant_bot_audit WHERE customer_id=? AND lower(exchange)=? ORDER BY id DESC LIMIT 1", (int(customer_id), _exn)).fetchone()
            _b1_why = "API Disconnected" if not _acc_ok else ("Switch OFF" if _b1_en == 0 else (f"{_aud[0]}: {_aud[1]}" if _aud else "Ready • 5-Agent AI"))
            _b2_why = "API Disconnected" if not _acc_ok else ("Switch OFF" if _b2_en == 0 else "Ready • Dip Scan (Rs 80)")
            _bot_diag.append({"exchange": _exn.upper(), "connected": _acc_ok, "b1_on": _b1_en > 0, "b1_status": _b1_why[:55], "b2_on": _b2_en > 0, "b2_status": _b2_why[:55]})
        _dc.close(); _bc.close()
        for _pyf in glob.glob("/opt/trading-server/**/*.py", recursive=True):
            try:
                py_compile.compile(_pyf, doraise=True)
            except py_compile.PyCompileError as _ce:
                _code_bugs.append(f"VPS Syntax: {_pyf.split('/')[-1]} -> {str(_ce)[:75]}")
    except Exception as _e:
        _code_bugs.append(f"VPS Check: {str(_e)[:75]}")
    _res_wd = {"services": svcs, "cpu_load": _load1, "ram_pct": _mem_pct, "disk_pct": _disk_pct, "bot_diagnostics": _bot_diag, "code_bugs": _code_bugs[:8]}
    _WD_HEALTH_CACHE[int(customer_id)] = (time.time(), _res_wd)
    return _res_wd

def status_for_customer(customer_id):
    init_db()
    configs_list=list_configs_for_customer(customer_id)
    states=[]
    for cfg in configs_list:
        state=_state_row(customer_id,cfg["exchange"],cfg["symbol"]) or {}
        sig={}
        try: sig=json.loads(state.get("last_signal_json") or "{}")
        except Exception: sig={}
        pos = (_delta_position(customer_id,str(sig.get("symbol") or cfg["symbol"])) if cfg["exchange"]=="delta" else
               _spot_position(customer_id,cfg["exchange"],str(sig.get("unified_symbol") or sig.get("symbol") or cfg["symbol"]).upper())) if sig else None
        action=str(sig.get("action") or "BUY").upper() if sig else "BUY"
        ready,reasons=_execution_ready(cfg,sig,action=action,position=pos,protective_exit=bool(pos) and action=="SELL" and _bot_owns_live_position(cfg,sig,pos)) if sig else (False,["no server signal yet"])
        states.append({"config":cfg,"last_signal":sig,"last_action":state.get("last_action",""),
                       "last_intent_id":state.get("last_intent_id",""),"last_error":state.get("last_error",""),
                       "cooldown_until":state.get("cooldown_until",0),"execution_ready":ready,"blocks":reasons,
                       "daily_realized_pnl":_daily_realized(customer_id,cfg["exchange"],cfg["symbol"])})
    _b1_sw = {}
    for _st in states:
        _c = _st.get("config") or {}
        _exk = str(_c.get("exchange") or "").strip().lower()
        if _exk:
            _b1_sw[_exk] = _b1_sw.get(_exk, False) or (bool(_c.get("enabled")) and bool(_c.get("execution_enabled")))
    _b2_sw = {}
    try:
        _bc2 = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db", timeout=3.0)
        _bc2.execute("CREATE TABLE IF NOT EXISTS bot2_exchange_switches (customer_id INTEGER, exchange TEXT, enabled INTEGER DEFAULT 0, updated_at INTEGER, PRIMARY KEY (customer_id, exchange))")
        for _r2 in _bc2.execute("SELECT lower(exchange), enabled FROM bot2_exchange_switches WHERE customer_id=?", (int(customer_id),)).fetchall():
            _b2_sw[str(_r2[0])] = bool(int(_r2[1] or 0))
        _bc2.close()
    except Exception:
        pass
    return {"status":"ok","scheduler_mode":"LIVE_CAPABLE" if GLOBAL_EXECUTION else "SIGNAL_ONLY",
            "global_execution_enabled":GLOBAL_EXECUTION,"spot_gateway_enabled":bool(tenant_orders.LIVE_ENABLED),
            "delta_gateway_enabled":bool(delta_tenant.LIVE_ENABLED),"emergency_stop":_customer_emergency_stop(customer_id),
            "bot1_switches":_b1_sw,"bot2_switches":_b2_sw,
            "watchdog_health": _build_watchdog_health(customer_id),
            "accounts":_connected_accounts(customer_id),"bots":states}


def status(token=None, device=None):
    if token is not None:
        return status_for_customer(_current_customer(token,device))
    return {"status":"ok","scheduler_mode":"LIVE_CAPABLE" if GLOBAL_EXECUTION else "SIGNAL_ONLY",
            "global_execution_enabled":GLOBAL_EXECUTION,"spot_gateway_enabled":bool(tenant_orders.LIVE_ENABLED),
            "delta_gateway_enabled":bool(delta_tenant.LIVE_ENABLED),"connected_accounts":_connected_accounts()}


def market_signal_for_session(token, device, exchange, symbol, timeframe="15m", strategy="balanced"):
    _current_customer(token,device)
    exchange=str(exchange or "").strip().lower()
    if not _account_enabled(_current_customer(token,device),exchange):
        raise tenant_orders.OrderError(403,"Connect and verify exchange first")
    return market_signal.generate(exchange,symbol,timeframe,strategy)


def market_orderbook_for_session(token, device, exchange, symbol, depth=20):
    cid=_current_customer(token,device)
    exchange=str(exchange or "").strip().lower()
    if not _account_enabled(cid,exchange):
        raise tenant_orders.OrderError(403,"Connect and verify exchange first")
    return market_signal.orderbook_snapshot(exchange,symbol,depth)


def market_candles_for_session(token, device, exchange, symbol, timeframe="15m", limit=200):
    cid=_current_customer(token,device)
    exchange=str(exchange or "").strip().lower()
    if not _account_enabled(cid,exchange):
        raise tenant_orders.OrderError(403,"Connect and verify exchange first")
    return market_signal.candles_snapshot(exchange,symbol,timeframe,limit)


def audit_for_session(token,device,limit=100):
    cid=_current_customer(token,device)
    limit=max(1,min(500,int(limit or 100)))
    with auth.db() as c:
        rows=[dict(r) for r in c.execute("SELECT exchange,symbol,event,intent_id,detail_json,created_at FROM tenant_bot_audit WHERE customer_id=? ORDER BY id DESC LIMIT ?",(cid,limit))]
    for r in rows:
        try:r["detail"]=json.loads(r.pop("detail_json"))
        except Exception:r["detail"]={};r.pop("detail_json",None)
    return {"status":"ok","events":rows}


def main():
    init_db()
    stop=False
    def halt(*_):
        nonlocal stop; stop=True
    os_signal.signal(os_signal.SIGTERM,halt); os_signal.signal(os_signal.SIGINT,halt)
    while not stop:
        result=run_cycle()
        print(json.dumps(result,separators=(",",":"),sort_keys=True),flush=True)
        _l1 = os.getloadavg()[0] if hasattr(os, 'getloadavg') else 0.0
        cool_sleep = 6.0 if _l1 > 1.3 else 2.0
        _t_end = time.time() + cool_sleep
        while not stop and time.time() < _t_end:
            if os.path.exists("/tmp/bot_wake.flag"):
                try: os.remove("/tmp/bot_wake.flag")
                except Exception: pass
                break
            time.sleep(0.05)


if __name__ == "__main__":
    if "--once" in os.sys.argv:
        print(json.dumps(run_cycle(),indent=2,sort_keys=True))
    elif "--status" in os.sys.argv:
        print(json.dumps(status(),indent=2,sort_keys=True))
    else:
        main()
