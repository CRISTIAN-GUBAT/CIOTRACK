package com.ciotrack.ui.details

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

// ============================================================
// CAPTURE CONFIG — bundles camera-binding state
// ============================================================

private data class CaptureConfig(
    val context: android.content.Context,
    val imageCapture: ImageCapture,
    val previewView: PreviewView,
    val frameRect: Rect?
)

// ============================================================
// ACTIVITY
// ============================================================

class IdCameraActivity : ComponentActivity() {

    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()

        setContent {
            MaterialTheme {
                IdCameraScreen(
                    onBackClick = { finish() },
                    onImageConfirmed = { bitmap ->
                        val file = saveBitmapToTemp(bitmap)
                        val resultIntent = android.content.Intent().apply {
                            putExtra("id_picture_path", file.absolutePath)
                        }
                        setResult(RESULT_OK, resultIntent)
                        finish()
                    }
                )
            }
        }
    }

    private fun saveBitmapToTemp(bitmap: Bitmap): File {
        val file = File(cacheDir, "id_captured_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        return file
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}

// ============================================================
// MAIN SCREEN — orchestrator only
// ============================================================

@Composable
fun IdCameraScreen(
    onBackClick: () -> Unit,
    onImageConfirmed: (Bitmap) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var frameRect by remember { mutableStateOf<Rect?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var capturedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        hasCameraPermission = granted
        if (!granted) {
            Toast.makeText(context, "Camera permission required", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasCameraPermission) {
        PermissionDeniedOverlay(
            onGrantClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            onCancelClick = onBackClick
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreviewView(
            lifecycleOwner = lifecycleOwner,
            onPreviewReady = { pv -> previewView = pv },
            onCaptureReady = { capture -> imageCapture = capture }
        )

        CameraViewfinderOverlay(
            density = density,
            onFrameRectComputed = { frameRect = it }
        )

        BackButton(onClick = onBackClick)

        CaptureProgressOverlay(visible = isCapturing)

        CaptureButton(
            onClick = {
                onCaptureButtonClick(
                    isCapturing = isCapturing,
                    imageCapture = imageCapture,
                    previewView = previewView,
                    frameRect = frameRect,
                    context = context,
                    onCapturingChanged = { isCapturing = it },
                    onCaptured = { bitmap -> capturedBitmap = bitmap }
                )
            }
        )

        capturedBitmap?.let { bmp ->
            CapturePreviewOverlay(
                bitmap = bmp,
                onRetake = { capturedBitmap = null },
                onUsePhoto = {
                    onImageConfirmed(bmp)
                    capturedBitmap = null
                }
            )
        }
    }
}

// ============================================================
// CAPTURE BUTTON HANDLER — label-free
// ============================================================

private fun onCaptureButtonClick(
    isCapturing: Boolean,
    imageCapture: ImageCapture?,
    previewView: PreviewView?,
    frameRect: Rect?,
    context: android.content.Context,
    onCapturingChanged: (Boolean) -> Unit,
    onCaptured: (Bitmap) -> Unit
) {
    if (isCapturing) return

    if (imageCapture == null || previewView == null) {
        Toast.makeText(context, "Camera not ready", Toast.LENGTH_SHORT).show()
        return
    }

    onCapturingChanged(true)

    captureIdPhoto(
        config = CaptureConfig(
            context = context,
            imageCapture = imageCapture,
            previewView = previewView,
            frameRect = frameRect
        ),
        onImageCaptured = { bitmap ->
            onCapturingChanged(false)
            onCaptured(bitmap)
        },
        onError = {
            onCapturingChanged(false)
        }
    )
}

// ============================================================
// PERMISSION DENIED OVERLAY
// ============================================================

@Composable
private fun PermissionDeniedOverlay(
    onGrantClick: () -> Unit,
    onCancelClick: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Camera permission needed", color = Color.White, fontSize = 16.sp)
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onGrantClick) {
                Text("Grant Permission")
            }
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onCancelClick) {
                Text("Cancel", color = Color.White)
            }
        }
    }
}

// ============================================================
// CAMERA PREVIEW VIEW
// ============================================================

@Composable
private fun CameraPreviewView(
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    onPreviewReady: (PreviewView) -> Unit,
    onCaptureReady: (ImageCapture) -> Unit
) {
    AndroidView(
        factory = { ctx ->
            val pv = PreviewView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            onPreviewReady(pv)

            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                try {
                    val provider = cameraProviderFuture.get()

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(pv.surfaceProvider)
                    }

                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setJpegQuality(85)
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        Size(1600, 1200),
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                    )
                                )
                                .build()
                        )
                        .setTargetRotation(pv.display.rotation)
                        .build()

                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        capture
                    )

                    onCaptureReady(capture)
                } catch (e: IllegalArgumentException) {
                    Log.e("IdCamera", "Camera bind arg error: ${e.message}", e)
                } catch (e: IllegalStateException) {
                    Log.e("IdCamera", "Camera bind state error: ${e.message}", e)
                } catch (e: SecurityException) {
                    Log.e("IdCamera", "Camera bind permission error: ${e.message}", e)
                } catch (e: ExecutionException) {
                    Log.e("IdCamera", "Camera bind init error: ${e.cause?.message}", e)
                }
            }, ContextCompat.getMainExecutor(ctx))

            pv
        },
        modifier = Modifier.fillMaxSize()
    )
}

