package byosreal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class CaptureSequenceTest {
    @Test
    fun bothOrdersWaitForLivePreviewAndKeepFirstPhotoAcrossRetries() = runTest {
        for (first in Camera.entries) {
            var now = 100L
            val sequence = CaptureSequence(first) { now }
            val front = byteArrayOf(1)
            val rear = byteArrayOf(2)
            val frontFirst = first == Camera.FRONT
            assertEquals(frontFirst, sequence.front)
            sequence.shoot { error("No preview") }
            sequence.preview(true)
            sequence.shoot {}
            sequence.saved(if (frontFirst) front else rear) { error("Missing second image") }
            now += 10
            assertEquals(!frontFirst, sequence.front)
            sequence.countdown { error("No second preview") }
            sequence.fail()
            sequence.retry()
            sequence.preview(true)
            sequence.shoot { sequence.fail() }
            assertTrue(sequence.failed)
            sequence.retry()
            assertFalse(sequence.ready)
            sequence.preview(true)
            var shots = 0
            val countdown = launch { sequence.countdown { shots++ } }
            delay(2100)
            assertEquals(3, sequence.seconds)
            sequence.preview(false)
            countdown.cancel()
            assertNull(sequence.seconds)
            sequence.preview(true)
            launch { sequence.countdown { shots++ } }
            delay(100)
            assertEquals(5, sequence.seconds)
            if (frontFirst) sequence.shoot { shots++ }
            delay(5000)
            sequence.shoot { shots++ }
            assertEquals(1, shots)
            var pair: Capture? = null
            sequence.saved(if (frontFirst) rear else front) { pair = it }
            assertEquals(Capture(front, rear, 100L), pair)
        }
    }
}
