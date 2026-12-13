@file:Suppress("TooManyFunctions")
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
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

private const val ALLOWED_SPECIAL_CHARS = "!@#$%^&()_+-=[]{};':\",./<>?|\\`~"

data class AdminProfileCallbacks(
    val onBackClick: () -> Unit,
    val onChangePassword: () -> Unit,
    val onLogout: () -> Unit,
    val onRetry: () -> Unit
)

data class AdminProfileState(
    val user: User?, val isLoading: Boolean,
    val isLoggingOut: Boolean, val errorMessage: String?
)

data class ChangePasswordDialogState(
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmPassword: String = ""
)

data class ChangePasswordDialogCallbacks(
    val onCurrentPasswordChange: (String) -> Unit,
    val onNewPasswordChange: (String) -> Unit,
    val onConfirmPasswordChange: (String) -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit
)

private data class AdminPasswordFieldConfig(
    val value: String, val label: String, val visible: Boolean,
    val supportingText: (@Composable () -> Unit)? = null
)

private data class AdminPasswordFieldCallbacks(
    val onValueChange: (String) -> Unit,
    val onToggleVisible: () -> Unit
)

private data class AdminActionConfig(
    val icon: ImageVector, val iconColor: Color, val title: String,
    val subtitle: String, val isDanger: Boolean, val onClick: () -> Unit
)

private data class AdminPasswordFieldsInput(
    val state: ChangePasswordDialogState,
    val isNewValid: Boolean,
    val currentVisible: Boolean,
    val newVisible: Boolean,
    val confirmVisible: Boolean
)

private data class AdminPasswordFieldsCallbacks(
    val onToggleCurrent: () -> Unit,
    val onToggleNew: () -> Unit,
    val onToggleConfirm: () -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================
class AdminProfileActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var user by mutableStateOf<User?>(null)
    private var isLoading by mutableStateOf(true)
    private var showPasswordDialog by mutableStateOf(false)
    private var passwordForm by mutableStateOf(ChangePasswordDialogState())
    private var isLoggingOut by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        initializeSession()
        setContent {
            CIOTRACKTheme {
                AdminProfileScreen(
                    state = AdminProfileState(user, isLoading, isLoggingOut, errorMessage),
                    callbacks = buildCallbacks()
                )
                if (showPasswordDialog) {
                    AdminChangePasswordDialog(
                        state = passwordForm,
                        callbacks = ChangePasswordDialogCallbacks(
                            onCurrentPasswordChange = { passwordForm = passwordForm.copy(currentPassword = it) },
                            onNewPasswordChange = { passwordForm = passwordForm.copy(newPassword = it) },
                            onConfirmPasswordChange = { passwordForm = passwordForm.copy(confirmPassword = it) },
                            onConfirm = { validateThenChangePassword() },
                            onDismiss = { showPasswordDialog = false; passwordForm = ChangePasswordDialogState() }
                        ),
                        isLoading = isLoading
                    )
                }
            }
        }
    }

    private fun initializeSession() {
        lifecycleScope.launch {
            var currentUser = repository.getCurrentUser()
            var attempts = 0
            while (currentUser == null && attempts < 5) {
                delay(300); currentUser = repository.getCurrentUser(); attempts++
            }
            if (currentUser == null) {
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@AdminProfileActivity, errorMessage, Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@AdminProfileActivity, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            } else if (repository.getUserRoleFromDatabase(currentUser.id) != "admin") {
                Toast.makeText(this@AdminProfileActivity, "Admin access required", Toast.LENGTH_LONG).show()
                finish()
            } else {
                val profile = repository.getUserProfileFromDatabase(currentUser.id)
                user = if (profile != null) User(
                    id = currentUser.id, username = profile.username,
                    fullName = profile.fullName, storeName = profile.storeName,
                    email = profile.email, role = profile.role,
                    createdAt = profile.createdAt, lastLogin = currentUser.lastLogin
                ) else currentUser
                isLoading = false
            }
        }
    }

    private fun buildCallbacks() = AdminProfileCallbacks(
        onBackClick = { setResult(RESULT_OK); finish() },
        onChangePassword = { showPasswordDialog = true },
        onLogout = {
            isLoggingOut = true
            lifecycleScope.launch {
                try { repository.signOut() }
                catch (e: CancellationException) { throw e }
                catch (e: IOException) { Log.e("AdminProfile", "Logout IO error: ${e.message}", e) }
                catch (e: SecurityException) { Log.e("AdminProfile", "Logout security error: ${e.message}", e) }
                user = null
                startActivity(Intent(this@AdminProfileActivity, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            }
        },
        onRetry = {
            lifecycleScope.launch {
                repository.getCurrentUser()?.let { u ->
                    val p = repository.getUserProfileFromDatabase(u.id)
                    user = if (p != null) User(u.id, p.username, p.fullName, p.storeName, p.email, p.role, p.createdAt, u.lastLogin) else u
                }
            }
        }
    )

    private fun validateThenChangePassword() {
        val f = passwordForm
        val err = when {
            f.currentPassword.isEmpty() || f.newPassword.isEmpty() || f.confirmPassword.isEmpty() -> "Please fill in all fields."
            f.newPassword.contains('*') -> "Password cannot contain '*'."
            f.newPassword.length < 8 -> "Password must be at least 8 characters."
            f.newPassword.none { it.isLetter() } -> "Password must contain at least 1 letter."
            f.newPassword.none { it.isDigit() } -> "Password must contain at least 1 number."
            f.newPassword.none { it in ALLOWED_SPECIAL_CHARS } -> "Password must contain at least 1 special character."
            f.newPassword != f.confirmPassword -> "Passwords do not match."
            else -> null
        }
        if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); return }
        lifecycleScope.launch {
            isLoading = true
            try {
                val r = repository.changePassword(f.currentPassword, f.newPassword)
                if (r.isSuccess) {
                    Toast.makeText(this@AdminProfileActivity, "Password updated!", Toast.LENGTH_SHORT).show()
                    showPasswordDialog = false
                    passwordForm = ChangePasswordDialogState()
                } else {
                    val m = (r.exceptionOrNull()?.message ?: "").lowercase()
                    val msg = when {
                        m.contains("current password") -> "Current password is incorrect."
                        m.contains("same password") -> "New password must differ."
                        m.contains("weak") -> "Password too weak."
                        m.contains("rate limit") -> "Too many attempts."
                        m.contains("network") || m.contains("timeout") -> "No internet."
                        else -> "Failed to update password."
                    }
                    Toast.makeText(this@AdminProfileActivity, msg, Toast.LENGTH_LONG).show()
                }
            } finally { isLoading = false }
        }
    }

    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }
}

