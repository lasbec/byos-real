package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException

data class PreviousLogin(val address: String, val username: String)

interface LoginHistory {
    suspend fun remember(login: PreviousLogin)
    suspend fun page(offset: Int, limit: Int): List<PreviousLogin>
}

private const val pageSize = 5

@Composable
internal fun PreviousServers(history: LoginHistory, enabled: Boolean, select: (PreviousLogin) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var offset by remember { mutableIntStateOf(0) }
    var entries by remember(offset) { mutableStateOf<List<PreviousLogin>?>(null) }
    var failed by remember(offset) { mutableStateOf(false) }
    LaunchedEffect(history, offset) {
        try {
            entries = history.page(offset, pageSize + 1)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    if (offset == 0 && entries.isNullOrEmpty()) return
    Box {
        IconButton({ expanded = true }, enabled = enabled) {
            Icon(Icons.Rounded.ArrowDropDown, "Previous servers")
        }
        DropdownMenu(expanded, { expanded = false }) {
            val page = entries
            if (offset > 0) DropdownMenuItem({ Text("Previous") }, { offset -= pageSize })
            if (failed) Text("Could not load previous servers.")
            else if (page == null) LinearProgressIndicator()
            else {
                for (login in page.take(pageSize)) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(login.address)
                                Text(login.username, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = {
                            expanded = false
                            select(login)
                        },
                    )
                }
                if (page.size > pageSize) DropdownMenuItem({ Text("Next") }, { offset += pageSize })
            }
        }
    }
}
