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

    // ─── SIGNATURE ───────────────────────────────────────────────
    private var signatureBitmap by mutableStateOf<Bitmap?>(null)
    private var hasSignature by mutableStateOf(false)
    private var showSignatureDialog by mutableStateOf(false)
    private var signatureLocked by mutableStateOf(false)

    // ─── ID PICTURE ──────────────────────────────────────────────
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
    ) { result ->
        val isBluetoothEnabled = receiptPrinter.isBluetoothEnabled()

        if (isBluetoothEnabled) {
            Log.d("TransactionDetail", "Bluetooth turned ON by user")
            Toast.makeText(this, "Bluetooth is now ON", Toast.LENGTH_SHORT).show()

            if (pendingPrintAction) {
                pendingPrintAction = false
                lifecycleScope.launch {
                    kotlinx.coroutines.delay(500)
                    checkBluetoothAndPermission()
                }
            }
        } else {
            Log.w("TransactionDetail", "User did not enable Bluetooth")
            pendingPrintAction = false
            Toast.makeText(
                this,
                "Bluetooth is needed to print. Please turn it ON.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val requestCameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openCustomIdCamera()
        } else {
            Toast.makeText(this, "Camera permission required to capture ID", Toast.LENGTH_SHORT).show()
        }
    }

    private val idCameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val path = result.data?.getStringExtra("id_picture_path")
            if (!path.isNullOrEmpty()) {
                val bitmap = BitmapFactory.decodeFile(path)
                if (bitmap != null) {
                    pendingIdBitmap = bitmap
                    showIdPreviewDialog = true
                    File(path).delete()
                } else {
                    Toast.makeText(this, "Failed to load ID picture", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private val requestBluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            checkBluetoothAndProceed()
        } else {
            Toast.makeText(this, "Bluetooth permission required for printing", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun promptEnableBluetooth(continuePrintAfter: Boolean = false) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) {
                Toast.makeText(
                    this,
                    "Bluetooth is not supported on this device",
                    Toast.LENGTH_LONG
                ).show()
                return
            }

            if (adapter.isEnabled) {
                Log.d("TransactionDetail", "Bluetooth already ON")
                if (continuePrintAfter) {
                    checkBluetoothAndPermission()
                }
                return
            }

            pendingPrintAction = continuePrintAfter

            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableBtIntent)

            Log.d("TransactionDetail", "Showing 'Turn on Bluetooth?' dialog")
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security exception requesting BT enable: ${e.message}")
            Toast.makeText(
                this,
                "Cannot enable Bluetooth: permission denied",
                Toast.LENGTH_LONG
            ).show()
            pendingPrintAction = false
        } catch (e: ActivityNotFoundException) {
            // Some minimal ROMs don't ship the ACTION_REQUEST_ENABLE handler.
            Log.e("TransactionDetail", "No handler for BT enable: ${e.message}")
            Toast.makeText(
                this,
                "This device cannot open Bluetooth settings",
                Toast.LENGTH_LONG
            ).show()
            pendingPrintAction = false
        } catch (e: Exception) {
            // Last-resort safety net: any other exception from launching the BT
            // enable intent shouldn't crash the whole app. Log and reset the
            // pending action so the user can retry from a clean state.
            Log.e("TransactionDetail", "Error requesting BT enable: ${e.message}")
            Toast.makeText(
                this,
                "Error: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
            pendingPrintAction = false
        }
    }

    private fun checkBluetoothAndProceed() {
        if (!receiptPrinter.isBluetoothSupported()) {
            Toast.makeText(
                this,
                "Bluetooth is not supported on this device",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (!receiptPrinter.isBluetoothEnabled()) {
            promptEnableBluetooth(continuePrintAfter = true)
            return
        }

        showPrintPreview = true
        pairedDevices = getPairedDevicesSafe()
    }

    private fun getPairedDevicesSafe(): List<BluetoothDevice> {
        return try {
            if (!hasBluetoothPermission()) {
                emptyList()
            } else {
                receiptPrinter.getPairedDevices()
            }
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security exception getting paired devices: ${e.message}")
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

    private fun getSignatureFile(): File {
        return File(filesDir, "signature_${transactionId}_${referenceNumber}.png")
    }

    private fun saveSignature(bitmap: Bitmap) {
        try {
            val file = getSignatureFile()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (e: IOException) {
            Log.e("TransactionDetail", "Error saving signature: ${e.message}")
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Permission error saving signature: ${e.message}")
        }
    }

    private fun loadSavedSignature() {
        try {
            val file = getSignatureFile()
            if (file.exists()) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                if (bitmap != null) {
                    signatureBitmap = bitmap
                    hasSignature = true
                }
            }
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Permission error loading signature: ${e.message}")
        } catch (e: OutOfMemoryError) {
            Log.e("TransactionDetail", "OOM loading signature")
        }
    }

    private fun deleteSavedSignature() {
        try {
            val file = getSignatureFile()
            if (file.exists()) {
                file.delete()
            }
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Permission error deleting signature: ${e.message}")
        }
    }

    private fun getIdPictureFile(): File {
        return File(filesDir, "id_picture_${transactionId}_${referenceNumber}.png")
    }

    private fun saveIdPicture(bitmap: Bitmap) {
        try {
            val file = getIdPictureFile()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (e: IOException) {
            Log.e("TransactionDetail", "Error saving ID picture: ${e.message}")
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Permission error saving ID picture: ${e.message}")
        }
    }

    private fun loadSavedIdPicture() {
        try {
            val file = getIdPictureFile()
            if (file.exists()) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                if (bitmap != null) {
                    idPictureBitmap = bitmap
                    hasIdPicture = true
                }
            }
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Permission error loading ID picture: ${e.message}")
        } catch (e: OutOfMemoryError) {
            Log.e("TransactionDetail", "OOM loading ID picture")
        }
    }

    private fun openCustomIdCamera() {
        try {
            val intent = Intent(this, IdCameraActivity::class.java)
            idCameraLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Log.e("TransactionDetail", "IdCameraActivity not declared: ${e.message}")
            Toast.makeText(this, "Camera activity not available", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security error opening camera: ${e.message}")
            Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
        }
    }

    private fun onIdPictureClick() {
        if (idPictureLocked) {
            Toast.makeText(this, "ID picture is confirmed and cannot be changed", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            openCustomIdCamera()
        } else {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = TransactionRepository(this)
        receiptPrinter = ReceiptPrinter(this)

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

        loadSavedSignature()
        loadSavedIdPicture()

        signatureLocked = hasSignature
        idPictureLocked = hasIdPicture

        lifecycleScope.launch {
            val user = repository.getCurrentUser()
            storeName = user?.storeName?.takeIf { it.isNotEmpty() }
                ?: user?.fullName?.takeIf { it.isNotEmpty() }
                        ?: "MyStore"
        }

        setContent {
            CIOTRACKTheme {
                TransactionDetailScreen(
                    referenceNumber = referenceNumber,
                    customerName = customerName,
                    customerPhone = customerPhone,
                    amount = amount,
                    serviceFee = serviceFee,
                    transactionType = transactionType,
                    dateTime = dateTime,
                    savedDateTime = savedDateTime,
                    walletType = walletType,
                    accountNumber = accountNumber,
                    status = status,
                    storeName = storeName,
                    discountPercent = discountPercent,
                    originalFee = originalFee,
                    isPrinting = isPrinting,
                    hasSignature = hasSignature,
                    signatureBitmap = signatureBitmap,
                    signatureLocked = signatureLocked,
                    hasIdPicture = hasIdPicture,
                    idPictureBitmap = idPictureBitmap,
                    idPictureLocked = idPictureLocked,
                    hideCustomerPhone = hideCustomerPhone,
                    onBackClick = { finish() },
                    onPrintClick = {
                        if (!hasSignature) {
                            Toast.makeText(
                                this,
                                "Please capture the customer signature before printing.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@TransactionDetailScreen
                        }
                        checkBluetoothAndPermission()
                    },
                    onSignatureClick = {
                        if (!signatureLocked) showSignatureDialog = true
                    },
                    onIdPictureClick = { onIdPictureClick() }
                )

                if (showIdPreviewDialog && pendingIdBitmap != null) {
                    IdPicturePreviewDialog(
                        bitmap = pendingIdBitmap!!,
                        onUsePhoto = {
                            val bmp = pendingIdBitmap
                            if (bmp != null) {
                                idPictureBitmap = bmp
                                hasIdPicture = true
                                idPictureLocked = true
                                saveIdPicture(bmp)
                                Toast.makeText(
                                    this,
                                    "ID picture confirmed and saved",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            pendingIdBitmap = null
                            showIdPreviewDialog = false
                        },
                        onRetake = {
                            pendingIdBitmap = null
                            showIdPreviewDialog = false
                            openCustomIdCamera()
                        }
                    )
                }

                if (showPrintPreview) {
                    PrintPreviewDialog(
                        referenceNumber = referenceNumber,
                        customerName = customerName,
                        customerPhone = customerPhone,
                        amount = amount,
                        serviceFee = serviceFee,
                        transactionType = transactionType,
                        dateTime = dateTime,
                        walletType = walletType,
                        accountNumber = accountNumber,
                        status = status,
                        storeName = storeName,
                        discountPercent = discountPercent,
                        originalFee = originalFee,
                        hasSignature = hasSignature,
                        signatureBitmap = signatureBitmap,
                        hideCustomerPhone = hideCustomerPhone,
                        onPrint = {
                            showPrintPreview = false
                            lifecycleScope.launch {
                                printDirectly()
                            }
                        },
                        onCancel = { showPrintPreview = false },
                        isPrinting = isPrinting
                    )
                }

                if (showPrinterDialog) {
                    PrinterSelectionDialog(
                        pairedDevices = pairedDevices,
                        isPrinting = isPrinting,
                        onDeviceSelected = { deviceAddress ->
                            lifecycleScope.launch {
                                printReceipt(deviceAddress)
                            }
                        },
                        onRefresh = { pairedDevices = getPairedDevicesSafe() },
                        onDismiss = {
                            showPrinterDialog = false
                            receiptPrinter.disconnect()
                        },
                        getDeviceName = { device -> getDeviceNameSafe(device) },
                        getDeviceAddress = { device -> getDeviceAddressSafe(device) }
                    )
                }

                if (showSignatureDialog && !signatureLocked) {
                    SignatureDialog(
                        initialSignature = signatureBitmap,
                        customerName = customerName,
                        onSignatureConfirmed = { bitmap ->
                            signatureBitmap = bitmap
                            hasSignature = bitmap != null
                            signatureLocked = bitmap != null
                            showSignatureDialog = false
                            if (bitmap != null) {
                                saveSignature(bitmap)
                                Toast.makeText(
                                    this,
                                    "Signature confirmed",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                deleteSavedSignature()
                                Toast.makeText(this, "Signature cleared", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDismiss = { showSignatureDialog = false }
                    )
                }
            }
        }
    }

    private fun checkBluetoothAndPermission() {
        if (!receiptPrinter.isBluetoothSupported()) {
            Toast.makeText(
                this,
                "Bluetooth is not supported on this device",
                Toast.LENGTH_LONG
            ).show()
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
            runOnUiThread {
                promptEnableBluetooth(continuePrintAfter = false)
            }
            return
        }

        isPrinting = true

        try {
            if (receiptPrinter.hasSavedPrinter()) {
                val savedAddress = receiptPrinter.getLastDeviceAddress()
                val savedName = receiptPrinter.getLastDeviceName()

                Log.d("TransactionDetail", "Direct printing to saved printer: $savedName ($savedAddress)")

                val result = connectAndPrintWithReason(savedAddress!!)

                if (!result.isSuccess) {
                    val exception = result.exceptionOrNull()
                    val reason = (exception as? ReceiptPrinter.PrinterConnectionException)?.reason

                    when (reason) {
                        ReceiptPrinter.PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE -> {
                            Toast.makeText(
                                this,
                                "Cannot connect to printer.\n\n" +
                                        "Please check:\n" +
                                        "- Printer is turned ON\n" +
                                        "- Printer is in range\n" +
                                        "- Printer is not connected to another device",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        ReceiptPrinter.PrinterErrorReason.DEVICE_NOT_PAIRED -> {
                            Toast.makeText(
                                this,
                                "Printer not found in paired devices.\n\nPlease pair the printer again.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        ReceiptPrinter.PrinterErrorReason.BLUETOOTH_OFF -> {
                            runOnUiThread {
                                promptEnableBluetooth(continuePrintAfter = false)
                            }
                        }
                        else -> {
                            Toast.makeText(
                                this,
                                "Print failed: ${exception?.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }

                    isPrinting = false
                    pairedDevices = getPairedDevicesSafe()
                    if (pairedDevices.isNotEmpty()) {
                        showPrinterDialog = true
                    }
                }
            } else {
                isPrinting = false
                pairedDevices = getPairedDevicesSafe()
                if (pairedDevices.isNotEmpty()) {
                    showPrinterDialog = true
                } else {
                    Toast.makeText(
                        this,
                        "No paired Bluetooth devices found. Please pair a printer first.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security exception during direct print: ${e.message}")
            Toast.makeText(this, "Bluetooth permission required", Toast.LENGTH_SHORT).show()
            isPrinting = false
        } finally {
            isPrinting = false
        }
    }

    private suspend fun connectAndPrintWithReason(deviceAddress: String): Result<Boolean> {
        return try {
            val currentDateTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .format(Date())

            val safeDateTime = if (dateTime.isNullOrEmpty() ||
                dateTime == "No date available" ||
                dateTime.startsWith("No date")) {
                ""
            } else {
                dateTime
            }

            val phoneForPrint = if (hideCustomerPhone) "" else customerPhone

            val transaction = com.ciotrack.data.models.TransactionResponse(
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

            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) {
                isPrinting = false
                return connectResult.map { false }
            }

            val bitmapToPrint = if (hasSignature && signatureBitmap != null) {
                signatureBitmap
            } else {
                null
            }

            val printResult = receiptPrinter.printReceipt(transaction, storeName, bitmapToPrint)

            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            }

            printResult
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security error during connect/print: ${e.message}")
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
            val currentDateTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .format(Date())

            val safeDateTime = if (dateTime.isNullOrEmpty() ||
                dateTime == "No date available" ||
                dateTime.startsWith("No date")) {
                ""
            } else {
                dateTime
            }

            val phoneForPrint = if (hideCustomerPhone) "" else customerPhone

            val transaction = com.ciotrack.data.models.TransactionResponse(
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

            val connectResult = receiptPrinter.connectToDevice(deviceAddress)
            if (connectResult.isFailure) {
                val exception = connectResult.exceptionOrNull()
                val reason = (exception as? ReceiptPrinter.PrinterConnectionException)?.reason

                val errorMessage = when (reason) {
                    ReceiptPrinter.PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE ->
                        "Cannot connect to printer.\n\nPlease check:\n- Printer is turned ON\n- Printer is in range\n- Printer is not busy"
                    ReceiptPrinter.PrinterErrorReason.BLUETOOTH_OFF ->
                        "Bluetooth is OFF. Please turn it ON."
                    ReceiptPrinter.PrinterErrorReason.DEVICE_NOT_PAIRED ->
                        "Printer not found. Please pair again."
                    else -> "Failed to connect: ${exception?.message}"
                }

                Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show()
                isPrinting = false
                return
            }

            val bitmapToPrint = if (hasSignature && signatureBitmap != null) {
                signatureBitmap
            } else {
                null
            }

            val printResult = receiptPrinter.printReceipt(transaction, storeName, bitmapToPrint)
            if (printResult.isSuccess) {
                Toast.makeText(this, "Receipt printed successfully", Toast.LENGTH_SHORT).show()
                repository.updatePrintedAt(transactionId)
            } else {
                Toast.makeText(
                    this,
                    "Print failed: ${printResult.exceptionOrNull()?.message}",
                    Toast.LENGTH_SHORT
                ).show()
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

    override fun onDestroy() {
        super.onDestroy()
        try {
            receiptPrinter.disconnect()
        } catch (e: SecurityException) {
            Log.e("TransactionDetail", "Security exception disconnecting printer: ${e.message}")
        }
    }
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
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Badge, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
                    }
                }
                Column {
                    Text(
                        "Review ID Picture",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        "Check if the ID is clear before confirming",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.586f)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp)
                        )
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
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = primaryColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        "Once confirmed, the ID picture cannot be changed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onUsePhoto,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = onPrimaryColor
                ),
                modifier = Modifier.width(130.dp).height(44.dp)
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Use Photo", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onRetake,
                modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = onSurfaceVariant)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Retake", color = onSurfaceVariant, fontSize = 13.sp)
            }
        }
    )
}

// ============================================================
// DATE UTILITY FUNCTION
// ============================================================

fun formatDateTime(dateTime: String): String {
    if (dateTime.isEmpty()) return ""
    if (dateTime == "No date available" || dateTime.startsWith("No date")) {
        return ""
    }

    val displayDateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
    displayDateFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")

    var cleanedDateTime = dateTime
        .replace("TT", "T")
        .trim()

    cleanedDateTime = cleanedDateTime
        .replace("Z", "")
        .replace("+00:00", "")
        .replace("+00", "")
        .replace("+08:00", "")
        .replace("+08", "")
        .replace(Regex("\\+\\d{2}:\\d{2}"), "")
        .replace(Regex("\\+\\d{2}"), "")
        .trim()

    val timePattern = Regex("T(\\d{1,2}):(\\d{2}):(\\d{2})")
    cleanedDateTime = timePattern.replace(cleanedDateTime) { matchResult ->
        val hour = matchResult.groupValues[1].padStart(2, '0')
        val minute = matchResult.groupValues[2]
        val second = matchResult.groupValues[3]
        "T$hour:$minute:$second"
    }

    if (cleanedDateTime.isEmpty() || cleanedDateTime.length < 10) {
        return ""
    }

    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
    isoFormat.timeZone = TimeZone.getTimeZone("UTC")

    val parsedDate = try {
        isoFormat.parse(cleanedDateTime)
    } catch (_: java.text.ParseException) {
        null
    }

    return if (parsedDate != null) {
        displayDateFormat.format(parsedDate)
    } else {
        ""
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

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = surfaceColor,
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    "Discard Signature?",
                    color = onSurfaceColor,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    "Are you sure you want to discard the signature?",
                    color = onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onDismiss()
                    }
                ) {
                    Text("Discard", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("Keep", color = onSurfaceVariant)
                }
            }
        )
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            containerColor = surfaceColor,
            shape = RoundedCornerShape(16.dp),
            icon = {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            },
            title = {
                Text(
                    "Confirm Signature?",
                    color = onSurfaceColor,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    "Cannot be changed once confirmed.",
                    color = onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onSignatureConfirmed(signatureBitmap)
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primaryColor,
                        contentColor = onPrimaryColor
                    ),
                    modifier = Modifier.width(130.dp).height(44.dp)
                ) {
                    Text("Yes, Confirm", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirmDialog = false },
                    modifier = Modifier.height(44.dp).padding(horizontal = 12.dp)
                ) {
                    Text("Go Back", color = onSurfaceVariant, fontSize = 13.sp)
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = {
            if (hasSignature) showDiscardDialog = true
            else onDismiss()
        },
        containerColor = surfaceColor,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 550.dp)
            .padding(8.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Edit, contentDescription = null, tint = primaryColor)
                    }
                }
                Column {
                    Text(
                        "Customer Signature",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        if (hasSignature) "Signature captured" else "Sign in the box below",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasSignature) Color(0xFF2E7D32) else onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) {
                SignaturePad(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    customerName = customerName,
                    onSignatureChanged = { bitmap ->
                        signatureBitmap = bitmap
                        hasSignature = bitmap != null
                    },
                    onClear = {
                        signatureBitmap = null
                        hasSignature = false
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasSignature)
                            Color(0xFF2E7D32).copy(alpha = 0.10f)
                        else
                            MaterialTheme.colorScheme.surfaceVariant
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
                            tint = if (hasSignature) Color(0xFF2E7D32) else primaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            if (hasSignature) "Signature is ready"
                            else "Draw your signature inside the box",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasSignature) Color(0xFF2E7D32) else primaryColor,
                            fontWeight = if (hasSignature) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { showConfirmDialog = true },
                enabled = hasSignature,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = onPrimaryColor
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                modifier = Modifier.width(120.dp).height(44.dp)
            ) {
                Text("Confirm", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (hasSignature) showDiscardDialog = true
                    else onDismiss()
                },
                modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)
            ) {
                Text("Cancel", color = onSurfaceVariant, fontSize = 14.sp)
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
    referenceNumber: String,
    customerName: String,
    customerPhone: String,
    amount: Double,
    serviceFee: Double,
    transactionType: String,
    dateTime: String,
    savedDateTime: String,
    walletType: String,
    accountNumber: String,
    status: String,
    storeName: String,
    discountPercent: Double,
    originalFee: Double,
    isPrinting: Boolean,
    hasSignature: Boolean,
    signatureBitmap: Bitmap? = null,
    signatureLocked: Boolean = false,
    hasIdPicture: Boolean = false,
    idPictureBitmap: Bitmap? = null,
    idPictureLocked: Boolean = false,
    hideCustomerPhone: Boolean = false,
    onBackClick: () -> Unit,
    onPrintClick: () -> Unit,
    onSignatureClick: () -> Unit,
    onIdPictureClick: () -> Unit
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline
    val outlineVariantColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant

    val isCashIn = transactionType == "cash-in"
    val statusColor = when (status.lowercase()) {
        "completed" -> Color(0xFF28A745)
        "pending" -> Color(0xFFFFC107)
        "failed" -> Color(0xFFDC3545)
        else -> Color(0xFF6C757D)
    }

    val totalAmount = amount + serviceFee
    val hasDiscount = discountPercent > 0 && originalFee > 0

    val hasValidDate = dateTime.isNotEmpty() &&
            dateTime != "No date available" &&
            !dateTime.startsWith("No date")

    val formattedDate = remember(dateTime) {
        if (dateTime.isNotEmpty()) formatDateTime(dateTime) else ""
    }

    val formattedSavedDate = remember(savedDateTime) {
        formatDateTime(savedDateTime)
    }

    val cleanPhone = remember(customerPhone) {
        customerPhone.replace(" ", "").replace("-", "").trim()
    }

    val shouldShowPhone = cleanPhone.isNotEmpty() && !hideCustomerPhone

    val canPrint = hasSignature && !isPrinting

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Text("Transaction Details", fontWeight = FontWeight.Bold, color = onPrimaryColor)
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
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(backgroundColor)
                .verticalScroll(rememberScrollState())
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = surfaceVariantColor
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Store",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        storeName.takeIf { it.isNotEmpty() } ?: "MyStore",
                        style = MaterialTheme.typography.titleLarge,
                        color = primaryColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = surfaceColor),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (isCashIn) "Cash In" else "Cash Out",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828)
                                )
                            }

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

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                "REF:",
                                style = MaterialTheme.typography.bodySmall,
                                color = primaryColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(44.dp)
                            )
                            Text(
                                text = referenceNumber,
                                style = MaterialTheme.typography.bodyMedium,
                                color = primaryColor,
                                fontWeight = FontWeight.Bold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (hasValidDate && formattedDate.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(surfaceVariantColor, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.DateRange,
                                    contentDescription = null,
                                    tint = primaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Receipt Date: $formattedDate",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurfaceColor,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Amount", style = MaterialTheme.typography.bodyMedium, color = onSurfaceVariant)
                            Text(
                                currencyFormat.format(amount),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = onSurfaceColor
                            )
                        }

                        if (serviceFee > 0 || hasDiscount) {
                            Spacer(modifier = Modifier.height(4.dp))

                            if (hasDiscount) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Original Fee", style = MaterialTheme.typography.bodyMedium, color = onSurfaceVariant)
                                    Text(currencyFormat.format(originalFee), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC62828))
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Discount", style = MaterialTheme.typography.bodyMedium, color = onSurfaceVariant)
                                    Text(
                                        "${String.format(Locale.US, "%.0f", discountPercent)}% (-${currencyFormat.format(originalFee - serviceFee)})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF2E7D32)
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (discountPercent >= 100) "Service Fee (100% off)"
                                        else "Service Fee (After Discount)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = onSurfaceColor
                                    )
                                    Text(
                                        currencyFormat.format(serviceFee),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2E7D32)
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Service Fee", style = MaterialTheme.typography.bodyMedium, color = onSurfaceVariant)
                                    Text(currencyFormat.format(serviceFee), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = primaryColor)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            HorizontalDivider(color = outlineVariantColor, modifier = Modifier.padding(vertical = 4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Total Amount", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = onSurfaceColor)
                                Text(currencyFormat.format(totalAmount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                            }
                            HorizontalDivider(color = outlineVariantColor, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = surfaceColor),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Customer Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = onSurfaceColor)
                        Spacer(modifier = Modifier.height(12.dp))
                        DetailRow2("Name", if (customerName.isNotEmpty()) customerName else "Unknown Customer")
                        if (shouldShowPhone) {
                            DetailRow2("Phone", cleanPhone)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !idPictureLocked) { onIdPictureClick() },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = surfaceColor),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Badge, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
                                Text("CUSTOMER ID", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = onSurfaceColor, fontSize = 14.sp)
                                if (hasIdPicture) {
                                    Surface(shape = CircleShape, color = Color(0xFF2E7D32).copy(alpha = 0.15f), modifier = Modifier.size(24.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                                        }
                                    }
                                } else {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), modifier = Modifier.size(24.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }

                            if (!idPictureLocked) {
                                Icon(
                                    if (hasIdPicture) Icons.Default.CameraAlt else Icons.Default.AddAPhoto,
                                    contentDescription = "Capture ID",
                                    tint = primaryColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (hasIdPicture && idPictureBitmap != null) {
                            Image(
                                bitmap = idPictureBitmap.asImageBitmap(),
                                contentDescription = "Customer ID",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1.586f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        width = 1.dp,
                                        color = outlineColor,
                                        shape = RoundedCornerShape(8.dp)
                                    ),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1.586f)
                                    .background(surfaceVariantColor, RoundedCornerShape(8.dp))
                                    .border(
                                        width = 1.dp,
                                        color = primaryColor.copy(alpha = 0.3f),
                                        shape = RoundedCornerShape(8.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.AddAPhoto, contentDescription = null, tint = primaryColor, modifier = Modifier.size(36.dp))
                                    Text("Tap to capture ID", color = primaryColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        if (hasIdPicture) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "ID picture confirmed — cannot be changed",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF2E7D32),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (!hasSignature) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        } else surfaceColor
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "CUSTOMER SIGNATURE",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!hasSignature) MaterialTheme.colorScheme.error else onSurfaceColor,
                                    fontSize = 14.sp
                                )
                                if (hasSignature) {
                                    Surface(shape = CircleShape, color = Color(0xFF2E7D32).copy(alpha = 0.15f), modifier = Modifier.size(24.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                                        }
                                    }
                                } else {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f), modifier = Modifier.size(24.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.PriorityHigh, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }

                            if (!hasSignature && !signatureLocked) {
                                TextButton(
                                    onClick = onSignatureClick,
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Add Signature", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (hasSignature && signatureBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(150.dp)
                                    .background(surfaceVariantColor, RoundedCornerShape(8.dp))
                                    .border(1.dp, outlineColor, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = signatureBitmap.asImageBitmap(),
                                    contentDescription = "Customer Signature",
                                    modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(4.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Signature confirmed — cannot be changed",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF2E7D32),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .border(
                                        width = 1.5.dp,
                                        color = MaterialTheme.colorScheme.error,
                                        shape = RoundedCornerShape(8.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Text(
                                        "Signature required",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "This signature is required before printing the receipt.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = surfaceVariantColor
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            "Store Owner Information",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = onSurfaceColor
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        DetailRow2("Store", storeName.takeIf { it.isNotEmpty() } ?: "MyStore")
                        DetailRow2("Wallet", walletType)
                        DetailRow2("Account", accountNumber.takeIf { it.isNotEmpty() } ?: "N/A")
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = outlineVariantColor)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, tint = primaryColor, modifier = Modifier.size(16.dp))
                            Text(
                                "Saved: $formattedSavedDate",
                                style = MaterialTheme.typography.bodySmall,
                                color = primaryColor,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        HorizontalDivider(color = outlineVariantColor)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "This transaction is saved under this wallet and account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = onPrintClick,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(12.dp),
                    enabled = canPrint,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primaryColor,
                        contentColor = onPrimaryColor,
                        disabledContainerColor = outlineColor.copy(alpha = 0.3f),
                        disabledContentColor = onSurfaceVariant
                    )
                ) {
                    if (isPrinting) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = onPrimaryColor)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Printing...")
                    } else {
                        Icon(Icons.Default.Print, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (hasSignature) "Print Receipt" else "Signature Required to Print")
                    }
                }

                if (!hasSignature) {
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

                OutlinedButton(
                    onClick = onBackClick,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = onSurfaceColor
                    ),
                    border = BorderStroke(1.dp, outlineColor)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Back")
                }

                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

// ============================================================
// PRINT PREVIEW DIALOG
// ============================================================

@Composable
fun PrintPreviewDialog(
    referenceNumber: String,
    customerName: String,
    customerPhone: String,
    amount: Double,
    serviceFee: Double,
    transactionType: String,
    dateTime: String,
    walletType: String,
    accountNumber: String,
    status: String,
    storeName: String,
    discountPercent: Double,
    originalFee: Double,
    hasSignature: Boolean,
    signatureBitmap: Bitmap? = null,
    hideCustomerPhone: Boolean = false,
    onPrint: () -> Unit,
    onCancel: () -> Unit,
    isPrinting: Boolean
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH")) }
    val lineWidth = 32

    val isCashIn = transactionType == "cash-in"
    val total = if (isCashIn) amount else amount + serviceFee
    val hasDiscount = discountPercent > 0 && originalFee > 0

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant

    val previewBg = Color.White
    val previewBorder = Color(0xFFE0E0E0)
    val previewTextColor = Color(0xFF212121)
    val previewMutedColor = Color(0xFF757575)

    val printedDate = remember {
        val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
        val dateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
        dateFormat.timeZone = phTimeZone
        dateFormat.format(Date())
    }

    val transactionDate = remember(dateTime) {
        if (dateTime.isNotEmpty() && dateTime != "No date available" && !dateTime.startsWith("No date")) {
            formatDateTime(dateTime)
        } else ""
    }

    val hasValidTransactionDate = transactionDate.isNotEmpty()
    val cleanPhone = remember(customerPhone) {
        customerPhone.replace(" ", "").replace("-", "").trim()
    }

    val shouldShowPhone = cleanPhone.isNotEmpty() && !hideCustomerPhone

    val shortStoreName = if (storeName.length > 18) storeName.take(18) + "..." else storeName

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(700.dp).padding(8.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = primaryColor.copy(alpha = 0.15f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Print, contentDescription = null, tint = primaryColor, modifier = Modifier.size(20.dp))
                    }
                }
                Column {
                    Text(
                        "Print Preview",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        "Review before printing",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .background(surfaceVariantColor, RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(previewBg, RoundedCornerShape(4.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .border(1.dp, previewBorder, RoundedCornerShape(4.dp))
                ) {
                    Text(
                        shortStoreName.uppercase(),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 14.sp,
                        color = previewTextColor
                    )
                    Text(
                        "=".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 10.sp,
                        color = previewMutedColor
                    )
                    Text(
                        "Printed: $printedDate",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = previewMutedColor,
                        fontSize = 9.sp
                    )
                    Text(
                        "=".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 10.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        if (isCashIn) "CASH IN" else "CASH OUT",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = if (isCashIn) Color(0xFF2E7D32) else Color(0xFFC62828),
                        fontSize = 13.sp
                    )
                    Text(
                        "-".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 8.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                "Ref:",
                                style = MaterialTheme.typography.bodySmall,
                                color = previewMutedColor,
                                fontSize = 10.sp,
                                modifier = Modifier.width(60.dp)
                            )
                            Text(
                                text = referenceNumber,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = previewTextColor,
                                modifier = Modifier.weight(1f).padding(start = 4.dp),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                "Customer:",
                                style = MaterialTheme.typography.bodySmall,
                                color = previewMutedColor,
                                fontSize = 10.sp,
                                modifier = Modifier.width(60.dp)
                            )
                            Text(
                                text = customerName.takeIf { it.isNotEmpty() } ?: "N/A",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 10.sp,
                                color = previewTextColor,
                                modifier = Modifier.weight(1f).padding(start = 4.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (shouldShowPhone) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    "Phone:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    text = cleanPhone,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    color = previewTextColor,
                                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (hasValidTransactionDate) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    "Date:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    text = transactionDate,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    color = previewTextColor,
                                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "-".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 8.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                            Text(
                                "Amount:",
                                style = MaterialTheme.typography.bodySmall,
                                color = previewMutedColor,
                                fontSize = 10.sp,
                                modifier = Modifier.width(60.dp)
                            )
                            Text(
                                currencyFormat.format(amount),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = previewTextColor,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }

                        if (hasDiscount) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                Text(
                                    "Original Fee:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    currencyFormat.format(originalFee),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    color = previewTextColor,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                Text(
                                    "Discount:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    "${String.format(Locale.US, "%.0f", discountPercent)}% (-${currencyFormat.format(originalFee - serviceFee)})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF2E7D32),
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                Text(
                                    if (discountPercent >= 100) "Fee (100% off):" else "Fee:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    currencyFormat.format(serviceFee),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF2E7D32),
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                        } else if (serviceFee > 0) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                Text(
                                    "Fee:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = previewMutedColor,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(60.dp)
                                )
                                Text(
                                    currencyFormat.format(serviceFee),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    color = previewTextColor,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "-".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 8.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        Text(
                            "TOTAL:",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = previewTextColor,
                            modifier = Modifier.width(60.dp)
                        )
                        Text(
                            currencyFormat.format(total),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1A73E8),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    if (hasSignature && signatureBitmap != null) {
                        Text(
                            "-".repeat(lineWidth),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                            fontSize = 10.sp,
                            color = previewMutedColor
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            "CUSTOMER SIGNATURE",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                            fontSize = 10.sp,
                            color = Color(0xFF1A237E)
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .background(previewBg)
                                .border(1.dp, previewBorder, RoundedCornerShape(4.dp))
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = signatureBitmap.asImageBitmap(),
                                contentDescription = "Customer Signature",
                                modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    Text(
                        "=".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 10.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        "STORE OWNER",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        color = Color(0xFF1A237E),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        Text(
                            "Wallet:",
                            style = MaterialTheme.typography.bodySmall,
                            color = previewMutedColor,
                            fontSize = 10.sp,
                            modifier = Modifier.width(60.dp)
                        )
                        Text(
                            walletType,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = previewTextColor,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            "Account:",
                            style = MaterialTheme.typography.bodySmall,
                            color = previewMutedColor,
                            fontSize = 10.sp,
                            modifier = Modifier.width(60.dp)
                        )
                        Text(
                            text = accountNumber.takeIf { it.isNotEmpty() } ?: "N/A",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 10.sp,
                            color = previewTextColor,
                            modifier = Modifier.weight(1f).padding(start = 4.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            "Store:",
                            style = MaterialTheme.typography.bodySmall,
                            color = previewMutedColor,
                            fontSize = 10.sp,
                            modifier = Modifier.width(60.dp)
                        )
                        Text(
                            text = shortStoreName,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp,
                            color = previewTextColor,
                            modifier = Modifier.weight(1f).padding(start = 4.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        "=".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 10.sp,
                        color = previewMutedColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        "Thank you!",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 14.sp,
                        color = Color(0xFF1A237E)
                    )
                    Text(
                        "Visit again.",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = previewMutedColor,
                        fontSize = 12.sp
                    )
                    Text(
                        "=".repeat(lineWidth),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 10.sp,
                        color = previewMutedColor
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onPrint,
                enabled = !isPrinting,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = onPrimaryColor
                ),
                modifier = Modifier.width(120.dp).height(44.dp)
            ) {
                if (isPrinting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = onPrimaryColor)
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Print", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.height(44.dp).padding(horizontal = 16.dp)
            ) {
                Text("Cancel", color = onSurfaceVariant, fontSize = 14.sp)
            }
        }
    )
}

// ============================================================
// DETAIL ROW
// ============================================================

@Composable
fun DetailRow2(label: String, value: String) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(80.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = onSurfaceColor,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ============================================================
// PRINTER SELECTION DIALOG
// ============================================================

@Composable
fun PrinterSelectionDialog(
    pairedDevices: List<BluetoothDevice>,
    isPrinting: Boolean,
    onDeviceSelected: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    getDeviceName: (BluetoothDevice) -> String,
    getDeviceAddress: (BluetoothDevice) -> String
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineVariantColor = MaterialTheme.colorScheme.outlineVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(16.dp),
        title = {
            Text(
                "Select Printer",
                fontSize = 14.sp,
                color = onSurfaceColor,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (isPrinting) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        color = primaryColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Printing receipt...", color = onSurfaceVariant, fontSize = 12.sp)
                }
            } else if (pairedDevices.isEmpty()) {
                Column {
                    Text(
                        "No paired Bluetooth devices found.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Please pair a thermal printer in your device settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                        Text("Refresh", fontSize = 12.sp, color = primaryColor)
                    }
                }
            } else {
                Column {
                    Text(
                        "Select a Bluetooth printer:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.sp,
                        color = onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    pairedDevices.forEach { device ->
                        TextButton(
                            onClick = { onDeviceSelected(getDeviceAddress(device)) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${getDeviceName(device)}",
                                    fontSize = 12.sp,
                                    color = onSurfaceColor
                                )
                                Text(
                                    getDeviceAddress(device),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = onSurfaceVariant,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        HorizontalDivider(color = outlineVariantColor)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", fontSize = 12.sp, color = onSurfaceVariant)
            }
        },
        dismissButton = null
    )
}