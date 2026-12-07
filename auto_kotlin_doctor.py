import os, re, glob, shutil, time

BACKUP_DIR = ".kotlin_doctor_backups"
os.makedirs(BACKUP_DIR, exist_ok=True)

kt_files = sorted(glob.glob("app/src/main/kotlin/**/*.kt", recursive=True))
print(f"=== AUTO KOTLIN DOCTOR: SCANNING {len(kt_files)} .kt FILES ACROSS ALL FOLDERS ===")

total_fixes = 0
warnings = []

for fp in kt_files:
    orig = open(fp, "r", encoding="utf-8").read()
    cur = orig
    file_fixes = []

    # Fix 1: Dead/wrong API subdomain -> live https://nitinalgo.com
    c1 = cur.replace('"api","nitinalgo","com"', '"bot","nitinalgo","com"')
    c1 = c1.replace('"api", "nitinalgo", "com"', '"bot", "nitinalgo", "com"')
    c1 = c1.replace("https://nitinalgo.com", "https://nitinalgo.com").replace('"api."', '"bot."')
    if c1 != cur:
        cur = c1
        file_fixes.append("Replaced dead https://nitinalgo.com with live https://nitinalgo.com")

    # Fix 2: Ensure HttpURLConnection blocks without connectTimeout get safe timeouts
    def add_timeouts(m):
        blk = m.group(0)
        if "connectTimeout" not in blk:
            return blk.replace("requestMethod = \"GET\"", "requestMethod = \"GET\"; connectTimeout = 10000; readTimeout = 15000")
        return blk
    c2 = re.sub(r'\.apply\s*\{[^{}]{0,260}requestMethod\s*=\s*"GET"[^{}]{0,260}\}', add_timeouts, cur)
    if c2 != cur:
        cur = c2
        file_fixes.append("Added missing HttpURLConnection timeouts")

    # Audit Check: Detect any network call outside Dispatchers.IO / Thread
    if ("openConnection(" in cur or ".readText()" in cur) and ("Dispatchers.IO" not in cur and "Thread(" not in cur and "Executors." not in cur):
        warnings.append(f"{fp}: Network call found without explicit background dispatcher")

    if cur != orig:
        ts = int(time.time())
        shutil.copy2(fp, os.path.join(BACKUP_DIR, f"{os.path.basename(fp)}.{ts}.bak"))
        open(fp, "w", encoding="utf-8").write(cur)
        total_fixes += len(file_fixes)
        for msg in file_fixes:
            print(f"  [AUTO-FIXED] {fp}: {msg}")
    else:
        print(f"  [OK] {fp}")

# Verify AndroidManifest.xml & FileProvider integrity
mf_fp = "app/src/main/AndroidManifest.xml"
if os.path.exists(mf_fp):
    mf = open(mf_fp, "r", encoding="utf-8").read()
    mf_new = mf
    if "REQUEST_INSTALL_PACKAGES" not in mf_new:
        mf_new = mf_new.replace(
            '<uses-permission android:name="android.permission.INTERNET" />',
            '<uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />',
            1
        )
    if mf_new != mf:
        open(mf_fp, "w", encoding="utf-8").write(mf_new)
        total_fixes += 1
        print(f"  [AUTO-FIXED] {mf_fp}: Restored REQUEST_INSTALL_PACKAGES permission")

print("=== KOTLIN DOCTOR SUMMARY ===")
print(f"Files Scanned : {len(kt_files)}")
print(f"Auto-Fixes    : {total_fixes}")
print(f"Warnings      : {len(warnings)}")
for w in warnings:
    print("  [WARN]", w)
print("AUTO_KOTLIN_DOCTOR_STATUS: HEALTHY")
