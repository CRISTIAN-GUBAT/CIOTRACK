package com.ciotrack.ui.profile

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.history.TransactionHistoryActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

private val ALLOWED_SPECIAL_CHARS = "!@#$%^&()_+-=[]{};':\",./<>?|\\`~"

// ============================================================
// BUNDLED TYPES
// ============================================================

data class ProfileScreenCallbacks(
    val onBackClick: () -> Unit,
    val onChangePassword: () -> Unit,
    val onEditName: () -> Unit,
    val onLogout: () -> Unit,
    val onRetry: () -> Unit,
    val onTabSelected: (Int) -> Unit
)

data class ProfileScreenState(
    val user: User?,
    val isLoading: Boolean,
    val isLoggingOut: Boolean,
    val errorMessage: String?
)

data class ChangePasswordForm(
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmPassword: String = ""
)

private data class PasswordFieldConfig(
    val value: String,
    val label: String,
    val visible: Boolean,
    val supportingText: (@Composable () -> Unit)? = null
)

/** ✅ FIXED: bundles EditNameDialog's 6 params into a config + callbacks. */
data class EditNameDialogConfig(
    val name: String,
    val isLoading: Boolean,
    val isStoreName: Boolean
)

data class EditNameDialogCallbacks(
    val onNameChange: (String) -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit
)

/** ✅ FIXED: bundles ActionItem's 6 params into a config. */
data class ActionItemConfig(
    val icon: ImageVector,
    val iconColor: Color,
    val title: String,
    val subtitle: String,
    val isDanger: Boolean = false
)

// ============================================================
// ACTIVITY
// ============================================================

class ProfileActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var user by mutableStateOf<User?>(null)
    private var isLoading by mutableStateOf(true)
    private var showPasswordDialog by mutableStateOf(false)
    private var showEditNameDialog by mutableStateOf(false)
    private var newName by mutableStateOf("")
    private var passwordForm by mutableStateOf(ChangePasswordForm())
    private var isLoggingOut by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var selectedTab by mutableStateOf(4)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        loadInitialUser()

        setContent {
            CIOTRACKTheme { ProfileRootContent() }
        }
    }

    @Composable
    private fun ProfileRootContent() {
        val callbacks = ProfileScreenCallbacks(
            onBackClick = { setResult(RESULT_OK); finish() },
            onChangePassword = { showPasswordDialog = true },
            onEditName = {
                newName = user?.fullName ?: ""
                showEditNameDialog = true
            },
            onLogout = { performLogout() },
            onRetry = {
                lifecycleScope.launch {
                    val currentUser = repository.getCurrentUser()
                    if (currentUser != null) loadUserProfile(currentUser)
                }
            },
            onTabSelected = { tab -> handleTabSelection(tab) }
        )

        ProfileScreen(
            state = ProfileScreenState(user, isLoading, isLoggingOut, errorMessage),
            selectedTab = selectedTab,
            callbacks = callbacks
        )

        if (showPasswordDialog) {
            ChangePasswordDialog(
                form = passwordForm,
                onFormChange = { passwordForm = it },
                onConfirm = { changePassword() },
                onDismiss = {
                    showPasswordDialog = false
                    passwordForm = ChangePasswordForm()
                },
                isLoading = isLoading
            )
        }

        if (showEditNameDialog) {
            EditNameDialog(
                config = EditNameDialogConfig(
                    name = newName,
                    isLoading = isLoading,
                    isStoreName = user?.role == "store_owner"
                ),
                callbacks = EditNameDialogCallbacks(
                    onNameChange = { newName = it },
                    onConfirm = { updateProfileName() },
                    onDismiss = {
                        showEditNameDialog = false
                        newName = user?.fullName ?: ""
                    }
                )
            )
        }
    }

    private fun loadInitialUser() {
        lifecycleScope.launch {
            var currentUser = repository.getCurrentUser()
            var attempts = 0
            while (currentUser == null && attempts < 5) {
                delay(300)
                currentUser = repository.getCurrentUser()
                attempts++
            }

            if (currentUser != null) {
                loadUserProfile(currentUser)
            } else {
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@ProfileActivity, errorMessage, Toast.LENGTH_SHORT).show()
                navigateToLogin()
            }
        }
    }

    private fun handleTabSelection(tab: Int) {
        if (tab == selectedTab) return
        selectedTab = tab
        when (tab) {
            0 -> navigateTo(DashboardActivity::class.java)
            1 -> navigateTo(CaptureActivity::class.java)
            2 -> navigateTo(TransactionHistoryActivity::class.java)
            3 -> navigateTo(AccountManagementActivity::class.java)
        }
    }

    private fun navigateTo(activityClass: Class<*>) {
        val intent = Intent(this, activityClass)
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private suspend fun loadUserProfile(currentUser: User) {
        isLoading = true
        errorMessage = null

        val profile = repository.getUserProfileFromDatabase(currentUser.id)
        user = if (profile != null) {
            User(
                id = currentUser.id,
                username = profile.username,
                fullName = profile.fullName,
                storeName = profile.storeName,
                email = profile.email,
                role = profile.role,
                createdAt = profile.createdAt,
                lastLogin = currentUser.lastLogin
            )
        } else {
            currentUser
        }
        isLoading = false
    }

    private fun changePassword() {
        val form = passwordForm
        val validationError = validateNewPasswordForm(form)
        if (validationError != null) {
            Toast.makeText(this, validationError, Toast.LENGTH_LONG).show()
            return
        }
        submitPasswordChange(form)
    }

    private fun validateNewPasswordForm(form: ChangePasswordForm): String? = when {
        form.currentPassword.isEmpty() || form.newPassword.isEmpty() || form.confirmPassword.isEmpty() ->
            "Please fill in all fields."
        form.newPassword.contains('*') -> "Password cannot contain the '*' character."
        form.newPassword.length < 8 -> "Password must be at least 8 characters."
        form.newPassword.none { it.isLetter() } -> "Password must contain at least 1 letter."
        form.newPassword.none { it.isDigit() } -> "Password must contain at least 1 number."
        form.newPassword.none { it in ALLOWED_SPECIAL_CHARS } ->
            "Password must contain at least 1 special character (!@#\$%^& etc.)."
        form.newPassword != form.confirmPassword -> "Passwords do not match."
        else -> null
    }

    private fun submitPasswordChange(form: ChangePasswordForm) {
        lifecycleScope.launch {
            isLoading = true
            val result = repository.changePassword(form.currentPassword, form.newPassword)
            if (result.isSuccess) {
                Toast.makeText(this@ProfileActivity, "Password updated successfully!", Toast.LENGTH_SHORT).show()
                showPasswordDialog = false
                passwordForm = ChangePasswordForm()
            } else {
                val error = result.exceptionOrNull()
                Log.e("ProfileActivity", "Change password error: ${error?.message}", error)
                Toast.makeText(this@ProfileActivity, mapPasswordError(error), Toast.LENGTH_LONG).show()
            }
            isLoading = false
        }
    }

    private fun mapPasswordError(error: Throwable?): String {
        val lower = (error?.message ?: "").lowercase()
        return when {
            lower.contains("current password") && lower.contains("incorrect") -> "Current password is incorrect."
            lower.contains("invalid") && lower.contains("password") -> "Current password is incorrect."
            lower.contains("same password") || lower.contains("must be different") ->
                "New password must be different from the current one."
            lower.contains("weak password") -> "Password is too weak. Use a stronger password."
            lower.contains("rate limit") || lower.contains("too many") -> "Too many attempts. Please try again later."
            lower.contains("network") || lower.contains("timeout") || lower.contains("connection") ->
                "No internet connection. Please check your network."
            else -> "Failed to update password. Please try again."
        }
    }

    private fun updateProfileName() {
        if (newName.isEmpty()) {
            Toast.makeText(this, "Name cannot be empty.", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            val currentUser = user
            if (currentUser != null) {
                val result = repository.updateProfileName(currentUser.id, newName)
                if (result.isSuccess) {
                    Toast.makeText(this@ProfileActivity, "Name updated successfully!", Toast.LENGTH_SHORT).show()
                    showEditNameDialog = false
                    val refreshed = repository.getCurrentUser()
                    if (refreshed != null) loadUserProfile(refreshed)
                    setResult(RESULT_OK)
                } else {
                    Toast.makeText(this@ProfileActivity, "Failed to update name. Please try again.", Toast.LENGTH_SHORT).show()
                }
            }
            isLoading = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun performLogout() {
        isLoggingOut = true
        lifecycleScope.launch {
            try {
                repository.signOut()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ProfileActivity", "Sign out error: ${e.message}", e)
            }
            user = null
            navigateToLogin()
        }
    }

    private fun navigateToLogin() {
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 4
    }
}

// ============================================================
// SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    state: ProfileScreenState,
    selectedTab: Int,
    callbacks: ProfileScreenCallbacks
) {
    val isAdmin = state.user?.role == "admin"

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { ProfileTopBar(callbacks.onBackClick) },
        bottomBar = { if (!isAdmin) ProfileBottomNav(selectedTab, callbacks.onTabSelected) }
    ) { paddingValues ->
        ProfileScreenContent(state, paddingValues, callbacks)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileTopBar(onBackClick: () -> Unit) {
    TopAppBar(
        title = { Text("My Profile", fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimary) },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                    tint = MaterialTheme.colorScheme.onPrimary)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun ProfileBottomNav(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            icon = { Icon(Icons.Default.Home, "Dashboard") },
            label = { Text("Dashboard") },
            selected = selectedTab == 0, onClick = { onTabSelected(0) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.Add, "Capture") },
            label = { Text("Capture") },
            selected = selectedTab == 1, onClick = { onTabSelected(1) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.AutoMirrored.Filled.List, "History") },
            label = { Text("History") },
            selected = selectedTab == 2, onClick = { onTabSelected(2) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.AccountBox, "Accounts") },
            label = { Text("Accounts") },
            selected = selectedTab == 3, onClick = { onTabSelected(3) }
        )
        NavigationBarItem(
            icon = { Icon(Icons.Default.Person, "Profile") },
            label = { Text("Profile") },
            selected = selectedTab == 4, onClick = { onTabSelected(4) }
        )
    }
}

