"""Read-only adapter-readiness and order-state normalizer for WazirX / Giottus.

Never sends an order, never uses exchange credentials, never changes databases.
The status mapper is for interpreting EXCHANGE-REPORTED existing records only;
it does not prove exchange authenticity and does not mean a live trade adapter exists.
"""
from __future__ import annotations

import argparse
import json
import sqlite3
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any

SUPPORTED = ('wazirx', 'giottus')
DEFAULT_DATABASE = Path('/opt/trading-server/app/auth.db')


def _nonnegative(value: Any) -> Decimal | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        result = Decimal(str(value))
    except (InvalidOperation, ValueError):
        return None
    return result if result.is_finite() and result >= 0 else None


def normalize_existing_order(exchange: str, order: dict[str, Any]) -> dict[str, Any]:
    """Normalize an ALREADY retrieved exchange order; fail closed on uncertainty.

    Returns REVIEW whenever necessary fields conflict, status is unknown, or
    the exchange describes an accepted order without verified execution.
    """
    exchange = str(exchange).lower().strip()
    if exchange not in SUPPORTED or not isinstance(order, dict):
        raise ValueError('Unsupported exchange or order record')
    raw_status = str(order.get('status', '')).strip().upper()
    orig = _nonnegative(order.get('origQty'))
    filled = _nonnegative(order.get('executedQty'))
    known = {
        'wazirx': {
            'IDLE': 'PENDING', 'WAIT': 'PENDING', 'INIT': 'PENDING',
            'DONE': 'FILLED', 'CANCEL': 'CANCELED', 'REJECT': 'REJECTED',
            'EXPIRE': 'REJECTED',
        },
        'giottus': {
            'NEW': 'PENDING', 'PARTIALLY_FILLED': 'PARTIAL',
            'FILLED': 'FILLED', 'CANCELED': 'CANCELED',
            'CANCELLED': 'CANCELED', 'REJECTED': 'REJECTED',
            'EXPIRED': 'REJECTED',
        },
    }
    state = known[exchange].get(raw_status, 'REVIEW')
    if orig is None or filled is None or orig <= 0 or filled > orig:
        state = 'REVIEW'
    elif state == 'FILLED' and (filled <= 0 or filled < orig):
        state = 'REVIEW'
    elif state == 'PENDING' and filled > 0:
        state = 'PARTIAL'
    elif state == 'PARTIAL' and filled <= 0:
        state = 'REVIEW'
    # A cancellation with previously reported fills must not lose fill evidence.
    elif state == 'CANCELED' and filled > 0:
        state = 'PARTIAL_CLOSED'
    # An explicit exchange order ID is not proof of a fill.
    order_id = order.get('orderId', order.get('id'))
    return {
        'exchange': exchange,
        'state': state,
        'exchange_order_id_present': order_id is not None and str(order_id).strip() != '',
        'reported_filled_qty': str(filled) if filled is not None else None,
        'reported_order_qty': str(orig) if orig is not None else None,
        'independent_trade_history_confirmed': False,
    }


def database_readiness(path: Path = DEFAULT_DATABASE) -> dict[str, Any]:
    result = {'database_present': path.is_file(), 'exchanges': {}}
    for exchange in SUPPORTED:
        result['exchanges'][exchange] = {
            'public_market_data_adapter': True,
            'production_order_adapter': False,
            'live_order_submission_enabled_by_this_file': False,
            'registered_accounts': 0,
            'enabled_accounts': 0,
            'recorded_orders': 0,
        }
    if not path.is_file():
        return result
    uri = path.resolve().as_uri() + '?mode=ro'
    with sqlite3.connect(uri, uri=True, timeout=3) as con:
        con.execute('PRAGMA query_only=ON')
        tables = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if 'tenant_exchange_accounts' in tables:
            rows = con.execute('''
                SELECT LOWER(exchange), COUNT(*),
                       SUM(CASE WHEN enabled=1 THEN 1 ELSE 0 END)
                FROM tenant_exchange_accounts
                WHERE LOWER(exchange) IN ('wazirx','giottus')
                GROUP BY LOWER(exchange)
            ''').fetchall()
            for ex, total, enabled in rows:
                result['exchanges'][ex]['registered_accounts'] = int(total)
                result['exchanges'][ex]['enabled_accounts'] = int(enabled or 0)
        if 'tenant_orders' in tables:
            rows = con.execute('''
                SELECT LOWER(exchange), COUNT(*) FROM tenant_orders
                WHERE LOWER(exchange) IN ('wazirx','giottus')
                GROUP BY LOWER(exchange)
            ''').fetchall()
            for ex, count in rows:
                result['exchanges'][ex]['recorded_orders'] = int(count)
    return result


def main() -> None:
    p = argparse.ArgumentParser(description='WazirX and Giottus read-only order adapter readiness')
    p.add_argument('--database', type=Path, default=DEFAULT_DATABASE)
    p.add_argument('--order-json', type=Path, help='Existing, redacted exchange order JSON to normalize')
    p.add_argument('--exchange', choices=SUPPORTED)
    args = p.parse_args()
    if args.order_json:
        if not args.exchange:
            p.error('--order-json also requires --exchange')
        order = json.loads(args.order_json.read_text())
        print(json.dumps(normalize_existing_order(args.exchange, order), indent=2))
    else:
        print(json.dumps(database_readiness(args.database), indent=2))


if __name__ == '__main__':
    main()
