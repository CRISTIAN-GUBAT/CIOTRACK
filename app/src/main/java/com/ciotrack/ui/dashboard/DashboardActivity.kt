@file:Suppress("TooManyFunctions", "LargeClass")
package com.ciotrack.ui.dashboard

import android.content.Intent
import android.os.Bundle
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
import com.ciotrack.data.models.TransactionResponse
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
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

data class DashboardState(
    val storeName: String, val userName: String, val userRole: String,
    val currentDate: String, val currentTime: String,
    val incomeSummary: IncomeSummary, val isLoading: Boolean,
    val errorMessage: String?, val hasAccounts: Boolean,
    val isNewUser: Boolean, val selectedTab: Int
)

data class DashboardCallbacks(
    val onTabSelected: (Int) -> Unit, val onCaptureClick: () -> Unit,
    val onHistoryClick: () -> Unit, val onReportsClick: () -> Unit,
    val onAccountsClick: () -> Unit, val onProfileClick: () -> Unit,
    val onFeeSetupClick: () -> Unit, val onRetry: () -> Unit
)

data class DashboardLoadResult(val summary: IncomeSummary, val hasAccounts: Boolean, val error: String?)

// ============================================================
// MERGED CALCULATOR
// ============================================================
private fun calculateIncomeSummary(transactions: List<TransactionResponse>): IncomeSummary {
    if (transactions.isEmpty()) return IncomeSummary()
    val ph = TimeZone.getTimeZone("Asia/Manila")
    val utc = TimeZone.getTimeZone("UTC")
    val now = Date()
    fun startOf(field: Int, value: Int = 0, week: Boolean = false): Date =
        Calendar.getInstance(ph).apply {
            time = now
            if (week) { firstDayOfWeek = Calendar.MONDAY; set(Calendar.DAY_OF_WEEK, Calendar.MONDAY) }
            else set(field, value)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time
    val todayStart = startOf(Calendar.HOUR_OF_DAY, 0)
    val weekStart = startOf(Calendar.DAY_OF_WEEK, 0, week = true)
    val monthStart = startOf(Calendar.DAY_OF_MONTH, 1)
    val yearStart = startOf(Calendar.DAY_OF_YEAR, 1)
    val formats = listOf(
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utc },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = utc },
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utc },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = utc },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    )
    fun parse(raw: String?): Date? {
        if (raw.isNullOrBlank()) return null
        for (f in formats) { try { return f.parse(raw) } catch (_: ParseException) { } }
        return null
    }
    var inAmt = 0.0; var outAmt = 0.0; var fees = 0.0
    var txCount = 0; var inCount = 0; var outCount = 0
    var daily = 0.0; var weekly = 0.0; var monthly = 0.0; var yearly = 0.0
    for (tx in transactions) {
        val d = parse(tx.created_at) ?: continue
        val m = d.time
        when (tx.transaction_type) {
            "cash-in" -> { inAmt += tx.amount; inCount++ }
            "cash-out" -> { outAmt += tx.amount; outCount++ }
        }
        txCount++; fees += tx.service_fee
        if (m >= todayStart.time) daily += tx.service_fee
        if (m >= weekStart.time) weekly += tx.service_fee
        if (m >= monthStart.time) monthly += tx.service_fee
        if (m >= yearStart.time) yearly += tx.service_fee
    }
    return IncomeSummary(
        dailyIncome = daily, weeklyIncome = weekly, monthlyIncome = monthly, yearlyIncome = yearly,
        totalTransactions = txCount, cashInCount = inCount, cashOutCount = outCount,
        totalAmount = inAmt + outAmt, cashInAmount = inAmt, cashOutAmount = outAmt, serviceFeesTotal = fees
    )
}

private suspend fun loadDashboardResult(repo: TransactionRepository): DashboardLoadResult {
    val accountsRes = repo.getEWalletAccounts()
    if (!accountsRes.isSuccess) return DashboardLoadResult(IncomeSummary(), false, null)
    val accounts = accountsRes.getOrNull()
    if (accounts.isNullOrEmpty()) return DashboardLoadResult(IncomeSummary(), false, null)
    val raw = repo.getTransactions()
    if (!raw.isSuccess) return DashboardLoadResult(IncomeSummary(), true,
        raw.exceptionOrNull()?.message ?: "Failed to load data")
    val txs = raw.getOrNull() ?: emptyList()
    return DashboardLoadResult(calculateIncomeSummary(txs), true, null)
}

