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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
        isDrawing = true
        currentPoints.clear()
        currentPoints.add(offset)
    }

    fun addPoint(offset: Offset) {
        if (isDrawing) currentPoints.add(offset)
    }

    fun endStroke() {
        isDrawing = false
        if (currentPoints.size >= 2) {
            paths.add(SignaturePath(currentPoints.toList()))
            hasSignature = true
            strokeVersion++
        }
        currentPoints.clear()
    }

    fun cancelStroke() {
        isDrawing = false
        currentPoints.clear()
    }

    fun clear() {
        paths.clear()
        currentPoints.clear()
        hasSignature = false
        strokeVersion++
    }

    fun updatePadSize(width: Float, height: Float) {
        padWidth = width
        padHeight = height
    }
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

    SignaturePadEffect(state, onSignatureChanged)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(350.dp)
            .background(ComposeColor.White, RoundedCornerShape(12.dp))
            .border(2.dp, ComposeColor(0xFF1A73E8), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset -> state.startStroke(offset) },
                    onDrag = { change, _ ->
                        change.consume()
                        state.addPoint(change.position)
                    },
                    onDragEnd = { state.endStroke() },
                    onDragCancel = { state.cancelStroke() }
                )
            }
    ) {
        SignatureCanvas(state)
        SignatureRetryButton(state, onClear)
        SignaturePlaceholder(state)
    }
}

// ============================================================
// EFFECT
// ============================================================

@Composable
private fun SignaturePadEffect(state: SignatureState, onSignatureChanged: (Bitmap?) -> Unit) {
    LaunchedEffect(state.strokeVersion, state.hasSignature) {
        if (!state.hasSignature) {
            onSignatureChanged(null)
        } else {
            onSignatureChanged(buildSignatureBitmap(state))
        }
    }
}

// ============================================================
// CANVAS
// ============================================================

@Composable
private fun SignatureCanvas(state: SignatureState) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        state.updatePadSize(size.width, size.height)
        val paint = createSignaturePaint()
        drawIntoCanvas { canvas ->
            state.paths.forEach { pathData ->
                drawSignaturePoints(canvas.nativeCanvas, pathData.points, paint, 1f, 1f)
            }
            drawSignaturePoints(canvas.nativeCanvas, state.currentPoints.toList(), paint, 1f, 1f)
        }
    }
}

// ============================================================
// RETRY BUTTON
// ============================================================

@Composable
private fun BoxScope.SignatureRetryButton(state: SignatureState, onClear: () -> Unit) {
    if (!state.isEmpty) {
        TextButton(
            onClick = {
                state.clear()
                onClear()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = "Retry Signature",
                tint = ComposeColor(0xFF1A73E8),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Retry",
                color = ComposeColor(0xFF1A73E8),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// ============================================================
// PLACEHOLDER
// ============================================================

@Composable
private fun BoxScope.SignaturePlaceholder(state: SignatureState) {
    if (state.isEmpty) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = null,
                    tint = ComposeColor.Gray,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Sign here",
                    color = ComposeColor.Gray,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium
                )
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
    strokeWidth = 3f
    isAntiAlias = true
    strokeJoin = Paint.Join.ROUND
    strokeCap = Paint.Cap.ROUND
}

private fun drawSignaturePoints(
    canvas: Canvas,
    points: List<Offset>,
    paint: Paint,
    scaleX: Float,
    scaleY: Float
) {
    when {
        points.size >= 2 -> {
            val path = Path()
            val scaled = points.map { Offset(it.x * scaleX, it.y * scaleY) }
            path.moveTo(scaled.first().x, scaled.first().y)
            for (i in 1 until scaled.size) {
                val prev = scaled[i - 1]
                val current = scaled[i]
                path.quadTo(prev.x, prev.y, (prev.x + current.x) / 2, (prev.y + current.y) / 2)
            }
            canvas.drawPath(path, paint)
        }
        points.size == 1 -> {
            val p = points.first()
            canvas.drawPoint(p.x * scaleX, p.y * scaleY, paint)
        }
    }
}

// ============================================================
// BITMAP GENERATION
// ============================================================

private fun buildSignatureBitmap(state: SignatureState): Bitmap? {
    return try {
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
        Log.e("SignaturePad", "Error creating bitmap: ${e.message}")
        null
    }
}

// ============================================================
// CROP HELPERS — flattened to eliminate deep nesting
// ============================================================

/**
 * Holds the bounding box of non-white pixels, or null if the bitmap is blank.
 */
private data class PixelBounds(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int
)

/**
 * Scans the bitmap row by row using a single loop per row via the row-scan
 * helper. Nesting depth is reduced from 4 to 2.
 */
private fun computePixelBounds(bitmap: Bitmap): PixelBounds? {
    var minX = bitmap.width
    var maxX = 0
    var minY = bitmap.height
    var maxY = 0
    var hasPixel = false

    for (y in 0 until bitmap.height) {
        val rowResult = scanRow(bitmap, y, minX, maxX) ?: continue
        hasPixel = true
        if (rowResult.first < minX) minX = rowResult.first
        if (rowResult.second > maxX) maxX = rowResult.second
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    return if (hasPixel) PixelBounds(minX, minY, maxX, maxY) else null
}

/**
 * Scans a single row and returns (minX, maxX) for non-white pixels,
 * or null if the entire row is white.
 */
private fun scanRow(bitmap: Bitmap, y: Int, currentMinX: Int, currentMaxX: Int): Pair<Int, Int>? {
    var rowMinX = currentMinX
    var rowMaxX = currentMaxX
    var foundInRow = false

    for (x in 0 until bitmap.width) {
        val pixel = bitmap.getPixel(x, y)
        val brightness =
            (((pixel shr 16) and 0xFF) + ((pixel shr 8) and 0xFF) + (pixel and 0xFF)) / 3
        if (brightness < 230) {
            foundInRow = true
            if (x < rowMinX) rowMinX = x
            if (x > rowMaxX) rowMaxX = x
        }
    }

    return if (foundInRow) rowMinX to rowMaxX else null
}

private fun cropSignatureBitmap(bitmap: Bitmap): Bitmap {
    val bounds = computePixelBounds(bitmap) ?: return bitmap

    val padding = 20
    val cropLeft = maxOf(0, bounds.minX - padding)
    val cropTop = maxOf(0, bounds.minY - padding)
    val cropRight = minOf(bitmap.width - 1, bounds.maxX + padding)
    val cropBottom = minOf(bitmap.height - 1, bounds.maxY + padding)

    if (cropRight <= cropLeft || cropBottom <= cropTop) return bitmap

    return Bitmap.createBitmap(
        bitmap,
        cropLeft,
        cropTop,
        cropRight - cropLeft + 1,
        cropBottom - cropTop + 1
    )
}

// ============================================================
// DATA
// ============================================================

data class SignaturePath(val points: List<Offset>)