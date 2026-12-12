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
// FORM STATE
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

// ============================================================
// INPUT FILTERS
// ============================================================

private fun filterDecimalNumbers(
    input: String,
    allowDecimal: Boolean = true,
    maxDecimals: Int = 2
): String {
    if (input.isEmpty()) return ""
    val filtered = input.filter { it.isDigit() || (allowDecimal && it == '.') }
    val firstDotIndex = filtered.indexOf('.')
    if (firstDotIndex != -1) {
        val beforeDot = filtered.substring(0, firstDotIndex)
        val afterDot = filtered.substring(firstDotIndex + 1).filter { it.isDigit() }
        val limitedAfterDot = if (afterDot.length > maxDecimals) afterDot.substring(0, maxDecimals) else afterDot
        val limitedBeforeDot = if (beforeDot.length > 10) beforeDot.substring(0, 10) else beforeDot
        return "$limitedBeforeDot.$limitedAfterDot"
    }
    return if (filtered.length > 10) filtered.substring(0, 10) else filtered
}

private fun filterPercentageUpTo100(input: String): String {
    if (input.isEmpty()) return ""
    val filtered = input.filter { it.isDigit() }
    val limited = if (filtered.length > 3) filtered.substring(0, 3) else filtered
    val value = limited.toIntOrNull()
    return if (value != null && value > 100) "100" else limited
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
// ACTIVITY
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
            while (user == null && attempts < 5) {
                Log.d("FeeSetupActivity", "Attempt ${attempts + 1}: User is null, retrying...")
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                Log.d("FeeSetupActivity", "User authenticated: ${user.username}")
                isAuthenticated = true
                loadFeeTiers()
            } else {
                Log.e("FeeSetupActivity", "User not authenticated")
                Toast.makeText(this@FeeSetupActivity, "Please login first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@FeeSetupActivity, LoginActivity::class.java))
                finish()
            }
        }
    }

    @Composable
    private fun FeeSetupRootContent() {
        FeeSetupScreen(
            feeTiers = feeTiers,
            isLoading = isLoading,
            errorMessage = errorMessage,
            onBackClick = { finish() },
            onAddClick = { openAddDialog() },
            onEditClick = { tier -> openEditDialog(tier) },
            onDeleteClick = { tier -> openDeleteDialog(tier) },
            onRefresh = { refreshFeeTiers() }
        )
        FeeSetupDialogs()
    }

    @Composable
    private fun FeeSetupDialogs() {
        if (showAddDialog) {
            FeeTierDialog(
                title = "Add Fee Tier",
                form = form,
                onFormChange = { form = it },
                onConfirm = { if (!isSaving) addFeeTier() },
                onDismiss = { closeAddDialog() },
                isLoading = isLoading || isSaving,
                errorMessage = errorMessage
            )
        }

        if (showEditDialog && editingTier != null) {
            FeeTierDialog(
                title = "Edit Fee Tier",
                form = form,
                onFormChange = { form = it },
                onConfirm = { if (!isSaving) updateFeeTier() },
                onDismiss = { closeEditDialog() },
                isLoading = isLoading || isSaving,
                errorMessage = errorMessage
            )
        }

        if (showDeleteDialog && deletingTier != null) {
            DeleteConfirmationDialog(
                tier = deletingTier!!,
                onConfirm = { deletingTier?.let { deleteFeeTier(it) } },
                onDismiss = {
                    showDeleteDialog = false
                    deletingTier = null
                },
                isDeleting = isLoading
            )
        }
    }

    private fun openAddDialog() {
        form = FeeTierForm()
        errorMessage = null
        isSaving = false
        showAddDialog = true
    }

    private fun closeAddDialog() {
        showAddDialog = false
        form = FeeTierForm()
        errorMessage = null
        isSaving = false
    }

    private fun openEditDialog(tier: FeeSetup) {
        editingTier = tier
        form = FeeTierForm(
            minAmount = tier.minAmount.toString(),
            maxAmount = tier.maxAmount.toString(),
            feeAmount = tier.feeAmount.toString(),
            discountPercent = tier.discountPercent.toString(),
            discountEnabled = tier.discountPercent > 0
        )
        errorMessage = null
        isSaving = false
        showEditDialog = true
    }

    private fun closeEditDialog() {
        showEditDialog = false
        editingTier = null
        form = FeeTierForm()
        errorMessage = null
        isSaving = false
    }

    private fun openDeleteDialog(tier: FeeSetup) {
        deletingTier = tier
        showDeleteDialog = true
    }

    private fun refreshFeeTiers() {
        lifecycleScope.launch {
            if (isAuthenticated) loadFeeTiers()
        }
    }

    private suspend fun loadFeeTiers() {
        isLoading = true
        errorMessage = null
        Log.d("FeeSetupActivity", "Loading fee tiers...")
        val result = repository.getFeeTiers()
        if (result.isSuccess) {
            val tiers = result.getOrNull() ?: emptyList()
            feeTiers = tiers.sortedBy { it.minAmount }
            Log.d("FeeSetupActivity", "Loaded ${feeTiers.size} fee tiers")
            resolvePendingEditTier()
            resolvePendingDeleteTier()
        } else {
            val error = result.exceptionOrNull()
            Log.e("FeeSetupActivity", "Failed to load fee tiers: ${error?.message}")
            errorMessage = "Error: ${error?.message ?: "Unknown error"}"
            Toast.makeText(this, "Failed to load fee tiers: ${error?.message}", Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }

    private fun resolvePendingEditTier() {
        val id = pendingEditTierId ?: return
        if (editingTier != null) {
            pendingEditTierId = null
            return
        }
        val matched = feeTiers.find { it.id == id }
        if (matched != null) editingTier = matched else showEditDialog = false
        pendingEditTierId = null
    }

    private fun resolvePendingDeleteTier() {
        val id = pendingDeleteTierId ?: return
        if (deletingTier != null) {
            pendingDeleteTierId = null
            return
        }
        val matched = feeTiers.find { it.id == id }
        if (matched != null) deletingTier = matched else showDeleteDialog = false
        pendingDeleteTierId = null
    }

    // ============ FORM VALIDATION ============

    private sealed class ValidationResult {
        data class Success(val data: FeeTierFormData) : ValidationResult()
        data class Failure(val message: String) : ValidationResult()
    }

    private fun validateForm(excludeTierId: String? = null): ValidationResult {
        val current = form
        if (current.minAmount.isEmpty() || current.maxAmount.isEmpty() || current.feeAmount.isEmpty()) {
            return ValidationResult.Failure("Please fill all required fields")
        }

        val min = parseDoubleSafe(current.minAmount)
        val max = parseDoubleSafe(current.maxAmount)
        val fee = parseDoubleSafe(current.feeAmount)
        val discount = if (current.discountEnabled) parseDoubleSafe(current.discountPercent) ?: 0.0 else 0.0

        if (min == null || max == null || fee == null) {
            return ValidationResult.Failure("Please enter valid numbers")
        }
        if (min <= 0.0) return ValidationResult.Failure("Minimum amount must be greater than 0")
        if (max <= 0.0) return ValidationResult.Failure("Maximum amount must be greater than 0")
        if (min >= max) return ValidationResult.Failure("Minimum amount must be less than maximum amount")
        if (fee < 0) return ValidationResult.Failure("Fee amount cannot be negative")
        if (current.discountEnabled && (discount < 0 || discount > 100)) {
            return ValidationResult.Failure("Discount must be between 0% and 100%")
        }
        if (!isAuthenticated) return ValidationResult.Failure("Please login first")

        var overlapping = false
        for (tier in feeTiers) {
            if (excludeTierId != null && tier.id == excludeTierId) continue
            val overlaps = (min >= tier.minAmount && min <= tier.maxAmount) ||
                    (max >= tier.minAmount && max <= tier.maxAmount) ||
                    (min <= tier.minAmount && max >= tier.maxAmount)
            if (overlaps) {
                overlapping = true
                break
            }
        }
        if (overlapping) {
            return ValidationResult.Failure("This range overlaps with an existing tier")
        }

        return ValidationResult.Success(
            FeeTierFormData(minAmount = min, maxAmount = max, feeAmount = fee, discountPercent = discount)
        )
    }

    private fun showValidationError(message: String) {
        errorMessage = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun addFeeTier() {
        if (isSaving) return
        errorMessage = null

        when (val v = validateForm()) {
            is ValidationResult.Failure -> showValidationError(v.message)
            is ValidationResult.Success -> performAddFeeTier(v.data)
        }
    }

    private fun performAddFeeTier(data: FeeTierFormData) {
        isSaving = true
        lifecycleScope.launch {
            val result = repository.saveFeeTier(
                data.minAmount, data.maxAmount, data.feeAmount, data.discountPercent
            )
            if (result.isSuccess) {
                Toast.makeText(this@FeeSetupActivity, "Fee tier added successfully!", Toast.LENGTH_SHORT).show()
                closeAddDialog()
                loadFeeTiers()
            } else {
                val errorMsg = result.exceptionOrNull()?.message ?: "Unknown error"
                errorMessage = errorMsg
                isSaving = false
                Toast.makeText(this@FeeSetupActivity, "Failed: $errorMsg", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateFeeTier() {
        if (isSaving) return
        val tier = editingTier ?: return

        when (val v = validateForm(excludeTierId = tier.id)) {
            is ValidationResult.Failure -> showValidationError(v.message)
            is ValidationResult.Success -> performUpdateFeeTier(tier, v.data)
        }
    }

    private fun performUpdateFeeTier(tier: FeeSetup, data: FeeTierFormData) {
        isSaving = true
        lifecycleScope.launch {
            val result = repository.updateFeeTier(
                tier.id, data.minAmount, data.maxAmount, data.feeAmount, data.discountPercent
            )
            if (result.isSuccess) {
                Toast.makeText(this@FeeSetupActivity, "Fee tier updated successfully!", Toast.LENGTH_SHORT).show()
                val updatedTier = tier.copy(
                    minAmount = data.minAmount,
                    maxAmount = data.maxAmount,
                    feeAmount = data.feeAmount,
                    discountPercent = data.discountPercent
                )
                feeTiers = feeTiers.map { if (it.id == tier.id) updatedTier else it }
                    .sortedBy { it.minAmount }
                closeEditDialog()
            } else {
                val errorMsg = result.exceptionOrNull()?.message
                isSaving = false
                Toast.makeText(this@FeeSetupActivity, "Failed to update: $errorMsg", Toast.LENGTH_SHORT).show()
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
                    val errorMsg = result.exceptionOrNull()?.message
                    Toast.makeText(this@FeeSetupActivity, "Failed to delete: $errorMsg", Toast.LENGTH_SHORT).show()
                }
            } finally {
                isLoading = false
                deletingTier = null
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch { loadFeeTiers() }
        }
    }
}

// ============================================================
// DELETE CONFIRMATION DIALOG
// ============================================================

@Composable
fun DeleteConfirmationDialog(
    tier: FeeSetup,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDeleting: Boolean
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(24.dp),
        title = { DeleteConfirmationTitle(onSurfaceVariant) },
        text = { DeleteConfirmationBody(tier) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isDeleting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.width(120.dp).height(48.dp)
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onError
                    )
                } else {
                    Text("Delete", fontWeight = FontWeight.Medium)
                }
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
private fun DeleteConfirmationTitle(onSurfaceVariant: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Column {
            Text(
                "Delete Fee Tier?",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                "This action cannot be undone",
                style = MaterialTheme.typography.bodySmall,
                color = onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DeleteConfirmationBody(tier: FeeSetup) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Are you sure you want to delete this fee tier?",
            style = MaterialTheme.typography.bodyMedium,
            color = onSurfaceColor
        )
        FeeTierSummaryCard(tier)
        Text(
            "This will permanently remove this fee tier from the system.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun FeeTierSummaryCard(tier: FeeSetup) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SummaryRow(
                label = "Range:",
                value = "${currencyFormat.format(tier.minAmount)} - ${currencyFormat.format(tier.maxAmount)}",
                valueColor = onSurfaceColor,
                labelColor = onSurfaceVariant
            )
            SummaryRow(
                label = "Fee:",
                value = currencyFormat.format(tier.feeAmount),
                valueColor = MaterialTheme.colorScheme.primary,
                labelColor = onSurfaceVariant
            )
            if (tier.discountPercent > 0) {
                SummaryRow(
                    label = "Discount:",
                    value = "${tier.discountPercent}% OFF",
                    valueColor = Color(0xFFE65100),
                    labelColor = onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SummaryRow(
    label: String,
    value: String,
    valueColor: Color,
    labelColor: Color
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = labelColor, style = MaterialTheme.typography.bodySmall)
        Text(value, fontWeight = FontWeight.Bold, color = valueColor, style = MaterialTheme.typography.bodyMedium)
    }
}

// ============================================================
// FEE TIER CARD
// ============================================================

@Composable
fun FeeTierCard(
    tier: FeeSetup,
    currencyFormat: NumberFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onEdit() },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            FeeTierCardHeader(tier, currencyFormat, onEdit, onDelete)
            Spacer(modifier = Modifier.height(8.dp))
            FeeTierCardBadges(tier, currencyFormat)
        }
    }
}

@Composable
private fun FeeTierCardHeader(
    tier: FeeSetup,
    currencyFormat: NumberFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                currencyFormat.format(tier.minAmount),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = onSurfaceColor
            )
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "to", tint = onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(
                currencyFormat.format(tier.maxAmount),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = onSurfaceColor
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = primaryColor, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun FeeTierCardBadges(tier: FeeSetup, currencyFormat: NumberFormat) {
    val hasDiscount = tier.discountPercent > 0
    val discountedFee = if (hasDiscount) tier.feeAmount - (tier.feeAmount * tier.discountPercent / 100.0) else tier.feeAmount
    val primaryColor = MaterialTheme.colorScheme.primary

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FeeTierBadge(
            text = "Fee: ${currencyFormat.format(tier.feeAmount)}",
            textColor = primaryColor,
            background = primaryColor.copy(alpha = 0.15f)
        )
        if (hasDiscount) {
            FeeTierBadge(
                text = "${tier.discountPercent}% OFF",
                textColor = Color(0xFFFF6F00),
                background = Color(0xFFFF6F00).copy(alpha = 0.15f)
            )
            FeeTierBadge(
                text = "Final: ${currencyFormat.format(discountedFee)}",
                textColor = Color(0xFF2E7D32),
                background = Color(0xFF2E7D32).copy(alpha = 0.15f)
            )
        }
    }
}

@Composable
private fun FeeTierBadge(text: String, textColor: Color, background: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = background) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            fontWeight = FontWeight.Medium
        )
    }
}

// ============================================================
// FEE TIER DIALOG
// ============================================================

@Composable
fun FeeTierDialog(
    title: String,
    form: FeeTierForm,
    onFormChange: (FeeTierForm) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean,
    errorMessage: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 650.dp),
        title = { FeeTierDialogHeader(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                FeeTierAmountFields(form, onFormChange)
                FeeTierDiscountSection(form, onFormChange)
                if (errorMessage != null) FeeTierErrorBanner(errorMessage)
            }
        },
        confirmButton = {
            FeeTierDialogConfirmButton(
                enabled = !isLoading && form.minAmount.isNotEmpty() && form.maxAmount.isNotEmpty() && form.feeAmount.isNotEmpty(),
                isLoading = isLoading,
                onConfirm = onConfirm
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            }
        }
    )
}

