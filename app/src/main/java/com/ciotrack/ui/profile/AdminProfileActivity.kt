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
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val ALLOWED_SPECIAL_CHARS = "!@#$%^&()_+-=[]{};':\",./<>?|\\`~"

// ============================================================
// BUNDLED CALLBACKS + STATE
// ============================================================

data class AdminProfileCallbacks(
    val onBackClick: () -> Unit,
    val onChangePassword: () -> Unit,
    val onLogout: () -> Unit,
    val onRetry: () -> Unit
)

data class AdminProfileState(
    val user: User?,
    val isLoading: Boolean,
    val isLoggingOut: Boolean,
    val errorMessage: String?
)

data class ChangePasswordDialogState(
    val currentPassword: String,
    val newPassword: String,
    val confirmPassword: String
)

data class ChangePasswordDialogCallbacks(
    val onCurrentPasswordChange: (String) -> Unit,
    val onNewPasswordChange: (String) -> Unit,
    val onConfirmPasswordChange: (String) -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit
)

private data class AdminActionConfig(
    val icon: ImageVector,
    val iconColor: Color,
    val title: String,
    val subtitle: String,
    val isDanger: Boolean = false
)

// ✅ FIXED: bundles AdminPasswordField's 6 params into 2 objects
private data class AdminPasswordFieldConfig(
    val value: String,
    val label: String,
    val visible: Boolean,
    val supportingText: (@Composable () -> Unit)? = null
)

private data class AdminPasswordFieldCallbacks(
    val onValueChange: (String) -> Unit,
    val onToggleVisible: () -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

class AdminProfileActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var user by mutableStateOf<User?>(null)
    private var isLoading by mutableStateOf(true)
    private var showPasswordDialog by mutableStateOf(false)
    private var passwordForm by mutableStateOf(ChangePasswordDialogState("", "", ""))
    private var isLoggingOut by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        loadInitialUser()

        setContent {
            CIOTRACKTheme {
                val callbacks = AdminProfileCallbacks(
                    onBackClick = { setResult(RESULT_OK); finish() },
                    onChangePassword = { showPasswordDialog = true },
                    onLogout = { performLogout() },
                    onRetry = {
                        lifecycleScope.launch {
                            val currentUser = repository.getCurrentUser()
                            if (currentUser != null) loadUserProfile(currentUser)
                        }
                    }
                )

                AdminProfileScreen(
                    state = AdminProfileState(user, isLoading, isLoggingOut, errorMessage),
                    callbacks = callbacks
                )

                if (showPasswordDialog) {
                    AdminChangePasswordDialog(
                        state = passwordForm,
                        callbacks = ChangePasswordDialogCallbacks(
                            onCurrentPasswordChange = { passwordForm = passwordForm.copy(currentPassword = it) },
                            onNewPasswordChange = { passwordForm = passwordForm.copy(newPassword = it) },
                            onConfirmPasswordChange = { passwordForm = passwordForm.copy(confirmPassword = it) },
                            onConfirm = { changePassword() },
                            onDismiss = {
                                showPasswordDialog = false
                                passwordForm = ChangePasswordDialogState("", "", "")
                            }
                        ),
                        isLoading = isLoading
                    )
                }
            }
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
                val role = repository.getUserRoleFromDatabase(currentUser.id)
                if (role != "admin") {
                    Toast.makeText(this@AdminProfileActivity, "Admin access required", Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    loadUserProfile(currentUser)
                }
            } else {
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@AdminProfileActivity, errorMessage, Toast.LENGTH_SHORT).show()
                navigateToLogin()
            }
        }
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
        val validationError = validatePasswordForm(form)
        if (validationError != null) {
            Toast.makeText(this, validationError, Toast.LENGTH_LONG).show()
            return
        }
        submitPasswordChange(form)
    }

    private fun validatePasswordForm(form: ChangePasswordDialogState): String? {
        return when {
            form.currentPassword.isEmpty() || form.newPassword.isEmpty() || form.confirmPassword.isEmpty() ->
                "Please fill in all fields."
            form.newPassword.contains('*') ->
                "Password cannot contain the '*' character."
            form.newPassword.length < 8 ->
                "Password must be at least 8 characters."
            form.newPassword.none { it.isLetter() } ->
                "Password must contain at least 1 letter."
            form.newPassword.none { it.isDigit() } ->
                "Password must contain at least 1 number."
            form.newPassword.none { it in ALLOWED_SPECIAL_CHARS } ->
                "Password must contain at least 1 special character (!@#\$%^& etc.)."
            form.newPassword != form.confirmPassword ->
                "Passwords do not match."
            else -> null
        }
    }

    private fun submitPasswordChange(form: ChangePasswordDialogState) {
        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.changePassword(form.currentPassword, form.newPassword)
                if (result.isSuccess) {
                    Toast.makeText(this@AdminProfileActivity, "Password updated successfully!", Toast.LENGTH_SHORT).show()
                    showPasswordDialog = false
                    passwordForm = ChangePasswordDialogState("", "", "")
                } else {
                    val error = result.exceptionOrNull()
                    Log.e("AdminProfileActivity", "Change password error: ${error?.message}", error)
                    Toast.makeText(this@AdminProfileActivity, mapPasswordError(error), Toast.LENGTH_LONG).show()
                }
            } finally {
                isLoading = false
            }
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

    @Suppress("TooGenericExceptionCaught")
    private fun performLogout() {
        isLoggingOut = true
        lifecycleScope.launch {
            try {
                repository.signOut()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AdminProfileActivity", "Sign out error: ${e.message}", e)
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
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminProfileScreen(
    state: AdminProfileState,
    callbacks: AdminProfileCallbacks
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { AdminProfileTopBar(callbacks.onBackClick) }
    ) { paddingValues ->
        when {
            state.isLoggingOut -> AdminCenteredState(paddingValues, "Logging out...")
            state.isLoading -> AdminCenteredState(paddingValues, "Loading profile...")
            state.errorMessage != null -> AdminErrorState(paddingValues, state.errorMessage, callbacks.onRetry)
            state.user != null -> AdminProfileBody(state.user, paddingValues, callbacks)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminProfileTopBar(onBackClick: () -> Unit) {
    TopAppBar(
        title = {
            Text("Admin Profile", fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary)
        },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                    tint = MaterialTheme.colorScheme.onPrimary)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF7B1FA2))
    )
}

@Composable
private fun AdminCenteredState(paddingValues: PaddingValues, message: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AdminErrorState(paddingValues: PaddingValues, message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Error Loading Profile", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(message, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text("Retry")
            }
        }
    }
}

