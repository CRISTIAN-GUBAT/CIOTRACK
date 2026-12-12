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

// ============================================================
// BUNDLED STATE / CALLBACKS / CONFIG
// ============================================================

data class TransactionHistoryState(
    val transactions: List<TransactionResponse>,
    val allTransactions: List<TransactionResponse>,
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

/** Bundles the two pieces of filter state used by [TransactionFilterCard]. */
private data class TransactionFilterValues(
    val searchQuery: String,
    val selectedTypes: Set<String>,
    val selectedWallets: Set<String>,
    val selectedSort: String,
    val sortOptions: List<String>,
    val activeFilters: Int
)

/** Bundles the six filter callbacks used by [TransactionFilterCard]. */
private data class TransactionFilterActions(
    val onSearchChange: (String) -> Unit,
    val onTypesChanged: (Set<String>) -> Unit,
    val onWalletsChanged: (Set<String>) -> Unit,
    val onSortSelected: (String) -> Unit,
    val onFilterClick: () -> Unit,
    val onClearFilters: () -> Unit
)

/** Bundles the state + callbacks for [FilterDialogBody]. */
private data class FilterDialogConfig(
    val selectedTypes: Set<String>,
    val selectedWallets: Set<String>,
    val typeOptions: List<String>,
    val walletOptions: List<String>
)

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

        startAuthAndInitialLoad()
        setContent { CIOTRACKTheme { TransactionHistoryRootContent() } }
    }

    private fun startAuthAndInitialLoad() {
        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                Log.d("TransactionHistory", "Attempt ${attempts + 1}: Getting user...")
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                Log.d("TransactionHistory", "User found: ${user.email}")
                isAuthenticated = true
                checkAccounts()
                loadTransactions()
            } else {
                Log.e("TransactionHistory", "User is null after multiple attempts")
                isAuthenticated = false
                Toast.makeText(
                    this@TransactionHistoryActivity,
                    "Session expired. Please login again.",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@TransactionHistoryActivity, LoginActivity::class.java))
                finish()
            }
        }
    }

    @Composable
    private fun TransactionHistoryRootContent() {
        TransactionHistoryScreen(
            state = buildState(),
            callbacks = buildCallbacks(),
            options = TransactionHistoryOptions(
                typeOptions = typeOptions,
                walletOptions = walletOptions,
                sortOptions = sortOptions
            )
        )
    }

    private fun buildState() = TransactionHistoryState(
        transactions = filteredTransactions,
        allTransactions = transactions,
        isLoading = isLoading,
        searchQuery = searchQuery,
        selectedTypes = selectedTypes,
        selectedWallets = selectedWallets,
        selectedSort = selectedSort,
        hasAccounts = hasAccounts,
        selectedTab = selectedTab
    )

    private fun buildCallbacks() = TransactionHistoryCallbacks(
        onSearchChange = {
            searchQuery = it
            applyFilters()
        },
        onTypesChanged = { types ->
            selectedTypes = types
            applyFilters()
        },
        onWalletsChanged = { wallets ->
            selectedWallets = wallets
            applyFilters()
        },
        onSortSelected = { sort ->
            selectedSort = sort
            applyFilters()
        },
        onRefresh = {
            lifecycleScope.launch {
                if (isAuthenticated) loadTransactions()
            }
        },
        onBackClick = { finish() },
        onClearFilters = {
            selectedTypes = emptySet()
            selectedWallets = emptySet()
            searchQuery = ""
            selectedSort = "Newest"
            applyFilters()
        },
        onManageAccounts = {
            navigateTo(AccountManagementActivity::class.java)
        },
        onTransactionClick = { transaction ->
            lifecycleScope.launch {
                navigateToTransactionDetail(transaction)
            }
        },
        onFrequentCustomersClick = {
            startActivity(
                Intent(this@TransactionHistoryActivity, FrequentCustomersActivity::class.java)
            )
        },
        onTabSelected = { tab -> handleTabSelection(tab) }
    )

    private fun handleTabSelection(tab: Int) {
        if (tab == selectedTab) return
        selectedTab = tab
        when (tab) {
            0 -> navigateTo(DashboardActivity::class.java)
            1 -> navigateTo(CaptureActivity::class.java)
            3 -> navigateTo(AccountManagementActivity::class.java)
            4 -> navigateTo(ProfileActivity::class.java)
        }
    }

    private fun navigateTo(activityClass: Class<*>) {
        val intent = Intent(this, activityClass)
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private suspend fun navigateToTransactionDetail(transaction: TransactionResponse) {
        val accountNumber = resolveAccountNumber(transaction)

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

    private suspend fun resolveAccountNumber(transaction: TransactionResponse): String {
        accountNumberCache[transaction.account_id]?.let { return it }

        val accountsResult = repository.getEWalletAccounts()
        if (accountsResult.isSuccess) {
            val accounts = accountsResult.getOrNull()
            accounts?.find { it.id == transaction.account_id }?.let { account ->
                accountNumberCache[transaction.account_id] = account.accountNumber
                return account.accountNumber
            }
        }
        return transaction.account_id
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 2
        if (isAuthenticated) {
            lifecycleScope.launch {
                checkAccounts()
                loadTransactions()
            }
        }
    }

    private suspend fun checkAccounts() {
        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            val accounts = result.getOrNull()
            hasAccounts = !accounts.isNullOrEmpty()
            accounts?.forEach { account ->
                accountNumberCache[account.id] = account.accountNumber
            }
            Log.d("TransactionHistory", "Has accounts: $hasAccounts, Cached: ${accountNumberCache.size}")
        } else {
            hasAccounts = false
        }
    }

    private fun applyFilters() {
        val filtered = transactions.filter { transaction ->
            val typeMatch = selectedTypes.isEmpty() || matchesType(transaction, selectedTypes)
            val walletMatch = selectedWallets.isEmpty() || selectedWallets.contains(transaction.wallet_type)
            val searchMatch = searchQuery.isEmpty() || matchesSearch(transaction, searchQuery)
            typeMatch && walletMatch && searchMatch
        }

        val sorted = when (selectedSort) {
            "Oldest" -> filtered.sortedBy { parseSaveDate(it) }
            "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
            "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
            else -> filtered.sortedByDescending { parseSaveDate(it) }
        }

        filteredTransactions = sorted
        Log.d("TransactionHistory", "Applied filter/sort: ${filteredTransactions.size} transactions, types=$selectedTypes, wallets=$selectedWallets, sort=$selectedSort")
    }

    private fun matchesType(transaction: TransactionResponse, types: Set<String>): Boolean {
        return when {
            types.contains("Cash In") && transaction.transaction_type == "cash-in" -> true
            types.contains("Cash Out") && transaction.transaction_type == "cash-out" -> true
            else -> false
        }
    }

    private fun matchesSearch(transaction: TransactionResponse, query: String): Boolean {
        val lower = query.lowercase()
        return transaction.reference_number.lowercase().contains(lower) ||
                (transaction.customer_name?.lowercase()?.contains(lower) ?: false)
    }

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
            } catch (_: ParseException) { /* next */ }
        }
        return 0L
    }

    private suspend fun loadTransactions() {
        isLoading = true
        try {
            val user = repository.getCurrentUser()
            if (user == null) {
                Log.e("TransactionHistory", "User not authenticated during load")
                isAuthenticated = false
                Toast.makeText(this, "Session expired. Please login again.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
                return
            }

            Log.d("TransactionHistory", "Loading all transactions")
            val result = repository.getTransactions(
                startDate = null,
                endDate = null,
                walletType = null,
                searchQuery = null
            )

            if (result.isSuccess) {
                transactions = result.getOrNull() ?: emptyList()
                applyFilters()
                Log.d("TransactionHistory", "Loaded ${transactions.size} transactions")
            } else {
                val error = result.exceptionOrNull()
                Log.e("TransactionHistory", "Failed to load transactions: ${error?.message}")
                Toast.makeText(
                    this,
                    "Failed to load transactions: ${error?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } finally {
            isLoading = false
        }
    }
}

// ============================================================
// MAIN SCREEN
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TransactionHistoryTopBar(
                transactionCount = state.transactions.size,
                onBackClick = callbacks.onBackClick,
                onFrequentCustomersClick = callbacks.onFrequentCustomersClick,
                onRefresh = callbacks.onRefresh
            )
        },
        bottomBar = {
            TransactionHistoryBottomNav(state.selectedTab, callbacks.onTabSelected)
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            TransactionFilterCard(
                values = TransactionFilterValues(
                    searchQuery = state.searchQuery,
                    selectedTypes = state.selectedTypes,
                    selectedWallets = state.selectedWallets,
                    selectedSort = state.selectedSort,
                    sortOptions = options.sortOptions,
                    activeFilters = activeFilters
                ),
                actions = TransactionFilterActions(
                    onSearchChange = callbacks.onSearchChange,
                    onTypesChanged = callbacks.onTypesChanged,
                    onWalletsChanged = callbacks.onWalletsChanged,
                    onSortSelected = callbacks.onSortSelected,
                    onFilterClick = { showFilterDialog = true },
                    onClearFilters = callbacks.onClearFilters
                )
            )

            if (!state.hasAccounts) {
                NoAccountsBanner(onManageAccounts = callbacks.onManageAccounts)
            }

            if (!state.isLoading && state.transactions.isNotEmpty()) {
                TransactionCountBar(
                    count = state.transactions.size,
                    selectedSort = state.selectedSort
                )
            }

            TransactionListSection(
                state = state,
                activeFilters = activeFilters,
                onTransactionClick = callbacks.onTransactionClick
            )
        }

        if (showFilterDialog) {
            FilterChecklistDialog(
                config = FilterDialogConfig(
                    selectedTypes = state.selectedTypes,
                    selectedWallets = state.selectedWallets,
                    typeOptions = options.typeOptions,
                    walletOptions = options.walletOptions
                ),
                onTypesChanged = callbacks.onTypesChanged,
                onWalletsChanged = callbacks.onWalletsChanged,
                onDismiss = { showFilterDialog = false },
                onClearAll = {
                    callbacks.onTypesChanged(emptySet())
                    callbacks.onWalletsChanged(emptySet())
                }
            )
        }
    }
}

