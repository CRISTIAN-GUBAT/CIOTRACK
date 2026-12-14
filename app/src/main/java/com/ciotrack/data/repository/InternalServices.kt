package com.ciotrack.data.repository

import android.util.Log
import com.ciotrack.data.models.FeeCalculationResult
import com.ciotrack.data.models.FeeSetup
import com.ciotrack.data.models.FeeTier
import com.ciotrack.data.models.Transaction
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.models.User
import com.ciotrack.data.models.UserProfile
import com.ciotrack.ocr.OCRResult
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ============================================================
// USER PROFILE SERVICE
// ============================================================

internal class UserProfileService(private val support: RepositorySupport) {
    private val client get() = support.client
    private val TAG = RepoConfig.TAG

    suspend fun getCurrentUser(): User? = try {
        val session = client.auth.currentSessionOrNull()
        val userData = session?.user ?: return null
        val role = getUserRoleFromDatabase(userData.id)
        val profile = getUserProfileFromDatabase(userData.id)
        User(
            id = userData.id,
            username = profile?.username ?: (userData.email?.substringBefore("@") ?: ""),
            fullName = profile?.fullName ?: (userData.userMetadata?.get("full_name") as? String) ?: "",
            storeName = profile?.storeName ?: (userData.userMetadata?.get("store_name") as? String) ?: "",
            email = userData.email ?: "", role = role ?: "store_owner",
            createdAt = profile?.createdAt ?: "", lastLogin = ""
        )
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }

    suspend fun getCurrentUserRole(): String? = getCurrentUser()?.role

    suspend fun getUserRoleFromDatabase(userId: String): String? = try {
        client.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>()
            .firstOrNull()?.get("role")
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }

    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? = try {
        val d = client.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>().firstOrNull()
        d?.let {
            UserProfile(
                id = it["id"] ?: "",
                username = it["username"] ?: (it["email"]?.substringBefore("@") ?: ""),
                fullName = it["full_name"] ?: "", storeName = it["store_name"] ?: "",
                email = it["email"] ?: "", role = it["role"] ?: "store_owner",
                createdAt = it["created_at"] ?: "", updatedAt = it["updated_at"] ?: ""
            )
        }
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }

    suspend fun getUserProfile(userId: String): UserProfile? = getUserProfileFromDatabase(userId)

    suspend fun isEmailTaken(email: String): Boolean =
        client.postgrest.rpc("check_email_taken",
            buildJsonObject { put("p_email", email) }).decodeAs<Boolean>()

    suspend fun isUsernameTaken(username: String): Boolean =
        client.postgrest.rpc("check_username_taken",
            buildJsonObject { put("p_username", username) }).decodeAs<Boolean>()

    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> = try {
        client.from("profiles")
            .update(mapOf("full_name" to newName, "store_name" to newName)) { filter { eq("id", userId) } }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateProfileName", e, "update profile") }
    catch (e: IOException) { support.handleError("updateProfileName", e, "update profile") }
}

// ============================================================
// TRANSACTION SERVICE
// ============================================================

internal class TransactionService(private val support: RepositorySupport) {
    private val client get() = support.client
    private val http get() = support.http

    suspend fun fetchTransactionsForAccount(token: String, accountId: String): List<Transaction> {
        val url = "${RepoConfig.SUPABASE_URL}/rest/v1/transactions?account_id=eq.$accountId"
        val response = http.get(url) {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", RepoConfig.SUPABASE_KEY)
            }
        }
        if (response.status.value !in 200..299) {
            throw DataRepositoryException("Failed to fetch transactions: ${response.bodyAsText()}")
        }
        val jsonArray = JSONArray(response.bodyAsText())
        return (0 until jsonArray.length()).map { i -> RepoJsonHelpers.parseTransaction(jsonArray.getJSONObject(i)) }
    }

