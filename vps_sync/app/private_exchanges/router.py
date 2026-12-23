import importlib

ALLOWED_INDIAN_EXCHANGES = ("coindcx", "delta", "binance", "wazirx", "coinswitch", "mudrex", "zebpay", "giottus", "buyucoin", "unocoin", "bitbns")

def normalize_indian_exchange(name: str) -> str:
    k = str(name or "").strip().lower().replace(" ", "")
    if k in ("deltaindia", "deltadia", "deltaexchange"):
        return "delta"
    if k in ("binanceindia",):
        return "binance"
    if k in ("coinbaseindia",):
        return "coinbase"
    return k

def get_private_exchange(exchange_name: str):
    key = normalize_indian_exchange(exchange_name)
    if key not in ALLOWED_INDIAN_EXCHANGES:
        return None
    return importlib.import_module(f"private_exchanges.{key}.engine")
