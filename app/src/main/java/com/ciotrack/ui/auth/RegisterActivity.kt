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
// INPUT FILTERS
// ============================================================

private fun filterUsernameInput(input: String): String {
    return input.filter { c ->
        c.isLetterOrDigit() && c.code < 128 || c == '_'
    }.take(30)
}

private fun filterStoreNameInput(input: String): String {
    val allowedCharacters = input.filter { c ->
        c.isLetterOrDigit() && c.code < 128 ||
                c in " -_.,'&"
    }

    return allowedCharacters.take(50)
}

private fun isValidEmail(email: String): Boolean {
    return android.util.Patterns.EMAIL_ADDRESS
        .matcher(email)
        .matches()
}

private val ALLOWED_SPECIAL_CHARS =
    "!@#\$%^&()_+-=[]{};':\",./<>?|\\`~"

// ============================================================
// PASSWORD STRENGTH
// ============================================================

data class PasswordStrength(
    val hasMinLength: Boolean,
    val hasLetter: Boolean,
    val hasNumber: Boolean,
    val hasSpecial: Boolean,
    val hasForbidden: Boolean
) {
    val isValid: Boolean
        get() = hasMinLength &&
                hasLetter &&
                hasNumber &&
                hasSpecial &&
                !hasForbidden

    val passedCount: Int
        get() = listOf(
            hasMinLength,
            hasLetter,
            hasNumber,
            hasSpecial
        ).count { it }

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

private fun evaluatePassword(password: String): PasswordStrength {
    return PasswordStrength(
        hasMinLength = password.length >= 8,
        hasLetter = password.any { it.isLetter() },
        hasNumber = password.any { it.isDigit() },
        hasSpecial = password.any { it in ALLOWED_SPECIAL_CHARS },
        hasForbidden = password.contains('*')
    )
}

// ============================================================
// REGISTER ACTIVITY
// ============================================================

class RegisterActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = TransactionRepository(this)

        setContent {
            CIOTRACKTheme {
                RegisterScreen(
                    onRegisterClick = {
                            email,
                            storeName,
                            username,
                            password,
                            confirmPassword,
                            onComplete ->

                        performRegister(
                            email = email,
                            storeName = storeName,
                            username = username,
                            password = password,
                            confirmPassword = confirmPassword,
                            onComplete = onComplete
                        )
                    },
                    onLoginClick = {
                        startActivity(
                            Intent(this, LoginActivity::class.java)
                        )
                        finish()
                    }
                )
            }
        }
    }

    // ========================================================
    // REGISTRATION VALIDATION
    // ========================================================

    private fun validateRegistration(
        email: String,
        storeName: String,
        username: String,
        password: String,
        confirmPassword: String
    ): String? {

        return validateRequiredFields(
            email,
            storeName,
            username,
            password,
            confirmPassword
        ) ?: validateEmail(email)
        ?: validateStoreName(storeName)
        ?: validateUsername(username)
        ?: validatePassword(password)
        ?: validatePasswordConfirmation(
            password,
            confirmPassword
        )
    }

    private fun validateRequiredFields(
        email: String,
        storeName: String,
        username: String,
        password: String,
        confirmPassword: String
    ): String? {

        val fields = listOf(
            email,
            storeName,
            username,
            password,
            confirmPassword
        )

        return if (fields.any { it.isBlank() }) {
            "Please fill in all fields."
        } else {
            null
        }
    }

    private fun validateEmail(email: String): String? {
        return if (!isValidEmail(email)) {
            "Please enter a valid email address."
        } else {
            null
        }
    }

    private fun validateStoreName(storeName: String): String? {
        return if (storeName.length < 2) {
            "Store name must be at least 2 characters."
        } else {
            null
        }
    }

    private fun validateUsername(username: String): String? {
        return if (username.length !in 3..30) {
            "Username must be 3–30 characters."
        } else {
            null
        }
    }

    private fun validatePassword(password: String): String? {
        val strength = evaluatePassword(password)

        return when {
            strength.hasForbidden ->
                "Password cannot contain the '*' character."

            !strength.hasMinLength ->
                "Password must be at least 8 characters."

            !strength.hasLetter ->
                "Password must contain at least 1 letter."

            !strength.hasNumber ->
                "Password must contain at least 1 number."

            !strength.hasSpecial ->
                "Password must contain at least 1 special character (!@#\$%^& etc.)."

            else -> null
        }
    }

    private fun validatePasswordConfirmation(
        password: String,
        confirmPassword: String
    ): String? {

        return if (password != confirmPassword) {
            "Passwords do not match."
        } else {
            null
        }
    }

    // ========================================================
    // MAIN REGISTRATION FUNCTION
    // ========================================================

    private fun performRegister(
        email: String,
        storeName: String,
        username: String,
        password: String,
        confirmPassword: String,
        onComplete: () -> Unit
    ) {

        val validationError = validateRegistration(
            email,
            storeName,
            username,
            password,
            confirmPassword
        )

        if (validationError != null) {
            showMessage(validationError)
            onComplete()
            return
        }

        lifecycleScope.launch {
            try {
                if (!checkEmailAvailability(email)) {
                    return@launch
                }

                if (!checkUsernameAvailability(username)) {
                    return@launch
                }

                createAccount(
                    email,
                    username,
                    password,
                    storeName
                )

            } catch (e: Exception) {
                Log.e(
                    "RegisterActivity",
                    "Registration error: ${e.message}",
                    e
                )

                showMessage(mapRegisterError(e))

            } finally {
                onComplete()
            }
        }
    }

    // ========================================================
    // EMAIL AVAILABILITY
    // ========================================================

    private suspend fun checkEmailAvailability(
        email: String
    ): Boolean {

        val emailTaken = try {
            repository.isEmailTaken(email)
        } catch (e: Exception) {
            Log.e(
                "RegisterActivity",
                "Email check failed: ${e.message}",
                e
            )

            showMessage(
                "Could not verify email availability. Please try again."
            )

            return false
        }

        if (emailTaken) {
            showMessage(
                "This email is already registered. Try signing in."
            )
            return false
        }

        return true
    }

    // ========================================================
    // USERNAME AVAILABILITY
    // ========================================================

    private suspend fun checkUsernameAvailability(
        username: String
    ): Boolean {

        val usernameTaken = try {
            repository.isUsernameTaken(username)
        } catch (e: Exception) {
            Log.e(
                "RegisterActivity",
                "Username check failed: ${e.message}",
                e
            )

            showMessage(
                "Could not verify username availability. Please try again."
            )

            return false
        }

        if (usernameTaken) {
            showMessage(
                "This username is already taken. Please choose another."
            )
            return false
        }

        return true
    }

    // ========================================================
    // CREATE ACCOUNT
    // ========================================================

    private suspend fun createAccount(
        email: String,
        username: String,
        password: String,
        storeName: String
    ) {

        val result = repository.signUp(
            email,
            username,
            password,
            storeName
        )

        if (result.isFailure) {
            val error = result.exceptionOrNull()

            Log.e(
                "RegisterActivity",
                "Sign up error: ${error?.message}",
                error
            )

            showMessage(mapRegisterError(error))
            return
        }

        val user = result.getOrNull()

        // Supabase may return empty identities when the email
        // is already registered.
        if (user != null && user.identities.isNullOrEmpty()) {
            showMessage(
                "This email is already registered. Try signing in."
            )
            return
        }

        navigateToOtpVerification(email, username)
    }

    // ========================================================
    // OTP VERIFICATION NAVIGATION
    // ========================================================

    private fun navigateToOtpVerification(
        email: String,
        username: String
    ) {

        showMessage(
            "Account created. Verification code sent to $email."
        )

        val intent = Intent(
            this,
            VerifyOtpActivity::class.java
        ).apply {
            putExtra("email", email)
            putExtra("username", username)
            putExtra("mode", "signup")
        }

        startActivity(intent)
        finish()
    }

    // ========================================================
    // ERROR HANDLING
    // ========================================================

    private fun mapRegisterError(error: Throwable?): String {
        val raw = error?.message.orEmpty()
        val lower = raw.lowercase()

        return when {
            isUsernameTakenError(raw, lower) ->
                "This username is already taken. Please choose another."

            isEmailTakenError(lower) ->
                "This email is already registered. Try signing in."

            isInvalidEmailError(lower) ->
                "Please enter a valid email address."

            isWeakPasswordError(lower) ->
                "Password is too weak. Use a stronger password."

            isRateLimitError(lower) ->
                "Too many attempts. Please try again later."

            isNetworkError(lower) ->
                "No internet connection. Please check your network."

            else ->
                "Something went wrong. Please try again."
        }
    }

    private fun isUsernameTakenError(
        raw: String,
        lower: String
    ): Boolean {
        return raw == "USERNAME_TAKEN" ||
                (lower.contains("username") && lower.contains("taken"))
    }

    private fun isEmailTakenError(message: String): Boolean {
        val keywords = listOf(
            "already registered",
            "already exists",
            "user already",
            "email exists"
        )

        return keywords.any { message.contains(it) }
    }

    private fun isInvalidEmailError(message: String): Boolean {
        return message.contains("invalid email") ||
                message.contains("email format")
    }

    private fun isWeakPasswordError(message: String): Boolean {
        return message.contains("weak password") ||
                message.contains("password should")
    }

    private fun isRateLimitError(message: String): Boolean {
        return message.contains("rate limit") ||
                message.contains("too many")
    }

    private fun isNetworkError(message: String): Boolean {
        val keywords = listOf(
            "unable to resolve host",
            "no address associated",
            "failed to connect",
            "timeout",
            "connection refused",
            "network",
            "socket"
        )

        return keywords.any { message.contains(it) }
    }

    // ========================================================
    // TOAST MESSAGE HELPER
    // ========================================================

    private fun showMessage(
        message: String,
        duration: Int = Toast.LENGTH_LONG
    ) {
        Toast.makeText(
            this,
            message,
            duration
        ).show()
    }
}

