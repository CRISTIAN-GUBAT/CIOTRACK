package com.ciotrack.ui.auth

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.launch

class ResetPasswordActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        setContent {
            CIOTRACKTheme {
                ResetPasswordScreen(
                    onResetClick = { newPass, confirmPass -> performReset(newPass, confirmPass) }
                )
            }
        }
    }

    private fun performReset(newPass: String, confirmPass: String) {
        if (newPass.length < 8) {
            Toast.makeText(this, "Password must be at least 8 characters", Toast.LENGTH_LONG).show()
            return
        }
        if (newPass != confirmPass) {
            Toast.makeText(this, "Passwords do not match", Toast.LENGTH_LONG).show()
            return
        }

        lifecycleScope.launch {
            val result = repository.updatePassword(newPass)
            if (result.isSuccess) {
                Toast.makeText(
                    this@ResetPasswordActivity,
                    "Password updated! Please sign in.",
                    Toast.LENGTH_LONG
                ).show()

                repository.signOut()

                startActivity(
                    Intent(this@ResetPasswordActivity, LoginActivity::class.java)
                        .apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK }
                )
                finish()
            } else {
                Toast.makeText(
                    this@ResetPasswordActivity,
                    result.exceptionOrNull()?.message ?: "Failed",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

// ============================================================
// PASSWORD FIELD — bundled state + callbacks (2 params)
// ============================================================

private data class PasswordFieldState(
    val value: String,
    val label: String,
    val isVisible: Boolean,
    val isEnabled: Boolean
)

private data class PasswordFieldCallbacks(
    val onValueChange: (String) -> Unit,
    val onToggleVisibility: () -> Unit
)

@Composable
private fun PasswordField(
    state: PasswordFieldState,
    callbacks: PasswordFieldCallbacks
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    OutlinedTextField(
        value = state.value,
        onValueChange = callbacks.onValueChange,
        label = { Text(state.label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        visualTransformation = if (state.isVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = primaryColor,
            unfocusedBorderColor = outlineColor
        ),
        enabled = state.isEnabled,
        trailingIcon = {
            IconButton(onClick = callbacks.onToggleVisibility, enabled = state.isEnabled) {
                Icon(
                    if (state.isVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    "Toggle", tint = onSurfaceVariant
                )
            }
        }
    )
}

@Composable
fun ResetPasswordScreen(onResetClick: (String, String) -> Unit) {
    var newPassword by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var showPass by rememberSaveable { mutableStateOf(false) }
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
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
                "New Password",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = primaryColor
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Enter your new password",
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))

            PasswordField(
                state = PasswordFieldState(
                    value = newPassword,
                    label = "New Password",
                    isVisible = showPass,
                    isEnabled = !isLoading
                ),
                callbacks = PasswordFieldCallbacks(
                    onValueChange = { newPassword = it },
                    onToggleVisibility = { showPass = !showPass }
                )
            )
            Spacer(Modifier.height(12.dp))

            PasswordField(
                state = PasswordFieldState(
                    value = confirmPassword,
                    label = "Confirm New Password",
                    isVisible = showConfirm,
                    isEnabled = !isLoading
                ),
                callbacks = PasswordFieldCallbacks(
                    onValueChange = { confirmPassword = it },
                    onToggleVisibility = { showConfirm = !showConfirm }
                )
            )
            Spacer(Modifier.height(24.dp))

            Button(
                onClick = {
                    if (!isLoading) {
                        isLoading = true
                        onResetClick(newPassword, confirmPassword)
                        isLoading = false
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(containerColor = primaryColor)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Update Password", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}