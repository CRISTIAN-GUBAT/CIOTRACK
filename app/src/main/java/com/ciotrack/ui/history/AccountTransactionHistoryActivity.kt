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
// DATE HELPER (extracted)
// ============================================================

private object AccountDateUtils {
    private val PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd",
        "MMM dd, yyyy hh:mm a",
        "MMM dd, yyyy"
    )

    fun parseSaveDate(transaction: TransactionResponse): Long {
        val savedRaw = transaction.created_at
        if (!savedRaw.isNullOrBlank()) {
            val parsed = parseDateSafe(savedRaw)
            if (parsed > 0L) return parsed
        }
        return parseDateSafe(transaction.date_time)
    }

    fun parseDateSafe(raw: String?): Long {
        if (raw.isNullOrBlank() || raw == "No date available" || raw.startsWith("No date")) return 0L
        for (pattern in PATTERNS) {
            tryParseDate(raw, pattern)?.let { return it }
        }
        return 0L
    }

    private fun tryParseDate(raw: String, pattern: String): Long? {
        return try {
            val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                if (pattern.contains("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
            }
            fmt.parse(raw)?.time
        } catch (_: ParseException) {
            null
        }
    }
}

// ============================================================
// FILTER ENGINE (extracted)
// ============================================================

private object AccountFilterEngine {

    fun applyFilters(
        transactions: List<TransactionResponse>,
        selectedTypes: Set<String>,
        searchQuery: String,
        selectedSort: String
    ): List<TransactionResponse> {
        val filtered = transactions.filter { transaction ->
            matchesType(transaction, selectedTypes) && matchesSearch(transaction, searchQuery)
        }
        return sort(filtered, selectedSort)
    }

    private fun matchesType(transaction: TransactionResponse, types: Set<String>): Boolean {
        if (types.isEmpty()) return true
        return when {
            types.contains("Cash In") && transaction.transaction_type == "cash-in" -> true
            types.contains("Cash Out") && transaction.transaction_type == "cash-out" -> true
            else -> false
        }
    }

    private fun matchesSearch(transaction: TransactionResponse, query: String): Boolean {
        if (query.isEmpty()) return true
        val lower = query.lowercase()
        return transaction.reference_number.lowercase().contains(lower) ||
                (transaction.customer_name?.lowercase()?.contains(lower) ?: false)
    }

    private fun sort(
        transactions: List<TransactionResponse>,
        selectedSort: String
    ): List<TransactionResponse> = when (selectedSort) {
        "Oldest" -> transactions.sortedBy { AccountDateUtils.parseSaveDate(it) }
        "Name A–Z" -> transactions.sortedBy { (it.customer_name ?: "").lowercase() }
        "Name Z–A" -> transactions.sortedByDescending { (it.customer_name ?: "").lowercase() }
        else -> transactions.sortedByDescending { AccountDateUtils.parseSaveDate(it) }
    }
}

// ============================================================
// AUTH LOADER (extracted)
// ============================================================

private class AccountAuthLoader(
    private val repository: TransactionRepository,
    private val activity: ComponentActivity
) {
    suspend fun awaitCurrentUser(maxAttempts: Int = 5): User? {
        var user = repository.getCurrentUser()
        var attempts = 0
        while (user == null && attempts < maxAttempts) {
            delay(300)
            user = repository.getCurrentUser()
            attempts++
        }
        return user
    }

    fun redirectToLogin() {
        Toast.makeText(activity, "Session expired. Please login again.", Toast.LENGTH_LONG).show()
        activity.startActivity(Intent(activity, LoginActivity::class.java))
        activity.finish()
    }
}

// ============================================================
// ACTIVITY
// ============================================================

class AccountTransactionHistoryActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private lateinit var authLoader: AccountAuthLoader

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
        authLoader = AccountAuthLoader(repository, this)

        accountId = intent.getStringExtra("account_id") ?: ""
        accountNumber = intent.getStringExtra("account_number") ?: ""
        walletType = intent.getStringExtra("wallet_type") ?: ""

        loadInitialUser()

        setContent {
            CIOTRACKTheme { AccountTransactionRootContent() }
        }
    }

    private fun loadInitialUser() {
        lifecycleScope.launch {
            val user = authLoader.awaitCurrentUser()
            if (user != null) {
                isAuthenticated = true
                loadTransactions()
            } else {
                isAuthenticated = false
                authLoader.redirectToLogin()
            }
        }
    }

    @Composable
    private fun AccountTransactionRootContent() {
        AccountTransactionHistoryScreen(
            state = buildState(),
            options = AccountTransactionOptions(transactionTypes, sortOptions),
            callbacks = buildCallbacks()
        )
    }

    private fun buildState() = AccountTransactionState(
        transactions = filteredTransactions,
        allTransactions = transactions,
        isLoading = isLoading,
        searchQuery = searchQuery,
        selectedTypes = selectedTypes,
        selectedSort = selectedSort,
        accountNumber = accountNumber,
        walletType = walletType
    )

    private fun buildCallbacks() = AccountTransactionCallbacks(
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
        onTransactionClick = { transaction -> navigateToTransactionDetail(transaction) }
    )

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
                authLoader.redirectToLogin()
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
// SCREEN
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AccountTransactionTopBar(
                state.walletType, state.accountNumber,
                callbacks.onBackClick, callbacks.onRefresh
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            AccountFilterSection(
                state = state,
                options = options,
                callbacks = callbacks,
                onShowFilterDialog = { showFilterDialog = true }
            )
            AccountResultsSummary(state)
            AccountTransactionList(state, currencyFormat, callbacks)
        }

        if (showFilterDialog) {
            TypeFilterChecklistDialog(
                selectedTypes = state.selectedTypes,
                transactionTypes = options.transactionTypes,
                onTypesChanged = callbacks.onTypesChanged,
                onDismiss = { showFilterDialog = false },
                onClearAll = { callbacks.onTypesChanged(emptySet()) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountTransactionTopBar(
    walletType: String,
    accountNumber: String,
    onBackClick: () -> Unit,
    onRefresh: () -> Unit
) {
    TopAppBar(
        title = {
            Column {
                Text("Account Transactions", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                Text(
                    "$walletType - $accountNumber",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary)
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, "Refresh", tint = MaterialTheme.colorScheme.onPrimary)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun AccountFilterSection(
    state: AccountTransactionState,
    options: AccountTransactionOptions,
    callbacks: AccountTransactionCallbacks,
    onShowFilterDialog: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AccountSearchField(state.searchQuery, callbacks.onSearchChange)
            AccountFilterButton(state.selectedTypes.size, onShowFilterDialog)
            AccountSelectedTypesChips(state.selectedTypes, callbacks.onTypesChanged)
            AccountSortSection(state.selectedSort, options.sortOptions, callbacks.onSortSelected)
            AccountClearFiltersButton(state, callbacks)
        }
    }
}

@Composable
private fun AccountSearchField(searchQuery: String, onSearchChange: (String) -> Unit) {
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        placeholder = { Text("Search by ref or name", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        singleLine = true
    )
}

@Composable
private fun AccountFilterButton(activeFilters: Int, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
    ) {
        Icon(Icons.Default.FilterList, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(
            if (activeFilters > 0) "Filter ($activeFilters selected)" else "Filter by Type",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.weight(1f))
        Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AccountSelectedTypesChips(selectedTypes: Set<String>, onTypesChanged: (Set<String>) -> Unit) {
    if (selectedTypes.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        selectedTypes.forEach { type ->
            InputChip(
                selected = true,
                onClick = { onTypesChanged(selectedTypes - type) },
                label = { Text(type) },
                trailingIcon = { Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(16.dp)) }
            )
        }
    }
}

@Composable
private fun AccountSortSection(
    selectedSort: String,
    sortOptions: List<String>,
    onSortSelected: (String) -> Unit
) {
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
        sortOptions.forEach { sort ->
            FilterChip(
                selected = selectedSort == sort,
                onClick = { onSortSelected(sort) },
                label = { Text(sort, maxLines = 1) }
            )
        }
    }
}

@Composable
private fun ColumnScope.AccountClearFiltersButton(
    state: AccountTransactionState,
    callbacks: AccountTransactionCallbacks
) {
    if (state.selectedTypes.isNotEmpty() || state.searchQuery.isNotEmpty()) {
        TextButton(
            onClick = callbacks.onClearFilters,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(
                "Clear All",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun AccountResultsSummary(state: AccountTransactionState) {
    if (state.isLoading || state.transactions.isEmpty()) return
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

@Composable
private fun AccountTransactionList(
    state: AccountTransactionState,
    currencyFormat: NumberFormat,
    callbacks: AccountTransactionCallbacks
) {
    when {
        state.isLoading -> AccountTransactionsLoading()
        state.transactions.isEmpty() -> AccountTransactionsEmpty(state)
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

@Composable
private fun AccountTransactionsLoading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Loading transactions...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AccountTransactionsEmpty(state: AccountTransactionState) {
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

@Composable
private fun TypeFilterChecklistDialog(
    selectedTypes: Set<String>,
    transactionTypes: List<String>,
    onTypesChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onClearAll: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { FilterDialogTitle(onClearAll) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                transactionTypes.forEach { type ->
                    FilterChecklistRow(
                        type = type,
                        isChecked = selectedTypes.contains(type),
                        onToggle = {
                            onTypesChanged(
                                if (selectedTypes.contains(type)) selectedTypes - type
                                else selectedTypes + type
                            )
                        }
                    )
                }
            }
        },
        confirmButton = { FilterDialogApplyButton(onDismiss) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            }
        }
    )
}

@Composable
private fun FilterDialogTitle(onClearAll: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Filter by Type", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        TextButton(onClick = onClearAll) {
            Text("Clear", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun FilterChecklistRow(type: String, isChecked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = isChecked,
            onCheckedChange = { onToggle() },
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                checkmarkColor = Color.White
            )
        )
        Spacer(Modifier.width(8.dp))
        Text(type, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FilterDialogApplyButton(onDismiss: () -> Unit) {
    Button(
        onClick = onDismiss,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.width(120.dp)
    ) {
        Text("Apply", fontWeight = FontWeight.Medium)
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
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            AccountTransactionHeader(transaction, isCashIn)
            Spacer(Modifier.height(4.dp))
            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            AccountTransactionMeta(transaction)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            AccountTransactionFooter(transaction, isCashIn, currencyFormat)
        }
    }
}

@Composable
private fun AccountTransactionHeader(transaction: TransactionResponse, isCashIn: Boolean) {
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
        TransactionTypeChip(isCashIn)
    }
}

@Composable
private fun TransactionTypeChip(isCashIn: Boolean) {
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

@Composable
private fun AccountTransactionMeta(transaction: TransactionResponse) {
    val hasValidDate = transaction.date_time.isNotEmpty() &&
            transaction.date_time != "No date available" &&
            !transaction.date_time.startsWith("No date")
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
}

@Composable
private fun AccountTransactionFooter(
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
            TransactionStatusChip(transaction.status)
        }
    }
}

@Composable
private fun TransactionStatusChip(status: String) {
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