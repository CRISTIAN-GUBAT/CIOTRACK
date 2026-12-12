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
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// BUNDLED STATE / CALLBACKS
// ============================================================

data class DashboardState(
    val storeName: String,
    val userName: String,
    val userRole: String,
    val currentDate: String,
    val currentTime: String,
    val incomeSummary: IncomeSummary,
    val isLoading: Boolean,
    val errorMessage: String?,
    val hasAccounts: Boolean,
    val isNewUser: Boolean,
    val selectedTab: Int
)

data class DashboardCallbacks(
    val onTabSelected: (Int) -> Unit,
    val onCaptureClick: () -> Unit,
    val onHistoryClick: () -> Unit,
    val onReportsClick: () -> Unit,
    val onAccountsClick: () -> Unit,
    val onProfileClick: () -> Unit,
    val onFeeSetupClick: () -> Unit,
    val onRetry: () -> Unit
)

data class DashboardLoadResult(
    val summary: IncomeSummary,
    val hasAccounts: Boolean,
    val error: String?
)

// ============================================================
// INCOME SUMMARY CALCULATOR
// ============================================================

private object IncomeSummaryCalculator {

    fun calculate(transactions: List<TransactionResponse>): IncomeSummary {
        if (transactions.isEmpty()) return IncomeSummary()

        val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
        val utcTimeZone = TimeZone.getTimeZone("UTC")
        val nowPH = Calendar.getInstance(phTimeZone).time

        val todayStart = startOfToday(phTimeZone, nowPH)
        val weekStart = startOfThisWeek(phTimeZone, nowPH)
        val monthStart = startOfThisMonth(phTimeZone, nowPH)
        val yearStart = startOfThisYear(phTimeZone, nowPH)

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

        val utcDateFormats = buildUtcDateFormats(utcTimeZone)

        for (tx in transactions) {
            val utcDate = parseFirstMatchingDate(tx.created_at, utcDateFormats) ?: continue
            val txMillis = utcDate.time

            when (tx.transaction_type) {
                "cash-in" -> { totalCashInAmount += tx.amount; totalCashInCount++ }
                "cash-out" -> { totalCashOutAmount += tx.amount; totalCashOutCount++ }
            }
            totalTransactionsCount++
            totalServiceFeesAll += tx.service_fee

            if (txMillis >= todayStart.time) dailyServiceFees += tx.service_fee
            if (txMillis >= weekStart.time) weeklyServiceFees += tx.service_fee
            if (txMillis >= monthStart.time) monthlyServiceFees += tx.service_fee
            if (txMillis >= yearStart.time) yearlyServiceFees += tx.service_fee
        }

        return IncomeSummary(
            dailyIncome = dailyServiceFees,
            weeklyIncome = weeklyServiceFees,
            monthlyIncome = monthlyServiceFees,
            yearlyIncome = yearlyServiceFees,
            totalTransactions = totalTransactionsCount,
            cashInCount = totalCashInCount,
            cashOutCount = totalCashOutCount,
            totalAmount = totalCashInAmount + totalCashOutAmount,
            cashInAmount = totalCashInAmount,
            cashOutAmount = totalCashOutAmount,
            serviceFeesTotal = totalServiceFeesAll
        )
    }

    private fun startOfToday(zone: TimeZone, now: Date): Date =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

