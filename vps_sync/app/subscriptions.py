"""NITIN ALGO subscription purchases (one-time fixed-term plans, NOT auto-debit).

Only a Razorpay CAPTURED payment, verified again using Razorpay's authenticated
Payment API, can extend a license. No payment secrets are exposed to clients.
Activation is idempotent. Use verified webhooks or signed Checkout verification.

Production readiness also requires HTTPS, owner onboarding, rate limiting,
monitoring, tested callbacks and an Android/engine-side entitlement gate.
"""
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

import auth


class SubscriptionError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


def _hash(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def _timestamp() -> int:
    return int(time.time())


def init_db():
    with auth.db() as conn:
        conn.executescript("""
            CREATE TABLE IF NOT EXISTS subscription_plans (
                code TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                amount_paise INTEGER NOT NULL CHECK(amount_paise >= 100),
                duration_days INTEGER NOT NULL CHECK(duration_days BETWEEN 1 AND 366),
                active INTEGER NOT NULL DEFAULT 1
            );
            CREATE TABLE IF NOT EXISTS subscription_orders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                plan_code TEXT NOT NULL,
                provider_order_id TEXT NOT NULL UNIQUE,
                receipt TEXT NOT NULL UNIQUE,
                amount_paise INTEGER NOT NULL,
                duration_days INTEGER NOT NULL,
                currency TEXT NOT NULL DEFAULT 'INR',
                payment_id TEXT UNIQUE,
                status TEXT NOT NULL DEFAULT 'pending',
                created_at INTEGER NOT NULL,
                paid_at INTEGER,
                license_expires_at INTEGER,
                FOREIGN KEY(customer_id) REFERENCES customers(id)
            );
            CREATE INDEX IF NOT EXISTS idx_sub_orders_customer
                ON subscription_orders(customer_id,created_at);
        """)


def plans() -> list[dict[str, Any]]:
    with auth.db() as conn:
        return [dict(r) for r in conn.execute(
            "SELECT code,title,amount_paise,duration_days FROM subscription_plans "
            "WHERE active=1 ORDER BY duration_days"
        )]


def set_plan(code: str, title: str, amount_paise: int, duration_days: int, active: bool):
    code = code.strip().lower()
    if not re.fullmatch(r"[a-z0-9_-]{2,36}", code):
        raise SubscriptionError(400, "Invalid plan code")
    if not title.strip() or len(title) > 80:
        raise SubscriptionError(400, "Invalid plan title")
    if not (100 <= amount_paise <= 10_000_000) or not (1 <= duration_days <= 366):
        raise SubscriptionError(400, "Invalid price/duration")
    with auth.db() as conn:
        conn.execute("""
            INSERT INTO subscription_plans(code,title,amount_paise,duration_days,active)
            VALUES(?,?,?,?,?) ON CONFLICT(code) DO UPDATE SET
              title=excluded.title,amount_paise=excluded.amount_paise,
              duration_days=excluded.duration_days,active=excluded.active
        """, (code, title.strip(), amount_paise, duration_days, int(active)))


def verify_account(username: str, password: str) -> int:
    # Checkout credential verification works before first license is purchased.
    with auth.db() as conn:
        row = conn.execute(
            "SELECT id,password_salt,password_hash FROM customers "
            "WHERE username=? AND active=1", (username.strip().lower(),)
        ).fetchone()
    if row is None or not auth.verify_password(
            password, row['password_salt'], row['password_hash']):
        raise SubscriptionError(401, "Invalid customer credentials")
    return int(row['id'])


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class Razorpay:
    def __init__(self):
        self.key_id = os.getenv('RAZORPAY_KEY_ID', '').strip()
        self.key_secret = os.getenv('RAZORPAY_KEY_SECRET', '').strip()
        self.webhook_secret = os.getenv('RAZORPAY_WEBHOOK_SECRET', '').strip()
        self.mode = os.getenv('RAZORPAY_MODE', 'test').lower().strip()
        if not all((self.key_id, self.key_secret, self.webhook_secret)):
            raise SubscriptionError(503, 'Payment gateway not configured')
        if self.mode not in ('test', 'live'):
            raise SubscriptionError(503, 'Invalid payment gateway mode')
        if not self.key_id.startswith('rzp_' + self.mode + '_'):
            raise SubscriptionError(503, 'Payment gateway environment mismatch')

    def _api(self, method: str, path: str, payload: dict | None = None) -> dict:
        if not re.fullmatch(r'/[a-z0-9_/-]+', path, flags=re.I):
            raise SubscriptionError(400, 'Invalid provider path')
        data = json.dumps(payload, separators=(',', ':')).encode() if payload is not None else None
        bearer = base64.b64encode((self.key_id + ':' + self.key_secret).encode()).decode()
        req = urllib.request.Request('https://api.razorpay.com/v1' + path,
            data=data, method=method,
            headers={'Authorization':'Basic ' + bearer, 'Content-Type':'application/json'})
        try:
            with urllib.request.build_opener(NoRedirect()).open(req, timeout=12) as response:
                raw = response.read(256 * 1024 + 1)
                if len(raw) > 256 * 1024:
                    raise SubscriptionError(502, 'Oversized gateway response')
                return json.loads(raw)
        except (urllib.error.HTTPError, urllib.error.URLError, ValueError) as exc:
            raise SubscriptionError(502, 'Payment gateway unavailable or rejected request') from exc

    def create_order(self, amount: int, receipt: str) -> dict:
        return self._api('POST','/orders', {
            'amount': amount, 'currency': 'INR', 'receipt': receipt,
            'partial_payment': False,
        })

    def fetch_payment(self, payment_id: str) -> dict:
        if not re.fullmatch(r'pay_[A-Za-z0-9]{5,80}', payment_id):
            raise SubscriptionError(400, 'Invalid payment ID')
        return self._api('GET','/payments/' + payment_id)

    def verify_checkout_signature(self, order_id: str, payment_id: str, signature: str):
        msg = (order_id + '|' + payment_id).encode()
        expected = hmac.new(self.key_secret.encode(), msg, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(expected, signature):
            raise SubscriptionError(401, 'Invalid checkout signature')

    def verify_webhook_signature(self, raw: bytes, signature: str):
        expected = hmac.new(self.webhook_secret.encode(), raw, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(expected, signature):
            raise SubscriptionError(401, 'Invalid webhook signature')


def create_order(username: str, password: str, plan_code: str,
                 provider: Razorpay | None = None) -> dict:
    customer_id = verify_account(username,password)
    provider = provider if provider is not None else Razorpay()
    with auth.db() as conn:
        plan = conn.execute(
            'SELECT * FROM subscription_plans WHERE code=? AND active=1',
            (plan_code.strip().lower(),)
        ).fetchone()
        # Limit unpaid order accumulation. User can try again after 15 minutes.
        pending = conn.execute("""
            SELECT count(*) FROM subscription_orders WHERE customer_id=?
              AND status='pending' AND created_at>?
        """, (customer_id, _timestamp()-900)).fetchone()[0]
    if not plan:
        raise SubscriptionError(404, 'Plan not found')
    if pending >= 3:
        raise SubscriptionError(429, 'Too many pending orders')
    amount = int(plan['amount_paise'])
    duration = int(plan['duration_days'])
    receipt = 'na_' + secrets.token_hex(14)
    gateway_order = provider.create_order(amount, receipt)
    order_id = str(gateway_order.get('id', ''))
    if not order_id.startswith('order_') or int(gateway_order.get('amount', -1)) != amount \
            or gateway_order.get('currency') != 'INR' or gateway_order.get('receipt') != receipt:
        raise SubscriptionError(502, 'Inconsistent gateway order')
    try:
        with auth.db() as conn:
            conn.execute("""
                INSERT INTO subscription_orders
                (customer_id,plan_code,provider_order_id,receipt,amount_paise,
                 duration_days,currency,created_at)
                VALUES(?,?,?,?,?,?,?,?)
            """, (customer_id,plan['code'],order_id,receipt,amount,duration,'INR',_timestamp()))
    except sqlite3.Error as exc:
        raise SubscriptionError(500, 'Unable to store checkout order') from exc
    return {'key_id':provider.key_id, 'order_id':order_id,
            'amount_paise':amount, 'currency':'INR', 'plan_code':plan['code']}


def activate_captured_payment(payment_id: str, provider: Razorpay | None = None,
                              expected_order_id: str | None = None,
                              expected_customer_id: int | None = None) -> dict:
    provider = provider if provider is not None else Razorpay()
    # Mandatory server-to-gateway check. Never trust Checkout/webhook flags alone.
    payment = provider.fetch_payment(payment_id)
    order_id = str(payment.get('order_id',''))
    if payment.get('id') != payment_id or not order_id:
        raise SubscriptionError(409, 'Payment identity mismatch')
    if expected_order_id and order_id != expected_order_id:
        raise SubscriptionError(409, 'Payment does not match checkout order')
    if payment.get('status') != 'captured' or payment.get('captured') is not True:
        raise SubscriptionError(409, 'Payment is not captured')

    with auth.db() as conn:
        conn.execute('BEGIN IMMEDIATE')
        order = conn.execute('SELECT * FROM subscription_orders WHERE provider_order_id=?',
                             (order_id,)).fetchone()
        if order is None:
            raise SubscriptionError(404, 'Unknown merchant order')
        if expected_customer_id is not None and int(order['customer_id']) != expected_customer_id:
            raise SubscriptionError(403, 'Order belongs to another customer')
        if int(payment.get('amount', -1)) != order['amount_paise'] \
                or payment.get('currency') != order['currency']:
            raise SubscriptionError(409, 'Payment amount/currency mismatch')
        if order['status'] == 'paid':
            if order['payment_id'] != payment_id:
                raise SubscriptionError(409, 'Order already settled with another payment')
            return {'status':'already_activated', 'license_expires_at':order['license_expires_at']}
        if order['status'] == 'review':
            return {'status':'manual_review'}
        if order['status'] != 'pending':
            raise SubscriptionError(409, 'Order cannot be activated')
        customer = conn.execute('SELECT active FROM customers WHERE id=?',
                                (order['customer_id'],)).fetchone()
        if not customer or not customer['active']:
            # Capture occurred after account suspension; manual support/refund required.
            conn.execute("UPDATE subscription_orders SET status='review' WHERE id=?",(order['id'],))
            return {'status':'manual_review', 'message':'Customer suspended'}
        prior = conn.execute('SELECT expires_at,active FROM licenses WHERE customer_id=?',
                             (order['customer_id'],)).fetchone()
        if prior is not None and not prior['active']:
            conn.execute("UPDATE subscription_orders SET status='review' WHERE id=?",(order['id'],))
            return {'status':'manual_review', 'message':'License suspended'}
        expires = max(_timestamp(),int(prior['expires_at']) if prior else 0) + \
                  int(order['duration_days'])*86400
        if prior is None:
            license_hash = _hash('NITIN-' + secrets.token_urlsafe(32))
            conn.execute('''INSERT INTO licenses
                (customer_id,license_hash,expires_at,active,created_at)
                VALUES(?,?,?,?,?)''', (order['customer_id'],license_hash,expires,1,_timestamp()))
        else:
            conn.execute('UPDATE licenses SET expires_at=? WHERE customer_id=?',
                         (expires,order['customer_id']))
        conn.execute('''UPDATE subscription_orders
                     SET status='paid',payment_id=?,paid_at=?,license_expires_at=? WHERE id=?''',
                     (payment_id,_timestamp(),expires,order['id']))
        return {'status':'activated', 'license_expires_at':expires}


def verify_checkout(username: str, password: str, order_id: str,
                    payment_id: str, signature: str,
                    provider: Razorpay | None = None) -> dict:
    customer_id = verify_account(username,password)
    provider = provider if provider is not None else Razorpay()
    provider.verify_checkout_signature(order_id,payment_id,signature)
    return activate_captured_payment(payment_id,provider,order_id,customer_id)


def process_webhook(raw: bytes, signature: str,
                    provider: Razorpay | None = None) -> dict:
    provider = provider if provider is not None else Razorpay()
    provider.verify_webhook_signature(raw, signature)
    try:
        evt = json.loads(raw)
        event = evt.get('event')
    except (ValueError, AttributeError) as exc:
        raise SubscriptionError(400, 'Invalid webhook payload') from exc
    if event == 'payment.captured':
        payment_id = evt.get('payload',{}).get('payment',{}).get('entity',{}).get('id')
        if not isinstance(payment_id,str):
            raise SubscriptionError(400,'Missing payment ID')
        return activate_captured_payment(payment_id,provider)
    if event in ('payment.refunded', 'refund.processed', 'dispute.created'):
        # Require manual review rather than risking post-refund trading access.
        payload = evt.get('payload',{})
        entity = payload.get('payment',{}).get('entity',{})
        payment_id = entity.get('id')
        if not payment_id and isinstance(payload.get('refund'),dict):
            payment_id = payload['refund'].get('entity',{}).get('payment_id')
        if not payment_id and isinstance(payload.get('dispute'),dict):
            payment_id = payload['dispute'].get('entity',{}).get('payment_id')
        if not isinstance(payment_id,str):
            return {'status':'ignored'}
        with auth.db() as conn:
            conn.execute('BEGIN IMMEDIATE')
            order = conn.execute("SELECT * FROM subscription_orders WHERE payment_id=? AND status='paid'",
                                 (payment_id,)).fetchone()
            if order:
                conn.execute("UPDATE subscription_orders SET status='review' WHERE id=?",(order['id'],))
                conn.execute('UPDATE licenses SET active=0 WHERE customer_id=?',(order['customer_id'],))
                conn.execute('UPDATE sessions SET revoked=1 WHERE customer_id=?',(order['customer_id'],))
                return {'status':'suspended_for_review'}
    return {'status':'ignored'}


init_db()
