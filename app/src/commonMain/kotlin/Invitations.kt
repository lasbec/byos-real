package byosreal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.serialization.Serializable

@Serializable
data class InviteAccess(
    val right: String,
    val enabled: Boolean,
    val maxDays: Int,
    val maxUses: Int,
    val links: List<InviteLink>,
)

@Serializable
data class InviteLink(
    val id: String,
    val code: String,
    val grant: String,
    val expires: Long,
    val uses: Long,
    val maxUses: Int,
)

@Serializable
internal data class InviteOptions(val days: Int, val maxUses: Int, val grant: String)

@Composable
internal fun InvitationForm(model: Community, access: InviteAccess) {
    var open by remember { mutableStateOf(false) }
    if (!access.enabled) {
        Text("Invitations are paused on this server.")
        return
    }
    OutlinedButton({ open = !open }) { Text(if (open) "Hide invitation options" else "Invite someone") }
    if (!open) return
    val extended = access.right == "extended"
    val daysRange = if (extended) 0..36500 else 1..access.maxDays
    val usesRange = if (extended) 0..Int.MAX_VALUE else 1..access.maxUses
    var days by remember(daysRange) { mutableStateOf(minOf(7, daysRange.last).toString()) }
    var uses by remember { mutableStateOf("1") }
    var grant by remember(extended) { mutableStateOf("none") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(controlGap)) {
        Text("Invite people to ${model.server}")
        Text(if (extended) "Use zero for no limit." else "Up to ${access.maxDays} days and ${access.maxUses} registrations.")
        OutlinedTextField(days, { days = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Valid for (days)") })
        OutlinedTextField(uses, { uses = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Registrations") })
        if (extended) {
            Text("Grant each new account")
            for ((value, label) in rights) {
                FilterChip(grant == value, { grant = value }, { Text(label) })
            }
        }
        Button(
            { model.createInvitation(days.toInt(), uses.toInt(), grant) },
            enabled = !model.busy && (days.toIntOrNull() ?: -1) in daysRange && (uses.toIntOrNull() ?: -1) in usesRange,
        ) { Text("Create invitation") }
    }
}

private val rights = mapOf("none" to "No right", "invitation" to "Invitation", "extended" to "Extended invitation")

@Composable
internal fun InvitationRow(model: Community, link: InviteLink, enabled: Boolean) {
    val expiry = if (link.expires == 0L) "No expiry" else "Until ${date(link.expires)}"
    val limit = if (link.maxUses == 0) "Unlimited" else "${link.maxUses - link.uses} remaining"
    Text("${link.code.take(6)} · ${rights[link.grant]}")
    Text("$expiry · $limit", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(controlGap)) {
        TextButton({
            model.launch { model.device.shareInvitation("${model.server.trimEnd('/')}/join#${link.code}") }
        }, enabled = enabled && !model.busy) { Text("Share link") }
        TextButton({ model.revokeInvitation(link) }, enabled = !model.busy) { Text("Revoke") }
    }
}
