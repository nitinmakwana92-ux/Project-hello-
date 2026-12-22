"""Standalone, fail-closed bot-fill accounting. Does not place orders.

Only ingest fills after matching exchange order ID to a bot-generated intent.
This module is NOT wired into tenant_bot.py or exchange gateways.
"""
from decimal import Decimal, InvalidOperation
import sqlite3


def amount(value):
    try:
        v = Decimal(str(value))
    except (InvalidOperation, ValueError, TypeError):
        raise ValueError('invalid amount')
    if not v.is_finite():
        raise ValueError('nonfinite amount')
    return v


def init(conn):
    conn.execute('''CREATE TABLE IF NOT EXISTS bot_verified_fills (
        customer_id INTEGER NOT NULL, exchange TEXT NOT NULL,
        symbol TEXT NOT NULL, exchange_fill_id TEXT NOT NULL,
        bot_intent_id TEXT NOT NULL, exchange_order_id TEXT NOT NULL,
        side TEXT NOT NULL CHECK(side IN ('BUY','SELL')),
        qty TEXT NOT NULL, price TEXT NOT NULL, fee_quote TEXT NOT NULL,
        PRIMARY KEY(customer_id,exchange,exchange_fill_id))''')
    conn.execute('''CREATE TABLE IF NOT EXISTS bot_verified_funding (
        customer_id INTEGER NOT NULL, exchange TEXT NOT NULL,
        symbol TEXT NOT NULL, exchange_funding_id TEXT NOT NULL,
        amount_quote TEXT NOT NULL,
        PRIMARY KEY(customer_id,exchange,exchange_funding_id))''')


def record_fill(conn, *, customer_id, exchange, symbol, exchange_fill_id,
                bot_intent_id, exchange_order_id, side, qty, price, fee_quote,
                verified_bot_order_id):
    """Require independent caller verification of order->bot-intent mapping."""
    if not verified_bot_order_id or exchange_order_id != verified_bot_order_id:
        raise PermissionError('exchange order not verified as bot-owned')
    if not all((exchange, symbol, exchange_fill_id, bot_intent_id, exchange_order_id)):
        raise ValueError('missing identity')
    if side not in ('BUY','SELL'):
        raise ValueError('invalid side')
    q,p,f = amount(qty),amount(price),amount(fee_quote)
    if q <= 0 or p <= 0 or f < 0:
        raise ValueError('invalid fill')
    conn.execute('''INSERT INTO bot_verified_fills VALUES (?,?,?,?,?,?,?,?,?,?)''',
        (customer_id,exchange,symbol,exchange_fill_id,bot_intent_id,
         exchange_order_id,side,str(q),str(p),str(f)))


def summary(conn, customer_id, exchange, symbol):
    rows=conn.execute('''SELECT side,qty,price,fee_quote FROM bot_verified_fills
        WHERE customer_id=? AND exchange=? AND symbol=?''',
        (customer_id,exchange,symbol)).fetchall()
    bought=sold=buy_cost=sell_proceeds=fees=Decimal('0')
    for side,q,p,f in rows:
        q,p,f=amount(q),amount(p),amount(f)
        fees+=f
        if side=='BUY':
            bought+=q; buy_cost+=q*p
        else:
            sold+=q; sell_proceeds+=q*p
    if sold>bought:
        raise ValueError('sell fills exceed verified buys: quarantine ledger')
    funding_rows=conn.execute('''SELECT amount_quote FROM bot_verified_funding
        WHERE customer_id=? AND exchange=? AND symbol=?''',
        (customer_id,exchange,symbol)).fetchall()
    funding=sum((amount(r[0]) for r in funding_rows),Decimal('0'))
    avg_cost=buy_cost/bought if bought else Decimal('0')
    realized=sell_proceeds - sold*avg_cost - fees + funding
    return {'owned_qty':bought-sold,'realized_quote_estimate':realized,
            'fees_quote':fees,'funding_quote':funding,'fills':len(rows)}


def max_protective_sell(conn, customer_id, exchange, symbol, exchange_position_qty,
                        *, verified_exchange_position=False):
    if not verified_exchange_position:
        raise PermissionError('exchange position unverified')
    exchange_qty=amount(exchange_position_qty)
    if exchange_qty<0:
        raise ValueError('negative position; short positions need separate model')
    owned=summary(conn,customer_id,exchange,symbol)['owned_qty']
    # Shared/netted exchange positions cannot prove manual-inventory isolation.
    # Without a segregated bot position, refuse to sell any quantity.
    return Decimal('0') if owned>0 else Decimal('0')


def reserve_allows_buy(total_quote, free_quote, order_cost, committed_quote=0):
    total,free,cost,committed=map(amount,(total_quote,free_quote,order_cost,committed_quote))
    if total<=0 or free<0 or free>total or cost<=0 or committed<0:
        return False
    return free-cost-committed >= total/2
