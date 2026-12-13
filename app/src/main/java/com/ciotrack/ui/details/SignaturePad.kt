package com.ciotrack.ui.details

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================
// STATE HOLDER
// ============================================================

class SignatureState internal constructor() {
    internal val paths: SnapshotStateList<SignaturePath> = mutableStateListOf()
    internal val currentPoints: SnapshotStateList<Offset> = mutableStateListOf()
    internal var isDrawing: Boolean by mutableStateOf(false)
    internal var hasSignature: Boolean by mutableStateOf(false)
    internal var strokeVersion: Int by mutableStateOf(0)
    internal var padWidth: Float by mutableStateOf(0f)
    internal var padHeight: Float by mutableStateOf(0f)

    val isEmpty: Boolean get() = paths.isEmpty() && currentPoints.isEmpty()

    fun startStroke(offset: Offset) {
        isDrawing = true; currentPoints.clear(); currentPoints.add(offset)
    }
    fun addPoint(offset: Offset) { if (isDrawing) currentPoints.add(offset) }
    fun endStroke() {
        isDrawing = false
        if (currentPoints.size >= 2) {
            paths.add(SignaturePath(currentPoints.toList()))
            hasSignature = true; strokeVersion++
        }
        currentPoints.clear()
    }
    fun cancelStroke() { isDrawing = false; currentPoints.clear() }
    fun clear() {
        paths.clear(); currentPoints.clear(); hasSignature = false; strokeVersion++
    }
    fun updatePadSize(width: Float, height: Float) { padWidth = width; padHeight = height }
}

@Composable
fun rememberSignatureState(): SignatureState = remember { SignatureState() }

// ============================================================
// MAIN COMPOSABLE
// ============================================================

@Composable
fun SignaturePad(
    modifier: Modifier = Modifier,
    customerName: String = "",
    onSignatureChanged: (Bitmap?) -> Unit = {},
    onClear: () -> Unit = {}
) {
    val state = rememberSignatureState()
    LaunchedEffect(state.strokeVersion, state.hasSignature) {
        if (!state.hasSignature) onSignatureChanged(null)
        else onSignatureChanged(buildSignatureBitmap(state))
    }

    Box(
        modifier = modifier.fillMaxWidth().height(350.dp)
            .background(ComposeColor.White, RoundedCornerShape(12.dp))
            .border(2.dp, ComposeColor(0xFF1A73E8), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { state.startStroke(it) },
                    onDrag = { change, _ -> change.consume(); state.addPoint(change.position) },
                    onDragEnd = { state.endStroke() },
                    onDragCancel = { state.cancelStroke() }
                )
            }
    ) {
        // Canvas
        Canvas(Modifier.fillMaxSize()) {
            state.updatePadSize(size.width, size.height)
            val paint = createSignaturePaint()
            drawIntoCanvas { canvas ->
                state.paths.forEach { drawSignaturePoints(canvas.nativeCanvas, it.points, paint, 1f, 1f) }
                drawSignaturePoints(canvas.nativeCanvas, state.currentPoints.toList(), paint, 1f, 1f)
            }
        }

        SignatureOverlay(state, onClear)
    }
}

