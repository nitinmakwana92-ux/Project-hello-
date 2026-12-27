import sqlite3
import time
import auth


def _db():
    c = sqlite3.connect(auth.DB_PATH, timeout=15)
    c.row_factory = sqlite3.Row
    return c


def _limit(value, default=200, maximum=500):
    try:
        value = int(value)
    except Exception:
        value = default
    return max(1, min(value, maximum))


def overview():
    now = int(time.time())

    with _db() as c:
        total_customers = c.execute(
            "SELECT COUNT(*) FROM customers"
        ).fetchone()[0]

        active_customers = c.execute(
            "SELECT COUNT(*) FROM customers WHERE active=1"
        ).fetchone()[0]

        active_sessions = c.execute("""
            SELECT COUNT(*)
            FROM sessions
            WHERE revoked=0 AND expires_at>?
        """, (now,)).fetchone()[0]

        active_licenses = c.execute("""
            SELECT COUNT(DISTINCT customer_id)
            FROM licenses
            WHERE active=1
              AND customer_id IS NOT NULL
              AND expires_at>?
        """, (now,)).fetchone()[0]

        exchange_accounts = c.execute(
            "SELECT COUNT(*) FROM tenant_exchange_accounts"
        ).fetchone()[0]

        enabled_accounts = c.execute(
            "SELECT COUNT(*) FROM tenant_exchange_accounts WHERE enabled=1"
        ).fetchone()[0]

        spot_orders = c.execute(
            "SELECT COUNT(*) FROM tenant_orders"
        ).fetchone()[0]

        delta_orders = c.execute(
            "SELECT COUNT(*) FROM tenant_delta_orders"
        ).fetchone()[0]

        positions = c.execute(
            "SELECT COUNT(*) FROM tenant_positions WHERE quantity!=0"
        ).fetchone()[0]

    return {
        "status": "ok",
        "generated_at": now,
        "customers": {
            "total": total_customers,
            "active": active_customers,
            "active_licenses": active_licenses,
            "active_sessions": active_sessions,
        },
        "exchange_accounts": {
            "total": exchange_accounts,
            "enabled": enabled_accounts,
        },
        "trading": {
            "spot_orders": spot_orders,
            "delta_orders": delta_orders,
            "positions": positions,
        },
    }


def customers_live(limit=200):
    limit = _limit(limit)
    now = int(time.time())

    with _db() as c:
        rows = c.execute("""
            SELECT
                c.id,
                c.username,
                c.active,
                c.created_at,
                c.updated_at,
                COALESCE((
                    SELECT MAX(l.expires_at)
                    FROM licenses l
                    WHERE l.customer_id=c.id AND l.active=1
                ),0) AS license_expires_at,
                COALESCE((
                    SELECT COUNT(*)
                    FROM sessions s
                    WHERE s.customer_id=c.id
                      AND s.revoked=0
                      AND s.expires_at>?
                ),0) AS active_sessions
            FROM customers c
            ORDER BY c.id DESC
            LIMIT ?
        """, (now, limit)).fetchall()

        result = []

        for r in rows:
            exchanges = [
                {
                    "exchange": x["exchange"],
                    "enabled": bool(x["enabled"]),
                    "updated_at": x["updated_at"],
                }
                for x in c.execute("""
                    SELECT exchange,enabled,updated_at
                    FROM tenant_exchange_accounts
                    WHERE customer_id=?
                    ORDER BY exchange
                """, (r["id"],))
            ]

            result.append({
                "customer_id": r["id"],
                "username": r["username"],
                "active": bool(r["active"]),
                "created_at": r["created_at"],
                "updated_at": r["updated_at"],
                "license_expires_at": r["license_expires_at"],
                "license_active": r["license_expires_at"] > now,
                "active_sessions": r["active_sessions"],
                "exchanges": exchanges,
            })

    return {"status": "ok", "customers": result}


def orders(customer_id=None, limit=200):
    limit = _limit(limit)
    cid = int(customer_id) if customer_id else None
    out = []

    with _db() as c:
        if cid:
            spot = c.execute("""
                SELECT customer_id,intent_id,exchange,symbol,side,
                       quantity,exchange_order_id,state,applied_qty,
                       avg_price,created_at,updated_at
                FROM tenant_orders
                WHERE customer_id=?
                ORDER BY updated_at DESC
                LIMIT ?
            """, (cid, limit)).fetchall()
        else:
            spot = c.execute("""
                SELECT customer_id,intent_id,exchange,symbol,side,
                       quantity,exchange_order_id,state,applied_qty,
                       avg_price,created_at,updated_at
                FROM tenant_orders
                ORDER BY updated_at DESC
                LIMIT ?
            """, (limit,)).fetchall()

        for r in spot:
            out.append({
                "market_type": "spot",
                "customer_id": r["customer_id"],
                "exchange": r["exchange"],
                "intent_id": r["intent_id"],
                "symbol": r["symbol"],
                "side": r["side"],
                "quantity": r["quantity"],
                "filled_quantity": r["applied_qty"],
                "average_price": r["avg_price"],
                "exchange_order_id": r["exchange_order_id"],
                "state": r["state"],
                "created_at": r["created_at"],
                "updated_at": r["updated_at"],
            })

        if cid:
            delta = c.execute("""
                SELECT *
                FROM tenant_delta_orders
                WHERE customer_id=?
                ORDER BY updated_at DESC
                LIMIT ?
            """, (cid, limit)).fetchall()
        else:
            delta = c.execute("""
                SELECT *
                FROM tenant_delta_orders
                ORDER BY updated_at DESC
                LIMIT ?
            """, (limit,)).fetchall()

        for r in delta:
            out.append({
                "market_type": "derivatives",
                "customer_id": r["customer_id"],
                "exchange": "delta",
                "intent_id": r["intent_id"],
                "symbol": r["product_symbol"],
                "side": r["side"],
                "quantity": r["size"],
                "filled_quantity": r["filled_size"],
                "average_price": r["avg_price"],
                "paid_commission": r["paid_commission"],
                "reduce_only": bool(r["reduce_only"]),
                "exchange_order_id": r["exchange_order_id"],
                "state": r["state"],
                "created_at": r["created_at"],
                "updated_at": r["updated_at"],
            })

    out.sort(key=lambda x: int(x.get("updated_at") or 0), reverse=True)
    return {"status": "ok", "orders": out[:limit]}


