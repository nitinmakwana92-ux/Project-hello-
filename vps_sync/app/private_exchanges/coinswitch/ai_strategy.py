import json, os

EXCHANGE_ID = "coinswitch"
CONFIG_PATH = os.path.join(os.path.dirname(__file__), "ai_config.json")

def load_private_config() -> dict:
    try:
        with open(CONFIG_PATH, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {"min_votes": 5, "tp_pct": 3.8, "sl_pct": -1.0, "leverage": 1.0, "model": "coinswitch-7ind-v1"}

def evaluate_isolated(raw_sig: dict) -> dict:
    cfg = load_private_config()
    sig = dict(raw_sig or {})
    min_votes = int(cfg.get("min_votes") or 5)

    px = float(sig.get("price") or 0.0)
    e9 = float(sig.get("ema9") or px)
    e21 = float(sig.get("ema21") or px)
    e50 = float(sig.get("ema50") or e21)
    rsi = float(sig.get("rsi14") or 50.0)
    imb = float(sig.get("book_imbalance_pct") or 0.0)
    spr = float(sig.get("spread_bps") or 0.0)
    b_notional = float(sig.get("buyer_notional") or 0.0)
    s_notional = float(sig.get("seller_notional") or 0.0)
    b_candles = int(sig.get("bull_candles") or 0)
    s_candles = int(sig.get("bear_candles") or 0)
    b_vol = float(sig.get("bull_vol") or 0.0)
    s_vol = float(sig.get("bear_vol") or 0.0)
    act = str(sig.get("action") or "HOLD").upper()

    tot_tape = b_notional + s_notional
    buyer_flow_pct = round((b_notional / tot_tape * 100.0), 1) if tot_tape > 0 else round(50.0 + (imb * 0.5), 1)
    buyer_flow_pct = max(5.0, min(95.0, buyer_flow_pct))
    seller_flow_pct = round(100.0 - buyer_flow_pct, 1)

    v1_poc_b, v1_poc_s = (px >= e21 * 0.995), (px <= e21 * 1.005)
    v2_orb_b, v2_orb_s = (px > e9 and 46.0 <= rsi <= 76.0 and buyer_flow_pct >= 52.0), (px < e9 and 24.0 <= rsi <= 54.0 and seller_flow_pct >= 52.0)
    v3_sup_b, v3_sup_s = (px > e21 and spr <= 160.0), (px < e21 and spr <= 160.0)
    v4_liq_b, v4_liq_s = (imb >= -10.0 and buyer_flow_pct >= 51.0), (imb <= 10.0 and seller_flow_pct >= 51.0)
    v5_bub_b, v5_bub_s = (b_vol >= s_vol * 0.95 or b_candles >= s_candles), (s_vol >= b_vol * 0.95 or s_candles >= b_candles)
    v6_mtf_b, v6_mtf_s = (e9 >= e21 or px > e50), (e9 <= e21 or px < e50)
    v7_abs_b, v7_abs_s = ((s_vol > b_vol and px > e9) or buyer_flow_pct >= 58.0), ((b_vol > s_vol and px < e9) or seller_flow_pct >= 58.0)

    long_votes = sum([v1_poc_b, v2_orb_b, v3_sup_b, v4_liq_b, v5_bub_b, v6_mtf_b, v7_abs_b])
    short_votes = sum([v1_poc_s, v2_orb_s, v3_sup_s, v4_liq_s, v5_bub_s, v6_mtf_s, v7_abs_s])

    long_ready = (long_votes >= min_votes or (long_votes >= 4 and v7_abs_b)) and long_votes > short_votes
    short_ready = (short_votes >= min_votes or (short_votes >= 4 and v7_abs_s)) and short_votes > long_votes

    sig["exchange"] = EXCHANGE_ID
    sig["isolated_ai_owner"] = EXCHANGE_ID.upper()
    sig["tp_pct"] = float(cfg.get("tp_pct") or 3.8)
    sig["sl_pct"] = float(cfg.get("sl_pct") or -1.0)
    sig["institutional_suite"] = {
        "mode": f"ISOLATED_{EXCHANGE_ID.upper()}_7IND_CONSENSUS",
        "bot1_long_votes": f"{long_votes}/7 ({round(long_votes/7.0*100.0, 1)}%)",
        "bot2_short_votes": f"{short_votes}/7 ({round(short_votes/7.0*100.0, 1)}%)",
        "buyer_flow_pct": buyer_flow_pct,
        "seller_flow_pct": seller_flow_pct,
        "consensus_win_rate": round(min(84.5, 66.0 + max(long_votes, short_votes) * 2.6), 1),
    }

    if long_ready and act in ("BUY", "HOLD"):
        sig["action"] = "BUY"
        sig["bot_target"] = "BOT1_LONG"
        sig["confidence"] = min(96.0, 65.0 + long_votes * 4.0)
        sig["reason"] = f"{EXCHANGE_ID.upper()}_Isolated_Bot1_LONG({long_votes}/7,B={buyer_flow_pct}%)"
    elif short_ready and act in ("SELL", "HOLD"):
        sig["action"] = "SELL"
        sig["bot_target"] = "BOT2_SHORT"
        sig["confidence"] = min(96.0, 65.0 + short_votes * 4.0)
        sig["reason"] = f"{EXCHANGE_ID.upper()}_Isolated_Bot2_SHORT({short_votes}/7,S={seller_flow_pct}%)"
    else:
        sig["action"] = "HOLD"
        sig["bot_target"] = "WAIT_CONSENSUS"
        sig["confidence"] = 45.0
        sig["reason"] = f"{EXCHANGE_ID.upper()}_Isolated_Wait(L={long_votes}/7,S={short_votes}/7)"
    return sig
