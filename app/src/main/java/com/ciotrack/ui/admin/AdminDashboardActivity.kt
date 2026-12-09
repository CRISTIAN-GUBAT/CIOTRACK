package com.ciotrack.ui.admin

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.UserProfile
import com.ciotrack.data.repository.AdminRepository
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.profile.AdminProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class AdminDashboardActivity : ComponentActivity() {

    private lateinit var transactionRepository: TransactionRepository
    private lateinit var adminRepository: AdminRepository

    private var users by mutableStateOf(emptyList<UserProfile>())
    private var isLoading by mutableStateOf(true)
    private var registeredCount by mutableStateOf(0)
    private var activeCount by mutableStateOf(0)
    private var adminName by mutableStateOf("System Administrator")
    private var storeName by mutableStateOf("")
    private var currentDate by mutableStateOf("")
    private var currentTime by mutableStateOf("")
    private var isAdmin by mutableStateOf(false)
    private var selectedTab by mutableStateOf(0)
    private var selectedUser by mutableStateOf<UserProfile?>(null)
    private var showUserDetailDialog by mutableStateOf(false)
    private var showArchiveConfirmDialog by mutableStateOf(false)
    private var showUnarchiveConfirmDialog by mutableStateOf(false)
    private var userToArchive by mutableStateOf<UserProfile?>(null)
    private var userToUnarchive by mutableStateOf<UserProfile?>(null)
    private var totalTransactions by mutableStateOf(0)
    private var errorMessage by mutableStateOf<String?>(null)

    private val profileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        selectedTab = 0
        if (result.resultCode == RESULT_OK) {
            lifecycleScope.launch {
                val user = transactionRepository.getCurrentUser()
                if (user != null) {
                    val profile = transactionRepository.getUserProfileFromDatabase(user.id)
                    adminName = profile?.fullName ?: user.fullName
                    storeName = profile?.storeName?.takeIf { it.isNotEmpty() } ?: user.fullName
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        transactionRepository = TransactionRepository(this)
        adminRepository = AdminRepository(this)

        lifecycleScope.launch {
            var user = transactionRepository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(500)
                user = transactionRepository.getCurrentUser()
                attempts++
            }

            if (user == null) {
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "Please login first",
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(Intent(this@AdminDashboardActivity, LoginActivity::class.java))
                finish()
                return@launch
            }

            val role = transactionRepository.getUserRoleFromDatabase(user.id)

            if (role != "admin") {
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "Admin access required",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@AdminDashboardActivity, DashboardActivity::class.java))
                finish()
                return@launch
            }

            val profile = transactionRepository.getUserProfileFromDatabase(user.id)
            adminName = profile?.fullName ?: user.fullName
            storeName = profile?.storeName?.takeIf { it.isNotEmpty() } ?: user.fullName

            isAdmin = true
            updateCurrentDateTime()
            loadAdminData()
        }

        setContent {
            CIOTRACKTheme {
                AdminDashboardScreen(
                    adminName = adminName,
                    storeName = storeName,
                    currentDate = currentDate,
                    currentTime = currentTime,
                    users = users,
                    isLoading = isLoading,
                    errorMessage = errorMessage,
                    registeredCount = registeredCount,
                    activeCount = activeCount,
                    totalTransactions = totalTransactions,
                    isAdmin = isAdmin,
                    selectedTab = selectedTab,
                    onTabSelected = { selectedTab = it },
                    onArchiveUser = { user ->
                        if (user.role == "admin") {
                            Toast.makeText(
                                this@AdminDashboardActivity,
                                "❌ Cannot archive an admin account!",
                                Toast.LENGTH_LONG
                            ).show()
                            return@AdminDashboardScreen
                        }
                        userToArchive = user
                        showArchiveConfirmDialog = true
                    },
                    onUnarchiveUser = { user ->
                        userToUnarchive = user
                        showUnarchiveConfirmDialog = true
                    },
                    onUserClick = { user ->
                        selectedUser = user
                        showUserDetailDialog = true
                    },
                    onProfileClick = {
                        profileLauncher.launch(Intent(this, AdminProfileActivity::class.java))
                    },
                    onDashboardClick = {
                        lifecycleScope.launch { loadAdminData() }
                    },
                    onLogoutClick = {
                        performLogout()
                    },
                    onRetry = {
                        lifecycleScope.launch {
                            loadAdminData()
                        }
                    },
                    showUserDetailDialog = showUserDetailDialog,
                    selectedUser = selectedUser,
                    onDismissUserDetail = {
                        showUserDetailDialog = false
                        selectedUser = null
                    },
                    showArchiveConfirmDialog = showArchiveConfirmDialog,
                    showUnarchiveConfirmDialog = showUnarchiveConfirmDialog,
                    userToArchive = userToArchive,
                    userToUnarchive = userToUnarchive,
                    onConfirmArchive = {
                        userToArchive?.let { user ->
                            if (user.role == "admin") {
                                Toast.makeText(
                                    this@AdminDashboardActivity,
                                    "❌ Cannot archive an admin account!",
                                    Toast.LENGTH_LONG
                                ).show()
                                userToArchive = null
                                showArchiveConfirmDialog = false
                                return@let
                            }
                            archiveUser(user.id)
                            userToArchive = null
                            showArchiveConfirmDialog = false
                            lifecycleScope.launch { loadAdminData() }
                        }
                    },
                    onConfirmUnarchive = {
                        userToUnarchive?.let { user ->
                            unarchiveUser(user.id)
                            userToUnarchive = null
                            showUnarchiveConfirmDialog = false
                            lifecycleScope.launch { loadAdminData() }
                        }
                    },
                    onDismissArchiveDialog = {
                        userToArchive = null
                        showArchiveConfirmDialog = false
                    },
                    onDismissUnarchiveDialog = {
                        userToUnarchive = null
                        showUnarchiveConfirmDialog = false
                    }
                )
            }
        }
    }

    private fun updateCurrentDateTime() {
        val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
        val now = Date()
        currentDate = dateFormat.format(now)
        currentTime = timeFormat.format(now)
    }

    private suspend fun loadAdminData() {
        isLoading = true
        errorMessage = null

        try {
            val user = transactionRepository.getCurrentUser()
            if (user != null) {
                val profile = transactionRepository.getUserProfileFromDatabase(user.id)
                adminName = profile?.fullName ?: user.fullName
                storeName = profile?.storeName?.takeIf { it.isNotEmpty() } ?: user.fullName
            }

            val usersResult = adminRepository.getAllUsers()
            if (usersResult.isSuccess) {
                users = usersResult.getOrNull() ?: emptyList()
            } else {
                val error = usersResult.exceptionOrNull()
                errorMessage = error?.message ?: "Failed to load users"
            }

            val registeredResult = adminRepository.getRegisteredUsersCount()
            if (registeredResult.isSuccess) {
                registeredCount = registeredResult.getOrNull() ?: 0
            }

            val activeResult = adminRepository.getActiveUsersCount()
            if (activeResult.isSuccess) {
                activeCount = activeResult.getOrNull() ?: 0
            }

            val transactionsResult = adminRepository.getAllTransactionsForAdmin()
            if (transactionsResult.isSuccess) {
                val allTransactions = transactionsResult.getOrNull() ?: emptyList()
                totalTransactions = allTransactions.size
            } else {
                totalTransactions = 0
            }

        } catch (e: Exception) {
            errorMessage = e.message ?: "Unknown error"
        }

        isLoading = false
        updateCurrentDateTime()
    }

    private fun archiveUser(userId: String) {
        lifecycleScope.launch {
            val result = adminRepository.archiveUser(userId)
            if (result.isSuccess) {
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "User archived successfully!",
                    Toast.LENGTH_SHORT
                ).show()
                loadAdminData()
            } else {
                val error = result.exceptionOrNull()
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "Failed to archive user: ${error?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun unarchiveUser(userId: String) {
        lifecycleScope.launch {
            val result = adminRepository.unarchiveUser(userId)
            if (result.isSuccess) {
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "User unarchived successfully!",
                    Toast.LENGTH_SHORT
                ).show()
                loadAdminData()
            } else {
                val error = result.exceptionOrNull()
                Toast.makeText(
                    this@AdminDashboardActivity,
                    "Failed to unarchive user: ${error?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun performLogout() {
        lifecycleScope.launch {
            transactionRepository.signOut()
            startActivity(Intent(this@AdminDashboardActivity, LoginActivity::class.java))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 0
        updateCurrentDateTime()
        lifecycleScope.launch {
            val user = transactionRepository.getCurrentUser()
            if (user != null) {
                val role = transactionRepository.getUserRoleFromDatabase(user.id)
                if (role != "admin") {
                    startActivity(Intent(this@AdminDashboardActivity, DashboardActivity::class.java))
                    finish()
                }
            } else {
                startActivity(Intent(this@AdminDashboardActivity, LoginActivity::class.java))
                finish()
            }
        }
    }
}

private fun formatToPHDate(isoDate: String): String {
    if (isoDate.isBlank()) return "—"

    val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
    val outputFormat = SimpleDateFormat("MMMM dd, yyyy", Locale.US)
    outputFormat.timeZone = phTimeZone

    val inputFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd"
    )

    for (format in inputFormats) {
        try {
            val parser = SimpleDateFormat(format, Locale.US)
            if (format.contains("'Z'")) {
                parser.timeZone = TimeZone.getTimeZone("UTC")
            } else if (!format.contains("XXX")) {
                parser.timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(isoDate)
            if (date != null) {
                return outputFormat.format(date)
            }
        } catch (_: Exception) {
        }
    }

    return isoDate.take(10)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(
    adminName: String,
    storeName: String,
    currentDate: String,
    currentTime: String,
    users: List<UserProfile>,
    isLoading: Boolean,
    errorMessage: String?,
    registeredCount: Int,
    activeCount: Int,
    totalTransactions: Int,
    isAdmin: Boolean,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onArchiveUser: (UserProfile) -> Unit,
    onUnarchiveUser: (UserProfile) -> Unit,
    onUserClick: (UserProfile) -> Unit,
    onProfileClick: () -> Unit,
    onDashboardClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onRetry: () -> Unit,
    showUserDetailDialog: Boolean,
    selectedUser: UserProfile?,
    onDismissUserDetail: () -> Unit,
    showArchiveConfirmDialog: Boolean,
    showUnarchiveConfirmDialog: Boolean,
    userToArchive: UserProfile?,
    userToUnarchive: UserProfile?,
    onConfirmArchive: () -> Unit,
    onConfirmUnarchive: () -> Unit,
    onDismissArchiveDialog: () -> Unit,
    onDismissUnarchiveDialog: () -> Unit
) {
    var showArchived by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var currentTimeState by remember { mutableStateOf(currentTime) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
            timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
            currentTimeState = timeFormat.format(Date())
        }
    }

    val filteredUsers = if (showArchived) {
        users.filter { it.role == "archived" }
    } else {
        users.filter { it.role != "archived" }
    }

    val totalUsers = users.size
    val activeUsers = users.count { it.role != "archived" }
    val archivedUsers = users.count { it.role == "archived" }

    val displayUsers = if (searchQuery.isEmpty()) {
        filteredUsers
    } else {
        filteredUsers.filter {
            it.fullName.contains(searchQuery, ignoreCase = true) ||
                    it.username.contains(searchQuery, ignoreCase = true)
        }
    }

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AdaptiveLogo(
                            contentDescription = "CIOTRACK Admin",
                            modifier = Modifier
                                .height(28.dp)
                                .widthIn(max = 140.dp)
                        )

                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Text(
                                storeName.ifEmpty { "Admin" },
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                currentTimeState,
                                style = MaterialTheme.typography.bodySmall,
                                color = primaryColor,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                modifier = Modifier.padding(horizontal = 0.dp),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = surfaceColor,
                    scrolledContainerColor = surfaceColor,
                    titleContentColor = onSurfaceColor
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
                    onClick = {
                        onTabSelected(0)
                        onDashboardClick()
                    }
                )

                NavigationBarItem(
                    icon = {
                        Icon(Icons.Default.Person, contentDescription = "Profile")
                    },
                    label = { Text("Profile") },
                    selected = false,
                    onClick = {
                        onProfileClick()
                    }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.ExitToApp, contentDescription = "Logout") },
                    label = { Text("Logout") },
                    selected = false,
                    onClick = { onLogoutClick() }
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
                        CircularProgressIndicator(color = primaryColor)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Loading dashboard...", color = onSurfaceVariant)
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
                            "Error Loading Data",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = onRetry,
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Column {
                            Text(
                                "Welcome back, $adminName!",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                            Text(
                                currentDate,
                                style = MaterialTheme.typography.bodyMedium,
                                color = onSurfaceVariant
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            AdminStatCard(
                                title = "Total Users",
                                value = totalUsers.toString(),
                                color = Color(0xFF1A73E8),
                                modifier = Modifier.weight(1f)
                            )
                            AdminStatCard(
                                title = "Active Users",
                                value = activeUsers.toString(),
                                color = Color(0xFF28A745),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            AdminStatCard(
                                title = "Archived Users",
                                value = archivedUsers.toString(),
                                color = Color(0xFFE65100),
                                modifier = Modifier.weight(1f)
                            )
                            AdminStatCard(
                                title = "Transactions",
                                value = totalTransactions.toString(),
                                color = Color(0xFF00ACC1),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = surfaceColor),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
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
                                    Text(
                                        "USER MANAGEMENT",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = onSurfaceColor
                                    )
                                    FilterChip(
                                        selected = showArchived,
                                        onClick = { showArchived = !showArchived },
                                        label = {
                                            Text(
                                                if (showArchived) "Archived" else "Show Archived",
                                                fontSize = 12.sp
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = primaryColor.copy(alpha = 0.15f),
                                            selectedLabelColor = primaryColor
                                        )
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = {
                                        Text("Search by name or username", color = onSurfaceVariant)
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Search,
                                            contentDescription = null,
                                            tint = primaryColor
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = primaryColor,
                                        unfocusedBorderColor = outlineColor
                                    )
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                if (displayUsers.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(100.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            if (showArchived) "No archived users" else "No active users",
                                            color = onSurfaceVariant
                                        )
                                    }
                                } else {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        displayUsers.forEach { user ->
                                            UserManagementItem(
                                                user = user,
                                                onArchive = { onArchiveUser(user) },
                                                onUnarchive = { onUnarchiveUser(user) },
                                                onUserClick = { onUserClick(user) },
                                                isAdmin = user.role == "admin"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    if (showArchiveConfirmDialog) {
        val user = userToArchive
        AlertDialog(
            onDismissRequest = onDismissArchiveDialog,
            containerColor = surfaceColor,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.size(44.dp)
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
                        "Archive User",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Are you sure you want to archive this user?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = onSurfaceColor
                    )
                    if (user != null) {
                        Text(
                            "User: ${user.fullName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Username: ${user.username}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                    Text(
                        "Archived users will not be able to access the app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = onConfirmArchive,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.width(110.dp)
                ) {
                    Text("Archive", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissArchiveDialog) {
                    Text("Cancel", color = onSurfaceVariant)
                }
            }
        )
    }

    if (showUnarchiveConfirmDialog) {
        val user = userToUnarchive
        AlertDialog(
            onDismissRequest = onDismissUnarchiveDialog,
            containerColor = surfaceColor,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF28A745).copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Restore,
                                contentDescription = null,
                                tint = Color(0xFF28A745),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Text(
                        "Unarchive User",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF28A745)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Are you sure you want to unarchive this user?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = onSurfaceColor
                    )
                    if (user != null) {
                        Text(
                            "User: ${user.fullName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Username: ${user.username}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                    Text(
                        "Unarchived users will be able to access the app again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = onConfirmUnarchive,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF28A745)
                    ),
                    modifier = Modifier.width(110.dp)
                ) {
                    Text("Unarchive", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissUnarchiveDialog) {
                    Text("Cancel", color = onSurfaceVariant)
                }
            }
        )
    }

    if (showUserDetailDialog) {
        val user = selectedUser
        AlertDialog(
            onDismissRequest = onDismissUserDetail,
            containerColor = surfaceColor,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = primaryColor.copy(alpha = 0.15f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                user?.fullName?.take(2)?.uppercase() ?: "U",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = primaryColor
                            )
                        }
                    }
                    Column {
                        Text(
                            user?.fullName ?: "",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            user?.role?.replace("_", " ")?.uppercase() ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                }
            },
            text = {
                if (user != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UserDetailRow("Username", user.username)

                        if (user.role != "admin") {
                            UserDetailRow("Store", user.storeName)
                        }

                        UserDetailRow("Role", user.role.replace("_", " ").uppercase())
                        UserDetailRow("Joined", formatToPHDate(user.createdAt))

                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                        if (user.role != "admin" && user.role != "archived") {
                            Button(
                                onClick = {
                                    onDismissUserDetail()
                                    onArchiveUser(user)
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Archive, contentDescription = null, tint = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Archive User", color = Color.White)
                            }
                        } else if (user.role == "archived") {
                            Button(
                                onClick = {
                                    onDismissUserDetail()
                                    onUnarchiveUser(user)
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF28A745)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Restore, contentDescription = null, tint = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Unarchive User", color = Color.White)
                            }
                        } else if (user.role == "admin") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Text(
                                        "Admin accounts cannot be archived.",
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissUserDetail) {
                    Text("Close", color = primaryColor)
                }
            }
        )
    }
}

@Composable
fun AdminStatCard(
    title: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.9f),
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun UserDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
fun UserManagementItem(
    user: UserProfile,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onUserClick: () -> Unit,
    isAdmin: Boolean
) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onUserClick() },
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = when (user.role) {
                        "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f)
                        "archived" -> onSurfaceVariant.copy(alpha = 0.1f)
                        else -> Color(0xFF28A745).copy(alpha = 0.15f)
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            user.fullName.take(2).uppercase(),
                            color = when (user.role) {
                                "admin" -> Color(0xFF7B1FA2)
                                "archived" -> onSurfaceVariant
                                else -> Color(0xFF28A745)
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            user.fullName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = when (user.role) {
                                "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f)
                                "archived" -> Color(0xFFBF360C).copy(alpha = 0.15f)
                                else -> Color(0xFF28A745).copy(alpha = 0.15f)
                            }
                        ) {
                            Text(
                                user.role.replace("_", " ").uppercase(),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 9.sp,
                                color = when (user.role) {
                                    "admin" -> Color(0xFF7B1FA2)
                                    "archived" -> Color(0xFFBF360C)
                                    else -> Color(0xFF28A745)
                                },
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        user.username,
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isAdmin) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF7B1FA2).copy(alpha = 0.15f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = Color(0xFF7B1FA2),
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            "PROTECTED",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF7B1FA2),
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp
                        )
                    }
                }
            } else {
                if (user.role == "archived") {
                    IconButton(onClick = onUnarchive, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Restore,
                            contentDescription = "Unarchive",
                            tint = Color(0xFF28A745),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(onClick = onArchive, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Archive,
                            contentDescription = "Archive",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}