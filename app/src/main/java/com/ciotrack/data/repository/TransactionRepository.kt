package com.ciotrack.data.repository

import android.content.Context
import android.util.Log
import com.ciotrack.data.SupabaseClientManager
import com.ciotrack.data.models.*
import com.ciotrack.ocr.OCRResult
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.ktor.client.HttpClient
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

class DataRepositoryException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

// ✅ FIX: bundled input for buildTransactionJson (6 params → 1)
private data class TransactionJsonInput(
    val accountId: String,
    val ocr: OCRResult,
    val walletType: String,
    val receiptImageUrl: String,
    val fee: Double,
    val parsedDate: String?
)

class TransactionRepository(private val context: Context) {

    companion object {
        private const val TAG = "TransactionRepository"
        private const val SUPABASE_URL = "https://femfvubxipfnbcbzwkzw.supabase.co"
        private const val SUPABASE_KEY = "sb_publishable_8aA-3JiaRoptIDNHkWzErA_itiBYkF_"
        private const val INTERNAL_DOMAIN = "@ciotrack.com"
        private const val CONNECTION_ERROR = "check your connection and try again."
    }

    private val supabaseClient: SupabaseClient = SupabaseClientManager.getClient()
    private val httpClient = HttpClient()

    // ============================================================
    // SHARED HELPERS
    // ============================================================

    private fun <T> handleError(tag: String, e: Throwable, op: String = "op"): Result<T> {
        Log.e(TAG, "$tag: ${e.message}", e)
        val msg = e.message.orEmpty()
        val friendly = when {
            e is IOException -> "No internet connection. Please check your network."
            msg.contains("already registered", true) -> "This email is already registered. Please sign in instead."
            msg.contains("rate limit", true) -> "Too many attempts. Please wait and try again."
            msg.contains("invalid email", true) -> "Invalid email format."
            msg.contains("expired", true) -> "OTP expired. Please request a new one."
            msg.contains("invalid", true) -> "Invalid OTP. Please check the code."
            msg.contains("Invalid login", true) -> "Invalid username or password."
            msg.contains("Email not confirmed", true) -> "Please verify your email first."
            msg.contains("duplicate key", true) || msg.contains("duplicate", true) -> "Account number already exists for this wallet"
            msg.contains("foreign key", true) -> "User profile not found. Please re-login."
            msg.contains("permission", true) || msg.contains("policy", true) -> "Permission denied. Please re-login."
            msg.contains("auth", true) || msg.contains("authentication", true) -> "Authentication error. Please re-login."
            msg.startsWith("DUPLICATE_REFERENCE") -> msg
            else -> "Failed to $op: ${e.message ?: "Unknown error"}"
        }
        return Result.failure(DataRepositoryException(friendly, e))
    }

    private suspend fun resolveAccessContext(): Pair<String, String>? = try {
        val session = supabaseClient.auth.currentSessionOrNull()
        val userId = session?.user?.id
        val token = session?.accessToken
        if (userId != null && token != null) userId to token else null
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "context error: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "context error: ${e.message}", e); null }

    private suspend fun rowExists(table: String, vararg eqs: Pair<String, String>): Boolean = try {
        val response = supabaseClient.from(table)
            .select { eqs.forEach { (col, v) -> filter { eq(col, v) } } }
            .decodeList<Map<String, String>>()
        response.isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "rowExists error: ${e.message}", e); false }
    catch (e: SerializationException) { Log.e(TAG, "rowExists error: ${e.message}", e); false }
    catch (e: IOException) { Log.e(TAG, "rowExists error: ${e.message}", e); false }

    // ============================================================
    // AUTHENTICATION
    // ============================================================

