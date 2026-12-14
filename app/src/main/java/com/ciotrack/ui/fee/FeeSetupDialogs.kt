package com.ciotrack.ui.fee

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ciotrack.data.models.FeeSetup
import java.text.NumberFormat
import java.util.*

private fun filterDecimalNumbers(input: String, allowDecimal: Boolean = true, maxDecimals: Int = 2): String {
    if (input.isEmpty()) return ""
    val filtered = input.filter { it.isDigit() || (allowDecimal && it == '.') }
    val dot = filtered.indexOf('.')
    if (dot != -1) {
        val before = filtered.substring(0, dot).take(10)
        val after = filtered.substring(dot + 1).filter { it.isDigit() }.take(maxDecimals)
        return "$before.$after"
    }
    return filtered.take(10)
}

private fun filterPercentageUpTo100(input: String): String {
    if (input.isEmpty()) return ""
    val filtered = input.filter { it.isDigit() }.take(3)
    val value = filtered.toIntOrNull()
    return if (value != null && value > 100) "100" else filtered
}

private fun filterNonZeroPositiveAmount(input: String): String {
    if (input.isEmpty()) return ""
    val filtered = filterDecimalNumbers(input)
    if (filtered.isEmpty() || filtered.substringBefore('.') == "0") return ""
    return filtered
}

