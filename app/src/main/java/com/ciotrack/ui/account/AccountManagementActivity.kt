package com.ciotrack.ui.account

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.EWalletAccount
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
import java.text.SimpleDateFormat
import java.util.*

class AccountManagementActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var accounts by mutableStateOf(emptyList<EWalletAccount>())
    private var isLoading by mutableStateOf(true)
    private var showAddDialog by mutableStateOf(false)
    private var showEditDialog by mutableStateOf(false)
    private var editingAccount by mutableStateOf<EWalletAccount?>(null)
    private var selectedWalletType by mutableStateOf("GCash")
    private var accountName by mutableStateOf("")
    private var accountNumber by mutableStateOf("")
    private var isAuthenticated by mutableStateOf(false)
    private var showDeleteConfirmDialog by mutableStateOf(false)
    private var accountToDelete by mutableStateOf<EWalletAccount?>(null)
    private var accountsWithTransactions by mutableStateOf(setOf<String>())
    private var isAccountNameOnlyEdit by mutableStateOf(false)

    private var pendingEditAccountId: String? = null
    private var pendingDeleteAccountId: String? = null

    private var selectedTab by mutableStateOf(3)

    private val walletTypes = listOf("GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")

    private fun isValidAccountName(input: String): Boolean {
        return input.all { it.isLetter() || it == ' ' }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putBoolean("show_add_dialog", showAddDialog)
        outState.putBoolean("show_edit_dialog", showEditDialog)
        outState.putBoolean("show_delete_dialog", showDeleteConfirmDialog)
        outState.putString("selected_wallet_type", selectedWalletType)
        outState.putString("account_name", accountName)
        outState.putString("account_number", accountNumber)
        outState.putBoolean("is_account_name_only_edit", isAccountNameOnlyEdit)
        outState.putString("editing_account_id", editingAccount?.id ?: "")
        outState.putString("account_to_delete_id", accountToDelete?.id ?: "")

        Log.d("AccountManagement", "💾 State saved: addDialog=$showAddDialog, editDialog=$showEditDialog, deleteDialog=$showDeleteConfirmDialog")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        savedInstanceState?.let { state ->
            Log.d("AccountManagement", "🔄 Restoring state after configuration change...")

            showAddDialog = state.getBoolean("show_add_dialog", false)
            showEditDialog = state.getBoolean("show_edit_dialog", false)
            showDeleteConfirmDialog = state.getBoolean("show_delete_dialog", false)
            selectedWalletType = state.getString("selected_wallet_type", "GCash") ?: "GCash"
            accountName = state.getString("account_name", "") ?: ""
            accountNumber = state.getString("account_number", "") ?: ""
            isAccountNameOnlyEdit = state.getBoolean("is_account_name_only_edit", false)

            val editId = state.getString("editing_account_id", "")
            if (!editId.isNullOrEmpty()) {
                pendingEditAccountId = editId
            }

            val deleteId = state.getString("account_to_delete_id", "")
            if (!deleteId.isNullOrEmpty()) {
                pendingDeleteAccountId = deleteId
            }

            Log.d("AccountManagement", "✅ Restored: addDialog=$showAddDialog, editDialog=$showEditDialog, name='$accountName', number='$accountNumber'")
        }

        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                Log.d("AccountManagement", "Attempt ${attempts + 1}: User is null, retrying...")
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                Log.d("AccountManagement", "User authenticated: ${user.email}")
                isAuthenticated = true
                loadAccounts()
            } else {
                Log.e("AccountManagement", "User not authenticated")
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Please login first",
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(Intent(this@AccountManagementActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                AccountManagementScreen(
                    accounts = accounts,
                    isLoading = isLoading,
                    showAddDialog = showAddDialog,
                    showEditDialog = showEditDialog,
                    editingAccount = editingAccount,
                    showDeleteConfirmDialog = showDeleteConfirmDialog,
                    accountToDelete = accountToDelete,
                    accountsWithTransactions = accountsWithTransactions,
                    isAccountNameOnlyEdit = isAccountNameOnlyEdit,
                    onShowAddDialog = {
                        accountName = ""
                        accountNumber = ""
                        selectedWalletType = "GCash"
                        showAddDialog = true
                    },
                    onDismissDialog = {
                        showAddDialog = false
                        showEditDialog = false
                        editingAccount = null
                        isAccountNameOnlyEdit = false
                    },
                    selectedWalletType = selectedWalletType,
                    onWalletTypeChange = { selectedWalletType = it },
                    accountName = accountName,
                    onAccountNameChange = { input ->
                        if (isValidAccountName(input)) {
                            accountName = input
                        }
                    },
                    accountNumber = accountNumber,
                    onAccountNumberChange = { input ->
                        if (input.all { it.isDigit() } && input.length <= 11) {
                            accountNumber = input
                        }
                    },
                    walletTypes = walletTypes,
                    onAddAccount = {
                        addAccount()
                    },
                    onEditAccount = { account ->
                        editingAccount = account
                        selectedWalletType = account.walletType
                        accountName = account.name
                        accountNumber = account.accountNumber

                        isAccountNameOnlyEdit = account.id in accountsWithTransactions

                        showEditDialog = true
                    },
                    onUpdateAccount = {
                        updateAccount()
                    },
                    onAccountClick = { account ->
                        val intent = Intent(this, AccountTransactionHistoryActivity::class.java)
                        intent.putExtra("account_id", account.id)
                        intent.putExtra("account_number", account.accountNumber)
                        intent.putExtra("wallet_type", account.walletType)
                        startActivity(intent)
                    },
                    onDeleteAccount = { account ->
                        if (account.id in accountsWithTransactions) {
                            Toast.makeText(
                                this@AccountManagementActivity,
                                "Cannot delete account with transaction history",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            accountToDelete = account
                            showDeleteConfirmDialog = true
                        }
                    },
                    onConfirmDelete = {
                        accountToDelete?.let { account ->
                            deleteAccount(account)
                            accountToDelete = null
                            showDeleteConfirmDialog = false
                        }
                    },
                    onDismissDeleteDialog = {
                        accountToDelete = null
                        showDeleteConfirmDialog = false
                    },
                    onBackClick = { finish() },
                    onRefresh = {
                        lifecycleScope.launch {
                            if (isAuthenticated) {
                                loadAccounts()
                            }
                        }
                    },
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
                        if (tab == selectedTab) return@AccountManagementScreen
                        selectedTab = tab
                        when (tab) {
                            0 -> {
                                val i = Intent(this@AccountManagementActivity, DashboardActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            1 -> {
                                val i = Intent(this@AccountManagementActivity, CaptureActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            2 -> {
                                val i = Intent(this@AccountManagementActivity, TransactionHistoryActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            4 -> {
                                val i = Intent(this@AccountManagementActivity, ProfileActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                        }
                    }
                )
            }
        }
    }

    private suspend fun loadAccounts() {
        isLoading = true
        try {
            val result = repository.getEWalletAccounts()
            if (result.isSuccess) {
                accounts = result.getOrNull() ?: emptyList()
                Log.d("AccountManagement", "Loaded ${accounts.size} accounts")

                val accountsWithTxn = mutableSetOf<String>()
                for (account in accounts) {
                    val hasTransactions = repository.checkIfAccountHasTransactions(account.id)
                    if (hasTransactions) {
                        accountsWithTxn.add(account.id)
                    }
                }
                accountsWithTransactions = accountsWithTxn

                if (pendingEditAccountId != null && editingAccount == null) {
                    val matched = accounts.find { it.id == pendingEditAccountId }
                    if (matched != null) {
                        editingAccount = matched
                        isAccountNameOnlyEdit = matched.id in accountsWithTransactions
                        Log.d("AccountManagement", "✅ Editing account restored: ${matched.name}")
                    } else {
                        showEditDialog = false
                        Log.w("AccountManagement", "⚠️ Pending edit account not found: $pendingEditAccountId")
                    }
                    pendingEditAccountId = null
                }

                if (pendingDeleteAccountId != null && accountToDelete == null) {
                    val matched = accounts.find { it.id == pendingDeleteAccountId }
                    if (matched != null) {
                        accountToDelete = matched
                        Log.d("AccountManagement", "✅ Account to delete restored: ${matched.name}")
                    } else {
                        showDeleteConfirmDialog = false
                        Log.w("AccountManagement", "⚠️ Pending delete account not found: $pendingDeleteAccountId")
                    }
                    pendingDeleteAccountId = null
                }

            } else {
                val error = result.exceptionOrNull()
                Log.e("AccountManagement", "Failed to load accounts: ${error?.message}")
                if (error?.message?.contains("authenticated") == true) {
                    Toast.makeText(
                        this,
                        "Please login again",
                        Toast.LENGTH_SHORT
                    ).show()
                    startActivity(Intent(this, LoginActivity::class.java))
                    finish()
                }
            }
        } catch (e: Exception) {
            Log.e("AccountManagement", "Error loading accounts: ${e.message}")
        }
        isLoading = false
    }

    private fun addAccount() {
        if (accountName.isBlank()) {
            Toast.makeText(this, "Please enter an account name", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isValidAccountName(accountName)) {
            Toast.makeText(this, "Account name must contain letters and spaces only", Toast.LENGTH_SHORT).show()
            return
        }
        if (accountNumber.isEmpty()) {
            Toast.makeText(this, "Please enter an account number", Toast.LENGTH_SHORT).show()
            return
        }
        if (accountNumber.length != 11) {
            Toast.makeText(this, "Account number must be 11 digits", Toast.LENGTH_SHORT).show()
            return
        }

        if (!isAuthenticated) {
            Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
            return
        }

        val existingAccount = accounts.find {
            it.accountNumber == accountNumber && it.walletType == selectedWalletType
        }

        if (existingAccount != null) {
            Toast.makeText(
                this,
                "This account already exists for $selectedWalletType!",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.addEWalletAccount(
                    name = accountName.trim(),
                    accountNumber = accountNumber,
                    walletType = selectedWalletType
                )
                if (result.isSuccess) {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Account added successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    accountName = ""
                    accountNumber = ""
                    showAddDialog = false
                    loadAccounts()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "${error?.message ?: "Unknown error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("AccountManagement", "Exception adding account: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
            isLoading = false
        }
    }

    private fun updateAccount() {
        val account = editingAccount ?: return

        if (accountName.isBlank()) {
            Toast.makeText(this, "Please enter an account name", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isValidAccountName(accountName)) {
            Toast.makeText(this, "Account name must contain letters and spaces only", Toast.LENGTH_SHORT).show()
            return
        }

        val hasTransactions = account.id in accountsWithTransactions

        if (!hasTransactions) {
            if (accountNumber.isEmpty()) {
                Toast.makeText(this, "Please enter an account number", Toast.LENGTH_SHORT).show()
                return
            }
            if (accountNumber.length != 11) {
                Toast.makeText(this, "Account number must be 11 digits", Toast.LENGTH_SHORT).show()
                return
            }

            val existingAccount = accounts.find {
                it.id != account.id && it.accountNumber == accountNumber && it.walletType == selectedWalletType
            }

            if (existingAccount != null) {
                Toast.makeText(
                    this,
                    "Another account already exists for $selectedWalletType!",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val result = if (hasTransactions) {
                    repository.updateEWalletAccountName(
                        accountId = account.id,
                        name = accountName.trim()
                    )
                } else {
                    repository.updateEWalletAccount(
                        accountId = account.id,
                        name = accountName.trim(),
                        accountNumber = accountNumber,
                        walletType = selectedWalletType
                    )
                }

                if (result.isSuccess) {
                    val message = if (hasTransactions) {
                        "Account name updated successfully!"
                    } else {
                        "Account updated successfully!"
                    }
                    Toast.makeText(
                        this@AccountManagementActivity,
                        message,
                        Toast.LENGTH_SHORT
                    ).show()
                    showEditDialog = false
                    editingAccount = null
                    accountName = ""
                    accountNumber = ""
                    isAccountNameOnlyEdit = false
                    loadAccounts()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "${error?.message ?: "Unknown error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("AccountManagement", "Exception updating account: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
            isLoading = false
        }
    }

    private fun deleteAccount(account: EWalletAccount) {
        lifecycleScope.launch {
            try {
                if (account.id in accountsWithTransactions) {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Cannot delete account with transaction history",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val result = repository.deleteEWalletAccount(account.id)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Account deleted successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    loadAccounts()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "${error?.message ?: "Unknown error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e("AccountManagement", "Exception deleting account: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 3
        if (isAuthenticated) {
            lifecycleScope.launch {
                loadAccounts()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountManagementScreen(
    accounts: List<EWalletAccount>,
    isLoading: Boolean,
    showAddDialog: Boolean,
    showEditDialog: Boolean,
    editingAccount: EWalletAccount?,
    showDeleteConfirmDialog: Boolean,
    accountToDelete: EWalletAccount?,
    accountsWithTransactions: Set<String>,
    isAccountNameOnlyEdit: Boolean,
    onShowAddDialog: () -> Unit,
    onDismissDialog: () -> Unit,
    selectedWalletType: String,
    onWalletTypeChange: (String) -> Unit,
    accountName: String,
    onAccountNameChange: (String) -> Unit,
    accountNumber: String,
    onAccountNumberChange: (String) -> Unit,
    walletTypes: List<String>,
    onAddAccount: () -> Unit,
    onEditAccount: (EWalletAccount) -> Unit,
    onUpdateAccount: () -> Unit,
    onAccountClick: (EWalletAccount) -> Unit,
    onDeleteAccount: (EWalletAccount) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDeleteDialog: () -> Unit,
    onBackClick: () -> Unit,
    onRefresh: () -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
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
                        "E-Wallet Accounts",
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
        bottomBar = {
            NavigationBar(
                containerColor = surfaceColor
            ) {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Home, contentDescription = "Dashboard") },
                    label = { Text("Dashboard") },
                    selected = selectedTab == 0,
                    onClick = { onTabSelected(0) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.Add, contentDescription = "Capture") },
                    label = { Text("Capture") },
                    selected = selectedTab == 1,
                    onClick = { onTabSelected(1) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "History") },
                    label = { Text("History") },
                    selected = selectedTab == 2,
                    onClick = { onTabSelected(2) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.AccountBox, contentDescription = "Accounts") },
                    label = { Text("Accounts") },
                    selected = selectedTab == 3,
                    onClick = { onTabSelected(3) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.Person, contentDescription = "Profile") },
                    label = { Text("Profile") },
                    selected = selectedTab == 4,
                    onClick = { onTabSelected(4) }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onShowAddDialog,
                containerColor = primaryColor,
                contentColor = onPrimaryColor,
                shape = RoundedCornerShape(16.dp),
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 8.dp
                )
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Add Account",
                    modifier = Modifier.size(28.dp)
                )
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
                        CircularProgressIndicator(
                            color = primaryColor,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "Loading your accounts...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant
                        )
                    }
                }
            } else if (accounts.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = primaryColor.copy(alpha = 0.15f),
                            modifier = Modifier.size(80.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = primaryColor,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }

                        Text(
                            "No E-Wallet Accounts",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )

                        Text(
                            "Add your first e-wallet account to start tracking transactions",
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        Button(
                            onClick = onShowAddDialog,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            ),
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Account")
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
                                "Your Accounts",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                            Text(
                                "${accounts.size} account${if (accounts.size > 1) "s" else ""} linked",
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                        }
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(accounts) { account ->
                            val hasTransactions = account.id in accountsWithTransactions
                            AccountCard(
                                account = account,
                                dateFormat = dateFormat,
                                onAccountClick = { onAccountClick(account) },
                                onEdit = { onEditAccount(account) },
                                onDelete = { onDeleteAccount(account) },
                                hasTransactions = hasTransactions
                            )
                        }

                        item {
                            Spacer(modifier = Modifier.height(80.dp))
                        }
                    }
                }
            }
        }

        if (showAddDialog) {
            AccountDialog(
                title = "Add New Account",
                selectedWalletType = selectedWalletType,
                onWalletTypeChange = onWalletTypeChange,
                accountName = accountName,
                onAccountNameChange = onAccountNameChange,
                accountNumber = accountNumber,
                onAccountNumberChange = onAccountNumberChange,
                walletTypes = walletTypes,
                onConfirm = onAddAccount,
                onDismiss = onDismissDialog,
                isLoading = isLoading,
                isNameOnlyMode = false,
                hasTransactions = false
            )
        }

        if (showEditDialog && editingAccount != null) {
            val hasTransactions = editingAccount.id in accountsWithTransactions
            AccountDialog(
                title = if (hasTransactions) "Update Name" else "Edit Account",
                selectedWalletType = selectedWalletType,
                onWalletTypeChange = onWalletTypeChange,
                accountName = accountName,
                onAccountNameChange = onAccountNameChange,
                accountNumber = accountNumber,
                onAccountNumberChange = onAccountNumberChange,
                walletTypes = walletTypes,
                onConfirm = onUpdateAccount,
                onDismiss = onDismissDialog,
                isLoading = isLoading,
                isNameOnlyMode = hasTransactions,
                hasTransactions = hasTransactions
            )
        }

        if (showDeleteConfirmDialog && accountToDelete != null) {
            AlertDialog(
                onDismissRequest = onDismissDeleteDialog,
                containerColor = surfaceColor,
                shape = RoundedCornerShape(20.dp),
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
                        Text(
                            "Delete Account",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Are you sure you want to delete this account?",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = onSurfaceColor
                        )
                        Text(
                            "Account: ${accountToDelete?.name} (${accountToDelete?.walletType} - ${accountToDelete?.accountNumber})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "This action cannot be undone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmDelete,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.width(120.dp)
                    ) {
                        Text("Delete", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onDismissDeleteDialog
                    ) {
                        Text("Cancel", color = onSurfaceVariant)
                    }
                }
            )
        }
    }
}

// ============================================================
// WALLET CONFIG — MAYA FIXED (green border, black bg, green text)
// ============================================================

data class WalletConfig(
    val icon: ImageVector,
    val color: Color,
    val displayName: String,
    val borderColor: Color? = null
)

fun getWalletConfig(walletType: String): WalletConfig {
    return when (walletType) {
        "GCash" -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFF0054A6),
            displayName = "GCash"
        )
        "Maya" -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFF00C853),          // ✅ GREEN icon + text
            displayName = "Maya",
            borderColor = Color(0xFF00C853)     // ✅ GREEN border everywhere
        )
        "GrabPay" -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFF00B14F),
            displayName = "GrabPay"
        )
        "ShopeePay" -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFFFF6B00),
            displayName = "ShopeePay"
        )
        "Coins.ph" -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFFF7931A),
            displayName = "Coins.ph"
        )
        else -> WalletConfig(
            icon = Icons.Default.AccountBalanceWallet,
            color = Color(0xFF1A73E8),
            displayName = walletType
        )
    }
}

@Composable
fun AccountDialog(
    title: String,
    selectedWalletType: String,
    onWalletTypeChange: (String) -> Unit,
    accountName: String,
    onAccountNameChange: (String) -> Unit,
    accountNumber: String,
    onAccountNumberChange: (String) -> Unit,
    walletTypes: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean,
    isNameOnlyMode: Boolean,
    hasTransactions: Boolean
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline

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
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isNameOnlyMode) Icons.Default.Edit else Icons.Default.Add,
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
                    if (isNameOnlyMode) {
                        Text(
                            "Only the account name can be updated",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Select Wallet Provider",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (isNameOnlyMode) onSurfaceVariant else onSurfaceColor
                        )
                        if (isNameOnlyMode) {
                            Text(
                                "Locked",
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                        }
                    }

                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(walletTypes) { wallet ->
                            val isSelected = selectedWalletType == wallet
                            val config = getWalletConfig(wallet)
                            val isMaya = wallet == "Maya"

                            // ✅ MAYA: black bg + green border + green text
                            val chipContainer = when {
                                isMaya && isSelected -> Color(0xFF00C853)  // green when selected
                                isMaya -> Color.Black                        // black bg
                                isSelected -> config.color
                                else -> config.color.copy(alpha = 0.15f)
                            }
                            val chipLabelColor = when {
                                isMaya && isSelected -> Color.Black          // black text on green
                                isMaya -> Color(0xFF00C853)                  // green text on black
                                isSelected -> Color.White
                                else -> config.color
                            }
                            val chipIconColor = when {
                                isMaya && isSelected -> Color.Black
                                isMaya -> Color(0xFF00C853)
                                isSelected -> Color.White
                                else -> config.color
                            }

                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    if (!isNameOnlyMode) {
                                        onWalletTypeChange(wallet)
                                    }
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = config.icon,
                                            contentDescription = null,
                                            tint = if (isNameOnlyMode) onSurfaceVariant else chipIconColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            wallet,
                                            color = if (isNameOnlyMode) onSurfaceVariant else chipLabelColor,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = chipContainer,
                                    selectedLabelColor = chipLabelColor,
                                    containerColor = if (isNameOnlyMode)
                                        onSurfaceVariant.copy(alpha = 0.1f)
                                    else chipContainer,
                                    labelColor = chipLabelColor,
                                    disabledContainerColor = onSurfaceVariant.copy(alpha = 0.1f),
                                    disabledLabelColor = onSurfaceVariant
                                ),
                                border = when {
                                    // ✅ MAYA: always green border
                                    isMaya && !isNameOnlyMode -> BorderStroke(
                                        width = if (isSelected) 2.dp else 1.5.dp,
                                        color = Color(0xFF00C853)
                                    )
                                    !isNameOnlyMode && config.borderColor != null -> {
                                        FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = config.borderColor,
                                            selectedBorderColor = config.borderColor,
                                            borderWidth = 1.5.dp,
                                            selectedBorderWidth = 2.dp
                                        )
                                    }
                                    else -> null
                                },
                                enabled = !isNameOnlyMode
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = accountName,
                    onValueChange = { input ->
                        if (input.all { it.isLetter() || it == ' ' } || input.isEmpty()) {
                            onAccountNameChange(input)
                        }
                    },
                    label = {
                        Text(
                            "Account Name",
                            color = primaryColor
                        )
                    },
                    placeholder = {
                        Text(
                            "e.g., Juan Dela Cruz, My GCash",
                            color = onSurfaceVariant
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor,
                        focusedLabelColor = primaryColor
                    ),
                    leadingIcon = {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = null,
                            tint = primaryColor
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next
                    ),
                    enabled = true
                )

                OutlinedTextField(
                    value = accountNumber,
                    onValueChange = { input ->
                        if ((input.all { it.isDigit() } && input.length <= 11) || input.isEmpty()) {
                            onAccountNumberChange(input)
                        }
                    },
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Account Number",
                                color = if (isNameOnlyMode) onSurfaceVariant else primaryColor
                            )
                            if (isNameOnlyMode) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Locked",
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    placeholder = {
                        Text(
                            "e.g., 09123456789",
                            color = onSurfaceVariant
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (isNameOnlyMode) onSurfaceVariant else primaryColor,
                        unfocusedBorderColor = if (isNameOnlyMode) outlineColor.copy(alpha = 0.5f) else outlineColor,
                        focusedLabelColor = if (isNameOnlyMode) onSurfaceVariant else primaryColor,
                        focusedTextColor = if (isNameOnlyMode) onSurfaceVariant else onSurfaceColor,
                        disabledBorderColor = outlineColor,
                        disabledLabelColor = onSurfaceVariant,
                        disabledTextColor = onSurfaceVariant
                    ),
                    leadingIcon = {
                        Icon(
                            Icons.Default.Phone,
                            contentDescription = null,
                            tint = if (isNameOnlyMode) onSurfaceVariant else primaryColor
                        )
                    },
                    supportingText = if (!isNameOnlyMode && accountNumber.isNotEmpty()) {
                        {
                            Text(
                                "${accountNumber.length}/11 digits",
                                color = if (accountNumber.length == 11) Color(0xFF00B14F) else onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    enabled = !isNameOnlyMode,
                    readOnly = isNameOnlyMode
                )

                if (isNameOnlyMode) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Account number and wallet type are locked because this account has transaction history.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            "Name: letters & spaces only • Number: 11 digits only",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && accountName.isNotBlank() &&
                        (isNameOnlyMode || accountNumber.length == 11),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = onPrimaryColor
                ),
                modifier = Modifier
                    .width(120.dp)
                    .height(48.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = onPrimaryColor
                    )
                } else {
                    Text(
                        if (isNameOnlyMode) "Update" else "Save",
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss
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

@Composable
fun AccountCard(
    account: EWalletAccount,
    dateFormat: SimpleDateFormat,
    onAccountClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    hasTransactions: Boolean
) {
    val config = getWalletConfig(account.walletType)
    val isMaya = account.walletType == "Maya"

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error

    // ✅ Card background is ALWAYS the normal surface — no black card for Maya
    val cardBackground = surfaceColor
    val cardBorder: BorderStroke? = null

    // ✅ Text colors: same as other wallets (Maya keeps green only on the name for identity)
    val nameColor = if (isMaya) Color(0xFF00C853) else config.color
    val secondaryTextColor = onSurfaceColor
    val tertiaryTextColor = onSurfaceVariant

    // ✅ ONLY the icon circle gets the special Maya treatment
    val iconBgColor = if (isMaya) Color.Black else config.color.copy(alpha = 0.2f)
    val iconBorder: BorderStroke? =
        if (isMaya) BorderStroke(2.dp, Color(0xFF00C853))
        else config.borderColor?.let { BorderStroke(2.dp, it) }
    val iconTint = if (isMaya) Color(0xFF00C853) else config.color

    val formattedDate = try {
        dateFormat.format(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                .parse(account.createdAt) ?: Date()
        )
    } catch (e: Exception) {
        account.createdAt.take(10)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onAccountClick() },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 2.dp,
            pressedElevation = 4.dp
        ),
        colors = CardDefaults.cardColors(
            containerColor = cardBackground
        ),
        border = cardBorder
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // ✅ Icon circle: black bg + green border + green icon (Maya only)
                Surface(
                    shape = CircleShape,
                    color = iconBgColor,
                    border = iconBorder,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = config.icon,
                            contentDescription = config.displayName,
                            tint = iconTint,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        account.name.ifEmpty { "Unnamed" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = nameColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${account.walletType} - ${account.accountNumber}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = secondaryTextColor
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CalendarToday,
                            contentDescription = null,
                            tint = tertiaryTextColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            "Added $formattedDate",
                            style = MaterialTheme.typography.bodySmall,
                            color = tertiaryTextColor
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit Account",
                        tint = primaryColor,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (!hasTransactions) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete Account",
                            tint = errorColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // ✅ Arrow button: same tint as other wallets
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier
                        .size(36.dp)
                        .clickable { onAccountClick() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "View Transactions",
                            tint = primaryColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}