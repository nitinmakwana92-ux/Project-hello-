#!/usr/bin/env python3
import http.server
import json
import sqlite3
import subprocess
from urllib.parse import parse_qs
PORT = 8081
class ControlHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/api/profit"):
            self.send_error(403, "Authenticated access required; endpoint disabled")
            return
        if self.path == "/control" or self.path == "/":
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            with open("/opt/trading-server/app/control.html", "rb") as f:
                self.wfile.write(f.read())
        elif self.path == "/v1/status" or self.path.startswith("/api/status"):
            try:
                c = sqlite3.connect("/opt/trading-server/app/auth.db")
                bull = c.cursor().execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=4 AND enabled=1").fetchone()[0]
                c.close()
                c2 = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
                bear = c2.cursor().execute("SELECT enabled FROM bot_config WHERE id=1").fetchone()[0]
                pt = c2.cursor().execute("SELECT profit_target FROM bot_config WHERE id=1").fetchone()[0]
                c2.close()
                self._json({"status":"ok","bull":bull>0,"bear":bool(bear),"pt":pt or 20.0})
            except Exception as e:
                self._json({"status":"error","message":str(e)}, 500)
        elif self.path.startswith("/api/profit"):
            qs = parse_qs(self.path.split("?")[1] if "?" in self.path else "")
            target = float(qs.get("target", ["20"])[0])
            try:
                c1 = sqlite3.connect("/opt/trading-server/app/auth.db")
                c1.cursor().execute("UPDATE tenant_bot_configs SET profit_target=?, take_profit_pct=? WHERE customer_id=4", (target, target))
                c1.commit()
                c1.close()
                c2 = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
                c2.cursor().execute("UPDATE bot_config SET profit_target=? WHERE id=1", (target,))
                c2.commit()
                c2.close()
                self._json({"status":"ok","target":target})
            except Exception as e:
                self._json({"status":"error","message":str(e)}, 500)
        else:
            self.send_error(404)
    def do_POST(self):
        if self.path.startswith("/api/toggle"):
            self.send_error(403, "Authenticated access required; endpoint disabled")
            return
        if self.path.startswith("/api/toggle"):
            qs = parse_qs(self.path.split("?")[1] if "?" in self.path else "")
            mode = qs.get("mode", ["bull"])[0]
            try:
                if mode == "bull":
                    c = sqlite3.connect("/opt/trading-server/app/auth.db")
                    cur = c.cursor()
                    on = cur.execute("SELECT COUNT(*) FROM tenant_bot_configs WHERE customer_id=4 AND enabled=1").fetchone()[0] > 0
                    nv = 0 if on else 1
                    cur.execute("UPDATE tenant_bot_configs SET enabled=?, execution_enabled=? WHERE customer_id=4", (nv, nv))
                    c.commit()
                    c.close()
                    subprocess.run(["sudo","systemctl","restart","nitin-tenant-bot.service"], check=False)
                else:
                    c = sqlite3.connect("/opt/trading-server/bearish_bot/bearish.db")
                    cur = c.cursor()
                    on = (cur.execute("SELECT enabled FROM bot_config WHERE id=1").fetchone() or [0])[0] == 1
                    nv = 0 if on else 1
                    cur.execute("UPDATE bot_config SET enabled=? WHERE id=1", (nv,))
                    cur.execute("UPDATE bot_config_tenant SET enabled=? WHERE customer_id=4", (nv,))
                    cur.execute("UPDATE bot2_exchange_switches SET enabled=? WHERE customer_id=4", (nv,))
                    c.commit()
                    c.close()
                    subprocess.run(["sudo","systemctl","restart","nitin-bearish-bot.service"], check=False)
                self._json({"status":"ok"})
            except Exception as e:
                self._json({"status":"error","message":str(e)}, 500)
        else:
            self.send_error(404)
    def _json(self, data, code=200):
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(data).encode())
    def log_message(self, format, *args):
        pass
if __name__ == "__main__":
    server = http.server.HTTPServer(("127.0.0.1", PORT), ControlHandler)
    server.serve_forever()
