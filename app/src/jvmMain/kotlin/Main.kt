package byosreal

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import javax.imageio.ImageIO
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.FileDialog
import java.awt.Frame
import java.awt.EventQueue
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class PreviewDevice(private val frame: Frame) : Device {
    override fun shareInvitation(link: String) {
        val text = java.awt.datatransfer.StringSelection(link)
        frame.toolkit.systemClipboard.setContents(text, null)
        javax.swing.JOptionPane.showMessageDialog(frame, "Invitation link copied.")
    }

    private suspend fun chooseFile(title: String, name: String? = null): File? =
        suspendCancellableCoroutine { result ->
            EventQueue.invokeLater {
                if (!result.isActive) return@invokeLater
                val dialog = FileDialog(frame, title, if (name == null) FileDialog.LOAD else FileDialog.SAVE)
                if (name != null) dialog.file = name
                result.invokeOnCancellation { EventQueue.invokeLater { dialog.dispose() } }
                try {
                    dialog.isVisible = true
                    result.resume(dialog.files.firstOrNull())
                } finally {
                    dialog.dispose()
                }
            }
        }

    override suspend fun save(file: MemoryDownload, transfer: MemoryTransfer): Boolean {
        val destination = chooseFile("Save Memories", file.name)?.absoluteFile ?: return false
        withContext(Dispatchers.IO) {
            val partial = Files.createTempFile(destination.parentFile.toPath(), ".memories-", ".part")
            try {
                Files.newOutputStream(partial).use { stream ->
                    transfer { bytes, count -> stream.write(bytes, 0, count) }
                }
                Files.move(partial, destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(partial)
            }
        }
        return true
    }

    private suspend fun choose(title: String): ByteArray? {
        return chooseFile(title)?.let {
            withContext(Dispatchers.IO) {
                require(it.length() in 1..5_242_880)
                it.readBytes()
            }
        }
    }

    override suspend fun capture(first: Camera): Capture? {
        val frontFirst = first == Camera.FRONT
        val initial = choose(if (frontFirst) "Front camera JPEG" else "Rear camera JPEG") ?: return null
        val second = choose(if (frontFirst) "Rear camera JPEG" else "Front camera JPEG") ?: return null
        return Capture.fromSequence(first, initial, second)
    }

    override suspend fun reaction() = choose("Reaction JPEG")

    override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = withContext(Dispatchers.Default) {
        decodePreview(jpeg, maxDimension)
    }

    override fun schedule(prompts: List<Prompt>) = Unit
}

internal fun previewBrand(): Brand {
    fun family(name: String, weight: FontWeight) =
        if (Brand::class.java.getResource("/$name") != null) FontFamily(Font(name, weight = weight))
        else FontFamily.Serif
    return Brand(
        family("Erode-Semibold.ttf", FontWeight.SemiBold),
        family("Recia-Regular.ttf", FontWeight.Normal),
    ) { name ->
        ImageIO.read(requireNotNull(Brand::class.java.getResource("/$name"))).toComposeImageBitmap()
    }
}

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Hunlov",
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
        ByosApp(client, device, System.getenv("BYOS_SERVER").orEmpty(), brand = remember { previewBrand() })
    }
}
