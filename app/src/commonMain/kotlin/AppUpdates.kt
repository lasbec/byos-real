package byosreal

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
data class AppRelease(val version: String, val versionCode: Int, val apiVersions: Set<Int>) {
    init {
        require(Regex("[0-9]+[.][0-9]+[.][0-9]+").matches(version))
        require(versionCode > 0 && apiVersions.isNotEmpty() && apiVersions.all { it > 0 })
    }

    val apk get() = "$releases/download/android-v$version/byos-real.apk"

    fun incompatibleWith(serverVersions: Set<Int>?) =
        serverVersions != null && apiVersions.none { it in serverVersions }

    companion object {
        const val releases = "https://github.com/lasbec/byos-real/releases"
        const val metadata = "$releases/latest/download/byos-real.json"
    }
}

interface AppUpdates {
    val installedVersion: String
    suspend fun available(): AppRelease?
    fun dismiss(release: AppRelease)
    suspend fun install(release: AppRelease, progress: (Int) -> Unit)
}

@Composable
internal fun VersionFooter(model: Community) {
    val address = model.currentAddress
    val server = remember(address) { runCatching { origin(address) }.getOrNull() }
    val release by model.client.serverRelease.collectAsState()
    val version = release?.takeIf { it.address == server }?.version ?: "unknown"
    val updater = model.device.appUpdates
    Column(Modifier.fillMaxWidth().padding(vertical = controlGap)) {
        val style = MaterialTheme.typography.bodySmall
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text("App version ${updater?.installedVersion ?: "dev"}", style = style, color = color)
        if (address.isNotBlank()) Text("Server version $version", style = style, color = color)
    }
}

@Composable
internal fun UpdateBanner(model: Community, updater: AppUpdates, foreground: Boolean) {
    var release by remember { mutableStateOf<AppRelease?>(null) }
    var checking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    var warning by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(foreground) {
        if (foreground && !checking && progress == null && warning == null) {
            try {
                release = updater.available()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@LaunchedEffect
            }
        }
    }
    val update = release ?: return
    fun download() {
        failed = false
        progress = 0
        scope.launch {
            try {
                updater.install(update) { progress = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                progress = null
            }
        }
    }
    val address = model.currentAddress
    warning?.let { server ->
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text("Server update may be needed") },
            text = { Text("Hunlov ${update.version} cannot connect to $server. Download anyway?") },
            confirmButton = { TextButton({ warning = null; download() }) { Text("Download anyway") } },
            dismissButton = { TextButton({ warning = null }) { Text("Cancel") } },
        )
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                failed -> "Could not install the update."
                checking -> "Checking server compatibility…"
                progress != null -> "Downloading Hunlov ${update.version} · $progress%"
                else -> "Hunlov ${update.version} available"
            }, Modifier.weight(1f))
            if (!checking && progress == null) {
                TextButton({
                    checking = true
                    failed = false
                    scope.launch {
                        try {
                            val server = runCatching { origin(address) }.getOrNull()
                            val versions = server?.let {
                                withTimeoutOrNull(5_000) {
                                    try {
                                        model.client.serverVersions(it)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }
                            if (update.incompatibleWith(versions)) warning = server else download()
                        } finally {
                            checking = false
                        }
                    }
                }) { Text(if (failed) "Retry" else "Update") }
                IconButton({ updater.dismiss(update); release = null }) {
                    Icon(Icons.Rounded.Close, "Dismiss update")
                }
            }
        }
    }
}
