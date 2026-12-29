package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

@Composable
internal fun MemoryHeading(model: Community, memory: Memory) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(memory.date, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Box {
            IconButton({ open = true }, enabled = !model.busy) {
                Icon(Icons.Rounded.Download, "Download memory from ${memory.date}")
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (selection in MemorySelection.entries) {
                    val label = when (selection) {
                        MemorySelection.YEAR -> "Year ${memory.date.take(4)} · ZIP"
                        MemorySelection.MONTH -> "Month ${memory.date.take(7)} · ZIP"
                        MemorySelection.POST -> "This post · ZIP"
                        MemorySelection.FRONT -> "Front photo · JPEG"
                        MemorySelection.REAR -> "Rear photo · JPEG"
                    }
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        open = false
                        model.download(memory, selection)
                    }, enabled = !model.busy)
                }
            }
        }
    }
}

@Composable
internal fun DownloadProgress(bytes: Long, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Downloading Memories") },
        text = {
            Column {
                Text("${bytes / 1024} KiB saved")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(cancel) { Text("Cancel") } },
    )
}
