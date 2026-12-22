"""WazirX / Giottus native READ-ONLY market and existing-order inspection.

DOES NOT authenticate, obtain credentials, create/cancel orders, modify DB,
or integrate with the live trading router. A matching exported record is NOT
independent confirmation of an exchange fill.
"""
from __future__ import annotations

import argparse
import json
import math
import urllib.error
import urllib.request
from collections import Counter
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any

from india_exchange_readiness import database_readiness, normalize_existing_order

MARKET_ENDPOINTS = {
    "wazirx": "https://api.wazirx.com/sapi/v1/tickers/24hr",
    "giottus": "https://api.giottus.com/api/v1/public/exchange/ticker",
}


def _positive_number(value: Any) -> bool:
    if isinstance(value, bool) or value is None:
        return False
    try:
        f = float(value)
        return math.isfinite(f) and f > 0
    except (TypeError, ValueError, OverflowError):
        return False


def parse_tickers(exchange: str, payload: Any) -> list[dict[str, str]]:
    """Parse public ticker JSON, discarding rows with invalid prices."""
    if exchange not in MARKET_ENDPOINTS:
        raise ValueError("unsupported exchange")
    if not isinstance(payload, list):
        raise ValueError("ticker response must be an array")
    rows: list[dict[str, str]] = []
    for row in payload:
        if not isinstance(row, dict) or not _positive_number(row.get("lastPrice")):
            continue
        symbol = str(row.get("symbol") or "").strip().upper()
        if exchange == "wazirx":
            base = str(row.get("baseAsset") or "").strip().upper()
            quote = str(row.get("quoteAsset") or "").strip().upper()
            if not (base and quote and symbol):
                continue
        else:
            parts = symbol.split("/")
            if len(parts) != 2 or not all(parts):
                continue
            base, quote = parts
        rows.append({"symbol": symbol, "base": base, "quote": quote,
                     "price": str(row["lastPrice"])})
    return rows


def market_check(exchange: str, timeout: int = 15) -> dict[str, Any]:
    """HTTPS GET only; fixed URL, no credentials or mutable requests."""
    if exchange not in MARKET_ENDPOINTS:
        raise ValueError("unsupported exchange")
    request = urllib.request.Request(
        MARKET_ENDPOINTS[exchange],
        headers={"Accept": "application/json", "User-Agent": "HELLO-ReadOnlyAudit/1.0"},
        method="GET",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            if response.status != 200:
                raise ValueError("non-200 response")
            raw = response.read(4_000_001)
        if len(raw) > 4_000_000:
            raise ValueError("oversized response")
        markets = parse_tickers(exchange, json.loads(raw))
        return {"market_status": "PASS" if markets else "EMPTY", "valid_markets": len(markets),
                "sample_symbols": [r["symbol"] for r in markets[:3]]}
    except urllib.error.HTTPError as e:
        return {"market_status": "HTTP_ERROR", "http_status": e.code}
    except (urllib.error.URLError, ValueError, TimeoutError, OSError) as e:
        return {"market_status": "UNAVAILABLE", "reason": type(e).__name__}


def _number(value: Any) -> Decimal | None:
    try:
        n = Decimal(str(value))
        return n if n.is_finite() and n >= 0 else None
    except (InvalidOperation, ValueError):
        return None


def inspect_existing_export(exchange: str, orders: Any, trades: Any = None) -> dict[str, Any]:
    """Read existing externally supplied JSON; never confirms trade provenance."""
    if exchange not in MARKET_ENDPOINTS:
        raise ValueError("unsupported exchange")
    if not isinstance(orders, list):
        raise ValueError("orders export must be a JSON array")
    if trades is not None and not isinstance(trades, list):
        raise ValueError("trades export must be a JSON array")
    state_counts: Counter[str] = Counter()
    matched = mismatched = 0
    by_id: dict[str, Decimal] = {}
    seen_trade_ids: set[str] = set()
    for trade in trades or []:
        if not isinstance(trade, dict):
            continue
        order_id = str(trade.get("orderId") or "").strip()
        trade_id = str(trade.get("id") or "").strip()
        qty = _number(trade.get("qty"))
        if not order_id or not trade_id or qty is None:
            continue
        unique = order_id + ":" + trade_id
        if unique in seen_trade_ids:
            continue
        seen_trade_ids.add(unique)
        by_id[order_id] = by_id.get(order_id, Decimal(0)) + qty
    for order in orders:
        if not isinstance(order, dict):
            state_counts["REVIEW"] += 1
            continue
        status = normalize_existing_order(exchange, order)
        state_counts[status["state"]] += 1
        order_id = str(order.get("orderId", order.get("id", ""))).strip()
        order_qty = _number(order.get("executedQty"))
        if order_id in by_id:
            if order_qty is not None and by_id[order_id] == order_qty:
                matched += 1
            else:
                mismatched += 1
    return {
        "exchange": exchange, "export_order_count": len(orders),
        "normalized_states": dict(sorted(state_counts.items())),
        "fill_quantity_matching_export_count": matched,
        "fill_quantity_mismatching_export_count": mismatched,
        "exchange_authentication_confirmed": False,
        "exchange_fill_independently_confirmed": False,
    }


def readiness(exchange: str, check_market: bool = False, db: Path | None = None) -> dict[str, Any]:
    if exchange not in MARKET_ENDPOINTS:
        raise ValueError("unsupported exchange")
    state = database_readiness(db) if db else database_readiness()
    account = state["exchanges"][exchange]
    output = {"exchange": exchange, "module": "native_readonly",
              "production_live_order_adapter": False,
              "order_submission": "DISABLED",
              "registered_accounts": account["registered_accounts"],
              "enabled_accounts": account["enabled_accounts"],
              "recorded_orders": account["recorded_orders"]}
    if check_market:
        output.update(market_check(exchange))
    return output


def main(exchange: str | None = None) -> None:
    parser = argparse.ArgumentParser(description="India exchange native read-only verification")
    parser.add_argument("--exchange", choices=tuple(MARKET_ENDPOINTS), default=exchange)
    parser.add_argument("--market", action="store_true", help="Query public market GET endpoint")
    parser.add_argument("--database", type=Path, help="Local SQLite database, read-only")
    parser.add_argument("--orders-json", type=Path, help="Previously exported, redacted order array")
    parser.add_argument("--trades-json", type=Path, help="Previously exported, redacted trade array")
    args = parser.parse_args()
    exchanges = [args.exchange] if args.exchange else list(MARKET_ENDPOINTS)
    for ex in exchanges:
        out = readiness(ex, check_market=args.market, db=args.database)
        if args.orders_json:
            orders = json.loads(args.orders_json.read_text(encoding="utf-8"))
            trades = json.loads(args.trades_json.read_text(encoding="utf-8")) if args.trades_json else None
            out["existing_export_audit"] = inspect_existing_export(ex, orders, trades)
        print(json.dumps(out, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
