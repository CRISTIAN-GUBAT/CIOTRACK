package com.ciotrack.utils

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresPermission
import com.ciotrack.data.models.TransactionResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*

class ReceiptPrinter(private val context: Context) {

    companion object {
        private const val TAG = "ReceiptPrinter"
        private const val LINE_WIDTH = 32
        private const val PREFS_NAME = "ReceiptPrinterPrefs"
        private const val KEY_LAST_DEVICE_ADDRESS = "last_device_address"
        private const val KEY_LAST_DEVICE_NAME = "last_device_name"

        private const val ESC = 0x1B
        private const val GS = 0x1D
        private const val LF = 0x0A

        private fun cmd(vararg bytes: Int): ByteArray = bytes.map { it.toByte() }.toByteArray()

        private val RESET = cmd(ESC, 0x40)
        private val BOLD_ON = cmd(ESC, 0x45, 0x01)
        private val BOLD_OFF = cmd(ESC, 0x45, 0x00)
        private val ALIGN_CENTER = cmd(ESC, 0x61, 0x01)
        private val ALIGN_LEFT = cmd(ESC, 0x61, 0x00)
        private val ALIGN_RIGHT = cmd(ESC, 0x61, 0x02)
        private val FONT_SIZE_NORMAL = cmd(GS, 0x21, 0x00)
        private val FONT_SIZE_DOUBLE = cmd(GS, 0x21, 0x11)
        private val CUT_PAPER = cmd(GS, 0x56, 0x01)
        private val LINE_FEED = cmd(LF)
        private val SELECT_CHARACTER_TABLE = cmd(ESC, 0x74, 0x10)
    }

    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var isConnected = false
    private var connectedDeviceAddress: String? = null

    class PrinterConnectionException(
        message: String,
        val reason: PrinterErrorReason
    ) : Exception(message)

    enum class PrinterErrorReason {
        BLUETOOTH_NOT_SUPPORTED,
        BLUETOOTH_OFF,
        PERMISSION_DENIED,
        DEVICE_NOT_PAIRED,
        PRINTER_OFF_OR_UNREACHABLE,
        CONNECTION_FAILED,
        UNKNOWN
    }

    // ============================================================
    // SHARED PRECONDITIONS
    // ============================================================

    private fun getPrinterNotReadyError(): PrinterConnectionException? {
        if (!isBluetoothSupported()) {
            return PrinterConnectionException(
                "Bluetooth is not supported on this device",
                PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED
            )
        }
        if (!isBluetoothEnabled()) {
            return PrinterConnectionException(
                "Bluetooth is OFF. Please turn on Bluetooth to print.",
                PrinterErrorReason.BLUETOOTH_OFF
            )
        }
        if (!isConnected || bluetoothSocket == null) {
            return PrinterConnectionException(
                "Not connected to printer. Please connect first.",
                PrinterErrorReason.CONNECTION_FAILED
            )
        }
        return null
    }

