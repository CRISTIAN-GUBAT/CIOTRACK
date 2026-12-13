@file:Suppress("TooManyFunctions", "LargeClass", "LongFile", "ComplexMethod", "LongMethod")
package com.ciotrack.ui.report

import android.Manifest
import android.app.DatePickerDialog
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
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
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.text.style.TextAlign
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
import java.io.IOException
import java.text.NumberFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

data class ReportState(
    val transactions: List<TransactionResponse>, val isLoading: Boolean, val isExportingPDF: Boolean,
    val selectedWallet: String?, val selectedType: String?, val startDate: Date?, val endDate: Date?,
    val storeName: String, val currentDate: String,
    val showPrinterDialog: Boolean, val isPrinting: Boolean, val pairedDevices: List<BluetoothDevice>
) { val hasActiveFilters: Boolean get() = startDate != null || endDate != null || selectedWallet != null || selectedType != null }

data class ReportCallbacks(
    val onWalletSelected: (String) -> Unit, val onTypeSelected: (String) -> Unit,
    val onStartDateChange: (Date?) -> Unit, val onEndDateChange: (Date?) -> Unit,
    val onExportPDF: () -> Unit, val onBackClick: () -> Unit,
    val onDismissPrinterDialog: () -> Unit, val onPrintSelected: (String) -> Unit,
    val onRefreshDevices: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String, val getDeviceAddress: (BluetoothDevice) -> String
)

data class ReportOptions(val walletTypes: List<String>, val transactionTypes: List<String>)

// ✅ BUNDLED: ReportPrinterDialog 7 params → 2
private data class PrinterDialogConfig(val isPrinting: Boolean, val pairedDevices: List<BluetoothDevice>)
private data class PrinterDialogCallbacks(
    val onRefreshDevices: () -> Unit, val onPrintSelected: (String) -> Unit,
    val onDismiss: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String,
    val getDeviceAddress: (BluetoothDevice) -> String
)

