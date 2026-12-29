package byosreal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

@OptIn(kotlin.time.ExperimentalTime::class)
internal class CaptureSequence(
    private val first: Camera?,
    private val now: () -> Long = { kotlin.time.Clock.System.now().epochSeconds },
) {
    private var capturedAt: Long? = null
    private var initial by mutableStateOf<ByteArray?>(null)
    val selfie get() = first == null
    val second get() = initial != null
    val front get() = (first != Camera.REAR) != second
    var capturing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var switching by mutableStateOf(false)
        private set
    var seconds by mutableStateOf<Int?>(null)
        private set
    var live by mutableStateOf(false)
        private set
    val ready get() = live && !failed && !capturing && !switching

    fun preview(streaming: Boolean) {
        live = streaming
        if (!streaming) seconds = null
    }

    fun fail() {
        preview(false)
        capturing = false
        failed = true
    }

    fun retry() {
        failed = false
    }

    fun shoot(trigger: () -> Unit) {
        if (!ready) return
        if (!second && !selfie) capturedAt = now()
        capturing = true
        seconds = null
        trigger()
    }

    suspend fun countdown(trigger: () -> Unit) {
        if (!second || !ready) return
        for (remaining in 5 downTo 1) {
            seconds = remaining
            delay(1000)
            if (!ready) return
        }
        shoot(trigger)
    }

    suspend fun saved(jpeg: ByteArray, done: (Capture) -> Unit) {
        if (!capturing) return
        val previous = initial
        when {
            first == null -> done(Capture(jpeg, jpeg))
            previous != null -> done(Capture.fromSequence(first, previous, jpeg, capturedAt))
            else -> {
                switching = true
                delay(400)
                preview(false)
                initial = jpeg
                switching = false
                capturing = false
            }
        }
    }
}
