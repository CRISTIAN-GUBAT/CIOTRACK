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

// ============================================================
// CUSTOM EXCEPTIONS — fix "generic Exception" warnings
// ============================================================

/**
 * Thrown when a network/server request fails with a non-2xx status or an
 * unexpected server response body. Replaces bare `Exception(...)` throws.
 */
class DataRepositoryException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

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

    // ============ USERNAME <-> EMAIL HELPERS ============

    private fun usernameToEmail(username: String): String =
        if (username.contains("@")) username else "$username$INTERNAL_DOMAIN"

    private fun emailToUsername(email: String): String = email.substringBefore("@")

    // ============ SHARED ERROR MAPPERS ============

    private fun mapSignupError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("already registered", ignoreCase = true) ->
                "This email is already registered. Please sign in instead."
            message.contains("rate limit", ignoreCase = true) ->
                "Too many attempts. Please wait and try again."
            message.contains("invalid email", ignoreCase = true) ->
                "Invalid email format."
            error is IOException -> "No internet connection. Please check your network."
            else -> "Registration failed: ${error.message}"
        }
    }

    private fun mapOtpVerificationError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("expired", ignoreCase = true) -> "OTP expired. Please request a new one."
            message.contains("invalid", ignoreCase = true) -> "Invalid OTP. Please check the code."
            error is IOException -> "No internet connection. Please check your network."
            else -> "Verification failed: ${error.message}"
        }
    }

    private fun mapLoginError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("Invalid login", ignoreCase = true) -> "Invalid username or password."
            message.contains("Email not confirmed", ignoreCase = true) -> "Please verify your email first."
            message.contains("rate limit", ignoreCase = true) -> "Too many attempts. Please try again later."
            error is IOException -> "No internet connection. Please check your network."
            else -> "Login failed: ${error.message}"
        }
    }

    private fun <T> handleError(
        tag: String,
        e: Throwable,
        customMessage: String? = null
    ): Result<T> {
        Log.e(TAG, "$tag: ${e.message}", e)
        val message = customMessage ?: when (e) {
            is IOException -> CONNECTION_ERROR
            else -> e.message ?: "Unexpected error"
        }
        return Result.failure(DataRepositoryException(message, e))
    }

    // ============================================================
    // ============ AUTHENTICATION (EMAIL + OTP FLOW) =============
    // ============================================================

    suspend fun signUp(
        email: String,
        username: String,
        password: String,
        storeName: String
    ): Result<UserInfo> {
        return try {
            Log.d(TAG, "signUp: email=$email, username=$username, store=$storeName")

            val usernameTaken = isUsernameTakenSafe(username)
                ?: return Result.failure(
                    DataRepositoryException("Could not verify username availability. Please try again.")
                )

            if (usernameTaken) return Result.failure(DataRepositoryException("USERNAME_TAKEN"))

            val user = performSignUp(email, password, username, storeName)
            if (user == null) {
                return Result.failure(DataRepositoryException("Registration failed. Please try again."))
            }
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("signUp", e, mapSignupError(e))
        } catch (e: SerializationException) {
            handleError("signUp", e, mapSignupError(e))
        } catch (e: IOException) {
            handleError("signUp", e, mapSignupError(e))
        }
    }

    private suspend fun isUsernameTakenSafe(username: String): Boolean? =
        try {
            isUsernameTaken(username)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "signUp: username check failed: ${e.message}", e)
            null
        } catch (e: SerializationException) {
            Log.e(TAG, "signUp: username check failed: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "signUp: username check failed: ${e.message}", e)
            null
        }

    private suspend fun performSignUp(
        email: String,
        password: String,
        username: String,
        storeName: String
    ): UserInfo? {
        val userMetadata: JsonObject = buildJsonObject {
            put("username", username)
            put("full_name", storeName)
            put("store_name", storeName)
        }

        val user = supabaseClient.auth.signUpWith(Email) {
            this.email = email
            this.password = password
            this.data = userMetadata
        }

        trySignOutSilently()

        Log.d(TAG, "signUp: OTP sent. identities=${user?.identities?.size ?: 0}")
        return user
    }

    private suspend fun trySignOutSilently() {
        try {
            supabaseClient.auth.signOut()
        } catch (e: CancellationException) {
            throw e
        } catch (_: RestException) {
        } catch (_: IOException) {
        }
    }

    suspend fun verifySignupOtp(email: String, otp: String): Result<Boolean> {
        return try {
            Log.d(TAG, "verifySignupOtp: email=$email")
            supabaseClient.auth.verifyEmailOtp(
                type = OtpType.Email.SIGNUP,
                email = email,
                token = otp
            )
            trySignOutSilently()
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("verifySignupOtp", e, mapOtpVerificationError(e))
        } catch (e: SerializationException) {
            handleError("verifySignupOtp", e, mapOtpVerificationError(e))
        } catch (e: IOException) {
            handleError("verifySignupOtp", e, mapOtpVerificationError(e))
        }
    }

    suspend fun resendSignupOtp(email: String): Result<Boolean> {
        return try {
            supabaseClient.auth.resendEmail(
                type = OtpType.Email.SIGNUP,
                email = email
            )
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("resendSignupOtp", e)
        } catch (e: IOException) {
            handleError("resendSignupOtp", e)
        }
    }

    suspend fun signIn(username: String, password: String): Result<User> {
        return try {
            Log.d(TAG, "signIn: Attempting login for username='$username'")

            val emailResult = lookupEmailByUsername(username)
            if (emailResult.isNullOrBlank()) {
                Log.e(TAG, "signIn: Username '$username' not found via RPC")
                return Result.failure(DataRepositoryException("Invalid username or password."))
            }

            supabaseClient.auth.signInWith(Email) {
                this.email = emailResult
                this.password = password
            }

            val session = supabaseClient.auth.currentSessionOrNull()
            val userData = session?.user
                ?: return Result.failure(DataRepositoryException("Session error. Please try again."))

            val role = getUserRoleFromDatabase(userData.id)
            if (role == "archived") {
                supabaseClient.auth.signOut()
                return Result.failure(
                    DataRepositoryException("Your account has been archived. Please contact the administrator.")
                )
            }

            val profile = getUserProfileFromDatabase(userData.id)
            val user = buildUserFromSession(userData, profile, emailResult, username, role)
            Log.d(TAG, "signIn: SUCCESS — user=${user.username}")
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("signIn", e, mapLoginError(e))
        } catch (e: SerializationException) {
            handleError("signIn", e, mapLoginError(e))
        } catch (e: IOException) {
            handleError("signIn", e, mapLoginError(e))
        }
    }

    private suspend fun lookupEmailByUsername(username: String): String? {
        return supabaseClient.postgrest.rpc(
            function = "get_email_by_username",
            parameters = buildJsonObject { put("p_username", username) }
        ).decodeAs<String>()
    }

    private fun buildUserFromSession(
        userData: UserInfo,
        profile: UserProfile?,
        email: String,
        fallbackUsername: String,
        role: String?
    ): User = User(
        id = userData.id,
        username = profile?.username ?: fallbackUsername,
        fullName = profile?.fullName ?: "",
        storeName = profile?.storeName ?: "",
        email = email,
        role = role ?: "store_owner",
        createdAt = profile?.createdAt ?: "",
        lastLogin = ""
    )

    suspend fun signOut() {
        try {
            Log.d(TAG, "signOut: Signing out")
            supabaseClient.auth.signOut()
            Log.d(TAG, "signOut: Signed out successfully")
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Sign out error: ${e.message}", e)
        } catch (e: IOException) {
            Log.e(TAG, "Sign out error: ${e.message}", e)
        }
    }

    // ============ FORGOT PASSWORD ============

    suspend fun sendPasswordResetOtp(email: String): Result<Boolean> {
        return try {
            Log.d(TAG, "sendPasswordResetOtp: email=$email")
            supabaseClient.auth.resetPasswordForEmail(email)
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("sendPasswordResetOtp", e, "Failed to send reset OTP: ${e.message}")
        } catch (e: IOException) {
            handleError("sendPasswordResetOtp", e, "Failed to send reset OTP: $CONNECTION_ERROR")
        }
    }

    suspend fun verifyPasswordResetOtp(email: String, otp: String): Result<Boolean> {
        return try {
            Log.d(TAG, "verifyPasswordResetOtp: email=$email")
            supabaseClient.auth.verifyEmailOtp(
                type = OtpType.Email.RECOVERY,
                email = email,
                token = otp
            )
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("verifyPasswordResetOtp", e, mapOtpVerificationError(e))
        } catch (e: SerializationException) {
            handleError("verifyPasswordResetOtp", e, mapOtpVerificationError(e))
        } catch (e: IOException) {
            handleError("verifyPasswordResetOtp", e, mapOtpVerificationError(e))
        }
    }

    suspend fun updatePassword(newPassword: String): Result<Boolean> {
        return try {
            supabaseClient.auth.updateUser { password = newPassword }
            Log.d(TAG, "updatePassword: Success")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updatePassword", e, "Failed to update password: ${e.message}")
        } catch (e: IOException) {
            handleError("updatePassword", e, "Failed to update password: $CONNECTION_ERROR")
        }
    }

    // ============ USER LOOKUP ============

    suspend fun getCurrentUser(): User? {
        return try {
            val session = supabaseClient.auth.currentSessionOrNull()
            val userData = session?.user ?: return null

            val role = getUserRoleFromDatabase(userData.id)
            val profile = getUserProfileFromDatabase(userData.id)

            User(
                id = userData.id,
                username = profile?.username ?: emailToUsername(userData.email ?: ""),
                fullName = profile?.fullName
                    ?: (userData.userMetadata?.get("full_name") as? String) ?: "",
                storeName = profile?.storeName
                    ?: (userData.userMetadata?.get("store_name") as? String) ?: "",
                email = userData.email ?: "",
                role = role ?: "store_owner",
                createdAt = profile?.createdAt ?: "",
                lastLogin = ""
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get current user error: ${e.message}", e)
            null
        } catch (e: SerializationException) {
            Log.e(TAG, "Get current user error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get current user error: ${e.message}", e)
            null
        }
    }

    suspend fun getCurrentUserRole(): String? {
        return try {
            getCurrentUser()?.role
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get current user role error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get current user role error: ${e.message}", e)
            null
        }
    }

    private suspend fun getAuthenticatedUserId(): String? {
        return try {
            supabaseClient.auth.currentSessionOrNull()?.user?.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get authenticated user ID error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get authenticated user ID error: ${e.message}", e)
            null
        }
    }

    private suspend fun getAccessToken(): String? {
        return try {
            supabaseClient.auth.currentSessionOrNull()?.accessToken
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get access token error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get access token error: ${e.message}", e)
            null
        }
    }

    suspend fun getUserRoleFromDatabase(userId: String): String? {
        return try {
            val response = supabaseClient.from("profiles")
                .select { filter { eq("id", userId) } }
                .decodeList<Map<String, String>>()
            response.firstOrNull()?.get("role")
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            null
        } catch (e: SerializationException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            null
        }
    }

    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? {
        return try {
            val response = supabaseClient.from("profiles")
                .select { filter { eq("id", userId) } }
                .decodeList<Map<String, String>>()

            response.firstOrNull()?.let { profileData ->
                UserProfile(
                    id = profileData["id"] ?: "",
                    username = profileData["username"]
                        ?: emailToUsername(profileData["email"] ?: ""),
                    fullName = profileData["full_name"] ?: "",
                    storeName = profileData["store_name"] ?: "",
                    email = profileData["email"] ?: "",
                    role = profileData["role"] ?: "store_owner",
                    createdAt = profileData["created_at"] ?: "",
                    updatedAt = profileData["updated_at"] ?: ""
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get user profile error: ${e.message}", e)
            null
        } catch (e: SerializationException) {
            Log.e(TAG, "Get user profile error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get user profile error: ${e.message}", e)
            null
        }
    }

    suspend fun getUserProfile(userId: String): UserProfile? = getUserProfileFromDatabase(userId)

    suspend fun isEmailTaken(email: String): Boolean {
        val taken = supabaseClient.postgrest.rpc(
            function = "check_email_taken",
            parameters = buildJsonObject { put("p_email", email) }
        ).decodeAs<Boolean>()
        return taken
    }

    suspend fun isUsernameTaken(username: String): Boolean {
        val taken = supabaseClient.postgrest.rpc(
            function = "check_username_taken",
            parameters = buildJsonObject { put("p_username", username) }
        ).decodeAs<Boolean>()
        return taken
    }

    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> {
        return try {
            val update = mapOf("full_name" to newName, "store_name" to newName)
            supabaseClient.from("profiles")
                .update(update) { filter { eq("id", userId) } }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updateProfileName", e)
        } catch (e: IOException) {
            handleError("updateProfileName", e)
        }
    }

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Boolean> {
        return try {
            val user = getCurrentUser() ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val signInResult = signIn(user.username, currentPassword)
            if (signInResult.isFailure) {
                return Result.failure(DataRepositoryException("Current password is incorrect"))
            }

            supabaseClient.auth.updateUser { password = newPassword }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("changePassword", e)
        } catch (e: IOException) {
            handleError("changePassword", e)
        }
    }

    // ============ E-WALLET ACCOUNTS ============

    suspend fun addEWalletAccount(
        name: String,
        accountNumber: String,
        walletType: String
    ): Result<EWalletAccount> {
        return try {
            val userId = supabaseClient.auth.currentSessionOrNull()?.user?.id
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (!profileExists(userId)) {
                return Result.failure(DataRepositoryException("User profile not found. Please re-login."))
            }

            insertAccount(userId, name, accountNumber, walletType)
            val account = fetchAccount(userId, accountNumber)
                ?: return Result.failure(DataRepositoryException("Failed to retrieve created account"))

            Result.success(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("addEWalletAccount", e, mapAddAccountError(e))
        } catch (e: SerializationException) {
            handleError("addEWalletAccount", e, mapAddAccountError(e))
        } catch (e: IOException) {
            handleError("addEWalletAccount", e, mapAddAccountError(e))
        }
    }

    private suspend fun profileExists(userId: String): Boolean {
        val profileCheck = supabaseClient.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeList<Map<String, String>>()
        return profileCheck.isNotEmpty()
    }

    private suspend fun insertAccount(
        userId: String, name: String, accountNumber: String, walletType: String
    ) {
        val account = mapOf(
            "user_id" to userId,
            "name" to name,
            "account_number" to accountNumber,
            "wallet_type" to walletType
        )
        supabaseClient.from("e_wallet_accounts").insert(account)
    }

    private suspend fun fetchAccount(userId: String, accountNumber: String): EWalletAccount? {
        val response = supabaseClient.from("e_wallet_accounts")
            .select {
                filter { eq("user_id", userId) }
                filter { eq("account_number", accountNumber) }
            }
            .decodeList<Map<String, String>>()
        val data = response.firstOrNull() ?: return null
        return EWalletAccount(
            id = data["id"] ?: "",
            userId = data["user_id"] ?: "",
            name = data["name"] ?: "",
            accountNumber = data["account_number"] ?: "",
            walletType = data["wallet_type"] ?: "",
            createdAt = data["created_at"] ?: ""
        )
    }

    private fun mapAddAccountError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("duplicate key") || message.contains("duplicate") ->
                "Account number already exists for this wallet"
            message.contains("foreign key") ->
                "User profile not found. Please re-login."
            message.contains("permission") || message.contains("policy") ->
                "Permission denied. Please re-login."
            message.contains("auth") || message.contains("authentication") ->
                "Authentication error. Please re-login."
            else -> "Failed to add account: ${error.message}"
        }
    }

    suspend fun getEWalletAccounts(): Result<List<EWalletAccount>> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val response = supabaseClient.from("e_wallet_accounts")
                .select { filter { eq("user_id", userId) } }
                .decodeList<Map<String, String>>()

            Result.success(response.map { toEWalletAccount(it) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("getEWalletAccounts", e)
        } catch (e: SerializationException) {
            handleError("getEWalletAccounts", e)
        } catch (e: IOException) {
            handleError("getEWalletAccounts", e)
        }
    }

    private fun toEWalletAccount(item: Map<String, String>) = EWalletAccount(
        id = item["id"] ?: "",
        userId = item["user_id"] ?: "",
        name = item["name"] ?: "",
        accountNumber = item["account_number"] ?: "",
        walletType = item["wallet_type"] ?: "",
        createdAt = item["created_at"] ?: ""
    )

    suspend fun updateEWalletAccount(
        accountId: String, name: String, accountNumber: String, walletType: String
    ): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val update = mapOf(
                "name" to name,
                "account_number" to accountNumber,
                "wallet_type" to walletType
            )
            supabaseClient.from("e_wallet_accounts")
                .update(update) {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updateEWalletAccount", e)
        } catch (e: IOException) {
            handleError("updateEWalletAccount", e)
        }
    }

    suspend fun updateEWalletAccountName(accountId: String, name: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val update = mapOf("name" to name)
            supabaseClient.from("e_wallet_accounts")
                .update(update) {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updateEWalletAccountName", e)
        } catch (e: IOException) {
            handleError("updateEWalletAccountName", e)
        }
    }

    suspend fun deleteEWalletAccount(accountId: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (checkIfAccountHasTransactions(accountId)) {
                return Result.failure(DataRepositoryException("Cannot delete account with transaction history"))
            }

            supabaseClient.from("e_wallet_accounts")
                .delete {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("deleteEWalletAccount", e)
        } catch (e: IOException) {
            handleError("deleteEWalletAccount", e)
        }
    }

    suspend fun getTransactionsByEWalletAccount(accountId: String): Result<List<Transaction>> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (!accountExists(accountId, userId)) {
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))
            }

            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val transactions = fetchTransactionsForAccount(token, accountId)
            Result.success(transactions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DataRepositoryException) {
            handleError("getTransactionsByEWalletAccount", e, e.message)
        } catch (e: RestException) {
            handleError("getTransactionsByEWalletAccount", e)
        } catch (e: JSONException) {
            handleError("getTransactionsByEWalletAccount", e, "Failed to load transactions: unexpected server response.")
        } catch (e: IOException) {
            handleError("getTransactionsByEWalletAccount", e)
        }
    }

    private suspend fun accountExists(accountId: String, userId: String): Boolean {
        val check = supabaseClient.from("e_wallet_accounts")
            .select {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            .decodeList<Map<String, String>>()
        return check.isNotEmpty()
    }

    private suspend fun fetchTransactionsForAccount(
        token: String, accountId: String
    ): List<Transaction> {
        val url = "$SUPABASE_URL/rest/v1/transactions?account_id=eq.$accountId"
        val response = httpClient.get(url) {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
            }
        }

        if (response.status.value !in 200..299) {
            val errorBody = response.bodyAsText()
            throw DataRepositoryException("Failed to fetch transactions: $errorBody")
        }

        val jsonArray = JSONArray(response.bodyAsText())
        val transactions = mutableListOf<Transaction>()

        for (i in 0 until jsonArray.length()) {
            transactions.add(parseTransactionJson(jsonArray.getJSONObject(i)))
        }
        return transactions
    }

    private fun parseTransactionJson(item: JSONObject) = Transaction(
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

    suspend fun checkIfAccountHasTransactions(accountId: String): Boolean {
        return try {
            val result = getTransactionsByEWalletAccount(accountId)
            result.isSuccess && !result.getOrNull().isNullOrEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "checkIfAccountHasTransactions error: ${e.message}", e)
            true
        } catch (e: IOException) {
            Log.e(TAG, "checkIfAccountHasTransactions error: ${e.message}", e)
            true
        }
    }

    @Deprecated("Use deleteEWalletAccount instead", ReplaceWith("deleteEWalletAccount(accountId)"))
    suspend fun archiveEWalletAccount(accountId: String): Result<Boolean> =
        deleteEWalletAccount(accountId)

    // ============ FEE SETUP ============

    // ✅ NEW: bundled input for insertFeeTier — fixes 6-param warning
    private data class FeeTierInput(
        val userId: String,
        val minAmount: Double,
        val maxAmount: Double,
        val feeAmount: Double,
        val discountPercent: Double
    )

    suspend fun saveFeeTier(
        minAmount: Double,
        maxAmount: Double,
        feeAmount: Double,
        discountPercent: Double = 0.0
    ): Result<FeeSetup> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val input = FeeTierInput(userId, minAmount, maxAmount, feeAmount, discountPercent)
            insertFeeTier(token, input)
            delay(500)

            val tier = fetchFeeTier(token, userId, minAmount, maxAmount)
                ?: return Result.failure(DataRepositoryException("Fee tier created but not found when fetching"))

            Result.success(tier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DataRepositoryException) {
            handleError("saveFeeTier", e, e.message)
        } catch (e: RestException) {
            handleError("saveFeeTier", e)
        } catch (e: IOException) {
            handleError("saveFeeTier", e)
        }
    }

    // ✅ FIXED: 6 params → 2 (token + FeeTierInput)
    private suspend fun insertFeeTier(token: String, input: FeeTierInput) {
        val requestBody = """
            {
            "user_id":"${input.userId}",
            "min_amount":${input.minAmount},
            "max_amount":${input.maxAmount},
            "fee_amount":${input.feeAmount},
            "discount_percent":${input.discountPercent}
            }
        """.trimIndent()

        val insertResponse = httpClient.post("$SUPABASE_URL/rest/v1/fee_setup") {
            contentType(ContentType.Application.Json)
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
            }
            setBody(requestBody)
        }

        if (insertResponse.status.value !in 200..299) {
            val errorBody = insertResponse.bodyAsText()
            throw DataRepositoryException("Failed to insert: $errorBody")
        }
    }

    private suspend fun fetchFeeTier(
        token: String, userId: String, minAmount: Double, maxAmount: Double
    ): FeeSetup? {
        val url = "$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId&min_amount=eq.$minAmount&max_amount=eq.$maxAmount"
        val response = httpClient.get(url) {
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
            }
        }
        val jsonArray = JSONArray(response.bodyAsText())
        if (jsonArray.length() == 0) return null
        return parseFeeSetup(jsonArray.getJSONObject(0))
    }

    private fun parseFeeSetup(data: JSONObject) = FeeSetup(
        id = data.optString("id", ""),
        userId = data.optString("user_id", ""),
        minAmount = data.optDouble("min_amount", 0.0),
        maxAmount = data.optDouble("max_amount", 0.0),
        feeAmount = data.optDouble("fee_amount", 0.0),
        discountPercent = data.optDouble("discount_percent", 0.0),
        createdAt = data.optString("created_at", ""),
        updatedAt = data.optString("updated_at", "")
    )

    suspend fun getFeeTiers(): Result<List<FeeSetup>> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val url = "$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId"
            val response = httpClient.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }
            val jsonArray = JSONArray(response.bodyAsText())
            val feeTiers = mutableListOf<FeeSetup>()
            for (i in 0 until jsonArray.length()) {
                feeTiers.add(parseFeeSetup(jsonArray.getJSONObject(i)))
            }
            Result.success(feeTiers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("getFeeTiers", e)
        } catch (e: JSONException) {
            handleError("getFeeTiers", e, "Failed to load fee tiers: unexpected server response.")
        } catch (e: IOException) {
            handleError("getFeeTiers", e)
        }
    }

    suspend fun updateFeeTier(
        tierId: String,
        minAmount: Double,
        maxAmount: Double,
        feeAmount: Double,
        discountPercent: Double = 0.0
    ): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val requestBody = """
                {
                "min_amount":$minAmount,
                "max_amount":$maxAmount,
                "fee_amount":$feeAmount,
                "discount_percent":$discountPercent
                }
            """.trimIndent()

            val url = "$SUPABASE_URL/rest/v1/fee_setup?id=eq.$tierId"
            val response = httpClient.patch(url) {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
                setBody(requestBody)
            }

            if (response.status.value !in 200..299) {
                val errorBody = response.bodyAsText()
                return Result.failure(DataRepositoryException("Failed to update: $errorBody"))
            }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updateFeeTier", e)
        } catch (e: IOException) {
            handleError("updateFeeTier", e)
        }
    }

    suspend fun deleteFeeTier(tierId: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val url = "$SUPABASE_URL/rest/v1/fee_setup?id=eq.$tierId"
            val response = httpClient.delete(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
            }

            if (response.status.value !in 200..299) {
                val errorBody = response.bodyAsText()
                return Result.failure(DataRepositoryException("Failed to delete: $errorBody"))
            }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("deleteFeeTier", e)
        } catch (e: IOException) {
            handleError("deleteFeeTier", e)
        }
    }

    suspend fun calculateFee(amount: Double): FeeCalculationResult {
        return try {
            val tiers = getFeeTiers().getOrNull() ?: emptyList()
            calculateFeeFromTiers(tiers, amount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "calculateFee error: ${e.message}", e)
            FeeCalculationResult(
                fee = 0.0, tier = null, message = "Error: ${e.message}",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )
        } catch (e: IOException) {
            Log.e(TAG, "calculateFee error: ${e.message}", e)
            FeeCalculationResult(
                fee = 0.0, tier = null, message = "Error: $CONNECTION_ERROR",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )
        }
    }

    private fun calculateFeeFromTiers(tiers: List<FeeSetup>, amount: Double): FeeCalculationResult {
        if (tiers.isEmpty()) {
            return FeeCalculationResult(
                fee = 0.0, tier = null, message = "No fee tiers configured",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )
        }

        val matchingTier = tiers.find { amount >= it.minAmount && amount <= it.maxAmount }
            ?: return FeeCalculationResult(
                fee = 0.0, tier = null, message = "No fee tier for ₱$amount",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )

        val originalFee = matchingTier.feeAmount
        val discountPercent = matchingTier.discountPercent
        val discountAmount = if (discountPercent > 0) originalFee * discountPercent / 100.0 else 0.0
        val finalFee = originalFee - discountAmount

        return FeeCalculationResult(
            fee = finalFee,
            tier = FeeTier(
                minAmount = matchingTier.minAmount,
                maxAmount = matchingTier.maxAmount,
                fee = matchingTier.feeAmount,
                discountPercent = discountPercent
            ),
            message = if (discountPercent > 0) {
                "Fee: ₱$finalFee (₱$originalFee - ${discountPercent}% discount)"
            } else {
                "Fee: ₱$finalFee"
            },
            originalFee = originalFee,
            discountAmount = discountAmount,
            discountPercent = discountPercent
        )
    }

    suspend fun hasFeeTiers(): Boolean {
        return try {
            val tiers = getFeeTiers().getOrNull() ?: emptyList()
            tiers.isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "hasFeeTiers error: ${e.message}", e)
            false
        } catch (e: IOException) {
            Log.e(TAG, "hasFeeTiers error: ${e.message}", e)
            false
        }
    }

    suspend fun checkDuplicateReference(referenceNumber: String): Boolean {
        return try {
            val response = supabaseClient.from("transactions")
                .select { filter { eq("reference_number", referenceNumber) } }
                .decodeList<Map<String, String>>()
            response.isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Check duplicate reference error: ${e.message}", e)
            false
        } catch (e: SerializationException) {
            Log.e(TAG, "Check duplicate reference error: ${e.message}", e)
            false
        } catch (e: IOException) {
            Log.e(TAG, "Check duplicate reference error: ${e.message}", e)
            false
        }
    }

    // ============ TRANSACTIONS ============

    // ✅ NEW: bundled payload for buildTransactionJson — fixes 6-param warning
    private data class TransactionInsertPayload(
        val accountId: String,
        val referenceNumber: String,
        val customerName: String,
        val customerPhone: String,
        val amount: Double,
        val serviceFee: Double,
        val transactionType: String,
        val walletType: String,
        val receiptImageUrl: String,
        val dateTime: String?
    )

    suspend fun saveTransaction(
        accountId: String,
        ocrResult: OCRResult,
        walletType: String,
        receiptImageUrl: String = "",
        manualFee: Double? = null
    ): Result<Transaction> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (checkDuplicateReference(ocrResult.referenceNumber)) {
                Log.e(TAG, "DUPLICATE REFERENCE DETECTED: ${ocrResult.referenceNumber}")
                return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
            }

            if (!accountExists(accountId, userId)) {
                return Result.failure(DataRepositoryException("Account not found or does not belong to user"))
            }

            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            val feeData = computeFeeData(ocrResult.amount, manualFee)
            val transactionDateTime = parseOcrDateTime(ocrResult.dateTime)
            val payload = TransactionInsertPayload(
                accountId = accountId,
                referenceNumber = ocrResult.referenceNumber,
                customerName = ocrResult.customerName,
                customerPhone = ocrResult.customerPhone,
                amount = ocrResult.amount,
                serviceFee = feeData.finalFee,
                transactionType = ocrResult.transactionType,
                walletType = walletType,
                receiptImageUrl = receiptImageUrl,
                dateTime = transactionDateTime
            )
            val jsonString = buildTransactionJson(payload)

            val insertResponse = insertTransaction(token, jsonString)
            if (insertResponse.status.value !in 200..299) {
                val errorBody = insertResponse.bodyAsText()
                if (errorBody.contains("duplicate key") || errorBody.contains("reference_number")) {
                    return Result.failure(DataRepositoryException("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
                }
                return Result.failure(DataRepositoryException("Failed to insert: $errorBody"))
            }

            val responseBody = insertResponse.bodyAsText()
            val transactionData = parseInsertedTransaction(responseBody)
                ?: fetchFallbackTransaction(accountId, ocrResult.referenceNumber)
                ?: return Result.failure(DataRepositoryException("Transaction created but not found"))

            Result.success(transactionData)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DataRepositoryException) {
            handleError("saveTransaction", e, e.message)
        } catch (e: RestException) {
            handleError("saveTransaction", e)
        } catch (e: JSONException) {
            handleError("saveTransaction", e, "Failed to save transaction: unexpected server response.")
        } catch (e: IOException) {
            handleError("saveTransaction", e)
        }
    }

    private data class FeeData(
        val finalFee: Double,
        val originalFee: Double,
        val discountAmount: Double,
        val discountPercent: Double
    )

    private suspend fun computeFeeData(amount: Double, manualFee: Double?): FeeData {
        if (manualFee != null && manualFee > 0) {
            return FeeData(manualFee, 0.0, 0.0, 0.0)
        }
        if (amount <= 0) return FeeData(0.0, 0.0, 0.0, 0.0)

        val feeResult = calculateFee(amount)
        return if (feeResult.tier != null) {
            FeeData(feeResult.fee, feeResult.originalFee, feeResult.discountAmount, feeResult.discountPercent)
        } else {
            FeeData(0.0, 0.0, 0.0, 0.0)
        }
    }

    private fun parseOcrDateTime(rawDateTime: String): String? {
        if (rawDateTime.isEmpty()) return null

        val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
        val utcDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val dateFormats = listOf(
            "MMM dd, yyyy hh:mma", "MMM dd, yyyy hh:mm a", "MMM d, yyyy hh:mma",
            "MMM d, yyyy hh:mm a", "MMM dd, yyyy hh:mm:ss a", "MMM d, yyyy hh:mm:ss a",
            "MMM dd, yyyy HH:mm", "MMM d, yyyy HH:mm", "MM/dd/yyyy hh:mm a",
            "MM/dd/yyyy HH:mm", "dd/MM/yyyy hh:mm a", "dd/MM/yyyy HH:mm",
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss"
        )

        for (format in dateFormats) {
            try {
                val parser = SimpleDateFormat(format, Locale.US).apply { timeZone = phTimeZone }
                val date = parser.parse(rawDateTime) ?: continue
                val formatted = utcDateFormat.format(date)
                Log.d(TAG, "✅ OCR Date parsed: $formatted")
                return formatted
            } catch (_: java.text.ParseException) { }
        }
        return null
    }

    // ✅ FIXED: 6 params → 1 (payload)
    private fun buildTransactionJson(payload: TransactionInsertPayload): String {
        val nowUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        return buildString {
            append("{")
            append("\"account_id\":\"${payload.accountId}\",")
            append("\"reference_number\":\"${escapeJson(payload.referenceNumber)}\",")
            append("\"customer_name\":\"${escapeJson(payload.customerName)}\",")
            append("\"customer_phone\":\"${escapeJson(payload.customerPhone)}\",")
            append("\"amount\":${payload.amount},")
            append("\"service_fee\":${payload.serviceFee},")
            append("\"transaction_type\":\"${escapeJson(payload.transactionType)}\",")
            if (payload.dateTime != null) append("\"date_time\":\"${payload.dateTime}\",")
            else append("\"date_time\":null,")
            append("\"is_delivered\":false,")
            append("\"wallet_type\":\"${payload.walletType}\",")
            append("\"receipt_image_url\":\"${payload.receiptImageUrl}\",")
            append("\"status\":\"completed\",")
            append("\"printed_at\":null,")
            append("\"created_at\":\"$nowUtc\"")
            append("}")
        }
    }

    private suspend fun insertTransaction(token: String, jsonString: String) =
        httpClient.post("$SUPABASE_URL/rest/v1/transactions") {
            contentType(ContentType.Application.Json)
            headers {
                append(HttpHeaders.Authorization, "Bearer $token")
                append("apikey", SUPABASE_KEY)
                append("Prefer", "return=representation")
            }
            setBody(jsonString)
        }

    private fun parseInsertedTransaction(responseBody: String): Transaction? {
        return try {
            val jsonArray = JSONArray(responseBody)
            if (jsonArray.length() > 0) {
                val obj = jsonArray.getJSONObject(0)
                Transaction(
                    id = obj.optString("id", ""),
                    accountId = obj.optString("account_id", ""),
                    referenceNumber = obj.optString("reference_number", ""),
                    customerName = obj.optString("customer_name", ""),
                    customerPhone = obj.optString("customer_phone", ""),
                    amount = obj.optDouble("amount", 0.0),
                    serviceFee = obj.optDouble("service_fee", 0.0),
                    transactionType = obj.optString("transaction_type", ""),
                    dateTime = obj.optString("date_time", ""),
                    isDelivered = obj.optBoolean("is_delivered", false),
                    walletType = obj.optString("wallet_type", ""),
                    receiptImageUrl = obj.optString("receipt_image_url", ""),
                    printedAt = obj.optString("printed_at", ""),
                    status = obj.optString("status", "completed")
                )
            } else null
        } catch (_: JSONException) { null }
    }

    private suspend fun fetchFallbackTransaction(
        accountId: String, referenceNumber: String
    ): Transaction? {
        val response = supabaseClient.from("transactions")
            .select {
                filter { eq("reference_number", referenceNumber) }
                filter { eq("account_id", accountId) }
            }
            .decodeList<Map<String, String>>()
        val data = response.firstOrNull() ?: return null
        return Transaction(
            id = data["id"] ?: "",
            accountId = data["account_id"] ?: "",
            referenceNumber = data["reference_number"] ?: "",
            customerName = data["customer_name"] ?: "",
            customerPhone = data["customer_phone"] ?: "",
            amount = data["amount"]?.toDoubleOrNull() ?: 0.0,
            serviceFee = data["service_fee"]?.toDoubleOrNull() ?: 0.0,
            transactionType = data["transaction_type"] ?: "",
            dateTime = data["date_time"] ?: "",
            isDelivered = data["is_delivered"]?.toBoolean() ?: false,
            walletType = data["wallet_type"] ?: "",
            receiptImageUrl = data["receipt_image_url"] ?: "",
            printedAt = data["printed_at"] ?: "",
            status = data["status"] ?: "completed"
        )
    }

    private fun escapeJson(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")

    suspend fun getTransactions(
        startDate: String? = null,
        endDate: String? = null,
        walletType: String? = null,
        searchQuery: String? = null
    ): Result<List<TransactionResponse>> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val accountIds = getAccountIdsForUser(userId)
            if (accountIds.isEmpty()) return Result.success(emptyList())

            val token = getAccessToken()
                ?: return Result.failure(DataRepositoryException("Not authenticated"))

            var transactions = fetchAllTransactionsForAccounts(token, accountIds)
            transactions = applyTransactionFilters(transactions, startDate, endDate, walletType, searchQuery)
            Result.success(transactions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("getTransactions", e)
        } catch (e: JSONException) {
            handleError("getTransactions", e, "Failed to load transactions: unexpected server response.")
        } catch (e: IOException) {
            handleError("getTransactions", e)
        }
    }

    private suspend fun getAccountIdsForUser(userId: String): List<String> {
        val accounts = supabaseClient.from("e_wallet_accounts")
            .select { filter { eq("user_id", userId) } }
            .decodeList<Map<String, String>>()
        return accounts.map { it["id"] ?: "" }
    }

    private suspend fun fetchAllTransactionsForAccounts(
        token: String, accountIds: List<String>
    ): MutableList<TransactionResponse> {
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
            val accountId = item.optString("account_id", "")
            if (accountIds.contains(accountId)) {
                transactions.add(parseTransactionResponseJson(item, accountId))
            }
        }
        return transactions
    }

    private fun parseTransactionResponseJson(item: JSONObject, accountId: String) =
        TransactionResponse(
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
        )

    private fun applyTransactionFilters(
        transactions: MutableList<TransactionResponse>,
        startDate: String?,
        endDate: String?,
        walletType: String?,
        searchQuery: String?
    ): MutableList<TransactionResponse> {
        var filtered = transactions

        if (walletType != null) {
            filtered = filtered.filter { it.wallet_type == walletType }.toMutableList()
        }
        if (startDate != null) {
            filtered = filtered.filter { it.date_time >= startDate }.toMutableList()
        }
        if (endDate != null) {
            filtered = filtered.filter { it.date_time <= endDate }.toMutableList()
        }
        if (!searchQuery.isNullOrEmpty()) {
            val lowerQuery = searchQuery.lowercase()
            filtered = filtered.filter { transaction ->
                transaction.reference_number.lowercase().contains(lowerQuery) ||
                        (transaction.customer_name?.lowercase()?.contains(lowerQuery) ?: false) ||
                        transaction.wallet_type.lowercase().contains(lowerQuery)
            }.toMutableList()
        }
        return filtered
    }

    suspend fun getCustomerNameByPhoneAndWallet(phone: String, walletType: String): String? {
        return try {
            if (phone.isBlank() || walletType.isBlank()) return null

            val result = getTransactions(walletType = walletType)
            if (result.isFailure) return null

            val transactions = result.getOrNull() ?: return null
            transactions.firstOrNull { tx ->
                tx.customer_phone == phone &&
                        tx.wallet_type.equals(walletType, ignoreCase = true) &&
                        !tx.customer_name.isNullOrBlank() &&
                        tx.customer_name != "UnknownCustomer"
            }?.customer_name
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "getCustomerNameByPhoneAndWallet error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "getCustomerNameByPhoneAndWallet error: ${e.message}", e)
            null
        }
    }

    suspend fun updatePrintedAt(transactionId: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (!transactionBelongsToUser(transactionId, userId)) {
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            }

            val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())

            supabaseClient.from("transactions")
                .update(mapOf("printed_at" to now, "status" to "completed")) {
                    filter { eq("id", transactionId) }
                }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updatePrintedAt", e)
        } catch (e: IOException) {
            handleError("updatePrintedAt", e)
        }
    }

    private suspend fun transactionBelongsToUser(transactionId: String, userId: String): Boolean {
        val txCheck = supabaseClient.from("transactions")
            .select { filter { eq("id", transactionId) } }
            .decodeList<Map<String, String>>()

        if (txCheck.isEmpty()) return false

        val accountId = txCheck.first()["account_id"] ?: return false
        val accountCheck = supabaseClient.from("e_wallet_accounts")
            .select {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            .decodeList<Map<String, String>>()

        return accountCheck.isNotEmpty()
    }

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            if (!transactionBelongsToUser(transactionId, userId)) {
                return Result.failure(DataRepositoryException("Transaction not found or unauthorized"))
            }

            supabaseClient.from("transactions")
                .update(mapOf("status" to status)) {
                    filter { eq("id", transactionId) }
                }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("updateTransactionStatus", e)
        } catch (e: IOException) {
            handleError("updateTransactionStatus", e)
        }
    }

    // ============ INCOME SUMMARY ============

    suspend fun getIncomeSummary(): Result<IncomeSummary> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.success(IncomeSummary())

            val userAccountIds = getAccountIdsForUser(userId)
            if (userAccountIds.isEmpty()) return Result.success(IncomeSummary())

            val userTransactions = fetchUserTransactions(userAccountIds)
            if (userTransactions.isEmpty()) return Result.success(IncomeSummary())

            val summary = computeIncomeSummary(userTransactions)
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get income summary error: ${e.message}", e)
            Result.success(IncomeSummary())
        } catch (e: SerializationException) {
            Log.e(TAG, "Get income summary error: ${e.message}", e)
            Result.success(IncomeSummary())
        } catch (e: IOException) {
            Log.e(TAG, "Get income summary error: ${e.message}", e)
            Result.success(IncomeSummary())
        }
    }

    private suspend fun fetchUserTransactions(
        userAccountIds: List<String>
    ): List<Map<String, String>> {
        val allTransactions = supabaseClient.from("transactions")
            .select { order("created_at", Order.DESCENDING) }
            .decodeList<Map<String, String>>()
        return allTransactions.filter { userAccountIds.contains(it["account_id"] ?: "") }
    }

    private fun computeIncomeSummary(userTransactions: List<Map<String, String>>): IncomeSummary {
        val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
        val utcTimeZone = TimeZone.getTimeZone("UTC")
        val nowPH = Calendar.getInstance(phTimeZone).time

        val todayStart = startOfDay(phTimeZone, nowPH)
        val weekStart = startOfWeek(phTimeZone, nowPH)
        val monthStart = startOfMonth(phTimeZone, nowPH)
        val yearStart = startOfYear(phTimeZone, nowPH)

        val accumulator = IncomeAccumulator()
        val dateFormats = buildUtcDateFormats(utcTimeZone)

        for (item in userTransactions) {
            val amount = item["amount"]?.toDoubleOrNull() ?: 0.0
            val serviceFee = item["service_fee"]?.toDoubleOrNull() ?: 0.0
            val transactionType = item["transaction_type"] ?: ""
            val createdAt = item["created_at"] ?: ""

            val txMillis = parseDateToMillis(createdAt, dateFormats) ?: continue

            if (transactionType == "cash-in") {
                accumulator.cashInAmount += amount
                accumulator.cashInCount++
            } else if (transactionType == "cash-out") {
                accumulator.cashOutAmount += amount
                accumulator.cashOutCount++
            }
            accumulator.totalCount++
            accumulator.totalFees += serviceFee

            if (txMillis >= todayStart) accumulator.dailyFees += serviceFee
            if (txMillis >= weekStart) accumulator.weeklyFees += serviceFee
            if (txMillis >= monthStart) accumulator.monthlyFees += serviceFee
            if (txMillis >= yearStart) accumulator.yearlyFees += serviceFee
        }

        return accumulator.toIncomeSummary()
    }

    private class IncomeAccumulator {
        var cashInAmount = 0.0
        var cashOutAmount = 0.0
        var totalFees = 0.0
        var totalCount = 0
        var cashInCount = 0
        var cashOutCount = 0
        var dailyFees = 0.0
        var weeklyFees = 0.0
        var monthlyFees = 0.0
        var yearlyFees = 0.0

        fun toIncomeSummary() = IncomeSummary(
            dailyIncome = dailyFees,
            weeklyIncome = weeklyFees,
            monthlyIncome = monthlyFees,
            yearlyIncome = yearlyFees,
            totalTransactions = totalCount,
            cashInCount = cashInCount,
            cashOutCount = cashOutCount,
            totalAmount = cashInAmount + cashOutAmount,
            cashInAmount = cashInAmount,
            cashOutAmount = cashOutAmount,
            serviceFeesTotal = totalFees
        )
    }

    private fun startOfDay(zone: TimeZone, now: Date): Long =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun startOfWeek(zone: TimeZone, now: Date): Long =
        Calendar.getInstance(zone).apply {
            time = now
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun startOfMonth(zone: TimeZone, now: Date): Long =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun startOfYear(zone: TimeZone, now: Date): Long =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun buildUtcDateFormats(utcTimeZone: TimeZone): List<SimpleDateFormat> = listOf(
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    )

    private fun parseDateToMillis(raw: String, formats: List<SimpleDateFormat>): Long? {
        for (format in formats) {
            try {
                return format.parse(raw)?.time
            } catch (_: java.text.ParseException) { }
        }
        return null
    }

    // ============ FREQUENT CUSTOMERS ============

    suspend fun getFrequentCustomers(minTransactions: Int = 2): Result<List<FrequentCustomer>> {
        return try {
            val userId = getAuthenticatedUserId()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))

            val transactionsResult = getTransactions()
            if (transactionsResult.isFailure) {
                return Result.failure(
                    transactionsResult.exceptionOrNull() ?: DataRepositoryException("Failed to load transactions")
                )
            }

            val transactions = transactionsResult.getOrNull() ?: emptyList()
            val frequentCustomers = computeFrequentCustomers(transactions, minTransactions)
            Result.success(frequentCustomers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            handleError("getFrequentCustomers", e)
        } catch (e: SerializationException) {
            handleError("getFrequentCustomers", e)
        } catch (e: IOException) {
            handleError("getFrequentCustomers", e)
        }
    }

    private fun computeFrequentCustomers(
        transactions: List<TransactionResponse>,
        minTransactions: Int
    ): List<FrequentCustomer> {
        val grouped = transactions.groupBy { tx ->
            val phone = tx.customer_phone?.trim().orEmpty()
            val name = tx.customer_name?.trim().orEmpty()
            if (phone.isNotEmpty()) "phone:$phone" else "name:${name.lowercase()}"
        }

        return grouped
            .filter { (_, txs) -> txs.size >= minTransactions }
            .map { (_, txs) -> buildFrequentCustomer(txs) }
            .sortedWith(
                compareByDescending<FrequentCustomer> { it.transactionCount }
                    .thenByDescending { it.totalServiceFees }
                    .thenByDescending { it.lastTransactionDate }
            )
    }

    private fun buildFrequentCustomer(txs: List<TransactionResponse>): FrequentCustomer {
        val sortedTxs = txs.sortedByDescending { it.created_at ?: "" }
        val latest = sortedTxs.first()

        val walletTypes = txs.map { it.wallet_type.trim() }.filter { it.isNotEmpty() }.distinct()

        var totalCashIn = 0.0
        var totalCashOut = 0.0
        var totalFees = 0.0

        txs.forEach { tx ->
            when (tx.transaction_type) {
                "cash-in" -> totalCashIn += tx.amount
                "cash-out" -> totalCashOut += tx.amount
            }
            totalFees += tx.service_fee
        }

        val bestName = sortedTxs.firstOrNull { !it.customer_name.isNullOrBlank() }?.customer_name
            ?: latest.customer_name ?: "Unknown Customer"
        val bestPhone = sortedTxs.firstOrNull { !it.customer_phone.isNullOrBlank() }?.customer_phone
            ?: latest.customer_phone ?: ""

        return FrequentCustomer(
            customerName = bestName,
            customerPhone = bestPhone,
            walletTypes = walletTypes,
            transactionCount = txs.size,
            totalCashIn = totalCashIn,
            totalCashOut = totalCashOut,
            totalServiceFees = totalFees,
            lastTransactionDate = latest.created_at ?: "",
            lastTransactionId = latest.id
        )
    }
}