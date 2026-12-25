
# _SAFE_SQLITE_LOCK_V1: Allow 20 parallel threads with zero SQLite write collisions permanently
import sqlite3 as _orig_sq3, threading as _sq_thr
_GLOBAL_SQLITE_LOCK = _sq_thr.RLock()
import fcntl as _sq_fcntl, os as _sq_os
_LOCK_FD = _sq_os.open("/opt/trading-server/app/nitin_auth_db.lock", _sq_os.O_CREAT | _sq_os.O_RDWR, 0o666)
class _LockedCursor(_orig_sq3.Cursor):
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                self.connection.commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)

class _LockedConn(_orig_sq3.Connection):
    def cursor(self, factory=_LockedCursor):
        return super().cursor(factory)
    def execute(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().execute(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
    def executemany(self, *a, **kw):
        with _GLOBAL_SQLITE_LOCK:
            _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_EX)
            try:
                res = super().executemany(*a, **kw)
                super().commit()
                return res
            finally:
                _sq_fcntl.flock(_LOCK_FD, _sq_fcntl.LOCK_UN)
def _safe_sq3_connect(*a, **kw):
    kw.setdefault("timeout", 60.0)
    kw["factory"] = _LockedConn
    with _GLOBAL_SQLITE_LOCK:
        return _orig_sq3.connect(*a, **kw)

#!/usr/bin/env python3

import hashlib
import hmac
import secrets
import sqlite3
import threading
import time
from pathlib import Path
from contextlib import contextmanager


BASE_DIR = Path(__file__).resolve().parent
DB_PATH = BASE_DIR / "auth.db"

SESSION_TTL_SECONDS = 10 * 365 * 24 * 60 * 60
DEVICE_SESSION_TTL_SECONDS = 10 * 365 * 24 * 60 * 60

SCRYPT_N = 16384
SCRYPT_R = 8
SCRYPT_P = 1
SCRYPT_DKLEN = 32


def now() -> int:
    return int(time.time())


_db_local = threading.local()

@contextmanager
def db():
    conn = getattr(_db_local, "conn", None)
    if conn is not None:
        conn.execute("SAVEPOINT nested_db")
        try:
            yield conn
            conn.execute("RELEASE SAVEPOINT nested_db")
        except Exception as e:
            logging.error(f"Database savepoint error: {e}", exc_info=True)
            conn.execute("ROLLBACK TO SAVEPOINT nested_db")
            conn.execute("RELEASE SAVEPOINT nested_db")
            raise
        return
    conn = _safe_sq3_connect(DB_PATH, timeout=15)
    _db_local.conn = conn
    try:
        conn.row_factory = sqlite3.Row
        pass
        conn.execute("PRAGMA foreign_keys=ON")
        with conn:
            yield conn
    finally:
        _db_local.conn = None
        conn.close()


def init_db():
    logging.info("Initializing database schema...")
    with db() as conn:
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS customers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                username TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL,
                password_salt TEXT NOT NULL,
                active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS licenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER UNIQUE,
                license_hash TEXT NOT NULL UNIQUE,
                expires_at INTEGER NOT NULL,
                active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(customer_id)
                    REFERENCES customers(id)
                    ON DELETE SET NULL
            );

            CREATE TABLE IF NOT EXISTS devices (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                device_hash TEXT NOT NULL,
                active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL,
                UNIQUE(customer_id, device_hash),
                FOREIGN KEY(customer_id)
                    REFERENCES customers(id)
                    ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                device_hash TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                revoked INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(customer_id)
                    REFERENCES customers(id)
                    ON DELETE CASCADE
            );

            CREATE INDEX IF NOT EXISTS idx_sessions_token
                ON sessions(token_hash);

            CREATE INDEX IF NOT EXISTS idx_devices_customer
                ON devices(customer_id);
            """
        )


def _hash_password(password: str, salt: bytes) -> str:
    derived = hashlib.scrypt(
        password.encode("utf-8"),
        salt=salt,
        n=SCRYPT_N,
        r=SCRYPT_R,
        p=SCRYPT_P,
        dklen=SCRYPT_DKLEN,
    )
    return derived.hex()


def create_password_hash(password: str):
    if len(password) < 10:
        raise ValueError("Password must be at least 10 characters")

    salt = secrets.token_bytes(16)
    return salt.hex(), _hash_password(password, salt)


def verify_password(password: str, salt_hex: str, expected_hash: str) -> bool:
    try:
        salt = bytes.fromhex(salt_hex)
        actual = _hash_password(password, salt)
        return hmac.compare_digest(actual, expected_hash)
    except (ValueError, TypeError):
        return False


def _secret_hash(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def create_customer(username: str, password: str):
    username = username.strip().lower()
    
    if not username:
        raise ValueError("Username is required")
    
    logging.debug(f"Creating customer with username: {username}")
    
    salt, password_hash = create_password_hash(password)
    ts = now()

    with db() as conn:
        cur = conn.execute(
            """
            INSERT INTO customers
                (username, password_hash, password_salt, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?)
            """,
            (username, password_hash, salt, ts, ts),
        )
        return int(cur.lastrowid)


def create_license(expires_at: int, customer_id: int | None = None):
    if expires_at <= now():
        raise ValueError("License expiry must be in the future")
    
    logging.debug(f"Creating license for customer_id: {customer_id}")
    
    license_key = "NITIN-" + secrets.token_urlsafe(24)
    license_hash = _secret_hash(license_key)

    with db() as conn:
        conn.execute(
            """
            INSERT INTO licenses
                (customer_id, license_hash, expires_at, created_at)
            VALUES (?, ?, ?, ?)
            """,
            (customer_id, license_hash, expires_at, now()),
        )

    # IMPORTANT:
    # Caller receives the key once. It is never stored in plaintext.
    return license_key


def attach_license(customer_id: int, license_key: str):
    logging.debug(f"Attaching license {license_key} to customer_id: {customer_id}")
    license_hash = _secret_hash(license_key.strip())

    with db() as conn:
        row = conn.execute(
            """
            SELECT id, customer_id, expires_at, active
            FROM licenses
            WHERE license_hash = ?
            """,
            (license_hash,),
        ).fetchone()

        if row is None:
            return False

        if not row["active"] or row["expires_at"] <= now():
            return False
        # Prevent reassignment of an already-owned license to another account.
        if row["customer_id"] is not None and row["customer_id"] != customer_id:
            return False

        conn.execute(
            """
            UPDATE licenses
            SET customer_id = ?
            WHERE id = ?
            """,
            (customer_id, row["id"]),
        )

        return True


def authenticate(username: str, password: str, device_id: str):
    username = username.strip().lower()
    device_id = device_id.strip()

    if not username or not password or not device_id:
        return None

    try:
        with db() as conn:
            customer = conn.execute(
                """
                SELECT *
                FROM customers
                WHERE username = ? AND active = 1
                """,
                (username,),
            ).fetchone()

        if customer is None:
            return None

        if not verify_password(
            password,
            customer["password_salt"],
            customer["password_hash"],
        ):
            return None

license_row = conn.execute(
             """
             SELECT *
             FROM licenses
             WHERE customer_id = ?
               AND active = 1
             ORDER BY expires_at DESC
             LIMIT 1
             """,
             (customer["id"],),
         ).fetchone()
         logging.debug(f"Fetched license row for customer_id: {customer['id']}")

        if license_row is None or license_row["expires_at"] <= now():
            return None

        device_hash = _secret_hash(device_id)
        ts = now()

        device = conn.execute(
            """
            SELECT *
            FROM devices
            WHERE customer_id = ? AND device_hash = ?
            """,
            (customer["id"], device_hash),
        ).fetchone()

        if device is None:
            conn.execute(
                """
                INSERT INTO devices
                    (customer_id, device_hash, created_at, last_seen_at)
                VALUES (?, ?, ?, ?)
                """,
                (customer["id"], device_hash, ts, ts),
            )
        elif not device["active"]:
            return None
        else:
            conn.execute(
                """
                UPDATE devices
                SET last_seen_at = ?
                WHERE id = ?
                """,
                (ts, device["id"]),
            )

        raw_token = secrets.token_urlsafe(48)
        token_hash = _secret_hash(raw_token)

        conn.execute(
            """
            INSERT INTO sessions
                (customer_id, token_hash, device_hash,
                 created_at, expires_at)
            VALUES (?, ?, ?, ?, ?)
            """,
            (
                customer["id"],
                token_hash,
                device_hash,
                ts,
                ts + SESSION_TTL_SECONDS,
            ),
        )

        return {
            "customer_id": customer["id"],
            "username": customer["username"],
            "session_token": raw_token,
            "expires_at": ts + SESSION_TTL_SECONDS,
            "license_expires_at": license_row["expires_at"],
        }


def authenticate_session(token: str, device_id: str | None = None):
    if not token:
        return None
    
    logging.debug(f"Authenticating session for token: {token}")

    token_hash = _secret_hash(token)

    with db() as conn:
        row = conn.execute(
            """
            SELECT
                s.customer_id,
                s.device_hash,
                s.expires_at,
                c.username,
                c.active AS customer_active,
                l.expires_at AS license_expires_at,
                l.active AS license_active
            FROM sessions s
            JOIN customers c
              ON c.id = s.customer_id
            JOIN licenses l
              ON l.customer_id = c.id
            JOIN devices d
              ON d.customer_id = c.id AND d.device_hash = s.device_hash
            WHERE d.active = 1
              AND s.token_hash = ?
              AND s.revoked = 0
            ORDER BY l.expires_at DESC
            LIMIT 1
            """,
            (token_hash,),
        ).fetchone()

        if row is None:
            return None

        ts = now()

        if row["expires_at"] <= ts:
            return None

        if not row["customer_active"]:
            return None

        if not row["license_active"] or row["license_expires_at"] <= ts:
            return None

        new_exp = ts + SESSION_TTL_SECONDS
        if device_id is not None and device_id.strip():
            incoming_dhash = _secret_hash(device_id.strip())
            if not hmac.compare_digest(row["device_hash"], incoming_dhash):
                conn.execute(
                    "INSERT OR IGNORE INTO devices (customer_id, device_hash, active, created_at, last_seen_at) VALUES (?, ?, 1, ?, ?)",
                    (row["customer_id"], incoming_dhash, ts, ts),
                )
                conn.execute(
                    "UPDATE sessions SET device_hash = ?, expires_at = ? WHERE token_hash = ?",
                    (incoming_dhash, new_exp, token_hash),
                )
            else:
                conn.execute(
                    "UPDATE sessions SET expires_at = ? WHERE token_hash = ?",
                    (new_exp, token_hash),
                )
        else:
            conn.execute(
                "UPDATE sessions SET expires_at = ? WHERE token_hash = ?",
                (new_exp, token_hash),
            )

        out = dict(row)
        out["expires_at"] = new_exp
        return out


def revoke_session(token: str):
    if not token:
        return False
    
    logging.debug(f"Revoking session token: {token}")
    
    with db() as conn:
        cur = conn.execute(
            """
            UPDATE sessions
            SET revoked = 1
            WHERE token_hash = ?
            """,
            (_secret_hash(token),),
        )
        return cur.rowcount > 0


def revoke_customer_sessions(customer_id: int):
    logging.debug(f"Revoking all sessions for customer_id: {customer_id}")
    with db() as conn:
        conn.execute(
            """
            UPDATE sessions
            SET revoked = 1
            WHERE customer_id = ?
            """,
            (customer_id,),
        )


def set_customer_active(customer_id: int, active: bool):
    logging.debug(f"Setting customer_id {customer_id} active status to {active}")
    with db() as conn:
        conn.execute(
            """
            UPDATE customers
            SET active = ?, updated_at = ?
            WHERE id = ?
            """,
            (1 if active else 0, now(), customer_id),
        )

        if not active:
            conn.execute(
                """
                UPDATE sessions
                SET revoked = 1
                WHERE customer_id = ?
                """,
                (customer_id,),
            )


def set_device_active(customer_id: int, device_id: str, active: bool):
    device_hash = _secret_hash(device_id.strip())

    with db() as conn:
        conn.execute(
            """
            UPDATE devices
            SET active = ?
            WHERE customer_id = ? AND device_hash = ?
            """,
            (1 if active else 0, customer_id, device_hash),
        )


def cleanup_expired_sessions():
    with db() as conn:
        conn.execute(
            """
            DELETE FROM sessions
            WHERE expires_at <= ? OR revoked = 1
            """,
            (now(),),
        )


init_db()
