"""
Crypto AI Strategy Analytics Engine (educational / research only)
No exchange API, no order placement, no paper-trading execution.
Pure Python standard library; OHLCV candles are dictionaries or Candle objects.
"""
from __future__ import annotations
from dataclasses import dataclass
from math import sqrt
from statistics import mean, pstdev
from typing import Iterable, Optional

@dataclass
class Candle:
    open: float
    high: float
    low: float
    close: float
    volume: float = 0.0

def _v(data, key):
    return [float(getattr(x, key) if hasattr(x, key) else x[key]) for x in data]

def sma(x, n):
    return [None if i+1<n else mean(x[i+1-n:i+1]) for i in range(len(x))]

def ema(x, n):
    out=[None]*len(x)
    if len(x)<n: return out
    seed=mean(x[:n]); out[n-1]=seed; a=2/(n+1); prev=seed
    for i in range(n,len(x)):
        prev=x[i]*a+prev*(1-a); out[i]=prev
    return out

def wma(x,n):
    out=[None]*len(x); den=n*(n+1)/2
    for i in range(n-1,len(x)):
        out[i]=sum(x[i-n+1+j]*(j+1) for j in range(n))/den
    return out

def dema(x,n):
    e1=ema(x,n); valid=[v if v is not None else 0 for v in e1]
    e2=ema(valid,n)
    return [None if e1[i] is None or e2[i] is None else 2*e1[i]-e2[i] for i in range(len(x))]

def tema(x,n):
    e1=ema(x,n); e2=ema([v or 0 for v in e1],n); e3=ema([v or 0 for v in e2],n)
    return [None if e1[i] is None or e2[i] is None or e3[i] is None else 3*e1[i]-3*e2[i]+e3[i] for i in range(len(x))]

def rsi(x,n=14):
    out=[None]*len(x)
    if len(x)<=n: return out
    gains=[max(x[i]-x[i-1],0) for i in range(1,len(x))]
    losses=[max(x[i-1]-x[i],0) for i in range(1,len(x))]
    ag=mean(gains[:n]); al=mean(losses[:n])
    out[n]=100 if al==0 else 100-100/(1+ag/al)
    for i in range(n+1,len(x)):
        ag=(ag*(n-1)+gains[i-1])/n; al=(al*(n-1)+losses[i-1])/n
        out[i]=100 if al==0 else 100-100/(1+ag/al)
    return out

def true_range(h,l,c):
    out=[]
    for i in range(len(c)):
        out.append(h[i]-l[i] if i==0 else max(h[i]-l[i],abs(h[i]-c[i-1]),abs(l[i]-c[i-1])))
    return out

def atr(h,l,c,n=14): return ema(true_range(h,l,c),n)

def macd(x, fast=12, slow=26, signal=9):
    a,b=ema(x,fast),ema(x,slow)
    line=[None if a[i] is None or b[i] is None else a[i]-b[i] for i in range(len(x))]
    sig=ema([v or 0 for v in line],signal)
    hist=[None if line[i] is None or sig[i] is None else line[i]-sig[i] for i in range(len(x))]
    return line,sig,hist

def bollinger(x,n=20,k=2):
    mid=sma(x,n); upper=[]; lower=[]; width=[]; pct=[]
    for i,m in enumerate(mid):
        if m is None: upper.append(None); lower.append(None); width.append(None); pct.append(None); continue
        sd=pstdev(x[i-n+1:i+1]); u=m+k*sd; d=m-k*sd
        upper.append(u); lower.append(d); width.append((u-d)/m if m else None)
        pct.append((x[i]-d)/(u-d) if u!=d else 0.5)
    return upper,mid,lower,width,pct

def stochastic(h,l,c,n=14,smooth=3):
    k=[None]*len(c)
    for i in range(n-1,len(c)):
        lo=min(l[i-n+1:i+1]); hi=max(h[i-n+1:i+1])
        k[i]=50 if hi==lo else 100*(c[i]-lo)/(hi-lo)
    ks=sma([v or 0 for v in k],smooth)
    return k,ks

