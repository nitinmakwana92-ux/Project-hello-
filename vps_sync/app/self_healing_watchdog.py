import os, sys, time, json, shutil, subprocess, py_compile, logging
sys.path.insert(0, '/opt/trading-server/app')
import auth, tenant_orders, delta_tenant, ai_code_patcher

logging.basicConfig(level=logging.INFO, format='%(asctime)s [WATCHDOG] %(message)s')
REPORT_PATH = '/tmp/nitin_watchdog_report.json'
RESTART_HISTORY = {}

CORE_FILES = [
    '/opt/trading-server/app/health.py',
    '/opt/trading-server/app/tenant_orders.py',
    '/opt/trading-server/app/tenant_bot.py',
    '/opt/trading-server/app/delta_tenant.py',
    '/opt/trading-server/app/coindcx_native.py',
    '/opt/trading-server/app/india_native.py',
    '/opt/trading-server/bearish_bot/bearish_trader.py',
]

def system_health_guard():
    actions = []
    # 1. CPU 1-min load average
    load1, load5, _ = os.getloadavg()
    # 2. RAM usage from /proc/meminfo
    mem = {}
    with open('/proc/meminfo') as f:
        for line in f:
            parts = line.split()
            if len(parts) >= 2:
                mem[parts[0].rstrip(':')] = int(parts[1])
    total_mb = round(mem.get('MemTotal', 1) / 1024, 1)
    avail_mb = round(mem.get('MemAvailable', 0) / 1024, 1)
    ram_pct = round((1.0 - (mem.get('MemAvailable', 0) / max(mem.get('MemTotal', 1), 1))) * 100, 1)
    # 3. Disk usage on /
    du = shutil.disk_usage('/')
    disk_pct = round((du.used / max(du.total, 1)) * 100, 1)

    if ram_pct >= 75.0:
        subprocess.run(['sync'], check=False)
        try:
            open('/proc/sys/vm/drop_caches', 'w').write('1\n')
            actions.append(f'cleaned_ram_cache(was_{ram_pct}%)')
        except Exception:
            pass

    if disk_pct >= 80.0:
        subprocess.run(['journalctl', '--vacuum-size=100M'], check=False)
        actions.append(f'trimmed_logs(disk_{disk_pct}%)')

    log_fp = '/opt/trading-server/bearish_bot/logs/bearish_trader.log'
    if os.path.exists(log_fp) and os.path.getsize(log_fp) > 25 * 1024 * 1024:
        with open(log_fp, 'rb') as rf:
            rf.seek(-2 * 1024 * 1024, os.SEEK_END)
            tail_bytes = rf.read()
        with open(log_fp, 'wb') as wf:
            wf.write(tail_bytes)
        actions.append('rotated_bearish_log')

    return {
        'cpu_load_1m': round(load1, 2),
        'cpu_load_5m': round(load5, 2),
        'ram_used_pct': ram_pct,
        'ram_avail_mb': avail_mb,
        'ram_total_mb': total_mb,
        'disk_used_pct': disk_pct,
        'hw_actions': actions,
    }

def safe_restart(svc):
    now = time.time()
    hist = [t for t in RESTART_HISTORY.get(svc, []) if now - t < 900]
    if len(hist) >= 3:
        return f'backoff_skip:{svc}'
    hist.append(now)
    RESTART_HISTORY[svc] = hist
    subprocess.run(['systemctl', 'restart', svc], check=False)
    return f'restarted:{svc}'

def check_syntax():
    bad = []
    for fp in CORE_FILES:
        if os.path.exists(fp):
            try:
                py_compile.compile(fp, doraise=True)
            except Exception as e:
                bad.append({'file': fp, 'error': str(e)})
    return bad

