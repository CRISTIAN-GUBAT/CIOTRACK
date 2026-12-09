package com.ciotrack.ocr

import java.util.regex.Pattern
import android.util.Log

object EWalletParser {

    //============================================================
    // PATTERNS - UNIVERSAL FOR ALL E-WALLETS
    //============================================================

    private val REFERENCE_PATTERN = Pattern.compile(
        "(?:ref(?:erence)?(?:\\s*no)?[:\\s#]*|txn(?:\\s*id)?[:\\s#]*|order\\s*id[:\\s#]*|#|Ref\\s*No\\.?\\s*|REF[:\\s]*|Reference\\s*ID[:\\s]*|Order\\s*SN[:\\s]*|Transaction\\s*Ref\\.\\s*No\\.?\\s*|Transaction\\s*Reference\\s*No\\.?\\s*|Reference\\s*no\\.?|Reference\\s*Number)\\s*([A-Za-z0-9\\s-]{6,})",
        Pattern.CASE_INSENSITIVE
    )

    private val AMOUNT_PATTERN = Pattern.compile(
        "(?:amount|total|Total\\s*Amount\\s*TO\\s*Pay|Cash-Out\\s*Amount|TOTAL\\s*CHARGED|Sent\\s*money\\s*[-:]\\s*[₱]?|Transfer\\s*amount|Transfer\\s*amount\\s*PHP|Total\\s*Amount\\s*PHP|PHP)\\s*[:\\s]*(?:₱|PHP)?\\s*([0-9,]+(?:\\.[0-9]{2})?)",
        Pattern.CASE_INSENSITIVE
    )

