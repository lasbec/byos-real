package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpStatusCode
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class ScreenIntegrationTest {
    @get:Rule val ui = createComposeRule()

    private val camera = object : Device {
        var failNextDecode = false
        override suspend fun locality() = "München"
        override suspend fun save(file: MemoryDownload, transfer: MemoryTransfer): Boolean {
            val archive = ByteArrayOutputStream()
            transfer { buffer, count -> archive.write(buffer, 0, count) }
            return archive.size() > 0
        }
        override suspend fun capture(first: Camera) = Capture(reaction(), reaction())
        override suspend fun reaction() = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(5, 6, BufferedImage.TYPE_INT_RGB), "jpeg", this)
        }.toByteArray()

        override suspend fun decode(jpeg: ByteArray, maxDimension: Int): ImageBitmap {
            if (failNextDecode) {
                failNextDecode = false
                error("Temporary image failure")
            }
            return decodePreview(jpeg, maxDimension)
        }

        override fun schedule(prompts: List<Prompt>) = Unit
    }

    @Test
    fun scanningAcceptsOriginsAndInvitationsAndCancelPreservesInput() {
        val scans = mutableListOf("https://home.test", null, "https://home.test/join#code")
        val scanner = object : Device by camera {
            override val supportsScan = true
            override suspend fun scan() = scans.removeAt(0)
        }
        val engine = v1Engine { request ->
            check(request.url.toString() == "https://home.test/api/v1/server")
            respond("""{"registration":"invite"}""")
        }
        val client = ByosClient(engine)
        try {
            ui.setContent { ByosApp(client, scanner, foreground = false, darkTheme = false, brand = previewBrand()) }
            val scan = ui.onNodeWithText("Scan server or invitation")
            scan.performScrollTo().performClick()
            waitFor("https://home.test")
            scan.performScrollTo().performClick()
            ui.waitForIdle()
            ui.onNodeWithText("https://home.test").assertExists()
            scan.performScrollTo().performClick()
            waitFor("Register")
            ui.onNodeWithText("Create account").assertExists()
            ui.onNodeWithText("https://home.test").assertExists()
            ui.onNodeWithText("code").assertExists()
            check(engine.requestHistory.size == 2)
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun reviewAnInvitationAfterReconnectingOnASmallScreen() {
        var requests = 0
        val engine = v1Engine { request ->
            check(request.url.host == "home.test" && request.url.encodedPath == "/api/v1/server")
            if (++requests == 1) respond("", HttpStatusCode.ServiceUnavailable)
            else respond("""{"registration":"invite"}""")
        }
        val client = ByosClient(engine)
        try {
            ui.setContent {
                Box(Modifier.size(320.dp, 540.dp)) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                        ByosApp(client, camera, "https://home.test/join#code", foreground = false,
                            darkTheme = true, brand = previewBrand())
                    }
                }
            }
            waitFor("Server unavailable. Try again.")
            ui.onNodeWithText("Retry").performScrollTo().performClick()
            waitFor("Register")
            ui.onNodeWithText("code").performScrollTo().assertIsDisplayed()
            ui.onNode(hasSetTextAction() and hasText("Username")).performScrollTo().performTextInput("alice")
            val password = ui.onNode(hasSetTextAction() and hasText("Password"))
            password.performScrollTo().performTextInput("short")
            ui.onNodeWithText("Register").assertIsNotEnabled()
            password.performTextReplacement("sixteen letters!")
            ui.onNode(hasSetTextAction() and hasText("Confirm password"))
                .performScrollTo().performTextInput("sixteen letters!")
            ui.onNodeWithText("Register").assertIsNotEnabled()
            ui.onNodeWithText("Name (optional)").assertDoesNotExist()
            ui.onNodeWithText("About me (optional)").assertDoesNotExist()
            ui.onNodeWithText("Rear camera").assertDoesNotExist()
            ui.onNodeWithText("Advanced settings").performScrollTo().performClick()
            ui.onNodeWithText("Rear camera").performScrollTo().assertIsDisplayed()
            for (field in listOf("Username", "Password", "Confirm password", "Name (optional)", "About me (optional)")) {
                ui.onNode(hasSetTextAction() and hasText(field)).performScrollTo()
                    .assertLeftPositionInRootIsEqualTo(screenEdge)
                    .assertWidthIsEqualTo(320.dp - screenEdge * 2)
            }
            ui.onNodeWithText("No").performScrollTo().performClick()
            ui.onNodeWithText("Register").performScrollTo().assertIsDisplayed().assertIsEnabled()
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun chooseAnExcuseAfterTheDeadline() {
        var selected = ""
        val engine = v1Engine { request ->
            when (request.url.encodedPath) {
                "/api/v1/session" -> respond("""{"token":"test"}""")
                "/api/v1/updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,
                        "posts":[],"pendingExcuse":"$selected"}""",
                )
                "/api/v1/excuses" -> respond("""["Delayed"]""")
                "/api/v1/excuses/1" -> {
                    selected = "Delayed"
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected request")
            }
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, camera, "https://home.test", foreground = false) }
                ui.onNode(hasSetTextAction() and hasText("Username")).performTextInput("alice")
                ui.onNode(hasSetTextAction() and hasText("Password")).performTextInput("password")
                ui.onNode(hasClickAction() and hasText("Sign in")).performScrollTo().performClick()
                waitFor("Window closed · You can still post")
                ui.onNodeWithText("Choose an excuse").performScrollTo().performClick()
                waitFor("Delayed")
                ui.onNodeWithText("Delayed").performClick()
                waitFor("Your excuse · Delayed")
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun singleUseInvitationOpensCommunityAndSchedulesReminders() = runBlocking<Unit> {
        val engine = OkHttp.create()
        val inviter = ByosClient(engine)
        val client = ByosClient(engine)
        val server = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        val phone = object : Device by camera {
            var scheduled = emptyList<Prompt>()
            override fun schedule(prompts: List<Prompt>) { scheduled = prompts }
        }
        try {
            inviter.signIn(server, "inviter", password)
            inviter.createInvitation(1, 1, "none")
            val link = inviter.invitations().links.single()
            ui.setContent { ByosApp(client, phone, "$server/join#${link.code}", foreground = false) }
            waitFor("Register")
            ui.onNodeWithText("Server version dev").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText(server).assertExists()
            ui.onNodeWithText(link.code).assertExists()
            ui.onNode(hasSetTextAction() and hasText("Username")).performScrollTo().performTextInput("newmember")
            ui.onNode(hasSetTextAction() and hasText("Password")).performScrollTo().performTextInput(password)
            ui.onNode(hasSetTextAction() and hasText("Confirm password")).performScrollTo().performTextInput(password)
            ui.onNodeWithText("Register").assertIsNotEnabled()
            ui.onNodeWithText("Yes").performScrollTo().performClick()
            ui.onNodeWithText("Register").performScrollTo().performClick()
            waitFor("Take photos")
            check(phone.scheduled.isNotEmpty())
            assertEquals(client.refresh().upcoming, phone.scheduled)
            check(inviter.invitations().links.isEmpty())
        } finally {
            inviter.close()
            client.close()
            engine.close()
        }
    }

    @Test
    fun existingMemberKeepsTheInvitationUnusedAndCanReturnAfterLogout() = runBlocking<Unit> {
        val engine = OkHttp.create()
        val inviter = ByosClient(engine)
        val client = ByosClient(engine)
        val server = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        val history = object : LoginHistory {
            var last: PreviousLogin? = null
            override suspend fun remember(login: PreviousLogin) { last = login }
            override suspend fun page(offset: Int, limit: Int) = listOfNotNull(last).drop(offset).take(limit)
        }
        val phone = object : Device by camera {
            override val loginHistory = history
        }
        try {
            inviter.signIn(server, "inviter", password)
            inviter.createInvitation(1, 1, "none")
            val link = inviter.invitations().links.single()
            val address = mutableStateOf("https://old.test")
            ui.setContent {
                Box(Modifier.size(414.dp, 840.dp)) {
                    ByosApp(client, phone, address.value, foreground = false, onAddressHandled = { address.value = "" })
                }
            }
            ui.onNode(hasSetTextAction() and hasText("Username")).performTextInput("previous")
            ui.onNode(hasSetTextAction() and hasText("Password")).performTextInput("previous password")
            ui.runOnIdle { address.value = "$server/join#${link.code}" }
            waitFor("Register")
            ui.onNodeWithText(server).assertExists()
            ui.onNodeWithText("Already registered? Log in").performScrollTo().performClick()
            waitFor("Create an account")
            ui.onNodeWithText("previous").assertDoesNotExist()
            ui.onNode(hasSetTextAction() and hasText("Username")).performTextInput("screen")
            ui.onNode(hasClickAction() and hasText("Sign in")).assertIsNotEnabled()
            ui.onNode(hasSetTextAction() and hasText("Password")).performTextInput(password)
            ui.onNode(hasClickAction() and hasText("Sign in")).performClick()
            waitFor("Take photos")
            assertEquals(PreviousLogin(server, "screen"), history.last)
            assertEquals(link, inviter.invitations().links.single())
            inviter.revokeInvitation(link.id)
            ui.onNodeWithText("Profile").performClick()
            waitFor("Save profile")
            ui.onNodeWithText("Server version dev").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Sign out").performScrollTo().performClick()
            waitFor("Create an account")
            ui.onNodeWithContentDescription("Previous servers").performScrollTo().performClick()
            waitFor(server)
            ui.onNodeWithText(server).performClick()
            ui.onNode(hasSetTextAction() and hasText(server)).assertExists()
            ui.onNode(hasSetTextAction() and hasText("screen")).assertExists()
            ui.onNode(hasClickAction() and hasText("Sign in")).assertIsNotEnabled()
        } finally {
            inviter.close()
            client.close()
            engine.close()
        }
    }

    @Test
    fun shareAndRemoveACapture() {
        val engine = OkHttp.create()
        val client = ByosClient(engine)
        val server = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        try {
            ui.setContent {
                Box(Modifier.size(414.dp, 840.dp)) { ByosApp(client, camera, server, foreground = false) }
            }
            ui.onNode(hasSetTextAction() and hasText("Username")).performTextInput("screen")
            ui.onNode(hasSetTextAction() and hasText("Password")).performTextInput(password)
            ui.onNode(hasClickAction() and hasText("Sign in")).performClick()
            waitFor("Take photos")
            ui.onNodeWithText("Profile").performClick()
            waitFor("Save profile")
            ui.onNodeWithText("Yes").performScrollTo().performClick()
            ui.onNodeWithText("Save profile").performScrollTo().performClick()
            waitFor("Profile saved.")
            ui.onNodeWithText("Today").performClick()
            waitFor("Take photos")
            ui.onNodeWithText("Take photos").assertLeftPositionInRootIsEqualTo(screenEdge)
                .assertWidthIsEqualTo(414.dp - screenEdge * 2).performClick()
            waitFor("Post now")
            ui.runOnIdle { camera.failNextDecode = true }
            ui.onNodeWithText("Post now").performClick()
            waitFor("Comments and reactions")
            ui.onNodeWithText("München").assertIsDisplayed()
            ui.onNodeWithContentDescription("Edit title").performClick()
            ui.onNodeWithText("Edit title").assertIsDisplayed()
            ui.onNodeWithText("Cancel").performClick()
            val retry = hasContentDescription("Retry loading", substring = true)
            ui.waitUntil(7_000) { ui.onAllNodes(retry).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(retry).performClick()
            val pair = hasContentDescription("Front photo") and hasContentDescription("Rear photo")
            ui.waitUntil(7_000) { ui.onAllNodes(pair).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Comments and reactions").performScrollTo().performClick()
            waitFor("Comment")
            ui.onNode(hasSetTextAction() and hasText("Comment")).performTextInput("A test comment")
            val send = hasContentDescription("Post comment") and isEnabled()
            ui.waitUntil(7_000) { ui.onAllNodes(send).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(send).performScrollTo().performClick()
            val draft = hasSetTextAction() and hasText("A test comment")
            ui.waitUntil(7_000) { ui.onAllNodes(draft).fetchSemanticsNodes().isEmpty() }
            val list = ui.onNode(hasScrollToIndexAction())
            val comment = hasText("A test comment") and !hasSetTextAction()
            list.performScrollToNode(comment)
            ui.onNode(comment).assertIsDisplayed()
            val cameraAction = hasContentDescription("Take a photo comment")
            list.performScrollToNode(cameraAction)
            ui.onNode(cameraAction).performClick()
            waitFor("Photo comment")
            ui.onNodeWithText("Retake").performClick()
            ui.onNodeWithText("Send").assertIsEnabled().performClick()
            ui.waitUntil(7_000) { ui.onAllNodesWithText("Photo comment").fetchSemanticsNodes().isEmpty() }
            list.performScrollToNode(hasContentDescription("Remove photo comment"))
            val photo = hasContentDescription("Photo reaction")
            ui.waitUntil(7_000) { ui.onAllNodes(photo).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(photo).assertIsDisplayed()
            val slot = hasContentDescription("RealMoji 1 ", substring = true)
            list.performScrollToNode(slot)
            ui.onNode(slot).performClick()
            ui.onNodeWithText("Take selfie").performClick()
            waitFor("Save and react")
            ui.onNodeWithText("Save and react").performClick()
            ui.waitUntil(7_000) { ui.onAllNodesWithText("Save and react").fetchSemanticsNodes().isEmpty() }
            list.performScrollToNode(hasContentDescription("Remove RealMoji"))
            ui.onNodeWithContentDescription("Remove RealMoji").assertIsDisplayed()
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithText("Memories").performClick()
            waitFor("München")
            ui.onNode(hasContentDescription("Download memory from ", substring = true)).performClick()
            ui.onNodeWithText("This post · ZIP").assertIsDisplayed().performClick()
            waitFor("Download complete.")
            ui.onNodeWithText("Today").performClick()
            waitFor("Comments and reactions")
            ui.onNodeWithContentDescription("Delete post").performClick()
            ui.onNodeWithText("Delete").performClick()
            waitFor("Take photos")
        } finally {
            client.close()
            engine.close()
        }
    }

    private fun waitFor(label: String) {
        ui.waitUntil(7_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
}
