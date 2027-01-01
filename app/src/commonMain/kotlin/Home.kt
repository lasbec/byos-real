package byosreal

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun date(seconds: Long): String {
    val time = Instant.fromEpochSeconds(seconds).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${time.date}  ·  ${time.time.toString().take(5)}"
}

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun lateLabel(capturedAt: Long?, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    if (capturedAt == null) return "Late"
    val local = Instant.fromEpochSeconds(capturedAt).toLocalDateTime(zone)
    return "Late · ${local.time.toString().take(5)}"
}

internal fun postingWindow(prompt: Prompt, now: Long): String {
    val remaining = prompt.deadline - now.coerceAtLeast(prompt.start)
    if (remaining <= 0) return "Window closed · You can still post"
    val minutes = remaining / 60 % 60
    val seconds = (remaining % 60).toString().padStart(2, '0')
    val time = if (remaining < 3600) "$minutes:$seconds" else {
        "${remaining / 3600}:${minutes.toString().padStart(2, '0')}:$seconds"
    }
    return "$time left to post on time"
}

@OptIn(kotlin.time.ExperimentalTime::class)
@Composable
private fun PostingWindow(prompt: Prompt) {
    val now by produceState(Clock.System.now().epochSeconds, prompt) {
        while (true) {
            val instant = Clock.System.now()
            value = instant.epochSeconds
            if (value >= prompt.deadline) break
            delay(1000L - instant.nanosecondsOfSecond / 1_000_000)
        }
    }
    Surface(
        color = if (now < prompt.deadline) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        shape = corners,
        modifier = Modifier.padding(vertical = 12.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Timer, null, Modifier.size(20.dp))
            Spacer(Modifier.width(controlGap))
            Text(postingWindow(prompt, now), fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Home(model: Community, today: Updates) {
    val post = model.selected
    val draft = model.draft
    val title = when {
        post != null -> "Conversation"
        draft != null -> "Preview"
        else -> model.tab.name
    }
    Column(Modifier.fillMaxSize()) {
        val feed = model.tab == Tab.Today && post == null && draft == null
        val friends = model.tab == Tab.Friends && post == null && draft == null
        val matches = if (friends) model.matches else null
        val edge = if (feed) 0.dp else screenEdge
        if (!feed) HomeHeader(model, title, post != null || draft != null)
        model.downloaded?.let { DownloadProgress(it, model::cancelDownload) }
        PullToRefreshBox(isRefreshing = model.refreshing, onRefresh = model::refresh, modifier = Modifier.weight(1f)) {
            key(title, matches != null) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = edge, end = edge, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(sectionGap),
                ) {
                    when {
                        draft != null -> item {
                            PostingWindow(today.current)
                            ExcusePicker(model, today)
                            TitleField(model.title) { model.title = it }
                            PhotoPair(model, null, draft, remember(draft) { Inset() })
                            Text("Share both photos as ${model.username} on ${model.server}",
                                Modifier.padding(vertical = 14.dp))
                            Button(model::publish, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Post now") }
                            TextButton(model::capture, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Retake") }
                        }
                        post != null -> {
                            item { PostItem(model, post, false) }
                            item { ReplyForm(model) }
                            item { RealMojiPicker(model) }
                            items(model.replies, key = { it.id }) { ReplyRow(model, it) }
                        }
                        model.tab == Tab.Today -> {
                            item { HomeHeader(model, title, false) }
                            if (!today.unlocked) item {
                                Column(Modifier.padding(horizontal = screenEdge)) { LockedFeed(model, today.current) }
                            }
                            items(today.posts, key = { it.id }) { PostItem(model, it, true) }
                        }
                        model.tab == Tab.Memories -> {
                            if (model.memories.isEmpty() && !model.busy && !model.refreshFailed) {
                                item { Text("Your previous posts will appear here.") }
                            }
                            items(model.memories, key = { it.post.id }) {
                                MemoryHeading(model, it)
                                PostItem(model, it.post, false)
                            }
                            if (model.more) item {
                                TextButton(model::loadMore, enabled = !model.busy) { Text("Earlier memories") }
                            }
                        }
                        friends -> {
                            if (matches != null) {
                                if (matches.isEmpty()) item { Text("No active members found.") }
                                items(matches, key = { "match:${it.username}" }) { FriendMatch(model, it) }
                                item { HorizontalDivider() }
                            }
                            val groups = model.friends.groupBy { it.state }
                            items(groups["incoming"].orEmpty(), key = { it.username }) { FriendRow(model, it) }
                            items(groups["outgoing"].orEmpty(), key = { it.username }) { FriendRow(model, it) }
                            items(groups["friends"].orEmpty(), key = { it.username }) { FriendRow(model, it) }
                        }
                        model.tab == Tab.Invite -> {
                            model.inviteAccess?.takeIf { model.canInvite }?.let { access ->
                                item { InvitationForm(model, access) }
                                items(access.links, key = { it.id }) { InvitationRow(model, it, access.enabled) }
                            }
                        }
                        else -> item {
                            Text(model.username, style = MaterialTheme.typography.headlineSmall)
                            Text(model.server, Modifier.padding(vertical = 12.dp))
                            model.profile?.let { ProfileForm(model, it) }
                            RealMojiPicker(model)
                            Spacer(Modifier.height(16.dp))
                            Text("Daily prompt", fontWeight = FontWeight.SemiBold)
                            Text(date(today.current.start))
                            Text("To use another server, sign out first.", Modifier.padding(vertical = 12.dp))
                            OutlinedButton(model::signOut, enabled = !model.busy) { Text("Sign out") }
                            LaunchedEffect(model.server) { model.checkServerVersion() }
                            VersionFooter(model)
                        }
                    }
                }
            }
        }
        if (friends) FriendSearch(model)
    }
}

@Composable
private fun HomeHeader(model: Community, title: String, canGoBack: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = screenEdge - 8.dp, vertical = controlGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            IconButton(model::back, enabled = !model.busy) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
        } else {
            Logo(compact = true)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(model.server.removePrefix("https://"), style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(model::refresh, enabled = !model.busy) { Icon(Icons.Rounded.Refresh, "Refresh") }
    }
}

@Composable
private fun LockedFeed(model: Community, prompt: Prompt) {
    Landscape(Modifier.fillMaxWidth().aspectRatio(1.48f))
    Spacer(Modifier.height(20.dp))
    Text("Your moment", style = MaterialTheme.typography.headlineMedium)
    Text("Prompt at ${date(prompt.start)}", Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.primary)
    PostingWindow(prompt)
    model.today?.let { ExcusePicker(model, it) }
    Text("Post both photos to see today's feed. The server marks late uploads when it receives them.")
    Spacer(Modifier.height(22.dp))
    Button(model::capture, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = !model.busy) {
        Icon(Icons.Rounded.PhotoCamera, null)
        Spacer(Modifier.width(controlGap))
        Text("Take photos")
    }
}

@Composable
private fun PostItem(model: Community, post: Post, feed: Boolean) {
    var confirm by remember(post.id) { mutableStateOf(false) }
    val edge = if (feed) screenEdge else 0.dp
    Column(Modifier.padding(horizontal = edge)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(post.author, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (post.author == model.username) {
                IconButton({ confirm = true }) { Icon(Icons.Rounded.DeleteOutline, "Delete post") }
            }
        }
        if (post.locality.isNotEmpty()) Text(post.locality, style = MaterialTheme.typography.bodyMedium)
        PostDetails(model, post)
    }
    Box {
        val inset = remember(post.id) { Inset() }
        PhotoPair(model, post.id, null, inset, feed)
        if (feed && post.author != model.username && model.supports("todayReactions")) {
            val corner = if (inset.right) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
            TodayReaction(model, post, Modifier.align(corner).padding(12.dp))
        }
    }
    if (feed) {
        TextButton({ model.openPost(post) }, Modifier.padding(horizontal = edge), enabled = !model.busy) {
            Icon(Icons.Rounded.ChatBubbleOutline, null)
            Spacer(Modifier.width(controlGap))
            Text("Comments and reactions")
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete this post?") },
            text = { Text("Both photos and their replies will be permanently removed.") },
            confirmButton = {
                TextButton({ confirm = false; model.deletePost(post) }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PhotoPair(model: Community, id: String?, capture: Capture?, inset: Inset, feed: Boolean = false) {
    var frontLarge by remember(id, capture) { mutableStateOf(false) }
    val swap = if (frontLarge) "Enlarge rear photo" else "Enlarge front photo"
    val frame = if (feed) Modifier.padding(horizontal = 4.dp).aspectRatio(.8f) else Modifier.aspectRatio(.89f)
    Box(Modifier.fillMaxWidth().then(frame).onSizeChanged(inset::resizeFrame).clip(corners)
        .clickable(onClickLabel = swap) { frontLarge = !frontLarge }) {
        for (main in listOf(true, false)) {
            val camera = if (frontLarge == main) Camera.FRONT else Camera.REAR
            val layout = if (main) Modifier.fillMaxSize() else inset.modifier().padding(12.dp)
                .fillMaxWidth(.32f).aspectRatio(.82f).clip(corners)
                .background(MaterialTheme.colorScheme.surface).padding(3.dp).clip(corners)
            val cached = if (id != null && model.tab == Tab.Today) model.todayPhotos.key(id, camera) else null
            key(camera, cached) {
                val label = if (camera == Camera.FRONT) "Front photo" else "Rear photo"
                Photo(model, id ?: capture, label, layout, todayPhoto = cached) {
                    if (capture == null) model.client.photo(checkNotNull(id), camera)
                    else if (camera == Camera.FRONT) capture.front else capture.rear
                }
            }
        }
    }
}

@Composable
internal fun Photo(
    model: Community,
    id: Any?,
    label: String,
    modifier: Modifier,
    maxDimension: Int = 1536,
    todayPhoto: TodayPhotoCache.Key? = null,
    fetch: suspend () -> ByteArray,
) {
    var image by remember(id, label) { mutableStateOf(todayPhoto?.let { model.todayPhotos[it] }) }
    var failed by remember(id, label) { mutableStateOf(false) }
    var attempt by remember(id, label) { mutableIntStateOf(0) }
    LaunchedEffect(id, label, attempt) {
        if (image != null) return@LaunchedEffect
        try {
            val decoded = model.device.decode(fetch(), maxDimension)
            if (todayPhoto != null) model.todayPhotos[todayPhoto] = decoded
            image = decoded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failed = true
            if (error is ApiError && error.status == 401) model.failed(error)
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        image?.let { Image(it, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (failed) {
            FilledTonalIconButton({ failed = false; attempt++ }) {
                Icon(Icons.Rounded.Refresh, "Retry loading ${label.lowercase()}")
            }
        } else if (image == null) CircularProgressIndicator(Modifier.size(24.dp))
    }
}

@Composable
private fun FriendSearch(model: Community) {
    val name = model.friendName
    OutlinedTextField(name, { model.friendName = it },
        Modifier.fillMaxWidth().padding(horizontal = screenEdge, vertical = controlGap),
        label = { Text("Username or name") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { model.search() }),
        supportingText = { Text("Enter at least two characters.") },
        trailingIcon = {
            IconButton(model::search, enabled = model.canSearch) {
                Icon(Icons.Rounded.Search, "Search members")
            }
        })
}

@Composable
private fun FriendMatch(model: Community, person: Person) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (person.displayName.isNotBlank()) Text(person.displayName)
            Text("@${person.username}")
        }
        val state = model.friends.find { it.username == person.username }?.state
        when (state) {
            "friends" -> Text("Friends")
            "outgoing" -> Text("Request sent")
            else -> TextButton({ model.friend(person.username, true) }, enabled = !model.busy) {
                Text(if (state == "incoming") "Accept" else "Send request")
            }
        }
    }
}

@Composable
private fun FriendRow(model: Community, link: Relationship) {
    var profile by remember(link) { mutableStateOf<Profile?>(null) }
    profile?.let {
        AlertDialog(
            onDismissRequest = { profile = null },
            title = { Text(it.displayName.ifBlank { link.username }) },
            text = { Text("@${link.username}\n${it.bio}") },
            confirmButton = { TextButton({ profile = null }) { Text("Close") } },
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(enabled = link.state == "friends", onClickLabel = "View profile") {
            model.launch { profile = model.client.profile(link.username) }
        }.heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
            Text(link.username, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(when (link.state) {
                "incoming" -> "Wants to be friends"
                "outgoing" -> "Request sent"
                else -> "Friends"
            }, style = MaterialTheme.typography.bodySmall)
        }
        if (link.state == "incoming") {
            TextButton({ model.friend(link.username, true) }, enabled = !model.busy) { Text("Accept") }
        }
        TextButton({ model.friend(link.username, false) }, enabled = !model.busy) {
            Text(when (link.state) {
                "incoming" -> "Decline"
                "outgoing" -> "Cancel"
                else -> "Remove"
            })
        }
    }
    HorizontalDivider()
}

@Composable
private fun ReplyForm(model: Community) {
    OutlinedTextField(model.comment, { model.comment = it }, Modifier.fillMaxWidth(), label = { Text("Comment") },
        leadingIcon = {
            IconButton(model::captureReaction, enabled = !model.busy && model.pendingReaction == null) {
                Icon(Icons.Rounded.CameraAlt, "Take a photo comment")
            }
        },
        trailingIcon = {
            IconButton(model::sendComment, enabled = !model.busy && model.comment.isNotBlank()) {
                Icon(Icons.AutoMirrored.Rounded.Send, "Post comment")
            }
        })
    model.pendingReaction?.let { jpeg ->
        AlertDialog(
            onDismissRequest = { if (!model.busy) model.discardReaction() },
            title = { Text("Photo comment") },
            text = {
                Photo(model, jpeg, "Unsent photo", Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape),
                    maxDimension = 640) { jpeg }
            },
            confirmButton = { Button(model::sendReaction, enabled = !model.busy) { Text("Send") } },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.End) {
                    TextButton(model::discardReaction, enabled = !model.busy) { Text("Discard") }
                    TextButton(model::captureReaction, enabled = !model.busy) { Text("Retake") }
                }
            },
        )
    }
}

@Composable
private fun ReplyRow(model: Community, reply: Reply) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(reply.author, fontWeight = FontWeight.SemiBold)
            if (reply.realMoji != null) {
                RealMojiImage(model, reply.realMoji, reply.id)
            } else if (reply.text.isEmpty()) {
                Photo(model, reply.id, "Photo reaction", Modifier.size(100.dp).clip(CircleShape), maxDimension = 384) {
                    model.client.reaction(reply.id)
                }
            } else Text(reply.text)
        }
        if (reply.author == model.username) {
            val label = when {
                reply.realMoji != null -> "Remove RealMoji"
                reply.text.isEmpty() -> "Remove photo comment"
                else -> "Remove comment"
            }
            IconButton({ model.remove(reply) }, enabled = !model.busy) { Icon(Icons.Rounded.DeleteOutline, label) }
        }
    }
}

@Composable
private fun ProfileForm(model: Community, profile: Profile) {
    var input by remember(profile) { mutableStateOf(profile) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(profile.displayName.ifBlank { model.username }, style = MaterialTheme.typography.titleLarge)
        Text("Members can find you by name. Only friends can read your bio.")
        LocalityChoice(input) { input = it }
        OptionalProfileFields(input) { input = it }
        Button({ model.updateProfile(input) }, enabled = !model.busy && input != profile) { Text("Save profile") }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
internal fun LocalityChoice(profile: Profile, update: (Profile) -> Unit) {
    Text("Share your city or locality on daily posts?")
    Text("Only the name is shared. Turning this off affects future posts. Earlier names stay visible.",
        style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(controlGap)) {
        for (share in listOf(true, false)) {
            FilterChip(selected = profile.shareLocality == share,
                onClick = { update(profile.copy(shareLocality = share)) },
                label = { Text(if (share) "Yes" else "No") })
        }
    }
}

@Composable
internal fun OptionalProfileFields(profile: Profile, update: (Profile) -> Unit) {
    OutlinedTextField(profile.displayName, { if (it.length <= 60) update(profile.copy(displayName = it)) },
        Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
    OutlinedTextField(profile.bio, { if (it.length <= 300) update(profile.copy(bio = it)) },
        Modifier.fillMaxWidth(), label = { Text("About me (optional)") }, minLines = 2)
    Text("Take the first photo with")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(controlGap)) {
        for (camera in listOf("front", "rear")) {
            FilterChip(selected = profile.firstCamera == camera,
                onClick = { update(profile.copy(firstCamera = camera)) },
                label = { Text(if (camera == "front") "Front camera" else "Rear camera") })
        }
    }
}
