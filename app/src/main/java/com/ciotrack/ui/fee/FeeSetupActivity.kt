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
import androidx.compose.ui.draw.clip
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
//  HELPER: Filter numbers only (with decimal point support)
// ============================================================

/**
 * Filter input para numbers at decimal point lang ang pwedeng i-type.
 * - Allows: 0-9 at `.`
 * - Only one decimal point
 * - Max 2 decimal places (para sa currency)
 * - Maximum 10 digits before decimal
 */
private fun filterNumericInput(
    input: String,
    allowDecimal: Boolean = true,
    maxDecimals: Int = 2
): String {
    if (input.isEmpty()) return ""

    // Remove all characters except digits and decimal point
    val filtered = input.filter { it.isDigit() || (allowDecimal && it == '.') }

    // Only allow one decimal point
    val firstDotIndex = filtered.indexOf('.')
    if (firstDotIndex != -1) {
        val beforeDot = filtered.substring(0, firstDotIndex)
        val afterDot = filtered.substring(firstDotIndex + 1).filter { it.isDigit() }

        // Limit decimal places
        val limitedAfterDot = if (afterDot.length > maxDecimals) {
            afterDot.substring(0, maxDecimals)
        } else {
            afterDot
        }

        // Limit digits before decimal (max 10)
        val limitedBeforeDot = if (beforeDot.length > 10) {
            beforeDot.substring(0, 10)
        } else {
            beforeDot
        }

        return "$limitedBeforeDot.$limitedAfterDot"
    }

    // No decimal point — limit to 10 digits
    return if (filtered.length > 10) filtered.substring(0, 10) else filtered
}

/**
 * Filter for percentage (0-100, integers only)
 */
private fun filterPercentInput(input: String): String {
    if (input.isEmpty()) return ""

    val filtered = input.filter { it.isDigit() }

    // Limit to 3 digits (max 100)
    val limited = if (filtered.length > 3) filtered.substring(0, 3) else filtered

    // Ensure value is not greater than 100
    val value = limited.toIntOrNull()
    return if (value != null && value > 100) "100" else limited
}

/**
 * Filter for min/max amount fields.
 * - Applies the normal numeric filter
 * - Blocks a bare "0" (so min/max can never be 0)
 * - Blocks "0." and "0.0" style leading-zero values too
 * - Allows values like "0.5"? -> NO, blocked (we require > 0)
 * - Empty string is allowed (so user can clear the field)
 *
 * NOTE: Fee amount should still use filterNumericInput so 0 fee is allowed.
 */
