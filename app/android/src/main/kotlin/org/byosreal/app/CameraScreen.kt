package org.byosreal.app

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import byosreal.Camera
import byosreal.Capture
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CameraScreen(activity: ComponentActivity, first: Camera?, done: (Capture?) -> Unit) {
    val view = remember { PreviewView(activity) }
    val executor = remember { ContextCompat.getMainExecutor(activity) }
    val scope = rememberCoroutineScope()
    var initial by remember { mutableStateOf<ByteArray?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var shutter by remember { mutableStateOf<ImageCapture?>(null) }
    val front = (first != Camera.REAR) == (initial == null)

    fun shoot(camera: ImageCapture) {
        capturing = true
        val bytes = ByteArrayOutputStream()
        val options = ImageCapture.OutputFileOptions.Builder(bytes).build()
        camera.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onError(exception: ImageCaptureException) {
                failed = true
            }

            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                scope.launch {
                    try {
                        val jpeg = withContext(Dispatchers.Default) { normalize(bytes.toByteArray()) }
                        val previous = initial
                        when {
                            first == null -> done(Capture(jpeg, jpeg))
                            previous == null -> initial = jpeg
                            else -> done(Capture.fromSequence(first, previous, jpeg))
                        }
                    } catch (_: Exception) {
                        failed = true
                    }
                }
            }
        })
    }

    DisposableEffect(front) {
        var active = true
        val future = ProcessCameraProvider.getInstance(activity)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            if (active) {
                try {
                    val cameras = future.get()
                    provider = cameras
                    val lens = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    val preview = Preview.Builder().build().apply { setSurfaceProvider(view.surfaceProvider) }
                    val image = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                    cameras.bindToLifecycle(activity, lens, preview, image)
                    shutter = image
                    if (initial != null) shoot(image)
                } catch (_: Exception) {
                    failed = true
                }
            }
        }, executor)
        onDispose {
            active = false
            provider?.unbindAll()
        }
    }

    BackHandler { done(null) }
    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
        val label = when {
            failed -> "Camera unavailable. Close and try again."
            capturing -> "Hold still…"
            first == null -> "Take a photo reaction"
            first == Camera.REAR -> "Rear first, then front automatically"
            else -> "Front first, then rear automatically"
        }
        Text(label, color = Color.White, modifier = Modifier.padding(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { done(null) }) { Text("Cancel") }
            Button(
                onClick = { shutter?.let { shoot(it) } },
                enabled = shutter != null && !capturing && !failed,
            ) { Text(if (first == null) "Take and send" else "Take photos") }
        }
    }
}

private fun normalize(input: ByteArray): ByteArray {
    val orientation = ExifInterface(input.inputStream())
    val source = reducedBitmap(input)
    val transform = Matrix().apply {
        if (orientation.isFlipped) postScale(-1f, 1f)
        postRotate(orientation.rotationDegrees.toFloat())
    }
    val photo = Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, true)
    return ByteArrayOutputStream().use { out ->
        check(photo.compress(Bitmap.CompressFormat.JPEG, 86, out))
        out.toByteArray()
    }
}
