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
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

// ============================================================
// BUNDLED STATE / CALLBACKS
// ============================================================

data class CustomerDetailState(
    val customerName: String,
    val customerPhone: String,
    val transactions: List<TransactionResponse>,
    val isLoading: Boolean
)

data class CustomerDetailCallbacks(
    val onBackClick: () -> Unit,
    val onTransactionClick: (TransactionResponse) -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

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
            cacheAccountNumbersForDisplay()
            loadTransactionsForThisCustomer()
        }

        setContent {
            CIOTRACKTheme {
                CustomerDetailScreen(
                    state = CustomerDetailState(
                        customerName = customerName,
                        customerPhone = customerPhone,
                        transactions = transactions,
                        isLoading = isLoading
                    ),
                    callbacks = CustomerDetailCallbacks(
                        onBackClick = { finish() },
                        onTransactionClick = { tx -> navigateToTransactionDetail(tx) }
                    )
                )
            }
        }
    }

    private suspend fun cacheAccountNumbersForDisplay() {
        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            result.getOrNull()?.forEach { account ->
                accountNumberCache[account.id] = account.accountNumber
            }
            Log.d("CustomerDetail", "Cached ${accountNumberCache.size} account numbers")
        } else {
            Log.w("CustomerDetail", "Failed to cache account numbers: ${result.exceptionOrNull()?.message}")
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

    private suspend fun loadTransactionsForThisCustomer() {
        isLoading = true
        try {
            val result = repository.getTransactions()
            if (result.isSuccess) {
                val all = result.getOrNull() ?: emptyList()
                transactions = filterTransactionsForCustomer(all)
                    .sortedByDescending { it.created_at ?: "" }
                Log.d("CustomerDetail", "Loaded ${transactions.size} transactions for $customerName (all wallets)")
            } else {
                Log.w("CustomerDetail", "Failed to load transactions: ${result.exceptionOrNull()?.message}")
            }
        } finally {
            isLoading = false
        }
    }

    private fun filterTransactionsForCustomer(all: List<TransactionResponse>): List<TransactionResponse> {
        return if (customerPhone.isNotEmpty()) {
            all.filter { it.customer_phone?.trim() == customerPhone.trim() }
        } else {
            all.filter { it.customer_name?.trim().equals(customerName.trim(), ignoreCase = true) }
        }
    }
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerDetailScreen(
    state: CustomerDetailState,
    callbacks: CustomerDetailCallbacks
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val walletSummary = remember(state.transactions) {
        state.transactions.map { it.wallet_type }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CustomerDetailTopBar(
                customerName = state.customerName,
                customerPhone = state.customerPhone,
                walletSummary = walletSummary,
                onBackClick = callbacks.onBackClick
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when {
                state.isLoading -> CustomerDetailLoadingState()
                state.transactions.isEmpty() -> CustomerDetailEmptyState()
                else -> CustomerDetailContent(
                    transactions = state.transactions,
                    currencyFormat = currencyFormat,
                    onTransactionClick = callbacks.onTransactionClick
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomerDetailTopBar(
    customerName: String,
    customerPhone: String,
    walletSummary: String,
    onBackClick: () -> Unit
) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = onPrimaryColor)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun CustomerDetailLoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun CustomerDetailEmptyState() {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("📋", style = MaterialTheme.typography.displayLarge)
            Text(
                "No transactions found",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "This customer has no transactions yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CustomerDetailContent(
    transactions: List<TransactionResponse>,
    currencyFormat: NumberFormat,
    onTransactionClick: (TransactionResponse) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        CustomerDetailSummaryCard(transactions.size)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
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

@Composable
private fun CustomerDetailSummaryCard(transactionCount: Int) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary

    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = primaryColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "$transactionCount",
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
}

// ============================================================
// TRANSACTION CARD (split into small composables)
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

    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            CustomerTransactionHeader(transaction, isCashIn)
            Spacer(Modifier.height(6.dp))
            CustomerTransactionName(transaction.customer_name)
            Spacer(Modifier.height(4.dp))
            CustomerTransactionDateWallet(transaction, hasValidDate)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 1.dp
            )
            Spacer(Modifier.height(8.dp))
            CustomerTransactionFooter(transaction, isCashIn, currencyFormat)
        }
    }
}

@Composable
private fun CustomerTransactionHeader(transaction: TransactionResponse, isCashIn: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = transaction.reference_number,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f)
            else Color(0xFFC62828).copy(alpha = 0.15f)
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
}

@Composable
private fun CustomerTransactionName(customerName: String?) {
    Text(
        customerName ?: "Unknown Customer",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun CustomerTransactionDateWallet(
    transaction: TransactionResponse,
    hasValidDate: Boolean
) {
    val displayDate = remember(transaction.date_time, hasValidDate) {
        if (hasValidDate) formatDateTime(transaction.date_time) else ""
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasValidDate && displayDate.isNotEmpty()) {
            Text(
                displayDate,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            transaction.wallet_type,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun CustomerTransactionFooter(
    transaction: TransactionResponse,
    isCashIn: Boolean,
    currencyFormat: NumberFormat
) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (transaction.service_fee > 0) {
                Text(
                    "Fee: ${currencyFormat.format(transaction.service_fee)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            CustomerTransactionStatusChip(transaction.status)
        }
    }
}

@Composable
private fun CustomerTransactionStatusChip(status: String) {
    val (bg, fg) = when (status.lowercase()) {
        "completed" -> Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
        "pending" -> Color(0xFFE65100).copy(alpha = 0.15f) to Color(0xFFE65100)
        "failed" -> Color(0xFFC62828).copy(alpha = 0.15f) to Color(0xFFC62828)
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(4.dp), color = bg) {
        Text(
            status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = fg
        )
    }
}