def positions(customer_id=None, limit=200):
    limit = _limit(limit)
    cid = int(customer_id) if customer_id else None

    with _db() as c:
        if cid:
            rows = c.execute("""
                SELECT customer_id,exchange,symbol,
                       quantity,average_cost,updated_at
                FROM tenant_positions
                WHERE customer_id=?
                ORDER BY updated_at DESC
                LIMIT ?
            """, (cid, limit)).fetchall()
        else:
            rows = c.execute("""
                SELECT customer_id,exchange,symbol,
                       quantity,average_cost,updated_at
                FROM tenant_positions
                ORDER BY updated_at DESC
                LIMIT ?
            """, (limit,)).fetchall()

    return {
        "status": "ok",
        "positions": [dict(x) for x in rows],
    }

def activity(customer_id=None, limit=200):
    limit = _limit(limit)
    cid = int(customer_id) if customer_id else None
    now = int(time.time())
    events = []

    with _db() as c:
        if cid:
            sessions = c.execute("""
                SELECT customer_id,created_at,expires_at,revoked
                FROM sessions
                WHERE customer_id=?
                ORDER BY created_at DESC
                LIMIT ?
            """, (cid, limit)).fetchall()
        else:
            sessions = c.execute("""
                SELECT customer_id,created_at,expires_at,revoked
                FROM sessions
                ORDER BY created_at DESC
                LIMIT ?
            """, (limit,)).fetchall()

        for r in sessions:
            if r["revoked"]:
                state = "revoked"
            elif int(r["expires_at"] or 0) <= now:
                state = "expired"
            else:
                state = "active"

            events.append({
                "type": "session",
                "customer_id": r["customer_id"],
                "state": state,
                "timestamp": r["created_at"],
                "expires_at": r["expires_at"],
            })

        where = " WHERE customer_id=?" if cid else ""

        args = [cid] if cid else []
        args.append(limit)
        for r in c.execute(f"""
            SELECT customer_id,exchange,enabled,updated_at
            FROM tenant_exchange_accounts
            {where}
            ORDER BY updated_at DESC
            LIMIT ?
        """, args):
            events.append({
                "type": "exchange_account",
                "customer_id": r["customer_id"],
                "exchange": r["exchange"],
                "state": "enabled" if r["enabled"] else "disabled",
                "timestamp": r["updated_at"],
            })

        args = [cid] if cid else []
        args.append(limit)
        for r in c.execute(f"""
            SELECT customer_id,exchange,symbol,side,state,
                   intent_id,updated_at
            FROM tenant_orders
            {where}
            ORDER BY updated_at DESC
            LIMIT ?
        """, args):
            events.append({
                "type": "spot_order",
                "customer_id": r["customer_id"],
                "exchange": r["exchange"],
                "symbol": r["symbol"],
                "side": r["side"],
                "state": r["state"],
                "intent_id": r["intent_id"],
                "timestamp": r["updated_at"],
            })

        args = [cid] if cid else []
        args.append(limit)
        for r in c.execute(f"""
            SELECT customer_id,product_symbol,side,state,
                   intent_id,updated_at
            FROM tenant_delta_orders
            {where}
            ORDER BY updated_at DESC
            LIMIT ?
        """, args):
            events.append({
                "type": "delta_order",
                "customer_id": r["customer_id"],
                "exchange": "delta",
                "symbol": r["product_symbol"],
                "side": r["side"],
                "state": r["state"],
                "intent_id": r["intent_id"],
                "timestamp": r["updated_at"],
            })

        args = [cid] if cid else []
        args.append(limit)
        for r in c.execute(f"""
            SELECT customer_id,plan_code,status,
                   amount_paise,created_at,paid_at
            FROM subscription_orders
            {where}
            ORDER BY created_at DESC
            LIMIT ?
        """, args):
            events.append({
                "type": "subscription",
                "customer_id": r["customer_id"],
                "plan_code": r["plan_code"],
                "state": r["status"],
                "amount_paise": r["amount_paise"],
                "timestamp": r["paid_at"] or r["created_at"],
            })

    events.sort(
        key=lambda x: int(x.get("timestamp") or 0),
        reverse=True
    )

    return {
        "status": "ok",
        "activity": events[:limit],
    }