    // ============================================================
    // DEVICE PREFERENCES
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    fun saveLastDevice(address: String, name: String) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_LAST_DEVICE_ADDRESS, address)
                .putString(KEY_LAST_DEVICE_NAME, name)
                .apply()
            Log.d(TAG, "Saved last device: $name ($address)")
        } catch (e: Throwable) {
            Log.e(TAG, "Error saving last device: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun getLastDeviceAddress(): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_LAST_DEVICE_ADDRESS, null)
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting last device address: ${e.message}")
            null
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun getLastDeviceName(): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_LAST_DEVICE_NAME, null)
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting last device name: ${e.message}")
            null
        }
    }

    fun hasSavedPrinter(): Boolean {
        return !getLastDeviceAddress().isNullOrEmpty()
    }

    // ============================================================
    // BLUETOOTH STATE
    // ============================================================

    fun isBluetoothSupported(): Boolean {
        return getBluetoothAdapter() != null
    }

    @Suppress("TooGenericExceptionCaught")
    fun isBluetoothEnabled(): Boolean {
        return try {
            val adapter = getBluetoothAdapter()
            adapter?.isEnabled == true
        } catch (e: SecurityException) {
            Log.e(TAG, "Security exception checking Bluetooth state: ${e.message}")
            false
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking Bluetooth state: ${e.message}")
            false
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    @Suppress("TooGenericExceptionCaught")
    fun isDeviceStillPaired(deviceAddress: String): Boolean {
        if (!hasBluetoothPermission()) return false

        return try {
            val adapter = getBluetoothAdapter() ?: return false
            if (!adapter.isEnabled) return false

            adapter.bondedDevices?.any { it.address == deviceAddress } == true
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking paired status: ${e.message}")
            false
        }
    }

    fun getBluetoothStateMessage(): String {
        return when {
            !isBluetoothSupported() -> "Bluetooth is not supported on this device"
            !isBluetoothEnabled() -> "Bluetooth is OFF. Please turn on Bluetooth to print."
            !hasBluetoothPermission() -> "Bluetooth permission not granted"
            else -> "Bluetooth is ready"
        }
    }

    fun canPrint(): Boolean {
        return isBluetoothSupported() && isBluetoothEnabled() && hasBluetoothPermission()
    }

    // ============================================================
    // PERMISSIONS
    // ============================================================

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasBluetoothScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED
        }
    }

    @Suppress("DEPRECATION", "TooGenericExceptionCaught")
    private fun getBluetoothAdapter(): BluetoothAdapter? {
        return try {
            BluetoothAdapter.getDefaultAdapter()
        } catch (e: SecurityException) {
            Log.e(TAG, "Security exception getting Bluetooth adapter: ${e.message}")
            null
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting Bluetooth adapter: ${e.message}")
            null
        }
    }

    fun getPairedDevices(): List<BluetoothDevice> {
        if (!hasBluetoothConnectPermission()) {
            Log.e(TAG, "Bluetooth CONNECT permission not granted")
            return emptyList()
        }

        val adapter = getBluetoothAdapter()
        return if (adapter != null && adapter.isEnabled) {
            try {
                adapter.bondedDevices?.toList() ?: emptyList()
            } catch (e: SecurityException) {
                Log.e(TAG, "Security exception getting paired devices: ${e.message}")
                emptyList()
            }
        } else {
            emptyList()
        }
    }

    // ============================================================
    // CONNECTION
    // ============================================================

    suspend fun connectToDevice(deviceAddress: String): Result<Boolean> =
        withContext(Dispatchers.IO) { connectToDeviceInternal(deviceAddress) }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun connectToDeviceInternal(deviceAddress: String): Result<Boolean> {
        disconnect()

        validateConnectionPrerequisites(deviceAddress)?.let { return Result.failure(it) }

        val bluetoothAdapter = getBluetoothAdapter()
            ?: return Result.failure(
                PrinterConnectionException(
                    "Bluetooth is not supported on this device",
                    PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED
                )
            )

        val device = resolveRemoteDevice(bluetoothAdapter, deviceAddress)
            ?: return Result.failure(
                PrinterConnectionException(
                    "Invalid device address",
                    PrinterErrorReason.UNKNOWN
                )
            )

        return try {
            openSocketAndFinalize(bluetoothAdapter, device, deviceAddress)
        } catch (e: IOException) {
            Log.e(TAG, "Connection error: ${e.message}")
            isConnected = false
            Result.failure(
                PrinterConnectionException(
                    "Connection error: ${e.message}",
                    PrinterErrorReason.CONNECTION_FAILED
                )
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "Security error: ${e.message}")
            isConnected = false
            Result.failure(
                PrinterConnectionException(
                    "Security error: ${e.message}",
                    PrinterErrorReason.PERMISSION_DENIED
                )
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Connection error: ${e.message}")
            isConnected = false
            Result.failure(
                PrinterConnectionException(
                    "Connection error: ${e.message}",
                    PrinterErrorReason.UNKNOWN
                )
            )
        }
    }

    /**
     * Runs the pre-connection checks (permissions, Bluetooth enabled, device paired).
     * Returns a [PrinterConnectionException] if any check fails, or null if all pass.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun validateConnectionPrerequisites(deviceAddress: String): PrinterConnectionException? {
        if (!hasBluetoothPermission()) {
            return PrinterConnectionException(
                "Bluetooth permission not granted",
                PrinterErrorReason.PERMISSION_DENIED
            )
        }

        val bluetoothAdapter = getBluetoothAdapter()
            ?: return PrinterConnectionException(
                "Bluetooth is not supported on this device",
                PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED
            )

        if (!bluetoothAdapter.isEnabled) {
            return PrinterConnectionException(
                "Bluetooth is OFF. Please turn on Bluetooth.",
                PrinterErrorReason.BLUETOOTH_OFF
            )
        }

        val isPaired = try {
            bluetoothAdapter.bondedDevices?.any { it.address == deviceAddress } == true
        } catch (e: SecurityException) {
            false
        }

        if (!isPaired) {
            Log.w(TAG, "Device $deviceAddress is no longer in paired list")
            return PrinterConnectionException(
                "Printer not found. Please make sure the printer is turned ON and paired.",
                PrinterErrorReason.DEVICE_NOT_PAIRED
            )
        }

        return null
    }

    /**
     * Resolves a [BluetoothDevice] from its address, returning null on any failure.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun resolveRemoteDevice(
        bluetoothAdapter: BluetoothAdapter,
        deviceAddress: String
    ): BluetoothDevice? {
        return try {
            bluetoothAdapter.getRemoteDevice(deviceAddress)
        } catch (e: Throwable) {
            Log.e(TAG, "Invalid device address: ${e.message}")
            null
        }
    }

    /**
     * Creates the RFCOMM socket, connects, sets up the output stream and initializes the printer.
     * Throws on connection failure so the caller can map the exception to a typed result.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun openSocketAndFinalize(
        bluetoothAdapter: BluetoothAdapter,
        device: BluetoothDevice,
        deviceAddress: String
    ): Result<Boolean> {
        val deviceName = try { device.name } catch (e: SecurityException) { "Unknown" }
        Log.d(TAG, "Connecting to device: $deviceName ($deviceAddress)")

        bluetoothSocket = try {
            device.createRfcommSocketToServiceRecord(
                UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
            )
        } catch (e: Throwable) {
            return Result.failure(
                PrinterConnectionException(
                    "Failed to create socket: ${e.message}",
                    PrinterErrorReason.UNKNOWN
                )
            )
        }

        try {
            cancelDiscoveryIfAllowed(bluetoothAdapter)
        } catch (e: Throwable) {
            Log.w(TAG, "Could not cancel discovery (non-fatal): ${e.message}")
        }

        try {
            bluetoothSocket?.connect()
        } catch (e: IOException) {
            bluetoothSocket?.close()
            bluetoothSocket = null
            Log.e(TAG, "Connection failed: ${e.message}")
            return Result.failure(
                PrinterConnectionException(
                    "Cannot connect to printer. Please make sure the printer is turned ON, in range, and not connected to another device.",
                    PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE
                )
            )
        }

        outputStream = bluetoothSocket?.outputStream
        isConnected = true
        connectedDeviceAddress = deviceAddress
        saveLastDevice(deviceAddress, deviceName)

        Log.d(TAG, "Successfully connected to printer")
        initPrinter()

        return Result.success(true)
    }

    suspend fun connectToLastDevice(): Result<Boolean> =
        withContext(Dispatchers.IO) { connectToLastDeviceInternal() }

    private suspend fun connectToLastDeviceInternal(): Result<Boolean> {
        val lastAddress = getLastDeviceAddress()
        if (lastAddress.isNullOrEmpty()) {
            return Result.failure(
                PrinterConnectionException(
                    "No saved printer found. Please select a printer first.",
                    PrinterErrorReason.DEVICE_NOT_PAIRED
                )
            )
        }
        return connectToDeviceInternal(lastAddress)
    }

    @Suppress("MissingPermission", "TooGenericExceptionCaught")
    private fun cancelDiscoveryIfAllowed(bluetoothAdapter: BluetoothAdapter) {
        try {
            val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                hasBluetoothScanPermission()
            } else {
                hasBluetoothPermission()
            }

            if (hasPermission) {
                bluetoothAdapter.cancelDiscovery()
                Log.d(TAG, "Discovery cancelled successfully")
            } else {
                Log.w(TAG, "Cannot cancel discovery - permission not granted")
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Security exception during cancelDiscovery: ${e.message}")
        } catch (e: Throwable) {
            Log.w(TAG, "Error during cancelDiscovery: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun initPrinter() {
        try {
            outputStream?.write(RESET)
            outputStream?.write(SELECT_CHARACTER_TABLE)
            outputStream?.write(LINE_FEED)
            outputStream?.flush()
            Log.d(TAG, "Printer initialized with character encoding and reset")
        } catch (e: Throwable) {
            Log.e(TAG, "Error initializing printer: ${e.message}")
        }
    }

    // ============================================================
    // PRINT RECEIPT
    // ============================================================

    suspend fun printReceipt(
        transaction: TransactionResponse,
        storeName: String,
        signatureBitmap: Bitmap? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        printReceiptInternal(transaction, storeName, signatureBitmap)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun printReceiptInternal(
        transaction: TransactionResponse,
        storeName: String,
        signatureBitmap: Bitmap?
    ): Result<Boolean> {
        return try {
            getPrinterNotReadyError()?.let { return Result.failure(it) }

            val output = outputStream ?: return Result.failure(
                PrinterConnectionException(
                    "Output stream is null",
                    PrinterErrorReason.CONNECTION_FAILED
                )
            )

            Log.d(TAG, "Printing receipt for transaction: ${transaction.reference_number}")
            writeReceiptBody(output, transaction, storeName, signatureBitmap)

            Log.d(TAG, "Receipt printed successfully")
            Result.success(true)
        } catch (e: IOException) {
            Log.e(TAG, "Print error: ${e.message}")
            isConnected = false
            Result.failure(
                PrinterConnectionException(
                    "Print error - printer disconnected: ${e.message}",
                    PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE
                )
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Print error: ${e.message}")
            Result.failure(
                PrinterConnectionException(
                    "Print error: ${e.message}",
                    PrinterErrorReason.UNKNOWN
                )
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun writeReceiptBody(
        output: OutputStream,
        transaction: TransactionResponse,
        storeName: String,
        signatureBitmap: Bitmap?
    ) {
        output.write(RESET)
        output.write(SELECT_CHARACTER_TABLE)
        output.flush()
        delay(50)

        printHeader(output, storeName)
        output.flush()
        delay(100)

        printTransactionDetails(output, transaction)
        output.flush()
        delay(100)

        printSeparator(output)
        output.flush()
        delay(100)

        if (signatureBitmap != null) {
            printSignatureSection(output, signatureBitmap)
            output.flush()
            delay(500)
        }

        printStoreOwnerInfo(output, transaction, storeName)
        output.flush()
        delay(100)

        printFooter(output)
        output.flush()
        delay(200)
    }

    // ============================================================
    // SECTION PRINTERS
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    private fun printHeader(output: OutputStream, storeName: String) {
        try {
            output.write(ALIGN_CENTER)
            output.write(FONT_SIZE_DOUBLE)
            output.write(BOLD_ON)
            val shortName = if (storeName.length > LINE_WIDTH - 4) storeName.take(LINE_WIDTH - 6) + ".." else storeName
            output.write("$shortName\n".toByteArray())
            output.write(BOLD_OFF)
            output.write(FONT_SIZE_NORMAL)

            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
            val dateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
            dateFormat.timeZone = phTimeZone
            val printDate = dateFormat.format(Date())
            output.write("Printed: $printDate\n".toByteArray())

            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)
            output.write(LINE_FEED)
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing header: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun printTransactionDetails(output: OutputStream, transaction: TransactionResponse) {
        try {
            output.write(ALIGN_LEFT)
            output.write(FONT_SIZE_NORMAL)

            output.write(BOLD_ON)
            val type = if (transaction.transaction_type == "cash-in") "CASH IN" else "CASH OUT"
            output.write("$type\n".toByteArray())
            output.write(BOLD_OFF)

            output.write("-".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            output.write("Ref: ".toByteArray())
            output.write(BOLD_ON)
            val shortRef = if (transaction.reference_number.length > 14) transaction.reference_number.take(14) else transaction.reference_number
            output.write("$shortRef\n".toByteArray())
            output.write(BOLD_OFF)

            output.write("Customer: ".toByteArray())
            output.write(BOLD_ON)
            val shortName = transaction.customer_name?.take(16) ?: "N/A"
            output.write("$shortName\n".toByteArray())
            output.write(BOLD_OFF)

            if (!transaction.customer_phone.isNullOrEmpty()) {
                val shortPhone = if (transaction.customer_phone.length > 13) transaction.customer_phone.take(13) else transaction.customer_phone
                output.write("Phone: $shortPhone\n".toByteArray())
            }

            val receiptDate = parseTransactionDateForPrinting(transaction.date_time)
            if (receiptDate != null) {
                output.write("Date: $receiptDate\n".toByteArray())
            }

            output.write("-".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            printAmountFeeDiscountRows(output, transaction)

            output.write("-".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            output.write(ALIGN_RIGHT)
            output.write(BOLD_ON)
            val total = transaction.amount + transaction.service_fee
            output.write(String.format(Locale.US, "TOTAL: PHP %,.2f\n", total).toByteArray())
            output.write(BOLD_OFF)

            output.write(LINE_FEED)
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing transaction details: ${e.message}")
        }
    }

    private fun parseTransactionDateForPrinting(dateTimeStr: String?): String? {
        if (dateTimeStr.isNullOrEmpty() ||
            dateTimeStr == "No date available" ||
            dateTimeStr.startsWith("No date")) {
            return null
        }
        return try {
            var cleaned = dateTimeStr
                .replace("TT", "T")
                .replace("Z", "")
                .replace("+00:00", "")
                .replace("+00", "")
                .replace("+08:00", "")
                .replace("+08", "")
                .replace(Regex("\\+\\d{2}:\\d{2}"), "")
                .replace(Regex("\\+\\d{2}"), "")
                .trim()

            val timePattern = Regex("T(\\d{1,2}):(\\d{2}):(\\d{2})")
            cleaned = timePattern.replace(cleaned) { matchResult ->
                val hour = matchResult.groupValues[1].padStart(2, '0')
                val minute = matchResult.groupValues[2]
                val second = matchResult.groupValues[3]
                "T$hour:$minute:$second"
            }

            if (cleaned.length < 10) return null

            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            isoFormat.timeZone = TimeZone.getTimeZone("UTC")
            val parsedDate = isoFormat.parse(cleaned) ?: return null

            val displayDateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
            displayDateFormat.timeZone = TimeZone.getTimeZone("Asia/Manila")
            displayDateFormat.format(parsedDate)
        } catch (_: Throwable) {
            null
        }
    }

    private fun printAmountFeeDiscountRows(output: OutputStream, transaction: TransactionResponse) {
        output.write(ALIGN_LEFT)
        output.write("Amount: ".toByteArray())
        output.write(ALIGN_RIGHT)
        output.write(BOLD_ON)
        output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.amount).toByteArray())
        output.write(BOLD_OFF)

        val hasDiscount = transaction.discount_percent > 0 && transaction.original_fee > 0

        if (hasDiscount) {
            output.write(ALIGN_LEFT)
            output.write("Original Fee: ".toByteArray())
            output.write(ALIGN_RIGHT)
            output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.original_fee).toByteArray())

            val discountAmount = (transaction.original_fee - transaction.service_fee).coerceAtLeast(0.0)
            output.write(ALIGN_LEFT)
            output.write("Discount: ".toByteArray())
            output.write(ALIGN_RIGHT)
            output.write(BOLD_ON)
            output.write(String.format(Locale.US, "%.0f%% (-PHP %,.2f)\n",
                transaction.discount_percent, discountAmount).toByteArray())
            output.write(BOLD_OFF)

            val isFullDiscount = transaction.discount_percent >= 100.0 || transaction.service_fee <= 0.0
            output.write(ALIGN_LEFT)
            output.write((if (isFullDiscount) "Fee (100% off): " else "Service Fee: ").toByteArray())
            output.write(ALIGN_RIGHT)
            output.write(BOLD_ON)
            output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.service_fee).toByteArray())
            output.write(BOLD_OFF)
        } else if (transaction.service_fee > 0) {
            output.write(ALIGN_LEFT)
            output.write("Fee: ".toByteArray())
            output.write(ALIGN_RIGHT)
            output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.service_fee).toByteArray())
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun printSeparator(output: OutputStream) {
        try {
            output.write(ALIGN_CENTER)
            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)
            output.write(LINE_FEED)
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing separator: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun printStoreOwnerInfo(output: OutputStream, transaction: TransactionResponse, storeName: String) {
        try {
            output.write(ALIGN_CENTER)
            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            output.write(ALIGN_LEFT)
            output.write(FONT_SIZE_NORMAL)

            output.write(BOLD_ON)
            output.write("STORE OWNER\n".toByteArray())
            output.write(BOLD_OFF)

            output.write("Store: ".toByteArray())
            output.write(BOLD_ON)
            val shortStore = if (storeName.length > 15) storeName.take(15) + ".." else storeName
            output.write("$shortStore\n".toByteArray())
            output.write(BOLD_OFF)

            output.write("Wallet: ".toByteArray())
            output.write(BOLD_ON)
            output.write("${transaction.wallet_type}\n".toByteArray())
            output.write(BOLD_OFF)

            output.write("Account: ".toByteArray())
            output.write(BOLD_ON)
            val shortAccount = if (transaction.account_id.length > 12) transaction.account_id.take(12) else transaction.account_id
            output.write("$shortAccount\n".toByteArray())
            output.write(BOLD_OFF)

            output.write(LINE_FEED)
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing store owner info: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun printFooter(output: OutputStream) {
        try {
            output.write(ALIGN_CENTER)
            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)
            output.write(LINE_FEED)

            output.write(FONT_SIZE_NORMAL)
            output.write(BOLD_ON)
            output.write("Thank you!\n".toByteArray())
            output.write(BOLD_OFF)
            output.write("Visit again.\n".toByteArray())

            output.write(LINE_FEED)
            output.write("=".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            output.write(LINE_FEED)
            output.write(LINE_FEED)

            output.write(CUT_PAPER)

            Log.d(TAG, "Footer printed with cut")
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing footer: ${e.message}")
        }
    }

    // ============================================================
    // SIGNATURE
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    private fun printSignatureSection(output: OutputStream, signatureBitmap: Bitmap) {
        try {
            output.write("-".repeat(LINE_WIDTH).toByteArray())
            output.write(LINE_FEED)

            output.write(ALIGN_CENTER)
            output.write(BOLD_ON)
            output.write("CUSTOMER SIGNATURE\n".toByteArray())
            output.write(BOLD_OFF)
            output.write(LINE_FEED)

            printSignatureImage(output, signatureBitmap)

            output.write(LINE_FEED)
            output.write(LINE_FEED)

            Log.d(TAG, "Signature printed successfully")
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing signature section: ${e.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun printSignatureImage(output: OutputStream, bitmap: Bitmap) {
        try {
            Log.d(TAG, "Original signature bitmap: ${bitmap.width}x${bitmap.height}")

            val finalBitmap = fitSignatureToPrinterWidth(bitmap)
            Log.d(TAG, "Final bitmap size: ${finalBitmap.width}x${finalBitmap.height}")

            val bwBitmap = thresholdToMonochrome(finalBitmap)
            val widthBytes = (bwBitmap.width + 7) / 8
            val height = bwBitmap.height

            Log.d(TAG, "Raster image: $widthBytes bytes wide, $height rows")

            sendRasterImageHeader(output, widthBytes, height)
            sendRasterImageRows(output, bwBitmap, widthBytes, height)

            output.flush()
            Thread.sleep(100)

            Log.d(TAG, "Signature image printed: ${bwBitmap.width}x${bwBitmap.height}, ${widthBytes} bytes/row")
        } catch (e: Throwable) {
            Log.e(TAG, "Error printing signature image: ${e.message}", e)
            writeSignatureFailedText(output)
        }
    }

    private fun fitSignatureToPrinterWidth(bitmap: Bitmap): Bitmap {
        val maxWidth = 320
        val maxHeight = 150

        var scaledBitmap = bitmap
        if (bitmap.width > maxWidth || bitmap.height > maxHeight) {
            val scale = minOf(maxWidth.toFloat() / bitmap.width, maxHeight.toFloat() / bitmap.height)
            val newWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val newHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
            scaledBitmap = Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
        }

        val adjustedWidth = ((scaledBitmap.width + 7) / 8) * 8
        return if (adjustedWidth != scaledBitmap.width) {
            Bitmap.createScaledBitmap(scaledBitmap, adjustedWidth, scaledBitmap.height, true)
        } else {
            scaledBitmap
        }
    }

    private fun thresholdToMonochrome(bitmap: Bitmap): Bitmap {
        val bwBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bwBitmap)
        canvas.drawColor(Color.WHITE)

        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = Color.alpha(pixel)
                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)
                val brightness = (red + green + blue) / 3

                if (alpha > 128 && brightness < 200) {
                    bwBitmap.setPixel(x, y, Color.BLACK)
                } else {
                    bwBitmap.setPixel(x, y, Color.WHITE)
                }
            }
        }
        return bwBitmap
    }

    private fun sendRasterImageHeader(output: OutputStream, widthBytes: Int, height: Int) {
        output.write(byteArrayOf(
            0x1D, 0x76, 0x30, 0x00,
            (widthBytes % 256).toByte(),
            (widthBytes / 256).toByte(),
            (height % 256).toByte(),
            (height / 256).toByte()
        ))
        output.flush()
        Thread.sleep(30)
    }

    private fun sendRasterImageRows(output: OutputStream, bwBitmap: Bitmap, widthBytes: Int, height: Int) {
        for (y in 0 until height) {
            val row = ByteArray(widthBytes)

            for (x in 0 until bwBitmap.width) {
                val pixel = bwBitmap.getPixel(x, y)
                val isBlack = Color.red(pixel) < 128

                if (isBlack) {
                    val byteIndex = x / 8
                    val bitIndex = 7 - (x % 8)
                    row[byteIndex] = (row[byteIndex].toInt() or (1 shl bitIndex)).toByte()
                }
            }

            output.write(row)

            if (y % 10 == 0) {
                output.flush()
                Thread.sleep(10)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun writeSignatureFailedText(output: OutputStream) {
        try {
            output.write(ALIGN_CENTER)
            output.write("✓ Customer Signed\n".toByteArray())
            output.flush()
        } catch (e: Throwable) {
            Log.e(TAG, "Fallback signature text failed: ${e.message}")
        }
    }

    // ============================================================
    // DISCONNECT
    // ============================================================

    @Suppress("TooGenericExceptionCaught")
    fun disconnect() {
        try {
            outputStream?.flush()
            outputStream?.close()
            bluetoothSocket?.close()
            Log.d(TAG, "Disconnected from printer")
        } catch (e: IOException) {
            Log.e(TAG, "Disconnect error: ${e.message}")
        } catch (e: Throwable) {
            Log.e(TAG, "Disconnect error: ${e.message}")
        } finally {
            outputStream = null
            bluetoothSocket = null
            isConnected = false
            connectedDeviceAddress = null
        }
    }

    fun isConnected(): Boolean = isConnected
    fun getConnectedDeviceAddress(): String? = connectedDeviceAddress

    // ============================================================
    // TEST PRINT
    // ============================================================

    @Suppress("unused")
    suspend fun testPrint(): Result<Boolean> =
        withContext(Dispatchers.IO) { testPrintInternal() }

    @Suppress("TooGenericExceptionCaught")
    private fun testPrintInternal(): Result<Boolean> {
        return try {
            getPrinterNotReadyError()?.let { return Result.failure(it) }

            val output = outputStream ?: return Result.failure(
                PrinterConnectionException(
                    "Output stream is null",
                    PrinterErrorReason.CONNECTION_FAILED
                )
            )

            writeTestPage(output)

            Result.success(true)
        } catch (e: Throwable) {
            Log.e(TAG, "Test print error: ${e.message}")
            isConnected = false
            Result.failure(e)
        }
    }

    private fun writeTestPage(output: OutputStream) {
        output.write(RESET)
        output.write(SELECT_CHARACTER_TABLE)

        output.write(ALIGN_CENTER)
        output.write(FONT_SIZE_DOUBLE)
        output.write(BOLD_ON)
        output.write("TEST\n".toByteArray())

        output.write(FONT_SIZE_NORMAL)
        output.write(BOLD_OFF)
        output.write("=".repeat(LINE_WIDTH).toByteArray())
        output.write(LINE_FEED)

        output.write("CIOTRACK\n".toByteArray())
        output.write("${SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date())}\n".toByteArray())
        output.write("=".repeat(LINE_WIDTH).toByteArray())
        output.write(LINE_FEED)

        output.write("Printer OK!\n".toByteArray())
        output.write(LINE_FEED)
        output.write(LINE_FEED)

        output.write(LINE_FEED)
        output.write(LINE_FEED)

        output.write(CUT_PAPER)

        output.flush()
    }
}