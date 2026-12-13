@file:Suppress("TooManyFunctions", "LargeClass", "LongFile")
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

data class CustomerDetailState(
    val customerName: String, val customerPhone: String,
    val transactions: List<TransactionResponse>, val isLoading: Boolean
)
data class CustomerDetailCallbacks(
    val onBackClick: () -> Unit,
    val onTransactionClick: (TransactionResponse) -> Unit
)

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
                    state = CustomerDetailState(customerName, customerPhone, transactions, isLoading),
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
            result.getOrNull()?.forEach { account -> accountNumberCache[account.id] = account.accountNumber }
            Log.d("CustomerDetail", "Cached ${accountNumberCache.size} account numbers")
        } else Log.w("CustomerDetail", "Failed to cache account numbers: ${result.exceptionOrNull()?.message}")
    }

    private fun navigateToTransactionDetail(tx: TransactionResponse) {
        val accountNumber = accountNumberCache[tx.account_id] ?: tx.account_id
        startActivity(Intent(this, TransactionDetailActivity::class.java).apply {
            putExtra("transaction_id", tx.id); putExtra("reference_number", tx.reference_number)
            putExtra("customer_name", tx.customer_name ?: ""); putExtra("customer_phone", tx.customer_phone ?: "")
            putExtra("amount", tx.amount); putExtra("service_fee", tx.service_fee)
            putExtra("transaction_type", tx.transaction_type); putExtra("date_time", tx.date_time)
            putExtra("wallet_type", tx.wallet_type); putExtra("account_number", accountNumber)
            putExtra("status", tx.status); putExtra("saved_date_time", tx.created_at ?: "")
        })
    }

    private suspend fun loadTransactionsForThisCustomer() {
        isLoading = true
        try {
            val result = repository.getTransactions()
            if (result.isSuccess) {
                val all = result.getOrNull() ?: emptyList()
                transactions = filterTransactionsForCustomer(all).sortedByDescending { it.created_at ?: "" }
                Log.d("CustomerDetail", "Loaded ${transactions.size} transactions for $customerName")
            } else Log.w("CustomerDetail", "Failed to load transactions: ${result.exceptionOrNull()?.message}")
        } finally { isLoading = false }
    }

    private fun filterTransactionsForCustomer(all: List<TransactionResponse>): List<TransactionResponse> =
        if (customerPhone.isNotEmpty()) all.filter { it.customer_phone?.trim() == customerPhone.trim() }
        else all.filter { it.customer_name?.trim().equals(customerName.trim(), ignoreCase = true) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerDetailScreen(state: CustomerDetailState, callbacks: CustomerDetailCallbacks) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val walletSummary = remember(state.transactions) {
        state.transactions.map { it.wallet_type }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
            TopAppBar(
                title = {
                    Column {
                        Text(state.customerName, fontWeight = FontWeight.Bold, color = onPrimaryColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (state.customerPhone.isNotEmpty()) "${state.customerPhone}${if (walletSummary.isNotEmpty()) " • $walletSummary" else ""}" else walletSummary,
                            style = MaterialTheme.typography.bodySmall, color = onPrimaryColor.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = callbacks.onBackClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = onPrimaryColor) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
                state.transactions.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("📋", style = MaterialTheme.typography.displayLarge)
                        Text("No transactions found", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text("This customer has no transactions yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    CustomerDetailSummaryCard(state.transactions.size)
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(state.transactions) { tx ->
                            CustomerTransactionCard(tx, currencyFormat) { callbacks.onTransactionClick(tx) }
                        }
                        item { Spacer(modifier = Modifier.height(80.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomerDetailSummaryCard(transactionCount: Int) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = primaryColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$transactionCount", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = onPrimaryColor)
            Text("Total Transactions", style = MaterialTheme.typography.bodyMedium, color = onPrimaryColor.copy(alpha = 0.9f))
        }
    }
}

// ✅ FIX: CustomerTransactionName inlined into CustomerTransactionCard (12 → 11 functions)
@Composable
fun CustomerTransactionCard(transaction: TransactionResponse, currencyFormat: NumberFormat, onClick: () -> Unit) {
    val isCashIn = transaction.transaction_type == "cash-in"
    val hasValidDate = transaction.date_time.isNotEmpty() &&
            transaction.date_time != "No date available" && !transaction.date_time.startsWith("No date")
    Card(Modifier.fillMaxWidth().clickable { onClick() }, shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            CustomerTransactionHeader(transaction, isCashIn)
            Spacer(Modifier.height(6.dp))
            Text(transaction.customer_name ?: "Unknown Customer", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            CustomerTransactionDateWallet(transaction, hasValidDate)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            CustomerTransactionFooter(transaction, isCashIn, currencyFormat)
        }
    }
}

@Composable
private fun CustomerTransactionHeader(transaction: TransactionResponse, isCashIn: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(transaction.reference_number, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        Surface(shape = RoundedCornerShape(4.dp),
            color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f) else Color(0xFFC62828).copy(alpha = 0.15f)) {
            Text(if (isCashIn) "Cash In" else "Cash Out",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828), maxLines = 1)
        }
    }
}

@Composable
private fun CustomerTransactionDateWallet(transaction: TransactionResponse, hasValidDate: Boolean) {
    val displayDate = remember(transaction.date_time, hasValidDate) {
        if (hasValidDate) formatDateTime(transaction.date_time) else ""
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (hasValidDate && displayDate.isNotEmpty()) {
            Text(displayDate, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun CustomerTransactionFooter(transaction: TransactionResponse, isCashIn: Boolean, currencyFormat: NumberFormat) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("${if (isCashIn) "+" else "-"}${currencyFormat.format(transaction.amount)}",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (transaction.service_fee > 0) {
                Text("Fee: ${currencyFormat.format(transaction.service_fee)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Text(status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = fg)
    }
}