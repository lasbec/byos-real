package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.ktor.client.engine.mock.respond
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test

class TodayPhotoTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun evictLeastRecentlyUsedImagesAndIgnoreLateDecodesAfterAccessChanges() {
        val cache = TodayPhotoCache(maxPixels = 8)
        val posts = listOf(Post("a", "alice", false), Post("b", "bob", false))
        val feed = Updates(Prompt(1, 2), emptyList(), true, posts)
        cache.update(feed)
        val front = checkNotNull(cache.key("a", Camera.FRONT))
        val rear = checkNotNull(cache.key("a", Camera.REAR))
        val other = checkNotNull(cache.key("b", Camera.FRONT))
        val image = ImageBitmap(2, 2)
        cache[front] = image
        cache[rear] = ImageBitmap(2, 2)
        assertSame(image, cache[front])
        cache[other] = ImageBitmap(2, 2)
        assertNull(cache[rear])
        assertSame(image, cache[front])
        cache.update(feed.copy(current = Prompt(3, 4)))
        cache[front] = image
        assertNull(cache[front])
        assertNull(cache[other])
        val next = checkNotNull(cache.key("a", Camera.FRONT))
        cache[next] = image
        cache.update(feed.copy(current = Prompt(3, 4), unlocked = false, posts = emptyList()))
        assertNull(cache[next])
        assertNull(cache.key("a", Camera.FRONT))
    }

    @Test
    fun reuseBothPhotosAcrossTabsAndConversationsOnlyWhileVisibleInTheSession() {
        val decoded = mutableListOf<String>()
        val device = object : Device {
            override suspend fun capture(first: Camera) = error("Unexpected capture")
            override suspend fun reaction() = error("Unexpected reaction")
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap {
                decoded.add(jpeg.decodeToString())
                return ImageBitmap(20, 20)
            }
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        val post = Post("00000000-0000-0000-0000-000000000001", "bob", false)
        val feed = Updates(Prompt(1, 2), emptyList(), true, listOf(post),
            incomingRequestCount = 0, invitationRight = "none")
        var updates = feed
        val engine = v1Engine { request ->
            when (val path = request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(Json.encodeToString(updates))
                "front", "rear" -> respond(path)
                "friends", "replies", "realmojis" -> respond("[]")
                else -> error("Unexpected request to $path")
            }
        }
        lateinit var model: Community
        fun act(action: Community.() -> Unit) {
            ui.runOnIdle { model.action() }
            ui.waitUntil(7_000) { !model.busy }
            ui.waitForIdle()
        }
        fun checkPhotos(loads: Int) {
            val pair = hasContentDescription("Front photo") and hasContentDescription("Rear photo")
            ui.waitUntil(7_000) { ui.onAllNodes(pair).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(List(loads) { "front" } + List(loads) { "rear" }, decoded.sorted())
            assertEquals(2 * loads, engine.requestHistory.count { it.url.segments.last() in listOf("front", "rear") })
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent {
                    val scope = rememberCoroutineScope()
                    model = remember { Community(client, device, scope) }
                    Box(Modifier.size(320.dp, 720.dp)) { model.today?.let { Home(model, it) } }
                }
                act { signIn("https://home.test", "alice", "password") }
                checkPhotos(1)
                act { switchTo(Tab.Friends) }
                updates = feed.copy(posts = listOf(post.copy(title = "New title")))
                act { switchTo(Tab.Today) }
                checkPhotos(1)
                act { openPost(post) }
                checkPhotos(1)
                act { back() }
                checkPhotos(1)
                updates = feed.copy(posts = emptyList())
                act { refresh() }
                updates = feed
                act { refresh() }
                checkPhotos(2)
                act { signOut() }
                act { signIn("https://other.test", "alice", "password") }
                checkPhotos(3)
            }
        } finally {
            engine.close()
        }
    }
}
