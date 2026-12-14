package com.ciotrack.data.repository

import android.content.Context
import android.util.Log
import com.ciotrack.data.models.FeeSetup
import com.ciotrack.data.models.Transaction
import com.ciotrack.ocr.OCRResult
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ============================================================
// EXCEPTION
// ============================================================

class DataRepositoryException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

// ============================================================
// CONFIG
// ============================================================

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
// JSON HELPERS
// ============================================================

internal data class TransactionJsonInput(
    val accountId: String,
    val ocr: OCRResult,
    val walletType: String,
    val receiptImageUrl: String,
    val fee: Double,
    val parsedDate: String?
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
        for (f in fmts) {
            try {
                val p = SimpleDateFormat(f, Locale.US).apply { timeZone = ph }
                val d = p.parse(rawDateTime)
                if (d != null) return utc.format(d)
            } catch (_: java.text.ParseException) { }
        }
        return null
    }

    fun buildTransactionJson(input: TransactionJsonInput): String {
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

    fun parseTransaction(item: JSONObject) = Transaction(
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

    fun parseFeeSetup(data: JSONObject) = FeeSetup(
        id = data.optString("id", ""), userId = data.optString("user_id", ""),
        minAmount = data.optDouble("min_amount", 0.0),
        maxAmount = data.optDouble("max_amount", 0.0),
        feeAmount = data.optDouble("fee_amount", 0.0),
        discountPercent = data.optDouble("discount_percent", 0.0),
        createdAt = data.optString("created_at", ""), updatedAt = data.optString("updated_at", "")
    )
}