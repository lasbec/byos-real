package byosreal

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun resourceId(id: String): String {
    require(Regex("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}").matches(id))
    return id
}

internal val usernamePattern = Regex("[a-zA-Z0-9_-]{1,40}")

@Serializable
data class Prompt(val start: Long, val deadline: Long)

@Serializable
data class Post(val id: String, val author: String, val late: Boolean, val title: String = "", val excuse: String = "",
    val capturedAt: Long? = null, val locality: String = "", val myRealMoji: RealMoji? = null)

@Serializable
data class Updates(
    val current: Prompt,
    val upcoming: List<Prompt>,
    val unlocked: Boolean,
    val posts: List<Post>,
    val firstCamera: String = "front",
    val recentExcuses: List<String> = emptyList(),
    val pendingExcuse: String = "",
    val incomingRequestCount: Int? = null,
    val invitationRight: String? = null,
    val shareLocality: Boolean = false,
)

@Serializable
data class ServerInfo(val registration: String)

@Serializable
internal data class Discovery(
    val apiVersions: Set<Int>,
    val capabilities: Set<String> = emptySet(),
    val serverVersion: String? = null,
) {
    init {
        require(apiVersions.isNotEmpty() && apiVersions.all { it > 0 })
    }

    fun negotiate(supported: Set<Int> = setOf(1)): Int =
        apiVersions.intersect(supported).maxOrNull() ?: throw IncompatibleApi(apiVersions.min() > supported.max())
}

internal data class ServerRelease(val address: String, val version: String?)

class IncompatibleApi(val updateApp: Boolean) : Exception()
class DiscoveryFailure(cause: Throwable) : Exception(cause)

@Serializable
private data class Registration(val username: String, val password: String, val invitation: String,
    val displayName: String, val bio: String, val firstCamera: String, val shareLocality: Boolean)

enum class RegistrationResult { CREATED, PENDING }

data class Invitation(val server: String, val code: String) {
    companion object {
        fun parse(link: String): Invitation {
            val url = Url(link)
            require(url.encodedPath == "/join" && url.parameters.isEmpty())
            require(Regex("[A-Za-z0-9_-]{1,128}").matches(url.fragment))
            return Invitation(origin(link.substringBefore("#").removeSuffix("/join")), url.fragment)
        }
    }
}

internal fun origin(server: String): String {
    val url = Url(server)
    require(url.protocol == URLProtocol.HTTPS && server.startsWith("https://", ignoreCase = true))
    require(url.host.isNotEmpty() && url.user == null && url.password == null)
    require(url.encodedPath in listOf("", "/") && url.parameters.isEmpty() && url.fragment.isEmpty())
    return url.toString().trimEnd('/').lowercase().removeSuffix(":443")
}

@Serializable
private data class Credentials(val username: String, val password: String)

@Serializable
private data class Session(val token: String)

@Serializable
data class Profile(val displayName: String, val bio: String, val firstCamera: String = "front",
    val shareLocality: Boolean? = null)

@Serializable
data class Person(val username: String, val displayName: String)

@Serializable
data class Relationship(val username: String, val state: String)

@Serializable
data class Memory(val start: Long, val post: Post, val date: String)

@Serializable
data class RealMoji(val slot: Int, val emoji: String, val selfie: String = "")

@Serializable
data class Reply(val id: String, val author: String, val text: String, val realMoji: RealMoji? = null)

@Serializable
private data class Comment(val text: String)

enum class Camera { FRONT, REAR }

class ApiError(val status: Int, val invitationStatus: String? = null) : Exception("Server returned HTTP $status")

@Serializable
class SavedSession(val address: String, val username: String, val token: String)

interface SessionStorage {
    fun load(): SavedSession?
    fun save(session: SavedSession?)
}