@Composable
private fun FeeTierDialogHeader(title: String) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = CircleShape, color = primaryColor.copy(alpha = 0.15f), modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = primaryColor, modifier = Modifier.size(28.dp))
            }
        }
        Column {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = onSurfaceColor)
            Text("Set the fee range and amount", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
        }
    }
}

@Composable
private fun FeeTierAmountFields(form: FeeTierForm, onFormChange: (FeeTierForm) -> Unit) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    OutlinedTextField(
        value = form.minAmount,
        onValueChange = { onFormChange(form.copy(minAmount = filterNonZeroPositiveAmount(it))) },
        label = { Text("Minimum Amount (₱)") },
        placeholder = { Text("e.g., 1.00") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = primaryColor,
            unfocusedBorderColor = outlineColor,
            focusedLabelColor = primaryColor
        ),
        leadingIcon = {
            Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
        }
    )

    OutlinedTextField(
        value = form.maxAmount,
        onValueChange = { onFormChange(form.copy(maxAmount = filterNonZeroPositiveAmount(it))) },
        label = { Text("Maximum Amount (₱)") },
        placeholder = { Text("e.g., 100.00") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = primaryColor,
            unfocusedBorderColor = outlineColor,
            focusedLabelColor = primaryColor
        ),
        leadingIcon = {
            Icon(Icons.AutoMirrored.Filled.TrendingDown, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
        }
    )

    OutlinedTextField(
        value = form.feeAmount,
        onValueChange = { onFormChange(form.copy(feeAmount = filterDecimalNumbers(it))) },
        label = { Text("Fee Amount (₱)") },
        placeholder = { Text("e.g., 5.00") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = primaryColor,
            unfocusedBorderColor = outlineColor,
            focusedLabelColor = primaryColor
        ),
        leadingIcon = {
            Icon(Icons.Default.AttachMoney, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
        }
    )
}

@Composable
private fun FeeTierDiscountSection(form: FeeTierForm, onFormChange: (FeeTierForm) -> Unit) {
    FeeTierDiscountToggle(form, onFormChange)
    if (!form.discountEnabled) return

    FeeTierDiscountInput(form, onFormChange)
    FeeTierDiscountPreview(form)
    FeeTierDiscountInfo()
}

@Composable
private fun FeeTierDiscountToggle(form: FeeTierForm, onFormChange: (FeeTierForm) -> Unit) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = if (form.discountEnabled) BorderStroke(2.dp, Color(0xFFFF6F00)) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Enable Discount",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (form.discountEnabled) Color(0xFFFF6F00) else onSurfaceVariant
                )
                Text(
                    if (form.discountEnabled) "Discount will be applied to the fee" else "No discount applied",
                    style = MaterialTheme.typography.bodySmall,
                    color = onSurfaceVariant
                )
            }
            Switch(
                checked = form.discountEnabled,
                onCheckedChange = { onFormChange(form.copy(discountEnabled = it)) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFFFF6F00),
                    checkedTrackColor = Color(0xFFFF6F00).copy(alpha = 0.5f)
                ),
                modifier = Modifier.size(48.dp)
            )
        }
    }
}

