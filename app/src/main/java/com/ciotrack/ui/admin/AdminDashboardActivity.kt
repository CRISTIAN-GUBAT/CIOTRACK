@file:Suppress("TooManyFunctions", "LargeClass", "LongFile")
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
import com.ciotrack.data.models.User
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
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// STATE + ACTION BUNDLES
// ============================================================
data class AdminDashboardState(
    val adminName: String, val storeName: String,
    val currentDate: String, val currentTime: String,
    val users: List<UserProfile>, val isLoading: Boolean,
    val errorMessage: String?, val registeredCount: Int, val activeCount: Int,
    val totalTransactions: Int, val isAdmin: Boolean, val selectedTab: Int,
    val showUserDetailDialog: Boolean, val selectedUser: UserProfile?,
    val showArchiveConfirmDialog: Boolean, val showUnarchiveConfirmDialog: Boolean,
    val userToArchive: UserProfile?, val userToUnarchive: UserProfile?
)

data class AdminDashboardItemActions(
    val onTabSelected: (Int) -> Unit,
    val onArchiveUser: (UserProfile) -> Unit,
    val onUnarchiveUser: (UserProfile) -> Unit,
    val onUserClick: (UserProfile) -> Unit,
    val onProfileClick: () -> Unit,
    val onDashboardClick: () -> Unit
)

data class AdminDashboardDialogActions(
    val onLogoutClick: () -> Unit, val onRetry: () -> Unit,
    val onDismissUserDetail: () -> Unit,
    val onConfirmArchive: () -> Unit, val onConfirmUnarchive: () -> Unit,
    val onDismissArchiveDialog: () -> Unit, val onDismissUnarchiveDialog: () -> Unit
)

data class AdminDashboardActions(
    val items: AdminDashboardItemActions,
    val dialogs: AdminDashboardDialogActions
)

data class UserFilterState(
    val showArchived: Boolean, val searchQuery: String,
    val displayUsers: List<UserProfile>,
    val onShowArchivedChange: (Boolean) -> Unit,
    val onSearchQueryChange: (String) -> Unit
)

// ============================================================
// HELPERS
// ============================================================
private fun formatToPHDate(isoDate: String): String {
    if (isoDate.isBlank()) return "—"
    val ph = TimeZone.getTimeZone("Asia/Manila")
    val out = SimpleDateFormat("MMMM dd, yyyy", Locale.US).apply { timeZone = ph }
    val inputs = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"
    )
    for (f in inputs) {
        try {
            val parser = SimpleDateFormat(f, Locale.US)
            if (f.contains("'Z'") || !f.contains("XXX")) parser.timeZone = TimeZone.getTimeZone("UTC")
            parser.parse(isoDate)?.let { return out.format(it) }
        } catch (_: ParseException) { }
    }
    return isoDate.take(10)
}

