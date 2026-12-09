package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class AccountTransactionHistoryActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var filteredTransactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var searchQuery by mutableStateOf("")

    // ✅ Multi-select type filter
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
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                Log.d("AccountTransactionHistory", "Attempt ${attempts + 1}: Getting user...")
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                Log.d("AccountTransactionHistory", "User found: ${user.email}")
                isAuthenticated = true
                loadTransactions()
            } else {
                Log.e("AccountTransactionHistory", "User is null after multiple attempts")
                isAuthenticated = false
                Toast.makeText(
                    this@AccountTransactionHistoryActivity,
                    "Session expired. Please login again.",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@AccountTransactionHistoryActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                AccountTransactionHistoryScreen(
                    transactions = filteredTransactions,
                    allTransactions = transactions,
                    isLoading = isLoading,
                    searchQuery = searchQuery,
                    onSearchChange = {
                        searchQuery = it
                        applyFilters()
                    },
                    selectedTypes = selectedTypes,
                    onTypesChanged = { types ->
                        selectedTypes = types
                        applyFilters()
                    },
                    selectedSort = selectedSort,
                    onSortSelected = { sort ->
                        selectedSort = sort
                        applyFilters()
                    },
                    transactionTypes = transactionTypes,
                    sortOptions = sortOptions,
                    accountNumber = accountNumber,
                    walletType = walletType,
                    onRefresh = {
                        lifecycleScope.launch {
                            if (isAuthenticated) {
                                loadTransactions()
                            }
                        }
                    },
                    onBackClick = { finish() },
                    onClearFilters = {
                        selectedTypes = emptySet()
                        searchQuery = ""
                        selectedSort = "Newest"
                        applyFilters()
                    },
                    onTransactionClick = { transaction ->
                        navigateToTransactionDetail(transaction)
                    }
                )
            }
        }
    }

    private fun navigateToTransactionDetail(transaction: TransactionResponse) {
        val intent = Intent(this, TransactionDetailActivity::class.java).apply {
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
        }
        startActivity(intent)
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch {
                loadTransactions()
            }
        }
    }

    private fun applyFilters() {
        val filtered = transactions.filter { transaction ->
            // ✅ Multi-select type filter
            val typeMatch = selectedTypes.isEmpty() || when {
                selectedTypes.contains("Cash In") && transaction.transaction_type == "cash-in" -> true
                selectedTypes.contains("Cash Out") && transaction.transaction_type == "cash-out" -> true
                else -> false
            }

            val searchMatch = searchQuery.isEmpty() ||
                    transaction.reference_number.lowercase().contains(searchQuery.lowercase()) ||
                    (transaction.customer_name?.lowercase()?.contains(searchQuery.lowercase()) ?: false)

            typeMatch && searchMatch
        }

        // ✅ FIXED SORT: based on created_at (save time) with date_time fallback
        val sorted = when (selectedSort) {
            "Oldest" -> filtered.sortedBy { parseSaveDate(it) }
            "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
            "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
            else -> filtered.sortedByDescending { parseSaveDate(it) } // Newest
        }

        filteredTransactions = sorted
        Log.d("AccountTransactionHistory", "Applied filters/sort: ${filteredTransactions.size} transactions, types=$selectedTypes, sort=$selectedSort")
    }

    // ✅ Parse the SAVE time (created_at) as primary
    private fun parseSaveDate(transaction: TransactionResponse): Long {
        val savedRaw = transaction.created_at
        if (!savedRaw.isNullOrBlank()) {
            val parsed = parseDateSafe(savedRaw)
            if (parsed > 0L) return parsed
        }
        return parseDateSafe(transaction.date_time)
    }

    private fun parseDateSafe(raw: String?): Long {
        if (raw.isNullOrBlank() || raw == "No date available" || raw.startsWith("No date")) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
            "MMM dd, yyyy hh:mm a",
            "MMM dd, yyyy"
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US).apply {
                    if (p.contains("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }
                return fmt.parse(raw)?.time ?: continue
            } catch (_: Exception) { /* next */ }
        }
        return 0L
    }

    private suspend fun loadTransactions() {
        isLoading = true

        try {
            val user = repository.getCurrentUser()
            if (user == null) {
                Log.e("AccountTransactionHistory", "User not authenticated during load")
                isLoading = false
                isAuthenticated = false
                Toast.makeText(
                    this,
                    "Session expired. Please login again.",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
                return
            }

            Log.d("AccountTransactionHistory", "Loading transactions for account: $accountId")

            val result = repository.getTransactions(
                startDate = null,
                endDate = null,
                walletType = walletType,
                searchQuery = null
            )

            if (result.isSuccess) {
                val allTransactions = result.getOrNull() ?: emptyList()
                transactions = allTransactions.filter { it.account_id == accountId }
                applyFilters()
                Log.d("AccountTransactionHistory", "Loaded ${transactions.size} transactions for account $accountNumber")
            } else {
                val error = result.exceptionOrNull()
                Log.e("AccountTransactionHistory", "Failed to load transactions: ${error?.message}")
                Toast.makeText(
                    this,
                    "Failed to load transactions: ${error?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: Exception) {
            Log.e("AccountTransactionHistory", "Exception loading transactions: ${e.message}", e)
            Toast.makeText(
                this,
                "Error loading transactions: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }

        isLoading = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountTransactionHistoryScreen(
    transactions: List<TransactionResponse>,
    allTransactions: List<TransactionResponse>,
    isLoading: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedTypes: Set<String>,
    onTypesChanged: (Set<String>) -> Unit,
    selectedSort: String,
    onSortSelected: (String) -> Unit,
    transactionTypes: List<String>,
    sortOptions: List<String>,
    accountNumber: String,
    walletType: String,
    onRefresh: () -> Unit,
    onBackClick: () -> Unit,
    onClearFilters: () -> Unit,
    onTransactionClick: (TransactionResponse) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    // ✅ Dialog state for checklist
    var showFilterDialog by remember { mutableStateOf(false) }

    val activeFilters = selectedTypes.size

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Account Transactions",
                            fontWeight = FontWeight.Bold,
                            color = onPrimaryColor
                        )
                        Text(
                            "$walletType - $accountNumber",
                            style = MaterialTheme.typography.bodySmall,
                            color = onPrimaryColor.copy(alpha = 0.8f)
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
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            tint = onPrimaryColor
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = primaryColor
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(backgroundColor)
        ) {
            // ── SEARCH + FILTER + SORT CARD ──
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = surfaceColor),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Search
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = {
                            Text(
                                "Search by ref or name",
                                color = onSurfaceVariant
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = primaryColor
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = outlineColor
                        )
                    )

                    // ✅ Filter button — opens checklist dialog
                    OutlinedButton(
                        onClick = { showFilterDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = primaryColor
                        )
                    ) {
                        Icon(
                            Icons.Default.FilterList,
                            contentDescription = null,
                            tint = primaryColor
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (activeFilters > 0)
                                "Filter (${activeFilters} selected)"
                            else
                                "Filter by Type",
                            color = primaryColor,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            tint = primaryColor
                        )
                    }

                    // Show selected filter chips (removable)
                    if (selectedTypes.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            selectedTypes.forEach { type ->
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        onTypesChanged(selectedTypes - type)
                                    },
                                    label = { Text(type) },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Remove",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }

                    // ── SORT — single-select chips (no check icon) ──
                    Text(
                        text = "Sort by",
                        style = MaterialTheme.typography.labelMedium,
                        color = onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sortOptions.forEach { sort ->
                            val isSelected = selectedSort == sort
                            // ✅ No leading check icon — highlight is the only indicator
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSortSelected(sort) },
                                label = { Text(sort, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                                    selectedLabelColor = MaterialTheme.colorScheme.tertiary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.tertiary
                                )
                            )
                        }
                    }

                    if (activeFilters > 0 || searchQuery.isNotEmpty()) {
                        TextButton(
                            onClick = onClearFilters,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(
                                "Clear All",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // ── COUNT ──
            if (!isLoading && transactions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${transactions.size} Transaction${if (transactions.size > 1) "s" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        "Sorted: $selectedSort",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }

            // ── LIST / LOADING / EMPTY ──
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = primaryColor)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Loading transactions...", color = onSurfaceVariant)
                    }
                }
            } else if (transactions.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "📋",
                            style = MaterialTheme.typography.displayLarge
                        )
                        Text(
                            "No transactions found",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            if (activeFilters > 0 || searchQuery.isNotEmpty())
                                "Try adjusting your filters"
                            else
                                "Start scanning receipts to see transactions here",
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(transactions) { transaction ->
                        AccountTransactionCard(
                            transaction = transaction,
                            currencyFormat = currencyFormat,
                            onClick = { onTransactionClick(transaction) }
                        )
                    }

                    item {
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }

        // ✅ CHECKLIST FILTER DIALOG
        if (showFilterDialog) {
            TypeFilterChecklistDialog(
                selectedTypes = selectedTypes,
                transactionTypes = transactionTypes,
                onTypesChanged = onTypesChanged,
                onDismiss = { showFilterDialog = false },
                onClearAll = { onTypesChanged(emptySet()) }
            )
        }
    }
}

// ✅ Checklist dialog for type filter
@Composable
private fun TypeFilterChecklistDialog(
    selectedTypes: Set<String>,
    transactionTypes: List<String>,
    onTypesChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onClearAll: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceColor = MaterialTheme.colorScheme.surface

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Filter by Type",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor
                )
                TextButton(onClick = onClearAll) {
                    Text(
                        "Clear",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                transactionTypes.forEach { type ->
                    val isChecked = selectedTypes.contains(type)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onTypesChanged(
                                    if (isChecked) selectedTypes - type
                                    else selectedTypes + type
                                )
                            }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked ->
                                onTypesChanged(
                                    if (checked) selectedTypes + type
                                    else selectedTypes - type
                                )
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = primaryColor,
                                checkmarkColor = Color.White
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = type,
                            style = MaterialTheme.typography.bodyLarge,
                            color = onSurfaceColor
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(120.dp)
            ) {
                Text("Apply", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    "Cancel",
                    color = onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    )
}

/* ---------- Dropdown section header (kept for compatibility) ---------- */
@Composable
private fun DropdownSectionHeader(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(8.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 1.dp
        )
    }
}

// ============================================================
// ACCOUNT TRANSACTION CARD — unchanged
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

    val displayDate = remember(transaction.date_time, hasValidDate) {
        if (hasValidDate) {
            formatDateTime(transaction.date_time)
        } else {
            ""
        }
    }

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
        colors = CardDefaults.cardColors(
            containerColor = surfaceColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // ROW 1: Customer Name + Type Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = transaction.customer_name ?: "Unknown Customer",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f) else Color(0xFFC62828).copy(alpha = 0.15f)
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

            Spacer(modifier = Modifier.height(4.dp))

            // ROW 2: Reference Number
            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            // ROW 3: Wallet • Date
            if (hasValidDate && displayDate.isNotEmpty()) {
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
                    Text(
                        "•",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        displayDate,
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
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
                            transaction.status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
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