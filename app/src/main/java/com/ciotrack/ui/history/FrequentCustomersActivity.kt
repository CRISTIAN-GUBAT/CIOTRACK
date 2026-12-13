@file:OptIn(ExperimentalMaterial3Api::class)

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
import androidx.compose.foundation.shape.CircleShape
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
import com.ciotrack.data.models.FrequentCustomer
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

// ============================================================
// BUNDLED STATE / CALLBACKS
// ============================================================

data class FrequentCustomersState(
    val customers: List<FrequentCustomer>,
    val isLoading: Boolean,
    val searchQuery: String,
    val minTransactions: Int
)

data class FrequentCustomersCallbacks(
    val onSearchChange: (String) -> Unit,
    val onMinTransactionsChange: (Int) -> Unit,
    val onRefresh: () -> Unit,
    val onBackClick: () -> Unit,
    val onCustomerClick: (FrequentCustomer) -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

class FrequentCustomersActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var customers by mutableStateOf<List<FrequentCustomer>>(emptyList())
    private var filteredCustomers by mutableStateOf<List<FrequentCustomer>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var searchQuery by mutableStateOf("")
    private var minTransactions by mutableStateOf(2)
    private var isAuthenticated by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                isAuthenticated = true
                refreshFrequentCustomersList()
            } else {
                Toast.makeText(
                    this@FrequentCustomersActivity,
                    "Session expired. Please login again.",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@FrequentCustomersActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                FrequentCustomersScreen(
                    state = FrequentCustomersState(
                        customers = filteredCustomers,
                        isLoading = isLoading,
                        searchQuery = searchQuery,
                        minTransactions = minTransactions
                    ),
                    callbacks = FrequentCustomersCallbacks(
                        onSearchChange = {
                            searchQuery = it
                            applyFilter()
                        },
                        onMinTransactionsChange = { newMin ->
                            minTransactions = newMin
                            lifecycleScope.launch { refreshFrequentCustomersList() }
                        },
                        onRefresh = {
                            lifecycleScope.launch { refreshFrequentCustomersList() }
                        },
                        onBackClick = { finish() },
                        onCustomerClick = { customer -> navigateToCustomerDetail(customer) }
                    )
                )
            }
        }
    }

    private fun navigateToCustomerDetail(customer: FrequentCustomer) {
        val intent = Intent(this, CustomerDetailActivity::class.java).apply {
            putExtra("customer_name", customer.customerName)
            putExtra("customer_phone", customer.customerPhone)
        }
        startActivity(intent)
    }

    private fun applyFilter() {
        filteredCustomers = if (searchQuery.isEmpty()) {
            customers
        } else {
            val q = searchQuery.lowercase()
            customers.filter { c ->
                c.customerName.lowercase().contains(q) ||
                        c.customerPhone.lowercase().contains(q) ||
                        c.walletTypes.any { it.lowercase().contains(q) }
            }
        }
    }

    private suspend fun refreshFrequentCustomersList() {
        isLoading = true
        try {
            val result = repository.getFrequentCustomers(minTransactions = minTransactions)
            if (result.isSuccess) {
                customers = result.getOrNull() ?: emptyList()
                applyFilter()
                Log.d("FrequentCustomers", "Loaded ${customers.size} frequent customers")
            } else {
                val error = result.exceptionOrNull()
                Log.w("FrequentCustomers", "Failed to load frequent customers", error)
                Toast.makeText(
                    this,
                    "Failed to load frequent customers. Please try again.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } finally {
            isLoading = false
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch { refreshFrequentCustomersList() }
        }
    }
}

// ============================================================
// MAIN SCREEN
// ============================================================

@Composable
fun FrequentCustomersScreen(
    state: FrequentCustomersState,
    callbacks: FrequentCustomersCallbacks
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FrequentCustomersTopBar(
                count = state.customers.size,
                minTransactions = state.minTransactions,
                onBackClick = callbacks.onBackClick,
                onRefresh = callbacks.onRefresh
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            FrequentCustomersSearchCard(
                searchQuery = state.searchQuery,
                minTransactions = state.minTransactions,
                onSearchChange = callbacks.onSearchChange,
                onMinTransactionsChange = callbacks.onMinTransactionsChange
            )

            FrequentCustomersBody(
                state = state,
                currencyFormat = currencyFormat,
                onCustomerClick = callbacks.onCustomerClick
            )
        }
    }
}

@Composable
private fun FrequentCustomersTopBar(
    count: Int,
    minTransactions: Int,
    onBackClick: () -> Unit,
    onRefresh: () -> Unit
) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    TopAppBar(
        title = {
            Column {
                Text("Frequent Customers", fontWeight = FontWeight.Bold, color = onPrimaryColor)
                Text(
                    "$count customer${if (count != 1) "s" else ""} with $minTransactions+ transactions",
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
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = onPrimaryColor)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

// ✅ FIXED: split into SearchTextField + MinTransactionsDropdown (was 76 lines → now ~50)
@Composable
private fun FrequentCustomersSearchCard(
    searchQuery: String,
    minTransactions: Int,
    onSearchChange: (String) -> Unit,
    onMinTransactionsChange: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            FrequentCustomersSearchField(searchQuery, onSearchChange)
            Spacer(modifier = Modifier.height(12.dp))
            FrequentCustomersMinTransactionsDropdown(minTransactions, onMinTransactionsChange)
        }
    }
}

@Composable
private fun FrequentCustomersSearchField(
    searchQuery: String,
    onSearchChange: (String) -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        placeholder = { Text("Search name, phone, or wallet", color = onSurfaceVariant) },
        leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = null, tint = primaryColor)
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = primaryColor,
            unfocusedBorderColor = outlineColor
        )
    )
}