    suspend fun fetchAllTransactionsForAccounts(token: String, accountIds: List<String>): List<TransactionResponse> {
        val response = http.get("${RepoConfig.SUPABASE_URL}/rest/v1/transactions?order=created_at.desc") {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", RepoConfig.SUPABASE_KEY)
            }
        }
        val jsonArray = JSONArray(response.bodyAsText())
        val out = mutableListOf<TransactionResponse>()
        for (i in 0 until jsonArray.length()) {
            val item = jsonArray.getJSONObject(i)
            val accountId = item.optString("account_id", "")
            if (accountIds.contains(accountId)) {
                out.add(TransactionResponse(
                    id = item.optString("id", ""),
                    account_id = accountId,
                    reference_number = item.optString("reference_number", ""),
                    customer_name = item.optString("customer_name", "").takeIf { it.isNotEmpty() },
                    customer_phone = item.optString("customer_phone", "").takeIf { it.isNotEmpty() },
                    amount = item.optDouble("amount", 0.0),
                    service_fee = item.optDouble("service_fee", 0.0),
                    transaction_type = item.optString("transaction_type", ""),
                    date_time = item.optString("date_time", ""),
                    is_delivered = item.optBoolean("is_delivered", false),
                    wallet_type = item.optString("wallet_type", ""),
                    receipt_image_url = item.optString("receipt_image_url", "").takeIf { it.isNotEmpty() },
                    printed_at = item.optString("printed_at", "").takeIf { it.isNotEmpty() },
                    status = item.optString("status", "completed"),
                    created_at = item.optString("created_at", "")
                ))
            }
        }
        return out
    }

    suspend fun getTransactionsByEWalletAccount(accountId: String): Result<List<Transaction>> {
        return try {
            val (userId, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!support.rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId))
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))
            Result.success(fetchTransactionsForAccount(token, accountId))
        } catch (e: CancellationException) { throw e }
        catch (e: DataRepositoryException) { Result.failure(e) }
        catch (e: RestException) { support.handleError("getTransactionsByEWalletAccount", e, "load transactions") }
        catch (e: JSONException) { support.handleError("getTransactionsByEWalletAccount", e, "load transactions") }
        catch (e: IOException) { support.handleError("getTransactionsByEWalletAccount", e, "load transactions") }
    }

    suspend fun getTransactions(
        startDate: String? = null, endDate: String? = null,
        walletType: String? = null, searchQuery: String? = null
    ): Result<List<TransactionResponse>> {
        return try {
            val (userId, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val accountIds = client.from("e_wallet_accounts")
                .select { filter { eq("user_id", userId) } }
                .decodeList<Map<String, String>>().map { it["id"] ?: "" }
            if (accountIds.isEmpty()) return Result.success(emptyList())

            var txs: List<TransactionResponse> = fetchAllTransactionsForAccounts(token, accountIds)
            if (walletType != null) txs = txs.filter { it.wallet_type == walletType }
            if (startDate != null) txs = txs.filter { it.date_time >= startDate }
            if (endDate != null) txs = txs.filter { it.date_time <= endDate }
            if (!searchQuery.isNullOrEmpty()) {
                val q = searchQuery.lowercase()
                txs = txs.filter {
                    it.reference_number.lowercase().contains(q) ||
                            (it.customer_name?.lowercase()?.contains(q) ?: false) ||
                            it.wallet_type.lowercase().contains(q)
                }
            }
            Result.success(txs)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("getTransactions", e, "load transactions") }
        catch (e: JSONException) { support.handleError("getTransactions", e, "load transactions") }
        catch (e: IOException) { support.handleError("getTransactions", e, "load transactions") }
    }

    suspend fun checkDuplicateReference(referenceNumber: String): Boolean = try {
        client.from("transactions")
            .select { filter { eq("reference_number", referenceNumber) } }
            .decodeList<Map<String, String>>().isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: SerializationException) { false }
    catch (e: IOException) { false }

    suspend fun saveTransaction(
        accountId: String, ocrResult: OCRResult, walletType: String,
        receiptImageUrl: String = "", manualFee: Double? = null
    ): Result<Transaction> {
        return try {
            val (userId, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (checkDuplicateReference(ocrResult.referenceNumber))
                return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
            if (!support.rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId))
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))

            val fee = computeFee(ocrResult.amount, manualFee)
            val json = RepoJsonHelpers.buildTransactionJson(
                TransactionJsonInput(
                    accountId = accountId,
                    ocr = ocrResult,
                    walletType = walletType,
                    receiptImageUrl = receiptImageUrl,
                    fee = fee,
                    parsedDate = RepoJsonHelpers.parseOcrDateTimeForSave(ocrResult.dateTime)
                )
            )
            val insert = postTransaction(token, json)
            val body = insert.bodyAsText()

            if (insert.status.value !in 200..299) {
                if (body.contains("duplicate key") || body.contains("reference_number"))
                    return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
                return Result.failure(DataRepositoryException("Failed to insert: $body"))
            }
            val tx = parseInsertedTransaction(body)
                ?: fetchFallbackTransaction(accountId, ocrResult.referenceNumber)
                ?: return Result.failure(DataRepositoryException("Transaction created but not found"))
            Result.success(tx)
        } catch (e: CancellationException) { throw e }
        catch (e: DataRepositoryException) { Result.failure(e) }
        catch (e: RestException) { support.handleError("saveTransaction", e, "save transaction") }
        catch (e: JSONException) { support.handleError("saveTransaction", e, "save transaction") }
        catch (e: IOException) { support.handleError("saveTransaction", e, "save transaction") }
    }

    private suspend fun computeFee(amount: Double, manualFee: Double?): Double {
        return when {
            manualFee != null && manualFee > 0 -> manualFee
            amount <= 0 -> 0.0
            else -> FeeService(support).calculateFee(amount).fee
        }
    }

    private suspend fun postTransaction(token: String, json: String) =
        http.post("${RepoConfig.SUPABASE_URL}/rest/v1/transactions") {
            contentType(ContentType.Application.Json)
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", RepoConfig.SUPABASE_KEY)
                append("Prefer", "return=representation")
            }
            setBody(json)
        }

    private fun parseInsertedTransaction(responseBody: String): Transaction? = try {
        val jsonArray = JSONArray(responseBody)
        if (jsonArray.length() > 0) RepoJsonHelpers.parseTransaction(jsonArray.getJSONObject(0)) else null
    } catch (_: JSONException) { null }

    private suspend fun fetchFallbackTransaction(accountId: String, referenceNumber: String): Transaction? {
        val d = client.from("transactions")
            .select {
                filter { eq("reference_number", referenceNumber) }
                filter { eq("account_id", accountId) }
            }
            .decodeList<Map<String, String>>().firstOrNull() ?: return null
        return Transaction(
            id = d["id"] ?: "", accountId = d["account_id"] ?: "",
            referenceNumber = d["reference_number"] ?: "", customerName = d["customer_name"] ?: "",
            customerPhone = d["customer_phone"] ?: "",
            amount = d["amount"]?.toDoubleOrNull() ?: 0.0,
            serviceFee = d["service_fee"]?.toDoubleOrNull() ?: 0.0,
            transactionType = d["transaction_type"] ?: "", dateTime = d["date_time"] ?: "",
            isDelivered = d["is_delivered"]?.toBoolean() ?: false,
            walletType = d["wallet_type"] ?: "", receiptImageUrl = d["receipt_image_url"] ?: "",
            printedAt = d["printed_at"] ?: "", status = d["status"] ?: "completed"
        )
    }
}

