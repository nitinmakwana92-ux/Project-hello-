#!/usr/bin/env bash
set -e
cd /storage/emulated/0/NITINAndroidIDEProjects/hello
python3 - <<'PYB'
import re, os
gp = "app/build.gradle.kts" if os.path.exists("app/build.gradle.kts") else "app/build.gradle"
t = open(gp, encoding="utf-8").read()
mc = re.search(r'versionCode\s*=?\s*(\d+)', t)
nc = (int(mc.group(1)) + 1) if mc else 10
t = re.sub(r'versionCode\s*=?\s*\d+', f'versionCode = {nc}' if gp.endswith(".kts") else f'versionCode {nc}', t, count=1)
t = re.sub(r'versionName\s*=?\s*"[^"]+"', 'versionName = "1.0"' if gp.endswith(".kts") else 'versionName "1.0"', t, count=1)
open(gp, "w", encoding="utf-8").write(t)
print(f"Building v1.0 (code {nc})...")
PYB
bash ./gradlew assembleDebug --parallel --build-cache
VCODE=$(grep -oE 'versionCode\s*=?\s*[0-9]+' app/build.gradle* | head -n1 | grep -oE '[0-9]+')
D="nitinalgo"
T=".com"
echo "Uploading compressed Hello.apk to VPS private vault..."
gzip -c app/build/outputs/apk/debug/app-debug.apk | ssh -o ServerAliveInterval=15 -o StrictHostKeyChecking=no ubuntu@152.67.9.138 "gunzip > /tmp/Hello.apk && sudo mkdir -p /opt/trading-server/private_apk && sudo mv /tmp/Hello.apk /opt/trading-server/private_apk/Hello.apk && sudo chmod 644 /opt/trading-server/private_apk/Hello.apk && printf '{"versionCode":%s,"versionName":"1.0","apkUrl":"https://bot.%s%s/v1/app/update-apk"}
' '$VCODE' '$D' '$T' | sudo tee /var/www/${D}${T}/version.json >/dev/null"
git add -A
git commit -m "release: publish private in-app update v1.0 (code $VCODE)" || true
git push origin main || true
echo "PUBLISHED_PRIVATE_IN_APP_UPDATE: v1.0 (code $VCODE) -> In-App Only (Browser Blocked 403)"
