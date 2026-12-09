package com.ciotrack.data.models

import kotlinx.serialization.Serializable

@Serializable
data class FeeSetup(
    val id: String = "",
    val userId: String = "",
    val minAmount: Double = 0.0,
    val maxAmount: Double = 0.0,
    val feeAmount: Double = 0.0,
    val discountPercent: Double = 0.0,
    val createdAt: String = "",
    val updatedAt: String = ""
)

data class FeeTier(
    val minAmount: Double,
    val maxAmount: Double,
    val fee: Double,
    val discountPercent: Double = 0.0
)

data class FeeCalculationResult(
    val fee: Double,
    val tier: FeeTier? = null,
    val message: String = "",
    val originalFee: Double = 0.0,
    val discountAmount: Double = 0.0,
    val discountPercent: Double = 0.0
)