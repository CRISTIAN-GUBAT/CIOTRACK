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
import io.ktor.client.call.body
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

class TransactionRepository(private val context: Context) {

    companion object {
        private const val TAG = "TransactionRepository"
        private const val SUPABASE_URL = "https://femfvubxipfnbcbzwkzw.supabase.co"
        private const val SUPABASE_KEY = "sb_publishable_8aA-3JiaRoptIDNHkWzErA_itiBYkF_"
        private const val INTERNAL_DOMAIN = "@ciotrack.com"
    }

    private val supabaseClient: SupabaseClient = SupabaseClientManager.getClient()
    private val httpClient = HttpClient()

    // ============ USERNAME <-> EMAIL HELPERS ============

    private fun usernameToEmail(username: String): String {
        return if (username.contains("@")) username else "$username$INTERNAL_DOMAIN"
    }

    private fun emailToUsername(email: String): String {
        return email.substringBefore("@")
    }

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
            error is IOException ->
                "No internet connection. Please check your network."
            else -> "Registration failed: ${error.message}"
        }
    }

    private fun mapOtpVerificationError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("expired", ignoreCase = true) ->
                "OTP expired. Please request a new one."
            message.contains("invalid", ignoreCase = true) ->
                "Invalid OTP. Please check the code."
            error is IOException ->
                "No internet connection. Please check your network."
            else -> "Verification failed: ${error.message}"
        }
    }

    private fun mapLoginError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("Invalid login", ignoreCase = true) ->
                "Invalid username or password."
            message.contains("Email not confirmed", ignoreCase = true) ->
                "Please verify your email first."
            message.contains("rate limit", ignoreCase = true) ->
                "Too many attempts. Please try again later."
            error is IOException ->
                "No internet connection. Please check your network."
            else -> "Login failed: ${error.message}"
        }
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

            val usernameTaken = try {
                isUsernameTaken(username)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestException) {
                Log.e(TAG, "signUp: username check failed: ${e.message}", e)
                return Result.failure(
                    Exception("Could not verify username availability. Please try again.")
                )
            } catch (e: SerializationException) {
                Log.e(TAG, "signUp: username check failed: ${e.message}", e)
                return Result.failure(
                    Exception("Could not verify username availability. Please try again.")
                )
            } catch (e: IOException) {
                Log.e(TAG, "signUp: username check failed: ${e.message}", e)
                return Result.failure(
                    Exception("Could not verify username availability. Please try again.")
                )
            }

            if (usernameTaken) {
                return Result.failure(Exception("USERNAME_TAKEN"))
            }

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

            try {
                supabaseClient.auth.signOut()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestException) {
                // best-effort sign out; ignore
            } catch (e: IOException) {
                // best-effort sign out; ignore
            }

            if (user != null) {
                Log.d(TAG, "signUp: OTP sent. identities=${user.identities?.size ?: 0}")
                Result.success(user)
            } else {
                Log.e(TAG, "signUp: signUpWith returned null")
                Result.failure(Exception("Registration failed. Please try again."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "signUp RestException: ${e.message}", e)
            Result.failure(Exception(mapSignupError(e)))
        } catch (e: SerializationException) {
            Log.e(TAG, "signUp SerializationException: ${e.message}", e)
            Result.failure(Exception(mapSignupError(e)))
        } catch (e: IOException) {
            Log.e(TAG, "signUp IOException: ${e.message}", e)
            Result.failure(Exception(mapSignupError(e)))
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

            try {
                supabaseClient.auth.signOut()
                Log.d(TAG, "verifySignupOtp: Signed out after verification.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestException) {
                Log.w(TAG, "verifySignupOtp: signOut error: ${e.message}")
            } catch (e: IOException) {
                Log.w(TAG, "verifySignupOtp: signOut error: ${e.message}")
            }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "verifySignupOtp RestException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
        } catch (e: SerializationException) {
            Log.e(TAG, "verifySignupOtp SerializationException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
        } catch (e: IOException) {
            Log.e(TAG, "verifySignupOtp IOException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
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
            Log.e(TAG, "resendSignupOtp RestException: ${e.message}", e)
            Result.failure(Exception("Failed to resend OTP: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "resendSignupOtp IOException: ${e.message}", e)
            Result.failure(Exception("Failed to resend OTP: check your connection and try again."))
        }
    }

    suspend fun signIn(username: String, password: String): Result<User> {
        return try {
            Log.d(TAG, "signIn: Attempting login for username='$username'")

            val emailResult = supabaseClient.postgrest.rpc(
                function = "get_email_by_username",
                parameters = buildJsonObject {
                    put("p_username", username)
                }
            ).decodeAs<String>()

            Log.d(TAG, "signIn: RPC returned email='$emailResult'")

            if (emailResult.isNullOrBlank()) {
                Log.e(TAG, "signIn: Username '$username' not found via RPC")
                return Result.failure(Exception("Invalid username or password."))
            }

            supabaseClient.auth.signInWith(Email) {
                this.email = emailResult
                this.password = password
            }

            val session = supabaseClient.auth.currentSessionOrNull()
            val userData = session?.user
                ?: return Result.failure(Exception("Session error. Please try again."))

            val role = getUserRoleFromDatabase(userData.id)
            if (role == "archived") {
                supabaseClient.auth.signOut()
                return Result.failure(
                    Exception("Your account has been archived. Please contact the administrator.")
                )
            }

            val profile = getUserProfileFromDatabase(userData.id)

            val user = User(
                id = userData.id,
                username = profile?.username ?: username,
                fullName = profile?.fullName ?: "",
                storeName = profile?.storeName ?: "",
                email = emailResult,
                role = role ?: "store_owner",
                createdAt = profile?.createdAt ?: "",
                lastLogin = ""
            )

            Log.d(TAG, "signIn: SUCCESS — user=${user.username}")
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "signIn RestException: ${e.message}", e)
            Result.failure(Exception(mapLoginError(e)))
        } catch (e: SerializationException) {
            Log.e(TAG, "signIn SerializationException: ${e.message}", e)
            Result.failure(Exception(mapLoginError(e)))
        } catch (e: IOException) {
            Log.e(TAG, "signIn IOException: ${e.message}", e)
            Result.failure(Exception(mapLoginError(e)))
        }
    }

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
            Log.e(TAG, "sendPasswordResetOtp RestException: ${e.message}", e)
            Result.failure(Exception("Failed to send reset OTP: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "sendPasswordResetOtp IOException: ${e.message}", e)
            Result.failure(Exception("Failed to send reset OTP: check your connection and try again."))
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
            Log.e(TAG, "verifyPasswordResetOtp RestException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
        } catch (e: SerializationException) {
            Log.e(TAG, "verifyPasswordResetOtp SerializationException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
        } catch (e: IOException) {
            Log.e(TAG, "verifyPasswordResetOtp IOException: ${e.message}", e)
            Result.failure(Exception(mapOtpVerificationError(e)))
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
            Log.e(TAG, "updatePassword RestException: ${e.message}", e)
            Result.failure(Exception("Failed to update password: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "updatePassword IOException: ${e.message}", e)
            Result.failure(Exception("Failed to update password: check your connection and try again."))
        }
    }

    // ============ USER LOOKUP ============

    suspend fun getCurrentUser(): User? {
        return try {
            val session = supabaseClient.auth.currentSessionOrNull()
            Log.d(TAG, "getCurrentUser: session=$session")

            val userData = session?.user
            Log.d(TAG, "getCurrentUser: userData=$userData")

            if (userData != null) {
                Log.d(TAG, "getCurrentUser: Auth user ID: ${userData.id}")

                val role = getUserRoleFromDatabase(userData.id)
                val profile = getUserProfileFromDatabase(userData.id)
                Log.d(TAG, "getCurrentUser: role from database=$role")

                val user = User(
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
                Log.d(TAG, "getCurrentUser: returning user=$user")
                user
            } else {
                Log.d(TAG, "getCurrentUser: userData is null")
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get current user error: ${e.message}", e)
            null
        } catch (e: IOException) {
            Log.e(TAG, "Get current user error: ${e.message}", e)
            null
        }
    }

    suspend fun getCurrentUserRole(): String? {
        return try {
            val user = getCurrentUser()
            Log.d(TAG, "getCurrentUserRole: user=$user")
            user?.role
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
            val session = supabaseClient.auth.currentSessionOrNull()
            Log.d(TAG, "getAuthenticatedUserId: session=$session")
            val userId = session?.user?.id
            Log.d(TAG, "getAuthenticatedUserId: userId=$userId")
            userId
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
            val session = supabaseClient.auth.currentSessionOrNull()
            session?.accessToken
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
            Log.d(TAG, "getUserRoleFromDatabase: Getting role for userId=$userId")

            val response = supabaseClient.from("profiles")
                .select {
                    filter {
                        eq("id", userId)
                    }
                }
                .decodeList<Map<String, String>>()

            Log.d(TAG, "getUserRoleFromDatabase: response size=${response.size}")

            if (response.isNotEmpty()) {
                val role = response.first()["role"]
                Log.d(TAG, "getUserRoleFromDatabase: role='$role'")
                return role
            } else {
                Log.w(TAG, "getUserRoleFromDatabase: No profile found for user $userId")
                return null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            return null
        } catch (e: SerializationException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            return null
        } catch (e: IOException) {
            Log.e(TAG, "Get user role error: ${e.message}", e)
            return null
        }
    }

    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? {
        return try {
            Log.d(TAG, "getUserProfileFromDatabase: Getting profile for userId=$userId")
            val response = supabaseClient.from("profiles")
                .select {
                    filter {
                        eq("id", userId)
                    }
                }
                .decodeList<Map<String, String>>()

            val profileData = response.firstOrNull()
            if (profileData != null) {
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
            } else {
                Log.w(TAG, "getUserProfileFromDatabase: No profile found for userId=$userId")
                null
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

    suspend fun getUserProfile(userId: String): UserProfile? {
        return getUserProfileFromDatabase(userId)
    }

    suspend fun isEmailTaken(email: String): Boolean {
        Log.d(TAG, "isEmailTaken: Checking email=$email")
        val taken = supabaseClient.postgrest.rpc(
            function = "check_email_taken",
            parameters = buildJsonObject { put("p_email", email) }
        ).decodeAs<Boolean>()

        Log.d(TAG, "isEmailTaken: email=$email, taken=$taken")
        return taken
    }

    suspend fun isUsernameTaken(username: String): Boolean {
        Log.d(TAG, "isUsernameTaken: Checking username=$username")
        val taken = supabaseClient.postgrest.rpc(
            function = "check_username_taken",
            parameters = buildJsonObject { put("p_username", username) }
        ).decodeAs<Boolean>()

        Log.d(TAG, "isUsernameTaken: username=$username, taken=$taken")
        return taken
    }

    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> {
        return try {
            Log.d(TAG, "updateProfileName: Updating name for $userId to $newName")
            val update = mapOf(
                "full_name" to newName,
                "store_name" to newName
            )

            supabaseClient.from("profiles")
                .update(update) {
                    filter {
                        eq("id", userId)
                    }
                }

            Log.d(TAG, "updateProfileName: Name updated successfully")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Update profile name error: ${e.message}", e)
            Result.failure(Exception("Failed to update profile name: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "Update profile name error: ${e.message}", e)
            Result.failure(Exception("Failed to update profile name: check your connection and try again."))
        }
    }

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Boolean> {
        return try {
            Log.d(TAG, "changePassword: Attempting to change password")

            val user = getCurrentUser()
            if (user == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val signInResult = signIn(user.username, currentPassword)
            if (signInResult.isFailure) {
                return Result.failure(Exception("Current password is incorrect"))
            }

            supabaseClient.auth.updateUser {
                password = newPassword
            }

            Log.d(TAG, "changePassword: Password changed successfully")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Change password error: ${e.message}", e)
            Result.failure(Exception("Failed to change password: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "Change password error: ${e.message}", e)
            Result.failure(Exception("Failed to change password: check your connection and try again."))
        }
    }

    // ============ E-WALLET ACCOUNTS ============

    suspend fun addEWalletAccount(
        name: String,
        accountNumber: String,
        walletType: String
    ): Result<EWalletAccount> {
        return try {
            val authUser = supabaseClient.auth.currentSessionOrNull()?.user
            if (authUser == null) {
                Log.e(TAG, "No authenticated user found")
                return Result.failure(Exception("User not authenticated"))
            }

            val userId = authUser.id
            Log.d(TAG, "Adding account for authenticated user: $userId")
            Log.d(TAG, "Name: $name, Account: $accountNumber, Wallet: $walletType")

            val profileCheck = supabaseClient.from("profiles")
                .select {
                    filter {
                        eq("id", userId)
                    }
                }
                .decodeList<Map<String, String>>()

            if (profileCheck.isEmpty()) {
                Log.e(TAG, "Profile not found for user: $userId")
                return Result.failure(Exception("User profile not found. Please re-login."))
            }

            Log.d(TAG, "Profile found, inserting account")

            val account = mapOf(
                "user_id" to userId,
                "name" to name,
                "account_number" to accountNumber,
                "wallet_type" to walletType
            )

            supabaseClient.from("e_wallet_accounts")
                .insert(account)

            Log.d(TAG, "Account inserted successfully, fetching it")

            val response = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter {
                        eq("user_id", userId)
                    }
                    filter {
                        eq("account_number", accountNumber)
                    }
                }
                .decodeList<Map<String, String>>()

            if (response.isEmpty()) {
                Log.e(TAG, "Account created but not found when fetching")
                return Result.failure(Exception("Failed to retrieve created account"))
            }

            val data = response.first()
            Log.d(TAG, "Account added and retrieved successfully: $data")

            val newAccount = EWalletAccount(
                id = data["id"] ?: "",
                userId = data["user_id"] ?: "",
                name = data["name"] ?: "",
                accountNumber = data["account_number"] ?: "",
                walletType = data["wallet_type"] ?: "",
                createdAt = data["created_at"] ?: ""
            )
            Result.success(newAccount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Add e-wallet account RestException: ${e.message}", e)
            Result.failure(Exception(mapAddAccountError(e)))
        } catch (e: SerializationException) {
            Log.e(TAG, "Add e-wallet account SerializationException: ${e.message}", e)
            Result.failure(Exception("Failed to add account: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Add e-wallet account IOException: ${e.message}", e)
            Result.failure(Exception("Failed to add account: check your connection and try again."))
        }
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
            if (userId == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val response = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter {
                        eq("user_id", userId)
                    }
                }
                .decodeList<Map<String, String>>()

            val accounts = response.map { item ->
                EWalletAccount(
                    id = item["id"] ?: "",
                    userId = item["user_id"] ?: "",
                    name = item["name"] ?: "",
                    accountNumber = item["account_number"] ?: "",
                    walletType = item["wallet_type"] ?: "",
                    createdAt = item["created_at"] ?: ""
                )
            }
            Log.d(TAG, "Loaded ${accounts.size} accounts")
            Result.success(accounts)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get e-wallet accounts error: ${e.message}", e)
            Result.failure(Exception("Failed to load accounts: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "Get e-wallet accounts error: ${e.message}", e)
            Result.failure(Exception("Failed to load accounts: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Get e-wallet accounts error: ${e.message}", e)
            Result.failure(Exception("Failed to load accounts: check your connection and try again."))
        }
    }

    suspend fun updateEWalletAccount(
        accountId: String,
        name: String,
        accountNumber: String,
        walletType: String
    ): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "updateEWalletAccount: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            Log.d(TAG, "updateEWalletAccount: Updating account $accountId")

            val update = mapOf(
                "name" to name,
                "account_number" to accountNumber,
                "wallet_type" to walletType
            )

            supabaseClient.from("e_wallet_accounts")
                .update(update) {
                    filter {
                        eq("id", accountId)
                    }
                    filter {
                        eq("user_id", userId)
                    }
                }

            Log.d(TAG, "updateEWalletAccount: Account updated successfully")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "updateEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to update account: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "updateEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to update account: check your connection and try again."))
        }
    }

    suspend fun updateEWalletAccountName(
        accountId: String,
        name: String
    ): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "updateEWalletAccountName: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            Log.d(TAG, "updateEWalletAccountName: Updating account name for $accountId")

            val update = mapOf(
                "name" to name
            )

            supabaseClient.from("e_wallet_accounts")
                .update(update) {
                    filter {
                        eq("id", accountId)
                    }
                    filter {
                        eq("user_id", userId)
                    }
                }

            Log.d(TAG, "updateEWalletAccountName: Account name updated successfully")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "updateEWalletAccountName Error: ${e.message}", e)
            Result.failure(Exception("Failed to update account name: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "updateEWalletAccountName Error: ${e.message}", e)
            Result.failure(Exception("Failed to update account name: check your connection and try again."))
        }
    }

    suspend fun deleteEWalletAccount(accountId: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "deleteEWalletAccount: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            Log.d(TAG, "deleteEWalletAccount: Deleting account $accountId")

            val hasTransactions = checkIfAccountHasTransactions(accountId)
            if (hasTransactions) {
                Log.e(TAG, "deleteEWalletAccount: Cannot delete account with transactions")
                return Result.failure(Exception("Cannot delete account with transaction history"))
            }

            supabaseClient.from("e_wallet_accounts")
                .delete {
                    filter {
                        eq("id", accountId)
                    }
                    filter {
                        eq("user_id", userId)
                    }
                }

            Log.d(TAG, "deleteEWalletAccount: Account deleted successfully")
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "deleteEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to delete account: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "deleteEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to delete account: check your connection and try again."))
        }
    }

    suspend fun getTransactionsByEWalletAccount(accountId: String): Result<List<Transaction>> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "getTransactionsByEWalletAccount: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val accountCheck = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter {
                        eq("id", accountId)
                    }
                    filter {
                        eq("user_id", userId)
                    }
                }
                .decodeList<Map<String, String>>()

            if (accountCheck.isEmpty()) {
                Log.e(TAG, "getTransactionsByEWalletAccount: Account not found")
                return Result.failure(Exception("Account not found or does not belong to user"))
            }

            val token = getAccessToken()
            if (token == null) {
                Log.e(TAG, "getTransactionsByEWalletAccount: No access token")
                return Result.failure(Exception("Not authenticated"))
            }

            val url = "$SUPABASE_URL/rest/v1/transactions?account_id=eq.$accountId"
            val response = httpClient.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }

            if (response.status.value !in 200..299) {
                val errorBody = response.bodyAsText()
                Log.e(TAG, "getTransactionsByEWalletAccount: Request failed: $errorBody")
                return Result.failure(Exception("Failed to fetch transactions: $errorBody"))
            }

            val jsonString = response.bodyAsText()
            val jsonArray = JSONArray(jsonString)
            val transactions = mutableListOf<Transaction>()

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val transaction = Transaction(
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
                transactions.add(transaction)
            }

            Log.d(TAG, "getTransactionsByEWalletAccount: Found ${transactions.size} transactions")
            Result.success(transactions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "getTransactionsByEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: ${e.message}"))
        } catch (e: JSONException) {
            Log.e(TAG, "getTransactionsByEWalletAccount JSON error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "getTransactionsByEWalletAccount Error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: check your connection and try again."))
        }
    }

    suspend fun checkIfAccountHasTransactions(accountId: String): Boolean {
        return try {
            val result = getTransactionsByEWalletAccount(accountId)
            if (result.isSuccess) {
                val transactions = result.getOrNull() ?: emptyList()
                transactions.isNotEmpty()
            } else {
                Log.e(TAG, "checkIfAccountHasTransactions: Error, assuming has transactions")
                true
            }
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
    suspend fun archiveEWalletAccount(accountId: String): Result<Boolean> {
        return deleteEWalletAccount(accountId)
    }

    // ============ FEE SETUP ============

    suspend fun saveFeeTier(
        minAmount: Double,
        maxAmount: Double,
        feeAmount: Double,
        discountPercent: Double = 0.0
    ): Result<FeeSetup> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "saveFeeTier: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val token = getAccessToken()
            if (token == null) {
                Log.e(TAG, "saveFeeTier: No access token")
                return Result.failure(Exception("Not authenticated"))
            }

            Log.d(TAG, "saveFeeTier: Saving fee tier for user $userId")

            val requestBody = """
{
"user_id":"$userId",
"min_amount":$minAmount,
"max_amount":$maxAmount,
"fee_amount":$feeAmount,
"discount_percent":$discountPercent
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

            Log.d(TAG, "saveFeeTier: Insert response status: ${insertResponse.status.value}")

            if (insertResponse.status.value !in 200..299) {
                val errorBody = insertResponse.bodyAsText()
                Log.e(TAG, "saveFeeTier: Insert failed: $errorBody")
                return Result.failure(Exception("Failed to insert: $errorBody"))
            }

            delay(500)

            val fetchUrl = "$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId&min_amount=eq.$minAmount&max_amount=eq.$maxAmount"
            val fetchResponse = httpClient.get(fetchUrl) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }

            val jsonString = fetchResponse.bodyAsText()
            val jsonArray = JSONArray(jsonString)
            if (jsonArray.length() == 0) {
                Log.e(TAG, "saveFeeTier: No response found after insert")
                return Result.failure(Exception("Fee tier created but not found when fetching"))
            }

            val data = jsonArray.getJSONObject(0)
            val newFeeSetup = FeeSetup(
                id = data.optString("id", ""),
                userId = data.optString("user_id", ""),
                minAmount = data.optDouble("min_amount", 0.0),
                maxAmount = data.optDouble("max_amount", 0.0),
                feeAmount = data.optDouble("fee_amount", 0.0),
                discountPercent = data.optDouble("discount_percent", 0.0),
                createdAt = data.optString("created_at", ""),
                updatedAt = data.optString("updated_at", "")
            )

            Log.d(TAG, "saveFeeTier: Fee tier saved successfully")
            Result.success(newFeeSetup)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "saveFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to save fee tier: ${e.message}"))
        } catch (e: JSONException) {
            Log.e(TAG, "saveFeeTier JSON error: ${e.message}", e)
            Result.failure(Exception("Failed to save fee tier: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "saveFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to save fee tier: check your connection and try again."))
        }
    }

    suspend fun getFeeTiers(): Result<List<FeeSetup>> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "getFeeTiers: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val token = getAccessToken()
            if (token == null) {
                Log.e(TAG, "getFeeTiers: No access token")
                return Result.failure(Exception("Not authenticated"))
            }

            val url = "$SUPABASE_URL/rest/v1/fee_setup?user_id=eq.$userId"
            val response = httpClient.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }

            val jsonString = response.bodyAsText()
            val jsonArray = JSONArray(jsonString)
            val feeTiers = mutableListOf<FeeSetup>()

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val feeSetup = FeeSetup(
                    id = item.optString("id", ""),
                    userId = item.optString("user_id", ""),
                    minAmount = item.optDouble("min_amount", 0.0),
                    maxAmount = item.optDouble("max_amount", 0.0),
                    feeAmount = item.optDouble("fee_amount", 0.0),
                    discountPercent = item.optDouble("discount_percent", 0.0),
                    createdAt = item.optString("created_at", ""),
                    updatedAt = item.optString("updated_at", "")
                )
                feeTiers.add(feeSetup)
            }

            Log.d(TAG, "getFeeTiers: Found ${feeTiers.size} tiers")
            Result.success(feeTiers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "getFeeTiers error: ${e.message}", e)
            Result.failure(Exception("Failed to load fee tiers: ${e.message}"))
        } catch (e: JSONException) {
            Log.e(TAG, "getFeeTiers JSON error: ${e.message}", e)
            Result.failure(Exception("Failed to load fee tiers: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "getFeeTiers error: ${e.message}", e)
            Result.failure(Exception("Failed to load fee tiers: check your connection and try again."))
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
            if (userId == null) {
                Log.e(TAG, "updateFeeTier: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val token = getAccessToken()
            if (token == null) {
                Log.e(TAG, "updateFeeTier: No access token")
                return Result.failure(Exception("Not authenticated"))
            }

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

            if (response.status.value in 200..299) {
                Log.d(TAG, "updateFeeTier: Fee tier updated successfully")
                Result.success(true)
            } else {
                val errorBody = response.bodyAsText()
                Log.e(TAG, "updateFeeTier: Update failed: $errorBody")
                Result.failure(Exception("Failed to update: $errorBody"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "updateFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to update fee tier: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "updateFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to update fee tier: check your connection and try again."))
        }
    }

    suspend fun deleteFeeTier(tierId: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "deleteFeeTier: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val token = getAccessToken()
            if (token == null) {
                Log.e(TAG, "deleteFeeTier: No access token")
                return Result.failure(Exception("Not authenticated"))
            }

            val url = "$SUPABASE_URL/rest/v1/fee_setup?id=eq.$tierId"
            val response = httpClient.delete(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=minimal")
                }
            }

            if (response.status.value in 200..299) {
                Log.d(TAG, "deleteFeeTier: Fee tier deleted successfully")
                Result.success(true)
            } else {
                val errorBody = response.bodyAsText()
                Log.e(TAG, "deleteFeeTier: Delete failed: $errorBody")
                Result.failure(Exception("Failed to delete: $errorBody"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "deleteFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to delete fee tier: ${e.message}"))
        } catch (e: IOException) {
            Log.e(TAG, "deleteFeeTier error: ${e.message}", e)
            Result.failure(Exception("Failed to delete fee tier: check your connection and try again."))
        }
    }

    suspend fun calculateFee(amount: Double): FeeCalculationResult {
        return try {
            val tiers = getFeeTiers().getOrNull() ?: emptyList()

            Log.d(TAG, "calculateFee: Finding tier for amount: $amount")

            if (tiers.isEmpty()) {
                return FeeCalculationResult(
                    fee = 0.0, tier = null, message = "No fee tiers configured",
                    originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
                )
            }

            val matchingTier = tiers.find { tier ->
                amount >= tier.minAmount && amount <= tier.maxAmount
            }

            return if (matchingTier != null) {
                val originalFee = matchingTier.feeAmount
                val discountPercent = matchingTier.discountPercent
                val discountAmount = if (discountPercent > 0) {
                    (originalFee * discountPercent / 100.0)
                } else 0.0
                val finalFee = originalFee - discountAmount

                FeeCalculationResult(
                    fee = finalFee,
                    tier = FeeTier(
                        minAmount = matchingTier.minAmount,
                        maxAmount = matchingTier.maxAmount,
                        fee = matchingTier.feeAmount,
                        discountPercent = discountPercent
                    ),
                    message = when {
                        discountPercent > 0 -> "Fee: ₱$finalFee (₱$originalFee - ${discountPercent}% discount)"
                        else -> "Fee: ₱$finalFee"
                    },
                    originalFee = originalFee,
                    discountAmount = discountAmount,
                    discountPercent = discountPercent
                )
            } else {
                FeeCalculationResult(
                    fee = 0.0, tier = null, message = "No fee tier for ₱$amount",
                    originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
                )
            }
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
                fee = 0.0, tier = null, message = "Error: check your connection and try again.",
                originalFee = 0.0, discountAmount = 0.0, discountPercent = 0.0
            )
        }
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
                .select {
                    filter {
                        eq("reference_number", referenceNumber)
                    }
                }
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

    suspend fun saveTransaction(
        accountId: String,
        ocrResult: OCRResult,
        walletType: String,
        receiptImageUrl: String = "",
        manualFee: Double? = null
    ): Result<Transaction> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                Log.e(TAG, "saveTransaction: User not authenticated")
                return Result.failure(Exception("User not authenticated"))
            }

            val isDuplicate = checkDuplicateReference(ocrResult.referenceNumber)
            if (isDuplicate) {
                Log.e(TAG, "DUPLICATE REFERENCE DETECTED: ${ocrResult.referenceNumber}")
                return Result.failure(Exception("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
            }

            val accountCheck = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
                .decodeList<Map<String, String>>()

            if (accountCheck.isEmpty()) {
                Log.e(TAG, "saveTransaction: Account not found")
                return Result.failure(Exception("Account not found or does not belong to user"))
            }

            val token = getAccessToken()
            if (token == null) {
                return Result.failure(Exception("Not authenticated"))
            }

            var finalFee = 0.0
            var originalFee = 0.0
            var discountAmount = 0.0
            var discountPercent = 0.0

            if (manualFee != null && manualFee > 0) {
                finalFee = manualFee
            } else if (ocrResult.amount > 0) {
                val feeResult = calculateFee(ocrResult.amount)
                if (feeResult.tier != null) {
                    finalFee = feeResult.fee
                    originalFee = feeResult.originalFee
                    discountAmount = feeResult.discountAmount
                    discountPercent = feeResult.discountPercent
                }
            }

            val utcTimeZone = TimeZone.getTimeZone("UTC")
            val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
            val isoDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            isoDateFormat.timeZone = utcTimeZone

            val nowUtc = isoDateFormat.format(Date())

            var transactionDateTime: String? = null

            if (ocrResult.dateTime.isNotEmpty()) {
                val dateFormats = listOf(
                    "MMM dd, yyyy hh:mma",
                    "MMM dd, yyyy hh:mm a",
                    "MMM d, yyyy hh:mma",
                    "MMM d, yyyy hh:mm a",
                    "MMM dd, yyyy hh:mm:ss a",
                    "MMM d, yyyy hh:mm:ss a",
                    "MMM dd, yyyy HH:mm",
                    "MMM d, yyyy HH:mm",
                    "MM/dd/yyyy hh:mm a",
                    "MM/dd/yyyy HH:mm",
                    "dd/MM/yyyy hh:mm a",
                    "dd/MM/yyyy HH:mm",
                    "yyyy-MM-dd HH:mm:ss",
                    "yyyy-MM-dd'T'HH:mm:ss'Z'",
                    "yyyy-MM-dd'T'HH:mm:ss"
                )

                var parsedDate: Date? = null
                for (format in dateFormats) {
                    try {
                        val parser = SimpleDateFormat(format, Locale.US)
                        parser.timeZone = phTimeZone
                        parsedDate = parser.parse(ocrResult.dateTime)
                        if (parsedDate != null) break
                    } catch (_: java.text.ParseException) {
                        // try next format
                    }
                }

                if (parsedDate != null) {
                    transactionDateTime = isoDateFormat.format(parsedDate)
                    Log.d(TAG, "✅ OCR Date parsed: $transactionDateTime")
                }
            }

            val jsonString = buildString {
                append("{")
                append("\"account_id\":\"$accountId\",")
                append("\"reference_number\":\"${escapeJson(ocrResult.referenceNumber)}\",")
                append("\"customer_name\":\"${escapeJson(ocrResult.customerName)}\",")
                append("\"customer_phone\":\"${escapeJson(ocrResult.customerPhone)}\",")
                append("\"amount\":${ocrResult.amount},")
                append("\"service_fee\":$finalFee,")
                append("\"transaction_type\":\"${escapeJson(ocrResult.transactionType)}\",")
                if (transactionDateTime != null) {
                    append("\"date_time\":\"$transactionDateTime\",")
                } else {
                    append("\"date_time\":null,")
                }
                append("\"is_delivered\":false,")
                append("\"wallet_type\":\"$walletType\",")
                append("\"receipt_image_url\":\"$receiptImageUrl\",")
                append("\"status\":\"completed\",")
                append("\"printed_at\":null,")
                append("\"created_at\":\"$nowUtc\"")
                append("}")
            }

            val insertResponse = httpClient.post("$SUPABASE_URL/rest/v1/transactions") {
                contentType(ContentType.Application.Json)
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                    append("Prefer", "return=representation")
                }
                setBody(jsonString)
            }

            if (insertResponse.status.value !in 200..299) {
                val errorBody = insertResponse.bodyAsText()
                Log.e(TAG, "saveTransaction: Insert failed: $errorBody")

                if (errorBody.contains("duplicate key") || errorBody.contains("reference_number")) {
                    return Result.failure(Exception("DUPLICATE_REFERENCE:${ocrResult.referenceNumber}"))
                }
                return Result.failure(Exception("Failed to insert: $errorBody"))
            }

            val responseBody = insertResponse.bodyAsText()

            val transactionData = try {
                val jsonArray = JSONArray(responseBody)
                if (jsonArray.length() > 0) jsonArray.getJSONObject(0) else null
            } catch (e: JSONException) {
                try {
                    JSONObject(responseBody)
                } catch (e2: JSONException) {
                    null
                }
            }

            if (transactionData == null) {
                val response = supabaseClient.from("transactions")
                    .select {
                        filter { eq("reference_number", ocrResult.referenceNumber) }
                        filter { eq("account_id", accountId) }
                    }
                    .decodeList<Map<String, String>>()

                if (response.isEmpty()) {
                    return Result.failure(Exception("Transaction created but not found"))
                }

                val data = response.first()
                val newTransaction = Transaction(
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
                return Result.success(newTransaction)
            }

            val newTransaction = Transaction(
                id = transactionData.optString("id", ""),
                accountId = transactionData.optString("account_id", ""),
                referenceNumber = transactionData.optString("reference_number", ""),
                customerName = transactionData.optString("customer_name", ""),
                customerPhone = transactionData.optString("customer_phone", ""),
                amount = transactionData.optDouble("amount", 0.0),
                serviceFee = transactionData.optDouble("service_fee", 0.0),
                transactionType = transactionData.optString("transaction_type", ""),
                dateTime = transactionData.optString("date_time", ""),
                isDelivered = transactionData.optBoolean("is_delivered", false),
                walletType = transactionData.optString("wallet_type", ""),
                receiptImageUrl = transactionData.optString("receipt_image_url", ""),
                printedAt = transactionData.optString("printed_at", ""),
                status = transactionData.optString("status", "completed")
            )

            Result.success(newTransaction)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Save transaction error: ${e.message}", e)
            Result.failure(Exception("Failed to save transaction: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "Save transaction SerializationException: ${e.message}", e)
            Result.failure(Exception("Failed to save transaction: unexpected server response."))
        } catch (e: JSONException) {
            Log.e(TAG, "Save transaction JSON error: ${e.message}", e)
            Result.failure(Exception("Failed to save transaction: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Save transaction error: ${e.message}", e)
            Result.failure(Exception("Failed to save transaction: check your connection and try again."))
        }
    }

    private fun escapeJson(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }

    suspend fun getTransactions(
        startDate: String? = null,
        endDate: String? = null,
        walletType: String? = null,
        searchQuery: String? = null
    ): Result<List<TransactionResponse>> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val accounts = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("user_id", userId) }
                }
                .decodeList<Map<String, String>>()

            val accountIds = accounts.map { it["id"] ?: "" }

            if (accountIds.isEmpty()) {
                return Result.success(emptyList())
            }

            val token = getAccessToken()
            if (token == null) {
                return Result.failure(Exception("Not authenticated"))
            }

            val url = "$SUPABASE_URL/rest/v1/transactions?order=created_at.desc"
            val response = httpClient.get(url) {
                headers {
                    append(HttpHeaders.Authorization, "Bearer $token")
                    append("apikey", SUPABASE_KEY)
                }
            }

            val jsonString = response.bodyAsText()
            val jsonArray = JSONArray(jsonString)
            var transactions = mutableListOf<TransactionResponse>()

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val accountId = item.optString("account_id", "")

                if (accountIds.contains(accountId)) {
                    val transaction = TransactionResponse(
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
                    transactions.add(transaction)
                }
            }

            if (walletType != null) {
                transactions = transactions.filter { it.wallet_type == walletType }.toMutableList()
            }
            if (startDate != null) {
                transactions = transactions.filter { it.date_time >= startDate }.toMutableList()
            }
            if (endDate != null) {
                transactions = transactions.filter { it.date_time <= endDate }.toMutableList()
            }
            if (!searchQuery.isNullOrEmpty()) {
                val lowerQuery = searchQuery.lowercase()
                transactions = transactions.filter { transaction ->
                    transaction.reference_number.lowercase().contains(lowerQuery) ||
                            (transaction.customer_name?.lowercase()?.contains(lowerQuery) ?: false) ||
                            transaction.wallet_type.lowercase().contains(lowerQuery)
                }.toMutableList()
            }

            Result.success(transactions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Get transactions error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "Get transactions SerializationException: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: unexpected server response."))
        } catch (e: JSONException) {
            Log.e(TAG, "Get transactions JSON error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Get transactions error: ${e.message}", e)
            Result.failure(Exception("Failed to load transactions: check your connection and try again."))
        }
    }

    suspend fun getCustomerNameByPhoneAndWallet(
        phone: String,
        walletType: String
    ): String? {
        return try {
            if (phone.isBlank() || walletType.isBlank()) return null

            val result = getTransactions(
                startDate = null, endDate = null,
                walletType = walletType, searchQuery = null
            )

            if (result.isFailure) return null

            val transactions = result.getOrNull() ?: return null

            val match = transactions.firstOrNull { tx ->
                tx.customer_phone == phone &&
                        tx.wallet_type.equals(walletType, ignoreCase = true) &&
                        !tx.customer_name.isNullOrBlank() &&
                        tx.customer_name != "UnknownCustomer"
            }

            match?.customer_name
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
            if (userId == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val transactionCheck = supabaseClient.from("transactions")
                .select {
                    filter { eq("id", transactionId) }
                }
                .decodeList<Map<String, String>>()

            if (transactionCheck.isEmpty()) {
                return Result.failure(Exception("Transaction not found"))
            }

            val accountId = transactionCheck.first()["account_id"] ?: ""

            val accountCheck = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
                .decodeList<Map<String, String>>()

            if (accountCheck.isEmpty()) {
                return Result.failure(Exception("Transaction does not belong to user"))
            }

            val timeZone = TimeZone.getTimeZone("UTC")
            val isoDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            isoDateFormat.timeZone = timeZone
            val now = isoDateFormat.format(Date())

            val update = mapOf(
                "printed_at" to now,
                "status" to "completed"
            )

            supabaseClient.from("transactions")
                .update(update) {
                    filter { eq("id", transactionId) }
                }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Update printed_at error: ${e.message}", e)
            Result.failure(Exception("Failed to update printed status: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "Update printed_at error: ${e.message}", e)
            Result.failure(Exception("Failed to update printed status: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Update printed_at error: ${e.message}", e)
            Result.failure(Exception("Failed to update printed status: check your connection and try again."))
        }
    }

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val transactionCheck = supabaseClient.from("transactions")
                .select {
                    filter { eq("id", transactionId) }
                }
                .decodeList<Map<String, String>>()

            if (transactionCheck.isEmpty()) {
                return Result.failure(Exception("Transaction not found"))
            }

            val accountId = transactionCheck.first()["account_id"] ?: ""

            val accountCheck = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("id", accountId) }
                    filter { eq("user_id", userId) }
                }
                .decodeList<Map<String, String>>()

            if (accountCheck.isEmpty()) {
                return Result.failure(Exception("Transaction does not belong to user"))
            }

            val update = mapOf("status" to status)

            supabaseClient.from("transactions")
                .update(update) {
                    filter { eq("id", transactionId) }
                }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "Update status error: ${e.message}", e)
            Result.failure(Exception("Failed to update transaction status: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "Update status error: ${e.message}", e)
            Result.failure(Exception("Failed to update transaction status: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "Update status error: ${e.message}", e)
            Result.failure(Exception("Failed to update transaction status: check your connection and try again."))
        }
    }

    suspend fun getIncomeSummary(): Result<IncomeSummary> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                return Result.success(IncomeSummary())
            }

            val accountsResponse = supabaseClient.from("e_wallet_accounts")
                .select {
                    filter { eq("user_id", userId) }
                }
                .decodeList<Map<String, String>>()

            val userAccountIds = accountsResponse.map { it["id"] ?: "" }

            if (userAccountIds.isEmpty()) {
                return Result.success(IncomeSummary())
            }

            val allTransactions = supabaseClient.from("transactions")
                .select {
                    order("created_at", Order.DESCENDING)
                }
                .decodeList<Map<String, String>>()

            val userTransactions = allTransactions.filter { item ->
                val accountId = item["account_id"] ?: ""
                userAccountIds.contains(accountId)
            }

            if (userTransactions.isEmpty()) {
                return Result.success(IncomeSummary())
            }

            val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
            val utcTimeZone = TimeZone.getTimeZone("UTC")

            val nowPH = Calendar.getInstance(phTimeZone).time

            val todayStart = Calendar.getInstance(phTimeZone).apply {
                time = nowPH
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.time

            val weekStart = Calendar.getInstance(phTimeZone).apply {
                time = nowPH
                firstDayOfWeek = Calendar.MONDAY
                set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.time

            val monthStart = Calendar.getInstance(phTimeZone).apply {
                time = nowPH
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.time

            val yearStart = Calendar.getInstance(phTimeZone).apply {
                time = nowPH
                set(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.time

            var totalCashInAmount = 0.0
            var totalCashOutAmount = 0.0
            var totalServiceFeesAll = 0.0
            var totalTransactionsCount = 0
            var totalCashInCount = 0
            var totalCashOutCount = 0

            var dailyServiceFees = 0.0
            var weeklyServiceFees = 0.0
            var monthlyServiceFees = 0.0
            var yearlyServiceFees = 0.0

            val utcDateFormats = listOf(
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = utcTimeZone
                },
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                    timeZone = utcTimeZone
                },
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                    timeZone = utcTimeZone
                },
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                    timeZone = utcTimeZone
                },
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
            )

            for (item in userTransactions) {
                val amount = item["amount"]?.toDoubleOrNull() ?: 0.0
                val serviceFee = item["service_fee"]?.toDoubleOrNull() ?: 0.0
                val transactionType = item["transaction_type"] ?: ""
                val createdAt = item["created_at"] ?: ""

                var utcDate: Date? = null
                for (format in utcDateFormats) {
                    try {
                        utcDate = format.parse(createdAt)
                        if (utcDate != null) break
                    } catch (_: java.text.ParseException) {
                        // try next format
                    }
                }

                if (utcDate == null) continue

                val txMillis = utcDate.time

                if (transactionType == "cash-in") {
                    totalCashInAmount += amount
                    totalCashInCount++
                } else if (transactionType == "cash-out") {
                    totalCashOutAmount += amount
                    totalCashOutCount++
                }
                totalTransactionsCount++
                totalServiceFeesAll += serviceFee

                if (txMillis >= todayStart.time) dailyServiceFees += serviceFee
                if (txMillis >= weekStart.time) weeklyServiceFees += serviceFee
                if (txMillis >= monthStart.time) monthlyServiceFees += serviceFee
                if (txMillis >= yearStart.time) yearlyServiceFees += serviceFee
            }

            val totalAmount = totalCashInAmount + totalCashOutAmount

            val summary = IncomeSummary(
                dailyIncome = dailyServiceFees,
                weeklyIncome = weeklyServiceFees,
                monthlyIncome = monthlyServiceFees,
                yearlyIncome = yearlyServiceFees,
                totalTransactions = totalTransactionsCount,
                cashInCount = totalCashInCount,
                cashOutCount = totalCashOutCount,
                totalAmount = totalAmount,
                cashInAmount = totalCashInAmount,
                cashOutAmount = totalCashOutAmount,
                serviceFeesTotal = totalServiceFeesAll
            )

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

    // ============ FREQUENT CUSTOMERS ============

    suspend fun getFrequentCustomers(
        minTransactions: Int = 2
    ): Result<List<FrequentCustomer>> {
        return try {
            val userId = getAuthenticatedUserId()
            if (userId == null) {
                return Result.failure(Exception("User not authenticated"))
            }

            val transactionsResult = getTransactions()
            if (transactionsResult.isFailure) {
                return Result.failure(
                    transactionsResult.exceptionOrNull() ?: Exception("Failed to load transactions")
                )
            }

            val transactions = transactionsResult.getOrNull() ?: emptyList()

            val grouped = transactions.groupBy { tx ->
                val phone = tx.customer_phone?.trim().orEmpty()
                val name = tx.customer_name?.trim().orEmpty()

                if (phone.isNotEmpty()) "phone:$phone"
                else "name:${name.lowercase()}"
            }

            val frequentCustomers = grouped
                .filter { (_, txs) -> txs.size >= minTransactions }
                .map { (_, txs) ->
                    val sortedTxs = txs.sortedByDescending { tx -> tx.created_at ?: "" }
                    val latest = sortedTxs.first()

                    val walletTypes = txs
                        .map { it.wallet_type.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()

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

                    val bestName = sortedTxs
                        .firstOrNull { !it.customer_name.isNullOrBlank() }
                        ?.customer_name ?: latest.customer_name ?: "Unknown Customer"

                    val bestPhone = sortedTxs
                        .firstOrNull { !it.customer_phone.isNullOrBlank() }
                        ?.customer_phone ?: latest.customer_phone ?: ""

                    FrequentCustomer(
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
                .sortedWith(
                    compareByDescending<FrequentCustomer> { it.transactionCount }
                        .thenByDescending { it.totalServiceFees }
                        .thenByDescending { it.lastTransactionDate }
                )

            Result.success(frequentCustomers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestException) {
            Log.e(TAG, "getFrequentCustomers error: ${e.message}", e)
            Result.failure(Exception("Failed to load frequent customers: ${e.message}"))
        } catch (e: SerializationException) {
            Log.e(TAG, "getFrequentCustomers error: ${e.message}", e)
            Result.failure(Exception("Failed to load frequent customers: unexpected server response."))
        } catch (e: IOException) {
            Log.e(TAG, "getFrequentCustomers error: ${e.message}", e)
            Result.failure(Exception("Failed to load frequent customers: check your connection and try again."))
        }
    }
}