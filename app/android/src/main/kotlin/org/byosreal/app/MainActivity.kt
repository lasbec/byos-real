package org.byosreal.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import byosreal.ByosApp
import byosreal.ByosClient
import byosreal.Capture
import byosreal.Device
import byosreal.Prompt
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.ktor.client.engine.okhttp.OkHttp
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity(), Device {
    private val engine = OkHttp.create()
    private lateinit var client: ByosClient
    private val reminders by lazy { Reminders(this) }
    private var foreground by mutableStateOf(false)
    private var camera by mutableStateOf<CancellableContinuation<Capture?>?>(null)
    private var onlyFront by mutableStateOf(false)
    private var scanner: CancellableContinuation<String?>? = null
    private var permission: CancellableContinuation<Boolean>? = null
    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        permission?.resume(allowed)
        permission = null
    }
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val scanCode = registerForActivityResult(ScanContract()) {
        scanner?.resume(it.contents)
        scanner = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessions = AndroidSessions(this)
        client = ByosClient(engine, sessions)
        if (sessions.load() == null) reminders.replace(emptyList())
        val address = if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim().take(512)
        } else ""
        setContent {
            ByosApp(client, this, address, foreground && camera == null)
            camera?.let { continuation ->
                CameraScreen(this, onlyFront) { result ->
                    if (camera === continuation) {
                        camera = null
                        continuation.resume(result)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
    }

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun onDestroy() {
        camera?.cancel()
        scanner?.cancel()
        permission?.cancel()
        client.close()
        engine.close()
        super.onDestroy()
    }

    override val supportsScan = true

    override suspend fun scan(): String? = suspendCancellableCoroutine { result ->
        scanner = result
        scanCode.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
    }

    private suspend fun takePhotos(single: Boolean): Capture? {
        val allowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED ||
            suspendCancellableCoroutine<Boolean> { result ->
                permission = result
                requestCamera.launch(Manifest.permission.CAMERA)
            }
        if (!allowed) return null
        onlyFront = single
        return suspendCancellableCoroutine { camera = it }
    }

    override suspend fun capture() = takePhotos(false)
    override suspend fun reaction() = takePhotos(true)?.front

    override suspend fun decode(jpeg: ByteArray): ImageBitmap = withContext(Dispatchers.Default) {
        reducedBitmap(jpeg).asImageBitmap()
    }

    override fun schedule(prompts: List<Prompt>) {
        reminders.replace(prompts.map { it.start })
        val prefs = getSharedPreferences("permissions", MODE_PRIVATE)
        if (prompts.isNotEmpty() && Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.edit().putBoolean("asked", true).apply()
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

internal fun reducedBitmap(jpeg: ByteArray): android.graphics.Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
        options.inSampleSize *= 2
    }
    return requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options))
}
