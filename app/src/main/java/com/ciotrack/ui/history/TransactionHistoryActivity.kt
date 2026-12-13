package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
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
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.profile.ProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

data class TransactionHistoryState(
    val transactions: List<TransactionResponse>,
    val isLoading: Boolean,
    val searchQuery: String,
    val selectedTypes: Set<String>,
    val selectedWallets: Set<String>,
    val selectedSort: String,
    val hasAccounts: Boolean,
    val selectedTab: Int
)

data class TransactionHistoryCallbacks(
    val onSearchChange: (String) -> Unit,
    val onTypesChanged: (Set<String>) -> Unit,
    val onWalletsChanged: (Set<String>) -> Unit,
    val onSortSelected: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onBackClick: () -> Unit,
    val onClearFilters: () -> Unit,
    val onManageAccounts: () -> Unit,
    val onTransactionClick: (TransactionResponse) -> Unit,
    val onFrequentCustomersClick: () -> Unit,
    val onTabSelected: (Int) -> Unit
)

data class TransactionHistoryOptions(
    val typeOptions: List<String>,
    val walletOptions: List<String>,
    val sortOptions: List<String>
)

// ============================================================
// DATE + FILTER + SORT HELPERS — merged into 2 functions
// ============================================================

private val DATE_PATTERNS = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
    "yyyy-MM-dd'T'HH:mm:ss'Z'",
    "yyyy-MM-dd HH:mm:ss",
    "yyyy-MM-dd",
    "MMM dd, yyyy hh:mm a",
    "MMM dd, yyyy"
)

