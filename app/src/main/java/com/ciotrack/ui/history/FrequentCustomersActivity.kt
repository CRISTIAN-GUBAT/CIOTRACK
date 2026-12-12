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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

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
                loadFrequentCustomers()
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
                    customers = filteredCustomers,
                    isLoading = isLoading,
                    searchQuery = searchQuery,
                    onSearchChange = {
                        searchQuery = it
                        applyFilter()
                    },
                    minTransactions = minTransactions,
                    onMinTransactionsChange = { newMin ->
                        minTransactions = newMin
                        lifecycleScope.launch { loadFrequentCustomers() }
                    },
                    onRefresh = {
                        lifecycleScope.launch { loadFrequentCustomers() }
                    },
                    onBackClick = { finish() },
                    onCustomerClick = { customer ->
                        navigateToCustomerDetail(customer)
                    }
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

    /**
     * `getFrequentCustomers()` returns `Result`, so expected failures are handled
     * via the `Result` type. The try/catch here is a safety net for unexpected
     * runtime errors and MUST rethrow [CancellationException] so that coroutine
     * cancellation (Activity destroyed, `onResume` fires again, etc.) is honored.
     *
     * `isLoading` is reset in `finally` so the spinner never gets stuck if the
     * coroutine is cancelled mid-flight.
     */
    private suspend fun loadFrequentCustomers() {
        isLoading = true
        try {
            val result = repository.getFrequentCustomers(minTransactions = minTransactions)
            if (result.isSuccess) {
                customers = result.getOrNull() ?: emptyList()
                applyFilter()
                Log.d("FrequentCustomers", "Loaded ${customers.size} frequent customers")
            } else {
                // Result already carries the failure; log full detail but show a
                // user-friendly message (avoid leaking raw server/exception text).
                val error = result.exceptionOrNull()
                Log.w("FrequentCustomers", "Failed to load frequent customers", error)
                Toast.makeText(
                    this,
                    "Failed to load frequent customers. Please try again.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FrequentCustomers", "Unexpected error loading frequent customers", e)
        } finally {
            isLoading = false
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch { loadFrequentCustomers() }
        }
    }
}

// ============================================================
// MAIN SCREEN — DARK MODE
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FrequentCustomersScreen(
    customers: List<FrequentCustomer>,
    isLoading: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    minTransactions: Int,
    onMinTransactionsChange: (Int) -> Unit,
    onRefresh: () -> Unit,
    onBackClick: () -> Unit,
    onCustomerClick: (FrequentCustomer) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    var expandedMin by remember { mutableStateOf(false) }
    val minOptions = listOf(2, 3, 5, 10)

    // ✅ Theme-aware colors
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
                            "Frequent Customers",
                            fontWeight = FontWeight.Bold,
                            color = onPrimaryColor
                        )
                        Text(
                            "${customers.size} customer${if (customers.size != 1) "s" else ""} with $minTransactions+ transactions",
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
            // ============ SEARCH + FILTER CARD ============
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = surfaceColor),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = {
                            Text("Search name, phone, or wallet", color = onSurfaceVariant)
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

                    Spacer(modifier = Modifier.height(12.dp))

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
                                Icon(
                                    Icons.Default.Repeat,
                                    contentDescription = null,
                                    tint = primaryColor
                                )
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
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = primaryColor
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // ============ CONTENT ============
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = primaryColor)
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Loading frequent customers...", color = onSurfaceVariant)
                        }
                    }
                }

                customers.isEmpty() -> {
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
                            Text("👥", style = MaterialTheme.typography.displayLarge)
                            Text(
                                "No frequent customers yet",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                            Text(
                                if (searchQuery.isNotEmpty())
                                    "Try adjusting your search"
                                else
                                    "Customers with $minTransactions+ transactions will appear here",
                                style = MaterialTheme.typography.bodyMedium,
                                color = onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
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
            }
        }
    }
}

// ============================================================
// FREQUENT CUSTOMER CARD — DARK MODE
// ============================================================

@Composable
fun FrequentCustomerCard(
    customer: FrequentCustomer,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    val rankColor = when {
        customer.transactionCount >= 10 -> Color(0xFFD32F2F)
        customer.transactionCount >= 5 -> Color(0xFFF57C00)
        else -> Color(0xFF1A73E8)
    }

    // ✅ Theme-aware colors
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // ---- ROW 1: Rank badge + Name + Phone ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = rankColor,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "${customer.transactionCount}",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        customer.customerName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor,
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

            // ---- ROW 1.5: Wallet badges ----
            if (customer.walletTypes.isNotEmpty()) {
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

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(modifier = Modifier.height(12.dp))

            // ---- ROW 2: Totals ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "Cash In",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        currencyFormat.format(customer.totalCashIn),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF2E7D32)
                    )
                }
                Column {
                    Text(
                        "Cash Out",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        currencyFormat.format(customer.totalCashOut),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFC62828)
                    )
                }
                Column {
                    Text(
                        "Fees",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        currencyFormat.format(customer.totalServiceFees),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF57C00)
                    )
                }
            }

            // ---- ROW 3: Last transaction ----
            if (customer.lastTransactionDate.isNotEmpty()) {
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
        }
    }
}