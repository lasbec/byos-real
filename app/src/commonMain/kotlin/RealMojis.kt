package byosreal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RealMojiPicker(model: Community) {
    if (model.realMojis.isEmpty()) return
    var editing by remember { mutableStateOf<Int?>(null) }
    val selected = model.replies.find { it.author == model.username && it.realMoji != null }?.realMoji?.slot
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("RealMojis", fontWeight = FontWeight.SemiBold)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (moji in model.realMojis) {
                val label = "RealMoji ${moji.slot} ${moji.emoji}"
                val isSelected = selected == moji.slot
                Surface(
                    selected = isSelected,
                    onClick = { editing = moji.slot },
                    enabled = !model.busy,
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(2.dp).semantics { contentDescription = label },
                ) {
                    RealMojiImage(model, moji, compact = true)
                }
            }
        }
    }
    model.realMojis.find { it.slot == editing }?.let { moji ->
        key(moji.slot) { RealMojiDialog(model, moji) { editing = null } }
    }
}

@Composable
internal fun RealMojiImage(model: Community, moji: RealMoji, replyId: String? = null, compact: Boolean = false) {
    val size = if (compact) 52.dp else 100.dp
    if (moji.selfie.isEmpty()) {
        Box(Modifier.sizeIn(minWidth = size, minHeight = size), contentAlignment = Alignment.Center) {
            Text(moji.emoji, fontSize = if (compact) 32.sp else 60.sp)
        }
    } else {
        Photo(model, moji.selfie, "RealMoji selfie ${moji.emoji}", Modifier.size(size).clip(CircleShape), 384) {
            if (replyId == null) model.client.selfie(moji.slot) else model.client.reaction(replyId)
        }
    }
}

@Composable
private fun RealMojiDialog(model: Community, moji: RealMoji, dismiss: () -> Unit) {
    val post = model.selected
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var capturing by remember { mutableStateOf(false) }
    if (capturing) return
    val jpeg = photo
    AlertDialog(
        onDismissRequest = { if (!model.busy) dismiss() },
        title = { Text("RealMoji ${moji.emoji}") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (jpeg == null) RealMojiImage(model, moji)
                else Photo(model, jpeg, "New selfie", Modifier.size(160.dp).clip(CircleShape), 640) { jpeg }
                Text("Changing this selfie updates every reaction you made with this slot.")
                OutlinedButton(
                    onClick = {
                        model.launch {
                            capturing = true
                            try {
                                model.device.reaction()?.let { photo = it }
                            } finally {
                                capturing = false
                            }
                        }
                    },
                    enabled = !model.busy,
                ) {
                    Text(when {
                        jpeg != null -> "Retake"
                        moji.selfie.isEmpty() -> "Take selfie"
                        else -> "Replace selfie"
                    })
                }
                if (post == null && moji.selfie.isNotEmpty() && jpeg == null) {
                    TextButton(
                        onClick = {
                            model.launch {
                                model.client.removeSelfie(moji.slot)
                                model.refreshRealMojis()
                                dismiss()
                            }
                        },
                        enabled = !model.busy,
                    ) { Text("Remove selfie") }
                }
                model.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (post != null || jpeg != null) {
                Button(
                    onClick = {
                        model.launch {
                            if (jpeg != null) {
                                model.client.saveSelfie(moji.slot, jpeg)
                                photo = null
                                model.refreshRealMojis()
                            }
                            if (post != null) model.reactWithSlot(post, moji.slot)
                            dismiss()
                        }
                    },
                    enabled = !model.busy,
                ) {
                    Text(when {
                        post == null -> "Save selfie"
                        jpeg == null -> "React"
                        else -> "Save and react"
                    })
                }
            }
        },
        dismissButton = { TextButton(dismiss, enabled = !model.busy) { Text("Cancel") } },
    )
}
