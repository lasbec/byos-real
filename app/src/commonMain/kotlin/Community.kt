package byosreal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

data class Capture(val front: ByteArray, val rear: ByteArray, val capturedAt: Long? = null) {
    companion object {
        fun fromSequence(first: Camera, initial: ByteArray, second: ByteArray, capturedAt: Long? = null): Capture =
            if (first == Camera.FRONT) Capture(initial, second, capturedAt) else Capture(second, initial, capturedAt)
    }
}

interface Device {
    val appUpdates: AppUpdates? get() = null
    val loginHistory: LoginHistory? get() = null
    suspend fun locality(): String? = null
    fun shareInvitation(link: String) = Unit
    val supportsScan: Boolean get() = false
    suspend fun scan(): String? = null
    suspend fun save(file: MemoryDownload, transfer: MemoryTransfer): Boolean = false
    suspend fun capture(first: Camera): Capture?
    suspend fun reaction(): ByteArray?
    suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap
    fun schedule(prompts: List<Prompt>)
}

enum class Tab { Today, Friends, Invite, Memories, Profile }

class Community(val client: ByosClient, val device: Device, private val scope: CoroutineScope) {
    internal val appUpdates = device.appUpdates?.let { UpdateState(it, scope) }
    internal var selectedAddress by mutableStateOf("")
    internal val currentAddress get() = saved?.address ?: server.ifEmpty { selectedAddress }
    var saved by mutableStateOf(client.savedSession())
        private set
    var server by mutableStateOf("")
        private set
    var username by mutableStateOf("")
        private set
    internal val todayPhotos = TodayPhotoCache()
    private var snapshot by mutableStateOf<Updates?>(null)
    var today: Updates?
        get() = snapshot
        private set(value) {
            if (value !== snapshot) todayPhotos.update(value)
            snapshot = value
        }
    var profile by mutableStateOf<Profile?>(null)
        private set
    var inviteAccess by mutableStateOf<InviteAccess?>(null)
        private set
    var friends by mutableStateOf(emptyList<Relationship>())
        private set
    val incomingRequests get() = today?.incomingRequestCount ?: friends.count { it.state == "incoming" }
    val canInvite get() = when (today?.invitationRight ?: inviteAccess?.right) {
        "invitation", "extended" -> true
        else -> false
    }
    var matches by mutableStateOf<List<Person>?>(null)
        private set
    private var query by mutableStateOf("")
    var friendName: String
        get() = query
        set(value) {
            query = value
            matches = null
        }
    var memories by mutableStateOf(emptyList<Memory>())
        private set
    var downloaded by mutableStateOf<Long?>(null)
        private set
    private var downloadJob: Job? = null
    var more by mutableStateOf(false)
        private set
    var tab by mutableStateOf(Tab.Today)
        private set
    var busy by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var refreshFailed by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var selected by mutableStateOf<Post?>(null)
        private set
    var replies by mutableStateOf(emptyList<Reply>())
        private set
    var realMojis by mutableStateOf(emptyList<RealMoji>())
        private set
    var comment by mutableStateOf("")
    var pendingReaction by mutableStateOf<ByteArray?>(null)
        private set
    var title by mutableStateOf("")
    var draft by mutableStateOf<Capture?>(null)
        private set

