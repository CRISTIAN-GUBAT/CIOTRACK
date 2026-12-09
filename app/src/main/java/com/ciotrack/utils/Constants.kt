package com.ciotrack.utils

object Constants {
    const val WALLET_GCASH = "GCash"
    const val WALLET_MAYA = "Maya"
    const val WALLET_GRABPAY = "GrabPay"
    const val WALLET_SHOPEEPAY = "ShopeePay"
    const val WALLET_COINS_PH = "Coins.ph"

    val WALLET_TYPES = listOf(
        WALLET_GCASH,
        WALLET_MAYA,
        WALLET_GRABPAY,
        WALLET_SHOPEEPAY,
        WALLET_COINS_PH
    )

    const val TRANSACTION_CASH_IN = "cash-in"
    const val TRANSACTION_CASH_OUT = "cash-out"

    const val DATE_FORMAT = "yyyy-MM-dd HH:mm:ss"
    const val DATE_FORMAT_DISPLAY = "MMM dd, yyyy hh:mm a"

    const val TABLE_USERS = "users"
    const val TABLE_E_WALLET_ACCOUNTS = "e_wallet_accounts"
    const val TABLE_TRANSACTIONS = "transactions"
}