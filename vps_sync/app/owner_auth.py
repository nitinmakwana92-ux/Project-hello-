"""Separate, read-only owner dashboard authentication.

No customer license dependency.
No trading permissions.
No plaintext passwords or session tokens stored in SQLite.
"""

import hashlib
import hmac
import os
import secrets
import sqlite3
import time
from pathlib import Path

DB_PATH = Path(__file__).resolve().parent / "owner_auth.sqlite3"
SESSION_SECONDS = 60 * 60
PBKDF2_ITERATIONS = 600_000


def _connect():
    conn = sqlite3.connect(str(DB_PATH), timeout=15)
    conn.row_factory = sqlite3.Row
    return conn


def initialize():
    with _connect() as conn:
        conn.executescript("""
            CREATE TABLE IF NOT EXISTS owner_identity (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                password_salt TEXT NOT NULL,
                password_hash TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS owner_sessions (
                token_hash TEXT PRIMARY KEY,
                expires_at INTEGER NOT NULL,
                revoked INTEGER NOT NULL DEFAULT 0
            );

            CREATE INDEX IF NOT EXISTS idx_owner_sessions_expiry
                ON owner_sessions(expires_at);
        """)

    os.chmod(DB_PATH, 0o600)


def _hash_password(password, salt):
    return hashlib.pbkdf2_hmac(
        "sha256",
        password.encode("utf-8"),
        bytes.fromhex(salt),
        PBKDF2_ITERATIONS,
    ).hex()


def set_password(password):
    if not isinstance(password, str) or len(password) < 16:
        raise ValueError("Owner password must contain at least 16 characters")

    initialize()
    salt = secrets.token_hex(16)
    password_hash = _hash_password(password, salt)

    with _connect() as conn:
        conn.execute("""
            INSERT INTO owner_identity
                (id, password_salt, password_hash)
            VALUES (1, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                password_salt = excluded.password_salt,
                password_hash = excluded.password_hash
        """, (salt, password_hash))

        conn.execute("DELETE FROM owner_sessions")


def login(password):
    initialize()

    with _connect() as conn:
        row = conn.execute("""
            SELECT password_salt, password_hash
            FROM owner_identity
            WHERE id = 1
        """).fetchone()

    if row is None or not isinstance(password, str):
        return None

    candidate = _hash_password(password, row["password_salt"])

    if not hmac.compare_digest(candidate, row["password_hash"]):
        return None

    token = secrets.token_urlsafe(48)
    token_hash = hashlib.sha256(token.encode()).hexdigest()
    expires_at = int(time.time()) + SESSION_SECONDS

    with _connect() as conn:
        conn.execute(
            "DELETE FROM owner_sessions WHERE expires_at <= ?",
            (int(time.time()),),
        )
        conn.execute("""
            INSERT INTO owner_sessions (token_hash, expires_at)
            VALUES (?, ?)
        """, (token_hash, expires_at))

    return {
        "session_token": token,
        "expires_at": expires_at,
        "role": "owner_readonly",
    }


def authenticate(token):
    if not isinstance(token, str) or not token:
        return False

    token_hash = hashlib.sha256(token.encode()).hexdigest()

    with _connect() as conn:
        row = conn.execute("""
            SELECT expires_at
            FROM owner_sessions
            WHERE token_hash = ?
              AND revoked = 0
        """, (token_hash,)).fetchone()

    return row is not None and row["expires_at"] > int(time.time())


def logout(token):
    if not isinstance(token, str) or not token:
        return False

    token_hash = hashlib.sha256(token.encode()).hexdigest()

    with _connect() as conn:
        result = conn.execute("""
            UPDATE owner_sessions
            SET revoked = 1
            WHERE token_hash = ?
              AND revoked = 0
        """, (token_hash,))

    return result.rowcount > 0
