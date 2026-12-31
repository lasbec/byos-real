package byosreal

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ExcusePicker(model: Community, today: Updates) {
    val prompt = today.current
    if (today.pendingExcuse.isNotEmpty()) Text("Your excuse · ${today.pendingExcuse}")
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
