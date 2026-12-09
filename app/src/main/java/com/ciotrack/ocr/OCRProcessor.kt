package com.ciotrack.ocr

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
        TextRecognizerOptions.Builder()
            .build()
    )

    private val dateFormats = listOf(
        "MMM dd yyyy; hh:mm:ss a",
        "MMM d yyyy; hh:mm:ss a",
        "MMM dd yyyy; hh:mm a",
        "MMM d yyyy; hh:mm a",
        "MMM dd yyyy; HH:mm:ss",
        "MMM d yyyy; HH:mm:ss",
        "MMM dd yyyy; HH:mm",
        "MMM d yyyy; HH:mm",
        "MMM dd, yyyy; hh:mm:ss a",
        "MMM d, yyyy; hh:mm:ss a",
        "MMM dd, yyyy; hh:mm a",
        "MMM d, yyyy; hh:mm a",
        "MMM dd, yyyy; HH:mm:ss",
        "MMM d, yyyy; HH:mm:ss",
        "dd MMM yyyy, h:mm a",
        "dd MMM yyyy, hh:mm a",
        "dd MMM yyyy, H:mm",
        "dd MMM yyyy, HH:mm",
        "dd MMM yyyy, h:mm:ss a",
        "dd MMM yyyy, hh:mm:ss a",
        "dd MMM yyyy, H:mm:ss",
        "dd MMM yyyy, HH:mm:ss",
        "d MMM yyyy, h:mm a",
        "d MMM yyyy, hh:mm a",
        "dd MMM yyyy h:mm a",
        "dd MMM yyyy hh:mm a",
        "dd MMM yyyy HH:mm",
        "d MMM yyyy h:mm a",
        "d MMM yyyy HH:mm",
        "MMM dd, yyyy hh:mm a",
        "MMM d, yyyy hh:mm a",
        "MMM dd, yyyy h:mm a",
        "MMM d, yyyy h:mm a",
        "MMM dd, yyyy h:mma",
        "MMM d, yyyy h:mma",
        "MMM dd, yyyy HH:mm",
        "MMM d, yyyy HH:mm",
        "MMM dd, yyyy HH:mm:ss",
        "MMM d, yyyy HH:mm:ss",
        "MMM dd yyyy hh:mm a",
        "MMM d yyyy hh:mm a",
        "MMM dd yyyy HH:mm",
        "MMM d yyyy HH:mm",
        "MM/dd/yyyy hh:mm a",
        "MM/dd/yyyy HH:mm",
        "dd/MM/yyyy hh:mm a",
        "dd/MM/yyyy HH:mm",
        "yyyy-MM-dd hh:mm a",
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd'T'hh:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'hh:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd'T'hh:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'hh:mma",
        "yyyy-MM-dd'T'HH:mma",
        "MMM dd, yyyy 'at' hh:mm a",
        "MMM d, yyyy 'at' hh:mm a",
        "MMM dd, yyyy '·' hh:mm a",
        "MMM d, yyyy '·' hh:mm a",
        "MMM dd, yyyy",
        "MMM d, yyyy",
        "MMM dd yyyy",
        "MMM d yyyy",
        "dd MMM yyyy",
        "d MMM yyyy",
        "yyyy-MM-dd",
        "MM/dd/yyyy",
        "dd/MM/yyyy"
    )

    //============================================================
    // ✅ ROUTER
    // 1. Always run EWalletParser first (your Maya logic lives there)
    // 2. If wallet is Maya AND EWalletParser missed ref/name,
    //    run EWalletParser2 and merge the missing fields
    //============================================================
    private fun parseExtractedText(extractedText: String, walletType: String): OCRResult {
        // Step 1: Always call EWalletParser (untouched — your Maya logic runs here)
        Log.d(TAG, "🔵 EWalletParser (wallet=$walletType)")
        val primary = EWalletParser.parseReceipt(extractedText, walletType)

        // Step 2: Only for Maya wallets — run EWalletParser2 as fallback/merge
        val isMaya = walletType.equals("Maya", ignoreCase = true) ||
                EWalletParser2.isMayaReceipt(extractedText)

        if (!isMaya) return primary

        val missingRef = primary.referenceNumber.isEmpty()
        val missingName = primary.customerName.isEmpty() ||
                primary.customerName == "UnknownCustomer"
        val missingAmount = primary.amount <= 0.0
        val missingPhone = primary.customerPhone.isEmpty()
        val missingDate = primary.dateTime.isEmpty() || primary.dateTime == "Unknown"

        // Nothing to improve — return EWalletParser result as-is
        if (!missingRef && !missingName && !missingAmount && !missingPhone && !missingDate) {
            Log.d(TAG, "🟣 Maya: EWalletParser already complete — no merge needed")
            return primary
        }

        Log.d(TAG, "🟣 Maya: EWalletParser incomplete (ref=$missingRef, name=$missingName, " +
                "amount=$missingAmount, phone=$missingPhone, date=$missingDate) → merging EWalletParser2")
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

        Log.d(TAG, "🟣 Maya merged: ref=${merged.referenceNumber}, name=${merged.customerName}, " +
                "amount=${merged.amount}, phone=${merged.customerPhone}, date=${merged.dateTime}")
        return merged
    }

    suspend fun processImage(bitmap: Bitmap, walletType: String): OCRResult =
        suspendCancellableCoroutine { continuation ->
            try {
                val processedBitmap = preprocessImage(bitmap)
                val image = InputImage.fromBitmap(processedBitmap, 0)

                Log.d(TAG, "Starting OCR processing...")
                Log.d(TAG, "Image dimensions: ${bitmap.width}x${bitmap.height}")
                Log.d(TAG, "Wallet type: $walletType")

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        try {
                            val extractedText = extractTextWithLines(visionText)
                            Log.d(TAG, "OCR Success: Extracted ${extractedText.length} characters")
                            Log.d(TAG, "First 500 chars: ${extractedText.take(500)}")

                            if (extractedText.isBlank()) {
                                Log.w(TAG, "OCR returned empty text")
                                continuation.resume(
                                    OCRResult(
                                        success = false,
                                        rawText = "",
                                        transactionType = walletType
                                    )
                                )
                                return@addOnSuccessListener
                            }

                            Log.d(TAG, "=== EXTRACTED TEXT ===")
                            Log.d(TAG, extractedText)
                            Log.d(TAG, "=== END EXTRACTED TEXT ===")

                            // ✅ Maya-aware routing (EWalletParser first, EWalletParser2 merges)
                            val result = parseExtractedText(extractedText, walletType)

                            val finalResult = if (result.dateTime.isEmpty() || result.dateTime == "Unknown") {
                                Log.d(TAG, "⚠️ Date not found in parsing, trying to extract from raw text...")
                                val extractedDate = extractDateFromText(extractedText)
                                if (extractedDate.isNotEmpty()) {
                                    Log.d(TAG, "✅ Date extracted from raw text: $extractedDate")
                                    result.copy(dateTime = extractedDate)
                                } else {
                                    Log.d(TAG, "❌ No date found in raw text")
                                    result
                                }
                            } else {
                                Log.d(TAG, "✅ Date found: ${result.dateTime}")
                                result
                            }

                            Log.d(TAG, "Parsing result: success=${finalResult.success}, ref=${finalResult.referenceNumber}")
                            Log.d(TAG, "Final result: amount=${finalResult.amount}, date=${finalResult.dateTime}, customer=${finalResult.customerName}")
                            continuation.resume(finalResult)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing OCR result: ${e.message}", e)
                            continuation.resumeWithException(e)
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "OCR Failed: ${e.message}", e)
                        continuation.resumeWithException(e)
                    }
            } catch (e: Exception) {
                Log.e(TAG, "OCR Exception: ${e.message}", e)
                continuation.resumeWithException(e)
            }
        }

    private fun extractDateFromText(text: String): String {
        Log.d(TAG, "🔍 Extracting date from text (strict mode)...")

        val priorityPatterns = listOf(
            Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE),
            Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
            Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2})", RegexOption.IGNORE_CASE),
            Regex("((?:[A-Za-z]+,\\s+)?[A-Za-z]{3,9}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE),
            Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}\\s+at\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M)", RegexOption.IGNORE_CASE),
            Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M)", RegexOption.IGNORE_CASE),
            Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)", RegexOption.IGNORE_CASE),
            Regex("(\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*[AP]M?)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2})", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE),
            Regex("(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(:\\d{2})?)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z]{3,9}\\s+\\d{1,2},\\s+\\d{4}\\s*[·•|]\\s*\\d{1,2}:\\d{2}(\\s*[AP]M)?)", RegexOption.IGNORE_CASE)
        )

        val outputFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.US)

        val formatsToTry = listOf(
            "MMM dd yyyy; hh:mm:ss a",
            "MMM d yyyy; hh:mm:ss a",
            "MMM dd yyyy; hh:mm a",
            "MMM d yyyy; hh:mm a",
            "MMM dd yyyy; HH:mm:ss",
            "MMM d yyyy; HH:mm:ss",
            "MMM dd yyyy; HH:mm",
            "MMM d yyyy; HH:mm",
            "MMM dd, yyyy; hh:mm:ss a",
            "MMM d, yyyy; hh:mm:ss a",
            "MMM dd, yyyy; hh:mm a",
            "MMM d, yyyy; hh:mm a",
            "dd MMM yyyy 'at' hh:mm a",
            "dd MMM yyyy 'at' h:mm a",
            "d MMM yyyy 'at' hh:mm a",
            "d MMM yyyy 'at' h:mm a",
            "dd MMM yyyy 'at' HH:mm",
            "d MMM yyyy 'at' HH:mm",
            "dd MMM yyyy, h:mm a",
            "dd MMM yyyy, hh:mm a",
            "dd MMM yyyy, H:mm",
            "dd MMM yyyy, HH:mm",
            "dd MMM yyyy, h:mm:ss a",
            "dd MMM yyyy, hh:mm:ss a",
            "dd MMM yyyy, H:mm:ss",
            "dd MMM yyyy, HH:mm:ss",
            "d MMM yyyy, h:mm a",
            "d MMM yyyy, hh:mm a",
            "dd MMM yyyy h:mm a",
            "dd MMM yyyy hh:mm a",
            "dd MMM yyyy HH:mm",
            "d MMM yyyy h:mm a",
            "d MMM yyyy HH:mm",
            "MMM dd, yyyy, hh:mm a",
            "MMM d, yyyy, hh:mm a",
            "MMM dd, yyyy, HH:mm",
            "MMM d, yyyy, HH:mm",
            "MMM dd, yyyy hh:mm:ss a",
            "MMM d, yyyy hh:mm:ss a",
            "MMM dd, yyyy hh:mm a",
            "MMM d, yyyy hh:mm a",
            "MMM dd, yyyy HH:mm:ss",
            "MMM d, yyyy HH:mm:ss",
            "MMM dd, yyyy HH:mm",
            "MMM d, yyyy HH:mm",
            "MMM dd yyyy hh:mm a",
            "MMM d yyyy hh:mm a",
            "MMM dd yyyy HH:mm",
            "MMM d yyyy HH:mm",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm"
        )

        val currentYear = Calendar.getInstance().get(Calendar.YEAR)

        for (pattern in priorityPatterns) {
            val matches = pattern.findAll(text).toList()
            for (match in matches) {
                var dateStr = match.value.trim().replace(Regex("\\s+"), " ")
                dateStr = dateStr.replace(Regex("^[A-Za-z]+,\\s+"), "")

                for (fmt in formatsToTry) {
                    try {
                        val sdf = SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }
                        val parsed = sdf.parse(dateStr) ?: continue

                        val year = Calendar.getInstance().apply { time = parsed }.get(Calendar.YEAR)
                        if (year in 2020..(currentYear + 1)) {
                            val formatted = outputFormat.format(parsed)
                            Log.d(TAG, "✅ Parsed date: '$dateStr' → $formatted")
                            return formatted
                        } else {
                            Log.w(TAG, "⚠️ Rejected date (year out of range: $year): $dateStr")
                        }
                    } catch (_: Exception) { }
                }
            }
        }

        Log.d(TAG, "❌ No valid date found")
        return ""
    }

    suspend fun processImageWithRetry(bitmap: Bitmap, walletType: String): OCRResult {
        var lastError: Exception? = null
        var attempt = 0

        while (attempt <= MAX_RETRIES) {
            try {
                Log.d(TAG, "OCR attempt ${attempt + 1}/${MAX_RETRIES + 1}")
                val result = processImage(bitmap, walletType)

                val hasReference = result.referenceNumber.isNotEmpty()
                val hasAmount = result.amount > 0
                val hasDate = result.dateTime.isNotEmpty() && result.dateTime != "Unknown"

                Log.d(TAG, "OCR result check: ref=$hasReference, amount=$hasAmount, date=$hasDate")

                if (result.success && hasReference && hasAmount) {
                    Log.d(TAG, "✅ OCR successful on attempt ${attempt + 1}")

                    if (!hasDate && result.rawText.isNotEmpty()) {
                        Log.d(TAG, "🔍 Date missing, trying to extract from raw text...")
                        val extractedDate = extractDateFromText(result.rawText)
                        if (extractedDate.isNotEmpty()) {
                            Log.d(TAG, "✅ Date extracted on attempt ${attempt + 1}: $extractedDate")
                            return result.copy(dateTime = extractedDate)
                        }
                    }

                    return result
                }

                if (attempt < MAX_RETRIES) {
                    Log.w(TAG, "OCR attempt ${attempt + 1} returned incomplete data, retrying...")
                    delay(RETRY_DELAY_MS)
                } else {
                    Log.w(TAG, "All OCR attempts returned incomplete data")
                    val finalResult = result
                    if (finalResult.rawText.isNotEmpty()) {
                        val extractedDate = extractDateFromText(finalResult.rawText)
                        if (extractedDate.isNotEmpty()) {
                            Log.d(TAG, "✅ Date extracted from final attempt: $extractedDate")
                            return finalResult.copy(dateTime = extractedDate)
                        }
                    }
                    return finalResult
                }

            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "OOM on attempt ${attempt + 1}: ${e.message}")
                lastError = Exception("Out of memory during OCR", e)
                if (attempt < MAX_RETRIES) delay(RETRY_DELAY_MS)
            } catch (e: Exception) {
                lastError = e
                Log.e(TAG, "OCR attempt ${attempt + 1} failed: ${e.message}")
                if (attempt < MAX_RETRIES) delay(RETRY_DELAY_MS)
            }
            attempt++
        }

        return OCRResult(
            success = false,
            rawText = "",
            transactionType = walletType
        )
    }

    private fun extractTextWithLines(visionText: com.google.mlkit.vision.text.Text): String {
        return buildString {
            val textBlocks = visionText.textBlocks
            Log.d(TAG, "Found ${textBlocks.size} text blocks")

            for (block in textBlocks) {
                val lines = block.lines
                for (line in lines) {
                    val lineText = line.text.trim()
                    if (lineText.isNotEmpty()) {
                        appendLine(lineText)
                    }
                }
                if (lines.isNotEmpty()) {
                    appendLine()
                }
            }
        }.trim()
    }

    private fun preprocessImage(bitmap: Bitmap): Bitmap {
        var processed = bitmap
        Log.d(TAG, "Original image: ${processed.width}x${processed.height}")

        processed = resizeIfNeeded(processed)
        Log.d(TAG, "After resize: ${processed.width}x${processed.height}")

        if (processed.width < MIN_PREPROCESS_DIMENSION || processed.height < MIN_PREPROCESS_DIMENSION) {
            Log.d(TAG, "Small image detected — skipping grayscale/contrast/sharpening")
            return processed
        }

        val estimatedMB = estimateBitmapMemoryMB(processed)
        Log.d(TAG, "Estimated memory for processing: ~${estimatedMB}MB")

        if (estimatedMB > MAX_MEMORY_MB) {
            Log.w(TAG, "Image too large (${estimatedMB}MB > ${MAX_MEMORY_MB}MB) — skipping heavy preprocessing")
            return processed
        }

        try {
            processed = convertToGrayscaleFast(processed)
            Log.d(TAG, "After grayscale: ${processed.width}x${processed.height}")

            processed = enhanceContrastAdaptive(processed)
            Log.d(TAG, "After contrast: ${processed.width}x${processed.height}")

            Log.d(TAG, "✅ Image preprocessed: ${processed.width}x${processed.height}")
            return processed
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM during preprocessing — returning resized image")
            return processed
        } catch (e: Exception) {
            Log.e(TAG, "Error during preprocessing: ${e.message}")
            return processed
        }
    }

    private fun estimateBitmapMemoryMB(bitmap: Bitmap): Long {
        return try {
            bitmap.allocationByteCount / (1024L * 1024L)
        } catch (e: Exception) {
            0L
        }
    }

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
        } catch (e: Exception) {
            Log.e(TAG, "Error in convertToGrayscaleFast: ${e.message}")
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

            if (range >= 180) {
                Log.d(TAG, "Contrast range=$range — already good, skipping enhancement")
                return bitmap
            }

            if (range < 10) {
                Log.d(TAG, "Contrast range=$range — too flat, skipping to avoid noise")
                return bitmap
            }

            for (i in pixels.indices) {
                val gray = pixels[i] and 0xFF
                val stretched = ((gray - min) * 255 / range).coerceIn(0, 255)
                pixels[i] = (0xFF shl 24) or (stretched shl 16) or (stretched shl 8) or stretched
            }

            val enhancedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            enhancedBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            Log.d(TAG, "✅ Applied adaptive contrast (range=$range)")
            return enhancedBitmap
        } catch (e: Exception) {
            Log.e(TAG, "Error enhancing contrast: ${e.message}")
            return bitmap
        }
    }

    private fun resizeIfNeeded(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val max = maxOf(width, height)

        if (max <= MAX_OCR_DIMENSION) {
            Log.d(TAG, "Image in acceptable range, no resize: ${width}x${height}")
            return bitmap
        }

        val scale = MAX_OCR_DIMENSION.toFloat() / max
        val newWidth = (width * scale).toInt()
        val newHeight = (height * scale).toInt()

        Log.d(TAG, "Downscaling from ${width}x${height} to ${newWidth}x${newHeight}")

        return try {
            Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM during resize — returning original")
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Error during resize: ${e.message}")
            bitmap
        }
    }

    suspend fun processImageDetailed(bitmap: Bitmap, walletType: String): OCRResult =
        suspendCancellableCoroutine { continuation ->
            try {
                val processedBitmap = preprocessImage(bitmap)
                val image = InputImage.fromBitmap(processedBitmap, 0)

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        try {
                            val extractedText = buildString {
                                for (block in visionText.textBlocks) {
                                    for (line in block.lines) {
                                        appendLine(line.text)
                                    }
                                    appendLine()
                                }
                            }
                            Log.d(TAG, "OCR Success (Detailed): Extracted ${extractedText.length} characters")

                            val result = parseExtractedText(extractedText, walletType)

                            val finalResult = if (result.dateTime.isEmpty() || result.dateTime == "Unknown") {
                                val extractedDate = extractDateFromText(extractedText)
                                if (extractedDate.isNotEmpty()) {
                                    result.copy(dateTime = extractedDate)
                                } else {
                                    result
                                }
                            } else {
                                result
                            }

                            continuation.resume(finalResult)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing OCR result: ${e.message}")
                            continuation.resumeWithException(e)
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "OCR Failed: ${e.message}")
                        continuation.resumeWithException(e)
                    }
            } catch (e: Exception) {
                Log.e(TAG, "OCR Exception: ${e.message}")
                continuation.resumeWithException(e)
            }
        }

    fun close() {
        try {
            recognizer.close()
            Log.d(TAG, "OCR recognizer closed successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing recognizer: ${e.message}")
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