"""Giottus: native public market and existing-order audit; no trading."""
from india_native_readonly import main, market_check, parse_tickers, inspect_existing_export

EXCHANGE = "giottus"

if __name__ == "__main__":
    main(EXCHANGE)
