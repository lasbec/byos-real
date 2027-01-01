package byosreal

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    suspend fun available(manual: Boolean): AppRelease?
    fun dismiss(release: AppRelease)
    suspend fun install(release: AppRelease, progress: (Int) -> Unit)
}

internal class UpdateState(val updater: AppUpdates, private val scope: CoroutineScope) {
    var release by mutableStateOf<AppRelease?>(null)
    var searching by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(false)
    var progress by mutableStateOf<Int?>(null)
    var failed by mutableStateOf(false)
    var warning by mutableStateOf<String?>(null)
    val idle get() = !searching && !checking && progress == null && warning == null

    fun checkNow() {
        scope.launch { checkForUpdates(manual = true) }
    }

    suspend fun checkForUpdates(manual: Boolean) {
        if (!idle) return
        searching = true
        feedback = null
        try {
            release = updater.available(manual)
            failed = false
            if (manual && release == null) feedback = "You're up to date."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (manual) feedback = "Could not check for updates."
        } finally {
            searching = false
        }
    }
}

@Composable
internal fun VersionFooter(model: Community) {
    val address = model.currentAddress
    val server = remember(address) { runCatching { origin(address) }.getOrNull() }
    val release by model.client.serverRelease.collectAsState()
    val version = release?.takeIf { it.address == server }?.version ?: "unknown"
    val updates = model.appUpdates
    val installed = updates?.updater?.installedVersion ?: "dev"
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(bottom = controlGap)) {
        if (updates != null) {
            Text(updates.feedback.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = style, color = color)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(controlGap)) {
            Column(Modifier.weight(1f)) {
                Text("App version $installed", style = style, color = color)
                if (address.isNotBlank()) {
                    Text("Server version $version", style = style, color = color,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (updates != null) {
                TextButton(updates::checkNow, Modifier.weight(1f, fill = false), enabled = updates.idle) {
                    if (updates.searching) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(controlGap))
                    }
                    Text("Check for updates")
                }
            }
        }
    }
}

@Composable
internal fun UpdateState.UpdateBanner(model: Community, foreground: Boolean) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(foreground) {
        if (foreground) checkForUpdates(manual = false)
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
            if (idle) {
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
