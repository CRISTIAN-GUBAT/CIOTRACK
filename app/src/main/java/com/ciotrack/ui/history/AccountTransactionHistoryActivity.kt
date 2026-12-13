package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// BUNDLED STATE
// ============================================================

data class AccountTransactionState(
    val transactions: List<TransactionResponse>,
    val allTransactions: List<TransactionResponse>,
    val isLoading: Boolean,
    val searchQuery: String,
    val selectedTypes: Set<String>,
    val selectedSort: String,
    val accountNumber: String,
    val walletType: String
)

data class AccountTransactionCallbacks(
    val onSearchChange: (String) -> Unit,
    val onTypesChanged: (Set<String>) -> Unit,
    val onSortSelected: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onBackClick: () -> Unit,
    val onClearFilters: () -> Unit,
    val onTransactionClick: (TransactionResponse) -> Unit
)

data class AccountTransactionOptions(
    val transactionTypes: List<String>,
    val sortOptions: List<String>
)

// ============================================================
// FILTER + DATE ENGINE (merged into single object, 2 functions)
// ============================================================

private object AccountFilterEngine {

    fun applyFilters(
        transactions: List<TransactionResponse>,
        selectedTypes: Set<String>,
        searchQuery: String,
        selectedSort: String
    ): List<TransactionResponse> {
        val filtered = transactions.filter { t ->
            val typeMatch = selectedTypes.isEmpty() ||
                    (selectedTypes.contains("Cash In") && t.transaction_type == "cash-in") ||
                    (selectedTypes.contains("Cash Out") && t.transaction_type == "cash-out")
            val searchMatch = searchQuery.isEmpty() ||
                    t.reference_number.lowercase().contains(searchQuery.lowercase()) ||
                    (t.customer_name?.lowercase()?.contains(searchQuery.lowercase()) ?: false)
            typeMatch && searchMatch
        }
        return when (selectedSort) {
            "Oldest" -> filtered.sortedBy { parseSaveDate(it) }
            "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
            "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
            else -> filtered.sortedByDescending { parseSaveDate(it) }
        }
    }

    private fun parseSaveDate(transaction: TransactionResponse): Long {
        fun parse(raw: String?): Long {
            if (raw.isNullOrBlank() || raw.startsWith("No date")) return 0L
            for (p in listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd",
                "MMM dd, yyyy hh:mm a",
                "MMM dd, yyyy"
            )) {
                try {
                    val fmt = SimpleDateFormat(p, Locale.US).apply {
                        if (p.contains("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                    }
                    fmt.parse(raw)?.let { return it.time }
                } catch (_: ParseException) {}
            }
            return 0L
        }
        return parse(transaction.created_at).takeIf { it > 0 } ?: parse(transaction.date_time)
    }
}

// ============================================================
// ACTIVITY
// ============================================================

class AccountTransactionHistoryActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var filteredTransactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var searchQuery by mutableStateOf("")
    private var selectedTypes by mutableStateOf<Set<String>>(emptySet())
    private var selectedSort by mutableStateOf("Newest")

    private var accountId by mutableStateOf("")
    private var accountNumber by mutableStateOf("")
    private var walletType by mutableStateOf("")
    private var isAuthenticated by mutableStateOf(false)

    private val transactionTypes = listOf("Cash In", "Cash Out")
    private val sortOptions = listOf("Newest", "Oldest", "Name A–Z", "Name Z–A")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        accountId = intent.getStringExtra("account_id") ?: ""
        accountNumber = intent.getStringExtra("account_number") ?: ""
        walletType = intent.getStringExtra("wallet_type") ?: ""

        lifecycleScope.launch {
            var user: User? = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }
            if (user != null) {
                isAuthenticated = true
                loadTransactions()
            } else {
                isAuthenticated = false
                redirectToLogin()
            }
        }