// ============================================================
// TRANSACTION STATUS SERVICE
// ============================================================

internal class TransactionStatusService(private val support: RepositorySupport) {
    private val client get() = support.client

    suspend fun updatePrintedAt(transactionId: String): Result<Boolean> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!transactionBelongsToUser(transactionId, userId))
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())
            client.from("transactions")
                .update(mapOf("printed_at" to now, "status" to "completed")) {
                    filter { eq("id", transactionId) }
                }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("updatePrintedAt", e, "update printed") }
        catch (e: IOException) { support.handleError("updatePrintedAt", e, "update printed") }
    }

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!transactionBelongsToUser(transactionId, userId))
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            client.from("transactions").update(mapOf("status" to status)) {
                filter { eq("id", transactionId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("updateTransactionStatus", e, "update status") }
        catch (e: IOException) { support.handleError("updateTransactionStatus", e, "update status") }
    }

    private suspend fun transactionBelongsToUser(transactionId: String, userId: String): Boolean {
        val txCheck = client.from("transactions")
            .select { filter { eq("id", transactionId) } }
            .decodeList<Map<String, String>>()
        if (txCheck.isEmpty()) return false
        val accountId = txCheck.first()["account_id"] ?: return false
        return support.rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId)
    }
}

// ============================================================
// FEE SERVICE
// ============================================================

internal class FeeService(private val support: RepositorySupport) {
    private val client get() = support.client
    private val http get() = support.http

