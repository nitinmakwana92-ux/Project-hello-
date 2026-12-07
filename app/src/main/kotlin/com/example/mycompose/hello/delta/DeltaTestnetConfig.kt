package com.example.mycompose.hello.delta

// AUDIT FIX: fail-closed Delta testnet switch.
// false = production (default). Evidence run: true + compile + SIRF testnet keys.
// Evidence ke baad false + compile. Production keys testnet pe chalti hi nahi.
object DeltaTestnetConfig {
    const val DELTA_TESTNET: Boolean = false
}