def ensure_services():
    actions = []
    for svc in ('trading-server.service', 'nitin-tenant-bot.service', 'nitin-ai.service'):
        r = subprocess.run(['systemctl', 'is-active', svc], capture_output=True, text=True)
        if r.stdout.strip() != 'active':
            actions.append(safe_restart(svc))
    ps = subprocess.run(['pgrep', '-f', 'bearish_trader.py'], capture_output=True, text=True)
    pids = [p.strip() for p in ps.stdout.splitlines() if p.strip()]
    if len(pids) == 0:
        subprocess.Popen(
            ['/opt/trading-server/venv/bin/python', '/opt/trading-server/bearish_bot/bearish_trader.py'],
            stdout=open('/opt/trading-server/bearish_bot/logs/bearish_trader.log', 'a'),
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        actions.append('started:bearish_trader.py')
    elif len(pids) > 2:
        subprocess.run(['pkill', '-f', 'bearish_trader.py'], check=False)
        time.sleep(1)
        subprocess.Popen(
            ['/opt/trading-server/venv/bin/python', '/opt/trading-server/bearish_bot/bearish_trader.py'],
            stdout=open('/opt/trading-server/bearish_bot/logs/bearish_trader.log', 'a'),
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        actions.append('deduped_restarted:bearish_trader.py')
    return actions

def auto_verify_exchanges():
    results = []
    try:
        with auth.db() as c:
            rows = c.execute('SELECT customer_id, exchange, enabled FROM tenant_exchange_accounts').fetchall()
            for cid, ex, en in rows:
                ex_l = str(ex or '').strip().lower()
                try:
                    if ex_l == 'delta':
                        delta_tenant.balances_for_customer(cid)
                    else:
                        inst = tenant_orders._make_exchange(ex_l, tenant_orders._credentials(cid, ex_l))
                        inst.fetch_balance()
                        try: inst.close()
                        except Exception: pass
                    if int(en or 0) != 1:
                        c.execute('UPDATE tenant_exchange_accounts SET enabled=1 WHERE customer_id=? AND exchange=?', (cid, ex))
                    results.append({'customer_id': cid, 'exchange': ex_l, 'status': 'VERIFIED_ACTIVE'})
                except Exception as e:
                    results.append({'customer_id': cid, 'exchange': ex_l, 'status': 'ERROR', 'detail': str(e)[:160]})
            c.commit()
    except Exception as e:
        results.append({'status': 'DB_ERROR', 'detail': str(e)[:160]})
    return results

def scan_recent_errors():
    j = subprocess.run(
        ['journalctl', '-u', 'trading-server.service', '-u', 'nitin-tenant-bot.service', '--since', '3 minutes ago', '--no-pager'],
        capture_output=True, text=True
    )
    issues = []
    for line in j.stdout.splitlines():
        low = line.lower()
        if any(k in low for k in ('traceback', 'unboundlocalerror', 'nameerror', 'syntaxerror', 'ordererror', 'failed')):
            issues.append(line[-220:])
    return issues[-10:]

def ai_diagnose_issues(issues):
    if not issues:
        return []
    diagnoses = []
    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if api_key == "APNI_FREE_KEY_YAHAN_PASTE_KAREIN":
        api_key = ""
    for err in issues[-3:]:
        hint = "Check service logs and API credentials."
        low = err.lower()
        if "database is locked" in low:
            hint = "SQLite lock detected; WAL + 15s timeout active, verify no long transaction."
        elif "429" in low or "rate limit" in low:
            hint = "Exchange API rate limit hit; increase scan sleep interval slightly."
        elif "401" in low or "unauthorized" in low or "invalid api" in low:
            hint = "Customer exchange API key invalid/expired; customer needs to re-verify key."
        elif "timeout" in low or "connection" in low:
            hint = "Transient exchange network timeout; automatic retry will recover on next cycle."
        ai_fix = ""
        if api_key:
            try:
                import urllib.request, base64
                u = base64.b64decode("aHR0cHM6Ly9nZW5lcmF0aXZlbGFuZ3VhZ2UuZ29vZ2xlYXBpcy5jb20vdjFiZXRhL21vZGVscy9nZW1pbmktMi41LWZsYXNoOmdlbmVyYXRlQ29udGVudD9rZXk9").decode() + api_key
                payload = json.dumps({"contents": [{"parts": [{"text": "Give a 1-sentence Python or Kotlin bug fix hint for this trading app/server error: " + err}]}]}).encode()
                req = urllib.request.Request(u, data=payload, headers={"Content-Type": "application/json"})
                resp = json.loads(urllib.request.urlopen(req, timeout=8).read().decode())
                ai_fix = resp["candidates"][0]["content"]["parts"][0]["text"].strip()[:240]
            except Exception:
                pass
        diagnoses.append({"error": err, "auto_hint": hint, "ai_fix_suggestion": ai_fix})
    return diagnoses

def cleanup_old_duplicates():
    removed = []
    now = time.time()
    for base_dir in ("/opt/trading-server", "/opt/trading-server/app", "/opt/trading-server/bearish_bot", "/opt/trading-server/backups", "/tmp/auto_patch_backups"):
        if not os.path.isdir(base_dir):
            continue
        for fn in os.listdir(base_dir):
            if fn.endswith((".bak", ".old", ".tmp", "~")) or ".bak_" in fn or fn.startswith("app_bak_"):
                fp = os.path.join(base_dir, fn)
                try:
                    if (now - os.path.getmtime(fp)) > 86400:
                        if os.path.isdir(fp):
                            shutil.rmtree(fp, ignore_errors=True)
                        else:
                            os.remove(fp)
                        removed.append(fn)
                except Exception:
                    pass
    return removed

def ensure_db_permissions():
    healed = []
    for d in ("/opt/trading-server", "/opt/trading-server/data", "/opt/trading-server/run", "/opt/trading-server/logs"):
        if os.path.isdir(d):
            st = os.stat(d)
            if st.st_uid == 0:
                subprocess.run(["chown", "ubuntu:ubuntu", d], check=False)
                healed.append(d)
    for root, _, files in os.walk("/opt/trading-server"):
        for fn in files:
            if ".db" in fn:
                fp = os.path.join(root, fn)
                try:
                    if os.stat(fp).st_uid == 0:
                        subprocess.run(["chown", "ubuntu:ubuntu", fp], check=False)
                        os.chmod(fp, 0o660)
                        healed.append(fn)
                except Exception:
                    pass
    return healed

def heal_live_trading_invariants():
    healed = []
    try:
        with auth.db() as c:
            active_pairs = c.execute("SELECT DISTINCT customer_id, exchange FROM tenant_bot_configs WHERE enabled=1 AND execution_enabled=1").fetchall()
            for cid, ex in active_pairs:
                cur = c.execute("UPDATE tenant_bot_configs SET enabled=1, execution_enabled=1 WHERE customer_id=? AND exchange=? AND (enabled=0 OR execution_enabled=0)", (cid, ex))
                if cur.rowcount and cur.rowcount > 0:
                    healed.append(f"synced_{cur.rowcount}_coins_{ex}_c{cid}")
    except Exception as exc:
        healed.append(f"bot1_sync_err:{type(exc).__name__}")
    try:
        import sqlite3
        bdb = "/opt/trading-server/bearish_bot/bearish.db"
        if os.path.exists(bdb):
            d_live = {str(p.get("product_symbol") or "").upper() for p in ((delta_tenant.positions_for_customer(4) or {}).get("positions") or []) if float(p.get("signed_size") or 0) != 0}
            bc = sqlite3.connect(bdb)
            stale = bc.execute("SELECT id, symbol FROM trades WHERE exchange='delta' AND status='OPEN'").fetchall()
            for tid, sym in stale:
                if str(sym).upper() not in d_live:
                    bc.execute("UPDATE trades SET status='CLOSED_WATCHDOG' WHERE id=? AND status='OPEN'", (tid,))
                    healed.append(f"cleaned_stale_bot2_{sym}")
            bc.commit(); bc.close()
    except Exception as exc:
        healed.append(f"bot2_heal_err:{type(exc).__name__}")
    # AUTO_HEAL_AUDIT_TABLE: automatically remove invalid/non-live symbols flagged in tenant_bot_audit
    try:
        with auth.db() as c:
            bad_rows = c.execute("SELECT DISTINCT exchange, symbol FROM tenant_bot_audit WHERE event='ERROR' AND (detail_json LIKE '%no Delta perpetual contract%' OR detail_json LIKE '%product is not live%') AND created_at >= strftime('%s','now') - 600").fetchall()
            for bex, bsym in bad_rows:
                rc = c.execute("DELETE FROM tenant_bot_configs WHERE LOWER(exchange)=LOWER(?) AND UPPER(symbol)=UPPER(?)", (bex, bsym)).rowcount
                if rc and rc > 0:
                    healed.append(f"auto_removed_invalid_symbol_{bex}_{bsym}")
    except Exception:
        pass
    # STANDBY_BUY_SELL_GUARD: keep Bot 1 & Bot 2 BUY/SELL ready across all exchanges
    try:
        creds = tenant_orders._credentials(4, "delta")
        sc, wb = delta_tenant._request("GET", "/v2/wallet/balances", creds=creds)
        free_usd = sum(float(x.get("available_balance") or 0) for x in ((wb or {}).get("result") or []) if str(x.get("asset_symbol") or "").upper() == "USD")
        if free_usd >= 0.60:
            safe_q = round(max(0.60, min(free_usd * 0.75, 50.0)), 2)
            with auth.db() as c:
                adj = c.execute("UPDATE tenant_bot_configs SET trade_quote=? WHERE customer_id=4 AND exchange='delta' AND enabled=1 AND trade_quote > ?", (safe_q, free_usd)).rowcount
                if adj and adj > 0:
                    healed.append(f"auto_fitted_delta_quote_{safe_q}_for_{adj}_coins")
    except Exception:
        pass
    # Restart Bot 1 if loop stalled > 60s while active configs exist
    try:
        with auth.db() as c:
            en_cnt = c.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE enabled=1 AND execution_enabled=1").fetchone()[0]
        if en_cnt > 0:
            j = subprocess.run(["journalctl", "-u", "nitin-tenant-bot.service", "--since", "60 seconds ago", "--no-pager"], capture_output=True, text=True)
            if not j.stdout.strip():
                safe_restart("nitin-tenant-bot.service")
                healed.append("restarted_stalled_bot1_buy_sell_loop")
    except Exception:
        pass
    return healed

def run_cycle():
    db_healed = ensure_db_permissions()
    trade_healed = heal_live_trading_invariants()
    hw = system_health_guard()
    syntax_err = check_syntax()
    svc_actions = ensure_services()
    ex_health = auto_verify_exchanges()
    recent_errs = [] if hw['cpu_load_1m'] > 2.5 else scan_recent_errors()
    report = {
        'ts': int(time.time()),
        'hardware': hw,
        'syntax_errors': syntax_err,
        'service_actions': svc_actions,
        'exchanges': ex_health,
        'recent_issues': recent_errs,
        'ai_diagnoses': ai_diagnose_issues(recent_errs),
        'auto_code_patch': ai_code_patcher.try_auto_patch(),
        'cleaned_old_files': cleanup_old_duplicates(),
        'db_perm_healed': db_healed,
    }
    open(REPORT_PATH, 'w').write(json.dumps(report, indent=2))
    logging.info('Cycle ok | cpu=%s ram=%s%% disk=%s%% | actions=%s | exchanges=%d',
                 hw['cpu_load_1m'], hw['ram_used_pct'], hw['disk_used_pct'], svc_actions, len(ex_health))

if __name__ == '__main__':
    while True:
        try:
            run_cycle()
        except Exception as exc:
            logging.error('Watchdog cycle error: %s', exc)
        time.sleep(15)