    private fun startOfThisWeek(zone: TimeZone, now: Date): Date =
        Calendar.getInstance(zone).apply {
            time = now
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

    private fun startOfThisMonth(zone: TimeZone, now: Date): Date =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

    private fun startOfThisYear(zone: TimeZone, now: Date): Date =
        Calendar.getInstance(zone).apply {
            time = now
            set(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

    private fun buildUtcDateFormats(utcTimeZone: TimeZone): List<SimpleDateFormat> = listOf(
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone },
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    )

    private fun parseFirstMatchingDate(raw: String?, formats: List<SimpleDateFormat>): Date? {
        if (raw.isNullOrBlank()) return null
        for (format in formats) {
            try { return format.parse(raw) } catch (_: java.text.ParseException) { }
        }
        return null
    }
}

// ============================================================
// FILE-SCOPE HELPERS
// ============================================================

private suspend fun loadUserProfileFields(
    repo: TransactionRepository,
    user: User
): Triple<String, String, String> {
    val profile = repo.getUserProfileFromDatabase(user.id)
    val name = profile?.fullName ?: user.fullName
    val store = profile?.storeName?.takeIf { it.isNotEmpty() }
        ?: user.storeName.takeIf { it.isNotEmpty() }
        ?: user.fullName
    val role = profile?.role ?: user.role
    return Triple(name, store, role)
}

private suspend fun loadAccountsFlag(repo: TransactionRepository): Boolean {
    val result = repo.getEWalletAccounts()
    return result.isSuccess && !result.getOrNull().isNullOrEmpty()
}

private suspend fun loadDashboardResult(repo: TransactionRepository): DashboardLoadResult {
    val accountsResult = repo.getEWalletAccounts()
    if (!accountsResult.isSuccess) return DashboardLoadResult(IncomeSummary(), false, null)
    val accounts = accountsResult.getOrNull()
    if (accounts.isNullOrEmpty()) return DashboardLoadResult(IncomeSummary(), false, null)

    val rawTx = repo.getTransactions()
    if (!rawTx.isSuccess) {
        return DashboardLoadResult(
            IncomeSummary(), true,
            rawTx.exceptionOrNull()?.message ?: "Failed to load data"
        )
    }
    val txs = rawTx.getOrNull() ?: emptyList()
    val summary = if (txs.isEmpty()) IncomeSummary() else IncomeSummaryCalculator.calculate(txs)
    return DashboardLoadResult(summary, true, null)
}

private fun computeDashboardDateTime(): Pair<String, String> {
    val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
    val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
    timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
    val now = Date()
    return dateFormat.format(now) to timeFormat.format(now)
}

private fun buildDashboardState(
    storeName: String, userName: String, userRole: String,
    currentDate: String, currentTime: String, incomeSummary: IncomeSummary,
    isLoading: Boolean, errorMessage: String?, hasAccounts: Boolean,
    isNewUser: Boolean, selectedTab: Int
) = DashboardState(
    storeName, userName, userRole, currentDate, currentTime,
    incomeSummary, isLoading, errorMessage, hasAccounts, isNewUser, selectedTab
)

// ============================================================
// ACTIVITY
// ============================================================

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
        setContent { CIOTRACKTheme { DashboardRootContent() } }
    }