    suspend fun signUp(email: String, username: String, password: String, storeName: String): Result<UserInfo> {
        return try {
            if (isUsernameTaken(username)) return Result.failure(DataRepositoryException("USERNAME_TAKEN"))
            val userMetadata: JsonObject = buildJsonObject {
                put("username", username)
                put("full_name", storeName)
                put("store_name", storeName)
            }
            val user = supabaseClient.auth.signUpWith(Email) {
                this.email = email; this.password = password; this.data = userMetadata
            }
            try { supabaseClient.auth.signOut() } catch (_: RestException) {} catch (_: IOException) {}
            if (user == null) Result.failure(DataRepositoryException("Registration failed. Please try again."))
            else Result.success(user)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("signUp", e, "register") }
        catch (e: SerializationException) { handleError("signUp", e, "register") }
        catch (e: IOException) { handleError("signUp", e, "register") }
    }

    suspend fun verifySignupOtp(email: String, otp: String): Result<Boolean> = try {
        supabaseClient.auth.verifyEmailOtp(type = OtpType.Email.SIGNUP, email = email, token = otp)
        try { supabaseClient.auth.signOut() } catch (_: RestException) {} catch (_: IOException) {}
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("verifySignupOtp", e, "verify OTP") }
    catch (e: SerializationException) { handleError("verifySignupOtp", e, "verify OTP") }
    catch (e: IOException) { handleError("verifySignupOtp", e, "verify OTP") }

    suspend fun resendSignupOtp(email: String): Result<Boolean> = try {
        supabaseClient.auth.resendEmail(type = OtpType.Email.SIGNUP, email = email)
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("resendSignupOtp", e, "resend OTP") }
    catch (e: IOException) { handleError("resendSignupOtp", e, "resend OTP") }

    suspend fun signIn(username: String, password: String): Result<User> {
        return try {
            val email = supabaseClient.postgrest.rpc(
                function = "get_email_by_username",
                parameters = buildJsonObject { put("p_username", username) }
            ).decodeAs<String>()
            if (email.isNullOrBlank())
                return Result.failure(DataRepositoryException("Invalid username or password."))
            supabaseClient.auth.signInWith(Email) { this.email = email; this.password = password }
            val userData = supabaseClient.auth.currentSessionOrNull()?.user
                ?: return Result.failure(DataRepositoryException("Session error. Please try again."))
            val role = getUserRoleFromDatabase(userData.id)
            if (role == "archived") {
                supabaseClient.auth.signOut()
                return Result.failure(DataRepositoryException("Your account has been archived. Please contact the administrator."))
            }
            val profile = getUserProfileFromDatabase(userData.id)
            Result.success(User(
                id = userData.id,
                username = profile?.username ?: username,
                fullName = profile?.fullName ?: "",
                storeName = profile?.storeName ?: "",
                email = email, role = role ?: "store_owner",
                createdAt = profile?.createdAt ?: "", lastLogin = ""
            ))
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("signIn", e, "sign in") }
        catch (e: SerializationException) { handleError("signIn", e, "sign in") }
        catch (e: IOException) { handleError("signIn", e, "sign in") }
    }

    suspend fun signOut() {
        try { supabaseClient.auth.signOut() }
        catch (e: CancellationException) { throw e }
        catch (e: RestException) { Log.e(TAG, "Sign out error: ${e.message}", e) }
        catch (e: IOException) { Log.e(TAG, "Sign out error: ${e.message}", e) }
    }

    suspend fun sendPasswordResetOtp(email: String): Result<Boolean> = try {
        supabaseClient.auth.resetPasswordForEmail(email); Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("sendPasswordResetOtp", e, "send reset OTP") }
    catch (e: IOException) { handleError("sendPasswordResetOtp", e, "send reset OTP") }

    suspend fun verifyPasswordResetOtp(email: String, otp: String): Result<Boolean> = try {
        supabaseClient.auth.verifyEmailOtp(type = OtpType.Email.RECOVERY, email = email, token = otp)
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("verifyPasswordResetOtp", e, "verify reset OTP") }
    catch (e: SerializationException) { handleError("verifyPasswordResetOtp", e, "verify reset OTP") }
    catch (e: IOException) { handleError("verifyPasswordResetOtp", e, "verify reset OTP") }