private fun nowDateTime(): Pair<String, String> {
    val df = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
    val tf = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
    val n = Date()
    return df.format(n) to tf.format(n)
}

// ============================================================
// ACTIVITY
// ============================================================
class DashboardActivity : ComponentActivity() {
    private lateinit var repository: TransactionRepository
    private var summary by mutableStateOf(IncomeSummary())
    private var isLoading by mutableStateOf(true)
    private var userName by mutableStateOf("User")
    private var storeName by mutableStateOf("")
    private var userRole by mutableStateOf("store_owner")
    private var currentDate by mutableStateOf("")
    private var currentTime by mutableStateOf("")
    private var errorMessage by mutableStateOf<String?>(null)
    private var hasAccounts by mutableStateOf(false)
    private var isNewUser by mutableStateOf(true)
    private var selectedTab by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        isNewUser = intent.getBooleanExtra("is_first_login", true)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { finish() }
        })
        startInitialAuthAndLoad()
        setContent {
            CIOTRACKTheme {
                DashboardScreen(
                    state = DashboardState(storeName, userName, userRole, currentDate, currentTime,
                        summary, isLoading, errorMessage, hasAccounts, isNewUser, selectedTab),
                    callbacks = buildCallbacks()
                )
            }
        }
    }

    private fun startInitialAuthAndLoad() {
        lifecycleScope.launch {
            var u = repository.getCurrentUser()
            var attempts = 0
            while (u == null && attempts < 5) { delay(300); u = repository.getCurrentUser(); attempts++ }
            if (u == null) {
                errorMessage = "Session expired. Please login again."
                Toast.makeText(this@DashboardActivity, errorMessage, Toast.LENGTH_LONG).show()
                startActivity(Intent(this@DashboardActivity, LoginActivity::class.java))
                finish()
            } else {
                loadUserData(u)
                loadDashboardData()
            }
        }
    }

    private fun buildCallbacks() = DashboardCallbacks(
        onTabSelected = { selectedTab = it },
        onCaptureClick = { navigateReorder(CaptureActivity::class.java) },
        onHistoryClick = { navigateReorder(TransactionHistoryActivity::class.java) },
        onReportsClick = { startActivity(Intent(this, ReportActivity::class.java)) },
        onAccountsClick = { navigateReorder(AccountManagementActivity::class.java) },
        onProfileClick = { navigateReorder(ProfileActivity::class.java) },
        onFeeSetupClick = { startActivity(Intent(this, FeeSetupActivity::class.java)) },
        onRetry = { lifecycleScope.launch { loadDashboardData() } }
    )

    private fun navigateReorder(cls: Class<*>) {
        startActivity(Intent(this, cls).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private suspend fun loadUserData(user: User) {
        val p = repository.getUserProfileFromDatabase(user.id)
        userName = p?.fullName ?: user.fullName
        storeName = p?.storeName?.takeIf { it.isNotEmpty() } ?: user.storeName.takeIf { it.isNotEmpty() } ?: user.fullName
        userRole = p?.role ?: user.role
        val (d, t) = nowDateTime(); currentDate = d; currentTime = t
    }

    // ✅ FIX: removed `return@launch` — restructured to if/else so no labels needed
    override fun onResume() {
        super.onResume()
        selectedTab = 0
        lifecycleScope.launch {
            val u = repository.getCurrentUser()
            if (u == null) {
                // nothing to do
            } else {
                val role = repository.getUserRoleFromDatabase(u.id)
                if (role == "admin") {
                    startActivity(Intent(this@DashboardActivity, AdminDashboardActivity::class.java))
                    finish()
                } else {
                    loadUserData(u)
                    val acc = repository.getEWalletAccounts()
                    hasAccounts = acc.isSuccess && !acc.getOrNull().isNullOrEmpty()
                    val r = loadDashboardResult(repository)
                    hasAccounts = r.hasAccounts; summary = r.summary; errorMessage = r.error
                    val (d, t) = nowDateTime(); currentDate = d; currentTime = t
                }
            }
        }
    }

    private suspend fun loadDashboardData() {
        isLoading = true; errorMessage = null
        try {
            val r = loadDashboardResult(repository)
            hasAccounts = r.hasAccounts; summary = r.summary; errorMessage = r.error
        } finally {
            isLoading = false
            val (d, t) = nowDateTime(); currentDate = d; currentTime = t
        }
    }

    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }
}

