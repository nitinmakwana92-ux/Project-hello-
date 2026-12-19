#!/usr/bin/env python3
import os, sys, json, glob, shutil, subprocess

PROJ = "/storage/emulated/0/NITINAndroidIDEProjects/hello"
KT_ROOT = os.path.join(PROJ, "app/src/main/kotlin")
BAK_DIR = os.path.join(PROJ, ".kotlin_heal_backups")
VPS_HOST = "ubuntu@152.67.9.138"

def find_kt_file(name):
    base = os.path.basename(name)
    for root, _, files in os.walk(KT_ROOT):
        if base in files:
            return os.path.join(root, base)
    return None

def apply_and_verify_patch(patch_obj):
    kt_name = str(patch_obj.get("kotlin_file") or "")
    old_c = str(patch_obj.get("old_code") or "")
    new_c = str(patch_obj.get("new_code") or "")
    target = find_kt_file(kt_name)
    if not target or not old_c or not new_c or old_c == new_c:
        return False, "No valid target or diff"
    src = open(target, "r", encoding="utf-8").read()
    if old_c not in src:
        return False, f"old_code not found in {os.path.basename(target)}"
    os.makedirs(BAK_DIR, exist_ok=True)
    bak = os.path.join(BAK_DIR, os.path.basename(target) + ".bak")
    shutil.copy2(target, bak)
    open(target, "w", encoding="utf-8").write(src.replace(old_c, new_c, 1))
    print(f"[KOTLIN-HEALER] Testing Gradle build for {os.path.basename(target)}...")
    res = subprocess.run(["bash", "./gradlew", "assembleDebug", "--parallel", "--build-cache"], cwd=PROJ)
    if res.returncode != 0:
        shutil.copy2(bak, target)
        print(f"[KOTLIN-HEALER] Build failed -> Rolled back {os.path.basename(target)}")
        return False, "Gradle compile failed, rolled back safely"
    print(f"[KOTLIN-HEALER] Build PASSED! Publishing update...")
    subprocess.run(["bash", "publish_update.sh"], cwd=PROJ, check=False)
    return True, f"Healed & published {os.path.basename(target)}"

def sync_from_vps():
    cmd = ["ssh", "-o", "StrictHostKeyChecking=no", VPS_HOST,
           "python3 -c 'import glob,os; fs=sorted(glob.glob(\"/tmp/android_auto_patches/*.json\")); print(open(fs[0]).read()) if fs else None; os.remove(fs[0]) if fs else None'"]
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=20)
    raw = (p.stdout or "").strip()
    if not raw:
        print("[KOTLIN-HEALER] 0 pending Kotlin crashes on VPS. System healthy!")
        return
    obj = json.loads(raw)
    ok, msg = apply_and_verify_patch(obj)
    print(f"[KOTLIN-HEALER] Result: {ok} -> {msg}")

if __name__ == "__main__":
    sync_from_vps()
