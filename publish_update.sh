# AUTO_BUMP_CODE: always increment versionCode while keeping versionName 1.0
python3 - <<'PYBUMP'
import re, os
gp = "app/build.gradle.kts" if os.path.exists("app/build.gradle.kts") else "app/build.gradle"
t = open(gp, encoding="utf-8").read()
mc = re.search(r'versionCode\s*=?\s*(\d+)', t)
nc = (int(mc.group(1)) + 1) if mc else 5
t = re.sub(r'versionCode\s*=?\s*\d+', f'versionCode = {nc}' if gp.endswith(".kts") else f'versionCode {nc}', t, count=1)
open(gp, "w", encoding="utf-8").write(t)
PYBUMP
#!/usr/bin/env bash
set -e
cd /storage/emulated/0/NITINAndroidIDEProjects/hello
VCODE=$(grep -oE 'versionCode\s*=?\s*[0-9]+' app/build.gradle* | grep -oE '[0-9]+' | head -n1)
VNAME=$(grep -oE 'versionName\s*=?\s*"[^"]+"' app/build.gradle* | cut -d'"' -f2 | head -n1)
echo "Building v$VNAME (code $VCODE)..."
bash ./gradlew assembleDebug --no-daemon --quiet
echo "Uploading compressed APK to VPS..."
gzip -c app/build/outputs/apk/debug/app-debug.apk | ssh -o ServerAliveInterval=15 -o StrictHostKeyChecking=no ubuntu@152.67.9.138 "gunzip > /tmp/ProNitinMakwana.apk && sudo mv /tmp/ProNitinMakwana.apk /var/www/nitinalgo.com/ProNitinMakwana.apk && sudo chmod 644 /var/www/nitinalgo.com/ProNitinMakwana.apk && printf '{\"versionCode\":%s,\"versionName\":\"%s\",\"apkUrl\":\"https://nitinalgo.com/ProNitinMakwana.apk\"}\n' '$VCODE' '$VNAME' | sudo tee /var/www/nitinalgo.com/version.json >/dev/null && sudo sed -i 's|APK download will be available after release publishing.|<a href=\"/ProNitinMakwana.apk\" style=\"display:inline-block;padding:12px 22px;background:#00e676;color:#000;font-weight:bold;border-radius:8px;text-decoration:none;\">⬇️ Download Latest Android App (v$VNAME)</a>|g' /var/www/nitinalgo.com/index.html"
git add -A && git commit -m "release: publish customer update v$VNAME (code $VCODE)" || true
git push origin main
echo "PUBLISHED_LIVE_CUSTOMER_UPDATE: v$VNAME (code $VCODE) -> https://nitinalgo.com/ProNitinMakwana.apk"
