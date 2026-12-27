from auth import *
import auth

def authenticate_request(headers):
    if not headers:
        return None
    auth_hdr = str(headers.get("Authorization") or headers.get("authorization") or "").strip()
    token = auth_hdr[7:].strip() if auth_hdr.lower().startswith("bearer ") else auth_hdr
    dev_id = str(headers.get("X-Device-Id") or headers.get("X-Device-ID") or headers.get("x-device-id") or "").strip() or None
    if not token:
        return None
    try:
        sess = auth.authenticate_session(token, dev_id)
        if not sess:
            return None
        d = dict(sess) if not isinstance(sess, dict) else sess
        if "id" not in d and "customer_id" in d:
            d["id"] = d["customer_id"]
        return d
    except Exception:
        return None
