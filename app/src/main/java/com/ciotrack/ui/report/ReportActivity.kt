package com.ciotrack.ui.report

import android.Manifest
import android.app.DatePickerDialog
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.ciotrack.R
import com.ciotrack.data.models.TransactionResponse
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.components.AdaptiveLogo
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.theme.CIOTRACKTheme
import com.ciotrack.utils.ReceiptPrinter
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// BUNDLED STATE / CALLBACKS
// ============================================================

data class ReportState(
    val transactions: List<TransactionResponse>,
    val isLoading: Boolean,
    val isExportingPDF: Boolean,
    val selectedWallet: String?,
    val selectedType: String?,
    val startDate: Date?,
    val endDate: Date?,
    val storeName: String,
    val currentDate: String,
    val pdfPath: String,
    val showPrinterDialog: Boolean,
    val isPrinting: Boolean,
    val pairedDevices: List<BluetoothDevice>
)

data class ReportCallbacks(
    val onWalletSelected: (String) -> Unit,
    val onTypeSelected: (String) -> Unit,
    val onStartDateChange: (Date?) -> Unit,
    val onEndDateChange: (Date?) -> Unit,
    val onPrintReceipt: (TransactionResponse) -> Unit,
    val onExportPDF: () -> Unit,
    val onBackClick: () -> Unit,
    val onDismissPrinterDialog: () -> Unit,
    val onPrintSelected: (String) -> Unit,
    val onRefreshDevices: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String,
    val getDeviceAddress: (BluetoothDevice) -> String
)

data class ReportOptions(
    val walletTypes: List<String>,
    val transactionTypes: List<String>
)

// ============================================================
// ACTIVITY
// ============================================================

class ReportActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private lateinit var receiptPrinter: ReceiptPrinter

    private var transactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var filteredTransactions by mutableStateOf<List<TransactionResponse>>(emptyList())
    private var isLoading by mutableStateOf(true)
    private var selectedWallet by mutableStateOf<String?>(null)
    private var selectedType by mutableStateOf<String?>(null)
    private var isPrinting by mutableStateOf(false)
    private var isExportingPDF by mutableStateOf(false)
    private var showPrinterDialog by mutableStateOf(false)
    private var selectedTransaction by mutableStateOf<TransactionResponse?>(null)
    private var pairedDevices by mutableStateOf<List<BluetoothDevice>>(emptyList())
    private var storeName by mutableStateOf("My Store")
    private var currentDate by mutableStateOf("")
    private var lastGeneratedPdfPath by mutableStateOf("")

    private var startDate by mutableStateOf<Date?>(null)
    private var endDate by mutableStateOf<Date?>(null)

    private val walletTypes = listOf("All", "GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")
    private val transactionTypes = listOf("All", "Cash In", "Cash Out")

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("selected_wallet", selectedWallet ?: "")
        outState.putString("selected_type", selectedType ?: "")
        outState.putLong("start_date", startDate?.time ?: -1L)
        outState.putLong("end_date", endDate?.time ?: -1L)
        outState.putBoolean("show_printer_dialog", showPrinterDialog)
        outState.putString("selected_transaction_id", selectedTransaction?.id ?: "")
        outState.putString("last_pdf_path", lastGeneratedPdfPath)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        receiptPrinter = ReceiptPrinter(this)

        restoreStateFromBundle(savedInstanceState)
        loadInitialData()
        setContent { CIOTRACKTheme { ReportRootContent() } }
    }

    private fun restoreStateFromBundle(state: Bundle?) {
        if (state == null) return
        Log.d("ReportActivity", "Restoring state after configuration change...")

        selectedWallet = state.getString("selected_wallet", "")?.takeIf { it.isNotEmpty() }
        selectedType = state.getString("selected_type", "")?.takeIf { it.isNotEmpty() }

        val startTime = state.getLong("start_date", -1L)
        if (startTime > 0) startDate = Date(startTime)

        val endTime = state.getLong("end_date", -1L)
        if (endTime > 0) endDate = Date(endTime)

        showPrinterDialog = state.getBoolean("show_printer_dialog", false)
        lastGeneratedPdfPath = state.getString("last_pdf_path", "") ?: ""
    }

    private fun loadInitialData() {
        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = when {
                user?.storeName?.isNotEmpty() == true -> user.storeName
                user?.fullName?.isNotEmpty() == true -> user.fullName
                else -> "My Store"
            }
            updateCurrentDate()
            loadReport()
        }
    }

    @Composable
    private fun ReportRootContent() {
        ReportScreen(
            state = buildState(),
            callbacks = buildCallbacks(),
            options = ReportOptions(
                walletTypes = walletTypes,
                transactionTypes = transactionTypes
            )
        )
    }

    private fun buildState() = ReportState(
        transactions = filteredTransactions,
        isLoading = isLoading,
        isExportingPDF = isExportingPDF,
        selectedWallet = selectedWallet,
        selectedType = selectedType,
        startDate = startDate,
        endDate = endDate,
        storeName = storeName,
        currentDate = currentDate,
        pdfPath = lastGeneratedPdfPath,
        showPrinterDialog = showPrinterDialog,
        isPrinting = isPrinting,
        pairedDevices = pairedDevices
    )

    private fun buildCallbacks() = ReportCallbacks(
        onWalletSelected = {
            selectedWallet = if (it == "All") null else it
            applyFilters()
        },
        onTypeSelected = {
            selectedType = if (it == "All") null else it
            applyFilters()
        },
        onStartDateChange = { date ->
            startDate = date
            applyFilters()
        },
        onEndDateChange = { date ->
            endDate = date
            applyFilters()
        },
        onPrintReceipt = { transaction ->
            selectedTransaction = transaction
            if (checkBluetoothPermission()) {
                showPrinterDialog = true
                pairedDevices = getPairedDevicesSafe()
            }
        },
        onExportPDF = { checkStoragePermissionAndExport() },
        onBackClick = { finish() },
        onDismissPrinterDialog = {
            showPrinterDialog = false
            receiptPrinter.disconnect()
        },
        onPrintSelected = { deviceAddress ->
            lifecycleScope.launch { printReceipt(deviceAddress) }
        },
        onRefreshDevices = { pairedDevices = getPairedDevicesSafe() },
        getDeviceName = { device -> getDeviceNameSafe(device) },
        getDeviceAddress = { device -> getDeviceAddressSafe(device) }
    )

    private fun updateCurrentDate() {
        val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        currentDate = dateFormat.format(Date())
    }

    private fun parseTransactionSavedDate(transaction: TransactionResponse): Date? {
        val createdAt = transaction.created_at
        if (createdAt.isNullOrEmpty()) return null
        return parseDateString(createdAt)
    }

    private fun parseDateString(dateString: String): Date? {
        if (dateString.isEmpty() ||
            dateString == "No date available" ||
            dateString.startsWith("No date")) {
            return null
        }

        val utcTimeZone = TimeZone.getTimeZone("UTC")

        val formats = listOf(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = utcTimeZone },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utcTimeZone },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US),
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US),
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply { timeZone = utcTimeZone },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone },
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { timeZone = utcTimeZone },
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = utcTimeZone }
        )

        for (format in formats) {
            try {
                format.isLenient = false
                val parsed = format.parse(dateString)
                if (parsed != null) return parsed
            } catch (_: ParseException) {
            }
        }

        return null
    }

    private fun applyFilters() {
        val localStartDate = startDate
        val localEndDate = endDate

        filteredTransactions = transactions.filter { transaction ->
            val walletMatch = selectedWallet == null || transaction.wallet_type == selectedWallet
            val typeMatch = selectedType == null ||
                    transaction.transaction_type == when (selectedType) {
                "Cash In" -> "cash-in"
                "Cash Out" -> "cash-out"
                else -> null
            }

            val transactionDate = parseTransactionSavedDate(transaction)
            val dateMatch = when {
                localStartDate == null && localEndDate == null -> true
                transactionDate == null -> false
                localStartDate != null && localEndDate != null -> {
                    val txMillis = transactionDate.time
                    txMillis >= localStartDate.time && txMillis <= localEndDate.time
                }
                localStartDate != null -> transactionDate.time >= localStartDate.time
                localEndDate != null -> transactionDate.time <= localEndDate.time
                else -> true
            }

            walletMatch && typeMatch && dateMatch
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private val requestStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            lifecycleScope.launch { exportToPDF() }
        } else {
            Toast.makeText(this, "Storage permission required to save PDF", Toast.LENGTH_SHORT).show()
        }
    }

    private val requestBluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            showPrinterDialog = true
            pairedDevices = getPairedDevicesSafe()
        } else {
            Toast.makeText(this, "Bluetooth permission required for printing", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getPairedDevicesSafe(): List<BluetoothDevice> {
        return try {
            if (!hasBluetoothPermission()) emptyList()
            else receiptPrinter.getPairedDevices()
        } catch (e: SecurityException) {
            emptyList()
        } catch (e: RuntimeException) {
            emptyList()
        }
    }

    private fun getDeviceNameSafe(device: BluetoothDevice): String {
        return try {
            if (!hasBluetoothPermission()) "Unknown Device"
            else device.name ?: "Unknown Device"
        } catch (_: SecurityException) { "Unknown Device" }
    }

    private fun getDeviceAddressSafe(device: BluetoothDevice): String {
        return try {
            if (!hasBluetoothPermission()) "N/A"
            else device.address
        } catch (_: SecurityException) { "N/A" }
    }

    private fun checkBluetoothPermission(): Boolean {
        val permissions = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.BLUETOOTH_ADMIN)
        }

        if (permissions.all {
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
            }) {
            return true
        }

        requestBluetoothPermissionLauncher.launch(permissions.toTypedArray())
        return false
    }

    private fun checkStoragePermissionAndExport() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            lifecycleScope.launch { exportToPDF() }
        } else {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                lifecycleScope.launch { exportToPDF() }
            } else {
                requestStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    private suspend fun exportToPDF() {
        if (filteredTransactions.isEmpty()) {
            Toast.makeText(this, "No transactions to export. Adjust your filters.", Toast.LENGTH_SHORT).show()
            return
        }

        isExportingPDF = true
        try {
            val pdfFile = ReportPdfGenerator.generate(
                context = this,
                transactions = filteredTransactions,
                storeName = storeName,
                startDate = startDate,
                endDate = endDate
            )
            if (pdfFile != null) {
                lastGeneratedPdfPath = pdfFile.absolutePath

                val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    "PDF generated successfully!\nSaved in: Documents folder\nFile: ${pdfFile.name}"
                } else {
                    "PDF generated successfully!\nSaved in: ${pdfFile.absolutePath}"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                sharePDF(pdfFile)
            } else {
                Toast.makeText(this, "Failed to generate PDF", Toast.LENGTH_SHORT).show()
            }
        } catch (e: RuntimeException) {
            Log.e("ReportActivity", "PDF Export error: ${e.message}", e)
            Toast.makeText(this, "Error generating PDF: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        isExportingPDF = false
    }

    private fun sharePDF(file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                file
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(Intent.createChooser(shareIntent, "Save or Share PDF Report"))
        } catch (e: RuntimeException) {
            Log.e("ReportActivity", "Error sharing PDF: ${e.message}", e)
            Toast.makeText(this, "Error sharing PDF: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun printReceipt(deviceAddress: String) {
        val transaction = selectedTransaction ?: return

        isPrinting = true
        try {
            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) {
                Toast.makeText(
                    this,
                    "Failed to connect: ${connectResult.exceptionOrNull()?.message}",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }

            val printResult = receiptPrinter.printReceipt(transaction, storeName)
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully!", Toast.LENGTH_SHORT).show()
                updatePrintedAtSafe(transaction.id)
                loadReport()
            } else {
                Toast.makeText(
                    this,
                    "Print failed: ${printResult.exceptionOrNull()?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
        } catch (e: RuntimeException) {
            Toast.makeText(this, "Print error: ${e.message}", Toast.LENGTH_SHORT).show()
        } finally {
            receiptPrinter.disconnect()
            isPrinting = false
            showPrinterDialog = false
        }
    }

    private suspend fun updatePrintedAtSafe(transactionId: String) {
        try {
            repository.updatePrintedAt(transactionId)
        } catch (e: RuntimeException) {
            Log.e("ReportActivity", "Failed to update printed_at: ${e.message}")
        }
    }

    private suspend fun loadReport() {
        isLoading = true
        val result = repository.getTransactions(walletType = selectedWallet)
        if (result.isSuccess) {
            transactions = result.getOrNull() ?: emptyList()
            applyFilters()
        } else {
            Toast.makeText(
                this,
                "Failed to load report: ${result.exceptionOrNull()?.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
        isLoading = false
    }
}

// ============================================================
// PDF GENERATOR — extracted to reduce Activity function count
// ============================================================

private object ReportPdfGenerator {

    private const val PAGE_WIDTH = 595f
    private const val PAGE_HEIGHT = 842f
    private const val X_START = 40f
    private const val X_END = PAGE_WIDTH - 40f
    private const val CENTER_X = PAGE_WIDTH / 2

    data class PageContext(
        val canvas: android.graphics.Canvas,
        val y: Float,
        val pageIndex: Int
    )

    data class ColumnLayout(
        val xStart: Float,
        val col1: Float, val col2: Float, val col3: Float,
        val col4: Float, val col5: Float, val col6: Float
    )

    fun generate(
        context: android.content.Context,
        transactions: List<TransactionResponse>,
        storeName: String,
        startDate: Date?,
        endDate: Date?
    ): File? {
        return try {
            val document = PdfDocument()
            val logoBitmap = loadLogo(context)
            val paints = PdfPaints()

            val totals = computeTotals(transactions)
            val columns = defaultColumns()

            var pageIndex = 1
            var pageInfo = PdfDocument.PageInfo.Builder(
                PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt(), pageIndex
            ).create()
            var page = document.startPage(pageInfo)
            var canvas = page.canvas

            var y = drawHeader(canvas, logoBitmap, storeName, startDate, endDate, paints, totals.totalTransactions)
            y = drawTableHeader(canvas, y, paints, columns)

            var rowIndex = 0
            var currentPage = page
            var currentCanvas = canvas

            for (transaction in transactions) {
                if (y > PAGE_HEIGHT - 150) {
                    document.finishPage(currentPage)
                    pageIndex++
                    val newInfo = PdfDocument.PageInfo.Builder(
                        PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt(), pageIndex
                    ).create()
                    currentPage = document.startPage(newInfo)
                    currentCanvas = currentPage.canvas
                    y = drawContinuedTableHeader(currentCanvas, paints, columns)
                    rowIndex = 0
                }

                drawRow(
                    canvas = currentCanvas,
                    columns = columns,
                    y = y,
                    rowIndex = rowIndex,
                    transaction = transaction,
                    paints = paints
                )
                y += 22f
                rowIndex++
            }

            y += 30f

            if (y > PAGE_HEIGHT - 180) {
                document.finishPage(currentPage)
                pageIndex++
                val newInfo = PdfDocument.PageInfo.Builder(
                    PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt(), pageIndex
                ).create()
                currentPage = document.startPage(newInfo)
                currentCanvas = currentPage.canvas
                y = 60f
            }

            y = drawTotals(currentCanvas, y, totals, paints)
            y = drawSignatureBlock(currentCanvas, y, paints)
            drawFooter(currentCanvas, pageIndex, paints)

            document.finishPage(currentPage)
            document.close()

            savePdfToStorage(context, document, pageIndex)
        } catch (e: RuntimeException) {
            Log.e("ReportPdfGenerator", "Error generating PDF: ${e.message}", e)
            null
        }
    }

    // ==================== TOTALS ====================

    private data class Totals(
        val totalCashIn: Double,
        val totalCashOut: Double,
        val totalFees: Double,
        val totalTransactions: Int,
        val totalAmount: Double
    )

    private fun computeTotals(transactions: List<TransactionResponse>): Totals {
        val cashIn = transactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
        val cashOut = transactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
        return Totals(
            totalCashIn = cashIn,
            totalCashOut = cashOut,
            totalFees = transactions.sumOf { it.service_fee },
            totalTransactions = transactions.size,
            totalAmount = cashIn + cashOut
        )
    }

    // ==================== LOGO ====================

    private fun loadLogo(context: android.content.Context): Bitmap? {
        return try {
            BitmapFactory.decodeResource(context.resources, R.drawable.lightlogo)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.logo)
        } catch (_: RuntimeException) {
            null
        }
    }

    // ==================== COLUMNS ====================

    private fun defaultColumns() = ColumnLayout(
        xStart = X_START,
        col1 = X_START + 5f,
        col2 = X_START + 45f,
        col3 = X_START + 155f,
        col4 = X_START + 280f,
        col5 = X_START + 390f,
        col6 = X_START + 470f
    )

    // ==================== HEADER ====================

    private fun drawHeader(
        canvas: android.graphics.Canvas,
        logoBitmap: Bitmap?,
        storeName: String,
        startDate: Date?,
        endDate: Date?,
        paints: PdfPaints,
        totalTransactions: Int
    ): Float {
        var y = 40f

        canvas.drawRect(X_START, y - 15f, X_END, y - 8f, paints.accentBar)
        canvas.drawRect(X_START, y - 8f, X_END, y + 145f, paints.headerBg)
        canvas.drawRect(X_START, y - 8f, X_END, y + 145f, paints.headerBorder)

        var textTop = y + 28f
        if (logoBitmap != null) {
            val maxLogoWidth = 140f
            val maxLogoHeight = 50f
            val aspect = logoBitmap.width.toFloat() / logoBitmap.height.toFloat()
            var logoW = maxLogoWidth
            var logoH = logoW / aspect
            if (logoH > maxLogoHeight) {
                logoH = maxLogoHeight
                logoW = logoH * aspect
            }
            val logoRect = android.graphics.RectF(
                CENTER_X - (logoW / 2),
                y + 8f,
                CENTER_X + (logoW / 2),
                y + 8f + logoH
            )
            canvas.drawBitmap(logoBitmap, null, logoRect, null)
            textTop = y + 8f + logoH + 22f
        }

        canvas.drawText(storeName, CENTER_X, textTop, paints.storeName)
        canvas.drawLine(X_START + 40f, textTop + 17f, X_END - 40f, textTop + 17f, paints.divider)
        canvas.drawText("TRANSACTION REPORT", CENTER_X, textTop + 42f, paints.reportTitle)

        canvas.drawText(
            formatDateRange(startDate, endDate),
            CENTER_X, textTop + 62f, paints.subtitle
        )

        y = textTop + 92f
        canvas.drawText("TRANSACTION LIST ($totalTransactions)", X_START, y, paints.sectionTitle)
        y += 15f
        canvas.drawLine(X_START, y, X_END, y, paints.divider)
        y += 15f

        return y
    }

    private fun formatDateRange(startDate: Date?, endDate: Date?): String {
        val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
        val now = Date()

        return when {
            startDate != null && endDate != null ->
                "${dateFormat.format(startDate)}  -  ${dateFormat.format(endDate)}"
            startDate != null -> "From ${dateFormat.format(startDate)}"
            endDate != null -> "Until ${dateFormat.format(endDate)}"
            else -> "${dateFormat.format(now)}  |  ${timeFormat.format(now)}"
        }
    }

    // ==================== TABLE HEADER ====================

    private fun drawTableHeader(
        canvas: android.graphics.Canvas,
        y: Float,
        paints: PdfPaints,
        columns: ColumnLayout
    ): Float {
        canvas.drawRect(columns.xStart, y, X_END, y + 28f, paints.tableHeaderBg)
        drawHeaderLabels(canvas, columns, y + 19f, paints.headerText)
        return y + 28f
    }

    private fun drawContinuedTableHeader(
        canvas: android.graphics.Canvas,
        paints: PdfPaints,
        columns: ColumnLayout
    ): Float {
        var y = 40f
        canvas.drawText("TRANSACTION LIST (continued)", columns.xStart, y, paints.continuedTitle)
        y += 15f
        canvas.drawLine(columns.xStart, y, X_END, y, paints.divider)
        y += 12f
        canvas.drawRect(columns.xStart, y, X_END, y + 28f, paints.tableHeaderBg)
        drawHeaderLabels(canvas, columns, y + 19f, paints.headerText)
        return y + 28f
    }

    private fun drawHeaderLabels(
        canvas: android.graphics.Canvas,
        columns: ColumnLayout,
        y: Float,
        paint: android.graphics.Paint
    ) {
        canvas.drawText("#", columns.col1, y, paint)
        canvas.drawText("Reference", columns.col2, y, paint)
        canvas.drawText("Customer", columns.col3, y, paint)
        canvas.drawText("Amount", columns.col4, y, paint)
        canvas.drawText("Fee", columns.col5, y, paint)
        canvas.drawText("Status", columns.col6, y, paint)
    }

    // ==================== ROW ====================

    private fun drawRow(
        canvas: android.graphics.Canvas,
        columns: ColumnLayout,
        y: Float,
        rowIndex: Int,
        transaction: TransactionResponse,
        paints: PdfPaints
    ) {
        val bg = if (rowIndex % 2 == 0) paints.rowAlt else paints.rowNormal
        canvas.drawRect(columns.xStart, y, columns.xStart + 515f, y + 22f, bg)

        paints.body.textSize = 9f
        paints.bodyBold.textSize = 9f

        canvas.drawText("${rowIndex + 1}", columns.col1, y + 15f, paints.body)
        canvas.drawText(transaction.reference_number.take(14), columns.col2, y + 15f, paints.bodyBold)
        canvas.drawText(
            transaction.customer_name?.take(15) ?: "Unknown",
            columns.col3, y + 15f, paints.body
        )

        val amountColor = if (transaction.transaction_type == "cash-in")
            Color.rgb(40, 167, 69) else Color.rgb(230, 81, 0)
        paints.amount.color = amountColor
        paints.amount.textSize = 9f
        canvas.drawText(
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")).format(transaction.amount),
            columns.col4, y + 15f, paints.amount
        )

        val feeText = if (transaction.service_fee > 0)
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")).format(transaction.service_fee)
        else "—"
        canvas.drawText(feeText, columns.col5, y + 15f, paints.body)

        val statusColor = when (transaction.status.lowercase()) {
            "completed" -> Color.rgb(40, 167, 69)
            "pending" -> Color.rgb(255, 193, 7)
            "failed" -> Color.rgb(220, 53, 69)
            else -> Color.GRAY
        }
        paints.status.color = statusColor
        paints.status.textSize = 9f
        val statusDisplay = if (transaction.transaction_type == "cash-in") "Cash In" else "Cash Out"
        canvas.drawText(statusDisplay, columns.col6, y + 15f, paints.status)

        canvas.drawRect(columns.xStart, y, columns.xStart + 515f, y + 22f, paints.border)
    }

    // ==================== TOTALS ====================

    private fun drawTotals(
        canvas: android.graphics.Canvas,
        startY: Float,
        totals: Totals,
        paints: PdfPaints
    ): Float {
        var y = startY
        canvas.drawLine(X_START, y, X_END, y, paints.totalsLine)
        y += 25f
        canvas.drawText("TOTALS:", X_START, y, paints.totalsTitle)
        y += 30f

        val currencyFormat = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        canvas.drawText("Total Amount:  ${currencyFormat.format(totals.totalAmount)}", X_START, y, paints.totalsText)
        y += 25f
        canvas.drawText("Total Fees:    ${currencyFormat.format(totals.totalFees)}", X_START, y, paints.totalsText)
        y += 25f
        canvas.drawText("Total Transactions:  ${totals.totalTransactions}", X_START, y, paints.totalsText)
        y += 60f
        return y
    }

    // ==================== SIGNATURE ====================

    private fun drawSignatureBlock(
        canvas: android.graphics.Canvas,
        startY: Float,
        paints: PdfPaints
    ): Float {
        var y = startY
        val sigLineWidth = 180f
        val sigLeftX = X_START + 20f
        val sigRightX = sigLeftX + sigLineWidth
        val sigCenterX = (sigLeftX + sigRightX) / 2

        canvas.drawLine(sigLeftX, y, sigRightX, y, paints.signatureLine)
        canvas.drawText("Signature", sigCenterX, y + 18f, paints.signatureLabel)
        y += 50f
        return y
    }

    // ==================== FOOTER ====================

    private fun drawFooter(canvas: android.graphics.Canvas, pageNumber: Int, paints: PdfPaints) {
        canvas.drawText("Generated by CIOTRACK v1.0.0", X_START, PAGE_HEIGHT - 30f, paints.footer)
        paints.footer.textAlign = android.graphics.Paint.Align.RIGHT
        canvas.drawText("Page $pageNumber", X_END, PAGE_HEIGHT - 30f, paints.footer)
        paints.footer.textAlign = android.graphics.Paint.Align.LEFT
    }

    // ==================== FILE SAVE ====================

    private fun savePdfToStorage(
        context: android.content.Context,
        document: PdfDocument,
        pageCount: Int
    ): File? {
        val fileName = "Transaction_Report_${System.currentTimeMillis()}.pdf"
        val file: File = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName)
            } else {
                File(context.cacheDir, fileName)
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName)
            } else {
                File(context.cacheDir, fileName)
            }
        }

        return try {
            FileOutputStream(file).use { document.writeTo(it) }
            file
        } catch (e: RuntimeException) {
            Log.e("ReportPdfGenerator", "Failed to save PDF: ${e.message}", e)
            null
        }
    }

    // ==================== PAINTS BUNDLE ====================

    private class PdfPaints {
        val storeName = paint(Color.rgb(26, 35, 126), 20f, bold = true).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val subtitle = paint(Color.rgb(80, 80, 80), 11f).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val headerText = paint(Color.WHITE, 10f, bold = true)
        val body = paint(Color.BLACK, 10f)
        val bodyBold = paint(Color.BLACK, 10f, bold = true)
        val reportTitle = paint(Color.rgb(26, 115, 232), 16f, bold = true).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val sectionTitle = paint(Color.rgb(26, 115, 232), 14f, bold = true)
        val continuedTitle = paint(Color.rgb(26, 115, 232), 13f, bold = true)
        val totalsTitle = paint(Color.rgb(26, 115, 232), 14f, bold = true)
        val totalsText = paint(Color.BLACK, 12f, bold = true)
        val signatureLabel = paint(Color.BLACK, 11f).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val footer = paint(Color.GRAY, 8f)
        val amount = paint(Color.BLACK, 9f, bold = true)
        val status = paint(Color.BLACK, 9f, bold = true)

        val headerBg = fill(Color.WHITE)
        val headerBorder = stroke(Color.rgb(26, 115, 232), 1.5f)
        val accentBar = fill(Color.rgb(26, 115, 232))
        val tableHeaderBg = fill(Color.rgb(26, 115, 232))
        val divider = paint(Color.rgb(200, 200, 200), 1f).apply { alpha = 120 }
        val rowAlt = fill(Color.rgb(248, 249, 250))
        val rowNormal = fill(Color.WHITE)
        val border = stroke(Color.rgb(200, 200, 200), 0.5f)
        val totalsLine = paint(Color.rgb(26, 115, 232), 2f)
        val signatureLine = paint(Color.BLACK, 1.5f)

        private fun paint(color: Int, size: Float, bold: Boolean = false) =
            android.graphics.Paint().apply {
                this.color = color
                this.textSize = size
                this.isFakeBoldText = bold
            }

        private fun fill(color: Int) = android.graphics.Paint().apply {
            this.color = color
            this.style = android.graphics.Paint.Style.FILL
        }

        private fun stroke(color: Int, width: Float) = android.graphics.Paint().apply {
            this.color = color
            this.strokeWidth = width
            this.style = android.graphics.Paint.Style.STROKE
        }
    }
}

// ============================================================
// MAIN SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(
    state: ReportState,
    callbacks: ReportCallbacks,
    options: ReportOptions
) {
    Scaffold(
        topBar = { ReportTopBar(onBackClick = callbacks.onBackClick) }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                ReportHeaderCard(
                    storeName = state.storeName,
                    currentDate = state.currentDate
                )
            }

            item {
                ReportFilterCard(
                    state = state,
                    options = options,
                    callbacks = callbacks
                )
            }

            item {
                Text(
                    "Summary",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            item {
                ReportSummarySection(transactions = state.transactions)
            }

            if (!state.isLoading && state.transactions.isNotEmpty()) {
                item {
                    Text(
                        "Transactions (${state.transactions.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                items(state.transactions) { transaction ->
                    ReportTransactionItem(
                        transaction = transaction,
                        currencyFormat = remember {
                            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
                        }
                    )
                }
            } else if (!state.isLoading) {
                item { ReportEmptyState(state = state) }
            }
        }
    }

    if (state.showPrinterDialog) {
        ReportPrinterDialog(
            isPrinting = state.isPrinting,
            pairedDevices = state.pairedDevices,
            onRefreshDevices = callbacks.onRefreshDevices,
            onPrintSelected = callbacks.onPrintSelected,
            onDismiss = callbacks.onDismissPrinterDialog,
            getDeviceName = callbacks.getDeviceName,
            getDeviceAddress = callbacks.getDeviceAddress
        )
    }
}

// ============================================================
// TOP BAR
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReportTopBar(onBackClick: () -> Unit) {
    CenterAlignedTopAppBar(
        title = {
            Text("Sales Report", fontWeight = FontWeight.Bold)
        },
        navigationIcon = {
            OutlinedButton(
                onClick = onBackClick,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ComposeColor.White),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ComposeColor.White),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Back", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
            containerColor = ComposeColor(0xFF1A73E8),
            titleContentColor = ComposeColor.White,
            navigationIconContentColor = ComposeColor.White
        )
    )
}

