package byosreal

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

internal class Inset {
    private var frame by mutableStateOf(IntSize.Zero)
    private var photo by mutableStateOf(IntSize.Zero)
    var right by mutableStateOf(true)
        private set
    private var bottom by mutableStateOf(true)
    private var dragging by mutableStateOf<Offset?>(null)
    private val width get() = (frame.width - photo.width).coerceAtLeast(0).toFloat()
    private val height get() = (frame.height - photo.height).coerceAtLeast(0).toFloat()
    val position get() = dragging ?: Offset(if (right) width else 0f, if (bottom) height else 0f)

    fun resizeFrame(size: IntSize) { frame = size }
    fun resizePhoto(size: IntSize) { photo = size }

    fun move(delta: Offset) {
        val next = position + delta
        dragging = Offset(next.x.coerceIn(0f, width), next.y.coerceIn(0f, height))
    }

    fun snap() {
        right = position.x > width / 2
        bottom = position.y > height / 2
        dragging = null
    }

    fun modifier() = Modifier.onSizeChanged(::resizePhoto)
        .absoluteOffset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
        .pointerInput(this) {
            detectDragGestures(
                onDragEnd = ::snap,
                onDragCancel = { dragging = null },
                onDrag = { change, delta ->
                    change.consume()
                    move(delta)
                },
            )
        }
}
