package com.ciotrack.data.repository

import android.content.Context
import android.util.Log
import com.ciotrack.data.SupabaseClientManager
import com.ciotrack.data.models.EWalletAccount
import com.ciotrack.data.models.FrequentCustomer
import com.ciotrack.data.models.IncomeSummary
import com.ciotrack.data.models.Transaction
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.models.User
import com.ciotrack.data.models.UserProfile
import com.ciotrack.ocr.OCRResult
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ============================================================
// AUTH REPOSITORY
// ============================================================

class AuthRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val userProfile = UserProfileService(support)
    private val client get() = support.client
    private val TAG = RepoConfig.TAG

    suspend fun signUp(email: String, username: String, password: String, storeName: String): Result<UserInfo> {
        return try {
            if (userProfile.isUsernameTaken(username))
                return Result.failure(DataRepositoryException("USERNAME_TAKEN"))
            val userMetadata: JsonObject = buildJsonObject {
                put("username", username); put("full_name", storeName); put("store_name", storeName)
            }
            val user = client.auth.signUpWith(Email) {
                this.email = email; this.password = password; this.data = userMetadata
            }
            try { client.auth.signOut() } catch (_: RestException) {} catch (_: IOException) {}
            if (user == null) Result.failure(DataRepositoryException("Registration failed. Please try again."))
            else Result.success(user)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("signUp", e, "register") }
        catch (e: SerializationException) { support.handleError("signUp", e, "register") }
        catch (e: IOException) { support.handleError("signUp", e, "register") }
    }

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

    suspend fun signIn(username: String, password: String): Result<User> {
        return try {
            val email = client.postgrest.rpc(
                function = "get_email_by_username",
                parameters = buildJsonObject { put("p_username", username) }
            ).decodeAs<String>()
            if (email.isNullOrBlank())
                return Result.failure(DataRepositoryException("Invalid username or password."))
            client.auth.signInWith(Email) { this.email = email; this.password = password }
            val userData = client.auth.currentSessionOrNull()?.user
                ?: return Result.failure(DataRepositoryException("Session error. Please try again."))
            val role = userProfile.getUserRoleFromDatabase(userData.id)
            if (role == "archived") {
                client.auth.signOut()
                return Result.failure(DataRepositoryException("Your account has been archived. Please contact the administrator."))
            }
            val profile = userProfile.getUserProfileFromDatabase(userData.id)
            Result.success(User(
                id = userData.id, username = profile?.username ?: username,
                fullName = profile?.fullName ?: "", storeName = profile?.storeName ?: "",
                email = email, role = role ?: "store_owner",
                createdAt = profile?.createdAt ?: "", lastLogin = ""
            ))
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("signIn", e, "sign in") }
        catch (e: SerializationException) { support.handleError("signIn", e, "sign in") }
        catch (e: IOException) { support.handleError("signIn", e, "sign in") }
    }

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

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Boolean> {
        return try {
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
}

// ============================================================
// USER REPOSITORY
// ============================================================

class UserRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val service = UserProfileService(support)

    suspend fun getCurrentUser(): User? = service.getCurrentUser()
    suspend fun getCurrentUserRole(): String? = service.getCurrentUserRole()
    suspend fun getUserRoleFromDatabase(userId: String): String? = service.getUserRoleFromDatabase(userId)
    suspend fun getUserProfileFromDatabase(userId: String): UserProfile? = service.getUserProfileFromDatabase(userId)
    suspend fun getUserProfile(userId: String): UserProfile? = service.getUserProfile(userId)
    suspend fun isEmailTaken(email: String): Boolean = service.isEmailTaken(email)
    suspend fun isUsernameTaken(username: String): Boolean = service.isUsernameTaken(username)
    suspend fun updateProfileName(userId: String, newName: String): Result<Boolean> =
        service.updateProfileName(userId, newName)
}

// ============================================================
// WALLET REPOSITORY
// ============================================================

class WalletRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val transactionService = TransactionService(support)
    private val client get() = support.client

    suspend fun addEWalletAccount(name: String, accountNumber: String, walletType: String): Result<EWalletAccount> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (!support.rowExists("profiles", "id" to userId))
                return Result.failure(DataRepositoryException("User profile not found. Please re-login."))
            client.from("e_wallet_accounts").insert(mapOf(
                "user_id" to userId, "name" to name,
                "account_number" to accountNumber, "wallet_type" to walletType
            ))
            val d = client.from("e_wallet_accounts")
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
        catch (e: RestException) { support.handleError("addEWalletAccount", e, "add account") }
        catch (e: SerializationException) { support.handleError("addEWalletAccount", e, "add account") }
        catch (e: IOException) { support.handleError("addEWalletAccount", e, "add account") }
    }

    suspend fun getEWalletAccounts(): Result<List<EWalletAccount>> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            val response = client.from("e_wallet_accounts")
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
        catch (e: RestException) { support.handleError("getEWalletAccounts", e, "load accounts") }
        catch (e: SerializationException) { support.handleError("getEWalletAccounts", e, "load accounts") }
        catch (e: IOException) { support.handleError("getEWalletAccounts", e, "load accounts") }
    }

    suspend fun updateEWalletAccount(
        accountId: String, name: String, accountNumber: String, walletType: String
    ): Result<Boolean> = try {
        val (userId, _) = support.resolveAccessContext()
            ?: return Result.failure(DataRepositoryException("User not authenticated"))
        client.from("e_wallet_accounts")
            .update(mapOf("name" to name, "account_number" to accountNumber, "wallet_type" to walletType)) {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
        Result.success(true)
    } catch (e: CancellationException) { throw e }
    catch (e: RestException) { support.handleError("updateEWalletAccount", e, "update account") }
    catch (e: IOException) { support.handleError("updateEWalletAccount", e, "update account") }

    suspend fun updateEWalletAccountName(accountId: String, name: String): Result<Boolean> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            client.from("e_wallet_accounts").update(mapOf("name" to name)) {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("updateEWalletAccountName", e, "update name") }
        catch (e: IOException) { support.handleError("updateEWalletAccountName", e, "update name") }
    }

    suspend fun deleteEWalletAccount(accountId: String): Result<Boolean> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.failure(DataRepositoryException("User not authenticated"))
            if (checkIfAccountHasTransactions(accountId))
                return Result.failure(DataRepositoryException("Cannot delete account with transaction history"))
            client.from("e_wallet_accounts").delete {
                filter { eq("id", accountId) }
                filter { eq("user_id", userId) }
            }
            Result.success(true)
        } catch (e: CancellationException) { throw e }
        catch (e: RestException) { support.handleError("deleteEWalletAccount", e, "delete account") }
        catch (e: IOException) { support.handleError("deleteEWalletAccount", e, "delete account") }
    }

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
// TRANSACTION REPOSITORY
// ============================================================

class TransactionRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val txService = TransactionService(support)
    private val statusService = TransactionStatusService(support)

    suspend fun getTransactionsByEWalletAccount(accountId: String): Result<List<Transaction>> =
        txService.getTransactionsByEWalletAccount(accountId)

    suspend fun getTransactions(
        startDate: String? = null, endDate: String? = null,
        walletType: String? = null, searchQuery: String? = null
    ): Result<List<TransactionResponse>> =
        txService.getTransactions(startDate, endDate, walletType, searchQuery)

    suspend fun checkDuplicateReference(referenceNumber: String): Boolean =
        txService.checkDuplicateReference(referenceNumber)

    suspend fun saveTransaction(
        accountId: String, ocrResult: OCRResult, walletType: String,
        receiptImageUrl: String = "", manualFee: Double? = null
    ): Result<Transaction> =
        txService.saveTransaction(accountId, ocrResult, walletType, receiptImageUrl, manualFee)

    suspend fun updatePrintedAt(transactionId: String): Result<Boolean> =
        statusService.updatePrintedAt(transactionId)

    suspend fun updateTransactionStatus(transactionId: String, status: String): Result<Boolean> =
        statusService.updateTransactionStatus(transactionId, status)
}

// ============================================================
// FEE REPOSITORY
// ============================================================

class FeeRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val service = FeeService(support)

    suspend fun saveFeeTier(minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0) =
        service.saveFeeTier(minAmount, maxAmount, feeAmount, discountPercent)
    suspend fun getFeeTiers() = service.getFeeTiers()
    suspend fun updateFeeTier(tierId: String, minAmount: Double, maxAmount: Double, feeAmount: Double, discountPercent: Double = 0.0) =
        service.updateFeeTier(tierId, minAmount, maxAmount, feeAmount, discountPercent)
    suspend fun deleteFeeTier(tierId: String) = service.deleteFeeTier(tierId)
    suspend fun calculateFee(amount: Double) = service.calculateFee(amount)
    suspend fun hasFeeTiers() = service.hasFeeTiers()
}

// ============================================================
// ANALYTICS REPOSITORY
// ============================================================

class AnalyticsRepository(context: Context) {
    private val support = RepositorySupport(context, SupabaseClientManager.getClient())
    private val txService = TransactionService(support)
    private val client get() = support.client
    private val TAG = RepoConfig.TAG

    suspend fun getIncomeSummary(): Result<IncomeSummary> {
        return try {
            val (userId, _) = support.resolveAccessContext()
                ?: return Result.success(IncomeSummary())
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
        return IncomeSummary(
            dailyIncome = daily, weeklyIncome = weekly,
            monthlyIncome = monthly, yearlyIncome = yearly,
            totalTransactions = total, cashInCount = cashInCount, cashOutCount = cashOutCount,
            totalAmount = cashIn + cashOut, cashInAmount = cashIn, cashOutAmount = cashOut,
            serviceFeesTotal = totalFees
        )
    }

    suspend fun getFrequentCustomers(minTransactions: Int = 2): Result<List<FrequentCustomer>> {
        return try {
            if (support.resolveAccessContext() == null)
                return Result.failure(DataRepositoryException("User not authenticated"))
            val transactions = txService.getTransactions().getOrNull() ?: emptyList()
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
        catch (e: RestException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
        catch (e: SerializationException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
        catch (e: IOException) { support.handleError("getFrequentCustomers", e, "load frequent customers") }
    }
}