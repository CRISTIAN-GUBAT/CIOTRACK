package com.ciotrack.ui.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.content.res.Resources
import android.util.Log
import com.ciotrack.R
import com.ciotrack.data.models.TransactionResponse
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ReportPdfGenerator {
    private const val PW = 595f; private const val PH = 842f
    private const val XS = 40f; private const val XE = PW - 40f
    private const val CX = PW / 2

    data class TotalsData(val total: Double, val fees: Double, val count: Int)
    data class HeaderData(val canvas: Canvas, val logo: Bitmap?, val storeName: String,
                          val startDate: Date?, val endDate: Date?, val count: Int)
    data class HeaderPaints(val paints: PdfPaints)

    fun generate(context: Context, transactions: List<TransactionResponse>,
                 storeName: String, startDate: Date?, endDate: Date?): File? =
        try { buildPdf(context, transactions, storeName, startDate, endDate) }
        catch (e: IOException) { Log.e("ReportPdfGenerator", "IO: ${e.message}", e); null }
        catch (e: IllegalStateException) { Log.e("ReportPdfGenerator", "State: ${e.message}", e); null }
        catch (e: IllegalArgumentException) { Log.e("ReportPdfGenerator", "Arg: ${e.message}", e); null }

    private fun buildPdf(context: Context, txs: List<TransactionResponse>,
                         storeName: String, startDate: Date?, endDate: Date?): File? {
        val doc = PdfDocument()
        val logo = try {
            BitmapFactory.decodeResource(context.resources, R.drawable.lightlogo)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.logo)
        } catch (_: Resources.NotFoundException) { null }
        val p = PdfPaints()
        val cashIn = txs.filter { it.transaction_type == "cash-in" }.sumOf { it.amount }
        val cashOut = txs.filter { it.transaction_type == "cash-out" }.sumOf { it.amount }
        val totals = TotalsData(cashIn + cashOut, txs.sumOf { it.service_fee }, txs.size)
        var pageIdx = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
        var canvas = page.canvas
        var y = drawHeader(HeaderData(canvas, logo, storeName, startDate, endDate, totals.count), HeaderPaints(p))
        y = drawTableHeader(canvas, y, p, false)
        var rowIdx = 0
        for (t in txs) {
            if (y > PH - 150) {
                doc.finishPage(page); pageIdx++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
                canvas = page.canvas; y = drawTableHeader(canvas, 40f, p, true); rowIdx = 0
            }
            drawRow(canvas, y, rowIdx, t, p); y += 22f; rowIdx++
        }
        y += 30f
        if (y > PH - 180) {
            doc.finishPage(page); pageIdx++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), pageIdx).create())
            canvas = page.canvas; y = 60f
        }
        y = drawTotals(canvas, y, totals, p)
        y = drawSignature(canvas, y, p)
        drawFooter(canvas, pageIdx, p)
        doc.finishPage(page); doc.close()
        return savePdf(context, doc)
    }

    private fun drawHeader(data: HeaderData, paints: HeaderPaints): Float {
        val c = data.canvas; val p = paints.paints
        var y = 40f
        c.drawRect(XS, y - 15f, XE, y - 8f, p.accentBar)
        c.drawRect(XS, y - 8f, XE, y + 145f, p.headerBg)
        c.drawRect(XS, y - 8f, XE, y + 145f, p.headerBorder)
        var top = y + 28f
        data.logo?.let { bmp ->
            val a = bmp.width.toFloat() / bmp.height.toFloat()
            var w = 140f; var h = w / a
            if (h > 50f) { h = 50f; w = h * a }
            c.drawBitmap(bmp, null, RectF(CX - w / 2, y + 8f, CX + w / 2, y + 8f + h), null)
            top = y + 8f + h + 22f
        }
        c.drawText(data.storeName, CX, top, p.storeName)
        c.drawLine(XS + 40f, top + 17f, XE - 40f, top + 17f, p.divider)
        c.drawText("TRANSACTION REPORT", CX, top + 42f, p.reportTitle)
        val df = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
        val tf = SimpleDateFormat("hh:mm a", Locale.getDefault())
        val dateStr = when {
            data.startDate != null && data.endDate != null -> "${df.format(data.startDate)}  -  ${df.format(data.endDate)}"
            data.startDate != null -> "From ${df.format(data.startDate)}"
            data.endDate != null -> "Until ${df.format(data.endDate)}"
            else -> "${df.format(Date())}  |  ${tf.format(Date())}"
        }
        c.drawText(dateStr, CX, top + 62f, p.subtitle)
        y = top + 92f
        c.drawText("TRANSACTION LIST (${data.count})", XS, y, p.sectionTitle)
        y += 15f; c.drawLine(XS, y, XE, y, p.divider); y += 15f
        return y
    }

    private fun drawTableHeader(c: Canvas, y: Float, p: PdfPaints, continued: Boolean): Float {
        var top = y
        if (continued) {
            c.drawText("TRANSACTION LIST (continued)", XS, top, p.continuedTitle)
            top += 15f; c.drawLine(XS, top, XE, top, p.divider); top += 12f
        }
        c.drawRect(XS, top, XE, top + 28f, p.tableHeaderBg)
        val ty = top + 19f
        c.drawText("#", XS + 5f, ty, p.headerText)
        c.drawText("Reference", XS + 45f, ty, p.headerText)
        c.drawText("Customer", XS + 155f, ty, p.headerText)
        c.drawText("Amount", XS + 280f, ty, p.headerText)
        c.drawText("Fee", XS + 390f, ty, p.headerText)
        c.drawText("Status", XS + 470f, ty, p.headerText)
        return top + 28f
    }

    private fun drawRow(c: Canvas, y: Float, idx: Int, t: TransactionResponse, p: PdfPaints) {
        c.drawRect(XS, y, XS + 515f, y + 22f, if (idx % 2 == 0) p.rowAlt else p.rowNormal)
        p.body.textSize = 9f; p.bodyBold.textSize = 9f
        c.drawText("${idx + 1}", XS + 5f, y + 15f, p.body)
        c.drawText(t.reference_number.take(14), XS + 45f, y + 15f, p.bodyBold)
        c.drawText(t.customer_name?.take(15) ?: "Unknown", XS + 155f, y + 15f, p.body)
        val cf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        p.amount.color = if (t.transaction_type == "cash-in") Color.rgb(40, 167, 69) else Color.rgb(230, 81, 0)
        p.amount.textSize = 9f
        c.drawText(cf.format(t.amount), XS + 280f, y + 15f, p.amount)
        c.drawText(if (t.service_fee > 0) cf.format(t.service_fee) else "—", XS + 390f, y + 15f, p.body)
        p.status.color = when (t.status.lowercase()) {
            "completed" -> Color.rgb(40, 167, 69); "pending" -> Color.rgb(255, 193, 7)
            "failed" -> Color.rgb(220, 53, 69); else -> Color.GRAY
        }
        p.status.textSize = 9f
        c.drawText(if (t.transaction_type == "cash-in") "Cash In" else "Cash Out", XS + 470f, y + 15f, p.status)
        c.drawRect(XS, y, XS + 515f, y + 22f, p.border)
    }

    private fun drawTotals(c: Canvas, startY: Float, totals: TotalsData, p: PdfPaints): Float {
        var y = startY
        c.drawLine(XS, y, XE, y, p.totalsLine); y += 25f
        c.drawText("TOTALS:", XS, y, p.totalsTitle); y += 30f
        val cf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
        c.drawText("Total Amount:  ${cf.format(totals.total)}", XS, y, p.totalsText); y += 25f
        c.drawText("Total Fees:    ${cf.format(totals.fees)}", XS, y, p.totalsText); y += 25f
        c.drawText("Total Transactions:  ${totals.count}", XS, y, p.totalsText); y += 60f
        return y
    }

    private fun drawSignature(c: Canvas, startY: Float, p: PdfPaints): Float {
        var y = startY
        val lx = XS + 20f; val rx = lx + 180f
        c.drawLine(lx, y, rx, y, p.signatureLine)
        c.drawText("Signature", (lx + rx) / 2, y + 18f, p.signatureLabel)
        y += 50f; return y
    }

    private fun drawFooter(c: Canvas, page: Int, p: PdfPaints) {
        c.drawText("Generated by CIOTRACK v1.0.0", XS, PH - 30f, p.footer)
        p.footer.textAlign = Paint.Align.RIGHT
        c.drawText("Page $page", XE, PH - 30f, p.footer)
        p.footer.textAlign = Paint.Align.LEFT
    }

    private fun savePdf(context: Context, doc: PdfDocument): File? {
        val fn = "Transaction_Report_${System.currentTimeMillis()}.pdf"
        val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.cacheDir
        else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS) ?: context.cacheDir
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fn)
        return try { FileOutputStream(file).use { doc.writeTo(it) }; file }
        catch (e: IOException) { Log.e("ReportPdfGenerator", "Save failed: ${e.message}", e); null }
    }
}

