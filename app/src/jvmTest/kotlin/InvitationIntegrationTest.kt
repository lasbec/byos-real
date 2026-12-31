package byosreal

import io.ktor.client.engine.okhttp.OkHttp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class InvitationIntegrationTest {
    @Test
    fun memberCreatesSharesAndRevokesInvitations() = runBlocking {
        val server = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        val engine = OkHttp.create()
        try {
            ByosClient(engine).use { inviter ->
                inviter.signIn(server, "inviter", password)
                assertEquals("extended", inviter.refresh().invitationRight)
                assertEquals("extended", inviter.invitations().right)
                inviter.createInvitation(0, 2, "invitation")
                val link = inviter.invitations().links.single()
                val code = Invitation.parse("$server/join#${link.code}").code
                ByosClient(engine).use { guest ->
                    val profile = Profile("Alex", "Welcome", "rear", true)
                    assertEquals(RegistrationResult.CREATED, guest.register(server, "guest", password, code, profile))
                    assertTrue(guest.signIn(server, "guest", password).shareLocality)
                    assertEquals(profile, guest.profile("guest"))
                    assertEquals("invitation", guest.invitations().right)
                    assertEquals(404, assertFailsWith<ApiError> { guest.revokeInvitation(link.id) }.status)
                    assertEquals(403, assertFailsWith<ApiError> { guest.createInvitation(0, 1, "none") }.status)
                    guest.createInvitation(7, 1, "none")
                    assertEquals(1, guest.invitations().links.size)
                    guest.signOut()
                    assertEquals(1L, inviter.invitations().links.single().uses)
                    inviter.revokeInvitation(link.id)
                    assertTrue(inviter.invitations().links.isEmpty())
                    assertEquals("revoked", assertFailsWith<ApiError> {
                        guest.register(server, "later", password, code, profile)
                    }.invitationStatus)
                }
            }
        } finally {
            engine.close()
        }
    }
}
