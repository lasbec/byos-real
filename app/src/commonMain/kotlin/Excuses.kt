package byosreal

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.coroutines.delay

@OptIn(kotlin.time.ExperimentalTime::class)
@Composable
internal fun ExcusePicker(model: Community, today: Updates) {
    val prompt = today.current
    if (today.pendingExcuse.isNotEmpty()) Text("Your excuse · ${today.pendingExcuse}")
    val active by produceState(false, prompt) {
        val remaining = prompt.deadline * 1000 - Clock.System.now().toEpochMilliseconds()
        value = remaining > 0
        delay(remaining)
        value = false
    }
    if (!active) return
    var catalog by remember(prompt) { mutableStateOf<List<String>?>(null) }
    fun select(text: String) {
        catalog = null
        model.chooseExcuse(prompt, text)
    }
    for (text in today.recentExcuses) {
        FilterChip(text == today.pendingExcuse, { select(text) }, { Text(text) }, enabled = !model.busy)
    }
    TextButton({ model.launch { catalog = model.client.excuses() } }, enabled = !model.busy) {
        Text("Choose an excuse")
    }
    if (today.pendingExcuse.isNotEmpty()) {
        TextButton({ select("") }, enabled = !model.busy) { Text("Clear excuse") }
    }
    catalog?.let { entries ->
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { catalog = null },
            title = { Text("Shared excuses") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item {
                        OutlinedTextField(text, { if (it.characters() <= 36) text = it },
                            singleLine = true, label = { Text("New excuse · 36 characters") })
                    }
                    items(entries) { TextButton({ select(it) }) { Text(it) } }
                }
            },
            confirmButton = { TextButton({ select(text) }, enabled = text.isNotBlank()) { Text("Add and select") } },
            dismissButton = { TextButton({ catalog = null }) { Text("Cancel") } },
        )
    }
}
