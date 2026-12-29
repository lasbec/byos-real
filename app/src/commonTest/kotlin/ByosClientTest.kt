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
import kotlin.test.assertSame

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
    fun revalidatesOnlyTheActiveSessionsSnapshot() = runTest {
        val tag = "\"today\""
        val headers = headersOf(HttpHeaders.ETag, tag)
        val snapshot = """{"current":{"start":1,"deadline":121},"upcoming":[],"unlocked":false,"posts":[]}"""
        var requests = 0
        val engine = MockEngine { request ->
            val validator = request.headers[HttpHeaders.IfNoneMatch]
            when (requests++) {
                0, 4 -> {
                    assertNull(validator)
                    assertNull(request.headers[HttpHeaders.Authorization])
                    respond("""{"token":"value"}""")
                }
                1, 5 -> {
                    assertNull(validator)
                    respond(snapshot, headers = headers)
                }
                2 -> {
                    assertEquals(tag, validator)
                    respond("", HttpStatusCode.NotModified, headers)
                }
                3 -> {
                    assertNull(validator)
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.NotModified, headersOf(HttpHeaders.ETag, "\"other\""))
            }
        }
        ByosClient(engine).use { client ->
            val first = client.signIn("https://one.test", "alice", "password")
            assertSame(first, client.refresh())
            client.signOut()
            client.signIn("https://two.test", "bob", "password")
            assertEquals(304, assertFailsWith<ApiError> { client.refresh() }.status)
        }
        engine.close()
    }

    @Test
    fun rejectsInvalidUsernamesAndCountsPasswordBytesBeforeRegistration() = runTest {
        val engine = MockEngine { request ->
            assertEquals("registrations", request.url.segments.last())
            respond("", HttpStatusCode.Created)
        }
        ByosClient(engine).use { client ->
            val home = "https://home.test"
            assertFailsWith<IllegalArgumentException> { client.signIn(home, "a b", "password") }
            assertFailsWith<IllegalArgumentException> { client.register(home, "alice", "á".repeat(37), profile = Profile("", "", shareLocality = false)) }
            assertEquals(RegistrationResult.CREATED, client.register(home, "alice", "á".repeat(36), profile = Profile("", "", shareLocality = true)))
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
