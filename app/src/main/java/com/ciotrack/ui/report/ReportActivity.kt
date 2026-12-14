package com.ciotrack.ui.report

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.details.formatDateTime
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class PrinterDialogConfig(val isPrinting: Boolean, val pairedDevices: List<android.bluetooth.BluetoothDevice>)
private data class PrinterDialogCallbacks(
    val onRefreshDevices: () -> Unit, val onPrintSelected: (String) -> Unit,
    val onDismiss: () -> Unit,
    val getDeviceName: (android.bluetooth.BluetoothDevice) -> String,
    val getDeviceAddress: (android.bluetooth.BluetoothDevice) -> String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(state: ReportState, callbacks: ReportCallbacks, options: ReportOptions) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Sales Report", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    OutlinedButton(onClick = callbacks.onBackClick, shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ComposeColor.White),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ComposeColor.White),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.padding(start = 8.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp)); Text("Back", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ComposeColor(0xFF1A73E8), titleContentColor = ComposeColor.White,
                    navigationIconContentColor = ComposeColor.White))
        }
    ) { pv ->
        LazyColumn(Modifier.fillMaxSize().padding(pv).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Inlined ReportHeaderCard
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().height(6.dp)
                            .background(ComposeColor(0xFF1A73E8), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)))
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            AdaptiveLogo(modifier = Modifier.height(40.dp).widthIn(max = 200.dp), contentDescription = "CIOTRACK")
                            Spacer(Modifier.height(10.dp))
                            Text(state.storeName, style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Text(state.currentDate, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Transaction Report", style = MaterialTheme.typography.bodySmall,
                                color = ComposeColor(0xFF1A73E8), fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            item { ReportFilterCard(state, options, callbacks) }
            item { Text("Summary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            item { ReportSummarySection(state.transactions) }
            ReportTransactionList(state)
        }
    }
    if (state.showPrinterDialog) {
        ReportPrinterDialog(
            config = PrinterDialogConfig(state.isPrinting, state.pairedDevices),
            callbacks = PrinterDialogCallbacks(
                onRefreshDevices = callbacks.onRefreshDevices,
                onPrintSelected = callbacks.onPrintSelected,
                onDismiss = callbacks.onDismissPrinterDialog,
                getDeviceName = callbacks.getDeviceName,
                getDeviceAddress = callbacks.getDeviceAddress
            )
        )
    }
}

@Composable
private fun ReportSummarySection(transactions: List<TransactionResponse>) {
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val cashIn = transactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
    val cashOut = transactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
    val fees = transactions.sumOf { it.service_fee }
    val total = transactions.size
    val inCount = transactions.count { it.transaction_type == "cash-in" }
    val outCount = transactions.count { it.transaction_type == "cash-out" }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f))) {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(cf.format(cashIn + cashOut), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = ComposeColor(0xFF1A73E8))
                Text("Total Amount", fontSize = 14.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
            }
        }
        listOf(
            Triple("Cash In", cf.format(cashIn), ComposeColor(0xFF28A745)) to Triple("Cash Out", cf.format(cashOut), ComposeColor(0xFFE65100)),
            Triple("Service Fees", cf.format(fees), ComposeColor(0xFFFF8F00)) to Triple("Transactions", total.toString(), ComposeColor(0xFF6C757D)),
            Triple("Cash In Count", inCount.toString(), ComposeColor(0xFF28A745)) to Triple("Cash Out Count", outCount.toString(), ComposeColor(0xFFE65100))
        ).forEach { (l, r) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(l, r).forEach { (label, value, color) ->
                    Card(Modifier.weight(1f), shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f))) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
                            Text(label, fontSize = 12.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.ReportTransactionList(state: ReportState) {
    if (state.isLoading) return
    if (state.transactions.isEmpty()) {
        item {
            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Receipt, "No transactions", modifier = Modifier.size(48.dp), tint = ComposeColor.Gray)
                    Text("No transactions found", color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
                    if (state.hasActiveFilters) Text("Try adjusting your filters", color = ComposeColor.Gray, fontSize = 12.sp)
                }
            }
        }
    } else {
        item { Text("Transactions (${state.transactions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(state.transactions) { t ->
            ReportTransactionItem(t, remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) })
        }
    }
}