private fun parseTransactionDate(transaction: TransactionResponse): Long {
    fun parse(raw: String?): Long {
        if (raw.isNullOrBlank() || raw.startsWith("No date")) return 0L
        return DATE_PATTERNS.firstNotNullOfOrNull { pattern ->
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                    if (pattern.contains("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }
                fmt.parse(raw)?.time
            } catch (_: ParseException) { null }
        } ?: 0L
    }
    return parse(transaction.created_at).takeIf { it > 0L } ?: parse(transaction.date_time)
}

private fun applyAllFilters(
    transactions: List<TransactionResponse>,
    selectedTypes: Set<String>,
    selectedWallets: Set<String>,
    searchQuery: String,
    selectedSort: String
): List<TransactionResponse> {
    val lowerQuery = searchQuery.lowercase()
    val filtered = transactions.filter { t ->
        val typeOk = selectedTypes.isEmpty() ||
                (selectedTypes.contains("Cash In") && t.transaction_type == "cash-in") ||
                (selectedTypes.contains("Cash Out") && t.transaction_type == "cash-out")
        val walletOk = selectedWallets.isEmpty() || selectedWallets.contains(t.wallet_type)
        val searchOk = searchQuery.isEmpty() ||
                t.reference_number.lowercase().contains(lowerQuery) ||
                (t.customer_name?.lowercase()?.contains(lowerQuery) ?: false)
        typeOk && walletOk && searchOk
    }
    return when (selectedSort) {
        "Oldest" -> filtered.sortedBy { parseTransactionDate(it) }
        "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
        "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
        else -> filtered.sortedByDescending { parseTransactionDate(it) }
    }
}

// ============================================================
// ACTIVITY
// ============================================================

class TransactionHistoryActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var filteredTransactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var searchQuery by mutableStateOf("")
    private var selectedTypes by mutableStateOf<Set<String>>(emptySet())
    private var selectedWallets by mutableStateOf<Set<String>>(emptySet())
    private var selectedSort by mutableStateOf("Newest")
    private var isAuthenticated by mutableStateOf(false)
    private var hasAccounts by mutableStateOf(false)
    private var selectedTab by mutableStateOf(2)

    private val accountNumberCache = mutableMapOf<String, String>()
    private val typeOptions = listOf("Cash In", "Cash Out")
    private val walletOptions = listOf("GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")
    private val sortOptions = listOf("Newest", "Oldest", "Name A–Z", "Name Z–A")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        launchAfterAuthCheck()
        setContent {
            CIOTRACKTheme {
                TransactionHistoryScreen(
                    state = TransactionHistoryState(
                        transactions = filteredTransactions, isLoading = isLoading,
                        searchQuery = searchQuery, selectedTypes = selectedTypes,
                        selectedWallets = selectedWallets, selectedSort = selectedSort,
                        hasAccounts = hasAccounts, selectedTab = selectedTab
                    ),
                    callbacks = buildCallbacks(),
                    options = TransactionHistoryOptions(typeOptions, walletOptions, sortOptions)
                )
            }
        }
    }

    private fun launchAfterAuthCheck() {
        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300); user = repository.getCurrentUser(); attempts++
            }
            if (user == null) {
                Toast.makeText(this@TransactionHistoryActivity, "Session expired.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@TransactionHistoryActivity, LoginActivity::class.java))
                finish()
            } else {
                isAuthenticated = true
                checkAccountsAndLoad()
            }
        }
    }

    private fun buildCallbacks() = TransactionHistoryCallbacks(
        onSearchChange = { searchQuery = it; applyFilters() },
        onTypesChanged = { t -> selectedTypes = t; applyFilters() },
        onWalletsChanged = { w -> selectedWallets = w; applyFilters() },
        onSortSelected = { s -> selectedSort = s; applyFilters() },
        onRefresh = { lifecycleScope.launch { if (isAuthenticated) checkAccountsAndLoad() } },
        onBackClick = { finish() },
        onClearFilters = {
            selectedTypes = emptySet(); selectedWallets = emptySet()
            searchQuery = ""; selectedSort = "Newest"; applyFilters()
        },
        onManageAccounts = { navigateTo(AccountManagementActivity::class.java) },
        onTransactionClick = { t -> openTransactionDetail(t) },
        onFrequentCustomersClick = {
            startActivity(Intent(this@TransactionHistoryActivity, FrequentCustomersActivity::class.java))
        },
        onTabSelected = { tab ->
            if (tab != selectedTab) {
                selectedTab = tab
                when (tab) {
                    0 -> navigateTo(DashboardActivity::class.java)
                    1 -> navigateTo(CaptureActivity::class.java)
                    3 -> navigateTo(AccountManagementActivity::class.java)
                    4 -> navigateTo(ProfileActivity::class.java)
                }
            }
        }
    )

    private fun openTransactionDetail(t: TransactionResponse) {
        lifecycleScope.launch {
            val acc = accountNumberCache[t.account_id] ?: run {
                val r = repository.getEWalletAccounts()
                val found = r.getOrNull()?.find { it.id == t.account_id }?.accountNumber ?: t.account_id
                accountNumberCache[t.account_id] = found
                found
            }
            startActivity(Intent(this@TransactionHistoryActivity, TransactionDetailActivity::class.java).apply {
                putExtra("transaction_id", t.id); putExtra("reference_number", t.reference_number)
                putExtra("customer_name", t.customer_name ?: ""); putExtra("customer_phone", t.customer_phone ?: "")
                putExtra("amount", t.amount); putExtra("service_fee", t.service_fee)
                putExtra("transaction_type", t.transaction_type); putExtra("date_time", t.date_time)
                putExtra("wallet_type", t.wallet_type); putExtra("account_number", acc)
                putExtra("status", t.status); putExtra("saved_date_time", t.created_at ?: "")
            })
        }
    }

    private fun navigateTo(activityClass: Class<*>) {
        startActivity(Intent(this, activityClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume(); selectedTab = 2
        if (isAuthenticated) lifecycleScope.launch { checkAccountsAndLoad() }
    }

    private suspend fun checkAccountsAndLoad() {
        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            val accounts = result.getOrNull()
            hasAccounts = !accounts.isNullOrEmpty()
            accounts?.forEach { accountNumberCache[it.id] = it.accountNumber }
        } else hasAccounts = false

        isLoading = true
        try {
            val user = repository.getCurrentUser()
            if (user == null) {
                isAuthenticated = false
                Toast.makeText(this, "Session expired.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this, LoginActivity::class.java)); finish(); return
            }
            val r = repository.getTransactions(null, null, null, null)
            if (r.isSuccess) { transactions = r.getOrNull() ?: emptyList(); applyFilters() }
            else Toast.makeText(this, "Failed: ${r.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
        } finally { isLoading = false }
    }

    private fun applyFilters() {
        filteredTransactions = applyAllFilters(transactions, selectedTypes, selectedWallets, searchQuery, selectedSort)
    }
}

// ============================================================
// SCREEN — bottom bar + banners inlined
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionHistoryScreen(
    state: TransactionHistoryState,
    callbacks: TransactionHistoryCallbacks,
    options: TransactionHistoryOptions
) {
    var showFilterDialog by remember { mutableStateOf(false) }
    val activeFilters = state.selectedTypes.size + state.selectedWallets.size
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Transaction History", fontWeight = FontWeight.Bold, color = onPrimary)
                        Text("${state.transactions.size} Transactions",
                            style = MaterialTheme.typography.bodySmall, color = onPrimary.copy(alpha = 0.8f))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = onPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = callbacks.onFrequentCustomersClick) {
                        Icon(Icons.Default.People, "Frequent Customers", tint = onPrimary)
                    }
                    IconButton(onClick = callbacks.onRefresh) {
                        Icon(Icons.Default.Refresh, "Refresh", tint = onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val navItems = listOf(
                    Triple(Icons.Default.Home, "Dashboard", 0),
                    Triple(Icons.Default.Add, "Capture", 1),
                    Triple(Icons.AutoMirrored.Filled.List, "History", 2),
                    Triple(Icons.Default.AccountBox, "Accounts", 3),
                    Triple(Icons.Default.Person, "Profile", 4)
                )
                navItems.forEach { (icon, label, idx) ->
                    NavigationBarItem(
                        icon = { Icon(icon, label) }, label = { Text(label) },
                        selected = state.selectedTab == idx, onClick = { callbacks.onTabSelected(idx) }
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            HistoryFiltersCard(state, options, callbacks, onShowDialog = { showFilterDialog = true })
            if (!state.hasAccounts) {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("No e-wallet accounts found", fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer)
                            Text("Add an account to start tracking", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                        Button(onClick = callbacks.onManageAccounts, shape = RoundedCornerShape(8.dp)) {
                            Text("Add Account")
                        }
                    }
                }
            }
            if (!state.isLoading && state.transactions.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${state.transactions.size} Transaction${if (state.transactions.size > 1) "s" else ""}",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Sorted: ${state.selectedSort}", style = MaterialTheme.typography.bodySmall)
                }
            }
            HistoryContent(state, callbacks)
        }
        if (showFilterDialog) {
            HistoryFilterDialog(state, options, callbacks, onDismiss = { showFilterDialog = false })
        }
    }
}