// ✅ BUNDLED: drawHeader 7 params → 2
private data class HeaderDrawData(
    val canvas: android.graphics.Canvas, val logo: Bitmap?,
    val storeName: String, val startDate: Date?, val endDate: Date?, val count: Int
)
private data class HeaderDrawPaints(val paints: PdfPaints)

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
    private var pairedDevices by mutableStateOf<List<BluetoothDevice>>(emptyList())
    private var storeName by mutableStateOf("My Store")
    private var currentDate by mutableStateOf("")
    private var startDate by mutableStateOf<Date?>(null)
    private var endDate by mutableStateOf<Date?>(null)
    private val walletTypes = listOf("All", "GCash", "Maya", "GrabPay", "ShopeePay", "Coins.ph")
    private val transactionTypes = listOf("All", "Cash In", "Cash Out")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        receiptPrinter = ReceiptPrinter(this)
        savedInstanceState?.let { s ->
            selectedWallet = s.getString("selected_wallet", "")?.takeIf { it.isNotEmpty() }
            selectedType = s.getString("selected_type", "")?.takeIf { it.isNotEmpty() }
            s.getLong("start_date", -1L).takeIf { it > 0 }?.let { startDate = Date(it) }
            s.getLong("end_date", -1L).takeIf { it > 0 }?.let { endDate = Date(it) }
            showPrinterDialog = s.getBoolean("show_printer_dialog", false)
        }
        loadInitialData()
        setContent {
            CIOTRACKTheme {
                ReportScreen(
                    state = ReportState(
                        transactions = filteredTransactions, isLoading = isLoading, isExportingPDF = isExportingPDF,
                        selectedWallet = selectedWallet, selectedType = selectedType, startDate = startDate, endDate = endDate,
                        storeName = storeName, currentDate = currentDate, showPrinterDialog = showPrinterDialog,
                        isPrinting = isPrinting, pairedDevices = pairedDevices
                    ),
                    callbacks = buildCallbacks(),
                    options = ReportOptions(walletTypes, transactionTypes)
                )
            }
        }
    }

    private fun loadInitialData() {
        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = when {
                user?.storeName?.isNotEmpty() == true -> user.storeName
                user?.fullName?.isNotEmpty() == true -> user.fullName
                else -> "My Store"
            }
            currentDate = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
            loadReport()
        }
    }

    private fun buildCallbacks() = ReportCallbacks(
        onWalletSelected = { selectedWallet = if (it == "All") null else it; applyFilters() },
        onTypeSelected = { selectedType = if (it == "All") null else it; applyFilters() },
        onStartDateChange = { startDate = it; applyFilters() },
        onEndDateChange = { endDate = it; applyFilters() },
        onExportPDF = { checkStoragePermissionAndExport() },
        onBackClick = { finish() },
        onDismissPrinterDialog = { showPrinterDialog = false; receiptPrinter.disconnect() },
        onPrintSelected = { addr -> lifecycleScope.launch { printReceipt(addr) } },
        onRefreshDevices = { pairedDevices = safeBluetoothCall { receiptPrinter.getPairedDevices() } ?: emptyList() },
        getDeviceName = { d -> safeBluetoothCall { d.name } ?: "Unknown Device" },
        getDeviceAddress = { d -> safeBluetoothCall { d.address } ?: "N/A" }
    )

    private fun parseSavedDate(t: TransactionResponse): Date? {
        val ds = t.created_at ?: return null
        if (ds.isEmpty() || ds.startsWith("No date")) return null
        val utc = TimeZone.getTimeZone("UTC")
        val fmts = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss"
        ).map { SimpleDateFormat(it, Locale.US).apply { if (!it.contains("XXX")) timeZone = utc } }
        for (f in fmts) try { f.isLenient = false; f.parse(ds)?.let { return it } } catch (_: ParseException) {}
        return null
    }

    private fun applyFilters() {
        val s = startDate; val e = endDate
        filteredTransactions = transactions.filter { t ->
            val w = selectedWallet == null || t.wallet_type == selectedWallet
            val ty = selectedType == null || t.transaction_type == when (selectedType) {
                "Cash In" -> "cash-in"; "Cash Out" -> "cash-out"; else -> null
            }
            val d = parseSavedDate(t)
            val dt = when {
                s == null && e == null -> true; d == null -> false
                s != null && e != null -> d.time in s.time..e.time
                s != null -> d.time >= s.time; e != null -> d.time <= e.time; else -> true
            }
            w && ty && dt
        }
    }

    private fun <T> safeBluetoothCall(block: () -> T): T? = try {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        else ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        if (!ok) null else block()
    } catch (_: SecurityException) { null }

    private val storagePermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) lifecycleScope.launch { exportToPDF() }
        else Toast.makeText(this, "Storage permission required to save PDF", Toast.LENGTH_SHORT).show()
    }

    private fun checkStoragePermissionAndExport() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) lifecycleScope.launch { exportToPDF() }
        else if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
            lifecycleScope.launch { exportToPDF() }
        else storagePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private suspend fun exportToPDF() {
        if (filteredTransactions.isEmpty()) { Toast.makeText(this, "No transactions to export.", Toast.LENGTH_SHORT).show(); return }
        isExportingPDF = true
        try {
            val pdfFile = ReportPdfGenerator.generate(this, filteredTransactions, storeName, startDate, endDate)
            if (pdfFile == null) { Toast.makeText(this, "Failed to generate PDF", Toast.LENGTH_SHORT).show(); return }
            Toast.makeText(this, "PDF generated: ${pdfFile.name}", Toast.LENGTH_LONG).show()
            try {
                val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", pdfFile)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Save or Share PDF Report"))
            } catch (e: IllegalArgumentException) { Log.e("ReportActivity", "Share error: ${e.message}", e) }
        } catch (e: IOException) { Toast.makeText(this, "Storage error: ${e.message}", Toast.LENGTH_SHORT).show() }
        catch (e: IllegalStateException) { Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
        finally { isExportingPDF = false }
    }

    private suspend fun printReceipt(deviceAddress: String) {
        isPrinting = true
        try {
            if (receiptPrinter.connectToDevice(deviceAddress).isFailure) {
                Toast.makeText(this, "Failed to connect", Toast.LENGTH_SHORT).show(); return
            }
            if (receiptPrinter.printReceipt(filteredTransactions.firstOrNull() ?: return, storeName).isSuccess)
                Toast.makeText(this, "Receipt printed!", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, "Print failed", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) { Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show() }
        finally { receiptPrinter.disconnect(); isPrinting = false; showPrinterDialog = false }
    }

    private suspend fun loadReport() {
        isLoading = true
        val result = repository.getTransactions(walletType = selectedWallet)
        if (result.isSuccess) { transactions = result.getOrNull() ?: emptyList(); applyFilters() }
        else Toast.makeText(this, "Failed to load: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
        isLoading = false
    }
}

// ============================================================
// PDF GENERATOR
// ============================================================
private data class PdfTotals(val cashIn: Double, val cashOut: Double, val fees: Double, val count: Int, val total: Double)

private object ReportPdfGenerator {
    private const val PW = 595f; private const val PH = 842f
    private const val XS = 40f; private const val XE = PW - 40f
    private const val CX = PW / 2

    fun generate(context: android.content.Context, transactions: List<TransactionResponse>, storeName: String, startDate: Date?, endDate: Date?): File? =
        try { buildPdf(context, transactions, storeName, startDate, endDate) }
        catch (e: IOException) { Log.e("ReportPdfGenerator", "IO: ${e.message}", e); null }
        catch (e: IllegalStateException) { Log.e("ReportPdfGenerator", "State: ${e.message}", e); null }
        catch (e: IllegalArgumentException) { Log.e("ReportPdfGenerator", "Arg: ${e.message}", e); null }

    private fun buildPdf(context: android.content.Context, txs: List<TransactionResponse>, storeName: String, startDate: Date?, endDate: Date?): File? {
        val doc = PdfDocument()
        val logo = try {
            BitmapFactory.decodeResource(context.resources, R.drawable.lightlogo)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.logo)
        } catch (_: Resources.NotFoundException) { null }
        val p = PdfPaints()
        val cashIn = txs.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
        val cashOut = txs.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
        val totals = PdfTotals(cashIn, cashOut, txs.sumOf { it.service_fee }, txs.size, cashIn + cashOut)
        var pageIdx = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
        var canvas = page.canvas
        // ✅ FIX: drawHeader now takes 2 params (data + paints)
        var y = drawHeader(
            HeaderDrawData(canvas, logo, storeName, startDate, endDate, totals.count),
            HeaderDrawPaints(p)
        )
        y = drawTableHeader(canvas, y, p, false)
        var rowIdx = 0
        for (t in txs) {
            if (y > PH - 150) {
                doc.finishPage(page); pageIdx++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
                canvas = page.canvas; y = drawTableHeader(canvas, 40f, p, true); rowIdx = 0
            }
            drawRow(canvas, y, rowIdx, t, p); y += 22f; rowIdx++
        }
        y += 30f
        if (y > PH - 180) {
            doc.finishPage(page); pageIdx++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
            canvas = page.canvas; y = 60f
        }
        y = drawTotals(canvas, y, totals, p)
        y = drawSignature(canvas, y, p)
        drawFooter(canvas, pageIdx, p)
        doc.finishPage(page); doc.close()
        return savePdf(context, doc)
    }

    // ✅ FIX: 2 params (HeaderDrawData + HeaderDrawPaints) instead of 7
    private fun drawHeader(data: HeaderDrawData, paints: HeaderDrawPaints): Float {
        val c = data.canvas
        val p = paints.paints
        var y = 40f
        c.drawRect(XS, y - 15f, XE, y - 8f, p.accentBar)
        c.drawRect(XS, y - 8f, XE, y + 145f, p.headerBg)
        c.drawRect(XS, y - 8f, XE, y + 145f, p.headerBorder)
        var top = y + 28f
        data.logo?.let { bmp ->
            val a = bmp.width.toFloat() / bmp.height.toFloat()
            var w = 140f; var h = w / a
            if (h > 50f) { h = 50f; w = h * a }
            c.drawBitmap(bmp, null, android.graphics.RectF(CX - w / 2, y + 8f, CX + w / 2, y + 8f + h), null)
            top = y + 8f + h + 22f
        }
        c.drawText(data.storeName, CX, top, p.storeName)
        c.drawLine(XS + 40f, top + 17f, XE - 40f, top + 17f, p.divider)
        c.drawText("TRANSACTION REPORT", CX, top + 42f, p.reportTitle)
        val df = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        val tf = SimpleDateFormat("hh:mm a", Locale.getDefault())
        val dateStr = when {
            data.startDate != null && data.endDate != null -> "${df.format(data.startDate)}  -  ${df.format(data.endDate)}"
            data.startDate != null -> "From ${df.format(data.startDate)}"
            data.endDate != null -> "Until ${df.format(data.endDate)}"
            else -> "${df.format(Date())}  |  ${tf.format(Date())}"
        }
        c.drawText(dateStr, CX, top + 62f, p.subtitle)
        y = top + 92f
        c.drawText("TRANSACTION LIST (${data.count})", XS, y, p.sectionTitle)
        y += 15f; c.drawLine(XS, y, XE, y, p.divider); y += 15f
        return y
    }

    private fun drawTableHeader(c: android.graphics.Canvas, y: Float, p: PdfPaints, continued: Boolean): Float {
        var top = y
        if (continued) {
            c.drawText("TRANSACTION LIST (continued)", XS, top, p.continuedTitle)
            top += 15f; c.drawLine(XS, top, XE, top, p.divider); top += 12f
        }
        c.drawRect(XS, top, XE, top + 28f, p.tableHeaderBg)
        val ty = top + 19f
        c.drawText("#", XS + 5f, ty, p.headerText)
        c.drawText("Reference", XS + 45f, ty, p.headerText)
        c.drawText("Customer", XS + 155f, ty, p.headerText)
        c.drawText("Amount", XS + 280f, ty, p.headerText)
        c.drawText("Fee", XS + 390f, ty, p.headerText)
        c.drawText("Status", XS + 470f, ty, p.headerText)
        return top + 28f
    }

    private fun drawRow(c: android.graphics.Canvas, y: Float, idx: Int, t: TransactionResponse, p: PdfPaints) {
        c.drawRect(XS, y, XS + 515f, y + 22f, if (idx % 2 == 0) p.rowAlt else p.rowNormal)
        p.body.textSize = 9f; p.bodyBold.textSize = 9f
        c.drawText("${idx + 1}", XS + 5f, y + 15f, p.body)
        c.drawText(t.reference_number.take(14), XS + 45f, y + 15f, p.bodyBold)
        c.drawText(t.customer_name?.take(15) ?: "Unknown", XS + 155f, y + 15f, p.body)
        val cf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        p.amount.color = if (t.transaction_type == "cash-in") Color.rgb(40, 167, 69) else Color.rgb(230, 81, 0)
        p.amount.textSize = 9f
        c.drawText(cf.format(t.amount), XS + 280f, y + 15f, p.amount)
        c.drawText(if (t.service_fee > 0) cf.format(t.service_fee) else "—", XS + 390f, y + 15f, p.body)
        p.status.color = when (t.status.lowercase()) {
            "completed" -> Color.rgb(40, 167, 69); "pending" -> Color.rgb(255, 193, 7)
            "failed" -> Color.rgb(220, 53, 69); else -> Color.GRAY
        }
        p.status.textSize = 9f
        c.drawText(if (t.transaction_type == "cash-in") "Cash In" else "Cash Out", XS + 470f, y + 15f, p.status)
        c.drawRect(XS, y, XS + 515f, y + 22f, p.border)
    }

    private fun drawTotals(c: android.graphics.Canvas, startY: Float, totals: PdfTotals, p: PdfPaints): Float {
        var y = startY
        c.drawLine(XS, y, XE, y, p.totalsLine); y += 25f
        c.drawText("TOTALS:", XS, y, p.totalsTitle); y += 30f
        val cf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        c.drawText("Total Amount:  ${cf.format(totals.total)}", XS, y, p.totalsText); y += 25f
        c.drawText("Total Fees:    ${cf.format(totals.fees)}", XS, y, p.totalsText); y += 25f
        c.drawText("Total Transactions:  ${totals.count}", XS, y, p.totalsText); y += 60f
        return y
    }

    private fun drawSignature(c: android.graphics.Canvas, startY: Float, p: PdfPaints): Float {
        var y = startY
        val lx = XS + 20f; val rx = lx + 180f
        c.drawLine(lx, y, rx, y, p.signatureLine)
        c.drawText("Signature", (lx + rx) / 2, y + 18f, p.signatureLabel)
        y += 50f; return y
    }

    private fun drawFooter(c: android.graphics.Canvas, page: Int, p: PdfPaints) {
        c.drawText("Generated by CIOTRACK v1.0.0", XS, PH - 30f, p.footer)
        p.footer.textAlign = android.graphics.Paint.Align.RIGHT
        c.drawText("Page $page", XE, PH - 30f, p.footer)
        p.footer.textAlign = android.graphics.Paint.Align.LEFT
    }

    private fun savePdf(context: android.content.Context, doc: PdfDocument): File? {
        val fn = "Transaction_Report_${System.currentTimeMillis()}.pdf"
        val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.cacheDir
        else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS) ?: context.cacheDir
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fn)
        return try { FileOutputStream(file).use { doc.writeTo(it) }; file }
        catch (e: IOException) { Log.e("ReportPdfGenerator", "Save failed: ${e.message}", e); null }
    }
}

