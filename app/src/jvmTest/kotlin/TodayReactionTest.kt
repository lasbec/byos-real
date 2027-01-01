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
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test

class TodayReactionTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun replaceEmojiWithSelfieAndRemoveFromConversation() {
        val camera = object : Device {
            override suspend fun capture(first: Camera) = error("Unexpected camera request")
            override suspend fun reaction() = error("Unexpected selfie")
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = ImageBitmap(20, 20)
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        val slots = listOf("🙃", "😏", "🤩", "😬", "🤭").mapIndexed { index, emoji ->
            RealMoji(index + 1, emoji, if (index == 1) "selfie" else "")
        }
        val id = "00000000-0000-0000-0000-000000000001"
        val reply = "00000000-0000-0000-0000-000000000002"
        var choice: RealMoji? = null
        val engine = v1Engine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1/")
            when (path) {
                "session" -> respond("""{"token":"secret"}""")
                "updates" -> {
                    val post = Post(id, "bob", false, myRealMoji = choice)
                    respond(Json.encodeToString(Updates(Prompt(1, 2), emptyList(), true, listOf(post))))
                }
                "realmojis" -> respond(Json.encodeToString(slots))
                "photos/$id/front", "photos/$id/rear", "realmojis/2" -> respond("jpeg")
                "photos/$id/realmoji/1", "photos/$id/realmoji/2" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    choice = slots[path.last().digitToInt() - 1]
                    respond("", HttpStatusCode.NoContent)
                }
                "photos/$id/replies" -> respond(Json.encodeToString(listOf(Reply(reply, "alice", "", choice))))
                "replies/$reply" -> if (request.method == HttpMethod.Delete) {
                    choice = null
                    respond("", HttpStatusCode.NoContent)
                } else respond("jpeg")
                else -> error("Unexpected request to $path")
            }
        }
        fun waitFor(matcher: SemanticsMatcher): SemanticsNodeInteraction {
            ui.waitUntil(7_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
            return ui.onNode(matcher)
        }
        val trigger = hasContentDescription("React with a RealMoji") and isEnabled()
        val first = hasContentDescription("RealMoji 1 🙃")
        val second = hasContentDescription("RealMoji 2 😏")
        try {
            ByosClient(engine).use { client ->
                ui.setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { Community(client, camera, scope) }
                    LaunchedEffect(model) { model.signIn("https://home.test", "alice", "password") }
                    Box(Modifier.size(320.dp, 720.dp)) { model.today?.let { Home(model, it) } }
                }
                val reaction = waitFor(trigger).fetchSemanticsNode().boundsInRoot
                waitFor(hasContentDescription("Front photo") and hasContentDescription("Rear photo"))
                val inset = ui.onNodeWithContentDescription("Front photo", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val main = ui.onNodeWithContentDescription("Rear photo", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(inset.left > main.center.x && inset.top > main.center.y)
                assertTrue(reaction.right < inset.left)
                ui.onNode(trigger).performClick()
                waitFor(first).performClick()
                waitFor(trigger).assertTextEquals("🙃").performClick()
                waitFor(first).assertIsSelected()
                ui.onNode(second).performClick()
                waitFor(trigger and hasContentDescription("RealMoji selfie 😏")).assertTextEquals("😏").performClick()
                waitFor(second).assertIsSelected()
                ui.onNodeWithContentDescription("Close RealMojis").performClick()
                ui.onNodeWithText("Comments and reactions").performScrollTo().performClick()
                waitFor(hasContentDescription("Back") and isEnabled())
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Remove RealMoji"))
                waitFor(hasContentDescription("Remove RealMoji") and isEnabled()).performScrollTo().performClick()
                waitFor(hasContentDescription("Back") and isEnabled()).performClick()
                waitFor(trigger).performClick()
                waitFor(second).assertIsNotSelected()
                assertEquals(null, choice)
            }
        } finally {
            engine.close()
        }
    }
}
