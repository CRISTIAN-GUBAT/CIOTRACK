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

// ============================================================
// UI STATE
// ============================================================

data class AdminDashboardState(
    val adminName: String,
    val storeName: String,
    val currentDate: String,
    val currentTime: String,
    val users: List<UserProfile>,
    val isLoading: Boolean,
    val errorMessage: String?,
    val registeredCount: Int,
    val activeCount: Int,
    val totalTransactions: Int,
    val isAdmin: Boolean,
    val selectedTab: Int,
    val showUserDetailDialog: Boolean,
    val selectedUser: UserProfile?,
    val showArchiveConfirmDialog: Boolean,
    val showUnarchiveConfirmDialog: Boolean,
    val userToArchive: UserProfile?,
    val userToUnarchive: UserProfile?
)

// ============================================================
// ACTION BUNDLES — split so each constructor has ≤ 7 params
// ============================================================

/** Navigation & row-level user actions (6 params — under the 7 threshold). */
data class AdminDashboardItemActions(
    val onTabSelected: (Int) -> Unit,
    val onArchiveUser: (UserProfile) -> Unit,
    val onUnarchiveUser: (UserProfile) -> Unit,
    val onUserClick: (UserProfile) -> Unit,
    val onProfileClick: () -> Unit,
    val onDashboardClick: () -> Unit
)

/** Dialog & session actions (7 params — exactly at the threshold). */
data class AdminDashboardDialogActions(
    val onLogoutClick: () -> Unit,
    val onRetry: () -> Unit,
    val onDismissUserDetail: () -> Unit,
    val onConfirmArchive: () -> Unit,
    val onConfirmUnarchive: () -> Unit,
    val onDismissArchiveDialog: () -> Unit,
    val onDismissUnarchiveDialog: () -> Unit
)

/** Combined wrapper so call sites only pass 2 objects total. */
data class AdminDashboardActions(
    val items: AdminDashboardItemActions,
    val dialogs: AdminDashboardDialogActions
)

