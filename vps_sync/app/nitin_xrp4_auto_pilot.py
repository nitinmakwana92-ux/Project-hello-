#!/usr/bin/env python3
"""Isolated Customer-4 XRPUSD AI executor; safety locked by default.

--check: READ-ONLY: verifies source, service flags, customer/market and bot sizing.
--serve: ONLY with separate root-owned, short-lived authorization file and
         isolated process-level live switches. Never iterates other customers.

No installer creates the approval file, sets execution_enabled, or starts --serve.
"""
import argparse
from decimal import Decimal, InvalidOperation
from urllib.parse import urlencode
import fcntl
import hashlib
import json
import math
import os
from pathlib import Path
import signal
import sqlite3
import sys
import time

APP = Path('/opt/trading-server/app')
DB = APP / 'auth.db'
ENV = Path('/etc/trading-server/api.env')
APPROVAL = Path('/etc/trading-server/xrp4_auto_pilot_approval.json')
LOCK = Path('/opt/trading-server/backups/xrp4_ai_auto/pilot.lock')
EXPECTED_SOURCE = {
    'delta_tenant.py': '348596dafca00379a3e0634092496962c0600ac0ce85a731cdb948ff8f41e976',
    'tenant_bot.py': 'aef1e4155ad6566541c3e9a454d0b01f1589a690e65772c42dcfa422c8c248db',
}
CID, EXCHANGE, SYMBOL, BUDGET, CONTRACTS = 4, 'delta', 'XRPUSD', 4.0, 1
PERSISTENT_FLAGS = ('NITIN_BOT_GLOBAL_EXECUTION','NITIN_DELTA_LIVE_ORDERS','NITIN_TENANT_LIVE_ORDERS')
UNRESOLVED = ('SUBMITTING','PENDING','UNKNOWN','REVIEW','OPEN','PARTIAL','PARTIAL_CLOSED','CANCEL_REQUESTED')


def require(ok, why):
    if not ok:
        raise RuntimeError('PILOT_STOP=' + why)


