package com.ciotrack.data.models

import kotlinx.serialization.Serializable

@Serializable
data class Transaction(
    val id: String = "",
    val accountId: String = "",
    val referenceNumber: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val amount: Double = 0.0,
    val serviceFee: Double = 0.0,
    val transactionType: String = "",
    val dateTime: String = "",
    val isDelivered: Boolean = false,
    val walletType: String = "",
    val receiptImageUrl: String = "",
    val printedAt: String = "",
    val status: String = "completed"

)

@Serializable
data class TransactionResponse(
    val id: String = "",
    val account_id: String,
    val reference_number: String,
    val customer_name: String?,
    val customer_phone: String?,
    val amount: Double,
    val service_fee: Double,
    val transaction_type: String,
    val date_time: String,
    val is_delivered: Boolean,
    val wallet_type: String,
    val receipt_image_url: String?,
    val printed_at: String? = null,
    val status: String = "completed",
    val created_at: String = "",
    val discount_percent: Double = 0.0,
    val original_fee: Double = 0.0



)

@Serializable
data class IncomeSummary(
    val dailyIncome: Double = 0.0,
    val weeklyIncome: Double = 0.0,
    val monthlyIncome: Double = 0.0,
    val yearlyIncome: Double = 0.0,
    val totalTransactions: Int = 0,
    val cashInCount: Int = 0,
    val cashOutCount: Int = 0,
    val totalAmount: Double = 0.0,
    val cashInAmount: Double = 0.0,
    val cashOutAmount: Double = 0.0,
    val serviceFeesTotal: Double = 0.0
)