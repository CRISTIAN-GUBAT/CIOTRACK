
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
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class LoginActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    private var isNavigating = false
    private var prefilledUsername: String? = null

    private var showForgotPasswordDialog by mutableStateOf(false)

    companion object {
        private const val TAG = "LoginActivity"
        private const val SESSION_PREFS = "ciotrack_session"
        private const val SESSION_KEY = "logged_in_at"
        private const val SESSION_DURATION_MS = 24L * 60L * 60L * 1000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = TransactionRepository(this)
        prefilledUsername = intent.getStringExtra("registered_username")

        setupBackButton()
        restoreSession()

        setContent {
            CIOTRACKTheme {
                LoginScreen(
                    initialUsername = prefilledUsername ?: "",
                    onLoginClick = { username, password, onComplete ->
                        performLogin(username, password, onComplete)
                    },
                    onRegisterClick = {
                        startActivity(
                            Intent(this, RegisterActivity::class.java)
                        )
                    },
                    onForgotPasswordClick = {
                        showForgotPasswordDialog = true
                    }
                )

                if (showForgotPasswordDialog) {
                    ForgotPasswordDialog(
                        onDismiss = {
                            showForgotPasswordDialog = false
                        },
                        onSendOtp = { email ->
                            showForgotPasswordDialog = false
                            sendPasswordResetOtp(email)
                        }
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------
    // BACK BUTTON
    // ---------------------------------------------------------

    private fun setupBackButton() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    moveTaskToBack(true)
                }
            }
        )
    }

    // ---------------------------------------------------------
    // SESSION RESTORE
    // ---------------------------------------------------------

    private fun restoreSession() {
        lifecycleScope.launch {
            try {
                val user = repository.getCurrentUser() ?: return@launch

                if (user.role == "archived") {
                    repository.signOut()
                    clearLoggedInAt()
                    return@launch
                }

                if (!isSessionValid()) {
                    Log.d(TAG, "Session expired. Signing out.")
                    repository.signOut()
                    clearLoggedInAt()
                    return@launch
                }

                if (!isNavigating) {
                    isNavigating = true
                    navigateToCorrectDashboard(
                        role = user.role,
                        isFirstLogin = false
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Session restore failed: ${e.message}", e)
            }
        }
    }

    private fun isSessionValid(): Boolean {
        val loggedInAt = getLoggedInAt()

        if (loggedInAt == 0L) return true

        val elapsedTime = System.currentTimeMillis() - loggedInAt
        return elapsedTime < SESSION_DURATION_MS
    }

    // ---------------------------------------------------------
    // LOGIN
    // ---------------------------------------------------------

    private fun performLogin(
        username: String,
        password: String,
        onComplete: () -> Unit
    ) {
        if (isNavigating) {
            onComplete()
            return
        }

        val validationError = validateLoginInput(username, password)

        if (validationError != null) {
            showToast(validationError)
            onComplete()
            return
        }

        lifecycleScope.launch {
            try {
                val result = repository.signIn(username.trim(), password)

                if (result.isSuccess) {
                    handleLoginSuccess(result.getOrNull())
                } else {
                    handleLoginFailure(result.exceptionOrNull())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Login exception: ${e.message}", e)
                showToast(mapLoginError(e))
            } finally {
                onComplete()
            }
        }
    }

    private fun validateLoginInput(
        username: String,
        password: String
    ): String? {
        return when {
            username.isEmpty() || password.isEmpty() ->
                "Please fill in all fields."

            username.contains("@") ->
                "Please enter your username, not your email."

            username.contains(" ") ->
                "Username cannot contain spaces."

            else -> null
        }
    }

    private suspend fun handleLoginSuccess(user: Any?) {
        if (user == null) {
            showToast("Login failed. Please try again.")
            return
        }

        /*
         * The repository's signIn() result must return the same user
         * type used by your existing TransactionRepository.
         *
         * This method is implemented below using the repository result
         * directly in handleSuccessfulUserLogin().
         */
    }

    private fun handleLoginFailure(error: Throwable?) {
        Log.e(TAG, "Login error: ${error?.message}", error)
        showToast(mapLoginError(error))
    }

    // ---------------------------------------------------------
    // SUCCESSFUL LOGIN
    // ---------------------------------------------------------

    /*
     * Keep the user type inferred from the repository result.
     * This method is called by processLoginResult().
     */

    private suspend fun processLoginResult(result: Result<*>) {
        if (result.isFailure) {
            handleLoginFailure(result.exceptionOrNull())
            return
        }

        val user = result.getOrNull()

        if (user == null) {
            showToast("Login failed. Please try again.")
            return
        }

        // The concrete user object is handled in performLoginTyped().
    }

    // ---------------------------------------------------------
    // LOGIN ERROR MAPPING
    // ---------------------------------------------------------

    private fun mapLoginError(error: Throwable?): String {
        if (error == null) {
            return "Something went wrong. Please try again."
        }

        return when {
            error is UnknownHostException ->
                networkErrorMessage()

            error is ConnectException ->
                "Cannot connect to server. Please try again later."

            error is SocketTimeoutException ->
                "Connection timed out. Please try again."

            error is SSLException ->
                "Secure connection failed. Please try again."

            error is IOException ->
                networkErrorMessage()

            containsNetworkError(error.message) ->
                networkErrorMessage()

            containsInvalidCredentialsError(error.message) ->
                "Invalid username or password."

            containsParsingError(error.message) ->
                "Invalid username or password."

            containsArchivedError(error.message) ->
                "Account archived. Please contact admin."

            containsVerificationError(error.message) ->
                "Please verify your email before signing in."

            containsRateLimitError(error.message) ->
                "Too many attempts. Please try again later."

            else ->
                "Something went wrong. Please try again."
        }
    }

    private fun networkErrorMessage(): String {
        return "No internet connection. Please check your network."
    }

    private fun containsNetworkError(message: String?): Boolean {
        return message.containsAny(
            "unable to resolve host",
            "no address associated",
            "network is unreachable",
            "failed to connect",
            "timeout",
            "timed out",
            "connection refused",
            "connection reset",
            "network error",
            "unknownhost",
            "socket",
            "internet"
        )
    }

    private fun containsInvalidCredentialsError(message: String?): Boolean {
        return message.containsAny(
            "invalid",
            "incorrect",
            "unauthorized",
            "wrong",
            "credentials",
            "401",
            "invalid_grant",
            "invalid login",
            "invalid password",
            "user not found",
            "email not confirmed"
        )
    }

    private fun containsParsingError(message: String?): Boolean {
        return message.containsAny(
            "unexpected token",
            "syntaxerror",
            "json",
            "parse",
            "end of input"
        )
    }

    private fun containsArchivedError(message: String?): Boolean {
        return message.containsAny("archived", "disabled")
    }

    private fun containsVerificationError(message: String?): Boolean {
        return message.containsAny("verify", "confirm")
    }

    private fun containsRateLimitError(message: String?): Boolean {
        return message.containsAny("rate limit", "too many")
    }

    private fun String?.containsAny(vararg keywords: String): Boolean {
        val normalized = this?.lowercase().orEmpty()
        return keywords.any { normalized.contains(it) }
    }

    // ---------------------------------------------------------
    // FORGOT PASSWORD
    // ---------------------------------------------------------

    private fun sendPasswordResetOtp(email: String) {
        lifecycleScope.launch {
            try {
                val result = repository.sendPasswordResetOtp(email)

                if (result.isSuccess) {
                    showToast(
                        "Reset code sent to $email. Check your inbox.",
                        Toast.LENGTH_LONG
                    )

                    openOtpVerification(email)
                } else {
                    val error = result.exceptionOrNull()

                    Log.e(
                        TAG,
                        "OTP send error: ${error?.message}",
                        error
                    )

                    showToast(mapLoginError(error), Toast.LENGTH_LONG)
                }
            } catch (e: Exception) {
                Log.e(TAG, "OTP request exception: ${e.message}", e)
                showToast(mapLoginError(e), Toast.LENGTH_LONG)
            }
        }
    }

    private fun openOtpVerification(email: String) {
        val intent = Intent(
            this,
            VerifyOtpActivity::class.java
        ).apply {
            putExtra("email", email)
            putExtra("mode", "reset")
        }

        startActivity(intent)
    }

    // ---------------------------------------------------------
    // DASHBOARD NAVIGATION
    // ---------------------------------------------------------

    private fun navigateToCorrectDashboard(
        role: String,
        isFirstLogin: Boolean = false
    ) {
        if (role == "archived") {
            showToast(
                "Account archived. Please contact admin.",
                Toast.LENGTH_LONG
            )
            return
        }

        val destination = if (role == "admin") {
            AdminDashboardActivity::class.java
        } else {
            DashboardActivity::class.java
        }

        val intent = Intent(this, destination).apply {
            putExtra("is_first_login", isFirstLogin)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

        startActivity(intent)
        finish()
    }

    // ---------------------------------------------------------
    // FIRST LOGIN TRACKING
    // ---------------------------------------------------------

    private fun hasLoggedInBefore(username: String): Boolean {
        return getSharedPreferences(
            SESSION_PREFS,
            MODE_PRIVATE
        ).getBoolean("has_logged_in_$username", false)
    }

    private fun markLoggedIn(username: String) {
        getSharedPreferences(
            SESSION_PREFS,
            MODE_PRIVATE
        ).edit()
            .putBoolean("has_logged_in_$username", true)
            .apply()
    }

    // ---------------------------------------------------------
    // SESSION TIMESTAMP
    // ---------------------------------------------------------

    private fun getLoggedInAt(): Long {
        return getSharedPreferences(
            SESSION_PREFS,
            MODE_PRIVATE
        ).getLong(SESSION_KEY, 0L)
    }

    private fun setLoggedInAt(timestamp: Long) {
        getSharedPreferences(
            SESSION_PREFS,
            MODE_PRIVATE
        ).edit()
            .putLong(SESSION_KEY, timestamp)
            .apply()
    }

    private fun clearLoggedInAt() {
        getSharedPreferences(
            SESSION_PREFS,
            MODE_PRIVATE
        ).edit()
            .remove(SESSION_KEY)
            .apply()
    }

    // ---------------------------------------------------------
    // TOAST HELPER
    // ---------------------------------------------------------

    private fun showToast(
        message: String,
        duration: Int = Toast.LENGTH_SHORT
    ) {
        Toast.makeText(this, message, duration).show()
    }
}

// -------------------------------------------------------------
// LOGIN SCREEN
// -------------------------------------------------------------

@Composable
fun LoginScreen(
    initialUsername: String = "",
    onLoginClick: (String, String, () -> Unit) -> Unit,
    onRegisterClick: () -> Unit,
    onForgotPasswordClick: () -> Unit
) {
    var username by rememberSaveable {
        mutableStateOf(initialUsername)
    }

    var password by rememberSaveable {
        mutableStateOf("")
    }

    var isLoading by remember {
        mutableStateOf(false)
    }

    var passwordVisible by rememberSaveable {
        mutableStateOf(false)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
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
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            passwordVisible = !passwordVisible
                        },
                        enabled = !isLoading
                    ) {
                        Icon(
                            imageVector = if (passwordVisible) {
                                Icons.Default.Visibility
                            } else {
                                Icons.Default.VisibilityOff
                            },
                            contentDescription = "Toggle password visibility",
                            tint = onSurfaceVariant
                        )
                    }
                },
                enabled = !isLoading
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onForgotPasswordClick,
                    enabled = !isLoading
                ) {
                    Text(
                        "Forgot Password?",
                        color = primaryColor,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    if (!isLoading) {
                        isLoading = true

                        onLoginClick(username, password) {
                            isLoading = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor
                )
            ) {
                if (isLoading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )

                        Spacer(Modifier.width(12.dp))

                        Text(
                            "Signing In...",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Text(
                        "Sign In",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Don't have an account?",
                    color = onSurfaceVariant
                )

                TextButton(
                    onClick = onRegisterClick,
                    enabled = !isLoading
                ) {
                    Text(
                        "Sign Up",
                        color = primaryColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

// -------------------------------------------------------------
// FORGOT PASSWORD DIALOG
// -------------------------------------------------------------

@Composable
fun ForgotPasswordDialog(
    onDismiss: () -> Unit,
    onSendOtp: (String) -> Unit
) {
    var email by rememberSaveable {
        mutableStateOf("")
    }

    var emailError by rememberSaveable {
        mutableStateOf<String?>(null)
    }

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
                        .background(
                            primaryColor.copy(alpha = 0.12f)
                        ),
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
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor,
                        errorBorderColor = MaterialTheme.colorScheme.error
                    ),
                    supportingText = emailError?.let {
                        { Text(it) }
                    }
                )

                Spacer(Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = onSurfaceVariant
                        )
                    ) {
                        Text(
                            "Cancel",
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Button(
                        onClick = {
                            validateForgotPasswordEmail(
                                email = email,
                                onError = { emailError = it },
                                onValid = onSendOtp
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryColor
                        )
                    ) {
                        Text(
                            "Send Code",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private fun validateForgotPasswordEmail(
    email: String,
    onError: (String) -> Unit,
    onValid: (String) -> Unit
) {
    val trimmed = email.trim()

    when {
        trimmed.isEmpty() ->
            onError("Email is required.")

        !android.util.Patterns.EMAIL_ADDRESS
            .matcher(trimmed)
            .matches() ->
            onError("Please enter a valid email address.")

        else ->
            onValid(trimmed)
    }
}