def hash_file(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_env():
    rows = {}
    for text in ENV.read_text().splitlines():
        t=text.strip()
        if not t or t.startswith('#') or '=' not in t: continue
        k,v=t.split('=',1)
        k=k.strip(); v=v.strip().strip('"\'').lower()
        rows.setdefault(k,[]).append(v)
    for flag in PERSISTENT_FLAGS:
        require(rows.get(flag)==['false'], 'PERSISTENT_LIVE_FLAG_NOT_OFF_'+flag)
    require(rows.get('NITIN_DELTA_NEW_ENTRY_APPROVED',['false']) in (['false'], ['']),
            'PERSISTENT_OPERATOR_APPROVAL_MUST_BE_OFF')


def source_check():
    for name, expected in EXPECTED_SOURCE.items():
        p=APP/name
        require(p.is_file() and hash_file(p)==expected, 'SOURCE_MISMATCH_'+name)


def db_conn():
    c=sqlite3.connect('file:'+str(DB)+'?mode=ro',uri=True,timeout=10)
    c.row_factory=sqlite3.Row
    c.execute('PRAGMA busy_timeout=10000')
    return c


def current_cfg():
    with db_conn() as c:
        require(c.execute('PRAGMA integrity_check').fetchone()[0]=='ok','DB_INTEGRITY_FAILED')
        ok=c.execute('''SELECT COUNT(*) FROM customers c JOIN licenses l ON l.customer_id=c.id
          JOIN tenant_exchange_accounts a ON a.customer_id=c.id AND a.exchange='delta'
          WHERE c.id=? AND c.active=1 AND l.active=1 AND l.expires_at>? AND a.enabled=1''',
          (CID,int(time.time()))).fetchone()[0]
        require(ok==1,'CUSTOMER4_DELTA_LICENSE_OR_CONNECT_INVALID')
        row=c.execute('SELECT * FROM tenant_bot_configs WHERE customer_id=? AND exchange=? AND symbol=?',
                      (CID,EXCHANGE,SYMBOL)).fetchone()
        require(row is not None,'XRP_BOT_CONFIG_MISSING')
        cfg=dict(row)
        require(bool(cfg['enabled']),'XRP_SIGNAL_BOT_DISABLED')
        require(math.isfinite(float(cfg['trade_quote'])) and 0<float(cfg['trade_quote'])<=BUDGET,
                'XRP_ORDER_NOTIONAL_NOT_WITHIN_4')
        require(math.isfinite(float(cfg['max_exposure_quote'])) and
                0<float(cfg['max_exposure_quote'])<=BUDGET, 'XRP_EXPOSURE_NOT_WITHIN_4')
        require(int(cfg['max_open_positions'])==1,'XRP_OPEN_POSITION_LIMIT_NOT_ONE')
        require(not bool(cfg['allow_short']), 'XRP_SHORT_OPENING_ENABLED')
        stop=c.execute('SELECT emergency_stop FROM tenant_bot_controls WHERE customer_id=?',(CID,)).fetchone()
        require(not stop or not bool(stop[0]),'CUSTOMER_EMERGENCY_STOP')
        return cfg


def source_modules():
    if str(APP) not in sys.path: sys.path.insert(0,str(APP))
    import delta_tenant
    import market_signal
    import tenant_bot
    require(delta_tenant.MAX_CONTRACTS==CONTRACTS,'GATEWAY_MAX_CONTRACTS_NOT_ONE')
    require(float(delta_tenant.MAX_QUOTE_NOTIONAL)>=BUDGET,'GATEWAY_QUOTE_CAP_BELOW_4')
    return delta_tenant, market_signal, tenant_bot


def freshness(sig):
    require(isinstance(sig,dict),'SIGNAL_NOT_DICT')
    require(str(sig.get('symbol','')).upper()==SYMBOL,'SIGNAL_SYMBOL_MISMATCH')
    require(str(sig.get('action','')).upper() in ('BUY','HOLD','SELL'),'SIGNAL_ACTION_INVALID')
    require(math.isfinite(float(sig.get('price') or 0)) and float(sig.get('price') or 0)>0,'SIGNAL_PRICE_INVALID')
    # Never bypass the source engine's official candle-time-based dedupe.
    require(int(sig.get('candle_time') or 0)>0,'SIGNAL_CANDLE_INVALID')


def check():
    source_check(); read_env()
    cfg=current_cfg()
    d, market, bot=source_modules()
    require(not d.LIVE_ENABLED and not bot.GLOBAL_EXECUTION, 'CHECK_MODE_MUST_NOT_USE_LIVE_FLAGS')
    sig=market.generate(EXCHANGE,SYMBOL,cfg['timeframe'],cfg['strategy'],max_spread_bps=float(cfg['max_spread_bps']))
    freshness(sig)
    contracts, per=bot._delta_entry_contracts_for_notional_cap(cfg,sig)
    require(0<=contracts<=CONTRACTS,'BUY_CONTRACTS_EXCEED_GATEWAY')
    print('AI_TARGET_CUSTOMER=4 EXCHANGE=delta SYMBOL=XRPUSD',flush=True)
    print('CURRENT_SIGNAL=',str(sig.get('action')), 'CONFIDENCE=',sig.get('confidence'),flush=True)
    print('BOT_EXECUTION_ENABLED=',bool(cfg['execution_enabled']),flush=True)
    print('ORDER_NOTIONAL_BUDGET_USD=',cfg['trade_quote'],'CONTRACTS_PER_ORDER=',contracts,flush=True)
    print('AVAILABLE_ONE_CONTRACT_ESTIMATE_USD=',round(per,6),flush=True)
    print('OTHER_CUSTOMERS_PROCESSED=0',flush=True)
    print('LIVE_FLAGS_CHANGED=NO; DATABASE_CHANGED=NO; REAL_ORDERS_SENT=0',flush=True)
    print('XRP4_AUTO_PILOT_READONLY_CHECK=PASS',flush=True)


def authorization():
    st=APPROVAL.stat()  # Never created by installer.
    require(st.st_uid==0 and (st.st_mode & 0o077)==0,'APPROVAL_FILE_PERMISSIONS_UNSAFE')
    approval=json.loads(APPROVAL.read_text())
    require(approval.get('customer_id')==CID and approval.get('exchange')==EXCHANGE
            and approval.get('symbol')==SYMBOL and approval.get('max_buy_notional_usd')==BUDGET
            and approval.get('max_contracts_per_order')==CONTRACTS
            and approval.get('allow_live_ai_orders') is True,'APPROVAL_SCOPE_INVALID')
    now=int(time.time())
    expires=int(approval.get('expires_at_utc_epoch',0))
    require(now<expires<=now+86400,'APPROVAL_EXPIRED_OR_TOO_LONG')
    require(approval.get('max_daily_loss_usd')==1.0 and approval.get('max_orders_per_hour')==2,
            'APPROVAL_RISK_CAP_MISMATCH')


def live_check(cfg,d,bot):
    read_env();source_check();authorization()
    require(bot.GLOBAL_EXECUTION and d.LIVE_ENABLED and
            os.getenv('NITIN_DELTA_NEW_ENTRY_APPROVED','').lower()=='true',
            'ISOLATED_LIVE_PROCESS_FLAGS_NOT_SET')
    require(bool(cfg['execution_enabled']),'XRP_BOT_EXECUTION_NOT_AUTHORIZED')
    require(0<float(cfg['max_daily_loss_quote'])<=1.0,'DAILY_LOSS_LIMIT_NOT_ONE_OR_LESS')
    require(0<int(cfg['max_orders_per_hour'])<=2,'HOURLY_ORDER_LIMIT_GT_2')
    # Do not send another order when there may be an unresolved prior exchange order.
    with db_conn() as c:
        marks=','.join('?' for _ in UNRESOLVED)
        unresolved=c.execute('''SELECT COUNT(*) FROM tenant_delta_orders
          WHERE customer_id=? AND product_symbol=? AND state IN ('''+marks+')',
          (CID,SYMBOL,*UNRESOLVED)).fetchone()[0]
        require(unresolved==0,'UNRESOLVED_DELTA_ORDERS_MANUAL_REVIEW')



def _page_exchange_history(delta, customer_id, endpoint, params, max_pages=20):
    """Bounded, cursor-complete GET-only history; never silently omit later pages."""
    credentials = delta._creds(customer_id)
    cursor = ''
    cursors = set()
    rows = []
    for _ in range(max_pages):
        q = dict(params)
        q['page_size'] = 100
        if cursor:
            q['after'] = cursor
        code, response = delta._request('GET', endpoint, query='?' + urlencode(q), creds=credentials)
        part = delta._require_ok(code, response, endpoint)
        require(isinstance(part, list), 'EXCHANGE_HISTORY_NOT_LIST_' + endpoint)
        rows.extend(part)
        require(len(rows) <= 2000, 'EXCHANGE_HISTORY_EXCESS_' + endpoint)
        meta = response.get('meta') or {}
        cursor = str(meta.get('after') or '')
        if not cursor:
            return rows
        require(cursor not in cursors, 'EXCHANGE_HISTORY_CURSOR_REPEATED_' + endpoint)
        cursors.add(cursor)
    raise RuntimeError('PILOT_STOP=EXCHANGE_HISTORY_MORE_THAN_20_PAGES_' + endpoint)


def _exchange_daily_net_pnl(delta, customer_id=CID, product_id=14969, timestamp=None):
    """Direct Delta wallet cashflow+commissions+funding. Reject ambiguous/missing data."""
    now = int(timestamp if timestamp is not None else time.time())
    day_start_us = (now - now % 86400) * 1000000
    transactions = _page_exchange_history(delta, customer_id, '/v2/wallet/transactions',
                                          {'start_time': day_start_us})
    result = Decimal('0')
    count = 0
    for item in transactions:
        typ = str(item.get('transaction_type') or '').lower()
        if typ not in ('cashflow','commission','funding'):
            # Unknown transaction classifications for this product must be reviewed.
            if str(item.get('product_id') or '') == str(product_id):
                raise RuntimeError('PILOT_STOP=UNKNOWN_PRODUCT_LEDGER_TYPE_' + typ[:35])
            continue
        item_id = item.get('product_id')
        require(item_id is not None, 'LEDGER_TRANSACTION_MISSING_PRODUCT_ID')
        if str(item_id) != str(product_id):
            continue
        require(str(item.get('asset_symbol') or '').upper() == 'USD', 'NON_USD_PRODUCT_LEDGER_ASSET')
        try:
            amount = Decimal(str(item.get('amount')))
        except (InvalidOperation, ValueError, TypeError):
            raise RuntimeError('PILOT_STOP=NONNUMERIC_LEDGER_AMOUNT')
        require(amount.is_finite(), 'INVALID_LEDGER_AMOUNT')
        result += amount
        count += 1
    return result, count


def _check_all_exchange_orders_flat(delta, customer_id=CID):
    """Refuse a new entry if any Delta position or open order exists."""
    positions = delta.positions_for_customer(customer_id)
    require(not positions.get('positions'), 'EXISTING_ACCOUNT_POSITION_NO_NEW_BUY')
    orders = _page_exchange_history(delta,customer_id,'/v2/orders',{'states':'open,pending'}, max_pages=20)
    require(not orders,'EXISTING_EXCHANGE_OPEN_ORDER_NO_NEW_BUY')


def _hourly_order_intents():
    """Count recorded orders, including uncertain orders missed by audit INSERT."""
    since=int(time.time())-3600
    with db_conn() as c:
        a=c.execute("SELECT COUNT(*) FROM tenant_bot_audit WHERE customer_id=? AND exchange=? AND symbol=? AND event='ORDER_SUBMITTED' AND created_at>=?", (CID,EXCHANGE,SYMBOL,since)).fetchone()[0]
        b=c.execute("SELECT COUNT(*) FROM tenant_delta_orders WHERE customer_id=? AND product_symbol=? AND created_at>=?", (CID,SYMBOL,since)).fetchone()[0]
    return max(int(a),int(b))


def _pilot_preentry_risk(cfg, delta):
    """Called before each bot cycle when account is flat; no POST requests."""
    net, count = _exchange_daily_net_pnl(delta)
    cap = Decimal(str(cfg['max_daily_loss_quote']))
    hourly = _hourly_order_intents()
    if net <= -cap:
        return 'DAILY_LEDGER_LOSS_THRESHOLD_REACHED'
    if hourly >= int(cfg['max_orders_per_hour']):
        return 'MAX_ORDERS_LAST_HOUR_REACHED'
    _check_all_exchange_orders_flat(delta)
    print('LEDGER_DAILY_NET_USD='+str(net)+' LEDGER_ROWS='+str(count)+
          ' HOURLY_ORDERS='+str(hourly),flush=True)
    return None

def run_serve():
    # Isolated process-level flags, never write to /etc/trading-server/api.env.
    source_check();read_env();authorization()
    cfg=current_cfg();d,market,bot=source_modules()
    live_check(cfg,d,bot)
    LOCK.parent.mkdir(parents=True,exist_ok=True)
    with LOCK.open('a+') as lock:
        try:fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        except BlockingIOError:raise RuntimeError('PILOT_STOP=ANOTHER_PILOT_ALREADY_ACTIVE')
        stop=[False]
        def halt(*_):stop[0]=True
        signal.signal(signal.SIGTERM,halt);signal.signal(signal.SIGINT,halt)
        print('ISOLATED_XRP_AI_PILOT_ACTIVE; C4_ONLY; BUY_MAX_USD=4; CONTRACTS=1',flush=True)
        while not stop[0]:
            cfg=current_cfg();live_check(cfg,d,bot)
            # The wallet ledger (fees/funding included) is authoritative for
            # entry risk, unlike the scheduler's gross P&L approximation.
            # A verified existing position is allowed through so a protective
            # reduce-only exit remains possible even if ledger GET is down.
            existing=d.positions_for_customer(CID).get('positions',[])
            require(len(existing)<=1,'MULTIPLE_POSITIONS_MANUAL_REVIEW')
            if existing:
                require(int(existing[0].get('product_id') or 0)==14969 and
                        float(existing[0].get('signed_size') or 0)>0,
                        'UNEXPECTED_POSITION_MANUAL_REVIEW')
                print('EXISTING_XRP_POSITION=YES; REDUCE_ONLY_EXIT_PATH_AVAILABLE',flush=True)
            else:
                block = _pilot_preentry_risk(cfg,d)
                if block:
                    print('PILOT_ENTRY_PAUSED='+block+'; NO_ORDER_SENT',flush=True)
                    for _ in range(30):
                        if stop[0]: break
                        time.sleep(1)
                    continue
            # ONLY the identified config is passed to the installed scheduler.
            result=bot._process_config(bot._sanitize_cfg(cfg))
            output={'at':int(time.time()),'customer_id':CID,'symbol':SYMBOL,'status':result.get('status'),
                    'signal_action':(result.get('signal') or {}).get('action'),
                    'blocks':result.get('blocks'),'error':result.get('message')}
            print('PILOT_CYCLE='+json.dumps(output,separators=(',',':')),flush=True)
            require(result.get('status')!='error','BOT_ENGINE_ERROR_MANUAL_REVIEW')
            if result.get('status')=='submitted':
                # Order outcome cannot be assumed from the POST response. Fail closed
                # until exchange GET reconciliation explicitly succeeds.
                state=bot._state_row(CID,EXCHANGE,SYMBOL) or {}
                intent=str(state.get('last_intent_id') or '')
                require(intent.startswith('NITINBOT-'),'MISSING_BOT_INTENT')
                seen=None
                for _ in range(10):
                    try:
                        seen=d.reconcile_for_customer(CID,intent)
                        break
                    except Exception:
                        time.sleep(1)
                require(seen is not None,'ORDER_RECONCILIATION_UNCERTAIN_MANUAL_REVIEW')
                print('EXCHANGE_ORDER_RECONCILED intent='+intent+' state='+str(seen.get('state')),
                      flush=True)
                require(str(seen.get('state','')).upper() not in UNRESOLVED,
                        'ORDER_NOT_FINAL_MANUAL_REVIEW')
                # Verify exchange position, not merely order status. IOC with
                # no fill is valid, but no unexpected position is acceptable.
                pos=d.positions_for_customer(CID).get('positions',[])
                require(len(pos)<=1,'UNEXPECTED_MULTIPLE_EXCHANGE_POSITIONS')
                for item in pos:
                    require(int(item.get('product_id') or 0)==14969 and
                            float(item.get('signed_size') or 0)==1.0,
                            'UNEXPECTED_LIVE_POSITION_MANUAL_REVIEW')
                sent=(result.get('result') or {})
                action=str(sent.get('side') or (result.get('signal') or {}).get('action') or '').upper()
                filled=float(seen.get('filled_size') or 0)
                if action=='BUY':
                    require((filled==1.0 and len(pos)==1) or (filled==0.0 and len(pos)==0),
                            'BUY_FILL_AND_POSITION_DISAGREE_MANUAL_REVIEW')
                if action=='SELL' and filled>0:
                    require(len(pos)==0,'SELL_FILLED_BUT_POSITION_REMAINS_MANUAL_REVIEW')
                print('EXCHANGE_POSITION_POST_ORDER='+('FLAT' if not pos else 'ONE_XRP_LONG'),flush=True)
            for _ in range(30):
                if stop[0]:break
                time.sleep(1)
        print('ISOLATED_XRP_AI_PILOT_STOPPED',flush=True)


def main():
    parser=argparse.ArgumentParser(description='Customer 4 XRP automation pilot; safe default --check')
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument('--check',action='store_true')
    mode.add_argument('--serve',action='store_true')
    args=parser.parse_args()
    try:
        if args.serve:run_serve()
        else:check()
    except Exception as exc:
        print('XRP4_PILOT_ABORT='+type(exc).__name__+': '+str(exc)[:180],flush=True)
        sys.exit(2)


if __name__=='__main__':main()
