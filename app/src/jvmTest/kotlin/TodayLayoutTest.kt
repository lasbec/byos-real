package byosreal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class TodayLayoutTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun fullWidthPhotosScrollWithHeaderAndExcuseWrapsWithLateLabel() {
        val camera = object : Device {
            override suspend fun capture(first: Camera): Capture? = null
            override suspend fun reaction(): ByteArray? = null
            override suspend fun decode(jpeg: ByteArray, maxDimension: Int) = ImageBitmap(20, 20)
            override fun schedule(prompts: List<Prompt>) = Unit
        }
        val post = Post("photo", "bob", true, excuse = "Bus", capturedAt = 123)
        var current by mutableStateOf(post)
        val engine = MockEngine { error("Offline") }
        try {
            ByosClient(engine).use { client ->
                ui.setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { Community(client, camera, scope) }
                    Box(Modifier.size(320.dp, 380.dp)) {
                        Home(model, Updates(Prompt(1, 2), emptyList(), true, listOf(current)))
                    }
                }
                ui.onNodeWithContentDescription("Refresh").assertIsDisplayed()
                val late = ui.onNodeWithText(lateLabel(123))
                fun top(label: String) = ui.onNodeWithText(label).fetchSemanticsNode().positionInRoot.y
                assertEquals(late.fetchSemanticsNode().positionInRoot.y, top("Bus"))
                val long = "I missed the last bus and had to walk all the way home."
                ui.runOnIdle { current = post.copy(excuse = long) }
                assertTrue(top(long) > late.fetchSemanticsNode().positionInRoot.y)
                ui.runOnIdle { current = post.copy(excuse = "") }
                ui.onNodeWithText(long).assertDoesNotExist()
                late.assertIsDisplayed()
                val frame = SemanticsMatcher("Photo pair") {
                    (SemanticsActions.OnClick in it.config) && it.config[SemanticsActions.OnClick].label == "Enlarge front photo"
                }
                ui.onNode(frame).assertLeftPositionInRootIsEqualTo(4.dp)
                    .assertWidthIsEqualTo(312.dp).assertHeightIsEqualTo(390.dp)
                ui.onNodeWithText("Comments and reactions").performScrollTo()
                ui.onNodeWithContentDescription("Refresh").assertDoesNotExist()
            }
        } finally {
            engine.close()
        }
    }
}
