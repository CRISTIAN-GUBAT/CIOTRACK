package com.ciotrack.ui.details

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.theme.CIOTRACKTheme
import com.ciotrack.utils.ReceiptPrinter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// BUNDLED PARAMETER TYPES
// ============================================================

data class TransactionDetailState(
    val referenceNumber: String,
    val customerName: String,
    val customerPhone: String,
    val amount: Double,
    val serviceFee: Double,
    val transactionType: String,
    val dateTime: String,
    val savedDateTime: String,
    val walletType: String,
    val accountNumber: String,
    val status: String,
    val storeName: String,
    val discountPercent: Double,
    val originalFee: Double,
    val isPrinting: Boolean,
    val hasSignature: Boolean,
    val signatureBitmap: Bitmap?,
    val signatureLocked: Boolean,
    val hasIdPicture: Boolean,
    val idPictureBitmap: Bitmap?,
    val idPictureLocked: Boolean,
    val hideCustomerPhone: Boolean
)

data class TransactionDetailCallbacks(
    val onBackClick: () -> Unit,
    val onPrintClick: () -> Unit,
    val onSignatureClick: () -> Unit,
    val onIdPictureClick: () -> Unit
)

data class PrintPreviewConfig(
    val referenceNumber: String,
    val customerName: String,
    val customerPhone: String,
    val amount: Double,
    val serviceFee: Double,
    val transactionType: String,
    val dateTime: String,
    val walletType: String,
    val accountNumber: String,
    val status: String,
    val storeName: String,
    val discountPercent: Double,
    val originalFee: Double,
    val hasSignature: Boolean,
    val signatureBitmap: Bitmap?,
    val hideCustomerPhone: Boolean
)

data class PrintPreviewCallbacks(
    val onPrint: () -> Unit,
    val onCancel: () -> Unit
)

data class PrinterSelectionConfig(
    val pairedDevices: List<BluetoothDevice>,
    val isPrinting: Boolean
)

data class PrinterSelectionCallbacks(
    val onDeviceSelected: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onDismiss: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String,
    val getDeviceAddress: (BluetoothDevice) -> String
)

// ✅ NEW: bundled config for receipt rendering — fixes 14/10/6 param warnings
private data class ReceiptRenderContext(
    val config: PrintPreviewConfig,
    val currencyFormat: NumberFormat,
    val lineWidth: Int,
    val isCashIn: Boolean,
    val total: Double,
    val hasDiscount: Boolean,
    val printedDate: String,
    val transactionDate: String,
    val hasValidTransactionDate: Boolean,
    val shouldShowPhone: Boolean,
    val cleanPhone: String,
    val shortStoreName: String,
    val previewMutedColor: Color,
    val previewTextColor: Color
)

// ✅ NEW: bundled config for summary card — fixes 6-param warning
private data class SummaryCardContext(
    val state: TransactionDetailState,
    val currencyFormat: NumberFormat,
    val isCashIn: Boolean,
    val statusColor: Color,
    val hasValidDate: Boolean,
    val formattedDate: String
)

// ============================================================
// ACTIVITY
// ============================================================

class TransactionDetailActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private lateinit var receiptPrinter: ReceiptPrinter

    private var transactionId by mutableStateOf("")
    private var referenceNumber by mutableStateOf("")
    private var customerName by mutableStateOf("")
    private var customerPhone by mutableStateOf("")
    private var amount by mutableStateOf(0.0)
    private var serviceFee by mutableStateOf(0.0)
    private var transactionType by mutableStateOf("")
    private var dateTime by mutableStateOf("")
    private var savedDateTime by mutableStateOf("")
    private var walletType by mutableStateOf("")
    private var accountNumber by mutableStateOf("")
    private var status by mutableStateOf("")
    private var storeName by mutableStateOf("MyStore")
    private var discountPercent by mutableStateOf(0.0)
    private var originalFee by mutableStateOf(0.0)

    private var isPrinting by mutableStateOf(false)
    private var showPrinterDialog by mutableStateOf(false)
    private var showPrintPreview by mutableStateOf(false)
    private var pairedDevices by mutableStateOf<List<BluetoothDevice>>(emptyList())

    private var signatureBitmap by mutableStateOf<Bitmap?>(null)
    private var hasSignature by mutableStateOf(false)
    private var showSignatureDialog by mutableStateOf(false)
    private var signatureLocked by mutableStateOf(false)

    private var idPictureBitmap by mutableStateOf<Bitmap?>(null)
    private var hasIdPicture by mutableStateOf(false)
    private var idPictureLocked by mutableStateOf(false)
    private var pendingIdBitmap by mutableStateOf<Bitmap?>(null)
    private var showIdPreviewDialog by mutableStateOf(false)

    private var pendingPrintAction by mutableStateOf(false)

    private val hideCustomerPhone: Boolean
        get() = walletType == "GCash" && transactionType == "cash-out"

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { handleBluetoothEnableResult() }

    private val requestCameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) openCustomIdCamera()
        else Toast.makeText(this, "Camera permission required to capture ID", Toast.LENGTH_SHORT).show()
    }

    private val idCameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> handleIdCameraResult(result.resultCode, result.data) }

    private val requestBluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.all { it }) checkBluetoothAndProceed()
        else Toast.makeText(this, "Bluetooth permission required for printing", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)
        receiptPrinter = ReceiptPrinter(this)

        extractIntentExtras()
        loadSavedMedia()
        loadStoreNameAndShowContent()
    }

    private fun extractIntentExtras() {
        transactionId = intent.getStringExtra("transaction_id") ?: ""
        referenceNumber = intent.getStringExtra("reference_number") ?: ""
        customerName = intent.getStringExtra("customer_name") ?: ""
        customerPhone = intent.getStringExtra("customer_phone") ?: ""
        amount = intent.getDoubleExtra("amount", 0.0)
        serviceFee = intent.getDoubleExtra("service_fee", 0.0)
        transactionType = intent.getStringExtra("transaction_type") ?: ""
        dateTime = intent.getStringExtra("date_time") ?: ""
        savedDateTime = intent.getStringExtra("saved_date_time")
            ?: SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US).format(Date())
        walletType = intent.getStringExtra("wallet_type") ?: ""
        accountNumber = intent.getStringExtra("account_number") ?: ""
        status = intent.getStringExtra("status") ?: "completed"
        discountPercent = intent.getDoubleExtra("discount_percent", 0.0)
        originalFee = intent.getDoubleExtra("original_fee", 0.0)
    }

    private fun loadSavedMedia() {
        loadSavedSignature()
        loadSavedIdPicture()
        signatureLocked = hasSignature
        idPictureLocked = hasIdPicture
    }

    private fun loadStoreNameAndShowContent() {
        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = user?.storeName?.takeIf { it.isNotEmpty() }
                ?: user?.fullName?.takeIf { it.isNotEmpty() }
                        ?: "MyStore"
            setContent { CIOTRACKTheme { TransactionDetailRootContent() } }
        }
    }

    @Composable
    private fun TransactionDetailRootContent() {
        TransactionDetailScreen(
            state = buildScreenState(),
            callbacks = TransactionDetailCallbacks(
                onBackClick = { finish() },
                onPrintClick = { handlePrintClick() },
                onSignatureClick = { if (!signatureLocked) showSignatureDialog = true },
                onIdPictureClick = { onIdPictureClick() }
            )
        )
        TransactionDetailDialogs()
    }

    private fun buildScreenState() = TransactionDetailState(
        referenceNumber, customerName, customerPhone, amount, serviceFee,
        transactionType, dateTime, savedDateTime, walletType, accountNumber,
        status, storeName, discountPercent, originalFee, isPrinting,
        hasSignature, signatureBitmap, signatureLocked,
        hasIdPicture, idPictureBitmap, idPictureLocked, hideCustomerPhone
    )

    @Composable
    private fun TransactionDetailDialogs() {
        if (showIdPreviewDialog && pendingIdBitmap != null) {
            IdPicturePreviewDialog(
                bitmap = pendingIdBitmap!!,
                onUsePhoto = { confirmIdPicture() },
                onRetake = {
                    pendingIdBitmap = null
                    showIdPreviewDialog = false
                    openCustomIdCamera()
                }
            )
        }
        if (showPrintPreview) {
            PrintPreviewDialog(
                config = PrintPreviewConfig(
                    referenceNumber, customerName, customerPhone, amount, serviceFee,
                    transactionType, dateTime, walletType, accountNumber, status,
                    storeName, discountPercent, originalFee, hasSignature,
                    signatureBitmap, hideCustomerPhone
                ),
                callbacks = PrintPreviewCallbacks(
                    onPrint = {
                        showPrintPreview = false
                        lifecycleScope.launch { printDirectly() }
                    },
                    onCancel = { showPrintPreview = false }
                ),
                isPrinting = isPrinting
            )
        }
        if (showPrinterDialog) {
            PrinterSelectionDialog(
                config = PrinterSelectionConfig(pairedDevices, isPrinting),
                callbacks = PrinterSelectionCallbacks(
                    onDeviceSelected = { addr -> lifecycleScope.launch { printReceipt(addr) } },
                    onRefresh = { pairedDevices = getPairedDevicesSafe() },
                    onDismiss = {
                        showPrinterDialog = false
                        receiptPrinter.disconnect()
                    },
                    getDeviceName = ::getDeviceNameSafe,
                    getDeviceAddress = ::getDeviceAddressSafe
                )
            )
        }
        if (showSignatureDialog && !signatureLocked) {
            SignatureDialog(
                initialSignature = signatureBitmap,
                customerName = customerName,
                onSignatureConfirmed = { handleSignatureConfirmed(it) },
                onDismiss = { showSignatureDialog = false }
            )
        }
    }

    private fun handleSignatureConfirmed(bitmap: Bitmap?) {
        signatureBitmap = bitmap
        hasSignature = bitmap != null
        signatureLocked = bitmap != null
        showSignatureDialog = false
        if (bitmap != null) {
            saveSignature(bitmap)
            Toast.makeText(this, "Signature confirmed", Toast.LENGTH_SHORT).show()
        } else {
            deleteSavedSignature()
            Toast.makeText(this, "Signature cleared", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmIdPicture() {
        val bmp = pendingIdBitmap
        if (bmp != null) {
            idPictureBitmap = bmp
            hasIdPicture = true
            idPictureLocked = true
            saveIdPicture(bmp)
            Toast.makeText(this, "ID picture confirmed and saved", Toast.LENGTH_SHORT).show()
        }
        pendingIdBitmap = null
        showIdPreviewDialog = false
    }

    private fun handlePrintClick() {
        if (!hasSignature) {
            Toast.makeText(this, "Please capture the customer signature before printing.", Toast.LENGTH_LONG).show()
            return
        }
        checkBluetoothAndPermission()
    }

    private fun handleBluetoothEnableResult() {
        if (receiptPrinter.isBluetoothEnabled()) {
            Toast.makeText(this, "Bluetooth is now ON", Toast.LENGTH_SHORT).show()
            if (pendingPrintAction) {
                pendingPrintAction = false
                lifecycleScope.launch {
                    kotlinx.coroutines.delay(500)
                    checkBluetoothAndPermission()
                }
            }
        } else {
            pendingPrintAction = false
            Toast.makeText(this, "Bluetooth is needed to print. Please turn it ON.", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleIdCameraResult(resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        val path = data?.getStringExtra("id_picture_path")
        if (path.isNullOrEmpty()) return
        val bitmap = BitmapFactory.decodeFile(path)
        if (bitmap != null) {
            pendingIdBitmap = bitmap
            showIdPreviewDialog = true
            File(path).delete()
        } else {
            Toast.makeText(this, "Failed to load ID picture", Toast.LENGTH_SHORT).show()
        }
    }

    private fun hasBluetoothPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("TooGenericExceptionCaught")
    private fun promptEnableBluetooth(continuePrintAfter: Boolean = false) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) {
                Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_LONG).show()
                return
            }
            if (adapter.isEnabled) {
                if (continuePrintAfter) checkBluetoothAndPermission()
                return
            }
            pendingPrintAction = continuePrintAfter
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security: ${e.message}")
            Toast.makeText(this, "Cannot enable Bluetooth: permission denied", Toast.LENGTH_LONG).show()
            pendingPrintAction = false
        } catch (e: ActivityNotFoundException) {
            Log.e("TransactionDetail", "No handler: ${e.message}")
            Toast.makeText(this, "This device cannot open Bluetooth settings", Toast.LENGTH_LONG).show()
            pendingPrintAction = false
        } catch (e: Exception) {
            Log.e("TransactionDetail", "Error: ${e.message}")
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            pendingPrintAction = false
        }
    }

    private fun checkBluetoothAndProceed() {
        if (!receiptPrinter.isBluetoothSupported()) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_LONG).show()
            return
        }
        if (!receiptPrinter.isBluetoothEnabled()) {
            promptEnableBluetooth(continuePrintAfter = true)
            return
        }
        showPrintPreview = true
        pairedDevices = getPairedDevicesSafe()
    }

    private fun getPairedDevicesSafe(): List<BluetoothDevice> = try {
        if (!hasBluetoothPermission()) emptyList() else receiptPrinter.getPairedDevices()
    } catch (e: SecurityException) {
        Log.e("TransactionDetail", "Security: ${e.message}")
        emptyList()
    }

    private fun getDeviceNameSafe(device: BluetoothDevice): String = try {
        if (!hasBluetoothPermission()) "Unknown Device" else device.name ?: "Unknown Device"
    } catch (_: SecurityException) { "Unknown Device" }

    private fun getDeviceAddressSafe(device: BluetoothDevice): String = try {
        if (!hasBluetoothPermission()) "N/A" else device.address
    } catch (_: SecurityException) { "N/A" }

    private fun getSignatureFile() = File(filesDir, "signature_${transactionId}_${referenceNumber}.png")
    private fun getIdPictureFile() = File(filesDir, "id_picture_${transactionId}_${referenceNumber}.png")

    private fun saveSignature(bitmap: Bitmap) {
        try {
            FileOutputStream(getSignatureFile()).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) { Log.e("TransactionDetail", "Save sig: ${e.message}") }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Save sig perm: ${e.message}") }
    }

    private fun loadSavedSignature() {
        try {
            val file = getSignatureFile()
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath)?.let {
                signatureBitmap = it; hasSignature = true
            }
        } catch (e: SecurityException) { Log.e("TransactionDetail", "Load sig: ${e.message}") }
        catch (_: OutOfMemoryError) { Log.e("TransactionDetail", "OOM sig") }
    }

    private fun deleteSavedSignature() {
        try { getSignatureFile().takeIf { it.exists() }?.delete() }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Delete sig: ${e.message}") }
    }

    private fun saveIdPicture(bitmap: Bitmap) {
        try {
            FileOutputStream(getIdPictureFile()).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) { Log.e("TransactionDetail", "Save id: ${e.message}") }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Save id perm: ${e.message}") }
    }

    private fun loadSavedIdPicture() {
        try {
            val file = getIdPictureFile()
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath)?.let {
                idPictureBitmap = it; hasIdPicture = true
            }
        } catch (e: SecurityException) { Log.e("TransactionDetail", "Load id: ${e.message}") }
        catch (_: OutOfMemoryError) { Log.e("TransactionDetail", "OOM id") }
    }

    private fun openCustomIdCamera() {
        try { idCameraLauncher.launch(Intent(this, IdCameraActivity::class.java)) }
        catch (e: ActivityNotFoundException) { Log.e("TransactionDetail", "Camera: ${e.message}") }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Camera perm: ${e.message}") }
    }

    private fun onIdPictureClick() {
        if (idPictureLocked) {
            Toast.makeText(this, "ID picture is confirmed and cannot be changed", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCustomIdCamera()
        } else {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun checkBluetoothAndPermission() {
        if (!receiptPrinter.isBluetoothSupported()) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_LONG).show()
            return
        }
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.BLUETOOTH_ADMIN)
        }
        if (!permissions.all {
                ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
            }) {
            requestBluetoothPermissionLauncher.launch(permissions.toTypedArray())
            return
        }
        if (!receiptPrinter.isBluetoothEnabled()) {
            promptEnableBluetooth(continuePrintAfter = true)
            return
        }
        showPrintPreview = true
        pairedDevices = getPairedDevicesSafe()
    }

    private suspend fun printDirectly() {
        if (!receiptPrinter.isBluetoothEnabled()) {
            runOnUiThread { promptEnableBluetooth(continuePrintAfter = false) }
            return
        }
        isPrinting = true
        try {
            if (!receiptPrinter.hasSavedPrinter()) {
                openPrinterSelectionOrWarn()
                return
            }
            val savedAddress = receiptPrinter.getLastDeviceAddress()
            val result = connectAndPrintWithReason(savedAddress!!)
            if (!result.isSuccess) handleDirectPrintFailure(result)
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Direct print perm: ${e.message}")
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
        } finally {
            isPrinting = false
        }
    }

    private fun openPrinterSelectionOrWarn() {
        isPrinting = false
        pairedDevices = getPairedDevicesSafe()
        if (pairedDevices.isNotEmpty()) {
            showPrinterDialog = true
        } else {
            Toast.makeText(this, "No paired Bluetooth devices found. Please pair a printer first.", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleDirectPrintFailure(result: Result<Boolean>) {
        val exception = result.exceptionOrNull()
        val reason = (exception as? ReceiptPrinter.PrinterConnectionException)?.reason
        when (reason) {
            ReceiptPrinter.PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE ->
                Toast.makeText(this,
                    "Cannot connect to printer.\n\nPlease check:\n- Printer is turned ON\n- Printer is in range\n- Printer is not connected to another device",
                    Toast.LENGTH_LONG).show()
            ReceiptPrinter.PrinterErrorReason.DEVICE_NOT_PAIRED ->
                Toast.makeText(this, "Printer not found in paired devices.\n\nPlease pair the printer again.", Toast.LENGTH_LONG).show()
            ReceiptPrinter.PrinterErrorReason.BLUETOOTH_OFF ->
                runOnUiThread { promptEnableBluetooth(continuePrintAfter = false) }
            else -> Toast.makeText(this, "Print failed: ${exception?.message}", Toast.LENGTH_LONG).show()
        }
        isPrinting = false
        pairedDevices = getPairedDevicesSafe()
        if (pairedDevices.isNotEmpty()) showPrinterDialog = true
    }

    private suspend fun connectAndPrintWithReason(deviceAddress: String): Result<Boolean> {
        return try {
            val transaction = buildTransactionResponse()
            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) {
                isPrinting = false
                return connectResult.map { false }
            }
            val printResult = receiptPrinter.printReceipt(transaction, storeName, signatureBitmap.takeIf { hasSignature })
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            }
            printResult
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security: ${e.message}")
            Result.failure(e)
        } finally {
            receiptPrinter.disconnect()
            isPrinting = false
        }
    }

    private suspend fun printReceipt(deviceAddress: String) {
        isPrinting = true
        showPrinterDialog = false
        try {
            val transaction = buildTransactionResponse()
            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) {
                handleConnectFailure(connectResult.exceptionOrNull())
                return
            }
            val printResult = receiptPrinter.printReceipt(transaction, storeName, signatureBitmap.takeIf { hasSignature })
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            } else {
                Toast.makeText(this, "Print failed: ${printResult.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
        } catch (e: CancellationException) {
            throw e
        } finally {
            receiptPrinter.disconnect()
            isPrinting = false
        }
    }

    private fun handleConnectFailure(exception: Throwable?) {
        val reason = (exception as? ReceiptPrinter.PrinterConnectionException)?.reason
        val message = when (reason) {
            ReceiptPrinter.PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE ->
                "Cannot connect to printer.\n\nPlease check:\n- Printer is turned ON\n- Printer is in range\n- Printer is not busy"
            ReceiptPrinter.PrinterErrorReason.BLUETOOTH_OFF -> "Bluetooth is OFF. Please turn it ON."
            ReceiptPrinter.PrinterErrorReason.DEVICE_NOT_PAIRED -> "Printer not found. Please pair again."
            else -> "Failed to connect: ${exception?.message}"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        isPrinting = false
    }

    private fun buildTransactionResponse(): com.ciotrack.data.models.TransactionResponse {
        val currentDateTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())
        val safeDateTime = if (dateTime.isNullOrEmpty() || dateTime == "No date available" || dateTime.startsWith("No date")) ""
        else dateTime
        val phoneForPrint = if (hideCustomerPhone) "" else customerPhone
        return com.ciotrack.data.models.TransactionResponse(
            id = transactionId,
            account_id = accountNumber,
            reference_number = referenceNumber,
            customer_name = customerName,
            customer_phone = phoneForPrint,
            amount = amount,
            service_fee = serviceFee,
            transaction_type = transactionType,
            date_time = safeDateTime,
            is_delivered = false,
            wallet_type = walletType,
            receipt_image_url = null,
            printed_at = null,
            status = status,
            created_at = currentDateTime,
            discount_percent = discountPercent,
            original_fee = originalFee
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        try { receiptPrinter.disconnect() }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Disconnect: ${e.message}") }
    }
}

// ============================================================
// DATE FORMATTING HELPER
// ============================================================

fun formatDateTime(dateTime: String): String {
    if (dateTime.isEmpty()) return ""
    if (dateTime == "No date available" || dateTime.startsWith("No date")) return ""

    val displayDateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Manila")
    }

    var cleanedDateTime = dateTime.replace("TT", "T").trim()
        .replace("Z", "").replace("+00:00", "").replace("+00", "")
        .replace("+08:00", "").replace("+08", "")
        .replace(Regex("\\+\\d{2}:\\d{2}"), "")
        .replace(Regex("\\+\\d{2}"), "")
        .trim()

    val timePattern = Regex("T(\\d{1,2}):(\\d{2}):(\\d{2})")
    cleanedDateTime = timePattern.replace(cleanedDateTime) { m ->
        val hour = m.groupValues[1].padStart(2, '0')
        "T$hour:${m.groupValues[2]}:${m.groupValues[3]}"
    }

    if (cleanedDateTime.isEmpty() || cleanedDateTime.length < 10) return ""

    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val parsed = try { isoFormat.parse(cleanedDateTime) } catch (_: java.text.ParseException) { null }
    return parsed?.let { displayDateFormat.format(it) } ?: ""
}

