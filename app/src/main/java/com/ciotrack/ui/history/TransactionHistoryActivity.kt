package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import java.text.SimpleDateFormat
import java.util.*

class TransactionHistoryActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var filteredTransactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var searchQuery by mutableStateOf("")

    // ✅ Multi-select filters (sets instead of single values)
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

        setContent {
            CIOTRACKTheme {
                TransactionHistoryScreen(
                    transactions = filteredTransactions,
                    allTransactions = transactions,
                    isLoading = isLoading,
                    searchQuery = searchQuery,
                    onSearchChange = {
                        searchQuery = it
                        applyFilters()
                    },
                    selectedTypes = selectedTypes,
                    selectedWallets = selectedWallets,
                    onTypesChanged = { types ->
                        selectedTypes = types
                        applyFilters()
                    },
                    onWalletsChanged = { wallets ->
                        selectedWallets = wallets
                        applyFilters()
                    },
                    selectedSort = selectedSort,
                    onSortSelected = { sort ->
                        selectedSort = sort
                        applyFilters()
                    },
                    typeOptions = typeOptions,
                    walletOptions = walletOptions,
                    sortOptions = sortOptions,
                    hasAccounts = hasAccounts,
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
                        selectedWallets = emptySet()
                        searchQuery = ""
                        selectedSort = "Newest"
                        applyFilters()
                    },
                    onManageAccounts = {
                        val i = Intent(this, AccountManagementActivity::class.java)
                        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(i)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onTransactionClick = { transaction ->
                        lifecycleScope.launch {
                            navigateToTransactionDetail(transaction)
                        }
                    },
                    onFrequentCustomersClick = {
                        startActivity(
                            Intent(
                                this@TransactionHistoryActivity,
                                FrequentCustomersActivity::class.java
                            )
                        )
                    },
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
                        if (tab == selectedTab) return@TransactionHistoryScreen
                        selectedTab = tab
                        when (tab) {
                            0 -> {
                                val i = Intent(this@TransactionHistoryActivity, DashboardActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            1 -> {
                                val i = Intent(this@TransactionHistoryActivity, CaptureActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            3 -> {
                                val i = Intent(this@TransactionHistoryActivity, AccountManagementActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            4 -> {
                                val i = Intent(this@TransactionHistoryActivity, ProfileActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                        }
                    }
                )
            }
        }
    }

    private suspend fun navigateToTransactionDetail(transaction: TransactionResponse) {
        var accountNumber = transaction.account_id

        try {
            if (accountNumberCache.containsKey(transaction.account_id)) {
                accountNumber = accountNumberCache[transaction.account_id] ?: transaction.account_id
            } else {
                val accountsResult = repository.getEWalletAccounts()
                if (accountsResult.isSuccess) {
                    val accounts = accountsResult.getOrNull()
                    accounts?.find { it.id == transaction.account_id }?.let { account ->
                        accountNumber = account.accountNumber
                        accountNumberCache[transaction.account_id] = account.accountNumber
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("TransactionHistory", "Error fetching account number: ${e.message}")
        }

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
            // ✅ Type filter: matches if no type selected OR transaction type is in selected set
            val typeMatch = selectedTypes.isEmpty() || when {
                selectedTypes.contains("Cash In") && transaction.transaction_type == "cash-in" -> true
                selectedTypes.contains("Cash Out") && transaction.transaction_type == "cash-out" -> true
                else -> false
            }

            // ✅ Wallet filter: matches if no wallet selected OR wallet is in selected set
            val walletMatch = selectedWallets.isEmpty() || selectedWallets.contains(transaction.wallet_type)

            val searchMatch = searchQuery.isEmpty() ||
                    transaction.reference_number.lowercase().contains(searchQuery.lowercase()) ||
                    (transaction.customer_name?.lowercase()?.contains(searchQuery.lowercase()) ?: false)

            typeMatch && walletMatch && searchMatch
        }

        // ✅ FIXED SORT: uses created_at (save time) as primary key
        val sorted = when (selectedSort) {
            "Oldest" -> filtered.sortedBy { parseSaveDate(it) }
            "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
            "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
            else -> filtered.sortedByDescending { parseSaveDate(it) } // Newest
        }

        filteredTransactions = sorted
        Log.d("TransactionHistory", "Applied filter/sort: ${filteredTransactions.size} transactions, types=$selectedTypes, wallets=$selectedWallets, sort=$selectedSort")
    }

    // ✅ Parse the SAVE time (created_at), not the transaction date_time
    private fun parseSaveDate(transaction: TransactionResponse): Long {
        // Try created_at first (when the record was saved)
        val savedRaw = transaction.created_at
        if (!savedRaw.isNullOrBlank()) {
            val parsed = parseDateSafe(savedRaw)
            if (parsed > 0L) return parsed
        }
        // Fallback to date_time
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
                Log.e("TransactionHistory", "User not authenticated during load")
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
        } catch (e: Exception) {
            Log.e("TransactionHistory", "Exception loading transactions: ${e.message}", e)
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
fun TransactionHistoryScreen(
    transactions: List<TransactionResponse>,
    allTransactions: List<TransactionResponse>,
    isLoading: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedTypes: Set<String>,
    selectedWallets: Set<String>,
    onTypesChanged: (Set<String>) -> Unit,
    onWalletsChanged: (Set<String>) -> Unit,
    selectedSort: String,
    onSortSelected: (String) -> Unit,
    typeOptions: List<String>,
    walletOptions: List<String>,
    sortOptions: List<String>,
    hasAccounts: Boolean,
    onRefresh: () -> Unit,
    onBackClick: () -> Unit,
    onClearFilters: () -> Unit,
    onManageAccounts: () -> Unit,
    onTransactionClick: (TransactionResponse) -> Unit,
    onFrequentCustomersClick: () -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    // ✅ Dialog state for checklist filter
    var showFilterDialog by remember { mutableStateOf(false) }

    val activeFilters = selectedTypes.size + selectedWallets.size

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
                            "Transaction History",
                            fontWeight = FontWeight.Bold,
                            color = onPrimaryColor
                        )
                        Text(
                            "${transactions.size} Transactions",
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
                    IconButton(onClick = onFrequentCustomersClick) {
                        Icon(
                            Icons.Default.People,
                            contentDescription = "Frequent Customers",
                            tint = onPrimaryColor
                        )
                    }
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
        },
        bottomBar = {
            NavigationBar(
                containerColor = surfaceColor
            ) {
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
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(backgroundColor)
        ) {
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
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = {
                            Text(
                                "Search by ref, name ",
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
                                "Filter (Type / Wallet)",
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
                    if (selectedTypes.isNotEmpty() || selectedWallets.isNotEmpty()) {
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
                            selectedWallets.forEach { wallet ->
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        onWalletsChanged(selectedWallets - wallet)
                                    },
                                    label = { Text(wallet) },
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

            if (!hasAccounts) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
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
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            )
                        ) {
                            Text("Add Account")
                        }
                    }
                }
            }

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
                            else if (!hasAccounts)
                                "Add an e-wallet account to start"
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
                        TransactionCard(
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
            FilterChecklistDialog(
                selectedTypes = selectedTypes,
                selectedWallets = selectedWallets,
                typeOptions = typeOptions,
                walletOptions = walletOptions,
                onTypesChanged = onTypesChanged,
                onWalletsChanged = onWalletsChanged,
                onDismiss = { showFilterDialog = false },
                onClearAll = {
                    onTypesChanged(emptySet())
                    onWalletsChanged(emptySet())
                }
            )
        }
    }
}

@Composable
private fun FilterChecklistDialog(
    selectedTypes: Set<String>,
    selectedWallets: Set<String>,
    typeOptions: List<String>,
    walletOptions: List<String>,
    onTypesChanged: (Set<String>) -> Unit,
    onWalletsChanged: (Set<String>) -> Unit,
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
                    "Filter Transactions",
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
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // ==================== TYPE SECTION ====================
                Text(
                    "Transaction Type",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = primaryColor,
                    modifier = Modifier.padding(vertical = 8.dp)
                )

                typeOptions.forEach { type ->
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
                            .padding(vertical = 4.dp, horizontal = 4.dp),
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

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(8.dp))

                // ==================== WALLET SECTION ====================
                Text(
                    "Wallet Provider",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = primaryColor,
                    modifier = Modifier.padding(vertical = 8.dp)
                )

                walletOptions.forEach { wallet ->
                    val isChecked = selectedWallets.contains(wallet)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onWalletsChanged(
                                    if (isChecked) selectedWallets - wallet
                                    else selectedWallets + wallet
                                )
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked ->
                                onWalletsChanged(
                                    if (checked) selectedWallets + wallet
                                    else selectedWallets - wallet
                                )
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = primaryColor,
                                checkmarkColor = Color.White
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = wallet,
                            style = MaterialTheme.typography.bodyLarge,
                            color = onSurfaceColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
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

@Composable
fun TransactionCard(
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

            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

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