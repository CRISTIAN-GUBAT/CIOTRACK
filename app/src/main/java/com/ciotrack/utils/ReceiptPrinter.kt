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
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.*

// ============================================================
// ERROR TYPES
// ============================================================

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
// ESC/POS COMMAND CONSTANTS
// ============================================================

internal object EscPos {
    const val LINE_WIDTH = 32
    private const val ESC = 0x1B
    private const val GS = 0x1D
    private const val LF = 0x0A

    fun cmd(vararg bytes: Int): ByteArray = bytes.map { it.toByte() }.toByteArray()

    val RESET = cmd(ESC, 0x40)
    val BOLD_ON = cmd(ESC, 0x45, 0x01)
    val BOLD_OFF = cmd(ESC, 0x45, 0x00)
    val ALIGN_CENTER = cmd(ESC, 0x61, 0x01)
    val ALIGN_LEFT = cmd(ESC, 0x61, 0x00)
    val ALIGN_RIGHT = cmd(ESC, 0x61, 0x02)
    val FONT_SIZE_NORMAL = cmd(GS, 0x21, 0x00)
    val FONT_SIZE_DOUBLE = cmd(GS, 0x21, 0x11)
    val CUT_PAPER = cmd(GS, 0x56, 0x01)
    val LINE_FEED = cmd(LF)
    val SELECT_CHARACTER_TABLE = cmd(ESC, 0x74, 0x10)
}

// ============================================================
// PERMISSIONS / BLUETOOTH STATE
// ============================================================

private class BluetoothPermissionChecker(private val context: Context) {