@Composable
private fun ProfileScreenContent(
    state: ProfileScreenState,
    paddingValues: PaddingValues,
    callbacks: ProfileScreenCallbacks
) {
    val modifier = Modifier.fillMaxSize().padding(paddingValues)
        .background(MaterialTheme.colorScheme.background)

    when {
        state.isLoggingOut -> ProfileCenteredState(modifier, "Logging out...")
        state.isLoading -> ProfileCenteredState(modifier, "Loading profile...")
        state.errorMessage != null -> ProfileErrorState(modifier, state.errorMessage, callbacks.onRetry)
        state.user != null -> ProfileBody(state.user, modifier, callbacks)
        else -> ProfileCenteredState(modifier, "Loading...")
    }
}

@Composable
private fun ProfileCenteredState(modifier: Modifier, message: String) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProfileErrorState(modifier: Modifier, errorMessage: String, onRetry: () -> Unit) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Error Loading Profile", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(errorMessage, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text("Retry")
            }
        }
    }
}

@Composable
private fun ProfileBody(user: User, modifier: Modifier, callbacks: ProfileScreenCallbacks) {
    Column(modifier = modifier) {
        ProfileHeader(user)
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProfileInfoCard(user, callbacks.onEditName)
            ProfileSecurityCard(callbacks.onChangePassword, callbacks.onLogout)
            ProfileFooter()
        }
    }
}

@Composable
private fun ProfileHeader(user: User) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }
    val timeFormat = remember { SimpleDateFormat("hh:mma", Locale.US) }
    val currentDateTime = remember { mutableStateOf(Date()) }

    LaunchedEffect(Unit) {
        while (true) { delay(60000); currentDateTime.value = Date() }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gradientBrush = Brush.horizontalGradient(
        colors = if (isDark) listOf(Color(0xFF0D47A1), Color(0xFF051E4A))
        else listOf(Color(0xFF1A73E8), Color(0xFF0D47A1))
    )

    Box(Modifier.fillMaxWidth().height(180.dp).background(gradientBrush)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ProfileAvatar(user.fullName)
            Spacer(Modifier.height(12.dp))
            Text(user.fullName, style = MaterialTheme.typography.headlineSmall,
                color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "${dateFormat.format(currentDateTime.value)} at ${timeFormat.format(currentDateTime.value)}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f), fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ProfileAvatar(fullName: String) {
    Box(
        modifier = Modifier.size(100.dp)
            .shadow(16.dp, CircleShape, clip = false)
            .border(4.dp, Color.White.copy(alpha = 0.3f), CircleShape)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(Color(0xFFFF6B6B), Color(0xFFFFB74D)))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            fullName.split(" ").take(2).joinToString("") { it.take(1) }.uppercase(),
            style = MaterialTheme.typography.displayLarge, color = Color.White, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ProfileInfoCard(user: User, onEditName: () -> Unit) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Personal Information", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                IconButton(onClick = onEditName, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Edit, "Edit",
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Default.Person, "Username", user.username, MaterialTheme.colorScheme.primary)
            InfoRow(Icons.Default.Email, "Email", user.email.ifEmpty { "No email set" }, Color(0xFF1E88E5))
            InfoRow(Icons.Default.Store, "Store Name", user.storeName.ifEmpty { user.fullName }, Color(0xFF43A047))
            InfoRow(Icons.Default.DateRange, "Member Since",
                formatMemberSince(user.createdAt, dateFormat), Color(0xFFFF8F00))
        }
    }
}

private fun formatMemberSince(createdAt: String, dateFormat: SimpleDateFormat): String {
    return try {
        dateFormat.format(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(createdAt) ?: Date()
        )
    } catch (_: ParseException) {
        createdAt.take(10)
    }
}

