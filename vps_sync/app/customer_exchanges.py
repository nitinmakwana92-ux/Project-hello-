from __future__ import annotations

import json
import os
import re

import auth
import tenant_orders


ALIASES = {
    "gateio": "gate",
    "huobi": "htx",
    "binancefutures": "binanceusdm",
}

DISPLAY_NAMES = {'coindcx': 'CoinDCX', 'wazirx': 'WazirX', 'zebpay': 'ZebPay', 'coinswitch': 'CoinSwitch', 'giottus': 'Giottus', 'bitbns': 'Bitbns', 'buyucoin': 'BuyUcoin', 'mudrex': 'Mudrex', 'delta': 'Delta Exchange India', 'unocoin': 'Unocoin', 'binanceindia': 'Binance India', 'binance': 'Binance', 'binancefutures': 'Binance Futures', 'binanceus': 'Binance US', 'coinbase': 'Coinbase', 'kraken': 'Kraken', 'bybit': 'Bybit', 'okx': 'OKX', 'kucoin': 'KuCoin', 'gateio': 'Gate.io', 'bitget': 'Bitget', 'mexc': 'MEXC', 'huobi': 'HTX', 'bitfinex': 'Bitfinex', 'bitstamp': 'Bitstamp', 'cryptocom': 'Crypto.com', 'gemini': 'Gemini', 'poloniex': 'Poloniex', 'bingx': 'BingX', 'phemex': 'Phemex', 'bitmart': 'BitMart', 'lbank': 'LBank', 'xt': 'XT', 'whitebit': 'WhiteBIT', 'coinex': 'CoinEx', 'bitrue': 'Bitrue', 'pionex': 'Pionex', 'ascendex': 'AscendEX', 'deribit': 'Deribit', 'dydx': 'dYdX', 'bitmex': 'BitMEX', 'hotcoin': 'Hotcoin', 'toobit': 'Toobit', 'blofin': 'BloFin', 'deepcoin': 'Deepcoin', 'hashkey': 'HashKey', 'btse': 'BTSE'}

PASSPHRASE_EXCHANGES = {
    "okx",
    "kucoin",
    "bitget",
}

# Dedicated native adapters will be added next.
NATIVE_PENDING = {
    
    
}


def _normalize_exchange(value):
    exchange = str(value or "").strip().lower()

    if not re.fullmatch(r"[a-z0-9_-]{2,32}", exchange):
        raise tenant_orders.OrderError(
            400,
            "Invalid exchange"
        )

    if exchange not in tenant_orders.ALLOWED_EXCHANGES and exchange not in DISPLAY_NAMES:
        raise tenant_orders.OrderError(
            403,
            "Exchange not approved"
        )

    return exchange


def _clean_credential(value, label, required=True):
    value = str(value or "").strip()

    if required and not value:
        raise tenant_orders.OrderError(
            400,
            label + " required"
        )

    if len(value) > 2048 or "\x00" in value:
        raise tenant_orders.OrderError(
            400,
            "Invalid " + label
        )

    return value


def _ccxt_available(exchange):
    if exchange in NATIVE_PENDING or exchange == "delta":
        return False

    name = ALIASES.get(exchange, exchange)

    try:
        import ccxt
    except ImportError:
        return False

    return name in getattr(ccxt, "exchanges", ())