private class PdfPaints {
    fun pt(c: Int, s: Float, b: Boolean = false) = android.graphics.Paint().apply { color = c; textSize = s; isFakeBoldText = b }
    fun fl(c: Int) = android.graphics.Paint().apply { color = c; style = android.graphics.Paint.Style.FILL }
    fun st(c: Int, w: Float) = android.graphics.Paint().apply { color = c; strokeWidth = w; style = android.graphics.Paint.Style.STROKE }
    val storeName = pt(Color.rgb(26, 35, 126), 20f, true).apply { textAlign = android.graphics.Paint.Align.CENTER }
    val subtitle = pt(Color.rgb(80, 80, 80), 11f).apply { textAlign = android.graphics.Paint.Align.CENTER }
    val headerText = pt(Color.WHITE, 10f, true)
    val body = pt(Color.BLACK, 10f)
    val bodyBold = pt(Color.BLACK, 10f, true)
    val reportTitle = pt(Color.rgb(26, 115, 232), 16f, true).apply { textAlign = android.graphics.Paint.Align.CENTER }
    val sectionTitle = pt(Color.rgb(26, 115, 232), 14f, true)
    val continuedTitle = pt(Color.rgb(26, 115, 232), 13f, true)
    val totalsTitle = pt(Color.rgb(26, 115, 232), 14f, true)
    val totalsText = pt(Color.BLACK, 12f, true)
    val signatureLabel = pt(Color.BLACK, 11f).apply { textAlign = android.graphics.Paint.Align.CENTER }
    val footer = pt(Color.GRAY, 8f)
    val amount = pt(Color.BLACK, 9f, true)
    val status = pt(Color.BLACK, 9f, true)
    val headerBg = fl(Color.WHITE)
    val headerBorder = st(Color.rgb(26, 115, 232), 1.5f)
    val accentBar = fl(Color.rgb(26, 115, 232))
    val tableHeaderBg = fl(Color.rgb(26, 115, 232))
    val divider = pt(Color.rgb(200, 200, 200), 1f).apply { alpha = 120 }
    val rowAlt = fl(Color.rgb(248, 249, 250))
    val rowNormal = fl(Color.WHITE)
    val border = st(Color.rgb(200, 200, 200), 0.5f)
    val totalsLine = pt(Color.rgb(26, 115, 232), 2f)
    val signatureLine = pt(Color.BLACK, 1.5f)
}

