scp -r ./vps_sync/app/* ubuntu@152.67.9.138:/opt/trading-server/app/
scp -r ./vps_sync/bearish_bot/* ubuntu@152.67.9.138:/opt/trading-server/bearish_bot/
ssh ubuntu@152.67.9.138 "/opt/trading-server/venv/bin/python -m py_compile /opt/trading-server/app/*.py /opt/trading-server/bearish_bot/*.py && sudo systemctl restart trading-server.service nitin-tenant-bot.service nitin-bearish-bot.service"
git add -A; git commit -m "AI auto-repair update"; git push
