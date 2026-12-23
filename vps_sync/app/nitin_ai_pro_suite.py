import math, statistics

def _ema(vals, period):
    if not vals: return 0.0
    k = 2.0 / (period + 1)
    e = float(vals[0])
    for v in vals[1:]:
        e = float(v) * k + e * (1.0 - k)
    return e

def _rsi(closes, period=14):
    if len(closes) <= period: return 50.0
    gains, losses = [], []
    for i in range(len(closes) - period, len(closes)):
        d = closes[i] - closes[i - 1]
        gains.append(max(d, 0.0))
        losses.append(max(-d, 0.0))
    ag, al = sum(gains) / period, sum(losses) / period
    return 100.0 if al == 0 else round(100.0 - (100.0 / (1.0 + ag / al)), 2)

def compute_az_indicators(closes, highs, lows, vols):
    n = len(closes)
    px = float(closes[-1]) if closes else 0.0
    if n < 26 or px <= 0:
        return {"trend_dir": "SIDEWAYS", "support": px, "resistance": px, "sr_signal": "MID", "az_score": 0, "adx14": 20.0, "stoch_rsi": 50.0, "mfi14": 50.0, "cci20": 0.0, "williams_r": -50.0, "cmf20": 0.0, "obv_trend": "FLAT", "ichimoku": "NEUTRAL", "psar_trend": "BUY", "keltner_pos": "MID"}
    # 1. RSI 7, 14, 21
    rsi7, rsi14, rsi21 = _rsi(closes, 7), _rsi(closes, 14), _rsi(closes, 21)
    # 2. ADX(14)
    trs, pdm, mdm = [], [], []
    for i in range(1, n):
        trs.append(max(highs[i] - lows[i], abs(highs[i] - closes[i - 1]), abs(lows[i] - closes[i - 1])))
        u, d = highs[i] - highs[i - 1], lows[i - 1] - lows[i]
        pdm.append(u if (u > d and u > 0) else 0.0)
        mdm.append(d if (d > u and d > 0) else 0.0)
    atr14 = max(sum(trs[-14:]) / 14.0, 1e-9)
    pdi = 100.0 * ((sum(pdm[-14:]) / 14.0) / atr14)
    mdi = 100.0 * ((sum(mdm[-14:]) / 14.0) / atr14)
    adx14 = round(100.0 * abs(pdi - mdi) / max(pdi + mdi, 1e-9), 2)
    # 3. Stochastic RSI(14)
    r_win = [_rsi(closes[:k], 14) for k in range(max(15, n - 14), n + 1)]
    r_lo, r_hi = min(r_win), max(r_win)
    stoch_rsi = round(((r_win[-1] - r_lo) / max(r_hi - r_lo, 1e-9)) * 100.0, 2)
    # 4. Parabolic SAR approximation
    psar_trend = "BUY" if px > min(lows[-5:-1]) and _ema(closes[-10:], 5) >= _ema(closes[-10:], 9) else "SELL"
    # 5. Keltner Bands(20, 2)
    ema20 = _ema(closes[-20:], 20)
    kelt_up, kelt_lo = ema20 + 2.0 * atr14, ema20 - 2.0 * atr14
    keltner_pos = "UPPER" if px > kelt_up else ("LOWER" if px < kelt_lo else "MID")
    # 6. Ichimoku Cloud (Tenkan 9, Kijun 26, Senkou A/B)
    tenkan = (max(highs[-9:]) + min(lows[-9:])) / 2.0
    kijun = (max(highs[-26:]) + min(lows[-26:])) / 2.0
    span_a = (tenkan + kijun) / 2.0
    span_b = (max(highs[-min(n, 52):]) + min(lows[-min(n, 52):])) / 2.0
    cloud_top = max(span_a, span_b)
    ichimoku = "BULLISH" if (px > cloud_top and tenkan >= kijun) else ("BEARISH" if px < min(span_a, span_b) else "NEUTRAL")
    # 7. CCI(20) & Williams %R(14)
    tps = [(highs[i] + lows[i] + closes[i]) / 3.0 for i in range(n - 20, n)]
    sma_tp = sum(tps) / 20.0
    mad = max(sum(abs(x - sma_tp) for x in tps) / 20.0, 1e-9)
    cci20 = round((tps[-1] - sma_tp) / (0.015 * mad), 2)
    hh14, ll14 = max(highs[-14:]), min(lows[-14:])
    williams_r = round(-100.0 * ((hh14 - px) / max(hh14 - ll14, 1e-9)), 2)
    # 8. OBV, MFI(14), CMF(20)
    obv = 0.0
    for i in range(1, n):
        if closes[i] > closes[i - 1]: obv += vols[i]
        elif closes[i] < closes[i - 1]: obv -= vols[i]
    obv_trend = "UP" if obv > 0 else "DOWN"
    pos_mf, neg_mf = 0.0, 0.0
    for i in range(n - 14, n):
        tp_c = (highs[i] + lows[i] + closes[i]) / 3.0
        tp_p = (highs[i - 1] + lows[i - 1] + closes[i - 1]) / 3.0
        if tp_c >= tp_p: pos_mf += tp_c * vols[i]
        else: neg_mf += tp_c * vols[i]
    mfi14 = round(100.0 if neg_mf == 0 else 100.0 - (100.0 / (1.0 + pos_mf / neg_mf)), 2)
    mfv_sum, vol_sum = 0.0, 0.0
    for i in range(n - 20, n):
        hl = max(highs[i] - lows[i], 1e-9)
        mfm = ((closes[i] - lows[i]) - (highs[i] - closes[i])) / hl
        mfv_sum += mfm * vols[i]
        vol_sum += vols[i]
    cmf20 = round(mfv_sum / max(vol_sum, 1e-9), 4)
    score = sum([
        1 if rsi7 > rsi14 and rsi14 < 65 else 0,
        1 if adx14 >= 18.0 and pdi >= mdi else 0,
        1 if stoch_rsi < 82.0 and stoch_rsi > 20.0 else 0,
        1 if psar_trend == "BUY" else 0,
        1 if ichimoku == "BULLISH" else 0,
        1 if cmf20 >= -0.05 and mfi14 < 78.0 else 0,
    ])
    kit4_votes = 0
    try:
        import crypto_ai_strategy as _cas
        _c_arr = [float(x) for x in closes]
        _h_arr = [float(x) for x in highs]
        _l_arr = [float(x) for x in lows]
        _v_arr = [float(x) for x in vols]
        # 1. Supertrend + EMA (9/21/50/200)
        _st_line, _st_dir = _cas.supertrend(_h_arr, _l_arr, _c_arr, n=10, mult=3)
        _e9, _e21, _e50 = _cas.ema(_c_arr, 9)[-1], _cas.ema(_c_arr, 21)[-1], _cas.ema(_c_arr, 50)[-1]
        _e200 = _cas.ema(_c_arr, 200)[-1] if len(_c_arr) >= 200 else _e50
        _ind1 = bool((_st_dir and _st_dir[-1] == 1) and (_e9 > _e21 >= _e50) and (_c_arr[-1] >= _e200))
        # 2. ADX (> 20 trend strength)
        _adx_res = _cas.adx(_h_arr, _l_arr, _c_arr, n=14)
        _adx_list = _adx_res[0] if isinstance(_adx_res, tuple) else _adx_res
        _adx_v = _adx_list[-1] if _adx_list else None
        _ind2 = bool(_adx_v is not None and float(_adx_v) >= 20.0)
        # 3. VWAP + OBV
        _vwap_v = _cas.vwap(_h_arr, _l_arr, _c_arr, _v_arr)[-1]
        _obv_s = _cas.obv(_c_arr, _v_arr)
        _ind3 = bool((_vwap_v is not None and _c_arr[-1] >= float(_vwap_v)) and (len(_obv_s) >= 2 and _obv_s[-1] >= _obv_s[-2]))
        # 4. RSI (14) + MACD
        _rsi_v = _cas.rsi(_c_arr, n=14)[-1]
        _m_line, _m_sig, _m_hist = _cas.macd(_c_arr)
        _ind4 = bool((_rsi_v is not None and 42.0 <= float(_rsi_v) <= 72.0) and (_m_line[-1] >= _m_sig[-1]))
        kit4_votes = sum([1 if _ind1 else 0, 1 if _ind2 else 0, 1 if _ind3 else 0, 1 if _ind4 else 0])
        if kit4_votes >= 3:
            score += 1  # Safe non-blocking confidence boost only
    except Exception:
        pass
    # Trend + Support/Resistance (S/R) Engine
    _e9, _e21, _e50 = _ema(closes[-25:], 9), _ema(closes[-45:], 21), _ema(closes[-min(n, 60):], 50)
    _win_sr = min(n, 30)
    support_lvl = min(lows[-_win_sr:])
    resistance_lvl = max(highs[-_win_sr:])
    _sr_span = max(resistance_lvl - support_lvl, px * 0.002)
    trend_dir = "UPTREND" if (_e9 > _e21 and px >= _e50 and adx14 >= 18.0) else ("DOWNTREND" if (_e9 < _e21 and px <= _e50 and adx14 >= 18.0) else "SIDEWAYS")
    if px <= support_lvl + (_sr_span * 0.25) and closes[-1] >= closes[-2]:
        sr_signal = "SUPPORT_BOUNCE"
    elif px >= resistance_lvl * 0.998 and closes[-1] > closes[-2]:
        sr_signal = "RESISTANCE_BREAKOUT"
    elif px >= resistance_lvl - (_sr_span * 0.25) and closes[-1] <= closes[-2]:
        sr_signal = "RESISTANCE_REJECT"
    elif px <= support_lvl * 1.002 and closes[-1] < closes[-2]:
        sr_signal = "SUPPORT_BREAKDOWN"
    else:
        sr_signal = "MID"
    return {
        "trend_dir": trend_dir, "support": round(support_lvl, 8), "resistance": round(resistance_lvl, 8), "sr_signal": sr_signal,
        "az_score": score, "rsi7": rsi7, "rsi14": rsi14, "rsi21": rsi21,
        "adx14": adx14, "stoch_rsi": stoch_rsi, "psar_trend": psar_trend,
        "keltner_pos": keltner_pos, "ichimoku": ichimoku, "cci20": cci20,
        "williams_r": williams_r, "obv_trend": obv_trend, "mfi14": mfi14, "cmf20": cmf20,
        "kit4_votes": kit4_votes, "kit4_aligned": (kit4_votes >= 3)
    }