// ============================================================
// UI COMPOSABLES
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(state: ReportState, callbacks: ReportCallbacks, options: ReportOptions) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Sales Report", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    OutlinedButton(onClick = callbacks.onBackClick, shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, ComposeColor.White),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ComposeColor.White),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.padding(start = 8.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp)); Text("Back", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ComposeColor(0xFF1A73E8), titleContentColor = ComposeColor.White,
                    navigationIconContentColor = ComposeColor.White))
        }
    ) { pv ->
        LazyColumn(Modifier.fillMaxSize().padding(pv).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { ReportHeaderCard(state.storeName, state.currentDate) }
            item { ReportFilterCard(state, options, callbacks) }
            item { Text("Summary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            item { ReportSummarySection(state.transactions) }
            ReportTransactionList(state)
        }
    }
    if (state.showPrinterDialog) {
        // ✅ FIX: ReportPrinterDialog now takes 2 params (config + callbacks)
        ReportPrinterDialog(
            config = PrinterDialogConfig(state.isPrinting, state.pairedDevices),
            callbacks = PrinterDialogCallbacks(
                onRefreshDevices = callbacks.onRefreshDevices,
                onPrintSelected = callbacks.onPrintSelected,
                onDismiss = callbacks.onDismissPrinterDialog,
                getDeviceName = callbacks.getDeviceName,
                getDeviceAddress = callbacks.getDeviceAddress
            )
        )
    }
}

@Composable
private fun ReportSummarySection(transactions: List<TransactionResponse>) {
    val cf = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val cashIn = transactions.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
    val cashOut = transactions.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
    val fees = transactions.sumOf { it.service_fee }
    val total = transactions.size
    val inCount = transactions.count { it.transaction_type == "cash-in" }
    val outCount = transactions.count { it.transaction_type == "cash-out" }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f))) {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(cf.format(cashIn + cashOut), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = ComposeColor(0xFF1A73E8))
                Text("Total Amount", fontSize = 14.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
            }
        }
        listOf(
            Triple("Cash In", cf.format(cashIn), ComposeColor(0xFF28A745)) to Triple("Cash Out", cf.format(cashOut), ComposeColor(0xFFE65100)),
            Triple("Service Fees", cf.format(fees), ComposeColor(0xFFFF8F00)) to Triple("Transactions", total.toString(), ComposeColor(0xFF6C757D)),
            Triple("Cash In Count", inCount.toString(), ComposeColor(0xFF28A745)) to Triple("Cash Out Count", outCount.toString(), ComposeColor(0xFFE65100))
        ).forEach { (l, r) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(l, r).forEach { (label, value, color) ->
                    Card(Modifier.weight(1f), shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f))) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
                            Text(label, fontSize = 12.sp, color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.ReportTransactionList(state: ReportState) {
    if (state.isLoading) return
    if (state.transactions.isEmpty()) {
        item {
            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Receipt, "No transactions", modifier = Modifier.size(48.dp), tint = ComposeColor.Gray)
                    Text("No transactions found", color = ComposeColor.Gray, fontWeight = FontWeight.Medium)
                    if (state.hasActiveFilters) Text("Try adjusting your filters", color = ComposeColor.Gray, fontSize = 12.sp)
                }
            }
        }
    } else {
        item { Text("Transactions (${state.transactions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(state.transactions) { t -> ReportTransactionItem(t, remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }) }
    }
}

@Composable
private fun ReportHeaderCard(storeName: String, currentDate: String) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(6.dp).background(ComposeColor(0xFF1A73E8), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)))
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AdaptiveLogo(modifier = Modifier.height(40.dp).widthIn(max = 200.dp), contentDescription = "CIOTRACK")
                Spacer(Modifier.height(10.dp))
                Text(storeName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(currentDate, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Transaction Report", style = MaterialTheme.typography.bodySmall, color = ComposeColor(0xFF1A73E8), fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun ReportFilterCard(state: ReportState, options: ReportOptions, callbacks: ReportCallbacks) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            FilterChipRow("Filter by Wallet", options.walletTypes, state.selectedWallet, callbacks.onWalletSelected)
            Spacer(Modifier.height(12.dp))
            FilterChipRow("Filter by Type", options.transactionTypes, state.selectedType, callbacks.onTypeSelected)
            Spacer(Modifier.height(12.dp))
            DateRangeSection(state, callbacks)
            Spacer(Modifier.height(8.dp))
            QuickDateRangeButtons(callbacks.onStartDateChange, callbacks.onEndDateChange)
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(8.dp), color = ComposeColor(0xFF1A73E8).copy(alpha = 0.1f), modifier = Modifier.fillMaxWidth()) {
                Text("${state.transactions.size} transaction${if (state.transactions.size != 1) "s" else ""} will be included in PDF",
                    style = MaterialTheme.typography.bodySmall, color = ComposeColor(0xFF1A73E8), fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            ExportPdfButton(state.isExportingPDF, state.transactions.isNotEmpty(), callbacks.onExportPDF)
        }
    }
}

