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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Observer
import byosreal.CaptureSequence
import byosreal.screenEdge
import byosreal.controlGap
import byosreal.Camera
import byosreal.Capture
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CameraScreen(activity: ComponentActivity, first: Camera?, foreground: Boolean, done: (Capture?) -> Unit) {
    val sequence = remember { CaptureSequence(first) }
    val front = sequence.front
    val enabled = foreground && !sequence.failed
    val view = remember(front, enabled) {
        PreviewView(activity).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    val executor = remember { ContextCompat.getMainExecutor(activity) }
    val scope = rememberCoroutineScope()
    var shutter by remember(view) { mutableStateOf<ImageCapture?>(null) }

    fun shoot() {
        val camera = shutter ?: return
        val bytes = ByteArrayOutputStream()
        val options = ImageCapture.OutputFileOptions.Builder(bytes).build()
        camera.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onError(exception: ImageCaptureException) {
                sequence.fail()
            }

            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                scope.launch {
                    try {
                        val jpeg = withContext(Dispatchers.Default) { normalize(bytes.toByteArray(), sequence.selfie) }
                        sequence.saved(jpeg, done)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        sequence.fail()
                    }
                }
            }
        })
    }

    if (enabled) DisposableEffect(view) {
        val observer = Observer<PreviewView.StreamState> {
            sequence.preview(it == PreviewView.StreamState.STREAMING)
        }
        view.previewStreamState.observe(activity, observer)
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
                } catch (_: Exception) {
                    sequence.fail()
                }
            }
        }, executor)
        onDispose {
            active = false
            view.previewStreamState.removeObserver(observer)
            sequence.preview(false)
            provider?.unbindAll()
        }
    }

    LaunchedEffect(view, sequence.live, sequence.capturing, shutter) {
        if (enabled && !sequence.capturing) {
            if (!sequence.live) {
                delay(12_000)
                if (!sequence.live && !sequence.capturing) sequence.fail()
            } else if (shutter != null) sequence.countdown(::shoot)
        }
    }

    BackHandler { done(null) }
    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        key(view) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val frame = if (sequence.selfie) Modifier.aspectRatio(1f).clip(CircleShape) else Modifier.fillMaxSize()
                AndroidView(factory = { view }, modifier = frame)
            }
        }
        val label = when {
            sequence.failed -> "Camera unavailable. Try again."
            sequence.switching -> "Switching cameras…"
            sequence.capturing -> "Hold still…"
            !sequence.live -> "Waiting for camera…"
            sequence.second -> "Taking photo in ${sequence.seconds ?: 5} s"
            sequence.selfie -> "Take a selfie"
            front -> "Front first, then rear after five seconds"
            else -> "Rear first, then front after five seconds"
        }
        Text(label, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = screenEdge, vertical = controlGap))
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = screenEdge).padding(bottom = controlGap),
            horizontalArrangement = Arrangement.spacedBy(controlGap, Alignment.CenterHorizontally),
        ) {
            Button(onClick = { done(null) }) { Text("Cancel") }
            if (sequence.failed) {
                Button(onClick = sequence::retry) { Text("Retry") }
            } else {
                Button(
                    onClick = { sequence.shoot(::shoot) },
                    enabled = enabled && shutter != null && sequence.ready,
                ) { Text(if (sequence.second) "Capture now" else "Take photo") }
            }
        }
    }
}

private fun normalize(input: ByteArray, mirror: Boolean): ByteArray {
    val orientation = ExifInterface(input.inputStream())
    val source = reducedBitmap(input)
    val transform = Matrix().apply {
        if (orientation.isFlipped) postScale(-1f, 1f)
        postRotate(orientation.rotationDegrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    val photo = Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, true)
    return ByteArrayOutputStream().use { out ->
        check(photo.compress(Bitmap.CompressFormat.JPEG, 86, out))
        out.toByteArray()
    }
}
