package byosreal

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class SessionStorageTest {
    @Test
    fun restoresOnlyTheOriginalServerAndForgetsRejectedSessions() = runTest {
        val storage = object : SessionStorage {
            var value: SavedSession? = null
            override fun load() = value
            override fun save(session: SavedSession?) { value = session }
        }
        var offline = false
        var invalid = false
        val engine = MockEngine { request ->
            assertEquals("home.test", request.url.host)
            if (request.url.segments.last() == "session") {
                respond("""{"token":"bound"}""")
            } else {
                assertEquals("Bearer bound", request.headers[HttpHeaders.Authorization])
                if (offline) respond("", HttpStatusCode.ServiceUnavailable)
                else if (invalid) respond("", HttpStatusCode.Unauthorized)
                else respond("""{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""")
            }
        }
        ByosClient(engine, storage).use { it.signIn("https://home.test", "alice", "password") }
        val saved = assertNotNull(storage.load())
        ByosClient(engine, storage).use {
            offline = true
            assertEquals(503, assertFailsWith<ApiError> { it.resume(saved) }.status)
            assertNull(it.updates)
            assertEquals(saved, storage.load())
            offline = false
            it.resume(saved)
            assertFailsWith<IllegalStateException> { it.signIn("https://other.test", "bob", "password") }
            invalid = true
            assertFailsWith<ApiError> { it.refresh() }
            assertNull(storage.load())
        }
        engine.close()
    }
}
