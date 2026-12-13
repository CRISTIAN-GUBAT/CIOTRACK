package com.ciotrack.ocr

import android.util.Log

// ✅ Bundles all parse results to reduce buildResult() parameter count
data class ParsedReceiptData(
    val referenceNumber: String,
    val customerName: String,
    val customerPhone: String,
    val dateTime: String,
    val amount: Double,
    val merchantName: String,
    val transactionType: String,
    val cleanText: String,
    val success: Boolean
)

object EWalletParser2 {

    //============================================================
    // PATTERNS
    //============================================================

    private val REFERENCE_NEXT_LINE_PATTERN = Regex(
        "Reference\\s*ID\\s*[\\n\\r]+\\s*([A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4})",
        RegexOption.IGNORE_CASE
    )

    private val REFERENCE_SAME_LINE_PATTERN = Regex(
        "Reference\\s*ID\\s*[:\\s]*([A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4})",
        RegexOption.IGNORE_CASE
    )

    private val REFERENCE_FALLBACK_PATTERN = Regex(
        "\\b([A-Z0-9]{4}\\s+[A-Z0-9]{4}\\s+[A-Z0-9]{4})\\b"
    )

    private val REFERENCE_13_DIGIT_PATTERN = Regex("\\b(\\d{13})\\b")

    private val AMOUNT_PATTERN = Regex(
        "[-]?\\s*[P₱]\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})"
    )

    private val AMOUNT_SIGNED_PATTERN = Regex(
        "([-+])?\\s*[P₱]?\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})"
    )

    private val AMOUNT_MISSING_DIGIT_PATTERN = Regex(
        "[-]?\\s*[P₱]\\s*,\\s*([0-9]{3})\\.([0-9]{2})"
    )

    private val AMOUNT_LABELED_PATTERN = Regex(
        "(?:Amount|Total)\\s*[:\\s]*(?:PHP|₱|P)?\\s*([0-9,]+\\.[0-9]{2})",
        RegexOption.IGNORE_CASE
    )

    private val PHONE_PLUS_PATTERN = Regex("\\+63\\s*(\\d{10})")
    private val PHONE_LOCAL_PATTERN = Regex("\\b(09\\d{9})\\b")

    private val TRANSFER_FROM_TO_PATTERN = Regex(
        "Transfer\\s+from\\s*([0-9]{10,13})\\s*[\\n\\r]+\\s*to\\s*([0-9]{10,13})",
        RegexOption.IGNORE_CASE
    )

    private val MY_WALLET_PHONE_PATTERN = Regex(
        "My\\s*Wallet\\s*[\\n\\r]+\\s*(?:[^\\n\\r]*[\\n\\r]+\\s*)*?\\+?63\\s*(\\d{10})",
        RegexOption.IGNORE_CASE
    )

    private val DATE_PATTERN = Regex(
        "([A-Za-z]{3,9}\\s+\\d{1,2}\\s*,\\s*\\d{4}\\s*,\\s*\\d{1,2}:\\d{2}\\s*[AP]M)",
        RegexOption.IGNORE_CASE
    )

    private val DATE_24H_PATTERN = Regex(
        "([A-Za-z]{3,9}\\s+\\d{1,2}\\s*,\\s*\\d{4}\\s*,\\s*\\d{1,2}:\\d{2})",
        RegexOption.IGNORE_CASE
    )

    private val DATE_GCASH_PATTERN = Regex(
        "([A-Za-z]{3,9}\\s+\\d{1,2}\\s*,\\s*\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)",
        RegexOption.IGNORE_CASE
    )

    private val FROM_NAME_PATTERN = Regex(
        "(?:^|[\\n\\r]|Received\\s+money\\s+|Sent\\s+money\\s+)?-?\\s*from\\s+([A-Za-z][A-Za-z\\s.'-]{1,60}?)(?=\\s*(?:[\\n\\r]|$|Sent\\s+money|Reference|Share|maya|Get\\s*help|\\d{4}))",
        RegexOption.IGNORE_CASE
    )

