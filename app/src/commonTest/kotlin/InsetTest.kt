package byosreal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class InsetTest {
    @Test
    fun snapUsesAvailableSpaceAndKeepsTheCornerWhenResized() {
        val inset = Inset()
        inset.resizeFrame(IntSize(300, 400))
        inset.resizePhoto(IntSize(100, 100))
        assertEquals(Offset(200f, 300f), inset.position)
        for (x in listOf(0f, 200f)) {
            for (y in listOf(0f, 300f)) {
                inset.move(Offset(x, y) - inset.position + Offset(16f, -16f))
                inset.snap()
                assertEquals(Offset(x, y), inset.position)
            }
        }
        inset.resizeFrame(IntSize(400, 300))
        assertEquals(Offset(300f, 200f), inset.position)
    }
}
