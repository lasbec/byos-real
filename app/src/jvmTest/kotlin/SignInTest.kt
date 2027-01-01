package byosreal

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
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
    fun showsOnlyTheSelectedServersReleaseAndKeepsItDuringAnOutage() {
        val foreground = mutableStateOf(true)
        var online = true
        val engine = MockEngine { request ->
            assertEquals("/api", request.url.encodedPath)
            assertEquals(null, request.headers["Authorization"])
            when {
                request.url.host == "legacy.test" -> respond("""{"apiVersions":[1]}""")
                online -> respond("""{"apiVersions":[1],"serverVersion":"3.2.1"}""")
                else -> respond("", HttpStatusCode.ServiceUnavailable)
            }
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, device, foreground = foreground.value) }
                ui.onNodeWithText("App version dev").assertExists()
                ui.onNodeWithText("Server version", substring = true).assertDoesNotExist()
                ui.onNodeWithText("Check for updates").assertDoesNotExist()
                val address = field("Server URL or invitation link")
                address.performTextReplacement("https://home.test")
                waitFor("Server version 3.2.1")
                foreground.value = false
                ui.waitForIdle()
                online = false
                foreground.value = true
                ui.waitUntil(7_000) { engine.requestHistory.size == 2 }
                ui.onNodeWithText("Server version 3.2.1").assertExists()
                address.performTextReplacement("https://legacy.test")
                ui.onNodeWithText("Server version 3.2.1").assertDoesNotExist()
                ui.waitUntil(7_000) { engine.requestHistory.size == 3 }
                ui.onNodeWithText("Server version unknown").assertExists()
                address.performTextClearance()
                ui.onNodeWithText("Server version", substring = true).assertDoesNotExist()
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun pastedInvitationRespectsApprovalWithoutSharingTheCode() {
        val engine = v1Engine { request ->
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
                ui.onNodeWithText("Register").assertIsNotEnabled()
                field("Confirm password").performScrollTo().performTextInput("wrong password")
                ui.onNodeWithText("Passwords do not match.").assertDoesNotExist()
                field("Username").performScrollTo().performClick()
                ui.onNodeWithText("Passwords do not match.").assertExists()
                ui.onNodeWithText("Register").assertIsNotEnabled()
                field("Confirm password").performScrollTo().performTextReplacement("strong password")
                ui.onNodeWithText("Passwords do not match.").assertDoesNotExist()
                ui.onNodeWithText("Register").assertIsEnabled().performScrollTo().performClick()
                waitFor("Request sent. Wait for approval before signing in.")
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun failedAutomaticLoginRetriesOnlySignIn() {
        var registrations = 0
        var logins = 0
        val engine = v1Engine { request ->
            when (request.url.encodedPath) {
                "/api/v1/server" -> respond("""{"registration":"invite"}""")
                "/api/v1/registrations" -> {
                    registrations++
                    respond("", HttpStatusCode.Created)
                }
                "/api/v1/session" -> {
                    assertFalse("secret" in request.body.toByteArray().decodeToString())
                    if (++logins == 1) respond("", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"token":"private"}""")
                }
                "/api/v1/updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                else -> error("Unexpected request")
            }
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, device, "https://home.test/join#secret", foreground = false) }
                waitFor("Register")
                field("Username").performScrollTo().performTextInput("alice")
                field("Password").performScrollTo().performTextInput("strong password")
                field("Confirm password").performScrollTo().performTextInput("strong password")
                ui.onNodeWithText("No").performScrollTo().performClick()
                ui.onNodeWithText("Register").performScrollTo().performClick()
                waitFor("Server unavailable. Try again.")
                ui.onNodeWithText("Account created. Sign in to continue.").assertExists()
                field("Invitation code").assertDoesNotExist()
                ui.onNode(hasClickAction() and hasText("Sign in")).performScrollTo().performClick()
                waitFor("Take photos")
                assertEquals(1, registrations)
                assertEquals(2, logins)
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun closedRegistrationStillOffersLoginForThatServer() {
        val engine = v1Engine { request ->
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
                assertEquals(2, engine.requestHistory.size)
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun successfulSignInsRememberTheLastUsernamePerOriginAcrossSessions() = runTest {
        val logins = mutableMapOf<String, String>()
        val phone = object : Device by device {
            override val loginHistory = object : LoginHistory {
                override suspend fun remember(login: PreviousLogin) {
                    logins[login.address] = login.username
                }
                override suspend fun page(offset: Int, limit: Int) = error("No menu")
            }
        }
        var invalid = false
        val engine = v1Engine { request ->
            when (request.url.encodedPath) {
                "/api/v1/session" -> if (invalid) respond("", HttpStatusCode.Unauthorized)
                    else respond("""{"token":"private"}""")
                "/api/v1/updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                else -> error("Unexpected request")
            }
        }
        suspend fun finish() = coroutineContext.job.children.toList().joinAll()
        try {
            for ((server, name) in listOf(
                "https://Home.test:443/" to "Alice",
                "https://home.test:8443" to "Bob",
                "https://home.test" to "Carl",
                "https://home.test" to "rejected",
            )) {
                invalid = name == "rejected"
                ByosClient(engine).use { client ->
                    val model = Community(client, phone, this)
                    model.signIn(server, name, "password")
                    finish()
                    if (!invalid) {
                        assertEquals(name, model.username)
                        model.signOut()
                        finish()
                    }
                }
            }
            assertEquals(mapOf("https://home.test" to "Carl", "https://home.test:8443" to "Bob"), logins)
        } finally {
            engine.close()
        }
    }

    @Test
    fun previousServersArePagedAndSelectionClearsAnyOldPassword() {
        val phone = object : Device by device {
            override val loginHistory = object : LoginHistory {
                override suspend fun remember(login: PreviousLogin) = error("No login")
                override suspend fun page(offset: Int, limit: Int): List<PreviousLogin> {
                    assertEquals(6, limit)
                    return (offset until minOf(offset + limit, 7)).map {
                        PreviousLogin("https://server$it.test", "member$it")
                    }
                }
            }
        }
        val engine = MockEngine { error("Selecting a server should not sign in") }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, phone, "https://old.test", foreground = false) }
                field("Password").performTextInput("old password")
                ui.onNodeWithContentDescription("Previous servers").performScrollTo().performClick()
                waitFor("Next")
                ui.onNodeWithText("https://server5.test").assertDoesNotExist()
                ui.onNodeWithText("Next").performScrollTo().performClick()
                waitFor("https://server5.test")
                ui.onNodeWithText("Previous").assertExists()
                ui.onNodeWithText("https://server5.test").performScrollTo().performClick()
                field("Server URL or invitation link").assertTextContains("https://server5.test")
                field("Username").assertTextContains("member5")
                ui.onNode(hasClickAction() and hasText("Sign in")).assertIsNotEnabled()
                field("Server URL or invitation link").performTextReplacement("https://manual.test")
                ui.onNodeWithText("member5").assertDoesNotExist()
            }
        } finally {
            engine.close()
        }
    }
}