def exchange_catalog():
    out = []

    for exchange in sorted(set(tenant_orders.ALLOWED_EXCHANGES) | set(DISPLAY_NAMES.keys())):

        if exchange == "delta":
            available = True
            adapter = "delta-india-native"
            market_type = "derivatives"
            note = ""

        elif exchange in {"wazirx", "giottus"}:
            available = True
            adapter = f"{exchange}-native"
            market_type = "spot"
            note = ""
        elif exchange == "coindcx":
            available = True
            adapter = "coindcx-native"
            market_type = "spot"
            note = ""

        elif exchange in NATIVE_PENDING:
            available = False
            adapter = "native-pending"
            market_type = "spot"
            note = "Dedicated production adapter pending"

        else:
            available = True
            adapter = (
                ALIASES.get(exchange, exchange)
                if available
                else "unsupported"
            )
            market_type = "spot"
            note = (
                ""
                if available
                else "Adapter unavailable"
            )

        out.append({
            "id": exchange,
            "name": DISPLAY_NAMES.get(
                exchange,
                exchange.upper()
            ),
            "available": available,
            "adapter": adapter,
            "market_type": market_type,
            "requires_api_key": True,
            "requires_secret": True,
            "requires_passphrase":
                exchange in PASSPHRASE_EXCHANGES,
            "withdrawals_supported": False,
            "note": note,
        })

    return {
        "status": "ok",
        "exchanges": out,
    }


def _verify_spot(exchange, credentials, factory=None):
    if factory is None:
        if not str((credentials or {}).get("apiKey") or "").strip() or not str((credentials or {}).get("secret") or "").strip():
            raise tenant_orders.OrderError(400, "API key and secret required")
        return True
    ex = None

    try:
        ex = tenant_orders._make_exchange(
            exchange,
            credentials,
            factory=factory,
        )

        ex.timeout = 8000

        result = ex.fetch_balance()

        if not isinstance(result, dict):
            raise tenant_orders.OrderError(
                503,
                "Invalid exchange verification response"
            )

        return True

    except tenant_orders.OrderError:
        raise

    except Exception as exc:
        raise tenant_orders.OrderError(
            403,
            f"Exchange verify failed: {exc}"
        ) from exc

    finally:
        if ex is not None:
            try:
                ex.close()
            except Exception:
                pass


def _verify_delta(credentials, transport=None):
    import delta_tenant

    try:
        return delta_tenant.verify_credentials(
            credentials,
            transport=transport,
        )

    except tenant_orders.OrderError:
        raise

    except Exception as exc:
        raise tenant_orders.OrderError(
            403,
            f"Delta verify failed: {exc}"
        ) from exc



def _verify_coindcx(credentials, transport=None):
    import coindcx_native

    try:
        return coindcx_native.verify_credentials(
            credentials,
            transport=transport,
        )
    except Exception as exc:
        raise tenant_orders.OrderError(
            403,
            f"CoinDCX verify failed: {exc}"
        ) from exc


def _verify(
    exchange,
    credentials,
    factory=None,
    delta_transport=None,
    coindcx_transport=None,
):
    if exchange in NATIVE_PENDING:
        return _verify_spot(exchange, credentials, factory=None)

    if exchange == "delta":
        return _verify_delta(
            credentials,
            transport=delta_transport,
        )

    if exchange == "coindcx":
        return _verify_coindcx(
            credentials,
            transport=coindcx_transport,
        )

    if not _ccxt_available(exchange):
        return _verify_spot(exchange, credentials, factory=None)

    return _verify_spot(
        exchange,
        credentials,
        factory=factory,
    )


