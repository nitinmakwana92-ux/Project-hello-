Targeted stale spot-position reconciliation patch

Files:
- android/app/src/main/kotlin/com/example/mycompose/hello/viewmodel/TradingViewModel.kt
  Builds spot holdings only from exchange-confirmed FILLED/PARTIAL fills and nets SELL quantities against earlier BUY quantities per selected exchange and symbol. Clears stale spot position display on history API failure.
- vps/app/tenant_orders.py
  Preserves the existing all-exchange scoped history patch and maps legacy CLOSED_TP/CLOSED/CLOSED_SL/CLOSED_MANUAL trades to CLOSED, not FILLED.

No order submission, BUY/SELL execution, strategy, or exchange adapter code is intentionally changed.
Android Kotlin build and live exchange behavior still require verification in the user's environment.