@Composable
private fun FrequentCustomersMinTransactionsDropdown(
    minTransactions: Int,
    onMinTransactionsChange: (Int) -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    var expandedMin by remember { mutableStateOf(false) }
    val minOptions = listOf(2, 3, 5, 10)

    ExposedDropdownMenuBox(
        expanded = expandedMin,
        onExpandedChange = { expandedMin = !expandedMin }
    ) {
        OutlinedTextField(
            value = "$minTransactions+ transactions",
            onValueChange = {},
            readOnly = true,
            label = { Text("Minimum Transactions") },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedMin)
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = primaryColor,
                focusedLabelColor = primaryColor
            ),
            leadingIcon = {
                Icon(Icons.Default.Repeat, contentDescription = null, tint = primaryColor)
            },
            shape = RoundedCornerShape(10.dp)
        )

        ExposedDropdownMenu(
            expanded = expandedMin,
            onDismissRequest = { expandedMin = false }
        ) {
            minOptions.forEach { option ->
                DropdownMenuItem(
                    text = { Text("$option+ transactions") },
                    onClick = {
                        onMinTransactionsChange(option)
                        expandedMin = false
                    },
                    leadingIcon = {
                        if (minTransactions == option) {
                            Icon(Icons.Default.Check, contentDescription = "Selected", tint = primaryColor)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun FrequentCustomersBody(
    state: FrequentCustomersState,
    currencyFormat: NumberFormat,
    onCustomerClick: (FrequentCustomer) -> Unit
) {
    when {
        state.isLoading -> FrequentCustomersLoadingState()
        state.customers.isEmpty() -> FrequentCustomersEmptyState(state.searchQuery, state.minTransactions)
        else -> FrequentCustomersList(
            customers = state.customers,
            currencyFormat = currencyFormat,
            onCustomerClick = onCustomerClick
        )
    }
}

@Composable
private fun FrequentCustomersLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            Text("Loading frequent customers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FrequentCustomersEmptyState(searchQuery: String, minTransactions: Int) {
    Box(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("👥", style = MaterialTheme.typography.displayLarge)
            Text(
                "No frequent customers yet",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (searchQuery.isNotEmpty())
                    "Try adjusting your search"
                else
                    "Customers with $minTransactions+ transactions will appear here",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun FrequentCustomersList(
    customers: List<FrequentCustomer>,
    currencyFormat: NumberFormat,
    onCustomerClick: (FrequentCustomer) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(customers) { customer ->
            FrequentCustomerCard(
                customer = customer,
                currencyFormat = currencyFormat,
                onClick = { onCustomerClick(customer) }
            )
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

// ============================================================
// FREQUENT CUSTOMER CARD
// ============================================================

@Composable
fun FrequentCustomerCard(
    customer: FrequentCustomer,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            CustomerHeaderRow(customer)
            WalletBadgesRow(customer)
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(modifier = Modifier.height(12.dp))
            CustomerTotalsRow(customer, currencyFormat)
            LastTransactionRow(customer)
        }
    }
}

@Composable
private fun CustomerHeaderRow(customer: FrequentCustomer) {
    val rankColor = when {
        customer.transactionCount >= 10 -> Color(0xFFD32F2F)
        customer.transactionCount >= 5 -> Color(0xFFF57C00)
        else -> Color(0xFF1A73E8)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RankBadge(customer.transactionCount, rankColor)
        CustomerInfoColumn(customer)
    }
}

@Composable
private fun RankBadge(count: Int, color: Color) {
    Surface(
        shape = CircleShape,
        color = color,
        modifier = Modifier.size(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                "$count",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
private fun RowScope.CustomerInfoColumn(customer: FrequentCustomer) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = Modifier.weight(1f)) {
        Text(
            customer.customerName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (customer.customerPhone.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    Icons.Default.Phone,
                    contentDescription = null,
                    tint = onSurfaceVariant,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    customer.customerPhone,
                    style = MaterialTheme.typography.bodySmall,
                    color = onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun WalletBadgesRow(customer: FrequentCustomer) {
    if (customer.walletTypes.isEmpty()) return

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        customer.walletTypes.take(3).forEach { wallet ->
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = primaryColor.copy(alpha = 0.15f)
            ) {
                Text(
                    wallet,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = primaryColor,
                    maxLines = 1
                )
            }
        }

        if (customer.walletTypes.size > 3) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    "+${customer.walletTypes.size - 3}",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CustomerTotalsRow(customer: FrequentCustomer, currencyFormat: NumberFormat) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        TotalColumn("Cash In", currencyFormat.format(customer.totalCashIn), Color(0xFF2E7D32), onSurfaceVariant)
        TotalColumn("Cash Out", currencyFormat.format(customer.totalCashOut), Color(0xFFC62828), onSurfaceVariant)
        TotalColumn("Fees", currencyFormat.format(customer.totalServiceFees), Color(0xFFF57C00), onSurfaceVariant)
    }
}

@Composable
private fun TotalColumn(label: String, value: String, valueColor: Color, labelColor: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

@Composable
private fun LastTransactionRow(customer: FrequentCustomer) {
    if (customer.lastTransactionDate.isEmpty()) return
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Spacer(modifier = Modifier.height(8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            Icons.Default.Schedule,
            contentDescription = null,
            tint = onSurfaceVariant,
            modifier = Modifier.size(12.dp)
        )
        Text(
            "Last: ${formatDateTime(customer.lastTransactionDate)}",
            style = MaterialTheme.typography.bodySmall,
            color = onSurfaceVariant
        )
    }
}