package com.ciotrack.ui.account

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
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.EWalletAccount
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.history.AccountTransactionHistoryActivity
import com.ciotrack.ui.history.TransactionHistoryActivity
import com.ciotrack.ui.profile.ProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

// ============================================================
// BUNDLED STATE + CALLBACKS
// ============================================================

data class AccountManagementCallbacks(
    val onBackClick: () -> Unit,
    val onAddClick: () -> Unit,
    val onEditClick: (EWalletAccount) -> Unit,
    val onDeleteClick: (EWalletAccount) -> Unit,
    val onRefresh: () -> Unit,
    val onTabSelected: (Int) -> Unit,
    val onAccountClick: (EWalletAccount) -> Unit
)

data class AccountManagementState(
    val accounts: List<EWalletAccount>,
    val isLoading: Boolean,
    val errorMessage: String?,
    val selectedTab: Int
)

data class AccountDialogForm(
    val name: String = "",
    val accountNumber: String = "",
    val walletType: String = "GCash"
)

data class AccountDialogCallbacks(
    val onNameChange: (String) -> Unit,
    val onAccountNumberChange: (String) -> Unit,
    val onWalletTypeChange: (String) -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

class AccountManagementActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var accounts by mutableStateOf<List<EWalletAccount>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var errorMessage by mutableStateOf<String?>(null)
    private var showAddDialog by mutableStateOf(false)
    private var showEditDialog by mutableStateOf(false)
    private var showDeleteDialog by mutableStateOf(false)
    private var accountToEdit by mutableStateOf<EWalletAccount?>(null)
    private var accountToDelete by mutableStateOf<EWalletAccount?>(null)
    private var formState by mutableStateOf(AccountDialogForm())
    private var isAuthenticated by mutableStateOf(false)
    private var selectedTab by mutableStateOf(3)

    private val walletTypes = listOf("GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        loadInitialUser()
        setContent { CIOTRACKTheme { AccountManagementRootContent() } }
    }

    // ✅ FIX: merged awaitCurrentUser + loadInitialUser into one function
    private fun loadInitialUser() {
        lifecycleScope.launch {
            var user: User? = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300); user = repository.getCurrentUser(); attempts++
            }
            if (user != null) {
                isAuthenticated = true
                loadAccounts()
            } else {
                isAuthenticated = false
                Toast.makeText(this@AccountManagementActivity, "Session expired. Please login again.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@AccountManagementActivity, LoginActivity::class.java))
                finish()
            }
        }
    }

    @Composable
    private fun AccountManagementRootContent() {
        AccountManagementScreen(
            state = AccountManagementState(accounts, isLoading, errorMessage, selectedTab),
            callbacks = buildCallbacks()
        )
        AccountManagementDialogs()
    }

    private fun buildCallbacks() = AccountManagementCallbacks(
        onBackClick = { finish() },
        onAddClick = { setDialogState(DialogKind.ADD, null) },
        onEditClick = { account -> setDialogState(DialogKind.EDIT, account) },
        onDeleteClick = { account -> setDialogState(DialogKind.DELETE, account) },
        onRefresh = { lifecycleScope.launch { if (isAuthenticated) loadAccounts() } },
        onTabSelected = { tab -> handleTabSelection(tab) },
        onAccountClick = { account -> navigateToAccountHistory(account) }
    )

    private enum class DialogKind { NONE, ADD, EDIT, DELETE }

    // ✅ FIX: merged openAddDialog + openEditDialog + openDeleteDialog into 1 function
    private fun setDialogState(kind: DialogKind, account: EWalletAccount?) {
        showAddDialog = kind == DialogKind.ADD
        showEditDialog = kind == DialogKind.EDIT
        showDeleteDialog = kind == DialogKind.DELETE
        accountToEdit = if (kind == DialogKind.EDIT) account else null
        accountToDelete = if (kind == DialogKind.DELETE) account else null
        formState = when (kind) {
            DialogKind.EDIT -> account?.let {
                AccountDialogForm(it.name, it.accountNumber, it.walletType)
            } ?: AccountDialogForm()
            DialogKind.ADD -> AccountDialogForm()
            else -> AccountDialogForm()
        }
    }

    private fun handleTabSelection(tab: Int) {
        if (tab == selectedTab) return
        selectedTab = tab
        when (tab) {
            0 -> navigateTo(DashboardActivity::class.java)
            1 -> navigateTo(CaptureActivity::class.java)
            2 -> navigateTo(TransactionHistoryActivity::class.java)
            4 -> navigateTo(ProfileActivity::class.java)
        }
    }

    private fun navigateTo(activityClass: Class<*>) {
        val intent = Intent(this, activityClass)
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun navigateToAccountHistory(account: EWalletAccount) {
        startActivity(Intent(this, AccountTransactionHistoryActivity::class.java).apply {
            putExtra("account_id", account.id)
            putExtra("account_number", account.accountNumber)
            putExtra("wallet_type", account.walletType)
        })
    }

    @Composable
    private fun AccountManagementDialogs() {
        if (showAddDialog) {
            AccountDialog(
                title = "Add E-Wallet Account",
                form = formState,
                walletTypes = walletTypes,
                callbacks = AccountDialogCallbacks(
                    onNameChange = { formState = formState.copy(name = it) },
                    onAccountNumberChange = { formState = formState.copy(accountNumber = it) },
                    onWalletTypeChange = { formState = formState.copy(walletType = it) },
                    onConfirm = { saveAccount(null, formState, isEdit = false) },
                    onDismiss = { setDialogState(DialogKind.NONE, null) }
                ),
                isLoading = isLoading
            )
        }
        if (showEditDialog && accountToEdit != null) {
            AccountDialog(
                title = "Edit E-Wallet Account",
                form = formState,
                walletTypes = walletTypes,
                callbacks = AccountDialogCallbacks(
                    onNameChange = { formState = formState.copy(name = it) },
                    onAccountNumberChange = { formState = formState.copy(accountNumber = it) },
                    onWalletTypeChange = { formState = formState.copy(walletType = it) },
                    onConfirm = { saveAccount(accountToEdit, formState, isEdit = true) },
                    onDismiss = { setDialogState(DialogKind.NONE, null) }
                ),
                isLoading = isLoading
            )
        }
        if (showDeleteDialog && accountToDelete != null) {
            // ✅ FIX: DeleteAccountDialog inlined here
            AlertDialog(
                onDismissRequest = { setDialogState(DialogKind.NONE, null) },
                title = { Text("Delete Account?") },
                text = { Text("Are you sure you want to delete this account? This action cannot be undone.") },
                confirmButton = {
                    TextButton(
                        onClick = { accountToDelete?.let { deleteAccount(it) } },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.Red)
                    ) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { setDialogState(DialogKind.NONE, null) }) { Text("Cancel") }
                }
            )
        }
    }

    // ✅ FIX: catch specific exceptions instead of RuntimeException
    private suspend fun loadAccounts() {
        isLoading = true
        errorMessage = null
        try {
            val result = repository.getEWalletAccounts()
            if (result.isSuccess) {
                accounts = result.getOrNull() ?: emptyList()
            } else {
                errorMessage = "Failed to load accounts: ${result.exceptionOrNull()?.message}"
                Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            }
        } catch (e: IOException) {
            Log.e("AccountManagement", "Error loading accounts: ${e.message}", e)
            errorMessage = "Error: ${e.message}"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }

    // ✅ FIX: merged addAccount + updateAccount into 1 function
    private fun saveAccount(account: EWalletAccount?, form: AccountDialogForm, isEdit: Boolean) {
        if (form.name.isEmpty() || form.accountNumber.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            isLoading = true
            try {
                val result = if (isEdit && account != null) {
                    repository.updateEWalletAccount(account.id, form.name, form.accountNumber, form.walletType)
                } else {
                    repository.addEWalletAccount(form.name, form.accountNumber, form.walletType)
                }
                if (result.isSuccess) {
                    val msg = if (isEdit) "Account updated successfully!" else "Account added successfully!"
                    Toast.makeText(this@AccountManagementActivity, msg, Toast.LENGTH_SHORT).show()
                    setDialogState(DialogKind.NONE, null)
                    loadAccounts()
                } else {
                    val action = if (isEdit) "update" else "add"
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Failed to $action account: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: IOException) {
                Log.e("AccountManagement", "Save account error: ${e.message}", e)
                Toast.makeText(this@AccountManagementActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
            isLoading = false
        }
    }

    private fun deleteAccount(account: EWalletAccount) {
        setDialogState(DialogKind.NONE, null)
        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.deleteEWalletAccount(account.id)
                if (result.isSuccess) {
                    Toast.makeText(this@AccountManagementActivity, "Account deleted successfully!", Toast.LENGTH_SHORT).show()
                    loadAccounts()
                } else {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Failed to delete account: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: IOException) {
                Log.e("AccountManagement", "Delete account error: ${e.message}", e)
                Toast.makeText(this@AccountManagementActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            }
            isLoading = false
        }
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 3
        if (isAuthenticated) lifecycleScope.launch { loadAccounts() }
    }
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountManagementScreen(state: AccountManagementState, callbacks: AccountManagementCallbacks) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("E-Wallet Accounts", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
        },
        bottomBar = { AccountManagementBottomNav(state.selectedTab, callbacks.onTabSelected) },
        floatingActionButton = {
            // ✅ FIX: AddAccountFab inlined
            FloatingActionButton(
                onClick = callbacks.onAddClick,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp)
            ) { Icon(Icons.Default.Add, "Add Account") }
        }
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> AccountListState("loading", null, callbacks.onRefresh, callbacks.onAddClick)
                state.errorMessage != null -> AccountListState("error", state.errorMessage, callbacks.onRefresh, callbacks.onAddClick)
                state.accounts.isEmpty() -> AccountListState("empty", null, callbacks.onRefresh, callbacks.onAddClick)
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.accounts) { account ->
                        AccountCard(
                            account = account,
                            onEdit = { callbacks.onEditClick(account) },
                            onDelete = { callbacks.onDeleteClick(account) },
                            onClick = { callbacks.onAccountClick(account) }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }
}

@Composable
private fun AccountManagementBottomNav(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(icon = { Icon(Icons.Default.Home, "Dashboard") },
            label = { Text("Dashboard") }, selected = selectedTab == 0, onClick = { onTabSelected(0) })
        NavigationBarItem(icon = { Icon(Icons.Default.Add, "Capture") },
            label = { Text("Capture") }, selected = selectedTab == 1, onClick = { onTabSelected(1) })
        NavigationBarItem(icon = { Icon(Icons.AutoMirrored.Filled.List, "History") },
            label = { Text("History") }, selected = selectedTab == 2, onClick = { onTabSelected(2) })
        NavigationBarItem(icon = { Icon(Icons.Default.AccountBox, "Accounts") },
            label = { Text("Accounts") }, selected = selectedTab == 3, onClick = { onTabSelected(3) })
        NavigationBarItem(icon = { Icon(Icons.Default.Person, "Profile") },
            label = { Text("Profile") }, selected = selectedTab == 4, onClick = { onTabSelected(4) })
    }
}

// ✅ FIX: merged LoadingContent + ErrorContent + EmptyContent into 1 function
@Composable
private fun AccountListState(
    mode: String,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onAddClick: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            when (mode) {
                "loading" -> {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text("Loading accounts...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                "error" -> {
                    Text("Error Loading Accounts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(errorMessage ?: "Unknown error",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onRefresh, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retry")
                    }
                }
                else -> {
                    Text("💳", style = MaterialTheme.typography.displayLarge)
                    Text("No E-Wallet Accounts", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Add an e-wallet account to start tracking transactions",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onAddClick, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add Account")
                    }
                }
            }
        }
    }
}