// ============================================================
// FILTERS CARD — chips + sort row inlined
// ============================================================

@Composable
private fun HistoryFiltersCard(
    state: TransactionHistoryState,
    options: TransactionHistoryOptions,
    callbacks: TransactionHistoryCallbacks,
    onShowDialog: () -> Unit
) {
    val activeFilters = state.selectedTypes.size + state.selectedWallets.size
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = state.searchQuery, onValueChange = callbacks.onSearchChange,
                placeholder = { Text("Search by ref, name") },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), singleLine = true
            )
            OutlinedButton(
                onClick = onShowDialog, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.FilterList, null)
                Spacer(Modifier.width(8.dp))
                Text(if (activeFilters > 0) "Filter ($activeFilters selected)" else "Filter (Type / Wallet)")
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, null)
            }
            if (state.selectedTypes.isNotEmpty() || state.selectedWallets.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.selectedTypes.forEach { type ->
                        InputChip(selected = true, onClick = { callbacks.onTypesChanged(state.selectedTypes - type) },
                            label = { Text(type) },
                            trailingIcon = { Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp)) })
                    }
                    state.selectedWallets.forEach { w ->
                        InputChip(selected = true, onClick = { callbacks.onWalletsChanged(state.selectedWallets - w) },
                            label = { Text(w) },
                            trailingIcon = { Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp)) })
                    }
                }
            }
            Text("Sort by", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.sortOptions.forEach { sort ->
                    FilterChip(
                        selected = state.selectedSort == sort,
                        onClick = { callbacks.onSortSelected(sort) },
                        label = { Text(sort, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                            selectedLabelColor = MaterialTheme.colorScheme.tertiary
                        )
                    )
                }
            }
            if (activeFilters > 0 || state.searchQuery.isNotEmpty()) {
                TextButton(onClick = callbacks.onClearFilters, modifier = Modifier.align(Alignment.End)) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// ============================================================
// CONTENT — empty state inlined
// ============================================================

@Composable
private fun HistoryContent(state: TransactionHistoryState, callbacks: TransactionHistoryCallbacks) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val activeFilters = state.selectedTypes.size + state.selectedWallets.size
    when {
        state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Spacer(Modifier.height(16.dp)); Text("Loading transactions...")
            }
        }
        state.transactions.isEmpty() -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("📋", style = MaterialTheme.typography.displayLarge)
                Text("No transactions found", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        activeFilters > 0 || state.searchQuery.isNotEmpty() -> "Try adjusting your filters"
                        !state.hasAccounts -> "Add an e-wallet account to start"
                        else -> "Start scanning receipts to see transactions here"
                    },
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center
                )
            }
        }
        else -> LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.transactions) { t ->
                TransactionCard(t, currencyFormat) { callbacks.onTransactionClick(t) }
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
}