    fun hasConnect(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        else context.checkSelfPermission(Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED

    fun hasScan(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        else context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED

    fun hasAll(): Boolean = hasConnect() && hasScan()
}

// ============================================================
// DATE PARSER
// ============================================================

private object ReceiptDateParser {
    fun parseForPrinting(dateTimeStr: String?): String? {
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
        } catch (_: ParseException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

// ============================================================
// SECTION FORMATTER
// ============================================================

private object ReceiptSectionFormatter {

    fun writeHeader(output: OutputStream, storeName: String) {
        try {
            output.write(EscPos.ALIGN_CENTER)
            output.write(EscPos.FONT_SIZE_DOUBLE)
            output.write(EscPos.BOLD_ON)
            val shortName = if (storeName.length > EscPos.LINE_WIDTH - 4)
                storeName.take(EscPos.LINE_WIDTH - 6) + ".." else storeName
            output.write("$shortName\n".toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write(EscPos.FONT_SIZE_NORMAL)

            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)

            val phTimeZone = TimeZone.getTimeZone("Asia/Manila")
            val dateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
            dateFormat.timeZone = phTimeZone
            output.write("Printed: ${dateFormat.format(Date())}\n".toByteArray())

            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
        } catch (e: IOException) {
            Log.e("ReceiptSectionFormatter", "Error printing header: ${e.message}")
        }
    }

    fun writeTransactionDetails(output: OutputStream, transaction: TransactionResponse) {
        try {
            output.write(EscPos.ALIGN_LEFT)
            output.write(EscPos.FONT_SIZE_NORMAL)
            output.write(EscPos.BOLD_ON)
            val type = if (transaction.transaction_type == "cash-in") "CASH IN" else "CASH OUT"
            output.write("$type\n".toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write("-".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)

            output.write("Ref: ".toByteArray())
            output.write(EscPos.BOLD_ON)
            output.write("${transaction.reference_number.take(14)}\n".toByteArray())
            output.write(EscPos.BOLD_OFF)

            output.write("Customer: ".toByteArray())
            output.write(EscPos.BOLD_ON)
            output.write("${transaction.customer_name?.take(16) ?: "N/A"}\n".toByteArray())
            output.write(EscPos.BOLD_OFF)

            if (!transaction.customer_phone.isNullOrEmpty()) {
                output.write("Phone: ${transaction.customer_phone.take(13)}\n".toByteArray())
            }

            ReceiptDateParser.parseForPrinting(transaction.date_time)?.let {
                output.write("Date: $it\n".toByteArray())
            }

            output.write("-".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)

            writeAmountFeeDiscountRows(output, transaction)

            output.write("-".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)

            output.write(EscPos.ALIGN_RIGHT)
            output.write(EscPos.BOLD_ON)
            output.write(String.format(Locale.US, "TOTAL: PHP %,.2f\n",
                transaction.amount + transaction.service_fee).toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write(EscPos.LINE_FEED)
        } catch (e: IOException) {
            Log.e("ReceiptSectionFormatter", "Error printing details: ${e.message}")
        }
    }

    private fun writeAmountFeeDiscountRows(output: OutputStream, transaction: TransactionResponse) {
        output.write(EscPos.ALIGN_LEFT)
        output.write("Amount: ".toByteArray())
        output.write(EscPos.ALIGN_RIGHT)
        output.write(EscPos.BOLD_ON)
        output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.amount).toByteArray())
        output.write(EscPos.BOLD_OFF)

        val hasDiscount = transaction.discount_percent > 0 && transaction.original_fee > 0
        if (hasDiscount) {
            writeDiscountRows(output, transaction)
        } else if (transaction.service_fee > 0) {
            output.write(EscPos.ALIGN_LEFT)
            output.write("Fee: ".toByteArray())
            output.write(EscPos.ALIGN_RIGHT)
            output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.service_fee).toByteArray())
        }
    }

    private fun writeDiscountRows(output: OutputStream, transaction: TransactionResponse) {
        output.write(EscPos.ALIGN_LEFT)
        output.write("Original Fee: ".toByteArray())
        output.write(EscPos.ALIGN_RIGHT)
        output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.original_fee).toByteArray())

        val discountAmount = (transaction.original_fee - transaction.service_fee).coerceAtLeast(0.0)
        output.write(EscPos.ALIGN_LEFT)
        output.write("Discount: ".toByteArray())
        output.write(EscPos.ALIGN_RIGHT)
        output.write(EscPos.BOLD_ON)
        output.write(String.format(Locale.US, "%.0f%% (-PHP %,.2f)\n",
            transaction.discount_percent, discountAmount).toByteArray())
        output.write(EscPos.BOLD_OFF)

        val isFullDiscount = transaction.discount_percent >= 100.0 || transaction.service_fee <= 0.0
        output.write(EscPos.ALIGN_LEFT)
        output.write((if (isFullDiscount) "Fee (100% off): " else "Service Fee: ").toByteArray())
        output.write(EscPos.ALIGN_RIGHT)
        output.write(EscPos.BOLD_ON)
        output.write(String.format(Locale.US, "PHP %,.2f\n", transaction.service_fee).toByteArray())
        output.write(EscPos.BOLD_OFF)
    }

    fun writeSeparator(output: OutputStream) {
        try {
            output.write(EscPos.ALIGN_CENTER)
            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
        } catch (e: IOException) {
            Log.e("ReceiptSectionFormatter", "Error printing separator: ${e.message}")
        }
    }

    fun writeStoreOwnerInfo(output: OutputStream, transaction: TransactionResponse, storeName: String) {
        try {
            output.write(EscPos.ALIGN_CENTER)
            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.ALIGN_LEFT)
            output.write(EscPos.FONT_SIZE_NORMAL)
            output.write(EscPos.BOLD_ON)
            output.write("STORE OWNER\n".toByteArray())
            output.write(EscPos.BOLD_OFF)

            output.write("Store: ".toByteArray())
            output.write(EscPos.BOLD_ON)
            output.write("${if (storeName.length > 15) storeName.take(15) + ".." else storeName}\n".toByteArray())
            output.write(EscPos.BOLD_OFF)

            output.write("Wallet: ".toByteArray())
            output.write(EscPos.BOLD_ON)
            output.write("${transaction.wallet_type}\n".toByteArray())
            output.write(EscPos.BOLD_OFF)

            output.write("Account: ".toByteArray())
            output.write(EscPos.BOLD_ON)
            output.write("${if (transaction.account_id.length > 12) transaction.account_id.take(12) else transaction.account_id}\n".toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write(EscPos.LINE_FEED)
        } catch (e: IOException) {
            Log.e("ReceiptSectionFormatter", "Error printing store owner: ${e.message}")
        }
    }

    fun writeFooter(output: OutputStream) {
        try {
            output.write(EscPos.ALIGN_CENTER)
            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.FONT_SIZE_NORMAL)
            output.write(EscPos.BOLD_ON)
            output.write("Thank you!\n".toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write("Visit again.\n".toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.CUT_PAPER)
        } catch (e: IOException) {
            Log.e("ReceiptSectionFormatter", "Error printing footer: ${e.message}")
        }
    }
}

// ============================================================
// SIGNATURE RASTERIZER
// ============================================================

private object SignatureRasterizer {

