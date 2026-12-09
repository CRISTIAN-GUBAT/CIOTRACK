package com.ciotrack.ocr

import android.util.Log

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

    // 13-digit continuous reference (GCash-style, e.g. 7044894954325)
    private val REFERENCE_13_DIGIT_PATTERN = Regex("\\b(\\d{13})\\b")

    private val AMOUNT_PATTERN = Regex(
        "[-]?\\s*[P₱]\\s*([0-9]{1,3}(?:,[0-9]{3})*\\.[0-9]{2})"
    )

    // Also capture the optional sign so direction can be determined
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

    // "Transfer from <A> to <B>" — GCash phone-to-phone transfer
    private val TRANSFER_FROM_TO_PATTERN = Regex(
        "Transfer\\s+from\\s*([0-9]{10,13})\\s*[\\n\\r]+\\s*to\\s*([0-9]{10,13})",
        RegexOption.IGNORE_CASE
    )

    // "My Wallet" followed (within a few lines) by a +63 number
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

    // GCash date format: "Sep 10, 2026 3:54 PM" (no comma between year and time)
    private val DATE_GCASH_PATTERN = Regex(
        "([A-Za-z]{3,9}\\s+\\d{1,2}\\s*,\\s*\\d{4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)",
        RegexOption.IGNORE_CASE
    )

    // "- from ALFIE DYNE"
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

    // Returns true if the receipt represents money leaving the wallet (cash-out)
    private fun isOutgoing(cleanText: String): Boolean {
        // Explicit negative amount => outgoing
        val signed = AMOUNT_SIGNED_PATTERN.find(cleanText)
        if (signed != null) {
            val sign = signed.groupValues[1]
            if (sign == "-") return true
            if (sign == "+") return false
        }
        // Text hints
        if (cleanText.contains("Sent money", ignoreCase = true)) return true
        if (cleanText.contains("Received money", ignoreCase = true)) return false
        // Default: cash-in
        return false
    }

    //============================================================
    // MAIN PARSE
    //============================================================
    fun parseReceipt(text: String): OCRResult {
        val cleanText = text.replace("**", "").trim()
        val lines = cleanText.split("\n", "\r\n").map { it.trim() }

        var referenceNumber = ""
        var amount = 0.0
        var customerPhone = ""
        var customerName = ""
        var dateTime = ""
        var merchantName = "Maya"
        var transactionType = "cash-in"

        Log.d("EWalletParser2", "=== RAW TEXT ===")
        Log.d("EWalletParser2", cleanText)
        Log.d("EWalletParser2", "=== END RAW TEXT ===")

        //============================================================
        // 0. DETERMINE TRANSACTION TYPE FIRST
        //============================================================
        val outgoing = isOutgoing(cleanText)
        transactionType = if (outgoing) "cash-out" else "cash-in"
        Log.d("EWalletParser2", "Transaction type (early): $transactionType (outgoing=$outgoing)")

        //============================================================
        // 1. REFERENCE ID
        //============================================================
        val refNextMatch = REFERENCE_NEXT_LINE_PATTERN.find(cleanText)
        if (refNextMatch != null) {
            referenceNumber = refNextMatch.groupValues[1].replace(" ", "")
            Log.d("EWalletParser2", "✅ Ref (next line): $referenceNumber")
        }

        if (referenceNumber.isEmpty()) {
            val refSameMatch = REFERENCE_SAME_LINE_PATTERN.find(cleanText)
            if (refSameMatch != null) {
                referenceNumber = refSameMatch.groupValues[1].replace(" ", "")
                Log.d("EWalletParser2", "✅ Ref (same line): $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            for (i in lines.indices) {
                if (lines[i].contains("Reference", ignoreCase = true)) {
                    for (j in i + 1 until minOf(i + 10, lines.size)) {
                        val next = lines[j].trim()
                        if (next.isEmpty()) continue
                        if (isRefStopLine(next)) continue
                        if (next.matches(Regex("[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}\\s+[A-Za-z0-9]{4}"))) {
                            referenceNumber = next.replace(" ", "")
                            Log.d("EWalletParser2", "✅ Ref (line-walk): $referenceNumber")
                            break
                        }
                        // 13-digit continuous reference
                        val ref13 = REFERENCE_13_DIGIT_PATTERN.find(next)
                        if (ref13 != null) {
                            referenceNumber = ref13.groupValues[1]
                            Log.d("EWalletParser2", "✅ Ref (13-digit line-walk): $referenceNumber")
                            break
                        }
                    }
                    if (referenceNumber.isNotEmpty()) break
                }
            }
        }

        if (referenceNumber.isEmpty()) {
            val m = REFERENCE_FALLBACK_PATTERN.find(cleanText)
            if (m != null) {
                referenceNumber = m.groupValues[1].replace(" ", "")
                Log.d("EWalletParser2", "✅ Ref (global fallback): $referenceNumber")
            }
        }

        if (referenceNumber.isEmpty()) {
            val m13 = REFERENCE_13_DIGIT_PATTERN.find(cleanText)
            if (m13 != null) {
                referenceNumber = m13.groupValues[1]
                Log.d("EWalletParser2", "✅ Ref (13-digit global fallback): $referenceNumber")
            }
        }

        //============================================================
        // 2. AMOUNT
        //============================================================
        val amtMatch = AMOUNT_PATTERN.find(cleanText)
        if (amtMatch != null) {
            amount = parseAmount(amtMatch.groupValues[1])
            Log.d("EWalletParser2", "✅ Amount (P/₱): $amount")
        }

        if (amount == 0.0) {
            val missingDigit = AMOUNT_MISSING_DIGIT_PATTERN.find(cleanText)
            if (missingDigit != null) {
                val fraction = missingDigit.groupValues[1]
                val cents = missingDigit.groupValues[2]
                amount = parseAmount("1,$fraction.$cents")
                Log.d("EWalletParser2", "⚠️ Amount (OCR dropped leading 1): $amount")
            }
        }

        if (amount == 0.0) {
            val labeled = AMOUNT_LABELED_PATTERN.find(cleanText)
            if (labeled != null) {
                amount = parseAmount(labeled.groupValues[1])
                Log.d("EWalletParser2", "✅ Amount (labeled): $amount")
            }
        }

        //============================================================
        // 3. CUSTOMER NAME
        //============================================================
        val fromMatch = FROM_NAME_PATTERN.find(cleanText)
        if (fromMatch != null) {
            val name = fromMatch.groupValues[1].trim()
            if (name.length > 1 && !name.equals("money", true)) {
                customerName = name
                Log.d("EWalletParser2", "✅ Customer (from): $customerName")
            }
        }

        if (customerName.isEmpty()) {
            val sentTo = SENT_TO_NAME_PATTERN.find(cleanText)
            if (sentTo != null) {
                val name = sentTo.groupValues[1].trim()
                if (name.length > 1) {
                    customerName = name
                    Log.d("EWalletParser2", "✅ Customer (sent money to): $customerName")
                }
            }
        }

        if (customerName.isEmpty()) {
            val toMatch = TO_NAME_PATTERN.find(cleanText)
            if (toMatch != null) {
                val name = toMatch.groupValues[1].trim()
                if (name.length > 1) {
                    customerName = name
                    Log.d("EWalletParser2", "✅ Customer (to): $customerName")
                }
            }
        }

        //============================================================
        // 4. PHONE
        //   Transfer from X to Y:
        //     cash-out -> use FROM number
        //     cash-in  -> use TO number
        //   Otherwise fall back to My Wallet / generic patterns.
        //============================================================
        val tf = TRANSFER_FROM_TO_PATTERN.find(cleanText)
        if (tf != null) {
            val fromPhone = normalizePhone(tf.groupValues[1])
            val toPhone = normalizePhone(tf.groupValues[2])
            Log.d("EWalletParser2", "Transfer from/to: from=$fromPhone to=$toPhone")

            customerPhone = when {
                outgoing && isValidPhone(fromPhone) -> fromPhone
                !outgoing && isValidPhone(toPhone) -> toPhone
                isValidPhone(fromPhone) -> fromPhone
                isValidPhone(toPhone) -> toPhone
                else -> ""
            }
            if (customerPhone.isNotEmpty()) {
                Log.d("EWalletParser2", "✅ Phone (Transfer from/to, $transactionType): $customerPhone")
            }
        }

        // Maya-specific "My Wallet" block (cash-out)
        if (customerPhone.isEmpty() && transactionType == "cash-out") {
            val myWalletMatch = MY_WALLET_PHONE_PATTERN.find(cleanText)
            if (myWalletMatch != null) {
                val p = normalizePhone(myWalletMatch.groupValues[1])
                if (isValidPhone(p)) {
                    customerPhone = p
                    Log.d("EWalletParser2", "✅ Phone (My Wallet, cash-out): $customerPhone")
                }
            }
            if (customerPhone.isEmpty()) {
                for (i in lines.indices) {
                    if (lines[i].contains("My Wallet", ignoreCase = true)) {
                        for (j in i + 1 until minOf(i + 6, lines.size)) {
                            val next = lines[j].trim()
                            if (next.isEmpty()) continue
                            val ph = PHONE_PLUS_PATTERN.find(next) ?: PHONE_LOCAL_PATTERN.find(next)
                            if (ph != null) {
                                val p = normalizePhone(ph.groupValues[1])
                                if (isValidPhone(p)) {
                                    customerPhone = p
                                    Log.d("EWalletParser2", "✅ Phone (My Wallet line-walk, cash-out): $customerPhone")
                                    break
                                }
                            }
                        }
                        if (customerPhone.isNotEmpty()) break
                    }
                }
            }
        }

        // Generic fallback
        if (customerPhone.isEmpty()) {
            val phonePlus = PHONE_PLUS_PATTERN.find(cleanText)
            if (phonePlus != null) {
                val p = normalizePhone(phonePlus.groupValues[1])
                if (isValidPhone(p)) {
                    customerPhone = p
                    Log.d("EWalletParser2", "✅ Phone (+63 fallback): $customerPhone")
                }
            }
        }
        if (customerPhone.isEmpty()) {
            val phoneLocal = PHONE_LOCAL_PATTERN.find(cleanText)
            if (phoneLocal != null) {
                val p = normalizePhone(phoneLocal.groupValues[1])
                if (isValidPhone(p)) {
                    customerPhone = p
                    Log.d("EWalletParser2", "✅ Phone (local fallback): $customerPhone")
                }
            }
        }

        //============================================================
        // 5. DATE/TIME
        //============================================================
        val dateMatch = DATE_PATTERN.find(cleanText)
        if (dateMatch != null) {
            dateTime = dateMatch.groupValues[1].trim().replace(Regex("\\s+"), " ")
            dateTime = dateTime.replace(Regex("(\\d{1,2}),(?=\\d)"), "$1, ")
            Log.d("EWalletParser2", "✅ Date/time (with AM/PM): $dateTime")
        }
        if (dateTime.isEmpty()) {
            val date24 = DATE_24H_PATTERN.find(cleanText)
            if (date24 != null) {
                dateTime = date24.groupValues[1].trim().replace(Regex("\\s+"), " ")
                dateTime = dateTime.replace(Regex("(\\d{1,2}),(?=\\d)"), "$1, ")
                Log.d("EWalletParser2", "✅ Date/time (24h): $dateTime")
            }
        }
        if (dateTime.isEmpty()) {
            val dateGcash = DATE_GCASH_PATTERN.find(cleanText)
            if (dateGcash != null) {
                dateTime = dateGcash.groupValues[1].trim().replace(Regex("\\s+"), " ")
                Log.d("EWalletParser2", "✅ Date/time (GCash format): $dateTime")
            }
        }

        //============================================================
        // 6. RESULT
        //============================================================
        if (customerName.isEmpty()) customerName = "UnknownCustomer"

        val isSuccess = referenceNumber.isNotEmpty() || amount > 0

        Log.d("EWalletParser2", "=== PARSING RESULTS ===")
        Log.d("EWalletParser2", "Reference: $referenceNumber")
        Log.d("EWalletParser2", "Customer: $customerName")
        Log.d("EWalletParser2", "Phone: $customerPhone")
        Log.d("EWalletParser2", "Amount: $amount")
        Log.d("EWalletParser2", "Date/Time: $dateTime")
        Log.d("EWalletParser2", "Merchant: $merchantName")
        Log.d("EWalletParser2", "Type: $transactionType")
        Log.d("EWalletParser2", "Success: $isSuccess")
        Log.d("EWalletParser2", "===========================")

        return OCRResult(
            referenceNumber = referenceNumber,
            customerName = customerName,
            customerPhone = customerPhone,
            dateTime = dateTime,
            amount = amount,
            serviceFee = 0.0,
            merchantName = merchantName,
            transactionType = transactionType,
            rawText = cleanText,
            success = isSuccess
        )
    }
}