// ============================================================
// ID PICTURE PREVIEW DIALOG
// ============================================================

@Composable
fun IdPicturePreviewDialog(
    bitmap: Bitmap,
    onUsePhoto: () -> Unit,
    onRetake: () -> Unit
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline

    AlertDialog(
        onDismissRequest = onRetake,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        title = { IdPreviewTitle(primaryColor, onSurfaceColor, onSurfaceVariant) },
        text = { IdPreviewBody(bitmap, primaryColor, onSurfaceVariant, outlineColor) },
        confirmButton = {
            Button(
                onClick = onUsePhoto,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = primaryColor, contentColor = onPrimaryColor),
                modifier = Modifier.width(130.dp).height(44.dp)
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Use Photo", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onRetake, modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = onSurfaceVariant)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Retake", color = onSurfaceVariant, fontSize = 13.sp)
            }
        }
    )
}

@Composable
private fun IdPreviewTitle(primaryColor: Color, onSurfaceColor: Color, onSurfaceVariant: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = primaryColor.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Badge, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
            }
        }
        Column {
            Text("Review ID Picture", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = onSurfaceColor)
            Text("Check if the ID is clear before confirming", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
        }
    }
}

@Composable
private fun IdPreviewBody(bitmap: Bitmap, primaryColor: Color, onSurfaceVariant: Color, outlineColor: Color) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.586f)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                .border(1.dp, outlineColor, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "ID preview",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.Info, null, tint = primaryColor, modifier = Modifier.size(16.dp))
            Text("Once confirmed, the ID picture cannot be changed.", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
        }
    }
}

