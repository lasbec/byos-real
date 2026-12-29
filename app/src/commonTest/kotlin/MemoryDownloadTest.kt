package byosreal

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlinx.coroutines.test.runTest

class MemoryDownloadTest {
    private val id = "deadbeef-0000-0000-0000-000000000001"
    private val memory = Memory(100, Post(id, "alice", false), "2026-01-01")

    @Test
    fun usesTheServerDateAndRejectsAnInterruptedExport() = runTest {
        val file = MemoryDownload(memory, MemorySelection.MONTH)
        assertEquals("memories_2026_01.zip", file.name)
        assertEquals("2026_01_01_${id}_rear.jpg", MemoryDownload(memory, MemorySelection.REAR).name)
        val engine = MockEngine { request ->
            when (request.url.segments.last()) {
                "session" -> respond("""{"token":"test"}""")
                "updates" -> respond(
                    """{"current":{"start":100,"deadline":220},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                "2026-01" -> respond("zip", headers = headersOf(
                    "Content-Type" to listOf("application/zip"), "Content-Length" to listOf("1024"),
                ))
                else -> error("Unexpected request")
            }
        }
        ByosClient(engine).use { client ->
            client.signIn("https://home.test", "alice", "password")
            assertFails { client.download(file) { _, _ -> } }
        }
    }
}
