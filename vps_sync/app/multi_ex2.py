import shutil, tempfile, os
p = "/opt/trading-server/app/health.py"
s = open(p).read()
old = "                            cur = conn.execute(\"UPDATE tenant_bot_configs SET enabled=? WHERE customer_id=? AND exchange=? AND symbol=?\",(en,cid,ex,tsym))"
new = old + "\n                            try:\n                                conn.execute(\"UPDATE tenant_bot_configs SET execution_enabled=? WHERE customer_id=? AND exchange=? AND symbol=?\",(en,cid,ex,tsym))\n                            except Exception:\n                                pass"
if old in s and "SET execution_enabled=?" not in s:
    s = s.replace(old, new, 1)
    tmp = tempfile.NamedTemporaryFile(mode="w", suffix=".py", delete=False)
    tmp.write(s); tmp.close()
    try:
        compile(s, "health_test", "exec")
        shutil.move(tmp.name, p)
        print("MULTI-EX2-OK")
    except SyntaxError as e:
        os.unlink(tmp.name)
        print("COMPILE-FAIL-NOT-APPLIED", e.lineno)
else:
    print("ANCHOR-NOT-FOUND-OR-ALREADY")
