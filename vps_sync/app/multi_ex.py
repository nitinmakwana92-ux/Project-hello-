import sqlite3
import shutil, tempfile, os
p = "/opt/trading-server/app/health.py"
s = open(p).read()
old = "            elif self.path == \"/v1/bot/config\":\n                result = tenant_bot.upsert_config(token,device,self.read_json_body())"
new = """            elif self.path == "/v1/bot/config":
                body = self.read_json_body()
                result = tenant_bot.upsert_config(token,device,body)
                try:
                    cid = tenant_orders._current_customer(token,device)
                    en = 1 if body.get("enabled") else 0
                    sym = str(body.get("symbol",""))
                    base = sym.split("/")[0].replace("USD","").replace("INR","").upper()
                    conn = sqlite3.connect("/opt/trading-server/app/auth.db")
                    if base:
                        for (ex,) in conn.execute("SELECT LOWER(exchange) FROM tenant_exchange_accounts WHERE customer_id=? AND enabled=1",(cid,)).fetchall():
                            tsym = (base+"USD") if ex=="delta" else (base+"/INR")
                            cur = conn.execute("UPDATE tenant_bot_configs SET enabled=? WHERE customer_id=? AND exchange=? AND symbol=?",(en,cid,ex,tsym))
                            if cur.rowcount==0:
                                conn.execute("INSERT OR IGNORE INTO tenant_bot_configs(customer_id,exchange,symbol,enabled) VALUES(?,?,?,?)",(cid,ex,tsym,en))
                    tp = body.get("take_profit_pct", body.get("sell_profit_target_pct"))
                    if tp is not None:
                        try:
                            conn.execute("UPDATE tenant_bot_configs SET take_profit_pct=? WHERE customer_id=?",(float(tp),cid))
                        except Exception:
                            pass
                    conn.commit(); conn.close()
                except Exception:
                    pass"""
if old in s and "multi-exchange mirror" not in s:
    s = s.replace(old, new + "  # multi-exchange mirror", 1)
    tmp = tempfile.NamedTemporaryFile(mode="w", suffix=".py", delete=False)
    tmp.write(s); tmp.close()
    try:
        compile(s, "health_test", "exec")
        shutil.move(tmp.name, p)
        print("MULTI-EX-OK")
    except SyntaxError as e:
        os.unlink(tmp.name)
        print("COMPILE-FAIL-NOT-APPLIED", e.lineno)
else:
    print("ANCHOR-NOT-FOUND-OR-ALREADY")