@Composable
private fun BoxScope.SignatureOverlay(state: SignatureState, onClear: () -> Unit) {
    if (!state.isEmpty) {
        TextButton(
            onClick = { state.clear(); onClear() },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
        ) {
            Icon(Icons.Default.Refresh, "Retry Signature", tint = ComposeColor(0xFF1A73E8), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Retry", color = ComposeColor(0xFF1A73E8), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    } else {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center).padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Edit, null, tint = ComposeColor.Gray, modifier = Modifier.size(22.dp))
                Text("Sign here", color = ComposeColor.Gray, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

// ============================================================
// DRAWING HELPERS
// ============================================================

private fun createSignaturePaint(): Paint = Paint().apply {
    color = android.graphics.Color.BLACK
    style = Paint.Style.STROKE
    strokeWidth = 3f; isAntiAlias = true
    strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
}

private fun drawSignaturePoints(canvas: Canvas, points: List<Offset>, paint: Paint, scaleX: Float, scaleY: Float) {
    when {
        points.size >= 2 -> {
            val path = Path()
            val scaled = points.map { Offset(it.x * scaleX, it.y * scaleY) }
            path.moveTo(scaled.first().x, scaled.first().y)
            for (i in 1 until scaled.size) {
                val prev = scaled[i - 1]; val current = scaled[i]
                path.quadTo(prev.x, prev.y, (prev.x + current.x) / 2, (prev.y + current.y) / 2)
            }
            canvas.drawPath(path, paint)
        }
        points.size == 1 -> {
            val p = points.first(); canvas.drawPoint(p.x * scaleX, p.y * scaleY, paint)
        }
    }
}

// ============================================================
// BITMAP + CROP
// ============================================================

private fun buildSignatureBitmap(state: SignatureState): Bitmap? = try {
    val safeW = if (state.padWidth > 0f) state.padWidth else 600f
    val safeH = if (state.padHeight > 0f) state.padHeight else 300f
    val width = 800
    val height = ((safeH / safeW) * width).toInt().coerceAtLeast(200)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap).apply { drawColor(android.graphics.Color.WHITE) }
    val paint = createSignaturePaint()
    val scaleX = width.toFloat() / safeW
    val scaleY = height.toFloat() / safeH
    state.paths.forEach { drawSignaturePoints(canvas, it.points, paint, scaleX, scaleY) }
    drawSignaturePoints(canvas, state.currentPoints.toList(), paint, scaleX, scaleY)
    if (state.isEmpty) bitmap else cropSignatureBitmap(bitmap)
} catch (e: IllegalArgumentException) {
    Log.e("SignaturePad", "Error creating bitmap: ${e.message}"); null
}

private data class PixelBounds(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int)

// ============================================================
// ✅ FIX: flattened findInkBoundsInBitmap — was 4 levels deep
// ============================================================

private data class RowInk(val minX: Int, val maxX: Int)

/** Returns the horizontal ink bounds of a single row, or null if no ink found. */
private fun scanRowForInk(bitmap: Bitmap, y: Int): RowInk? {
    var rowMinX = bitmap.width
    var rowMaxX = 0
    var found = false
    for (x in 0 until bitmap.width) {
        val pixel = bitmap.getPixel(x, y)
        val brightness = (((pixel shr 16) and 0xFF) + ((pixel shr 8) and 0xFF) + (pixel and 0xFF)) / 3
        if (brightness >= 230) continue
        found = true
        if (x < rowMinX) rowMinX = x
        if (x > rowMaxX) rowMaxX = x
    }
    return if (found) RowInk(rowMinX, rowMaxX) else null
}

/** Merges a row's ink bounds into the running overall bounds. */
private fun mergeBounds(current: PixelBounds?, row: RowInk, y: Int): PixelBounds {
    return if (current == null) {
        PixelBounds(row.minX, y, row.maxX, y)
    } else {
        PixelBounds(
            minOf(current.minX, row.minX),
            minOf(current.minY, y),
            maxOf(current.maxX, row.maxX),
            maxOf(current.maxY, y)
        )
    }
}

private fun findInkBoundsInBitmap(bitmap: Bitmap): PixelBounds? {
    var bounds: PixelBounds? = null
    for (y in 0 until bitmap.height) {
        val row = scanRowForInk(bitmap, y) ?: continue
        bounds = mergeBounds(bounds, row, y)
    }
    return bounds
}

private fun cropSignatureBitmap(bitmap: Bitmap): Bitmap {
    val bounds = findInkBoundsInBitmap(bitmap) ?: return bitmap
    val padding = 20
    val cropLeft = maxOf(0, bounds.minX - padding)
    val cropTop = maxOf(0, bounds.minY - padding)
    val cropRight = minOf(bitmap.width - 1, bounds.maxX + padding)
    val cropBottom = minOf(bitmap.height - 1, bounds.maxY + padding)
    if (cropRight <= cropLeft || cropBottom <= cropTop) return bitmap
    return Bitmap.createBitmap(bitmap, cropLeft, cropTop, cropRight - cropLeft + 1, cropBottom - cropTop + 1)
}

// ============================================================
// DATA
// ============================================================

data class SignaturePath(val points: List<Offset>)