// ============================================================
// HEADER CARD
// ============================================================

@Composable
private fun ReportHeaderCard(storeName: String, currentDate: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(
                        color = ComposeColor(0xFF1A73E8),
                        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                    )
            )
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AdaptiveLogo(
                    contentDescription = "CIOTRACK",
                    modifier = Modifier.height(40.dp).widthIn(max = 200.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    storeName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Text(
                    currentDate,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Transaction Report",
                    style = MaterialTheme.typography.bodySmall,
                    color = ComposeColor(0xFF1A73E8),
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

// ============================================================
// FILTER CARD
// ============================================================

@Composable
private fun ReportFilterCard(
    state: ReportState,
    options: ReportOptions,
    callbacks: ReportCallbacks
) {
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }

    fun showStartDatePicker() {
        val calendar = Calendar.getInstance()
        state.startDate?.let { calendar.time = it }

        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                val cal = Calendar.getInstance()
                cal.set(year, month, day, 0, 0, 0)
                cal.set(Calendar.MILLISECOND, 0)
                callbacks.onStartDateChange(cal.time)
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )

        state.endDate?.let { dialog.datePicker.maxDate = it.time }
        dialog.show()
    }

    fun showEndDatePicker() {
        val calendar = Calendar.getInstance()
        state.endDate?.let { calendar.time = it }

        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                val cal = Calendar.getInstance()
                cal.set(year, month, day, 23, 59, 59)
                cal.set(Calendar.MILLISECOND, 999)
                callbacks.onEndDateChange(cal.time)
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )

        state.startDate?.let { dialog.datePicker.minDate = it.time }
        dialog.show()
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            FilterChipRow(
                label = "Filter by Wallet",
                options = options.walletTypes,
                selectedValue = state.selectedWallet,
                onSelected = callbacks.onWalletSelected
            )

            Spacer(modifier = Modifier.height(12.dp))

            FilterChipRow(
                label = "Filter by Type",
                options = options.transactionTypes,
                selectedValue = state.selectedType,
                onSelected = callbacks.onTypeSelected
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                "Date Range",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = ComposeColor.Gray
            )
            Spacer(modifier = Modifier.height(8.dp))

            DateRangeRow(
                startDate = state.startDate,
                endDate = state.endDate,
                dateFormat = dateFormat,
                onStartClick = { showStartDatePicker() },
                onEndClick = { showEndDatePicker() },
                onStartCleared = { callbacks.onStartDateChange(null) },
                onEndCleared = { callbacks.onEndDateChange(null) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            QuickDateRangeButtons(
                onStartDateChange = callbacks.onStartDateChange,
                onEndDateChange = callbacks.onEndDateChange
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "${state.transactions.size} transaction${if (state.transactions.size != 1) "s" else ""} will be included in PDF",
                    style = MaterialTheme.typography.bodySmall,
                    color = ComposeColor(0xFF1A73E8),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            ExportPdfButton(
                isExportingPDF = state.isExportingPDF,
                enabled = state.transactions.isNotEmpty(),
                onExportPDF = callbacks.onExportPDF
            )
        }
    }
}

@Composable
private fun FilterChipRow(
    label: String,
    options: List<String>,
    selectedValue: String?,
    onSelected: (String) -> Unit
) {
    Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = ComposeColor.Gray
    )
    Spacer(modifier = Modifier.height(8.dp))
    LazyRow(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(options) { option ->
            val isSelected = if (selectedValue == null) option == "All" else selectedValue == option
            FilterChip(
                selected = isSelected,
                onClick = { onSelected(option) },
                label = { Text(option) }
            )
        }
    }
}

@Composable
private fun DateRangeRow(
    startDate: Date?,
    endDate: Date?,
    dateFormat: SimpleDateFormat,
    onStartClick: () -> Unit,
    onEndClick: () -> Unit,
    onStartCleared: () -> Unit,
    onEndCleared: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DateRangeButton(
            label = "Start Date",
            date = startDate,
            dateFormat = dateFormat,
            onClick = onStartClick,
            onClear = onStartCleared
        )
        DateRangeButton(
            label = "End Date",
            date = endDate,
            dateFormat = dateFormat,
            onClick = onEndClick,
            onClear = onEndCleared
        )
    }
}