    fun fitToPrinterWidth(bitmap: Bitmap): Bitmap {
        val maxWidth = 320
        val maxHeight = 150
        var scaled = bitmap
        if (bitmap.width > maxWidth || bitmap.height > maxHeight) {
            val scale = minOf(maxWidth.toFloat() / bitmap.width, maxHeight.toFloat() / bitmap.height)
            val newW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val newH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        }
        val adjustedWidth = ((scaled.width + 7) / 8) * 8
        return if (adjustedWidth != scaled.width)
            Bitmap.createScaledBitmap(scaled, adjustedWidth, scaled.height, true)
        else scaled
    }

    fun thresholdToMonochrome(bitmap: Bitmap): Bitmap {
        val bw = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bw)
        canvas.drawColor(Color.WHITE)
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = Color.alpha(pixel)
                val brightness = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
                bw.setPixel(x, y, if (alpha > 128 && brightness < 200) Color.BLACK else Color.WHITE)
            }
        }
        return bw
    }

    fun sendRasterHeader(output: OutputStream, widthBytes: Int, height: Int) {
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

    fun sendRasterRows(output: OutputStream, bw: Bitmap, widthBytes: Int, height: Int) {
        for (y in 0 until height) {
            val row = ByteArray(widthBytes)
            for (x in 0 until bw.width) {
                if (Color.red(bw.getPixel(x, y)) < 128) {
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
}

// ============================================================
// RECEIPT PRINTER
// ============================================================

class ReceiptPrinter(private val context: Context) {

    companion object {
        private const val TAG = "ReceiptPrinter"
        private const val PREFS_NAME = "ReceiptPrinterPrefs"
        private const val KEY_LAST_DEVICE_ADDRESS = "last_device_address"
        private const val KEY_LAST_DEVICE_NAME = "last_device_name"
    }

    private val permissions = BluetoothPermissionChecker(context)

    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var isConnected = false
    private var connectedDeviceAddress: String? = null

    // ============================================================
    // DEVICE PREFERENCES
    // ============================================================

    // ✅ FIXED: catch specific exceptions instead of generic RuntimeException
    fun saveLastDevice(address: String, name: String) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_LAST_DEVICE_ADDRESS, address)
                .putString(KEY_LAST_DEVICE_NAME, name)
                .apply()
            Log.d(TAG, "Saved last device: $name ($address)")
        } catch (e: ClassCastException) {
            Log.e(TAG, "Error saving last device (type mismatch): ${e.message}")
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Error saving last device (state): ${e.message}")
        }
    }

    // ✅ FIXED: catch ClassCastException / IllegalStateException instead of RuntimeException
    fun getLastDeviceAddress(): String? = try {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_DEVICE_ADDRESS, null)
    } catch (e: ClassCastException) {
        Log.e(TAG, "Stored value is not a String: ${e.message}"); null
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Prefs state error reading address: ${e.message}"); null
    }

    // ✅ FIXED: catch ClassCastException / IllegalStateException instead of RuntimeException
    fun getLastDeviceName(): String? = try {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_DEVICE_NAME, null)
    } catch (e: ClassCastException) {
        Log.e(TAG, "Stored value is not a String: ${e.message}"); null
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Prefs state error reading name: ${e.message}"); null
    }

    fun hasSavedPrinter(): Boolean = !getLastDeviceAddress().isNullOrEmpty()

    // ============================================================
    // BLUETOOTH STATE
    // ============================================================

    fun isBluetoothSupported(): Boolean = getBluetoothAdapter() != null

    // ✅ FIXED: catch SecurityException specifically
    fun isBluetoothEnabled(): Boolean = try {
        getBluetoothAdapter()?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun isDeviceStillPaired(deviceAddress: String): Boolean {
        if (!permissions.hasConnect()) return false
        return try {
            val adapter = getBluetoothAdapter() ?: return false
            if (!adapter.isEnabled) return false
            adapter.bondedDevices?.any { it.address == deviceAddress } == true
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission error checking paired status: ${e.message}"); false
        }
    }

    fun getBluetoothStateMessage(): String = when {
        !isBluetoothSupported() -> "Bluetooth is not supported on this device"
        !isBluetoothEnabled() -> "Bluetooth is OFF. Please turn on Bluetooth to print."
        !permissions.hasAll() -> "Bluetooth permission not granted"
        else -> "Bluetooth is ready"
    }

    fun canPrint(): Boolean = isBluetoothSupported() && isBluetoothEnabled() && permissions.hasAll()

    // ✅ FIXED: catch SecurityException specifically
    @Suppress("DEPRECATION")
    private fun getBluetoothAdapter(): BluetoothAdapter? = try {
        BluetoothAdapter.getDefaultAdapter()
    } catch (_: SecurityException) {
        null
    }

    fun getPairedDevices(): List<BluetoothDevice> {
        if (!permissions.hasConnect()) {
            Log.e(TAG, "Bluetooth CONNECT permission not granted"); return emptyList()
        }
        val adapter = getBluetoothAdapter()
        return if (adapter != null && adapter.isEnabled) {
            try {
                adapter.bondedDevices?.toList() ?: emptyList()
            } catch (_: SecurityException) {
                emptyList()
            }
        } else emptyList()
    }

    // ============================================================
    // CONNECTION
    // ============================================================

    suspend fun connectToDevice(deviceAddress: String): Result<Boolean> =
        withContext(Dispatchers.IO) { connectToDeviceInternal(deviceAddress) }

    private suspend fun connectToDeviceInternal(deviceAddress: String): Result<Boolean> {
        disconnect()
        getConnectionPrerequisiteError(deviceAddress)?.let { return Result.failure(it) }

        val adapter = getBluetoothAdapter()
            ?: return Result.failure(PrinterConnectionException(
                "Bluetooth is not supported on this device", PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED))

        val device = findPairedDeviceByAddress(adapter, deviceAddress)
            ?: return Result.failure(PrinterConnectionException(
                "Invalid device address", PrinterErrorReason.UNKNOWN))

        return try {
            connectSocketAndInitialize(adapter, device, deviceAddress)
        } catch (e: IOException) {
            isConnected = false
            Result.failure(PrinterConnectionException(
                "Connection error: ${e.message}", PrinterErrorReason.CONNECTION_FAILED))
        } catch (e: SecurityException) {
            isConnected = false
            Result.failure(PrinterConnectionException(
                "Security error: ${e.message}", PrinterErrorReason.PERMISSION_DENIED))
        }
    }

    private fun getConnectionPrerequisiteError(deviceAddress: String): PrinterConnectionException? {
        if (!permissions.hasAll()) return PrinterConnectionException(
            "Bluetooth permission not granted", PrinterErrorReason.PERMISSION_DENIED)

        val adapter = getBluetoothAdapter() ?: return PrinterConnectionException(
            "Bluetooth is not supported on this device", PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED)

        if (!adapter.isEnabled) return PrinterConnectionException(
            "Bluetooth is OFF. Please turn on Bluetooth.", PrinterErrorReason.BLUETOOTH_OFF)

        val isPaired = try {
            adapter.bondedDevices?.any { it.address == deviceAddress } == true
        } catch (_: SecurityException) { false }

        if (!isPaired) return PrinterConnectionException(
            "Printer not found. Please make sure the printer is turned ON and paired.",
            PrinterErrorReason.DEVICE_NOT_PAIRED)

        return null
    }

    // ✅ FIXED: catch IllegalArgumentException (invalid address)
    private fun findPairedDeviceByAddress(
        adapter: BluetoothAdapter, deviceAddress: String
    ): BluetoothDevice? = try {
        adapter.getRemoteDevice(deviceAddress)
    } catch (e: IllegalArgumentException) {
        Log.e(TAG, "Invalid device address: ${e.message}"); null
    }

    // ✅ FIXED: catch IOException / SecurityException
    private fun connectSocketAndInitialize(
        adapter: BluetoothAdapter, device: BluetoothDevice, deviceAddress: String
    ): Result<Boolean> {
        val deviceName = try { device.name } catch (_: SecurityException) { "Unknown" }
        Log.d(TAG, "Connecting to device: $deviceName ($deviceAddress)")

        bluetoothSocket = try {
            device.createRfcommSocketToServiceRecord(
                UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"))
        } catch (e: IOException) {
            return Result.failure(PrinterConnectionException(
                "Failed to create socket: ${e.message}", PrinterErrorReason.UNKNOWN))
        } catch (e: SecurityException) {
            return Result.failure(PrinterConnectionException(
                "Permission error creating socket: ${e.message}", PrinterErrorReason.PERMISSION_DENIED))
        }

        try {
            cancelDiscoveryIfAllowed(adapter)
        } catch (_: SecurityException) {
            Log.w(TAG, "Could not cancel discovery (non-fatal)")
        }

        try {
            bluetoothSocket?.connect()
        } catch (e: IOException) {
            bluetoothSocket?.close(); bluetoothSocket = null
            return Result.failure(PrinterConnectionException(
                "Cannot connect to printer. Please make sure the printer is turned ON, in range, and not connected to another device.",
                PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE))
        } catch (e: SecurityException) {
            bluetoothSocket?.close(); bluetoothSocket = null
            return Result.failure(PrinterConnectionException(
                "Permission error connecting: ${e.message}", PrinterErrorReason.PERMISSION_DENIED))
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
        if (lastAddress.isNullOrEmpty()) return Result.failure(
            PrinterConnectionException("No saved printer found. Please select a printer first.",
                PrinterErrorReason.DEVICE_NOT_PAIRED))
        return connectToDeviceInternal(lastAddress)
    }

    // ✅ FIXED: catch SecurityException specifically
    @Suppress("MissingPermission")
    private fun cancelDiscoveryIfAllowed(adapter: BluetoothAdapter) {
        try {
            val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                permissions.hasScan() else permissions.hasAll()
            if (hasPermission) adapter.cancelDiscovery()
        } catch (e: SecurityException) {
            Log.w(TAG, "Security exception during cancelDiscovery: ${e.message}")
        }
    }

    // ✅ FIXED: catch IOException specifically
    private fun initPrinter() {
        try {
            outputStream?.write(EscPos.RESET)
            outputStream?.write(EscPos.SELECT_CHARACTER_TABLE)
            outputStream?.write(EscPos.LINE_FEED)
            outputStream?.flush()
        } catch (e: IOException) {
            Log.e(TAG, "Error initializing printer: ${e.message}")
        }
    }

    private fun getPrinterNotReadyError(): PrinterConnectionException? {
        if (!isBluetoothSupported()) return PrinterConnectionException(
            "Bluetooth is not supported on this device", PrinterErrorReason.BLUETOOTH_NOT_SUPPORTED)
        if (!isBluetoothEnabled()) return PrinterConnectionException(
            "Bluetooth is OFF. Please turn on Bluetooth to print.", PrinterErrorReason.BLUETOOTH_OFF)
        if (!isConnected || bluetoothSocket == null) return PrinterConnectionException(
            "Not connected to printer. Please connect first.", PrinterErrorReason.CONNECTION_FAILED)
        return null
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

    private suspend fun printReceiptInternal(
        transaction: TransactionResponse, storeName: String, signatureBitmap: Bitmap?
    ): Result<Boolean> {
        return try {
            getPrinterNotReadyError()?.let { return Result.failure(it) }
            val output = outputStream ?: return Result.failure(
                PrinterConnectionException("Output stream is null", PrinterErrorReason.CONNECTION_FAILED))

            writeReceiptBody(output, transaction, storeName, signatureBitmap)
            Result.success(true)
        } catch (e: IOException) {
            isConnected = false
            Result.failure(PrinterConnectionException(
                "Print error - printer disconnected: ${e.message}",
                PrinterErrorReason.PRINTER_OFF_OR_UNREACHABLE))
        } catch (e: SecurityException) {
            Result.failure(PrinterConnectionException(
                "Permission error: ${e.message}", PrinterErrorReason.PERMISSION_DENIED))
        }
    }

    private suspend fun writeReceiptBody(
        output: OutputStream, transaction: TransactionResponse,
        storeName: String, signatureBitmap: Bitmap?
    ) {
        output.write(EscPos.RESET)
        output.write(EscPos.SELECT_CHARACTER_TABLE)
        output.flush()
        delay(50)

        ReceiptSectionFormatter.writeHeader(output, storeName)
        output.flush(); delay(100)

        ReceiptSectionFormatter.writeTransactionDetails(output, transaction)
        output.flush(); delay(100)

        ReceiptSectionFormatter.writeSeparator(output)
        output.flush(); delay(100)

        if (signatureBitmap != null) {
            printSignatureSection(output, signatureBitmap)
            output.flush(); delay(500)
        }

        ReceiptSectionFormatter.writeStoreOwnerInfo(output, transaction, storeName)
        output.flush(); delay(100)

        ReceiptSectionFormatter.writeFooter(output)
        output.flush(); delay(200)
    }

    // ============================================================
    // SIGNATURE PRINTING
    // ============================================================

    private fun printSignatureSection(output: OutputStream, bitmap: Bitmap) {
        try {
            output.write("-".repeat(EscPos.LINE_WIDTH).toByteArray())
            output.write(EscPos.LINE_FEED)
            output.write(EscPos.ALIGN_CENTER)
            output.write(EscPos.BOLD_ON)
            output.write("CUSTOMER SIGNATURE\n".toByteArray())
            output.write(EscPos.BOLD_OFF)
            output.write(EscPos.LINE_FEED)

            printSignatureImage(output, bitmap)

            output.write(EscPos.LINE_FEED)
            output.write(EscPos.LINE_FEED)
        } catch (e: IOException) {
            Log.e(TAG, "Error printing signature section: ${e.message}")
        }
    }

    // ✅ FIXED: catch IOException / IllegalStateException / InterruptedException
    private fun printSignatureImage(output: OutputStream, bitmap: Bitmap) {
        try {
            val finalBitmap = SignatureRasterizer.fitToPrinterWidth(bitmap)
            val bw = SignatureRasterizer.thresholdToMonochrome(finalBitmap)
            val widthBytes = (bw.width + 7) / 8
            val height = bw.height

            SignatureRasterizer.sendRasterHeader(output, widthBytes, height)
            SignatureRasterizer.sendRasterRows(output, bw, widthBytes, height)
            output.flush()
            Thread.sleep(100)
        } catch (e: IOException) {
            Log.e(TAG, "Error printing signature image: ${e.message}", e)
            writeSignatureFailedText(output)
        } catch (e: InterruptedException) {
            Log.e(TAG, "Signature print interrupted: ${e.message}", e)
            Thread.currentThread().interrupt()
            writeSignatureFailedText(output)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Bitmap state error: ${e.message}", e)
            writeSignatureFailedText(output)
        }
    }

    // ✅ FIXED: catch IOException specifically
    private fun writeSignatureFailedText(output: OutputStream) {
        try {
            output.write(EscPos.ALIGN_CENTER)
            output.write("✓ Customer Signed\n".toByteArray())
            output.flush()
        } catch (e: IOException) {
            Log.e(TAG, "Fallback signature text failed: ${e.message}")
        }
    }

    // ============================================================
    // DISCONNECT / STATE
    // ============================================================

    // ✅ FIXED: catch IOException specifically
    fun disconnect() {
        try {
            outputStream?.flush()
            outputStream?.close()
            bluetoothSocket?.close()
            Log.d(TAG, "Disconnected from printer")
        } catch (e: IOException) {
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

    private fun testPrintInternal(): Result<Boolean> {
        return try {
            getPrinterNotReadyError()?.let { return Result.failure(it) }
            val output = outputStream ?: return Result.failure(
                PrinterConnectionException("Output stream is null", PrinterErrorReason.CONNECTION_FAILED))

            writeTestPage(output)
            Result.success(true)
        } catch (e: IOException) {
            isConnected = false
            Result.failure(e)
        }
    }

    private fun writeTestPage(output: OutputStream) {
        output.write(EscPos.RESET)
        output.write(EscPos.SELECT_CHARACTER_TABLE)
        output.write(EscPos.ALIGN_CENTER)
        output.write(EscPos.FONT_SIZE_DOUBLE)
        output.write(EscPos.BOLD_ON)
        output.write("TEST\n".toByteArray())
        output.write(EscPos.FONT_SIZE_NORMAL)
        output.write(EscPos.BOLD_OFF)
        output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
        output.write(EscPos.LINE_FEED)
        output.write("CIOTRACK\n".toByteArray())
        output.write("${SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date())}\n".toByteArray())
        output.write("=".repeat(EscPos.LINE_WIDTH).toByteArray())
        output.write(EscPos.LINE_FEED)
        output.write("Printer OK!\n".toByteArray())
        output.write(EscPos.LINE_FEED)
        output.write(EscPos.LINE_FEED)
        output.write(EscPos.LINE_FEED)
        output.write(EscPos.LINE_FEED)
        output.write(EscPos.CUT_PAPER)
        output.flush()
    }
}