    private val SENT_TO_NAME_PATTERN = Regex(
        "Sent\\s+money\\s+to\\s+([A-Za-z][A-Za-z\\s.'-]{1,60}?)(?=\\s*(?:[\\n\\r]|$|Reference|Share|maya|Get\\s*help|\\d{4}))",
        RegexOption.IGNORE_CASE
    )

    private val TO_NAME_PATTERN = Regex(
        "(?:^|[\\n\\r])\\s*To\\s*[:\\s]*([A-Za-z][A-Za-z\\s.'-]{1,60}?)(?=\\s*(?:[\\n\\r]|$|Reference|Share|maya|Get\\s*help|\\d{4}))",
        RegexOption.IGNORE_CASE
    )

    //============================================================
    // DETECTION
    //============================================================
    fun isMayaReceipt(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("maya") &&
                (lower.contains("received money from") ||
                        lower.contains("sent money to") ||
                        lower.contains("reference id"))
    }

    //============================================================
    // HELPERS
    //============================================================
    private fun parseAmount(raw: String): Double {
        return raw.replace(",", "").trim().toDoubleOrNull() ?: 0.0
    }

    private fun normalizePhone(digits: String): String {
        var d = digits.replace(Regex("[^0-9]"), "")
        if (d.startsWith("63") && d.length >= 12) d = "0" + d.substring(2)
        if (d.length == 10 && d.startsWith("9")) d = "0$d"
        return d
    }

    private fun isValidPhone(phone: String): Boolean {
        return phone.matches(Regex("^09\\d{9}$"))
    }

