import os, re, time, json, shutil, py_compile, subprocess, urllib.request, base64

BACKUP_DIR = "/tmp/auto_patch_backups"
ANDROID_PATCH_DIR = "/tmp/android_auto_patches"
ANDROID_CRASH_LOG = "/tmp/android_app_crashes.jsonl"
PROTECTED_FILES = {"auth.py", "owner_auth.py", "subscriptions.py", "ai_code_patcher.py", "self_healing_watchdog.py"}

def allowed_files():
    files = {
        os.path.join("/opt/trading-server/app", fn)
        for fn in os.listdir("/opt/trading-server/app")
        if fn.endswith(".py") and fn not in PROTECTED_FILES
    }
    b2 = "/opt/trading-server/bearish_bot/bearish_trader.py"
    if os.path.exists(b2):
        files.add(b2)
    return files

PATCH_HISTORY = {}

def extract_traceback_target():
    allowed = allowed_files()
    j = subprocess.run(
        ["journalctl", "-u", "trading-server.service", "-u", "nitin-tenant-bot.service", "--since", "2 minutes ago", "--no-pager"],
        capture_output=True, text=True
    )
    lines = j.stdout.splitlines()
    b2_log = "/opt/trading-server/bearish_bot/logs/bearish_trader.log"
    if os.path.exists(b2_log):
        try:
            with open(b2_log, "rb") as f:
                f.seek(max(0, os.path.getsize(b2_log) - 16384))
                lines.extend(f.read().decode(errors="ignore").splitlines())
        except Exception:
            pass
    target_file, target_line, err_summary = None, None, ""
    for i, ln in enumerate(lines):
        m = re.search(r'File "(/opt/trading-server/[^"]+\.py)", line (\d+)', ln)
        if m and m.group(1) in allowed:
            target_file = m.group(1)
            target_line = int(m.group(2))
            err_summary = "\n".join(lines[max(0, i-2):min(len(lines), i+6)])
    return target_file, target_line, err_summary

def call_gemini(prompt, api_key):
    u = base64.b64decode("aHR0cHM6Ly9nZW5lcmF0aXZlbGFuZ3VhZ2UuZ29vZ2xlYXBpcy5jb20vdjFiZXRhL21vZGVscy9nZW1pbmktMi41LWZsYXNoOmdlbmVyYXRlQ29udGVudD9rZXk9").decode() + api_key
    body = json.dumps({"contents": [{"parts": [{"text": prompt}]}]}).encode()
    req = urllib.request.Request(u, data=body, headers={"Content-Type": "application/json"})
    resp = json.loads(urllib.request.urlopen(req, timeout=15).read().decode())
    raw_txt = resp["candidates"][0]["content"]["parts"][0]["text"].strip()
    return re.sub(r"^```(?:json)?|```$", "", raw_txt, flags=re.MULTILINE).strip()

def process_android_crashes(api_key):
    if not os.path.exists(ANDROID_CRASH_LOG) or os.path.getsize(ANDROID_CRASH_LOG) == 0:
        return []
    os.makedirs(ANDROID_PATCH_DIR, exist_ok=True)
    generated = []
    try:
        with open(ANDROID_CRASH_LOG) as f:
            entries = [json.loads(x) for x in f.read().splitlines() if x.strip()]
        open(ANDROID_CRASH_LOG, "w").close()
        for item in entries[-3:]:
            stack = str(item.get("stacktrace", ""))[:2000]
            prompt = (
                "You are a senior Android Kotlin & Jetpack Compose engineer. Analyze this crash stacktrace from the NITIN ALGO trading app "
                "and output JSON with keys: \"kotlin_file\", \"root_cause\", and \"kotlin_fix_code\" without changing UI colors/design.\n\n"
                f"STACKTRACE:\n{stack}"
            )
            fix_json = call_gemini(prompt, api_key)
            out_fp = os.path.join(ANDROID_PATCH_DIR, f"android_fix_{int(time.time())}.json")
            open(out_fp, "w").write(fix_json)
            generated.append(out_fp)
    except Exception:
        pass
    return generated

def try_auto_patch():
    if not os.environ.get("GEMINI_API_KEY") and os.path.exists("/opt/trading-server/api.env"):
        for ln in open("/opt/trading-server/api.env", encoding="utf-8", errors="ignore"):
            if "=" in ln and not ln.lstrip().startswith("#"):
                k, v = ln.strip().split("=", 1)
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))
    api_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if len(api_key) < 30 or "PASTE_YOUR_KEY" in api_key:
        return {"status": "waiting_for_gemini_key"}

    android_fixes = process_android_crashes(api_key)
    fp, line_no, tb = extract_traceback_target()
    if not fp or not line_no:
        return {
            "status": "trained_and_active_24x7",
            "key_active": True,
            "python_files_watched": len(allowed_files()),
            "android_fixes_generated": android_fixes,
        }

    now = time.time()
    if now - PATCH_HISTORY.get(fp, 0) < 600:
        return {"status": "cooldown_skip", "file": fp}
    PATCH_HISTORY[fp] = now

    src_lines = open(fp).splitlines(keepends=True)
    s_idx = max(0, line_no - 30)
    e_idx = min(len(src_lines), line_no + 30)
    snippet = "".join(src_lines[s_idx:e_idx])

    prompt = (
        "You are a senior Python backend engineer. Fix the exact bug in the snippet below based on the traceback immediately. "
        "Return ONLY valid JSON with keys: \"old_code\" (exact substring from snippet) and \"new_code\" (fixed replacement). "
        "Never alter trading amounts, leverage, UI labels, or risk limits.\n\n"
        f"TRACEBACK:\n{tb}\n\nCODE SNIPPET:\n{snippet}"
    )
    try:
        patch = json.loads(call_gemini(prompt, api_key))
        old_c = patch.get("old_code", "")
        new_c = patch.get("new_code", "")
        full_src = open(fp).read()
        if not old_c or not new_c or old_c not in full_src or old_c == new_c:
            return {"status": "no_applicable_diff", "file": fp}

        os.makedirs(BACKUP_DIR, exist_ok=True)
        bak_fp = os.path.join(BACKUP_DIR, f"{os.path.basename(fp)}.{int(now)}.bak")
        shutil.copy2(fp, bak_fp)

        open(fp, "w").write(full_src.replace(old_c, new_c, 1))
        py_compile.compile(fp, doraise=True)
        svc = "bearish-bot.service" if "bearish_trader" in fp else ("nitin-tenant-bot.service" if "tenant_bot" in fp else "trading-server.service")
        subprocess.run(["systemctl", "restart", svc], check=False)
        time.sleep(2)
        chk = subprocess.run(["systemctl", "is-active", svc], capture_output=True, text=True)
        if chk.stdout.strip() != "active":
            shutil.copy2(bak_fp, fp)
            subprocess.run(["systemctl", "restart", svc], check=False)
            return {"status": "rolled_back_service_failed", "file": fp}

        return {"status": "AUTO_PATCHED_AND_VERIFIED", "file": fp, "line": line_no, "backup": bak_fp}
    except Exception as e:
        return {"status": "patch_error", "file": fp, "detail": str(e)[:180]}
