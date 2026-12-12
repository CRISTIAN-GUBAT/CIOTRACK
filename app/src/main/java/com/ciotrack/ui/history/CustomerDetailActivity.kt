package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

class CustomerDetailActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var customerName by mutableStateOf("")
    private var customerPhone by mutableStateOf("")
    private val accountNumberCache = mutableMapOf<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        customerName = intent.getStringExtra("customer_name") ?: ""
        customerPhone = intent.getStringExtra("customer_phone") ?: ""

        lifecycleScope.launch {
            loadAccountNumbers()
            loadTransactions()
        }

        setContent {
            CIOTRACKTheme {
                CustomerDetailScreen(
                    customerName = customerName,
                    customerPhone = customerPhone,
                    transactions = transactions,
                    isLoading = isLoading,
                    onBackClick = { finish() },
                    onTransactionClick = { tx ->
                        navigateToTransactionDetail(tx)
                    }
                )
            }
        }
    }

    /**
     * Best-effort preload of account numbers so that the navigation to
     * [TransactionDetailActivity] can pass a human-readable account number
     * instead of the raw UUID.
     *
     * `getEWalletAccounts()` returns `Result`, so expected failures are
     * already handled — no try/catch is needed. The only thing that could
     * escape is a coroutine [CancellationException], which must be allowed
     * to propagate so that lifecycle-aware cancellation works correctly.
     */
    private suspend fun loadAccountNumbers() {
        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            result.getOrNull()?.forEach { account ->
                accountNumberCache[account.id] = account.accountNumber
            }
            Log.d("CustomerDetail", "Cached ${accountNumberCache.size} account numbers")
        } else {
            Log.w(
                "CustomerDetail",
                "Failed to cache account numbers: ${result.exceptionOrNull()?.message}"
            )
        }
    }

    private fun navigateToTransactionDetail(tx: TransactionResponse) {
        val accountNumber = accountNumberCache[tx.account_id] ?: tx.account_id

        val intent = Intent(this, TransactionDetailActivity::class.java).apply {
            putExtra("transaction_id", tx.id)
            putExtra("reference_number", tx.reference_number)
            putExtra("customer_name", tx.customer_name ?: "")
            putExtra("customer_phone", tx.customer_phone ?: "")
            putExtra("amount", tx.amount)
            putExtra("service_fee", tx.service_fee)
            putExtra("transaction_type", tx.transaction_type)
            putExtra("date_time", tx.date_time)
            putExtra("wallet_type", tx.wallet_type)
            putExtra("account_number", accountNumber)
            putExtra("status", tx.status)
            putExtra("saved_date_time", tx.created_at ?: "")
        }
        startActivity(intent)
    }

    /**
     * `getTransactions()` returns `Result`, so expected failures are handled
     * via the `Result` type. The catch below is only reached for unexpected
     * runtime errors — we rethrow [CancellationException] so that coroutine
     * cancellation semantics are preserved, and log the rest.
     */
    private suspend fun loadTransactions() {
        isLoading = true
        try {
            val result = repository.getTransactions()
            if (result.isSuccess) {
                val all = result.getOrNull() ?: emptyList()

                transactions = if (customerPhone.isNotEmpty()) {
                    all.filter {
                        it.customer_phone?.trim() == customerPhone.trim()
                    }
                } else {
                    all.filter {
                        it.customer_name?.trim().equals(customerName.trim(), ignoreCase = true)
                    }
                }.sortedByDescending { it.created_at ?: "" }

                Log.d(
                    "CustomerDetail",
                    "Loaded ${transactions.size} transactions for $customerName (all wallets)"
                )
            } else {
                Log.w(
                    "CustomerDetail",
                    "Failed to load transactions: ${result.exceptionOrNull()?.message}"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("CustomerDetail", "Error: ${e.message}", e)
        } finally {
            isLoading = false
        }
    }
}

// ============================================================
// MAIN SCREEN — DARK MODE
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerDetailScreen(
    customerName: String,
    customerPhone: String,
    transactions: List<TransactionResponse>,
    isLoading: Boolean,
    onBackClick: () -> Unit,
    onTransactionClick: (TransactionResponse) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val walletSummary = remember(transactions) {
        transactions.map { it.wallet_type }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
    }

    // ✅ Theme-aware colors
    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val onBackgroundColor = MaterialTheme.colorScheme.onBackground

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            customerName,
                            fontWeight = FontWeight.Bold,
                            color = onPrimaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (customerPhone.isNotEmpty())
                                "$customerPhone${if (walletSummary.isNotEmpty()) " • $walletSummary" else ""}"
                            else
                                walletSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = onPrimaryColor.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = onPrimaryColor
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = primaryColor)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(backgroundColor)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = primaryColor
                    )
                }

                transactions.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("📋", style = MaterialTheme.typography.displayLarge)
                        Text(
                            "No transactions found",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            "This customer has no transactions yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant
                        )
                    }
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Summary header card
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = primaryColor),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "${transactions.size}",
                                    style = MaterialTheme.typography.displaySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = onPrimaryColor
                                )
                                Text(
                                    "Total Transactions",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onPrimaryColor.copy(alpha = 0.9f)
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(transactions) { tx ->
                                CustomerTransactionCard(
                                    transaction = tx,
                                    currencyFormat = currencyFormat,
                                    onClick = { onTransactionClick(tx) }
                                )
                            }
                            item { Spacer(modifier = Modifier.height(80.dp)) }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================
// TRANSACTION CARD — DARK MODE
// ============================================================

@Composable
fun CustomerTransactionCard(
    transaction: TransactionResponse,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    val isCashIn = transaction.transaction_type == "cash-in"

    val hasValidDate = transaction.date_time.isNotEmpty() &&
            transaction.date_time != "No date available" &&
            !transaction.date_time.startsWith("No date")

    val displayDate = remember(transaction.date_time, hasValidDate) {
        if (hasValidDate) {
            formatDateTime(transaction.date_time)
        } else {
            ""
        }
    }

    // ✅ Theme-aware colors
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // ROW 1: Reference + Type Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = transaction.reference_number,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (isCashIn)
                        Color(0xFF2E7D32).copy(alpha = 0.15f)
                    else
                        Color(0xFFC62828).copy(alpha = 0.15f)
                ) {
                    Text(
                        if (isCashIn) "Cash In" else "Cash Out",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828),
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // ROW 2: Customer Name
            Text(
                transaction.customer_name ?: "Unknown Customer",
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            // ROW 3: Date + Wallet
            if (hasValidDate && displayDate.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        displayDate,
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
                        maxLines = 1
                    )
                    Text(
                        "•",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        transaction.wallet_type,
                        style = MaterialTheme.typography.bodySmall,
                        color = primaryColor,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        transaction.wallet_type,
                        style = MaterialTheme.typography.bodySmall,
                        color = primaryColor,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            HorizontalDivider(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 1.dp
            )

            Spacer(modifier = Modifier.height(8.dp))

            // ROW 4: Amount + Fee + Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${if (isCashIn) "+" else "-"}${currencyFormat.format(transaction.amount)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (transaction.service_fee > 0) {
                        Text(
                            "Fee: ${currencyFormat.format(transaction.service_fee)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = when (transaction.status.lowercase()) {
                            "completed" -> Color(0xFF2E7D32).copy(alpha = 0.15f)
                            "pending" -> Color(0xFFE65100).copy(alpha = 0.15f)
                            "failed" -> Color(0xFFC62828).copy(alpha = 0.15f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            transaction.status.replaceFirstChar {
                                if (it.isLowerCase()) it.uppercase() else it.toString()
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = when (transaction.status.lowercase()) {
                                "completed" -> Color(0xFF2E7D32)
                                "pending" -> Color(0xFFE65100)
                                "failed" -> Color(0xFFC62828)
                                else -> onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}