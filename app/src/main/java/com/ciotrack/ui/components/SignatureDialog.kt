package com.ciotrack.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Base64
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.*

@Composable
fun SignatureDialog(
    customerName: String,
    amount: Double,
    serviceFee: Double,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onSkip: () -> Unit = {}  // ✅ NEW: Skip signature option
) {
    val context = LocalContext.current

    val path = remember { androidx.compose.ui.graphics.Path() }
    var isSigned by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var isComplete by remember { mutableStateOf(false) }
    var signatureError by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = {
            if (!isProcessing && !isComplete) onDismiss()
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = when {
                        isComplete -> Color(0xFF4CAF50).copy(alpha = 0.1f)
                        isSigned -> Color(0xFFFF9800).copy(alpha = 0.1f)
                        else -> Color(0xFF1A73E8).copy(alpha = 0.1f)
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            when {
                                isComplete -> "✅"
                                isSigned -> "✍️"
                                else -> "✍️"
                            },
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                }
                Column {
                    Text(
                        when {
                            isComplete -> "✅ Signature Saved!"
                            isSigned -> "Signature Captured"
                            else -> "Customer Signature"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            isComplete -> Color(0xFF2E7D32)
                            isSigned -> Color(0xFFE65100)
                            else -> Color(0xFF1A237E)
                        }
                    )
                    Text(
                        when {
                            isComplete -> "Signature will be saved to this transaction"
                            isSigned -> "Click 'Save Signature' to confirm"
                            else -> "Optional - Sign to confirm this transaction"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Transaction Summary
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = when {
                            isComplete -> Color(0xFFE8F5E9)
                            isSigned -> Color(0xFFFFF3E0)
                            else -> Color(0xFFE3F2FD)
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "Transaction Summary",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                isComplete -> Color(0xFF2E7D32)
                                isSigned -> Color(0xFFE65100)
                                else -> Color(0xFF1A73E8)
                            }
                        )
                        DetailRow("Customer", customerName)
                        DetailRow("Amount", "₱${String.format(Locale.US, "%,.2f", amount)}")
                        DetailRow("Service Fee", "₱${String.format(Locale.US, "%,.2f", serviceFee)}")
                        DetailRow("Total", "₱${String.format(Locale.US, "%,.2f", amount + serviceFee)}")
                    }
                }

                // ✅ SIGNATURE CANVAS
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .background(Color.White)
                        .pointerInput(Unit) {
                            if (!isComplete && !isProcessing) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        if (!isComplete && !isProcessing) {
                                            isSigned = true
                                            signatureError = null
                                            path.moveTo(offset.x, offset.y)
                                            Log.d("SignatureDialog", "✅ Drag start at (${offset.x}, ${offset.y})")
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        if (!isComplete && !isProcessing && isSigned) {
                                            change.consume()
                                            val position = change.position
                                            path.lineTo(position.x, position.y)
                                            Log.d("SignatureDialog", "✏️ Drawing at (${position.x}, ${position.y})")
                                        }
                                    },
                                    onDragEnd = {
                                        Log.d("SignatureDialog", "✅ Drag ended")
                                    },
                                    onDragCancel = {
                                        Log.d("SignatureDialog", "❌ Drag cancelled")
                                    }
                                )

                                detectTapGestures(
                                    onTap = { offset ->
                                        if (!isComplete && !isProcessing) {
                                            isSigned = true
                                            signatureError = null
                                            path.moveTo(offset.x, offset.y)
                                            path.lineTo(offset.x + 2f, offset.y + 2f)
                                            Log.d("SignatureDialog", "✅ Tap at (${offset.x}, ${offset.y})")
                                        }
                                    }
                                )
                            }
                        }
                ) {
                    // Draw the path
                    Canvas(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        drawPath(
                            path = path,
                            color = Color.Black,
                            style = Stroke(
                                width = 6f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }

                    // Signature line
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(Color(0xFFBDBDBD))
                            .padding(horizontal = 20.dp)
                            .align(Alignment.BottomCenter)
                            .offset(y = (-20).dp)
                    )

                    // Hint text
                    if (!isSigned && !isComplete) {
                        Text(
                            "✍️ Drag your finger to sign here",
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(bottom = 40.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFBDBDBD),
                            fontWeight = FontWeight.Normal
                        )
                    }
                }

                // ✅ Clear button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when {
                            isComplete -> "✅ Signature saved!"
                            isSigned -> "✍️ Signed"
                            else -> "Drag to sign above the line"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            isComplete -> Color(0xFF4CAF50)
                            isSigned -> Color(0xFFE65100)
                            else -> Color.Gray
                        },
                        fontWeight = if (isSigned || isComplete) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isComplete && isSigned) {
                        TextButton(
                            onClick = {
                                path.reset()
                                isSigned = false
                                signatureError = null
                            }
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Clear",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear", color = Color.Red)
                        }
                    }
                }

                // Status / Error messages
                when {
                    isComplete -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4CAF50)
                            )
                            Text(
                                "✅ Signature saved successfully!",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF2E7D32),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    isProcessing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color(0xFF1A73E8),
                                strokeWidth = 2.dp
                            )
                            Text(
                                "Saving signature...",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF1A73E8),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    signatureError != null -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color(0xFFDC3545),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                signatureError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFDC3545)
                            )
                        }
                    }
                    isSigned -> {
                        Text(
                            "✅ Signature captured! Click 'Save Signature' to confirm.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE65100),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    else -> {
                        Text(
                            "✍️ Optional - Sign above the line to confirm",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF9800),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Text(
                    "By signing, you confirm that the above transaction is correct.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        },
        confirmButton = {
            // ✅ Save Signature Button
            Button(
                onClick = {
                    if (isSigned && !isProcessing && !isComplete) {
                        isProcessing = true
                        signatureError = null

                        coroutineScope.launch(Dispatchers.IO) {
                            try {
                                val base64 = pathToBase64Clean(path)
                                Log.d("SignatureDialog", "✅ Base64 generated, length: ${base64.length}")

                                if (base64.isNotEmpty()) {
                                    val decoded = Base64.decode(base64, Base64.DEFAULT)
                                    Log.d("SignatureDialog", "✅ Base64 size: ${decoded.size} bytes")

                                    // Compress if too large
                                    var finalBase64 = base64
                                    if (decoded.size > 80000) {
                                        Log.w("SignatureDialog", "⚠️ Too large (${decoded.size} bytes), compressing...")
                                        finalBase64 = pathToBase64CleanCompressed(path)
                                        val compressedDecoded = Base64.decode(finalBase64, Base64.DEFAULT)
                                        Log.d("SignatureDialog", "Compressed size: ${compressedDecoded.size} bytes")
                                    }

                                    withContext(Dispatchers.Main) {
                                        isComplete = true
                                        isProcessing = false
                                        onConfirm(finalBase64)
                                    }
                                } else {
                                    withContext(Dispatchers.Main) {
                                        isProcessing = false
                                        signatureError = "Failed to generate signature"
                                        Toast.makeText(
                                            context,
                                            "Failed to generate signature",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e("SignatureDialog", "❌ Error: ${e.message}")
                                withContext(Dispatchers.Main) {
                                    isProcessing = false
                                    signatureError = "Error: ${e.message}"
                                    Toast.makeText(
                                        context,
                                        "Error: ${e.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                },
                enabled = isSigned && !isProcessing && !isComplete,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        isComplete -> Color(0xFF4CAF50)
                        isSigned && !isProcessing -> Color(0xFF1A73E8)
                        else -> Color(0xFFBDBDBD)
                    }
                ),
                modifier = Modifier.width(140.dp)
            ) {
                when {
                    isProcessing -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Saving...")
                    }
                    isComplete -> {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Saved!")
                    }
                    else -> {
                        Icon(Icons.Default.Save, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save Signature")
                    }
                }
            }
        },
        dismissButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // ✅ Skip button - NEW
                TextButton(
                    onClick = {
                        if (!isProcessing) {
                            Log.d("SignatureDialog", "⏭️ Signature skipped")
                            onSkip()
                        }
                    },
                    enabled = !isProcessing && !isComplete
                ) {
                    Text(
                        "Skip",
                        color = if (!isProcessing && !isComplete) Color(0xFFFF9800) else Color.Gray,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Cancel button
                TextButton(
                    onClick = {
                        if (!isProcessing && !isComplete) {
                            onDismiss()
                        }
                    },
                    enabled = !isProcessing && !isComplete
                ) {
                    Text(
                        if (isComplete || isProcessing) "Please wait..." else "Cancel",
                        color = if (isComplete || isProcessing) Color.Gray else Color(0xFFDC3545)
                    )
                }
            }
        }
    )
}

// ✅ Simple Base64 generation - SMALLER SIZE
fun pathToBase64Clean(path: androidx.compose.ui.graphics.Path): String {
    return try {
        val width = 150
        val height = 80

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)

        val paint = Paint().apply {
            color = android.graphics.Color.BLACK
            strokeWidth = 5f
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
        }

        canvas.drawPath(path.asAndroidPath(), paint)

        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 40, stream)
        val byteArray = stream.toByteArray()

        Log.d("SignatureDialog", "Generated ${byteArray.size} bytes")

        Base64.encodeToString(byteArray, Base64.NO_WRAP)
    } catch (e: Exception) {
        Log.e("SignatureDialog", "Error: ${e.message}")
        ""
    }
}

// ✅ Compressed version - EVEN SMALLER
fun pathToBase64CleanCompressed(path: androidx.compose.ui.graphics.Path): String {
    return try {
        val width = 120
        val height = 70

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)

        val paint = Paint().apply {
            color = android.graphics.Color.BLACK
            strokeWidth = 4f
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
        }

        canvas.drawPath(path.asAndroidPath(), paint)

        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 30, stream)
        val byteArray = stream.toByteArray()

        Log.d("SignatureDialog", "Compressed ${byteArray.size} bytes")

        Base64.encodeToString(byteArray, Base64.NO_WRAP)
    } catch (e: Exception) {
        Log.e("SignatureDialog", "Error: ${e.message}")
        ""
    }
}

// ✅ Keep for backward compatibility
@Suppress("unused")
fun pathsToBase64Clean(paths: List<androidx.compose.ui.graphics.Path>, width: Int, height: Int): String {
    return if (paths.isNotEmpty()) {
        pathToBase64Clean(paths.first())
    } else {
        ""
    }
}

@Suppress("unused")
fun pathsToBase64(paths: List<androidx.compose.ui.graphics.Path>, width: Int, height: Int): String {
    return pathsToBase64Clean(paths, width, height)
}

@Suppress("unused")
fun base64ToBitmap(base64: String): Bitmap? {
    return try {
        val decodedBytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
    } catch (e: Exception) {
        null
    }
}

@Composable
fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF616161)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF1A237E)
        )
    }
}