package byosreal

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ByosClientTest {
    @Test
    fun parsesInvitationWithoutSendingItToAnotherServer() {
        val link = "https://join.test:8443/join#one_time-code"
        assertEquals(Invitation("https://join.test:8443", "one_time-code"), Invitation.parse(link))
        assertFailsWith<IllegalArgumentException> { Invitation.parse("http://one.test/join#code") }
        assertFailsWith<IllegalArgumentException> { Invitation.parse("https://abc@one.test/join#code") }
    }

    @Test
    fun keepsOneSessionAndDropsStateOnRevocation() = runTest {
        var requests = 0
        val engine = MockEngine { request ->
            assertEquals("one.test", request.url.host)
            if (requests > 0) assertEquals("Bearer value", request.headers[HttpHeaders.Authorization])
            when (requests++) {
                0 -> respond("""{"token":"value"}""")
                1 -> respond(
                    """{"current":{"start":1,"deadline":121},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                else -> respond("", HttpStatusCode.Unauthorized)
            }
        }
        ByosClient(engine).use { client ->
            client.signIn("https://one.test/", "alice", "password")
            assertEquals(1L, client.updates?.current?.start)
            assertFailsWith<IllegalStateException> { client.signIn("https://two.test", "bob", "password") }
            assertEquals(401, assertFailsWith<ApiError> { client.refresh() }.status)
            assertNull(client.updates)
            assertFailsWith<IllegalStateException> { client.refresh() }
            assertEquals(3, requests)
        }
        engine.close()
    }

    @Test
    fun refusesInsecureOriginsAndRedirects() = runTest {
        val engine = MockEngine { request ->
            assertEquals("one.test", request.url.host)
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://two.test/"))
        }
        ByosClient(engine).use { client ->
            for (url in listOf("http://one.test", "https://one.test/path", "https://bob@one.test")) {
                assertFailsWith<IllegalArgumentException> { client.signIn(url, "alice", "password") }
            }
            assertEquals(307, assertFailsWith<ApiError> {
                client.signIn("https://one.test", "alice", "password")
            }.status)
        }
        engine.close()
    }
}
