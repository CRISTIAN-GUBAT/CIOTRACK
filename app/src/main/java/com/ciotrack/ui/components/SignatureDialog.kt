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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.*

// ============================================================
// BUNDLED CONFIG / CALLBACKS — fixes 6-param warning
// ============================================================

data class SignatureDialogConfig(
    val customerName: String,
    val amount: Double,
    val serviceFee: Double
)

data class SignatureDialogCallbacks(
    val onConfirm: (String) -> Unit,
    val onDismiss: () -> Unit,
    val onSkip: () -> Unit = {}
)

// ============================================================
// DIALOG STATE
// ============================================================

private class SignatureDialogState {
    val path = Path()
    var isSigned by mutableStateOf(false)
    var isProcessing by mutableStateOf(false)
    var isComplete by mutableStateOf(false)
    var signatureError by mutableStateOf<String?>(null)

    fun startSignature(offset: Offset) {
        isSigned = true
        signatureError = null
        path.moveTo(offset.x, offset.y)
    }

    fun continueLine(offset: Offset) {
        if (isSigned && !isComplete && !isProcessing) {
            path.lineTo(offset.x, offset.y)
        }
    }

    fun tapDot(offset: Offset) {
        isSigned = true
        signatureError = null
        path.moveTo(offset.x, offset.y)
        path.lineTo(offset.x + 2f, offset.y + 2f)
    }

    fun clear() {
        path.reset()
        isSigned = false
        signatureError = null
    }

    fun markProcessing() { isProcessing = true; signatureError = null }
    fun markComplete() { isComplete = true; isProcessing = false }
    fun markFailed(message: String) { isProcessing = false; signatureError = message }
}

// ============================================================
// MAIN DIALOG — 2 params (config + callbacks)
// ============================================================

@Suppress("TooGenericExceptionCaught")
@Composable
fun SignatureDialog(
    config: SignatureDialogConfig,
    callbacks: SignatureDialogCallbacks
) {
    val context = LocalContext.current
    val state = remember { SignatureDialogState() }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!state.isProcessing && !state.isComplete) callbacks.onDismiss() },
        containerColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        title = { SignatureDialogHeader(state) },
        text = { SignatureDialogContent(config, state) },
        confirmButton = {
            SignatureConfirmButton(state) {
                state.markProcessing()
                scope.launch(Dispatchers.IO) {
                    try {
                        val base64 = pathToBase64Clean(state.path)
                        val finalBase64 = compressIfTooLarge(base64, state.path)
                        withContext(Dispatchers.Main) {
                            if (finalBase64.isNotEmpty()) {
                                state.markComplete()
                                callbacks.onConfirm(finalBase64)
                            } else {
                                state.markFailed("Failed to generate signature")
                                Toast.makeText(context, "Failed to generate signature", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: RuntimeException) {
                        Log.e("SignatureDialog", "❌ Error: ${e.message}")
                        withContext(Dispatchers.Main) {
                            state.markFailed("Error: ${e.message}")
                            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        },
        dismissButton = { SignatureDismissButtons(state, callbacks) }
    )
}

private fun compressIfTooLarge(base64: String, path: Path): String {
    if (base64.isEmpty()) return base64
    val decoded = Base64.decode(base64, Base64.DEFAULT)
    return if (decoded.size > 80000) pathToBase64CleanCompressed(path) else base64
}

// ============================================================
// HEADER
// ============================================================

@Composable
private fun SignatureDialogHeader(state: SignatureDialogState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = when {
                state.isComplete -> Color(0xFF4CAF50).copy(alpha = 0.1f)
                state.isSigned -> Color(0xFFFF9800).copy(alpha = 0.1f)
                else -> Color(0xFF1A73E8).copy(alpha = 0.1f)
            },
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("✍️", style = MaterialTheme.typography.titleLarge)
            }
        }
        Column {
            Text(
                when {
                    state.isComplete -> "✅ Signature Saved!"
                    state.isSigned -> "Signature Captured"
                    else -> "Customer Signature"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = when {
                    state.isComplete -> Color(0xFF2E7D32)
                    state.isSigned -> Color(0xFFE65100)
                    else -> Color(0xFF1A237E)
                }
            )
            Text(
                when {
                    state.isComplete -> "Signature will be saved to this transaction"
                    state.isSigned -> "Click 'Save Signature' to confirm"
                    else -> "Optional - Sign to confirm this transaction"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray
            )
        }
    }
}

// ============================================================
// CONTENT
// ============================================================

@Composable
private fun SignatureDialogContent(config: SignatureDialogConfig, state: SignatureDialogState) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SignatureSummaryCard(config, state)
        SignaturePadBox(state)
        SignatureStatusRow(state)
        SignatureStatusMessage(state)
        Text(
            "By signing, you confirm that the above transaction is correct.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SignatureSummaryCard(config: SignatureDialogConfig, state: SignatureDialogState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = when {
                state.isComplete -> Color(0xFFE8F5E9)
                state.isSigned -> Color(0xFFFFF3E0)
                else -> Color(0xFFE3F2FD)
            }
        )
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Transaction Summary",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = when {
                    state.isComplete -> Color(0xFF2E7D32)
                    state.isSigned -> Color(0xFFE65100)
                    else -> Color(0xFF1A73E8)
                }
            )
            DetailRow("Customer", config.customerName)
            DetailRow("Amount", "₱${String.format(Locale.US, "%,.2f", config.amount)}")
            DetailRow("Service Fee", "₱${String.format(Locale.US, "%,.2f", config.serviceFee)}")
            DetailRow("Total", "₱${String.format(Locale.US, "%,.2f", config.amount + config.serviceFee)}")
        }
    }
}