def cci(h,l,c,n=20):
    tp=[(h[i]+l[i]+c[i])/3 for i in range(len(c))]; m=sma(tp,n); out=[None]*len(c)
    for i in range(n-1,len(c)):
        md=mean(abs(v-m[i]) for v in tp[i-n+1:i+1])
        out[i]=0 if md==0 else (tp[i]-m[i])/(0.015*md)
    return out

def williams_r(h,l,c,n=14):
    out=[None]*len(c)
    for i in range(n-1,len(c)):
        hi=max(h[i-n+1:i+1]); lo=min(l[i-n+1:i+1])
        out[i]= -50 if hi==lo else -100*(hi-c[i])/(hi-lo)
    return out

def roc(x,n=12):
    return [None if i<n or x[i-n]==0 else 100*(x[i]/x[i-n]-1) for i in range(len(x))]

def momentum(x,n=10):
    return [None if i<n else x[i]-x[i-n] for i in range(len(x))]

def donchian(h,l,n=20):
    up=[None]*len(h); dn=[None]*len(h)
    for i in range(n-1,len(h)):
        up[i]=max(h[i-n+1:i+1]); dn[i]=min(l[i-n+1:i+1])
    mid=[None if up[i] is None else (up[i]+dn[i])/2 for i in range(len(h))]
    return up,mid,dn

def obv(c,v):
    out=[0.0]*len(c)
    for i in range(1,len(c)):
        out[i]=out[i-1]+(v[i] if c[i]>c[i-1] else -v[i] if c[i]<c[i-1] else 0)
    return out

def vwap(h,l,c,v):
    out=[]; pv=0; vv=0
    for i in range(len(c)):
        typical=(h[i]+l[i]+c[i])/3; pv+=typical*v[i]; vv+=v[i]
        out.append(pv/vv if vv else c[i])
    return out

def mfi(h,l,c,v,n=14):
    tp=[(h[i]+l[i]+c[i])/3 for i in range(len(c))]
    pos=[0.0]*len(c); neg=[0.0]*len(c)
    for i in range(1,len(c)):
        flow=tp[i]*v[i]
        if tp[i]>tp[i-1]: pos[i]=flow
        elif tp[i]<tp[i-1]: neg[i]=flow
    out=[None]*len(c)
    for i in range(n,len(c)):
        p=sum(pos[i-n+1:i+1]); q=sum(neg[i-n+1:i+1])
        out[i]=100 if q==0 else 100-100/(1+p/q)
    return out

def cmf(h,l,c,v,n=20):
    mfv=[0 if h[i]==l[i] else ((c[i]-l[i])-(h[i]-c[i]))/(h[i]-l[i])*v[i] for i in range(len(c))]
    out=[None]*len(c)
    for i in range(n-1,len(c)):
        vol=sum(v[i-n+1:i+1]); out[i]=sum(mfv[i-n+1:i+1])/vol if vol else 0
    return out

def adx(h,l,c,n=14):
    tr=true_range(h,l,c); plus=[0.0]*len(c); minus=[0.0]*len(c)
    for i in range(1,len(c)):
        up=h[i]-h[i-1]; dn=l[i-1]-l[i]
        plus[i]=up if up>dn and up>0 else 0
        minus[i]=dn if dn>up and dn>0 else 0
    atrv=ema(tr,n); p=ema(plus,n); m=ema(minus,n); dx=[None]*len(c)
    for i in range(len(c)):
        if atrv[i] and p[i] is not None and m[i] is not None:
            pd=100*p[i]/atrv[i]; md=100*m[i]/atrv[i]
            dx[i]=0 if pd+md==0 else 100*abs(pd-md)/(pd+md)
    return ema([v or 0 for v in dx],n),p,m

def aroon(h,l,n=25):
    up=[None]*len(h); dn=[None]*len(h)
    for i in range(n-1,len(h)):
        hs=h[i-n+1:i+1]; ls=l[i-n+1:i+1]
        up[i]=100*(hs.index(max(hs))+1)/n; dn[i]=100*(ls.index(min(ls))+1)/n
    return up,dn