// ✅ FIX: merged AccountCardInfo + AccountCardActions into AccountCard
@Composable
fun AccountCard(account: EWalletAccount, onEdit: () -> Unit, onDelete: () -> Unit, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(account.walletType.take(2).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                Column {
                    Text(account.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(account.accountNumber, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(account.walletType, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Edit, "Edit", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

// ✅ FIX: merged AccountDialogTitle + AccountDialogContent + AccountDialogConfirmButton into AccountDialog
@Composable
fun AccountDialog(
    title: String,
    form: AccountDialogForm,
    walletTypes: List<String>,
    callbacks: AccountDialogCallbacks,
    isLoading: Boolean
) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AccountBox, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    }
                }
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = form.name, onValueChange = callbacks.onNameChange,
                    label = { Text("Account Name") }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true, shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = form.accountNumber, onValueChange = callbacks.onAccountNumberChange,
                    label = { Text("Account Number") }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true, shape = RoundedCornerShape(12.dp)
                )
                Text("Wallet Type", style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    walletTypes.forEach { type ->
                        FilterChip(
                            selected = form.walletType == type,
                            onClick = { callbacks.onWalletTypeChange(type) },
                            label = { Text(type, fontSize = 12.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = callbacks.onConfirm,
                enabled = !isLoading && form.name.isNotBlank() && form.accountNumber.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.width(120.dp)
            ) {
                if (isLoading) CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                else Text("Save", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}