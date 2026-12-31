package byosreal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.ImeAction
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test

class FriendsTest {
    @get:Rule val ui = createComposeRule()

    private val device = object : Device {
        override suspend fun capture(first: Camera) = null
        override suspend fun reaction() = null
        override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = error("No images")
        override fun schedule(prompts: List<Prompt>) = Unit
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        ui.waitUntil(7_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun signIn(engine: MockEngine, verify: () -> Unit) {
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, device, "https://home.test", foreground = false) }
                ui.onNode(hasSetTextAction() and hasText("Username")).performTextInput("alice")
                ui.onNode(hasSetTextAction() and hasText("Password")).performTextInput("strong password")
                ui.onNode(hasClickAction() and hasText("Sign in")).performScrollTo().performClick()
                waitFor(hasText("Friends") and isEnabled())
                verify()
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun keyboardAndSearchButtonOnlySubmitTrimmedQueriesOfAtLeastTwoCharacters() {
        val queries = mutableListOf<String?>()
        val engine = v1Engine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,
                        "posts":[],"incomingRequestCount":0,"invitationRight":"none"}""",
                )
                "friends" -> respond("[]")
                "invitations" -> respond("""{"right":"none","enabled":true,"maxDays":7,"maxUses":1,"links":[]}""")
                "people" -> {
                    queries += request.url.parameters["q"]
                    respond("""[{"username":"bob","displayName":"Bob"}]""")
                }
                else -> error("Unexpected request")
            }
        }
        signIn(engine) {
            ui.onNodeWithText("Friends").performClick()
            val field = ui.onNode(hasText("Username or name") and hasImeAction(ImeAction.Search))
            val button = ui.onNodeWithContentDescription("Search members")
            waitFor(hasText("Username or name"))
            for (query in listOf(" ", " a ", " 😃 ")) {
                field.performTextReplacement(query)
                button.assertIsNotEnabled()
                field.performImeAction()
            }
            field.performTextReplacement(" bo ")
            waitFor(hasContentDescription("Search members") and isEnabled())
            field.performImeAction()
            waitFor(hasText("@bob"))
            field.performTextReplacement("bo")
            button.performClick()
            waitFor(hasText("@bob"))
            assertEquals(listOf<String?>("bo", "bo"), queries)
        }
    }
}