        setContent {
            CIOTRACKTheme {
                AccountTransactionHistoryScreen(
                    state = AccountTransactionState(
                        transactions = filteredTransactions,
                        allTransactions = transactions,
                        isLoading = isLoading,
                        searchQuery = searchQuery,
                        selectedTypes = selectedTypes,
                        selectedSort = selectedSort,
                        accountNumber = accountNumber,
                        walletType = walletType
                    ),
                    options = AccountTransactionOptions(transactionTypes, sortOptions),
                    callbacks = AccountTransactionCallbacks(
                        onSearchChange = { searchQuery = it; applyFilters() },
                        onTypesChanged = { selectedTypes = it; applyFilters() },
                        onSortSelected = { selectedSort = it; applyFilters() },
                        onRefresh = { lifecycleScope.launch { if (isAuthenticated) loadTransactions() } },
                        onBackClick = { finish() },
                        onClearFilters = {
                            selectedTypes = emptySet()
                            searchQuery = ""
                            selectedSort = "Newest"
                            applyFilters()
                        },
                        onTransactionClick = { t -> navigateToTransactionDetail(t) }
                    )
                )
            }
        }
    }

    private fun redirectToLogin() {
        Toast.makeText(this, "Session expired. Please login again.", Toast.LENGTH_LONG).show()
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun navigateToTransactionDetail(transaction: TransactionResponse) {
        startActivity(Intent(this, TransactionDetailActivity::class.java).apply {
            putExtra("transaction_id", transaction.id)
            putExtra("reference_number", transaction.reference_number)
            putExtra("customer_name", transaction.customer_name ?: "")
            putExtra("customer_phone", transaction.customer_phone ?: "")
            putExtra("amount", transaction.amount)
            putExtra("service_fee", transaction.service_fee)
            putExtra("transaction_type", transaction.transaction_type)
            putExtra("date_time", transaction.date_time)
            putExtra("wallet_type", transaction.wallet_type)
            putExtra("account_number", accountNumber)
            putExtra("status", transaction.status)
            putExtra("saved_date_time", transaction.created_at ?: "")
        })
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch { loadTransactions() }
        }
    }

    private fun applyFilters() {
        filteredTransactions = AccountFilterEngine.applyFilters(
            transactions = transactions,
            selectedTypes = selectedTypes,
            searchQuery = searchQuery,
            selectedSort = selectedSort
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadTransactions() {
        isLoading = true
        try {
            val user = repository.getCurrentUser()
            if (user == null) {
                isAuthenticated = false
                redirectToLogin()
                return
            }
            val result = repository.getTransactions(walletType = walletType)
            if (result.isSuccess) {
                val all = result.getOrNull() ?: emptyList()
                transactions = all.filter { it.account_id == accountId }
                applyFilters()
            } else {
                Toast.makeText(
                    this,
                    "Failed to load transactions: ${result.exceptionOrNull()?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: RuntimeException) {
            Log.e("AccountTransactionHistory", "Exception loading transactions: ${e.message}", e)
            Toast.makeText(this, "Error loading transactions: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }
}

// ============================================================
// SCREEN (TopBar + filter section + list + dialog all inlined)
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountTransactionHistoryScreen(
    state: AccountTransactionState,
    options: AccountTransactionOptions,
    callbacks: AccountTransactionCallbacks
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    var showFilterDialog by remember { mutableStateOf(false) }
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val primary = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Account Transactions", fontWeight = FontWeight.Bold, color = onPrimary)
                        Text(
                            "${state.walletType} - ${state.accountNumber}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onPrimary.copy(alpha = 0.8f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = onPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = callbacks.onRefresh) {
                        Icon(Icons.Default.Refresh, "Refresh", tint = onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = primary)
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Filter card
            Card(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = callbacks.onSearchChange,
                        placeholder = { Text("Search by ref or name", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = primary) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true
                    )

                    OutlinedButton(
                        onClick = { showFilterDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = primary)
                    ) {
                        Icon(Icons.Default.FilterList, null, tint = primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (state.selectedTypes.isNotEmpty()) "Filter (${state.selectedTypes.size} selected)" else "Filter by Type",
                            color = primary,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Default.ArrowDropDown, null, tint = primary)
                    }

                    if (state.selectedTypes.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.selectedTypes.forEach { type ->
                                InputChip(
                                    selected = true,
                                    onClick = { callbacks.onTypesChanged(state.selectedTypes - type) },
                                    label = { Text(type) },
                                    trailingIcon = { Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }
                    }

                    Text(
                        "Sort by",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        options.sortOptions.forEach { sort ->
                            FilterChip(
                                selected = state.selectedSort == sort,
                                onClick = { callbacks.onSortSelected(sort) },
                                label = { Text(sort, maxLines = 1) }
                            )
                        }
                    }

                    if (state.selectedTypes.isNotEmpty() || state.searchQuery.isNotEmpty()) {
                        TextButton(onClick = callbacks.onClearFilters, modifier = Modifier.align(Alignment.End)) {
                            Text("Clear All", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // Results summary
            if (!state.isLoading && state.transactions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${state.transactions.size} Transaction${if (state.transactions.size > 1) "s" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Sorted: ${state.selectedSort}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // List / loading / empty
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = primary)
                        Spacer(Modifier.height(16.dp))
                        Text("Loading transactions...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                state.transactions.isEmpty() -> {
                    val hasFilters = state.selectedTypes.isNotEmpty() || state.searchQuery.isNotEmpty()
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("📋", style = MaterialTheme.typography.displayLarge)
                            Text("No transactions found", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                if (hasFilters) "Try adjusting your filters" else "Start scanning receipts to see transactions here",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.transactions) { transaction ->
                        AccountTransactionCard(
                            transaction = transaction,
                            currencyFormat = currencyFormat,
                            onClick = { callbacks.onTransactionClick(transaction) }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }

        if (showFilterDialog) {
            AlertDialog(
                onDismissRequest = { showFilterDialog = false },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Filter by Type", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { callbacks.onTypesChanged(emptySet()) }) {
                            Text("Clear", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        options.transactionTypes.forEach { type ->
                            val checked = state.selectedTypes.contains(type)
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { callbacks.onTypesChanged(if (checked) state.selectedTypes - type else state.selectedTypes + type) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { c ->
                                        callbacks.onTypesChanged(if (c) state.selectedTypes + type else state.selectedTypes - type)
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = primary, checkmarkColor = Color.White)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(type, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { showFilterDialog = false },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primary),
                        modifier = Modifier.width(120.dp)
                    ) {
                        Text("Apply", fontWeight = FontWeight.Medium)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showFilterDialog = false }) {
                        Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                    }
                }
            )
        }
    }
}

// ============================================================
// TRANSACTION CARD
// ============================================================

@Composable
fun AccountTransactionCard(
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
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    transaction.customer_name ?: "Unknown Customer",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f) else Color(0xFFC62828).copy(alpha = 0.15f)
                ) {
                    Text(
                        if (isCashIn) "Cash In" else "Cash Out",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))

            // Meta row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    transaction.wallet_type,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                if (hasValidDate) {
                    Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        formatDateTime(transaction.date_time),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))

            // Footer row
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
                    val (bg, fg) = when (transaction.status.lowercase()) {
                        "completed" -> Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
                        "pending" -> Color(0xFFE65100).copy(alpha = 0.15f) to Color(0xFFE65100)
                        "failed" -> Color(0xFFC62828).copy(alpha = 0.15f) to Color(0xFFC62828)
                        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(shape = RoundedCornerShape(4.dp), color = bg) {
                        Text(
                            transaction.status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = fg
                        )
                    }
                }
            }
        }
    }
}