@Composable
private fun DateRangeSection(state: ReportState, callbacks: ReportCallbacks) {
    val context = LocalContext.current
    val df = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }
    Text("Date Range", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ComposeColor.Gray)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        DateButton("Start Date", state.startDate, df, {
            val cal = Calendar.getInstance(); state.startDate?.let { cal.time = it }
            val d = DatePickerDialog(context, { _, y, m, day ->
                Calendar.getInstance().apply { set(y, m, day, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
                    .let { callbacks.onStartDateChange(it.time) }
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            state.endDate?.let { d.datePicker.maxDate = it.time }; d.show()
        }, { callbacks.onStartDateChange(null) })
        DateButton("End Date", state.endDate, df, {
            val cal = Calendar.getInstance(); state.endDate?.let { cal.time = it }
            val d = DatePickerDialog(context, { _, y, m, day ->
                Calendar.getInstance().apply { set(y, m, day, 23, 59, 59); set(Calendar.MILLISECOND, 999) }
                    .let { callbacks.onEndDateChange(it.time) }
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            state.startDate?.let { d.datePicker.minDate = it.time }; d.show()
        }, { callbacks.onEndDateChange(null) })
    }
}

@Composable
private fun FilterChipRow(label: String, options: List<String>, sel: String?, onSel: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = ComposeColor.Gray)
    Spacer(Modifier.height(8.dp))
    LazyRow(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { o ->
            val isSel = if (sel == null) o == "All" else sel == o
            FilterChip(selected = isSel, onClick = { onSel(o) }, label = { Text(o) })
        }
    }
}

@Composable
private fun RowScope.DateButton(label: String, date: Date?, df: SimpleDateFormat, onClick: () -> Unit, onClear: () -> Unit) {
    OutlinedCard(Modifier.weight(1f).clickable { onClick() }, shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = if (date != null) ComposeColor(0xFFE3F2FD) else ComposeColor.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.DateRange, null, tint = ComposeColor(0xFF1A73E8), modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = ComposeColor.Gray)
                Text(if (date != null) df.format(date) else "Select date",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (date != null) FontWeight.Medium else FontWeight.Normal,
                    color = if (date != null) ComposeColor(0xFF1A237E) else ComposeColor.Gray, maxLines = 1)
            }
            if (date != null) Icon(Icons.Default.Close, "Clear", tint = ComposeColor.Gray,
                modifier = Modifier.size(16.dp).clickable { onClear() })
        }
    }
}

