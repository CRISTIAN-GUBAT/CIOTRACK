package com.ciotrack.ui.admin

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.User
import com.ciotrack.data.models.UserProfile
import com.ciotrack.data.repository.AdminRepository
import com.ciotrack.data.repository.AuthRepository
import com.ciotrack.data.repository.UserRepository
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.profile.AdminProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ============================================================
// DATE HELPERS
// ============================================================

internal fun formatToPHDate(isoDate: String): String {
    if (isoDate.isBlank()) return "—"
    val out = SimpleDateFormat("MMMM dd, yyyy", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
    listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"
    ).forEach { f ->
        try {
            val p = SimpleDateFormat(f, Locale.US)
            if (f.contains("'Z'") || !f.contains("XXX")) p.timeZone = TimeZone.getTimeZone("UTC")
            p.parse(isoDate)?.let { return out.format(it) }
        } catch (_: ParseException) { }
    }
    return isoDate.take(10)
}

internal fun adminNowDateTime(): Pair<String, String> {
    val df = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
    val tf = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
    val n = Date(); return df.format(n) to tf.format(n)
}

// ============================================================
// ACTIVITY
// ============================================================

class AdminDashboardActivity : ComponentActivity() {
    private lateinit var userRepository: UserRepository
    private lateinit var authRepository: AuthRepository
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

    private val profileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        selectedTab = 0
        if (result.resultCode == RESULT_OK) lifecycleScope.launch { refreshIdentity() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        userRepository = UserRepository(this)
        authRepository = AuthRepository(this)
        adminRepository = AdminRepository(this)
        bootstrap()
        setContent { CIOTRACKTheme { AdminDashboardScreen(state = buildState(), actions = buildActions()) } }
    }

    private fun bootstrap() {
        lifecycleScope.launch {
            var user: User? = userRepository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) { delay(500); user = userRepository.getCurrentUser(); attempts++ }
            when {
                user == null -> redirectToLogin()
                userRepository.getUserRoleFromDatabase(user.id) != "admin" -> {
                    startActivity(Intent(this@AdminDashboardActivity, DashboardActivity::class.java)); finish()
                }
                else -> {
                    val p = userRepository.getUserProfileFromDatabase(user.id)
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
        val u = userRepository.getCurrentUser() ?: return
        val p = userRepository.getUserProfileFromDatabase(u.id)
        adminName = p?.fullName ?: u.fullName
        storeName = p?.storeName?.takeIf { it.isNotEmpty() } ?: u.fullName
    }

    private fun buildState() = AdminDashboardState(
        adminName, storeName, currentDate, currentTime, users, isLoading, errorMessage,
        registeredCount, activeCount, totalTransactions, isAdmin, selectedTab,
        showUserDetailDialog, selectedUser, showArchiveConfirmDialog, showUnarchiveConfirmDialog,
        userToArchive, userToUnarchive
    )

    private fun buildActions() = AdminDashboardActions(
        items = AdminDashboardItemActions(
            onTabSelected = { selectedTab = it },
            onArchiveUser = { u ->
                if (u.role == "admin") Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                else { userToArchive = u; showArchiveConfirmDialog = true }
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
                    if (u.role == "admin") Toast.makeText(this, "❌ Cannot archive an admin account!", Toast.LENGTH_LONG).show()
                    else modifyUserStatus(u.id, archive = true)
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
            adminRepository.getAllUsers().onSuccess { users = it }.onFailure { errorMessage = it.message ?: "Failed to load users" }
            adminRepository.getRegisteredUsersCount().onSuccess { registeredCount = it }
            adminRepository.getActiveUsersCount().onSuccess { activeCount = it }
            adminRepository.getAllTransactionsForAdmin().onSuccess { totalTransactions = it.size }.onFailure { totalTransactions = 0 }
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
                    Toast.makeText(this@AdminDashboardActivity,
                        if (archive) "User archived successfully!" else "User unarchived successfully!", Toast.LENGTH_SHORT).show()
                    loadAdminData()
                },
                onFailure = {
                    Toast.makeText(this@AdminDashboardActivity,
                        "Failed to ${if (archive) "archive" else "unarchive"} user: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun performLogout() {
        lifecycleScope.launch {
            authRepository.signOut()
            startActivity(Intent(this@AdminDashboardActivity, LoginActivity::class.java)); finish()
        }
    }

    private fun redirectToLogin() {
        Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, LoginActivity::class.java)); finish()
    }

    override fun onResume() {
        super.onResume(); selectedTab = 0
        val (d, t) = adminNowDateTime(); currentDate = d; currentTime = t
        lifecycleScope.launch {
            val u = userRepository.getCurrentUser()
            when {
                u == null -> redirectToLogin()
                userRepository.getUserRoleFromDatabase(u.id) != "admin" -> {
                    startActivity(Intent(this@AdminDashboardActivity, DashboardActivity::class.java)); finish()
                }
            }
        }
    }
}