    private val NAME_PATTERN = Pattern.compile(
        "(?:customer|name|sender|recipient|payer|payee|CUSTOMER\\s*NAME|Express\\s*Send\\s*|Sent\\s*to|Destination|Transfer\\s*to)\\s*[:\\s]*([A-Za-z\\s.*]+?)(?=\\s*(?:phone|mobile|contact|amount|total|ref|date|\\$|PHONE|SERVICE|\\n|\\r|\\+63|0\\d|Sent\\s*via|\\d{4}|By\\s+going))",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_DOT_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}\\.{2,}[A-Z]\\s+[A-Z]\\.{2,}[A-Z]\\.?)",
        Pattern.CASE_INSENSITIVE
    )

    private val OCR_SPECIAL_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}[^A-Za-z0-9\\s]{1,3}[A-Z]{2,}\\s+[A-Z]\\.[A-Z]\\.?)",
        Pattern.CASE_INSENSITIVE
    )

    private val MASKED_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}\\*+[A-Z]\\s+[A-Z]\\.)",
        Pattern.CASE_INSENSITIVE
    )

    private val DOT_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}\\.+[A-Z]\\s+[A-Z]\\.+[A-Z])",
        Pattern.CASE_INSENSITIVE
    )

    private val EXPRESS_SEND_PATTERN = Pattern.compile(
        "Express\\s*Send\\s*(?:to)?\\s*[:\\s]*([A-Za-z\\s.*]+)",
        Pattern.CASE_INSENSITIVE
    )

    private val SENT_TO_PATTERN = Pattern.compile(
        "Sent\\s*to\\s*[:\\s]*([A-Za-z\\s.*]+)",
        Pattern.CASE_INSENSITIVE
    )

    private val DATE_PATTERN = Pattern.compile(
        "(?:date|timestamp|time|DATE\\s*&\\s*TIME|Date/Time|Date\\s+and\\s+Time|Completed\\s*Time|Created\\s*on|Transaction\\s*details|Transaction\\s*Date\\s*&\\s*Time)\\s*[:\\s]*([A-Za-z]{3}\\s+\\d{1,2}\\.\\s*\\d{4}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s+[AP]M(?:\\s*\\(GMT\\s*\\+8\\))?)",
        Pattern.CASE_INSENSITIVE
    )

    private val SERVICE_FEE_PATTERN = Pattern.compile(
        "(?:service\\s*fee|SERVICE\\s*FEE|Fee|fee|Transaction\\s*fee|Admin\\s*Fee|Service\\s*Fee|Transfer\\s*Fee)\\s*[:\\s]*(?:₱|PHP)?\\s*([0-9,]+(?:\\.[0-9]{2})?)",
        Pattern.CASE_INSENSITIVE
    )

    private val MERCHANT_PATTERN = Pattern.compile(
        "(?:merchant|store|business|seller|retailer|STORE\\s*NAME)\\s*[:\\s]*([A-Za-z\\s.]+?)(?=\\s*(?:date|amount|total|ref|\\$))",
        Pattern.CASE_INSENSITIVE
    )

    //============================================================
    // ADDITIONAL PATTERNS
    //============================================================

    private val BN_REFERENCE_PATTERN = Pattern.compile(
        "(?:Reference\\s*no\\.?|Ref\\s*no\\.?|Reference\\s*no\\.?)\\s*[:\\s]*(BN-[0-9]{8}-[0-9]{8})",
        Pattern.CASE_INSENSITIVE
    )

    private val IPX_REFERENCE_PATTERN = Pattern.compile(
        "(?:Ref(?:erence)?\\s*no\\.?|Ref:)\\s*[:\\s]*(IPX-[0-9]{4}[0-9]{2}[0-9]{2}[0-9]{5,})",
        Pattern.CASE_INSENSITIVE
    )

    private val IPX_REFERENCE_WITH_SLASH_PATTERN = Pattern.compile(
        "(?:Ref(?:erence)?\\s*no\\.?|Ref:)\\s*[:\\s]*(IPX-[0-9]{4}[0-9]{2}[0-9]{2}/[0-9]{4,})",
        Pattern.CASE_INSENSITIVE
    )

    private val IPX_REFERENCE_WITH_SPACE_PATTERN = Pattern.compile(
        "(?:Ref(?:erence)?\\s*no\\.?|Ref:)\\s*[:\\s]*(IPX-\\d{5})\\s+(\\d{9,})",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_EXPRESS_REF_PATTERN = Pattern.compile(
        "Ref\\s*No\\.\\s*(\\d{4}\\s+\\d{3}\\s+\\d{6})",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_EXPRESS_REF_MULTI_LINE_PATTERN = Pattern.compile(
        "Ref\\s*No\\.\\s*(\\d{4}\\s+\\d{3})\\s*[\\n\\r]+\\s*(\\d{6})",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_FLEXIBLE_REF_PATTERN = Pattern.compile(
        "Ref\\s*No\\.\\s*([\\d\\s]{10,20})",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_13_DIGIT_REF_PATTERN = Pattern.compile(
        "Ref\\s*No\\.?\\s*([\\d\\s]{13,20})",
        Pattern.CASE_INSENSITIVE
    )

    private val SENT_EXCLAMATION_AMOUNT_PATTERN = Pattern.compile(
        "Sent!\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))",
        Pattern.CASE_INSENSITIVE
    )

    private val TOTAL_AMOUNT_SENT_PATTERN = Pattern.compile(
        "Total\\s*Amount\\s*Sent\\s*[₱]?\\s*([0-9,]+\\.(?:[0-9]{2}))",
        Pattern.CASE_INSENSITIVE
    )

    private val AMOUNT_WITH_PHP_PATTERN = Pattern.compile(
        "PHP\\s*([0-9,]+\\.(?:[0-9]{2}))",
        Pattern.CASE_INSENSITIVE
    )

    private val TO_RECIPIENT_PATTERN = Pattern.compile(
        "(?:^|\\n|\\r)\\s*To\\s*[:\\s]*([A-Za-z\\s.]+)(?=\\s*(?:G-Xchange|Gcash|\\d{11}|\\d{4}|\\n|\\r))",
        Pattern.CASE_INSENSITIVE
    )

    private val FROM_SENDER_PATTERN = Pattern.compile(
        "From\\s*[:\\s]*([A-Za-z\\s.]+)(?=\\s*(?:......\\d{4}|\\d{4}|\\n|\\r))",
        Pattern.CASE_INSENSITIVE
    )

    private val SERVICE_FEE_WITH_PHP_PATTERN = Pattern.compile(
        "Service\\s*Fee\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))",
        Pattern.CASE_INSENSITIVE
    )

    private val TRANSFER_AMOUNT_PATTERN = Pattern.compile(
        "Transfer\\s*amount\\s*[:\\s]*(?:PHP)?\\s*([0-9,]+\\.(?:[0-9]{2}))",
        Pattern.CASE_INSENSITIVE
    )

    private val TRANSFER_TO_PATTERN = Pattern.compile(
        "Transfer\\s*to\\s*[:\\s]*([A-Za-z\\s.]+)(?=\\s*(?:G-Xchange|Gcash|\\d{11}|\\d{4}|\\n|\\r))",
        Pattern.CASE_INSENSITIVE
    )

    private val GXCHANGE_PHONE_PATTERN = Pattern.compile(
        "G-Xchange\\s*Inc\\.?\\s*[·•]\\s*(09\\d{9})",
        Pattern.CASE_INSENSITIVE
    )

    private val PHONE_WITH_PLUS_PATTERN = Pattern.compile(
        "\\+63\\s*(\\d{3}\\s*\\d{3}\\s*\\d{4})",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_PHONE_WITH_SPECIAL_PATTERN = Pattern.compile(
        "\\+63\\s*[\\d•·oO\\-]{3}\\s*[\\d•·oO\\-]{3}\\s*[\\d•·oO\\-]{4}",
        Pattern.CASE_INSENSITIVE
    )

    private val EXPRESS_SEND_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}[oO\\.•·\\-\\*]{1,3}[A-Z]\\s+[A-Z][A-Z][oO\\.•·\\-][A-Z]\\s+[A-Z]\\.)",
        Pattern.CASE_INSENSITIVE
    )

    private val EXPRESS_SEND_SIMPLE_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}\\s+[A-Z]{1,2}\\s+[A-Z]\\.)",
        Pattern.CASE_INSENSITIVE
    )

    private val MASKED_GCASH_NAME_PATTERN = Pattern.compile(
        "([A-Z]{2,}[•\\*]{2,}[A-Z]\\s+[A-Z]\\.)",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_EXPRESS_NAME_LINE_PATTERN = Pattern.compile(
        "^([A-Z]{2,}[oO\\.•·\\-\\*]{0,5}[A-Z]*\\s+[A-Z]{1,2}[oO\\.•·\\-]?[A-Z]?\\s+[A-Z]\\.)$",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_NAME_FALLBACK_PATTERN = Pattern.compile(
        "^([A-Z]{2,}[^A-Za-z0-9\\s]{0,5}[A-Z]*\\s+[A-Z]{1,2}[^A-Za-z0-9\\s]?[A-Z]?\\s+[A-Z]\\.)$",
        Pattern.CASE_INSENSITIVE
    )

    private val GCASH_EXPRESS_NAME_SIMPLE_PATTERN = Pattern.compile(
        "^[A-Z]{2,}[^A-Za-z0-9\\s]*[A-Z]*\\s+[A-Z]+[^A-Za-z0-9\\s]*[A-Z]*\\s*[A-Z]*\\.$",
        Pattern.CASE_INSENSITIVE
    )

    //============================================================
    // TRANSACTION TYPE KEYWORDS
    //============================================================
    private val CASH_OUT_KEYWORDS = listOf(
        "cashout","cash-out","cashout","withdrawal","withdraw",
        "send","sent","payment","pay","transfer","remittance",
        "payout","disbursement", "pa cash out", "balik mo ini"
    )

    private val CASH_IN_KEYWORDS = listOf(
        "cashin","cash-in","cashin","received","receive",
        "deposit","topup","load"
    )

    //============================================================
    // STOP LABELS FOR NAME EXTRACTION
    //============================================================
    private val NAME_STOP_LABELS = listOf(
        "Sent!", "From", "To", "Notes", "Note", "Total", "Service Fee",
        "Reference", "Invoice", "Created on", "Send Money", "Amount",
        "Payment Method", "Transfer Fee", "Transfer Amount", "Total Amount",
        "Reference Number", "Transfer Method", "Processing Time",
        "Admin Fee", "Completed Time", "Order SN", "Reference Details",
        "ShopeePay", "GCash", "instaPay", "instaFay", "BDO", "MariBank",
        "Trace ID", "Repeat", "Share", "Get help", "Instant transfer",
        "Reference No.", "Date"
    )

    //============================================================
    // ✅ HELPER: Normalize OCR letter→digit confusions
    //============================================================
    private fun normalizeOcrDigits(input: String): String {
        return input
            .replace(Regex("[OoD]"), "0")
            .replace(Regex("[Il|]"), "1")
            .replace(Regex("[Ss]"), "5")
            .replace(Regex("[Bb]"), "8")
            .replace(Regex("[Zz]"), "2")
            .replace(Regex("[Gg]"), "6")
    }

    //============================================================
    // ✅ HELPER: Fix OCR slash/pipe misreads → "1"
    //============================================================
    private fun fixSlashMisreads(input: String): String {
        return input
            .replace("/", "1")
            .replace("|", "1")
    }

    //============================================================
    // ✅ HELPER: Extract IPX reference with slash/pipe/space fix
    //============================================================
    private fun extractIpxReference(text: String): String? {
        val pattern = Regex("IPX-([A-Za-z0-9\\s/|]{10,30}?)(?=\\s{2,}|[A-Z]{2,}|\\n|$)", RegexOption.IGNORE_CASE)
        val match = pattern.find(text) ?: return null

        var raw = match.groupValues[1]
        raw = raw.replace(Regex("\\s+"), "")
        raw = fixSlashMisreads(raw)
        raw = raw.replace(Regex("[^0-9]"), "")

        if (raw.length > 14) {
            raw = raw.substring(0, 14)
        }

        if (raw.length < 10) return null

        return "IPX-$raw"
    }

    //============================================================
    // ✅ HELPER: Extract phone with slash/pipe misread fix
    //============================================================
    private fun extractPhoneWithSlashFix(text: String): String? {
        val pattern = Regex("(09[0-9\\s/|]{7,13})")
        val match = pattern.find(text) ?: return null

        var raw = match.value
        raw = fixSlashMisreads(raw)
        raw = raw.replace(Regex("[^0-9]"), "")

        if (raw.length >= 10 && raw.startsWith("09")) {
            val phone = raw.substring(0, 11)
            if (isValidPhoneNumber(phone)) {
                return phone
            }
        }
        return null
    }

    //============================================================
    // ✅ HELPER: Convert 24-hour time to 12-hour with AM/PM
    //============================================================
    private fun convertTo12HourFormat(dateTime: String): String {
        val timePattern = Regex("\\b(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\b")
        val match = timePattern.find(dateTime) ?: return dateTime

        val hour24 = match.groupValues[1].toIntOrNull() ?: return dateTime
        val minute = match.groupValues[2]
        val second = match.groupValues.getOrNull(3).orEmpty()

        val amPm = if (hour24 in 0..11) "AM" else "PM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 in 1..12 -> hour24
            else -> hour24 - 12
        }

        val newTime = if (second.isNotEmpty()) {
            "$hour12:$minute:$second $amPm"
        } else {
            "$hour12:$minute $amPm"
        }

        return dateTime.replace(match.value, newTime)
    }

    //============================================================
    // ✅ HELPER: Lines that are definitely NOT money amounts
    // (status bar, network speed, battery, promo text, dates, refs)
    //============================================================
    private fun isNoiseAmountLine(line: String): Boolean {
        val lower = line.lowercase()
        // Network / status bar indicators
        if (lower.contains("kb/s") || lower.contains("mb/s") || lower.contains("gb/s")) return true
        if (lower.contains("volte")) return true
        if (lower.contains("4g") || lower.contains("5g") || lower.contains("lte") || lower.contains("wifi")) return true
        if (lower.matches(Regex("^\\d+(\\.\\d+)?\\s*$")) && line.trim().length <= 3) {
            // tiny bare numbers like "87", "0.11" unlikely to be money
            return true
        }
        // Promo / info text
        if (lower.contains("promo")) return true
        if (lower.contains("get p") && lower.contains("off")) return true
        if (lower.contains("when you pay")) return true
        // Dates
        if (Regex("\\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        // Reference numbers
        if (lower.contains("ref")) return true
        // Phone numbers
        if (Regex("\\+?63\\s*\\d{3}").containsMatchIn(line)) return true
        if (Regex("\\b09\\d{9}\\b").containsMatchIn(line)) return true
        // Carbon footprint noise
        if (lower.contains("gco2e") || lower.contains("carbon")) return true
        return false
    }

    //============================================================
    // ✅ HELPER: GCash-specific amount extraction
    // Prefers P/₱/PHP-prefixed amounts, then money-looking amounts.
    // Picks the LAST valid candidate (totals appear near bottom).
    //============================================================
    private fun extractGCashAmount(lines: List<String>, cleanText: String): Double {
        // 1) Strongest: P/₱/PHP prefixed money amounts
        val prefixedPattern = Regex("[P₱]\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{2}))|PHP\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{2}))", RegexOption.IGNORE_CASE)
        val prefixedCandidates = mutableListOf<Double>()
        for (line in lines) {
            if (isNoiseAmountLine(line)) continue
            for (m in prefixedPattern.findAll(line)) {
                val valStr = m.groupValues[1].ifEmpty { m.groupValues[2] }
                if (valStr.isNotEmpty()) {
                    val v = parseAmount(valStr)
                    if (v > 0) prefixedCandidates.add(v)
                }
            }
        }
        if (prefixedCandidates.isNotEmpty()) {
            // Usually the total appears once or twice near the bottom
            Log.d("EWalletParser", "✅ GCash amount from prefixed candidates: $prefixedCandidates")
            return prefixedCandidates.last()
        }

        // 2) Fallback: bare money-formatted amounts (with thousands separator OR 4+ integer digits)
        val bareMoneyPattern = Regex("^\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{2}))\\s*$")
        val bareCandidates = mutableListOf<Double>()
        for (line in lines) {
            if (isNoiseAmountLine(line)) continue
            val m = bareMoneyPattern.find(line.trim())
            if (m != null) {
                val v = parseAmount(m.groupValues[1])
                if (v > 0) bareCandidates.add(v)
            }
        }
        if (bareCandidates.isNotEmpty()) {
            Log.d("EWalletParser", "✅ GCash amount from bare money candidates: $bareCandidates")
            return bareCandidates.last()
        }

        // 3) Last resort: labelled Total/Amount patterns
        val labelled = Regex(
            "(?:Total\\s*Amount\\s*Sent|Total\\s*Amount|Amount)\\s*[:\\s]*(?:PHP|₱|P)?\\s*([0-9,]+\\.[0-9]{2})",
            RegexOption.IGNORE_CASE
        )
        val labelledMatch = labelled.find(cleanText)
        if (labelledMatch != null) {
            return parseAmount(labelledMatch.groupValues[1])
        }

        return 0.0
    }

    //============================================================
    // MAIN PARSING FUNCTION
    //============================================================
    fun parseReceipt(text: String, walletType: String): OCRResult {
        val cleanText = text.replace("**", "").trim()
        val lines = cleanText.split("\n", "\r\n").map { it.trim() }

        var referenceNumber = ""
        var amount = 0.0
        var customerPhone = ""
        var customerName = ""
        var dateTime = ""
        var serviceFee = 0.0
        var merchantName = ""
        var transactionType = "cash-in"

        val isGCashWallet = walletType.equals("GCASH", ignoreCase = true)

        Log.d("EWalletParser", "=== RAW TEXT ===")
        Log.d("EWalletParser", cleanText)
        Log.d("EWalletParser", "=== END RAW TEXT ===")
        Log.d("EWalletParser", "=== LINES ===")
        lines.forEachIndexed { index, line ->
            Log.d("EWalletParser", "Line $index: '$line'")
        }
        Log.d("EWalletParser", "=== END LINES ===")
        Log.d("EWalletParser", "Wallet type: $walletType, isGCash: $isGCashWallet")

        //============================================================
        // ✅ EXTRACT IPX REFERENCE (BOUNDED)
        //============================================================
        if (referenceNumber.isEmpty()) {
            val ipx = extractIpxReference(cleanText)
            if (ipx != null) {
                referenceNumber = ipx
                Log.d("EWalletParser", "✅ Found IPX reference at top: $referenceNumber")
            }
        }

        //============================================================
        // 🚀 SPECIAL HANDLING FOR GRABPAY RECEIPTS (FIXED MULTI-LINE)
        //============================================================
        val isGrabPay = cleanText.contains("GrabPay Wallet", ignoreCase = true) &&
                cleanText.contains("Transaction ID", ignoreCase = true)

        if (isGrabPay) {
            Log.d("EWalletParser", "🚀 Detected GrabPay Receipt")

            // 1. AMOUNT
            if (amount == 0.0) {
                val amountPattern = Regex("[P₱]\\s*([0-9,]+\\.[0-9]{2})")
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found GrabPay amount: $amount")
                }
            }

            // 2. REFERENCE ID (Scan all lines for hex string starting with 0 or O)
            if (referenceNumber.isEmpty()) {
                val hexPattern = Regex("^[0Oa-fA-F0-9]{20,40}$")
                for (line in lines) {
                    if (hexPattern.matches(line.trim())) {
                        var rawRef = line.trim()
                        if (rawRef.startsWith("O")) {
                            rawRef = "0" + rawRef.substring(1)
                        }
                        referenceNumber = rawRef
                        Log.d("EWalletParser", "✅ Found GrabPay Reference: $referenceNumber")
                        break
                    }
                }
            }

            // 3. CUSTOMER NAME (Strict match: ONLY two words, letters only, ignore labels)
            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                val namePattern = Regex("^[A-Za-z]+(?:\\s+[A-Za-z]+)+$")
                val ignoreList = listOf(
                    "recipient name", "recipient phone", "date and time",
                    "transaction id", "report an issue", "grabpay wallet",
                    "transaction details", "transfer from", "you've transferred",
                    "transfer"
                )

                for (line in lines) {
                    val trimmed = line.trim()
                    val lowerTrimmed = trimmed.lowercase()

                    if (ignoreList.any { lowerTrimmed == it || lowerTrimmed.startsWith("$it ") }) {
                        continue
                    }

                    if (namePattern.matches(trimmed)) {
                        customerName = trimmed
                        Log.d("EWalletParser", "✅ Found GrabPay Customer Name: $customerName")
                        break
                    }
                }
            }

            // 4. CUSTOMER PHONE (Scan for +63...)
            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("^(\\+63\\d{10})$")
                for (line in lines) {
                    val trimmed = line.trim()
                    if (phonePattern.matches(trimmed)) {
                        customerPhone = cleanPhoneNumber(trimmed)
                        Log.d("EWalletParser", "✅ Found GrabPay Phone: $customerPhone")
                        break
                    }
                }
            }

            // 5. DATE/TIME (Scan for "13 Nov 2026, 12:23 AM")
            if (dateTime.isEmpty()) {
                val datePattern = Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found GrabPay Date: $dateTime")
                }
            }

            // 6. MERCHANT (Sender)
            if (merchantName.isEmpty()) {
                merchantName = "GrabPay Wallet"
            }

            transactionType = "cash-in"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== GRABPAY PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // 🚀 SPECIAL HANDLING FOR SHOPEEPAY TO SHOPEEPAY RECEIPTS
        //============================================================
        val isShopeePayToShopeePay = cleanText.contains("Send Money From", ignoreCase = true) &&
                cleanText.contains("Send Money To", ignoreCase = true) &&
                cleanText.contains("ShopeePay Balance", ignoreCase = true)

        if (isShopeePayToShopeePay) {
            Log.d("EWalletParser", "🚀 Detected ShopeePay to ShopeePay Receipt")

            if (amount == 0.0) {
                val amountPattern = Regex("[P₱]\\s*([0-9,]+\\.[0-9]{2})")
                val allAmounts = amountPattern.findAll(cleanText)
                    .map { parseAmount(it.groupValues[1]) }
                    .filter { it > 0 }
                    .toList()

                if (allAmounts.isNotEmpty()) {
                    amount = allAmounts.first()
                    Log.d("EWalletParser", "✅ Found amount (decimal required): $amount")
                }
            }

            if (referenceNumber.isEmpty()) {
                val refIdPattern = Regex("Reference\\s*ID\\s*[:\\s]*(\\d{13,25})", RegexOption.IGNORE_CASE)
                val refMatch = refIdPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found Reference ID: $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val fallbackRefPattern = Regex("(600\\d{16})")
                val fallbackMatch = fallbackRefPattern.find(cleanText)
                if (fallbackMatch != null) {
                    referenceNumber = fallbackMatch.groupValues[1]
                    Log.d("EWalletParser", "✅ Found Reference ID (fallback): $referenceNumber")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("Send Money To", ignoreCase = true)) {
                        val sameLineName = line.replace(Regex("Send\\s*Money\\s*To", RegexOption.IGNORE_CASE), "").trim()
                        if (sameLineName.isNotEmpty() && !sameLineName.startsWith("*")) {
                            val cleanedName = sameLineName.split(" ").firstOrNull() ?: ""
                            if (cleanedName.length > 2) {
                                customerName = cleanedName
                                Log.d("EWalletParser", "✅ Found Customer (same line): $customerName")
                                break
                            }
                        }

                        if (i + 1 < lines.size) {
                            val nextLine = lines[i + 1].trim()
                            if (nextLine.isNotEmpty() && !nextLine.contains("Transaction") && !nextLine.contains("Purpose")) {
                                val cleanedName = nextLine.split(" ").firstOrNull() ?: ""
                                if (cleanedName.length > 2 && !cleanedName.contains("*")) {
                                    customerName = cleanedName
                                    Log.d("EWalletParser", "✅ Found Customer (next line): $customerName")
                                    break
                                }
                            }
                        }
                    }
                }
            }

            if (merchantName.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("Send Money From", ignoreCase = true)) {
                        val sameLineSource = line.replace(Regex("Send\\s*Money\\s*From", RegexOption.IGNORE_CASE), "").trim()
                        if (sameLineSource.isNotEmpty()) {
                            val cleanedSource = sameLineSource.split(" ").firstOrNull() ?: ""
                            if (cleanedSource.length > 2) {
                                merchantName = cleanedSource
                                Log.d("EWalletParser", "✅ Found Sender (same line): $merchantName")
                                break
                            }
                        }
                        if (i + 1 < lines.size) {
                            val nextLine = lines[i + 1].trim()
                            if (nextLine.isNotEmpty() && !nextLine.contains("Send Money To")) {
                                val cleanedSource = nextLine.split(" ").firstOrNull() ?: ""
                                if (cleanedSource.length > 2 && !cleanedSource.contains("*")) {
                                    merchantName = cleanedSource
                                    Log.d("EWalletParser", "✅ Found Sender (next line): $merchantName")
                                    break
                                }
                            }
                        }
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4},\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    var extractedDateTime = dateMatch.groupValues[1].trim()
                    extractedDateTime = convertTo12HourFormat(extractedDateTime)
                    dateTime = extractedDateTime
                    Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                }
            }

            if (customerName.isEmpty()) customerName = "UnknownCustomer"
            transactionType = "cash-in"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== SHOPEEPAY TO SHOPEEPAY RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "=====================================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR MARIBANK RECEIPTS
        //============================================================
        val isMariBank = cleanText.contains("MariBank", ignoreCase = true) ||
                (cleanText.contains("Transaction Receipt", ignoreCase = true) &&
                        cleanText.contains("MariBank", ignoreCase = true))

        if (isMariBank) {
            Log.d("EWalletParser", "🚀 Detected MariBank Receipt")

            val refPattern = Regex("Reference\\s*Number\\s*(\\d+)", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                referenceNumber = refMatch.groupValues[1].trim()
                Log.d("EWalletParser", "✅ Found Reference Number: $referenceNumber")
            }

            if (referenceNumber.isEmpty()) {
                val refPattern2 = Regex("Reference\\s*Number\\s*[:\\s]*(\\d+)", RegexOption.IGNORE_CASE)
                val refMatch2 = refPattern2.find(cleanText)
                if (refMatch2 != null) {
                    referenceNumber = refMatch2.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found Reference Number (fallback 1): $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val refPattern3 = Regex("Reference\\s*Number[\\s\\S]{0,20}(\\d{6,})", RegexOption.IGNORE_CASE)
                val refMatch3 = refPattern3.find(cleanText)
                if (refMatch3 != null) {
                    referenceNumber = refMatch3.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found Reference Number (fallback 2): $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val refPattern4 = Regex("\\b(\\d{6})\\b")
                val refMatch4 = refPattern4.find(cleanText)
                if (refMatch4 != null) {
                    val potentialRef = refMatch4.groupValues[1].trim()
                    if (!cleanText.contains("$potentialRef:\\d{2}") && !cleanText.contains("$potentialRef,")) {
                        referenceNumber = potentialRef
                        Log.d("EWalletParser", "✅ Found Reference Number (fallback 3 - standalone 6-digit): $referenceNumber")
                    }
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("Transfer\\s*Amount\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount from Transfer Amount: $amount")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("Total\\s*Amount\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount from Total Amount: $amount")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount: $amount")
                }
            }

            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ MariBank: Customer name set to UnknownCustomer (requires manual input)")

            merchantName = "MariBank"
            Log.d("EWalletParser", "✅ MariBank: Sender set to MariBank")

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}(?:\\s*[AP]M)?)",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    var extractedDateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    val hasAmPm = extractedDateTime.contains("AM", ignoreCase = true) ||
                            extractedDateTime.contains("PM", ignoreCase = true)
                    if (!hasAmPm) {
                        extractedDateTime = convertTo12HourFormat(extractedDateTime)
                    }
                    dateTime = extractedDateTime
                    Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+\\d{1,2}:\\d{2}(?:\\s*[AP]M)?)",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    var extractedDateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    val hasAmPm = extractedDateTime.contains("AM", ignoreCase = true) ||
                            extractedDateTime.contains("PM", ignoreCase = true)
                    if (!hasAmPm) {
                        extractedDateTime = convertTo12HourFormat(extractedDateTime)
                    }
                    dateTime = extractedDateTime
                    Log.d("EWalletParser", "✅ Found date/time (fallback): $dateTime")
                }
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex("Transfer\\s*Fee\\s*([A-Za-z]+)", RegexOption.IGNORE_CASE)
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null && feeMatch.groupValues[1].equals("FREE", ignoreCase = true)) {
                    serviceFee = 0.0
                    Log.d("EWalletParser", "✅ Found fee: FREE")
                }
            }

            transactionType = "cash-in"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== MARIBANK PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR BDO / INSTAPAY "Sent!" RECEIPTS
        //============================================================
        val isBDOInstaPay = cleanText.contains("Sent!", ignoreCase = true) &&
                (cleanText.contains("instaFay", ignoreCase = true) ||
                        cleanText.contains("instaPay", ignoreCase = true) ||
                        cleanText.contains("BDO", ignoreCase = true) ||
                        cleanText.contains("G-Xchange", ignoreCase = true))

        if (isBDOInstaPay) {
            Log.d("EWalletParser", "🚀 Detected BDO/InstaPay 'Sent!' Receipt")

            val bnRefPattern = Regex("(BN-\\d{8}-\\d{6,8})\\s*(\\d{0,2})?", RegexOption.IGNORE_CASE)
            val bnRefMatch = bnRefPattern.find(cleanText)
            if (bnRefMatch != null) {
                val part1 = bnRefMatch.groupValues[1].trim()
                val part2 = bnRefMatch.groupValues[2].trim()
                referenceNumber = part1 + part2
                Log.d("EWalletParser", "✅ Found BN reference (combined): $referenceNumber")
            }

            if (referenceNumber.isEmpty()) {
                val cleanedForRef = cleanText.replace(" ", "")
                val bnRefPattern2 = Regex("(BN-\\d{8}-\\d{8})", RegexOption.IGNORE_CASE)
                val bnRefMatch2 = bnRefPattern2.find(cleanedForRef)
                if (bnRefMatch2 != null) {
                    referenceNumber = bnRefMatch2.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found BN reference (fallback, no space): $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val bnRefPattern3 = Regex("(BN-[0-9]{8}-[0-9]{8})", RegexOption.IGNORE_CASE)
                val bnRefMatch3 = bnRefPattern3.find(cleanText.replace(" ", ""))
                if (bnRefMatch3 != null) {
                    referenceNumber = bnRefMatch3.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found BN reference (fallback 2): $referenceNumber")
                }
            }

            if (amount == 0.0) {
                val totalAmountPattern = Regex(
                    "Total\\s*Amount[\\s\\S]{0,30}?PHP\\s*([0-9,]+\\.(?:[0-9]{2}))",
                    RegexOption.IGNORE_CASE
                )
                val totalAmountMatch = totalAmountPattern.find(cleanText)
                if (totalAmountMatch != null) {
                    amount = parseAmount(totalAmountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount from Total Amount: $amount")
                }
            }

            if (amount == 0.0) {
                val phpAmountPattern = Regex("PHP\\s*([0-9,]+\\.[0-9]{2})", RegexOption.IGNORE_CASE)
                val allPhpAmounts = phpAmountPattern.findAll(cleanText)
                    .map { parseAmount(it.groupValues[1]) }
                    .filter { it > 0 }
                    .toList()

                if (allPhpAmounts.isNotEmpty()) {
                    amount = allPhpAmounts.maxOrNull() ?: 0.0
                    Log.d("EWalletParser", "✅ Found amount from PHP amounts (max): $amount (all: $allPhpAmounts)")
                }
            }

            if (amount == 0.0) {
                val sentAmountPattern = Regex("Sent![\\s\\S]{0,50}?PHP\\s*([0-9,]+\\.[0-9]{2})", RegexOption.IGNORE_CASE)
                val sentAmountMatch = sentAmountPattern.find(cleanText)
                if (sentAmountMatch != null) {
                    amount = parseAmount(sentAmountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount near Sent!: $amount")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("To", ignoreCase = true) ||
                        line.equals("To:", ignoreCase = true) ||
                        line.startsWith("To ", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 10, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) break

                            if (nextLine.contains("G-Xchange", ignoreCase = true) ||
                                nextLine.contains("Gcash", ignoreCase = true) ||
                                nextLine.contains("Inc", ignoreCase = true) ||
                                nextLine.contains("BDO", ignoreCase = true) ||
                                nextLine.contains("instaFay", ignoreCase = true) ||
                                nextLine.contains("instaPay", ignoreCase = true) ||
                                nextLine.contains("Notes", ignoreCase = true)) {
                                continue
                            }

                            if (nextLine.matches(Regex(".*\\d.*"))) {
                                continue
                            }

                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                nextLine.length > 2) {
                                customerName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found recipient name after 'To': $customerName")
                                break
                            }
                        }
                        if (customerName.isNotEmpty() && customerName != "UnknownCustomer") break
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("G-Xchange", ignoreCase = true)) {
                        for (j in i - 1 downTo maxOf(0, i - 3)) {
                            val prevLine = lines[j]
                            if (prevLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (prevLine.equals(label, ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) break

                            if (prevLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                prevLine.length > 2 &&
                                !prevLine.contains("G-Xchange") &&
                                !prevLine.contains("Gcash") &&
                                !prevLine.contains("Inc") &&
                                !prevLine.contains("BDO") &&
                                !prevLine.contains("instaFay") &&
                                !prevLine.contains("instaPay") &&
                                !prevLine.contains("Notes", ignoreCase = true) &&
                                !prevLine.matches(Regex(".*\\d.*"))) {
                                customerName = prevLine.trim()
                                Log.d("EWalletParser", "✅ Found recipient name before G-Xchange: $customerName")
                                break
                            }
                        }
                        break
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                val namePattern = Regex("To\\s*[:\\s]*([A-Za-z\\s.]+?)(?=\\s*(?:G-Xchange|Gcash|\\d{11}|\\d{4}|\\n))", RegexOption.IGNORE_CASE)
                val nameMatch = namePattern.find(cleanText)
                if (nameMatch != null) {
                    val rawName = nameMatch.groupValues[1].trim()
                    if (rawName.length > 2 && !rawName.contains("G-Xchange") && !rawName.contains("Gcash")) {
                        customerName = rawName
                        Log.d("EWalletParser", "✅ Found recipient name via regex: $customerName")
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(cleanText)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ Found phone number: $customerPhone")
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("Created\\s*on\\s*([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found date/time from Created on: $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                }
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex("Service\\s*Fee\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null) {
                    serviceFee = parseAmount(feeMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found service fee: $serviceFee")
                }
            }

            if (merchantName.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("From", ignoreCase = true) ||
                        line.equals("From:", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 5, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) break

                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                nextLine.length > 2 &&
                                !nextLine.contains("G-Xchange") &&
                                !nextLine.contains("Gcash") &&
                                !nextLine.contains("Inc") &&
                                !nextLine.contains("BDO") &&
                                !nextLine.contains("instaFay") &&
                                !nextLine.contains("instaPay") &&
                                !nextLine.contains("Notes", ignoreCase = true) &&
                                !nextLine.matches(Regex(".*\\d.*"))) {
                                merchantName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found sender: $merchantName")
                                break
                            }
                        }
                        break
                    }
                }
            }

            transactionType = "cash-out"

            if (customerName.isEmpty()) {
                customerName = "UnknownCustomer"
            }

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== BDO/INSTAPAY PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR BPI TRANSFER RECEIPTS
        //============================================================
        val isBPITransfer = cleanText.contains("Sent via BPI", ignoreCase = true) ||
                cleanText.contains("Transfer successful!", ignoreCase = true) ||
                cleanText.contains("Transfer to", ignoreCase = true) &&
                cleanText.contains("GCash/G-Xchange", ignoreCase = true) &&
                cleanText.contains("InstaPay", ignoreCase = true)

        if (isBPITransfer) {
            Log.d("EWalletParser", "🚀 Detected BPI Transfer Receipt")

            val refPattern = Regex("Transaction\\s*Ref\\.\\s*No\\.\\s*(\\d+)", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                referenceNumber = refMatch.groupValues[1].trim()
                Log.d("EWalletParser", "✅ Found Transaction Ref. No.: $referenceNumber")
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                val namePattern = Regex("([A-Z]{2,}[*]{2,}[A-Z]\\s+[A-Z]{1,2}[*]{1,2}[A-Z]\\s+[A-Z]\\.)", RegexOption.IGNORE_CASE)
                val nameMatch = namePattern.find(cleanText)
                if (nameMatch != null) {
                    customerName = nameMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found masked customer name: $customerName")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("Transfer to", ignoreCase = true) ||
                        line.contains("Transfer to", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 4, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue
                            if (nextLine.contains("GCash", ignoreCase = true) ||
                                nextLine.contains("G-Xchange", ignoreCase = true)) {
                                continue
                            }
                            if (nextLine.contains("QR Code", ignoreCase = true)) {
                                continue
                            }
                            if (nextLine.matches(Regex("^[A-Za-z\\s*]+\\.?$")) &&
                                nextLine.length > 3 &&
                                !nextLine.matches(Regex(".*\\d.*"))) {
                                customerName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found customer name after Transfer to: $customerName")
                                break
                            }
                        }
                        if (customerName.isNotEmpty()) break
                    }
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("Transfer\\s*amount\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found transfer amount: $amount")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount (PHP fallback): $amount")
                }
            }

            if (dateTime.isEmpty()) {
                val datePatternWithDay = Regex(
                    "([A-Za-z]+,\\s+[A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)",
                    RegexOption.IGNORE_CASE
                )
                val dateMatchWithDay = datePatternWithDay.find(cleanText)
                if (dateMatchWithDay != null) {
                    val fullDate = dateMatchWithDay.groupValues[1].trim()
                    dateTime = fullDate.replace(Regex("^[A-Za-z]+,\\s+"), "")
                    Log.d("EWalletParser", "✅ Found date/time (stripped day name): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "([A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (no day name): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "([A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{4};\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (fallback): $dateTime")
                }
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex("Fee\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null) {
                    serviceFee = parseAmount(feeMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found fee: $serviceFee")
                }
            }

            if (merchantName.isEmpty()) {
                val fromPattern = Regex("Transfer\\s*from\\s*([A-Z\\s]+)", RegexOption.IGNORE_CASE)
                val fromMatch = fromPattern.find(cleanText)
                if (fromMatch != null) {
                    merchantName = fromMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found source: $merchantName")
                }
            }

            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(cleanText)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ Found phone number: $customerPhone")
                    }
                }
            }

            transactionType = "cash-in"

            if (customerName.isEmpty()) {
                customerName = "UnknownCustomer"
            }

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== BPI TRANSFER PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Source/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR SHOPEEPAY GCASH RECEIPTS
        //============================================================
        val isShopeePayGCash = cleanText.contains("ShopeePay Balance", ignoreCase = true) &&
                cleanText.contains("GCash:", ignoreCase = true)

        if (isShopeePayGCash) {
            Log.d("EWalletParser", "🚀 Detected ShopeePay GCash Receipt")

            var foundOrderSn = false
            for (i in lines.indices) {
                val line = lines[i]
                if (line.equals("Order SN", ignoreCase = true) ||
                    line.contains("Order SN", ignoreCase = true)) {
                    Log.d("EWalletParser", "🔍 Found 'Order SN' on line $i: '$line'")

                    var referenceParts = mutableListOf<String>()
                    for (j in i + 1 until minOf(i + 6, lines.size)) {
                        val nextLine = lines[j]
                        if (nextLine.isEmpty()) continue

                        val stopLabels = listOf(
                            "Reference Details", "Completed Time", "Send Money Amount",
                            "Total Amount To Pay", "Payment Method", "Admin Fee",
                            "ShopeePay Balance", "GCash:"
                        )
                        var isStopLabel = false
                        for (label in stopLabels) {
                            if (nextLine.equals(label, ignoreCase = true) ||
                                nextLine.contains(label, ignoreCase = true)) {
                                isStopLabel = true
                                break
                            }
                        }
                        if (isStopLabel) break

                        val codePattern = Regex("[A-Z0-9]{6,}")
                        val codeMatch = codePattern.find(nextLine)
                        if (codeMatch != null) {
                            val code = codeMatch.value
                            referenceParts.add(code)
                            Log.d("EWalletParser", "🔍 Found reference part: $code")
                        }
                    }

                    if (referenceParts.isNotEmpty()) {
                        val sortedParts = referenceParts.sortedByDescending { it.length }
                        referenceNumber = sortedParts.joinToString("")
                        Log.d("EWalletParser", "✅ Combined reference (longest first): $referenceNumber")
                        foundOrderSn = true
                        break
                    }
                }
            }

            if (!foundOrderSn || referenceNumber.isEmpty()) {
                val codePattern = Regex("[A-Z0-9]{6,}")
                val codeMatches = codePattern.findAll(cleanText)
                var foundCodes = mutableListOf<String>()

                for (match in codeMatches) {
                    val code = match.value
                    foundCodes.add(code)
                    Log.d("EWalletParser", "🔍 Found code: $code")
                }

                if (foundCodes.isNotEmpty()) {
                    val sortedCodes = foundCodes.sortedByDescending { it.length }
                    referenceNumber = sortedCodes.joinToString("")
                    Log.d("EWalletParser", "✅ Combined reference from fallback (longest first): $referenceNumber")
                }
            }

            if (amount == 0.0) {
                val totalPayPattern = Regex(
                    "Total\\s*Amount\\s*To\\s*Pay[\\s\\S]{0,80}?[P₱]\\s*([0-9,]+\\.[0-9]{2})",
                    RegexOption.IGNORE_CASE
                )
                val totalPayMatch = totalPayPattern.find(cleanText)
                if (totalPayMatch != null) {
                    amount = parseAmount(totalPayMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount from Total Amount To Pay: $amount")
                }
            }

            if (amount == 0.0) {
                val sendMoneyPattern = Regex(
                    "Send\\s*Money\\s*Amount[\\s\\S]{0,80}?[P₱]\\s*([0-9,]+\\.[0-9]{2})",
                    RegexOption.IGNORE_CASE
                )
                val sendMoneyMatch = sendMoneyPattern.find(cleanText)
                if (sendMoneyMatch != null) {
                    amount = parseAmount(sendMoneyMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount from Send Money Amount: $amount")
                }
            }

            if (amount == 0.0) {
                val allAmounts = Regex("[P₱]\\s*([0-9,]+\\.[0-9]{2})")
                    .findAll(cleanText)
                    .map { parseAmount(it.groupValues[1]) }
                    .filter { it > 0 }
                    .toList()

                if (allAmounts.isNotEmpty()) {
                    val grouped = allAmounts.groupingBy { it }.eachCount()
                    amount = grouped.maxByOrNull { it.value }?.key ?: allAmounts.maxOrNull() ?: 0.0
                    Log.d("EWalletParser", "✅ Found amount from frequency analysis: $amount (all: $allAmounts)")
                }
            }

            if (serviceFee == 0.0) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("Admin Fee", ignoreCase = true) ||
                        line.contains("Fee", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 5, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            val feePattern = Regex("[₱P]?\\s*([0-9,]+\\.[0-9]{2})")
                            val feeMatch = feePattern.find(nextLine)
                            if (feeMatch != null) {
                                serviceFee = parseAmount(feeMatch.groupValues[1])
                                Log.d("EWalletParser", "✅ Found admin fee: $serviceFee")
                                break
                            }
                        }
                        if (serviceFee > 0) break
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePatterns = listOf(
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4},\\s+\\d{1,2}:\\d{2})"),
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+\\d{1,2}:\\d{2})"),
                    Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2})")
                )
                for (pattern in datePatterns) {
                    val dateMatch = pattern.find(cleanText)
                    if (dateMatch != null) {
                        var extractedDateTime = dateMatch.value.trim().replace(Regex("\\s+"), " ")

                        val hasAmPm = extractedDateTime.contains("AM", ignoreCase = true) ||
                                extractedDateTime.contains("PM", ignoreCase = true)

                        if (!hasAmPm) {
                            extractedDateTime = convertTo12HourFormat(extractedDateTime)
                        }

                        dateTime = extractedDateTime
                        Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                        break
                    }
                }
            }

            if (merchantName.isEmpty()) {
                val merchantPattern = Regex("GCash:\\s*\\*?([A-Z0-9]+)", RegexOption.IGNORE_CASE)
                val merchantMatch = merchantPattern.find(cleanText)
                if (merchantMatch != null) {
                    merchantName = "GCash: ${merchantMatch.groupValues[1]}"
                    Log.d("EWalletParser", "✅ Found merchant name: $merchantName")
                }
            }

            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ Customer name set to UnknownCustomer")

            transactionType = "cash-in"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== SHOPEEPAY GCASH PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR GCASH PHONE-TO-PHONE TRANSFER
        //============================================================
        val isGCashPhoneTransfer = cleanText.contains("Transfer from", ignoreCase = true) &&
                cleanText.contains("Reference Number", ignoreCase = true) &&
                Regex("09\\d{9}").containsMatchIn(cleanText) &&
                !cleanText.contains("Express Send", ignoreCase = true) &&
                !cleanText.contains("Sent via GCash", ignoreCase = true)

        if (isGCashPhoneTransfer) {
            Log.d("EWalletParser", "🚀 Detected GCash Phone-to-Phone Transfer Receipt")

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex(
                    "Reference\\s*Number[\\s\\S]{0,30}?(\\d{13})",
                    RegexOption.IGNORE_CASE
                )
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found reference (13 digits): $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val digitPattern = Regex("(\\d{13})")
                val digitMatch = digitPattern.find(cleanText.replace(" ", ""))
                if (digitMatch != null) {
                    referenceNumber = digitMatch.groupValues[1]
                    Log.d("EWalletParser", "✅ Found 13-digit reference (fallback 1): $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                for (line in lines) {
                    val cleaned = line.replace(" ", "").replace(",", "")
                    val digitMatch = Regex("(\\d{13})").find(cleaned)
                    if (digitMatch != null) {
                        referenceNumber = digitMatch.groupValues[1]
                        Log.d("EWalletParser", "✅ Found 13-digit reference (fallback 2): $referenceNumber")
                        break
                    }
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex(
                    "Amount[\\s\\S]{0,30}?-?\\s*([0-9,]+\\.\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount: $amount")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("-?\\s*([0-9,]+\\.[0-9]{2})")
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount (fallback): $amount")
                }
            }

            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("Transfer\\s*from\\s*(09\\d{9})", RegexOption.IGNORE_CASE)
                val phoneMatch = phonePattern.find(cleanText)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ Found phone (from): $customerPhone")
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(cleanText)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ Found phone (fallback): $customerPhone")
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePatterns = listOf(
                    Regex("Date\\s*&\\s*Time[\\s\\S]{0,20}?([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE),
                    Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                )
                for (pattern in datePatterns) {
                    val dateMatch = pattern.find(cleanText)
                    if (dateMatch != null) {
                        dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                        break
                    }
                }
            }

            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ GCash Phone Transfer: Customer name set to UnknownCustomer")

            transactionType = "cash-out"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== GCASH PHONE TRANSFER RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // SPECIAL HANDLING FOR LANDBANK INSTAPAY RECEIPTS
        //============================================================
        val isLandBankInstaPay = cleanText.contains("Transaction Reference Number", ignoreCase = true) &&
                cleanText.contains("InstaPay", ignoreCase = true) &&
                cleanText.contains("Source Account", ignoreCase = true)

        if (isLandBankInstaPay) {
            Log.d("EWalletParser", "🚀 Detected LandBank InstaPay Receipt")

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex(
                    "Transaction\\s*Reference\\s*Number[\\s\\S]{0,30}?([A-Z]{2,}[A-Z0-9]{15,})",
                    RegexOption.IGNORE_CASE
                )
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found Transaction Reference Number: $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex("\\b([A-Z]{2,}[A-Z0-9]{15,})\\b")
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found reference (fallback): $referenceNumber")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex(
                    "Amount[\\s\\S]{0,30}?PHP\\s*([0-9,]+\\.\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found amount: $amount")
                }
            }

            if (amount == 0.0) {
                val allAmounts = Regex("PHP\\s*([0-9,]+\\.\\d{2})")
                    .findAll(cleanText)
                    .map { parseAmount(it.groupValues[1]) }
                    .filter { it > 0 }
                    .toList()
                if (allAmounts.isNotEmpty()) {
                    amount = allAmounts.maxOrNull() ?: 0.0
                    Log.d("EWalletParser", "✅ Found amount (fallback, max): $amount")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "Transaction\\s*Date[\\s\\S]{0,40}?([A-Za-z]+\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    var extractedDate = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")

                    val afterMatch = cleanText.substring(dateMatch.range.last + 1)
                    val amPmMatch = Regex("\\b([AP]M)\\b", RegexOption.IGNORE_CASE).find(afterMatch.take(150))

                    if (amPmMatch != null) {
                        extractedDate = "$extractedDate ${amPmMatch.value.uppercase()}"
                        Log.d("EWalletParser", "✅ Found date/time with AM/PM (nearby search): $extractedDate")
                    } else {
                        Log.d("EWalletParser", "✅ Found date/time (no AM/PM): $extractedDate")
                    }
                    dateTime = extractedDate
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "([A-Za-z]+\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    var extractedDate = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")

                    val afterMatch = cleanText.substring(dateMatch.range.last + 1)
                    val amPmMatch = Regex("\\b([AP]M)\\b", RegexOption.IGNORE_CASE).find(afterMatch.take(150))

                    if (amPmMatch != null) {
                        extractedDate = "$extractedDate ${amPmMatch.value.uppercase()}"
                        Log.d("EWalletParser", "✅ Found date/time (fallback) with AM/PM: $extractedDate")
                    } else {
                        Log.d("EWalletParser", "✅ Found date/time (fallback, no AM/PM): $extractedDate")
                    }
                    dateTime = extractedDate
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex(
                    "([A-Za-z]+\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (no seconds): $dateTime")
                }
            }

            if (dateTime.isNotEmpty()) {
                dateTime = dateTime.replace(Regex("\\s+"), " ").trim()
                Log.d("EWalletParser", "✅ Normalized date/time: $dateTime")
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex(
                    "Service\\s*Charge[\\s\\S]{0,20}?PHP\\s*([0-9,]+\\.\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null) {
                    serviceFee = parseAmount(feeMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found service charge: $serviceFee")
                }
            }

            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ LandBank: Customer name set to UnknownCustomer")

            transactionType = "cash-in"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== LANDBANK INSTAPAY RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // ✅ SPECIAL HANDLING FOR GOTYME RECEIPTS
        //============================================================
        val isGoTyme = cleanText.contains("GoTyme Bank", ignoreCase = true) ||
                (cleanText.contains("instaPay", ignoreCase = true) &&
                        cleanText.contains("GoTyme", ignoreCase = true))

        if (isGoTyme) {
            Log.d("EWalletParser", "🚀 Detected GoTyme Receipt")

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex("Reference\\s*No\\.?\\s*[:\\s]*([A-Z0-9]{10,})", RegexOption.IGNORE_CASE)
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ GoTyme Reference No.: $referenceNumber")
                }
            }
            if (referenceNumber.isEmpty()) {
                val refPattern = Regex("\\b(ITO[0-9]{10,})\\b")
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ GoTyme Reference No. (ITO fallback): $referenceNumber")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("[P₱]\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})")
                val amountMatches = amountPattern.findAll(cleanText)
                    .map { parseAmount(it.groupValues[1]) }
                    .filter { it > 0 }
                    .toList()

                if (amountMatches.isNotEmpty()) {
                    amount = amountMatches.first()
                    Log.d("EWalletParser", "✅ GoTyme amount (first P/₱ match): $amount (all: $amountMatches)")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex(
                    "Amount\\s*[:\\s]*([0-9,]+\\.\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ GoTyme amount (labeled): $amount")
                }
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex(
                    "Fee\\s*[:\\s]*([0-9,]+\\.\\d{2})",
                    RegexOption.IGNORE_CASE
                )
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null) {
                    serviceFee = parseAmount(feeMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ GoTyme fee (labeled): $serviceFee")
                }
            }
            if (serviceFee == 0.0) {
                val zeroFeePattern = Regex("[P₱]\\s*(0\\.00)")
                val zeroFeeMatch = zeroFeePattern.find(cleanText)
                if (zeroFeeMatch != null) {
                    serviceFee = 0.0
                    Log.d("EWalletParser", "✅ GoTyme fee (P0.00 fallback): $serviceFee")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("G-Xchange", ignoreCase = true) ||
                        line.contains("(GCash)", ignoreCase = true)) {

                        for (j in i - 1 downTo maxOf(0, i - 6)) {
                            val prevLine = lines[j]
                            if (prevLine.isEmpty()) continue

                            if (prevLine.contains("*") || prevLine.contains("•") ||
                                prevLine.contains("·") || prevLine.contains("ł")) {
                                continue
                            }

                            if (prevLine.matches(Regex(".*\\d.*"))) continue

                            if (prevLine.contains("GoTyme", ignoreCase = true) ||
                                prevLine.contains("Bank", ignoreCase = true)) {
                                continue
                            }

                            if (prevLine.matches(Regex("^[A-Za-z\\s.]+$")) && prevLine.length > 3) {
                                customerName = prevLine.trim()
                                Log.d("EWalletParser", "✅ GoTyme recipient name (before GCash): $customerName")
                                break
                            }
                        }
                        if (customerName.isNotEmpty() && customerName != "UnknownCustomer") break
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("To", ignoreCase = true) ||
                        line.equals("To:", ignoreCase = true) ||
                        line.startsWith("To ", ignoreCase = true)) {

                        for (j in i + 1 until minOf(i + 30, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) continue

                            if (nextLine.contains("G-Xchange", ignoreCase = true) ||
                                nextLine.contains("GCash", ignoreCase = true) ||
                                nextLine.contains("GoTyme", ignoreCase = true) ||
                                nextLine.contains("Bank", ignoreCase = true) ||
                                nextLine.contains("Inc", ignoreCase = true)) {
                                continue
                            }

                            if (nextLine.contains("*") || nextLine.contains("•") ||
                                nextLine.contains("·") || nextLine.contains("ł")) {
                                continue
                            }

                            if (nextLine.matches(Regex(".*\\d.*"))) continue

                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) && nextLine.length > 3) {
                                customerName = nextLine.trim()
                                Log.d("EWalletParser", "✅ GoTyme recipient name (after To): $customerName")
                                break
                            }
                        }
                        if (customerName.isNotEmpty() && customerName != "UnknownCustomer") break
                    }
                }
            }

            if (merchantName.isEmpty()) {
                for (line in lines) {
                    if (line.isEmpty()) continue
                    if (line.contains("*") && line.length > 5 &&
                        line.matches(Regex("^[A-Za-z\\s.*|ł•·]+$")) &&
                        !line.contains("GoTyme", ignoreCase = true) &&
                        !line.contains("GCash", ignoreCase = true) &&
                        !line.contains("Bank", ignoreCase = true)) {
                        merchantName = line.trim()
                        Log.d("EWalletParser", "✅ GoTyme sender (masked): $merchantName")
                        break
                    }
                }
            }

            if (merchantName.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("G-Xchange", ignoreCase = true)) {
                        for (j in i - 1 downTo maxOf(0, i - 4)) {
                            val prevLine = lines[j]
                            if (prevLine.isEmpty()) continue
                            if (prevLine.contains("*") && prevLine.length > 3 &&
                                !prevLine.contains("GoTyme", ignoreCase = true)) {
                                merchantName = prevLine.trim()
                                Log.d("EWalletParser", "✅ GoTyme sender (masked, before GCash): $merchantName")
                                break
                            }
                        }
                        if (merchantName.isNotEmpty()) break
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val textWithoutRef = cleanText.replace(referenceNumber, "")
                    .replace(Regex("ITO\\d+"), "")
                    .replace(Regex("\\b\\d{13,}\\b"), "")

                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(textWithoutRef)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ GoTyme phone: $customerPhone")
                    }
                }
            }

            for (i in lines.indices) {
                val line = lines[i]
                if (line.equals("Note", ignoreCase = true) ||
                    line.startsWith("Note ", ignoreCase = true) ||
                    line.startsWith("Note:", ignoreCase = true)) {
                    val sameLineMatch = Regex("Note\\s*[:\\s]*(.+)$", RegexOption.IGNORE_CASE).find(line)
                    if (sameLineMatch != null) {
                        val note = sameLineMatch.groupValues[1].trim()
                        if (note.isNotEmpty() && note.length < 100 && note != "Note") {
                            Log.d("EWalletParser", "📝 GoTyme Note (same line): '$note'")
                            break
                        }
                    }
                    for (j in i + 1 until minOf(i + 4, lines.size)) {
                        val nextLine = lines[j]
                        if (nextLine.isEmpty()) continue
                        val isLabel = NAME_STOP_LABELS.any { label ->
                            nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)
                        }
                        if (isLabel) break
                        if (nextLine.length < 50 && !nextLine.contains("*") &&
                            !nextLine.matches(Regex(".*\\d{6,}.*"))) {
                            Log.d("EWalletParser", "📝 GoTyme Note (next line): '$nextLine'")
                            break
                        }
                        break
                    }
                    break
                }
            }

            if (dateTime.isEmpty()) {
                val datePatterns = listOf(
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+at\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+at\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE),
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4},\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE),
                    Regex("(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4}\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE),
                    Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)", RegexOption.IGNORE_CASE)
                )
                for (pattern in datePatterns) {
                    val dateMatch = pattern.find(cleanText)
                    if (dateMatch != null) {
                        var extracted = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")

                        val hasAmPm = extracted.contains("AM", ignoreCase = true) ||
                                extracted.contains("PM", ignoreCase = true)
                        if (!hasAmPm) {
                            extracted = convertTo12HourFormat(extracted)
                        }
                        dateTime = extracted
                        Log.d("EWalletParser", "✅ GoTyme date/time: $dateTime")
                        break
                    }
                }
            }

            transactionType = "cash-in"

            if (customerName.isEmpty()) customerName = "UnknownCustomer"

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== GOTYME PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // UNIVERSAL EXTRACTION - REFERENCE NUMBER
        //============================================================

        if (referenceNumber.isEmpty()) {
            val refPattern = Regex("Reference\\s*no\\.?\\s*[:\\s]*(BN-[0-9]{8}-[0-9]{8})", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                referenceNumber = refMatch.groupValues[1].trim()
                Log.d("EWalletParser", "✅ Found BN reference: $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val ipx = extractIpxReference(cleanText)
            if (ipx != null) {
                referenceNumber = ipx
                Log.d("EWalletParser", "✅ Found IPX reference (fallback): $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val refPattern = Regex("Transaction\\s*Ref\\.\\s*No\\.\\s*(\\d+)", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                referenceNumber = refMatch.groupValues[1].trim()
                Log.d("EWalletParser", "✅ Found Transaction Ref. No.: $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val refPattern = Regex("Ref\\s*No\\.\\s*(\\d{4}\\s+\\d{3})\\s*[\\n\\r]+\\s*(\\d{6})", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                val part1 = refMatch.groupValues[1].replace(" ", "")
                val part2 = refMatch.groupValues[2]
                referenceNumber = part1 + part2
                Log.d("EWalletParser", "✅ Found GCash Express reference (multi-line): $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val refPattern = Regex("Ref\\s*No\\.\\s*(\\d{4}\\s+\\d{3}\\s+\\d{6})", RegexOption.IGNORE_CASE)
            val refMatch = refPattern.find(cleanText)
            if (refMatch != null) {
                referenceNumber = refMatch.groupValues[1].replace(" ", "")
                Log.d("EWalletParser", "✅ Found GCash Express reference (single line): $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val spacedPattern = Regex("\\b\\d{4}\\s+\\d{3}\\s+\\d{6}\\b")
            val match = spacedPattern.find(cleanText)
            if (match != null) {
                referenceNumber = match.value.replace(" ", "")
                Log.d("EWalletParser", "✅ Found 13-digit reference from spaced pattern: $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val digitPattern = Regex("(\\d{13})")
            val match = digitPattern.find(cleanText.replace(" ", ""))
            if (match != null) {
                val confirmationPattern = Regex("Confirmation\\s*No\\.?\\s*[:\\s]*${match.value}", RegexOption.IGNORE_CASE)
                if (!confirmationPattern.containsMatchIn(cleanText)) {
                    val contextPattern = Regex("Confirmation[\\s\\S]{0,50}${match.value}", RegexOption.IGNORE_CASE)
                    if (!contextPattern.containsMatchIn(cleanText)) {
                        referenceNumber = match.value
                        Log.d("EWalletParser", "✅ Found 13-digit reference: $referenceNumber")
                    }
                }
            }
        }

        //============================================================
        // DETECT IF THIS IS A "Sent!" INSTAPAY RECEIPT
        //============================================================
        val isSentInstaPay = cleanText.contains("Sent!", ignoreCase = true) &&
                (cleanText.contains("instaPay", ignoreCase = true) ||
                        cleanText.contains("instaFay", ignoreCase = true) ||
                        cleanText.contains("insta", ignoreCase = true) ||
                        cleanText.contains("Send Money", ignoreCase = true) ||
                        cleanText.contains("Send Money via", ignoreCase = true))

        if (isSentInstaPay && !isBDOInstaPay) {
            Log.d("EWalletParser", "🚀 Detected 'Sent!' InstaPay Receipt")

            if (amount == 0.0) {
                val amountPatterns = listOf(
                    Regex("PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE),
                    Regex("Total\\s*Amount\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                )
                for (pattern in amountPatterns) {
                    val amountMatch = pattern.find(cleanText)
                    if (amountMatch != null) {
                        amount = parseAmount(amountMatch.groupValues[1])
                        Log.d("EWalletParser", "✅ Found InstaPay amount: $amount")
                        break
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("To", ignoreCase = true) ||
                        line.equals("To:", ignoreCase = true) ||
                        line.startsWith("To ", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 15, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) break

                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                nextLine.length > 2 &&
                                !nextLine.contains("G-Xchange") &&
                                !nextLine.contains("Gcash") &&
                                !nextLine.contains("Inc") &&
                                !nextLine.contains("BDO") &&
                                !nextLine.contains("instaFay") &&
                                !nextLine.contains("instaPay") &&
                                !nextLine.contains("Notes", ignoreCase = true) &&
                                !nextLine.matches(Regex(".*\\d.*"))) {
                                customerName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found recipient name: $customerName")
                                break
                            }
                        }
                        if (customerName.isNotEmpty() && customerName != "UnknownCustomer") break
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(cleanText)
                if (phoneMatch != null) {
                    val phone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(phone)) {
                        customerPhone = phone
                        Log.d("EWalletParser", "✅ Found valid phone number: $customerPhone")
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time with AM/PM: $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (24-hour format): $dateTime")
                }
            }

            if (merchantName.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("From", ignoreCase = true) ||
                        line.equals("From:", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 15, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            var isStop = false
                            for (label in NAME_STOP_LABELS) {
                                if (nextLine.equals(label, ignoreCase = true) ||
                                    nextLine.startsWith("$label ", ignoreCase = true)) {
                                    isStop = true
                                    break
                                }
                            }
                            if (isStop) break

                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                nextLine.length > 2 &&
                                !nextLine.contains("G-Xchange") &&
                                !nextLine.contains("Gcash") &&
                                !nextLine.contains("Inc") &&
                                !nextLine.contains("BDO") &&
                                !nextLine.contains("instaFay") &&
                                !nextLine.contains("instaPay") &&
                                !nextLine.contains("Notes", ignoreCase = true) &&
                                !nextLine.matches(Regex(".*\\d.*"))) {
                                merchantName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found sender: $merchantName")
                                break
                            }
                        }
                        if (merchantName.isNotEmpty()) break
                    }
                }
            }

            if (serviceFee == 0.0) {
                val feePattern = Regex("Service\\s*Fee\\s*PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val feeMatch = feePattern.find(cleanText)
                if (feeMatch != null) {
                    serviceFee = parseAmount(feeMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found service fee: $serviceFee")
                }
            }

            transactionType = "cash-out"

            if (customerName.isEmpty()) {
                customerName = "UnknownCustomer"
            }

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== INSTAPAY 'Sent!' PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Sender/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // DETECT IF THIS IS A BANK TRANSFER (SECURITY BANK, etc.)
        //============================================================
        val isBankTransfer = cleanText.contains("SECURITY BANK", ignoreCase = true) ||
                cleanText.contains("Transfer request sent", ignoreCase = true) ||
                cleanText.contains("Transfer from", ignoreCase = true) ||
                cleanText.contains("Transfer to", ignoreCase = true) ||
                cleanText.contains("EASY ACCOUNT", ignoreCase = true) ||
                cleanText.contains("G-Xchange", ignoreCase = true) ||
                cleanText.contains("Successful InstaPay fund transfer", ignoreCase = true)

        if (isBankTransfer && !isBDOInstaPay) {
            Log.d("EWalletParser", "🚀 Detected Bank Transfer - Processing with Bank Parser")

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex("Transaction\\s*Ref\\.\\s*No\\.\\s*(\\d+)", RegexOption.IGNORE_CASE)
                val refMatch = refPattern.find(cleanText)
                if (refMatch != null) {
                    referenceNumber = refMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found Transaction Ref. No.: $referenceNumber")
                }
            }

            if (referenceNumber.isEmpty()) {
                val ipx = extractIpxReference(cleanText)
                if (ipx != null) {
                    referenceNumber = ipx
                    Log.d("EWalletParser", "✅ Found bank reference (bounded): $referenceNumber")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2}\\.\\s*\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (with dot and seconds): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2}\\.\\s*\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (with dot): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2}\\.\\s*\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M\\s*\\(GMT\\s*\\+8\\))", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (with dot, seconds and GMT): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2}\\.\\s*\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M\\s*\\(GMT\\s*\\+8\\))", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (with dot and GMT): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (with comma and seconds): $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s*[-•]\\s*\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time: $dateTime")
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M)", RegexOption.IGNORE_CASE)
                val dateMatch = datePattern.find(cleanText)
                if (dateMatch != null) {
                    dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "✅ Found date/time (no separator): $dateTime")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                val namePattern = Regex("([A-Z]{2,}[*]{2,}[A-Z]\\s+[A-Z]{1,2}[*]{1,2}[A-Z]\\s+[A-Z]\\.)", RegexOption.IGNORE_CASE)
                val nameMatch = namePattern.find(cleanText)
                if (nameMatch != null) {
                    customerName = nameMatch.groupValues[1].trim()
                    Log.d("EWalletParser", "✅ Found masked customer name: $customerName")
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("Transfer to", ignoreCase = true) ||
                        line.contains("Transfer to", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 6, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue
                            if (nextLine.contains("GCash", ignoreCase = true) ||
                                nextLine.contains("G-Xchange", ignoreCase = true)) {
                                continue
                            }
                            if (nextLine.contains("QR Code", ignoreCase = true)) {
                                continue
                            }
                            if (nextLine.contains("Security Bank", ignoreCase = true)) {
                                continue
                            }
                            if (nextLine.matches(Regex("^[A-Za-z\\s.]+$")) &&
                                nextLine.length > 3 &&
                                !nextLine.contains("GCash") &&
                                !nextLine.contains("G-Xchange") &&
                                !nextLine.contains("Inc") &&
                                !nextLine.contains("Security") &&
                                !nextLine.contains("Bank") &&
                                !nextLine.contains("EASY") &&
                                !nextLine.contains("ACCOUNT") &&
                                !nextLine.contains("Transfer") &&
                                !nextLine.matches(Regex(".*\\d.*"))) {
                                customerName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found recipient: '$customerName'")
                                break
                            }
                        }
                        if (customerName.isNotEmpty()) break
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("G-Xchange", ignoreCase = true)) {
                        val phoneOnSameLine = extractPhoneWithSlashFix(line)
                        if (phoneOnSameLine != null) {
                            customerPhone = phoneOnSameLine
                            Log.d("EWalletParser", "✅ Found valid phone (same line): '$customerPhone'")
                            break
                        }
                        if (i + 1 < lines.size) {
                            val nextLine = lines[i + 1]
                            val phoneOnNextLine = extractPhoneWithSlashFix(nextLine)
                            if (phoneOnNextLine != null) {
                                customerPhone = phoneOnNextLine
                                Log.d("EWalletParser", "✅ Found valid phone (next line): '$customerPhone'")
                                break
                            }
                        }
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val phoneWithSlashPattern = Regex("0?9[0-9\\s/|]{8,14}")
                val phoneMatch = phoneWithSlashPattern.find(cleanText)
                if (phoneMatch != null) {
                    var rawPhone = phoneMatch.value
                    rawPhone = fixSlashMisreads(rawPhone)
                    rawPhone = rawPhone.replace(Regex("[^0-9]"), "")
                    if (rawPhone.length >= 10) {
                        val phone = cleanPhoneNumber(rawPhone)
                        if (isValidPhoneNumber(phone)) {
                            customerPhone = phone
                            Log.d("EWalletParser", "✅ Found valid phone (fallback): '$customerPhone'")
                        }
                    }
                }
            }

            if (merchantName.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("Transfer from", ignoreCase = true) ||
                        line.startsWith("Transfer from", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 6, lines.size)) {
                            val nextLine = lines[j]
                            if (nextLine.isEmpty()) continue

                            val isLabel = NAME_STOP_LABELS.any { label ->
                                nextLine.equals(label, ignoreCase = true) ||
                                        nextLine.startsWith("$label ", ignoreCase = true)
                            }
                            if (isLabel) continue

                            if (nextLine.startsWith("Ref", ignoreCase = true) ||
                                nextLine.contains("IPX-", ignoreCase = true)) {
                                continue
                            }

                            if (nextLine.matches(Regex("^[0-9\\s.·•]+$"))) continue

                            if (nextLine.length > 2) {
                                merchantName = nextLine.trim()
                                Log.d("EWalletParser", "✅ Found source: $merchantName")
                                break
                            }
                        }
                        if (merchantName.isNotEmpty()) break
                    }
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("Transfer\\s*amount\\s*[:\\s]*(?:PHP)?\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found bank amount: $amount")
                }
            }

            if (amount == 0.0) {
                val amountPattern = Regex("PHP\\s*([0-9,]+\\.(?:[0-9]{2}))", RegexOption.IGNORE_CASE)
                val amountMatch = amountPattern.find(cleanText)
                if (amountMatch != null) {
                    amount = parseAmount(amountMatch.groupValues[1])
                    Log.d("EWalletParser", "✅ Found bank amount: $amount")
                }
            }

            transactionType = "cash-in"

            if (customerName.isEmpty()) {
                customerName = "UnknownCustomer"
            }

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== BANK TRANSFER PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Source/Merchant: $merchantName")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")
            Log.d("EWalletParser", "===========================")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // DETECT TRANSACTION TYPE FROM TEXT
        //============================================================
        val textLower = cleanText.lowercase()
        val isCashOut = CASH_OUT_KEYWORDS.any { keyword ->
            textLower.contains(keyword.lowercase())
        }
        val isCashIn = CASH_IN_KEYWORDS.any { keyword ->
            textLower.contains(keyword.lowercase())
        }

        transactionType = when {
            isCashOut && !isCashIn -> "cash-out"
            isCashIn && !isCashOut -> "cash-in"
            else -> "cash-in"
        }

        if (cleanText.contains("CASH-OUT", ignoreCase = true) ||
            cleanText.contains("Cash-Out", ignoreCase = true)) {
            transactionType = "cash-out"
        } else if (cleanText.contains("CASH-IN", ignoreCase = true) ||
            cleanText.contains("Cash-In", ignoreCase = true)) {
            transactionType = "cash-in"
        }

        Log.d("EWalletParser", "Detected transaction type: $transactionType")

        //============================================================
        // SPECIAL HANDLING FOR GCASH RECEIPTS
        // ============================================================
        if (walletType.equals("GCASH", ignoreCase = true)) {

            val fullText = lines.joinToString(" ")

            // ✅ FIXED: Use dedicated GCash amount extractor that avoids
            // network/status noise like "0.11 KB/S" and picks the real
            // money amount (prefers P/₱/PHP-prefixed, then money-formatted).
            if (amount == 0.0) {
                amount = extractGCashAmount(lines, cleanText)
                Log.d("EWalletParser", "✅ GCash amount extracted: $amount")
            }

            if (referenceNumber.isEmpty()) {
                val refPattern = Regex("Ref\\s*No\\.?\\s*([\\d\\s]{13,20})", RegexOption.IGNORE_CASE)
                val refMatch = refPattern.find(fullText)
                if (refMatch != null) {
                    val raw = refMatch.groupValues[1].trim().replace(" ", "")
                    if (raw.length >= 13) {
                        referenceNumber = raw.substring(0, 13)
                        Log.d("EWalletParser", "✅ Found GCash reference (13 digits): $referenceNumber")
                    }
                }
            }

            if (referenceNumber.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.contains("Ref No.", ignoreCase = true) || line.contains("Ref No", ignoreCase = true)) {
                        var refText = line
                        for (j in 1..2) {
                            if (i + j < lines.size) {
                                refText += " " + lines[i + j]
                            }
                        }
                        val refPattern = Regex("Ref\\s*No\\.?\\s*([\\d\\s]{13,20})", RegexOption.IGNORE_CASE)
                        val refMatch = refPattern.find(refText)
                        if (refMatch != null) {
                            val raw = refMatch.groupValues[1].trim().replace(" ", "")
                            if (raw.length >= 13) {
                                referenceNumber = raw.substring(0, 13)
                                Log.d("EWalletParser", "✅ Found GCash reference from line (13 digits): $referenceNumber")
                                break
                            }
                        }
                    }
                }
            }

            if (referenceNumber.isEmpty()) {
                val digitPattern = Regex("(\\d{13})")
                val match = digitPattern.find(fullText.replace(" ", ""))
                if (match != null) {
                    val skipPatterns = listOf(
                        Regex("Invoice\\s*no\\.?\\s*[:\\s]*${match.value}", RegexOption.IGNORE_CASE),
                        Regex("Confirmation\\s*No\\.?\\s*[:\\s]*${match.value}", RegexOption.IGNORE_CASE)
                    )
                    var shouldSkip = false
                    for (skipPattern in skipPatterns) {
                        if (skipPattern.containsMatchIn(cleanText)) {
                            shouldSkip = true
                            break
                        }
                    }
                    if (!shouldSkip) {
                        referenceNumber = match.value
                        Log.d("EWalletParser", "✅ Found 13-digit reference: $referenceNumber")
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val plus63Pattern = Regex("\\+63[\\s\\dOoIl•·\\-]{9,16}")
                val plus63Match = plus63Pattern.find(cleanText)
                if (plus63Match != null) {
                    val raw = plus63Match.value

                    var digits = raw.replace("+63", "")
                    digits = normalizeOcrDigits(digits)
                    digits = digits.replace(Regex("[^0-9]"), "")

                    Log.d("EWalletParser", "🔍 +63 raw: '$raw' → normalized digits: '$digits' (len=${digits.length})")

                    when {
                        digits.length == 10 && digits.startsWith("9") -> {
                            customerPhone = "0$digits"
                            Log.d("EWalletParser", "✅ Found GCash phone (10-digit, prepended 0): $customerPhone")
                        }
                        digits.length == 11 && digits.startsWith("09") -> {
                            customerPhone = digits
                            Log.d("EWalletParser", "✅ Found GCash phone (11-digit valid): $customerPhone")
                        }
                        digits.length == 11 && digits.startsWith("9") -> {
                            var found = false
                            for (i in digits.indices) {
                                val candidate = digits.removeRange(i, i + 1)
                                if (candidate.length == 10 && candidate.startsWith("9")) {
                                    customerPhone = "0$candidate"
                                    Log.d("EWalletParser", "✅ Found GCash phone (removed extra digit at index $i): $customerPhone")
                                    found = true
                                    break
                                }
                            }
                            if (!found) {
                                Log.d("EWalletParser", "❌ 11-digit starting with 9 but no valid 10-digit candidate")
                            }
                        }
                        digits.length == 12 && digits.startsWith("09") -> {
                            customerPhone = digits.substring(0, 11)
                            Log.d("EWalletParser", "✅ Found GCash phone (trimmed to 11): $customerPhone")
                        }
                        digits.length == 9 && digits.startsWith("9") -> {
                            Log.w("EWalletParser", "⚠️ 9-digit phone detected: '$digits' — OCR likely missed a digit. Skipping.")
                        }
                        else -> {
                            Log.d("EWalletParser", "❌ Invalid digits: '$digits' (len=${digits.length})")
                        }
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                val normalizedText = normalizeOcrDigits(cleanText)
                val phonePattern = Regex("(09\\d{9})")
                val phoneMatch = phonePattern.find(normalizedText)
                if (phoneMatch != null) {
                    val cleanedPhone = cleanPhoneNumber(phoneMatch.groupValues[1])
                    if (isValidPhoneNumber(cleanedPhone)) {
                        customerPhone = cleanedPhone
                        Log.d("EWalletParser", "✅ Found GCash phone (plain 09, normalized): $customerPhone")
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePatterns = listOf(
                    Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M", RegexOption.IGNORE_CASE),
                    Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}[AP]M", RegexOption.IGNORE_CASE),
                    Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*(AM|PM|am|pm)"),
                    Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE),
                    Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE)
                )
                for (pattern in datePatterns) {
                    val dateMatch = pattern.find(fullText)
                    if (dateMatch != null) {
                        dateTime = dateMatch.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found GCash date/time: $dateTime")
                        break
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val datePattern = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}")
                val dateMatch = datePattern.find(fullText)
                if (dateMatch != null) {
                    val datePart = dateMatch.value
                    val timePattern = Regex("\\d{1,2}:\\d{2}\\s+[AP]M", RegexOption.IGNORE_CASE)
                    val timeMatch = timePattern.find(fullText)
                    if (timeMatch != null) {
                        dateTime = "$datePart $timeMatch.value"
                        Log.d("EWalletParser", "✅ Combined date and time: $dateTime")
                    } else {
                        val time24Pattern = Regex("\\d{1,2}:\\d{2}")
                        val time24Match = time24Pattern.find(fullText)
                        if (time24Match != null) {
                            dateTime = "$datePart ${time24Match.value}"
                            Log.d("EWalletParser", "✅ Combined date and time (24-hour): $dateTime")
                        }
                    }
                }
            }

            if (dateTime.isEmpty()) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.isEmpty()) continue

                    val dateWithAmPm = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M", RegexOption.IGNORE_CASE)
                    val match1 = dateWithAmPm.find(line)
                    if (match1 != null) {
                        dateTime = match1.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date on line $i: $dateTime")
                        break
                    }

                    val date24 = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE)
                    val match24 = date24.find(line)
                    if (match24 != null) {
                        dateTime = match24.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date on line $i (24-hour): $dateTime")
                        break
                    }

                    val dateWithoutAmPm = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}")
                    val match2 = dateWithoutAmPm.find(line)
                    if (match2 != null) {
                        val datePart = match2.value
                        val timeOnSameLine = Regex("\\d{1,2}:\\d{2}").find(line)
                        if (timeOnSameLine != null) {
                            dateTime = "$datePart ${timeOnSameLine.value}"
                            Log.d("EWalletParser", "✅ Built date with time: '$dateTime'")
                            break
                        }

                        if (i + 1 < lines.size) {
                            val nextLine = lines[i + 1]
                            val timeAndAmPm = Regex("\\d{1,2}:\\d{2}\\s+[AP]M", RegexOption.IGNORE_CASE).find(nextLine)
                            if (timeAndAmPm != null) {
                                dateTime = "$datePart ${timeAndAmPm.value}"
                                Log.d("EWalletParser", "✅ Built date with time from next line: '$dateTime'")
                                break
                            }
                            val time24Next = Regex("\\d{1,2}:\\d{2}").find(nextLine)
                            if (time24Next != null && !nextLine.contains("Ref") && !nextLine.contains("Amount")) {
                                dateTime = "$datePart ${time24Next.value}"
                                Log.d("EWalletParser", "✅ Built date with time from next line (24-hour): '$dateTime'")
                                break
                            }
                        }
                    }
                }
            }

            if (dateTime.isEmpty()) {
                val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun",
                    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                for (month in monthNames) {
                    var pattern = Regex("$month\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M", RegexOption.IGNORE_CASE)
                    var match = pattern.find(fullText)
                    if (match != null) {
                        dateTime = match.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date using month name: $dateTime")
                        break
                    }
                    pattern = Regex("$month\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE)
                    match = pattern.find(fullText)
                    if (match != null) {
                        dateTime = match.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date using month name (24-hour): $dateTime")
                        break
                    }
                    pattern = Regex("$month\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE)
                    match = pattern.find(fullText)
                    if (match != null) {
                        dateTime = match.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "✅ Found date using month name: $dateTime")
                        break
                    }
                }
            }

            if (dateTime.isNotEmpty() &&
                !dateTime.contains("AM", ignoreCase = true) &&
                !dateTime.contains("PM", ignoreCase = true)) {
                var amPmFound = false
                for (i in lines.indices) {
                    if (lines[i].contains(dateTime, ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 4, lines.size)) {
                            val nextLine = lines[j].trim()
                            if (nextLine.equals("AM", ignoreCase = true) ||
                                nextLine.equals("PM", ignoreCase = true)) {
                                dateTime = "$dateTime ${nextLine.uppercase()}"
                                Log.d("EWalletParser", "✅ Added AM/PM from adjacent line: $dateTime")
                                amPmFound = true
                                break
                            }
                            if (nextLine.isNotEmpty() && !nextLine.matches(Regex("^[AP]M$", RegexOption.IGNORE_CASE))) {
                                break
                            }
                        }
                        break
                    }
                }

                if (!amPmFound) {
                    val amPmPattern = Regex("\\b([AP]M)\\b", RegexOption.IGNORE_CASE)
                    val amPmMatch = amPmPattern.find(cleanText)
                    if (amPmMatch != null) {
                        dateTime = "$dateTime ${amPmMatch.value.uppercase()}"
                        Log.d("EWalletParser", "✅ Added AM/PM from standalone search: $dateTime")
                    }
                }
            }

            if (dateTime.isNotEmpty()) {
                dateTime = dateTime.replace(Regex("\\s+"), " ").trim()
                Log.d("EWalletParser", "✅✅✅ FINAL DATE EXTRACTED: '$dateTime'")
            } else {
                Log.d("EWalletParser", "❌❌❌ NO DATE EXTRACTED")
                val permissivePattern = Regex("\\w{3}\\s+\\d{1,2},\\s+\\d{4}")
                val permissiveMatch = permissivePattern.find(cleanText)
                if (permissiveMatch != null) {
                    dateTime = permissiveMatch.value
                    Log.d("EWalletParser", "⚠️ Permissive date extracted: $dateTime")
                }
            }

            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ GCash: Customer name set to UnknownCustomer (no auto-extract)")
        }

        //============================================================
        // SPECIAL HANDLING FOR MAYA RECEIPTS
        //============================================================
        if (walletType.equals("MAYA", ignoreCase = true)) {

            for (i in lines.indices) {
                val line = lines[i]
                if (line.isEmpty()) continue

                Log.d("EWalletParser", "Processing line $i: '$line'")

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    val namePattern = Regex("^([A-Z]{2,}(?:\\s+[A-Z]{2,})*\\s+[A-Z]\\.)$")
                    val nameMatch = namePattern.find(line)
                    if (nameMatch != null) {
                        customerName = nameMatch.groupValues[1]
                        Log.d("EWalletParser", "Found customer name: '$customerName'")
                    }
                }

                if (customerPhone.isEmpty()) {
                    val phonePattern = Regex("\\+639\\d{9}")
                    val phoneMatch = phonePattern.find(line)
                    if (phoneMatch != null) {
                        val phone = cleanPhoneNumber(phoneMatch.value)
                        if (isValidPhoneNumber(phone)) {
                            customerPhone = phone
                            Log.d("EWalletParser", "Found valid customer phone: $customerPhone")
                        }
                    }
                }

                if (amount == 0.0) {
                    val amountPattern = Regex("-\\s*[₱]\\s*([0-9,]+\\.?[0-9]{0,2})")
                    val amountMatch = amountPattern.find(line)
                    if (amountMatch != null) {
                        amount = parseAmount(amountMatch.groupValues[1])
                        Log.d("EWalletParser", "Found amount: $amount")
                    }

                    if (amount == 0.0) {
                        val altAmountPattern = Regex("[₱]\\s*([0-9,]+\\.?[0-9]{0,2})")
                        val altMatch = altAmountPattern.find(line)
                        if (altMatch != null && !line.contains("fee", ignoreCase = true)) {
                            amount = parseAmount(altMatch.groupValues[1])
                            Log.d("EWalletParser", "Found amount (alt): $amount")
                        }
                    }
                }

                if (referenceNumber.isEmpty()) {
                    val refPattern = Regex("Reference\\s*ID\\s*([A-Za-z0-9\\s]{6,})", RegexOption.IGNORE_CASE)
                    val refMatch = refPattern.find(line)
                    if (refMatch != null) {
                        referenceNumber = refMatch.groupValues[1].trim().replace(" ", "")
                        Log.d("EWalletParser", "Found reference ID: $referenceNumber")
                    }

                    if (referenceNumber.isEmpty()) {
                        val refNoPattern = Regex("Ref\\s*No\\.?\\s*([A-Za-z0-9\\s]{6,})", RegexOption.IGNORE_CASE)
                        val refNoMatch = refNoPattern.find(line)
                        if (refNoMatch != null) {
                            referenceNumber = refNoMatch.groupValues[1].trim().replace(" ", "")
                            Log.d("EWalletParser", "Found reference from Ref No.: $referenceNumber")
                        }
                    }
                }

                if (serviceFee == 0.0) {
                    val feePattern = Regex("Transaction\\s*fee\\s*[₱]?\\s*([0-9,]+\\.?[0-9]{0,2})", RegexOption.IGNORE_CASE)
                    val feeMatch = feePattern.find(line)
                    if (feeMatch != null) {
                        serviceFee = parseAmount(feeMatch.groupValues[1])
                        Log.d("EWalletParser", "Found service fee: $serviceFee")
                    }
                }

                if (dateTime.isEmpty()) {
                    val dateTimePattern = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M")
                    var dateTimeMatch = dateTimePattern.find(line)
                    if (dateTimeMatch != null) {
                        dateTime = dateTimeMatch.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "Found date/time with AM/PM: $dateTime")
                    }
                }
                if (dateTime.isEmpty()) {
                    val dateTimePattern = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}")
                    var dateTimeMatch = dateTimePattern.find(line)
                    if (dateTimeMatch != null) {
                        dateTime = dateTimeMatch.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "Found date/time (24-hour): $dateTime")
                    }
                }
                if (dateTime.isEmpty()) {
                    val dateTimePattern = Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}")
                    var dateTimeMatch = dateTimePattern.find(line)
                    if (dateTimeMatch != null) {
                        dateTime = dateTimeMatch.value.trim().replace(Regex("\\s+"), " ")
                        Log.d("EWalletParser", "Found date/time (24-hour): $dateTime")
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.equals("Destination", ignoreCase = true) ||
                        line.startsWith("Destination", ignoreCase = true)) {
                        val endIndex = if (i + 3 < lines.size) i + 3 else lines.size
                        for (j in i + 1 until endIndex) {
                            val nextLine = lines[j]
                            if (nextLine.isNotEmpty() &&
                                nextLine.matches(Regex("^[A-Z]{2,}(?:\\s+[A-Z]{2,})*\\s+[A-Z]\\.$"))) {
                                customerName = nextLine
                                Log.d("EWalletParser", "Found name after Destination: '$customerName'")
                                break
                            }
                        }
                        break
                    }
                }
            }

            if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                for (line in lines) {
                    if (line.matches(Regex("^[A-Z]{2,}(?:\\s+[A-Z]{2,})*\\s+[A-Z]\\.$")) &&
                        !line.contains("+63") && !line.contains("Source") &&
                        !line.contains("Destination") && !line.contains("Wallet") &&
                        !line.contains("My Wallet") && !line.contains("Transaction")) {
                        customerName = line
                        Log.d("EWalletParser", "Found name from fallback: '$customerName'")
                        break
                    }
                }
            }

            if (customerPhone.isEmpty()) {
                for (line in lines) {
                    val phonePattern = Regex("09\\d{9}")
                    val phoneMatch = phonePattern.find(line.replace(" ", ""))
                    if (phoneMatch != null) {
                        val phone = cleanPhoneNumber(phoneMatch.value)
                        if (isValidPhoneNumber(phone)) {
                            customerPhone = phone
                            Log.d("EWalletParser", "Found phone from fallback: $customerPhone")
                            break
                        }
                    }
                }
            }

            if (amount == 0.0) {
                for (line in lines) {
                    val amountPattern = Regex("([0-9]+\\.[0-9]{2})")
                    val amountMatch = amountPattern.find(line)
                    if (amountMatch != null) {
                        val value = parseAmount(amountMatch.groupValues[1])
                        if (value > 0 && !line.contains("fee", ignoreCase = true) && value != serviceFee) {
                            amount = value
                            Log.d("EWalletParser", "Found amount from decimal: $amount")
                            break
                        }
                    }
                }
            }

            if (referenceNumber.isEmpty()) {
                val alphanumericPattern = Regex("[A-Za-z0-9]{10,}").findAll(cleanText).toList()
                for (match in alphanumericPattern) {
                    val potentialRef = match.value
                    if (potentialRef.any { it.isLetter() } && potentialRef.any { it.isDigit() }) {
                        if (!potentialRef.matches(Regex("^09\\d+")) &&
                            !potentialRef.matches(Regex("^63\\d+"))) {
                            referenceNumber = potentialRef
                            Log.d("EWalletParser", "Found reference from alphanumeric: $referenceNumber")
                            break
                        }
                    }
                }
            }

            if (referenceNumber.isEmpty()) {
                val refWithSpacesPattern = Regex("\\d{4,}\\s+\\d{3,}\\s+\\d{3,}")
                val matches = refWithSpacesPattern.findAll(cleanText).toList()
                for (match in matches) {
                    val potentialRef = match.value.replace(" ", "")
                    if (potentialRef.length >= 12) {
                        referenceNumber = potentialRef
                        Log.d("EWalletParser", "Found reference from spaced numbers: $referenceNumber")
                        break
                    }
                }
            }

            if (customerName.isEmpty()) {
                customerName = "UnknownCustomer"
            }

            if (dateTime.isNotEmpty()) {
                dateTime = dateTime.replace(Regex("\\s+"), " ").trim()
            }

            val isSuccess = referenceNumber.isNotEmpty() || amount > 0

            Log.d("EWalletParser", "=== MAYA PARSING RESULTS ===")
            Log.d("EWalletParser", "Reference: $referenceNumber")
            Log.d("EWalletParser", "Customer: $customerName")
            Log.d("EWalletParser", "Phone: $customerPhone")
            Log.d("EWalletParser", "Amount: $amount")
            Log.d("EWalletParser", "Service Fee: $serviceFee")
            Log.d("EWalletParser", "Date/Time: $dateTime")
            Log.d("EWalletParser", "Type: $transactionType")
            Log.d("EWalletParser", "Success: $isSuccess")

            return OCRResult(
                referenceNumber = referenceNumber,
                customerName = customerName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                serviceFee = serviceFee,
                merchantName = merchantName,
                transactionType = transactionType,
                rawText = cleanText,
                success = isSuccess
            )
        }

        //============================================================
        // EXTRACT DATA FROM EACH LINE (FOR OTHER WALLETS)
        //===========================================================
        for (line in lines) {
            if (line.isEmpty()) continue

            if (referenceNumber.isEmpty()) {
                REFERENCE_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        val rawRef = matcher.group(1)?.trim() ?: ""
                        referenceNumber = cleanReferenceNumber(rawRef)
                        Log.d("EWalletParser", "Found reference: $referenceNumber")
                    }
                }
            }

            if (amount == 0.0) {
                AMOUNT_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        val amountStr = matcher.group(1)
                        amount = parseAmount(amountStr)
                        Log.d("EWalletParser", "Found amount: $amount")
                    }
                }
            }

            if (customerPhone.isEmpty() && walletType.equals("GCASH", ignoreCase = true)) {
                val phonePattern = Pattern.compile(
                    "(?:phone|mobile|contact|cp|tel|Phone\\s*Number|PHONE\\s*NUMBER)\\s*[:\\s]*(?:\\+63|0)?([0-9\\s]{10,13})",
                    Pattern.CASE_INSENSITIVE
                )
                phonePattern.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        val rawPhone = matcher.group(1)?.trim() ?: ""
                        val phone = cleanPhoneNumber(rawPhone)
                        if (isValidPhoneNumber(phone)) {
                            customerPhone = phone
                            Log.d("EWalletParser", "Found valid GCash phone: $customerPhone")
                        }
                    }
                }
            }

            if (!isGCashWallet && (customerName.isEmpty() || customerName == "UnknownCustomer")) {

                GCASH_DOT_NAME_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        val rawName = matcher.group(1)?.trim() ?: ""
                        if (rawName.isNotEmpty() && rawName.length > 3) {
                            customerName = rawName
                            Log.d("EWalletParser", "Found customer name via GCASH_DOT_NAME_PATTERN: '$customerName'")
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    OCR_SPECIAL_NAME_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            if (rawName.isNotEmpty() && rawName.length > 3) {
                                customerName = rawName
                                Log.d("EWalletParser", "Found customer name via OCR_SPECIAL_NAME_PATTERN: '$customerName'")
                            }
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    DOT_NAME_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            if (rawName.isNotEmpty() && rawName.length > 3) {
                                customerName = rawName
                                Log.d("EWalletParser", "Found customer name via DOT_NAME_PATTERN: '$customerName'")
                            }
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    MASKED_NAME_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            if (rawName.isNotEmpty() && rawName.length > 3) {
                                customerName = rawName
                                Log.d("EWalletParser", "Found customer name via MASKED_NAME_PATTERN: '$customerName'")
                            }
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    EXPRESS_SEND_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            val cleaned = cleanName(rawName)
                            if (cleaned.isNotEmpty() && cleaned.length > 2) {
                                customerName = cleaned
                                Log.d("EWalletParser", "Found customer name via EXPRESS_SEND_PATTERN: '$customerName'")
                            }
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    SENT_TO_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            val cleaned = cleanName(rawName)
                            if (cleaned.isNotEmpty() && cleaned.length > 2) {
                                customerName = cleaned
                                Log.d("EWalletParser", "Found customer name via SENT_TO_PATTERN: '$customerName'")
                            }
                        }
                    }
                }

                if (customerName.isEmpty() || customerName == "UnknownCustomer") {
                    NAME_PATTERN.matcher(line).let { matcher ->
                        if (matcher.find()) {
                            val rawName = matcher.group(1)?.trim() ?: ""
                            val cleaned = cleanName(rawName)
                            if (cleaned.isNotEmpty() && cleaned.length > 2 && cleaned != "Customer") {
                                customerName = cleaned
                                Log.d("EWalletParser", "Found customer name via NAME_PATTERN: '$customerName'")
                            }
                        }
                    }
                }
            }

            if (dateTime.isEmpty()) {
                DATE_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        dateTime = matcher.group(1)?.trim()?.replace(Regex("\\s+"), " ") ?: ""
                        Log.d("EWalletParser", "Found date with AM/PM: $dateTime")
                    }
                }
            }
            if (dateTime.isEmpty()) {
                val date24Pattern = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)
                val date24Match = date24Pattern.find(line)
                if (date24Match != null) {
                    dateTime = date24Match.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "Found date (24-hour format): $dateTime")
                }
            }
            if (dateTime.isEmpty()) {
                val datePattern2 = Regex("([A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2})", RegexOption.IGNORE_CASE)
                val dateMatch2 = datePattern2.find(line)
                if (dateMatch2 != null) {
                    dateTime = dateMatch2.groupValues[1].trim().replace(Regex("\\s+"), " ")
                    Log.d("EWalletParser", "Found date (24-hour format): $dateTime")
                }
            }

            if (serviceFee == 0.0) {
                SERVICE_FEE_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        val feeStr = matcher.group(1)
                        serviceFee = parseAmount(feeStr)
                        Log.d("EWalletParser", "Found service fee from OCR: $serviceFee")
                    }
                }
            }

            if (merchantName.isEmpty()) {
                MERCHANT_PATTERN.matcher(line).let { matcher ->
                    if (matcher.find()) {
                        merchantName = cleanName(matcher.group(1)?.trim() ?: "")
                    }
                }
            }
        }

        //============================================================
        // FALLBACK — Skip lahat kung GCash
        //============================================================
        if (!isGCashWallet && (customerName.isEmpty() || customerName == "UnknownCustomer")) {
            val patterns = listOf(
                Regex("[A-Z]{2,}\\.{2,}[A-Z]\\s+[A-Z]\\.{2,}[A-Z]"),
                Regex("[A-Z]{2,}\\.{2,}[A-Z]\\s+[A-Z]\\.{2,}[A-Z]\\."),
                Regex("[A-Z]{2,}[^A-Za-z0-9\\s]{1,3}[A-Z]{2,}\\s+[A-Z]\\.[A-Z]\\."),
                Regex("[A-Z]{2,}\\.+[A-Z]\\s+[A-Z]\\.+[A-Z]"),
                Regex("[A-Z]{2,}\\*+[A-Z]\\s+[A-Z]\\."),
                Regex("[A-Z]{2,}\\*+[A-Z]\\.")
            )
            for (pattern in patterns) {
                val match = pattern.find(cleanText)
                if (match != null) {
                    customerName = match.value
                    Log.d("EWalletParser", "Found name via fallback pattern: '$customerName'")
                    break
                }
            }
        }

        if (!isGCashWallet && (customerName.isEmpty() || customerName == "UnknownCustomer")) {
            val expressSendIndex = cleanText.indexOf("ExpressSend", ignoreCase = true)
            if (expressSendIndex != -1) {
                val afterExpress = cleanText.substring(expressSendIndex + 12)
                val linesAfter = afterExpress.split("\n")
                if (linesAfter.isNotEmpty()) {
                    val firstLine = linesAfter[0].trim()
                    if (firstLine.matches(Regex("[A-Za-z.\\s]{3,}")) &&
                        firstLine.length < 50 && firstLine.length > 3 &&
                        !firstLine.contains("+63") && !firstLine.contains("0") &&
                        !firstLine.contains("Amount") && !firstLine.contains("Ref")) {
                        customerName = firstLine
                        Log.d("EWalletParser", "Found name after 'ExpressSend': '$customerName'")
                    }
                }
            }
        }

        if (!isGCashWallet && (customerName.isEmpty() || customerName == "UnknownCustomer")) {
            val labels = listOf("Customer:", "Name:", "Sender:", "Recipient:", "Payer:", "Payee:")
            for (label in labels) {
                val index = cleanText.indexOf(label, ignoreCase = true)
                if (index != -1) {
                    val afterLabel = cleanText.substring(index + label.length)
                    val linesAfter = afterLabel.split("\n", "\r\n")
                    if (linesAfter.isNotEmpty()) {
                        val firstLine = linesAfter[0].trim()
                        if (firstLine.matches(Regex("[A-Za-z.\\s]{3,}")) &&
                            firstLine.length < 50 && firstLine.length > 3 &&
                            !firstLine.contains("+63") && !firstLine.contains("0")) {
                            customerName = firstLine
                            Log.d("EWalletParser", "Found name after '$label': '$customerName'")
                            break
                        }
                    }
                }
            }
        }

        if (dateTime.isEmpty()) {
            val datePatterns = listOf(
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s+[AP]M", RegexOption.IGNORE_CASE),
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}[AP]M", RegexOption.IGNORE_CASE),
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}\\s*(AM|PM|am|pm)"),
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4},\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE),
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}\\s+\\d{1,2}:\\d{2}", RegexOption.IGNORE_CASE),
                Regex("[A-Za-z]{3}\\s+\\d{1,2},\\s+\\d{4}")
            )

            for (pattern in datePatterns) {
                val match = pattern.find(cleanText)
                if (match != null) {
                    var datePart = match.value
                    if (!datePart.contains(Regex("[AP]M", RegexOption.IGNORE_CASE))) {
                        val amPmPattern = Regex("\\b([AP]M)\\b", RegexOption.IGNORE_CASE)
                        val amPmMatch = amPmPattern.find(cleanText)
                        if (amPmMatch != null) {
                            dateTime = "$datePart ${amPmMatch.value.uppercase()}"
                        } else {
                            val time24Pattern = Regex("\\d{1,2}:\\d{2}")
                            if (time24Pattern.containsMatchIn(datePart)) {
                                dateTime = datePart
                            } else {
                                val time24Match = time24Pattern.find(cleanText)
                                if (time24Match != null) {
                                    dateTime = "$datePart ${time24Match.value}"
                                } else {
                                    dateTime = datePart
                                }
                            }
                        }
                    } else {
                        dateTime = datePart
                    }
                    Log.d("EWalletParser", "Found date from fallback: $dateTime")
                    break
                }
            }
        }

        if (customerPhone.isEmpty() && walletType.equals("GCASH", ignoreCase = true)) {
            val normalizedText = normalizeOcrDigits(cleanText)
            val phoneRegex = "(?:\\+63|0)?[0-9\\s]{10,13}".toRegex()
            val phoneMatch = phoneRegex.find(normalizedText)
            if (phoneMatch != null) {
                val phone = cleanPhoneNumber(phoneMatch.value)
                if (isValidPhoneNumber(phone)) {
                    customerPhone = phone
                    Log.d("EWalletParser", "Found phone from fallback: $customerPhone")
                }
            }
        }

        // ✅ FIXED: Safe global amount fallback — skip noise lines and
        // require money-like formatting (thousands separator OR P/₱ prefix)
        if (amount == 0.0) {
            for (line in lines) {
                if (isNoiseAmountLine(line)) continue
                val m = Regex("[P₱]\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})").find(line)
                if (m != null) {
                    val v = parseAmount(m.groupValues[1])
                    if (v > 0) {
                        amount = v
                        Log.d("EWalletParser", "Found amount via safe fallback (P-prefixed): $amount")
                        break
                    }
                }
            }
        }
        if (amount == 0.0) {
            for (line in lines) {
                if (isNoiseAmountLine(line)) continue
                val m = Regex("^\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})\\s*$").find(line)
                if (m != null) {
                    val v = parseAmount(m.groupValues[1])
                    if (v > 0) {
                        amount = v
                        Log.d("EWalletParser", "Found amount via safe fallback (bare money): $amount")
                    }
                }
            }
        }

        if (serviceFee == 0.0) {
            val feeRegex = "SERVICE\\s*FEE\\s*[:\\s]*₱?\\s*([0-9,]+\\.[0-9]{2})".toRegex(RegexOption.IGNORE_CASE)
            val feeMatch = feeRegex.find(cleanText)
            if (feeMatch != null) {
                serviceFee = parseAmount(feeMatch.groupValues[1])
                Log.d("EWalletParser", "Found service fee via fallback: $serviceFee")
            }
        }

        //============================================================
        // CLEANUP & FALLBACKS
        //============================================================
        referenceNumber = cleanReferenceNumber(referenceNumber)

        if (walletType in listOf("GRABPAY", "SHOPEEPAY") &&
            (customerName.isEmpty() || customerName == "UnknownCustomer") &&
            merchantName.isNotEmpty()) {
            customerName = merchantName
        }

        if (isGCashWallet && (customerName.isEmpty() || customerName == "UnknownCustomer")) {
            customerName = "UnknownCustomer"
            Log.d("EWalletParser", "✅ Final GCash check: Customer name set to UnknownCustomer")
        }

        if (customerName.isEmpty()) {
            customerName = "UnknownCustomer"
        }

        if (dateTime.isNotEmpty()) {
            dateTime = dateTime.replace(Regex("\\s+"), " ").trim()
        }

        val isSuccess = referenceNumber.isNotEmpty() || amount > 0

        Log.d("EWalletParser", "=== OCR PARSING RESULTS ===")
        Log.d("EWalletParser", "Reference: $referenceNumber")
        Log.d("EWalletParser", "Customer: $customerName")
        Log.d("EWalletParser", "Phone: $customerPhone")
        Log.d("EWalletParser", "Amount: $amount")
        Log.d("EWalletParser", "Service Fee (OCR): $serviceFee")
        Log.d("EWalletParser", "Date/Time: $dateTime")
        Log.d("EWalletParser", "Merchant: $merchantName")
        Log.d("EWalletParser", "Type: $transactionType")
        Log.d("EWalletParser", "Success: $isSuccess")
        Log.d("EWalletParser", "===========================")

        return OCRResult(
            referenceNumber = referenceNumber,
            customerName = customerName,
            customerPhone = customerPhone,
            dateTime = dateTime,
            amount = amount,
            serviceFee = serviceFee,
            merchantName = merchantName,
            transactionType = transactionType,
            rawText = cleanText,
            success = isSuccess
        )
    }

    //============================================================
    // HELPER FUNCTIONS
    //============================================================

    private fun parseAmount(amountStr: String?): Double {
        if (amountStr.isNullOrEmpty()) return 0.0
        return try {
            amountStr
                .replace(",", "")
                .replace("₱", "")
                .replace("PHP", "")
                .replace("p", "")
                .replace("P", "")
                .trim()
                .toDoubleOrNull() ?: 0.0
        } catch (e: Exception) {
            0.0
        }
    }

    private fun cleanReferenceNumber(ref: String): String {
        return ref
            .replace("Reference No:", "")
            .replace("Ref No:", "")
            .replace("Reference:", "")
            .replace("Ref:", "")
            .replace("ID:", "")
            .replace("#", "")
            .replace(" ", "")
            .trim()
    }

    private fun cleanPhoneNumber(phone: String): String {
        var cleaned = phone
            .replace("Phone:", "")
            .replace("Mobile:", "")
            .replace("Contact:", "")
            .replace("+63", "0")
            .replace("+", "")
            .replace("-", "")
            .replace(" ", "")
            .replace(")", "")
            .replace("(", "")
            .replace("·", "")
            .replace("•", "")
            .trim()

        cleaned = normalizeOcrDigits(cleaned)

        cleaned = cleaned.replace(Regex("[^0-9]"), "")

        if (cleaned.startsWith("63")) {
            cleaned = "0${cleaned.substring(2)}"
        }

        if (cleaned.isNotEmpty() && !cleaned.startsWith("0")) {
            cleaned = "0$cleaned"
        }

        if (cleaned.length == 10 && cleaned.startsWith("09")) {
            cleaned = "0$cleaned"
        }

        return cleaned
    }

    private fun isValidPhoneNumber(phone: String): Boolean {
        return phone.matches(Regex("^09\\d{9}$"))
    }

    private fun cleanName(name: String): String {
        return name
            .replace("Customer:", "")
            .replace("Name:", "")
            .replace("Sender:", "")
            .replace("Recipient:", "")
            .replace("Payer:", "")
            .replace("Payee:", "")
            .replace("Merchant:", "")
            .replace("Store:", "")
            .replace("Business:", "")
            .replace("CUSTOMER NAME:", "")
            .replace("Express Send", "")
            .replace("Sent to", "")
            .replace("Destination", "")
            .trim()
            .replace(Regex("\\s+"), " ")
    }
}