@Composable
private fun ReportFilterCard(state: ReportState, options: ReportOptions, callbacks: ReportCallbacks) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Filter by Wallet", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ComposeColor.Gray)
            Spacer(Modifier.height(8.dp))
            LazyRow(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(options.walletTypes) { o ->
                    val isSel = state.selectedWallet?.let { it == o } ?: (o == "All")
                    FilterChip(selected = isSel, onClick = { callbacks.onWalletSelected(o) }, label = { Text(o) })
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Filter by Type", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ComposeColor.Gray)
            Spacer(Modifier.height(8.dp))
            LazyRow(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(options.transactionTypes) { o ->
                    val isSel = state.selectedType?.let { it == o } ?: (o == "All")
                    FilterChip(selected = isSel, onClick = { callbacks.onTypeSelected(o) }, label = { Text(o) })
                }
            }
            Spacer(Modifier.height(12.dp))
            DateRangeSection(state, callbacks)
            Spacer(Modifier.height(8.dp))
            QuickDateRangeButtons(callbacks.onStartDateChange, callbacks.onEndDateChange)
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(8.dp), color = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f), modifier = Modifier.fillMaxWidth()) {
                Text("${state.transactions.size} transaction${if (state.transactions.size != 1) "s" else ""} will be included in PDF",
                    style = MaterialTheme.typography.bodySmall, color = ComposeColor(0xFF1A73E8), fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            ExportPdfButton(state.isExportingPDF, state.transactions.isNotEmpty(), callbacks.onExportPDF)
        }
    }
}

