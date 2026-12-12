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

private fun isValidEmail(email: String): Boolean {
    return android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()
}

private val ALLOWED_SPECIAL_CHARS = "!@#$%^&()_+-=[]{};':\",./<>?|\\`~"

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

private fun evaluatePassword(password: String): PasswordStrength {
    return PasswordStrength(
        hasMinLength = password.length >= 8,
        hasLetter = password.any { it.isLetter() },
        hasNumber = password.any { it.isDigit() },
        hasSpecial = password.any { it in ALLOWED_SPECIAL_CHARS },
        hasForbidden = password.contains('*')
    )
}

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

    private fun performRegister(
        email: String,
        storeName: String,
        username: String,
        password: String,
        confirmPassword: String
    ) {
        if (!validateInputs(email, storeName, username, password, confirmPassword)) {
            return
        }

        lifecycleScope.launch {
            try {
                val emailTaken = try {
                    repository.isEmailTaken(email)
                } catch (e: RuntimeException) { // ✅ Changed to RuntimeException
                    Log.e("RegisterActivity", "Email check failed: ${e.message}", e)
                    Toast.makeText(
                        this@RegisterActivity,
                        "Could not verify email availability. Please try again.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                if (emailTaken) {
                    Toast.makeText(
                        this@RegisterActivity,
                        "This email is already registered. Try signing in.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val usernameTaken = try {
                    repository.isUsernameTaken(username)
                } catch (e: RuntimeException) { // ✅ Changed to RuntimeException
                    Log.e("RegisterActivity", "Username check failed: ${e.message}", e)
                    Toast.makeText(
                        this@RegisterActivity,
                        "Could not verify username availability. Please try again.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                if (usernameTaken) {
                    Toast.makeText(
                        this@RegisterActivity,
                        "This username is already taken. Please choose another.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val result = repository.signUp(email, username, password, storeName)
                if (result.isSuccess) {
                    val user = result.getOrNull()

                    if (user != null && user.identities.isNullOrEmpty()) {
                        Toast.makeText(
                            this@RegisterActivity,
                            "This email is already registered. Try signing in.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@launch
                    }

                    Toast.makeText(
                        this@RegisterActivity,
                        "Account created. Verification code sent to $email.",
                        Toast.LENGTH_LONG
                    ).show()

                    startActivity(
                        Intent(this@RegisterActivity, VerifyOtpActivity::class.java).apply {
                            putExtra("email", email)
                            putExtra("username", username)
                            putExtra("mode", "signup")
                        }
                    )
                    finish()
                } else {
                    val error = result.exceptionOrNull()
                    Log.e("RegisterActivity", "Sign up error: ${error?.message}", error)
                    Toast.makeText(
                        this@RegisterActivity,
                        mapRegisterError(error),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: RuntimeException) { // ✅ Changed to RuntimeException
                Log.e("RegisterActivity", "Exception: ${e.message}", e)
                Toast.makeText(
                    this@RegisterActivity,
                    mapRegisterError(e),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun validateInputs(
        email: String,
        storeName: String,
        username: String,
        password: String,
        confirmPassword: String
    ): Boolean {
        val anyFieldEmpty = email.isEmpty() || storeName.isEmpty() || username.isEmpty() ||
                password.isEmpty() || confirmPassword.isEmpty()

        if (anyFieldEmpty) {
            Toast.makeText(this, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
            return false
        }

        if (!isValidEmail(email)) {
            Toast.makeText(this, "Please enter a valid email address.", Toast.LENGTH_LONG).show()
            return false
        }

        if (storeName.length < 2) {
            Toast.makeText(this, "Store name must be at least 2 characters.", Toast.LENGTH_LONG).show()
            return false
        }

        if (username.length !in 3..30) {
            Toast.makeText(this, "Username must be 3–30 characters.", Toast.LENGTH_LONG).show()
            return false
        }

        if (password.contains('*')) {
            Toast.makeText(
                this,
                "Password cannot contain the '*' character.",
                Toast.LENGTH_LONG
            ).show()
            return false
        }

        if (password.length < 8) {
            Toast.makeText(this, "Password must be at least 8 characters.", Toast.LENGTH_LONG).show()
            return false
        }

        if (password.none { it.isLetter() }) {
            Toast.makeText(this, "Password must contain at least 1 letter.", Toast.LENGTH_LONG).show()
            return false
        }

        if (password.none { it.isDigit() }) {
            Toast.makeText(this, "Password must contain at least 1 number.", Toast.LENGTH_LONG).show()
            return false
        }

        if (password.none { it in ALLOWED_SPECIAL_CHARS }) {
            Toast.makeText(
                this,
                "Password must contain at least 1 special character (!@#\$%^& etc.).",
                Toast.LENGTH_LONG
            ).show()
            return false
        }

        if (password != confirmPassword) {
            Toast.makeText(this, "Passwords do not match.", Toast.LENGTH_LONG).show()
            return false
        }

        return true
    }

    private fun mapRegisterError(error: Throwable?): String {
        val raw = error?.message ?: ""
        val lower = raw.lowercase()

        if (raw == "USERNAME_TAKEN" || (lower.contains("username") && lower.contains("taken"))) {
            return "This username is already taken. Please choose another."
        }

        if (lower.containsAny(EmailExistsKeywords)) {
            return "This email is already registered. Try signing in."
        }

        if (lower.contains("invalid email") || lower.contains("email format")) {
            return "Please enter a valid email address."
        }

        if (lower.contains("weak password") || lower.contains("password should")) {
            return "Password is too weak. Use a stronger password."
        }

        if (lower.contains("rate limit") || lower.contains("too many")) {
            return "Too many attempts. Please try again later."
        }

        if (lower.containsAny(NetworkErrorKeywords)) {
            return "No internet connection. Please check your network."
        }

        return "Something went wrong. Please try again."
    }

    private fun String.containsAny(keywords: List<String>): Boolean {
        return keywords.any { this.contains(it) }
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

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline

    val passwordStrength = remember(password) { evaluatePassword(password) }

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

            OutlinedTextField(
                value = email,
                onValueChange = { email = it.trim() },
                label = { Text("Email") },
                placeholder = { Text("your@email.com") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = storeName,
                onValueChange = { storeName = filterStoreNameInput(it) },
                label = { Text("Store Name") },
                placeholder = { Text("Enter your store name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = username,
                onValueChange = { username = filterUsernameInput(it) },
                label = { Text("Username") },
                placeholder = { Text("3–30 chars, letters/numbers/underscore") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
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
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = password,
                onValueChange = {
                    if (!it.contains('*')) {
                        password = it
                    }
                },
                label = { Text("Password") },
                placeholder = { Text("Min 8 chars, letter + number + symbol") },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading,
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = !isLoading) {
                        Icon(
                            if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            "Toggle", tint = onSurfaceVariant
                        )
                    }
                }
            )

            if (password.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                PasswordStrengthIndicator(strength = passwordStrength)
            }

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = confirmPassword,
                onValueChange = {
                    if (!it.contains('*')) {
                        confirmPassword = it
                    }
                },
                label = { Text("Confirm Password") },
                placeholder = { Text("Confirm your password") },
                visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                ),
                enabled = !isLoading,
                trailingIcon = {
                    IconButton(onClick = { confirmPasswordVisible = !confirmPasswordVisible }, enabled = !isLoading) {
                        Icon(
                            if (confirmPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            "Toggle", tint = onSurfaceVariant
                        )
                    }
                },
                supportingText = {
                    if (confirmPassword.isNotEmpty() && password.isNotEmpty()) {
                        val match = password == confirmPassword
                        Text(
                            if (match) "Passwords match." else "Passwords do not match.",
                            color = if (match) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            )
            Spacer(Modifier.height(24.dp))

            val canSubmit = !isLoading &&
                    email.isNotBlank() &&
                    storeName.isNotBlank() &&
                    username.length in 3..30 &&
                    passwordStrength.isValid &&
                    password == confirmPassword

            Button(
                onClick = {
                    if (!isLoading) {
                        isLoading = true
                        onRegisterClick(email, storeName, username, password, confirmPassword)
                        isLoading = false
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(containerColor = primaryColor)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Sign Up", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Already have an account?", color = onSurfaceVariant)
                TextButton(onClick = onLoginClick, enabled = !isLoading) {
                    Text("Sign In", color = primaryColor, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PasswordStrengthIndicator(strength: PasswordStrength) {
    Column(modifier = Modifier.fillMaxWidth()) {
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
                    strength.hasForbidden -> Color(0xFFC62828)
                    isPassed -> strength.strengthColor
                    else -> Color(0xFFE0E0E0)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .background(segmentColor, RoundedCornerShape(3.dp))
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
                    strength.hasForbidden -> "Password cannot contain *"
                    strength.isValid -> "Strong password "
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
                color = strength.strengthColor,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}