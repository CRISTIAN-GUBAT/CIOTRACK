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
import androidx.compose.material.icons.automirrored.filled.List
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.history.TransactionHistoryActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val ALLOWED_SPECIAL_CHARS = "!@#$%^&()_+-=[]{};':\",./<>?|\\`~"

class ProfileActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var user by mutableStateOf<User?>(null)
    private var isLoading by mutableStateOf(true)
    private var showPasswordDialog by mutableStateOf(false)
    private var showEditNameDialog by mutableStateOf(false)
    private var newName by mutableStateOf("")
    private var currentPassword by mutableStateOf("")
    private var newPassword by mutableStateOf("")
    private var confirmPassword by mutableStateOf("")
    private var isLoggingOut by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    private var selectedTab by mutableStateOf(4)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        lifecycleScope.launch {
            var currentUser = repository.getCurrentUser()
            var attempts = 0
            while (currentUser == null && attempts < 5) {
                Log.d("ProfileActivity", "Attempt ${attempts + 1}: User is null, retrying...")
                delay(300)
                currentUser = repository.getCurrentUser()
                attempts++
            }

            if (currentUser != null) {
                Log.d("ProfileActivity", "User found: username=${currentUser.username}, role=${currentUser.role}")
                loadUserProfile(currentUser)
            } else {
                Log.e("ProfileActivity", "Current user is null after multiple attempts")
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@ProfileActivity, errorMessage, Toast.LENGTH_SHORT).show()
                navigateToLogin()
            }
        }

        setContent {
            CIOTRACKTheme {
                ProfileScreen(
                    user = user,
                    isLoading = isLoading,
                    isLoggingOut = isLoggingOut,
                    errorMessage = errorMessage,
                    onBackClick = {
                        setResult(RESULT_OK)
                        finish()
                    },
                    onChangePassword = {
                        showPasswordDialog = true
                    },
                    onEditName = {
                        newName = user?.fullName ?: ""
                        showEditNameDialog = true
                    },
                    onLogout = {
                        performLogout()
                    },
                    onRetry = {
                        lifecycleScope.launch {
                            val currentUser = repository.getCurrentUser()
                            if (currentUser != null) {
                                loadUserProfile(currentUser)
                            }
                        }
                    },
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
                        if (tab == selectedTab) return@ProfileScreen
                        selectedTab = tab
                        when (tab) {
                            0 -> {
                                val i = Intent(this@ProfileActivity, DashboardActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            1 -> {
                                val i = Intent(this@ProfileActivity, CaptureActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            2 -> {
                                val i = Intent(this@ProfileActivity, TransactionHistoryActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            3 -> {
                                val i = Intent(this@ProfileActivity, AccountManagementActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                        }
                    }
                )

                if (showPasswordDialog) {
                    ChangePasswordDialog(
                        currentPassword = currentPassword,
                        onCurrentPasswordChange = { currentPassword = it },
                        newPassword = newPassword,
                        onNewPasswordChange = { newPassword = it },
                        confirmPassword = confirmPassword,
                        onConfirmPasswordChange = { confirmPassword = it },
                        onConfirm = { changePassword() },
                        onDismiss = {
                            showPasswordDialog = false
                            currentPassword = ""
                            newPassword = ""
                            confirmPassword = ""
                        },
                        isLoading = isLoading
                    )
                }

                if (showEditNameDialog) {
                    // ✅ Store owners edit their STORE NAME, everyone else edits their full name
                    val isStoreOwner = user?.role == "store_owner"
                    EditNameDialog(
                        name = newName,
                        onNameChange = { newName = it },
                        onConfirm = { updateProfileName() },
                        onDismiss = {
                            showEditNameDialog = false
                            newName = user?.fullName ?: ""
                        },
                        isLoading = isLoading,
                        isStoreName = isStoreOwner
                    )
                }
            }
        }
    }

    private suspend fun loadUserProfile(currentUser: User) {
        isLoading = true
        errorMessage = null

        try {
            val profile = repository.getUserProfileFromDatabase(currentUser.id)

            if (profile != null) {
                user = User(
                    id = currentUser.id,
                    username = profile.username,
                    fullName = profile.fullName,
                    storeName = profile.storeName,
                    email = profile.email,
                    role = profile.role,
                    createdAt = profile.createdAt,
                    lastLogin = currentUser.lastLogin
                )
            } else {
                user = User(
                    id = currentUser.id,
                    username = currentUser.username,
                    fullName = currentUser.fullName,
                    storeName = currentUser.storeName,
                    email = currentUser.email,
                    role = currentUser.role,
                    createdAt = currentUser.createdAt,
                    lastLogin = currentUser.lastLogin
                )
            }
        } catch (e: Throwable) { // ✅ Changed from Exception to Throwable
            Log.e("ProfileActivity", "Error loading profile: ${e.message}", e)
            errorMessage = "Error loading profile: ${e.message}"
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
        }

        isLoading = false
    }

    private fun changePassword() {
        if (currentPassword.isEmpty() || newPassword.isEmpty() || confirmPassword.isEmpty()) {
            Toast.makeText(this, "Please fill in all fields.", Toast.LENGTH_SHORT).show()
            return
        }

        if (newPassword.contains('*')) {
            Toast.makeText(
                this,
                "Password cannot contain the '*' character.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (newPassword.length < 8) {
            Toast.makeText(
                this,
                "Password must be at least 8 characters.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (newPassword.none { it.isLetter() }) {
            Toast.makeText(
                this,
                "Password must contain at least 1 letter.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (newPassword.none { it.isDigit() }) {
            Toast.makeText(
                this,
                "Password must contain at least 1 number.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (newPassword.none { it in ALLOWED_SPECIAL_CHARS }) {
            Toast.makeText(
                this,
                "Password must contain at least 1 special character (!@#\$%^& etc.).",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (newPassword != confirmPassword) {
            Toast.makeText(this, "Passwords do not match.", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val result = repository.changePassword(currentPassword, newPassword)
                if (result.isSuccess) {
                    Toast.makeText(
                        this@ProfileActivity,
                        "Password updated successfully!",
                        Toast.LENGTH_SHORT
                    ).show()
                    showPasswordDialog = false
                    currentPassword = ""
                    newPassword = ""
                    confirmPassword = ""
                } else {
                    val error = result.exceptionOrNull()
                    Log.e("ProfileActivity", "Change password error: ${error?.message}", error)
                    Toast.makeText(
                        this@ProfileActivity,
                        mapPasswordError(error),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Throwable) { // ✅ Changed from Exception to Throwable
                Log.e("ProfileActivity", "Exception: ${e.message}", e)
                Toast.makeText(
                    this@ProfileActivity,
                    mapPasswordError(e),
                    Toast.LENGTH_LONG
                ).show()
            }
            isLoading = false
        }
    }

    private fun mapPasswordError(error: Throwable?): String {
        val raw = error?.message ?: ""
        val lower = raw.lowercase()

        return when {
            lower.contains("current password") && lower.contains("incorrect") ->
                "Current password is incorrect."
            lower.contains("invalid") && lower.contains("password") ->
                "Current password is incorrect."
            lower.contains("same password") ||
                    lower.contains("must be different") ->
                "New password must be different from the current one."
            lower.contains("weak password") ->
                "Password is too weak. Use a stronger password."
            lower.contains("rate limit") ||
                    lower.contains("too many") ->
                "Too many attempts. Please try again later."
            lower.contains("network") ||
                    lower.contains("timeout") ||
                    lower.contains("connection") ->
                "No internet connection. Please check your network."
            else ->
                "Failed to update password. Please try again."
        }
    }

    private fun updateProfileName() {
        if (newName.isEmpty()) {
            Toast.makeText(this, "Name cannot be empty.", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            isLoading = true
            try {
                val currentUser = user
                if (currentUser != null) {
                    val result = repository.updateProfileName(currentUser.id, newName)
                    if (result.isSuccess) {
                        Toast.makeText(
                            this@ProfileActivity,
                            "Name updated successfully!",
                            Toast.LENGTH_SHORT
                        ).show()
                        showEditNameDialog = false

                        val refreshedUser = repository.getCurrentUser()
                        if (refreshedUser != null) {
                            loadUserProfile(refreshedUser)
                        }

                        setResult(RESULT_OK)
                    } else {
                        Toast.makeText(
                            this@ProfileActivity,
                            "Failed to update name. Please try again.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Throwable) { // ✅ Changed from Exception to Throwable
                Log.e("ProfileActivity", "Update name error: ${e.message}", e)
                Toast.makeText(
                    this@ProfileActivity,
                    "Something went wrong. Please try again.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            isLoading = false
        }
    }

    private fun performLogout() {
        isLoggingOut = true

        lifecycleScope.launch {
            try {
                repository.signOut()
                user = null
                navigateToLogin()
            } catch (e: Throwable) { // ✅ Changed from Exception to Throwable
                Toast.makeText(
                    this@ProfileActivity,
                    "Error during logout: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
                isLoggingOut = false
            }
        }
    }

    private fun navigateToLogin() {
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 4
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    user: User?,
    isLoading: Boolean,
    isLoggingOut: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onChangePassword: () -> Unit,
    onEditName: () -> Unit,
    onLogout: () -> Unit,
    onRetry: () -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMMM dd, yyyy", Locale.US) }
    val timeFormat = remember { SimpleDateFormat("hh:mma", Locale.US) }
    val currentUser = user

    val currentDateTime = remember { mutableStateOf(Date()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60000)
            currentDateTime.value = Date()
        }
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gradientBrush = Brush.horizontalGradient(
        colors = if (isDark) {
            listOf(Color(0xFF0D47A1), Color(0xFF051E4A))
        } else {
            listOf(Color(0xFF1A73E8), Color(0xFF0D47A1))
        }
    )

    // ✅ ONLY admin has no navigation bar.
    // User + Store Owner both keep the bottom navigation.
    val isAdmin = currentUser?.role == "admin"

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "My Profile",
                        fontWeight = FontWeight.Bold,
                        color = onPrimaryColor
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = onPrimaryColor
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = primaryColor
                )
            )
        },
        bottomBar = {
            // ✅ Hide navigation ONLY for admin
            if (!isAdmin) {
                NavigationBar(
                    containerColor = surfaceColor
                ) {
                    NavigationBarItem(
                        icon = { Icon(Icons.Default.Home, contentDescription = "Dashboard") },
                        label = { Text("Dashboard") },
                        selected = selectedTab == 0,
                        onClick = { onTabSelected(0) }
                    )

                    NavigationBarItem(
                        icon = { Icon(Icons.Default.Add, contentDescription = "Capture") },
                        label = { Text("Capture") },
                        selected = selectedTab == 1,
                        onClick = { onTabSelected(1) }
                    )

                    NavigationBarItem(
                        icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "History") },
                        label = { Text("History") },
                        selected = selectedTab == 2,
                        onClick = { onTabSelected(2) }
                    )

                    NavigationBarItem(
                        icon = { Icon(Icons.Default.AccountBox, contentDescription = "Accounts") },
                        label = { Text("Accounts") },
                        selected = selectedTab == 3,
                        onClick = { onTabSelected(3) }
                    )

                    NavigationBarItem(
                        icon = { Icon(Icons.Default.Person, contentDescription = "Profile") },
                        label = { Text("Profile") },
                        selected = selectedTab == 4,
                        onClick = { onTabSelected(4) }
                    )
                }
            }
        }
    ) { paddingValues ->
        if (isLoggingOut) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(backgroundColor),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = primaryColor)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Logging out...", color = onSurfaceVariant)
                }
            }
        } else if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(backgroundColor),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = primaryColor)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Loading profile...", color = onSurfaceVariant)
                }
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(backgroundColor),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(32.dp)
                ) {
                    Text(
                        "Error Loading Profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryColor,
                            contentColor = onPrimaryColor
                        )
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Retry")
                    }
                }
            }
        } else if (currentUser != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(backgroundColor)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(gradientBrush)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(100.dp)
                                .shadow(elevation = 16.dp, shape = CircleShape, clip = false)
                                .border(width = 4.dp, color = Color.White.copy(alpha = 0.3f), shape = CircleShape)
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(Color(0xFFFF6B6B), Color(0xFFFFB74D))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = currentUser.fullName
                                    .split(" ")
                                    .take(2)
                                    .joinToString("") { it.take(1) }
                                    .uppercase(),
                                style = MaterialTheme.typography.displayLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = currentUser.fullName,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "${dateFormat.format(currentDateTime.value)} at ${timeFormat.format(currentDateTime.value)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.8f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        colors = CardDefaults.cardColors(containerColor = surfaceColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Personal Information",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = onSurfaceColor
                                )
                                IconButton(
                                    onClick = onEditName,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Edit",
                                        tint = primaryColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            InfoRow(
                                icon = Icons.Default.Person,
                                label = "Username",
                                value = currentUser.username,
                                iconColor = primaryColor
                            )

                            InfoRow(
                                icon = Icons.Default.Email,
                                label = "Email",
                                value = currentUser.email.ifEmpty { "No email set" },
                                iconColor = Color(0xFF1E88E5)
                            )

                            InfoRow(
                                icon = Icons.Default.Store,
                                label = "Store Name",
                                value = currentUser.storeName.ifEmpty { currentUser.fullName },
                                iconColor = Color(0xFF43A047)
                            )

                            InfoRow(
                                icon = Icons.Default.DateRange,
                                label = "Member Since",
                                value = try {
                                    dateFormat.format(
                                        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                                            .parse(currentUser.createdAt) ?: Date()
                                    )
                                } catch (_: Throwable) { // ✅ Changed from Exception to Throwable
                                    currentUser.createdAt.take(10)
                                },
                                iconColor = Color(0xFFFF8F00)
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        colors = CardDefaults.cardColors(containerColor = surfaceColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Text(
                                "Account Security",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            ActionItem(
                                icon = Icons.Default.Lock,
                                iconColor = Color(0xFFF57C00),
                                title = "Change Password",
                                subtitle = "Update your account password",
                                onClick = onChangePassword
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )

                            ActionItem(
                                icon = Icons.AutoMirrored.Filled.Logout,
                                iconColor = MaterialTheme.colorScheme.error,
                                title = "Logout",
                                subtitle = "Sign out of your account",
                                onClick = onLogout,
                                isDanger = true
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "CIOTRACK v1.0.0",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(backgroundColor),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = primaryColor)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Loading...", color = onSurfaceVariant)
                }
            }
        }
    }
}

private fun Color.luminance(): Float {
    return (0.299f * red + 0.587f * green + 0.114f * blue)
}

@Composable
fun InfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    iconColor: Color
) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = iconColor.copy(alpha = 0.15f),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = onSurfaceVariant,
                fontWeight = FontWeight.Medium
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = onSurfaceColor,
                fontWeight = FontWeight.Normal
            )
        }
    }
}

@Composable
fun ActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    isDanger: Boolean = false
) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val errorColor = MaterialTheme.colorScheme.error

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = iconColor.copy(alpha = 0.15f),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (isDanger) errorColor else iconColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (isDanger) errorColor else onSurfaceColor
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = onSurfaceVariant
            )
        }

        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
