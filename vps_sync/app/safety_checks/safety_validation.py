import time
import logging

# Logging Setup
logging.basicConfig(level=logging.INFO, format='%(asctime)s - %(levelname)s - %(message)s')
logger = logging.getLogger("TradingBotSafety")

class SafeTradingEngine:
    def __init__(self, api_client):
        self.api = api_client
        self.active_positions = set()  # Tracker for duplicate positions

    def validate_market_data(self, ticker):
        """
        Fix 1: Zero-Spread & Negative Spread Validation
        """
        try:
            order_book = self.api.get_order_book(ticker)
            if not order_book or 'bids' not in order_book or 'asks' not in order_book:
                raise ValueError("Malformed API Response: Missing order book keys.")
            
            if not order_book['bids'] or not order_book['asks']:
                raise ValueError("Empty order book data received.")

            best_bid = float(order_book['bids'][0][0])
            best_ask = float(order_book['asks'][0][0])
            
            spread = best_ask - best_bid
            
            if spread <= 0:
                logger.error(f"Abnormal Spread Detected ({spread}) for {ticker}. Halting trade execution.")
                return False
                
            return True
        except Exception as e:
            logger.error(f"Market Data Validation Failed: {str(e)}")
            return False

    def fetch_all_orders(self):
        """
        Fix 2: Incomplete Pagination Handling
        """
        all_orders = []
        page = 1
        limit = 100
        
        while True:
            try:
                response = self.api.get_orders(page=page, limit=limit)
                if not response or 'orders' not in response:
                    logger.warning("Malformed order response or empty page reached.")
                    break
                    
                orders = response['orders']
                all_orders.extend(orders)
                
                if len(orders) < limit or not response.get('has_more', False):
                    break
                    
                page += 1
                time.sleep(0.1) # Rate-limiting safety
            except Exception as e:
                logger.error(f"Pagination error during order fetch: {str(e)}")
                break
                
        return all_orders

    def execute_order(self, order_type, ticker, quantity, price):
        """
        Fix 4: Duplicate Positions Prevention
        """
        position_key = f"{order_type}_{ticker}_{quantity}_{price:.2f}"
        
        if position_key in self.active_positions:
            logger.warning(f"Duplicate Position Blocked: {position_key} is already processing.")
            return None
            
        if not self.validate_market_data(ticker):
            logger.warning("Order cancelled due to invalid market metrics.")
            return None

        try:
            self.active_positions.add(position_key)
            order_result = self.api.place_order(order_type, ticker, quantity, price)
            
            if order_result and order_result.get('status') == 'success':
                logger.info(f"Order executed successfully: {order_result.get('order_id')}")
                return order_result
            else:
                logger.error("Order placement failed or returned malformed status.")
                self.active_positions.remove(position_key)
                return None
        except Exception as e:
            logger.error(f"Critical execution error: {str(e)}")
            if position_key in self.active_positions:
                self.active_positions.remove(position_key)
            return None

    def reconcile_unresolved_orders(self):
        """
        Fix 5: Unresolved Order States Resolution
        """
        pending_orders = [o for o in self.fetch_all_orders() if o.get('status') == 'PENDING']
        
        for order in pending_orders:
            order_id = order.get('order_id')
            ticker = order.get('ticker')
            
            logger.info(f"Checking status for unresolved order: {order_id}")
            try:
                status_check = self.api.check_order_status(order_id)
                
                if status_check.get('status') == 'FILLED':
                    logger.info(f"Order {order_id} was actually FILLED. Updating local state.")
                elif status_check.get('status') == 'FAILED':
                    logger.warning(f"Order {order_id} FAILED. Re-evaluating triggers for {ticker}.")
                else:
                    if time.time() - order.get('timestamp', time.time()) > 60:
                        logger.warning(f"Timeout reached. Cancelling stuck order: {order_id}")
                        self.api.cancel_order(order_id)
            except Exception as e:
                logger.error(f"Failed to reconcile order {order_id}: {str(e)}")

if __name__ == "__main__":
    print("✅ Logic integrated with safety hooks. Test locally before deploying to your production engine.")
