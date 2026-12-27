package com.example.mycompose.hello.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface OrderIntentDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertIntent(intent: OrderIntentEntity)

    @Transaction
    suspend fun reserveIntentIfClear(intent: OrderIntentEntity): Boolean {
        require(intent.clientOrderId.isNotBlank())
        require(intent.customerId.isNotBlank())
        require(intent.exchange.isNotBlank())
        require(intent.symbol.isNotBlank())
        require(intent.side == "BUY" || intent.side == "SELL")
        require(intent.quantity > 0.0 && intent.quantity.isFinite())

        val existing = findUnresolvedForMarket(
            intent.customerId,
            intent.exchange,
            intent.symbol
        )
        if (existing != null) return false

        insertIntent(intent)
        return true
    }

    @Query("SELECT * FROM order_intents WHERE state NOT IN ('FILLED','CANCELLED','REJECTED') ORDER BY createdAt ASC")
    suspend fun getUnresolvedIntents(): List<OrderIntentEntity>

    @Query("SELECT * FROM order_intents WHERE clientOrderId = :id LIMIT 1")
    suspend fun findIntent(id: String): OrderIntentEntity?

    @Query("""
        SELECT * FROM order_intents
        WHERE customerId = :customerId
          AND exchange = :exchange
          AND symbol = :symbol
          AND side = :side
          AND state NOT IN ('FILLED','CANCELLED','REJECTED')
        ORDER BY createdAt ASC
        LIMIT 1
    """)
    suspend fun findUnresolvedForSide(
        customerId: String,
        exchange: String,
        symbol: String,
        side: String
    ): OrderIntentEntity?

    @Query("""
        SELECT * FROM order_intents
        WHERE customerId = :customerId
          AND exchange = :exchange
          AND symbol = :symbol
          AND state NOT IN ('FILLED','CANCELLED','REJECTED')
        ORDER BY createdAt ASC
        LIMIT 1
    """)
    suspend fun findUnresolvedForMarket(
        customerId: String,
        exchange: String,
        symbol: String
    ): OrderIntentEntity?

    @Query("""
        UPDATE order_intents
        SET state = :state,
            exchangeOrderId = CASE
                WHEN :orderId != '' THEN :orderId
                ELSE exchangeOrderId
            END,
            updatedAt = :updatedAt
        WHERE clientOrderId = :id
          AND state NOT IN ('FILLED', 'CANCELLED', 'REJECTED')
          AND (
              state != 'ACCOUNTING_REVIEW'
              OR :state = 'ACCOUNTING_REVIEW'
          )
    """)
    suspend fun updateIntent(id: String, state: String, orderId: String, updatedAt: Long): Int
}
