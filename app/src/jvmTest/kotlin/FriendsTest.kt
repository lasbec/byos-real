package byosreal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.ImeAction
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class FriendsTest {
    @get:Rule val ui = createComposeRule()

    private var shared = ""
    private val device = object : Device {
        override fun shareInvitation(link: String) { shared = link }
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
                "friends" -> respond((1..40).joinToString(",", "[", "]") {
                    """{"username":"friend$it","state":"friends"}"""
                })
                "invitations" -> respond("""{"right":"none","enabled":true,"maxDays":7,"maxUses":1,"links":[]}""")
                "people" -> {
                    queries += request.url.parameters["q"]
                    respond("""[{"username":"bob","displayName":"Bob"}]""")
                }
                else -> error("Unexpected request")
            }
        }
        signIn(engine) {
            ui.onNodeWithText("Invite").assertDoesNotExist()
            ui.onNodeWithText("Friends").performClick()
            val field = ui.onNode(hasText("Username or name") and hasImeAction(ImeAction.Search))
            val button = ui.onNodeWithContentDescription("Search members")
            waitFor(hasText("friend1"))
            val searchTop = field.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("friend40"))
            assertEquals(searchTop, field.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y)
            for (query in listOf(" ", " a ", " 😃 ")) {
                field.performTextReplacement(query)
                button.assertIsNotEnabled()
                field.performImeAction()
            }
            field.performTextReplacement(" bo ")
            waitFor(hasContentDescription("Search members") and isEnabled())
            field.performImeAction()
            waitFor(hasText("@bob"))
            ui.onNodeWithText("@bob").assertIsDisplayed()
            field.performTextReplacement("bo")
            button.performClick()
            waitFor(hasText("@bob"))
            assertEquals(listOf<String?>("bo", "bo"), queries)
        }
    }
    @Test
    fun onlyIncomingRequestsCountAndAppearAboveSentRequestsAndSearch() {
        var requests = 2
        val engine = v1Engine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,
                        "posts":[],"incomingRequestCount":$requests,"invitationRight":"invitation"}""",
                )
                "friends" -> {
                    val first = if (requests == 2) "incoming" else "friends"
                    val links = mutableListOf(
                        """{"username":"amber","state":"friends"}""",
                        """{"username":"bob","state":"outgoing"}""",
                        """{"username":"cara","state":"$first"}""",
                    )
                    if (requests > 0) links += """{"username":"dave","state":"incoming"}"""
                    respond(links.joinToString(",", "[", "]"))
                }
                "cara", "dave" -> {
                    assertEquals(if (requests == 2) HttpMethod.Put else HttpMethod.Delete, request.method)
                    requests--
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected request")
            }
        }
        signIn(engine) {
            ui.onNodeWithText("2", useUnmergedTree = true).assertExists()
            ui.onNodeWithText("Friends").performClick()
            waitFor(hasText("Accept") and isEnabled())
            ui.onNodeWithText("Invite someone").assertDoesNotExist()
            fun top(text: String) = ui.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
            assertTrue(top("cara") < top("bob") && top("bob") < top("amber"))
            assertTrue(top("amber") < top("Username or name"))
            ui.onAllNodesWithText("Accept")[0].performClick()
            ui.waitUntil(7_000) { ui.onAllNodesWithText("1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            waitFor(hasText("Decline") and isEnabled())
            ui.onNodeWithText("Decline").performClick()
            waitFor(hasText("Cancel") and isEnabled())
            ui.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
            ui.onNodeWithText("dave").assertDoesNotExist()
        }
    }

    @Test
    fun legacyServerSuppliesRightsAndLinksUntilPermissionIsLost() {
        val id = "12345678-1234-1234-1234-123456789012"
        var right = "invitation"
        var enabled = true
        var links = "[]"
        val engine = v1Engine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                "friends" -> respond("""[{"username":"bob","state":"incoming"}]""")
                "invitations" -> if (request.method == HttpMethod.Post) {
                    links = """[{"id":"$id","code":"secret","grant":"none","expires":0,"uses":0,"maxUses":1}]"""
                    respond("", HttpStatusCode.Created)
                } else respond(
                    """{"right":"$right","enabled":$enabled,"maxDays":7,"maxUses":1,"links":$links}""",
                )
                id -> {
                    assertEquals(HttpMethod.Delete, request.method)
                    links = "[]"
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected request")
            }
        }
        signIn(engine) {
            val refresh = ui.onNodeWithContentDescription("Refresh")
            refresh.performClick()
            waitFor(hasText("Invite") and isEnabled())
            ui.onNodeWithText("1", useUnmergedTree = true).assertExists()
            ui.onNodeWithText("Invite").performClick()
            waitFor(hasText("Invite someone") and isEnabled())
            ui.onNodeWithText("Invite someone").performClick()
            ui.onNodeWithText("Create invitation").performScrollTo().performClick()
            waitFor(hasText("Share link") and isEnabled())
            ui.onNodeWithText("Share link").performScrollTo().performClick()
            waitFor(hasText("Revoke") and isEnabled())
            assertEquals("https://home.test/join#secret", shared)
            ui.onNodeWithText("Revoke").performScrollTo().performClick()
            waitFor(hasContentDescription("Refresh") and isEnabled())
            ui.onNodeWithText("Share link").assertDoesNotExist()
            enabled = false
            refresh.performClick()
            waitFor(hasText("Invitations are paused on this server."))
            right = "none"
            refresh.performClick()
            waitFor(hasText("Accept") and isEnabled())
            ui.onNodeWithText("Invite").assertDoesNotExist()
        }
    }
}