def ichimoku(h,l,c):
    def mid(n):
        z=[None]*len(c)
        for i in range(n-1,len(c)): z[i]=(max(h[i-n+1:i+1])+min(l[i-n+1:i+1]))/2
        return z
    ten=mid(9); kij=mid(26); span_a=[None if ten[i] is None or kij[i] is None else (ten[i]+kij[i])/2 for i in range(len(c))]
    span_b=mid(52); chik=[None]*len(c)
    for i in range(26,len(c)): chik[i-26]=c[i]
    return ten,kij,span_a,span_b,chik

def supertrend(h,l,c,n=10,mult=3):
    av=atr(h,l,c,n); st=[None]*len(c); trend=[0]*len(c); upper=[None]*len(c); lower=[None]*len(c)
    for i in range(len(c)):
        if av[i] is None: continue
        mid=(h[i]+l[i])/2; bu=mid+mult*av[i]; bl=mid-mult*av[i]
        upper[i]=bu if i==0 or upper[i-1] is None else (bu if bu<upper[i-1] or c[i-1]>upper[i-1] else upper[i-1])
        lower[i]=bl if i==0 or lower[i-1] is None else (bl if bl>lower[i-1] or c[i-1]<lower[i-1] else lower[i-1])
        if i==0 or st[i-1] is None: trend[i]=1; st[i]=lower[i]
        elif st[i-1]==upper[i-1]:
            trend[i]=1 if c[i]>upper[i] else -1; st[i]=lower[i] if trend[i]==1 else upper[i]
        else:
            trend[i]= -1 if c[i]<lower[i] else 1; st[i]=lower[i] if trend[i]==1 else upper[i]
    return st,trend

def keltner(h,l,c,n=20,atr_n=10,mult=2):
    mid=ema(c,n); av=atr(h,l,c,atr_n)
    return ([None if mid[i] is None or av[i] is None else mid[i]+mult*av[i] for i in range(len(c))],
            mid,
            [None if mid[i] is None or av[i] is None else mid[i]-mult*av[i] for i in range(len(c))])

def psar(h,l,step=.02,maximum=.2):
    out=[None]*len(h)
    if not h: return out
    bull=True; af=step; ep=h[0]; sar=l[0]; out[0]=sar
    for i in range(1,len(h)):
        sar=sar+af*(ep-sar)
        if bull:
            sar=min(sar,l[i-1],l[i-2] if i>1 else l[i-1])
            if l[i]<sar: bull=False; sar=ep; ep=l[i]; af=step
            elif h[i]>ep: ep=h[i]; af=min(maximum,af+step)
        else:
            sar=max(sar,h[i-1],h[i-2] if i>1 else h[i-1])
            if h[i]>sar: bull=True; sar=ep; ep=h[i]; af=step
            elif l[i]<ep: ep=l[i]; af=min(maximum,af+step)
        out[i]=sar
    return out

