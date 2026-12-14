@file:Suppress("TooManyFunctions", "LargeClass")
package com.ciotrack.data.repository

import android.content.Context
import android.util.Log
import com.ciotrack.data.SupabaseClientManager
import com.ciotrack.data.models.EWalletAccount
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.models.UserProfile
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import org.json.JSONArray

class AdminRepository(private val context: Context) {

    companion object {
        private const val TAG = "AdminRepository"
        private const val SUPABASE_URL = "https://femfvubxipfnbcbzwkzw.supabase.co"
        private const val SUPABASE_KEY = "sb_publishable_8aA-3JiaRoptIDNHkWzErA_itiBYkF_"
    }

    private val supabaseClient: SupabaseClient = SupabaseClientManager.getClient()
    private val httpClient = HttpClient()

    @Suppress("TooGenericExceptionCaught")
    private suspend fun getAccessToken(): String? = try {
        supabaseClient.auth.currentSessionOrNull()?.accessToken
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get access token error: ${e.message}", e); null
    }

    private fun emailToUsername(email: String): String = email.substringBefore("@")

    private fun mapProfileToUser(profile: Map<String, String>): UserProfile = UserProfile(
        id = profile["id"] ?: "",
        username = profile["username"] ?: emailToUsername(profile["email"] ?: ""),
        fullName = profile["full_name"] ?: "",
        storeName = profile["store_name"] ?: "",
        email = profile["email"] ?: "",
        role = profile["role"] ?: "store_owner",
        createdAt = profile["created_at"] ?: "",
        updatedAt = profile["updated_at"] ?: ""
    )

    private fun mapItemToAccount(item: Map<String, String>): EWalletAccount = EWalletAccount(
        id = item["id"] ?: "",
        userId = item["user_id"] ?: "",
        name = item["name"] ?: "",
        accountNumber = item["account_number"] ?: "",
        walletType = item["wallet_type"] ?: "",
        createdAt = item["created_at"] ?: ""
    )

    // ============================================================
    // USERS
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    suspend fun getAllUsers(): Result<List<UserProfile>> = try {
        Log.d(TAG, "getAllUsers: Fetching all users...")
        val response = supabaseClient.from("profiles").select().decodeList<Map<String, String>>()
        Log.d(TAG, "getAllUsers: Found ${response.size} users")
        Result.success(response.map(::mapProfileToUser))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get all users error: ${e.message}", e); Result.failure(e)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun getActiveUsers(): Result<List<UserProfile>> = try {
        Log.d(TAG, "getActiveUsers: Fetching active users...")
        val response = supabaseClient.from("profiles")
            .select { filter { neq("role", "archived") } }
            .decodeList<Map<String, String>>()
        Log.d(TAG, "getActiveUsers: Found ${response.size} active users")
        Result.success(response.map(::mapProfileToUser))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get active users error: ${e.message}", e); Result.failure(e)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun getAllEWalletAccounts(): Result<List<EWalletAccount>> = try {
        Log.d(TAG, "getAllEWalletAccounts: Fetching all e-wallet accounts...")
        val response = supabaseClient.from("e_wallet_accounts").select().decodeList<Map<String, String>>()
        Result.success(response.map(::mapItemToAccount))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get all e-wallet accounts error: ${e.message}", e); Result.failure(e)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun getEWalletAccountsForUser(userId: String): Result<List<EWalletAccount>> = try {
        Log.d(TAG, "getEWalletAccountsForUser: Fetching accounts for user: $userId")
        val response = supabaseClient.from("e_wallet_accounts")
            .select { filter { eq("user_id", userId) } }
            .decodeList<Map<String, String>>()
        Result.success(response.map(::mapItemToAccount))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get e-wallet accounts for user error: ${e.message}", e); Result.failure(e)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun archiveUser(userId: String): Result<Boolean> = try {
        Log.d(TAG, "archiveUser: Archiving user: $userId")
        supabaseClient.from("profiles").update(mapOf("role" to "archived")) {
            filter { eq("id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Archive user error: ${e.message}", e); Result.failure(e)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun unarchiveUser(userId: String): Result<Boolean> = try {
        Log.d(TAG, "unarchiveUser: Unarchiving user: $userId")
        supabaseClient.from("profiles").update(mapOf("role" to "store_owner")) {
            filter { eq("id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Unarchive user error: ${e.message}", e); Result.failure(e)
    }

    // ✅ FIX: explicit return type `Result<Int>` on getUserCount — resolves "Cannot infer type T"
    @Suppress("TooGenericExceptionCaught")
    suspend fun getUserCount(excludeArchived: Boolean = false): Result<Int> = try {
        val query = supabaseClient.from("profiles")
        val response: List<Map<String, String>> = (if (excludeArchived)
            query.select { filter { neq("role", "archived") } }
        else query.select()).decodeList<Map<String, String>>()
        Result.success(response.size)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get user count error: ${e.message}", e); Result.failure(e)
    }

    // ✅ FIX: re-added getRegisteredUsersCount as one-line wrapper — callers unchanged
    suspend fun getRegisteredUsersCount(): Result<Int> = getUserCount(excludeArchived = false)

    // ✅ FIX: re-added getActiveUsersCount as one-line wrapper — callers unchanged
    suspend fun getActiveUsersCount(): Result<Int> = getUserCount(excludeArchived = true)

    // ✅ MERGED: isUserArchived + isUserAdmin → hasRole(userId, role)
    @Suppress("TooGenericExceptionCaught")
    suspend fun hasRole(userId: String, role: String): Result<Boolean> = try {
        val response = supabaseClient.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>()
        Result.success(response.isNotEmpty() && response.first()["role"] == role)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "hasRole error: ${e.message}", e); Result.failure(e)
    }

    // ============================================================
    // TRANSACTIONS
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    suspend fun getAllTransactionsForAdmin(): Result<List<TransactionResponse>> = try {
        Log.d(TAG, "getAllTransactionsForAdmin: Fetching all transactions...")
        val token = getAccessToken()
        if (token == null) {
            Log.e(TAG, "getAllTransactionsForAdmin: No access token")
            return Result.failure(Exception("Not authenticated"))
        }
        val url = "$SUPABASE_URL/rest/v1/transactions?order=created_at.desc"
        val response = httpClient.get(url) {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
            }
        }
        val jsonArray = JSONArray(response.bodyAsText())
        val transactions = mutableListOf<TransactionResponse>()
        for (i in 0 until jsonArray.length()) {
            val item = jsonArray.getJSONObject(i)
            transactions.add(TransactionResponse(
                id = item.optString("id", ""),
                account_id = item.optString("account_id", ""),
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
        Result.success(transactions)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Get all transactions for admin error: ${e.message}", e); Result.failure(e)
    }
}