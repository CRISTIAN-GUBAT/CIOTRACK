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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SignaturePad(
    modifier: Modifier = Modifier,
    customerName: String = "",
    onSignatureChanged: (Bitmap?) -> Unit = {},
    onClear: () -> Unit = {}
) {
    val paths = remember { mutableStateListOf<SignaturePath>() }
    val currentPoints = remember { mutableStateListOf<Offset>() }

    var isDrawing by remember { mutableStateOf(false) }
    var hasSignature by remember { mutableStateOf(false) }

    var strokeVersion by remember { mutableStateOf(0) }

    var padWidth by remember { mutableStateOf(0f) }
    var padHeight by remember { mutableStateOf(0f) }

    val signatureStrokeWidth = 3f

    fun cropSignatureBitmap(bitmap: Bitmap): Bitmap {
        val bmpWidth = bitmap.width
        val bmpHeight = bitmap.height

        var minX = bmpWidth
        var maxX = 0
        var minY = bmpHeight
        var maxY = 0
        var hasPixel = false

        for (y in 0 until bmpHeight) {
            for (x in 0 until bmpWidth) {
                val pixel = bitmap.getPixel(x, y)
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                val brightness = (red + green + blue) / 3

                if (brightness < 230) {
                    hasPixel = true
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (!hasPixel) return bitmap

        val padding = 20
        val cropLeft = maxOf(0, minX - padding)
        val cropTop = maxOf(0, minY - padding)
        val cropRight = minOf(bmpWidth - 1, maxX + padding)
        val cropBottom = minOf(bmpHeight - 1, maxY + padding)

        if (cropRight <= cropLeft || cropBottom <= cropTop) return bitmap

        return Bitmap.createBitmap(
            bitmap,
            cropLeft,
            cropTop,
            cropRight - cropLeft + 1,
            cropBottom - cropTop + 1
        )
    }

    fun getSignatureBitmap(): Bitmap? {
        return try {
            val safeW = if (padWidth > 0f) padWidth else 600f
            val safeH = if (padHeight > 0f) padHeight else 300f

            val width = 800
            val height = ((safeH / safeW) * width).toInt().coerceAtLeast(200)

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(android.graphics.Color.WHITE)

            val paint = Paint().apply {
                color = android.graphics.Color.BLACK
                style = Paint.Style.STROKE
                this.strokeWidth = signatureStrokeWidth
                isAntiAlias = true
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }

            val scaleX = width.toFloat() / safeW
            val scaleY = height.toFloat() / safeH

            paths.forEach { pathData ->
                val points = pathData.points
                if (points.size >= 2) {
                    val tempPath = Path()
                    val scaledPoints = points.map { Offset(it.x * scaleX, it.y * scaleY) }
                    tempPath.moveTo(scaledPoints.first().x, scaledPoints.first().y)
                    for (i in 1 until scaledPoints.size) {
                        val prev = scaledPoints[i - 1]
                        val current = scaledPoints[i]
                        val midX = (prev.x + current.x) / 2
                        val midY = (prev.y + current.y) / 2
                        tempPath.quadTo(prev.x, prev.y, midX, midY)
                    }
                    canvas.drawPath(tempPath, paint)
                } else if (points.size == 1) {
                    val p = points.first()
                    canvas.drawPoint(p.x * scaleX, p.y * scaleY, paint)
                }
            }

            if (currentPoints.size >= 2) {
                val tempPath = Path()
                val scaledPoints = currentPoints.map { Offset(it.x * scaleX, it.y * scaleY) }
                tempPath.moveTo(scaledPoints.first().x, scaledPoints.first().y)
                for (i in 1 until scaledPoints.size) {
                    val prev = scaledPoints[i - 1]
                    val current = scaledPoints[i]
                    val midX = (prev.x + current.x) / 2
                    val midY = (prev.y + current.y) / 2
                    tempPath.quadTo(prev.x, prev.y, midX, midY)
                }
                canvas.drawPath(tempPath, paint)
            }

            if (paths.isNotEmpty() || currentPoints.isNotEmpty()) {
                cropSignatureBitmap(bitmap)
            } else {
                bitmap
            }
        } catch (e: Throwable) { // ✅ Changed from Exception to Throwable
            Log.e("SignaturePad", "Error creating bitmap: ${e.message}")
            null
        }
    }

    LaunchedEffect(strokeVersion, hasSignature) {
        if (!hasSignature) {
            onSignatureChanged(null)
        } else {
            onSignatureChanged(getSignatureBitmap())
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(350.dp)
            .background(
                androidx.compose.ui.graphics.Color.White,
                RoundedCornerShape(12.dp)
            )
            .border(
                width = 2.dp,
                color = androidx.compose.ui.graphics.Color(0xFF1A73E8),
                shape = RoundedCornerShape(12.dp)
            )
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        isDrawing = true
                        currentPoints.clear()
                        currentPoints.add(offset)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (isDrawing) {
                            currentPoints.add(change.position)
                        }
                    },
                    onDragEnd = {
                        isDrawing = false
                        if (currentPoints.size >= 2) {
                            paths.add(SignaturePath(currentPoints.toList()))
                            hasSignature = true
                            strokeVersion++
                        }
                        currentPoints.clear()
                    },
                    onDragCancel = {
                        isDrawing = false
                        currentPoints.clear()
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(350.dp)) {
            padWidth = size.width
            padHeight = size.height

            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.BLACK
                style = android.graphics.Paint.Style.STROKE
                this.strokeWidth = signatureStrokeWidth
                isAntiAlias = true
                strokeJoin = android.graphics.Paint.Join.ROUND
                strokeCap = android.graphics.Paint.Cap.ROUND
            }

            drawIntoCanvas { canvas ->
                paths.forEach { pathData ->
                    val points = pathData.points
                    if (points.size >= 2) {
                        val path = Path()
                        path.moveTo(points.first().x, points.first().y)
                        for (i in 1 until points.size) {
                            val prev = points[i - 1]
                            val current = points[i]
                            val midX = (prev.x + current.x) / 2
                            val midY = (prev.y + current.y) / 2
                            path.quadTo(prev.x, prev.y, midX, midY)
                        }
                        canvas.nativeCanvas.drawPath(path, paint)
                    } else if (points.size == 1) {
                        canvas.nativeCanvas.drawPoint(
                            points.first().x,
                            points.first().y,
                            paint
                        )
                    }
                }

                if (currentPoints.size >= 2) {
                    val path = Path()
                    path.moveTo(currentPoints.first().x, currentPoints.first().y)
                    for (i in 1 until currentPoints.size) {
                        val prev = currentPoints[i - 1]
                        val current = currentPoints[i]
                        val midX = (prev.x + current.x) / 2
                        val midY = (prev.y + current.y) / 2
                        path.quadTo(prev.x, prev.y, midX, midY)
                    }
                    canvas.nativeCanvas.drawPath(path, paint)
                } else if (currentPoints.size == 1) {
                    canvas.nativeCanvas.drawPoint(
                        currentPoints.first().x,
                        currentPoints.first().y,
                        paint
                    )
                }
            }
        }

        // Retry button
        if (paths.isNotEmpty() || currentPoints.isNotEmpty()) {
            TextButton(
                onClick = {
                    paths.clear()
                    currentPoints.clear()
                    hasSignature = false
                    strokeVersion++
                    onClear()
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Retry Signature",
                    tint = androidx.compose.ui.graphics.Color(0xFF1A73E8),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Retry",
                    color = androidx.compose.ui.graphics.Color(0xFF1A73E8),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Placeholder
        if (paths.isEmpty() && currentPoints.isEmpty()) {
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
                        tint = androidx.compose.ui.graphics.Color.Gray,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Sign here",
                        color = androidx.compose.ui.graphics.Color.Gray,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

data class SignaturePath(
    val points: List<Offset>
)