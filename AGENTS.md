# Project Rules for Automatic AI Repair (Kotlin + VPS)
1. Android Kotlin app is in app/src/main/kotlin/com/example/mycompose/hello/.
2. VPS Python backend mirror is in vps_sync/app/ and vps_sync/bearish_bot/.
3. Bot 1 (Bullish) uses 11 AI tools for LONG entries only; Bot 2 (Bearish) uses 100% pure technical strategy for SHORT entries only. Never mix them.
4. Keep real-time 1.0s sync, 12s HTTP timeouts with disconnect(), and zero hardcoded API keys.