def indicator_pack(candles):
    o,h,l,c,v=(_v(candles,k) for k in ("open","high","low","close","volume"))
    mac,ms,mh=macd(c); bu,bm,bl,bw,bp=bollinger(c)
    sk,sd=stochastic(h,l,c); ax,di_plus,di_minus=adx(h,l,c)
    st,st_dir=supertrend(h,l,c)
    ich=ichimoku(h,l,c); dc=donchian(h,l)
    return {
      "SMA_10":sma(c,10),"SMA_20":sma(c,20),"SMA_50":sma(c,50),"SMA_200":sma(c,200),
      "EMA_9":ema(c,9),"EMA_12":ema(c,12),"EMA_21":ema(c,21),"EMA_26":ema(c,26),"EMA_50":ema(c,50),"EMA_100":ema(c,100),"EMA_200":ema(c,200),
      "WMA_20":wma(c,20),"DEMA_20":dema(c,20),"TEMA_20":tema(c,20),
      "RSI_14":rsi(c,14),"MACD":mac,"MACD_SIGNAL":ms,"MACD_HIST":mh,
      "BB_UPPER":bu,"BB_MIDDLE":bm,"BB_LOWER":bl,"BB_WIDTH":bw,"BB_PERCENT_B":bp,
      "STOCH_K":sk,"STOCH_D":sd,"CCI_20":cci(h,l,c),"WILLIAMS_R":williams_r(h,l,c),
      "ROC_12":roc(c,12),"MOMENTUM_10":momentum(c,10),"ATR_14":atr(h,l,c),
      "ADX_14":ax,"PLUS_DI":di_plus,"MINUS_DI":di_minus,"AROON_UP":aroon(h,l)[0],"AROON_DOWN":aroon(h,l)[1],
      "OBV":obv(c,v),"VWAP":vwap(h,l,c,v),"MFI_14":mfi(h,l,c,v),"CMF_20":cmf(h,l,c,v),
      "DONCHIAN_UPPER":dc[0],"DONCHIAN_MIDDLE":dc[1],"DONCHIAN_LOWER":dc[2],
      "SUPERTREND":st,"SUPERTREND_DIRECTION":st_dir,"PSAR":psar(h,l),
      "KELTNER_UPPER":keltner(h,l,c)[0],"KELTNER_MIDDLE":keltner(h,l,c)[1],"KELTNER_LOWER":keltner(h,l,c)[2],
      "ICHIMOKU_TENKAN":ich[0],"ICHIMOKU_KIJUN":ich[1],"ICHIMOKU_SENKOU_A":ich[2],"ICHIMOKU_SENKOU_B":ich[3],"ICHIMOKU_CHIKOU":ich[4]
    }

def _last(x):
    return next((z for z in reversed(x) if z is not None), None)

def score_signal(candles):
    """Transparent indicator-confluence score; not a prediction or guaranteed signal."""
    if len(candles)<60: return {"signal":"INSUFFICIENT_DATA","score":0,"confidence":0,"reasons":["Need at least 60 candles"]}
    p=indicator_pack(candles); c=_v(candles,"close"); last=c[-1]
    votes=[]
    def vote(name, cond, weight=1): votes.append((name, weight if cond else -weight, cond))
    r=_last(p["RSI_14"]); vote("RSI", r is not None and 50<r<70)
    vote("MACD", (_last(p["MACD_HIST"]) or 0)>0)
    vote("EMA trend", (_last(p["EMA_21"]) or last)>(_last(p["EMA_50"]) or last),2)
    vote("SMA trend", (_last(p["SMA_50"]) or last)>(_last(p["SMA_200"]) or last),2)
    vote("Supertrend", p["SUPERTREND_DIRECTION"][-1]==1,2)
    vote("ADX trend strength", (_last(p["ADX_14"]) or 0)>20)
    vote("VWAP", last>(_last(p["VWAP"]) or last))
    vote("OBV momentum", p["OBV"][-1]>p["OBV"][-2])
    vote("MFI", (_last(p["MFI_14"]) or 50)>50)
    vote("CMF", (_last(p["CMF_20"]) or 0)>0)
    vote("Stochastic", (_last(p["STOCH_K"]) or 50)>(_last(p["STOCH_D"]) or 50))
    vote("CCI", (_last(p["CCI_20"]) or 0)>0)
    total=sum(w for _,w,_ in votes); maxw=sum(abs(w) for _,w,_ in votes)
    pct=100*total/maxw if maxw else 0
    signal="BUY_BIAS" if pct>=35 else "SELL_BIAS" if pct<=-35 else "NEUTRAL"
    return {"signal":signal,"score":round(pct,2),"confidence":round(abs(pct),2),
            "reasons":[f"{n}: {'positive' if s else 'negative'}" for n,_,s in votes],
            "warning":"Research score only. Validate with out-of-sample tests; no order is placed."}

def backtest_signal(candles, fee_rate=0.001):
    """Simple close-to-close long/flat research test; no order execution."""
    if len(candles)<80: return {"error":"Need at least 80 candles"}
    closes=_v(candles,"close"); equity=1.0; peak=1.0; max_dd=0.0; position=0; trades=0; wins=0
    # Recalculate expanding windows to avoid using future candles.
    for i in range(60,len(closes)-1):
        s=score_signal(candles[:i+1])["signal"]
        target=1 if s=="BUY_BIAS" else 0
        if target!=position:
            equity*=1-fee_rate; position=target; trades+=1
        if position:
            equity*=closes[i+1]/closes[i]
        peak=max(peak,equity); max_dd=max(max_dd,(peak-equity)/peak)
    return {"total_return_pct":round((equity-1)*100,2),"max_drawdown_pct":round(max_dd*100,2),
            "trade_count":trades,"ending_equity":round(equity,5),
            "note":"Simplified long/flat close-based backtest; excludes spread, funding, latency and market impact."}