// ============================================================
// PROFILE BODY
// ============================================================

@Composable
private fun AdminProfileBody(user: User, paddingValues: PaddingValues, callbacks: AdminProfileCallbacks) {
    Column(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
        AdminProfileHeader(user)

        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AdminInfoCard(user)
            AdminSecurityCard(callbacks)
            AdminFooter()
        }
    }
}

@Composable
private fun AdminProfileHeader(user: User) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }
    val timeFormat = remember { SimpleDateFormat("hh:mma", Locale.US) }
    val currentDateTime = remember { mutableStateOf(Date()) }

    LaunchedEffect(Unit) {
        while (true) { delay(60000); currentDateTime.value = Date() }
    }

    val isDark = MaterialTheme.colorScheme.background.customLuminance() < 0.5f
    val gradientBrush = Brush.horizontalGradient(
        colors = if (isDark) listOf(Color(0xFF4A148C), Color(0xFF1A0033))
        else listOf(Color(0xFF7B1FA2), Color(0xFF4A148C))
    )

    Box(Modifier.fillMaxWidth().height(200.dp).background(gradientBrush)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AdminAvatar(user.fullName)
            Spacer(Modifier.height(12.dp))
            Text(user.fullName, style = MaterialTheme.typography.headlineSmall,
                color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            AdminRoleBadge()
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
private fun AdminAvatar(fullName: String) {
    Box(
        modifier = Modifier
            .size(100.dp)
            .shadow(elevation = 16.dp, shape = CircleShape, clip = false)
            .border(width = 4.dp, color = Color.White.copy(alpha = 0.3f), shape = CircleShape)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(Color(0xFFBA68C8), Color(0xFF7B1FA2)))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = fullName.split(" ").take(2).joinToString("") { it.take(1) }.uppercase(),
            style = MaterialTheme.typography.displayLarge, color = Color.White, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AdminRoleBadge() {
    Surface(shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = 0.2f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.AdminPanelSettings, null, tint = Color.White,
                modifier = Modifier.size(14.dp))
            Text("SYSTEM ADMINISTRATOR", style = MaterialTheme.typography.bodySmall,
                color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AdminInfoCard(user: User) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Administrator Information", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(12.dp))
            AdminInfoRow(Icons.Default.Person, "Username", user.username, Color(0xFF7B1FA2))
            AdminInfoRow(Icons.Default.Email, "Email", user.email.ifEmpty { "No email set" }, Color(0xFF1E88E5))
            AdminInfoRow(Icons.Default.AdminPanelSettings, "Role", "Administrator", Color(0xFF7B1FA2))
            AdminInfoRow(
                Icons.Default.DateRange, "Admin Since",
                formatAdminSince(user.createdAt, dateFormat),
                Color(0xFFFF8F00)
            )
        }
    }
}

private fun formatAdminSince(createdAt: String, dateFormat: SimpleDateFormat): String {
    return try {
        dateFormat.format(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(createdAt) ?: Date()
        )
    } catch (_: java.text.ParseException) {
        createdAt.take(10)
    }
}

@Composable
private fun AdminSecurityCard(callbacks: AdminProfileCallbacks) {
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
            AdminActionItem(
                config = AdminActionConfig(
                    icon = Icons.Default.Lock,
                    iconColor = Color(0xFFF57C00),
                    title = "Change Password",
                    subtitle = "Update your admin password"
                ),
                onClick = callbacks.onChangePassword
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant)
            AdminActionItem(
                config = AdminActionConfig(
                    icon = Icons.AutoMirrored.Filled.Logout,
                    iconColor = MaterialTheme.colorScheme.error,
                    title = "Logout",
                    subtitle = "Sign out of your account",
                    isDanger = true
                ),
                onClick = callbacks.onLogout
            )
        }
    }
}

