package byosreal

import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest

class CommunityTest {
    @Test
    fun locationIsOptionalAndOnlyRequestedAfterOptIn() = runTest {
        for (sharing in listOf(false, true)) {
            var lookups = 0
            var uploads = 0
            val device = object : Device {
                override suspend fun locality(): String? {
                    if (++lookups == 1) throw SecurityException()
                    return null
                }
                override suspend fun capture(first: Camera) = Capture(byteArrayOf(1), byteArrayOf(2))
                override suspend fun reaction(): ByteArray? = null
                override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = error("No preview")
                override fun schedule(prompts: List<Prompt>) = Unit
            }
            val engine = v1Engine { request ->
                when (request.url.segments.last()) {
                    "session" -> respond("""{"token":"test"}""")
                    "updates" -> respond(
                        """{"current":{"start":10,"deadline":130},"upcoming":[],"unlocked":false,
                            "posts":[],"incomingRequestCount":0,"invitationRight":"none","shareLocality":$sharing}""",
                    )
                    "10" -> {
                        uploads++
                        respond("""{"id":"test","author":"alice","late":false}""", HttpStatusCode.Created)
                    }
                    else -> error("Unexpected request")
                }
            }
            suspend fun finish() = coroutineContext.job.children.toList().joinAll()
            ByosClient(engine).use { client ->
                val model = Community(client, device, this)
                model.signIn("https://home.test", "alice", "password")
                finish()
                repeat(2) {
                    model.capture()
                    finish()
                    model.publish()
                    finish()
                    assertNull(model.draft)
                }
                assertEquals(2, uploads)
                assertEquals(if (sharing) 2 else 0, lookups)
            }
            engine.close()
        }
    }

    @Test
    fun lateTimeUsesTheViewingZone() {
        assertEquals("Late", lateLabel(null))
        assertEquals("Late · 01:01", lateLabel(60, kotlinx.datetime.TimeZone.of("Europe/Berlin")))
        assertEquals("Late · 19:01", lateLabel(60, kotlinx.datetime.TimeZone.of("America/New_York")))
    }

    @Test
    fun countdownUsesThePromptDeadlineAndStillAllowsLatePosts() {
        val prompt = Prompt(100, 220)
        assertEquals("2:00 left to post on time", postingWindow(prompt, 90))
        assertEquals("0:01 left to post on time", postingWindow(prompt, 219))
        assertEquals("Window closed · You can still post", postingWindow(prompt, 220))
        assertEquals("1:00:00 left to post on time", postingWindow(Prompt(1, 3601), 1))
    }