internal class PdfPaints {
    fun pt(c: Int, s: Float, b: Boolean = false) = Paint().apply { color = c; textSize = s; isFakeBoldText = b }
    fun fl(c: Int) = Paint().apply { color = c; style = Paint.Style.FILL }
    fun st(c: Int, w: Float) = Paint().apply { color = c; strokeWidth = w; style = Paint.Style.STROKE }
    val storeName = pt(Color.rgb(26, 35, 126), 20f, true).apply { textAlign = Paint.Align.CENTER }
    val subtitle = pt(Color.rgb(80, 80, 80), 11f).apply { textAlign = Paint.Align.CENTER }
    val headerText = pt(Color.WHITE, 10f, true)
    val body = pt(Color.BLACK, 10f)
    val bodyBold = pt(Color.BLACK, 10f, true)
    val reportTitle = pt(Color.rgb(26, 115, 232), 16f, true).apply { textAlign = Paint.Align.CENTER }
    val sectionTitle = pt(Color.rgb(26, 115, 232), 14f, true)
    val continuedTitle = pt(Color.rgb(26, 115, 232), 13f, true)
    val totalsTitle = pt(Color.rgb(26, 115, 232), 14f, true)
    val totalsText = pt(Color.BLACK, 12f, true)
    val signatureLabel = pt(Color.BLACK, 11f).apply { textAlign = Paint.Align.CENTER }
    val footer = pt(Color.GRAY, 8f)
    val amount = pt(Color.BLACK, 9f, true)
    val status = pt(Color.BLACK, 9f, true)
    val headerBg = fl(Color.WHITE)
    val headerBorder = st(Color.rgb(26, 115, 232), 1.5f)
    val accentBar = fl(Color.rgb(26, 115, 232))
    val tableHeaderBg = fl(Color.rgb(26, 115, 232))
    val divider = pt(Color.rgb(200, 200, 200), 1f).apply { alpha = 120 }
    val rowAlt = fl(Color.rgb(248, 249, 250))
    val rowNormal = fl(Color.WHITE)
    val border = st(Color.rgb(200, 200, 200), 0.5f)
    val totalsLine = pt(Color.rgb(26, 115, 232), 2f)
    val signatureLine = pt(Color.BLACK, 1.5f)
}