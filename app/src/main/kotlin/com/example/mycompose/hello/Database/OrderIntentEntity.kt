package com.example.mycompose.hello.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "order_intents")
data class OrderIntentEntity(
    @PrimaryKey val clientOrderId: String,
    val customerId: String,
    val exchange: String,
    val symbol: String,
    val side: String,
    val quantity: Double,
    val state: String,
    val exchangeOrderId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