// ============================================================
// TOP BAR
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionHistoryTopBar(
    transactionCount: Int,
    onBackClick: () -> Unit,
    onFrequentCustomersClick: () -> Unit,
    onRefresh: () -> Unit
) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    TopAppBar(
        title = {
            Column {
                Text("Transaction History", fontWeight = FontWeight.Bold, color = onPrimaryColor)
                Text(
                    "$transactionCount Transactions",
                    style = MaterialTheme.typography.bodySmall,
                    color = onPrimaryColor.copy(alpha = 0.8f)
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = onPrimaryColor)
            }
        },
        actions = {
            IconButton(onClick = onFrequentCustomersClick) {
                Icon(Icons.Default.People, contentDescription = "Frequent Customers", tint = onPrimaryColor)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = onPrimaryColor)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

// ============================================================
// BOTTOM NAV
// ============================================================

@Composable
private fun TransactionHistoryBottomNav(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            icon = { Icon(Icons.Default.Home, contentDescription = "Dashboard") },
            label = { Text("Dashboard") },
            selected = selectedTab == 0,
            onClick = { onTabSelected(0) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.Add, contentDescription = "Capture") },
            label = { Text("Capture") },
            selected = selectedTab == 1,
            onClick = { onTabSelected(1) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "History") },
            label = { Text("History") },
            selected = selectedTab == 2,
            onClick = { onTabSelected(2) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.AccountBox, contentDescription = "Accounts") },
            label = { Text("Accounts") },
            selected = selectedTab == 3,
            onClick = { onTabSelected(3) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.Person, contentDescription = "Profile") },
            label = { Text("Profile") },
            selected = selectedTab == 4,
            onClick = { onTabSelected(4) }
        )
    }
}

