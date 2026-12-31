package byosreal

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import kotlin.test.*

internal fun v1Engine(handler: MockRequestHandler) = MockEngine { request ->
    if (request.url.encodedPath == "/api") respond("""{"apiVersions":[1],"capabilities":["todayReactions"]}""")
    else handler(request)
}

class DiscoveryTest {
    @Test
    fun legacyRequiresValidPublicPolicyBeforeAuthentication() = runTest {
        val paths = mutableListOf<String>()
        val engine = MockEngine { request ->
            paths += request.url.encodedPath
            assertNull(request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/api" -> respond("", HttpStatusCode.NotFound)
                "/api/v1/server" -> respond("""{"registration":"invite"}""")
                "/api/v1/session" -> respond("", HttpStatusCode.Unauthorized)
                else -> error("Unexpected request")
            }
        }
        ByosClient(engine).use { client ->
            assertFailsWith<ApiError> { client.signIn("https://home.test", "alice", "password") }
            assertEquals(listOf("/api", "/api/v1/server", "/api/v1/session"), paths)
        }
        engine.close()
    }

    @Test
    fun unsupportedVersionBlocksAllAccountRequestsIncludingResume() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/api", request.url.encodedPath)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond("""{"apiVersions":[2,3]}""")
        }
        val server = "https://home.test"
        ByosClient(engine).use { client ->
            assertFailsWith<IncompatibleApi> { client.resume(SavedSession(server, "alice", "secret")) }
            assertFailsWith<IncompatibleApi> { client.signIn(server, "alice", "password") }
            assertFailsWith<IncompatibleApi> {
                client.register(server, "alice", "long password", profile = Profile("", "", shareLocality = false))
            }
            assertEquals(setOf(2, 3), client.serverVersions(server))
        }
        engine.close()
    }

    @Test
    fun invalidResponsesAndOutagesAreNotVersionMismatches() = runTest {
        for (status in listOf(HttpStatusCode.OK, HttpStatusCode.ServiceUnavailable, HttpStatusCode.NotFound)) {
            val engine = MockEngine { request ->
                if (request.url.encodedPath == "/api") respond("{}", status)
                else {
                    assertEquals(HttpStatusCode.NotFound, status)
                    assertEquals("/api/v1/server", request.url.encodedPath)
                    respond("""{"registration":"unknown"}""")
                }
            }
            ByosClient(engine).use { client ->
                assertFailsWith<DiscoveryFailure> { client.signIn("https://home.test", "alice", "password") }
            }
            engine.close()
        }
    }

    @Test
    fun selectsNewestSharedVersionAndOnlyAdvertisedFeatures() = runTest {
        assertEquals(2, Discovery(setOf(1, 3, 2)).negotiate(setOf(1, 2)))
        assertFailsWith<IncompatibleApi> { Discovery(setOf(1)).negotiate(setOf(2)) }
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api" -> respond("""{"apiVersions":[2,1],"capabilities":["unknown"]}""")
                "/api/v1/session" -> respond("""{"token":"secret"}""")
                "/api/v1/updates" -> respond(
                    """{"current":{"start":1,"deadline":2},"upcoming":[],"unlocked":false,"posts":[]}""",
                )
                else -> error("Unexpected request")
            }
        }
        ByosClient(engine).use { client ->
            client.signIn("https://home.test", "alice", "password")
            assertFalse(client.supports("todayReactions"))
        }
        engine.close()
    }
}