private fun adminNowDateTime(): Pair<String, String> {
    val df = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
    val tf = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        .apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
    val n = Date()
    return df.format(n) to tf.format(n)
}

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
        if (result.resultCode == RESULT_OK) lifecycleScope.launch { refreshIdentity() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        transactionRepository = TransactionRepository(this)
        adminRepository = AdminRepository(this)
        bootstrap()
        setContent {
            CIOTRACKTheme {
                AdminDashboardScreen(state = buildState(), actions = buildActions())
            }
        }
    }

    private fun bootstrap() {
        lifecycleScope.launch {
            var user: User? = transactionRepository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(500); user = transactionRepository.getCurrentUser(); attempts++
            }
            when {
                user == null -> redirectToLogin()
                transactionRepository.getUserRoleFromDatabase(user.id) != "admin" -> redirectToDashboard()
                else -> {
                    val p = transactionRepository.getUserProfileFromDatabase(user.id)
                    adminName = p?.fullName ?: user.fullName
                    storeName = p?.storeName?.takeIf { it.isNotEmpty() } ?: user.fullName
                    isAdmin = true
                    val (d, t) = adminNowDateTime(); currentDate = d; currentTime = t
                    loadAdminData()
                }
            }
        }
    }

    private suspend fun refreshIdentity() {
        val u = transactionRepository.getCurrentUser() ?: return
        val p = transactionRepository.getUserProfileFromDatabase(u.id)
        adminName = p?.fullName ?: u.fullName
        storeName = p?.storeName?.takeIf { it.isNotEmpty() } ?: u.fullName
    }

    private fun buildState() = AdminDashboardState(
        adminName, storeName, currentDate, currentTime, users, isLoading, errorMessage,
        registeredCount, activeCount, totalTransactions, isAdmin, selectedTab,
        showUserDetailDialog, selectedUser,
        showArchiveConfirmDialog, showUnarchiveConfirmDialog, userToArchive, userToUnarchive
    )

    private fun buildActions() = AdminDashboardActions(
        items = AdminDashboardItemActions(
            onTabSelected = { selectedTab = it },
            onArchiveUser = { u ->
                if (u.role == "admin") {
                    Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                } else { userToArchive = u; showArchiveConfirmDialog = true }
            },
            onUnarchiveUser = { u -> userToUnarchive = u; showUnarchiveConfirmDialog = true },
            onUserClick = { u -> selectedUser = u; showUserDetailDialog = true },
            onProfileClick = { profileLauncher.launch(Intent(this, AdminProfileActivity::class.java)) },
            onDashboardClick = { lifecycleScope.launch { loadAdminData() } }
        ),
        dialogs = AdminDashboardDialogActions(
            onLogoutClick = { performLogout() },
            onRetry = { lifecycleScope.launch { loadAdminData() } },
            onDismissUserDetail = { showUserDetailDialog = false; selectedUser = null },
            onConfirmArchive = {
                userToArchive?.let { u ->
                    if (u.role == "admin") {
                        Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                    } else modifyUserStatus(u.id, archive = true)
                    userToArchive = null; showArchiveConfirmDialog = false
                    lifecycleScope.launch { loadAdminData() }
                }
            },
            onConfirmUnarchive = {
                userToUnarchive?.let { u ->
                    modifyUserStatus(u.id, archive = false)
                    userToUnarchive = null; showUnarchiveConfirmDialog = false
                    lifecycleScope.launch { loadAdminData() }
                }
            },
            onDismissArchiveDialog = { userToArchive = null; showArchiveConfirmDialog = false },
            onDismissUnarchiveDialog = { userToUnarchive = null; showUnarchiveConfirmDialog = false }
        )
    )

    private suspend fun loadAdminData() {
        isLoading = true; errorMessage = null
        try {
            refreshIdentity()
            adminRepository.getAllUsers().onSuccess { users = it }
                .onFailure { errorMessage = it.message ?: "Failed to load users" }
            adminRepository.getRegisteredUsersCount().onSuccess { registeredCount = it }
            adminRepository.getActiveUsersCount().onSuccess { activeCount = it }
            adminRepository.getAllTransactionsForAdmin()
                .onSuccess { totalTransactions = it.size }.onFailure { totalTransactions = 0 }
        } finally {
            isLoading = false
            val (d, t) = adminNowDateTime(); currentDate = d; currentTime = t
        }
    }

    private fun modifyUserStatus(userId: String, archive: Boolean) {
        lifecycleScope.launch {
            val r = if (archive) adminRepository.archiveUser(userId) else adminRepository.unarchiveUser(userId)
            r.fold(
                onSuccess = {
                    val msg = if (archive) "User archived successfully!" else "User unarchived successfully!"
                    Toast.makeText(this@AdminDashboardActivity, msg, Toast.LENGTH_SHORT).show()
                    loadAdminData()
                },
                onFailure = {
                    val a = if (archive) "archive" else "unarchive"
                    Toast.makeText(this@AdminDashboardActivity, "Failed to $a user: ${it.message}", Toast.LENGTH_SHORT).show()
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

    private fun redirectToLogin() {
        Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, LoginActivity::class.java)); finish()
    }

    private fun redirectToDashboard() {
        startActivity(Intent(this, DashboardActivity::class.java)); finish()
    }

    override fun onResume() {
        super.onResume(); selectedTab = 0
        val (d, t) = adminNowDateTime(); currentDate = d; currentTime = t
        lifecycleScope.launch {
            val u = transactionRepository.getCurrentUser()
            when {
                u == null -> redirectToLogin()
                transactionRepository.getUserRoleFromDatabase(u.id) != "admin" -> redirectToDashboard()
            }
        }
    }
}

// ============================================================
// MAIN SCREEN — now ~55 lines (was 227)
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(state: AdminDashboardState, actions: AdminDashboardActions) {
    var showArchived by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var currentTimeState by remember { mutableStateOf(state.currentTime) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val f = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
                .apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
            currentTimeState = f.format(Date())
        }
    }

    val filtered = if (showArchived) state.users.filter { it.role == "archived" }
    else state.users.filter { it.role != "archived" }
    val displayUsers = if (searchQuery.isEmpty()) filtered else filtered.filter {
        it.fullName.contains(searchQuery, ignoreCase = true) ||
                it.username.contains(searchQuery, ignoreCase = true)
    }
    val userFilter = UserFilterState(
        showArchived, searchQuery, displayUsers,
        onShowArchivedChange = { showArchived = it },
        onSearchQueryChange = { searchQuery = it }
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { AdminDashboardTopBar(state.storeName, currentTimeState) },
        bottomBar = { AdminDashboardBottomBar(state, actions) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading -> AdminLoadingState()
                state.errorMessage != null -> AdminErrorState(state.errorMessage, actions.dialogs.onRetry)
                else -> AdminMainContent(state, actions, userFilter)
            }
        }
    }

    AdminDialogs(state, actions)
}

