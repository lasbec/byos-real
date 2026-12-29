package byosreal

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.FileDialog
import java.awt.Frame
import java.awt.EventQueue
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image

private class PreviewDevice(private val frame: Frame) : Device {
    private suspend fun choose(title: String): ByteArray? {
        val file = suspendCancellableCoroutine<File?> { result ->
            EventQueue.invokeLater {
                if (!result.isActive) return@invokeLater
                val dialog = FileDialog(frame, title, FileDialog.LOAD)
                result.invokeOnCancellation { EventQueue.invokeLater { dialog.dispose() } }
                try {
                    dialog.isVisible = true
                    result.resume(dialog.files.firstOrNull())
                } finally {
                    dialog.dispose()
                }
            }
        }
        return file?.let {
            withContext(Dispatchers.IO) {
                require(it.length() in 1..5_242_880)
                it.readBytes()
            }
        }
    }

    override suspend fun capture(): Capture? {
        val rear = choose("Rear camera JPEG") ?: return null
        val front = choose("Front camera JPEG") ?: return null
        return Capture(front, rear)
    }

    override suspend fun reaction() = choose("Reaction JPEG")

    override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = withContext(Dispatchers.Default) {
        Image.makeFromEncoded(jpeg).toComposeImageBitmap()
    }

    override fun schedule(prompts: List<Prompt>) = Unit
}

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "ByosReal",
        state = rememberWindowState(width = 414.dp, height = 846.dp),
    ) {
        val engine = remember { OkHttp.create() }
        val client = remember { ByosClient(engine) }
        val device = remember { PreviewDevice(window) }
        DisposableEffect(client) {
            onDispose {
                client.close()
                engine.close()
            }
        }
        ByosApp(client, device, System.getenv("BYOS_SERVER").orEmpty())
    }
}