private fun filterPositiveAmountInput(input: String): String {
    if (input.isEmpty()) return ""

    val filtered = filterNumericInput(input)
    if (filtered.isEmpty()) return ""

    // Determine the integer part
    val intPart = filtered.substringBefore('.')

    // Block if integer part is exactly "0" (covers "0", "0.", "0.0", "0.00")
    if (intPart == "0") {
        return ""
    }

    return filtered
}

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

    private var minAmount by mutableStateOf("")
    private var maxAmount by mutableStateOf("")
    private var feeAmount by mutableStateOf("")
    private var discountPercent by mutableStateOf("")
    private var discountEnabled by mutableStateOf(false)

    private var pendingEditTierId: String? = null
    private var pendingDeleteTierId: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putBoolean("show_add_dialog", showAddDialog)
        outState.putBoolean("show_edit_dialog", showEditDialog)
        outState.putBoolean("show_delete_dialog", showDeleteDialog)
        outState.putString("min_amount", minAmount)
        outState.putString("max_amount", maxAmount)
        outState.putString("fee_amount", feeAmount)
        outState.putString("discount_percent", discountPercent)
        outState.putBoolean("discount_enabled", discountEnabled)
        outState.putString("editing_tier_id", editingTier?.id ?: "")
        outState.putString("deleting_tier_id", deletingTier?.id ?: "")
        outState.putString("error_message", errorMessage ?: "")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        savedInstanceState?.let { state ->
            showAddDialog = state.getBoolean("show_add_dialog", false)
            showEditDialog = state.getBoolean("show_edit_dialog", false)
            showDeleteDialog = state.getBoolean("show_delete_dialog", false)
            minAmount = state.getString("min_amount", "") ?: ""
            maxAmount = state.getString("max_amount", "") ?: ""
            feeAmount = state.getString("fee_amount", "") ?: ""
            discountPercent = state.getString("discount_percent", "") ?: ""
            discountEnabled = state.getBoolean("discount_enabled", false)
            errorMessage = state.getString("error_message", "")?.takeIf { it.isNotEmpty() }

            val editId = state.getString("editing_tier_id", "")
            if (!editId.isNullOrEmpty()) {
                pendingEditTierId = editId
            }

            val deleteId = state.getString("deleting_tier_id", "")
            if (!deleteId.isNullOrEmpty()) {
                pendingDeleteTierId = deleteId
            }
        }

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
                Toast.makeText(
                    this@FeeSetupActivity,
                    "Please login first",
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(Intent(this@FeeSetupActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                FeeSetupScreen(
                    feeTiers = feeTiers,
                    isLoading = isLoading,
                    errorMessage = errorMessage,
                    onBackClick = { finish() },
                    onAddClick = {
                        minAmount = ""
                        maxAmount = ""
                        feeAmount = ""
                        discountPercent = ""
                        discountEnabled = false
                        errorMessage = null
                        isSaving = false
                        showAddDialog = true
                    },
                    onEditClick = { tier ->
                        editingTier = tier
                        minAmount = tier.minAmount.toString()
                        maxAmount = tier.maxAmount.toString()
                        feeAmount = tier.feeAmount.toString()
                        discountPercent = tier.discountPercent.toString()
                        discountEnabled = tier.discountPercent > 0
                        errorMessage = null
                        isSaving = false
                        showEditDialog = true
                    },
                    onDeleteClick = { tier ->
                        deletingTier = tier
                        showDeleteDialog = true
                    },
                    onRefresh = {
                        lifecycleScope.launch {
                            if (isAuthenticated) {
                                loadFeeTiers()
                            }
                        }
                    }
                )

                if (showAddDialog) {
                    FeeTierDialog(
                        title = "Add Fee Tier",
                        minAmount = minAmount,
                        //  POSITIVE-ONLY FILTER (blocks 0)
                        onMinAmountChange = { minAmount = filterPositiveAmountInput(it) },
                        maxAmount = maxAmount,
                        //  POSITIVE-ONLY FILTER (blocks 0)
                        onMaxAmountChange = { maxAmount = filterPositiveAmountInput(it) },
                        feeAmount = feeAmount,
                        //  Fee amount still allows 0 (free service)
                        onFeeAmountChange = { feeAmount = filterNumericInput(it) },
                        discountPercent = discountPercent,
                        //  PERCENT FILTER (0-100, integers only)
                        onDiscountPercentChange = { discountPercent = filterPercentInput(it) },
                        discountEnabled = discountEnabled,
                        onDiscountToggle = { discountEnabled = it },
                        onConfirm = {
                            if (!isSaving) {
                                addFeeTier()
                            }
                        },
                        onDismiss = {
                            showAddDialog = false
                            minAmount = ""
                            maxAmount = ""
                            feeAmount = ""
                            discountPercent = ""
                            discountEnabled = false
                            errorMessage = null
                            isSaving = false
                        },
                        isLoading = isLoading || isSaving,
                        errorMessage = errorMessage
                    )
                }

                if (showEditDialog && editingTier != null) {
                    FeeTierDialog(
                        title = "Edit Fee Tier",
                        minAmount = minAmount,
                        onMinAmountChange = { minAmount = filterPositiveAmountInput(it) },
                        maxAmount = maxAmount,
                        onMaxAmountChange = { maxAmount = filterPositiveAmountInput(it) },
                        feeAmount = feeAmount,
                        onFeeAmountChange = { feeAmount = filterNumericInput(it) },
                        discountPercent = discountPercent,
                        onDiscountPercentChange = { discountPercent = filterPercentInput(it) },
                        discountEnabled = discountEnabled,
                        onDiscountToggle = { discountEnabled = it },
                        onConfirm = {
                            if (!isSaving) {
                                updateFeeTier()
                            }
                        },
                        onDismiss = {
                            showEditDialog = false
                            editingTier = null
                            minAmount = ""
                            maxAmount = ""
                            feeAmount = ""
                            discountPercent = ""
                            discountEnabled = false
                            errorMessage = null
                            isSaving = false
                        },
                        isLoading = isLoading || isSaving,
                        errorMessage = errorMessage
                    )
                }

                if (showDeleteDialog && deletingTier != null) {
                    DeleteConfirmationDialog(
                        tier = deletingTier!!,
                        onConfirm = {
                            deleteFeeTier(deletingTier!!)
                        },
                        onDismiss = {
                            showDeleteDialog = false
                            deletingTier = null
                        },
                        isDeleting = isLoading
                    )
                }
            }
        }
    }

    private suspend fun loadFeeTiers() {
        isLoading = true
        errorMessage = null
        try {
            Log.d("FeeSetupActivity", "Loading fee tiers...")
            val result = repository.getFeeTiers()
            if (result.isSuccess) {
                val tiers = result.getOrNull() ?: emptyList()
                feeTiers = tiers.sortedBy { it.minAmount }
                Log.d("FeeSetupActivity", "Loaded ${feeTiers.size} fee tiers")

                if (pendingEditTierId != null && editingTier == null) {
                    val matched = feeTiers.find { it.id == pendingEditTierId }
                    if (matched != null) {
                        editingTier = matched
                    } else {
                        showEditDialog = false
                    }
                    pendingEditTierId = null
                }

                if (pendingDeleteTierId != null && deletingTier == null) {
                    val matched = feeTiers.find { it.id == pendingDeleteTierId }
                    if (matched != null) {
                        deletingTier = matched
                    } else {
                        showDeleteDialog = false
                    }
                    pendingDeleteTierId = null
                }

            } else {
                val error = result.exceptionOrNull()
                Log.e("FeeSetupActivity", "Failed to load fee tiers: ${error?.message}")
                errorMessage = "Error: ${error?.message ?: "Unknown error"}"
                Toast.makeText(
                    this,
                    "Failed to load fee tiers: ${error?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: Exception) {
            Log.e("FeeSetupActivity", "Error loading fee tiers: ${e.message}", e)
            errorMessage = "Error: ${e.message}"
            Toast.makeText(
                this,
                "Error loading fee tiers: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
        isLoading = false
    }

    private fun addFeeTier() {
        if (isSaving) return
        errorMessage = null

        if (minAmount.isEmpty() || maxAmount.isEmpty() || feeAmount.isEmpty()) {
            errorMessage = "Please fill all required fields"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        val min = parseDoubleSafe(minAmount)
        val max = parseDoubleSafe(maxAmount)
        val fee = parseDoubleSafe(feeAmount)
        val discount = if (discountEnabled) parseDoubleSafe(discountPercent) ?: 0.0 else 0.0

        if (min == null || max == null || fee == null) {
            errorMessage = "Please enter valid numbers"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        // ✅ BLOCK 0 FOR MIN / MAX
        if (min <= 0.0) {
            errorMessage = "Minimum amount must be greater than 0"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        if (max <= 0.0) {
            errorMessage = "Maximum amount must be greater than 0"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        if (min >= max) {
            errorMessage = "Minimum amount must be less than maximum amount"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        if (fee < 0) {
            errorMessage = "Fee amount cannot be negative"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        if (discountEnabled && (discount < 0 || discount > 100)) {
            errorMessage = "Discount must be between 0% and 100%"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        if (!isAuthenticated) {
            errorMessage = "Please login first"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        val overlapping = feeTiers.any { tier ->
            (min >= tier.minAmount && min <= tier.maxAmount) ||
                    (max >= tier.minAmount && max <= tier.maxAmount) ||
                    (min <= tier.minAmount && max >= tier.maxAmount)
        }

        if (overlapping) {
            errorMessage = "This range overlaps with an existing tier"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            return
        }

        isSaving = true

        lifecycleScope.launch {
            try {
                val result = repository.saveFeeTier(min, max, fee, discount)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Fee tier added successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    showAddDialog = false
                    minAmount = ""
                    maxAmount = ""
                    feeAmount = ""
                    discountPercent = ""
                    discountEnabled = false
                    errorMessage = null
                    isSaving = false
                    loadFeeTiers()
                } else {
                    val error = result.exceptionOrNull()
                    val errorMsg = error?.message ?: "Unknown error"
                    errorMessage = errorMsg
                    isSaving = false
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Failed: $errorMsg",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("FeeSetupActivity", "Exception adding fee tier: ${e.message}", e)
                errorMessage = e.message ?: "Unknown error"
                isSaving = false
                Toast.makeText(
                    this@FeeSetupActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun updateFeeTier() {
        if (isSaving) return

        if (minAmount.isEmpty() || maxAmount.isEmpty() || feeAmount.isEmpty()) {
            Toast.makeText(this, "Please fill all fields", Toast.LENGTH_SHORT).show()
            return
        }

        val min = parseDoubleSafe(minAmount)
        val max = parseDoubleSafe(maxAmount)
        val fee = parseDoubleSafe(feeAmount)
        val discount = if (discountEnabled) parseDoubleSafe(discountPercent) ?: 0.0 else 0.0

        if (min == null || max == null || fee == null) {
            Toast.makeText(this, "Please enter valid numbers", Toast.LENGTH_SHORT).show()
            return
        }

        // ✅ BLOCK 0 FOR MIN / MAX
        if (min <= 0.0) {
            Toast.makeText(this, "Minimum amount must be greater than 0", Toast.LENGTH_SHORT).show()
            return
        }

        if (max <= 0.0) {
            Toast.makeText(this, "Maximum amount must be greater than 0", Toast.LENGTH_SHORT).show()
            return
        }

        if (min >= max) {
            Toast.makeText(this, "Minimum amount must be less than maximum amount", Toast.LENGTH_SHORT).show()
            return
        }

        if (discountEnabled && (discount < 0 || discount > 100)) {
            Toast.makeText(this, "Discount must be between 0% and 100%", Toast.LENGTH_SHORT).show()
            return
        }

        val tier = editingTier ?: return

        if (!isAuthenticated) {
            Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
            return
        }

        val overlapping = feeTiers.any { existingTier ->
            existingTier.id != tier.id &&
                    ((min >= existingTier.minAmount && min <= existingTier.maxAmount) ||
                            (max >= existingTier.minAmount && max <= existingTier.maxAmount) ||
                            (min <= existingTier.minAmount && max >= existingTier.maxAmount))
        }

        if (overlapping) {
            Toast.makeText(this, "This range overlaps with an existing tier", Toast.LENGTH_SHORT).show()
            return
        }

        isSaving = true

        lifecycleScope.launch {
            try {
                val result = repository.updateFeeTier(tier.id, min, max, fee, discount)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Fee tier updated successfully!",
                        Toast.LENGTH_SHORT
                    ).show()

                    val updatedTier = tier.copy(
                        minAmount = min,
                        maxAmount = max,
                        feeAmount = fee,
                        discountPercent = discount
                    )
                    val updatedList = feeTiers.map {
                        if (it.id == tier.id) updatedTier else it
                    }
                    feeTiers = updatedList.sortedBy { it.minAmount }

                    showEditDialog = false
                    editingTier = null
                    minAmount = ""
                    maxAmount = ""
                    feeAmount = ""
                    discountPercent = ""
                    discountEnabled = false
                    errorMessage = null
                    isSaving = false
                } else {
                    val error = result.exceptionOrNull()
                    isSaving = false
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Failed to update: ${error?.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("FeeSetupActivity", "Exception updating fee tier: ${e.message}", e)
                isSaving = false
                Toast.makeText(
                    this@FeeSetupActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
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
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Fee tier deleted successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    feeTiers = feeTiers.filter { it.id != tier.id }.sortedBy { it.minAmount }
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@FeeSetupActivity,
                        "Failed to delete: ${error?.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("FeeSetupActivity", "Exception deleting fee tier: ${e.message}", e)
                Toast.makeText(
                    this@FeeSetupActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                isLoading = false
                deletingTier = null
            }
        }
    }

    private fun parseDoubleSafe(value: String): Double? {
        return try {
            val cleaned = value.replace("₱", "").replace(" ", "").trim()
            val normalized = when {
                cleaned.contains(",") && cleaned.contains(".") -> cleaned.replace(",", "")
                cleaned.contains(",") && !cleaned.contains(".") -> cleaned.replace(",", ".")
                else -> cleaned
            }
            normalized.toDoubleOrNull()
        } catch (e: Exception) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAuthenticated) {
            lifecycleScope.launch {
                loadFeeTiers()
            }
        }
    }
}

// ============================================================
// DELETE CONFIRMATION DIALOG — DARK MODE
// ============================================================
@Composable
fun DeleteConfirmationDialog(
    tier: FeeSetup,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDeleting: Boolean
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(24.dp),
        title = {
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
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Are you sure you want to delete this fee tier?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = onSurfaceColor
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Range:",
                                color = onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "${currencyFormat.format(tier.minAmount)} - ${currencyFormat.format(tier.maxAmount)}",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium,
                                color = onSurfaceColor
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Fee:",
                                color = onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                currencyFormat.format(tier.feeAmount),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (tier.discountPercent > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Discount:",
                                    color = onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "${tier.discountPercent}% OFF",
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE65100),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }

                Text(
                    "This will permanently remove this fee tier from the system.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isDeleting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier
                    .width(120.dp)
                    .height(48.dp)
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
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text(
                    "Cancel",
                    color = onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    )
}

// ============================================================
// FEE TIER CARD — DARK MODE
// ============================================================
@Composable
fun FeeTierCard(
    tier: FeeSetup,
    currencyFormat: NumberFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val hasDiscount = tier.discountPercent > 0
    val discountedFee = if (hasDiscount) {
        tier.feeAmount - (tier.feeAmount * tier.discountPercent / 100.0)
    } else {
        tier.feeAmount
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        currencyFormat.format(tier.minAmount),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "to",
                        tint = onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        currencyFormat.format(tier.maxAmount),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Edit",
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = primaryColor.copy(alpha = 0.15f)
                ) {
                    Text(
                        "Fee: ${currencyFormat.format(tier.feeAmount)}",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = primaryColor,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (hasDiscount) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFFF6F00).copy(alpha = 0.15f)
                    ) {
                        Text(
                            "${tier.discountPercent}% OFF",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF6F00),
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF2E7D32).copy(alpha = 0.15f)
                    ) {
                        Text(
                            "Final: ${currencyFormat.format(discountedFee)}",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF2E7D32),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

// ============================================================
// FEE TIER DIALOG — DARK MODE + BORDER FIX + NUMERIC INPUT
// ============================================================
@Composable
fun FeeTierDialog(
    title: String,
    minAmount: String,
    onMinAmountChange: (String) -> Unit,
    maxAmount: String,
    onMaxAmountChange: (String) -> Unit,
    feeAmount: String,
    onFeeAmountChange: (String) -> Unit,
    discountPercent: String,
    onDiscountPercentChange: (String) -> Unit,
    discountEnabled: Boolean,
    onDiscountToggle: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean,
    errorMessage: String? = null
) {
    val currentFee = feeAmount.toDoubleOrNull() ?: 0.0
    val discount = discountPercent.toDoubleOrNull() ?: 0.0
    val finalFee = if (discountEnabled && discount > 0 && discount <= 100) {
        currentFee - (currentFee * discount / 100.0)
    } else {
        currentFee
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 650.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        "Set the fee range and amount",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                //  Minimum Amount — numeric keyboard + filtered (0 blocked)
                OutlinedTextField(
                    value = minAmount,
                    onValueChange = onMinAmountChange,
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
                        Icon(
                            Icons.AutoMirrored.Filled.TrendingUp,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                //  Maximum Amount — numeric keyboard + filtered (0 blocked)
                OutlinedTextField(
                    value = maxAmount,
                    onValueChange = onMaxAmountChange,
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
                        Icon(
                            Icons.AutoMirrored.Filled.TrendingDown,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                //  Fee Amount — numeric keyboard + filtered (0 allowed)
                OutlinedTextField(
                    value = feeAmount,
                    onValueChange = onFeeAmountChange,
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
                        Icon(
                            Icons.Default.AttachMoney,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                //  Discount toggle card — solid orange border when ON
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = surfaceVariantColor
                    ),
                    border = if (discountEnabled) {
                        BorderStroke(2.dp, Color(0xFFFF6F00))
                    } else null,
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                "Enable Discount",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (discountEnabled) Color(0xFFFF6F00) else onSurfaceVariant
                            )
                            Text(
                                if (discountEnabled) "Discount will be applied to the fee" else "No discount applied",
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = discountEnabled,
                            onCheckedChange = onDiscountToggle,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFFFF6F00),
                                checkedTrackColor = Color(0xFFFF6F00).copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }

                if (discountEnabled) {
                    //  Discount % — numeric keyboard + filtered (0-100, integers only)
                    OutlinedTextField(
                        value = discountPercent,
                        onValueChange = onDiscountPercentChange,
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
                            Icon(
                                Icons.Default.Percent,
                                contentDescription = null,
                                tint = Color(0xFFFF6F00),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )

                    if (discountPercent.isNotEmpty() && feeAmount.isNotEmpty()) {
                        val discountValue = discountPercent.toDoubleOrNull() ?: 0.0
                        if (discountValue > 0 && discountValue <= 100) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = Color(0xFF2E7D32).copy(alpha = 0.15f)
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "Discount Calculation Preview",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2E7D32)
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                "Original Fee",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = onSurfaceVariant
                                            )
                                            Text(
                                                "₱${String.format(Locale.US, "%,.2f", currentFee)}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFC62828)
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                "Discount",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = onSurfaceVariant
                                            )
                                            Text(
                                                "${String.format(Locale.US, "%.0f", discountValue)}%",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFFF6F00)
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                "Final Fee",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = onSurfaceVariant
                                            )
                                            Text(
                                                "₱${String.format(Locale.US, "%,.2f", finalFee)}",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2E7D32)
                                            )
                                        }
                                    }

                                    if (discountValue > 0) {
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
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Discount % reduces the fee (e.g., 10% discount on ₱100 fee = ₱90)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && minAmount.isNotEmpty() && maxAmount.isNotEmpty() && feeAmount.isNotEmpty(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .width(120.dp)
                    .height(48.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Save", fontWeight = FontWeight.Medium)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text(
                    "Cancel",
                    color = onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    )
}

// ============================================================
// FEE SETUP SCREEN — DARK MODE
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
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Service Fee Setup",
                        fontWeight = FontWeight.Bold,
                        color = onPrimaryColor
                    )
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
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddClick,
                containerColor = primaryColor,
                contentColor = onPrimaryColor,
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
                .background(backgroundColor)
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = primaryColor)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Loading fee tiers...", color = onSurfaceVariant)
                    }
                }
            } else if (feeTiers.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Text(
                            "No Fee Tiers Set",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )

                        Text(
                            "Add fee tiers to automatically calculate\nservice fees for transactions",
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        Button(
                            onClick = onAddClick,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            ),
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Your First Fee Tier")
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                "Your Fee Tiers",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                            Text(
                                "${feeTiers.size} tier${if (feeTiers.size > 1) "s" else ""} configured",
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                        }
                    }

                    if (errorMessage != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Error,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    errorMessage,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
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
                        item {
                            Spacer(modifier = Modifier.height(80.dp))
                        }
                    }
                }
            }
        }
    }
}