@Composable
private fun SignaturePadBox(state: SignatureDialogState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .background(Color.White)
            .pointerInput(Unit) {
                if (!state.isComplete && !state.isProcessing) {
                    detectDragGestures(
                        onDragStart = { state.startSignature(it) },
                        onDrag = { change, _ ->
                            change.consume()
                            state.continueLine(change.position)
                        },
                        onDragEnd = {},
                        onDragCancel = {}
                    )
                    detectTapGestures(onTap = { state.tapDot(it) })
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawPath(
                path = state.path,
                color = Color.Black,
                style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Color(0xFFBDBDBD))
                .padding(horizontal = 20.dp)
                .align(Alignment.BottomCenter)
                .offset(y = (-20).dp)
        )
        if (!state.isSigned && !state.isComplete) {
            Text(
                "✍️ Drag your finger to sign here",
                modifier = Modifier.align(Alignment.Center).padding(bottom = 40.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFBDBDBD)
            )
        }
    }
}

@Composable
private fun SignatureStatusRow(state: SignatureDialogState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            when {
                state.isComplete -> "✅ Signature saved!"
                state.isSigned -> "✍️ Signed"
                else -> "Drag to sign above the line"
            },
            style = MaterialTheme.typography.bodySmall,
            color = when {
                state.isComplete -> Color(0xFF4CAF50)
                state.isSigned -> Color(0xFFE65100)
                else -> Color.Gray
            },
            fontWeight = if (state.isSigned || state.isComplete) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        if (!state.isComplete && state.isSigned) {
            TextButton(onClick = { state.clear() }) {
                Icon(Icons.Default.Delete, "Clear", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear", color = Color.Red)
            }
        }
    }
}

@Composable
private fun SignatureStatusMessage(state: SignatureDialogState) {
    when {
        state.isComplete -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF4CAF50))
            Text(
                "✅ Signature saved successfully!",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF2E7D32), fontWeight = FontWeight.Medium
            )
        }
        state.isProcessing -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Color(0xFF1A73E8), strokeWidth = 2.dp)
            Text(
                "Saving signature...",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF1A73E8), fontWeight = FontWeight.Medium
            )
        }
        state.signatureError != null -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.Warning, null, tint = Color(0xFFDC3545), modifier = Modifier.size(16.dp))
            Text(
                state.signatureError!!,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFDC3545)
            )
        }
        state.isSigned -> Text(
            "✅ Signature captured! Click 'Save Signature' to confirm.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFE65100), fontWeight = FontWeight.Medium
        )
        else -> Text(
            "✍️ Optional - Sign above the line to confirm",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFFF9800), fontWeight = FontWeight.Medium
        )
    }
}

// ============================================================
// BUTTONS
// ============================================================

@Composable
private fun SignatureConfirmButton(state: SignatureDialogState, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = state.isSigned && !state.isProcessing && !state.isComplete,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                state.isComplete -> Color(0xFF4CAF50)
                state.isSigned && !state.isProcessing -> Color(0xFF1A73E8)
                else -> Color(0xFFBDBDBD)
            }
        ),
        modifier = Modifier.width(140.dp)
    ) {
        when {
            state.isProcessing -> {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Saving...")
            }
            state.isComplete -> {
                Icon(Icons.Default.Check, null)
                Spacer(Modifier.width(8.dp))
                Text("Saved!")
            }
            else -> {
                Icon(Icons.Default.Save, null)
                Spacer(Modifier.width(8.dp))
                Text("Save Signature")
            }
        }
    }
}

@Composable
private fun SignatureDismissButtons(state: SignatureDialogState, callbacks: SignatureDialogCallbacks) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            onClick = { if (!state.isProcessing) callbacks.onSkip() },
            enabled = !state.isProcessing && !state.isComplete
        ) {
            Text(
                "Skip",
                color = if (!state.isProcessing && !state.isComplete) Color(0xFFFF9800) else Color.Gray,
                fontWeight = FontWeight.Medium
            )
        }
        TextButton(
            onClick = { if (!state.isProcessing && !state.isComplete) callbacks.onDismiss() },
            enabled = !state.isProcessing && !state.isComplete
        ) {
            Text(
                if (state.isComplete || state.isProcessing) "Please wait..." else "Cancel",
                color = if (state.isComplete || state.isProcessing) Color.Gray else Color(0xFFDC3545)
            )
        }
    }
}

// ============================================================
// BASE64 HELPERS
// ============================================================

@Suppress("TooGenericExceptionCaught")
fun pathToBase64Clean(path: Path): String {
    return try {
        val bitmap = Bitmap.createBitmap(150, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(android.graphics.Color.WHITE) }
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
        Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    } catch (e: RuntimeException) {
        Log.e("SignatureDialog", "Error: ${e.message}")
        ""
    }
}

@Suppress("TooGenericExceptionCaught")
fun pathToBase64CleanCompressed(path: Path): String {
    return try {
        val bitmap = Bitmap.createBitmap(120, 70, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(android.graphics.Color.WHITE) }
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
        Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    } catch (e: RuntimeException) {
        Log.e("SignatureDialog", "Error: ${e.message}")
        ""
    }
}

@Suppress("unused")
fun pathsToBase64Clean(paths: List<Path>, width: Int, height: Int): String =
    if (paths.isNotEmpty()) pathToBase64Clean(paths.first()) else ""

@Suppress("unused")
fun pathsToBase64(paths: List<Path>, width: Int, height: Int): String =
    pathsToBase64Clean(paths, width, height)

@Suppress("unused", "TooGenericExceptionCaught")
fun base64ToBitmap(base64: String): Bitmap? {
    return try {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: RuntimeException) {
        null
    }
}

@Composable
fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color(0xFF616161))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium, color = Color(0xFF1A237E)
        )
    }
}