    private fun startInitialAuthAndLoad() {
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
                Toast.makeText(this@DashboardActivity, errorMessage, Toast.LENGTH_LONG).show()
                startActivity(Intent(this@DashboardActivity, LoginActivity::class.java))
                finish()
            }
        }
    }

    @Composable
    private fun DashboardRootContent() {
        DashboardScreen(
            state = buildDashboardState(
                storeName, userName, userRole, currentDate, currentTime,
                incomeSummary, isLoading, errorMessage, hasAccounts, isNewUser, selectedTab
            ),
            callbacks = buildCallbacks()
        )
    }

    private fun buildCallbacks() = DashboardCallbacks(
        onTabSelected = { selectedTab = it },
        onCaptureClick = { navigateToReorderToFront(CaptureActivity::class.java) },
        onHistoryClick = { navigateToReorderToFront(TransactionHistoryActivity::class.java) },
        onReportsClick = { startActivity(Intent(this, ReportActivity::class.java)) },
        onAccountsClick = { navigateToReorderToFront(AccountManagementActivity::class.java) },
        onProfileClick = { navigateToReorderToFront(ProfileActivity::class.java) },
        onFeeSetupClick = { startActivity(Intent(this, FeeSetupActivity::class.java)) },
        onRetry = { lifecycleScope.launch { loadDashboardData() } }
    )

    private fun navigateToReorderToFront(activityClass: Class<*>) {
        val intent = Intent(this, activityClass)
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private suspend fun loadUserData(user: User) {
        val (un, sn, role) = loadUserProfileFields(repository, user)
        userName = un
        storeName = sn
        userRole = role
        updateCurrentDateTime()
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 0
        lifecycleScope.launch { handleOnResume() }
        updateCurrentDateTime()
    }

    private suspend fun handleOnResume() {
        val user = repository.getCurrentUser() ?: return
        val role = repository.getUserRoleFromDatabase(user.id)
        if (role == "admin") {
            startActivity(Intent(this@DashboardActivity, AdminDashboardActivity::class.java))
            finish()
            return
        }

        val (un, sn, role2) = loadUserProfileFields(repository, user)
        userName = un; storeName = sn; userRole = role2
        hasAccounts = loadAccountsFlag(repository)
        applyDashboardResult(loadDashboardResult(repository))
        updateCurrentDateTime()
    }

    private fun updateCurrentDateTime() {
        val (date, time) = computeDashboardDateTime()
        currentDate = date
        currentTime = time
    }

    private suspend fun loadDashboardData() {
        isLoading = true
        errorMessage = null
        try {
            applyDashboardResult(loadDashboardResult(repository))
        } finally {
            isLoading = false
            updateCurrentDateTime()
        }
    }

    private fun applyDashboardResult(result: DashboardLoadResult) {
        hasAccounts = result.hasAccounts
        incomeSummary = result.summary
        errorMessage = result.error
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(state: DashboardState, callbacks: DashboardCallbacks) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { DashboardTopBar(state.storeName, state.currentTime) },
        bottomBar = { DashboardBottomNav(state.selectedTab, callbacks) }
    ) { paddingValues ->
        Box(Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)) {
            when {
                state.isLoading -> DashboardLoadingState()
                state.errorMessage != null && state.hasAccounts ->
                    DashboardErrorState(state.errorMessage, callbacks.onRetry)
                else -> DashboardContent(state = state, callbacks = callbacks)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardTopBar(storeName: String, currentTime: String) {
    var currentTimeState by remember { mutableStateOf(currentTime) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val timeFormat = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
            timeFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
            currentTimeState = timeFormat.format(Date())
        }
    }

    TopAppBar(
        title = {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AdaptiveLogo(
                    contentDescription = "CIOTRACK",
                    modifier = Modifier.height(28.dp).widthIn(max = 140.dp)
                )
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 4.dp)) {
                    Text(storeName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(currentTimeState, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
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
private fun DashboardBottomNav(selectedTab: Int, callbacks: DashboardCallbacks) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(icon = { Icon(Icons.Default.Home, "Dashboard") }, label = { Text("Dashboard") }, selected = selectedTab == 0, onClick = { callbacks.onTabSelected(0) })
        NavigationBarItem(icon = { Icon(Icons.Default.Add, "Capture") }, label = { Text("Capture") }, selected = false, onClick = callbacks.onCaptureClick)
        NavigationBarItem(icon = { Icon(Icons.AutoMirrored.Filled.List, "History") }, label = { Text("History") }, selected = false, onClick = callbacks.onHistoryClick)
        NavigationBarItem(icon = { Icon(Icons.Default.AccountBox, "Accounts") }, label = { Text("Accounts") }, selected = false, onClick = callbacks.onAccountsClick)
        NavigationBarItem(icon = { Icon(Icons.Default.Person, "Profile") }, label = { Text("Profile") }, selected = false, onClick = callbacks.onProfileClick)
    }
}

@Composable
private fun DashboardLoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Loading dashboard...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DashboardErrorState(errorMessage: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Error Loading Data", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onRetry, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Default.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text("Retry")
            }
        }
    }
}

@Composable
private fun DashboardContent(state: DashboardState, callbacks: DashboardCallbacks) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            DashboardHeader(
                userName = state.userName,
                currentDate = state.currentDate,
                isNewUser = state.isNewUser,
                hasAccounts = state.hasAccounts,
                onAccountsClick = callbacks.onAccountsClick
            )
        }
        item { DashboardWeeklyStats(state.incomeSummary, currencyFormat) }
        item { DashboardMonthlyStats(state.incomeSummary, currencyFormat) }
        item { DashboardTransactionSummary(state.incomeSummary, currencyFormat) }
        item { DashboardQuickActions(callbacks.onReportsClick, callbacks.onFeeSetupClick) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun DashboardHeader(
    userName: String, currentDate: String, isNewUser: Boolean,
    hasAccounts: Boolean, onAccountsClick: () -> Unit
) {
    Column {
        Text(
            if (isNewUser) "Welcome, $userName!" else "Welcome back, $userName!",
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
        )
        Text(currentDate, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!hasAccounts) {
            Spacer(Modifier.height(16.dp))
            NoAccountsPromptCard(onAccountsClick)
        }
    }
}

@Composable
private fun NoAccountsPromptCard(onAccountsClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("💳", style = MaterialTheme.typography.titleLarge) }
            }
            Column(Modifier.weight(1f)) {
                Text("No E-Wallet Accounts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                Text("Add an account to start tracking transactions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Button(
                onClick = onAccountsClick,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(40.dp).width(120.dp)
            ) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add Account", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun DashboardWeeklyStats(incomeSummary: IncomeSummary, currencyFormat: NumberFormat) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StatCard("Today", currencyFormat.format(incomeSummary.dailyIncome), Color(0xFF42A5F5), Modifier.weight(1f))
        StatCard("This Week", currencyFormat.format(incomeSummary.weeklyIncome), Color(0xFF1E88E5), Modifier.weight(1f))
    }
}

