package byosreal

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class AppUpdateTest {
    @get:Rule val ui = createComposeRule()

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
    fun warnsBeforeTransferAndAllowsRetryAndDismissal() {
        var attempts = 0
        var dismissed = false
        val phone = object : Device, AppUpdates {
            override val appUpdates get() = this
            override val installedVersion = "1.2.2 (14)"
            override suspend fun capture(first: Camera) = null
            override suspend fun reaction() = null
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = error("No images")
            override fun schedule(prompts: List<Prompt>) = Unit
            override suspend fun available() = AppRelease("1.2.3", 15, setOf(2))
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
            ui.waitUntil(7_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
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
