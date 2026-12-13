package com.ciotrack.ui.fee

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.FeeSetup
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

// ============================================================
// STATE
// ============================================================

data class FeeTierForm(
    val minAmount: String = "",
    val maxAmount: String = "",
    val feeAmount: String = "",
    val discountPercent: String = "",
    val discountEnabled: Boolean = false
)

data class FeeTierFormData(
    val minAmount: Double,
    val maxAmount: Double,
    val feeAmount: Double,
    val discountPercent: Double
)

data class FeeTierDialogConfig(
    val title: String,
    val form: FeeTierForm,
    val isLoading: Boolean,
    val errorMessage: String?
)

data class FeeSetupState(
    val feeTiers: List<FeeSetup>,
    val isLoading: Boolean,
    val errorMessage: String?
)

data class FeeSetupCallbacks(
    val onBackClick: () -> Unit,
    val onAddClick: () -> Unit,
    val onEditClick: (FeeSetup) -> Unit,
    val onDeleteClick: (FeeSetup) -> Unit,
    val onRefresh: () -> Unit
)

// ✅ FIX #5: bundles FeeAmountField's 7 params into 1 config
private data class FeeAmountFieldConfig(
    val value: String,
    val label: String,
    val placeholder: String,
    val onValueChange: (String) -> Unit,
    val leadingIcon: @Composable () -> Unit
)

// ============================================================
// INPUT FILTERS
// ============================================================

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
    if (filtered.isEmpty()) return ""
    if (filtered.substringBefore('.') == "0") return ""
    return filtered
}

private fun parseDoubleSafe(value: String): Double? {
    val cleaned = value.replace("₱", "").replace(" ", "").trim()
    val normalized = when {
        cleaned.contains(",") && cleaned.contains(".") -> cleaned.replace(",", "")
        cleaned.contains(",") && !cleaned.contains(".") -> cleaned.replace(",", ".")
        else -> cleaned
    }
    return normalized.toDoubleOrNull()
}

// ============================================================
// VALIDATOR
// ============================================================

private sealed class ValidationResult {
    data class Success(val data: FeeTierFormData) : ValidationResult()
    data class Failure(val message: String) : ValidationResult()
}

private object FeeFormValidator {

    fun validate(
        form: FeeTierForm,
        existingTiers: List<FeeSetup>,
        excludeTierId: String?,
        isAuthenticated: Boolean
    ): ValidationResult {
        if (form.minAmount.isEmpty() || form.maxAmount.isEmpty() || form.feeAmount.isEmpty())
            return ValidationResult.Failure("Please fill all required fields")
        val min = parseDoubleSafe(form.minAmount)
        val max = parseDoubleSafe(form.maxAmount)
        val fee = parseDoubleSafe(form.feeAmount)
        val discount = if (form.discountEnabled) parseDoubleSafe(form.discountPercent) ?: 0.0 else 0.0
        if (min == null || max == null || fee == null) return ValidationResult.Failure("Please enter valid numbers")
        if (min <= 0.0) return ValidationResult.Failure("Minimum amount must be greater than 0")
        if (max <= 0.0) return ValidationResult.Failure("Maximum amount must be greater than 0")
        if (min >= max) return ValidationResult.Failure("Minimum amount must be less than maximum amount")
        if (fee < 0) return ValidationResult.Failure("Fee amount cannot be negative")
        if (form.discountEnabled && (discount < 0 || discount > 100))
            return ValidationResult.Failure("Discount must be between 0% and 100%")
        if (!isAuthenticated) return ValidationResult.Failure("Please login first")
        if (hasOverlap(min, max, existingTiers, excludeTierId))
            return ValidationResult.Failure("This range overlaps with an existing tier")
        return ValidationResult.Success(FeeTierFormData(min, max, fee, discount))
    }

