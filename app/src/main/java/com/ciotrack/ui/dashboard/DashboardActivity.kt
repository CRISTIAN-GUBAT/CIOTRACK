package com.ciotrack.ui.dashboard

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.IncomeSummary
import com.ciotrack.data.models.User
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.admin.AdminDashboardActivity
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.capture.CaptureActivity
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.fee.FeeSetupActivity
import com.ciotrack.ui.history.TransactionHistoryActivity
import com.ciotrack.ui.profile.ProfileActivity
import com.ciotrack.ui.report.ReportActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class DashboardActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private var incomeSummary by mutableStateOf(IncomeSummary())
    private var isLoading by mutableStateOf(true)
    private var userName by mutableStateOf("User")
    private var storeName by mutableStateOf("")
    private var userRole by mutableStateOf("store_owner")
    private var currentDate by mutableStateOf("")
    private var currentTime by mutableStateOf("")
    private var errorMessage by mutableStateOf<String?>(null)
    private var hasAccounts by mutableStateOf(false)

    // ✅ Greeting flag — set ONLY from the login Intent, never toggled by account count
    private var isNewUser by mutableStateOf(true)

    private var selectedTab by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        // ✅ Read "first login" flag from LoginActivity (default true if launched fresh)
        isNewUser = intent.getBooleanExtra("is_first_login", true)
        Log.d("DashboardActivity", "onCreate: isFirstLogin=$isNewUser")

        // ✅ Modern replacement for deprecated onBackPressed()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Dashboard is a root — back should exit the app cleanly
                finish()
            }
        })

        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                loadUserData(user)
                loadDashboardData()
            } else {
                errorMessage = "Session expired. Please login again."
                Toast.makeText(
                    this@DashboardActivity,
                    errorMessage,
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(this@DashboardActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                DashboardScreen(
                    storeName = storeName,
                    userName = userName,
                    userRole = userRole,
                    currentDate = currentDate,
                    currentTime = currentTime,
                    incomeSummary = incomeSummary,
                    isLoading = isLoading,
                    errorMessage = errorMessage,
                    hasAccounts = hasAccounts,
                    isNewUser = isNewUser,          // ✅ greeting source of truth
                    selectedTab = selectedTab,
                    onTabSelected = { selectedTab = it },
                    onCaptureClick = {
                        val i = Intent(this, CaptureActivity::class.java)
                        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(i)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onHistoryClick = {
                        val i = Intent(this, TransactionHistoryActivity::class.java)
                        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(i)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onReportsClick = {
                        startActivity(Intent(this, ReportActivity::class.java))
                    },
                    onAccountsClick = {
                        val i = Intent(this, AccountManagementActivity::class.java)
                        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(i)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onProfileClick = {
                        val i = Intent(this, ProfileActivity::class.java)
                        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(i)
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onFeeSetupClick = {
                        startActivity(Intent(this, FeeSetupActivity::class.java))
                    },
                    onRetry = {
                        lifecycleScope.launch {
                            loadDashboardData()
                        }
                    }
                )
            }
        }
    }

    private suspend fun loadUserData(user: User) {
        val profile = repository.getUserProfileFromDatabase(user.id)

        userName = profile?.fullName ?: user.fullName
        storeName = profile?.storeName?.takeIf { it.isNotEmpty() }
            ?: user.storeName.takeIf { it.isNotEmpty() }
                    ?: user.fullName
        userRole = profile?.role ?: user.role

        updateCurrentDateTime()
    }

    private suspend fun loadUserDataOnly(user: User) {
        val profile = repository.getUserProfileFromDatabase(user.id)

        userName = profile?.fullName ?: user.fullName
        storeName = profile?.storeName?.takeIf { it.isNotEmpty() }
            ?: user.storeName.takeIf { it.isNotEmpty() }
                    ?: user.fullName
        userRole = profile?.role ?: user.role
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 0

        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            if (user != null) {
                val role = repository.getUserRoleFromDatabase(user.id)

                if (role == "admin") {
                    startActivity(Intent(this@DashboardActivity, AdminDashboardActivity::class.java))
                    finish()
                    return@launch
                }

                loadUserDataOnly(user)
                loadAccountsOnly()
                loadDashboardData()
            }
        }
        updateCurrentDateTime()
    }

    private suspend fun loadAccountsOnly() {
        try {
            val accountsResult = repository.getEWalletAccounts()
            if (accountsResult.isSuccess) {
                val accounts = accountsResult.getOrNull()
                hasAccounts = !accounts.isNullOrEmpty()

                if (hasAccounts && errorMessage != null) {
                    errorMessage = null
                }
            } else {
                hasAccounts = false
            }
        } catch (e: Exception) {
            hasAccounts = false
        }
    }

    private fun updateCurrentDateTime() {
        val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
        val now = Date()
        currentDate = dateFormat.format(now)
        currentTime = timeFormat.format(now)
    }

    private suspend fun loadDashboardData() {
        isLoading = true
        errorMessage = null

        try {
            val accountsResult = repository.getEWalletAccounts()

            if (accountsResult.isSuccess) {
                val accounts = accountsResult.getOrNull()

                if (accounts.isNullOrEmpty()) {
                    hasAccounts = false
                    incomeSummary = IncomeSummary()
                    // ❌ REMOVED: isNewUser = true
                    isLoading = false
                    return
                }

                hasAccounts = true
                // ❌ REMOVED: isNewUser = false
            } else {
                hasAccounts = false
                incomeSummary = IncomeSummary()
                isLoading = false
                return
            }

            val rawTransactions = repository.getTransactions()

            if (rawTransactions.isSuccess) {
                val transactions = rawTransactions.getOrNull() ?: emptyList()

                if (transactions.isEmpty()) {
                    incomeSummary = IncomeSummary()
                    isLoading = false
                    return
                }

                val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
                val utcTimeZone = TimeZone.getTimeZone("UTC")

                val nowPH = Calendar.getInstance(phTimeZone).time

                val todayStart = Calendar.getInstance(phTimeZone).apply {
                    time = nowPH
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time

                val weekStart = Calendar.getInstance(phTimeZone).apply {
                    time = nowPH
                    firstDayOfWeek = Calendar.MONDAY
                    set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time

                val monthStart = Calendar.getInstance(phTimeZone).apply {
                    time = nowPH
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time

                val yearStart = Calendar.getInstance(phTimeZone).apply {
                    time = nowPH
                    set(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time

                var totalCashInAmount = 0.0
                var totalCashOutAmount = 0.0
                var totalServiceFeesAll = 0.0
                var totalTransactionsCount = 0
                var totalCashInCount = 0
                var totalCashOutCount = 0

                var dailyServiceFees = 0.0
                var weeklyServiceFees = 0.0
                var monthlyServiceFees = 0.0
                var yearlyServiceFees = 0.0

                val utcDateFormats = listOf(
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                        timeZone = utcTimeZone
                    },
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                        timeZone = utcTimeZone
                    },
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                        timeZone = utcTimeZone
                    },
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                        timeZone = utcTimeZone
                    },
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
                )

                for (tx in transactions) {
                    val amount = tx.amount
                    val serviceFee = tx.service_fee
                    val transactionType = tx.transaction_type
                    val createdAt = tx.created_at

                    var utcDate: Date? = null
                    for (format in utcDateFormats) {
                        try {
                            utcDate = format.parse(createdAt)
                            if (utcDate != null) break
                        } catch (_: Exception) {}
                    }

                    if (utcDate == null) continue

                    val txMillis = utcDate.time

                    if (transactionType == "cash-in") {
                        totalCashInAmount += amount
                        totalCashInCount++
                    } else if (transactionType == "cash-out") {
                        totalCashOutAmount += amount
                        totalCashOutCount++
                    }
                    totalTransactionsCount++
                    totalServiceFeesAll += serviceFee

                    if (txMillis >= todayStart.time) dailyServiceFees += serviceFee
                    if (txMillis >= weekStart.time) weeklyServiceFees += serviceFee
                    if (txMillis >= monthStart.time) monthlyServiceFees += serviceFee
                    if (txMillis >= yearStart.time) yearlyServiceFees += serviceFee
                }

                val totalAmount = totalCashInAmount + totalCashOutAmount

                incomeSummary = IncomeSummary(
                    dailyIncome = dailyServiceFees,
                    weeklyIncome = weeklyServiceFees,
                    monthlyIncome = monthlyServiceFees,
                    yearlyIncome = yearlyServiceFees,
                    totalTransactions = totalTransactionsCount,
                    cashInCount = totalCashInCount,
                    cashOutCount = totalCashOutCount,
                    totalAmount = totalAmount,
                    cashInAmount = totalCashInAmount,
                    cashOutAmount = totalCashOutAmount,
                    serviceFeesTotal = totalServiceFeesAll
                )

                errorMessage = null
            } else {
                val error = rawTransactions.exceptionOrNull()
                errorMessage = error?.message ?: "Failed to load data"
                incomeSummary = IncomeSummary()
            }

        } catch (e: Exception) {
            errorMessage = e.message ?: "Unknown error"
            incomeSummary = IncomeSummary()
            Toast.makeText(
                this,
                "Error loading dashboard: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }

        isLoading = false
        updateCurrentDateTime()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    storeName: String,
    userName: String,
    userRole: String,
    currentDate: String,
    currentTime: String,
    incomeSummary: IncomeSummary,
    isLoading: Boolean,
    errorMessage: String?,
    hasAccounts: Boolean,
    isNewUser: Boolean,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onCaptureClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onReportsClick: () -> Unit,
    onAccountsClick: () -> Unit,
    onProfileClick: () -> Unit,
    onFeeSetupClick: () -> Unit,
    onRetry: () -> Unit
) {
    val currencyFormat = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

    var currentTimeState by remember { mutableStateOf(currentTime) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
            timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
            currentTimeState = timeFormat.format(Date())
        }
    }

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AdaptiveLogo(
                            contentDescription = "CIOTRACK",
                            modifier = Modifier
                                .height(28.dp)
                                .widthIn(max = 140.dp)
                        )

                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Text(
                                storeName,
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                            Text(
                                currentTimeState,
                                style = MaterialTheme.typography.bodySmall,
                                color = primaryColor,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                },
                modifier = Modifier.padding(horizontal = 0.dp),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = surfaceColor,
                    scrolledContainerColor = surfaceColor,
                    titleContentColor = onSurfaceColor
                )
            )
        },
        bottomBar = {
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
                    selected = false,
                    onClick = { onCaptureClick() }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "History") },
                    label = { Text("History") },
                    selected = false,
                    onClick = { onHistoryClick() }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.AccountBox, contentDescription = "Accounts") },
                    label = { Text("Accounts") },
                    selected = false,
                    onClick = { onAccountsClick() }
                )

                NavigationBarItem(
                    icon = {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = "Profile"
                        )
                    },
                    label = { Text("Profile") },
                    selected = false,
                    onClick = { onProfileClick() }
                )
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(backgroundColor)
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = primaryColor)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Loading dashboard...", color = onSurfaceVariant)
                    }
                }
            } else if (errorMessage != null && hasAccounts) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Text(
                            "Error Loading Data",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Text(
                            errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = onSurfaceVariant,
                            textAlign = TextAlign.Center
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Column {
                            // ✅ Greeting depends ONLY on isNewUser (from login intent)
                            Text(
                                if (isNewUser) "Welcome, $userName!" else "Welcome back, $userName!",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                            Text(
                                currentDate,
                                style = MaterialTheme.typography.bodyMedium,
                                color = onSurfaceVariant
                            )

                            if (!hasAccounts) {
                                Spacer(modifier = Modifier.height(16.dp))
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                    ),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    "💳",
                                                    style = MaterialTheme.typography.titleLarge
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                "No E-Wallet Accounts",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer
                                            )
                                            Text(
                                                "Add an account to start tracking transactions",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer
                                            )
                                        }
                                        Button(
                                            onClick = onAccountsClick,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = primaryColor,
                                                contentColor = onPrimaryColor
                                            ),
                                            modifier = Modifier
                                                .height(40.dp)
                                                .width(120.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Add,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                "Add Account",
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            StatCard(
                                title = "Today",
                                amount = currencyFormat.format(incomeSummary.dailyIncome),
                                color = Color(0xFF42A5F5),
                                modifier = Modifier.weight(1f)
                            )
                            StatCard(
                                title = "This Week",
                                amount = currencyFormat.format(incomeSummary.weeklyIncome),
                                color = Color(0xFF1E88E5),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            StatCard(
                                title = "This Month",
                                amount = currencyFormat.format(incomeSummary.monthlyIncome),
                                color = Color(0xFF1976D2),
                                modifier = Modifier.weight(1f)
                            )
                            StatCard(
                                title = "This Year",
                                amount = currencyFormat.format(incomeSummary.yearlyIncome),
                                color = Color(0xFF0D47A1),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = surfaceColor),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                Text(
                                    "TRANSACTION SUMMARY",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = onSurfaceColor
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = primaryColor.copy(alpha = 0.15f)
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = currencyFormat.format(incomeSummary.totalAmount),
                                            fontSize = 24.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = primaryColor
                                        )
                                        Text(
                                            text = "Total Amount",
                                            fontSize = 14.sp,
                                            color = onSurfaceVariant,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = Color(0xFF28A745).copy(alpha = 0.15f)
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = currencyFormat.format(incomeSummary.cashInAmount),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF28A745)
                                            )
                                            Text(
                                                text = "Cash In",
                                                fontSize = 12.sp,
                                                color = onSurfaceVariant,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = Color(0xFFDC3545).copy(alpha = 0.15f)
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = currencyFormat.format(incomeSummary.cashOutAmount),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDC3545)
                                            )
                                            Text(
                                                text = "Cash Out",
                                                fontSize = 12.sp,
                                                color = onSurfaceVariant,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = Color(0xFFFFC107).copy(alpha = 0.15f)
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = currencyFormat.format(incomeSummary.serviceFeesTotal),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFFF8F00)
                                            )
                                            Text(
                                                text = "Service Fees",
                                                fontSize = 12.sp,
                                                color = onSurfaceVariant,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = surfaceVariantColor
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = incomeSummary.totalTransactions.toString(),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = onSurfaceColor
                                            )
                                            Text(
                                                text = "Transactions",
                                                fontSize = 12.sp,
                                                color = onSurfaceVariant,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = surfaceColor),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Text(
                                    "Quick Actions",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = onSurfaceColor
                                )
                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    QuickActionButton(
                                        label = "Reports",
                                        onClick = onReportsClick,
                                        modifier = Modifier.weight(1f)
                                    )
                                    QuickActionButton(
                                        label = "Fees",
                                        onClick = onFeeSetupClick,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun StatCard(
    title: String,
    amount: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f)
            )
            Text(
                amount,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun QuickActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}