@Composable
private fun AdminFooter() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("CIOTRACK Admin v1.0.0", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
    }
}

// ============================================================
// REUSABLE ROWS
// ============================================================

@Composable
private fun AdminInfoRow(icon: ImageVector, label: String, value: String, iconColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Start,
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

@Composable
private fun AdminActionItem(config: AdminActionConfig, onClick: () -> Unit) {
    val errorColor = MaterialTheme.colorScheme.error
    val textColor = if (config.isDanger) errorColor else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Start,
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

// ============================================================
// CHANGE PASSWORD DIALOG
// ============================================================

@Composable
private fun AdminChangePasswordDialog(
    state: ChangePasswordDialogState,
    callbacks: ChangePasswordDialogCallbacks,
    isLoading: Boolean
) {
    var currentVisible by remember { mutableStateOf(false) }
    var newVisible by remember { mutableStateOf(false) }
    var confirmVisible by remember { mutableStateOf(false) }

    val isNewValid = remember(state.newPassword) { isPasswordStrong(state.newPassword) }
    val canSubmit = !isLoading && state.currentPassword.isNotBlank() &&
            isNewValid && state.newPassword == state.confirmPassword

    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = { ChangePasswordDialogHeader() },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // ✅ FIXED: AdminPasswordField now takes 2 params
                AdminPasswordField(
                    config = AdminPasswordFieldConfig(
                        value = state.currentPassword,
                        label = "Current Password",
                        visible = currentVisible
                    ),
                    callbacks = AdminPasswordFieldCallbacks(
                        onValueChange = callbacks.onCurrentPasswordChange,
                        onToggleVisible = { currentVisible = !currentVisible }
                    )
                )
                AdminPasswordField(
                    config = AdminPasswordFieldConfig(
                        value = state.newPassword,
                        label = "New Password (8+ chars, letter + number + symbol)",
                        visible = newVisible,
                        supportingText = if (state.newPassword.isNotEmpty()) {
                            {
                                Text(
                                    passwordHint(state.newPassword),
                                    color = if (isNewValid) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else null
                    ),
                    callbacks = AdminPasswordFieldCallbacks(
                        onValueChange = { input -> if (!input.contains('*')) callbacks.onNewPasswordChange(input) },
                        onToggleVisible = { newVisible = !newVisible }
                    )
                )
                AdminPasswordField(
                    config = AdminPasswordFieldConfig(
                        value = state.confirmPassword,
                        label = "Confirm New Password",
                        visible = confirmVisible,
                        supportingText = if (state.confirmPassword.isNotEmpty() && state.newPassword.isNotEmpty()) {
                            {
                                val match = state.newPassword == state.confirmPassword
                                Text(
                                    if (match) "Passwords match." else "Passwords do not match.",
                                    color = if (match) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else null
                    ),
                    callbacks = AdminPasswordFieldCallbacks(
                        onValueChange = { input -> if (!input.contains('*')) callbacks.onConfirmPasswordChange(input) },
                        onToggleVisible = { confirmVisible = !confirmVisible }
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = callbacks.onConfirm,
                enabled = canSubmit,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.width(120.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Text("Update")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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

// ✅ FIXED: 2 params (config + callbacks) instead of 6
@Composable
private fun AdminPasswordField(
    config: AdminPasswordFieldConfig,
    callbacks: AdminPasswordFieldCallbacks
) {
    OutlinedTextField(
        value = config.value,
        onValueChange = callbacks.onValueChange,
        label = { Text(config.label) },
        visualTransformation = if (config.visible) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        trailingIcon = {
            IconButton(onClick = callbacks.onToggleVisible) {
                Icon(
                    if (config.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    if (config.visible) "Hide password" else "Show password",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        supportingText = config.supportingText
    )
}

private fun isPasswordStrong(pwd: String): Boolean =
    pwd.length >= 8 && pwd.any { it.isLetter() } && pwd.any { it.isDigit() } &&
            pwd.any { it in ALLOWED_SPECIAL_CHARS } && !pwd.contains('*')

private fun passwordHint(pwd: String): String = when {
    pwd.contains('*') -> "Cannot contain *"
    pwd.length < 8 -> "At least 8 characters"
    pwd.none { it.isLetter() } -> "Add a letter"
    pwd.none { it.isDigit() } -> "Add a number"
    pwd.none { it in ALLOWED_SPECIAL_CHARS } -> "Add a special character"
    else -> "Password is strong ✅"
}

private fun Color.customLuminance(): Float =
    0.299f * red + 0.587f * green + 0.114f * blue