@file:Suppress("TooManyFunctions", "LargeClass", "LongFile", "LongMethod")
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
// ACTIVITY — 6 functions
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
            while (user == null && attempts < 5) { delay(300); user = repository.getCurrentUser(); attempts++ }
            if (user != null) {
                isAuthenticated = true
                refreshFrequentCustomersList()
            } else {
                Toast.makeText(this@FrequentCustomersActivity, "Session expired. Please login again.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@FrequentCustomersActivity, LoginActivity::class.java))
                finish()
            }
        }
        setContent {
            CIOTRACKTheme {
                FrequentCustomersScreen(
                    state = FrequentCustomersState(filteredCustomers, isLoading, searchQuery, minTransactions),
                    callbacks = FrequentCustomersCallbacks(
                        onSearchChange = { searchQuery = it; applyFilter() },
                        onMinTransactionsChange = { newMin -> minTransactions = newMin; lifecycleScope.launch { refreshFrequentCustomersList() } },
                        onRefresh = { lifecycleScope.launch { refreshFrequentCustomersList() } },
                        onBackClick = { finish() },
                        onCustomerClick = { customer -> navigateToCustomerDetail(customer) }
                    )
                )
            }
        }
    }

    private fun navigateToCustomerDetail(customer: FrequentCustomer) {
        startActivity(Intent(this, CustomerDetailActivity::class.java).apply {
            putExtra("customer_name", customer.customerName)
            putExtra("customer_phone", customer.customerPhone)
        })
    }

    private fun applyFilter() {
        filteredCustomers = if (searchQuery.isEmpty()) customers
        else {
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
                Log.w("FrequentCustomers", "Failed to load frequent customers", result.exceptionOrNull())
                Toast.makeText(this, "Failed to load frequent customers. Please try again.", Toast.LENGTH_SHORT).show()
            }
        } finally { isLoading = false }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) lifecycleScope.launch { refreshFrequentCustomersList() }
    }
}

// ============================================================
// MAIN SCREEN — body + list inlined (~55 lines)
// ============================================================
@Composable
fun FrequentCustomersScreen(
    state: FrequentCustomersState,
    callbacks: FrequentCustomersCallbacks
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { FrequentCustomersTopBar(state.customers.size, state.minTransactions, callbacks.onBackClick, callbacks.onRefresh) }
    ) { paddingValues ->
        Column(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            FrequentCustomersSearchCard(state.searchQuery, state.minTransactions, callbacks.onSearchChange, callbacks.onMinTransactionsChange)
            when {
                state.isLoading -> FrequentCustomersLoadingState()
                state.customers.isEmpty() -> FrequentCustomersEmptyState(state.searchQuery, state.minTransactions)
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.customers) { customer ->
                        FrequentCustomerCard(customer, currencyFormat) { callbacks.onCustomerClick(customer) }
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }
}

@Composable
private fun FrequentCustomersTopBar(count: Int, minTransactions: Int, onBackClick: () -> Unit, onRefresh: () -> Unit) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    TopAppBar(
        title = {
            Column {
                Text("Frequent Customers", fontWeight = FontWeight.Bold, color = onPrimaryColor)
                Text("$count customer${if (count != 1) "s" else ""} with $minTransactions+ transactions",
                    style = MaterialTheme.typography.bodySmall, color = onPrimaryColor.copy(alpha = 0.8f))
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

// ✅ SearchCard — 2 sub-composables inlined, was 76 lines → now ~55
@Composable
private fun FrequentCustomersSearchCard(
    searchQuery: String,
    minTransactions: Int,
    onSearchChange: (String) -> Unit,
    onMinTransactionsChange: (Int) -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.padding(16.dp)) {
            OutlinedTextField(
                value = searchQuery, onValueChange = onSearchChange,
                placeholder = { Text("Search name, phone, or wallet", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = primary) },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primary, unfocusedBorderColor = MaterialTheme.colorScheme.outline)
            )
            Spacer(Modifier.height(12.dp))
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                OutlinedTextField(
                    value = "$minTransactions+ transactions", onValueChange = {}, readOnly = true,
                    label = { Text("Minimum Transactions") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = primary, focusedLabelColor = primary),
                    leadingIcon = { Icon(Icons.Default.Repeat, contentDescription = null, tint = primary) },
                    shape = RoundedCornerShape(10.dp)
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    listOf(2, 3, 5, 10).forEach { option ->
                        DropdownMenuItem(
                            text = { Text("$option+ transactions") },
                            onClick = { onMinTransactionsChange(option); expanded = false },
                            leadingIcon = {
                                if (minTransactions == option) Icon(Icons.Default.Check, contentDescription = "Selected", tint = primary)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FrequentCustomersLoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Loading frequent customers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FrequentCustomersEmptyState(searchQuery: String, minTransactions: Int) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("👥", style = MaterialTheme.typography.displayLarge)
            Text("No frequent customers yet", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (searchQuery.isNotEmpty()) "Try adjusting your search"
                else "Customers with $minTransactions+ transactions will appear here",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ============================================================
// FREQUENT CUSTOMER CARD — all sub-composables merged (~55 lines)
// ============================================================
@Composable
fun FrequentCustomerCard(customer: FrequentCustomer, currencyFormat: NumberFormat, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth().clickable { onClick() }, shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            // Header row
            val rankColor = when {
                customer.transactionCount >= 10 -> Color(0xFFD32F2F)
                customer.transactionCount >= 5 -> Color(0xFFF57C00)
                else -> Color(0xFF1A73E8)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = rankColor, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("${customer.transactionCount}", color = Color.White,
                            fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(customer.customerName, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (customer.customerPhone.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Phone, contentDescription = null, tint = onSurfaceVariant,
                                modifier = Modifier.size(12.dp))
                            Text(customer.customerPhone, style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
            // Wallet badges
            if (customer.walletTypes.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    customer.walletTypes.take(3).forEach { wallet ->
                        Surface(shape = RoundedCornerShape(4.dp), color = primary.copy(alpha = 0.15f)) {
                            Text(wallet, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                                color = primary, maxLines = 1)
                        }
                    }
                    if (customer.walletTypes.size > 3) {
                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text("+${customer.walletTypes.size - 3}", modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                                color = onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
            // Divider
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(12.dp))
            // Totals
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                CustomerTotalColumn("Cash In", currencyFormat.format(customer.totalCashIn), Color(0xFF2E7D32), onSurfaceVariant)
                CustomerTotalColumn("Cash Out", currencyFormat.format(customer.totalCashOut), Color(0xFFC62828), onSurfaceVariant)
                CustomerTotalColumn("Fees", currencyFormat.format(customer.totalServiceFees), Color(0xFFF57C00), onSurfaceVariant)
            }
            // Last transaction
            if (customer.lastTransactionDate.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = onSurfaceVariant,
                        modifier = Modifier.size(12.dp))
                    Text("Last: ${formatDateTime(customer.lastTransactionDate)}",
                        style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CustomerTotalColumn(label: String, value: String, valueColor: Color, labelColor: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = valueColor)
    }
}