// ============================================================
// SIGNATURE DIALOG
// ============================================================

@Composable
fun SignatureDialog(
    initialSignature: Bitmap? = null,
    customerName: String = "",
    onSignatureConfirmed: (Bitmap?) -> Unit,
    onDismiss: () -> Unit
) {
    var signatureBitmap by remember { mutableStateOf<Bitmap?>(initialSignature) }
    var hasSignature by remember { mutableStateOf(initialSignature != null) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }

    if (showDiscardDialog) {
        SignatureDiscardDialog(onKeep = { showDiscardDialog = false }, onDiscard = { showDiscardDialog = false; onDismiss() })
    }
    if (showConfirmDialog) {
        SignatureConfirmDialog(
            onBack = { showConfirmDialog = false },
            onConfirm = { showConfirmDialog = false; onSignatureConfirmed(signatureBitmap) }
        )
    }

    AlertDialog(
        onDismissRequest = { if (hasSignature) showDiscardDialog = true else onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 550.dp).padding(8.dp),
        title = { SignatureDialogHeader(hasSignature) },
        text = {
            SignatureDialogBody(
                customerName = customerName,
                hasSignature = hasSignature,
                onSignatureChanged = { signatureBitmap = it; hasSignature = it != null },
                onClear = { signatureBitmap = null; hasSignature = false }
            )
        },
        confirmButton = {
            Button(
                onClick = { showConfirmDialog = true },
                enabled = hasSignature,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(120.dp).height(44.dp)
            ) { Text("Confirm", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        },
        dismissButton = {
            TextButton(
                onClick = { if (hasSignature) showDiscardDialog = true else onDismiss() },
                modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)
            ) { Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp) }
        }
    )
}