@Composable
private fun ProfileSecurityCard(onChangePassword: () -> Unit, onLogout: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Account Security", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(8.dp))
            // ✅ FIXED: uses config bundle
            ActionItem(
                config = ActionItemConfig(
                    icon = Icons.Default.Lock,
                    iconColor = Color(0xFFF57C00),
                    title = "Change Password",
                    subtitle = "Update your account password"
                ),
                onClick = onChangePassword
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant)
            ActionItem(
                config = ActionItemConfig(
                    icon = Icons.AutoMirrored.Filled.Logout,
                    iconColor = MaterialTheme.colorScheme.error,
                    title = "Logout",
                    subtitle = "Sign out of your account",
                    isDanger = true
                ),
                onClick = onLogout
            )
        }
    }
}

@Composable
private fun ProfileFooter() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("CIOTRACK v1.0.0", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
    }
}

// ============================================================
// SHARED ROW COMPOSABLES
// ============================================================

@Composable
fun InfoRow(icon: ImageVector, label: String, value: String, iconColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = iconColor.copy(alpha = 0.15f), modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = iconColor, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            Text(value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

// ✅ FIXED: takes 2 params (config + onClick) instead of 6
@Composable
fun ActionItem(config: ActionItemConfig, onClick: () -> Unit) {
    val errorColor = MaterialTheme.colorScheme.error
    val textColor = if (config.isDanger) errorColor else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = config.iconColor.copy(alpha = 0.15f), modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(config.icon, null,
                    tint = if (config.isDanger) errorColor else config.iconColor,
                    modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(config.title, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, color = textColor)
            Text(config.subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
    }
}

private fun Color.luminance(): Float =
    0.299f * red + 0.587f * green + 0.114f * blue

// ============================================================
// CHANGE PASSWORD DIALOG
// ============================================================

@Composable
fun ChangePasswordDialog(
    form: ChangePasswordForm,
    onFormChange: (ChangePasswordForm) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean
) {
    val isNewPasswordValid = remember(form.newPassword) { isNewPasswordStrong(form.newPassword) }
    val canSubmit = !isLoading && form.currentPassword.isNotBlank() &&
            isNewPasswordValid && form.newPassword == form.confirmPassword

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { ChangePasswordDialogHeader() },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PasswordField(
                    config = PasswordFieldConfig(form.currentPassword, "Current Password", false),
                    onValueChange = { onFormChange(form.copy(currentPassword = it)) },
                    onToggleVisible = {}
                )
                PasswordField(
                    config = PasswordFieldConfig(form.newPassword, "New Password (8+ chars, letter + number + symbol)", false),
                    onValueChange = { if (!it.contains('*')) onFormChange(form.copy(newPassword = it)) },
                    onToggleVisible = {}
                )
                PasswordField(
                    config = PasswordFieldConfig(form.confirmPassword, "Confirm New Password", false),
                    onValueChange = { if (!it.contains('*')) onFormChange(form.copy(confirmPassword = it)) },
                    onToggleVisible = {}
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = canSubmit, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.width(120.dp)) {
                if (isLoading) CircularProgressIndicator(modifier = Modifier.size(20.dp))
                else Text("Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ChangePasswordDialogHeader() {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = Color(0xFFF57C00).copy(alpha = 0.15f),
            modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Lock, null, tint = Color(0xFFF57C00))
            }
        }
        Text("Change Password", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PasswordField(
    config: PasswordFieldConfig,
    onValueChange: (String) -> Unit,
    onToggleVisible: () -> Unit
) {
    OutlinedTextField(
        value = config.value,
        onValueChange = onValueChange,
        label = { Text(config.label) },
        visualTransformation = if (config.visible) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        supportingText = config.supportingText
    )
}

private fun isNewPasswordStrong(pwd: String): Boolean =
    pwd.length >= 8 && pwd.any { it.isLetter() } && pwd.any { it.isDigit() } &&
            pwd.any { it in ALLOWED_SPECIAL_CHARS } && !pwd.contains('*')

// ============================================================
// EDIT NAME DIALOG — 2 params (config + callbacks)
// ============================================================

@Composable
fun EditNameDialog(
    config: EditNameDialogConfig,
    callbacks: EditNameDialogCallbacks
) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { EditNameDialogHeader(config.isStoreName) },
        text = {
            OutlinedTextField(
                value = config.name,
                onValueChange = callbacks.onNameChange,
                label = { Text(if (config.isStoreName) "Store Name" else "Name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
        },
        confirmButton = {
            Button(
                onClick = callbacks.onConfirm,
                enabled = !config.isLoading && config.name.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.width(100.dp)
            ) {
                if (config.isLoading) CircularProgressIndicator(modifier = Modifier.size(20.dp))
                else Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun EditNameDialogHeader(isStoreName: Boolean) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val icon = if (isStoreName) Icons.Default.Store else Icons.Default.Edit
    val title = if (isStoreName) "Edit Store Name" else "Edit Name"

    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = primaryColor.copy(alpha = 0.15f),
            modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = primaryColor)
            }
        }
        Text(title, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}