// ============================================================
// FILTER DIALOG — check rows inlined
// ============================================================

@Composable
private fun HistoryFilterDialog(
    state: TransactionHistoryState,
    options: TransactionHistoryOptions,
    callbacks: TransactionHistoryCallbacks,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Filter Transactions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    callbacks.onTypesChanged(emptySet()); callbacks.onWalletsChanged(emptySet())
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("Transaction Type", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp))
                options.typeOptions.forEach { type ->
                    val checked = state.selectedTypes.contains(type)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            callbacks.onTypesChanged(if (checked) state.selectedTypes - type else state.selectedTypes + type)
                        }.padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { c ->
                            callbacks.onTypesChanged(if (c) state.selectedTypes + type else state.selectedTypes - type)
                        })
                        Spacer(Modifier.width(8.dp))
                        Text(type)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Wallet Provider", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp))
                options.walletOptions.forEach { w ->
                    val checked = state.selectedWallets.contains(w)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            callbacks.onWalletsChanged(if (checked) state.selectedWallets - w else state.selectedWallets + w)
                        }.padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { c ->
                            callbacks.onWalletsChanged(if (c) state.selectedWallets + w else state.selectedWallets - w)
                        })
                        Spacer(Modifier.width(8.dp))
                        Text(w)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, shape = RoundedCornerShape(12.dp), modifier = Modifier.width(120.dp)) {
                Text("Apply")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// ============================================================
// TRANSACTION CARD — header/meta/footer/badges merged into one
// ============================================================

@Composable
fun TransactionCard(
    transaction: TransactionResponse,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    val isCashIn = transaction.transaction_type == "cash-in"
    val hasValidDate = transaction.date_time.isNotEmpty() && !transaction.date_time.startsWith("No date")
    val displayDate = remember(transaction.date_time) {
        if (hasValidDate) formatDateTime(transaction.date_time) else ""
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            // Header row with type badge
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(transaction.customer_name ?: "Unknown Customer",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(4.dp),
                    color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f)
                    else Color(0xFFC62828).copy(alpha = 0.15f)) {
                    Text(if (isCashIn) "Cash In" else "Cash Out",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(transaction.reference_number, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            // Meta row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                if (hasValidDate && displayDate.isNotEmpty()) {
                    Text("•", style = MaterialTheme.typography.bodySmall)
                    Text(displayDate, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            // Footer row with amount + fee + status
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("${if (isCashIn) "+" else "-"}${currencyFormat.format(transaction.amount)}",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (transaction.service_fee > 0) {
                        Text("Fee: ${currencyFormat.format(transaction.service_fee)}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    val (bg, tc) = when (transaction.status.lowercase()) {
                        "completed" -> Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
                        "pending" -> Color(0xFFE65100).copy(alpha = 0.15f) to Color(0xFFE65100)
                        "failed" -> Color(0xFFC62828).copy(alpha = 0.15f) to Color(0xFFC62828)
                        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(shape = RoundedCornerShape(4.dp), color = bg) {
                        Text(transaction.status.replaceFirstChar { it.uppercase() },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = tc)
                    }
                }
            }
        }
    }
}