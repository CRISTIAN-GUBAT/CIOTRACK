package com.ciotrack.ui.account

import android.content.Intent
import androidx.compose.ui.unit.sp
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

    private var newAccountName by mutableStateOf("")
    private var newAccountNumber by mutableStateOf("")
    private var newWalletType by mutableStateOf("GCash")

    private var isAuthenticated by mutableStateOf(false)
    private var selectedTab by mutableStateOf(3)

    private val walletTypes = listOf("GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                Log.d("AccountManagement", "Attempt ${attempts + 1}: Getting user...")
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                Log.d("AccountManagement", "User found: ${user.email}")
                isAuthenticated = true
                loadAccounts()
            } else {
                Log.e("AccountManagement", "User is null after multiple attempts")
                isAuthenticated = false
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Session expired. Please login again.",
                    Toast.LENGTH_LONG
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
                    errorMessage = errorMessage,
                    onBackClick = { finish() },
                    onAddClick = {
                        newAccountName = ""
                        newAccountNumber = ""
                        newWalletType = "GCash"
                        showAddDialog = true
                    },
                    onEditClick = { account ->
                        accountToEdit = account
                        newAccountName = account.name
                        newAccountNumber = account.accountNumber
                        newWalletType = account.walletType
                        showEditDialog = true
                    },
                    onDeleteClick = { account ->
                        accountToDelete = account
                        showDeleteDialog = true
                    },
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
                    },
                    onAccountClick = { account ->
                        val intent = Intent(this, AccountTransactionHistoryActivity::class.java).apply {
                            putExtra("account_id", account.id)
                            putExtra("account_number", account.accountNumber)
                            putExtra("wallet_type", account.walletType)
                        }
                        startActivity(intent)
                    }
                )

                if (showAddDialog) {
                    AccountDialog(
                        title = "Add E-Wallet Account",
                        name = newAccountName,
                        onNameChange = { newAccountName = it },
                        accountNumber = newAccountNumber,
                        onAccountNumberChange = { newAccountNumber = it },
                        walletType = newWalletType,
                        onWalletTypeChange = { newWalletType = it },
                        walletTypes = walletTypes,
                        onConfirm = {
                            addAccount(newAccountName, newAccountNumber, newWalletType)
                        },
                        onDismiss = {
                            showAddDialog = false
                        },
                        isLoading = isLoading
                    )
                }

                if (showEditDialog && accountToEdit != null) {
                    AccountDialog(
                        title = "Edit E-Wallet Account",
                        name = newAccountName,
                        onNameChange = { newAccountName = it },
                        accountNumber = newAccountNumber,
                        onAccountNumberChange = { newAccountNumber = it },
                        walletType = newWalletType,
                        onWalletTypeChange = { newWalletType = it },
                        walletTypes = walletTypes,
                        onConfirm = {
                            updateAccount(accountToEdit!!, newAccountName, newAccountNumber, newWalletType)
                        },
                        onDismiss = {
                            showEditDialog = false
                            accountToEdit = null
                        },
                        isLoading = isLoading
                    )
                }

                if (showDeleteDialog && accountToDelete != null) {
                    AlertDialog(
                        onDismissRequest = {
                            showDeleteDialog = false
                            accountToDelete = null
                        },
                        title = {
                            Text("Delete Account?")
                        },
                        text = {
                            Text("Are you sure you want to delete this account? This action cannot be undone.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    deleteAccount(accountToDelete!!)
                                },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = Color.Red
                                )
                            ) {
                                Text("Delete")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                showDeleteDialog = false
                                accountToDelete = null
                            }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadAccounts() {
        isLoading = true
        errorMessage = null
        try {
            val result = repository.getEWalletAccounts()
            if (result.isSuccess) {
                accounts = result.getOrNull() ?: emptyList()
            } else {
                val error = result.exceptionOrNull()
                errorMessage = "Failed to load accounts: ${error?.message}"
                Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
            }
        } catch (e: RuntimeException) {
            Log.e("AccountManagement", "Error loading accounts: ${e.message}", e)
            errorMessage = "Error: ${e.message}"
            Toast.makeText(this, "Error loading accounts: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        isLoading = false
    }

    @Suppress("TooGenericExceptionCaught")
    private fun addAccount(name: String, accountNumber: String, walletType: String) {
        if (name.isEmpty() || accountNumber.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.addEWalletAccount(name, accountNumber, walletType)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Account added successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    showAddDialog = false
                    loadAccounts()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Failed to add account: ${error?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: RuntimeException) {
                Log.e("AccountManagement", "Add account error: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            isLoading = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun updateAccount(account: EWalletAccount, name: String, accountNumber: String, walletType: String) {
        if (name.isEmpty() || accountNumber.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.updateEWalletAccount(account.id, name, accountNumber, walletType)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Account updated successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    showEditDialog = false
                    accountToEdit = null
                    loadAccounts()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        this@AccountManagementActivity,
                        "Failed to update account: ${error?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: RuntimeException) {
                Log.e("AccountManagement", "Update account error: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            isLoading = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deleteAccount(account: EWalletAccount) {
        showDeleteDialog = false
        accountToDelete = null

        lifecycleScope.launch {
            isLoading = true
            try {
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
                        "Failed to delete account: ${error?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: RuntimeException) {
                Log.e("AccountManagement", "Delete account error: ${e.message}", e)
                Toast.makeText(
                    this@AccountManagementActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            isLoading = false
        }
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
    errorMessage: String?,
    onBackClick: () -> Unit,
    onAddClick: () -> Unit,
    onEditClick: (EWalletAccount) -> Unit,
    onDeleteClick: (EWalletAccount) -> Unit,
    onRefresh: () -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onAccountClick: (EWalletAccount) -> Unit
) {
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
                onClick = onAddClick,
                containerColor = primaryColor,
                contentColor = onPrimaryColor,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Account")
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
                        Text("Loading accounts...", color = onSurfaceVariant)
                    }
                }
            } else if (errorMessage != null) {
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
                            "Error Loading Accounts",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = onRefresh,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            )
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Retry")
                        }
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
                        Text(
                            "💳",
                            style = MaterialTheme.typography.displayLarge
                        )
                        Text(
                            "No E-Wallet Accounts",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            "Add an e-wallet account to start tracking transactions",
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
                            )
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Account")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(accounts) { account ->
                        AccountCard(
                            account = account,
                            onEdit = { onEditClick(account) },
                            onDelete = { onDeleteClick(account) },
                            onClick = { onAccountClick(account) }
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

@Composable
fun AccountCard(
    account: EWalletAccount,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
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
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primaryColor.copy(alpha = 0.15f),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                account.walletType.take(2).uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = primaryColor
                            )
                        }
                    }

                    Column {
                        Text(
                            account.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            account.accountNumber,
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                        Text(
                            account.walletType,
                            style = MaterialTheme.typography.bodySmall,
                            color = primaryColor,
                            fontWeight = FontWeight.Medium
                        )
                    }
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
        }
    }
}

@Composable
fun AccountDialog(
    title: String,
    name: String,
    onNameChange: (String) -> Unit,
    accountNumber: String,
    onAccountNumberChange: (String) -> Unit,
    walletType: String,
    onWalletTypeChange: (String) -> Unit,
    walletTypes: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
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
                            Icons.Default.AccountBox,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text("Account Name") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    )
                )

                OutlinedTextField(
                    value = accountNumber,
                    onValueChange = onAccountNumberChange,
                    label = { Text("Account Number") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    )
                )

                Text(
                    "Wallet Type",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    walletTypes.forEach { type ->
                        FilterChip(
                            selected = walletType == type,
                            onClick = { onWalletTypeChange(type) },
                            label = { Text(type, fontSize = 12.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && name.isNotBlank() && accountNumber.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(120.dp)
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
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = onSurfaceVariant)
            }
        }
    )
}