    suspend fun updatePassword(newPassword: String): Result<Boolean> = try {
        supabaseClient.auth.updateUser { password = newPassword }; Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("updatePassword", e, "update password") }
    catch (e: IOException) { handleError("updatePassword", e, "update password") }

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Boolean> {
        return try {
            val user = getCurrentUser() ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (signIn(user.username, currentPassword).isFailure)
                return Result.failure(DataRepositoryException("Current password is incorrect"))
            supabaseClient.auth.updateUser { password = newPassword }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("changePassword", e, "change password") }
        catch (e: IOException) { handleError("changePassword", e, "change password") }
    }

    // ============================================================
    // USER LOOKUP
    // ============================================================

    suspend fun getCurrentUser(): User? = try {
        val session = supabaseClient.auth.currentSessionOrNull()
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
        supabaseClient.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>()
            .firstOrNull()?.get("role")
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }

    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? = try {
        val d = supabaseClient.from("profiles")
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
        supabaseClient.postgrest.rpc("check_email_taken",
            buildJsonObject { put("p_email", email) }).decodeAs<Boolean>()

    suspend fun isUsernameTaken(username: String): Boolean =
        supabaseClient.postgrest.rpc("check_username_taken",
            buildJsonObject { put("p_username", username) }).decodeAs<Boolean>()

    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> = try {
        supabaseClient.from("profiles")
            .update(mapOf("full_name" to newName, "store_name" to newName)) { filter { eq("id", userId) } }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("updateProfileName", e, "update profile") }
    catch (e: IOException) { handleError("updateProfileName", e, "update profile") }

    // ============================================================
    // E-WALLET ACCOUNTS
    // ============================================================

    suspend fun addEWalletAccount(name: String, accountNumber: String, walletType: String): Result<EWalletAccount> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!rowExists("profiles", "id" to userId))
                return Result.failure(DataRepositoryException("User profile not found. Please re-login."))
            supabaseClient.from("e_wallet_accounts").insert(mapOf(
                "user_id" to userId, "name" to name,
                "account_number" to accountNumber, "wallet_type" to walletType
            ))
            val d = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("user_id", userId) }
                    filter { eq("account_number", accountNumber) }
                }
                .decodeList<Map<String, String>>().firstOrNull()
                ?: return Result.failure(DataRepositoryException("Failed to retrieve created account"))
            Result.success(EWalletAccount(
                id = d["id"] ?: "", userId = d["user_id"] ?: "", name = d["name"] ?: "",
                accountNumber = d["account_number"] ?: "", walletType = d["wallet_type"] ?: "",
                createdAt = d["created_at"] ?: ""
            ))
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("addEWalletAccount", e, "add account") }
        catch (e: SerializationException) { handleError("addEWalletAccount", e, "add account") }
        catch (e: IOException) { handleError("addEWalletAccount", e, "add account") }
    }

    suspend fun getEWalletAccounts(): Result<List<EWalletAccount>> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val response = supabaseClient.from("e_wallet_accounts")
                .select { filter { eq("user_id", userId) } }
                .decodeList<Map<String, String>>()
            Result.success(response.map {
                EWalletAccount(
                    id = it["id"] ?: "", userId = it["user_id"] ?: "", name = it["name"] ?: "",
                    accountNumber = it["account_number"] ?: "", walletType = it["wallet_type"] ?: "",
                    createdAt = it["created_at"] ?: ""
                )
            })
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("getEWalletAccounts", e, "load accounts") }
        catch (e: SerializationException) { handleError("getEWalletAccounts", e, "load accounts") }
        catch (e: IOException) { handleError("getEWalletAccounts", e, "load accounts") }
    }

    suspend fun updateEWalletAccount(
        accountId: String, name: String, accountNumber: String, walletType: String
    ): Result<Boolean> = try {
        val (userId, _) = resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        supabaseClient.from("e_wallet_accounts")
            .update(mapOf("name" to name, "account_number" to accountNumber, "wallet_type" to walletType)) {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { handleError("updateEWalletAccount", e, "update account") }
    catch (e: IOException) { handleError("updateEWalletAccount", e, "update account") }

    suspend fun updateEWalletAccountName(accountId: String, name: String): Result<Boolean> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            supabaseClient.from("e_wallet_accounts").update(mapOf("name" to name)) {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("updateEWalletAccountName", e, "update name") }
        catch (e: IOException) { handleError("updateEWalletAccountName", e, "update name") }
    }

    suspend fun deleteEWalletAccount(accountId: String): Result<Boolean> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (checkIfAccountHasTransactions(accountId))
                return Result.failure(DataRepositoryException("Cannot delete account with transaction history"))
            supabaseClient.from("e_wallet_accounts").delete {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("deleteEWalletAccount", e, "delete account") }
        catch (e: IOException) { handleError("deleteEWalletAccount", e, "delete account") }
    }

    suspend fun checkIfAccountHasTransactions(accountId: String): Boolean = try {
        val (userId, token) = resolveAccessContext() ?: return false
        if (!rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId)) return false
        fetchTransactionsForAccount(token, accountId).isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { true }
    catch (e: JSONException) { true }
    catch (e: IOException) { true }

    @Deprecated("Use deleteEWalletAccount instead", ReplaceWith("deleteEWalletAccount(accountId)"))
    suspend fun archiveEWalletAccount(accountId: String): Result<Boolean> = deleteEWalletAccount(accountId)

    // ============================================================
    // TRANSACTIONS
    // ============================================================

    private suspend fun fetchTransactionsForAccount(token: String, accountId: String): List<Transaction> {
        val url = "$SUPABASE_URL/rest/v1/transactions?account_id=eq.$accountId"
        val response = httpClient.get(url) {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
            }
        }
        if (response.status.value !in 200..299) {
            throw DataRepositoryException("Failed to fetch transactions: ${response.bodyAsText()}")
        }
        val jsonArray = JSONArray(response.bodyAsText())
        return (0 until jsonArray.length()).map { i -> parseTransaction(jsonArray.getJSONObject(i)) }
    }

    private fun parseTransaction(item: JSONObject) = Transaction(
        id = item.optString("id", ""),
        accountId = item.optString("account_id", ""),
        referenceNumber = item.optString("reference_number", ""),
        customerName = item.optString("customer_name", ""),
        customerPhone = item.optString("customer_phone", ""),
        amount = item.optDouble("amount", 0.0),
        serviceFee = item.optDouble("service_fee", 0.0),
        transactionType = item.optString("transaction_type", ""),
        dateTime = item.optString("date_time", ""),
        isDelivered = item.optBoolean("is_delivered", false),
        walletType = item.optString("wallet_type", ""),
        receiptImageUrl = item.optString("receipt_image_url", ""),
        printedAt = item.optString("printed_at", ""),
        status = item.optString("status", "completed")
    )

    private suspend fun fetchAllTransactionsForAccounts(
        token: String, accountIds: List<String>
    ): List<TransactionResponse> {
        val response = httpClient.get("$SUPABASE_URL/rest/v1/transactions?order=created_at.desc") {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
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
            val (userId, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId))
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))
            Result.success(fetchTransactionsForAccount(token, accountId))
        } catch (e: CancellationException) { throw e }
        catch (e: DataRepositoryException) { Result.failure(e) }
        catch (e: RestException) { handleError("getTransactionsByEWalletAccount", e, "load transactions") }
        catch (e: JSONException) { handleError("getTransactionsByEWalletAccount", e, "load transactions") }
        catch (e: IOException) { handleError("getTransactionsByEWalletAccount", e, "load transactions") }
    }

    suspend fun getTransactions(
        startDate: String? = null, endDate: String? = null,
        walletType: String? = null, searchQuery: String? = null
    ): Result<List<TransactionResponse>> {
        return try {
            val (userId, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val accountIds = supabaseClient.from("e_wallet_accounts")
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
        catch (e: RestException) { handleError("getTransactions", e, "load transactions") }
        catch (e: JSONException) { handleError("getTransactions", e, "load transactions") }
        catch (e: IOException) { handleError("getTransactions", e, "load transactions") }
    }

    suspend fun checkDuplicateReference(referenceNumber: String): Boolean = try {
        supabaseClient.from("transactions")
            .select { filter { eq("reference_number", referenceNumber) } }
            .decodeList<Map<String, String>>().isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: SerializationException) { false }
    catch (e: IOException) { false }

    private fun parseOcrDateTimeForSave(rawDateTime: String): String? {
        if (rawDateTime.isEmpty()) return null
        val ph = TimeZone.getTimeZone("Asia/Manila")
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val fmts = listOf(
            "MMM dd, yyyy hh:mma", "MMM dd, yyyy hh:mm a", "MMM d, yyyy hh:mma",
            "MMM d, yyyy hh:mm a", "MMM dd, yyyy hh:mm:ss a", "MMM d, yyyy hh:mm:ss a",
            "MMM dd, yyyy HH:mm", "MMM d, yyyy HH:mm", "MM/dd/yyyy hh:mm a",
            "MM/dd/yyyy HH:mm", "dd/MM/yyyy hh:mm a", "dd/MM/yyyy HH:mm",
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (f in fmts) {
            try {
                val p = SimpleDateFormat(f, Locale.US).apply { timeZone = ph }
                val d = p.parse(rawDateTime)
                if (d != null) return utc.format(d)
            } catch (_: java.text.ParseException) { /* try next format */ }
        }
        return null
    }

    // ✅ FIX: saveTransaction — passes TransactionJsonInput (1 arg) instead of 6
    suspend fun saveTransaction(
        accountId: String, ocrResult: OCRResult, walletType: String,
        receiptImageUrl: String = "", manualFee: Double? = null
    ): Result<Transaction> {
        return try {
            val (userId, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (checkDuplicateReference(ocrResult.referenceNumber))
                return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
            if (!rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId))
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))

            val fee = computeFee(ocrResult.amount, manualFee)
            val json = buildTransactionJson(
                TransactionJsonInput(
                    accountId = accountId,
                    ocr = ocrResult,
                    walletType = walletType,
                    receiptImageUrl = receiptImageUrl,
                    fee = fee,
                    parsedDate = parseOcrDateTimeForSave(ocrResult.dateTime)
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
        catch (e: RestException) { handleError("saveTransaction", e, "save transaction") }
        catch (e: JSONException) { handleError("saveTransaction", e, "save transaction") }
        catch (e: IOException) { handleError("saveTransaction", e, "save transaction") }
    }

    private suspend fun computeFee(amount: Double, manualFee: Double?): Double {
        return when {
            manualFee != null && manualFee > 0 -> manualFee
            amount <= 0 -> 0.0
            else -> calculateFee(amount).fee
        }
    }

    // ✅ FIX: 1 parameter (TransactionJsonInput) instead of 6
    private fun buildTransactionJson(input: TransactionJsonInput): String {
        val nowUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        return buildString {
            append("{")
            append("\"account_id\":\"${input.accountId}\",")
            append("\"reference_number\":\"${esc(input.ocr.referenceNumber)}\",")
            append("\"customer_name\":\"${esc(input.ocr.customerName)}\",")
            append("\"customer_phone\":\"${esc(input.ocr.customerPhone)}\",")
            append("\"amount\":${input.ocr.amount},")
            append("\"service_fee\":${input.fee},")
            append("\"transaction_type\":\"${esc(input.ocr.transactionType)}\",")
            if (input.parsedDate != null) append("\"date_time\":\"${input.parsedDate}\",")
            else append("\"date_time\":null,")
            append("\"is_delivered\":false,")
            append("\"wallet_type\":\"${input.walletType}\",")
            append("\"receipt_image_url\":\"${input.receiptImageUrl}\",")
            append("\"status\":\"completed\",")
            append("\"printed_at\":null,")
            append("\"created_at\":\"$nowUtc\"")
            append("}")
        }
    }

    private suspend fun postTransaction(token: String, json: String) =
        httpClient.post("$SUPABASE_URL/rest/v1/transactions") {
            contentType(ContentType.Application.Json)
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
                append("Prefer", "return=representation")
            }
            setBody(json)
        }

    private fun parseInsertedTransaction(responseBody: String): Transaction? = try {
        val jsonArray = JSONArray(responseBody)
        if (jsonArray.length() > 0) parseTransaction(jsonArray.getJSONObject(0)) else null
    } catch (_: JSONException) { null }

    private suspend fun fetchFallbackTransaction(accountId: String, referenceNumber: String): Transaction? {
        val d = supabaseClient.from("transactions")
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

    private suspend fun transactionBelongsToUser(transactionId: String, userId: String): Boolean {
        val txCheck = supabaseClient.from("transactions")
            .select { filter { eq("id", transactionId) } }
            .decodeList<Map<String, String>>()
        if (txCheck.isEmpty()) return false
        val accountId = txCheck.first()["account_id"] ?: return false
        return rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId)
    }

    suspend fun updatePrintedAt(transactionId: String): Result<Boolean> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!transactionBelongsToUser(transactionId, userId))
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())
            supabaseClient.from("transactions")
                .update(mapOf("printed_at" to now, "status" to "completed")) {
                    filter { eq("id", transactionId) }
                }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("updatePrintedAt", e, "update printed") }
        catch (e: IOException) { handleError("updatePrintedAt", e, "update printed") }
    }

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!transactionBelongsToUser(transactionId, userId))
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            supabaseClient.from("transactions").update(mapOf("status" to status)) {
                filter { eq("id", transactionId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("updateTransactionStatus", e, "update status") }
        catch (e: IOException) { handleError("updateTransactionStatus", e, "update status") }
    }

    // ============================================================
    // FEE TIERS
    // ============================================================

    private fun parseFeeSetup(data: JSONObject) = FeeSetup(
        id = data.optString("id", ""), userId = data.optString("user_id", ""),
        minAmount = data.optDouble("min_amount", 0.0),
        maxAmount = data.optDouble("max_amount", 0.0),
        feeAmount = data.optDouble("fee_amount", 0.0),
        discountPercent = data.optDouble("discount_percent", 0.0),
        createdAt = data.optString("created_at", ""), updatedAt = data.optString("updated_at", "")
    )

    suspend fun saveFeeTier(
        minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0
    ): Result<FeeSetup> {
        return try {
            val (userId, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val body = """{"user_id":"$userId","min_amount":$minAmount,"max_amount":$maxAmount,"fee_amount":$feeAmount,"discount_percent":$discountPercent}"""
            val insert = httpClient.post("$SUPABASE_URL/rest/v1/fee_setup") {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
                setBody(body)
            }
            if (insert.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to insert: ${insert.bodyAsText()}"))
            delay(500)
            val url = "$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId&min_amount=eq.$minAmount&max_amount=eq.$maxAmount"
            val resp = httpClient.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }
            val arr = JSONArray(resp.bodyAsText())
            if (arr.length() == 0)
                return Result.failure(DataRepositoryException("Fee tier created but not found when fetching"))
            Result.success(parseFeeSetup(arr.getJSONObject(0)))
        } catch (e: CancellationException) { throw e }
        catch (e: DataRepositoryException) { Result.failure(e) }
        catch (e: RestException) { handleError("saveFeeTier", e, "save fee tier") }
        catch (e: JSONException) { handleError("saveFeeTier", e, "save fee tier") }
        catch (e: IOException) { handleError("saveFeeTier", e, "save fee tier") }
    }

    suspend fun getFeeTiers(): Result<List<FeeSetup>> {
        return try {
            val (userId, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val resp = httpClient.get("$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId") {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }
            val arr = JSONArray(resp.bodyAsText())
            Result.success((0 until arr.length()).map { parseFeeSetup(arr.getJSONObject(it)) })
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("getFeeTiers", e, "load fee tiers") }
        catch (e: JSONException) { handleError("getFeeTiers", e, "load fee tiers") }
        catch (e: IOException) { handleError("getFeeTiers", e, "load fee tiers") }
    }

    suspend fun updateFeeTier(
        tierId: String, minAmount: Double, maxAmount: Double,
        feeAmount: Double, discountPercent: Double = 0.0
    ): Result<Boolean> {
        return try {
            val (_, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val body = """{"min_amount":$minAmount,"max_amount":$maxAmount,"fee_amount":$feeAmount,"discount_percent":$discountPercent}"""
            val response = httpClient.patch("$SUPABASE_URL/rest/v1/fee_setup?id=eq.$tierId") {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
                setBody(body)
            }
            if (response.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to update: ${response.bodyAsText()}"))
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("updateFeeTier", e, "update fee tier") }
        catch (e: IOException) { handleError("updateFeeTier", e, "update fee tier") }
    }

    suspend fun deleteFeeTier(tierId: String): Result<Boolean> {
        return try {
            val (_, token) = resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val response = httpClient.delete("$SUPABASE_URL/rest/v1/fee_setup?id=eq.$tierId") {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
            }
            if (response.status.value !in 200..299)
                return Result.failure(DataRepositoryException("Failed to delete: ${response.bodyAsText()}"))
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("deleteFeeTier", e, "delete fee tier") }
        catch (e: IOException) { handleError("deleteFeeTier", e, "delete fee tier") }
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
        catch (e: IOException) { FeeCalculationResult(0.0, null, "Error: $CONNECTION_ERROR", 0.0, 0.0, 0.0) }
    }

    suspend fun hasFeeTiers(): Boolean = try {
        getFeeTiers().getOrNull()?.isNotEmpty() == true
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: IOException) { false }

    // ============================================================
    // INCOME SUMMARY
    // ============================================================

    suspend fun getIncomeSummary(): Result<IncomeSummary> {
        return try {
            val (userId, _) = resolveAccessContext()
                ?: return Result.success(IncomeSummary())
            val accountIds = supabaseClient.from("e_wallet_accounts")
                .select { filter { eq("user_id", userId) } }
                .decodeList<Map<String, String>>().map { it["id"] ?: "" }
            if (accountIds.isEmpty()) return Result.success(IncomeSummary())

            val allTx = supabaseClient.from("transactions")
                .select { order("created_at", Order.DESCENDING) }
                .decodeList<Map<String, String>>()
                .filter { accountIds.contains(it["account_id"] ?: "") }
            if (allTx.isEmpty()) return Result.success(IncomeSummary())

            Result.success(computeIncomeSummary(allTx))
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { Log.e(TAG, "getIncomeSummary: ${e.message}", e); Result.success(IncomeSummary()) }
        catch (e: SerializationException) { Result.success(IncomeSummary()) }
        catch (e: IOException) { Result.success(IncomeSummary()) }
    }

    private fun computeIncomeSummary(allTx: List<Map<String, String>>): IncomeSummary {
        val ph = TimeZone.getTimeZone("Asia/Manila")
        val utc = TimeZone.getTimeZone("UTC")
        val now = Date()

        fun startOf(calendar: Calendar): Long = calendar.timeInMillis
        val todayStart = startOf(Calendar.getInstance(ph).apply {
            time = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        })
        val weekStart = startOf(Calendar.getInstance(ph).apply {
            time = now; firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        })
        val monthStart = startOf(Calendar.getInstance(ph).apply {
            time = now; set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        })
        val yearStart = startOf(Calendar.getInstance(ph).apply {
            time = now; set(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        })

        val fmts = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ssXXX"
        ).map { SimpleDateFormat(it, Locale.US).apply { timeZone = utc } }
        fun parseDate(raw: String): Long? {
            for (f in fmts) try { return f.parse(raw)?.time } catch (_: java.text.ParseException) { /* try next */ }
            return null
        }

        var cashIn = 0.0; var cashOut = 0.0; var totalFees = 0.0
        var total = 0; var cashInCount = 0; var cashOutCount = 0
        var daily = 0.0; var weekly = 0.0; var monthly = 0.0; var yearly = 0.0

        for (item in allTx) {
            val amount = item["amount"]?.toDoubleOrNull() ?: 0.0
            val fee = item["service_fee"]?.toDoubleOrNull() ?: 0.0
            val type = item["transaction_type"] ?: ""
            val millis = parseDate(item["created_at"] ?: "") ?: continue
            when (type) {
                "cash-in" -> { cashIn += amount; cashInCount++ }
                "cash-out" -> { cashOut += amount; cashOutCount++ }
            }
            total++; totalFees += fee
            if (millis >= todayStart) daily += fee
            if (millis >= weekStart) weekly += fee
            if (millis >= monthStart) monthly += fee
            if (millis >= yearStart) yearly += fee
        }
        return IncomeSummary(
            dailyIncome = daily, weeklyIncome = weekly,
            monthlyIncome = monthly, yearlyIncome = yearly,
            totalTransactions = total, cashInCount = cashInCount, cashOutCount = cashOutCount,
            totalAmount = cashIn + cashOut, cashInAmount = cashIn, cashOutAmount = cashOut,
            serviceFeesTotal = totalFees
        )
    }

    // ============================================================
    // FREQUENT CUSTOMERS
    // ============================================================

    suspend fun getFrequentCustomers(minTransactions: Int = 2): Result<List<FrequentCustomer>> {
        return try {
            if (resolveAccessContext() == null)
                return Result.failure(DataRepositoryException("User not authenticated"))
            val transactions = getTransactions().getOrNull() ?: emptyList()
            val grouped = transactions.groupBy { tx ->
                val phone = tx.customer_phone?.trim().orEmpty()
                val name = tx.customer_name?.trim().orEmpty()
                if (phone.isNotEmpty()) "phone:$phone" else "name:${name.lowercase()}"
            }
            val result = grouped
                .filter { (_, txs) -> txs.size >= minTransactions }
                .map { (_, txs) ->
                    val sorted = txs.sortedByDescending { it.created_at ?: "" }
                    val latest = sorted.first()
                    val wallets = txs.map { it.wallet_type.trim() }.filter { it.isNotEmpty() }.distinct()
                    var cashIn = 0.0; var cashOut = 0.0; var fees = 0.0
                    txs.forEach { tx ->
                        when (tx.transaction_type) {
                            "cash-in" -> cashIn += tx.amount
                            "cash-out" -> cashOut += tx.amount
                        }
                        fees += tx.service_fee
                    }
                    val name = sorted.firstOrNull { !it.customer_name.isNullOrBlank() }?.customer_name
                        ?: latest.customer_name ?: "Unknown Customer"
                    val phone = sorted.firstOrNull { !it.customer_phone.isNullOrBlank() }?.customer_phone
                        ?: latest.customer_phone ?: ""
                    FrequentCustomer(
                        customerName = name, customerPhone = phone,
                        walletTypes = wallets, transactionCount = txs.size,
                        totalCashIn = cashIn, totalCashOut = cashOut,
                        totalServiceFees = fees,
                        lastTransactionDate = latest.created_at ?: "",
                        lastTransactionId = latest.id
                    )
                }
                .sortedWith(compareByDescending<FrequentCustomer> { it.transactionCount }
                    .thenByDescending { it.totalServiceFees }
                    .thenByDescending { it.lastTransactionDate })
            Result.success(result)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { handleError("getFrequentCustomers", e, "load frequent customers") }
        catch (e: SerializationException) { handleError("getFrequentCustomers", e, "load frequent customers") }
        catch (e: IOException) { handleError("getFrequentCustomers", e, "load frequent customers") }
    }
}