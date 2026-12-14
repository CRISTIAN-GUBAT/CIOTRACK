@file:Suppress("TooManyFunctions", "LargeClass", "LongFile")
package com.ciotrack.ui.fee

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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

data class FeeTierForm(
    val minAmount: String = "", val maxAmount: String = "",
    val feeAmount: String = "", val discountPercent: String = "",
    val discountEnabled: Boolean = false
)
data class FeeTierFormData(val minAmount: Double, val maxAmount: Double, val feeAmount: Double, val discountPercent: Double)
data class FeeTierDialogConfig(val title: String, val form: FeeTierForm, val isLoading: Boolean, val errorMessage: String?)
data class FeeSetupState(val feeTiers: List<FeeSetup>, val isLoading: Boolean, val errorMessage: String?)
data class FeeSetupCallbacks(
    val onBackClick: () -> Unit, val onAddClick: () -> Unit,
    val onEditClick: (FeeSetup) -> Unit, val onDeleteClick: (FeeSetup) -> Unit,
    val onRefresh: () -> Unit
)

private sealed class ValidationResult {
    data class Success(val data: FeeTierFormData) : ValidationResult()
    data class Failure(val message: String) : ValidationResult()
}

private object FeeFormValidator {
    fun validate(form: FeeTierForm, existingTiers: List<FeeSetup>, excludeTierId: String?, isAuthenticated: Boolean): ValidationResult {
        if (form.minAmount.isEmpty() || form.maxAmount.isEmpty() || form.feeAmount.isEmpty())
            return ValidationResult.Failure("Please fill all required fields")
        fun parse(v: String): Double? {
            val c = v.replace("₱", "").replace(" ", "").trim()
            val n = when {
                c.contains(",") && c.contains(".") -> c.replace(",", "")
                c.contains(",") && !c.contains(".") -> c.replace(",", ".")
                else -> c
            }
            return n.toDoubleOrNull()
        }
        val min = parse(form.minAmount); val max = parse(form.maxAmount); val fee = parse(form.feeAmount)
        val discount = if (form.discountEnabled) parse(form.discountPercent) ?: 0.0 else 0.0
        if (min == null || max == null || fee == null) return ValidationResult.Failure("Please enter valid numbers")
        if (min <= 0.0) return ValidationResult.Failure("Minimum amount must be greater than 0")
        if (max <= 0.0) return ValidationResult.Failure("Maximum amount must be greater than 0")
        if (min >= max) return ValidationResult.Failure("Minimum amount must be less than maximum amount")
        if (fee < 0) return ValidationResult.Failure("Fee amount cannot be negative")
        if (form.discountEnabled && (discount < 0 || discount > 100)) return ValidationResult.Failure("Discount must be between 0% and 100%")
        if (!isAuthenticated) return ValidationResult.Failure("Please login first")
        val overlaps = existingTiers.filter { excludeTierId == null || it.id != excludeTierId }.any { tier ->
            (min >= tier.minAmount && min <= tier.maxAmount) || (max >= tier.minAmount && max <= tier.maxAmount) ||
                    (min <= tier.minAmount && max >= tier.maxAmount)
        }
        if (overlaps) return ValidationResult.Failure("This range overlaps with an existing tier")
        return ValidationResult.Success(FeeTierFormData(min, max, fee, discount))
    }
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
    private var form by mutableStateOf(FeeTierForm())
    private var pendingEditTierId: String? = null
    private var pendingDeleteTierId: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("show_add_dialog", showAddDialog)
        outState.putBoolean("show_edit_dialog", showEditDialog)
        outState.putBoolean("show_delete_dialog", showDeleteDialog)
        outState.putString("min_amount", form.minAmount); outState.putString("max_amount", form.maxAmount)
        outState.putString("fee_amount", form.feeAmount); outState.putString("discount_percent", form.discountPercent)
        outState.putBoolean("discount_enabled", form.discountEnabled)
        outState.putString("editing_tier_id", editingTier?.id ?: "")
        outState.putString("deleting_tier_id", deletingTier?.id ?: "")
        outState.putString("error_message", errorMessage ?: "")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        savedInstanceState?.let { s ->
            showAddDialog = s.getBoolean("show_add_dialog", false)
            showEditDialog = s.getBoolean("show_edit_dialog", false)
            showDeleteDialog = s.getBoolean("show_delete_dialog", false)
            form = FeeTierForm(
                minAmount = s.getString("min_amount", "") ?: "", maxAmount = s.getString("max_amount", "") ?: "",
                feeAmount = s.getString("fee_amount", "") ?: "", discountPercent = s.getString("discount_percent", "") ?: "",
                discountEnabled = s.getBoolean("discount_enabled", false)
            )
            errorMessage = s.getString("error_message", "")?.takeIf { it.isNotEmpty() }
            s.getString("editing_tier_id", "")?.takeIf { it.isNotEmpty() }?.let { pendingEditTierId = it }
            s.getString("deleting_tier_id", "")?.takeIf { it.isNotEmpty() }?.let { pendingDeleteTierId = it }
        }
        startAuthAndLoad()
        setContent {
            CIOTRACKTheme {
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
                if (showAddDialog) FeeTierDialog(FeeTierDialogConfig("Add Fee Tier", form, isLoading || isSaving, errorMessage),
                    { form = it }, { if (!isSaving) submitFeeTier(false) }, { setDialogState(DialogKind.NONE, null) })
                if (showEditDialog && editingTier != null) FeeTierDialog(FeeTierDialogConfig("Edit Fee Tier", form, isLoading || isSaving, errorMessage),
                    { form = it }, { if (!isSaving) submitFeeTier(true) }, { setDialogState(DialogKind.NONE, null) })
                if (showDeleteDialog && deletingTier != null) DeleteConfirmationDialog(deletingTier!!,
                    { deletingTier?.let { deleteFeeTier(it) } }, { setDialogState(DialogKind.NONE, null) }, isLoading)
            }
        }
    }

    private enum class DialogKind { NONE, ADD, EDIT, DELETE }

    private fun setDialogState(kind: DialogKind, tier: FeeSetup?) {
        showAddDialog = kind == DialogKind.ADD; showEditDialog = kind == DialogKind.EDIT; showDeleteDialog = kind == DialogKind.DELETE
        editingTier = if (kind == DialogKind.EDIT) tier else null
        deletingTier = if (kind == DialogKind.DELETE) tier else null
        form = when (kind) {
            DialogKind.EDIT -> tier?.let { FeeTierForm(it.minAmount.toString(), it.maxAmount.toString(), it.feeAmount.toString(), it.discountPercent.toString(), it.discountPercent > 0) } ?: FeeTierForm()
            else -> FeeTierForm()
        }
        errorMessage = null; isSaving = false
    }

    private fun startAuthAndLoad() {
        lifecycleScope.launch {
            var user = repository.getCurrentUser(); var attempts = 0
            while (user == null && attempts < 5) { delay(300); user = repository.getCurrentUser(); attempts++ }
            if (user == null) {
                Toast.makeText(this@FeeSetupActivity, "Please login first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@FeeSetupActivity, LoginActivity::class.java)); finish()
            } else { isAuthenticated = true; loadFeeTiers() }
        }
    }

    private suspend fun loadFeeTiers() {
        isLoading = true; errorMessage = null
        val result = repository.getFeeTiers()
        if (result.isSuccess) {
            feeTiers = (result.getOrNull() ?: emptyList()).sortedBy { it.minAmount }
            resolvePendingEdit(); resolvePendingDelete()
        } else {
            errorMessage = "Error: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
            Toast.makeText(this, "Failed to load fee tiers: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }

    private fun resolvePendingEdit() {
        val id = pendingEditTierId ?: return; pendingEditTierId = null
        if (editingTier != null) return
        val found = feeTiers.find { it.id == id }
        if (found != null) editingTier = found else showEditDialog = false
    }

    private fun resolvePendingDelete() {
        val id = pendingDeleteTierId ?: return; pendingDeleteTierId = null
        if (deletingTier != null) return
        val found = feeTiers.find { it.id == id }
        if (found != null) deletingTier = found else showDeleteDialog = false
    }

    private fun submitFeeTier(isEdit: Boolean) {
        if (isSaving) return
        errorMessage = null
        val tier = if (isEdit) editingTier else null
        when (val v = FeeFormValidator.validate(form, feeTiers, tier?.id, isAuthenticated)) {
            is ValidationResult.Failure -> { errorMessage = v.message; Toast.makeText(this, v.message, Toast.LENGTH_SHORT).show() }
            is ValidationResult.Success -> {
                isSaving = true
                lifecycleScope.launch {
                    val r = if (isEdit && tier != null) repository.updateFeeTier(tier.id, v.data.minAmount, v.data.maxAmount, v.data.feeAmount, v.data.discountPercent)
                    else repository.saveFeeTier(v.data.minAmount, v.data.maxAmount, v.data.feeAmount, v.data.discountPercent)
                    if (r.isSuccess) {
                        Toast.makeText(this@FeeSetupActivity, if (isEdit) "Fee tier updated successfully!" else "Fee tier added successfully!", Toast.LENGTH_SHORT).show()
                        setDialogState(DialogKind.NONE, null); loadFeeTiers()
                    } else {
                        errorMessage = r.exceptionOrNull()?.message ?: "Unknown error"; isSaving = false
                        Toast.makeText(this@FeeSetupActivity, "Failed: ${r.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun deleteFeeTier(tier: FeeSetup) {
        showDeleteDialog = false
        if (!isAuthenticated) { Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show(); deletingTier = null; return }
        isLoading = true
        lifecycleScope.launch {
            try {
                val result = repository.deleteFeeTier(tier.id)
                if (result.isSuccess) { Toast.makeText(this@FeeSetupActivity, "Fee tier deleted successfully!", Toast.LENGTH_SHORT).show(); feeTiers = feeTiers.filter { it.id != tier.id }.sortedBy { it.minAmount } }
                else Toast.makeText(this@FeeSetupActivity, "Failed to delete: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            } finally { isLoading = false; deletingTier = null }
        }
    }

    override fun onResume() { super.onResume(); if (isAuthenticated) lifecycleScope.launch { loadFeeTiers() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeeSetupScreen(state: FeeSetupState, callbacks: FeeSetupCallbacks) {
    val pc = MaterialTheme.colorScheme.primary
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Service Fee Setup", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
                navigationIcon = { IconButton(onClick = callbacks.onBackClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary) } },
                actions = { IconButton(onClick = callbacks.onRefresh) { Icon(Icons.Default.Refresh, "Refresh", tint = MaterialTheme.colorScheme.onPrimary) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = pc)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = callbacks.onAddClick, containerColor = pc, contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp), elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp)) {
                Icon(Icons.Default.Add, "Add Fee Tier")
            }
        }
    ) { pv ->
        Box(Modifier.fillMaxSize().padding(pv).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = pc); Spacer(Modifier.height(16.dp))
                        Text("Loading fee tiers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                state.feeTiers.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
                        Text("No Fee Tiers Set", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Add fee tiers to automatically calculate\nservice fees for transactions", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        Button(onClick = callbacks.onAddClick, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add Your First Fee Tier")
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text("Your Fee Tiers", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${state.feeTiers.size} tier${if (state.feeTiers.size > 1) "s" else ""} configured",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 16.dp))
                    if (state.errorMessage != null) {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
                                Text(state.errorMessage, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
                        items(state.feeTiers) { tier -> FeeTierCard(tier, cf, onEdit = { callbacks.onEditClick(tier) }, onDelete = { callbacks.onDeleteClick(tier) }) }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }
    }
}