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
// BUNDLED CALLBACKS / STATE / CONFIG
// ============================================================

data class ProfileScreenCallbacks(
    val onBackClick: () -> Unit,
    val onChangePassword: () -> Unit,
    val onEditName: () -> Unit,
    val onLogout: () -> Unit,
    val onRetry: () -> Unit,
    val onTabSelected: (Int) -> Unit
)

/** Bundles the four UI state flags rendered by [ProfileScreenContent]. */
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

/** Bundles the visual configuration of a [PasswordField]. */
private data class PasswordFieldConfig(
    val value: String,
    val label: String,
    val visible: Boolean,
    val supportingText: (@Composable () -> Unit)? = null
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

        lifecycleScope.launch {
            var currentUser = repository.getCurrentUser()
            var attempts = 0
            while (currentUser == null && attempts < 5) {
                Log.d("ProfileActivity", "Attempt ${attempts + 1}: User is null, retrying...")
                delay(300)
                currentUser = repository.getCurrentUser()
                attempts++
            }

            if (currentUser != null) {
                Log.d("ProfileActivity", "User found: username=${currentUser.username}, role=${currentUser.role}")
                loadUserProfile(currentUser)
            } else {
                Log.e("ProfileActivity", "Current user is null after multiple attempts")
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@ProfileActivity, errorMessage, Toast.LENGTH_SHORT).show()
                navigateToLogin()
            }
        }

        setContent {
            CIOTRACKTheme {
                ProfileRootContent()
            }
        }
    }

    @Composable
    private fun ProfileRootContent() {
        val callbacks = ProfileScreenCallbacks(
            onBackClick = {
                setResult(RESULT_OK)
                finish()
            },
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
            state = ProfileScreenState(
                user = user,
                isLoading = isLoading,
                isLoggingOut = isLoggingOut,
                errorMessage = errorMessage
            ),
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
                name = newName,
                onNameChange = { newName = it },
                onConfirm = { updateProfileName() },
                onDismiss = {
                    showEditNameDialog = false
                    newName = user?.fullName ?: ""
                },
                isLoading = isLoading,
                isStoreName = user?.role == "store_owner"
            )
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
        if (form.currentPassword.isEmpty() || form.newPassword.isEmpty() || form.confirmPassword.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
            return
        }

        val validationError = validateNewPassword(form.newPassword)
        if (validationError != null) {
            Toast.makeText(this, validationError, Toast.LENGTH_LONG).show()
            return
        }

        if (form.newPassword != form.confirmPassword) {
            Toast.makeText(this, "Passwords do not match.", Toast.LENGTH_SHORT).show()
            return
        }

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

    private fun validateNewPassword(newPassword: String): String? {
        return when {
            newPassword.contains('*') -> "Password cannot contain the '*' character."
            newPassword.length < 8 -> "Password must be at least 8 characters."
            newPassword.none { it.isLetter() } -> "Password must contain at least 1 letter."
            newPassword.none { it.isDigit() } -> "Password must contain at least 1 number."
            newPassword.none { it in ALLOWED_SPECIAL_CHARS } ->
                "Password must contain at least 1 special character (!@#\$%^& etc.)."
            else -> null
        }
    }

    private fun mapPasswordError(error: Throwable?): String {
        val raw = error?.message ?: ""
        val lower = raw.lowercase()

        return when {
            lower.contains("current password") && lower.contains("incorrect") ->
                "Current password is incorrect."
            lower.contains("invalid") && lower.contains("password") ->
                "Current password is incorrect."
            lower.contains("same password") || lower.contains("must be different") ->
                "New password must be different from the current one."
            lower.contains("weak password") ->
                "Password is too weak. Use a stronger password."
            lower.contains("rate limit") || lower.contains("too many") ->
                "Too many attempts. Please try again later."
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

                    val refreshedUser = repository.getCurrentUser()
                    if (refreshedUser != null) loadUserProfile(refreshedUser)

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
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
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
// PROFILE SCREEN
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
        bottomBar = {
            if (!isAdmin) {
                ProfileBottomNav(selectedTab, callbacks.onTabSelected)
            }
        }
    ) { paddingValues ->
        ProfileScreenContent(
            state = state,
            paddingValues = paddingValues,
            callbacks = callbacks
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileTopBar(onBackClick: () -> Unit) {
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    TopAppBar(
        title = { Text("My Profile", fontWeight = FontWeight.Bold, color = onPrimaryColor) },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = onPrimaryColor)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
    )
}

@Composable
private fun ProfileBottomNav(selectedTab: Int, onTabSelected: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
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
}

@Composable
private fun ProfileScreenContent(
    state: ProfileScreenState,
    paddingValues: PaddingValues,
    callbacks: ProfileScreenCallbacks
) {
    val modifier = Modifier
        .fillMaxSize()
        .padding(paddingValues)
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
            Spacer(modifier = Modifier.height(16.dp))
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
            Text(
                "Error Loading Profile",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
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
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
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
        while (true) {
            delay(60000)
            currentDateTime.value = Date()
        }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gradientBrush = Brush.horizontalGradient(
        colors = if (isDark) {
            listOf(Color(0xFF0D47A1), Color(0xFF051E4A))
        } else {
            listOf(Color(0xFF1A73E8), Color(0xFF0D47A1))
        }
    )

    Box(modifier = Modifier.fillMaxWidth().height(180.dp).background(gradientBrush)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ProfileAvatar(user.fullName)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = user.fullName,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${dateFormat.format(currentDateTime.value)} at ${timeFormat.format(currentDateTime.value)}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f),
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ProfileAvatar(fullName: String) {
    Box(
        modifier = Modifier
            .size(100.dp)
            .shadow(elevation = 16.dp, shape = CircleShape, clip = false)
            .border(width = 4.dp, color = Color.White.copy(alpha = 0.3f), shape = CircleShape)
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(colors = listOf(Color(0xFFFF6B6B), Color(0xFFFFB74D)))
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = fullName.split(" ").take(2).joinToString("") { it.take(1) }.uppercase(),
            style = MaterialTheme.typography.displayLarge,
            color = Color.White,
            fontWeight = FontWeight.Bold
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
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Personal Information",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onEditName, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            InfoRow(
                icon = Icons.Default.Person,
                label = "Username",
                value = user.username,
                iconColor = MaterialTheme.colorScheme.primary
            )
            InfoRow(
                icon = Icons.Default.Email,
                label = "Email",
                value = user.email.ifEmpty { "No email set" },
                iconColor = Color(0xFF1E88E5)
            )
            InfoRow(
                icon = Icons.Default.Store,
                label = "Store Name",
                value = user.storeName.ifEmpty { user.fullName },
                iconColor = Color(0xFF43A047)
            )
            InfoRow(
                icon = Icons.Default.DateRange,
                label = "Member Since",
                value = formatMemberSince(user.createdAt, dateFormat),
                iconColor = Color(0xFFFF8F00)
            )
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
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                "Account Security",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            ActionItem(
                icon = Icons.Default.Lock,
                iconColor = Color(0xFFF57C00),
                title = "Change Password",
                subtitle = "Update your account password",
                onClick = onChangePassword
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            ActionItem(
                icon = Icons.AutoMirrored.Filled.Logout,
                iconColor = MaterialTheme.colorScheme.error,
                title = "Logout",
                subtitle = "Sign out of your account",
                onClick = onLogout,
                isDanger = true
            )
        }
    }
}

@Composable
private fun ProfileFooter() {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            "CIOTRACK v1.0.0",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
    }
}

// ============================================================
// SHARED ROW COMPOSABLES
// ============================================================

@Composable
fun InfoRow(icon: ImageVector, label: String, value: String, iconColor: Color) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = iconColor.copy(alpha = 0.15f), modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant, fontWeight = FontWeight.Medium)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = onSurfaceColor, fontWeight = FontWeight.Normal)
        }
    }
}

