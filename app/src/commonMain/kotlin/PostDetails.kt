package byosreal

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

internal fun String.characters() = count { !it.isLowSurrogate() }

@Composable
internal fun TitleField(title: String, change: (String) -> Unit) {
    OutlinedTextField(title, { if (it.characters() <= 64 && '\n' !in it && '\r' !in it) change(it) },
        Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title (optional)") })
}

@Composable
internal fun PostDetails(model: Community, post: Post) {
    val owner = post.author == model.username
    if (post.late || post.excuse.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(controlGap)) {
            if (post.late) Text(lateLabel(post.capturedAt), color = MaterialTheme.colorScheme.primary)
            if (post.excuse.isNotEmpty()) Text(post.excuse)
        }
        if (owner && post.excuse.isNotEmpty()) {
            TextButton({ model.removeExcuse(post) }, enabled = !model.busy) { Text("Remove excuse") }
        }
    }
    if (owner || post.title.isNotBlank()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(post.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (owner) EditTitle(model, post)
        }
    }
}

@Composable
private fun EditTitle(model: Community, post: Post) {
    var input by remember(post) { mutableStateOf<String?>(null) }
    IconButton({ input = post.title }, enabled = !model.busy) {
        Icon(Icons.Rounded.Edit, "Edit title")
    }
    input?.let { title ->
        AlertDialog(
            onDismissRequest = { input = null },
            title = { Text("Edit title") },
            text = { TitleField(title) { input = it } },
            confirmButton = {
                TextButton({ model.editTitle(post, title); input = null }) { Text("Save") }
            },
            dismissButton = { TextButton({ input = null }) { Text("Cancel") } },
        )
    }
}