// ============================================================
// FILTER CARD
// ============================================================

@Composable
private fun TransactionFilterCard(
    values: TransactionFilterValues,
    actions: TransactionFilterActions
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = values.searchQuery,
                onValueChange = actions.onSearchChange,
                placeholder = { Text("Search by ref, name ", color = onSurfaceVariant) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = primaryColor) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                )
            )

            FilterButton(activeFilters = values.activeFilters, onClick = actions.onFilterClick)

            if (values.selectedTypes.isNotEmpty() || values.selectedWallets.isNotEmpty()) {
                SelectedFilterChips(
                    selectedTypes = values.selectedTypes,
                    selectedWallets = values.selectedWallets,
                    onTypesChanged = actions.onTypesChanged,
                    onWalletsChanged = actions.onWalletsChanged
                )
            }

            SortChips(
                selectedSort = values.selectedSort,
                sortOptions = values.sortOptions,
                onSortSelected = actions.onSortSelected
            )

            if (values.activeFilters > 0 || values.searchQuery.isNotEmpty()) {
                TextButton(
                    onClick = actions.onClearFilters,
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
}

@Composable
private fun FilterButton(activeFilters: Int, onClick: () -> Unit) {
    val primaryColor = MaterialTheme.colorScheme.primary
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = primaryColor)
    ) {
        Icon(Icons.Default.FilterList, contentDescription = null, tint = primaryColor)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            if (activeFilters > 0) "Filter ($activeFilters selected)" else "Filter (Type / Wallet)",
            color = primaryColor,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.weight(1f))
        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = primaryColor)
    }
}

