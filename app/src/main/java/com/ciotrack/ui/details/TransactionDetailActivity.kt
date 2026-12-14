@file:Suppress("TooManyFunctions", "LargeClass", "LongFile")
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
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ui.theme.CIOTRACKTheme
import com.ciotrack.utils.ReceiptPrinter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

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
        if (permissions.values.all { it }) checkBluetoothAndPermission()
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
        loadSavedSignature(); loadSavedIdPicture()
        signatureLocked = hasSignature; idPictureLocked = hasIdPicture
    }

    private fun loadStoreNameAndShowContent() {
        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = user?.storeName?.takeIf { it.isNotEmpty() }
                ?: user?.fullName?.takeIf { it.isNotEmpty() } ?: "MyStore"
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
                onRetake = { pendingIdBitmap = null; showIdPreviewDialog = false; openCustomIdCamera() }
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
                    onPrint = { showPrintPreview = false; lifecycleScope.launch { printDirectly() } },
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
                    onDismiss = { showPrinterDialog = false; receiptPrinter.disconnect() },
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
        signatureBitmap = bitmap; hasSignature = bitmap != null
        signatureLocked = bitmap != null; showSignatureDialog = false
        if (bitmap != null) { saveSignature(bitmap); Toast.makeText(this, "Signature confirmed", Toast.LENGTH_SHORT).show() }
        else { deleteSavedSignature(); Toast.makeText(this, "Signature cleared", Toast.LENGTH_SHORT).show() }
    }

    private fun confirmIdPicture() {
        pendingIdBitmap?.let {
            idPictureBitmap = it; hasIdPicture = true; idPictureLocked = true
            saveIdPicture(it); Toast.makeText(this, "ID picture confirmed and saved", Toast.LENGTH_SHORT).show()
        }
        pendingIdBitmap = null; showIdPreviewDialog = false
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
                lifecycleScope.launch { delay(500); checkBluetoothAndPermission() }
            }
        } else {
            pendingPrintAction = false
            Toast.makeText(this, "Bluetooth is needed to print. Please turn it ON.", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleIdCameraResult(resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        val path = data?.getStringExtra("id_picture_path") ?: return
        val bitmap = BitmapFactory.decodeFile(path)
        if (bitmap != null) { pendingIdBitmap = bitmap; showIdPreviewDialog = true; File(path).delete() }
        else Toast.makeText(this, "Failed to load ID picture", Toast.LENGTH_SHORT).show()
    }

    private fun hasBluetoothPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    else ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED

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

    private fun getPairedDevicesSafe(): List<BluetoothDevice> = try {
        if (!hasBluetoothPermission()) emptyList() else receiptPrinter.getPairedDevices()
    } catch (e: SecurityException) { Log.e("TransactionDetail", "Security: ${e.message}"); emptyList() }

    private fun getDeviceNameSafe(device: BluetoothDevice): String = try {
        if (!hasBluetoothPermission()) "Unknown Device" else device.name ?: "Unknown Device"
    } catch (_: SecurityException) { "Unknown Device" }

    private fun getDeviceAddressSafe(device: BluetoothDevice): String = try {
        if (!hasBluetoothPermission()) "N/A" else device.address
    } catch (_: SecurityException) { "N/A" }

    private fun getSignatureFile() = File(filesDir, "signature_${transactionId}_${referenceNumber}.png")
    private fun getIdPictureFile() = File(filesDir, "id_picture_${transactionId}_${referenceNumber}.png")

    private fun saveSignature(bitmap: Bitmap) {
        try { FileOutputStream(getSignatureFile()).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        catch (e: IOException) { Log.e("TransactionDetail", "Save sig: ${e.message}") }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Save sig perm: ${e.message}") }
    }

    private fun loadSavedSignature() {
        try {
            val file = getSignatureFile()
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath)?.let { signatureBitmap = it; hasSignature = true }
        } catch (e: SecurityException) { Log.e("TransactionDetail", "Load sig: ${e.message}") }
        catch (_: OutOfMemoryError) { Log.e("TransactionDetail", "OOM sig") }
    }

    private fun deleteSavedSignature() {
        try { getSignatureFile().takeIf { it.exists() }?.delete() }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Delete sig: ${e.message}") }
    }

    private fun saveIdPicture(bitmap: Bitmap) {
        try { FileOutputStream(getIdPictureFile()).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        catch (e: IOException) { Log.e("TransactionDetail", "Save id: ${e.message}") }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Save id perm: ${e.message}") }
    }

    private fun loadSavedIdPicture() {
        try {
            val file = getIdPictureFile()
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath)?.let { idPictureBitmap = it; hasIdPicture = true }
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
            Toast.makeText(this, "ID picture is confirmed and cannot be changed", Toast.LENGTH_SHORT).show(); return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            openCustomIdCamera()
        else requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun checkBluetoothAndPermission() {
        if (!receiptPrinter.isBluetoothSupported()) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_LONG).show(); return
        }
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.BLUETOOTH_ADMIN)
        }
        if (!permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            requestBluetoothPermissionLauncher.launch(permissions.toTypedArray()); return
        }
        if (!receiptPrinter.isBluetoothEnabled()) { promptEnableBluetooth(continuePrintAfter = true); return }
        showPrintPreview = true
        pairedDevices = getPairedDevicesSafe()
    }

    private suspend fun printDirectly() {
        if (!receiptPrinter.isBluetoothEnabled()) {
            runOnUiThread { promptEnableBluetooth(continuePrintAfter = false) }; return
        }
        isPrinting = true
        try {
            if (!receiptPrinter.hasSavedPrinter()) { openPrinterSelectionOrWarn(); return }
            val savedAddress = receiptPrinter.getLastDeviceAddress() ?: return
            val result = connectAndPrint(savedAddress)
            if (!result.isSuccess) handleDirectPrintFailure(result)
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Direct print perm: ${e.message}")
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
        } finally { isPrinting = false }
    }

    private fun openPrinterSelectionOrWarn() {
        isPrinting = false
        pairedDevices = getPairedDevicesSafe()
        if (pairedDevices.isNotEmpty()) showPrinterDialog = true
        else Toast.makeText(this, "No paired Bluetooth devices found. Please pair a printer first.", Toast.LENGTH_LONG).show()
    }

    private fun handleDirectPrintFailure(result: Result<Boolean>) {
        val exception = result.exceptionOrNull()
        val message = exception?.message?.takeIf { it.isNotBlank() }
            ?: "Cannot print.\n\nPlease check:\n- Printer is turned ON\n- Printer is in range\n- Printer is not connected to another device"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        isPrinting = false
        pairedDevices = getPairedDevicesSafe()
        if (pairedDevices.isNotEmpty()) showPrinterDialog = true
    }

    private suspend fun connectAndPrint(deviceAddress: String): Result<Boolean> {
        return try {
            val transaction = buildTransactionResponse()
            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) { isPrinting = false; return connectResult.map { false } }
            val printResult = receiptPrinter.printReceipt(transaction, storeName, signatureBitmap.takeIf { hasSignature })
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            }
            printResult
        } catch (e: CancellationException) { throw e }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Security: ${e.message}"); Result.failure(e) }
        finally { receiptPrinter.disconnect(); isPrinting = false }
    }

    private suspend fun printReceipt(deviceAddress: String) {
        isPrinting = true; showPrinterDialog = false
        try {
            val transaction = buildTransactionResponse()
            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) { handleConnectFailure(connectResult.exceptionOrNull()); return }
            val printResult = receiptPrinter.printReceipt(transaction, storeName, signatureBitmap.takeIf { hasSignature })
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            } else Toast.makeText(this, "Print failed: ${printResult.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
        } finally { receiptPrinter.disconnect(); isPrinting = false }
    }

    private fun handleConnectFailure(exception: Throwable?) {
        val message = exception?.message?.takeIf { it.isNotBlank() }
            ?: "Cannot connect to printer.\n\nPlease check:\n- Printer is turned ON\n- Printer is in range\n- Printer is not busy"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        isPrinting = false
    }

    private fun buildTransactionResponse(): com.ciotrack.data.models.TransactionResponse {
        val currentDateTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())
        val safeDateTime = if (dateTime.isNullOrEmpty() || dateTime == "No date available" || dateTime.startsWith("No date")) ""
        else dateTime
        val phoneForPrint = if (hideCustomerPhone) "" else customerPhone
        return com.ciotrack.data.models.TransactionResponse(
            id = transactionId, account_id = accountNumber, reference_number = referenceNumber,
            customer_name = customerName, customer_phone = phoneForPrint,
            amount = amount, service_fee = serviceFee, transaction_type = transactionType,
            date_time = safeDateTime, is_delivered = false, wallet_type = walletType,
            receipt_image_url = null, printed_at = null, status = status,
            created_at = currentDateTime, discount_percent = discountPercent, original_fee = originalFee
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        try { receiptPrinter.disconnect() }
        catch (e: SecurityException) { Log.e("TransactionDetail", "Disconnect: ${e.message}") }
    }
}

fun formatDateTime(dateTime: String): String {
    if (dateTime.isEmpty()) return ""
    if (dateTime == "No date available" || dateTime.startsWith("No date")) return ""

    val displayDateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Manila")
    }
    var cleaned = dateTime.replace("TT", "T").trim()
        .replace("Z", "").replace("+00:00", "").replace("+00", "")
        .replace("+08:00", "").replace("+08", "")
        .replace(Regex("\\+\\d{2}:\\d{2}"), "").replace(Regex("\\+\\d{2}"), "").trim()

    cleaned = Regex("T(\\d{1,2}):(\\d{2}):(\\d{2})").replace(cleaned) { m ->
        "T${m.groupValues[1].padStart(2, '0')}:${m.groupValues[2]}:${m.groupValues[3]}"
    }
    if (cleaned.isEmpty() || cleaned.length < 10) return ""

    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val parsed = try { isoFormat.parse(cleaned) } catch (_: java.text.ParseException) { null }
    return parsed?.let { displayDateFormat.format(it) } ?: ""
}