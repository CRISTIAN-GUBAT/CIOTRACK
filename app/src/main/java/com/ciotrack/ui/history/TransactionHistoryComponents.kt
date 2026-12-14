package com.ciotrack.ui.history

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
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.ui.details.formatDateTime
import java.text.NumberFormat
import java.util.*

@Composable
fun HistoryBottomNav(state: TransactionHistoryState, callbacks: TransactionHistoryCallbacks) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        listOf(
            Triple(Icons.Default.Home, "Dashboard", 0),
            Triple(Icons.Default.Add, "Capture", 1),
            Triple(Icons.AutoMirrored.Filled.List, "History", 2),
            Triple(Icons.Default.AccountBox, "Accounts", 3),
            Triple(Icons.Default.Person, "Profile", 4)
        ).forEach { (icon, label, idx) ->
            NavigationBarItem(icon = { Icon(icon, label) }, label = { Text(label) },
                selected = state.selectedTab == idx, onClick = { callbacks.onTabSelected(idx) })
        }
    }
}

@Composable
fun NoAccountsBanner(callbacks: TransactionHistoryCallbacks) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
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

@Composable
fun HistoryCountBar(state: TransactionHistoryState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${state.transactions.size} Transaction${if (state.transactions.size > 1) "s" else ""}",
            style = MaterialTheme.typography.bodySmall)
        Text("Sorted: ${state.selectedSort}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun HistoryFiltersCard(
    state: TransactionHistoryState,
    options: TransactionHistoryOptions,
    callbacks: TransactionHistoryCallbacks,
    onShowDialog: () -> Unit
) {
    val activeFilters = state.selectedTypes.size + state.selectedWallets.size
    Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = state.searchQuery, onValueChange = callbacks.onSearchChange,
                placeholder = { Text("Search by ref, name") },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), singleLine = true
            )
            OutlinedButton(onClick = onShowDialog, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.FilterList, null); Spacer(Modifier.width(8.dp))
                Text(if (activeFilters > 0) "Filter ($activeFilters selected)" else "Filter (Type / Wallet)")
                Spacer(Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, null)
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

@Composable
fun HistoryContent(state: TransactionHistoryState, callbacks: TransactionHistoryCallbacks) {
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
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
            items(state.transactions) { t -> TransactionCard(t, cf) { callbacks.onTransactionClick(t) } }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
}

@Composable
fun HistoryFilterDialog(
    state: TransactionHistoryState,
    options: TransactionHistoryOptions,
    callbacks: TransactionHistoryCallbacks,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(20.dp),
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
                    Row(Modifier.fillMaxWidth().clickable {
                        callbacks.onTypesChanged(if (checked) state.selectedTypes - type else state.selectedTypes + type)
                    }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { c ->
                            callbacks.onTypesChanged(if (c) state.selectedTypes + type else state.selectedTypes - type)
                        })
                        Spacer(Modifier.width(8.dp)); Text(type)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Wallet Provider", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp))
                options.walletOptions.forEach { w ->
                    val checked = state.selectedWallets.contains(w)
                    Row(Modifier.fillMaxWidth().clickable {
                        callbacks.onWalletsChanged(if (checked) state.selectedWallets - w else state.selectedWallets + w)
                    }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = { c ->
                            callbacks.onWalletsChanged(if (c) state.selectedWallets + w else state.selectedWallets - w)
                        })
                        Spacer(Modifier.width(8.dp)); Text(w)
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

@Composable
fun TransactionCard(transaction: TransactionResponse, currencyFormat: NumberFormat, onClick: () -> Unit) {
    val isCashIn = transaction.transaction_type == "cash-in"
    val hasValidDate = transaction.date_time.isNotEmpty() && !transaction.date_time.startsWith("No date")
    val displayDate = remember(transaction.date_time) {
        if (hasValidDate) formatDateTime(transaction.date_time) else ""
    }
    Card(Modifier.fillMaxWidth().clickable { onClick() }, shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            TransactionCardHeader(transaction, isCashIn)
            Spacer(Modifier.height(4.dp))
            Text(transaction.reference_number, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            TransactionCardMeta(transaction, hasValidDate, displayDate)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            TransactionCardFooter(transaction, isCashIn, currencyFormat)
        }
    }
}

@Composable
private fun TransactionCardHeader(transaction: TransactionResponse, isCashIn: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(transaction.customer_name ?: "Unknown Customer",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        Surface(shape = RoundedCornerShape(4.dp),
            color = if (isCashIn) Color(0xFF2E7D32).copy(alpha = 0.15f) else Color(0xFFC62828).copy(alpha = 0.15f)) {
            Text(if (isCashIn) "Cash In" else "Cash Out",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828))
        }
    }
}

@Composable
private fun TransactionCardMeta(transaction: TransactionResponse, hasValidDate: Boolean, displayDate: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        if (hasValidDate && displayDate.isNotEmpty()) {
            Text("•", style = MaterialTheme.typography.bodySmall)
            Text(displayDate, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun TransactionCardFooter(transaction: TransactionResponse, isCashIn: Boolean, currencyFormat: NumberFormat) {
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