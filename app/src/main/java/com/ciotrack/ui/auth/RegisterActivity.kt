package com.ciotrack.ui.auth

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.launch

// ============================================================
// HELPERS
// ============================================================

private fun filterUsernameInput(input: String): String {
    val filtered = input.filter { c ->
        (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_'
    }
    return if (filtered.length > 30) filtered.substring(0, 30) else filtered
}

private fun filterStoreNameInput(input: String): String {
    val filtered = input.filter { c ->
        (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') ||
                c == ' ' || c == '-' || c == '_' || c == '.' || c == ',' || c == '\'' || c == '&'
    }
    return if (filtered.length > 50) filtered.substring(0, 50) else filtered
}

private fun isValidEmail(email: String): Boolean =
    android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()

private const val ALLOWED_SPECIAL_CHARS = "!@#\$%^&()_+-=[]{};':\",./<>?|\\`~"

data class PasswordStrength(
    val hasMinLength: Boolean,
    val hasLetter: Boolean,
    val hasNumber: Boolean,
    val hasSpecial: Boolean,
    val hasForbidden: Boolean
) {
    val isValid: Boolean
        get() = hasMinLength && hasLetter && hasNumber && hasSpecial && !hasForbidden
    val passedCount: Int
        get() = listOf(hasMinLength, hasLetter, hasNumber, hasSpecial).count { it }
    val strengthLabel: String
        get() = when {
            hasForbidden -> "Invalid"
            passedCount == 4 -> "Strong"
            passedCount == 3 -> "Good"
            passedCount == 2 -> "Weak"
            passedCount == 1 -> "Very Weak"
            else -> "Empty"
        }
    val strengthColor: Color
        get() = when {
            hasForbidden -> Color(0xFFC62828)
            passedCount == 4 -> Color(0xFF2E7D32)
            passedCount == 3 -> Color(0xFFEF6C00)
            passedCount == 2 -> Color(0xFFF57C00)
            passedCount == 1 -> Color(0xFFC62828)
            else -> Color(0xFF9E9E9E)
        }
}

private fun evaluatePassword(password: String): PasswordStrength = PasswordStrength(
    hasMinLength = password.length >= 8,
    hasLetter = password.any { it.isLetter() },
    hasNumber = password.any { it.isDigit() },
    hasSpecial = password.any { it in ALLOWED_SPECIAL_CHARS },
    hasForbidden = password.contains('*')
)

// ============================================================
// PARAMETER BUNDLES FOR PASSWORD FIELDS
// ============================================================

private data class PasswordFieldConfig(
    val value: String,
    val visible: Boolean,
    val isLoading: Boolean,
    val strength: PasswordStrength
)

private data class ConfirmPasswordConfig(
    val value: String,
    val password: String,
    val visible: Boolean,
    val isLoading: Boolean
)

// ✅ FIXED: bundles all 16 params of RegisterFormFields into 2 objects
data class RegisterFormState(
    val email: String,
    val storeName: String,
    val username: String,
    val password: String,
    val confirmPassword: String,
    val passwordStrength: PasswordStrength,
    val isLoading: Boolean,
    val passwordVisible: Boolean,
    val confirmPasswordVisible: Boolean
)

data class RegisterFormCallbacks(
    val onEmailChange: (String) -> Unit,
    val onStoreNameChange: (String) -> Unit,
    val onUsernameChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onConfirmPasswordChange: (String) -> Unit,
    val onTogglePassword: () -> Unit,
    val onToggleConfirmPassword: () -> Unit
)

// ============================================================
// ACTIVITY
// ============================================================

class RegisterActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        setContent {
            CIOTRACKTheme {
                RegisterScreen(
                    onRegisterClick = { email, storeName, username, password, confirmPassword ->
                        performRegister(email, storeName, username, password, confirmPassword)
                    },
                    onLoginClick = {
                        startActivity(Intent(this, LoginActivity::class.java))
                        finish()
                    }
                )
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun performRegister(
        email: String, storeName: String, username: String,
        password: String, confirmPassword: String
    ) {
        if (!validateInputs(email, storeName, username, password, confirmPassword)) return

        lifecycleScope.launch {
            try {
                if (checkUniqueness(email, username)) {
                    executeSignUp(email, username, password, storeName)
                }
            } catch (e: RuntimeException) {
                Log.e("RegisterActivity", "Exception: ${e.message}", e)
                Toast.makeText(this@RegisterActivity, mapRegisterError(e), Toast.LENGTH_LONG).show()
            }
        }
    }

    private suspend fun checkUniqueness(email: String, username: String): Boolean {
        if (repository.isEmailTaken(email)) {
            Toast.makeText(this, "This email is already registered. Try signing in.", Toast.LENGTH_LONG).show()
            return false
        }
        if (repository.isUsernameTaken(username)) {
            Toast.makeText(this, "This username is already taken. Please choose another.", Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    private fun executeSignUp(email: String, username: String, password: String, storeName: String) {
        lifecycleScope.launch {
            completeSignUpOrShowError(
                result = repository.signUp(email, username, password, storeName),
                email = email,
                username = username
            )
        }
    }

    // ✅ FIXED: renamed from handleSignUpResult — no comment needed, name explains itself
    private fun <T> completeSignUpOrShowError(
        result: Result<T>,
        email: String,
        username: String
    ) {
        if (result.isFailure) {
            val error = result.exceptionOrNull()
            Log.e("RegisterActivity", "Sign up error: ${error?.message}", error)
            Toast.makeText(this@RegisterActivity, mapRegisterError(error), Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(this@RegisterActivity,
            "Account created. Verification code sent to $email.", Toast.LENGTH_LONG).show()
        startActivity(Intent(this@RegisterActivity, VerifyOtpActivity::class.java).apply {
            putExtra("email", email)
            putExtra("username", username)
            putExtra("mode", "signup")
        })
        finish()
    }

    private fun validateInputs(
        email: String, storeName: String, username: String,
        password: String, confirmPassword: String
    ): Boolean {
        val error: String? = when {
            email.isEmpty() || storeName.isEmpty() || username.isEmpty() ||
                    password.isEmpty() || confirmPassword.isEmpty() -> "Please fill in all fields."
            !isValidEmail(email) -> "Please enter a valid email address."
            storeName.length < 2 -> "Store name must be at least 2 characters."
            username.length !in 3..30 -> "Username must be 3–30 characters."
            password.contains('*') -> "Password cannot contain the '*' character."
            password.length < 8 -> "Password must be at least 8 characters."
            password.none { it.isLetter() } -> "Password must contain at least 1 letter."
            password.none { it.isDigit() } -> "Password must contain at least 1 number."
            password.none { it in ALLOWED_SPECIAL_CHARS } ->
                "Password must contain at least 1 special character (!@#\$%^& etc.)."
            password != confirmPassword -> "Passwords do not match."
            else -> null
        }
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    private fun mapRegisterError(error: Throwable?): String {
        val lower = (error?.message ?: "").lowercase()
        if (error?.message == "USERNAME_TAKEN" || (lower.contains("username") && lower.contains("taken")))
            return "This username is already taken. Please choose another."
        if (EmailExistsKeywords.any { lower.contains(it) })
            return "This email is already registered. Try signing in."
        if (lower.contains("invalid email") || lower.contains("email format"))
            return "Please enter a valid email address."
        if (lower.contains("weak password") || lower.contains("password should"))
            return "Password is too weak. Use a stronger password."
        if (lower.contains("rate limit") || lower.contains("too many"))
            return "Too many attempts. Please try again later."
        if (NetworkErrorKeywords.any { lower.contains(it) })
            return "No internet connection. Please check your network."
        return "Something went wrong. Please try again."
    }

    companion object {
        private val EmailExistsKeywords = listOf(
            "already registered", "already exists", "user already", "email exists"
        )
        private val NetworkErrorKeywords = listOf(
            "unable to resolve host", "no address associated", "failed to connect",
            "timeout", "connection refused", "network", "socket"
        )
    }
}

// ============================================================
// REGISTER SCREEN
// ============================================================

@Composable
fun RegisterScreen(
    onRegisterClick: (String, String, String, String, String) -> Unit,
    onLoginClick: () -> Unit
) {
    var email by rememberSaveable { mutableStateOf("") }
    var storeName by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var confirmPasswordVisible by rememberSaveable { mutableStateOf(false) }

    val passwordStrength = remember(password) { evaluatePassword(password) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            RegisterHeader()

            // ✅ FIXED: RegisterFormFields now takes 2 params instead of 16
            RegisterFormFields(
                state = RegisterFormState(
                    email = email,
                    storeName = storeName,
                    username = username,
                    password = password,
                    confirmPassword = confirmPassword,
                    passwordStrength = passwordStrength,
                    isLoading = isLoading,
                    passwordVisible = passwordVisible,
                    confirmPasswordVisible = confirmPasswordVisible
                ),
                callbacks = RegisterFormCallbacks(
                    onEmailChange = { email = it.trim() },
                    onStoreNameChange = { storeName = filterStoreNameInput(it) },
                    onUsernameChange = { username = filterUsernameInput(it) },
                    onPasswordChange = { if (!it.contains('*')) password = it },
                    onConfirmPasswordChange = { if (!it.contains('*')) confirmPassword = it },
                    onTogglePassword = { passwordVisible = !passwordVisible },
                    onToggleConfirmPassword = { confirmPasswordVisible = !confirmPasswordVisible }
                )
            )
            Spacer(Modifier.height(24.dp))

            val canSubmit = !isLoading &&
                    email.isNotBlank() && storeName.isNotBlank() &&
                    username.length in 3..30 && passwordStrength.isValid &&
                    password == confirmPassword

            RegisterSubmitButton(isLoading, canSubmit) {
                if (!isLoading) {
                    isLoading = true
                    onRegisterClick(email, storeName, username, password, confirmPassword)
                    isLoading = false
                }
            }
            Spacer(Modifier.height(16.dp))
            RegisterSignInRow(onLoginClick, isLoading)
        }
    }
}

// ✅ FIXED: 2 params (state + callbacks) instead of 16
@Composable
private fun RegisterFormFields(
    state: RegisterFormState,
    callbacks: RegisterFormCallbacks
) {
    RegisterEmailField(state.email, state.isLoading, callbacks.onEmailChange)
    Spacer(Modifier.height(12.dp))
    RegisterStoreNameField(state.storeName, state.isLoading, callbacks.onStoreNameChange)
    Spacer(Modifier.height(12.dp))
    RegisterUsernameField(state.username, state.isLoading, callbacks.onUsernameChange)
    Spacer(Modifier.height(12.dp))
    RegisterPasswordField(
        config = PasswordFieldConfig(
            value = state.password, visible = state.passwordVisible,
            isLoading = state.isLoading, strength = state.passwordStrength
        ),
        onToggle = callbacks.onTogglePassword,
        onChange = callbacks.onPasswordChange
    )
    Spacer(Modifier.height(12.dp))
    RegisterConfirmPasswordField(
        config = ConfirmPasswordConfig(
            value = state.confirmPassword, password = state.password,
            visible = state.confirmPasswordVisible, isLoading = state.isLoading
        ),
        onToggle = callbacks.onToggleConfirmPassword,
        onChange = callbacks.onConfirmPasswordChange
    )
}

@Composable
private fun RegisterHeader() {
    AdaptiveLogo(modifier = Modifier.width(180.dp).height(72.dp))
    Spacer(Modifier.height(16.dp))
    Text("Create Account", style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
    Text("Sign up to get started", style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun RegisterEmailField(email: String, isLoading: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = email, onValueChange = onChange,
        label = { Text("Email") }, placeholder = { Text("your@email.com") },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        enabled = !isLoading
    )
}

@Composable
private fun RegisterStoreNameField(storeName: String, isLoading: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = storeName, onValueChange = onChange,
        label = { Text("Store Name") }, placeholder = { Text("Enter your store name") },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        enabled = !isLoading
    )
}

@Composable
private fun RegisterUsernameField(username: String, isLoading: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = username, onValueChange = onChange,
        label = { Text("Username") },
        placeholder = { Text("3–30 chars, letters/numbers/underscore") },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        enabled = !isLoading,
        supportingText = {
            if (username.isNotEmpty()) {
                val isValid = username.length in 3..30
                Text(
                    if (isValid) "Username is valid." else "Username must be 3–30 characters.",
                    color = if (isValid) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    )
}

@Composable
private fun RegisterPasswordField(
    config: PasswordFieldConfig,
    onToggle: () -> Unit,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = config.value, onValueChange = onChange,
        label = { Text("Password") },
        placeholder = { Text("Min 8 chars, letter + number + symbol") },
        visualTransformation = if (config.visible) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        enabled = !config.isLoading,
        trailingIcon = {
            IconButton(onClick = onToggle, enabled = !config.isLoading) {
                Icon(if (config.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    "Toggle", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
    if (config.value.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        PasswordStrengthIndicator(strength = config.strength)
    }
}

@Composable
private fun RegisterConfirmPasswordField(
    config: ConfirmPasswordConfig,
    onToggle: () -> Unit,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = config.value, onValueChange = onChange,
        label = { Text("Confirm Password") }, placeholder = { Text("Confirm your password") },
        visualTransformation = if (config.visible) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        ),
        enabled = !config.isLoading,
        trailingIcon = {
            IconButton(onClick = onToggle, enabled = !config.isLoading) {
                Icon(if (config.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    "Toggle", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        supportingText = {
            if (config.value.isNotEmpty() && config.password.isNotEmpty()) {
                val match = config.password == config.value
                Text(
                    if (match) "Passwords match." else "Passwords do not match.",
                    color = if (match) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    )
}

@Composable
private fun RegisterSubmitButton(isLoading: Boolean, canSubmit: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp), enabled = canSubmit,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp),
                color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
        } else {
            Text("Sign Up", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RegisterSignInRow(onLoginClick: () -> Unit, isLoading: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Already have an account?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onLoginClick, enabled = !isLoading) {
            Text("Sign In", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PasswordStrengthIndicator(strength: PasswordStrength) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val segments = listOf(
                strength.hasMinLength, strength.hasLetter,
                strength.hasNumber, strength.hasSpecial
            )
            segments.forEach { isPassed ->
                val segmentColor = when {
                    strength.hasForbidden -> Color(0xFFC62828)
                    isPassed -> strength.strengthColor
                    else -> Color(0xFFE0E0E0)
                }
                Box(modifier = Modifier.weight(1f).height(6.dp)
                    .background(segmentColor, RoundedCornerShape(3.dp)))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    strength.hasForbidden -> "Password cannot contain *"
                    strength.isValid -> "Strong password ✓"
                    else -> "Password strength: ${strength.strengthLabel}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = strength.strengthColor,
                fontWeight = if (strength.isValid) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.sp
            )
            Text(
                text = "${strength.passedCount}/4",
                style = MaterialTheme.typography.bodySmall,
                color = strength.strengthColor, fontWeight = FontWeight.Bold, fontSize = 12.sp
            )
        }
    }
}