// ============================================================
// TOP BAR (~30 lines)
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminDashboardTopBar(storeName: String, currentTimeState: String) {
    TopAppBar(
        title = {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                AdaptiveLogo(modifier = Modifier.height(28.dp).widthIn(max = 140.dp),
                    contentDescription = "CIOTRACK Admin")
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 4.dp)) {
                    Text(storeName.ifEmpty { "Admin" }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(currentTimeState, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, fontSize = 12.sp)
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

// ============================================================
// BOTTOM BAR (~15 lines)
// ============================================================
@Composable
private fun AdminDashboardBottomBar(state: AdminDashboardState, actions: AdminDashboardActions) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(icon = { Icon(Icons.Default.Home, "Dashboard") }, label = { Text("Dashboard") },
            selected = state.selectedTab == 0,
            onClick = { actions.items.onTabSelected(0); actions.items.onDashboardClick() })
        NavigationBarItem(icon = { Icon(Icons.Default.Person, "Profile") }, label = { Text("Profile") },
            selected = false, onClick = { actions.items.onProfileClick() })
        NavigationBarItem(icon = { Icon(Icons.Default.ExitToApp, "Logout") }, label = { Text("Logout") },
            selected = false, onClick = { actions.dialogs.onLogoutClick() })
    }
}

// ============================================================
// LOADING STATE (~10 lines)
// ============================================================
@Composable
private fun AdminLoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text("Loading dashboard...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ============================================================
// ERROR STATE (~15 lines)
// ============================================================
@Composable
private fun AdminErrorState(errorMessage: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
            Text("Error Loading Data", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(errorMessage, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retry")
            }
        }
    }
}

// ============================================================
// MAIN CONTENT — orchestrates header + user management card (~10 lines)
// ============================================================
@Composable
private fun AdminMainContent(
    state: AdminDashboardState,
    actions: AdminDashboardActions,
    userFilter: UserFilterState
) {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { AdminStatsSection(state) }
        item { AdminUserManagementCard(actions, userFilter) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

// ============================================================
// STATS SECTION (~25 lines)
// ============================================================
@Composable
private fun AdminStatsSection(state: AdminDashboardState) {
    Column {
        Text("Welcome back, ${state.adminName}!",
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(state.currentDate, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AdminStatCard("Total Users", state.users.size.toString(), Color(0xFF1A73E8), Modifier.weight(1f))
            AdminStatCard("Active Users", state.users.count { it.role != "archived" }.toString(), Color(0xFF28A745), Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AdminStatCard("Archived Users", state.users.count { it.role == "archived" }.toString(), Color(0xFFE65100), Modifier.weight(1f))
            AdminStatCard("Transactions", state.totalTransactions.toString(), Color(0xFF00ACC1), Modifier.weight(1f))
        }
    }
}

// ============================================================
// USER MANAGEMENT CARD — orchestrates search + list (~35 lines)
// ============================================================
@Composable
private fun AdminUserManagementCard(
    actions: AdminDashboardActions,
    userFilter: UserFilterState
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            AdminUserManagementHeader(userFilter)
            Spacer(Modifier.height(12.dp))
            AdminUserSearchField(userFilter)
            Spacer(Modifier.height(12.dp))
            AdminUserListSection(userFilter, actions)
        }
    }
}

@Composable
private fun AdminUserManagementHeader(userFilter: UserFilterState) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text("USER MANAGEMENT", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        FilterChip(selected = userFilter.showArchived,
            onClick = { userFilter.onShowArchivedChange(!userFilter.showArchived) },
            label = { Text(if (userFilter.showArchived) "Archived" else "Show Archived", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                selectedLabelColor = MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun AdminUserSearchField(userFilter: UserFilterState) {
    OutlinedTextField(
        value = userFilter.searchQuery, onValueChange = userFilter.onSearchQueryChange,
        placeholder = { Text("Search by name or username", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline))
}

@Composable
private fun AdminUserListSection(userFilter: UserFilterState, actions: AdminDashboardActions) {
    if (userFilter.displayUsers.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
            Text(if (userFilter.showArchived) "No archived users" else "No active users",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            userFilter.displayUsers.forEach { u ->
                UserManagementItem(
                    user = u,
                    onArchive = { actions.items.onArchiveUser(u) },
                    onUnarchive = { actions.items.onUnarchiveUser(u) },
                    onUserClick = { actions.items.onUserClick(u) }
                )
            }
        }
    }
}

// ============================================================
// DIALOGS — orchestrator (~10 lines) + 2 dialog composables
// ============================================================
@Composable
private fun AdminDialogs(state: AdminDashboardState, actions: AdminDashboardActions) {
    if (state.showArchiveConfirmDialog) {
        UserStatusConfirmDialog(state.userToArchive, true,
            actions.dialogs.onConfirmArchive, actions.dialogs.onDismissArchiveDialog)
    }
    if (state.showUnarchiveConfirmDialog) {
        UserStatusConfirmDialog(state.userToUnarchive, false,
            actions.dialogs.onConfirmUnarchive, actions.dialogs.onDismissUnarchiveDialog)
    }
    if (state.showUserDetailDialog && state.selectedUser != null) {
        UserDetailDialog(state.selectedUser, actions)
    }
}

@Composable
private fun UserDetailDialog(user: UserProfile, actions: AdminDashboardActions) {
    AlertDialog(
        onDismissRequest = actions.dialogs.onDismissUserDetail, shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(user.fullName.take(2).uppercase(), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Column {
                    Text(user.fullName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(user.role.replace("_", " ").uppercase(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UserDetailRow("Username", user.username)
                if (user.role != "admin") UserDetailRow("Store", user.storeName)
                UserDetailRow("Role", user.role.replace("_", " ").uppercase())
                UserDetailRow("Joined", formatToPHDate(user.createdAt))
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                UserDetailActions(user, actions)
            }
        },
        confirmButton = {
            TextButton(onClick = actions.dialogs.onDismissUserDetail) {
                Text("Close", color = MaterialTheme.colorScheme.primary)
            }
        }
    )
}

@Composable
private fun UserDetailActions(user: UserProfile, actions: AdminDashboardActions) {
    when (user.role) {
        "admin" -> Card(Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            shape = RoundedCornerShape(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Text("Admin accounts cannot be archived.",
                    color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        "archived" -> Button(
            onClick = { actions.dialogs.onDismissUserDetail(); actions.items.onUnarchiveUser(user) },
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF28A745)),
            modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Restore, null, tint = Color.White)
            Spacer(Modifier.width(8.dp)); Text("Unarchive User", color = Color.White)
        }
        else -> Button(
            onClick = { actions.dialogs.onDismissUserDetail(); actions.items.onArchiveUser(user) },
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Archive, null, tint = Color.White)
            Spacer(Modifier.width(8.dp)); Text("Archive User", color = Color.White)
        }
    }
}

// ============================================================
// USER STATUS CONFIRM DIALOG (~35 lines)
// ============================================================
@Composable
private fun UserStatusConfirmDialog(user: UserProfile?, archive: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val accent = if (archive) MaterialTheme.colorScheme.error else Color(0xFF28A745)
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(8.dp), color = accent.copy(alpha = 0.15f),
                    modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(if (archive) Icons.Default.Warning else Icons.Default.Restore, null,
                            tint = accent, modifier = Modifier.size(28.dp))
                    }
                }
                Text(if (archive) "Archive User" else "Unarchive User",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (archive) "Are you sure you want to archive this user?" else "Are you sure you want to unarchive this user?")
                user?.let {
                    Text("User: ${it.fullName}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text("Username: ${it.username}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (archive) "Archived users will not be able to access the app."
                    else "Unarchived users will be able to access the app again.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent), modifier = Modifier.width(110.dp)) {
                Text(if (archive) "Archive" else "Unarchive", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// ============================================================
// STAT CARD (~15 lines)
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
            Text(value, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

// ============================================================
// DETAIL ROW (~12 lines)
// ============================================================
@Composable
fun UserDetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.6f))
    }
}

// ============================================================
// USER MANAGEMENT ITEM — now ~30 lines (was 60) via split
// ============================================================
@Composable
fun UserManagementItem(
    user: UserProfile, onArchive: () -> Unit, onUnarchive: () -> Unit, onUserClick: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onUserClick() },
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Row(Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                UserItemAvatar(user)
                UserItemInfo(user, Modifier.weight(1f))
            }
            UserItemAction(user, onArchive, onUnarchive)
        }
    }
}

@Composable
private fun UserItemAvatar(user: UserProfile) {
    val (bg, fg) = when (user.role) {
        "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f) to Color(0xFF7B1FA2)
        "archived" -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f) to MaterialTheme.colorScheme.onSurfaceVariant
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
private fun UserItemInfo(user: UserProfile, modifier: Modifier = Modifier) {
    val (bb, bf) = when (user.role) {
        "admin" -> Color(0xFF7B1FA2).copy(alpha = 0.15f) to Color(0xFF7B1FA2)
        "archived" -> Color(0xFFBF360C).copy(alpha = 0.15f) to Color(0xFFBF360C)
        else -> Color(0xFF28A745).copy(alpha = 0.15f) to Color(0xFF28A745)
    }
    Column(modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(user.fullName, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Surface(shape = RoundedCornerShape(4.dp), color = bb) {
                Text(user.role.replace("_", " ").uppercase(),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.bodySmall, fontSize = 9.sp,
                    color = bf, fontWeight = FontWeight.Medium)
            }
        }
        Text(user.username, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun UserItemAction(user: UserProfile, onArchive: () -> Unit, onUnarchive: () -> Unit) {
    when {
        user.role == "admin" -> Surface(shape = RoundedCornerShape(12.dp),
            color = Color(0xFF7B1FA2).copy(alpha = 0.15f)) {
            Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Info, null, tint = Color(0xFF7B1FA2), modifier = Modifier.size(11.dp))
                Text("PROTECTED", style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF7B1FA2), fontWeight = FontWeight.Bold, fontSize = 9.sp)
            }
        }
        user.role == "archived" -> IconButton(onClick = onUnarchive, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Restore, "Unarchive", tint = Color(0xFF28A745), modifier = Modifier.size(20.dp))
        }
        else -> IconButton(onClick = onArchive, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Archive, "Archive", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        }
    }
}