// ============================================================
// COMPOSABLES
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(state: DashboardState, callbacks: DashboardCallbacks) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { DashboardTopBar(state.storeName, state.currentTime) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(icon = { Icon(Icons.Default.Home, "Dashboard") }, label = { Text("Dashboard") },
                    selected = state.selectedTab == 0, onClick = { callbacks.onTabSelected(0) })
                NavigationBarItem(icon = { Icon(Icons.Default.Add, "Capture") }, label = { Text("Capture") },
                    selected = false, onClick = callbacks.onCaptureClick)
                NavigationBarItem(icon = { Icon(Icons.AutoMirrored.Filled.List, "History") }, label = { Text("History") },
                    selected = false, onClick = callbacks.onHistoryClick)
                NavigationBarItem(icon = { Icon(Icons.Default.AccountBox, "Accounts") }, label = { Text("Accounts") },
                    selected = false, onClick = callbacks.onAccountsClick)
                NavigationBarItem(icon = { Icon(Icons.Default.Person, "Profile") }, label = { Text("Profile") },
                    selected = false, onClick = callbacks.onProfileClick)
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(16.dp))
                        Text("Loading dashboard...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                state.errorMessage != null && state.hasAccounts -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(32.dp)) {
                        Text("Error Loading Data", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(state.errorMessage, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = callbacks.onRetry, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Retry")
                        }
                    }
                }
                else -> DashboardContent(state, callbacks)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardTopBar(storeName: String, currentTime: String) {
    var t by remember { mutableStateOf(currentTime) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val f = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
                .apply { timeZone = TimeZone.getTimeZone("Asia/Manila") }
            t = f.format(Date())
        }
    }
    TopAppBar(
        title = {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                AdaptiveLogo(contentDescription = "CIOTRACK",
                    modifier = Modifier.height(28.dp).widthIn(max = 140.dp))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 4.dp)) {
                    Text(storeName, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(t, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
private fun DashboardContent(state: DashboardState, callbacks: DashboardCallbacks) {
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column {
                Text(if (state.isNewUser) "Welcome, ${state.userName}!" else "Welcome back, ${state.userName}!",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(state.currentDate, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!state.hasAccounts) {
                    Spacer(Modifier.height(16.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(48.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("💳", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text("No E-Wallet Accounts", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                                Text("Add an account to start tracking transactions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer)
                            }
                            Button(onClick = callbacks.onAccountsClick, shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(40.dp).width(120.dp)) {
                                Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp)); Text("Add Account", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatCard("Today", cf.format(state.incomeSummary.dailyIncome), Color(0xFF42A5F5), Modifier.weight(1f))
                StatCard("This Week", cf.format(state.incomeSummary.weeklyIncome), Color(0xFF1E88E5), Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatCard("This Month", cf.format(state.incomeSummary.monthlyIncome), Color(0xFF1976D2), Modifier.weight(1f))
                StatCard("This Year", cf.format(state.incomeSummary.yearlyIncome), Color(0xFF0D47A1), Modifier.weight(1f))
            }
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("TRANSACTION SUMMARY", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(cf.format(state.incomeSummary.totalAmount), fontSize = 24.sp,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text("Total Amount", fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SumTile(cf.format(state.incomeSummary.cashInAmount), "Cash In",
                            Color(0xFF28A745).copy(alpha = 0.15f), Color(0xFF28A745), Modifier.weight(1f))
                        SumTile(cf.format(state.incomeSummary.cashOutAmount), "Cash Out",
                            Color(0xFFDC3545).copy(alpha = 0.15f), Color(0xFFDC3545), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SumTile(cf.format(state.incomeSummary.serviceFeesTotal), "Service Fees",
                            Color(0xFFFFC107).copy(alpha = 0.15f), Color(0xFFFF8F00), Modifier.weight(1f))
                        SumTile(state.incomeSummary.totalTransactions.toString(), "Transactions",
                            MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Quick Actions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickActionButton("Reports", callbacks.onReportsClick, Modifier.weight(1f))
                        QuickActionButton("Fees", callbacks.onFeeSetupClick, Modifier.weight(1f))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
fun StatCard(title: String, amount: String, color: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            Text(amount, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SumTile(amount: String, label: String, containerColor: Color, textColor: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(amount, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = textColor)
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun QuickActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, modifier = modifier.height(56.dp), shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}