    // ✅ FIX #4: no labeled `return@any` — uses filter + any
    private fun hasOverlap(
        min: Double, max: Double,
        existingTiers: List<FeeSetup>, excludeTierId: String?
    ): Boolean {
        return existingTiers
            .filter { excludeTierId == null || it.id != excludeTierId }
            .any { tier ->
                (min >= tier.minAmount && min <= tier.maxAmount) ||
                        (max >= tier.minAmount && max <= tier.maxAmount) ||
                        (min <= tier.minAmount && max >= tier.maxAmount)
            }
    }
}

// ============================================================
// ACTIVITY — 22 functions reduced to ~11
// ============================================================

class FeeSetupActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var feeTiers by mutableStateOf(emptyList<FeeSetup>())
    private var isLoading by mutableStateOf(true)
    private var showAddDialog by mutableStateOf(false)
    private var showEditDialog by mutableStateOf(false)
    private var showDeleteDialog by mutableStateOf(false)
    private var editingTier by mutableStateOf<FeeSetup?>(null)
    private var deletingTier by mutableStateOf<FeeSetup?>(null)
    private var isAuthenticated by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var isSaving by mutableStateOf(false)
    private var form by mutableStateOf(FeeTierForm())
    private var pendingEditTierId: String? = null
    private var pendingDeleteTierId: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("show_add_dialog", showAddDialog)
        outState.putBoolean("show_edit_dialog", showEditDialog)
        outState.putBoolean("show_delete_dialog", showDeleteDialog)
        outState.putString("min_amount", form.minAmount)
        outState.putString("max_amount", form.maxAmount)
        outState.putString("fee_amount", form.feeAmount)
        outState.putString("discount_percent", form.discountPercent)
        outState.putBoolean("discount_enabled", form.discountEnabled)
        outState.putString("editing_tier_id", editingTier?.id ?: "")
        outState.putString("deleting_tier_id", deletingTier?.id ?: "")
        outState.putString("error_message", errorMessage ?: "")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        restoreStateFromBundle(savedInstanceState)
        startAuthAndLoad()
        setContent { CIOTRACKTheme { FeeSetupRootContent() } }
    }

    private fun restoreStateFromBundle(state: Bundle?) {
        if (state == null) return
        showAddDialog = state.getBoolean("show_add_dialog", false)
        showEditDialog = state.getBoolean("show_edit_dialog", false)
        showDeleteDialog = state.getBoolean("show_delete_dialog", false)
        form = FeeTierForm(
            minAmount = state.getString("min_amount", "") ?: "",
            maxAmount = state.getString("max_amount", "") ?: "",
            feeAmount = state.getString("fee_amount", "") ?: "",
            discountPercent = state.getString("discount_percent", "") ?: "",
            discountEnabled = state.getBoolean("discount_enabled", false)
        )
        errorMessage = state.getString("error_message", "")?.takeIf { it.isNotEmpty() }
        state.getString("editing_tier_id", "")?.takeIf { it.isNotEmpty() }?.let { pendingEditTierId = it }
        state.getString("deleting_tier_id", "")?.takeIf { it.isNotEmpty() }?.let { pendingDeleteTierId = it }
    }

    private fun startAuthAndLoad() {
        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) { delay(300); user = repository.getCurrentUser(); attempts++ }
            if (user != null) {
                isAuthenticated = true
                loadFeeTiers()
            } else {
                Toast.makeText(this@FeeSetupActivity, "Please login first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@FeeSetupActivity, LoginActivity::class.java)); finish()
            }
        }
    }

    @Composable
    private fun FeeSetupRootContent() {
        FeeSetupScreen(
            state = FeeSetupState(feeTiers, isLoading, errorMessage),
            callbacks = FeeSetupCallbacks(
                onBackClick = { finish() },
                onAddClick = { setDialogState(DialogKind.ADD, null) },
                onEditClick = { tier -> setDialogState(DialogKind.EDIT, tier) },
                onDeleteClick = { tier -> setDialogState(DialogKind.DELETE, tier) },
                onRefresh = { lifecycleScope.launch { if (isAuthenticated) loadFeeTiers() } }
            )
        )
        FeeSetupDialogs()
    }

    @Composable
    private fun FeeSetupDialogs() {
        if (showAddDialog) {
            FeeTierDialog(
                config = FeeTierDialogConfig("Add Fee Tier", form, isLoading || isSaving, errorMessage),
                onFormChange = { form = it },
                onConfirm = { if (!isSaving) submitFeeTier(isEdit = false) },
                onDismiss = { setDialogState(DialogKind.NONE, null) }
            )
        }
        if (showEditDialog && editingTier != null) {
            FeeTierDialog(
                config = FeeTierDialogConfig("Edit Fee Tier", form, isLoading || isSaving, errorMessage),
                onFormChange = { form = it },
                onConfirm = { if (!isSaving) submitFeeTier(isEdit = true) },
                onDismiss = { setDialogState(DialogKind.NONE, null) }
            )
        }
        if (showDeleteDialog && deletingTier != null) {
            DeleteConfirmationDialog(
                tier = deletingTier!!,
                onConfirm = { deletingTier?.let { deleteFeeTier(it) } },
                onDismiss = { setDialogState(DialogKind.NONE, null) },
                isDeleting = isLoading
            )
        }
    }

    private enum class DialogKind { NONE, ADD, EDIT, DELETE }

    // ✅ FIX: merged openAdd / closeAdd / openEdit / closeEdit / openDelete into 1 function
    private fun setDialogState(kind: DialogKind, tier: FeeSetup?) {
        showAddDialog = kind == DialogKind.ADD
        showEditDialog = kind == DialogKind.EDIT
        showDeleteDialog = kind == DialogKind.DELETE
        editingTier = if (kind == DialogKind.EDIT) tier else null
        deletingTier = if (kind == DialogKind.DELETE) tier else null
        form = when (kind) {
            DialogKind.EDIT -> tier?.let {
                FeeTierForm(
                    minAmount = it.minAmount.toString(),
                    maxAmount = it.maxAmount.toString(),
                    feeAmount = it.feeAmount.toString(),
                    discountPercent = it.discountPercent.toString(),
                    discountEnabled = it.discountPercent > 0
                )
            } ?: FeeTierForm()
            DialogKind.ADD -> FeeTierForm()
            else -> FeeTierForm()
        }
        errorMessage = null
        isSaving = false
    }

    private suspend fun loadFeeTiers() {
        isLoading = true
        errorMessage = null
        val result = repository.getFeeTiers()
        if (result.isSuccess) {
            feeTiers = (result.getOrNull() ?: emptyList()).sortedBy { it.minAmount }
            resolvePendingDialogTier()
        } else {
            errorMessage = "Error: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
            Toast.makeText(this, "Failed to load fee tiers: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }

    // ✅ FIX: merged resolvePendingEditTier + resolvePendingDeleteTier into 1 function
    private fun resolvePendingDialogTier() {
        pendingEditTierId?.let { id ->
            if (editingTier == null) {
                feeTiers.find { it.id == id }?.let { editingTier = it } ?: run { showEditDialog = false }
            }
            pendingEditTierId = null
        }
        pendingDeleteTierId?.let { id ->
            if (deletingTier == null) {
                feeTiers.find { it.id == id }?.let { deletingTier = it } ?: run { showDeleteDialog = false }
            }
            pendingDeleteTierId = null
        }
    }

    // ✅ FIX: merged addFeeTier + updateFeeTier into 1 function
    private fun submitFeeTier(isEdit: Boolean) {
        if (isSaving) return
        errorMessage = null
        val tier = if (isEdit) editingTier else null
        when (val v = FeeFormValidator.validate(form, feeTiers, tier?.id, isAuthenticated)) {
            is ValidationResult.Failure -> {
                errorMessage = v.message
                Toast.makeText(this, v.message, Toast.LENGTH_SHORT).show()
            }
            is ValidationResult.Success -> performSaveFeeTier(tier, v.data, isEdit)
        }
    }

    // ✅ FIX: merged performAddFeeTier + performUpdateFeeTier into 1 function
    private fun performSaveFeeTier(tier: FeeSetup?, data: FeeTierFormData, isEdit: Boolean) {
        isSaving = true
        lifecycleScope.launch {
            if (isEdit && tier != null) {
                val result = repository.updateFeeTier(tier.id, data.minAmount, data.maxAmount, data.feeAmount, data.discountPercent)
                if (result.isSuccess) {
                    Toast.makeText(this@FeeSetupActivity, "Fee tier updated successfully!", Toast.LENGTH_SHORT).show()
                    val updated = tier.copy(minAmount = data.minAmount, maxAmount = data.maxAmount,
                        feeAmount = data.feeAmount, discountPercent = data.discountPercent)
                    feeTiers = feeTiers.map { if (it.id == tier.id) updated else it }.sortedBy { it.minAmount }
                    setDialogState(DialogKind.NONE, null)
                } else {
                    val msg = result.exceptionOrNull()?.message
                    isSaving = false
                    Toast.makeText(this@FeeSetupActivity, "Failed to update: $msg", Toast.LENGTH_SHORT).show()
                }
            } else {
                val result = repository.saveFeeTier(data.minAmount, data.maxAmount, data.feeAmount, data.discountPercent)
                if (result.isSuccess) {
                    Toast.makeText(this@FeeSetupActivity, "Fee tier added successfully!", Toast.LENGTH_SHORT).show()
                    setDialogState(DialogKind.NONE, null)
                    loadFeeTiers()
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "Unknown error"
                    errorMessage = msg
                    isSaving = false
                    Toast.makeText(this@FeeSetupActivity, "Failed: $msg", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun deleteFeeTier(tier: FeeSetup) {
        showDeleteDialog = false
        if (!isAuthenticated) {
            Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
            deletingTier = null
            return
        }
        isLoading = true
        lifecycleScope.launch {
            try {
                val result = repository.deleteFeeTier(tier.id)
                if (result.isSuccess) {
                    Toast.makeText(this@FeeSetupActivity, "Fee tier deleted successfully!", Toast.LENGTH_SHORT).show()
                    feeTiers = feeTiers.filter { it.id != tier.id }.sortedBy { it.minAmount }
                } else {
                    Toast.makeText(this@FeeSetupActivity, "Failed to delete: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                isLoading = false
                deletingTier = null
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) lifecycleScope.launch { loadFeeTiers() }
    }
}

// ============================================================
// DIALOGS
// ============================================================

@Composable
fun DeleteConfirmationDialog(
    tier: FeeSetup,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDeleting: Boolean
) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(28.dp))
                    }
                }
                Column {
                    Text("Delete Fee Tier?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text("This action cannot be undone", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Are you sure you want to delete this fee tier?", style = MaterialTheme.typography.bodyMedium)
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Range:", color = onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Text("${currencyFormat.format(tier.minAmount)} - ${currencyFormat.format(tier.maxAmount)}",
                                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Fee:", color = onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Text(currencyFormat.format(tier.feeAmount), fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (tier.discountPercent > 0) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Discount:", color = onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                Text("${tier.discountPercent}% OFF", fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE65100), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                Text("This will permanently remove this fee tier from the system.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !isDeleting, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.width(120.dp).height(48.dp)) {
                if (isDeleting) CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onError)
                else Text("Delete", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel", color = onSurfaceVariant, fontWeight = FontWeight.Medium)
            }
        }
    )
}

@Composable
fun FeeTierCard(tier: FeeSetup, currencyFormat: NumberFormat, onEdit: () -> Unit, onDelete: () -> Unit) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val hasDiscount = tier.discountPercent > 0
    val discountedFee = if (hasDiscount) tier.feeAmount - (tier.feeAmount * tier.discountPercent / 100.0) else tier.feeAmount
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onEdit() },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(currencyFormat.format(tier.minAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "to", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(currencyFormat.format(tier.maxAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Edit, "Edit", tint = primaryColor, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FeeTierBadge("Fee: ${currencyFormat.format(tier.feeAmount)}", primaryColor, primaryColor.copy(alpha = 0.15f))
                if (hasDiscount) {
                    FeeTierBadge("${tier.discountPercent}% OFF", Color(0xFFFF6F00), Color(0xFFFF6F00).copy(alpha = 0.15f))
                    FeeTierBadge("Final: ${currencyFormat.format(discountedFee)}", Color(0xFF2E7D32), Color(0xFF2E7D32).copy(alpha = 0.15f))
                }
            }
        }
    }
}

@Composable
private fun FeeTierBadge(text: String, textColor: Color, background: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = background) {
        Text(text, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = textColor, fontWeight = FontWeight.Medium)
    }
}

// ============================================================
// FEE TIER DIALOG
// ============================================================

@Composable
fun FeeTierDialog(
    config: FeeTierDialogConfig,
    onFormChange: (FeeTierForm) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 650.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = primaryColor.copy(alpha = 0.15f), modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Settings, null, tint = primaryColor, modifier = Modifier.size(28.dp))
                    }
                }
                Column {
                    Text(config.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Set the fee range and amount", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // ✅ FIX #5: uses FeeAmountFieldConfig (1 param) instead of 7
                FeeAmountField(FeeAmountFieldConfig(
                    value = config.form.minAmount,
                    label = "Minimum Amount (₱)",
                    placeholder = "e.g., 1.00",
                    onValueChange = { onFormChange(config.form.copy(minAmount = filterNonZeroPositiveAmount(it))) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, null, tint = primaryColor, modifier = Modifier.size(20.dp)) }
                ))
                FeeAmountField(FeeAmountFieldConfig(
                    value = config.form.maxAmount,
                    label = "Maximum Amount (₱)",
                    placeholder = "e.g., 100.00",
                    onValueChange = { onFormChange(config.form.copy(maxAmount = filterNonZeroPositiveAmount(it))) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.TrendingDown, null, tint = primaryColor, modifier = Modifier.size(20.dp)) }
                ))
                FeeAmountField(FeeAmountFieldConfig(
                    value = config.form.feeAmount,
                    label = "Fee Amount (₱)",
                    placeholder = "e.g., 5.00",
                    onValueChange = { onFormChange(config.form.copy(feeAmount = filterDecimalNumbers(it))) },
                    leadingIcon = { Icon(Icons.Default.AttachMoney, null, tint = primaryColor, modifier = Modifier.size(20.dp)) }
                ))
                FeeTierDiscountSection(config.form, onFormChange)
                if (config.errorMessage != null) FeeTierErrorBanner(config.errorMessage)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !config.isLoading && config.form.minAmount.isNotEmpty() &&
                        config.form.maxAmount.isNotEmpty() && config.form.feeAmount.isNotEmpty(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = primaryColor, contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.width(120.dp).height(48.dp)
            ) {
                if (config.isLoading) CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                else Text("Save", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            }
        }
    )
}