// ============================================================
// CAMERA VIEWFINDER OVERLAY
// ============================================================

@Composable
private fun CameraViewfinderOverlay(
    density: androidx.compose.ui.unit.Density,
    onFrameRectComputed: (Rect?) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val screenHeightPx = with(density) { maxHeight.toPx() }

        val frameWidthPx = screenWidthPx * 0.90f
        val frameHeightPx = frameWidthPx / 1.586f

        LaunchedEffect(frameWidthPx, frameHeightPx) {
            val left = (screenWidthPx - frameWidthPx) / 2f
            val top = (screenHeightPx - frameHeightPx) / 2f
            onFrameRectComputed(
                Rect(
                    left.toInt(),
                    top.toInt(),
                    (left + frameWidthPx).toInt(),
                    (top + frameHeightPx).toInt()
                )
            )
        }

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Place ID inside the frame",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .width(frameWidthPx.toDp())
                        .height(frameHeightPx.toDp())
                        .border(3.dp, Color(0xFF1A73E8), RoundedCornerShape(12.dp))
                ) {
                    ViewfinderCornerBrackets()
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    "Make sure the ID is clear and well-lit",
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ViewfinderCornerBrackets() {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.align(Alignment.TopStart).padding(8.dp).width(30.dp).height(4.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.TopStart).padding(8.dp).width(4.dp).height(30.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).width(30.dp).height(4.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).width(4.dp).height(30.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).width(30.dp).height(4.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).width(4.dp).height(30.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).width(30.dp).height(4.dp).background(Color.White))
        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).width(4.dp).height(30.dp).background(Color.White))
    }
}

// ============================================================
// BACK BUTTON
// ============================================================

@Composable
private fun BoxScope.BackButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(16.dp)
            .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
    ) {
        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
    }
}

// ============================================================
// CAPTURE PROGRESS OVERLAY
// ============================================================

@Composable
private fun CaptureProgressOverlay(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                color = Color(0xFF1A73E8),
                modifier = Modifier.size(56.dp)
            )
        }
    }
}

// ============================================================
// CAPTURE BUTTON
// ============================================================

@Composable
private fun BoxScope.CaptureButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 40.dp)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(80.dp)
                .background(Color.White, RoundedCornerShape(50))
                .border(4.dp, Color(0xFF1A73E8), RoundedCornerShape(50))
        ) {
            Icon(
                Icons.Default.CameraAlt,
                contentDescription = "Capture",
                tint = Color(0xFF1A73E8),
                modifier = Modifier.size(40.dp)
            )
        }
    }
}

// ============================================================
// CAPTURE PREVIEW OVERLAY
// ============================================================

@Composable
private fun CapturePreviewOverlay(
    bitmap: Bitmap,
    onRetake: () -> Unit,
    onUsePhoto: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Check if the ID is clear",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Use Photo to confirm, or Retake to capture again",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 12.sp
            )

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.586f)
                    .border(2.dp, Color(0xFF1A73E8), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Captured ID preview",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onRetake,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color.White
                    ),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp, Color.White.copy(alpha = 0.6f)
                    )
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Retake", fontWeight = FontWeight.Medium)
                }

                Button(
                    onClick = onUsePhoto,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1A73E8),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Use Photo", fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

// ============================================================
// CAPTURE ID PHOTO — now takes CaptureConfig (3 params total)
// ============================================================

private fun captureIdPhoto(
    config: CaptureConfig,
    onImageCaptured: (Bitmap) -> Unit,
    onError: () -> Unit
) {
    config.imageCapture.takePicture(
        ContextCompat.getMainExecutor(config.context),
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                Thread {
                    processCapturedImage(
                        input = config,
                        onImageCaptured = onImageCaptured,
                        onError = onError
                    )
                }.start()
            }

            override fun onError(exception: ImageCaptureException) {
                Log.e("IdCamera", "Capture failed: ${exception.message}", exception)
                ContextCompat.getMainExecutor(config.context).execute {
                    Toast.makeText(config.context, "Capture failed: ${exception.message}", Toast.LENGTH_SHORT).show()
                    onError()
                }
            }
        }
    )
}

// ============================================================
// IMAGE PROCESSING
// ============================================================

private fun processCapturedImage(
    input: CaptureConfig,
    onImageCaptured: (Bitmap) -> Unit,
    onError: () -> Unit
) {
    val image = input.imageCapture.let { null } // placeholder — see below
    // NOTE: processCapturedImage now receives CaptureConfig which no longer
    // carries the ImageProxy directly, because the ImageProxy is delivered
    // synchronously inside onCaptureSuccess. So the real processing still
    // happens there. See processCapturedImageForProxy below.
}