@Composable
fun DeleteConfirmationDialog(tier: FeeSetup, onConfirm: () -> Unit, onDismiss: () -> Unit, isDeleting: Boolean) {
    val v = MaterialTheme.colorScheme.onSurfaceVariant
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(28.dp)) }
                }
                Column {
                    Text("Delete Fee Tier?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text("This action cannot be undone", style = MaterialTheme.typography.bodySmall, color = v)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Are you sure you want to delete this fee tier?", style = MaterialTheme.typography.bodyMedium)
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Range:", color = v, style = MaterialTheme.typography.bodySmall)
                            Text("${cf.format(tier.minAmount)} - ${cf.format(tier.maxAmount)}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Fee:", color = v, style = MaterialTheme.typography.bodySmall)
                            Text(cf.format(tier.feeAmount), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (tier.discountPercent > 0) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Discount:", color = v, style = MaterialTheme.typography.bodySmall)
                            Text("${tier.discountPercent}% OFF", fontWeight = FontWeight.Bold, color = Color(0xFFE65100), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Text("This will permanently remove this fee tier.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !isDeleting, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), modifier = Modifier.width(120.dp).height(48.dp)) {
                if (isDeleting) CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onError)
                else Text("Delete", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel", color = v, fontWeight = FontWeight.Medium) } }
    )
}

@Composable
fun FeeTierCard(tier: FeeSetup, currencyFormat: NumberFormat, onEdit: () -> Unit, onDelete: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    val hasDiscount = tier.discountPercent > 0
    val discountedFee = if (hasDiscount) tier.feeAmount - (tier.feeAmount * tier.discountPercent / 100.0) else tier.feeAmount
    Card(Modifier.fillMaxWidth().clickable { onEdit() }, shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(currencyFormat.format(tier.minAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "to", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(currencyFormat.format(tier.maxAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Edit, "Edit", tint = pc, modifier = Modifier.size(20.dp)) }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp)) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(8.dp), color = pc.copy(alpha = 0.15f)) {
                    Text("Fee: ${currencyFormat.format(tier.feeAmount)}", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = pc, fontWeight = FontWeight.Medium)
                }
                if (hasDiscount) {
                    Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFFF6F00).copy(alpha = 0.15f)) {
                        Text("${tier.discountPercent}% OFF", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF6F00), fontWeight = FontWeight.Medium)
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF2E7D32).copy(alpha = 0.15f)) {
                        Text("Final: ${currencyFormat.format(discountedFee)}", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF2E7D32), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
fun FeeTierDialog(config: FeeTierDialogConfig, onFormChange: (FeeTierForm) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    val oc = MaterialTheme.colorScheme.outline
    val onSV = MaterialTheme.colorScheme.onSurfaceVariant
    val orange = Color(0xFFFF6F00)
    val green = Color(0xFF2E7D32)
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 650.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = pc.copy(alpha = 0.15f), modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Settings, null, tint = pc, modifier = Modifier.size(28.dp)) }
                }
                Column {
                    Text(config.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Set the fee range and amount", style = MaterialTheme.typography.bodySmall, color = onSV)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(value = config.form.minAmount,
                    onValueChange = { onFormChange(config.form.copy(minAmount = filterNonZeroPositiveAmount(it))) },
                    label = { Text("Minimum Amount (₱)") }, placeholder = { Text("e.g., 1.00") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pc, unfocusedBorderColor = oc, focusedLabelColor = pc),
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, null, tint = pc, modifier = Modifier.size(20.dp)) })
                OutlinedTextField(value = config.form.maxAmount,
                    onValueChange = { onFormChange(config.form.copy(maxAmount = filterNonZeroPositiveAmount(it))) },
                    label = { Text("Maximum Amount (₱)") }, placeholder = { Text("e.g., 100.00") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pc, unfocusedBorderColor = oc, focusedLabelColor = pc),
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingDown, null, tint = pc, modifier = Modifier.size(20.dp)) })
                OutlinedTextField(value = config.form.feeAmount,
                    onValueChange = { onFormChange(config.form.copy(feeAmount = filterDecimalNumbers(it))) },
                    label = { Text("Fee Amount (₱)") }, placeholder = { Text("e.g., 5.00") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = pc, unfocusedBorderColor = oc, focusedLabelColor = pc),
                    leadingIcon = { Icon(Icons.Default.AttachMoney, null, tint = pc, modifier = Modifier.size(20.dp)) })
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = if (config.form.discountEnabled) BorderStroke(2.dp, orange) else null,
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Enable Discount", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                                color = if (config.form.discountEnabled) orange else onSV)
                            Text(if (config.form.discountEnabled) "Discount will be applied" else "No discount applied", style = MaterialTheme.typography.bodySmall, color = onSV)
                        }
                        Switch(checked = config.form.discountEnabled, onCheckedChange = { onFormChange(config.form.copy(discountEnabled = it)) },
                            colors = SwitchDefaults.colors(checkedThumbColor = orange, checkedTrackColor = orange.copy(alpha = 0.5f)),
                            modifier = Modifier.size(48.dp))
                    }
                }
                if (config.form.discountEnabled) {
                    OutlinedTextField(value = config.form.discountPercent,
                        onValueChange = { onFormChange(config.form.copy(discountPercent = filterPercentageUpTo100(it))) },
                        label = { Text("Discount (%)") }, placeholder = { Text("e.g., 10 (0% to 100%)") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = orange, unfocusedBorderColor = oc, focusedLabelColor = orange),
                        leadingIcon = { Icon(Icons.Default.Percent, null, tint = orange, modifier = Modifier.size(20.dp)) })
                    val cur = config.form.feeAmount.toDoubleOrNull() ?: 0.0
                    val disc = config.form.discountPercent.toDoubleOrNull() ?: 0.0
                    if (disc > 0 && disc <= 100 && config.form.feeAmount.isNotEmpty()) {
                        val finalFee = cur - (cur * disc / 100.0)
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = green.copy(alpha = 0.15f))) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Discount Calculation Preview", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = green)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column { Text("Original", style = MaterialTheme.typography.bodySmall, color = onSV)
                                        Text("₱${String.format(Locale.US, "%,.2f", cur)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFFC62828)) }
                                    Column { Text("Discount", style = MaterialTheme.typography.bodySmall, color = onSV)
                                        Text("${String.format(Locale.US, "%.0f", disc)}%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = orange) }
                                    Column { Text("Final", style = MaterialTheme.typography.bodySmall, color = onSV)
                                        Text("₱${String.format(Locale.US, "%,.2f", finalFee)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = green) }
                                }
                                Text("You save: ₱${String.format(Locale.US, "%,.2f", cur - finalFee)}", style = MaterialTheme.typography.bodySmall, color = green, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                if (config.errorMessage != null) {
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
                            Text(config.errorMessage, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm,
                enabled = !config.isLoading && config.form.minAmount.isNotEmpty() && config.form.maxAmount.isNotEmpty() && config.form.feeAmount.isNotEmpty(),
                shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = pc, contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.width(120.dp).height(48.dp)) {
                if (config.isLoading) CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                else Text("Save", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel", color = onSV, fontWeight = FontWeight.Medium) } }
    )
}