@Composable
private fun QuickDateRangeButtons(onStart: (Date?) -> Unit, onEnd: (Date?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Today", "This Week", "This Month").forEach { label ->
            OutlinedButton(onClick = { applyQuickRange(label, onStart, onEnd) },
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun applyQuickRange(label: String, onStart: (Date?) -> Unit, onEnd: (Date?) -> Unit) {
    val cal = Calendar.getInstance()
    when (label) {
        "Today" -> {
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            onStart(cal.time)
            cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
            onEnd(cal.time)
        }
        "This Week" -> {
            val e = (Calendar.getInstance().clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
            }
            cal.firstDayOfWeek = Calendar.MONDAY; cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            if (cal.after(e)) cal.add(Calendar.DAY_OF_MONTH, -7)
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            onStart(cal.time); onEnd(e.time)
        }
        "This Month" -> {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            onStart(cal.time)
            cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
            onEnd(cal.time)
        }
    }
}

@Composable
private fun ExportPdfButton(isExportingPDF: Boolean, enabled: Boolean, onExportPDF: () -> Unit) {
    Button(onClick = onExportPDF, enabled = !isExportingPDF && enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = ComposeColor(0xFFDC3545), contentColor = ComposeColor.White,
            disabledContainerColor = ComposeColor(0xFF6C757D), disabledContentColor = ComposeColor.White.copy(alpha = 0.5f))) {
        if (isExportingPDF) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), color = ComposeColor.White, strokeWidth = 2.dp)
                Text("Generating PDF...", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        } else {
            Icon(Icons.Default.PictureAsPdf, "Export PDF", modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Export PDF Report", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ✅ FIX: 2 params (config + callbacks) instead of 7
@Composable
private fun ReportPrinterDialog(config: PrinterDialogConfig, callbacks: PrinterDialogCallbacks) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        title = { Column { Text("Select Printer"); if (config.isPrinting) Text("Printing...", style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray) } },
        text = {
            when {
                config.isPrinting -> Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(); Spacer(Modifier.height(8.dp))
                        Text("Printing receipt...", color = ComposeColor.Gray)
                    }
                }
                config.pairedDevices.isEmpty() -> Column {
                    Text("No paired Bluetooth devices found.", color = ComposeColor.Red)
                    Spacer(Modifier.height(8.dp))
                    Text("Please pair a thermal printer in your device settings.", style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = callbacks.onRefreshDevices, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
                }
                else -> Column {
                    Text("Select a Bluetooth printer:", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    config.pairedDevices.forEach { d ->
                        TextButton(onClick = { callbacks.onPrintSelected(callbacks.getDeviceAddress(d)) }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(callbacks.getDeviceName(d))
                                Text(callbacks.getDeviceAddress(d), style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = callbacks.onDismiss) { Text("Cancel") } },
        dismissButton = null
    )
}

@Composable
fun ReportTransactionItem(transaction: TransactionResponse, currencyFormat: NumberFormat) {
    val isPrinted = !transaction.printed_at.isNullOrEmpty()
    val displayDate = remember(transaction.date_time) { formatDateTime(transaction.date_time) }
    val printedDate = remember(transaction.printed_at, isPrinted) { if (isPrinted) formatDateTime(transaction.printed_at ?: "") else "" }
    val isCashIn = transaction.transaction_type == "cash-in"
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(transaction.reference_number, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(4.dp), color = if (isCashIn) ComposeColor(0xFFE8F5E9) else ComposeColor(0xFFFFF3E0)) {
                        Text(if (isCashIn) "Cash In" else "Cash Out",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(transaction.customer_name ?: "Unknown", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(transaction.wallet_type, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
                Text(displayDate, style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(currencyFormat.format(transaction.amount), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isCashIn) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFE65100))
                if (transaction.service_fee > 0)
                    Text("Fee: ${currencyFormat.format(transaction.service_fee)}", style = MaterialTheme.typography.bodySmall, color = ComposeColor.Gray)
            }
            if (isPrinted && printedDate.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text("Printed: $printedDate", style = MaterialTheme.typography.bodySmall,
                        color = ComposeColor(0xFF28A745), fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}