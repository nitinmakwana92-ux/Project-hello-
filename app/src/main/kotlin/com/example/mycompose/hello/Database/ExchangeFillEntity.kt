package com.example.mycompose.hello.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "exchange_fills",
    indices = [
        Index(
            value = ["customerId", "exchange", "exchangeOrderId", "fillId"],
            unique = true
        )
    ]
)
data class ExchangeFillEntity(
    @PrimaryKey val id: String,
    val customerId: String,
    val exchange: String,
    val exchangeOrderId: String,
    val fillId: String,
    val symbol: String,
    val side: String,
    val quantity: Double,
    val price: Double,
    val commission: Double,
    val timestamp: Long
)