    @Test
    fun scheduleChangesInvalidateUnsentPhotosAndSignOutClearsPrivateData() = runTest {
        var current = 10
        var unavailable = false
        val engine = v1Engine { request ->
            if (unavailable) return@v1Engine respond("", HttpStatusCode.ServiceUnavailable)
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":$current,"deadline":130},"upcoming":[{"start":200,"deadline":320}],
                        "incomingRequestCount":0,"invitationRight":"none","unlocked":false,"posts":[]}""",
                )
                else -> error("Unexpected request")
            }
        }
        var next: Capture? = Capture(byteArrayOf(1), byteArrayOf(2), 10)
        var scheduled = emptyList<Prompt>()
        val device = object : Device {
            override suspend fun capture(first: Camera) = next
            override suspend fun reaction(): ByteArray? = null
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = error("No photos")
            override fun schedule(prompts: List<Prompt>) { scheduled = prompts }
        }
        ByosClient(engine).use { client ->
            val community = Community(client, device, this)
            community.signIn("https://home.test", "alice", "password")
            coroutineContext.job.children.toList().joinAll()
            assertEquals(listOf(Prompt(200, 320)), scheduled)
            community.capture()
            coroutineContext.job.children.toList().joinAll()
            val original = assertNotNull(community.draft)
            community.back()
            assertNull(community.draft)
            community.capture()
            community.back()
            coroutineContext.job.children.toList().joinAll()
            assertSame(original, community.draft)
            next = original.copy(capturedAt = 19)
            community.capture()
            coroutineContext.job.children.toList().joinAll()
            val retaken = assertNotNull(community.draft)
            assertEquals(19L, retaken.capturedAt)
            next = null
            community.capture()
            coroutineContext.job.children.toList().joinAll()
            assertSame(retaken, community.draft)
            unavailable = true
            community.refresh()
            coroutineContext.job.children.toList().joinAll()
            assertTrue(community.refreshFailed)
            assertFalse(community.refreshing)
            assertSame(retaken, community.draft)
            assertEquals(10L, community.today?.current?.start)
            unavailable = false
            current = 20
            community.refresh()
            coroutineContext.job.children.toList().joinAll()
            assertFalse(community.refreshFailed)
            assertNull(community.draft)
            community.signOut()
            coroutineContext.job.children.toList().joinAll()
            assertNull(community.today)
            assertEquals("", community.server)
            assertEquals(emptyList(), scheduled)
        }
        engine.close()
    }

    @Test
    fun manualRefreshReplacesMemoriesWhilePollingKeepsEarlierPages() = runTest {
        var retained = 31
        val engine = v1Engine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":100,"deadline":220},"upcoming":[],
                        "incomingRequestCount":0,"invitationRight":"none","unlocked":false,"posts":[]}""",
                )
                "memories" -> {
                    val before = request.url.parameters["before"]?.toInt() ?: 32
                    val page = (minOf(before - 1, retained) downTo 1).take(30)
                    respond(page.joinToString(",", "[", "]") { n ->
                        """{"start":$n,"date":"2026-01-01","post":{"id":"$n","author":"alice","late":false}}"""
                    })
                }
                else -> error("Unexpected request")
            }
        }
        val device = object : Device {
            override suspend fun capture(first: Camera): Capture? = null
            override suspend fun reaction(): ByteArray? = null
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = error("No photos")
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        suspend fun finish() = coroutineContext.job.children.toList().joinAll()
        ByosClient(engine).use { client ->
            val community = Community(client, device, this)
            community.signIn("https://home.test", "alice", "password")
            finish()
            community.switchTo(Tab.Memories)
            finish()
            assertEquals(30, community.memories.size)
            assertTrue(community.more)
            community.loadMore()
            finish()
            community.poll()
            finish()
            assertEquals(31, community.memories.size)
            assertFalse(community.more)
            retained = 0
            community.refresh()
            finish()
            assertTrue(community.memories.isEmpty())
            assertFalse(community.more)
        }
        engine.close()
    }

    @Test
    fun failedSubmissionsKeepDraftsUntilSuccessOrSessionLoss() = runTest {
        val id = "12345678-1234-1234-1234-123456789012"
        var offline = true
        var revoked = false
        val engine = v1Engine { request ->
            when {
                revoked -> respond("", HttpStatusCode.Unauthorized)
                request.url.segments.last() == "session" -> respond("""{"token":"test"}""")
                request.url.segments.last() == "updates" -> respond(
                    """{"current":{"start":10,"deadline":130},"upcoming":[],
                        "incomingRequestCount":0,"invitationRight":"none","unlocked":true,
                        "posts":[{"id":"$id","author":"alice","late":false}]}""",
                )
                request.method == HttpMethod.Get -> respond("[]")
                offline -> respond("", HttpStatusCode.ServiceUnavailable)
                request.method == HttpMethod.Put -> respond("", HttpStatusCode.NoContent)
                else -> respond("""{"id":"$id","author":"alice","text":"hello"}""", HttpStatusCode.Created)
            }
        }
        var captures = 0
        val device = object : Device {
            override suspend fun capture(first: Camera): Capture? = null
            override suspend fun reaction() = byteArrayOf((++captures).toByte())
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap = error("No photos")
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        suspend fun finish() = coroutineContext.job.children.toList().joinAll()
        ByosClient(engine).use { client ->
            val community = Community(client, device, this)
            community.signIn("https://home.test", "alice", "password")
            finish()
            community.friendName = "bob"
            community.friend("bob", true)
            finish()
            assertEquals("bob", community.friendName)
            community.openPost(checkNotNull(community.today).posts.single())
            finish()
            community.comment = "hello"
            community.sendComment()
            finish()
            assertEquals("hello", community.comment)
            community.captureReaction()
            finish()
            assertNotNull(community.pendingReaction)
            community.sendReaction()
            finish()
            assertNotNull(community.pendingReaction)
            offline = false
            community.captureReaction()
            finish()
            assertTrue(community.replies.isEmpty())
            community.sendComment()
            finish()
            assertEquals("", community.comment)
            assertEquals("hello", community.replies.single().text)
            community.sendReaction()
            finish()
            assertEquals(2, captures)
            assertNull(community.pendingReaction)
            community.friend("bob", true)
            finish()
            assertEquals("", community.friendName)

            community.comment = "private"
            community.friendName = "carol"
            offline = true
            community.captureReaction()
            finish()
            assertNotNull(community.pendingReaction)
            community.sendReaction()
            finish()
            assertNotNull(community.pendingReaction)
            revoked = true
            community.refresh()
            finish()
            assertNull(community.pendingReaction)
            assertEquals("", community.comment)
            assertEquals("", community.friendName)
            assertNull(community.today)
        }
        engine.close()
    }
}
