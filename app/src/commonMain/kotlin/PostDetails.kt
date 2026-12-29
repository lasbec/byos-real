package byosreal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

internal fun String.characters() = count { !it.isLowSurrogate() }

@Composable
internal fun TitleField(title: String, change: (String) -> Unit) {
    OutlinedTextField(title, { if (it.characters() <= 64 && '\n' !in it && '\r' !in it) change(it) },
        Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title (optional)") })
}

@Composable
internal fun PostDetails(model: Community, post: Post) {
    if (post.excuse.isNotEmpty()) {
        Text(post.excuse)
        if (post.author == model.username) {
            TextButton({ model.removeExcuse(post) }, enabled = !model.busy) { Text("Remove excuse") }
        }
    }
    if (post.title.isNotBlank()) Text(post.title, style = MaterialTheme.typography.titleLarge)
    if (post.author == model.username) {
        var input by remember(post) { mutableStateOf<String?>(null) }
        TextButton({ input = post.title }, enabled = !model.busy) { Text("Edit title") }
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
}