fun ChangePasswordDialog(
    currentPassword: String,
    onCurrentPasswordChange: (String) -> Unit,
    newPassword: String,
    onNewPasswordChange: (String) -> Unit,
    confirmPassword: String,
    onConfirmPasswordChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean
) {
    var currentPasswordVisible by remember { mutableStateOf(false) }
    var newPasswordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    val isNewPasswordValid = remember(newPassword) {
        newPassword.length >= 8 &&
                newPassword.any { it.isLetter() } &&
                newPassword.any { it.isDigit() } &&
                newPassword.any { it in ALLOWED_SPECIAL_CHARS } &&
                !newPassword.contains('*')
    }

    val canSubmit = !isLoading &&
            currentPassword.isNotBlank() &&
            isNewPasswordValid &&
            newPassword == confirmPassword

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xFFF57C00).copy(alpha = 0.15f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = Color(0xFFF57C00)
                        )
                    }
                }
                Text(
                    "Change Password",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = currentPassword,
                    onValueChange = onCurrentPasswordChange,
                    label = { Text("Current Password") },
                    visualTransformation = if (currentPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    ),
                    trailingIcon = {
                        IconButton(onClick = { currentPasswordVisible = !currentPasswordVisible }) {
                            Icon(
                                imageVector = if (currentPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (currentPasswordVisible) "Hide password" else "Show password",
                                tint = onSurfaceVariant
                            )
                        }
                    }
                )

                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { input ->
                        if (!input.contains('*')) {
                            onNewPasswordChange(input)
                        }
                    },
                    label = { Text("New Password (8+ chars, letter + number + symbol)") },
                    visualTransformation = if (newPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    ),
                    trailingIcon = {
                        IconButton(onClick = { newPasswordVisible = !newPasswordVisible }) {
                            Icon(
                                imageVector = if (newPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (newPasswordVisible) "Hide password" else "Show password",
                                tint = onSurfaceVariant
                            )
                        }
                    },
                    supportingText = if (newPassword.isNotEmpty()) {
                        {
                            Text(
                                when {
                                    newPassword.contains('*') -> "Cannot contain *"
                                    newPassword.length < 8 -> "At least 8 characters"
                                    newPassword.none { it.isLetter() } -> "Add a letter"
                                    newPassword.none { it.isDigit() } -> "Add a number"
                                    newPassword.none { it in ALLOWED_SPECIAL_CHARS } -> "Add a special character"
                                    else -> "Password is strong ✅"
                                },
                                color = if (isNewPasswordValid) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else null
                )

                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { input ->
                        if (!input.contains('*')) {
                            onConfirmPasswordChange(input)
                        }
                    },
                    label = { Text("Confirm New Password") },
                    visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    ),
                    trailingIcon = {
                        IconButton(onClick = { confirmPasswordVisible = !confirmPasswordVisible }) {
                            Icon(
                                imageVector = if (confirmPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (confirmPasswordVisible) "Hide password" else "Show password",
                                tint = onSurfaceVariant
                            )
                        }
                    },
                    supportingText = if (confirmPassword.isNotEmpty() && newPassword.isNotEmpty()) {
                        {
                            val match = newPassword == confirmPassword
                            Text(
                                if (match) "Passwords match." else "Passwords do not match.",
                                color = if (match) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else null
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = canSubmit,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(120.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Update")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = onSurfaceVariant)
            }
        }
    )
}

@Composable
fun EditNameDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isLoading: Boolean,
    isStoreName: Boolean = false
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    // ✅ Store owners see "Store Name" everywhere; regular users see "Name"
    val dialogTitle = if (isStoreName) "Edit Store Name" else "Edit Name"
    val fieldLabel = if (isStoreName) "Store Name" else "Name"
    val headerIcon = if (isStoreName) Icons.Default.Store else Icons.Default.Edit

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            headerIcon,
                            contentDescription = null,
                            tint = primaryColor
                        )
                    }
                }
                Text(
                    dialogTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceColor
                )
            }
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                label = { Text(fieldLabel) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = primaryColor,
                    unfocusedBorderColor = outlineColor
                )
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && name.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(100.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Save")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = onSurfaceVariant)
            }
        }
    )
}