/** Bundles user-list filter state used by AdminDashboardContent + UserManagementCard. */
data class UserFilterState(
    val showArchived: Boolean,
    val searchQuery: String,
    val displayUsers: List<UserProfile>,
    val onShowArchivedChange: (Boolean) -> Unit,
    val onSearchQueryChange: (String) -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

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
                Toast.makeText(this@AdminDashboardActivity, "Please login first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@AdminDashboardActivity, LoginActivity::class.java))
                finish()
                return@launch
            }

            val role = transactionRepository.getUserRoleFromDatabase(user.id)
            if (role != "admin") {
                Toast.makeText(this@AdminDashboardActivity, "Admin access required", Toast.LENGTH_LONG).show()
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
                    state = AdminDashboardState(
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
                        showUserDetailDialog = showUserDetailDialog,
                        selectedUser = selectedUser,
                        showArchiveConfirmDialog = showArchiveConfirmDialog,
                        showUnarchiveConfirmDialog = showUnarchiveConfirmDialog,
                        userToArchive = userToArchive,
                        userToUnarchive = userToUnarchive
                    ),
                    actions = buildActions()
                )
            }
        }
    }

    private fun buildActions() = AdminDashboardActions(
        items = AdminDashboardItemActions(
            onTabSelected = { selectedTab = it },
            onArchiveUser = { user ->
                if (user.role == "admin") {
                    Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                } else {
                    userToArchive = user
                    showArchiveConfirmDialog = true
                }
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
            onDashboardClick = { lifecycleScope.launch { loadAdminData() } }
        ),
        dialogs = AdminDashboardDialogActions(
            onLogoutClick = { performLogout() },
            onRetry = { lifecycleScope.launch { loadAdminData() } },
            onDismissUserDetail = { showUserDetailDialog = false; selectedUser = null },
            onConfirmArchive = {
                userToArchive?.let { user ->
                    if (user.role == "admin") {
                        Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                    } else {
                        archiveUser(user.id)
                    }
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
            onDismissArchiveDialog = { userToArchive = null; showArchiveConfirmDialog = false },
            onDismissUnarchiveDialog = { userToUnarchive = null; showUnarchiveConfirmDialog = false }
        )
    )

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

            adminRepository.getAllUsers().onSuccess { users = it }.onFailure {
                errorMessage = it.message ?: "Failed to load users"
            }
            adminRepository.getRegisteredUsersCount().onSuccess { registeredCount = it }
            adminRepository.getActiveUsersCount().onSuccess { activeCount = it }
            adminRepository.getAllTransactionsForAdmin()
                .onSuccess { totalTransactions = it.size }
                .onFailure { totalTransactions = 0 }
        } finally {
            isLoading = false
            updateCurrentDateTime()
        }
    }

    private fun archiveUser(userId: String) {
        lifecycleScope.launch {
            adminRepository.archiveUser(userId).fold(
                onSuccess = {
                    Toast.makeText(this@AdminDashboardActivity,
                        "User archived successfully!", Toast.LENGTH_SHORT).show()
                    loadAdminData()
                },
                onFailure = {
                    Toast.makeText(this@AdminDashboardActivity,
                        "Failed to archive user: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun unarchiveUser(userId: String) {
        lifecycleScope.launch {
            adminRepository.unarchiveUser(userId).fold(
                onSuccess = {
                    Toast.makeText(this@AdminDashboardActivity,
                        "User unarchived successfully!", Toast.LENGTH_SHORT).show()
                    loadAdminData()
                },
                onFailure = {
                    Toast.makeText(this@AdminDashboardActivity,
                        "Failed to unarchive user: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            )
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

// ============================================================
// DATE HELPER
// ============================================================

private fun formatToPHDate(isoDate: String): String {
    if (isoDate.isBlank()) return "—"
    val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
    val outputFormat = SimpleDateFormat("MMMM dd, yyyy", Locale.US)
    outputFormat.timeZone = phTimeZone
    val inputFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"
    )
    for (format in inputFormats) {
        try {
            val parser = SimpleDateFormat(format, Locale.US)
            if (format.contains("'Z'") || !format.contains("XXX"))
                parser.timeZone = TimeZone.getTimeZone("UTC")
            parser.parse(isoDate)?.let { return outputFormat.format(it) }
        } catch (_: Exception) { }
    }
    return isoDate.take(10)
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(state: AdminDashboardState, actions: AdminDashboardActions) {
    var showArchived by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var currentTimeState by remember { mutableStateOf(state.currentTime) }

    AdminTimeTicker { currentTimeState = it }

    val filteredUsers = if (showArchived) state.users.filter { it.role == "archived" }
    else state.users.filter { it.role != "archived" }
    val displayUsers = filterUsers(filteredUsers, searchQuery)

    val userFilter = UserFilterState(
        showArchived = showArchived,
        searchQuery = searchQuery,
        displayUsers = displayUsers,
        onShowArchivedChange = { showArchived = it },
        onSearchQueryChange = { searchQuery = it }
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { AdminTopBar(state.storeName, currentTimeState) },
        bottomBar = { AdminBottomBar(state.selectedTab, actions) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading -> AdminLoadingView()
                state.errorMessage != null -> AdminErrorView(state.errorMessage, actions.dialogs.onRetry)
                else -> AdminDashboardContent(state, actions, userFilter)
            }
        }
    }

    AdminDialogs(state, actions)
}

// ============================================================
// SCREEN HELPERS
// ============================================================

@Composable
private fun AdminTimeTicker(onTimeChanged: (String) -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val f = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
            f.timeZone = TimeZone.getTimeZone("Asia/Manila")
            onTimeChanged(f.format(Date()))
        }
    }
}

private fun filterUsers(users: List<UserProfile>, query: String): List<UserProfile> =
    if (query.isEmpty()) users
    else users.filter {
        it.fullName.contains(query, ignoreCase = true) ||
                it.username.contains(query, ignoreCase = true)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminTopBar(storeName: String, currentTime: String) {
    TopAppBar(
        title = {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                AdaptiveLogo(contentDescription = "CIOTRACK Admin",
                    modifier = Modifier.height(28.dp).widthIn(max = 140.dp))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 4.dp)) {
                    Text(storeName.ifEmpty { "Admin" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(currentTime, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium, fontSize = 12.sp)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
private fun AdminBottomBar(selectedTab: Int, actions: AdminDashboardActions) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            icon = { Icon(Icons.Default.Home, "Dashboard") },
            label = { Text("Dashboard") },
            selected = selectedTab == 0,
            onClick = { actions.items.onTabSelected(0); actions.items.onDashboardClick() }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.Person, "Profile") },
            label = { Text("Profile") },
            selected = false,
            onClick = { actions.items.onProfileClick() }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.ExitToApp, "Logout") },
            label = { Text("Logout") },
            selected = false,
            onClick = { actions.dialogs.onLogoutClick() }
        )
    }
}

@Composable
private fun AdminLoadingView() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Loading dashboard...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AdminErrorView(message: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Error Loading Data", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            Text(message, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Retry")
            }
        }
    }
}

// ============================================================
// DASHBOARD CONTENT — 3 params (state + actions + userFilter)
// ============================================================

@Composable
private fun AdminDashboardContent(
    state: AdminDashboardState,
    actions: AdminDashboardActions,
    userFilter: UserFilterState
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item { AdminWelcomeHeader(state.adminName, state.currentDate) }
        item {
            AdminStatRow(
                totalUsers = state.users.size.toString(),
                activeUsers = state.users.count { it.role != "archived" }.toString(),
                archived = state.users.count { it.role == "archived" }.toString(),
                transactions = state.totalTransactions.toString()
            )
        }
        item { UserManagementCard(state, actions, userFilter) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AdminWelcomeHeader(adminName: String, currentDate: String) {
    Column {
        Text("Welcome back, $adminName!", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold)
        Text(currentDate, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdminStatRow(totalUsers: String, activeUsers: String, archived: String, transactions: String) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AdminStatCardInRow("Total Users", totalUsers, Color(0xFF1A73E8))
            AdminStatCardInRow("Active Users", activeUsers, Color(0xFF28A745))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AdminStatCardInRow("Archived Users", archived, Color(0xFFE65100))
            AdminStatCardInRow("Transactions", transactions, Color(0xFF00ACC1))
        }
    }
}

@Composable
private fun RowScope.AdminStatCardInRow(title: String, value: String, color: Color) {
    AdminStatCard(title = title, value = value, color = color, modifier = Modifier.weight(1f))
}

// ============================================================
// USER MANAGEMENT CARD — 3 params (state + actions + userFilter)
// ============================================================

@Composable
private fun UserManagementCard(
    state: AdminDashboardState,
    actions: AdminDashboardActions,
    userFilter: UserFilterState
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            UserManagementHeader(userFilter)
            Spacer(Modifier.height(12.dp))
            UserSearchField(userFilter.searchQuery, userFilter.onSearchQueryChange)
            Spacer(Modifier.height(12.dp))
            UserListSection(actions, userFilter)
        }
    }
}

@Composable
private fun UserManagementHeader(userFilter: UserFilterState) {
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text("USER MANAGEMENT", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold)
        FilterChip(
            selected = userFilter.showArchived,
            onClick = { userFilter.onShowArchivedChange(!userFilter.showArchived) },
            label = {
                Text(if (userFilter.showArchived) "Archived" else "Show Archived", fontSize = 12.sp)
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                selectedLabelColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun UserSearchField(searchQuery: String, onSearchQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = searchQuery, onValueChange = onSearchQueryChange,
        placeholder = { Text("Search by name or username",
            color = MaterialTheme.colorScheme.onSurfaceVariant) },
        leadingIcon = { Icon(Icons.Default.Search, null,
            tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        )
    )
}

@Composable
private fun UserListSection(actions: AdminDashboardActions, userFilter: UserFilterState) {
    if (userFilter.displayUsers.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
            Text(if (userFilter.showArchived) "No archived users" else "No active users",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            userFilter.displayUsers.forEach { user ->
                UserManagementItem(
                    user = user,
                    onArchive = { actions.items.onArchiveUser(user) },
                    onUnarchive = { actions.items.onUnarchiveUser(user) },
                    onUserClick = { actions.items.onUserClick(user) },
                    isAdmin = user.role == "admin"
                )
            }
        }
    }
}

// ============================================================
// DIALOGS
// ============================================================

@Composable
private fun AdminDialogs(state: AdminDashboardState, actions: AdminDashboardActions) {
    if (state.showArchiveConfirmDialog) {
        ArchiveConfirmDialog(state.userToArchive, actions.dialogs.onConfirmArchive, actions.dialogs.onDismissArchiveDialog)
    }
    if (state.showUnarchiveConfirmDialog) {
        UnarchiveConfirmDialog(state.userToUnarchive, actions.dialogs.onConfirmUnarchive, actions.dialogs.onDismissUnarchiveDialog)
    }
    if (state.showUserDetailDialog) {
        UserDetailDialog(state.selectedUser, actions)
    }
}

@Composable
private fun ArchiveConfirmDialog(
    user: UserProfile?, onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Warning, null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(28.dp))
                    }
                }
                Text("Archive User", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Are you sure you want to archive this user?")
                user?.let {
                    Text("User: ${it.fullName}", color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold)
                    Text("Username: ${it.username}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Archived users will not be able to access the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.width(110.dp)) {
                Text("Archive", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun UnarchiveConfirmDialog(
    user: UserProfile?, onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF28A745).copy(alpha = 0.15f), modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Restore, null,
                            tint = Color(0xFF28A745), modifier = Modifier.size(28.dp))
                    }
                }
                Text("Unarchive User", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = Color(0xFF28A745))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Are you sure you want to unarchive this user?")
                user?.let {
                    Text("User: ${it.fullName}", color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold)
                    Text("Username: ${it.username}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Unarchived users will be able to access the app again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF28A745)),
                modifier = Modifier.width(110.dp)) {
                Text("Unarchive", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun UserDetailDialog(user: UserProfile?, actions: AdminDashboardActions) {
    if (user == null) return
    AlertDialog(
        onDismissRequest = actions.dialogs.onDismissUserDetail,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(user.fullName.take(2).uppercase(),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                Column {
                    Text(user.fullName, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold)
                    Text(user.role.replace("_", " ").uppercase(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = { UserDetailContent(user, actions) },
        confirmButton = {
            TextButton(onClick = actions.dialogs.onDismissUserDetail) {
                Text("Close", color = MaterialTheme.colorScheme.primary)
            }
        }
    )
}

@Composable
private fun UserDetailContent(user: UserProfile, actions: AdminDashboardActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UserDetailRow("Username", user.username)
        if (user.role != "admin") UserDetailRow("Store", user.storeName)
        UserDetailRow("Role", user.role.replace("_", " ").uppercase())
        UserDetailRow("Joined", formatToPHDate(user.createdAt))
        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        when (user.role) {
            "admin" -> AdminProtectedBanner()
            "archived" -> Button(
                onClick = {
                    actions.dialogs.onDismissUserDetail()
                    actions.items.onUnarchiveUser(user)
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF28A745)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Restore, null, tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Unarchive User", color = Color.White)
            }
            else -> Button(
                onClick = {
                    actions.dialogs.onDismissUserDetail()
                    actions.items.onArchiveUser(user)
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Archive, null, tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Archive User", color = Color.White)
            }
        }
    }
}

@Composable
private fun AdminProtectedBanner() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Text("Admin accounts cannot be archived.",
                color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

// ============================================================
// REUSABLE ITEMS
// ============================================================

@Composable
fun AdminStatCard(title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleLarge,
                color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun UserDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.4f)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.6f)
        )
    }
}

@Composable
fun UserManagementItem(
    user: UserProfile, onArchive: () -> Unit, onUnarchive: () -> Unit,
    onUserClick: () -> Unit, isAdmin: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onUserClick() },
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                UserAvatar(user)
                UserInfoColumn(user, modifier = Modifier.weight(1f))
            }
            UserActionArea(user, onArchive, onUnarchive, isAdmin)
        }
    }
}

@Composable
private fun UserAvatar(user: UserProfile) {
    val (bg, fg) = when (user.role) {
        "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f) to Color(0xFF7B1FA2)
        "archived" -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f) to
                MaterialTheme.colorScheme.onSurfaceVariant
        else -> Color(0xFF28A745).copy(alpha = 0.15f) to Color(0xFF28A745)
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bg, modifier = Modifier.size(32.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Text(user.fullName.take(2).uppercase(), color = fg,
                fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}

@Composable
private fun UserInfoColumn(user: UserProfile, modifier: Modifier = Modifier) {
    val (badgeBg, badgeFg) = when (user.role) {
        "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f) to Color(0xFF7B1FA2)
        "archived" -> Color(0xFFBF360C).copy(alpha = 0.15f) to Color(0xFFBF360C)
        else -> Color(0xFF28A745).copy(alpha = 0.15f) to Color(0xFF28A745)
    }
    Column(modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(user.fullName, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Surface(shape = RoundedCornerShape(4.dp), color = badgeBg) {
                Text(user.role.replace("_", " ").uppercase(),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.bodySmall, fontSize = 9.sp,
                    color = badgeFg, fontWeight = FontWeight.Medium)
            }
        }
        Text(user.username, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun UserActionArea(
    user: UserProfile, onArchive: () -> Unit, onUnarchive: () -> Unit, isAdmin: Boolean
) {
    when {
        isAdmin -> AdminProtectedBadge()
        user.role == "archived" -> IconButton(onClick = onUnarchive, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Restore, "Unarchive",
                tint = Color(0xFF28A745), modifier = Modifier.size(20.dp))
        }
        else -> IconButton(onClick = onArchive, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Archive, "Archive",
                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun AdminProtectedBadge() {
    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF7B1FA2).copy(alpha = 0.15f)) {
        Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Info, null, tint = Color(0xFF7B1FA2),
                modifier = Modifier.size(11.dp))
            Text("PROTECTED", style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF7B1FA2), fontWeight = FontWeight.Bold, fontSize = 9.sp)
        }
    }
}