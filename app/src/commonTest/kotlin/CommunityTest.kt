package byosreal

import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest

class CommunityTest {
    @Test
    fun scheduleChangesInvalidateUnsentPhotosAndSignOutClearsPrivateData() = runTest {
        var current = 10
        val engine = MockEngine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":$current,"deadline":130},"upcoming":[{"start":200,"deadline":320}],
                        "unlocked":false,"posts":[]}""",
                )
                else -> error("Unexpected request")
            }
        }
        var scheduled = emptyList<Prompt>()
        val device = object : Device {
            override suspend fun capture() = Capture(byteArrayOf(1), byteArrayOf(2))
            override suspend fun reaction(): ByteArray? = null
            override suspend fun decode(jpeg: ByteArray): ImageBitmap = error("No photos")
            override fun schedule(prompts: List<Prompt>) { scheduled = prompts }
        }
        ByosClient(engine).use { client ->
            val community = Community(client, device, this)
            community.signIn("https://home.test", "alice", "password")
            coroutineContext.job.children.toList().joinAll()
            assertEquals(listOf(Prompt(200, 320)), scheduled)
            community.capture()
            coroutineContext.job.children.toList().joinAll()
            assertNotNull(community.draft)
            current = 20
            community.refresh()
            coroutineContext.job.children.toList().joinAll()
            assertNull(community.draft)
            community.signOut()
            coroutineContext.job.children.toList().joinAll()
            assertNull(community.today)
            assertEquals("", community.server)
            assertEquals(emptyList(), scheduled)
        }
        engine.close()
    }
}