class ByosClient(engine: HttpClientEngine, private val storage: SessionStorage? = null) : AutoCloseable {
    private val http = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 90_000
        }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val lastRelease = MutableStateFlow<ServerRelease?>(null)
    internal val serverRelease = lastRelease.asStateFlow()
    private var capabilities = emptySet<String>()
    private var base: String? = null
    private var session: Session? = null

    private var updatesTag: String? = null
    var updates: Updates? = null
        private set

    fun savedSession(): SavedSession? = storage?.load()

    suspend fun resume(saved: SavedSession): Updates = lock.withLock {
        check(session == null)
        base = connect(saved.address)
        session = Session(saved.token)
        try {
            refreshLocked()
        } catch (failure: Throwable) {
            clear()
            throw failure
        }
    }

    suspend fun invitations(): InviteAccess = lock.withLock {
        json.decodeFromString<InviteAccess>(send("invitations").bodyAsText())
    }

    suspend fun createInvitation(days: Int, maxUses: Int, grant: String): Unit = lock.withLock {
        send("invitations", HttpMethod.Post, json.encodeToString(InviteOptions(days, maxUses, grant)))
    }

    suspend fun revokeInvitation(id: String): Unit = lock.withLock {
        send("invitations/${resourceId(id)}", HttpMethod.Delete)
    }

    fun supports(feature: String) = feature in capabilities

    private suspend fun publicInfo(endpoint: String): ServerInfo {
        val response = http.get("$endpoint/server")
        if (response.status.value != 200) throw ApiError(response.status.value)
        return json.decodeFromString<ServerInfo>(response.bodyAsText()).also {
            check(it.registration in setOf("invite", "open", "approval", "closed"))
        }
    }

    private suspend fun discover(address: String): Pair<Discovery, ServerInfo?> = try {
        val response = http.get("$address/api")
        when (response.status.value) {
            200 -> json.decodeFromString<Discovery>(response.bodyAsText()) to null
            404 -> Discovery(setOf(1)) to publicInfo("$address/api/v1")
            else -> error("Discovery returned HTTP ${response.status.value}")
        }.also { (discovery, _) ->
            lastRelease.value = ServerRelease(address, discovery.serverVersion?.trim()?.ifEmpty { null })
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw DiscoveryFailure(error)
    }

    suspend fun serverVersions(server: String): Set<Int> = discover(origin(server)).first.apiVersions

    private suspend fun connect(server: String): String {
        val address = origin(server)
        val discovery = discover(address).first
        val version = discovery.negotiate()
        capabilities = discovery.capabilities
        return "$address/api/v$version"
    }

    suspend fun serverInfo(server: String): ServerInfo = lock.withLock {
        check(session == null)
        val address = origin(server)
        val (discovery, legacy) = discover(address)
        legacy ?: publicInfo("$address/api/v${discovery.negotiate()}")
    }

    suspend fun register(
        server: String,
        username: String,
        password: String,
        invitation: String = "",
        profile: Profile,
    ): RegistrationResult = lock.withLock {
        check(session == null)
        require(usernamePattern.matches(username))
        require(password.encodeToByteArray().size in 12..72)
        val body = json.encodeToString(Registration(
            username, password, invitation, profile.displayName, profile.bio, profile.firstCamera,
            requireNotNull(profile.shareLocality),
        ))
        val response = send("registrations", HttpMethod.Post, body, connect(server))
        if (response.status.value == 202) RegistrationResult.PENDING else RegistrationResult.CREATED
    }

    suspend fun signIn(server: String, username: String, password: String): Updates = lock.withLock {
        check(session == null) { "Sign out before switching servers" }
        require(usernamePattern.matches(username))
        base = connect(server)
        try {
            val response = send("session", HttpMethod.Post, json.encodeToString(Credentials(username, password)))
            val authenticated = json.decodeFromString<Session>(response.bodyAsText())
            session = authenticated
            refreshLocked().also {
                storage?.save(SavedSession(origin(server), username, authenticated.token))
            }
        } catch (failure: Throwable) {
            clear()
            throw failure
        }
    }

    suspend fun signOut() = lock.withLock {
        try {
            if (session != null) send("session", HttpMethod.Delete)
        } finally {
            clear()
            storage?.save(null)
        }
    }

    suspend fun refresh(): Updates = lock.withLock { refreshLocked() }

    suspend fun publish(
        prompt: Long, front: ByteArray, rear: ByteArray, title: String = "", capturedAt: Long? = null,
        locality: String? = null,
    ): Post = lock.withLock {
        require(prompt == updates?.current?.start)
        val jpeg = Headers.build { append(HttpHeaders.ContentType, "image/jpeg") }
        val body = MultiPartFormDataContent(
            formData {
                locality?.let { append("locality", it) }
                capturedAt?.let { append("capturedAt", it.toString()) }
                if (title.isNotEmpty()) append("title", title)
                append("front", front, jpeg)
                append("rear", rear, jpeg)
            },
        )
        val response = send("posts/$prompt", HttpMethod.Post, body)
        json.decodeFromString<Post>(response.bodyAsText())
    }

    suspend fun profile(name: String): Profile = lock.withLock {
        require(usernamePattern.matches(name))
        json.decodeFromString<Profile>(send("profiles/$name").bodyAsText())
    }

    suspend fun editProfile(name: String, profile: Profile): Unit = lock.withLock {
        require(usernamePattern.matches(name))
        send("profiles/$name", HttpMethod.Put, json.encodeToString(profile))
    }

    suspend fun friends(): List<Relationship> = lock.withLock {
        json.decodeFromString<List<Relationship>>(send("friends").bodyAsText())
    }

    suspend fun search(query: String): List<Person> = lock.withLock {
        json.decodeFromString<List<Person>>(send("people?q=${query.trim().encodeURLParameter()}").bodyAsText())
    }

    suspend fun setFriend(username: String, approve: Boolean) = lock.withLock {
        require(usernamePattern.matches(username))
        send("friends/$username", if (approve) HttpMethod.Put else HttpMethod.Delete)
        updates = null
    }

    suspend fun memories(before: Long? = null): List<Memory> = lock.withLock {
        val path = if (before == null) "memories" else "memories?before=$before"
        json.decodeFromString<List<Memory>>(send(path).bodyAsText())
    }

    suspend fun download(file: MemoryDownload, write: (ByteArray, Int) -> Unit) = lock.withLock {
        http.prepareGet("${checkNotNull(base)}/memories/${file.path}") {
            bearerAuth(checkNotNull(session).token)
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = 90_000
            }
        }.execute { response ->
            checkResponse(response)
            check(response.status.value == 200 && response.contentType()?.withoutParameters().toString() == file.type)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            while (true) {
                val count = channel.readAvailable(buffer)
                if (count < 0) break
                write(buffer, count)
                bytes += count
            }
            channel.closedCause?.let { throw it }
            check(bytes > 0 && (response.contentLength() ?: bytes) == bytes)
        }
    }

    suspend fun replies(id: String): List<Reply> = lock.withLock {
        json.decodeFromString<List<Reply>>(send("photos/${resourceId(id)}/replies").bodyAsText())
    }

    suspend fun comment(id: String, text: String): Reply = lock.withLock {
        val body = json.encodeToString(Comment(text))
        val response = send("photos/${resourceId(id)}/replies", HttpMethod.Post, body)
        json.decodeFromString<Reply>(response.bodyAsText())
    }

    suspend fun realMojis(): List<RealMoji> = lock.withLock {
        json.decodeFromString<List<RealMoji>>(send("realmojis").bodyAsText())
    }

    suspend fun selfie(slot: Int): ByteArray = lock.withLock {
        send("realmojis/$slot").body<ByteArray>()
    }

    suspend fun saveSelfie(slot: Int, jpeg: ByteArray): Unit = lock.withLock {
        send("realmojis/$slot", HttpMethod.Put, reactionBody(jpeg))
    }

    suspend fun removeSelfie(slot: Int): Unit = lock.withLock {
        send("realmojis/$slot", HttpMethod.Delete)
    }

    suspend fun setRealMoji(id: String, slot: Int): Unit = lock.withLock {
        send("photos/${resourceId(id)}/realmoji/$slot", HttpMethod.Put)
    }

    private fun reactionBody(jpeg: ByteArray): MultiPartFormDataContent {
        val headers = Headers.build { append(HttpHeaders.ContentType, "image/jpeg") }
        return MultiPartFormDataContent(formData { append("reaction", jpeg, headers) })
    }

    suspend fun react(id: String, jpeg: ByteArray): Reply = lock.withLock {
        val response = send("photos/${resourceId(id)}/replies", HttpMethod.Post, reactionBody(jpeg))
        json.decodeFromString<Reply>(response.bodyAsText())
    }

    suspend fun reaction(id: String): ByteArray = lock.withLock {
        send("replies/${resourceId(id)}").body<ByteArray>()
    }

    suspend fun deleteReply(id: String): Unit = lock.withLock {
        send("replies/${resourceId(id)}", HttpMethod.Delete)
    }

    suspend fun photo(id: String, camera: Camera): ByteArray = lock.withLock {
        send("photos/${resourceId(id)}/${camera.name.lowercase()}").body<ByteArray>()
    }

    suspend fun excuses(): List<String> = lock.withLock {
        json.decodeFromString<List<String>>(send("excuses").bodyAsText())
    }

    suspend fun chooseExcuse(prompt: Long, text: String): Unit = lock.withLock {
        send("excuses/$prompt", HttpMethod.Put, json.encodeToString(mapOf("text" to text)))
    }

    suspend fun removeExcuse(id: String): Unit = lock.withLock {
        send("photos/${resourceId(id)}/excuse", HttpMethod.Delete)
    }

    suspend fun editTitle(id: String, title: String): Unit = lock.withLock {
        send("photos/${resourceId(id)}/title", HttpMethod.Put, json.encodeToString(mapOf("title" to title)))
    }

    suspend fun deletePost(id: String) = lock.withLock {
        send("photos/${resourceId(id)}", HttpMethod.Delete)
        updates = null
    }

    private suspend fun refreshLocked(): Updates {
        val previous = updates
        val validator = previous?.let { updatesTag }
        val response = send("updates", validator = validator)
        if (response.status.value == 304) return checkNotNull(previous)
        val snapshot = json.decodeFromString<Updates>(response.bodyAsText())
        updatesTag = response.headers[HttpHeaders.ETag]
        updates = snapshot
        return snapshot
    }

    private suspend fun send(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        payload: Any? = null,
        endpoint: String = checkNotNull(base),
        validator: String? = null,
    ): HttpResponse {
        val response = http.request("$endpoint/$path") {
            this.method = method
            validator?.let { header(HttpHeaders.IfNoneMatch, it) }
            session?.let { bearerAuth(it.token) }
            if (payload is String) contentType(ContentType.Application.Json)
            if (payload != null) setBody(payload)
        }
        if (validator != null && response.status.value == 304 && response.headers[HttpHeaders.ETag] == validator) {
            return response
        }
        checkResponse(response)
        return response
    }

    private fun checkResponse(response: HttpResponse) {
        if (response.status.value == 401) {
            clear()
            storage?.save(null)
        }
        if (!response.status.isSuccess()) throw ApiError(response.status.value, response.headers["Invitation-Status"])
    }

    private fun clear() {
        updatesTag = null
        updates = null
        session = null
        capabilities = emptySet()
        base = null
    }

    override fun close() {
        clear()
        http.close()
    }
}
