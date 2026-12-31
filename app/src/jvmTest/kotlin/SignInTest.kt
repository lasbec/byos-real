package byosreal

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test

class SignInTest {
    @get:Rule val ui = createComposeRule()

    private val device = object : Device {
        override suspend fun capture(first: Camera) = null
        override suspend fun reaction() = null
        override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = error("No images")
        override fun schedule(prompts: List<Prompt>) = Unit
    }

    private fun field(label: String) = ui.onNode(hasSetTextAction() and hasText(label))

    private fun waitFor(label: String) {
        ui.waitUntil(7_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun pastedInvitationRespectsApprovalWithoutSharingTheCode() {
        val engine = MockEngine { request ->
            assertEquals("new.test", request.url.host)
            assertEquals(8443, request.url.port)
            assertEquals("", request.url.fragment)
            when (request.url.encodedPath) {
                "/api/v1/server" -> respond("""{"registration":"approval"}""")
                "/api/v1/registrations" -> {
                    assertFalse("secret" in request.body.toByteArray().decodeToString())
                    respond("", HttpStatusCode.Accepted)
                }
                else -> error("Unexpected request")
            }
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, device, "https://old.test", foreground = false) }
                field("Username").performTextInput("previous")
                field("Password").performTextInput("previous password")
                field("Server URL or invitation link").performTextReplacement("https://new.test:8443/join#secret")
                waitFor("Register")
                ui.onNodeWithText("Create account").assertExists()
                ui.onNodeWithText("https://new.test:8443").assertExists()
                ui.onNodeWithText("previous").assertDoesNotExist()
                field("Invitation code").assertDoesNotExist()
                field("Username").performScrollTo().performTextInput("new")
                ui.onNodeWithText("Yes").performScrollTo().performClick()
                ui.onNodeWithText("Register").assertIsNotEnabled()
                field("Password").performScrollTo().performTextInput("strong password")
                ui.onNodeWithText("Register").performScrollTo().performClick()
                waitFor("Request sent. Wait for approval before signing in.")
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun closedRegistrationStillOffersLoginForThatServer() {
        val engine = MockEngine { request ->
            assertEquals("https://closed.test/api/v1/server", request.url.toString())
            respond("""{"registration":"closed"}""")
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, device, "https://closed.test/join#secret", foreground = false) }
                waitFor("Ask your server administrator to create your account.")
                ui.onNodeWithText("Register").assertDoesNotExist()
                ui.onNodeWithText("Already registered? Log in").performScrollTo().performClick()
                waitFor("Create an account")
                ui.onNodeWithText("https://closed.test").assertExists()
                field("Invitation code").assertDoesNotExist()
                assertEquals(1, engine.requestHistory.size)
            }
        } finally {
            engine.close()
        }
    }
}
