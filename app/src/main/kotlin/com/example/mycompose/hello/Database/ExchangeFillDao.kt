package com.example.mycompose.hello.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ExchangeFillDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFill(fill: ExchangeFillEntity): Long

    @Query("""
        SELECT * FROM exchange_fills
        WHERE customerId = :customerId
          AND exchange = :exchange
          AND exchangeOrderId = :orderId
        ORDER BY timestamp ASC
    """)
    suspend fun getOrderFills(
        customerId: String,
        exchange: String,
        orderId: String
    ): List<ExchangeFillEntity>
    @Query("SELECT * FROM exchange_fills WHERE customerId = :customerId ORDER BY timestamp ASC")
    suspend fun getAllFills(customerId: String): List<ExchangeFillEntity>
}
