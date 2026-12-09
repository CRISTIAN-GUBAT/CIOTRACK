package com.ciotrack.ui.capture

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.ciotrack.data.models.EWalletAccount
import com.ciotrack.data.repository.TransactionRepository
import com.ciotrack.ocr.OCRProcessor
import com.ciotrack.ocr.OCRResult
import com.ciotrack.ui.account.AccountManagementActivity
import com.ciotrack.ui.account.getWalletConfig
import com.ciotrack.ui.auth.LoginActivity
import com.ciotrack.ui.dashboard.DashboardActivity
import com.ciotrack.ui.details.TransactionDetailActivity
import com.ciotrack.ui.details.formatDateTime
import com.ciotrack.ui.fee.FeeSetupActivity
import com.ciotrack.ui.history.TransactionHistoryActivity
import com.ciotrack.ui.profile.ProfileActivity
import com.ciotrack.ui.theme.CIOTRACKTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class CaptureActivity : ComponentActivity() {

    private lateinit var repository: TransactionRepository
    private val ocrProcessor = OCRProcessor()

    private var capturedBitmap by mutableStateOf<Bitmap?>(null)
    private var ocrResult by mutableStateOf<OCRResult?>(null)
    private var isLoading by mutableStateOf(false)
    private var accounts by mutableStateOf(emptyList<EWalletAccount>())
    private var selectedAccount by mutableStateOf<EWalletAccount?>(null)
    private var duplicateDetected by mutableStateOf(false)
    private var duplicateReference by mutableStateOf("")
    private var isAuthenticated by mutableStateOf(false)
    private var showAccountRequiredMessage by mutableStateOf(false)
    private var isAutoSelected by mutableStateOf(false)
    private var expandedAccountMenu by mutableStateOf(false)

    private var transactionType by mutableStateOf<String?>(null)
    private var showTypeRequiredMessage by mutableStateOf(false)
    private var isProcessingOCR by mutableStateOf(false)

    private var feeMessage by mutableStateOf("")
    private var hasFeeTiers by mutableStateOf(true)
    private var calculatedFee by mutableStateOf(0.0)
    private var totalAmount by mutableStateOf(0.0)
    private var originalAmount by mutableStateOf(0.0)
    private var discountPercent by mutableStateOf(0.0)
    private var originalFee by mutableStateOf(0.0)

    private var feeIncludedInAmount by mutableStateOf(false)

    private var showFeeInputDialog by mutableStateOf(false)
    private var manualFeeAmount by mutableStateOf("")
    private var manualDiscountPercent by mutableStateOf("")
    private var showManualDiscountField by mutableStateOf(false)
    private var tempOcrResult by mutableStateOf<OCRResult?>(null)

    private var needsFeeRecalculation by mutableStateOf(false)
    private var hasValidDate by mutableStateOf(false)

    private var showMissingInfoDialog by mutableStateOf(false)
    private var missingShowRefField by mutableStateOf(false)
    private var missingShowNameField by mutableStateOf(false)
    private var missingShowPhoneField by mutableStateOf(false)
    private var missingReferenceInput by mutableStateOf("")
    private var missingNameInput by mutableStateOf("")
    private var missingPhoneInput by mutableStateOf("")
    private var tempMissingResult by mutableStateOf<OCRResult?>(null)
    private var showFailureMessage by mutableStateOf(false)

    private var gcashCashOutNamePrompted by mutableStateOf(false)

    private var pendingAccountId: String? = null
    private var pendingPhotoUri: Uri? = null

    private var selectedTab by mutableStateOf(1)

    private enum class PromptType { NONE, MISSING_INFO, FEE_INPUT }

    // ============================================================
    // Phone requirement matrix
    // - ShopeePay: never show phone (any type)
    // - GCash cash-out: hide phone
    // - Maya & GrabPay: always show + require phone (cash-in & cash-out)
    // - GCash cash-in & others: require only for cash-in
    // ============================================================
    private fun isPhoneHidden(): Boolean {
        val wallet = selectedAccount?.walletType ?: return false
        if (wallet.equals("ShopeePay", ignoreCase = true)) return true
        if (wallet.equals("GCash", ignoreCase = true) && transactionType == "cash-out") return true
        return false
    }

    private fun isPhoneRequired(result: OCRResult?): Boolean {
        if (result == null) return false
        if (isPhoneHidden()) return false
        val wallet = selectedAccount?.walletType
        // Maya & GrabPay: required for BOTH cash-in and cash-out
        if (wallet.equals("Maya", ignoreCase = true) ||
            wallet.equals("GrabPay", ignoreCase = true)) return true
        // GCash & others: required only for cash-in
        return transactionType == "cash-in"
    }

    private fun isPhoneAutoFillRelevant(): Boolean {
        val wallet = selectedAccount?.walletType
        if (wallet.equals("ShopeePay", ignoreCase = true)) return false
        if (wallet.equals("Maya", ignoreCase = true) ||
            wallet.equals("GrabPay", ignoreCase = true)) return true
        return transactionType == "cash-in"
    }

    private fun getNextPrompt(): PromptType {
        val result = ocrResult ?: return PromptType.NONE

        val missingRef = result.referenceNumber.isEmpty()
        val isUnknown = result.customerName == "UnknownCustomer" ||
                result.customerName.isBlank() ||
                result.customerName.isEmpty()

        val isGcashCashOut = selectedAccount?.walletType == "GCash" &&
                transactionType == "cash-out"

        val needsGcashName = isGcashCashOut && !gcashCashOutNamePrompted

        val missingPhone = isPhoneRequired(result) && result.customerPhone.isEmpty()

        if (missingRef || isUnknown || needsGcashName || missingPhone) {
            return PromptType.MISSING_INFO
        }

        val needsFee = calculatedFee == 0.0 && (!hasFeeTiers || originalFee == 0.0)
        if (needsFee) {
            return PromptType.FEE_INPUT
        }

        return PromptType.NONE
    }

    private fun showNextPrompt() {
        val result = ocrResult ?: return
        if (duplicateDetected) return

        when (getNextPrompt()) {
            PromptType.MISSING_INFO -> {
                val missingRef = result.referenceNumber.isEmpty()
                val isUnknown = result.customerName == "UnknownCustomer" ||
                        result.customerName.isBlank() ||
                        result.customerName.isEmpty()

                val isGcashCashOut = selectedAccount?.walletType == "GCash" &&
                        transactionType == "cash-out"

                val needsGcashName = isGcashCashOut && !gcashCashOutNamePrompted
                val missingPhone = isPhoneRequired(result) && result.customerPhone.isEmpty()

                missingReferenceInput = if (missingRef) "" else result.referenceNumber
                missingNameInput = if (isUnknown || needsGcashName) "" else result.customerName
                missingPhoneInput = if (missingPhone) "" else result.customerPhone
                missingShowRefField = missingRef
                missingShowNameField = isUnknown || needsGcashName
                missingShowPhoneField = missingPhone
                tempMissingResult = result
                showMissingInfoDialog = true
                showFeeInputDialog = false
            }

            PromptType.FEE_INPUT -> {
                tempOcrResult = result
                manualFeeAmount = ""
                manualDiscountPercent = ""
                showManualDiscountField = true
                showMissingInfoDialog = false
                showFeeInputDialog = true
            }

            PromptType.NONE -> { }
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val uri = createImageUri()
            pendingPhotoUri = uri
            takePictureLauncher.launch(uri)
        } else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            val uri = pendingPhotoUri
            if (uri != null) {
                try {
                    val fullBitmap = getBitmapFromUri(uri)
                    Log.d("CaptureActivity", "Full capture: ${fullBitmap.width}x${fullBitmap.height}")
                    processImage(fullBitmap)
                    capturedBitmap = optimizeForPreview(fullBitmap)
                } catch (e: Exception) {
                    Log.e("CaptureActivity", "Failed to load captured photo: ${e.message}", e)
                    Toast.makeText(this, "Failed to load photo: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Photo URI missing", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "Capture cancelled", Toast.LENGTH_SHORT).show()
        }
        pendingPhotoUri = null
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            try {
                val fullBitmap = getBitmapFromUri(it)
                processImage(fullBitmap)
                capturedBitmap = optimizeForPreview(fullBitmap)
            } catch (e: Exception) {
                Log.e("CaptureActivity", "Failed to load image: ${e.message}", e)
                Toast.makeText(this, "Failed to load image: ${e.message}", Toast.LENGTH_SHORT).show()
                capturedBitmap = null
            }
        }
    }

    private fun createImageUri(): Uri {
        val fileName = "capture_${System.currentTimeMillis()}.jpg"
        val imagesDir = File(cacheDir, "captures").apply { if (!exists()) mkdirs() }
        val file = File(imagesDir, fileName)
        return FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            file
        )
    }

    @Suppress("DEPRECATION")
    private fun getBitmapFromUri(uri: Uri): Bitmap {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val maxDim = 2400
                val width = info.size.width
                val height = info.size.height
                if (maxOf(width, height) > maxDim) {
                    val scale = maxDim.toFloat() / maxOf(width, height)
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }

            val maxDim = 2400
            var sampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / sampleSize > maxDim) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: throw IllegalStateException("Failed to decode bitmap from URI")
        }
    }

    private fun optimizeForPreview(bitmap: Bitmap): Bitmap {
        val maxPreviewSize = 1080
        val width = bitmap.width
        val height = bitmap.height
        val max = maxOf(width, height)

        if (max <= maxPreviewSize) {
            Log.d("CaptureActivity", "Preview: no resize needed (${width}x${height})")
            return bitmap
        }

        val scale = maxPreviewSize.toFloat() / max
        val newWidth = (width * scale).toInt().coerceAtLeast(1)
        val newHeight = (height * scale).toInt().coerceAtLeast(1)

        Log.d("CaptureActivity", "Optimizing preview: ${width}x${height} → ${newWidth}x${newHeight}")

        return try {
            Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
        } catch (e: OutOfMemoryError) {
            Log.e("CaptureActivity", "OOM during preview optimization: ${e.message}")
            bitmap
        } catch (e: Exception) {
            Log.e("CaptureActivity", "Failed to optimize: ${e.message}")
            bitmap
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        ocrResult?.let { result ->
            outState.putBoolean("has_ocr_result", true)
            outState.putString("ocr_reference", result.referenceNumber)
            outState.putString("ocr_customer_name", result.customerName)
            outState.putString("ocr_customer_phone", result.customerPhone)
            outState.putDouble("ocr_amount", result.amount)
            outState.putString("ocr_date_time", result.dateTime)
            outState.putString("ocr_transaction_type", result.transactionType ?: "")
            outState.putDouble("ocr_service_fee", result.serviceFee)
            outState.putDouble("ocr_discount_percent", result.discountPercent)
            outState.putDouble("ocr_original_fee", result.originalFee)
        } ?: run {
            outState.putBoolean("has_ocr_result", false)
        }

        capturedBitmap?.let { bitmap ->
            try {
                outState.putBoolean("has_bitmap", true)
                val stream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 70, stream)
                outState.putByteArray("bitmap_bytes", stream.toByteArray())
            } catch (e: Exception) {
                Log.e("CaptureActivity", "Failed to save bitmap: ${e.message}")
                outState.putBoolean("has_bitmap", false)
            }
        } ?: run {
            outState.putBoolean("has_bitmap", false)
        }

        outState.putDouble("calculated_fee", calculatedFee)
        outState.putDouble("total_amount", totalAmount)
        outState.putDouble("original_amount", originalAmount)
        outState.putDouble("discount_percent", discountPercent)
        outState.putDouble("original_fee", originalFee)
        outState.putString("fee_message", feeMessage)
        outState.putBoolean("has_fee_tiers", hasFeeTiers)
        outState.putBoolean("fee_included_in_amount", feeIncludedInAmount)
        outState.putBoolean("has_valid_date", hasValidDate)

        outState.putString("transaction_type", transactionType ?: "")
        outState.putBoolean("duplicate_detected", duplicateDetected)
        outState.putString("duplicate_reference", duplicateReference)
        outState.putBoolean("show_failure_message", showFailureMessage)
        outState.putBoolean("is_auto_selected", isAutoSelected)
        outState.putBoolean("gcash_cashout_name_prompted", gcashCashOutNamePrompted)
        outState.putString("selected_account_id", selectedAccount?.id ?: "")

        Log.d("CaptureActivity", " State saved: hasOcr=${ocrResult != null}, hasBitmap=${capturedBitmap != null}")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TransactionRepository(this)

        savedInstanceState?.let { state ->
            Log.d("CaptureActivity", " Restoring state after configuration change...")

            val savedType = state.getString("transaction_type", "")
            if (!savedType.isNullOrEmpty()) {
                transactionType = savedType
            }

            if (state.getBoolean("has_ocr_result", false)) {
                val restoredResult = OCRResult(
                    success = true,
                    referenceNumber = state.getString("ocr_reference", "") ?: "",
                    customerName = state.getString("ocr_customer_name", "") ?: "",
                    customerPhone = state.getString("ocr_customer_phone", "") ?: "",
                    amount = state.getDouble("ocr_amount", 0.0),
                    dateTime = state.getString("ocr_date_time", "") ?: "",
                    transactionType = state.getString("ocr_transaction_type", "") ?: "",
                    serviceFee = state.getDouble("ocr_service_fee", 0.0),
                    discountPercent = state.getDouble("ocr_discount_percent", 0.0),
                    originalFee = state.getDouble("ocr_original_fee", 0.0)
                )
                ocrResult = restoredResult
            }

            if (state.getBoolean("has_bitmap", false)) {
                val bytes = state.getByteArray("bitmap_bytes")
                if (bytes != null && bytes.isNotEmpty()) {
                    try {
                        capturedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } catch (e: Exception) {
                        Log.e("CaptureActivity", "Failed to restore bitmap: ${e.message}")
                    }
                }
            }

            calculatedFee = state.getDouble("calculated_fee", 0.0)
            totalAmount = state.getDouble("total_amount", 0.0)
            originalAmount = state.getDouble("original_amount", 0.0)
            discountPercent = state.getDouble("discount_percent", 0.0)
            originalFee = state.getDouble("original_fee", 0.0)
            feeMessage = state.getString("fee_message", "") ?: ""
            hasFeeTiers = state.getBoolean("has_fee_tiers", true)
            feeIncludedInAmount = state.getBoolean("fee_included_in_amount", false)
            hasValidDate = state.getBoolean("has_valid_date", false)

            duplicateDetected = state.getBoolean("duplicate_detected", false)
            duplicateReference = state.getString("duplicate_reference", "") ?: ""
            showFailureMessage = state.getBoolean("show_failure_message", false)
            isAutoSelected = state.getBoolean("is_auto_selected", false)
            gcashCashOutNamePrompted = state.getBoolean("gcash_cashout_name_prompted", false)

            val savedAccountId = state.getString("selected_account_id", "")
            if (!savedAccountId.isNullOrEmpty()) {
                pendingAccountId = savedAccountId
            }
        }

        lifecycleScope.launch {
            var user = repository.getCurrentUser()
            var attempts = 0
            while (user == null && attempts < 5) {
                delay(300)
                user = repository.getCurrentUser()
                attempts++
            }

            if (user != null) {
                isAuthenticated = true
                loadAccounts()
                if (savedInstanceState == null) {
                    hasFeeTiers = repository.hasFeeTiers()
                }
            } else {
                Toast.makeText(this@CaptureActivity, "Please login first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@CaptureActivity, LoginActivity::class.java))
                finish()
            }
        }

        setContent {
            CIOTRACKTheme {
                CaptureScreen(
                    accounts = accounts,
                    selectedAccount = selectedAccount,
                    onAccountSelected = { account ->
                        selectedAccount = account
                        isAutoSelected = false
                        duplicateDetected = false
                        showAccountRequiredMessage = false
                        expandedAccountMenu = false
                        gcashCashOutNamePrompted = false
                    },
                    expandedAccountMenu = expandedAccountMenu,
                    onToggleAccountMenu = { expandedAccountMenu = !expandedAccountMenu },
                    transactionType = transactionType,
                    onTransactionTypeSelected = { type ->
                        transactionType = type
                        showTypeRequiredMessage = false
                        gcashCashOutNamePrompted = false
                    },
                    showTypeRequiredMessage = showTypeRequiredMessage,
                    capturedBitmap = capturedBitmap,
                    ocrResult = ocrResult,
                    isLoading = isLoading,
                    isProcessingOCR = isProcessingOCR,
                    duplicateDetected = duplicateDetected,
                    duplicateReference = duplicateReference,
                    showAccountRequiredMessage = showAccountRequiredMessage,
                    isAutoSelected = isAutoSelected,
                    feeMessage = feeMessage,
                    hasFeeTiers = hasFeeTiers,
                    calculatedFee = calculatedFee,
                    totalAmount = totalAmount,
                    originalAmount = originalAmount,
                    feeIncludedInAmount = feeIncludedInAmount,
                    discountPercent = discountPercent,
                    originalFee = originalFee,
                    hasValidDate = hasValidDate,
                    showFailureMessage = showFailureMessage,
                    onFeeToggleChange = { feeIncludedInAmount = it },
                    onTakePhoto = {
                        if (selectedAccount == null) {
                            showAccountRequiredMessage = true
                            Toast.makeText(this, "Please select an account first!", Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }
                        if (transactionType == null) {
                            showTypeRequiredMessage = true
                            Toast.makeText(this, "Please select Cash In or Cash Out first!", Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }
                        takePhoto()
                    },
                    onPickImage = {
                        if (selectedAccount == null) {
                            showAccountRequiredMessage = true
                            Toast.makeText(this, "Please select an account first!", Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }
                        if (transactionType == null) {
                            showTypeRequiredMessage = true
                            Toast.makeText(this, "Please select Cash In or Cash Out first!", Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }
                        pickImage()
                    },
                    onSaveTransaction = {
                        if (duplicateDetected) {
                            Toast.makeText(this@CaptureActivity,
                                "Cannot save: Duplicate reference #$duplicateReference",
                                Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }

                        val currentResult = ocrResult
                        if (currentResult == null) {
                            Toast.makeText(this@CaptureActivity, "No data to save", Toast.LENGTH_SHORT).show()
                            return@CaptureScreen
                        }

                        if (currentResult.amount <= 0.0) {
                            Toast.makeText(this@CaptureActivity,
                                "Amount not detected. Please use Camera or Gallery to retake.",
                                Toast.LENGTH_LONG).show()
                            return@CaptureScreen
                        }

                        when (getNextPrompt()) {
                            PromptType.MISSING_INFO, PromptType.FEE_INPUT -> {
                                showNextPrompt()
                                return@CaptureScreen
                            }
                            PromptType.NONE -> {
                                // Save directly — no confirmation dialog needed
                                saveTransaction(null, null, null)
                            }
                        }
                    },
                    onBackClick = { finish() },
                    onReset = {
                        capturedBitmap = null
                        ocrResult = null
                        duplicateDetected = false
                        duplicateReference = ""
                        transactionType = null
                        showTypeRequiredMessage = false
                        showAccountRequiredMessage = false
                        isProcessingOCR = false
                        feeMessage = ""
                        calculatedFee = 0.0
                        totalAmount = 0.0
                        originalAmount = 0.0
                        feeIncludedInAmount = false
                        discountPercent = 0.0
                        originalFee = 0.0
                        hasValidDate = false
                        needsFeeRecalculation = false
                        showMissingInfoDialog = false
                        missingReferenceInput = ""
                        missingNameInput = ""
                        missingPhoneInput = ""
                        missingShowRefField = false
                        missingShowNameField = false
                        missingShowPhoneField = false
                        tempMissingResult = null
                        showFailureMessage = false
                        gcashCashOutNamePrompted = false
                    },
                    onSetupFee = {
                        needsFeeRecalculation = true
                        startActivity(Intent(this, FeeSetupActivity::class.java))
                    },
                    onManualFeeInput = {
                        tempOcrResult = ocrResult
                        manualFeeAmount = ""
                        manualDiscountPercent = ""
                        showManualDiscountField = true
                        showFeeInputDialog = true
                    },
                    onEditCustomerName = { result ->
                        missingReferenceInput = result.referenceNumber
                        missingNameInput = if (result.customerName == "UnknownCustomer" ||
                            result.customerName.isBlank() ||
                            result.customerName.isEmpty()) "" else result.customerName
                        missingPhoneInput = result.customerPhone
                        missingShowRefField = false
                        missingShowNameField = true
                        missingShowPhoneField = false
                        tempMissingResult = result
                        showMissingInfoDialog = true
                    },
                    onEditReference = { result ->
                        missingReferenceInput = result.referenceNumber
                        missingNameInput = if (result.customerName == "UnknownCustomer" ||
                            result.customerName.isBlank() ||
                            result.customerName.isEmpty()) "" else result.customerName
                        missingPhoneInput = result.customerPhone
                        missingShowRefField = true
                        missingShowNameField = false
                        missingShowPhoneField = false
                        tempMissingResult = result
                        showMissingInfoDialog = true
                    },
                    onEditPhone = { result ->
                        missingReferenceInput = result.referenceNumber
                        missingNameInput = if (result.customerName == "UnknownCustomer" ||
                            result.customerName.isBlank() ||
                            result.customerName.isEmpty()) "" else result.customerName
                        missingPhoneInput = result.customerPhone
                        missingShowRefField = false
                        missingShowNameField = false
                        missingShowPhoneField = true
                        tempMissingResult = result
                        showMissingInfoDialog = true
                    },
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
                        if (tab == selectedTab) return@CaptureScreen
                        selectedTab = tab
                        when (tab) {
                            0 -> {
                                val i = Intent(this@CaptureActivity, DashboardActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            2 -> {
                                val i = Intent(this@CaptureActivity, TransactionHistoryActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            3 -> {
                                val i = Intent(this@CaptureActivity, AccountManagementActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                            4 -> {
                                val i = Intent(this@CaptureActivity, ProfileActivity::class.java)
                                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                startActivity(i)
                                @Suppress("DEPRECATION")
                                overridePendingTransition(0, 0)
                            }
                        }
                    }
                )

                if (showMissingInfoDialog) {
                    MissingInfoDialog(
                        showRefField = missingShowRefField,
                        showNameField = missingShowNameField,
                        showPhoneField = missingShowPhoneField,
                        currentReference = missingReferenceInput,
                        currentName = missingNameInput,
                        currentPhone = missingPhoneInput,
                        onReferenceChange = { missingReferenceInput = it },
                        onNameChange = { missingNameInput = it },
                        onPhoneChange = { missingPhoneInput = it },
                        onConfirm = {
                            val currentResult = tempMissingResult
                            if (currentResult == null) {
                                showMissingInfoDialog = false
                                return@MissingInfoDialog
                            }

                            val newRef = if (missingShowRefField) missingReferenceInput.trim()
                            else currentResult.referenceNumber
                            val newName = if (missingShowNameField) missingNameInput.trim()
                            else currentResult.customerName
                            val newPhone = if (missingShowPhoneField) missingPhoneInput.trim()
                            else currentResult.customerPhone

                            if (missingShowRefField && newRef.isEmpty()) {
                                Toast.makeText(this@CaptureActivity,
                                    "Please enter reference number", Toast.LENGTH_SHORT).show()
                                return@MissingInfoDialog
                            }
                            if (missingShowNameField && newName.isEmpty()) {
                                Toast.makeText(this@CaptureActivity,
                                    "Please enter customer name", Toast.LENGTH_SHORT).show()
                                return@MissingInfoDialog
                            }
                            if (missingShowPhoneField && newPhone.isEmpty()) {
                                Toast.makeText(this@CaptureActivity,
                                    "Please enter phone number", Toast.LENGTH_SHORT).show()
                                return@MissingInfoDialog
                            }
                            if (missingShowPhoneField && newPhone.replace(Regex("[^0-9]"), "").length < 7) {
                                Toast.makeText(this@CaptureActivity,
                                    "Please enter a valid phone number", Toast.LENGTH_SHORT).show()
                                return@MissingInfoDialog
                            }

                            lifecycleScope.launch {
                                if (missingShowRefField && newRef != currentResult.referenceNumber) {
                                    val dup = repository.checkDuplicateReference(newRef)
                                    if (dup) {
                                        duplicateDetected = true
                                        duplicateReference = newRef
                                        Toast.makeText(this@CaptureActivity,
                                            "DUPLICATE! Reference #$newRef already exists!",
                                            Toast.LENGTH_LONG).show()
                                        showMissingInfoDialog = false
                                        tempMissingResult = null
                                        return@launch
                                    }
                                }

                                val isGcashCashOut = selectedAccount?.walletType == "GCash" &&
                                        transactionType == "cash-out"
                                if (isGcashCashOut && missingShowNameField && newName.isNotEmpty()) {
                                    gcashCashOutNamePrompted = true
                                }

                                val updated = currentResult.copy(
                                    referenceNumber = newRef,
                                    customerName = newName,
                                    customerPhone = newPhone
                                )
                                ocrResult = updated
                                showMissingInfoDialog = false
                                tempMissingResult = null
                                missingReferenceInput = ""
                                missingNameInput = ""
                                missingPhoneInput = ""
                                missingShowRefField = false
                                missingShowNameField = false
                                missingShowPhoneField = false

                                Toast.makeText(this@CaptureActivity,
                                    " Data updated successfully!", Toast.LENGTH_SHORT).show()

                                showNextPrompt()
                            }
                        },
                        onCancel = {
                            showMissingInfoDialog = false
                            tempMissingResult = null
                            missingReferenceInput = ""
                            missingNameInput = ""
                            missingPhoneInput = ""
                            missingShowRefField = false
                            missingShowNameField = false
                            missingShowPhoneField = false
                        }
                    )
                }

                if (showFeeInputDialog) {
                    FeeInputDialog(
                        amount = tempOcrResult?.amount ?: 0.0,
                        feeAmount = manualFeeAmount,
                        onFeeAmountChange = { manualFeeAmount = it },
                        discountPercent = manualDiscountPercent,
                        onDiscountPercentChange = { manualDiscountPercent = it },
                        onConfirm = {
                            val fee = manualFeeAmount.toDoubleOrNull()
                            if (fee != null && fee >= 0) {
                                val discount = manualDiscountPercent.toDoubleOrNull() ?: 0.0
                                val finalFee = if (discount > 0) {
                                    fee - (fee * discount / 100.0)
                                } else {
                                    fee
                                }

                                calculatedFee = finalFee
                                discountPercent = discount
                                originalFee = fee
                                val amount = tempOcrResult?.amount ?: 0.0
                                totalAmount = amount + finalFee
                                feeMessage = "₱${String.format(Locale.US, "%,.2f", finalFee)}"

                                tempOcrResult?.let { result ->
                                    ocrResult = result.copy(
                                        serviceFee = finalFee,
                                        discountPercent = discount,
                                        originalFee = fee
                                    )
                                }

                                showFeeInputDialog = false
                                manualFeeAmount = ""
                                manualDiscountPercent = ""
                                tempOcrResult = null

                                Toast.makeText(this@CaptureActivity,
                                    " Service fee set: ₱${String.format(Locale.US, "%,.2f", finalFee)}",
                                    Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this@CaptureActivity,
                                    "Please enter a valid fee amount",
                                    Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDismiss = {
                            showFeeInputDialog = false
                            manualFeeAmount = ""
                            manualDiscountPercent = ""
                            tempOcrResult = null
                        },
                        onSetupFee = {
                            needsFeeRecalculation = true
                            showFeeInputDialog = false
                            manualFeeAmount = ""
                            manualDiscountPercent = ""
                            tempOcrResult = null
                            startActivity(Intent(this, FeeSetupActivity::class.java))
                        }
                    )
                }
            }
        }
    }

    private suspend fun loadAccounts() {
        if (isProcessingOCR) {
            Log.d("CaptureActivity", "Skipping loadAccounts — OCR in progress")
            return
        }

        val result = repository.getEWalletAccounts()
        if (result.isSuccess) {
            accounts = result.getOrNull() ?: emptyList()
            Log.d("CaptureActivity", "Loaded ${accounts.size} accounts")

            if (pendingAccountId != null && selectedAccount == null) {
                val matched = accounts.find { it.id == pendingAccountId }
                if (matched != null) {
                    selectedAccount = matched
                    Log.d("CaptureActivity", " Selected account restored: ${matched.name}")
                } else {
                    Log.w("CaptureActivity", " Pending account ID not found: $pendingAccountId")
                }
                pendingAccountId = null
            }

            if (selectedAccount != null && !accounts.any { it.id == selectedAccount?.id }) {
                selectedAccount = null
                isAutoSelected = false
            }

            if (accounts.size == 1 && selectedAccount == null) {
                selectedAccount = accounts.first()
                isAutoSelected = true
                val account = selectedAccount
                if (account != null) {
                    Toast.makeText(
                        this,
                        "Auto-selected: ${account.name} (${account.walletType} - ${account.accountNumber})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } else {
            val error = result.exceptionOrNull()
            if (error?.message?.contains("authenticated") == true && !isFinishing) {
                Log.w("CaptureActivity", "User not authenticated — redirecting to login")
                startActivity(Intent(this@CaptureActivity, LoginActivity::class.java))
                finish()
            }
        }
    }

    private fun takePhoto() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> {
                val uri = createImageUri()
                pendingPhotoUri = uri
                takePictureLauncher.launch(uri)
            }
            else -> {
                requestPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun pickImage() {
        pickImageLauncher.launch("image/*")
    }

    private fun isValidTransactionDate(dateStr: String): Boolean {
        if (dateStr.isBlank()) return false
        if (dateStr.startsWith("No date")) return false

        val formats = listOf(
            "dd MMM yyyy, h:mm a", "dd MMM yyyy, hh:mm a", "dd MMM yyyy, H:mm", "dd MMM yyyy, HH:mm",
            "dd MMM yyyy, h:mm:ss a", "dd MMM yyyy, hh:mm:ss a", "dd MMM yyyy, H:mm:ss", "dd MMM yyyy, HH:mm:ss",
            "d MMM yyyy, h:mm a", "d MMM yyyy, hh:mm a", "d MMM yyyy, HH:mm",
            "dd MMM yyyy h:mm a", "dd MMM yyyy hh:mm a", "dd MMM yyyy HH:mm", "d MMM yyyy h:mm a", "d MMM yyyy HH:mm",
            "dd MMM yyyy 'at' hh:mm a", "dd MMM yyyy 'at' h:mm a", "d MMM yyyy 'at' h:mm a", "d MMM yyyy 'at' h:mm a",
            "dd MMM yyyy 'at' HH:mm", "d MMM yyyy 'at' HH:mm",
            "MMM dd yyyy; hh:mm:ss a", "MMM d yyyy; hh:mm:ss a", "MMM dd yyyy; hh:mm a", "MMM d yyyy; hh:mm a",
            "MMM dd yyyy; HH:mm:ss", "MMM d yyyy; HH:mm:ss", "MMM dd yyyy; HH:mm", "MMM d yyyy; HH:mm",
            "MMM dd, yyyy; hh:mm:ss a", "MMM d, yyyy; hh:mm:ss a", "MMM dd, yyyy; hh:mm a", "MMM d, yyyy; hh:mm a",
            "MMM dd, yyyy; HH:mm:ss", "MMM d, yyyy; HH:mm:ss",
            "MMM dd, yyyy hh:mm:ss a", "MMM dd, yyyy hh:mm a", "MMM dd, yyyy h:mm a", "MMM dd, yyyy HH:mm:ss", "MMM dd, yyyy HH:mm",
            "MMM d, yyyy hh:mm:ss a", "MMM d, yyyy hh:mm a", "MMM d, yyyy h:mm a", "MMM d, yyyy HH:mm:ss", "MMM d, yyyy HH:mm",
            "MMM dd, yyyy", "MMM d, yyyy", "MMM dd yyyy", "MMM d yyyy", "dd MMM yyyy", "d MMM yyyy",
            "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd"
        )

        for (fmt in formats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }
                val parsed = sdf.parse(dateStr) ?: continue

                val now = System.currentTimeMillis()
                val twoYearsAgo = now - (2L * 365 * 24 * 60 * 60 * 1000)
                val tomorrow = now + (24 * 60 * 60 * 1000)

                if (parsed.time in twoYearsAgo..tomorrow) {
                    return true
                } else {
                    Log.w("CaptureActivity", " Date out of valid range: $dateStr")
                    return false
                }
            } catch (_: Exception) { }
        }

        Log.w("CaptureActivity", "⚠️ No matching date format for: '$dateStr'")
        return false
    }

    private fun recalculateFeeIfNeeded() {
        if (needsFeeRecalculation) {
            needsFeeRecalculation = false

            val currentResult = ocrResult
            if (currentResult != null && currentResult.success && currentResult.amount > 0) {
                lifecycleScope.launch {
                    try {
                        val feeResult = repository.calculateFee(currentResult.amount)
                        if (feeResult.tier != null) {
                            calculatedFee = feeResult.fee
                            discountPercent = feeResult.discountPercent
                            originalFee = feeResult.originalFee
                            totalAmount = currentResult.amount + feeResult.fee
                            feeMessage = "₱${feeResult.fee}"

                            ocrResult = currentResult.copy(
                                serviceFee = feeResult.fee,
                                discountPercent = feeResult.discountPercent,
                                originalFee = feeResult.originalFee
                            )

                            Toast.makeText(
                                this@CaptureActivity,
                                " Fee recalculated: ₱${String.format(Locale.US, "%,.2f", feeResult.fee)}",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            calculatedFee = 0.0
                            discountPercent = 0.0
                            originalFee = 0.0
                            totalAmount = currentResult.amount
                            feeMessage = if (hasFeeTiers) {
                                "No fee tier found for ₱${currentResult.amount}"
                            } else {
                                "No fee tiers configured"
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("CaptureActivity", "Error recalculating fee: ${e.message}", e)
                    }
                }
            }
        }
    }

    private fun processImage(bitmap: Bitmap) {
        val account = selectedAccount
        if (account == null) {
            Toast.makeText(this, "Please select an account first", Toast.LENGTH_SHORT).show()
            return
        }

        val type = transactionType
        if (type == null) {
            Toast.makeText(this, "Please select Cash In or Cash Out first", Toast.LENGTH_SHORT).show()
            return
        }

        val memMB = (bitmap.allocationByteCount / 1024 / 1024)
        Log.d("CaptureActivity", "Processing bitmap: ${bitmap.width}x${bitmap.height}, ${memMB}MB")

        if (memMB > 50) {
            Toast.makeText(this, "Image is too large. Please try again.", Toast.LENGTH_LONG).show()
            return
        }

        if (bitmap.width < 400 || bitmap.height < 400) {
            Toast.makeText(this, "Image is too small. Please retake closer.", Toast.LENGTH_LONG).show()
            return
        }

        val walletType = account.walletType

        duplicateDetected = false
        duplicateReference = ""
        feeMessage = ""
        calculatedFee = 0.0
        totalAmount = 0.0
        originalAmount = 0.0
        feeIncludedInAmount = false
        discountPercent = 0.0
        originalFee = 0.0
        hasValidDate = false
        showFailureMessage = false
        gcashCashOutNamePrompted = false

        isProcessingOCR = true
        isLoading = true

        lifecycleScope.launch {
            try {
                if (isFinishing || isDestroyed) {
                    Log.d("CaptureActivity", "Activity finishing — skipping OCR")
                    isProcessingOCR = false
                    isLoading = false
                    return@launch
                }

                val result = ocrProcessor.processImageWithRetry(bitmap, walletType)

                if (isFinishing || isDestroyed) {
                    Log.d("CaptureActivity", "Activity finishing — skipping UI update")
                    return@launch
                }

                if (result.amount <= 0.0) {
                    ocrResult = null
                    capturedBitmap = null
                    showFailureMessage = true
                    Toast.makeText(
                        this@CaptureActivity,
                        "Amount not detected. Please use Camera or Gallery to retake.",
                        Toast.LENGTH_LONG
                    ).show()
                    isProcessingOCR = false
                    isLoading = false
                    return@launch
                }

                val missingRef = result.referenceNumber.isEmpty()

                if (!missingRef) {
                    val isDuplicate = repository.checkDuplicateReference(result.referenceNumber)
                    if (isDuplicate) {
                        duplicateDetected = true
                        duplicateReference = result.referenceNumber
                        Toast.makeText(
                            this@CaptureActivity,
                            "DUPLICATE DETECTED! Reference #${result.referenceNumber} already exists!",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                var finalCustomerName = result.customerName
                originalAmount = result.amount

                hasValidDate = isValidTransactionDate(result.dateTime)

                if (!duplicateDetected) {
                    hasFeeTiers = repository.hasFeeTiers()
                    val feeResult = repository.calculateFee(result.amount)
                    if (feeResult.tier != null) {
                        calculatedFee = feeResult.fee
                        discountPercent = feeResult.discountPercent
                        originalFee = feeResult.originalFee
                        totalAmount = result.amount + feeResult.fee
                        feeMessage = "₱${feeResult.fee}"
                    } else {
                        calculatedFee = 0.0
                        discountPercent = 0.0
                        originalFee = 0.0
                        totalAmount = result.amount
                        feeMessage = if (hasFeeTiers) {
                            "No fee tier found for ₱${result.amount}"
                        } else {
                            "No fee tiers configured"
                        }
                    }
                }

                val isUnknown = finalCustomerName == "UnknownCustomer" ||
                        finalCustomerName.isBlank() ||
                        finalCustomerName.isEmpty()

                val phoneRelevant = isPhoneAutoFillRelevant()

                if (!duplicateDetected && isUnknown && result.customerPhone.isNotEmpty() && phoneRelevant) {
                    val savedName = repository.getCustomerNameByPhoneAndWallet(
                        result.customerPhone,
                        walletType
                    )

                    if (!savedName.isNullOrBlank()) {
                        finalCustomerName = savedName
                        Toast.makeText(
                            this@CaptureActivity,
                            "Auto-filled customer name: $savedName",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                val updatedResult = result.copy(
                    transactionType = type,
                    customerName = finalCustomerName,
                    serviceFee = calculatedFee,
                    discountPercent = discountPercent,
                    originalFee = originalFee
                )
                ocrResult = updatedResult

                if (duplicateDetected) {
                    Toast.makeText(
                        this@CaptureActivity,
                        "This receipt is a DUPLICATE. Cannot save.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    showNextPrompt()
                }

            } catch (e: OutOfMemoryError) {
                Log.e("CaptureActivity", "OOM during OCR: ${e.message}")
                Toast.makeText(
                    this@CaptureActivity,
                    " Image too large. Please retake.",
                    Toast.LENGTH_LONG
                ).show()
                ocrResult = null
                capturedBitmap = null
                showFailureMessage = true
            } catch (e: Exception) {
                Log.e("CaptureActivity", "OCR Error: ${e.message}", e)
                Toast.makeText(
                    this@CaptureActivity,
                    "OCR Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
                ocrResult = null
                capturedBitmap = null
                showFailureMessage = true
            }
            isProcessingOCR = false
            isLoading = false
        }
    }

    private fun saveTransaction(manualFee: Double?, discountPercent: Double?, customResult: OCRResult?) {
        if (!isAuthenticated) {
            Toast.makeText(this, "Please login first", Toast.LENGTH_SHORT).show()
            return
        }

        if (selectedAccount == null) {
            Toast.makeText(this, "Please select an account", Toast.LENGTH_SHORT).show()
            return
        }

        val type = transactionType
        if (type == null) {
            Toast.makeText(this, "Please select Cash In or Cash Out", Toast.LENGTH_SHORT).show()
            return
        }

        val result = customResult ?: ocrResult
        if (result == null || !result.success) {
            Toast.makeText(this, "No valid OCR data to save", Toast.LENGTH_SHORT).show()
            return
        }

        if (!duplicateDetected && getNextPrompt() != PromptType.NONE) {
            showNextPrompt()
            return
        }

        if (duplicateDetected) {
            Toast.makeText(
                this,
                "Cannot save: Duplicate reference #$duplicateReference",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        isLoading = true
        lifecycleScope.launch {
            val account = selectedAccount
            if (account != null) {
                var finalAmount = result.amount
                val finalFee = calculatedFee

                val finalDiscountPercent = discountPercent ?: this@CaptureActivity.discountPercent
                val finalOriginalFee = manualFee ?: this@CaptureActivity.originalFee

                if (feeIncludedInAmount && calculatedFee > 0) {
                    finalAmount = result.amount - calculatedFee
                } else {
                    finalAmount = result.amount
                }

                val finalResult = result.copy(
                    amount = finalAmount,
                    transactionType = type,
                    serviceFee = finalFee,
                    discountPercent = finalDiscountPercent,
                    originalFee = finalOriginalFee
                )

                val isDuplicate = repository.checkDuplicateReference(finalResult.referenceNumber)
                if (isDuplicate) {
                    duplicateDetected = true
                    duplicateReference = finalResult.referenceNumber
                    Toast.makeText(
                        this@CaptureActivity,
                        "DUPLICATE DETECTED! Reference #${finalResult.referenceNumber} already exists!",
                        Toast.LENGTH_LONG
                    ).show()
                    isLoading = false
                    return@launch
                }

                val saveResult = repository.saveTransaction(
                    accountId = account.id,
                    ocrResult = finalResult,
                    walletType = account.walletType,
                    receiptImageUrl = "",
                    manualFee = finalFee
                )

                isLoading = false

                if (saveResult.isSuccess) {
                    val transaction = saveResult.getOrNull()
                    Toast.makeText(this@CaptureActivity, " Transaction saved successfully!", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)

                    if (transaction != null) {
                        val intent = Intent(this@CaptureActivity, TransactionDetailActivity::class.java)
                        intent.putExtra("transaction_id", transaction.id)
                        intent.putExtra("reference_number", transaction.referenceNumber)
                        intent.putExtra("customer_name", transaction.customerName)
                        intent.putExtra("customer_phone", transaction.customerPhone)
                        intent.putExtra("amount", transaction.amount)
                        intent.putExtra("service_fee", transaction.serviceFee)
                        intent.putExtra("transaction_type", transaction.transactionType)
                        intent.putExtra("date_time", transaction.dateTime)
                        intent.putExtra("wallet_type", transaction.walletType)
                        intent.putExtra("account_number", account.accountNumber)
                        intent.putExtra("status", transaction.status)
                        intent.putExtra("discount_percent", finalDiscountPercent)
                        intent.putExtra("original_fee", finalOriginalFee)

                        val utcTimeZone = TimeZone.getTimeZone("UTC")
                        val isoDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                        isoDateFormat.timeZone = utcTimeZone
                        val nowUtc = isoDateFormat.format(Date())
                        intent.putExtra("saved_date_time", nowUtc)

                        startActivity(intent)
                        finish()
                    } else {
                        startActivity(Intent(this@CaptureActivity, DashboardActivity::class.java))
                        finish()
                    }
                } else {
                    val error = saveResult.exceptionOrNull()
                    Log.e("CaptureActivity", "Failed to save: ${error?.message}")

                    if (error?.message?.contains("DUPLICATE_REFERENCE") == true) {
                        duplicateDetected = true
                        duplicateReference = finalResult.referenceNumber
                        Toast.makeText(
                            this@CaptureActivity,
                            "DUPLICATE DETECTED! Reference #${finalResult.referenceNumber} already exists!",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(
                            this@CaptureActivity,
                            "Failed to save: ${error?.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        selectedTab = 1
        if (isAuthenticated && !isProcessingOCR) {
            lifecycleScope.launch {
                loadAccounts()
                if (ocrResult == null) {
                    hasFeeTiers = repository.hasFeeTiers()
                }
                recalculateFeeIfNeeded()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ocrProcessor.close()
    }
}

// ============================================================
// INPUT VALIDATION HELPERS
// ============================================================

private fun isValidDecimalInput(input: String): Boolean {
    if (input.isEmpty()) return true
    if (input.length > 10) return false
    if (!input.matches(Regex("^\\d*\\.?\\d{0,2}$"))) return false
    return true
}

private fun isValidPercentInput(input: String): Boolean {
    if (input.isEmpty()) return true
    if (input.length > 6) return false
    if (!input.matches(Regex("^\\d{0,3}\\.?\\d{0,2}$"))) return false
    val value = input.toDoubleOrNull() ?: return true
    return value in 0.0..100.0
}

private fun isValidNameInput(input: String): Boolean {
    return input.all { it.isLetter() || it == ' ' }
}

// ============================================================
// MISSING INFO DIALOG
// ============================================================

@Composable
fun MissingInfoDialog(
    showRefField: Boolean,
    showNameField: Boolean,
    showPhoneField: Boolean,
    currentReference: String,
    currentName: String,
    currentPhone: String,
    onReferenceChange: (String) -> Unit,
    onNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xFFFF9800).copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = null,
                            tint = Color(0xFFFF6F00),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column {
                    Text(
                        when {
                            showRefField && showNameField && showPhoneField -> "Missing Information"
                            showRefField && showPhoneField -> "Reference & Phone"
                            showNameField && showPhoneField -> "Name & Phone"
                            showRefField -> "Reference Number"
                            showNameField -> "Customer Name"
                            showPhoneField -> "Phone Number"
                            else -> "Missing Information"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    Text(
                        "Fill in the missing details",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            when {
                                showRefField && showNameField && showPhoneField ->
                                    "These details were not detected from the receipt. Please enter them manually."
                                showPhoneField && !showRefField && !showNameField ->
                                    "The phone number was not detected from the receipt. Please enter it manually."
                                showRefField ->
                                    "The reference number was not detected from the receipt. Please enter it manually."
                                showNameField ->
                                    "The customer name was not detected from the receipt. Please enter it manually."
                                else ->
                                    "Some details were not detected. Please enter them manually."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }

                if (showRefField) {
                    OutlinedTextField(
                        value = currentReference,
                        onValueChange = onReferenceChange,
                        label = { Text("Reference Number *") },
                        placeholder = { Text("Enter reference number") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = outlineColor
                        ),
                        leadingIcon = {
                            Icon(
                                Icons.Default.Receipt,
                                contentDescription = null,
                                tint = primaryColor
                            )
                        }
                    )
                }

                if (showNameField) {
                    OutlinedTextField(
                        value = currentName,
                        onValueChange = { input ->
                            if (isValidNameInput(input) || input.isEmpty()) {
                                onNameChange(input)
                            }
                        },
                        label = { Text("Customer Name *") },
                        placeholder = { Text("Enter customer name") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = outlineColor
                        ),
                        leadingIcon = {
                            Icon(
                                Icons.Default.Person,
                                contentDescription = null,
                                tint = primaryColor
                            )
                        }
                    )
                }

                if (showPhoneField) {
                    OutlinedTextField(
                        value = currentPhone,
                        onValueChange = { input ->
                            if (input.all {
                                    it.isDigit() || it == ' ' || it == '+' ||
                                            it == '-' || it == '(' || it == ')'
                                } || input.isEmpty()
                            ) {
                                onPhoneChange(input)
                            }
                        },
                        label = { Text("Phone Number *") },
                        placeholder = { Text("e.g., 09171234567") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = outlineColor
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        leadingIcon = {
                            Icon(
                                Icons.Default.Phone,
                                contentDescription = null,
                                tint = primaryColor
                            )
                        }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.width(120.dp)
            ) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("Cancel", color = onSurfaceVariant)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(
    accounts: List<EWalletAccount>,
    selectedAccount: EWalletAccount?,
    onAccountSelected: (EWalletAccount?) -> Unit,
    expandedAccountMenu: Boolean,
    onToggleAccountMenu: () -> Unit,
    transactionType: String?,
    onTransactionTypeSelected: (String) -> Unit,
    showTypeRequiredMessage: Boolean,
    capturedBitmap: Bitmap?,
    ocrResult: OCRResult?,
    isLoading: Boolean,
    isProcessingOCR: Boolean,
    duplicateDetected: Boolean,
    duplicateReference: String,
    showAccountRequiredMessage: Boolean,
    isAutoSelected: Boolean,
    feeMessage: String,
    hasFeeTiers: Boolean,
    calculatedFee: Double,
    totalAmount: Double,
    originalAmount: Double,
    feeIncludedInAmount: Boolean,
    discountPercent: Double,
    originalFee: Double,
    hasValidDate: Boolean,
    showFailureMessage: Boolean,
    onFeeToggleChange: (Boolean) -> Unit,
    onTakePhoto: () -> Unit,
    onPickImage: () -> Unit,
    onSaveTransaction: () -> Unit,
    onBackClick: () -> Unit,
    onReset: () -> Unit,
    onSetupFee: () -> Unit,
    onManualFeeInput: () -> Unit,
    onEditCustomerName: (OCRResult) -> Unit,
    onEditReference: (OCRResult) -> Unit,
    onEditPhone: (OCRResult) -> Unit,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline
    val errorColor = MaterialTheme.colorScheme.error

    val displayAmount = remember(ocrResult, calculatedFee, feeIncludedInAmount) {
        if (ocrResult != null && calculatedFee > 0) {
            if (feeIncludedInAmount) ocrResult.amount - calculatedFee else ocrResult.amount
        } else ocrResult?.amount ?: 0.0
    }

    val displayTotal = remember(ocrResult, calculatedFee, feeIncludedInAmount) {
        if (ocrResult != null && calculatedFee > 0) {
            if (feeIncludedInAmount) ocrResult.amount else ocrResult.amount + calculatedFee
        } else ocrResult?.amount ?: 0.0
    }

    val formattedDate = remember(ocrResult, hasValidDate) {
        if (hasValidDate && ocrResult != null && ocrResult.dateTime.isNotEmpty()) {
            try {
                val formatted = formatDateTime(ocrResult.dateTime)
                if (formatted.isNotEmpty()) formatted else ocrResult.dateTime
            } catch (e: Exception) {
                ocrResult.dateTime
            }
        } else ""
    }

    // Phone display matrix
    // - ShopeePay: hidden always
    // - GCash cash-out: hidden
    // - Maya & GrabPay: always shown + required (both cash-in & cash-out)
    // - GCash cash-in & others: shown + required only for cash-in
    val walletType = selectedAccount?.walletType ?: ""
    val hidePhone = walletType.equals("ShopeePay", ignoreCase = true) ||
            (walletType.equals("GCash", ignoreCase = true) && transactionType == "cash-out")
    val phoneRequired = !hidePhone && (
            walletType.equals("Maya", ignoreCase = true) ||
                    walletType.equals("GrabPay", ignoreCase = true) ||
                    transactionType == "cash-in"
            )

    Scaffold(
        containerColor = backgroundColor,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Capture Receipt",
                        fontWeight = FontWeight.Bold,
                        color = onPrimaryColor
                    )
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
                actions = {
                    if (capturedBitmap != null || ocrResult != null) {
                        TextButton(onClick = onReset) {
                            Text("Reset", color = onPrimaryColor)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = primaryColor
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = surfaceColor
            ) {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Home, contentDescription = "Dashboard") },
                    label = { Text("Dashboard") },
                    selected = selectedTab == 0,
                    onClick = { onTabSelected(0) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.Add, contentDescription = "Capture") },
                    label = { Text("Capture") },
                    selected = selectedTab == 1,
                    onClick = { onTabSelected(1) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "History") },
                    label = { Text("History") },
                    selected = selectedTab == 2,
                    onClick = { onTabSelected(2) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.AccountBox, contentDescription = "Accounts") },
                    label = { Text("Accounts") },
                    selected = selectedTab == 3,
                    onClick = { onTabSelected(3) }
                )

                NavigationBarItem(
                    icon = { Icon(Icons.Default.Person, contentDescription = "Profile") },
                    label = { Text("Profile") },
                    selected = selectedTab == 4,
                    onClick = { onTabSelected(4) }
                )
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(backgroundColor)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (showAccountRequiredMessage)
                            errorColor.copy(alpha = 0.15f)
                        else
                            surfaceColor
                    ),
                    border = if (showAccountRequiredMessage)
                        BorderStroke(2.dp, errorColor)
                    else null
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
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
                                    "Select Account",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (showAccountRequiredMessage) errorColor else onSurfaceColor
                                )

                                if (isAutoSelected && selectedAccount != null) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = Color(0xFF4CAF50)
                                    ) {
                                        Text(
                                            "AUTO",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            if (showAccountRequiredMessage) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = errorColor
                                ) {
                                    Text(
                                        "REQUIRED",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        if (accounts.isEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    "No accounts found. Please add an account first.",
                                    modifier = Modifier.padding(12.dp),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.height(8.dp))

                            Box {
                                OutlinedButton(
                                    onClick = onToggleAccountMenu,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = onSurfaceColor
                                    ),
                                    border = BorderStroke(1.dp, outlineColor)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val account = selectedAccount
                                        Text(
                                            if (account != null) {
                                                "${account.name} (${account.walletType} - ${account.accountNumber})"
                                            } else {
                                                "Select Account"
                                            },
                                            color = if (selectedAccount != null) onSurfaceColor else onSurfaceVariant,
                                            fontWeight = if (selectedAccount != null) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            if (expandedAccountMenu) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = onSurfaceVariant
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = expandedAccountMenu,
                                    onDismissRequest = { onToggleAccountMenu() },
                                    modifier = Modifier.fillMaxWidth(0.9f)
                                ) {
                                    accounts.forEach { account ->
                                        val isSelected = selectedAccount?.id == account.id
                                        val config = getWalletConfig(account.walletType)

                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = config.color.copy(alpha = 0.15f),
                                                        modifier = Modifier.size(32.dp)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                imageVector = config.icon,
                                                                contentDescription = config.displayName,
                                                                tint = config.color,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }

                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            account.name,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            "${account.walletType} - ${account.accountNumber}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            },
                                            onClick = {
                                                onAccountSelected(account)
                                                onToggleAccountMenu()
                                            },
                                            leadingIcon = if (isSelected) {
                                                {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = primaryColor
                                                    )
                                                }
                                            } else null
                                        )
                                    }
                                }
                            }

                            val account = selectedAccount
                            if (account != null) {
                                Spacer(modifier = Modifier.height(8.dp))

                                val config = getWalletConfig(account.walletType)

                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isAutoSelected)
                                        Color(0xFF4CAF50).copy(alpha = 0.15f)
                                    else
                                        config.color.copy(alpha = 0.15f),
                                    border = if (isAutoSelected) BorderStroke(1.dp, Color(0xFF4CAF50)) else null
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = config.color.copy(alpha = 0.2f),
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = config.icon,
                                                    contentDescription = config.displayName,
                                                    tint = config.color,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    if (isAutoSelected) "Auto-selected" else "Using",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isAutoSelected) Color(0xFF2E7D32) else config.color
                                                )
                                                if (isAutoSelected) {
                                                    Surface(
                                                        shape = RoundedCornerShape(3.dp),
                                                        color = Color(0xFF4CAF50)
                                                    ) {
                                                        Text(
                                                            "AUTO",
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontSize = 9.sp,
                                                            color = Color.White,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                account.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = onSurfaceColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${account.walletType} - ${account.accountNumber}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            if (accounts.size > 1) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "Tap to change account",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (showTypeRequiredMessage)
                            errorColor.copy(alpha = 0.15f)
                        else
                            surfaceColor
                    ),
                    border = if (showTypeRequiredMessage)
                        BorderStroke(2.dp, errorColor)
                    else null
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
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
                                    "Transaction Type",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (showTypeRequiredMessage) errorColor else onSurfaceColor
                                )

                                if (transactionType == null) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = if (showTypeRequiredMessage) errorColor else Color(0xFFFF9800)
                                    ) {
                                        Text(
                                            "REQUIRED",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val typeOptions = listOf(
                                Pair("cash-in", "Cash In"),
                                Pair("cash-out", "Cash Out")
                            )

                            typeOptions.forEach { (type, label) ->
                                val isSelected = transactionType == type
                                val typeColor = if (type == "cash-in")
                                    Color(0xFF2E7D32)
                                else
                                    Color(0xFFE65100)

                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onTransactionTypeSelected(type) },
                                    label = {
                                        Text(
                                            label,
                                            color = if (isSelected) Color.White else typeColor,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = typeColor,
                                        selectedLabelColor = Color.White,
                                        containerColor = typeColor.copy(alpha = 0.15f),
                                        labelColor = typeColor
                                    ),
                                    border = if (isSelected) {
                                        BorderStroke(2.dp, typeColor)
                                    } else {
                                        BorderStroke(1.dp, outlineColor)
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        if (transactionType == null) {
                            Text(
                                "Please select Cash In or Cash Out before scanning",
                                style = MaterialTheme.typography.bodySmall,
                                color = errorColor,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Text(
                                if (transactionType == "cash-in")
                                    "Cash In: Money is being added to the account"
                                else
                                    "Cash Out: Money is being withdrawn from the account",
                                style = MaterialTheme.typography.bodySmall,
                                color = onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                val isReady = selectedAccount != null && transactionType != null && !isProcessingOCR

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onTakePhoto,
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(12.dp),
                        enabled = isReady,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isReady) primaryColor else outlineColor
                        )
                    ) {
                        if (isProcessingOCR) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = onPrimaryColor
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Processing...")
                        } else {
                            Icon(Icons.Default.CameraAlt, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Camera")
                        }
                    }

                    Button(
                        onClick = onPickImage,
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(12.dp),
                        enabled = isReady,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isReady) MaterialTheme.colorScheme.secondary else outlineColor
                        )
                    ) {
                        if (isProcessingOCR) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = onPrimaryColor
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Processing...")
                        } else {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Gallery")
                        }
                    }
                }

                if (!isReady && !isProcessingOCR) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        when {
                            selectedAccount == null && transactionType == null ->
                                "Please select an account AND transaction type first"
                            selectedAccount == null ->
                                "Please select an account first"
                            transactionType == null ->
                                "Please select Cash In or Cash Out first"
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = errorColor
                    )
                }
            }

            if (showFailureMessage && ocrResult == null && !isProcessingOCR) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = errorColor.copy(alpha = 0.15f)),
                        border = BorderStroke(2.dp, errorColor),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = errorColor,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Failed to Extract Data",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = errorColor
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Amount could not be read. Please use Camera or Gallery above to retake.",
                                style = MaterialTheme.typography.bodySmall,
                                color = errorColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            if (duplicateDetected) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = errorColor.copy(alpha = 0.15f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                        border = BorderStroke(2.dp, errorColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = errorColor,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    "DUPLICATE DETECTED",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = errorColor
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Reference #$duplicateReference already exists!",
                                style = MaterialTheme.typography.bodyMedium,
                                color = errorColor,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "This transaction cannot be saved. Please verify the receipt and try again with a different one.",
                                style = MaterialTheme.typography.bodySmall,
                                color = errorColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            capturedBitmap?.let { bitmap ->
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = surfaceColor)
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Captured Receipt",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(250.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
            }

            val result = ocrResult
            if (result != null && result.success) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (duplicateDetected)
                                errorColor.copy(alpha = 0.15f)
                            else
                                surfaceColor
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = " Extracted Data",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (duplicateDetected) errorColor else Color(0xFF2E7D32),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                if (duplicateDetected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = errorColor
                                    ) {
                                        Text(
                                            text = "DUPLICATE",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Reference",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        if (result.referenceNumber.isEmpty()) "Not extracted" else result.referenceNumber,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (result.referenceNumber.isEmpty()) errorColor else Color(0xFF2E7D32)
                                    )
                                    IconButton(
                                        onClick = { onEditReference(result) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Edit reference",
                                            tint = if (result.referenceNumber.isEmpty()) errorColor else primaryColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (result.referenceNumber.isEmpty()) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = errorColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Customer",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        if (result.customerName.isEmpty()) "UnknownCustomer" else result.customerName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (result.customerName == "UnknownCustomer" || result.customerName.isEmpty())
                                            errorColor
                                        else
                                            Color(0xFF2E7D32)
                                    )
                                    IconButton(
                                        onClick = { onEditCustomerName(result) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Edit customer name",
                                            tint = primaryColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (result.customerName == "UnknownCustomer" || result.customerName.isEmpty()) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = errorColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            // Phone row
                            // - Hidden entirely for ShopeePay (any type) and GCash cash-out
                            // - Maya & GrabPay: shown + edit icon always (cash-in & cash-out)
                            // - GCash cash-in: shown + edit icon always
                            if (!hidePhone) {
                                val phoneMissing = result.customerPhone.isEmpty()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (phoneRequired) "Phone *" else "Phone",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = onSurfaceVariant
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            if (phoneMissing) "Not extracted" else result.customerPhone,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = if (phoneMissing) errorColor else Color(0xFF2E7D32)
                                        )

                                        // Edit icon shows whenever phone is required for this wallet+type
                                        // (GCash cash-in, Maya both, GrabPay both) — even if phone
                                        // already extracted, so the user can change it.
                                        if (phoneRequired) {
                                            IconButton(
                                                onClick = { onEditPhone(result) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Edit,
                                                    contentDescription = "Edit phone",
                                                    tint = if (phoneMissing) errorColor else primaryColor,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }

                                        // Warning icon ONLY when phone is actually missing
                                        if (phoneMissing && phoneRequired) {
                                            Icon(
                                                Icons.Default.Warning,
                                                contentDescription = null,
                                                tint = errorColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            DetailRow("Amount", "₱${String.format(Locale.US, "%,.2f", displayAmount)}")

                            if (discountPercent > 0 && originalFee > 0) {
                                DetailRow("Original Fee", "₱${String.format(Locale.US, "%,.2f", originalFee)}")
                                DetailRow("Discount", "${String.format(Locale.US, "%.0f", discountPercent)}% (-₱${String.format(Locale.US, "%,.2f", originalFee - calculatedFee)})")
                                DetailRow("Service Fee (After Discount)", "₱${String.format(Locale.US, "%,.2f", calculatedFee)}", bold = true)
                            } else if (calculatedFee > 0) {
                                DetailRow("Service Fee", "₱${String.format(Locale.US, "%,.2f", calculatedFee)}")
                            } else if (feeMessage.isNotEmpty() && (feeMessage.contains("No fee tier") || feeMessage.contains("No fee tiers"))) {
                                DetailRow("Service Fee", feeMessage)
                            } else if (calculatedFee == 0.0 && hasFeeTiers) {
                                DetailRow("Service Fee", "Not set")
                            }

                            DetailRow("Total Amount", "₱${String.format(Locale.US, "%,.2f", displayTotal)}", bold = true)

                            if (hasValidDate && result.dateTime.isNotEmpty()) {
                                val displayDate = if (formattedDate.isNotEmpty()) formattedDate else result.dateTime
                                DetailRow("Date/Time", displayDate)
                            }

                            val typeDisplay = if (transactionType == "cash-in") "Cash In" else "Cash Out"
                            DetailRow("Type", typeDisplay)

                            val account = selectedAccount
                            if (account != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                HorizontalDivider(color = outlineColor)
                                Spacer(modifier = Modifier.height(4.dp))
                                DetailRow("Wallet", account.walletType)
                                DetailRow("Account", account.accountNumber)
                                DetailRow("Name", account.name.ifEmpty { "Unnamed" })
                            }

                            if (duplicateDetected) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = errorColor.copy(alpha = 0.2f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Block,
                                            contentDescription = null,
                                            tint = errorColor,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Column {
                                            Text(
                                                "Cannot Save Duplicate",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = errorColor
                                            )
                                            Text(
                                                "This reference number already exists in your history.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = errorColor
                                            )
                                        }
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(8.dp))
                                HorizontalDivider(color = outlineColor)
                                Spacer(modifier = Modifier.height(8.dp))

                                if (calculatedFee > 0) {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (feeIncludedInAmount)
                                                Color(0xFF2E7D32).copy(alpha = 0.15f)
                                            else
                                                Color(0xFFFF9800).copy(alpha = 0.15f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        "Fee Included?",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        color = onSurfaceColor
                                                    )

                                                    Switch(
                                                        checked = feeIncludedInAmount,
                                                        onCheckedChange = onFeeToggleChange,
                                                        colors = SwitchDefaults.colors(
                                                            checkedThumbColor = primaryColor,
                                                            checkedTrackColor = primaryColor.copy(alpha = 0.5f)
                                                        ),
                                                        modifier = Modifier.size(48.dp)
                                                    )
                                                }

                                                Text(
                                                    if (feeIncludedInAmount) {
                                                        " Fee already included in total"
                                                    } else {
                                                        " Fee will be added separately"
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (feeIncludedInAmount) Color(0xFF2E7D32) else Color(0xFFE65100),
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (feeIncludedInAmount) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Card(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(8.dp),
                                            colors = CardDefaults.cardColors(
                                                containerColor = Color(0xFF2E7D32).copy(alpha = 0.15f)
                                            )
                                        ) {
                                            Column(modifier = Modifier.padding(12.dp)) {
                                                Text(
                                                    " Breakdown",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF2E7D32)
                                                )
                                                Spacer(modifier = Modifier.height(4.dp))
                                                DetailRow("Total Received", "₱${String.format(Locale.US, "%,.2f", result.amount)}")
                                                DetailRow("Principal", "₱${String.format(Locale.US, "%,.2f", displayAmount)}")

                                                if (discountPercent > 0 && originalFee > 0) {
                                                    DetailRow("Original Fee", "₱${String.format(Locale.US, "%,.2f", originalFee)}")
                                                    DetailRow("Discount", "${String.format(Locale.US, "%.0f", discountPercent)}%")
                                                }
                                                DetailRow("Service Fee", "₱${String.format(Locale.US, "%,.2f", calculatedFee)}")
                                            }
                                        }
                                    }
                                }

                                if (calculatedFee == 0.0 && hasFeeTiers && feeMessage.contains("No fee")) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = onSetupFee,
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = primaryColor,
                                                    contentColor = onPrimaryColor
                                                ),
                                                modifier = Modifier.weight(1f).height(36.dp)
                                            ) {
                                                Text("Setup Fee", style = MaterialTheme.typography.bodySmall)
                                            }
                                            OutlinedButton(
                                                onClick = onManualFeeInput,
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.weight(1f).height(36.dp),
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = onSurfaceColor
                                                )
                                            ) {
                                                Text("Input Fee", style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }

                                if (result.customerName == "UnknownCustomer" || result.customerName.isEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = errorColor.copy(alpha = 0.15f)
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Info,
                                                contentDescription = null,
                                                tint = errorColor,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                "Customer name not detected. Please enter it manually.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = errorColor
                                            )
                                        }
                                    }
                                }

                                if (calculatedFee == 0.0 && hasFeeTiers && !feeMessage.contains("No fee")) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Info,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                "Service fee not set. Click 'Input Fee' or 'Setup Fee' to set one.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                val isOcrValid = ocrResult?.success == true
                val hasAccount = selectedAccount != null
                val hasType = transactionType != null
                val hasAmount = (ocrResult?.amount ?: 0.0) > 0.0
                val isReady = hasAccount && hasType && isOcrValid &&
                        !duplicateDetected && !isProcessingOCR && hasAmount

                Button(
                    onClick = onSaveTransaction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(12.dp),
                    enabled = isReady,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            duplicateDetected -> outlineColor
                            !hasAccount || !hasType -> outlineColor
                            isProcessingOCR -> Color(0xFFFF9800)
                            else -> primaryColor
                        }
                    )
                ) {
                    when {
                        isProcessingOCR -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = onPrimaryColor
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Processing...")
                        }
                        duplicateDetected -> {
                            Icon(Icons.Default.Block, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Duplicate - Cannot Save")
                        }
                        !hasAccount -> Text("Select Account First")
                        !hasType -> Text("Select Cash In/Out First")
                        !isOcrValid -> Text("Scan Receipt First")
                        !hasAmount -> Text("Amount Missing - Retake")
                        else -> Text("Save Transaction")
                    }
                }
            }

            if (duplicateDetected) {
                item {
                    Text(
                        "Tip: This receipt has a duplicate reference number. Please verify the receipt and try again with a different one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = errorColor,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
fun DetailRow(label: String, value: String, bold: Boolean = false) {
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (bold) onSurfaceColor else onSurfaceVariant,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = if (bold) Color(0xFF2E7D32) else Color(0xFF1B5E20)
        )
    }
}

// ============================================================
// FEE INPUT DIALOG — numbers only
// ============================================================

@Composable
fun FeeInputDialog(
    amount: Double,
    feeAmount: String,
    onFeeAmountChange: (String) -> Unit,
    discountPercent: String,
    onDiscountPercentChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onSetupFee: () -> Unit
) {
    var discountEnabled by remember { mutableStateOf(false) }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val outlineColor = MaterialTheme.colorScheme.outline

    val feeValue = feeAmount.toDoubleOrNull()
    val discountValue = discountPercent.toDoubleOrNull() ?: 0.0
    val feeValid = feeValue != null && feeValue >= 0
    val discountValid = !discountEnabled || (discountValue in 0.0..100.0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceColor,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xFFFF9800).copy(alpha = 0.15f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.AttachMoney,
                            contentDescription = null,
                            tint = Color(0xFFFF6F00),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column {
                    Text(
                        "Set Service Fee",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = onSurfaceColor
                    )
                    if (amount > 0) {
                        Text(
                            "Amount: ₱${String.format(Locale.US, "%,.2f", amount)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                    Text(
                        "Enter the service fee for this transaction",
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "Enter fee amount for this transaction:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = onSurfaceColor
                )

                OutlinedTextField(
                    value = feeAmount,
                    onValueChange = { input ->
                        if (isValidDecimalInput(input) || input.isEmpty()) {
                            onFeeAmountChange(input)
                        }
                    },
                    label = { Text("Fee Amount (₱)") },
                    placeholder = { Text("e.g., 5.00") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primaryColor,
                        unfocusedBorderColor = outlineColor
                    ),
                    leadingIcon = {
                        Text("₱", color = primaryColor, fontWeight = FontWeight.Bold)
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal
                    )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (discountEnabled) Color(0xFFFF9800).copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Enable Discount",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (discountEnabled) Color(0xFFE65100) else onSurfaceVariant
                        )
                        Text(
                            if (discountEnabled) "Discount will be applied to the fee" else "No discount applied",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = discountEnabled,
                        onCheckedChange = {
                            discountEnabled = it
                            if (!it) onDiscountPercentChange("")
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFFFF6F00),
                            checkedTrackColor = Color(0xFFFF6F00).copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.size(36.dp)
                    )
                }

                if (discountEnabled) {
                    OutlinedTextField(
                        value = discountPercent,
                        onValueChange = { input ->
                            if (isValidPercentInput(input) || input.isEmpty()) {
                                onDiscountPercentChange(input)
                            }
                        },
                        label = { Text("Discount (%)") },
                        placeholder = { Text("e.g., 10 (0% to 100%)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFFF6F00),
                            unfocusedBorderColor = outlineColor,
                            focusedLabelColor = Color(0xFFFF6F00)
                        ),
                        leadingIcon = {
                            Text("%", color = Color(0xFFFF6F00), fontWeight = FontWeight.Bold)
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal
                        )
                    )

                    val fee = feeAmount.toDoubleOrNull() ?: 0.0
                    val discount = discountPercent.toDoubleOrNull() ?: 0.0
                    val finalFee = if (discount > 0 && discount <= 100) {
                        fee - (fee * discount / 100.0)
                    } else fee

                    if (fee > 0 && discount > 0 && discount <= 100) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xFF2E7D32).copy(alpha = 0.15f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Original Fee", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                                    Text(
                                        "₱${String.format(Locale.US, "%,.2f", fee)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFC62828)
                                    )
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        "Discount ${String.format(Locale.US, "%.0f", discount)}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF2E7D32),
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "-₱${String.format(Locale.US, "%,.2f", fee * discount / 100.0)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF2E7D32)
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Final Fee", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                                    Text(
                                        "₱${String.format(Locale.US, "%,.2f", finalFee)}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2E7D32)
                                    )
                                }
                            }
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    "Discount % reduces the fee (e.g., 10% discount on ₱100 fee = ₱90)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    "0% to 100% - 100% discount = ₱0 fee",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Or", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant)
                    TextButton(onClick = onSetupFee) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "Setup Fee Tiers",
                            color = primaryColor,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Text(
                    "Note: This will only set the fee in the UI. Click 'Save Transaction' to save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = primaryColor,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = feeValid && discountValid,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor,
                    contentColor = onPrimaryColor
                ),
                modifier = Modifier.width(120.dp)
            ) {
                Text("Set Fee")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = onSurfaceVariant)
            }
        }
    )
}