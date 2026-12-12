package com.ciotrack.ui.auth

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class VerifyOtpActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        val email = intent.getStringExtra("email") ?: ""
        val username = intent.getStringExtra("username") ?: ""
        val mode = intent.getStringExtra("mode") ?: "signup"

        if (email.isEmpty()) {
            Toast.makeText(this, "Email is missing", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        setContent {
            CIOTRACKTheme {
                VerifyOtpScreen(
                    email = email,
                    onVerifyClick = { otp, setLoading ->
                        performVerify(email, username, otp, mode, setLoading)
                    },
                    onResendClick = { performResend(email, mode) },
                    onBackClick = {
                        if (mode == "reset") {
                            startActivity(Intent(this, LoginActivity::class.java))
                        } else {
                            startActivity(Intent(this, RegisterActivity::class.java))
                        }
                        finish()
                    }
                )
            }
        }
    }

    private fun performVerify(
        email: String,
        username: String,
        otp: String,
        mode: String,
        setLoading: (Boolean) -> Unit
    ) {
        // ✅ 8-digit validation
        if (otp.length != 8) {
            Toast.makeText(this, "Please enter the 8-digit OTP", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            setLoading(true)
            try {
                if (mode == "signup") {
                    val result = repository.verifySignupOtp(email, otp)
                    if (result.isSuccess) {
                        Toast.makeText(
                            this@VerifyOtpActivity,
                            "Email verified! Please log in.",
                            Toast.LENGTH_LONG
                        ).show()

                        startActivity(
                            Intent(this@VerifyOtpActivity, LoginActivity::class.java).apply {
                                putExtra("registered_username", username)
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            }
                        )
                        finish()
                    } else {
                        Toast.makeText(
                            this@VerifyOtpActivity,
                            result.exceptionOrNull()?.message ?: "Verification failed",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    // reset mode
                    val result = repository.verifyPasswordResetOtp(email, otp)
                    if (result.isSuccess) {
                        startActivity(
                            Intent(this@VerifyOtpActivity, ResetPasswordActivity::class.java)
                                .apply { putExtra("email", email) }
                        )
                        finish()
                    } else {
                        Toast.makeText(
                            this@VerifyOtpActivity,
                            result.exceptionOrNull()?.message ?: "Verification failed",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: CancellationException) {
                // Activity destroyed / coroutine cancelled — let it propagate
                throw e
            } catch (e: Exception) {
                // The repository methods return Result for expected failures, so this
                // branch is only reached for unexpected runtime errors. Log the full
                // exception but show a generic message to the user (never leak internals).
                Log.e("VerifyOtpActivity", "Unexpected verify error", e)
                Toast.makeText(
                    this@VerifyOtpActivity,
                    "Something went wrong. Please try again.",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                setLoading(false)
            }
        }
    }

    private fun performResend(email: String, mode: String) {
        lifecycleScope.launch {
            try {
                val result = if (mode == "signup") {
                    repository.resendSignupOtp(email)
                } else {
                    repository.sendPasswordResetOtp(email)
                }
                if (result.isSuccess) {
                    Toast.makeText(
                        this@VerifyOtpActivity,
                        "OTP resent to $email",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        this@VerifyOtpActivity,
                        result.exceptionOrNull()?.message ?: "Failed to resend",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("VerifyOtpActivity", "Unexpected resend error", e)
                Toast.makeText(
                    this@VerifyOtpActivity,
                    "Failed to resend OTP. Please try again.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifyOtpScreen(
    email: String,
    onVerifyClick: (String, (Boolean) -> Unit) -> Unit,
    onResendClick: () -> Unit,
    onBackClick: () -> Unit
) {
    var otp by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    val primaryColor = MaterialTheme.colorScheme.primary

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Verify Email") },
                navigationIcon = {
                    IconButton(onClick = onBackClick, enabled = !isLoading) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "Enter OTP",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = primaryColor
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "We sent an 8-digit code to $email",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))

            OutlinedTextField(
                value = otp,
                // ✅ Limit sa 8 digits
                onValueChange = { otp = it.filter { c -> c.isDigit() }.take(8) },
                label = { Text("8-digit code") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                enabled = !isLoading
            )

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = {
                    if (!isLoading && otp.length == 8) {
                        onVerifyClick(otp) { newLoading -> isLoading = newLoading }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(12.dp),
                // ✅ Enable lang kapag 8 digits
                enabled = !isLoading && otp.length == 8
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Verify", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onResendClick, enabled = !isLoading) {
                Text("Resend OTP", color = primaryColor)
            }
        }
    }
}