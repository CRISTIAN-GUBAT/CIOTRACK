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
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.admin.AdminDashboardActivity
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.io.IOException

class LoginActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var isNavigating = false
    private var prefilledUsername: String? = null

    private var showForgotPasswordDialog by mutableStateOf(false)

    // 24 hours in milliseconds
    private val SESSION_DURATION_MS = 24L * 60L * 60L * 1000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        prefilledUsername = intent.getStringExtra("registered_username")

        // ✅ Modern replacement for deprecated onBackPressed()
        // On login screen, back minimizes the app instead of closing abruptly
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })

        lifecycleScope.launch {
            val user = repository.getCurrentUser()

            if (user != null && !isNavigating) {
                if (user.role == "archived") {
                    // archived → sign out, but do NOT navigate (stay on login)
                    repository.signOut()
                    return@launch
                }

                // ✅ 24-hour session check
                val loggedInAt = getLoggedInAt()
                val now = System.currentTimeMillis()
                val isWithin24h = loggedInAt == 0L || (now - loggedInAt) < SESSION_DURATION_MS

                if (!isWithin24h) {
                    Log.d("LoginActivity", "Session older than 24h — signing out")
                    repository.signOut()
                    clearLoggedInAt()
                    return@launch
                }

                isNavigating = true
                // ✅ Session restore = NOT first login
                navigateToCorrectDashboard(user.role, isFirstLogin = false)
            }
        }

        setContent {
            CIOTRACKTheme {
                LoginScreen(
                    initialUsername = prefilledUsername ?: "",
                    onLoginClick = { username, password, onComplete ->
                        performLogin(username, password, onComplete)
                    },
                    onRegisterClick = {
                        startActivity(Intent(this, RegisterActivity::class.java))
                    },
                    onForgotPasswordClick = { showForgotPasswordDialog = true }
                )

                if (showForgotPasswordDialog) {
                    ForgotPasswordDialog(
                        onDismiss = { showForgotPasswordDialog = false },
                        onSendOtp = { email ->
                            showForgotPasswordDialog = false
                            lifecycleScope.launch {
                                val result = repository.sendPasswordResetOtp(email)
                                if (result.isSuccess) {
                                    Toast.makeText(
                                        this@LoginActivity,
                                        "Reset code sent to $email. Check your inbox.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    startActivity(
                                        Intent(this@LoginActivity, VerifyOtpActivity::class.java).apply {
                                            putExtra("email", email)
                                            putExtra("mode", "reset")
                                        }
                                    )
                                } else {
                                    val safeMsg = mapLoginError(result.exceptionOrNull())
                                    Log.e("LoginActivity", "OTP send error: ${result.exceptionOrNull()?.message}")
                                    Toast.makeText(
                                        this@LoginActivity,
                                        safeMsg,
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    private fun performLogin(username: String, password: String, onComplete: () -> Unit) {
        if (isNavigating) { onComplete(); return }

        if (username.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
            onComplete(); return
        }
        if (username.contains("@")) {
            Toast.makeText(this, "Please enter your username, not your email.", Toast.LENGTH_LONG).show()
            onComplete(); return
        }
        if (username.contains(" ")) {
            Toast.makeText(this, "Username cannot contain spaces.", Toast.LENGTH_LONG).show()
            onComplete(); return
        }

        val exactUsername = username.trim()

        lifecycleScope.launch {
            try {
                val result = repository.signIn(exactUsername, password)
                if (result.isSuccess) {
                    val user = result.getOrNull()
                    if (user != null) {
                        // ✅ First time = "Welcome", returning = "Welcome back"
                        val isFirstLogin = !hasLoggedInBefore(user.username)
                        val greeting = if (isFirstLogin) {
                            "Welcome, ${user.username}!"
                        } else {
                            "Welcome back, ${user.username}!"
                        }
                        Toast.makeText(
                            this@LoginActivity,
                            greeting,
                            Toast.LENGTH_SHORT
                        ).show()

                        markLoggedIn(user.username)

                        // ✅ Record login timestamp for 24h window
                        setLoggedInAt(System.currentTimeMillis())

                        isNavigating = true
                        delay(300)
                        onComplete()
                        // ✅ Pass the first-login flag to the Dashboard
                        navigateToCorrectDashboard(user.role, isFirstLogin)
                    } else {
                        Toast.makeText(
                            this@LoginActivity,
                            "Login failed. Please try again.",
                            Toast.LENGTH_LONG
                        ).show()
                        onComplete()
                    }
                } else {
                    val error = result.exceptionOrNull()
                    Log.e("LoginActivity", "Login error: ${error?.message}", error)
                    val msg = mapLoginError(error)
                    Toast.makeText(this@LoginActivity, msg, Toast.LENGTH_LONG).show()
                    onComplete()
                }
            } catch (e: Exception) {
                Log.e("LoginActivity", "Exception: ${e.message}", e)
                Toast.makeText(this@LoginActivity, mapLoginError(e), Toast.LENGTH_LONG).show()
                onComplete()
            }
        }
    }

    private fun mapLoginError(error: Throwable?): String {
        val raw = error?.message ?: ""
        val lower = raw.lowercase()

        if (error is UnknownHostException) return "No internet connection. Please check your network."
        if (error is ConnectException) return "Cannot connect to server. Please try again later."
        if (error is SocketTimeoutException) return "Connection timed out. Please try again."
        if (error is SSLException) return "Secure connection failed. Please try again."
        if (error is IOException) return "No internet connection. Please check your network."

        if (lower.contains("unable to resolve host") ||
            lower.contains("no address associated") ||
            lower.contains("network is unreachable") ||
            lower.contains("failed to connect") ||
            lower.contains("timeout") ||
            lower.contains("timed out") ||
            lower.contains("connection refused") ||
            lower.contains("connection reset") ||
            lower.contains("network error") ||
            lower.contains("unknownhost") ||
            lower.contains("socket") ||
            lower.contains("internet")) {
            return "No internet connection. Please check your network."
        }

        if (lower.contains("invalid") ||
            lower.contains("incorrect") ||
            lower.contains("unauthorized") ||
            lower.contains("wrong") ||
            lower.contains("credentials") ||
            lower.contains("401") ||
            lower.contains("invalid_grant") ||
            lower.contains("invalid login") ||
            lower.contains("invalid password") ||
            lower.contains("user not found") ||
            lower.contains("email not confirmed")) {
            return "Invalid username or password."
        }

        if (lower.contains("unexpected token") ||
            lower.contains("syntaxerror") ||
            lower.contains("json") ||
            lower.contains("parse") ||
            lower.contains("end of input")) {
            return "Invalid username or password."
        }

        if (lower.contains("archived") || lower.contains("disabled")) {
            return "Account archived. Please contact admin."
        }
        if (lower.contains("verify") || lower.contains("confirm")) {
            return "Please verify your email before signing in."
        }
        if (lower.contains("rate limit") || lower.contains("too many")) {
            return "Too many attempts. Please try again later."
        }

        return "Something went wrong. Please try again."
    }

    /**
     * Navigate to the correct dashboard WITHOUT clearing the back stack.
     * ✅ Passes `is_first_login` so the Dashboard greeting is correct and
     *    does NOT flip when the user adds an e-wallet account.
     */
    private fun navigateToCorrectDashboard(role: String, isFirstLogin: Boolean = false) {
        if (role == "archived") {
            Toast.makeText(this, "Account archived. Please contact admin.", Toast.LENGTH_LONG).show()
            return
        }
        val intent = if (role == "admin") {
            Intent(this, AdminDashboardActivity::class.java)
        } else {
            Intent(this, DashboardActivity::class.java)
        }
        intent.putExtra("is_first_login", isFirstLogin)   // ✅ NEW
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        startActivity(intent)
        finish()
    }

    // ---- 24h session helpers ----

    private fun getLoggedInAt(): Long {
        return getSharedPreferences("ciotrack_session", MODE_PRIVATE)
            .getLong("logged_in_at", 0L)
    }

    private fun setLoggedInAt(ts: Long) {
        getSharedPreferences("ciotrack_session", MODE_PRIVATE)
            .edit()
            .putLong("logged_in_at", ts)
            .apply()
    }

    private fun clearLoggedInAt() {
        getSharedPreferences("ciotrack_session", MODE_PRIVATE)
            .edit()
            .remove("logged_in_at")
            .apply()
    }

    // ---- First-login tracking helpers ----

    private fun hasLoggedInBefore(username: String): Boolean {
        return getSharedPreferences("ciotrack_session", MODE_PRIVATE)
            .getBoolean("has_logged_in_$username", false)
    }

    private fun markLoggedIn(username: String) {
        getSharedPreferences("ciotrack_session", MODE_PRIVATE)
            .edit()
            .putBoolean("has_logged_in_$username", true)
            .apply()
    }
}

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

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AdaptiveLogo(
                modifier = Modifier
                    .width(220.dp)
                    .height(90.dp)
            )

            Spacer(Modifier.height(16.dp))
            Text(
                "E-Wallet Transaction Management",
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant
            )
            Spacer(Modifier.height(32.dp))

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                placeholder = { Text("Enter your username") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading
            )
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                placeholder = { Text("Enter your password") },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = !isLoading) {
                        Icon(
                            if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            "Toggle", tint = onSurfaceVariant
                        )
                    }
                },
                enabled = !isLoading
            )
            Spacer(Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onForgotPasswordClick, enabled = !isLoading) {
                    Text("Forgot Password?", color = primaryColor, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    if (!isLoading) {
                        isLoading = true
                        onLoginClick(username, password) { isLoading = false }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(containerColor = primaryColor)
            ) {
                if (isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            "Signing In...",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Text("Sign In", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Don't have an account?", color = onSurfaceVariant)
                TextButton(onClick = onRegisterClick, enabled = !isLoading) {
                    Text("Sign Up", color = primaryColor, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ForgotPasswordDialog(
    onDismiss: () -> Unit,
    onSendOtp: (String) -> Unit
) {
    var email by rememberSaveable { mutableStateOf("") }
    var emailError by rememberSaveable { mutableStateOf<String?>(null) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(primaryColor.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LockReset,
                        contentDescription = null,
                        tint = primaryColor,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    "Forgot Password?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Enter your registered email and we'll send you a reset code.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        emailError = null
                    },
                    label = { Text("Email Address") },
                    placeholder = { Text("you@example.com") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = emailError != null,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor,
                        errorBorderColor = MaterialTheme.colorScheme.error
                    ),
                    supportingText = emailError?.let { { Text(it) } }
                )

                Spacer(Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = onSurfaceVariant)
                    ) {
                        Text("Cancel", fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = {
                            val trimmed = email.trim()
                            when {
                                trimmed.isEmpty() ->
                                    emailError = "Email is required."
                                !android.util.Patterns.EMAIL_ADDRESS.matcher(trimmed).matches() ->
                                    emailError = "Please enter a valid email address."
                                else -> onSendOtp(trimmed)
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryColor)
                    ) {
                        Text("Send Code", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}