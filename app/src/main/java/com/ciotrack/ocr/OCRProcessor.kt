package com.ciotrack.ocr

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OCRProcessor {

    companion object {
        private const val TAG = "OCRProcessor"
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 500L

        private const val MAX_OCR_DIMENSION = 2000
        private const val MIN_PREPROCESS_DIMENSION = 1000
        private const val MAX_MEMORY_MB = 50
    }

    private val recognizer: TextRecognizer = TextRecognition.getClient(
        TextRecognizerOptions.Builder().build()
    )

    private fun parseExtractedText(extractedText: String, walletType: String): OCRResult {
        Log.d(TAG, "🔵 EWalletParser (wallet=$walletType)")
        val primary = EWalletParser.parseReceipt(extractedText, walletType)

        val isMaya = walletType.equals("Maya", ignoreCase = true) ||
                EWalletParser2.isMayaReceipt(extractedText)

        if (!isMaya) return primary

        val missingRef = primary.referenceNumber.isEmpty()
        val missingName = primary.customerName.isEmpty() ||
                primary.customerName == "UnknownCustomer"
        val missingAmount = primary.amount <= 0.0
        val missingPhone = primary.customerPhone.isEmpty()
        val missingDate = primary.dateTime.isEmpty() || primary.dateTime == "Unknown"

        val allFieldsPresent = !missingRef && !missingName && !missingAmount &&
                !missingPhone && !missingDate

        if (allFieldsPresent) {
            Log.d(TAG, "🟣 Maya: EWalletParser already complete — no merge needed")
            return primary
        }

        Log.d(TAG, "🟣 Maya: EWalletParser incomplete → merging EWalletParser2")
        val secondary = EWalletParser2.parseReceipt(extractedText)

        val merged = primary.copy(
            referenceNumber = if (missingRef) secondary.referenceNumber else primary.referenceNumber,
            customerName = if (missingName) secondary.customerName else primary.customerName,
            customerPhone = if (missingPhone) secondary.customerPhone else primary.customerPhone,
            amount = if (missingAmount) secondary.amount else primary.amount,
            dateTime = if (missingDate) secondary.dateTime else primary.dateTime,
            merchantName = if (primary.merchantName.isEmpty()) secondary.merchantName else primary.merchantName,
            transactionType = if (primary.transactionType.isBlank()) secondary.transactionType else primary.transactionType,
            rawText = primary.rawText.ifEmpty { secondary.rawText },
            success = primary.success || secondary.success
        )

        return merged
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun processImage(bitmap: Bitmap, walletType: String): OCRResult =
        suspendCancellableCoroutine { continuation ->
            try {
                val processedBitmap = preprocessImage(bitmap)
                val image = InputImage.fromBitmap(processedBitmap, 0)

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        handleProcessImageSuccess(visionText, walletType, continuation)
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "OCR Failed: ${e.message}", e)
                        continuation.resumeWithException(e)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "OCR Exception: ${e.message}", e)
                continuation.resumeWithException(e)
            }
        }

    private fun handleProcessImageSuccess(
        visionText: com.google.mlkit.vision.text.Text,
        walletType: String,
        continuation: kotlinx.coroutines.CancellableContinuation<OCRResult>
    ) {
        val extractedText = extractTextWithLines(visionText)
        Log.d(TAG, "OCR Success: ${extractedText.length} chars")

        if (extractedText.isBlank()) {
            continuation.resume(OCRResult(success = false, rawText = "", transactionType = walletType))
            return
        }

        val result = parseExtractedText(extractedText, walletType)
        val finalResult = applyDateFallback(result, extractedText)
        continuation.resume(finalResult)
    }

    private fun applyDateFallback(result: OCRResult, rawText: String): OCRResult {
        return if (result.dateTime.isEmpty() || result.dateTime == "Unknown") {
            val extractedDate = extractDateFromText(rawText)
            if (extractedDate.isNotEmpty()) result.copy(dateTime = extractedDate) else result
        } else result
    }

    // ✅ FIXED: extracted into pattern/format holders to reduce nesting + LOC
    private data class DateParsePattern(val regex: Regex)
    private data class DateParseFormat(val pattern: String)

    private val priorityDatePatterns: List<DateParsePattern> by lazy {
        listOf(
            DateParsePattern(Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2})", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}\\s+at\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M?)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2})", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(:\\d{2})?)", RegexOption.IGNORE_CASE)),
            DateParsePattern(Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s*[·•|]\\s*\\d{1,2}:\\d{2}(\\s*[AP]M)?)", RegexOption.IGNORE_CASE))
        )
    }

    private val dateParseFormats: List<DateParseFormat> by lazy {
        listOf(
            "MMM dd yyyy; hh:mm:ss a", "MMM d yyyy; hh:mm:ss a",
            "MMM dd yyyy; hh:mm a", "MMM d yyyy; hh:mm a",
            "MMM dd yyyy; HH:mm:ss", "MMM d yyyy; HH:mm:ss",
            "MMM dd yyyy; HH:mm", "MMM d yyyy; HH:mm",
            "MMM dd, yyyy; hh:mm:ss a", "MMM d, yyyy; hh:mm:ss a",
            "MMM dd, yyyy; hh:mm a", "MMM d, yyyy; hh:mm a",
            "dd MMM yyyy 'at' hh:mm a", "dd MMM yyyy 'at' h:mm a",
            "d MMM yyyy 'at' hh:mm a", "d MMM yyyy 'at' h:mm a",
            "dd MMM yyyy 'at' HH:mm", "d MMM yyyy 'at' HH:mm",
            "dd MMM yyyy, h:mm a", "dd MMM yyyy, hh:mm a",
            "dd MMM yyyy, H:mm", "dd MMM yyyy, HH:mm",
            "dd MMM yyyy, h:mm:ss a", "dd MMM yyyy, hh:mm:ss a",
            "dd MMM yyyy, H:mm:ss", "dd MMM yyyy, HH:mm:ss",
            "d MMM yyyy, h:mm a", "d MMM yyyy, hh:mm a",
            "dd MMM yyyy h:mm a", "dd MMM yyyy hh:mm a",
            "dd MMM yyyy HH:mm", "d MMM yyyy h:mm a",
            "d MMM yyyy HH:mm", "MMM dd, yyyy, hh:mm a",
            "MMM d, yyyy, hh:mm a", "MMM dd, yyyy, HH:mm",
            "MMM d, yyyy, HH:mm", "MMM dd, yyyy hh:mm:ss a",
            "MMM d, yyyy hh:mm:ss a", "MMM dd, yyyy hh:mm a",
            "MMM d, yyyy hh:mm a", "MMM dd, yyyy HH:mm:ss",
            "MMM d, yyyy HH:mm:ss", "MMM dd, yyyy HH:mm",
            "MMM d, yyyy HH:mm", "MMM dd yyyy hh:mm a",
            "MMM d yyyy hh:mm a", "MMM dd yyyy HH:mm",
            "MMM d yyyy HH:mm", "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm"
        ).map { DateParseFormat(it) }
    }

    // ✅ FIXED: 101 LOC → ~35 LOC, nesting 4 → 2, using helpers
    private fun extractDateFromText(text: String): String {
        val outputFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)

        for (pattern in priorityDatePatterns) {
            for (match in pattern.regex.findAll(text)) {
                val dateStr = normalizeDateCandidate(match.value)
                val parsed = parseDateWithFormats(dateStr, currentYear) ?: continue
                return outputFormat.format(parsed)
            }
        }
        return ""
    }

    private fun normalizeDateCandidate(raw: String): String {
        var cleaned = raw.trim().replace(Regex("\\s+"), " ")
        cleaned = cleaned.replace(Regex("^[A-Za-z]+,\\s+"), "")
        return cleaned
    }

    private fun parseDateWithFormats(dateStr: String, currentYear: Int): Date? {
        for (format in dateParseFormats) {
            try {
                val sdf = SimpleDateFormat(format.pattern, Locale.US).apply { isLenient = false }
                val parsed = sdf.parse(dateStr) ?: continue
                val year = Calendar.getInstance().apply { time = parsed }.get(Calendar.YEAR)
                if (year in 2020..(currentYear + 1)) return parsed
            } catch (_: java.text.ParseException) {
                // try next format
            }
        }
        return null
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun processImageWithRetry(bitmap: Bitmap, walletType: String): OCRResult {
        var attempt = 0
        while (attempt <= MAX_RETRIES) {
            try {
                Log.d(TAG, "OCR attempt ${attempt + 1}/${MAX_RETRIES + 1}")
                val result = processImage(bitmap, walletType)

                if (isResultComplete(result)) {
                    val withDate = applyDateFallback(result, result.rawText)
                    return withDate
                }

                if (attempt < MAX_RETRIES) {
                    Log.w(TAG, "OCR attempt ${attempt + 1} incomplete, retrying...")
                    delay(RETRY_DELAY_MS)
                } else {
                    Log.w(TAG, "All OCR attempts returned incomplete data")
                    return applyDateFallback(result, result.rawText)
                }
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "OOM on attempt ${attempt + 1}")
                if (attempt < MAX_RETRIES) delay(RETRY_DELAY_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "OCR attempt ${attempt + 1} failed: ${e.message}")
                if (attempt < MAX_RETRIES) delay(RETRY_DELAY_MS)
            }
            attempt++
        }
        return OCRResult(success = false, rawText = "", transactionType = walletType)
    }

    private fun isResultComplete(result: OCRResult): Boolean =
        result.success && result.referenceNumber.isNotEmpty() && result.amount > 0

    private fun extractTextWithLines(visionText: com.google.mlkit.vision.text.Text): String {
        return buildString {
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    val lineText = line.text.trim()
                    if (lineText.isNotEmpty()) appendLine(lineText)
                }
                if (block.lines.isNotEmpty()) appendLine()
            }
        }.trim()
    }

    private fun preprocessImage(bitmap: Bitmap): Bitmap {
        var processed = resizeIfNeeded(bitmap)
        if (processed.width < MIN_PREPROCESS_DIMENSION || processed.height < MIN_PREPROCESS_DIMENSION) {
            return processed
        }
        if (estimateBitmapMemoryMB(processed) > MAX_MEMORY_MB) return processed
        processed = convertToGrayscaleFast(processed)
        processed = enhanceContrastAdaptive(processed)
        return processed
    }

    private fun estimateBitmapMemoryMB(bitmap: Bitmap): Long =
        bitmap.allocationByteCount / (1024L * 1024L)

    private fun convertToGrayscaleFast(bitmap: Bitmap): Bitmap {
        try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            for (i in pixels.indices) {
                val pixel = pixels[i]
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                val gray = (0.299 * r + 0.587 * g + 0.114 * b).toInt()
                pixels[i] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
            val grayscaleBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            grayscaleBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            return grayscaleBitmap
        } catch (e: OutOfMemoryError) {
            return bitmap
        } catch (e: IllegalArgumentException) {
            return bitmap
        } catch (e: IllegalStateException) {
            return bitmap
        }
    }

    private fun enhanceContrastAdaptive(bitmap: Bitmap): Bitmap {
        try {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            var min = 255
            var max = 0
            for (pixel in pixels) {
                val gray = pixel and 0xFF
                if (gray < min) min = gray
                if (gray > max) max = gray
            }
            val range = max - min
            if (range >= 180 || range < 10) return bitmap

            for (i in pixels.indices) {
                val gray = pixels[i] and 0xFF
                val stretched = ((gray - min) * 255 / range).coerceIn(0, 255)
                pixels[i] = (0xFF shl 24) or (stretched shl 16) or (stretched shl 8) or stretched
            }
            val enhancedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            enhancedBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            return enhancedBitmap
        } catch (e: OutOfMemoryError) {
            return bitmap
        } catch (e: IllegalArgumentException) {
            return bitmap
        } catch (e: IllegalStateException) {
            return bitmap
        }
    }

    private fun resizeIfNeeded(bitmap: Bitmap): Bitmap {
        val max = maxOf(bitmap.width, bitmap.height)
        if (max <= MAX_OCR_DIMENSION) return bitmap

        val scale = MAX_OCR_DIMENSION.toFloat() / max
        val newWidth = (bitmap.width * scale).toInt()
        val newHeight = (bitmap.height * scale).toInt()

        return try {
            Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
        } catch (e: OutOfMemoryError) {
            bitmap
        } catch (e: IllegalArgumentException) {
            bitmap
        }
    }

    fun close() {
        try {
            recognizer.close()
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Recognizer already closed: ${e.message}")
        }
    }
}

data class OCRResult(
    val referenceNumber: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val dateTime: String = "",
    val amount: Double = 0.0,
    val serviceFee: Double = 0.0,
    val merchantName: String = "",
    val transactionType: String = "cash-in",
    val rawText: String = "",
    val success: Boolean = false,
    val discountPercent: Double = 0.0,
    val originalFee: Double = 0.0
)