    private fun isRefStopLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        return lower == "share" || lower == "^ share" || lower.endsWith(" share") ||
                lower == "get help" || lower == "maya" || lower == "reference id" ||
                lower.matches(Regex("^[lImMxX^\\-]+$"))
    }

    private fun isOutgoing(cleanText: String): Boolean {
        val signed = AMOUNT_SIGNED_PATTERN.find(cleanText)
        if (signed != null) {
            val sign = signed.groupValues[1]
            if (sign == "-") return true
            if (sign == "+") return false
        }
        if (cleanText.contains("Sent money", ignoreCase = true)) return true
        if (cleanText.contains("Received money", ignoreCase = true)) return false
        return false
    }

    //============================================================
    // MAIN PARSE
    //============================================================
    fun parseReceipt(text: String): OCRResult {
        val cleanText = text.replace("**", "").trim()
        val lines = cleanText.split("\n", "\r\n").map { it.trim() }

        Log.d("EWalletParser2", "=== RAW TEXT ===")
        Log.d("EWalletParser2", cleanText)
        Log.d("EWalletParser2", "=== END RAW TEXT ===")

        val outgoing = isOutgoing(cleanText)
        val transactionType = if (outgoing) "cash-out" else "cash-in"

        val referenceNumber = parseReference(cleanText, lines)
        val amount = parseAmountValue(cleanText)
        val customerName = parseCustomerName(cleanText)
        val customerPhone = parseCustomerPhone(cleanText, lines, outgoing, transactionType)
        val dateTime = parseDateTime(cleanText)
        val merchantName = "Maya"

        val finalName = if (customerName.isEmpty()) "UnknownCustomer" else customerName
        val success = referenceNumber.isNotEmpty() || amount > 0

        return buildResult(
            ParsedReceiptData(
                referenceNumber = referenceNumber,
                customerName = finalName,
                customerPhone = customerPhone,
                dateTime = dateTime,
                amount = amount,
                merchantName = merchantName,
                transactionType = transactionType,
                cleanText = cleanText,
                success = success
            )
        )
    }

    //============================================================
    // SECTION PARSERS
    //============================================================

    private fun parseReference(cleanText: String, lines: List<String>): String {
        REFERENCE_NEXT_LINE_PATTERN.find(cleanText)?.let {
            val ref = it.groupValues[1].replace(" ", "")
            Log.d("EWalletParser2", "✅ Ref (next line): $ref")
            return ref
        }
        REFERENCE_SAME_LINE_PATTERN.find(cleanText)?.let {
            val ref = it.groupValues[1].replace(" ", "")
            Log.d("EWalletParser2", "✅ Ref (same line): $ref")
            return ref
        }
        walkLinesForReference(lines)?.let { return it }
        REFERENCE_FALLBACK_PATTERN.find(cleanText)?.let {
            val ref = it.groupValues[1].replace(" ", "")
            Log.d("EWalletParser2", "✅ Ref (global fallback): $ref")
            return ref
        }
        REFERENCE_13_DIGIT_PATTERN.find(cleanText)?.let {
            val ref = it.groupValues[1]
            Log.d("EWalletParser2", "✅ Ref (13-digit global fallback): $ref")
            return ref
        }
        return ""
    }

    private fun walkLinesForReference(lines: List<String>): String? {
        for (i in lines.indices) {
            if (!lines[i].contains("Reference", ignoreCase = true)) continue
            for (j in i + 1 until minOf(i + 10, lines.size)) {
                val next = lines[j].trim()
                if (next.isEmpty() || isRefStopLine(next)) continue
                if (next.matches(Regex("[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}"))) {
                    val ref = next.replace(" ", "")
                    Log.d("EWalletParser2", "✅ Ref (line-walk): $ref")
                    return ref
                }
                REFERENCE_13_DIGIT_PATTERN.find(next)?.let {
                    val ref = it.groupValues[1]
                    Log.d("EWalletParser2", "✅ Ref (13-digit line-walk): $ref")
                    return ref
                }
            }
        }
        return null
    }

    private fun parseAmountValue(cleanText: String): Double {
        AMOUNT_PATTERN.find(cleanText)?.let {
            val amt = parseAmount(it.groupValues[1])
            Log.d("EWalletParser2", "✅ Amount (P/₱): $amt")
            return amt
        }
        AMOUNT_MISSING_DIGIT_PATTERN.find(cleanText)?.let {
            val fraction = it.groupValues[1]
            val cents = it.groupValues[2]
            val amt = parseAmount("1,$fraction.$cents")
            Log.d("EWalletParser2", "⚠️ Amount (OCR dropped leading 1): $amt")
            return amt
        }
        AMOUNT_LABELED_PATTERN.find(cleanText)?.let {
            val amt = parseAmount(it.groupValues[1])
            Log.d("EWalletParser2", "✅ Amount (labeled): $amt")
            return amt
        }
        return 0.0
    }

    private fun parseCustomerName(cleanText: String): String {
        FROM_NAME_PATTERN.find(cleanText)?.let {
            val name = it.groupValues[1].trim()
            if (name.length > 1 && !name.equals("money", true)) {
                Log.d("EWalletParser2", "✅ Customer (from): $name")
                return name
            }
        }
        SENT_TO_NAME_PATTERN.find(cleanText)?.let {
            val name = it.groupValues[1].trim()
            if (name.length > 1) {
                Log.d("EWalletParser2", "✅ Customer (sent money to): $name")
                return name
            }
        }
        TO_NAME_PATTERN.find(cleanText)?.let {
            val name = it.groupValues[1].trim()
            if (name.length > 1) {
                Log.d("EWalletParser2", "✅ Customer (to): $name")
                return name
            }
        }
        return ""
    }

    private fun parseCustomerPhone(
        cleanText: String,
        lines: List<String>,
        outgoing: Boolean,
        transactionType: String
    ): String {
        TRANSFER_FROM_TO_PATTERN.find(cleanText)?.let {
            val fromPhone = normalizePhone(it.groupValues[1])
            val toPhone = normalizePhone(it.groupValues[2])
            Log.d("EWalletParser2", "Transfer from/to: from=$fromPhone to=$toPhone")
            val phone = resolveTransferPhone(fromPhone, toPhone, outgoing)
            if (phone.isNotEmpty()) {
                Log.d("EWalletParser2", "✅ Phone (Transfer from/to, $transactionType): $phone")
                return phone
            }
        }

        if (transactionType == "cash-out") {
            MY_WALLET_PHONE_PATTERN.find(cleanText)?.let {
                val p = normalizePhone(it.groupValues[1])
                if (isValidPhone(p)) {
                    Log.d("EWalletParser2", "✅ Phone (My Wallet, cash-out): $p")
                    return p
                }
            }
            walkLinesForMyWalletPhone(lines)?.let { return it }
        }

        PHONE_PLUS_PATTERN.find(cleanText)?.let {
            val p = normalizePhone(it.groupValues[1])
            if (isValidPhone(p)) {
                Log.d("EWalletParser2", "✅ Phone (+63 fallback): $p")
                return p
            }
        }
        PHONE_LOCAL_PATTERN.find(cleanText)?.let {
            val p = normalizePhone(it.groupValues[1])
            if (isValidPhone(p)) {
                Log.d("EWalletParser2", "✅ Phone (local fallback): $p")
                return p
            }
        }
        return ""
    }

    private fun resolveTransferPhone(
        fromPhone: String,
        toPhone: String,
        outgoing: Boolean
    ): String = when {
        outgoing && isValidPhone(fromPhone) -> fromPhone
        !outgoing && isValidPhone(toPhone) -> toPhone
        isValidPhone(fromPhone) -> fromPhone
        isValidPhone(toPhone) -> toPhone
        else -> ""
    }

    private fun walkLinesForMyWalletPhone(lines: List<String>): String? {
        for (i in lines.indices) {
            if (!lines[i].contains("My Wallet", ignoreCase = true)) continue
            for (j in i + 1 until minOf(i + 6, lines.size)) {
                val next = lines[j].trim()
                if (next.isEmpty()) continue
                val ph = PHONE_PLUS_PATTERN.find(next) ?: PHONE_LOCAL_PATTERN.find(next) ?: continue
                val p = normalizePhone(ph.groupValues[1])
                if (isValidPhone(p)) {
                    Log.d("EWalletParser2", "✅ Phone (My Wallet line-walk, cash-out): $p")
                    return p
                }
            }
        }
        return null
    }

    private fun parseDateTime(cleanText: String): String {
        DATE_PATTERN.find(cleanText)?.let {
            val dt = normalizeDateTime(it.groupValues[1])
            Log.d("EWalletParser2", "✅ Date/time (with AM/PM): $dt")
            return dt
        }
        DATE_24H_PATTERN.find(cleanText)?.let {
            val dt = normalizeDateTime(it.groupValues[1])
            Log.d("EWalletParser2", "✅ Date/time (24h): $dt")
            return dt
        }
        DATE_GCASH_PATTERN.find(cleanText)?.let {
            val dt = normalizeDateTime(it.groupValues[1])
            Log.d("EWalletParser2", "✅ Date/time (GCash format): $dt")
            return dt
        }
        return ""
    }

    private fun normalizeDateTime(raw: String): String {
        val normalized = raw.trim().replace(Regex("\\s+"), " ")
        return normalized.replace(Regex("(\\d{1,2}),(?=\\d)"), "$1, ")
    }

    //============================================================
    // RESULT BUILDER (✅ now takes 1 param via ParsedReceiptData)
    //============================================================

    private fun buildResult(data: ParsedReceiptData): OCRResult {
        Log.d("EWalletParser2", "=== PARSING RESULTS ===")
        Log.d("EWalletParser2", "Reference: ${data.referenceNumber}")
        Log.d("EWalletParser2", "Customer: ${data.customerName}")
        Log.d("EWalletParser2", "Phone: ${data.customerPhone}")
        Log.d("EWalletParser2", "Amount: ${data.amount}")
        Log.d("EWalletParser2", "Date/Time: ${data.dateTime}")
        Log.d("EWalletParser2", "Merchant: ${data.merchantName}")
        Log.d("EWalletParser2", "Type: ${data.transactionType}")
        Log.d("EWalletParser2", "Success: ${data.success}")
        Log.d("EWalletParser2", "===========================")

        return OCRResult(
            referenceNumber = data.referenceNumber,
            customerName = data.customerName,
            customerPhone = data.customerPhone,
            dateTime = data.dateTime,
            amount = data.amount,
            serviceFee = 0.0,
            merchantName = data.merchantName,
            transactionType = data.transactionType,
            rawText = data.cleanText,
            success = data.success
        )
    }
}