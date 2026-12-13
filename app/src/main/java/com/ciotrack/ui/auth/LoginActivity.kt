package com.ciotrack.ui.auth

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.admin.AdminDashboardActivity
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

// ============================================================
// LOGIN FIELD BUNDLES
// ============================================================

data class LoginFieldConfig(
    val value: String,
    val label: String,
    val placeholder: String,
    val enabled: Boolean,
    val isPassword: Boolean = false,
    val passwordVisible: Boolean = false
)

data class LoginFieldCallbacks(
    val onChange: (String) -> Unit,
    val onToggleVisibility: () -> Unit = {}
)

/** State bundle for LoginFieldsSection (username, password, loading, visibility). */
data class LoginFieldsState(
    val username: String,
    val password: String,
    val isLoading: Boolean,
    val passwordVisible: Boolean
)

/** Callback bundle for LoginFieldsSection. */
data class LoginFieldsCallbacks(
    val onUsernameChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onToggleVisibility: () -> Unit
)

// ============================================================
// LOGIN ACTIVITY
// ============================================================

class LoginActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var isNavigating = false
    private var prefilledUsername: String? = null
    private var showForgotPasswordDialog by mutableStateOf(false)

    private val SESSION_DURATION_MS = 24L * 60L * 60L * 1000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        prefilledUsername = intent.getStringExtra("registered_username")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { moveTaskToBack(true) }
        })

        checkExistingSession()

        setContent {
            CIOTRACKTheme {
                LoginScreen(
                    initialUsername = prefilledUsername ?: "",
                    onLoginClick = { username, password, onComplete -> performLogin(username, password, onComplete) },
                    onRegisterClick = { startActivity(Intent(this, RegisterActivity::class.java)) },
                    onForgotPasswordClick = { showForgotPasswordDialog = true }
                )
                if (showForgotPasswordDialog) {
                    ForgotPasswordDialog(
                        onDismiss = { showForgotPasswordDialog = false },
                        onSendOtp = { email -> handleSendOtp(email) }
                    )
                }
            }
        }
    }

    private fun checkExistingSession() {
        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            if (user != null && !isNavigating) handleExistingUser(user)
        }
    }

    private suspend fun handleExistingUser(user: User) {
        if (user.role == "archived") { repository.signOut(); return }
        val loggedInAt = sessionPrefs().getLong("logged_in_at", 0L)
        val now = System.currentTimeMillis()
        val sessionExpired = loggedInAt != 0L && (now - loggedInAt) >= SESSION_DURATION_MS
        if (sessionExpired) {
            repository.signOut()
            sessionPrefs().edit().remove("logged_in_at").apply()
            return
        }
        isNavigating = true
        navigateToRoleBasedDashboard(user.role, isFirstLogin = false)
    }

    private fun handleSendOtp(email: String) {
        showForgotPasswordDialog = false
        lifecycleScope.launch {
            val result = repository.sendPasswordResetOtp(email)
            if (result.isSuccess) {
                Toast.makeText(this@LoginActivity, "Reset code sent to $email. Check your inbox.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this@LoginActivity, VerifyOtpActivity::class.java).apply {
                    putExtra("email", email); putExtra("mode", "reset")
                })
            } else {
                Toast.makeText(this@LoginActivity, mapLoginError(result.exceptionOrNull()), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun performLogin(username: String, password: String, onComplete: () -> Unit) {
        if (isNavigating) { onComplete(); return }
        if (!validateLoginInput(username, password)) { onComplete(); return }
        val exactUsername = username.trim()
        lifecycleScope.launch {
            try {
                val result = repository.signIn(exactUsername, password)
                if (result.isSuccess) handleLoginSuccess(result.getOrNull(), onComplete)
                else {
                    val error = result.exceptionOrNull()
                    Log.e("LoginActivity", "Login error: ${error?.message}", error)
                    Toast.makeText(this@LoginActivity, mapLoginError(error), Toast.LENGTH_LONG).show()
                    onComplete()
                }
            } catch (e: IOException) {
                Log.e("LoginActivity", "IO Exception: ${e.message}", e)
                Toast.makeText(this@LoginActivity, mapLoginError(e), Toast.LENGTH_LONG).show(); onComplete()
            } catch (e: SecurityException) {
                Log.e("LoginActivity", "Security Exception: ${e.message}", e)
                Toast.makeText(this@LoginActivity, mapLoginError(e), Toast.LENGTH_LONG).show(); onComplete()
            }
        }
    }

    private fun validateLoginInput(username: String, password: String): Boolean {
        val error: String? = when {
            username.isEmpty() || password.isEmpty() -> "Please fill in all fields."
            username.contains("@") -> "Please enter your username, not your email."
            username.contains(" ") -> "Username cannot contain spaces."
            else -> null
        }
        if (error != null) { Toast.makeText(this, error, Toast.LENGTH_LONG).show(); return false }
        return true
    }

    private suspend fun handleLoginSuccess(user: User?, onComplete: () -> Unit) {
        if (user == null) {
            Toast.makeText(this@LoginActivity, "Login failed. Please try again.", Toast.LENGTH_LONG).show()
            onComplete(); return
        }
        val isFirstLogin = !sessionPrefs().getBoolean("has_logged_in_${user.username}", false)
        val greeting = if (isFirstLogin) "Welcome, ${user.username}!" else "Welcome back, ${user.username}!"
        Toast.makeText(this@LoginActivity, greeting, Toast.LENGTH_SHORT).show()
        sessionPrefs().edit()
            .putBoolean("has_logged_in_${user.username}", true)
            .putLong("logged_in_at", System.currentTimeMillis())
            .apply()
        isNavigating = true
        delay(300)
        onComplete()
        navigateToRoleBasedDashboard(user.role, isFirstLogin)
    }

    private fun mapLoginError(error: Throwable?): String {
        val lower = (error?.message ?: "").lowercase()
        if (error is UnknownHostException) return "No internet connection. Please check your network."
        if (error is ConnectException) return "Cannot connect to server. Please try again later."
        if (error is SocketTimeoutException) return "Connection timed out. Please try again."
        if (error is SSLException) return "Secure connection failed. Please try again."
        if (error is IOException) return "No internet connection. Please check your network."
        if (NetworkErrorKeywords.any { lower.contains(it) }) return "No internet connection. Please check your network."
        if (InvalidCredentialsKeywords.any { lower.contains(it) }) return "Invalid username or password."
        if (ParseErrorKeywords.any { lower.contains(it) }) return "Invalid username or password."
        if (lower.contains("archived") || lower.contains("disabled")) return "Account archived. Please contact admin."
        if (lower.contains("verify") || lower.contains("confirm")) return "Please verify your email before signing in."
        if (lower.contains("rate limit") || lower.contains("too many")) return "Too many attempts. Please try again later."
        return "Something went wrong. Please try again."
    }

    private fun navigateToRoleBasedDashboard(role: String, isFirstLogin: Boolean = false) {
        if (role == "archived") {
            Toast.makeText(this, "Account archived. Please contact admin.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = if (role == "admin") Intent(this, AdminDashboardActivity::class.java)
        else Intent(this, DashboardActivity::class.java)
        intent.putExtra("is_first_login", isFirstLogin)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        startActivity(intent)
        finish()
    }

    private fun sessionPrefs() = getSharedPreferences("ciotrack_session", MODE_PRIVATE)

    companion object {
        private val NetworkErrorKeywords = listOf(
            "unable to resolve host", "no address associated", "network is unreachable",
            "failed to connect", "timeout", "timed out", "connection refused",
            "connection reset", "network error", "unknownhost", "socket", "internet"
        )
        private val InvalidCredentialsKeywords = listOf(
            "invalid", "incorrect", "unauthorized", "wrong", "credentials",
            "401", "invalid_grant", "invalid login", "invalid password",
            "user not found", "email not confirmed"
        )
        private val ParseErrorKeywords = listOf(
            "unexpected token", "syntaxerror", "json", "parse", "end of input"
        )
    }
}

// ============================================================
// LOGIN SCREEN
// ============================================================

@Composable
fun LoginScreen(
    initialUsername: String = "",
    onLoginClick: (String, String, () -> Unit) -> Unit,
    onRegisterClick: () -> Unit,
    onForgotPasswordClick: () -> Unit
) {
    var username by rememberSaveable { mutableStateOf(initialUsername) }
    var password by rememberSaveable { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            LoginHeader()
            Spacer(Modifier.height(32.dp))
            LoginFieldsSection(
                state = LoginFieldsState(
                    username = username,
                    password = password,
                    isLoading = isLoading,
                    passwordVisible = passwordVisible
                ),
                callbacks = LoginFieldsCallbacks(
                    onUsernameChange = { username = it },
                    onPasswordChange = { password = it },
                    onToggleVisibility = { passwordVisible = !passwordVisible }
                )
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onForgotPasswordClick, enabled = !isLoading) {
                    Text("Forgot Password?", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(16.dp))
            LoginSubmitButton(isLoading) {
                if (!isLoading) {
                    isLoading = true
                    onLoginClick(username, password) { isLoading = false }
                }
            }
            Spacer(Modifier.height(16.dp))
            LoginRegisterRow(isLoading, onRegisterClick)
        }
    }
}

@Composable
private fun LoginHeader() {
    AdaptiveLogo(modifier = Modifier.width(220.dp).height(90.dp))
    Spacer(Modifier.height(16.dp))
    Text("E-Wallet Transaction Management", style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ============================================================
// LoginFieldsSection — now 2 parameters (state + callbacks)
// ============================================================

@Composable
private fun LoginFieldsSection(
    state: LoginFieldsState,
    callbacks: LoginFieldsCallbacks
) {
    LoginField(
        config = LoginFieldConfig(
            value = state.username,
            label = "Username",
            placeholder = "Enter your username",
            enabled = !state.isLoading
        ),
        callbacks = LoginFieldCallbacks(onChange = callbacks.onUsernameChange)
    )
    Spacer(Modifier.height(16.dp))
    LoginField(
        config = LoginFieldConfig(
            value = state.password,
            label = "Password",
            placeholder = "Enter your password",
            enabled = !state.isLoading,
            isPassword = true,
            passwordVisible = state.passwordVisible
        ),
        callbacks = LoginFieldCallbacks(
            onChange = callbacks.onPasswordChange,
            onToggleVisibility = callbacks.onToggleVisibility
        )
    )
}

@Composable
private fun LoginRegisterRow(isLoading: Boolean, onRegisterClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Don't have an account?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onRegisterClick, enabled = !isLoading) {
            Text("Sign Up", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun LoginField(config: LoginFieldConfig, callbacks: LoginFieldCallbacks) {
    OutlinedTextField(
        value = config.value, onValueChange = callbacks.onChange,
        label = { Text(config.label) }, placeholder = { Text(config.placeholder) },
        visualTransformation = if (config.isPassword && !config.passwordVisible)
            PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (config.isPassword) KeyboardType.Password else KeyboardType.Text
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        trailingIcon = if (config.isPassword) {
            {
                IconButton(onClick = callbacks.onToggleVisibility, enabled = config.enabled) {
                    Icon(
                        if (config.passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        "Toggle", tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else null,
        enabled = config.enabled
    )
}

@Composable
private fun LoginSubmitButton(isLoading: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp), enabled = !isLoading,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
    ) {
        if (isLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text("Signing In...", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
        } else {
            Text("Sign In", fontWeight = FontWeight.Bold)
        }
    }
}

// ============================================================
// FORGOT PASSWORD DIALOG
// ============================================================

@Composable
fun ForgotPasswordDialog(onDismiss: () -> Unit, onSendOtp: (String) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var emailError by rememberSaveable { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ForgotPasswordHeader()
                Spacer(Modifier.height(20.dp))
                ForgotPasswordEmailField(
                    email = email,
                    emailError = emailError,
                    onChange = { email = it; emailError = null }
                )
                Spacer(Modifier.height(24.dp))
                ForgotPasswordActions(
                    email = email,
                    setEmailError = { emailError = it },
                    onDismiss = onDismiss,
                    onSendOtp = onSendOtp
                )
            }
        }
    }
}

@Composable
private fun ForgotPasswordHeader() {
    Box(
        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.LockReset, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
    }
    Spacer(Modifier.height(16.dp))
    Text("Forgot Password?", style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(8.dp))
    Text("Enter your registered email and we'll send you a reset code.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center)
}

@Composable
private fun ForgotPasswordEmailField(
    email: String,
    emailError: String?,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = email, onValueChange = onChange,
        label = { Text("Email Address") }, placeholder = { Text("you@example.com") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = emailError != null,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            errorBorderColor = MaterialTheme.colorScheme.error
        ),
        supportingText = emailError?.let { { Text(it) } }
    )
}

@Composable
private fun ForgotPasswordActions(
    email: String,
    setEmailError: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSendOtp: (String) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
        ) { Text("Cancel", fontWeight = FontWeight.Medium) }
        Button(
            onClick = {
                val trimmed = email.trim()
                when {
                    trimmed.isEmpty() -> setEmailError("Email is required.")
                    !android.util.Patterns.EMAIL_ADDRESS.matcher(trimmed).matches() ->
                        setEmailError("Please enter a valid email address.")
                    else -> onSendOtp(trimmed)
                }
            },
            modifier = Modifier.weight(1f).height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
        ) { Text("Send Code", fontWeight = FontWeight.Bold) }
    }
}