// ============================================================
// SCREEN
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminProfileScreen(state: AdminProfileState, callbacks: AdminProfileCallbacks) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Admin Profile", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF7B1FA2))
            )
        }
    ) { paddingValues ->
        when {
            state.isLoggingOut || state.isLoading -> Box(
                Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text(if (state.isLoggingOut) "Logging out..." else "Loading profile...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.errorMessage != null -> Box(
                Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
                    Text("Error Loading Profile", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(state.errorMessage, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    Button(onClick = callbacks.onRetry, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retry")
                    }
                }
            }
            state.user != null -> {
                Column(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
                    AdminProfileHeader(state.user)
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AdminBodyCards(state.user, callbacks)
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("CIOTRACK Admin v1.0.0", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================
// HEADER
// ============================================================
@Composable
private fun AdminProfileHeader(user: User) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }
    val timeFormat = remember { SimpleDateFormat("hh:mma", Locale.US) }
    val now = remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { delay(60000); now.value = Date() } }
    val bg = MaterialTheme.colorScheme.background
    val isDark = (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue) < 0.5f
    Box(
        Modifier.fillMaxWidth().height(200.dp).background(Brush.horizontalGradient(
            if (isDark) listOf(Color(0xFF4A148C), Color(0xFF1A0033))
            else listOf(Color(0xFF7B1FA2), Color(0xFF4A148C))
        ))
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(
                Modifier.size(100.dp).shadow(16.dp, CircleShape, false)
                    .border(4.dp, Color.White.copy(alpha = 0.3f), CircleShape).clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Color(0xFFBA68C8), Color(0xFF7B1FA2)))),
                contentAlignment = Alignment.Center
            ) {
                Text(user.fullName.split(" ").take(2).joinToString("") { it.take(1) }.uppercase(),
                    style = MaterialTheme.typography.displayLarge, color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            Text(user.fullName, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = 0.2f)) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AdminPanelSettings, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text("SYSTEM ADMINISTRATOR", style = MaterialTheme.typography.bodySmall, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("${dateFormat.format(now.value)} at ${timeFormat.format(now.value)}",
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f), fontWeight = FontWeight.Medium)
        }
    }
}

// ============================================================
// BODY CARDS — split into TWO composables to stay under 60 LOC each
// ============================================================

@Composable
private fun AdminBodyCards(user: User, callbacks: AdminProfileCallbacks) {
    AdminInfoCard(user)
    Spacer(Modifier.height(12.dp))
    AdminSecurityCard(callbacks)
}

@Composable
private fun AdminInfoCard(user: User) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }
    val adminSince = remember(user.createdAt) {
        try { dateFormat.format(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(user.createdAt) ?: Date()) }
        catch (_: java.text.ParseException) { user.createdAt.take(10) }
    }
    val rows = listOf(
        Triple(Icons.Default.Person, "Username", user.username) to Color(0xFF7B1FA2),
        Triple(Icons.Default.Email, "Email", user.email.ifEmpty { "No email set" }) to Color(0xFF1E88E5),
        Triple(Icons.Default.AdminPanelSettings, "Role", "Administrator") to Color(0xFF7B1FA2),
        Triple(Icons.Default.DateRange, "Admin Since", adminSince) to Color(0xFFFF8F00)
    )
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Administrator Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            rows.forEach { (t, color) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = color.copy(alpha = 0.15f), modifier = Modifier.size(40.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(t.first, null, tint = color, modifier = Modifier.size(22.dp)) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(t.second, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                        Text(t.third, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminSecurityCard(callbacks: AdminProfileCallbacks) {
    val errColor = MaterialTheme.colorScheme.error
    val actions = listOf(
        AdminActionConfig(Icons.Default.Lock, Color(0xFFF57C00),
            "Change Password", "Update your admin password", false, callbacks.onChangePassword),
        AdminActionConfig(Icons.AutoMirrored.Filled.Logout, errColor,
            "Logout", "Sign out of your account", true, callbacks.onLogout)
    )
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Account Security", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            actions.forEachIndexed { idx, cfg ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable { cfg.onClick() }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = cfg.iconColor.copy(alpha = 0.15f), modifier = Modifier.size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(cfg.icon, null, tint = if (cfg.isDanger) errColor else cfg.iconColor, modifier = Modifier.size(24.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cfg.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                            color = if (cfg.isDanger) errColor else MaterialTheme.colorScheme.onSurface)
                        Text(cfg.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                }
            }
        }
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
    val canSubmit = !isLoading && state.currentPassword.isNotBlank() && isNewValid && state.newPassword == state.confirmPassword

    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = Color(0xFFF57C00).copy(alpha = 0.15f), modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Lock, null, tint = Color(0xFFF57C00)) }
                }
                Text("Change Password", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            AdminPasswordColumn(
                input = AdminPasswordFieldsInput(
                    state = state,
                    isNewValid = isNewValid,
                    currentVisible = currentVisible,
                    newVisible = newVisible,
                    confirmVisible = confirmVisible
                ),
                callbacks = AdminPasswordFieldsCallbacks(
                    onToggleCurrent = { currentVisible = !currentVisible },
                    onToggleNew = { newVisible = !newVisible },
                    onToggleConfirm = { confirmVisible = !confirmVisible }
                ),
                onCurrentChange = callbacks.onCurrentPasswordChange,
                onNewChange = callbacks.onNewPasswordChange,
                onConfirmChange = callbacks.onConfirmPasswordChange
            )
        },
        confirmButton = {
            Button(onClick = callbacks.onConfirm, enabled = canSubmit, shape = RoundedCornerShape(12.dp), modifier = Modifier.width(120.dp)) {
                if (isLoading) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                else Text("Update")
            }
        },
        dismissButton = { TextButton(onClick = callbacks.onDismiss) { Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    )
}