@Composable
private fun SelectedFilterChips(
    selectedTypes: Set<String>,
    selectedWallets: Set<String>,
    onTypesChanged: (Set<String>) -> Unit,
    onWalletsChanged: (Set<String>) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        selectedTypes.forEach { type ->
            FilterInputChip(label = type, onRemove = { onTypesChanged(selectedTypes - type) })
        }
        selectedWallets.forEach { wallet ->
            FilterInputChip(label = wallet, onRemove = { onWalletsChanged(selectedWallets - wallet) })
        }
    }
}

@Composable
private fun FilterInputChip(label: String, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(label) },
        trailingIcon = {
            Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
        }
    )
}

@Composable
private fun SortChips(
    selectedSort: String,
    sortOptions: List<String>,
    onSortSelected: (String) -> Unit
) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = "Sort by",
        style = MaterialTheme.typography.labelMedium,
        color = onSurfaceVariant,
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
                label = { Text(sort, maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                    selectedLabelColor = MaterialTheme.colorScheme.tertiary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.tertiary
                )
            )
        }
    }
}

// ============================================================
// NO ACCOUNTS BANNER
// ============================================================

@Composable
private fun NoAccountsBanner(onManageAccounts: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "No e-wallet accounts found",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    "Add an account to start tracking transactions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            Button(
                onClick = onManageAccounts,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Add Account")
            }
        }
    }
}

// ============================================================
// COUNT BAR
// ============================================================

@Composable
private fun TransactionCountBar(count: Int, selectedSort: String) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "$count Transaction${if (count > 1) "s" else ""}",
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

// ============================================================
// LIST SECTION
// ============================================================

@Composable
private fun TransactionListSection(
    state: TransactionHistoryState,
    activeFilters: Int,
    onTransactionClick: (TransactionResponse) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    when {
        state.isLoading -> TransactionLoadingState()
        state.transactions.isEmpty() -> TransactionEmptyState(
            hasActiveFilters = activeFilters > 0 || state.searchQuery.isNotEmpty(),
            hasAccounts = state.hasAccounts
        )
        else -> TransactionList(
            transactions = state.transactions,
            currencyFormat = currencyFormat,
            onTransactionClick = onTransactionClick
        )
    }
}

