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
import java.text.SimpleDateFormat
import java.util.*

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

        Log.d("ReportActivity", "State saved: wallet=$selectedWallet, type=$selectedType")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        receiptPrinter = ReceiptPrinter(this)

        savedInstanceState?.let { state ->
            Log.d("ReportActivity", "Restoring state after configuration change...")

            val wallet = state.getString("selected_wallet", "")
            selectedWallet = wallet?.takeIf { it.isNotEmpty() }

            val type = state.getString("selected_type", "")
            selectedType = type?.takeIf { it.isNotEmpty() }

            val startTime = state.getLong("start_date", -1L)
            if (startTime > 0) {
                startDate = Date(startTime)
            }

            val endTime = state.getLong("end_date", -1L)
            if (endTime > 0) {
                endDate = Date(endTime)
            }

            showPrinterDialog = state.getBoolean("show_printer_dialog", false)
            lastGeneratedPdfPath = state.getString("last_pdf_path", "") ?: ""

            Log.d("ReportActivity", "Restored filters: wallet=$selectedWallet, type=$selectedType")
        }

        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = if (user?.storeName?.isNotEmpty() == true) {
                user.storeName
            } else if (user?.fullName?.isNotEmpty() == true) {
                user.fullName
            } else {
                "My Store"
            }
            updateCurrentDate()
            loadReport()
        }

        setContent {
            CIOTRACKTheme {
                ReportScreen(
                    transactions = filteredTransactions,
                    isLoading = isLoading,
                    isExportingPDF = isExportingPDF,
                    selectedWallet = selectedWallet,
                    onWalletSelected = {
                        selectedWallet = if (it == "All") null else it
                        applyFilters()
                    },
                    selectedType = selectedType,
                    onTypeSelected = {
                        selectedType = if (it == "All") null else it
                        applyFilters()
                    },
                    walletTypes = walletTypes,
                    transactionTypes = transactionTypes,
                    startDate = startDate,
                    endDate = endDate,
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
                    onExportPDF = {
                        checkStoragePermissionAndExport()
                    },
                    onBackClick = { finish() },
                    showPrinterDialog = showPrinterDialog,
                    onDismissPrinterDialog = {
                        showPrinterDialog = false
                        receiptPrinter.disconnect()
                    },
                    onPrintSelected = { deviceAddress ->
                        lifecycleScope.launch {
                            printReceipt(deviceAddress)
                        }
                    },
                    isPrinting = isPrinting,
                    pairedDevices = pairedDevices,
                    onRefreshDevices = {
                        pairedDevices = getPairedDevicesSafe()
                    },
                    getDeviceName = { device -> getDeviceNameSafe(device) },
                    getDeviceAddress = { device -> getDeviceAddressSafe(device) },
                    storeName = storeName,
                    currentDate = currentDate,
                    pdfPath = lastGeneratedPdfPath
                )
            }
        }
    }

    private fun updateCurrentDate() {
        val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        currentDate = dateFormat.format(Date())
    }

    private fun parseTransactionSavedDate(transaction: TransactionResponse): Date? {
        val createdAt = transaction.created_at
        if (createdAt.isNullOrEmpty()) {
            Log.w("ReportActivity", "No created_at for ref=${transaction.reference_number}")
            return null
        }
        val parsed = parseDateString(createdAt)
        Log.d("ReportActivity", "Ref=${transaction.reference_number} | created_at='$createdAt' -> parsed=$parsed")
        return parsed
    }

    @Suppress("TooGenericExceptionCaught")
    private fun parseDateString(dateString: String): Date? {
        if (dateString.isEmpty() ||
            dateString == "No date available" ||
            dateString.startsWith("No date")) {
            return null
        }

        val utcTimeZone = TimeZone.getTimeZone("UTC")

        val formats = listOf(
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = utcTimeZone
            },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = utcTimeZone
            },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US),
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US),
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply {
                timeZone = utcTimeZone
            },
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = utcTimeZone
            },
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply {
                timeZone = utcTimeZone
            },
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = utcTimeZone
            }
        )

        for (format in formats) {
            try {
                format.isLenient = false
                val parsed = format.parse(dateString)
                if (parsed != null) return parsed
            } catch (_: Throwable) {
            }
        }

        Log.e("ReportActivity", "Could not parse date: '$dateString'")
        return null
    }

    private fun applyFilters() {
        val localStartDate = startDate
        val localEndDate = endDate

        filteredTransactions = transactions.filter { transaction ->
            val walletMatch = selectedWallet == null || transaction.wallet_type == selectedWallet
            val typeMatch = selectedType == null ||
                    transaction.transaction_type == when(selectedType) {
                "Cash In" -> "cash-in"
                "Cash Out" -> "cash-out"
                else -> null
            }

            val transactionDate = parseTransactionSavedDate(transaction)
            val dateMatch = when {
                localStartDate == null && localEndDate == null -> true
                transactionDate == null -> {
                    Log.d("ReportActivity", "Excluding ref=${transaction.reference_number} (no created_at)")
                    false
                }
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
        Log.d("ReportActivity", "Filters applied: ${filteredTransactions.size}/${transactions.size} transactions")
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

    @Suppress("TooGenericExceptionCaught")
    private fun getPairedDevicesSafe(): List<BluetoothDevice> {
        return try {
            if (!hasBluetoothPermission()) {
                emptyList()
            } else {
                receiptPrinter.getPairedDevices()
            }
        } catch (e: SecurityException) {
            Log.e("ReportActivity", "Security exception getting paired devices: ${e.message}")
            emptyList()
        } catch (e: Throwable) {
            Log.e("ReportActivity", "Error getting paired devices: ${e.message}")
            emptyList()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun getDeviceNameSafe(device: BluetoothDevice): String {
        return try {
            if (!hasBluetoothPermission()) "Unknown Device"
            else device.name ?: "Unknown Device"
        } catch (_: SecurityException) { "Unknown Device" }
        catch (_: Throwable) { "Unknown Device" }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun getDeviceAddressSafe(device: BluetoothDevice): String {
        return try {
            if (!hasBluetoothPermission()) "N/A"
            else device.address
        } catch (_: SecurityException) { "N/A" }
        catch (_: Throwable) { "N/A" }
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

    @Suppress("TooGenericExceptionCaught")
    private suspend fun exportToPDF() {
        if (filteredTransactions.isEmpty()) {
            Toast.makeText(this, "No transactions to export. Adjust your filters.", Toast.LENGTH_SHORT).show()
            return
        }

        isExportingPDF = true
        try {
            val pdfFile = generatePDF()
            if (pdfFile != null) {
                lastGeneratedPdfPath = pdfFile.absolutePath

                val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    "PDF generated successfully!\nSaved in: Documents folder\nFile: ${pdfFile.name}"
                } else {
                    "PDF generated successfully!\nSaved in: ${pdfFile.absolutePath}"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()

                Log.d("ReportActivity", "PDF saved at: ${pdfFile.absolutePath}")

                sharePDF(pdfFile)
            } else {
                Toast.makeText(this, "Failed to generate PDF", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Throwable) {
            Log.e("ReportActivity", "PDF Export error: ${e.message}", e)
            Toast.makeText(this, "Error generating PDF: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        isExportingPDF = false
    }

    @Suppress("TooGenericExceptionCaught")
    private fun generatePDF(): File? {
        try {
            val pdfDocument = PdfDocument()

            val pageWidth = 595f
            val pageHeight = 842f
            var pageNumber = 1

            val logoBitmap: Bitmap? = try {
                BitmapFactory.decodeResource(resources, R.drawable.lightlogo)
            } catch (e: Throwable) {
                Log.e("ReportActivity", "Failed to load light logo: ${e.message}")
                try {
                    BitmapFactory.decodeResource(resources, R.drawable.logo)
                } catch (e2: Throwable) {
                    Log.e("ReportActivity", "Fallback logo also failed: ${e2.message}")
                    null
                }
            }

            Log.d("ReportActivity", "Logo loaded for PDF: ${logoBitmap?.width}x${logoBitmap?.height}")

            val storePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 35, 126)
                textSize = 20f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.CENTER
            }

            val subtitlePaint = android.graphics.Paint().apply {
                color = Color.rgb(80, 80, 80)
                textSize = 11f
                textAlign = android.graphics.Paint.Align.CENTER
            }

            val headerTextPaint = android.graphics.Paint().apply {
                color = Color.WHITE
                textSize = 10f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }

            val bodyPaint = android.graphics.Paint().apply {
                color = Color.BLACK
                textSize = 10f
            }

            val bodyBoldPaint = android.graphics.Paint().apply {
                color = Color.BLACK
                textSize = 10f
                isFakeBoldText = true
            }

            val currencyFormat = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))

            val totalCashIn = filteredTransactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
            val totalCashOut = filteredTransactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
            val totalFees = filteredTransactions.sumOf { it.service_fee }
            val totalTransactions = filteredTransactions.size
            val totalAmount = totalCashIn + totalCashOut

            var pageInfo = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
            var page = pdfDocument.startPage(pageInfo)
            var canvas = page.canvas

            var y = 40f
            val xStart = 40f
            val xEnd = pageWidth - 40f
            val centerX = pageWidth / 2

            val headerBgPaint = android.graphics.Paint().apply {
                color = Color.WHITE
                style = android.graphics.Paint.Style.FILL
            }

            val accentBarPaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                style = android.graphics.Paint.Style.FILL
            }
            canvas.drawRect(xStart, y - 15f, xEnd, y - 8f, accentBarPaint)

            canvas.drawRect(xStart, y - 8f, xEnd, y + 145f, headerBgPaint)

            val headerBorderPaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            canvas.drawRect(xStart, y - 8f, xEnd, y + 145f, headerBorderPaint)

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
                val logoLeft = centerX - (logoW / 2)
                val logoTop = y + 8f
                val logoRect = android.graphics.RectF(
                    logoLeft,
                    logoTop,
                    logoLeft + logoW,
                    logoTop + logoH
                )
                canvas.drawBitmap(logoBitmap, null, logoRect, null)
                textTop = y + 8f + logoH + 22f
            }

            canvas.drawText(storeName, centerX, textTop, storePaint)

            val linePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                strokeWidth = 1f
                alpha = 120
            }
            canvas.drawLine(xStart + 40f, textTop + 17f, xEnd - 40f, textTop + 17f, linePaint)

            val reportTitlePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                textSize = 16f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.CENTER
            }
            canvas.drawText("TRANSACTION REPORT", centerX, textTop + 42f, reportTitlePaint)

            val dateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
            val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
            val now = Date()

            val localStartDate = startDate
            val localEndDate = endDate

            val dateRangeText = when {
                localStartDate != null && localEndDate != null ->
                    "${dateFormat.format(localStartDate)}  -  ${dateFormat.format(localEndDate)}"
                localStartDate != null -> "From ${dateFormat.format(localStartDate)}"
                localEndDate != null -> "Until ${dateFormat.format(localEndDate)}"
                else -> "${dateFormat.format(now)}  |  ${timeFormat.format(now)}"
            }
            canvas.drawText(dateRangeText, centerX, textTop + 62f, subtitlePaint)

            y = textTop + 92f

            val sectionTitlePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                textSize = 14f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }

            canvas.drawText("TRANSACTION LIST ($totalTransactions)", xStart, y, sectionTitlePaint)
            y += 15f

            val dividerPaint = android.graphics.Paint().apply {
                color = Color.rgb(200, 200, 200)
                strokeWidth = 1f
            }
            canvas.drawLine(xStart, y, xEnd, y, dividerPaint)
            y += 15f

            val headerBgPaint2 = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                style = android.graphics.Paint.Style.FILL
            }

            val col1 = xStart + 5f
            val col2 = xStart + 45f
            val col3 = xStart + 155f
            val col4 = xStart + 280f
            val col5 = xStart + 390f
            val col6 = xStart + 470f

            canvas.drawRect(xStart, y, xEnd, y + 28f, headerBgPaint2)

            headerTextPaint.textSize = 10f
            canvas.drawText("#", col1, y + 19f, headerTextPaint)
            canvas.drawText("Reference", col2, y + 19f, headerTextPaint)
            canvas.drawText("Customer", col3, y + 19f, headerTextPaint)
            canvas.drawText("Amount", col4, y + 19f, headerTextPaint)
            canvas.drawText("Fee", col5, y + 19f, headerTextPaint)
            canvas.drawText("Status", col6, y + 19f, headerTextPaint)

            y += 28f

            val rowPaint = android.graphics.Paint().apply {
                color = Color.rgb(248, 249, 250)
                style = android.graphics.Paint.Style.FILL
            }
            val rowPaintAlt = android.graphics.Paint().apply {
                color = Color.WHITE
                style = android.graphics.Paint.Style.FILL
            }

            val borderPaint = android.graphics.Paint().apply {
                color = Color.rgb(200, 200, 200)
                strokeWidth = 0.5f
                style = android.graphics.Paint.Style.STROKE
            }

            var rowIndex = 0
            var currentY = y

            for (transaction in filteredTransactions) {
                if (currentY > pageHeight - 150) {
                    pdfDocument.finishPage(page)

                    pageNumber++
                    val newPageInfo = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
                    val newPage = pdfDocument.startPage(newPageInfo)
                    val newCanvas = newPage.canvas
                    currentY = 40f

                    val newHeaderPaint = android.graphics.Paint().apply {
                        color = Color.rgb(26, 115, 232)
                        textSize = 13f
                        isFakeBoldText = true
                        textAlign = android.graphics.Paint.Align.LEFT
                    }
                    newCanvas.drawText("TRANSACTION LIST (continued)", xStart, currentY, newHeaderPaint)
                    currentY += 15f
                    newCanvas.drawLine(xStart, currentY, xEnd, currentY, dividerPaint)
                    currentY += 12f

                    newCanvas.drawRect(xStart, currentY, xEnd, currentY + 28f, headerBgPaint2)
                    newCanvas.drawText("#", col1, currentY + 19f, headerTextPaint)
                    newCanvas.drawText("Reference", col2, currentY + 19f, headerTextPaint)
                    newCanvas.drawText("Customer", col3, currentY + 19f, headerTextPaint)
                    newCanvas.drawText("Amount", col4, currentY + 19f, headerTextPaint)
                    newCanvas.drawText("Fee", col5, currentY + 19f, headerTextPaint)
                    newCanvas.drawText("Status", col6, currentY + 19f, headerTextPaint)

                    currentY += 28f
                    rowIndex = 0

                    drawTableRow(
                        canvas = newCanvas,
                        xStart = xStart, col1 = col1, col2 = col2, col3 = col3, col4 = col4, col5 = col5, col6 = col6,
                        currentY = currentY, rowIndex = rowIndex, transaction = transaction,
                        currencyFormat = currencyFormat, rowPaint = rowPaint, rowPaintAlt = rowPaintAlt,
                        borderPaint = borderPaint, bodyPaint = bodyPaint, bodyBoldPaint = bodyBoldPaint
                    )
                    currentY += 22f
                    rowIndex++

                    canvas = newCanvas
                    page = newPage
                    continue
                }

                drawTableRow(
                    canvas = canvas,
                    xStart = xStart, col1 = col1, col2 = col2, col3 = col3, col4 = col4, col5 = col5, col6 = col6,
                    currentY = currentY, rowIndex = rowIndex, transaction = transaction,
                    currencyFormat = currencyFormat, rowPaint = rowPaint, rowPaintAlt = rowPaintAlt,
                    borderPaint = borderPaint, bodyPaint = bodyPaint, bodyBoldPaint = bodyBoldPaint
                )
                currentY += 22f
                rowIndex++
            }

            currentY += 30f

            if (currentY > pageHeight - 180) {
                pdfDocument.finishPage(page)

                pageNumber++
                val newPageInfo = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
                val newPage = pdfDocument.startPage(newPageInfo)
                canvas = newPage.canvas
                currentY = 60f
                page = newPage
            }

            val totalsLinePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                strokeWidth = 2f
            }
            canvas.drawLine(xStart, currentY, xEnd, currentY, totalsLinePaint)
            currentY += 25f

            val totalsTitlePaint = android.graphics.Paint().apply {
                color = Color.rgb(26, 115, 232)
                textSize = 14f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }
            canvas.drawText("TOTALS:", xStart, currentY, totalsTitlePaint)
            currentY += 30f

            val totalsTextPaint = android.graphics.Paint().apply {
                color = Color.BLACK
                textSize = 12f
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }

            canvas.drawText("Total Amount:  ${currencyFormat.format(totalAmount)}", xStart, currentY, totalsTextPaint)
            currentY += 25f

            canvas.drawText("Total Fees:    ${currencyFormat.format(totalFees)}", xStart, currentY, totalsTextPaint)
            currentY += 25f

            canvas.drawText("Total Transactions:  $totalTransactions", xStart, currentY, totalsTextPaint)
            currentY += 60f

            if (currentY > pageHeight - 120) {
                pdfDocument.finishPage(page)

                pageNumber++
                val newPageInfo = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
                val newPage = pdfDocument.startPage(newPageInfo)
                canvas = newPage.canvas
                currentY = 60f
                page = newPage
            }

            val sigLineWidth = 180f
            val sigLeftX = xStart + 20f
            val sigRightX = sigLeftX + sigLineWidth
            val sigCenterX = (sigLeftX + sigRightX) / 2

            val signatureLinePaint = android.graphics.Paint().apply {
                color = Color.BLACK
                strokeWidth = 1.5f
            }
            canvas.drawLine(sigLeftX, currentY, sigRightX, currentY, signatureLinePaint)

            val signatureLabelPaint = android.graphics.Paint().apply {
                color = Color.BLACK
                textSize = 11f
                textAlign = android.graphics.Paint.Align.CENTER
            }
            canvas.drawText("Signature", sigCenterX, currentY + 18f, signatureLabelPaint)

            currentY += 50f

            val footerSmallPaint = android.graphics.Paint().apply {
                color = Color.GRAY
                textSize = 8f
                textAlign = android.graphics.Paint.Align.LEFT
            }
            canvas.drawText("Generated by CIOTRACK v1.0.0", xStart, pageHeight - 30f, footerSmallPaint)

            footerSmallPaint.textAlign = android.graphics.Paint.Align.RIGHT
            canvas.drawText("Page $pageNumber", xEnd, pageHeight - 30f, footerSmallPaint)

            pdfDocument.finishPage(page)

            val fileName = "Transaction_Report_${System.currentTimeMillis()}.pdf"
            val file: File?

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val documentsDir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                file = if (documentsDir != null) {
                    if (!documentsDir.exists()) {
                        documentsDir.mkdirs()
                    }
                    File(documentsDir, fileName)
                } else {
                    File(cacheDir, fileName)
                }
            } else {
                val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                file = if (documentsDir != null) {
                    if (!documentsDir.exists()) {
                        documentsDir.mkdirs()
                    }
                    File(documentsDir, fileName)
                } else {
                    val externalFilesDir = getExternalFilesDir(null)
                    if (externalFilesDir != null) {
                        File(externalFilesDir, fileName)
                    } else {
                        File(cacheDir, fileName)
                    }
                }
            }

            if (file == null) {
                Log.e("ReportActivity", "Failed to create file")
                return null
            }

            FileOutputStream(file).use { outputStream ->
                pdfDocument.writeTo(outputStream)
            }
            pdfDocument.close()

            return file
        } catch (e: Throwable) {
            Log.e("ReportActivity", "Error generating PDF: ${e.message}", e)
            return null
        }
    }

    private fun drawTableRow(
        canvas: android.graphics.Canvas,
        xStart: Float,
        col1: Float, col2: Float, col3: Float, col4: Float, col5: Float, col6: Float,
        currentY: Float,
        rowIndex: Int,
        transaction: TransactionResponse,
        currencyFormat: NumberFormat,
        rowPaint: android.graphics.Paint,
        rowPaintAlt: android.graphics.Paint,
        borderPaint: android.graphics.Paint,
        bodyPaint: android.graphics.Paint,
        bodyBoldPaint: android.graphics.Paint
    ) {
        val xEnd = xStart + 515f

        val bgPaint = if (rowIndex % 2 == 0) rowPaint else rowPaintAlt
        canvas.drawRect(xStart, currentY, xEnd, currentY + 22f, bgPaint)

        bodyPaint.textSize = 9f
        bodyBoldPaint.textSize = 9f

        canvas.drawText("${rowIndex + 1}", col1, currentY + 15f, bodyPaint)

        val refText = transaction.reference_number.take(14)
        canvas.drawText(refText, col2, currentY + 15f, bodyBoldPaint)

        val customerName = transaction.customer_name?.take(15) ?: "Unknown"
        canvas.drawText(customerName, col3, currentY + 15f, bodyPaint)

        val amountColor = if (transaction.transaction_type == "cash-in") {
            android.graphics.Color.rgb(40, 167, 69)
        } else {
            android.graphics.Color.rgb(230, 81, 0)
        }
        val amountPaint = android.graphics.Paint().apply {
            color = amountColor
            textSize = 9f
            isFakeBoldText = true
        }
        canvas.drawText(currencyFormat.format(transaction.amount), col4, currentY + 15f, amountPaint)

        val feeText = if (transaction.service_fee > 0) currencyFormat.format(transaction.service_fee) else "—"
        canvas.drawText(feeText, col5, currentY + 15f, bodyPaint)

        val statusColor = when (transaction.status.lowercase()) {
            "completed" -> android.graphics.Color.rgb(40, 167, 69)
            "pending" -> android.graphics.Color.rgb(255, 193, 7)
            "failed" -> android.graphics.Color.rgb(220, 53, 69)
            else -> android.graphics.Color.GRAY
        }
        val statusPaint = android.graphics.Paint().apply {
            color = statusColor
            textSize = 9f
            isFakeBoldText = true
        }
        val statusDisplay = if (transaction.transaction_type == "cash-in") "Cash In" else "Cash Out"
        canvas.drawText(statusDisplay, col6, currentY + 15f, statusPaint)

        borderPaint.strokeWidth = 0.5f
        canvas.drawRect(xStart, currentY, xEnd, currentY + 22f, borderPaint)
    }

    @Suppress("TooGenericExceptionCaught")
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

            val chooserIntent = Intent.createChooser(shareIntent, "Save or Share PDF Report")
            startActivity(chooserIntent)
        } catch (e: Throwable) {
            Log.e("ReportActivity", "Error sharing PDF: ${e.message}", e)
            Toast.makeText(this, "Error sharing PDF: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("TooGenericExceptionCaught")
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
                isPrinting = false
                showPrinterDialog = false
                return
            }

            val printResult = receiptPrinter.printReceipt(transaction, storeName)
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully!", Toast.LENGTH_SHORT).show()
                updatePrintedAt(transaction.id)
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
        } catch (e: Throwable) {
            Toast.makeText(this, "Print error: ${e.message}", Toast.LENGTH_SHORT).show()
        } finally {
            receiptPrinter.disconnect()
            isPrinting = false
            showPrinterDialog = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun updatePrintedAt(transactionId: String) {
        try {
            repository.updatePrintedAt(transactionId)
        } catch (e: Throwable) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(
    transactions: List<TransactionResponse>,
    isLoading: Boolean,
    isExportingPDF: Boolean,
    selectedWallet: String?,
    onWalletSelected: (String) -> Unit,
    selectedType: String?,
    onTypeSelected: (String) -> Unit,
    walletTypes: List<String>,
    transactionTypes: List<String>,
    startDate: Date?,
    endDate: Date?,
    onStartDateChange: (Date?) -> Unit,
    onEndDateChange: (Date?) -> Unit,
    onPrintReceipt: (TransactionResponse) -> Unit,
    onExportPDF: () -> Unit,
    onBackClick: () -> Unit,
    showPrinterDialog: Boolean,
    onDismissPrinterDialog: () -> Unit,
    onPrintSelected: (String) -> Unit,
    isPrinting: Boolean,
    pairedDevices: List<BluetoothDevice>,
    onRefreshDevices: () -> Unit,
    getDeviceName: (BluetoothDevice) -> String,
    getDeviceAddress: (BluetoothDevice) -> String,
    storeName: String,
    currentDate: String,
    pdfPath: String = ""
) {
    val context = LocalContext.current
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }

    val totalCashIn = transactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
    val totalCashOut = transactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
    val totalFees = transactions.sumOf { it.service_fee }
    val totalTransactions = transactions.size
    val cashInCount = transactions.filter { it.transaction_type == "cash-in" }.size
    val cashOutCount = transactions.filter { it.transaction_type == "cash-out" }.size

    fun showStartDatePicker() {
        val calendar = Calendar.getInstance()
        startDate?.let { calendar.time = it }

        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                val cal = Calendar.getInstance()
                cal.set(year, month, day, 0, 0, 0)
                cal.set(Calendar.MILLISECOND, 0)
                onStartDateChange(cal.time)
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )

        endDate?.let { dialog.datePicker.maxDate = it.time }

        dialog.show()
    }

    fun showEndDatePicker() {
        val calendar = Calendar.getInstance()
        endDate?.let { calendar.time = it }

        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                val cal = Calendar.getInstance()
                cal.set(year, month, day, 23, 59, 59)
                cal.set(Calendar.MILLISECOND, 999)
                onEndDateChange(cal.time)
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )

        startDate?.let { dialog.datePicker.minDate = it.time }

        dialog.show()
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        "Sales Report",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    OutlinedButton(
                        onClick = onBackClick,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ComposeColor.White),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = ComposeColor.White
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Back",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ComposeColor(0xFF1A73E8),
                    titleContentColor = ComposeColor.White,
                    navigationIconContentColor = ComposeColor.White
                )
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .background(
                                    color = ComposeColor(0xFF1A73E8),
                                    shape = RoundedCornerShape(
                                        topStart = 12.dp,
                                        topEnd = 12.dp
                                    )
                                )
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AdaptiveLogo(
                                contentDescription = "CIOTRACK",
                                modifier = Modifier
                                    .height(40.dp)
                                    .widthIn(max = 200.dp)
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

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            "Filter by Wallet",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = ComposeColor.Gray
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(walletTypes) { wallet ->
                                FilterChip(
                                    selected = if (selectedWallet == null) wallet == "All" else selectedWallet == wallet,
                                    onClick = { onWalletSelected(wallet) },
                                    label = { Text(wallet) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            "Filter by Type",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = ComposeColor.Gray
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(transactionTypes) { type ->
                                FilterChip(
                                    selected = if (selectedType == null) type == "All" else selectedType == type,
                                    onClick = { onTypeSelected(type) },
                                    label = { Text(type) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            "Date Range",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = ComposeColor.Gray
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedCard(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showStartDatePicker() },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.outlinedCardColors(
                                    containerColor = if (startDate != null) ComposeColor(0xFFE3F2FD) else ComposeColor.White
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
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
                                        Text(
                                            "Start Date",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ComposeColor.Gray
                                        )
                                        Text(
                                            if (startDate != null) dateFormat.format(startDate) else "Select date",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (startDate != null) FontWeight.Medium else FontWeight.Normal,
                                            color = if (startDate != null) ComposeColor(0xFF1A237E) else ComposeColor.Gray,
                                            maxLines = 1
                                        )
                                    }
                                    if (startDate != null) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Clear",
                                            tint = ComposeColor.Gray,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { onStartDateChange(null) }
                                        )
                                    }
                                }
                            }

                            OutlinedCard(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showEndDatePicker() },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.outlinedCardColors(
                                    containerColor = if (endDate != null) ComposeColor(0xFFE3F2FD) else ComposeColor.White
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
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
                                        Text(
                                            "End Date",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ComposeColor.Gray
                                        )
                                        Text(
                                            if (endDate != null) dateFormat.format(endDate) else "Select date",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (endDate != null) FontWeight.Medium else FontWeight.Normal,
                                            color = if (endDate != null) ComposeColor(0xFF1A237E) else ComposeColor.Gray,
                                            maxLines = 1
                                        )
                                    }
                                    if (endDate != null) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Clear",
                                            tint = ComposeColor.Gray,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { onEndDateChange(null) }
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("Today", "This Week", "This Month").forEach { label ->
                                OutlinedButton(
                                    onClick = {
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
                                                val today = Calendar.getInstance()
                                                val endCal = (today.clone() as Calendar).apply {
                                                    set(Calendar.HOUR_OF_DAY, 23)
                                                    set(Calendar.MINUTE, 59)
                                                    set(Calendar.SECOND, 59)
                                                    set(Calendar.MILLISECOND, 999)
                                                }

                                                cal.firstDayOfWeek = Calendar.MONDAY
                                                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                                                if (cal.after(endCal)) {
                                                    cal.add(Calendar.DAY_OF_MONTH, -7)
                                                }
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
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "${transactions.size} transaction${if (transactions.size != 1) "s" else ""} will be included in PDF",
                                style = MaterialTheme.typography.bodySmall,
                                color = ComposeColor(0xFF1A73E8),
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = onExportPDF,
                            enabled = !isExportingPDF && transactions.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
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
                                    Text(
                                        "Generating PDF...",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else {
                                Icon(
                                    Icons.Default.PictureAsPdf,
                                    contentDescription = "Export PDF",
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Export PDF Report",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Summary",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = currencyFormat.format(totalCashIn + totalCashOut),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = ComposeColor(0xFF1A73E8)
                        )
                        Text(
                            text = "Total Amount",
                            fontSize = 14.sp,
                            color = ComposeColor.Gray,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFF28A745).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = currencyFormat.format(totalCashIn),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFF28A745)
                            )
                            Text(
                                text = "Cash In",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFFE65100).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = currencyFormat.format(totalCashOut),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFFE65100)
                            )
                            Text(
                                text = "Cash Out",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFFFFC107).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = currencyFormat.format(totalFees),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFFFF8F00)
                            )
                            Text(
                                text = "Service Fees",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFF6C757D).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = totalTransactions.toString(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFF6C757D)
                            )
                            Text(
                                text = "Transactions",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFF28A745).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = cashInCount.toString(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFF28A745)
                            )
                            Text(
                                text = "Cash In Count",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = ComposeColor(0xFFE65100).copy(alpha = 0.1f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = cashOutCount.toString(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = ComposeColor(0xFFE65100)
                            )
                            Text(
                                text = "Cash Out Count",
                                fontSize = 12.sp,
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            if (!isLoading && transactions.isNotEmpty()) {
                item {
                    Text(
                        "Transactions (${transactions.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                items(transactions) { transaction ->
                    ReportTransactionItem(
                        transaction = transaction,
                        currencyFormat = currencyFormat
                    )
                }
            } else if (!isLoading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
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
                            Text(
                                "No transactions found",
                                color = ComposeColor.Gray,
                                fontWeight = FontWeight.Medium
                            )

                            // 👇 FIXED: Extracted the complex condition into a variable
                            val hasActiveFilters = startDate != null ||
                                    endDate != null ||
                                    selectedWallet != null ||
                                    selectedType != null

                            if (hasActiveFilters) {
                                Text(
                                    "Try adjusting your filters",
                                    color = ComposeColor.Gray,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrinterDialog) {
        AlertDialog(
            onDismissRequest = onDismissPrinterDialog,
            title = {
                Column {
                    Text("Select Printer")
                    if (isPrinting) {
                        Text(
                            "Printing...",
                            style = MaterialTheme.typography.bodySmall,
                            color = ComposeColor.Gray
                        )
                    }
                }
            },
            text = {
                if (isPrinting) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Printing receipt...", color = ComposeColor.Gray)
                        }
                    }
                } else if (pairedDevices.isEmpty()) {
                    Column {
                        Text(
                            "No paired Bluetooth devices found.",
                            color = ComposeColor.Red
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Please pair a thermal printer in your device settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ComposeColor.Gray
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = onRefreshDevices,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Refresh")
                        }
                    }
                } else {
                    Column {
                        Text(
                            "Select a Bluetooth printer:",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        pairedDevices.forEach { device ->
                            TextButton(
                                onClick = { onPrintSelected(getDeviceAddress(device)) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = true
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("${getDeviceName(device)}")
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
            },
            confirmButton = {
                TextButton(
                    onClick = onDismissPrinterDialog,
                    enabled = true
                ) {
                    Text("Cancel")
                }
            },
            dismissButton = null
        )
    }
}

@Composable
fun ReportTransactionItem(
    transaction: TransactionResponse,
    currencyFormat: NumberFormat
) {
    val isPrinted = !transaction.printed_at.isNullOrEmpty()

    val displayDate = remember(transaction.date_time) {
        formatDateTime(transaction.date_time)
    }

    val printedDate = if (isPrinted) {
        remember(transaction.printed_at) {
            formatDateTime(transaction.printed_at ?: "")
        }
    } else {
        ""
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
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
                        color = if (transaction.transaction_type == "cash-in")
                            ComposeColor(0xFFE8F5E9) else ComposeColor(0xFFFFF3E0)
                    ) {
                        Text(
                            if (transaction.transaction_type == "cash-in") "Cash In" else "Cash Out",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (transaction.transaction_type == "cash-in")
                                ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            val customerName = transaction.customer_name ?: "Unknown"
            Text(
                customerName,
                style = MaterialTheme.typography.bodySmall
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    transaction.wallet_type,
                    style = MaterialTheme.typography.bodySmall,
                    color = ComposeColor.Gray
                )
                Text(
                    displayDate,
                    style = MaterialTheme.typography.bodySmall,
                    color = ComposeColor.Gray
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    currencyFormat.format(transaction.amount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (transaction.transaction_type == "cash-in")
                        ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100)
                )
                if (transaction.service_fee > 0) {
                    Text(
                        "Fee: ${currencyFormat.format(transaction.service_fee)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ComposeColor.Gray
                    )
                }
            }

            if (isPrinted && printedDate.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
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
        }
    }
}