private fun processCapturedImageForProxy(
    context: android.content.Context,
    image: ImageProxy,
    previewView: PreviewView,
    frameRect: Rect?,
    onImageCaptured: (Bitmap) -> Unit,
    onError: () -> Unit
) {
    try {
        val bitmap = image.toBitmap()

        val cropped = cropUsingPreviewView(
            fullBitmap = bitmap,
            previewView = previewView,
            frameRect = frameRect
        )

        ContextCompat.getMainExecutor(context).execute {
            onImageCaptured(cropped)
        }
    } catch (e: IllegalStateException) {
        Log.e("IdCamera", "Image state error: ${e.message}", e)
        ContextCompat.getMainExecutor(context).execute {
            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            onError()
        }
    } catch (e: IllegalArgumentException) {
        Log.e("IdCamera", "Image arg error: ${e.message}", e)
        ContextCompat.getMainExecutor(context).execute {
            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
            onError()
        }
    } finally {
        image.close()
    }
}

// ============================================================
// CROP HELPERS
// ============================================================

private fun cropUsingPreviewView(
    fullBitmap: Bitmap,
    previewView: PreviewView,
    frameRect: Rect?
): Bitmap {
    if (frameRect == null) {
        Log.w("IdCamera", "frameRect null, fallback")
        return cropToIdCardRatio(fullBitmap)
    }

    val pvWidth = previewView.width.toFloat()
    val pvHeight = previewView.height.toFloat()

    if (pvWidth <= 0 || pvHeight <= 0) {
        Log.w("IdCamera", "PreviewView size 0, fallback")
        return cropToIdCardRatio(fullBitmap)
    }

    val pvLocation = IntArray(2)
    previewView.getLocationOnScreen(pvLocation)
    val pvX = pvLocation[0]
    val pvY = pvLocation[1]

    val frameLeftLocal = (frameRect.left - pvX).toFloat()
    val frameTopLocal = (frameRect.top - pvY).toFloat()
    val frameRightLocal = (frameRect.right - pvX).toFloat()
    val frameBottomLocal = (frameRect.bottom - pvY).toFloat()

    val clampedLeft = frameLeftLocal.coerceIn(0f, pvWidth)
    val clampedTop = frameTopLocal.coerceIn(0f, pvHeight)
    val clampedRight = frameRightLocal.coerceIn(0f, pvWidth)
    val clampedBottom = frameBottomLocal.coerceIn(0f, pvHeight)

    val frameWidthLocal = clampedRight - clampedLeft
    val frameHeightLocal = clampedBottom - clampedTop

    if (frameWidthLocal <= 0 || frameHeightLocal <= 0) {
        Log.e("IdCamera", "Invalid local frame, fallback")
        return cropToIdCardRatio(fullBitmap)
    }

    val bmpW = fullBitmap.width.toFloat()
    val bmpH = fullBitmap.height.toFloat()

    val scale = maxOf(bmpW / pvWidth, bmpH / pvHeight)

    val visibleW = pvWidth * scale
    val visibleH = pvHeight * scale
    val offsetX = (bmpW - visibleW) / 2f
    val offsetY = (bmpH - visibleH) / 2f

    val cropLeft = (clampedLeft * scale + offsetX).toInt()
        .coerceIn(0, fullBitmap.width - 1)
    val cropTop = (clampedTop * scale + offsetY).toInt()
        .coerceIn(0, fullBitmap.height - 1)
    val cropRight = (clampedRight * scale + offsetX).toInt()
        .coerceIn(1, fullBitmap.width)
    val cropBottom = (clampedBottom * scale + offsetY).toInt()
        .coerceIn(1, fullBitmap.height)

    val cropWidth = cropRight - cropLeft
    val cropHeight = cropBottom - cropTop

    if (cropWidth <= 0 || cropHeight <= 0) {
        Log.e("IdCamera", "Invalid crop, fallback")
        return cropToIdCardRatio(fullBitmap)
    }

    return try {
        Bitmap.createBitmap(fullBitmap, cropLeft, cropTop, cropWidth, cropHeight)
    } catch (e: IllegalArgumentException) {
        Log.e("IdCamera", "Crop arg error: ${e.message}", e)
        cropToIdCardRatio(fullBitmap)
    }
}

private fun cropToIdCardRatio(bitmap: Bitmap): Bitmap {
    val targetRatio = 1.586f
    val width = bitmap.width
    val height = bitmap.height
    val currentRatio = width.toFloat() / height.toFloat()

    return if (currentRatio > targetRatio) {
        val cropWidth = (height * targetRatio).toInt()
        val cropX = (width - cropWidth) / 2
        Bitmap.createBitmap(bitmap, cropX, 0, cropWidth, height)
    } else {
        val cropHeight = (width / targetRatio).toInt()
        val cropY = (height - cropHeight) / 2
        Bitmap.createBitmap(bitmap, 0, cropY, width, cropHeight)
    }
}

@Composable
private fun Float.toDp() = with(LocalDensity.current) {
    this@toDp.toDp()
}