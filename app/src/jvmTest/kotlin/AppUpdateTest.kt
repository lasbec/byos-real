package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test

class AppUpdateTest {
    @get:Rule val ui = createComposeRule()

    private abstract class Phone : Device, AppUpdates {
        override val appUpdates get() = this
        override val installedVersion = "1.2.2 (14)"
        override suspend fun capture(first: Camera) = null
        override suspend fun reaction() = null
        override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = error("No images")
        override fun schedule(prompts: List<Prompt>) = Unit
    }

    private fun waitFor(label: String) {
        ui.waitUntil(7_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun onlyKnownIncompatibilityWarnsAndDownloadUsesFixedRelease() {
        val update = AppRelease("1.2.3", 15, setOf(2, 3))
        assertTrue(update.incompatibleWith(setOf(1)))
        assertFalse(update.incompatibleWith(setOf(1, 2)))
        assertFalse(update.incompatibleWith(null))
        assertEquals("https://github.com/lasbec/byos-real/releases/download/android-v1.2.3/byos-real.apk", update.apk)
        assertFailsWith<IllegalArgumentException> { AppRelease("../other", 16, setOf(1)) }
    }

    @Test
    fun manualChecksReportFreshResultsAndCanRedisplayADismissedRelease() {
        val firstCheck = CompletableDeferred<Unit>()
        val update = AppRelease("1.2.3", 15, setOf(1))
        var manualChecks = 0
        var dismissed = false
        val phone = object : Phone() {
            override suspend fun available(manual: Boolean): AppRelease? {
                if (!manual) return update.takeUnless { dismissed }
                return when (++manualChecks) {
                    1 -> {
                        firstCheck.await()
                        null
                    }
                    2 -> error("Offline")
                    else -> update
                }
            }
            override fun dismiss(release: AppRelease) { dismissed = true }
            override suspend fun install(release: AppRelease, progress: (Int) -> Unit) = error("Unexpected install")
        }
        val engine = MockEngine { error("No server selected") }
        try {
            ByosClient(engine).use { client ->
                ui.setContent {
                    Box(Modifier.size(320.dp, 480.dp)) { ByosApp(client, phone) }
                }
                waitFor("Update")
                ui.onNodeWithContentDescription("Dismiss update").performClick()
                val button = ui.onNodeWithText("Check for updates")
                button.performScrollTo().performClick()
                button.assertIsNotEnabled()
                firstCheck.complete(Unit)
                waitFor("You're up to date.")
                ui.onNodeWithText("You're up to date.").assertIsDisplayed()
                button.assertIsEnabled().performClick()
                waitFor("Could not check for updates.")
                ui.onNodeWithText("Could not check for updates.").assertIsDisplayed()
                ui.onNodeWithText("You're up to date.").assertDoesNotExist()
                button.performClick()
                waitFor("Hunlov 1.2.3 available")
                ui.onNodeWithText("Could not check for updates.").assertDoesNotExist()
                assertEquals(3, manualChecks)
                assertTrue(dismissed)
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun warnsBeforeTransferAndAllowsRetryAndDismissal() {
        var attempts = 0
        var dismissed = false
        val phone = object : Phone() {
            override suspend fun available(manual: Boolean) = AppRelease("1.2.3", 15, setOf(2))
            override fun dismiss(release: AppRelease) { dismissed = true }
            override suspend fun install(release: AppRelease, progress: (Int) -> Unit) {
                progress(50)
                if (++attempts == 1) error("Offline")
            }
        }
        val engine = MockEngine { request ->
            assertEquals("https://home.test/api", request.url.toString())
            respond("""{"apiVersions":[1]}""")
        }
        fun tap(label: String) {
            waitFor(label)
            ui.onNodeWithText(label).performClick()
        }
        try {
            ByosClient(engine).use { client ->
                ui.setContent { ByosApp(client, phone, "https://home.test") }
                ui.onNodeWithText("App version 1.2.2 (14)").assertExists()
                tap("Update")
                tap("Cancel")
                ui.runOnIdle { assertEquals(0, attempts) }
                tap("Update")
                tap("Download anyway")
                tap("Retry")
                tap("Download anyway")
                ui.onNodeWithContentDescription("Dismiss update").performClick()
                ui.onNodeWithText("Update").assertDoesNotExist()
                assertEquals(2, attempts)
                assertTrue(dismissed)
            }
        } finally {
            engine.close()
        }
    }
}
