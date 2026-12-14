package com.ciotrack.ui.details

import android.graphics.Bitmap
import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

data class PrintPreviewConfig(
    val referenceNumber: String, val customerName: String, val customerPhone: String,
    val amount: Double, val serviceFee: Double, val transactionType: String,
    val dateTime: String, val walletType: String, val accountNumber: String,
    val status: String, val storeName: String, val discountPercent: Double,
    val originalFee: Double, val hasSignature: Boolean, val signatureBitmap: Bitmap?,
    val hideCustomerPhone: Boolean
)
data class PrintPreviewCallbacks(val onPrint: () -> Unit, val onCancel: () -> Unit)
data class PrinterSelectionConfig(val pairedDevices: List<BluetoothDevice>, val isPrinting: Boolean)
data class PrinterSelectionCallbacks(
    val onDeviceSelected: (String) -> Unit, val onRefresh: () -> Unit,
    val onDismiss: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String,
    val getDeviceAddress: (BluetoothDevice) -> String
)

@Composable
fun IdPicturePreviewDialog(bitmap: Bitmap, onUsePhoto: () -> Unit, onRetake: () -> Unit) {
    AlertDialog(
        onDismissRequest = onRetake,
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Badge, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                }
                Column {
                    Text("Review ID Picture", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Check if the ID is clear before confirming", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.fillMaxWidth().aspectRatio(1.586f)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    Image(bitmap = bitmap.asImageBitmap(), contentDescription = "ID preview",
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text("Once confirmed, the ID picture cannot be changed.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(onClick = onUsePhoto, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.width(130.dp).height(44.dp)) {
                Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Use Photo", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onRetake, modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)) {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Retake", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    )
}

@Composable
fun SignatureDialog(
    initialSignature: Bitmap? = null,
    customerName: String = "",
    onSignatureConfirmed: (Bitmap?) -> Unit,
    onDismiss: () -> Unit
) {
    var signatureBitmap by remember { mutableStateOf<Bitmap?>(initialSignature) }
    var hasSignature by remember { mutableStateOf(initialSignature != null) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }

    if (showDiscardDialog) SignatureDiscardDialog(
        onKeep = { showDiscardDialog = false },
        onDiscard = { showDiscardDialog = false; onDismiss() }
    )
    if (showConfirmDialog) SignatureConfirmDialog(
        onBack = { showConfirmDialog = false },
        onConfirm = { showConfirmDialog = false; onSignatureConfirmed(signatureBitmap) }
    )

    AlertDialog(
        onDismissRequest = { if (hasSignature) showDiscardDialog = true else onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 550.dp).padding(8.dp),
        title = { SignatureDialogTitle(hasSignature) },
        text = {
            SignatureDialogBody(
                customerName = customerName,
                signatureBitmap = signatureBitmap,
                hasSignature = hasSignature,
                onBitmapChange = { signatureBitmap = it; hasSignature = it != null },
                onClear = { signatureBitmap = null; hasSignature = false }
            )
        },
        confirmButton = {
            Button(onClick = { showConfirmDialog = true }, enabled = hasSignature, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.width(120.dp).height(44.dp)) {
                Text("Confirm", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = { if (hasSignature) showDiscardDialog = true else onDismiss() },
                modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            }
        }
    )
}

@Composable
private fun SignatureDiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        title = { Text("Discard Signature?", fontWeight = FontWeight.Bold) },
        text = { Text("Are you sure you want to discard the signature?", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    )
}

@Composable
private fun SignatureConfirmDialog(onBack: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        icon = {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }
            }
        },
        title = { Text("Confirm Signature?", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        text = { Text("Cannot be changed once confirmed.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        confirmButton = {
            Button(onClick = onConfirm, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.width(130.dp).height(44.dp)) {
                Text("Yes, Confirm", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onBack, modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)) {
                Text("Go Back", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    )
}

@Composable
private fun SignatureDialogTitle(hasSignature: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column {
            Text("Customer Signature", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(if (hasSignature) "Signature captured" else "Sign in the box below",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SignatureDialogBody(
    customerName: String,
    signatureBitmap: Bitmap?,
    hasSignature: Boolean,
    onBitmapChange: (Bitmap?) -> Unit,
    onClear: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SignaturePad(
            modifier = Modifier.fillMaxWidth().height(300.dp),
            customerName = customerName,
            onSignatureChanged = onBitmapChange,
            onClear = onClear
        )
        Spacer(modifier = Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (hasSignature) Color(0xFF2E7D32).copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(8.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (hasSignature) Icons.Default.CheckCircle else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp))
                Text(if (hasSignature) "Signature is ready" else "Draw your signature inside the box",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                    fontWeight = if (hasSignature) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun PrintPreviewDialog(config: PrintPreviewConfig, callbacks: PrintPreviewCallbacks, isPrinting: Boolean) {
    AlertDialog(
        onDismissRequest = callbacks.onCancel,
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(700.dp).padding(8.dp),
        title = { PrintPreviewTitle() },
        text = { PrintPreviewBody(config) },
        confirmButton = { PrintConfirmButton(isPrinting, callbacks.onPrint) },
        dismissButton = {
            TextButton(onClick = callbacks.onCancel, modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            }
        }
    )
}

@Composable
private fun PrintPreviewTitle() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Print, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
        }
        Column {
            Text("Print Preview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Review before printing", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PrintPreviewBody(config: PrintPreviewConfig) {
    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(12.dp)) {
        Column(modifier = Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(4.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp).border(1.dp, Color(0xFFE0E0E0), RoundedCornerShape(4.dp))) {
            PrintPreviewHeader(config)
            PrintPreviewBodySection(config)
            PrintPreviewTotals(config)
            if (config.hasSignature && config.signatureBitmap != null) PrintPreviewSignature(config.signatureBitmap)
            PrintPreviewFooter(config)
        }
    }
}

@Composable
private fun PrintPreviewHeader(config: PrintPreviewConfig) {
    val muted = Color(0xFF757575); val text = Color(0xFF212121); val lineWidth = 32
    val printedDate = remember {
        SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }.format(Date())
    }
    val isCashIn = config.transactionType == "cash-in"
    val shortStoreName = if (config.storeName.length > 18) config.storeName.take(18) + "..." else config.storeName
    Text(shortStoreName.uppercase(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 14.sp, color = text)
    Text("=".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
    Text("Printed: $printedDate", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(), color = muted, fontSize = 9.sp)
    Text("=".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
    Spacer(Modifier.height(6.dp))
    Text(if (isCashIn) "CASH IN" else "CASH OUT", style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828), fontSize = 13.sp)
    Text("-".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = muted)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun PrintPreviewBodySection(config: PrintPreviewConfig) {
    val muted = Color(0xFF757575); val text = Color(0xFF212121); val lineWidth = 32
    val transactionDate = remember(config.dateTime) {
        if (config.dateTime.isNotEmpty() && config.dateTime != "No date available" && !config.dateTime.startsWith("No date")) formatDateTime(config.dateTime) else ""
    }
    val cleanPhone = remember(config.customerPhone) { config.customerPhone.replace(" ", "").replace("-", "").trim() }
    val shouldShowPhone = cleanPhone.isNotEmpty() && !config.hideCustomerPhone
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PreviewRow("Ref:", config.referenceNumber, muted, text, maxLines = 3)
        PreviewRow("Customer:", config.customerName.takeIf { it.isNotEmpty() } ?: "N/A", muted, text, maxLines = 2)
        if (shouldShowPhone) PreviewRow("Phone:", cleanPhone, muted, text)
        if (transactionDate.isNotEmpty()) PreviewRow("Date:", transactionDate, muted, text, maxLines = 2)
    }
    Spacer(Modifier.height(4.dp))
    Text("-".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = muted)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun PrintPreviewTotals(config: PrintPreviewConfig) {
    val muted = Color(0xFF757575); val text = Color(0xFF212121); val lineWidth = 32
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val isCashIn = config.transactionType == "cash-in"
    val total = if (isCashIn) config.amount else config.amount + config.serviceFee
    val hasDiscount = config.discountPercent > 0 && config.originalFee > 0
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PreviewAmountRow("Amount:", currencyFormat.format(config.amount), muted, text, FontWeight.Bold)
        if (hasDiscount) {
            PreviewAmountRow("Original Fee:", currencyFormat.format(config.originalFee), muted, text)
            PreviewAmountRow("Discount:",
                "${String.format(Locale.US, "%.0f", config.discountPercent)}% (-${currencyFormat.format(config.originalFee - config.serviceFee)})",
                muted, Color(0xFF2E7D32))
            PreviewAmountRow(if (config.discountPercent >= 100) "Fee (100% off):" else "Fee:",
                currencyFormat.format(config.serviceFee), muted, Color(0xFF2E7D32), FontWeight.Bold)
        } else if (config.serviceFee > 0) {
            PreviewAmountRow("Fee:", currencyFormat.format(config.serviceFee), muted, text)
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("-".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = muted)
    Spacer(Modifier.height(4.dp))
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text("TOTAL:", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = text, modifier = Modifier.width(60.dp))
        Text(currencyFormat.format(total), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFF1A73E8), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun PrintPreviewSignature(bitmap: Bitmap) {
    val muted = Color(0xFF757575); val lineWidth = 32
    Spacer(Modifier.height(6.dp))
    Text("-".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
    Spacer(Modifier.height(4.dp))
    Text("CUSTOMER SIGNATURE", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = Color(0xFF1A237E))
    Spacer(Modifier.height(4.dp))
    Box(modifier = Modifier.fillMaxWidth().height(180.dp).background(Color.White)
        .border(1.dp, muted, RoundedCornerShape(4.dp)).padding(8.dp), contentAlignment = Alignment.Center) {
        Image(bitmap = bitmap.asImageBitmap(), contentDescription = "Customer Signature",
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(4.dp))
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun PrintPreviewFooter(config: PrintPreviewConfig) {
    val muted = Color(0xFF757575); val text = Color(0xFF212121); val lineWidth = 32
    val shortStoreName = if (config.storeName.length > 18) config.storeName.take(18) + "..." else config.storeName
    Text("=".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
    Spacer(Modifier.height(4.dp))
    Text("STORE OWNER", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
        fontSize = 9.sp, color = Color(0xFF1A237E), modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    Spacer(Modifier.height(4.dp))
    PreviewRow("Wallet:", config.walletType, muted, text)
    PreviewRow("Account:", config.accountNumber.takeIf { it.isNotEmpty() } ?: "N/A", muted, text)
    PreviewRow("Store:", shortStoreName, muted, text)
    Spacer(Modifier.height(6.dp))
    Text("=".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
    Spacer(Modifier.height(4.dp))
    Text("Thank you!", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(), fontSize = 14.sp, color = Color(0xFF1A237E))
    Text("Visit again.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(), color = muted, fontSize = 12.sp)
    Text("=".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = muted)
}

@Composable
private fun PrintConfirmButton(isPrinting: Boolean, onPrint: () -> Unit) {
    Button(onClick = onPrint, enabled = !isPrinting, shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary),
        modifier = Modifier.width(120.dp).height(44.dp)) {
        if (isPrinting) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.Print, null, modifier = Modifier.size(18.dp))
            Text("Print", fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun PreviewRow(label: String, value: String, labelColor: Color, valueColor: Color, maxLines: Int = 1) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor, fontSize = 10.sp, modifier = Modifier.width(60.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = valueColor,
            modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PreviewAmountRow(label: String, value: String, labelColor: Color, valueColor: Color, fontWeight: FontWeight = FontWeight.Normal) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor, fontSize = 10.sp, modifier = Modifier.width(60.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = fontWeight, fontSize = 10.sp,
            color = valueColor, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
fun PrinterSelectionDialog(config: PrinterSelectionConfig, callbacks: PrinterSelectionCallbacks) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp),
        title = { Text("Select Printer", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold) },
        text = {
            when {
                config.isPrinting -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Printing receipt...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                config.pairedDevices.isEmpty() -> Column {
                    Text("No paired Bluetooth devices found.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Please pair a thermal printer in your device settings.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = callbacks.onRefresh, modifier = Modifier.fillMaxWidth()) {
                        Text("Refresh", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
                else -> Column {
                    Text("Select a Bluetooth printer:", style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    config.pairedDevices.forEach { device ->
                        TextButton(onClick = { callbacks.onDeviceSelected(callbacks.getDeviceAddress(device)) },
                            modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(callbacks.getDeviceName(device), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text(callbacks.getDeviceAddress(device), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Cancel", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        dismissButton = null
    )
}