def multi_timeframe_resample(closes, highs, lows, vols):
    def _agg(step):
        c_r, h_r, l_r, v_r = [], [], [], []
        for i in range(0, len(closes) - step + 1, step):
            c_r.append(closes[i + step - 1])
            h_r.append(max(highs[i:i + step]))
            l_r.append(min(lows[i:i + step]))
            v_r.append(sum(vols[i:i + step]))
        return compute_az_indicators(c_r, h_r, l_r, v_r) if len(c_r) >= 26 else {"az_score": 3, "ichimoku": "NEUTRAL"}
    tf_15m = compute_az_indicators(closes, highs, lows, vols)
    tf_1h = _agg(4)
    tf_4h = _agg(16)
    aligned = (tf_15m["az_score"] >= 3 and tf_1h["az_score"] >= 3)
    return {"15m": tf_15m, "1h": tf_1h, "4h": tf_4h, "mtf_aligned": aligned}

def run_historical_backtest(closes, highs, lows, vols, fee_pct=0.0055, tp_pct=0.03, sl_pct=0.05):
    equity, peak, max_dd = 100.0, 100.0, 0.0
    wins, losses, entry = 0, 0, 0.0
    for i in range(30, len(closes)):
        px = closes[i]
        if entry == 0.0:
            ind = compute_az_indicators(closes[:i+1], highs[:i+1], lows[:i+1], vols[:i+1])
            if ind["az_score"] >= 4 and ind["rsi14"] <= 61.0:
                entry = px * (1.0 + fee_pct)
        else:
            chg = (px * (1.0 - fee_pct) - entry) / entry
            if chg >= tp_pct or chg <= -sl_pct:
                equity *= (1.0 + chg)
                if chg > 0: wins += 1
                else: losses += 1
                entry = 0.0
                peak = max(peak, equity)
                max_dd = max(max_dd, ((peak - equity) / peak) * 100.0)
    total = wins + losses
    return {
        "trades": total, "wins": wins, "losses": losses,
        "win_rate_pct": round((wins * 100.0 / total), 2) if total else 0.0,
        "final_equity": round(equity, 2), "max_drawdown_pct": round(max_dd, 2)
    }

def walk_forward_validate(closes, highs, lows, vols):
    split = int(len(closes) * 0.7)
    if split < 35 or (len(closes) - split) < 35:
        return {"in_sample": {}, "out_of_sample": {}, "validated": True}
    in_s = run_historical_backtest(closes[:split], highs[:split], lows[:split], vols[:split])
    out_s = run_historical_backtest(closes[split:], highs[split:], lows[split:], vols[split:])
    return {"in_sample": in_s, "out_of_sample": out_s, "validated": out_s["final_equity"] >= 95.0}
