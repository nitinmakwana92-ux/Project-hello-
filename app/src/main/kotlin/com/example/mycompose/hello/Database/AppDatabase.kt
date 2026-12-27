package com.example.mycompose.hello.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [TradeEntity::class, OrderIntentEntity::class, ExchangeFillEntity::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tradeDao(): TradeDao
    abstract fun orderIntentDao(): OrderIntentDao
    abstract fun exchangeFillDao(): ExchangeFillDao
    
    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `order_intents` (
                        `clientOrderId` TEXT NOT NULL PRIMARY KEY,
                        `customerId` TEXT NOT NULL,
                        `exchange` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `quantity` REAL NOT NULL,
                        `state` TEXT NOT NULL,
                        `exchangeOrderId` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )"""
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `exchange_fills` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `customerId` TEXT NOT NULL,
                        `exchange` TEXT NOT NULL,
                        `exchangeOrderId` TEXT NOT NULL,
                        `fillId` TEXT NOT NULL,
                        `symbol` TEXT NOT NULL,
                        `side` TEXT NOT NULL,
                        `quantity` REAL NOT NULL,
                        `price` REAL NOT NULL,
                        `commission` REAL NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )"""
                )
                db.execSQL(
                    """CREATE UNIQUE INDEX IF NOT EXISTS
                    `index_exchange_fills_customerId_exchange_exchangeOrderId_fillId`
                    ON `exchange_fills`
                    (`customerId`, `exchange`, `exchangeOrderId`, `fillId`)"""
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null
        
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "trading_bot_db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
                INSTANCE = instance
                instance
            }
        }
    }
}