@Composable
private fun DashboardMonthlyStats(incomeSummary: IncomeSummary, currencyFormat: NumberFormat) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StatCard("This Month", currencyFormat.format(incomeSummary.monthlyIncome), Color(0xFF1976D2), Modifier.weight(1f))
        StatCard("This Year", currencyFormat.format(incomeSummary.yearlyIncome), Color(0xFF0D47A1), Modifier.weight(1f))
    }
}

@Composable
private fun DashboardTransactionSummary(incomeSummary: IncomeSummary, currencyFormat: NumberFormat) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("TRANSACTION SUMMARY", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            TotalAmountTile(incomeSummary.totalAmount, currencyFormat)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CashInTile(incomeSummary.cashInAmount, currencyFormat)
                CashOutTile(incomeSummary.cashOutAmount, currencyFormat)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServiceFeesTile(incomeSummary.serviceFeesTotal, currencyFormat)
                TotalTransactionsTile(incomeSummary.totalTransactions)
            }
        }
    }
}

@Composable
private fun TotalAmountTile(totalAmount: Double, currencyFormat: NumberFormat) {
    val primaryColor = MaterialTheme.colorScheme.primary
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = primaryColor.copy(alpha = 0.15f))
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(currencyFormat.format(totalAmount), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = primaryColor)
            Text("Total Amount", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
        }
    }
}

// ✅ FIXED: each *Tile is now a RowScope extension so it can call SummaryTile
@Composable
private fun RowScope.CashInTile(amount: Double, currencyFormat: NumberFormat) =
    SummaryTile(
        currencyFormat.format(amount), "Cash In",
        Color(0xFF28A745).copy(alpha = 0.15f), Color(0xFF28A745), 20
    )

@Composable
private fun RowScope.CashOutTile(amount: Double, currencyFormat: NumberFormat) =
    SummaryTile(
        currencyFormat.format(amount), "Cash Out",
        Color(0xFFDC3545).copy(alpha = 0.15f), Color(0xFFDC3545), 20
    )

@Composable
private fun RowScope.ServiceFeesTile(amount: Double, currencyFormat: NumberFormat) =
    SummaryTile(
        currencyFormat.format(amount), "Service Fees",
        Color(0xFFFFC107).copy(alpha = 0.15f), Color(0xFFFF8F00), 20
    )

@Composable
private fun RowScope.TotalTransactionsTile(count: Int) =
    SummaryTile(
        count.toString(), "Transactions",
        MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface, 20
    )

@Composable
private fun RowScope.SummaryTile(
    amount: String, label: String, containerColor: Color, textColor: Color, amountFontSize: Int
) {
    Card(
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(amount, fontSize = amountFontSize.sp, fontWeight = FontWeight.Bold, color = textColor)
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun DashboardQuickActions(onReportsClick: () -> Unit, onFeeSetupClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Quick Actions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuickActionButton("Reports", onReportsClick, Modifier.weight(1f))
                QuickActionButton("Fees", onFeeSetupClick, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun StatCard(title: String, amount: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            Text(amount, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun QuickActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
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