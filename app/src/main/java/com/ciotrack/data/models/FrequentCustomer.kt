package com.ciotrack.data.models

data class FrequentCustomer(
    val customerName: String,
    val customerPhone: String,
    val walletTypes: List<String>,
    val transactionCount: Int,
    val totalCashIn: Double,
    val totalCashOut: Double,
    val totalServiceFees: Double,
    val lastTransactionDate: String,
    val lastTransactionId: String
)