// ✅ FIX #5: 2 params (config + implicit) instead of 7
@Composable
private fun FeeAmountField(config: FeeAmountFieldConfig) {
    OutlinedTextField(
        value = config.value,
        onValueChange = config.onValueChange,
        label = { Text(config.label) },
        placeholder = { Text(config.placeholder) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary
        ),
        leadingIcon = config.leadingIcon
    )
}

@Composable
private fun FeeTierDiscountSection(form: FeeTierForm, onFormChange: (FeeTierForm) -> Unit) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline
    val orange = Color(0xFFFF6F00)
    val green = Color(0xFF2E7D32)

    // Toggle
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = if (form.discountEnabled) BorderStroke(2.dp, orange) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Enable Discount", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    color = if (form.discountEnabled) orange else onSurfaceVariant)
                Text(if (form.discountEnabled) "Discount will be applied to the fee" else "No discount applied",
                    style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
            }
            Switch(checked = form.discountEnabled, onCheckedChange = { onFormChange(form.copy(discountEnabled = it)) },
                colors = SwitchDefaults.colors(checkedThumbColor = orange, checkedTrackColor = orange.copy(alpha = 0.5f)),
                modifier = Modifier.size(48.dp))
        }
    }
    if (!form.discountEnabled) return

    // Input
    OutlinedTextField(
        value = form.discountPercent,
        onValueChange = { onFormChange(form.copy(discountPercent = filterPercentageUpTo100(it))) },
        label = { Text("Discount (%)") },
        placeholder = { Text("e.g., 10 (0% to 100%)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = orange, unfocusedBorderColor = outlineColor, focusedLabelColor = orange),
        leadingIcon = { Icon(Icons.Default.Percent, null, tint = orange, modifier = Modifier.size(20.dp)) }
    )

    // Preview
    if (form.discountPercent.isNotEmpty() && form.feeAmount.isNotEmpty()) {
        val currentFee = form.feeAmount.toDoubleOrNull() ?: 0.0
        val discountValue = form.discountPercent.toDoubleOrNull() ?: 0.0
        if (discountValue > 0 && discountValue <= 100) {
            val finalFee = currentFee - (currentFee * discountValue / 100.0)
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = green.copy(alpha = 0.15f))) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Discount Calculation Preview", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = green)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(horizontalAlignment = Alignment.Start) {
                            Text("Original Fee", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                            Text("₱${String.format(Locale.US, "%,.2f", currentFee)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFFC62828))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Discount", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                            Text("${String.format(Locale.US, "%.0f", discountValue)}%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = orange)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Final Fee", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                            Text("₱${String.format(Locale.US, "%,.2f", finalFee)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = green)
                        }
                    }
                    Text("You save: ₱${String.format(Locale.US, "%,.2f", currentFee - finalFee)}",
                        style = MaterialTheme.typography.bodySmall, color = green, fontWeight = FontWeight.Medium)
                }
            }
        }
    }

    // Info
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
            Text("Discount % reduces the fee (e.g., 10% discount on ₱100 fee = ₱90)",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

@Composable
private fun FeeTierErrorBanner(errorMessage: String) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ============================================================
// SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeeSetupScreen(state: FeeSetupState, callbacks: FeeSetupCallbacks) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Service Fee Setup", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = callbacks.onRefresh) {
                        Icon(Icons.Default.Refresh, "Refresh", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = primaryColor)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = callbacks.onAddClick, containerColor = primaryColor,
                contentColor = MaterialTheme.colorScheme.onPrimary, shape = RoundedCornerShape(16.dp),
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp)) {
                Icon(Icons.Default.Add, "Add Fee Tier")
            }
        }
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = primaryColor)
                        Spacer(Modifier.height(16.dp))
                        Text("Loading fee tiers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                state.feeTiers.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
                        Text("No Fee Tiers Set", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Add fee tiers to automatically calculate\nservice fees for transactions",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        Button(onClick = callbacks.onAddClick, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add Your First Fee Tier")
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text("Your Fee Tiers", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${state.feeTiers.size} tier${if (state.feeTiers.size > 1) "s" else ""} configured",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 16.dp))
                    if (state.errorMessage != null) {
                        FeeTierErrorBanner(state.errorMessage)
                        Spacer(Modifier.height(8.dp))
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                        items(state.feeTiers) { tier ->
                            FeeTierCard(tier, currencyFormat,
                                onEdit = { callbacks.onEditClick(tier) },
                                onDelete = { callbacks.onDeleteClick(tier) })
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }
    }
}