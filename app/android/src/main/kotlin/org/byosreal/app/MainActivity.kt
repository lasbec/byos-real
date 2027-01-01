package org.byosreal.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import byosreal.Brand
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import byosreal.ByosApp
import byosreal.ByosClient
import byosreal.Camera
import byosreal.Capture
import byosreal.Device
import byosreal.Invitation
import byosreal.LoginHistory
import byosreal.MemoryDownload
import byosreal.MemoryTransfer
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
    override val appUpdates: byosreal.AppUpdates by lazy { AndroidUpdates(this) }
    private val engine = OkHttp.create()
    private lateinit var client: ByosClient
    private val reminders by lazy { Reminders(this) }
    private var address by mutableStateOf("")
    private var foreground by mutableStateOf(false)
    private var camera by mutableStateOf<CancellableContinuation<Capture?>?>(null)
    private var firstCamera by mutableStateOf<Camera?>(null)
    private var scanner: CancellableContinuation<String?>? = null
    private var permission: CancellableContinuation<Boolean>? = null
    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        permission?.resume(allowed)
        permission = null
    }
    private val requestLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        permission?.resume(allowed)
        permission = null
    }
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) explainPermission(R.string.notifications_disabled)
    }
    private var document: CancellableContinuation<Uri?>? = null
    private val createDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data?.takeIf { result.resultCode == RESULT_OK && it.scheme == "content" }
        document?.resume(uri)
        document = null
    }
    private val scanCode = registerForActivityResult(ScanContract()) {
        scanner?.resume(it.contents)
        scanner = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessions = AndroidSessions(this)
        client = ByosClient(engine, sessions)
        if (sessions.load() == null) reminders.replace(emptyList())
        receiveInvitation(intent)
        fun family(name: String, weight: FontWeight) =
            if (assets.list("")?.contains(name) == true) FontFamily(Font(name, assets, weight = weight))
            else FontFamily.Serif
        val brand = Brand(
            family("Erode-Semibold.ttf", FontWeight.SemiBold),
            family("Recia-Regular.ttf", FontWeight.Normal),
        ) { name ->
            assets.open(name).use { BitmapFactory.decodeStream(it).asImageBitmap() }
        }
        setContent {
            ByosApp(client, this, address, foreground && camera == null, brand = brand, onAddressHandled = {
                address = ""
                setIntent(Intent())
            }) { back ->
                BackHandler(enabled = camera == null, onBack = back)
            }
            camera?.let { continuation ->
                CameraScreen(this, firstCamera, foreground) { result ->
                    if (camera === continuation) {
                        camera = null
                        continuation.resume(result)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveInvitation(intent)
    }

    private fun receiveInvitation(intent: Intent) {
        val link = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            Intent.ACTION_VIEW -> intent.dataString
            else -> return
        }
        if (link.isNullOrEmpty() || link.length > 512 ||
            (intent.action == Intent.ACTION_VIEW && runCatching { Invitation.parse(link) }.isFailure)
        ) {
            Toast.makeText(this, R.string.invalid_invitation, Toast.LENGTH_LONG).show()
            return
        }
        address = link
        if (client.savedSession() != null) {
            Toast.makeText(this, R.string.sign_out_first, Toast.LENGTH_LONG).show()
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
        document?.cancel()
        scanner?.cancel()
        permission?.cancel()
        client.close()
        engine.close()
        super.onDestroy()
    }

    override fun shareInvitation(link: String) {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        startActivity(Intent.createChooser(share, "Share invitation"))
    }

    override suspend fun save(file: MemoryDownload, transfer: MemoryTransfer): Boolean {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(file.type).putExtra(Intent.EXTRA_TITLE, file.name)
        val uri = suspendCancellableCoroutine<Uri?> { result ->
            document = result
            createDocument.launch(intent)
        } ?: return false
        withContext(Dispatchers.IO) {
            var completed = false
            try {
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { stream ->
                    transfer { bytes, count -> stream.write(bytes, 0, count) }
                }
                completed = true
            } finally {
                if (!completed) runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
            }
        }
        return true
    }

    override val loginHistory: LoginHistory = AndroidLoginHistory(this)
    override val supportsScan = true

    override suspend fun scan(): String? {
        if (!cameraAllowed()) return null
        return suspendCancellableCoroutine { result ->
            scanner = result
            scanCode.launch(
                ScanOptions()
                    .setCaptureActivity(QrScannerActivity::class.java)
                    .setOrientationLocked(false)
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setBeepEnabled(false),
            )
        }
    }

    private fun explainPermission(message: Int) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .show()
    }

    private suspend fun cameraAllowed(): Boolean {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return true
        val allowed = suspendCancellableCoroutine<Boolean> { result ->
            permission = result
            requestCamera.launch(Manifest.permission.CAMERA)
        }
        if (!allowed) explainPermission(R.string.camera_disabled)
        return allowed
    }

    private suspend fun takePhotos(first: Camera?): Capture? {
        if (!cameraAllowed()) return null
        firstCamera = first
        return suspendCancellableCoroutine { camera = it }
    }

    override suspend fun locality(): String? {
        val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
        if (checkSelfPermission(coarse) != PackageManager.PERMISSION_GRANTED) {
            val granted = suspendCancellableCoroutine { result ->
                permission = result
                requestLocation.launch(coarse)
            }
            if (!granted) return null
        }
        return currentLocality()
    }

    override suspend fun capture(first: Camera) = takePhotos(first)
    override suspend fun reaction() = takePhotos(null)?.front

    override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = withContext(Dispatchers.Default) {
        reducedBitmap(jpeg, maxDimension).asImageBitmap()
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

internal fun reducedBitmap(jpeg: ByteArray, maxDimension: Int = 2048): android.graphics.Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) > maxDimension * options.inSampleSize) {
        options.inSampleSize *= 2
    }
    return requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options))
}
