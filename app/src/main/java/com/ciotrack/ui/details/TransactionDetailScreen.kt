@file:Suppress("TooManyFunctions")
package com.ciotrack.ui.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import java.util.*

data class TransactionDetailState(
    val referenceNumber: String, val customerName: String, val customerPhone: String,
    val amount: Double, val serviceFee: Double, val transactionType: String,
    val dateTime: String, val savedDateTime: String, val walletType: String,
    val accountNumber: String, val status: String, val storeName: String,
    val discountPercent: Double, val originalFee: Double, val isPrinting: Boolean,
    val hasSignature: Boolean, val signatureBitmap: android.graphics.Bitmap?, val signatureLocked: Boolean,
    val hasIdPicture: Boolean, val idPictureBitmap: android.graphics.Bitmap?, val idPictureLocked: Boolean,
    val hideCustomerPhone: Boolean
)

data class TransactionDetailCallbacks(
    val onBackClick: () -> Unit, val onPrintClick: () -> Unit,
    val onSignatureClick: () -> Unit, val onIdPictureClick: () -> Unit
)

private data class SummaryCardContext(
    val state: TransactionDetailState, val currencyFormat: NumberFormat,
    val isCashIn: Boolean, val statusColor: Color,
    val hasValidDate: Boolean, val formattedDate: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailScreen(state: TransactionDetailState, callbacks: TransactionDetailCallbacks) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val isCashIn = state.transactionType == "cash-in"
    val statusColor = when (state.status.lowercase()) {
        "completed" -> Color(0xFF28A745); "pending" -> Color(0xFFFFC107)
        "failed" -> Color(0xFFDC3545); else -> Color(0xFF6C757D)
    }
    val hasValidDate = state.dateTime.isNotEmpty() && state.dateTime != "No date available" && !state.dateTime.startsWith("No date")
    val formattedDate = remember(state.dateTime) { if (state.dateTime.isNotEmpty()) formatDateTime(state.dateTime) else "" }
    val formattedSavedDate = remember(state.savedDateTime) { formatDateTime(state.savedDateTime) }
    val cleanPhone = remember(state.customerPhone) { state.customerPhone.replace(" ", "").replace("-", "").trim() }
    val shouldShowPhone = cleanPhone.isNotEmpty() && !state.hideCustomerPhone
    val canPrint = state.hasSignature && !state.isPrinting

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Transaction Details", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
        }
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())) {
            StoreNameCard(state.storeName)
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                TransactionSummaryCard(SummaryCardContext(state, currencyFormat, isCashIn, statusColor, hasValidDate, formattedDate))
                Spacer(Modifier.height(12.dp))
                CustomerInfoCard(state, shouldShowPhone, cleanPhone)
                Spacer(Modifier.height(12.dp))
                IdPictureCard(state, callbacks)
                Spacer(Modifier.height(12.dp))
                SignatureCard(state, callbacks)
                Spacer(Modifier.height(12.dp))
                StoreOwnerCard(state, formattedSavedDate)
                Spacer(Modifier.height(24.dp))
                PrintButton(state, callbacks, canPrint)
                if (!state.hasSignature) {
                    Spacer(Modifier.height(6.dp))
                    Text("Please add the customer signature first.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(12.dp))
                BackButton(callbacks.onBackClick)
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun StoreNameCard(storeName: String) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Store", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            Text(storeName.takeIf { it.isNotEmpty() } ?: "MyStore",
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold)
        }
    }
}