@Composable
private fun FeeTierDiscountInput(form: FeeTierForm, onFormChange: (FeeTierForm) -> Unit) {
    val outlineColor = MaterialTheme.colorScheme.outline

    OutlinedTextField(
        value = form.discountPercent,
        onValueChange = { onFormChange(form.copy(discountPercent = filterPercentageUpTo100(it))) },
        label = { Text("Discount (%)") },
        placeholder = { Text("e.g., 10 (0% to 100%)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color(0xFFFF6F00),
            unfocusedBorderColor = outlineColor,
            focusedLabelColor = Color(0xFFFF6F00)
        ),
        leadingIcon = {
            Icon(Icons.Default.Percent, contentDescription = null, tint = Color(0xFFFF6F00), modifier = Modifier.size(20.dp))
        }
    )
}

@Composable
private fun FeeTierDiscountPreview(form: FeeTierForm) {
    if (form.discountPercent.isEmpty() || form.feeAmount.isEmpty()) return

    val currentFee = form.feeAmount.toDoubleOrNull() ?: 0.0
    val discountValue = form.discountPercent.toDoubleOrNull() ?: 0.0
    if (discountValue <= 0 || discountValue > 100) return

    val finalFee = currentFee - (currentFee * discountValue / 100.0)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2E7D32).copy(alpha = 0.15f))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Discount Calculation Preview", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DiscountPreviewColumn("Original Fee", "₱${String.format(Locale.US, "%,.2f", currentFee)}", Color(0xFFC62828), Alignment.Start)
                DiscountPreviewColumn("Discount", "${String.format(Locale.US, "%.0f", discountValue)}%", Color(0xFFFF6F00), Alignment.CenterHorizontally)
                DiscountPreviewColumn("Final Fee", "₱${String.format(Locale.US, "%,.2f", finalFee)}", Color(0xFF2E7D32), Alignment.End)
            }
            Text(
                "You save: ₱${String.format(Locale.US, "%,.2f", currentFee - finalFee)}",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF2E7D32),
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun DiscountPreviewColumn(
    label: String,
    value: String,
    valueColor: Color,
    alignment: Alignment.Horizontal
) {
    Column(horizontalAlignment = alignment) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

@Composable
private fun FeeTierDiscountInfo() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
            Text(
                "Discount % reduces the fee (e.g., 10% discount on ₱100 fee = ₱90)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun FeeTierErrorBanner(errorMessage: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FeeTierDialogConfirmButton(enabled: Boolean, isLoading: Boolean, onConfirm: () -> Unit) {
    Button(
        onClick = onConfirm,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier.width(120.dp).height(48.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text("Save", fontWeight = FontWeight.Medium)
        }
    }
}

// ============================================================
// FEE SETUP SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeeSetupScreen(
    feeTiers: List<FeeSetup>,
    isLoading: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onAddClick: () -> Unit,
    onEditClick: (FeeSetup) -> Unit,
    onDeleteClick: (FeeSetup) -> Unit,
    onRefresh: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { FeeSetupTopBar(onBackClick, onRefresh) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddClick,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Fee Tier")
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when {
                isLoading -> FeeSetupLoadingState()
                feeTiers.isEmpty() -> FeeSetupEmptyState(onAddClick)
                else -> FeeSetupTierList(feeTiers, errorMessage, onEditClick, onDeleteClick)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeeSetupTopBar(onBackClick: () -> Unit, onRefresh: () -> Unit) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    TopAppBar(
        title = { Text("Service Fee Setup", fontWeight = FontWeight.Bold, color = onPrimaryColor) },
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

@Composable
private fun FeeSetupLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            Text("Loading fee tiers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FeeSetupEmptyState(onAddClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text(
                "No Fee Tiers Set",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "Add fee tiers to automatically calculate\nservice fees for transactions",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Button(
                onClick = onAddClick,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Add Your First Fee Tier")
            }
        }
    }
}

@Composable
private fun FeeSetupTierList(
    feeTiers: List<FeeSetup>,
    errorMessage: String?,
    onEditClick: (FeeSetup) -> Unit,
    onDeleteClick: (FeeSetup) -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        FeeSetupHeader(feeTiers.size)
        if (errorMessage != null) {
            FeeTierErrorBanner(errorMessage)
            Spacer(modifier = Modifier.height(8.dp))
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(feeTiers) { tier ->
                FeeTierCard(
                    tier = tier,
                    currencyFormat = currencyFormat,
                    onEdit = { onEditClick(tier) },
                    onDelete = { onDeleteClick(tier) }
                )
            }
            item { Spacer(modifier = Modifier.height(80.dp)) }
        }
    }
}

@Composable
private fun FeeSetupHeader(count: Int) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Text(
            "Your Fee Tiers",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            "$count tier${if (count > 1) "s" else ""} configured",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}