    fun launch(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (refreshing && (error !is ApiError || error.status != 401)) refreshFailed = true
                else failed(error)
            } finally {
                refreshing = false
                busy = false
            }
        }
    }

    fun supports(feature: String) = client.supports(feature)

    internal suspend fun checkServerVersion() {
        val address = runCatching { origin(currentAddress) }.getOrNull() ?: return
        try {
            client.serverVersions(address)
        } catch (_: DiscoveryFailure) {
            return
        }
    }

    fun failed(error: Exception) {
        message = when (error) {
            is IncompatibleApi -> if (error.updateApp) "Update Hunlov to connect to this newer server."
                else "This server needs an update. Contact its operator."
            is DiscoveryFailure -> "Could not check server compatibility. Check the connection and try again."
            is ApiError -> when (error.status) {
                400 -> "Check your details and photo format."
                401 -> {
                    val signedIn = today != null
                    reset()
                    if (signedIn) "Session ended. Please sign in again." else "Check your username and password."
                }
                403 -> when (error.invitationStatus) {
                    "expired" -> "This invitation has expired. Ask for a new one."
                    "revoked" -> "This invitation was revoked. Ask for a new one."
                    "exhausted" -> "All places on this invitation have been taken."
                    "invalid" -> "Check your invitation code."
                    else -> if (today == null) "Registration is closed." else "This action is no longer allowed."
                }
                404 -> "That member or post is unavailable."
                409 -> if (today == null) "Username unavailable." else "This moment has changed. Refresh your feed."
                413 -> "This photo is too large. Use a smaller image."
                else -> "Server unavailable. Try again."
            }
            is IllegalArgumentException -> "Check the server address and input."
            else -> "Could not complete the request. Check the connection and try again."
        }
    }

    fun resume() = launch {
        val account = checkNotNull(saved)
        val updates = client.resume(account)
        server = account.address
        username = account.username
        saved = null
        applyUpdates(updates)
    }

    fun register(
        address: String,
        name: String,
        password: String,
        invitation: String,
        profile: Profile,
        onRegistered: (RegistrationResult) -> Unit,
    ) = launch {
        val result = client.register(address, name, password, invitation, profile)
        onRegistered(result)
        if (result == RegistrationResult.CREATED) startSession(address, name, password)
    }

    fun signIn(address: String, name: String, password: String) = launch {
        startSession(address, name, password)
    }

    private suspend fun startSession(address: String, name: String, password: String) {
        val updates = client.signIn(address, name, password)
        server = origin(address)
        username = name
        applyUpdates(updates)
        try {
            device.loginHistory?.remember(PreviousLogin(server, name))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = "Signed in, but this server could not be saved to your history."
        }
    }

    private fun applyUpdates(updates: Updates) {
        if (updates.current != today?.current || updates.unlocked) discard()
        selected?.let { open ->
            val current = updates.posts.find { it.id == open.id }
            if (current == null) closePost() else selected = current
        }
        today = updates
        if (updates.invitationRight != null && updates.invitationRight != inviteAccess?.right) inviteAccess = null
        if (tab == Tab.Invite && !canInvite) tab = Tab.Friends
        device.schedule(updates.upcoming)
    }

    fun refresh() = launch { refreshContent() }

    fun poll() = launch { refreshContent(polling = true) }

    private suspend fun refreshContent(polling: Boolean = false) {
        refreshing = true
        val updates = client.refresh()
        applyUpdates(updates)
        if (tab == Tab.Invite || updates.invitationRight == null) refreshInvitations()
        if (tab == Tab.Friends || updates.incomingRequestCount == null) friends = client.friends()
        when (tab) {
            Tab.Profile -> {
                profile = client.profile(username)
                refreshRealMojis()
            }
            Tab.Memories -> if (!polling || memories.size <= 30) loadPage(null)
            else -> selected?.let {
                replies = client.replies(it.id)
                refreshRealMojis()
            }
        }
        refreshFailed = false
    }

    fun switchTo(next: Tab) {
        if (busy || (next == Tab.Invite && !canInvite)) return
        closePost()
        tab = next
        if (next == Tab.Memories) {
            memories = emptyList()
            more = false
        }
        refresh()
    }

    fun updateProfile(input: Profile) = launch {
        client.editProfile(username, input)
        profile = input
        today = today?.copy(firstCamera = input.firstCamera, shareLocality = input.shareLocality == true)
        message = "Profile saved."
    }

    private suspend fun refreshInvitations() {
        val access = client.invitations()
        inviteAccess = access
        if (today?.invitationRight != null) today = today?.copy(invitationRight = access.right)
        if (tab == Tab.Invite && !canInvite) tab = Tab.Friends
    }

    fun createInvitation(days: Int, uses: Int, grant: String) = launch {
        client.createInvitation(days, uses, grant)
        refreshInvitations()
    }

    fun revokeInvitation(link: InviteLink) = launch {
        client.revokeInvitation(link.id)
        refreshInvitations()
    }

    val canSearch get() = !busy && friendName.trim().characters() >= 2

    fun search() {
        if (!canSearch) return
        val requested = friendName.trim()
        launch {
            val results = client.search(requested)
            if (requested == friendName.trim()) matches = results
        }
    }

    fun friend(name: String, approve: Boolean) = launch {
        client.setFriend(name, approve)
        if (approve) {
            friendName = ""
            message = if (friends.any { it.username == name }) "Request accepted." else "Request sent to @$name."
        }
        refreshContent()
    }

    private suspend fun loadPage(before: Long?) {
        val page = client.memories(before)
        more = page.size == 30
        memories = if (before == null) page else memories + page
    }

    fun download(memory: Memory, selection: MemorySelection) = launch {
        try {
            val file = MemoryDownload(memory, selection)
            downloadJob = currentCoroutineContext().job
            val saved = device.save(file) { write ->
                downloaded = 0L
                var bytes = 0L
                client.download(file) { buffer, count ->
                    write(buffer, count)
                    bytes += count
                    downloaded = bytes
                }
            }
            if (saved) message = "Download complete."
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is ApiError && error.status == 401) throw error
            message = "Download failed. Check your connection and free space, then try again."
        } finally {
            downloadJob = null
            downloaded = null
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun loadMore() = launch {
        if (more) loadPage(memories.lastOrNull()?.start)
    }

    fun capture() = launch {
        val first = if (today?.firstCamera == "rear") Camera.REAR else Camera.FRONT
        device.capture(first)?.let { draft = it }
    }

    fun discard() {
        title = ""
        draft = null
    }

    fun publish() = launch {
        val pair = checkNotNull(draft)
        val snapshot = checkNotNull(today)
        val name = if (snapshot.shareLocality) {
            try {
                device.locality()?.trim()?.takeIf { it.isNotEmpty() && it.characters() <= 64 && it.none(Char::isISOControl) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } else null
        client.publish(snapshot.current.start, pair.front, pair.rear, title, pair.capturedAt, name)
        discard()
        refreshContent()
    }

    fun chooseExcuse(prompt: Prompt, text: String) = launch {
        client.chooseExcuse(prompt.start, text)
        applyUpdates(client.refresh())
    }

    fun removeExcuse(post: Post) = launch {
        client.removeExcuse(post.id)
        memories = memories.map { if (it.post.id == post.id) it.copy(post = post.copy(excuse = "")) else it }
        applyUpdates(client.refresh())
    }

    fun editTitle(post: Post, input: String) = launch {
        client.editTitle(post.id, input)
        val edited = post.copy(title = input)
        if (selected?.id == post.id) selected = edited
        memories = memories.map { if (it.post.id == post.id) it.copy(post = edited) else it }
        applyUpdates(client.refresh())
    }

    fun deletePost(post: Post) = launch {
        client.deletePost(post.id)
        memories = memories.filterNot { it.post.id == post.id }
        closePost()
        today?.let { feed ->
            if (feed.posts.any { it.id == post.id }) today = feed.copy(unlocked = false, posts = emptyList())
        }
        refreshContent()
    }

    fun openPost(post: Post) = launch {
        replies = client.replies(post.id)
        selected = post
        refreshRealMojis()
    }

    internal suspend fun refreshRealMojis() {
        realMojis = client.realMojis()
    }

    internal suspend fun reactWithSlot(post: Post, slot: Int) {
        client.setRealMoji(post.id, slot)
        showReaction(post.id, realMojis.find { it.slot == slot })
        if (selected?.id == post.id) replies = client.replies(post.id)
    }

    private fun showReaction(id: String, reaction: RealMoji?) {
        if (!supports("todayReactions")) return
        val snapshot = today ?: return
        today = snapshot.copy(posts = snapshot.posts.map {
            if (it.id == id) it.copy(myRealMoji = reaction) else it
        })
        if (selected?.id == id) selected = selected?.copy(myRealMoji = reaction)
    }

    fun back() {
        if (busy) return
        closePost()
        discard()
    }

    fun closePost() {
        selected = null
        replies = emptyList()
        comment = ""
        pendingReaction = null
    }

    fun sendComment() = launch {
        val post = checkNotNull(selected)
        val text = comment
        replies = replies + client.comment(post.id, text)
        if (comment == text) comment = ""
    }

    fun captureReaction() = launch {
        device.reaction()?.let { pendingReaction = it }
    }

    fun sendReaction() = launch {
        val post = checkNotNull(selected)
        val photo = pendingReaction ?: return@launch
        replies = replies + client.react(post.id, photo)
        pendingReaction = null
    }

    fun discardReaction() {
        pendingReaction = null
    }

    fun remove(reply: Reply) = launch {
        client.deleteReply(reply.id)
        replies = replies.filterNot { it.id == reply.id }
        if (reply.realMoji != null) selected?.let { showReaction(it.id, null) }
    }

    fun signOut() = launch {
        try {
            client.signOut()
        } finally {
            reset()
        }
    }

    private fun reset() {
        if (today != null || saved != null) selectedAddress = ""
        saved = null
        server = ""
        username = ""
        today = null
        refreshFailed = false
        tab = Tab.Today
        memories = emptyList()
        profile = null
        realMojis = emptyList()
        inviteAccess = null
        friends = emptyList()
        friendName = ""
        more = false
        discard()
        closePost()
        device.schedule(emptyList())
    }
}
