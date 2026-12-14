@file:Suppress("TooManyFunctions", "LargeClass", "LongFile", "ComplexMethod")
package com.ciotrack.ui.history

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.profile.ProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

data class TransactionHistoryState(
    val transactions: List<TransactionResponse>, val isLoading: Boolean,
    val searchQuery: String, val selectedTypes: Set<String>,
    val selectedWallets: Set<String>, val selectedSort: String,
    val hasAccounts: Boolean, val selectedTab: Int
)
data class TransactionHistoryCallbacks(
    val onSearchChange: (String) -> Unit, val onTypesChanged: (Set<String>) -> Unit,
    val onWalletsChanged: (Set<String>) -> Unit, val onSortSelected: (String) -> Unit,
    val onRefresh: () -> Unit, val onBackClick: () -> Unit,
    val onClearFilters: () -> Unit, val onManageAccounts: () -> Unit,
    val onTransactionClick: (TransactionResponse) -> Unit,
    val onFrequentCustomersClick: () -> Unit, val onTabSelected: (Int) -> Unit
)
data class TransactionHistoryOptions(
    val typeOptions: List<String>, val walletOptions: List<String>, val sortOptions: List<String>
)

private val DATE_PATTERNS = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
    "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd",
    "MMM dd, yyyy hh:mm a", "MMM dd, yyyy"
)

private fun parseTransactionDate(t: TransactionResponse): Long {
    fun parse(raw: String?): Long {
        if (raw.isNullOrBlank() || raw.startsWith("No date")) return 0L
        return DATE_PATTERNS.firstNotNullOfOrNull { p ->
            try {
                SimpleDateFormat(p, Locale.US).apply {
                    if (p.contains("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }.parse(raw)?.time
            } catch (_: ParseException) { null }
        } ?: 0L
    }
    return parse(t.created_at).takeIf { it > 0L } ?: parse(t.date_time)
}

private fun applyAllFilters(
    txs: List<TransactionResponse>, types: Set<String>,
    wallets: Set<String>, q: String, sort: String
): List<TransactionResponse> {
    val lq = q.lowercase()
    val filtered = txs.filter { t ->
        val typeOk = types.isEmpty() ||
                (types.contains("Cash In") && t.transaction_type == "cash-in") ||
                (types.contains("Cash Out") && t.transaction_type == "cash-out")
        val walletOk = wallets.isEmpty() || wallets.contains(t.wallet_type)
        val searchOk = q.isEmpty() || t.reference_number.lowercase().contains(lq) ||
                (t.customer_name?.lowercase()?.contains(lq) ?: false)
        typeOk && walletOk && searchOk
    }
    return when (sort) {
        "Oldest" -> filtered.sortedBy { parseTransactionDate(it) }
        "Name A–Z" -> filtered.sortedBy { (it.customer_name ?: "").lowercase() }
        "Name Z–A" -> filtered.sortedByDescending { (it.customer_name ?: "").lowercase() }
        else -> filtered.sortedByDescending { parseTransactionDate(it) }
    }
}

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
                    options = TransactionHistoryOptions(
                        listOf("Cash In", "Cash Out"),
                        listOf("GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph"),
                        listOf("Newest", "Oldest", "Name A–Z", "Name Z–A")
                    )
                )
            }
        }
    }

    private fun launchAfterAuthCheck() {
        lifecycleScope.launch {
            var u = repository.getCurrentUser(); var attempts = 0
            while (u == null && attempts < 5) { delay(300); u = repository.getCurrentUser(); attempts++ }
            if (u == null) {
                Toast.makeText(this@TransactionHistoryActivity, "Session expired.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@TransactionHistoryActivity, LoginActivity::class.java))
                finish()
            } else { isAuthenticated = true; checkAccountsAndLoad() }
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
        onManageAccounts = { launchActivity(AccountManagementActivity::class.java) },
        onTransactionClick = { t -> openTransactionDetail(t) },
        onFrequentCustomersClick = { launchActivity(FrequentCustomersActivity::class.java) },
        onTabSelected = { tab ->
            if (tab != selectedTab) {
                selectedTab = tab
                val target = when (tab) {
                    0 -> DashboardActivity::class.java
                    1 -> CaptureActivity::class.java
                    3 -> AccountManagementActivity::class.java
                    4 -> ProfileActivity::class.java
                    else -> null
                }
                target?.let { launchActivity(it) }
            }
        }
    )

    private fun openTransactionDetail(t: TransactionResponse) {
        lifecycleScope.launch {
            val acc = accountNumberCache[t.account_id] ?: run {
                val r = repository.getEWalletAccounts()
                val found = r.getOrNull()?.find { it.id == t.account_id }?.accountNumber ?: t.account_id
                accountNumberCache[t.account_id] = found; found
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

    private fun launchActivity(cls: Class<*>) {
        startActivity(Intent(this, cls).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }

    override fun onResume() {
        super.onResume(); selectedTab = 2
        if (isAuthenticated) lifecycleScope.launch { checkAccountsAndLoad() }
    }

    private suspend fun checkAccountsAndLoad() {
        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            hasAccounts = !result.getOrNull().isNullOrEmpty()
            result.getOrNull()?.forEach { accountNumberCache[it.id] = it.accountNumber }
        } else hasAccounts = false
        isLoading = true
        try {
            val u = repository.getCurrentUser()
            if (u == null) {
                isAuthenticated = false
                Toast.makeText(this, "Session expired.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this, LoginActivity::class.java)); finish()
            } else {
                val r = repository.getTransactions(null, null, null, null)
                if (r.isSuccess) { transactions = r.getOrNull() ?: emptyList(); applyFilters() }
                else Toast.makeText(this, "Failed: ${r.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            }
        } finally { isLoading = false }
    }

    private fun applyFilters() {
        filteredTransactions = applyAllFilters(transactions, selectedTypes, selectedWallets, searchQuery, selectedSort)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionHistoryScreen(
    state: TransactionHistoryState,
    callbacks: TransactionHistoryCallbacks,
    options: TransactionHistoryOptions
) {
    var showFilterDialog by remember { mutableStateOf(false) }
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
        bottomBar = { HistoryBottomNav(state, callbacks) }
    ) { paddingValues ->
        Column(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            HistoryFiltersCard(state, options, callbacks, onShowDialog = { showFilterDialog = true })
            if (!state.hasAccounts) NoAccountsBanner(callbacks)
            if (!state.isLoading && state.transactions.isNotEmpty()) HistoryCountBar(state)
            HistoryContent(state, callbacks)
        }
        if (showFilterDialog) {
            HistoryFilterDialog(state, options, callbacks, onDismiss = { showFilterDialog = false })
        }
    }
}