    suspend fun saveFeeTier(
        minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0
    ): Result<FeeSetup> {
        return try {
            val (userId, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val body = """{"user_id":"$userId","min_amount":$minAmount,"max_amount":$maxAmount,"fee_amount":$feeAmount,"discount_percent":$discountPercent}"""
            val insert = http.post("${RepoConfig.SUPABASE_URL}/rest/v1/fee_setup") {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", RepoConfig.SUPABASE_KEY)
                }
                setBody(body)
            }
            if (insert.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to insert: ${insert.bodyAsText()}"))
            delay(500)
            val url = "${RepoConfig.SUPABASE_URL}/rest/v1/fee_setup?user_id=eq.$userId&min_amount=eq.$minAmount&max_amount=eq.$maxAmount"
            val resp = http.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", RepoConfig.SUPABASE_KEY)
                }
            }
            val arr = JSONArray(resp.bodyAsText())
            if (arr.length() == 0)
                return Result.failure(DataRepositoryException("Fee tier created but not found when fetching"))
            Result.success(RepoJsonHelpers.parseFeeSetup(arr.getJSONObject(0)))
        } catch (e: CancellationException) { throw e }
        catch (e: DataRepositoryException) { Result.failure(e) }
        catch (e: RestException) { support.handleError("saveFeeTier", e, "save fee tier") }
        catch (e: JSONException) { support.handleError("saveFeeTier", e, "save fee tier") }
        catch (e: IOException) { support.handleError("saveFeeTier", e, "save fee tier") }
    }

    suspend fun getFeeTiers(): Result<List<FeeSetup>> {
        return try {
            val (userId, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val resp = http.get("${RepoConfig.SUPABASE_URL}/rest/v1/fee_setup?user_id=eq.$userId") {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", RepoConfig.SUPABASE_KEY)
                }
            }
            val arr = JSONArray(resp.bodyAsText())
            Result.success((0 until arr.length()).map { RepoJsonHelpers.parseFeeSetup(arr.getJSONObject(it)) })
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("getFeeTiers", e, "load fee tiers") }
        catch (e: JSONException) { support.handleError("getFeeTiers", e, "load fee tiers") }
        catch (e: IOException) { support.handleError("getFeeTiers", e, "load fee tiers") }
    }

    suspend fun updateFeeTier(
        tierId: String, minAmount: Double, maxAmount: Double,
        feeAmount: Double, discountPercent: Double = 0.0
    ): Result<Boolean> {
        return try {
            val (_, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val body = """{"min_amount":$minAmount,"max_amount":$maxAmount,"fee_amount":$feeAmount,"discount_percent":$discountPercent}"""
            val response = http.patch("${RepoConfig.SUPABASE_URL}/rest/v1/fee_setup?id=eq.$tierId") {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", RepoConfig.SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
                setBody(body)
            }
            if (response.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to update: ${response.bodyAsText()}"))
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("updateFeeTier", e, "update fee tier") }
        catch (e: IOException) { support.handleError("updateFeeTier", e, "update fee tier") }
    }

    suspend fun deleteFeeTier(tierId: String): Result<Boolean> {
        return try {
            val (_, token) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val response = http.delete("${RepoConfig.SUPABASE_URL}/rest/v1/fee_setup?id=eq.$tierId") {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", RepoConfig.SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
            }
            if (response.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to delete: ${response.bodyAsText()}"))
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("deleteFeeTier", e, "delete fee tier") }
        catch (e: IOException) { support.handleError("deleteFeeTier", e, "delete fee tier") }
    }

    suspend fun calculateFee(amount: Double): FeeCalculationResult {
        return try {
            val tiers = getFeeTiers().getOrNull() ?: emptyList()
            if (tiers.isEmpty()) return FeeCalculationResult(
                fee = 0.0, tier = null, message = "No fee tiers configured",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )
            val tier = tiers.find { amount >= it.minAmount && amount <= it.maxAmount }
                ?: return FeeCalculationResult(
                    fee = 0.0, tier = null, message = "No fee tier for ₱$amount",
                    originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
                )
            val discount = if (tier.discountPercent > 0) tier.feeAmount * tier.discountPercent / 100.0 else 0.0
            FeeCalculationResult(
                fee = tier.feeAmount - discount,
                tier = FeeTier(tier.minAmount, tier.maxAmount, tier.feeAmount, tier.discountPercent),
                message = if (tier.discountPercent > 0)
                    "Fee: ₱${tier.feeAmount - discount} (₱${tier.feeAmount} - ${tier.discountPercent}% discount)"
                else "Fee: ₱${tier.feeAmount - discount}",
                originalFee = tier.feeAmount, discountAmount = discount,
                discountPercent = tier.discountPercent
            )
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { FeeCalculationResult(0.0, null, "Error: ${e.message}", 0.0, 0.0, 0.0) }
        catch (e: IOException) { FeeCalculationResult(0.0, null, "Error: ${RepoConfig.CONNECTION_ERROR}", 0.0, 0.0, 0.0) }
    }

    suspend fun hasFeeTiers(): Boolean = try {
        getFeeTiers().getOrNull()?.isNotEmpty() == true
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: IOException) { false }
}