// ✅ FIX: 4 helper composables merged back → now ~58 lines (under 60)
@Composable
private fun TransactionSummaryCard(ctx: SummaryCardContext) {
    val totalAmount = ctx.state.amount + ctx.state.serviceFee
    val hasDiscount = ctx.state.discountPercent > 0 && ctx.state.originalFee > 0
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            // Header row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (ctx.isCashIn) "Cash In" else "Cash Out", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = if (ctx.isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828))
                Surface(shape = RoundedCornerShape(12.dp), color = ctx.statusColor.copy(alpha = 0.15f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(ctx.statusColor))
                        Text(ctx.state.status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
                            style = MaterialTheme.typography.bodySmall, color = ctx.statusColor, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // Reference row
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text("REF:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                Text(ctx.state.referenceNumber, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            // Date row
            if (ctx.hasValidDate && ctx.formattedDate.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DateRange, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Receipt Date: ${ctx.formattedDate}", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            SummaryAmounts(ctx, totalAmount, hasDiscount)
        }
    }
}

// ✅ Extracted ONLY the amount section (was 30 lines → now ~28 lines, keeps TransactionSummaryCard under 60)
@Composable
private fun SummaryAmounts(ctx: SummaryCardContext, totalAmount: Double, hasDiscount: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Amount", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(ctx.currencyFormat.format(ctx.state.amount), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
    if (ctx.state.serviceFee > 0 || hasDiscount) {
        Spacer(Modifier.height(4.dp))
        if (hasDiscount) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Original Fee", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(ctx.currencyFormat.format(ctx.state.originalFee), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC62828))
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Discount", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${String.format(Locale.US, "%.0f", ctx.state.discountPercent)}% (-${ctx.currencyFormat.format(ctx.state.originalFee - ctx.state.serviceFee)})",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF2E7D32))
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (ctx.state.discountPercent >= 100) "Service Fee (100% off)" else "Service Fee (After Discount)",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(ctx.currencyFormat.format(ctx.state.serviceFee), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Service Fee", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(ctx.currencyFormat.format(ctx.state.serviceFee), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Total Amount", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(ctx.currencyFormat.format(totalAmount), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun CustomerInfoCard(state: TransactionDetailState, shouldShowPhone: Boolean, cleanPhone: String) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Customer Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            DetailRow2("Name", if (state.customerName.isNotEmpty()) state.customerName else "Unknown Customer")
            if (shouldShowPhone) DetailRow2("Phone", cleanPhone)
        }
    }
}

@Composable
private fun IdPictureCard(state: TransactionDetailState, callbacks: TransactionDetailCallbacks) {
    Card(Modifier.fillMaxWidth().clickable(enabled = !state.idPictureLocked) { callbacks.onIdPictureClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Badge, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("CUSTOMER ID", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    val (idBg, idFg) = if (state.hasIdPicture) Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.15f) to MaterialTheme.colorScheme.outline
                    Surface(shape = CircleShape, color = idBg, modifier = Modifier.size(24.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(if (state.hasIdPicture) Icons.Default.Check else Icons.Default.Info, null, tint = idFg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (!state.idPictureLocked) {
                    Icon(if (state.hasIdPicture) Icons.Default.CameraAlt else Icons.Default.AddAPhoto,
                        "Capture ID", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            if (state.hasIdPicture && state.idPictureBitmap != null) {
                Image(bitmap = state.idPictureBitmap.asImageBitmap(), contentDescription = "Customer ID",
                    modifier = Modifier.fillMaxWidth().aspectRatio(1.586f).clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.height(8.dp))
                Text("ID picture confirmed — cannot be changed", style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF2E7D32), fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 4.dp))
            } else {
                Box(Modifier.fillMaxWidth().aspectRatio(1.586f)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.AddAPhoto, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                        Text("Tap to capture ID", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SignatureCard(state: TransactionDetailState, callbacks: TransactionDetailCallbacks) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (!state.hasSignature)
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("CUSTOMER SIGNATURE", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        color = if (!state.hasSignature) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp)
                    val (sgBg, sgFg) = if (state.hasSignature) Color(0xFF2E7D32).copy(alpha = 0.15f) to Color(0xFF2E7D32)
                    else MaterialTheme.colorScheme.error.copy(alpha = 0.15f) to MaterialTheme.colorScheme.error
                    Surface(shape = CircleShape, color = sgBg, modifier = Modifier.size(24.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(if (state.hasSignature) Icons.Default.Check else Icons.Default.PriorityHigh,
                                null, tint = sgFg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (!state.hasSignature && !state.signatureLocked) {
                    TextButton(onClick = callbacks.onSignatureClick,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Signature", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (state.hasSignature && state.signatureBitmap != null) {
                Image(bitmap = state.signatureBitmap.asImageBitmap(), contentDescription = "Customer Signature",
                    modifier = Modifier.fillMaxWidth().height(150.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).padding(8.dp))
                Spacer(Modifier.height(8.dp))
                Text("Signature confirmed — cannot be changed", style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF2E7D32), fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 4.dp))
            } else {
                Box(Modifier.fillMaxWidth().height(60.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                    .border(1.5.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp))
                        Text("Signature required", color = MaterialTheme.colorScheme.error, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("This signature is required before printing the receipt.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

@Composable
private fun StoreOwnerCard(state: TransactionDetailState, formattedSavedDate: String) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Store Owner Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            DetailRow2("Store", state.storeName.takeIf { it.isNotEmpty() } ?: "MyStore")
            DetailRow2("Wallet", state.walletType)
            DetailRow2("Account", state.accountNumber.takeIf { it.isNotEmpty() } ?: "N/A")
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Save, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Text("Saved: $formattedSavedDate", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(4.dp))
            Text("This transaction is saved under this wallet and account.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun PrintButton(state: TransactionDetailState, callbacks: TransactionDetailCallbacks, canPrint: Boolean) {
    Button(onClick = callbacks.onPrintClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp), enabled = canPrint,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
        if (state.isPrinting) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.onPrimary)
            Spacer(modifier = Modifier.width(8.dp)); Text("Printing...")
        } else {
            Icon(Icons.Default.Print, null); Spacer(modifier = Modifier.width(8.dp))
            Text(if (state.hasSignature) "Print Receipt" else "Signature Required to Print")
        }
    }
}

@Composable
private fun BackButton(onBackClick: () -> Unit) {
    OutlinedButton(onClick = onBackClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Spacer(modifier = Modifier.width(8.dp)); Text("Back")
    }
}

@Composable
fun DetailRow2(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f),
            textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}