@file:Suppress("TooManyFunctions", "LargeClass", "LongFile", "LongParameterList", "ComplexMethod")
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

class DataRepositoryException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal object RepoConfig {
    const val TAG = "TransactionRepository"
    const val SUPABASE_URL = "https://femfvubxipfnbcbzwkzw.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_8aA-3JiaRoptIDNHkWzErA_itiBYkF_"
    const val INTERNAL_DOMAIN = "@ciotrack.com"
    const val CONNECTION_ERROR = "check your connection and try again."
}

// ============================================================
// SUPPORT
// ============================================================
internal class RepositorySupport(
    private val context: Context,
    private val supabaseClient: SupabaseClient
) {
    val client: SupabaseClient get() = supabaseClient
    val appContext: Context get() = context
    val http: HttpClient by lazy { HttpClient() }

    fun <T> handleError(tag: String, e: Throwable, op: String = "op"): Result<T> {
        Log.e(RepoConfig.TAG, "$tag: ${e.message}", e)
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

    suspend fun resolveAccessContext(): Pair<String, String>? = try {
        val session = supabaseClient.auth.currentSessionOrNull()
        val userId = session?.user?.id
        val token = session?.accessToken
        if (userId != null && token != null) userId to token else null
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(RepoConfig.TAG, "context error: ${e.message}", e); null }
    catch (e: IOException) { Log.e(RepoConfig.TAG, "context error: ${e.message}", e); null }

    suspend fun rowExists(table: String, vararg eqs: Pair<String, String>): Boolean = try {
        val response = supabaseClient.from(table)
            .select { eqs.forEach { (col, v) -> filter { eq(col, v) } } }
            .decodeList<Map<String, String>>()
        response.isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(RepoConfig.TAG, "rowExists error: ${e.message}", e); false }
    catch (e: SerializationException) { Log.e(RepoConfig.TAG, "rowExists error: ${e.message}", e); false }
    catch (e: IOException) { Log.e(RepoConfig.TAG, "rowExists error: ${e.message}", e); false }
}

// ============================================================
// JSON/DATE HELPERS
// ============================================================
internal data class TransactionJsonInput(
    val accountId: String, val ocr: OCRResult, val walletType: String,
    val receiptImageUrl: String, val fee: Double, val parsedDate: String?
)

internal object RepoJsonHelpers {
    fun parseOcrDateTimeForSave(rawDateTime: String): String? {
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
        for (f in fmts) try {
            val p = SimpleDateFormat(f, Locale.US).apply { timeZone = ph }
            val d = p.parse(rawDateTime)
            if (d != null) return utc.format(d)
        } catch (_: java.text.ParseException) { }
        return null
    }

    fun buildTransactionJson(input: TransactionJsonInput): String {
        val nowUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        return buildString {
            append("{"); append("\"account_id\":\"${input.accountId}\",")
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
            append("\"created_at\":\"$nowUtc\""); append("}")
        }
    }

    fun parseTransaction(item: JSONObject) = Transaction(
        id = item.optString("id", ""), accountId = item.optString("account_id", ""),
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

    fun parseFeeSetup(data: JSONObject) = FeeSetup(
        id = data.optString("id", ""), userId = data.optString("user_id", ""),
        minAmount = data.optDouble("min_amount", 0.0),
        maxAmount = data.optDouble("max_amount", 0.0),
        feeAmount = data.optDouble("fee_amount", 0.0),
        discountPercent = data.optDouble("discount_percent", 0.0),
        createdAt = data.optString("created_at", ""), updatedAt = data.optString("updated_at", "")
    )
}

// ============================================================
// AUTH SERVICE
// ============================================================
internal class AuthService(
    private val support: RepositorySupport,
    private val userProfile: UserProfileService
) {
    private val client get() = support.client
    private val TAG = RepoConfig.TAG

    suspend fun signUp(email: String, username: String, password: String, storeName: String): Result<UserInfo> = try {
        if (userProfile.isUsernameTaken(username)) return Result.failure(DataRepositoryException("USERNAME_TAKEN"))
        val meta: JsonObject = buildJsonObject {
            put("username", username); put("full_name", storeName); put("store_name", storeName)
        }
        val user = client.auth.signUpWith(Email) { this.email = email; this.password = password; this.data = meta }
        try { client.auth.signOut() } catch (_: RestException) {} catch (_: IOException) {}
        if (user == null) Result.failure(DataRepositoryException("Registration failed. Please try again."))
        else Result.success(user)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("signUp", e, "register") }
    catch (e: SerializationException) { support.handleError("signUp", e, "register") }
    catch (e: IOException) { support.handleError("signUp", e, "register") }

    suspend fun verifySignupOtp(email: String, otp: String): Result<Boolean> = try {
        client.auth.verifyEmailOtp(type = OtpType.Email.SIGNUP, email = email, token = otp)
        try { client.auth.signOut() } catch (_: RestException) {} catch (_: IOException) {}
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("verifySignupOtp", e, "verify OTP") }
    catch (e: SerializationException) { support.handleError("verifySignupOtp", e, "verify OTP") }
    catch (e: IOException) { support.handleError("verifySignupOtp", e, "verify OTP") }

    suspend fun resendSignupOtp(email: String): Result<Boolean> = try {
        client.auth.resendEmail(type = OtpType.Email.SIGNUP, email = email)
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("resendSignupOtp", e, "resend OTP") }
    catch (e: IOException) { support.handleError("resendSignupOtp", e, "resend OTP") }

    suspend fun signIn(username: String, password: String): Result<User> = try {
        val email = client.postgrest.rpc(function = "get_email_by_username",
            parameters = buildJsonObject { put("p_username", username) }).decodeAs<String>()
        if (email.isNullOrBlank()) return Result.failure(DataRepositoryException("Invalid username or password."))
        client.auth.signInWith(Email) { this.email = email; this.password = password }
        val userData = client.auth.currentSessionOrNull()?.user
            ?: return Result.failure(DataRepositoryException("Session error. Please try again."))
        val role = userProfile.getUserRoleFromDatabase(userData.id)
        if (role == "archived") {
            client.auth.signOut()
            return Result.failure(DataRepositoryException("Your account has been archived. Please contact the administrator."))
        }
        val profile = userProfile.getUserProfileFromDatabase(userData.id)
        Result.success(User(userData.id, profile?.username ?: username,
            profile?.fullName ?: "", profile?.storeName ?: "", email,
            role ?: "store_owner", profile?.createdAt ?: "", ""))
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("signIn", e, "sign in") }
    catch (e: SerializationException) { support.handleError("signIn", e, "sign in") }
    catch (e: IOException) { support.handleError("signIn", e, "sign in") }

    suspend fun signOut() {
        try { client.auth.signOut() }
        catch (e: CancellationException) { throw e }
        catch (e: RestException) { Log.e(TAG, "Sign out error: ${e.message}", e) }
        catch (e: IOException) { Log.e(TAG, "Sign out error: ${e.message}", e) }
    }

    suspend fun sendPasswordResetOtp(email: String): Result<Boolean> = try {
        client.auth.resetPasswordForEmail(email); Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("sendPasswordResetOtp", e, "send reset OTP") }
    catch (e: IOException) { support.handleError("sendPasswordResetOtp", e, "send reset OTP") }

    suspend fun verifyPasswordResetOtp(email: String, otp: String): Result<Boolean> = try {
        client.auth.verifyEmailOtp(type = OtpType.Email.RECOVERY, email = email, token = otp)
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("verifyPasswordResetOtp", e, "verify reset OTP") }
    catch (e: SerializationException) { support.handleError("verifyPasswordResetOtp", e, "verify reset OTP") }
    catch (e: IOException) { support.handleError("verifyPasswordResetOtp", e, "verify reset OTP") }

    suspend fun updatePassword(newPassword: String): Result<Boolean> = try {
        client.auth.updateUser { password = newPassword }; Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updatePassword", e, "update password") }
    catch (e: IOException) { support.handleError("updatePassword", e, "update password") }

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Boolean> = try {
        val user = userProfile.getCurrentUser()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (signIn(user.username, currentPassword).isFailure)
            return Result.failure(DataRepositoryException("Current password is incorrect"))
        client.auth.updateUser { password = newPassword }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("changePassword", e, "change password") }
    catch (e: IOException) { support.handleError("changePassword", e, "change password") }
}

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
        User(userData.id, profile?.username ?: (userData.email?.substringBefore("@") ?: ""),
            profile?.fullName ?: (userData.userMetadata?.get("full_name") as? String) ?: "",
            profile?.storeName ?: (userData.userMetadata?.get("store_name") as? String) ?: "",
            userData.email ?: "", role ?: "store_owner", profile?.createdAt ?: "", "")
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getCurrentUser: ${e.message}", e); null }

    suspend fun getCurrentUserRole(): String? = getCurrentUser()?.role

    suspend fun getUserRoleFromDatabase(userId: String): String? = try {
        client.from("profiles").select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>().firstOrNull()?.get("role")
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getUserRole: ${e.message}", e); null }

    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? = try {
        val d = client.from("profiles").select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>().firstOrNull()
        d?.let {
            UserProfile(it["id"] ?: "", it["username"] ?: (it["email"]?.substringBefore("@") ?: ""),
                it["full_name"] ?: "", it["store_name"] ?: "", it["email"] ?: "",
                it["role"] ?: "store_owner", it["created_at"] ?: "", it["updated_at"] ?: "")
        }
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }
    catch (e: SerializationException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }
    catch (e: IOException) { Log.e(TAG, "getUserProfile: ${e.message}", e); null }

    suspend fun getUserProfile(userId: String): UserProfile? = getUserProfileFromDatabase(userId)

    suspend fun isEmailTaken(email: String): Boolean =
        client.postgrest.rpc("check_email_taken", buildJsonObject { put("p_email", email) }).decodeAs<Boolean>()

    suspend fun isUsernameTaken(username: String): Boolean =
        client.postgrest.rpc("check_username_taken", buildJsonObject { put("p_username", username) }).decodeAs<Boolean>()

    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> = try {
        client.from("profiles").update(mapOf("full_name" to newName, "store_name" to newName)) {
            filter { eq("id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateProfileName", e, "update profile") }
    catch (e: IOException) { support.handleError("updateProfileName", e, "update profile") }
}

// ============================================================
// WALLET ACCOUNT SERVICE
// ============================================================
internal class WalletAccountService(
    private val support: RepositorySupport,
    private val transactionService: TransactionService
) {
    private val client get() = support.client

    suspend fun addEWalletAccount(name: String, accountNumber: String, walletType: String): Result<EWalletAccount> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (!support.rowExists("profiles", "id" to userId))
            return Result.failure(DataRepositoryException("User profile not found. Please re-login."))
        client.from("e_wallet_accounts").insert(mapOf(
            "user_id" to userId, "name" to name,
            "account_number" to accountNumber, "wallet_type" to walletType))
        val d = client.from("e_wallet_accounts").select {
            filter { eq("user_id", userId) }; filter { eq("account_number", accountNumber) }
        }.decodeList<Map<String, String>>().firstOrNull()
            ?: return Result.failure(DataRepositoryException("Failed to retrieve created account"))
        Result.success(EWalletAccount(d["id"] ?: "", d["user_id"] ?: "", d["name"] ?: "",
            d["account_number"] ?: "", d["wallet_type"] ?: "", d["created_at"] ?: ""))
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("addEWalletAccount", e, "add account") }
    catch (e: SerializationException) { support.handleError("addEWalletAccount", e, "add account") }
    catch (e: IOException) { support.handleError("addEWalletAccount", e, "add account") }

    suspend fun getEWalletAccounts(): Result<List<EWalletAccount>> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        val response = client.from("e_wallet_accounts")
            .select { filter { eq("user_id", userId) } }.decodeList<Map<String, String>>()
        Result.success(response.map {
            EWalletAccount(it["id"] ?: "", it["user_id"] ?: "", it["name"] ?: "",
                it["account_number"] ?: "", it["wallet_type"] ?: "", it["created_at"] ?: "")
        })
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("getEWalletAccounts", e, "load accounts") }
    catch (e: SerializationException) { support.handleError("getEWalletAccounts", e, "load accounts") }
    catch (e: IOException) { support.handleError("getEWalletAccounts", e, "load accounts") }

    suspend fun updateEWalletAccount(accountId: String, name: String, accountNumber: String, walletType: String): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        client.from("e_wallet_accounts").update(mapOf(
            "name" to name, "account_number" to accountNumber, "wallet_type" to walletType)) {
            filter { eq("id", accountId) }; filter { eq("user_id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateEWalletAccount", e, "update account") }
    catch (e: IOException) { support.handleError("updateEWalletAccount", e, "update account") }

    suspend fun updateEWalletAccountName(accountId: String, name: String): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        client.from("e_wallet_accounts").update(mapOf("name" to name)) {
            filter { eq("id", accountId) }; filter { eq("user_id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateEWalletAccountName", e, "update name") }
    catch (e: IOException) { support.handleError("updateEWalletAccountName", e, "update name") }

    suspend fun deleteEWalletAccount(accountId: String): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (checkIfAccountHasTransactions(accountId))
            return Result.failure(DataRepositoryException("Cannot delete account with transaction history"))
        client.from("e_wallet_accounts").delete {
            filter { eq("id", accountId) }; filter { eq("user_id", userId) }
        }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("deleteEWalletAccount", e, "delete account") }
    catch (e: IOException) { support.handleError("deleteEWalletAccount", e, "delete account") }

    suspend fun checkIfAccountHasTransactions(accountId: String): Boolean = try {
        val (userId, token) = support.resolveAccessContext() ?: return false
        if (!support.rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId)) return false
        transactionService.fetchTransactionsForAccount(token, accountId).isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { true }
    catch (e: JSONException) { true }
    catch (e: IOException) { true }

    @Deprecated("Use deleteEWalletAccount instead", ReplaceWith("deleteEWalletAccount(accountId)"))
    suspend fun archiveEWalletAccount(accountId: String): Result<Boolean> = deleteEWalletAccount(accountId)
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
        if (response.status.value !in 200..299)
            throw DataRepositoryException("Failed to fetch transactions: ${response.bodyAsText()}")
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
                    id = item.optString("id", ""), account_id = accountId,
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

    suspend fun getTransactionsByEWalletAccount(accountId: String): Result<List<Transaction>> = try {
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

    suspend fun getTransactions(
        startDate: String? = null, endDate: String? = null,
        walletType: String? = null, searchQuery: String? = null
    ): Result<List<TransactionResponse>> = try {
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

    suspend fun checkDuplicateReference(referenceNumber: String): Boolean = try {
        client.from("transactions").select { filter { eq("reference_number", referenceNumber) } }
            .decodeList<Map<String, String>>().isNotEmpty()
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: SerializationException) { false }
    catch (e: IOException) { false }

    suspend fun saveTransaction(
        accountId: String, ocrResult: OCRResult, walletType: String,
        receiptImageUrl: String = "", manualFee: Double? = null
    ): Result<Transaction> = try {
        val (userId, token) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (checkDuplicateReference(ocrResult.referenceNumber))
            return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
        if (!support.rowExists("e_wallet_accounts", "id" to accountId, "user_id" to userId))
            return Result.failure(DataRepositoryException("Account not found or does not belong to user"))
        val fee = computeFee(ocrResult.amount, manualFee)
        val json = RepoJsonHelpers.buildTransactionJson(TransactionJsonInput(
            accountId = accountId, ocr = ocrResult, walletType = walletType,
            receiptImageUrl = receiptImageUrl, fee = fee,
            parsedDate = RepoJsonHelpers.parseOcrDateTimeForSave(ocrResult.dateTime)))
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

    private suspend fun computeFee(amount: Double, manualFee: Double?): Double = when {
        manualFee != null && manualFee > 0 -> manualFee
        amount <= 0 -> 0.0
        else -> FeeService(support).calculateFee(amount).fee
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
        val d = client.from("transactions").select {
            filter { eq("reference_number", referenceNumber) }; filter { eq("account_id", accountId) }
        }.decodeList<Map<String, String>>().firstOrNull() ?: return null
        return Transaction(
            id = d["id"] ?: "", accountId = d["account_id"] ?: "",
            referenceNumber = d["reference_number"] ?: "", customerName = d["customer_name"] ?: "",
            customerPhone = d["customer_phone"] ?: "",
            amount = d["amount"]?.toDoubleOrNull() ?: 0.0,
            serviceFee = d["service_fee"]?.toDoubleOrNull() ?: 0.0,
            transactionType = d["transaction_type"] ?: "", dateTime = d["date_time"] ?: "",
            isDelivered = d["is_delivered"]?.toBoolean() ?: false,
            walletType = d["wallet_type"] ?: "", receiptImageUrl = d["receipt_image_url"] ?: "",
            printedAt = d["printed_at"] ?: "", status = d["status"] ?: "completed")
    }
}

// ============================================================
// TRANSACTION STATUS SERVICE
// ============================================================
internal class TransactionStatusService(private val support: RepositorySupport) {
    private val client get() = support.client

    suspend fun updatePrintedAt(transactionId: String): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (!transactionBelongsToUser(transactionId, userId))
            return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        client.from("transactions").update(mapOf("printed_at" to now, "status" to "completed")) {
            filter { eq("id", transactionId) }
        }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updatePrintedAt", e, "update printed") }
    catch (e: IOException) { support.handleError("updatePrintedAt", e, "update printed") }

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        if (!transactionBelongsToUser(transactionId, userId))
            return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
        client.from("transactions").update(mapOf("status" to status)) { filter { eq("id", transactionId) } }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateTransactionStatus", e, "update status") }
    catch (e: IOException) { support.handleError("updateTransactionStatus", e, "update status") }

    private suspend fun transactionBelongsToUser(transactionId: String, userId: String): Boolean {
        val txCheck = client.from("transactions").select { filter { eq("id", transactionId) } }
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

    suspend fun saveFeeTier(minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0): Result<FeeSetup> = try {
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

    suspend fun getFeeTiers(): Result<List<FeeSetup>> = try {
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

    suspend fun updateFeeTier(tierId: String, minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0): Result<Boolean> = try {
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

    suspend fun deleteFeeTier(tierId: String): Result<Boolean> = try {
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

    suspend fun calculateFee(amount: Double): FeeCalculationResult = try {
        val tiers = getFeeTiers().getOrNull() ?: emptyList()
        if (tiers.isEmpty()) return FeeCalculationResult(0.0, null, "No fee tiers configured", 0.0, 0.0, 0.0)
        val tier = tiers.find { amount >= it.minAmount && amount <= it.maxAmount }
            ?: return FeeCalculationResult(0.0, null, "No fee tier for ₱$amount", 0.0, 0.0, 0.0)
        val discount = if (tier.discountPercent > 0) tier.feeAmount * tier.discountPercent / 100.0 else 0.0
        FeeCalculationResult(
            fee = tier.feeAmount - discount,
            tier = FeeTier(tier.minAmount, tier.maxAmount, tier.feeAmount, tier.discountPercent),
            message = if (tier.discountPercent > 0)
                "Fee: ₱${tier.feeAmount - discount} (₱${tier.feeAmount} - ${tier.discountPercent}% discount)"
            else "Fee: ₱${tier.feeAmount - discount}",
            originalFee = tier.feeAmount, discountAmount = discount, discountPercent = tier.discountPercent)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { FeeCalculationResult(0.0, null, "Error: ${e.message}", 0.0, 0.0, 0.0) }
    catch (e: IOException) { FeeCalculationResult(0.0, null, "Error: ${RepoConfig.CONNECTION_ERROR}", 0.0, 0.0, 0.0) }

    suspend fun hasFeeTiers(): Boolean = try {
        getFeeTiers().getOrNull()?.isNotEmpty() == true
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { false }
    catch (e: IOException) { false }
}

// ============================================================
// ANALYTICS SERVICE
// ============================================================
internal class AnalyticsService(
    private val support: RepositorySupport,
    private val transactionService: TransactionService
) {
    private val client get() = support.client
    private val TAG = RepoConfig.TAG

    suspend fun getIncomeSummary(): Result<IncomeSummary> = try {
        val (userId, _) = support.resolveAccessContext() ?: return Result.success(IncomeSummary())
        val accountIds = client.from("e_wallet_accounts")
            .select { filter { eq("user_id", userId) } }
            .decodeList<Map<String, String>>().map { it["id"] ?: "" }
        if (accountIds.isEmpty()) return Result.success(IncomeSummary())
        val allTx = client.from("transactions")
            .select { order("created_at", Order.DESCENDING) }
            .decodeList<Map<String, String>>()
            .filter { accountIds.contains(it["account_id"] ?: "") }
        if (allTx.isEmpty()) return Result.success(IncomeSummary())
        Result.success(computeIncomeSummary(allTx))
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { Log.e(TAG, "getIncomeSummary: ${e.message}", e); Result.success(IncomeSummary()) }
    catch (e: SerializationException) { Result.success(IncomeSummary()) }
    catch (e: IOException) { Result.success(IncomeSummary()) }

    private fun computeIncomeSummary(allTx: List<Map<String, String>>): IncomeSummary {
        val ph = TimeZone.getTimeZone("Asia/Manila")
        val utc = TimeZone.getTimeZone("UTC")
        val now = Date()
        fun startOf(c: Calendar): Long = c.timeInMillis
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
            for (f in fmts) try { return f.parse(raw)?.time } catch (_: java.text.ParseException) { }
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
        return IncomeSummary(dailyIncome = daily, weeklyIncome = weekly, monthlyIncome = monthly,
            yearlyIncome = yearly, totalTransactions = total, cashInCount = cashInCount,
            cashOutCount = cashOutCount, totalAmount = cashIn + cashOut, cashInAmount = cashIn,
            cashOutAmount = cashOut, serviceFeesTotal = totalFees)
    }

    suspend fun getFrequentCustomers(minTransactions: Int = 2): Result<List<FrequentCustomer>> = try {
        if (support.resolveAccessContext() == null)
            return Result.failure(DataRepositoryException("User not authenticated"))
        val transactions = transactionService.getTransactions().getOrNull() ?: emptyList()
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
                FrequentCustomer(customerName = name, customerPhone = phone, walletTypes = wallets,
                    transactionCount = txs.size, totalCashIn = cashIn, totalCashOut = cashOut,
                    totalServiceFees = fees, lastTransactionDate = latest.created_at ?: "",
                    lastTransactionId = latest.id)
            }
            .sortedWith(compareByDescending<FrequentCustomer> { it.transactionCount }
                .thenByDescending { it.totalServiceFees }
                .thenByDescending { it.lastTransactionDate })
        Result.success(result)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
    catch (e: SerializationException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
    catch (e: IOException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
}

// ============================================================
// PUBLIC FAÇADE — 10 functions (was 38)
// ============================================================
class TransactionRepository(private val context: Context) {

    private val support: RepositorySupport = RepositorySupport(context, SupabaseClientManager.getClient())
    private val userProfile = UserProfileService(support)
    private val auth: AuthService = AuthService(support, userProfile)
    private val transactionService = TransactionService(support)
    private val transactionStatus = TransactionStatusService(support)
    private val wallet: WalletAccountService = WalletAccountService(support, transactionService)
    private val fees: FeeService = FeeService(support)
    private val analytics: AnalyticsService = AnalyticsService(support, transactionService)

    // ✅ AUTH — 1 dispatcher covering 9 methods
    suspend fun <T> auth(action: suspend AuthAction) = action.execute(auth)
    // ✅ USER — 1 dispatcher covering 8 methods
    suspend fun <T> user(action: suspend UserAction) = action.execute(userProfile)
    // ✅ WALLET — 1 dispatcher covering 7 methods
    suspend fun <T> wallet(action: suspend WalletAction) = action.execute(wallet)
    // ✅ TRANSACTIONS — 1 dispatcher covering 4 methods
    suspend fun <T> tx(action: suspend TxAction) = action.execute(transactionService)
    // ✅ TX STATUS — 1 dispatcher covering 2 methods
    suspend fun <T> txStatus(action: suspend TxStatusAction) = action.execute(transactionStatus)
    // ✅ FEES — 1 dispatcher covering 6 methods
    suspend fun <T> fees(action: suspend FeesAction) = action.execute(fees)
    // ✅ ANALYTICS — 1 dispatcher covering 2 methods
    suspend fun <T> analytics(action: suspend AnalyticsAction) = action.execute(analytics)

    // ============================================================
    // BACKWARD-COMPATIBLE CONVENIENCE WRAPPERS
    // (existing callers use these — now delegate via `auth {}` etc.)
    // ============================================================

    // AUTH wrappers
    suspend fun signUp(email: String, username: String, password: String, storeName: String) =
        auth(SignUp(email, username, password, storeName))
    suspend fun verifySignupOtp(email: String, otp: String) = auth(VerifySignupOtp(email, otp))
    suspend fun resendSignupOtp(email: String) = auth(ResendSignupOtp(email))
    suspend fun signIn(username: String, password: String) = auth(SignIn(username, password))
    suspend fun signOut() = auth(DoSignOut)
    suspend fun sendPasswordResetOtp(email: String) = auth(SendPasswordResetOtp(email))
    suspend fun verifyPasswordResetOtp(email: String, otp: String) = auth(VerifyPasswordResetOtp(email, otp))
    suspend fun updatePassword(newPassword: String) = auth(UpdatePassword(newPassword))
    suspend fun changePassword(currentPassword: String, newPassword: String) =
        auth(ChangePassword(currentPassword, newPassword))

    // USER wrappers
    suspend fun getCurrentUser() = user(GetCurrentUser)
    suspend fun getCurrentUserRole() = user(GetCurrentUserRole)
    suspend fun getUserRoleFromDatabase(userId: String) = user(GetUserRole(userId))
    suspend fun getUserProfileFromDatabase(userId: String) = user(GetUserProfileFromDB(userId))
    suspend fun getUserProfile(userId: String) = user(GetUserProfile(userId))
    suspend fun isEmailTaken(email: String) = user(IsEmailTaken(email))
    suspend fun isUsernameTaken(username: String) = user(IsUsernameTaken(username))
    suspend fun updateProfileName(userId: String, newName: String) = user(UpdateProfileName(userId, newName))

    // WALLET wrappers
    suspend fun addEWalletAccount(name: String, accountNumber: String, walletType: String) =
        wallet(AddEWalletAccount(name, accountNumber, walletType))
    suspend fun getEWalletAccounts() = wallet(GetEWalletAccounts)
    suspend fun updateEWalletAccount(accountId: String, name: String, accountNumber: String, walletType: String) =
        wallet(UpdateEWalletAccount(accountId, name, accountNumber, walletType))
    suspend fun updateEWalletAccountName(accountId: String, name: String) =
        wallet(UpdateEWalletAccountName(accountId, name))
    suspend fun deleteEWalletAccount(accountId: String) = wallet(DeleteEWalletAccount(accountId))
    suspend fun checkIfAccountHasTransactions(accountId: String) =
        wallet(CheckAccountTransactions(accountId))

    // TX wrappers
    suspend fun getTransactionsByEWalletAccount(accountId: String) = tx(GetTxByAccount(accountId))
    suspend fun getTransactions(startDate: String? = null, endDate: String? = null,
                                walletType: String? = null, searchQuery: String? = null) =
        tx(GetTxList(startDate, endDate, walletType, searchQuery))
    suspend fun checkDuplicateReference(ref: String) = tx(CheckDuplicateRef(ref))
    suspend fun saveTransaction(accountId: String, ocrResult: OCRResult, walletType: String,
                                receiptImageUrl: String = "", manualFee: Double? = null) =
        tx(SaveTx(accountId, ocrResult, walletType, receiptImageUrl, manualFee))

    // TX STATUS wrappers
    suspend fun updatePrintedAt(transactionId: String) = txStatus(UpdatePrinted(transactionId))
    suspend fun updateTransactionStatus(transactionId: String, status: String) =
        txStatus(UpdateTxStatus(transactionId, status))

    // FEES wrappers
    suspend fun saveFeeTier(minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0) =
        fees(SaveFeeTier(minAmount, maxAmount, feeAmount, discountPercent))
    suspend fun getFeeTiers() = fees(GetFeeTiers)
    suspend fun updateFeeTier(tierId: String, minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0) =
        fees(UpdateFeeTier(tierId, minAmount, maxAmount, feeAmount, discountPercent))
    suspend fun deleteFeeTier(tierId: String) = fees(DeleteFeeTier(tierId))
    suspend fun calculateFee(amount: Double) = fees(CalculateFee(amount))
    suspend fun hasFeeTiers() = fees(HasFeeTiers)

    // ANALYTICS wrappers
    suspend fun getIncomeSummary() = analytics(GetIncomeSummary)
    suspend fun getFrequentCustomers(minTransactions: Int = 2) =
        analytics(GetFrequentCustomers(minTransactions))
}

// ============================================================
// ACTION TYPES
// ============================================================
sealed interface AuthAction {
    suspend fun <T> execute(auth: AuthService): T
}
data class SignUp(val email: String, val username: String, val password: String, val storeName: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.signUp(email, username, password, storeName) as T }
data class VerifySignupOtp(val email: String, val otp: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.verifySignupOtp(email, otp) as T }
data class ResendSignupOtp(val email: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.resendSignupOtp(email) as T }
data class SignIn(val username: String, val password: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.signIn(username, password) as T }
object DoSignOut : AuthAction { override suspend fun <T> execute(auth: AuthService): T { auth.signOut(); return Unit as T } }
data class SendPasswordResetOtp(val email: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.sendPasswordResetOtp(email) as T }
data class VerifyPasswordResetOtp(val email: String, val otp: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.verifyPasswordResetOtp(email, otp) as T }
data class UpdatePassword(val newPassword: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.updatePassword(newPassword) as T }
data class ChangePassword(val currentPassword: String, val newPassword: String) :
    AuthAction { override suspend fun <T> execute(auth: AuthService): T = auth.changePassword(currentPassword, newPassword) as T }

sealed interface UserAction { suspend fun <T> execute(user: UserProfileService): T }
object GetCurrentUser : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.getCurrentUser() as T }
object GetCurrentUserRole : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.getCurrentUserRole() as T }
data class GetUserRole(val userId: String) : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.getUserRoleFromDatabase(userId) as T }
data class GetUserProfileFromDB(val userId: String) : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.getUserProfileFromDatabase(userId) as T }
data class GetUserProfile(val userId: String) : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.getUserProfile(userId) as T }
data class IsEmailTaken(val email: String) : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.isEmailTaken(email) as T }
data class IsUsernameTaken(val username: String) : UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.isUsernameTaken(username) as T }
data class UpdateProfileName(val userId: String, val newName: String) :
    UserAction { override suspend fun <T> execute(user: UserProfileService): T = user.updateProfileName(userId, newName) as T }

sealed interface WalletAction { suspend fun <T> execute(wallet: WalletAccountService): T }
data class AddEWalletAccount(val name: String, val accountNumber: String, val walletType: String) :
    WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.addEWalletAccount(name, accountNumber, walletType) as T }
object GetEWalletAccounts : WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.getEWalletAccounts() as T }
data class UpdateEWalletAccount(val accountId: String, val name: String, val accountNumber: String, val walletType: String) :
    WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.updateEWalletAccount(accountId, name, accountNumber, walletType) as T }
data class UpdateEWalletAccountName(val accountId: String, val name: String) :
    WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.updateEWalletAccountName(accountId, name) as T }
data class DeleteEWalletAccount(val accountId: String) :
    WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.deleteEWalletAccount(accountId) as T }
data class CheckAccountTransactions(val accountId: String) :
    WalletAction { override suspend fun <T> execute(wallet: WalletAccountService): T = wallet.checkIfAccountHasTransactions(accountId) as T }

sealed interface TxAction { suspend fun <T> execute(tx: TransactionService): T }
data class GetTxByAccount(val accountId: String) :
    TxAction { override suspend fun <T> execute(tx: TransactionService): T = tx.getTransactionsByEWalletAccount(accountId) as T }
data class GetTxList(val startDate: String?, val endDate: String?, val walletType: String?, val searchQuery: String?) :
    TxAction { override suspend fun <T> execute(tx: TransactionService): T = tx.getTransactions(startDate, endDate, walletType, searchQuery) as T }
data class CheckDuplicateRef(val ref: String) :
    TxAction { override suspend fun <T> execute(tx: TransactionService): T = tx.checkDuplicateReference(ref) as T }
data class SaveTx(val accountId: String, val ocrResult: OCRResult, val walletType: String,
                  val receiptImageUrl: String, val manualFee: Double?) :
    TxAction { override suspend fun <T> execute(tx: TransactionService): T =
    tx.saveTransaction(accountId, ocrResult, walletType, receiptImageUrl, manualFee) as T }

sealed interface TxStatusAction { suspend fun <T> execute(status: TransactionStatusService): T }
data class UpdatePrinted(val transactionId: String) :
    TxStatusAction { override suspend fun <T> execute(status: TransactionStatusService): T = status.updatePrintedAt(transactionId) as T }
data class UpdateTxStatus(val transactionId: String, val newStatus: String) :
    TxStatusAction { override suspend fun <T> execute(status: TransactionStatusService): T = status.updateTransactionStatus(transactionId, newStatus) as T }

sealed interface FeesAction { suspend fun <T> execute(fees: FeeService): T }
data class SaveFeeTier(val minAmount: Double, val maxAmount: Double, val feeAmount: Double, val discountPercent: Double) :
    FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.saveFeeTier(minAmount, maxAmount, feeAmount, discountPercent) as T }
object GetFeeTiers : FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.getFeeTiers() as T }
data class UpdateFeeTier(val tierId: String, val minAmount: Double, val maxAmount: Double, val feeAmount: Double, val discountPercent: Double) :
    FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.updateFeeTier(tierId, minAmount, maxAmount, feeAmount, discountPercent) as T }
data class DeleteFeeTier(val tierId: String) :
    FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.deleteFeeTier(tierId) as T }
data class CalculateFee(val amount: Double) :
    FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.calculateFee(amount) as T }
object HasFeeTiers : FeesAction { override suspend fun <T> execute(fees: FeeService): T = fees.hasFeeTiers() as T }

sealed interface AnalyticsAction { suspend fun <T> execute(analytics: AnalyticsService): T }
object GetIncomeSummary : AnalyticsAction { override suspend fun <T> execute(analytics: AnalyticsService): T = analytics.getIncomeSummary() as T }
data class GetFrequentCustomers(val minTransactions: Int) :
    AnalyticsAction { override suspend fun <T> execute(analytics: AnalyticsService): T = analytics.getFrequentCustomers(minTransactions) as T }