@Composable
private fun DateRangeSection(state: ReportState, callbacks: ReportCallbacks) {
    val context = LocalContext.current
    val df = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }
    Text("Date Range", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ComposeColor.Gray)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        DateButton("Start Date", state.startDate, df, {
            val cal = Calendar.getInstance(); state.startDate?.let { cal.time = it }
            val d = DatePickerDialog(context, { _, y, m, day ->
                Calendar.getInstance().apply { set(y, m, day, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
                    .let { callbacks.onStartDateChange(it.time) }
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            state.endDate?.let { d.datePicker.maxDate = it.time }; d.show()
        }, { callbacks.onStartDateChange(null) })
        DateButton("End Date", state.endDate, df, {
            val cal = Calendar.getInstance(); state.endDate?.let { cal.time = it }
            val d = DatePickerDialog(context, { _, y, m, day ->
                Calendar.getInstance().apply { set(y, m, day, 23, 59, 59); set(Calendar.MILLISECOND, 999) }
                    .let { callbacks.onEndDateChange(it.time) }
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            state.startDate?.let { d.datePicker.minDate = it.time }; d.show()
        }, { callbacks.onEndDateChange(null) })
    }
}

@Composable
private fun RowScope.DateButton(label: String, date: Date?, df: SimpleDateFormat, onClick: () -> Unit, onClear: () -> Unit) {
    OutlinedCard(Modifier.weight(1f).clickable { onClick() }, shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = if (date != null) ComposeColor(0xFFE3F2FD) else ComposeColor.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.DateRange, null, tint = ComposeColor(0xFF1A73E8), modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = ComposeColor.Gray)
                Text(if (date != null) df.format(date) else "Select date",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (date != null) FontWeight.Medium else FontWeight.Normal,
                    color = if (date != null) ComposeColor(0xFF1A237E) else ComposeColor.Gray, maxLines = 1)
            }
            if (date != null) Icon(Icons.Default.Close, "Clear", tint = ComposeColor.Gray,
                modifier = Modifier.size(16.dp).clickable { onClear() })
        }
    }
}

@Composable
private fun QuickDateRangeButtons(onStart: (Date?) -> Unit, onEnd: (Date?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Today", "This Week", "This Month").forEach { label ->
            OutlinedButton(onClick = {
                val cal = Calendar.getInstance()
                when (label) {
                    "Today" -> {
                        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                        onStart(cal.time)
                        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
                        onEnd(cal.time)
                    }
                    "This Week" -> {
                        val e = (Calendar.getInstance().clone() as Calendar).apply {
                            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
                        }
                        cal.firstDayOfWeek = Calendar.MONDAY; cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                        if (cal.after(e)) cal.add(Calendar.DAY_OF_MONTH, -7)
                        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                        onStart(cal.time); onEnd(e.time)
                    }
                    "This Month" -> {
                        cal.set(Calendar.DAY_OF_MONTH, 1)
                        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                        onStart(cal.time)
                        cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
                        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
                        onEnd(cal.time)
                    }
                }
            }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ExportPdfButton(isExportingPDF: Boolean, enabled: Boolean, onExportPDF: () -> Unit) {
    Button(onClick = onExportPDF, enabled = !isExportingPDF && enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = ComposeColor(0xFFDC3545), contentColor = ComposeColor.White,
            disabledContainerColor = ComposeColor(0xFF6C757D),
            disabledContentColor = ComposeColor.White.copy(alpha = 0.5f))) {
        if (isExportingPDF) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), color = ComposeColor.White, strokeWidth = 2.dp)
                Text("Generating PDF...", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        } else {
            Icon(Icons.Default.PictureAsPdf, "Export PDF", modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Export PDF Report", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ReportPrinterDialog(config: PrinterDialogConfig, callbacks: PrinterDialogCallbacks) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = {
            Column {
                Text("Select Printer")
                if (config.isPrinting) Text("Printing...", style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
            }
        },
        text = {
            when {
                config.isPrinting -> Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(); Spacer(Modifier.height(8.dp))
                        Text("Printing receipt...", color = ComposeColor.Gray)
                    }
                }
                config.pairedDevices.isEmpty() -> Column {
                    Text("No paired Bluetooth devices found.", color = ComposeColor.Red)
                    Spacer(Modifier.height(8.dp))
                    Text("Please pair a thermal printer in your device settings.",
                        style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = callbacks.onRefreshDevices, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
                }
                else -> Column {
                    Text("Select a Bluetooth printer:", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    config.pairedDevices.forEach { d ->
                        TextButton(onClick = { callbacks.onPrintSelected(callbacks.getDeviceAddress(d)) },
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(callbacks.getDeviceName(d))
                                Text(callbacks.getDeviceAddress(d),
                                    style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = callbacks.onDismiss) { Text("Cancel") } },
        dismissButton = null
    )
}

@Composable
fun ReportTransactionItem(transaction: TransactionResponse, currencyFormat: NumberFormat) {
    val isPrinted = !transaction.printed_at.isNullOrEmpty()
    val displayDate = remember(transaction.date_time) { formatDateTime(transaction.date_time) }
    val printedDate = remember(transaction.printed_at, isPrinted) {
        if (isPrinted) formatDateTime(transaction.printed_at ?: "") else ""
    }
    val isCashIn = transaction.transaction_type == "cash-in"
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(transaction.reference_number, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(4.dp),
                        color = if (isCashIn) ComposeColor(0xFFE8F5E9) else ComposeColor(0xFFFFF3E0)) {
                        Text(if (isCashIn) "Cash In" else "Cash Out",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(transaction.customer_name ?: "Unknown", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                Text(displayDate, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(currencyFormat.format(transaction.amount), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100))
                if (transaction.service_fee > 0)
                    Text("Fee: ${currencyFormat.format(transaction.service_fee)}",
                        style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
            }
            if (isPrinted && printedDate.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text("Printed: $printedDate", style = MaterialTheme.typography.bodySmall,
                        color = ComposeColor(0xFF28A745), fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}