@Composable
private fun AdminPasswordField(config: AdminPasswordFieldConfig, callbacks: AdminPasswordFieldCallbacks) {
    OutlinedTextField(
        value = config.value, onValueChange = callbacks.onValueChange, label = { Text(config.label) },
        visualTransformation = if (config.visible) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
        trailingIcon = {
            IconButton(onClick = callbacks.onToggleVisible) {
                Icon(if (config.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    if (config.visible) "Hide password" else "Show password",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        supportingText = config.supportingText
    )
}

@Composable
private fun AdminPasswordColumn(
    input: AdminPasswordFieldsInput,
    callbacks: AdminPasswordFieldsCallbacks,
    onCurrentChange: (String) -> Unit,
    onNewChange: (String) -> Unit,
    onConfirmChange: (String) -> Unit
) {
    val s = input.state
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdminPasswordField(
            config = AdminPasswordFieldConfig(s.currentPassword, "Current Password", input.currentVisible),
            callbacks = AdminPasswordFieldCallbacks(onCurrentChange, callbacks.onToggleCurrent)
        )
        AdminPasswordField(
            config = AdminPasswordFieldConfig(
                s.newPassword, "New Password (8+ chars, letter + number + symbol)", input.newVisible,
                if (s.newPassword.isNotEmpty()) {
                    { Text(passwordHint(s.newPassword),
                        color = if (input.isNewValid) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall) }
                } else null
            ),
            callbacks = AdminPasswordFieldCallbacks(
                { v -> if (!v.contains('*')) onNewChange(v) },
                callbacks.onToggleNew
            )
        )
        AdminPasswordField(
            config = AdminPasswordFieldConfig(
                s.confirmPassword, "Confirm New Password", input.confirmVisible,
                if (s.confirmPassword.isNotEmpty() && s.newPassword.isNotEmpty()) {
                    { val m = s.newPassword == s.confirmPassword
                        Text(if (m) "Passwords match." else "Passwords do not match.",
                            color = if (m) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall) }
                } else null
            ),
            callbacks = AdminPasswordFieldCallbacks(
                { v -> if (!v.contains('*')) onConfirmChange(v) },
                callbacks.onToggleConfirm
            )
        )
    }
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
    else -> "Password is strong "
}