def long_only_buy_strategy(candles, min_score=35):
    """
    Long-only research strategy.
    Returns BUY_SETUP or WAIT; never submits an order.
    Requires confirmation from trend, momentum, volume and volatility indicators.
    """
    if len(candles) < 210:
        return {
            "signal": "WAIT",
            "score": 0,
            "reasons": ["At least 210 candles are required for the SMA-200 filter."]
        }

    p = indicator_pack(candles)
    close = _v(candles, "close")
    last = close[-1]
    checks = []

    def add(name, passed, weight=1):
        checks.append({"indicator": name, "passed": bool(passed), "weight": weight})

    rsi_v = p["RSI_14"][-1]
    add("RSI 14 bullish zone", rsi_v is not None and 50 < rsi_v < 70, 1)

    macd_hist = p["MACD_HIST"][-1]
    add("MACD histogram positive", macd_hist is not None and macd_hist > 0, 2)

    e21, e50, e200 = p["EMA_21"][-1], p["EMA_50"][-1], p["EMA_200"][-1]
    add("EMA trend alignment", e21 is not None and e50 is not None and e200 is not None and e21 > e50 > e200, 2)

    sma50, sma200 = p["SMA_50"][-1], p["SMA_200"][-1]
    add("SMA 50 above SMA 200", sma50 is not None and sma200 is not None and sma50 > sma200, 2)

    add("Supertrend bullish", p["SUPERTREND_DIRECTION"][-1] == 1, 2)

    adx_v = p["ADX_14"][-1]
    plus_di, minus_di = p["PLUS_DI"][-1], p["MINUS_DI"][-1]
    add("ADX directional strength", adx_v is not None and adx_v >= 20 and plus_di is not None and minus_di is not None and plus_di > minus_di, 2)

    vwap_v = p["VWAP"][-1]
    add("Price above VWAP", vwap_v is not None and last > vwap_v)

    add("OBV rising", len(p["OBV"]) > 1 and p["OBV"][-1] > p["OBV"][-2])
    mfi_v = p["MFI_14"][-1]
    add("MFI positive flow", mfi_v is not None and 50 < mfi_v < 80)
    cmf_v = p["CMF_20"][-1]
    add("CMF positive flow", cmf_v is not None and cmf_v > 0)
    sk, sd = p["STOCH_K"][-1], p["STOCH_D"][-1]
    add("Stochastic bullish", sk is not None and sd is not None and sk > sd and sk < 85)
    cci_v = p["CCI_20"][-1]
    add("CCI positive", cci_v is not None and cci_v > 0)
    bb_mid = p["BB_MIDDLE"][-1]
    add("Price above Bollinger middle", bb_mid is not None and last > bb_mid)

    total = sum(x["weight"] for x in checks)
    earned = sum(x["weight"] for x in checks if x["passed"])
    score = 100.0 * earned / total if total else 0.0
    trend_ok = all(x["passed"] for x in checks if x["indicator"] in
                   ("EMA trend alignment", "SMA 50 above SMA 200", "Supertrend bullish"))
    signal = "BUY_SETUP" if score >= min_score and trend_ok else "WAIT"

    av = p["ATR_14"][-1]
    stop_reference = last - 2.0 * av if av is not None else None
    return {
        "signal": signal,
        "score": round(score, 2),
        "last_close": last,
        "atr_14": av,
        "educational_stop_reference": stop_reference,
        "checks": checks,
        "reasons": [x["indicator"] for x in checks if x["passed"]],
        "warning": "Research signal only, not a recommendation. No order is placed. Validate on historical and out-of-sample data."
    }