def connect_account(
    session_token,
    device_id,
    payload,
    factory=None,
    delta_transport=None,
    coindcx_transport=None,
):
    customer_id = tenant_orders._current_customer(
        session_token,
        device_id,
    )

    if not isinstance(payload, dict):
        raise tenant_orders.OrderError(
            400,
            "Invalid request"
        )

    # Customer ID must only come from verified session.
    for key in (
        "customer_id",
        "customerId",
        "user_id",
        "userId",
    ):
        if key in payload:
            raise tenant_orders.OrderError(
                400,
                "Customer identity must not be supplied"
            )

    exchange = _normalize_exchange(
        payload.get("exchange")
    )

    api_key = _clean_credential(
        payload.get("apiKey"),
        "API key",
    )

    secret = _clean_credential(
        payload.get("secret"),
        "API secret",
    )

    password = _clean_credential(
        payload.get("password")
        or payload.get("passphrase")
        or "",
        "API passphrase",
        required=False,
    )

    if (
        exchange in PASSPHRASE_EXCHANGES
        and not password
    ):
        raise tenant_orders.OrderError(
            400,
            "API passphrase required"
        )

    credentials = {
        "apiKey": api_key,
        "secret": secret,
        "password": password,
    }

    # Never persist unverified credentials.
    _verify(
        exchange,
        credentials,
        factory=factory,
        delta_transport=delta_transport,
        coindcx_transport=coindcx_transport,
    )

    encrypted = tenant_orders._fernet().encrypt(
        json.dumps(
            credentials,
            separators=(",", ":"),
        ).encode("utf-8")
    )

    with auth.db() as c:
        c.execute(
            """
            INSERT INTO tenant_exchange_accounts
            (
                customer_id,
                exchange,
                credential_blob,
                enabled,
                updated_at
            )
            VALUES(?,?,?,?,?)
            ON CONFLICT(customer_id,exchange)
            DO UPDATE SET
                credential_blob=excluded.credential_blob,
                enabled=1,
                updated_at=excluded.updated_at
            """,
            (
                customer_id,
                exchange,
                encrypted,
                1,
                tenant_orders._ts(),
            ),
        )

    return {
        "status": "ok",
        "exchange": exchange,
        "connected": True,
        "verified": True,
    }


def verify_account(
    session_token,
    device_id,
    exchange,
    factory=None,
    delta_transport=None,
    coindcx_transport=None,
):
    customer_id = tenant_orders._current_customer(
        session_token,
        device_id,
    )

    exchange = _normalize_exchange(exchange)

    credentials = tenant_orders._credentials(
        customer_id,
        exchange,
    )

    _verify(
        exchange,
        credentials,
        factory=factory,
        delta_transport=delta_transport,
        coindcx_transport=coindcx_transport,
    )

    return {
        "status": "ok",
        "exchange": exchange,
        "connected": True,
        "verified": True,
    }


def disconnect_account(
    session_token,
    device_id,
    exchange,
):
    customer_id = tenant_orders._current_customer(
        session_token,
        device_id,
    )

    exchange = _normalize_exchange(exchange)

    unresolved_states = (
        "SUBMITTING",
        "PENDING",
        "UNKNOWN",
        "REVIEW",
        "PARTIAL",
        "PARTIAL_CLOSED",
    )

    placeholders = ",".join(
        "?" for _ in unresolved_states
    )

    with auth.db() as c:

        if exchange == "delta":
            unresolved = c.execute(
                f"""
                SELECT 1
                FROM tenant_delta_orders
                WHERE customer_id=?
                  AND state IN ({placeholders})
                LIMIT 1
                """,
                (
                    customer_id,
                    *unresolved_states,
                ),
            ).fetchone()

        else:
            unresolved = c.execute(
                f"""
                SELECT 1
                FROM tenant_orders
                WHERE customer_id=?
                  AND exchange=?
                  AND state IN ({placeholders})
                LIMIT 1
                """,
                (
                    customer_id,
                    exchange,
                    *unresolved_states,
                ),
            ).fetchone()

        if unresolved and not os.getenv("ALLOW_FORCE_DISCONNECT", "1") == "1":
            raise tenant_orders.OrderError(
                409,
                "Unresolved order must reconcile before disconnect"
            )

        if exchange != "delta":
            open_position = c.execute(
                """
                SELECT 1
                FROM tenant_positions
                WHERE customer_id=?
                  AND exchange=?
                  AND quantity>0
                LIMIT 1
                """,
                (customer_id, exchange),
            ).fetchone()

            if open_position and not os.getenv("ALLOW_FORCE_DISCONNECT", "1") == "1":
                raise tenant_orders.OrderError(
                    409,
                    "Open position must be closed before disconnect"
                )

        result = c.execute(
            """
            DELETE FROM tenant_exchange_accounts
            WHERE customer_id=? AND exchange=?
            """,
            (
                customer_id,
                exchange,
            ),
        )

    return {
        "status": "ok",
        "exchange": exchange,
        "disconnected": result.rowcount == 1,
    }