@Composable
fun ActionItem(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    isDanger: Boolean = false
) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val errorColor = MaterialTheme.colorScheme.error

    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = iconColor.copy(alpha = 0.15f), modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (isDanger) errorColor else iconColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (isDanger) errorColor else onSurfaceColor
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
    }
}

private fun Color.luminance(): Float {
    return (0.299f * red + 0.587f * green + 0.114f * blue)
}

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
    val canSubmit = !isLoading &&
            form.currentPassword.isNotBlank() &&
            isNewPasswordValid &&
            form.newPassword == form.confirmPassword

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { ChangePasswordDialogHeader() },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CurrentPasswordField(form, onFormChange)
                NewPasswordField(form, onFormChange, isNewPasswordValid)
                ConfirmPasswordField(form, onFormChange)
            }
        },
        confirmButton = {
            ChangePasswordConfirmButton(canSubmit, isLoading, onConfirm)
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun ChangePasswordDialogHeader() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = Color(0xFFF57C00).copy(alpha = 0.15f),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFFF57C00))
            }
        }
        Text(
            "Change Password",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun CurrentPasswordField(
    form: ChangePasswordForm,
    onFormChange: (ChangePasswordForm) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    PasswordField(
        config = PasswordFieldConfig(
            value = form.currentPassword,
            label = "Current Password",
            visible = visible
        ),
        onValueChange = { onFormChange(form.copy(currentPassword = it)) },
        onToggleVisible = { visible = !visible }
    )
}

@Composable
private fun NewPasswordField(
    form: ChangePasswordForm,
    onFormChange: (ChangePasswordForm) -> Unit,
    isNewPasswordValid: Boolean
) {
    var visible by remember { mutableStateOf(false) }
    PasswordField(
        config = PasswordFieldConfig(
            value = form.newPassword,
            label = "New Password (8+ chars, letter + number + symbol)",
            visible = visible,
            supportingText = if (form.newPassword.isNotEmpty()) {
                {
                    Text(
                        newPasswordHint(form.newPassword),
                        color = if (isNewPasswordValid) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else null
        ),
        onValueChange = { input ->
            if (!input.contains('*')) onFormChange(form.copy(newPassword = input))
        },
        onToggleVisible = { visible = !visible }
    )
}

@Composable
private fun ConfirmPasswordField(
    form: ChangePasswordForm,
    onFormChange: (ChangePasswordForm) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    PasswordField(
        config = PasswordFieldConfig(
            value = form.confirmPassword,
            label = "Confirm New Password",
            visible = visible,
            supportingText = if (form.confirmPassword.isNotEmpty() && form.newPassword.isNotEmpty()) {
                {
                    val match = form.newPassword == form.confirmPassword
                    Text(
                        if (match) "Passwords match." else "Passwords do not match.",
                        color = if (match) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else null
        ),
        onValueChange = { input ->
            if (!input.contains('*')) onFormChange(form.copy(confirmPassword = input))
        },
        onToggleVisible = { visible = !visible }
    )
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
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (config.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (config.visible) "Hide password" else "Show password",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        supportingText = config.supportingText
    )
}

@Composable
private fun ChangePasswordConfirmButton(canSubmit: Boolean, isLoading: Boolean, onConfirm: () -> Unit) {
    Button(
        onClick = onConfirm,
        enabled = canSubmit,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier.width(120.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text("Update")
        }
    }
}

private fun isNewPasswordStrong(newPassword: String): Boolean {
    return newPassword.length >= 8 &&
            newPassword.any { it.isLetter() } &&
            newPassword.any { it.isDigit() } &&
            newPassword.any { it in ALLOWED_SPECIAL_CHARS } &&
            !newPassword.contains('*')
}

private fun newPasswordHint(newPassword: String): String {
    return when {
        newPassword.contains('*') -> "Cannot contain *"
        newPassword.length < 8 -> "At least 8 characters"
        newPassword.none { it.isLetter() } -> "Add a letter"
        newPassword.none { it.isDigit() } -> "Add a number"
        newPassword.none { it in ALLOWED_SPECIAL_CHARS } -> "Add a special character"
        else -> "Password is strong ✅"
    }
}

// ============================================================
// EDIT NAME DIALOG
// ============================================================

@Composable
fun EditNameDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean,
    isStoreName: Boolean = false
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { EditNameDialogHeader(isStoreName) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                label = { Text(if (isStoreName) "Store Name" else "Name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
        },
        confirmButton = {
            EditNameConfirmButton(name, isLoading, onConfirm)
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun EditNameDialogHeader(isStoreName: Boolean) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val headerIcon = if (isStoreName) Icons.Default.Store else Icons.Default.Edit
    val dialogTitle = if (isStoreName) "Edit Store Name" else "Edit Name"

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(shape = CircleShape, color = primaryColor.copy(alpha = 0.15f), modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(headerIcon, contentDescription = null, tint = primaryColor)
            }
        }
        Text(
            dialogTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun EditNameConfirmButton(name: String, isLoading: Boolean, onConfirm: () -> Unit) {
    Button(
        onClick = onConfirm,
        enabled = !isLoading && name.isNotBlank(),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier.width(100.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text("Save")
        }
    }
}