@Composable
private fun TransactionLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            Text("Loading transactions...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TransactionEmptyState(hasActiveFilters: Boolean, hasAccounts: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("📋", style = MaterialTheme.typography.displayLarge)
            Text(
                "No transactions found",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                when {
                    hasActiveFilters -> "Try adjusting your filters"
                    !hasAccounts -> "Add an e-wallet account to start"
                    else -> "Start scanning receipts to see transactions here"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun TransactionList(
    transactions: List<TransactionResponse>,
    currencyFormat: NumberFormat,
    onTransactionClick: (TransactionResponse) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(transactions) { transaction ->
            TransactionCard(
                transaction = transaction,
                currencyFormat = currencyFormat,
                onClick = { onTransactionClick(transaction) }
            )
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

// ============================================================
// FILTER DIALOG
// ============================================================

@Composable
private fun FilterChecklistDialog(
    config: FilterDialogConfig,
    onTypesChanged: (Set<String>) -> Unit,
    onWalletsChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onClearAll: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { FilterDialogHeader(onClearAll) },
        text = {
            FilterDialogBody(
                config = config,
                onTypesChanged = onTypesChanged,
                onWalletsChanged = onWalletsChanged
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    )
}

@Composable
private fun FilterDialogHeader(onClearAll: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Filter Transactions",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        TextButton(onClick = onClearAll) {
            Text(
                "Clear",
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun FilterDialogBody(
    config: FilterDialogConfig,
    onTypesChanged: (Set<String>) -> Unit,
    onWalletsChanged: (Set<String>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FilterSectionHeader("Transaction Type")

        config.typeOptions.forEach { type ->
            FilterCheckboxRow(
                label = type,
                isChecked = config.selectedTypes.contains(type),
                onCheckedChange = { checked ->
                    onTypesChanged(
                        if (checked) config.selectedTypes + type else config.selectedTypes - type
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(8.dp))

        FilterSectionHeader("Wallet Provider")

        config.walletOptions.forEach { wallet ->
            FilterCheckboxRow(
                label = wallet,
                isChecked = config.selectedWallets.contains(wallet),
                onCheckedChange = { checked ->
                    onWalletsChanged(
                        if (checked) config.selectedWallets + wallet else config.selectedWallets - wallet
                    )
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun FilterSectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@Composable
private fun FilterCheckboxRow(label: String, isChecked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!isChecked) }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = isChecked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                checkmarkColor = Color.White
            )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// ============================================================
// TRANSACTION CARD
// ============================================================

@Composable
fun TransactionCard(
    transaction: TransactionResponse,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            TransactionCardHeader(transaction)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            TransactionCardDateAndWallet(transaction)
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 1.dp
            )
            Spacer(modifier = Modifier.height(8.dp))
            TransactionCardAmountRow(transaction, currencyFormat)
        }
    }
}

@Composable
private fun TransactionCardHeader(transaction: TransactionResponse) {
    val isCashIn = transaction.transaction_type == "cash-in"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = transaction.customer_name ?: "Unknown Customer",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(8.dp))
        TransactionTypeBadge(isCashIn)
    }
}

@Composable
private fun TransactionTypeBadge(isCashIn: Boolean) {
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

@Composable
private fun TransactionCardDateAndWallet(transaction: TransactionResponse) {
    val hasValidDate = transaction.date_time.isNotEmpty() &&
            transaction.date_time != "No date available" &&
            !transaction.date_time.startsWith("No date")

    val displayDate = remember(transaction.date_time, hasValidDate) {
        if (hasValidDate) formatDateTime(transaction.date_time) else ""
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            transaction.wallet_type,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        if (hasValidDate && displayDate.isNotEmpty()) {
            Text(
                "•",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                displayDate,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TransactionCardAmountRow(transaction: TransactionResponse, currencyFormat: NumberFormat) {
    val isCashIn = transaction.transaction_type == "cash-in"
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TransactionStatusBadge(transaction.status)
        }
    }
}

@Composable
private fun TransactionStatusBadge(status: String) {
    val (bgColor, textColor) = when (status.lowercase()) {
        "completed" -> Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
        "pending" -> Color(0xFFE65100).copy(alpha = 0.15f) to Color(0xFFE65100)
        "failed" -> Color(0xFFC62828).copy(alpha = 0.15f) to Color(0xFFC62828)
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(shape = RoundedCornerShape(4.dp), color = bgColor) {
        Text(
            status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = textColor
        )
    }
}