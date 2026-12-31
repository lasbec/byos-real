package byosreal

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import org.junit.Rule
import org.junit.Test

class RealMojiTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun cameraHidesEditorAndCancellationKeepsTheDraft() {
        val captures = Channel<ByteArray?>(Channel.UNLIMITED)
        val device = object : Device {
            override suspend fun capture(first: Camera) = error("Expected a single selfie")
            override suspend fun reaction() = captures.receive()
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = ImageBitmap(20, 20)
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        var saved = ""
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                "/api/v1/realmojis" -> respond("""[{"slot":1,"emoji":"😀","selfie":"$saved"}]""")
                "/api/v1/realmojis/1" -> if (request.method == HttpMethod.Put) {
                    assertTrue("second selfie" in request.body.toByteArray().decodeToString())
                    saved = "saved"
                    respond("", HttpStatusCode.NoContent)
                } else respond("second selfie")
                else -> error("Unexpected request")
            }
        }
        fun waitFor(matcher: SemanticsMatcher) {
            ui.waitUntil(7_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        }
        fun shoot(label: String, result: String?) {
            ui.onNodeWithText(label).performScrollTo().performClick()
            ui.onNode(isDialog()).assertDoesNotExist()
            captures.trySend(result?.encodeToByteArray()).getOrThrow()
            waitFor(hasContentDescription("New selfie"))
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { Community(client, device, scope) }
                    LaunchedEffect(model) {
                        client.resume(SavedSession("https://home.test", "alice", "test"))
                        model.refreshRealMojis()
                    }
                    RealMojiPicker(model)
                }
                val slot = hasContentDescription("RealMoji 1 😀")
                waitFor(slot)
                ui.onNode(slot).performClick()
                shoot("Take selfie", "first selfie")
                shoot("Retake", "second selfie")
                shoot("Retake", null)
                ui.onNodeWithText("Save selfie").performClick()
                waitFor(hasContentDescription("RealMoji selfie 😀"))
                ui.onNode(slot).performClick()
                shoot("Replace selfie", "replacement")
                ui.onNodeWithText("Cancel").performClick()
                ui.onNode(isDialog()).assertDoesNotExist()
            }
        } finally {
            engine.close()
        }
    }
}
