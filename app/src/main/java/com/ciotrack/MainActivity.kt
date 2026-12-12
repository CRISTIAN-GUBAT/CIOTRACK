package com.ciotrack

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.admin.AdminDashboardActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var isLoading by mutableStateOf(true)

    @Suppress("TooGenericExceptionCaught")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        lifecycleScope.launch {
            try {
                // ✅ NOTE: Admin account is created directly via the database SQL script.
                // ✅ Please refer to your database configuration for the admin credentials.
                // ✅ No need to auto-create the admin account from the app code.

                val user = repository.getCurrentUser()
                Log.d("MainActivity", "Current user: $user")

                isLoading = false

                if (user != null) {
                    // Check role to navigate to correct dashboard
                    val role = repository.getUserRoleFromDatabase(user.id)
                    Log.d("MainActivity", "User role: $role")

                    when (role) {
                        "archived" -> {
                            Log.d("MainActivity", "User is archived, signing out")
                            repository.signOut()
                            navigateToLogin()
                        }
                        "admin" -> {
                            Log.d("MainActivity", "Admin user, navigating to AdminDashboard")
                            navigateToAdminDashboard()
                        }
                        else -> {
                            Log.d("MainActivity", "Store owner, navigating to Dashboard")
                            navigateToDashboard()
                        }
                    }
                } else {
                    Log.d("MainActivity", "No user, navigating to Login")
                    navigateToLogin()
                }
            } catch (e: RuntimeException) { // ✅ Changed to RuntimeException
                Log.e("MainActivity", "Error: ${e.message}", e)
                isLoading = false
                navigateToLogin()
            }
        }

        setContent {
            CIOTRACKTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (isLoading) {
                        LoadingScreen()
                    }
                }
            }
        }
    }

    private fun navigateToLogin() {
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun navigateToDashboard() {
        startActivity(Intent(this, DashboardActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun navigateToAdminDashboard() {
        startActivity(Intent(this, AdminDashboardActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }
}

@Composable
fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(48.dp),
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Loading...",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
    }
}