@Composable
private fun SignatureDialogHeader(hasSignature: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column {
            Text("Customer Signature", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (hasSignature) "Signature captured" else "Sign in the box below",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SignatureDialogBody(
    customerName: String,
    hasSignature: Boolean,
    onSignatureChanged: (Bitmap?) -> Unit,
    onClear: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SignaturePad(
            modifier = Modifier.fillMaxWidth().height(300.dp),
            customerName = customerName,
            onSignatureChanged = onSignatureChanged,
            onClear = onClear
        )
        Spacer(modifier = Modifier.height(12.dp))
        SignatureStatusCard(hasSignature)
    }
}

@Composable
private fun SignatureStatusCard(hasSignature: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (hasSignature) Color(0xFF2E7D32).copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                if (hasSignature) Icons.Default.CheckCircle else Icons.Default.Info,
                contentDescription = null,
                tint = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                if (hasSignature) "Signature is ready" else "Draw your signature inside the box",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.primary,
                fontWeight = if (hasSignature) FontWeight.Medium else FontWeight.Normal
            )
        }
    }
}

@Composable
private fun SignatureDiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        title = { Text("Discard Signature?", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold) },
        text = { Text("Are you sure you want to discard the signature?", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    )
}

@Composable
private fun SignatureConfirmDialog(onBack: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        icon = {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }
            }
        },
        title = {
            Text("Confirm Signature?", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        },
        text = {
            Text("Cannot be changed once confirmed.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(130.dp).height(44.dp)
            ) { Text("Yes, Confirm", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        },
        dismissButton = {
            TextButton(onClick = onBack, modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)) {
                Text("Go Back", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    )
}

// ============================================================
// TRANSACTION DETAIL SCREEN
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailScreen(
    state: TransactionDetailState,
    callbacks: TransactionDetailCallbacks
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val isCashIn = state.transactionType == "cash-in"
    val statusColor = when (state.status.lowercase()) {
        "completed" -> Color(0xFF28A745)
        "pending" -> Color(0xFFFFC107)
        "failed" -> Color(0xFFDC3545)
        else -> Color(0xFF6C757D)
    }
    val hasValidDate = state.dateTime.isNotEmpty() && state.dateTime != "No date available" && !state.dateTime.startsWith("No date")
    val formattedDate = remember(state.dateTime) { if (state.dateTime.isNotEmpty()) formatDateTime(state.dateTime) else "" }
    val formattedSavedDate = remember(state.savedDateTime) { formatDateTime(state.savedDateTime) }
    val cleanPhone = remember(state.customerPhone) { state.customerPhone.replace(" ", "").replace("-", "").trim() }
    val shouldShowPhone = cleanPhone.isNotEmpty() && !state.hideCustomerPhone
    val canPrint = state.hasSignature && !state.isPrinting

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Transaction Details", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) },
                navigationIcon = {
                    IconButton(onClick = callbacks.onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary)
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier.fillMaxSize().padding(paddingValues).background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
        ) {
            StoreNameCard(state.storeName)
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                // ✅ FIXED: 6 params → 1 bundled object
                TransactionSummaryCard(
                    SummaryCardContext(
                        state = state,
                        currencyFormat = currencyFormat,
                        isCashIn = isCashIn,
                        statusColor = statusColor,
                        hasValidDate = hasValidDate,
                        formattedDate = formattedDate
                    )
                )
                Spacer(modifier = Modifier.height(12.dp))
                CustomerInfoCard(state, shouldShowPhone, cleanPhone)
                Spacer(modifier = Modifier.height(12.dp))
                IdPictureCard(state, callbacks)
                Spacer(modifier = Modifier.height(12.dp))
                SignatureCard(state, callbacks)
                Spacer(modifier = Modifier.height(12.dp))
                StoreOwnerCard(state, formattedSavedDate)
                Spacer(modifier = Modifier.height(24.dp))
                PrintButton(state, callbacks, canPrint)
                if (!state.hasSignature) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Please add the customer signature first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                BackButton(callbacks.onBackClick)
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun StoreNameCard(storeName: String) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Store", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
            Text(
                storeName.takeIf { it.isNotEmpty() } ?: "MyStore",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ✅ FIXED: 6 params → 1 bundled object
@Composable
private fun TransactionSummaryCard(ctx: SummaryCardContext) {
    val totalAmount = ctx.state.amount + ctx.state.serviceFee
    val hasDiscount = ctx.state.discountPercent > 0 && ctx.state.originalFee > 0

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ctx.isCashIn) "Cash In" else "Cash Out",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (ctx.isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828)
                )
                StatusPill(ctx.state.status, ctx.statusColor)
            }
            Spacer(modifier = Modifier.height(8.dp))
            ReferenceRow(ctx.state.referenceNumber)
            Spacer(modifier = Modifier.height(12.dp))
            if (ctx.hasValidDate && ctx.formattedDate.isNotEmpty()) {
                TransactionDateRow(ctx.formattedDate)
                Spacer(modifier = Modifier.height(12.dp))
            }
            AmountRow("Amount", ctx.currencyFormat.format(ctx.state.amount), MaterialTheme.colorScheme.onSurface)
            if (ctx.state.serviceFee > 0 || hasDiscount) {
                Spacer(modifier = Modifier.height(4.dp))
                FeeRows(ctx.state, ctx.currencyFormat, hasDiscount)
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
                AmountRow("Total Amount", ctx.currencyFormat.format(totalAmount), Color(0xFF2E7D32))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun StatusPill(status: String, statusColor: Color) {
    Surface(shape = RoundedCornerShape(12.dp), color = statusColor.copy(alpha = 0.15f)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Text(
                status.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() },
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ReferenceRow(referenceNumber: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text("REF:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
        Text(
            referenceNumber,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TransactionDateRow(formattedDate: String) {
    Row(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Receipt Date: $formattedDate", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AmountRow(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

@Composable
private fun FeeRows(state: TransactionDetailState, currencyFormat: NumberFormat, hasDiscount: Boolean) {
    if (hasDiscount) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Original Fee", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(currencyFormat.format(state.originalFee), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC62828))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Discount", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "${String.format(Locale.US, "%.0f", state.discountPercent)}% (-${currencyFormat.format(state.originalFee - state.serviceFee)})",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF2E7D32)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (state.discountPercent >= 100) "Service Fee (100% off)" else "Service Fee (After Discount)",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface
            )
            Text(currencyFormat.format(state.serviceFee), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Service Fee", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(currencyFormat.format(state.serviceFee), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun CustomerInfoCard(state: TransactionDetailState, shouldShowPhone: Boolean, cleanPhone: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Customer Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(12.dp))
            DetailRow2("Name", if (state.customerName.isNotEmpty()) state.customerName else "Unknown Customer")
            if (shouldShowPhone) DetailRow2("Phone", cleanPhone)
        }
    }
}

@Composable
private fun IdPictureCard(state: TransactionDetailState, callbacks: TransactionDetailCallbacks) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = !state.idPictureLocked) { callbacks.onIdPictureClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Badge, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text("CUSTOMER ID", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                    IdStatusBadge(state.hasIdPicture)
                }
                if (!state.idPictureLocked) {
                    Icon(
                        if (state.hasIdPicture) Icons.Default.CameraAlt else Icons.Default.AddAPhoto,
                        "Capture ID", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (state.hasIdPicture && state.idPictureBitmap != null) {
                Image(
                    bitmap = state.idPictureBitmap.asImageBitmap(),
                    contentDescription = "Customer ID",
                    modifier = Modifier.fillMaxWidth().aspectRatio(1.586f).clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop
                )
            } else {
                EmptyIdBox()
            }
            if (state.hasIdPicture) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "ID picture confirmed — cannot be changed",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF2E7D32),
                    fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun IdStatusBadge(hasIdPicture: Boolean) {
    val bg = if (hasIdPicture) Color(0xFF2E7D32).copy(alpha = 0.15f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
    val fg = if (hasIdPicture) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outline
    val icon = if (hasIdPicture) Icons.Default.Check else Icons.Default.Info
    Surface(shape = CircleShape, color = bg, modifier = Modifier.size(24.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EmptyIdBox() {
    Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(1.586f)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.AddAPhoto, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            Text("Tap to capture ID", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SignatureCard(state: TransactionDetailState, callbacks: TransactionDetailCallbacks) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (!state.hasSignature) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "CUSTOMER SIGNATURE",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        color = if (!state.hasSignature) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp
                    )
                    SignatureStatusBadge(state.hasSignature)
                }
                if (!state.hasSignature && !state.signatureLocked) {
                    TextButton(
                        onClick = callbacks.onSignatureClick,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Signature", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (state.hasSignature && state.signatureBitmap != null) {
                Image(
                    bitmap = state.signatureBitmap.asImageBitmap(),
                    contentDescription = "Customer Signature",
                    modifier = Modifier.fillMaxWidth().height(150.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).padding(8.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Signature confirmed — cannot be changed",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF2E7D32),
                    fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp)
                )
            } else {
                EmptySignatureBox()
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "This signature is required before printing the receipt.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun SignatureStatusBadge(hasSignature: Boolean) {
    val bg = if (hasSignature) Color(0xFF2E7D32).copy(alpha = 0.15f) else MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
    val fg = if (hasSignature) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error
    val icon = if (hasSignature) Icons.Default.Check else Icons.Default.PriorityHigh
    Surface(shape = CircleShape, color = bg, modifier = Modifier.size(24.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun EmptySignatureBox() {
    Box(
        modifier = Modifier.fillMaxWidth().height(60.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.5.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp))
            Text("Signature required", color = MaterialTheme.colorScheme.error, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun StoreOwnerCard(state: TransactionDetailState, formattedSavedDate: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Store Owner Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(12.dp))
            DetailRow2("Store", state.storeName.takeIf { it.isNotEmpty() } ?: "MyStore")
            DetailRow2("Wallet", state.walletType)
            DetailRow2("Account", state.accountNumber.takeIf { it.isNotEmpty() } ?: "N/A")
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Save, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Text("Saved: $formattedSavedDate", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
            Spacer(modifier = Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(4.dp))
            Text("This transaction is saved under this wallet and account.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun PrintButton(state: TransactionDetailState, callbacks: TransactionDetailCallbacks, canPrint: Boolean) {
    Button(
        onClick = callbacks.onPrintClick,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp),
        enabled = canPrint,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    ) {
        if (state.isPrinting) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.onPrimary)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Printing...")
        } else {
            Icon(Icons.Default.Print, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(if (state.hasSignature) "Print Receipt" else "Signature Required to Print")
        }
    }
}

@Composable
private fun BackButton(onBackClick: () -> Unit) {
    OutlinedButton(
        onClick = onBackClick,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("Back")
    }
}

// ============================================================
// PRINT PREVIEW DIALOG
// ============================================================

@Composable
fun PrintPreviewDialog(
    config: PrintPreviewConfig,
    callbacks: PrintPreviewCallbacks,
    isPrinting: Boolean
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val lineWidth = 32
    val isCashIn = config.transactionType == "cash-in"
    val total = if (isCashIn) config.amount else config.amount + config.serviceFee
    val hasDiscount = config.discountPercent > 0 && config.originalFee > 0

    val previewBg = Color.White
    val previewBorder = Color(0xFFE0E0E0)
    val previewTextColor = Color(0xFF212121)
    val previewMutedColor = Color(0xFF757575)

    val printedDate = remember {
        val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
        SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US).apply { timeZone = phTimeZone }.format(Date())
    }

    val transactionDate = remember(config.dateTime) {
        if (config.dateTime.isNotEmpty() && config.dateTime != "No date available" && !config.dateTime.startsWith("No date"))
            formatDateTime(config.dateTime) else ""
    }

    val hasValidTransactionDate = transactionDate.isNotEmpty()
    val cleanPhone = remember(config.customerPhone) { config.customerPhone.replace(" ", "").replace("-", "").trim() }
    val shouldShowPhone = cleanPhone.isNotEmpty() && !config.hideCustomerPhone
    val shortStoreName = if (config.storeName.length > 18) config.storeName.take(18) + "..." else config.storeName

    val renderContext = ReceiptRenderContext(
        config = config,
        currencyFormat = currencyFormat,
        lineWidth = lineWidth,
        isCashIn = isCashIn,
        total = total,
        hasDiscount = hasDiscount,
        printedDate = printedDate,
        transactionDate = transactionDate,
        hasValidTransactionDate = hasValidTransactionDate,
        shouldShowPhone = shouldShowPhone,
        cleanPhone = cleanPhone,
        shortStoreName = shortStoreName,
        previewMutedColor = previewMutedColor,
        previewTextColor = previewTextColor
    )

    AlertDialog(
        onDismissRequest = callbacks.onCancel,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(700.dp).padding(8.dp),
        title = { PrintPreviewTitle() },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(previewBg, RoundedCornerShape(4.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp).border(1.dp, previewBorder, RoundedCornerShape(4.dp))
                ) {
                    PrintPreviewReceipt(renderContext)
                }
            }
        },
        confirmButton = { PrintConfirmButton(isPrinting, callbacks.onPrint) },
        dismissButton = {
            TextButton(onClick = callbacks.onCancel, modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            }
        }
    )
}

@Composable
private fun PrintPreviewTitle() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Print, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
        }
        Column {
            Text("Print Preview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text("Review before printing", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ✅ FIXED: 14 params → 1 bundled ReceiptRenderContext
@Composable
private fun PrintPreviewReceipt(ctx: ReceiptRenderContext) {
    PrintReceiptHeader(ctx)
    Spacer(Modifier.height(6.dp))
    PrintReceiptBody(ctx)
    Spacer(Modifier.height(4.dp))
    Text("-".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = ctx.previewMutedColor)
    Spacer(Modifier.height(4.dp))
    PrintReceiptTotal(ctx.total, ctx.currencyFormat, ctx.previewTextColor)
    if (ctx.config.hasSignature && ctx.config.signatureBitmap != null) {
        PrintReceiptSignature(ctx.config.signatureBitmap, ctx.lineWidth, ctx.previewMutedColor, ctx.previewTextColor)
    }
    PrintReceiptFooter(ctx)
}

// ✅ FIXED: 6 params → 1 bundled ReceiptRenderContext
@Composable
private fun PrintReceiptHeader(ctx: ReceiptRenderContext) {
    Text(
        ctx.shortStoreName.uppercase(),
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 14.sp, color = ctx.previewTextColor
    )
    Text("=".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = ctx.previewMutedColor)
    Text("Printed: ${ctx.printedDate}", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), color = ctx.previewMutedColor, fontSize = 9.sp)
    Text("=".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = ctx.previewMutedColor)
    Spacer(Modifier.height(6.dp))
    Text(
        if (ctx.isCashIn) "CASH IN" else "CASH OUT",
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        color = if (ctx.isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828), fontSize = 13.sp
    )
    Text("-".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = ctx.previewMutedColor)
}

// ✅ FIXED: 10 params → 1 bundled ReceiptRenderContext
@Composable
private fun PrintReceiptBody(ctx: ReceiptRenderContext) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReceiptLine("Ref:", ctx.config.referenceNumber, ctx.previewMutedColor, ctx.previewTextColor, maxLines = 3)
        ReceiptLine("Customer:", ctx.config.customerName.takeIf { it.isNotEmpty() } ?: "N/A", ctx.previewMutedColor, ctx.previewTextColor, maxLines = 2)
        if (ctx.shouldShowPhone) ReceiptLine("Phone:", ctx.cleanPhone, ctx.previewMutedColor, ctx.previewTextColor)
        if (ctx.hasValidTransactionDate) ReceiptLine("Date:", ctx.transactionDate, ctx.previewMutedColor, ctx.previewTextColor, maxLines = 2)
    }
    Spacer(Modifier.height(4.dp))
    Text("-".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 8.sp, color = ctx.previewMutedColor)
    Spacer(Modifier.height(4.dp))
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReceiptAmountLine("Amount:", ctx.currencyFormat.format(ctx.config.amount), ctx.previewMutedColor, ctx.previewTextColor, FontWeight.Bold)
        if (ctx.hasDiscount) {
            ReceiptAmountLine("Original Fee:", ctx.currencyFormat.format(ctx.config.originalFee), ctx.previewMutedColor, ctx.previewTextColor)
            ReceiptAmountLine(
                "Discount:",
                "${String.format(Locale.US, "%.0f", ctx.config.discountPercent)}% (-${ctx.currencyFormat.format(ctx.config.originalFee - ctx.config.serviceFee)})",
                ctx.previewMutedColor, Color(0xFF2E7D32)
            )
            ReceiptAmountLine(
                if (ctx.config.discountPercent >= 100) "Fee (100% off):" else "Fee:",
                ctx.currencyFormat.format(ctx.config.serviceFee),
                ctx.previewMutedColor, Color(0xFF2E7D32), fontWeight = FontWeight.Bold
            )
        } else if (ctx.config.serviceFee > 0) {
            ReceiptAmountLine("Fee:", ctx.currencyFormat.format(ctx.config.serviceFee), ctx.previewMutedColor, ctx.previewTextColor)
        }
    }
}

@Composable
private fun ReceiptLine(label: String, value: String, labelColor: Color, valueColor: Color, maxLines: Int = 1) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor, fontSize = 10.sp, modifier = Modifier.width(60.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = valueColor,
            modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReceiptAmountLine(label: String, value: String, labelColor: Color, valueColor: Color, fontWeight: FontWeight = FontWeight.Normal) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor, fontSize = 10.sp, modifier = Modifier.width(60.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = fontWeight, fontSize = 10.sp, color = valueColor, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun PrintReceiptTotal(total: Double, currencyFormat: NumberFormat, previewTextColor: Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.Start) {
        Text("TOTAL:", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = previewTextColor, modifier = Modifier.width(60.dp))
        Text(currencyFormat.format(total), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFF1A73E8), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun PrintReceiptSignature(signatureBitmap: Bitmap, lineWidth: Int, previewMutedColor: Color, previewTextColor: Color) {
    Spacer(Modifier.height(6.dp))
    Text("-".repeat(lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = previewMutedColor)
    Spacer(Modifier.height(4.dp))
    Text("CUSTOMER SIGNATURE", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = Color(0xFF1A237E))
    Spacer(Modifier.height(4.dp))
    Box(
        modifier = Modifier.fillMaxWidth().height(180.dp).background(Color.White)
            .border(1.dp, previewMutedColor, RoundedCornerShape(4.dp)).padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(bitmap = signatureBitmap.asImageBitmap(), contentDescription = "Customer Signature",
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(4.dp))
    }
    Spacer(Modifier.height(6.dp))
}

// ✅ FIXED: 5 params → 1 bundled ReceiptRenderContext
@Composable
private fun PrintReceiptFooter(ctx: ReceiptRenderContext) {
    Text("=".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = ctx.previewMutedColor)
    Spacer(Modifier.height(4.dp))
    Text("STORE OWNER", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, fontSize = 9.sp, color = Color(0xFF1A237E), modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    Spacer(Modifier.height(4.dp))
    ReceiptLine("Wallet:", ctx.config.walletType, ctx.previewMutedColor, ctx.previewTextColor)
    ReceiptLine("Account:", ctx.config.accountNumber.takeIf { it.isNotEmpty() } ?: "N/A", ctx.previewMutedColor, ctx.previewTextColor)
    ReceiptLine("Store:", ctx.shortStoreName, ctx.previewMutedColor, ctx.previewTextColor)
    Spacer(Modifier.height(6.dp))
    Text("=".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = ctx.previewMutedColor)
    Spacer(Modifier.height(4.dp))
    Text("Thank you!", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 14.sp, color = Color(0xFF1A237E))
    Text("Visit again.", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), color = ctx.previewMutedColor, fontSize = 12.sp)
    Text("=".repeat(ctx.lineWidth), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(), fontSize = 10.sp, color = ctx.previewMutedColor)
}

@Composable
private fun PrintConfirmButton(isPrinting: Boolean, onPrint: () -> Unit) {
    Button(
        onClick = onPrint,
        enabled = !isPrinting,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier.width(120.dp).height(44.dp)
    ) {
        if (isPrinting) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Print", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// ============================================================
// DETAIL ROW
// ============================================================

@Composable
fun DetailRow2(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium, modifier = Modifier.width(80.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f),
            textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// ============================================================
// PRINTER SELECTION DIALOG
// ============================================================

@Composable
fun PrinterSelectionDialog(
    config: PrinterSelectionConfig,
    callbacks: PrinterSelectionCallbacks
) {
    AlertDialog(
        onDismissRequest = callbacks.onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        title = {
            Text("Select Printer", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
        },
        text = {
            when {
                config.isPrinting -> PrinterPrintingContent()
                config.pairedDevices.isEmpty() -> PrinterEmptyContent(callbacks.onRefresh)
                else -> PrinterListContent(config.pairedDevices, callbacks)
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks.onDismiss) {
                Text("Cancel", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        dismissButton = null
    )
}

@Composable
private fun PrinterPrintingContent() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp), color = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.height(8.dp))
        Text("Printing receipt...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun PrinterEmptyContent(onRefresh: () -> Unit) {
    Column {
        Text("No paired Bluetooth devices found.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Text("Please pair a thermal printer in your device settings.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
            Text("Refresh", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PrinterListContent(devices: List<BluetoothDevice>, callbacks: PrinterSelectionCallbacks) {
    Column {
        Text("Select a Bluetooth printer:", style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        devices.forEach { device ->
            TextButton(onClick = { callbacks.onDeviceSelected(callbacks.getDeviceAddress(device)) }, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(callbacks.getDeviceName(device), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(callbacks.getDeviceAddress(device), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}