@Composable
private fun DateRangeButton(
    label: String,
    date: Date?,
    dateFormat: SimpleDateFormat,
    onClick: () -> Unit,
    onClear: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier.weight(1f).clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (date != null) ComposeColor(0xFFE3F2FD) else ComposeColor.White
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.DateRange,
                contentDescription = null,
                tint = ComposeColor(0xFF1A73E8),
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = ComposeColor.Gray)
                Text(
                    if (date != null) dateFormat.format(date) else "Select date",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (date != null) FontWeight.Medium else FontWeight.Normal,
                    color = if (date != null) ComposeColor(0xFF1A237E) else ComposeColor.Gray,
                    maxLines = 1
                )
            }
            if (date != null) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Clear",
                    tint = ComposeColor.Gray,
                    modifier = Modifier.size(16.dp).clickable { onClear() }
                )
            }
        }
    }
}

@Composable
private fun QuickDateRangeButtons(
    onStartDateChange: (Date?) -> Unit,
    onEndDateChange: (Date?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf("Today", "This Week", "This Month").forEach { label ->
            OutlinedButton(
                onClick = { applyQuickDateRange(label, onStartDateChange, onEndDateChange) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun applyQuickDateRange(
    label: String,
    onStartDateChange: (Date?) -> Unit,
    onEndDateChange: (Date?) -> Unit
) {
    val cal = Calendar.getInstance()
    when (label) {
        "Today" -> {
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            onStartDateChange(cal.time)
            cal.set(Calendar.HOUR_OF_DAY, 23)
            cal.set(Calendar.MINUTE, 59)
            cal.set(Calendar.SECOND, 59)
            cal.set(Calendar.MILLISECOND, 999)
            onEndDateChange(cal.time)
        }
        "This Week" -> {
            val endCal = (Calendar.getInstance().clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }
            cal.firstDayOfWeek = Calendar.MONDAY
            cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            if (cal.after(endCal)) cal.add(Calendar.DAY_OF_MONTH, -7)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            onStartDateChange(cal.time)
            onEndDateChange(endCal.time)
        }
        "This Month" -> {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            onStartDateChange(cal.time)
            cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            cal.set(Calendar.HOUR_OF_DAY, 23)
            cal.set(Calendar.MINUTE, 59)
            cal.set(Calendar.SECOND, 59)
            cal.set(Calendar.MILLISECOND, 999)
            onEndDateChange(cal.time)
        }
    }
}

@Composable
private fun ExportPdfButton(
    isExportingPDF: Boolean,
    enabled: Boolean,
    onExportPDF: () -> Unit
) {
    Button(
        onClick = onExportPDF,
        enabled = !isExportingPDF && enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = ComposeColor(0xFFDC3545),
            contentColor = ComposeColor.White,
            disabledContainerColor = ComposeColor(0xFF6C757D),
            disabledContentColor = ComposeColor.White.copy(alpha = 0.5f)
        )
    ) {
        if (isExportingPDF) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = ComposeColor.White,
                    strokeWidth = 2.dp
                )
                Text("Generating PDF...", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        } else {
            Icon(Icons.Default.PictureAsPdf, contentDescription = "Export PDF", modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Export PDF Report", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ============================================================
// SUMMARY
// ============================================================

@Composable
private fun ReportSummarySection(transactions: List<TransactionResponse>) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val totalCashIn = transactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
    val totalCashOut = transactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
    val totalFees = transactions.sumOf { it.service_fee }
    val totalTransactions = transactions.size
    val cashInCount = transactions.filter { it.transaction_type == "cash-in" }.size
    val cashOutCount = transactions.filter { it.transaction_type == "cash-out" }.size

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TotalAmountCard(
            amount = currencyFormat.format(totalCashIn + totalCashOut)
        )
        TwoTileRow(
            left = { SummaryTile(label = "Cash In", value = currencyFormat.format(totalCashIn), color = ComposeColor(0xFF28A745)) },
            right = { SummaryTile(label = "Cash Out", value = currencyFormat.format(totalCashOut), color = ComposeColor(0xFFE65100)) }
        )
        TwoTileRow(
            left = { SummaryTile(label = "Service Fees", value = currencyFormat.format(totalFees), color = ComposeColor(0xFFFF8F00)) },
            right = { SummaryTile(label = "Transactions", value = totalTransactions.toString(), color = ComposeColor(0xFF6C757D)) }
        )
        TwoTileRow(
            left = { SummaryTile(label = "Cash In Count", value = cashInCount.toString(), color = ComposeColor(0xFF28A745)) },
            right = { SummaryTile(label = "Cash Out Count", value = cashOutCount.toString(), color = ComposeColor(0xFFE65100)) }
        )
    }
}

@Composable
private fun TotalAmountCard(amount: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(amount, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = ComposeColor(0xFF1A73E8))
            Text("Total Amount", fontSize = 14.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun TwoTileRow(left: @Composable RowScope.() -> Unit, right: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        left()
        right()
    }
}

@Composable
private fun RowScope.SummaryTile(label: String, value: String, color: ComposeColor) {
    Card(
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
            Text(label, fontSize = 12.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
        }
    }
}

// ============================================================
// EMPTY STATE
// ============================================================

@Composable
private fun ReportEmptyState(state: ReportState) {
    Box(
        modifier = Modifier.fillMaxWidth().height(200.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Receipt,
                contentDescription = "No transactions",
                modifier = Modifier.size(48.dp),
                tint = ComposeColor.Gray
            )
            Text("No transactions found", color = ComposeColor.Gray, fontWeight = FontWeight.Medium)

            val hasActiveFilters = state.startDate != null ||
                    state.endDate != null ||
                    state.selectedWallet != null ||
                    state.selectedType != null

            if (hasActiveFilters) {
                Text("Try adjusting your filters", color = ComposeColor.Gray, fontSize = 12.sp)
            }
        }
    }
}

// ============================================================
// PRINTER DIALOG
// ============================================================

@Composable
private fun ReportPrinterDialog(
    isPrinting: Boolean,
    pairedDevices: List<BluetoothDevice>,
    onRefreshDevices: () -> Unit,
    onPrintSelected: (String) -> Unit,
    onDismiss: () -> Unit,
    getDeviceName: (BluetoothDevice) -> String,
    getDeviceAddress: (BluetoothDevice) -> String
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Select Printer")
                if (isPrinting) {
                    Text("Printing...", style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                }
            }
        },
        text = {
            when {
                isPrinting -> PrintingIndicator()
                pairedDevices.isEmpty() -> NoDevicesState(onRefreshDevices = onRefreshDevices)
                else -> DeviceList(
                    pairedDevices = pairedDevices,
                    onPrintSelected = onPrintSelected,
                    getDeviceName = getDeviceName,
                    getDeviceAddress = getDeviceAddress
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        dismissButton = null
    )
}

@Composable
private fun PrintingIndicator() {
    Box(
        modifier = Modifier.fillMaxWidth().height(100.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(8.dp))
            Text("Printing receipt...", color = ComposeColor.Gray)
        }
    }
}

@Composable
private fun NoDevicesState(onRefreshDevices: () -> Unit) {
    Column {
        Text("No paired Bluetooth devices found.", color = ComposeColor.Red)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Please pair a thermal printer in your device settings.",
            style = MaterialTheme.typography.bodySmall,
            color = ComposeColor.Gray
        )
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onRefreshDevices, modifier = Modifier.fillMaxWidth()) {
            Text("Refresh")
        }
    }
}

@Composable
private fun DeviceList(
    pairedDevices: List<BluetoothDevice>,
    onPrintSelected: (String) -> Unit,
    getDeviceName: (BluetoothDevice) -> String,
    getDeviceAddress: (BluetoothDevice) -> String
) {
    Column {
        Text("Select a Bluetooth printer:", style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(8.dp))
        pairedDevices.forEach { device ->
            TextButton(
                onClick = { onPrintSelected(getDeviceAddress(device)) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(getDeviceName(device))
                    Text(
                        getDeviceAddress(device),
                        style = MaterialTheme.typography.bodySmall,
                        color = ComposeColor.Gray
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

// ============================================================
// TRANSACTION ITEM — split into 3 sub-composables
// ============================================================

@Composable
fun ReportTransactionItem(
    transaction: TransactionResponse,
    currencyFormat: NumberFormat
) {
    val isPrinted = !transaction.printed_at.isNullOrEmpty()
    val displayDate = remember(transaction.date_time) { formatDateTime(transaction.date_time) }
    val printedDate = remember(transaction.printed_at, isPrinted) {
        if (isPrinted) formatDateTime(transaction.printed_at ?: "") else ""
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            TransactionHeaderRow(transaction)
            Spacer(modifier = Modifier.height(4.dp))
            TransactionDetailsRow(transaction, displayDate)
            TransactionAmountRow(transaction, currencyFormat)
            if (isPrinted && printedDate.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                PrintedBadge(printedDate)
            }
        }
    }
}

@Composable
private fun TransactionHeaderRow(transaction: TransactionResponse) {
    val isCashIn = transaction.transaction_type == "cash-in"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                transaction.reference_number,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold
            )
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = if (isCashIn) ComposeColor(0xFFE8F5E9) else ComposeColor(0xFFFFF3E0)
            ) {
                Text(
                    if (isCashIn) "Cash In" else "Cash Out",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100)
                )
            }
        }
    }
}

@Composable
private fun TransactionDetailsRow(transaction: TransactionResponse, displayDate: String) {
    Text(
        transaction.customer_name ?: "Unknown",
        style = MaterialTheme.typography.bodySmall
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
        Text(displayDate, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
    }
}

@Composable
private fun TransactionAmountRow(transaction: TransactionResponse, currencyFormat: NumberFormat) {
    val isCashIn = transaction.transaction_type == "cash-in"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            currencyFormat.format(transaction.amount),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100)
        )
        if (transaction.service_fee > 0) {
            Text(
                "Fee: ${currencyFormat.format(transaction.service_fee)}",
                style = MaterialTheme.typography.bodySmall,
                color = ComposeColor.Gray
            )
        }
    }
}

@Composable
private fun PrintedBadge(printedDate: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Text(
            "Printed: $printedDate",
            style = MaterialTheme.typography.bodySmall,
            color = ComposeColor(0xFF28A745),
            fontWeight = FontWeight.Medium
        )
    }
}