// ============================================================
// REGISTER SCREEN - JETPACK COMPOSE
// ============================================================

@Composable
fun RegisterScreen(
    onRegisterClick: (
        String,
        String,
        String,
        String,
        String,
        () -> Unit
    ) -> Unit,
    onLoginClick: () -> Unit
) {

    var email by rememberSaveable { mutableStateOf("") }
    var storeName by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }

    var isLoading by remember { mutableStateOf(false) }

    var passwordVisible by rememberSaveable {
        mutableStateOf(false)
    }

    var confirmPasswordVisible by rememberSaveable {
        mutableStateOf(false)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    val passwordStrength = remember(password) {
        evaluatePassword(password)
    }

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
                    .width(180.dp)
                    .height(72.dp)
            )

            Spacer(Modifier.height(16.dp))

            Text(
                "Create Account",
                style = MaterialTheme.typography.titleLarge,
                color = primaryColor,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(8.dp))

            Text(
                "Sign up to get started",
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant
            )

            Spacer(Modifier.height(24.dp))

            // EMAIL FIELD

            OutlinedTextField(
                value = email,
                onValueChange = { email = it.trim() },
                label = { Text("Email") },
                placeholder = { Text("your@email.com") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading
            )

            Spacer(Modifier.height(12.dp))

            // STORE NAME FIELD

            OutlinedTextField(
                value = storeName,
                onValueChange = {
                    storeName = filterStoreNameInput(it)
                },
                label = { Text("Store Name") },
                placeholder = { Text("Enter your store name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading
            )

            Spacer(Modifier.height(12.dp))

            // USERNAME FIELD

            OutlinedTextField(
                value = username,
                onValueChange = {
                    username = filterUsernameInput(it)
                },
                label = { Text("Username") },
                placeholder = {
                    Text("3–30 chars, letters/numbers/underscore")
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading,
                supportingText = {
                    if (username.isNotEmpty()) {
                        val isValid = username.length in 3..30

                        Text(
                            if (isValid) {
                                "Username is valid."
                            } else {
                                "Username must be 3–30 characters."
                            },
                            color = if (isValid) {
                                Color(0xFF2E7D32)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            )

            Spacer(Modifier.height(12.dp))

            // PASSWORD FIELD

            OutlinedTextField(
                value = password,
                onValueChange = {
                    if (!it.contains('*')) {
                        password = it
                    }
                },
                label = { Text("Password") },
                placeholder = {
                    Text("Min 8 chars, letter + number + symbol")
                },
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
                enabled = !isLoading,
                trailingIcon = {
                    IconButton(
                        onClick = {
                            passwordVisible = !passwordVisible
                        },
                        enabled = !isLoading
                    ) {
                        Icon(
                            if (passwordVisible) {
                                Icons.Default.Visibility
                            } else {
                                Icons.Default.VisibilityOff
                            },
                            contentDescription = "Toggle password visibility",
                            tint = onSurfaceVariant
                        )
                    }
                }
            )

            if (password.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))

                PasswordStrengthIndicator(
                    strength = passwordStrength
                )
            }

            Spacer(Modifier.height(12.dp))

            // CONFIRM PASSWORD FIELD

            OutlinedTextField(
                value = confirmPassword,
                onValueChange = {
                    if (!it.contains('*')) {
                        confirmPassword = it
                    }
                },
                label = { Text("Confirm Password") },
                placeholder = {
                    Text("Confirm your password")
                },
                visualTransformation = if (confirmPasswordVisible) {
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
                enabled = !isLoading,
                trailingIcon = {
                    IconButton(
                        onClick = {
                            confirmPasswordVisible =
                                !confirmPasswordVisible
                        },
                        enabled = !isLoading
                    ) {
                        Icon(
                            if (confirmPasswordVisible) {
                                Icons.Default.Visibility
                            } else {
                                Icons.Default.VisibilityOff
                            },
                            contentDescription =
                                "Toggle confirm password visibility",
                            tint = onSurfaceVariant
                        )
                    }
                },
                supportingText = {
                    if (
                        confirmPassword.isNotEmpty() &&
                        password.isNotEmpty()
                    ) {
                        val match = password == confirmPassword

                        Text(
                            if (match) {
                                "Passwords match."
                            } else {
                                "Passwords do not match."
                            },
                            color = if (match) {
                                Color(0xFF2E7D32)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            )

            Spacer(Modifier.height(24.dp))

            // SUBMIT VALIDATION

            val canSubmit = !isLoading &&
                    email.isNotBlank() &&
                    storeName.isNotBlank() &&
                    username.length in 3..30 &&
                    passwordStrength.isValid &&
                    password == confirmPassword

            // REGISTER BUTTON

            Button(
                onClick = {
                    if (!isLoading) {
                        isLoading = true

                        onRegisterClick(
                            email,
                            storeName,
                            username,
                            password,
                            confirmPassword
                        ) {
                            isLoading = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor
                )
            ) {

                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        "Sign Up",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // LOGIN NAVIGATION

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    "Already have an account?",
                    color = onSurfaceVariant
                )

                TextButton(
                    onClick = onLoginClick,
                    enabled = !isLoading
                ) {
                    Text(
                        "Sign In",
                        color = primaryColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

// ============================================================
// PASSWORD STRENGTH INDICATOR
// ============================================================

@Composable
private fun PasswordStrengthIndicator(
    strength: PasswordStrength
) {

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {

            val segments = listOf(
                strength.hasMinLength,
                strength.hasLetter,
                strength.hasNumber,
                strength.hasSpecial
            )

            segments.forEach { isPassed ->

                val segmentColor = when {
                    strength.hasForbidden ->
                        Color(0xFFC62828)

                    isPassed ->
                        strength.strengthColor

                    else ->
                        Color(0xFFE0E0E0)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .background(
                            segmentColor,
                            RoundedCornerShape(3.dp)
                        )
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = when {
                    strength.hasForbidden ->
                        "Password cannot contain *"

                    strength.isValid ->
                        "Strong password "

                    else ->
                        "Password strength: ${strength.strengthLabel}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = strength.strengthColor,
                fontWeight = if (strength.isValid) {
                    FontWeight.Bold
                } else {
                    FontWeight.Medium
                },
                fontSize = 12.sp
            )

            Text(
                text = "${strength.passedCount}/4",
                style = MaterialTheme.typography.bodySmall,
                color = strength.strengthColor,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}
