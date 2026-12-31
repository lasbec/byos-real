package byosreal

import io.ktor.client.engine.okhttp.OkHttp
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ServerIntegrationTest {
    @Test
    fun restoresTheOriginalSessionBeforeSwitchingOrigins() = runBlocking {
        val origin = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val other = origin.replace("127.0.0.1", "localhost")
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        val storage = object : SessionStorage {
            var value: SavedSession? = null
            override fun load() = value
            override fun save(session: SavedSession?) { value = session }
        }
        val engine = OkHttp.create()
        try {
            ByosClient(engine, storage).use { it.signIn(origin, "alice", password) }
            val saved = assertNotNull(storage.load())
            assertEquals(origin, saved.address)
            ByosClient(engine, storage).use { client ->
                client.resume(saved)
                assertFailsWith<IllegalStateException> { client.serverInfo(other) }
                assertFailsWith<IllegalStateException> { client.signIn(other, "bob", password) }
                client.signOut()
                assertNull(storage.load())
                assertEquals(401, assertFailsWith<ApiError> { client.resume(saved) }.status)
                client.signIn(other, "bob", password)
                assertEquals(other, storage.load()?.address)
                assertEquals("bob", storage.load()?.username)
                client.signOut()
                assertNull(storage.load())
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun twoMembersExchangePhotos() = runBlocking {
        val server = requireNotNull(System.getenv("BYOS_TEST_SERVER"))
        val password = requireNotNull(System.getenv("BYOS_TEST_PASSWORD"))
        val jpeg = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(5, 6, BufferedImage.TYPE_INT_RGB), "jpeg", this)
        }.toByteArray()
        val engine = OkHttp.create()
        try {
            ByosClient(engine).use { alice ->
                ByosClient(engine).use { bob ->
                    assertEquals("invite", alice.serverInfo(server).registration)
                    assertEquals(403, assertFailsWith<ApiError> {
                        alice.register(server, "mallory", password, "invalid", Profile("", "", shareLocality = false))
                    }.status)
                    val first = alice.signIn(server, "alice", password)
                    assertFalse(first.unlocked)
                    assertSame(first, alice.refresh())
                    assertEquals(30, first.upcoming.size)
                    assertFalse(first.shareLocality)
                    alice.editProfile("alice", Profile("", "", shareLocality = true))
                    assertTrue(alice.refresh().shareLocality)
                    val a = alice.publish(first.current.start, jpeg, jpeg, "Café 🌻", capturedAt = 123, locality = "Köln")
                    assertEquals("Köln", a.locality)
                    assertEquals(123L, a.capturedAt)
                    assertEquals("Café 🌻", a.title)
                    val second = bob.signIn(server, "bob", password)
                    assertFalse(second.unlocked)
                    assertEquals(404, assertFailsWith<ApiError> { bob.photo(a.id, Camera.FRONT) }.status)
                    assertEquals(404, assertFailsWith<ApiError> { bob.comment(a.id, "Hello") }.status)
                    val b = bob.publish(second.current.start, jpeg, jpeg, locality = "Ignored")
                    assertEquals("", b.locality)
                    val memory = alice.memories().single()
                    assertEquals(first.current.start, memory.start)
                    assertEquals(a, memory.post)
                    assertTrue(alice.memories(first.current.start).isEmpty())
                    val profile = Profile("Alice", "Hello there", "rear", false)
                    alice.editProfile("alice", profile)
                    assertEquals("rear", alice.refresh().firstCamera)
                    assertEquals(404, assertFailsWith<ApiError> { bob.editProfile("alice", profile) }.status)
                    assertEquals(listOf(Person("alice", "Alice")), bob.search("LIC"))
                    assertTrue(bob.search("%_").isEmpty())
                    assertTrue(bob.friends().isEmpty())
                    alice.setFriend("bob", true)
                    assertEquals(1, bob.refresh().incomingRequestCount)
                    assertEquals(0, alice.refresh().incomingRequestCount)
                    assertEquals(404, assertFailsWith<ApiError> { bob.profile("alice") }.status)
                    assertEquals(listOf(Relationship("alice", "incoming")), bob.friends())
                    assertEquals(listOf(Relationship("bob", "outgoing")), alice.friends())
                    assertEquals(listOf(b), bob.refresh().posts)
                    bob.setFriend("alice", true)
                    assertEquals(0, bob.refresh().incomingRequestCount)
                    assertEquals(listOf(Relationship("alice", "friends")), bob.friends())
                    assertFalse(alice.refresh().shareLocality)
                    assertEquals(profile.copy(shareLocality = null), bob.profile("alice"))
                    assertEquals(setOf(a, b), bob.refresh().posts.toSet())
                    checkMemoryExports(alice, bob, memory)
                    checkMemoryExports(bob, alice, bob.memories().single())
                    for (camera in Camera.entries) {
                        val bytes = bob.photo(a.id, camera)
                        assertEquals(6, ImageIO.read(ByteArrayInputStream(bytes)).height)
                    }
                    assertTrue(alice.refresh().unlocked)
                    val comment = alice.comment(b.id, "Great shot!")
                    val reaction = alice.react(b.id, jpeg)
                    assertEquals(listOf(comment, reaction), bob.replies(b.id))
                    assertTrue(bob.reaction(reaction.id).isNotEmpty())
                    assertEquals(404, assertFailsWith<ApiError> { bob.deleteReply(comment.id) }.status)
                    alice.deleteReply(comment.id)
                    assertEquals(listOf(reaction), bob.replies(b.id))
                    val slots = alice.realMojis()
                    assertEquals(listOf("🙃", "😏", "🤩", "😬", "🤭"), slots.map { it.emoji })
                    alice.setRealMoji(b.id, 1)
                    assertEquals(slots.first(), alice.refresh().posts.single { it.id == b.id }.myRealMoji)
                    val original = bob.replies(b.id).last()
                    assertEquals(slots.first(), original.realMoji)
                    alice.setRealMoji(b.id, 2)
                    val replacement = original.copy(realMoji = slots[1])
                    assertEquals(listOf(reaction, replacement), bob.replies(b.id))
                    alice.saveSelfie(2, jpeg)
                    val selfie = alice.realMojis()[1]
                    assertTrue(selfie.selfie.isNotBlank())
                    ByosClient(engine).use { relaunched ->
                        val feed = relaunched.signIn(server, "alice", password)
                        assertEquals(selfie, feed.posts.single { it.id == b.id }.myRealMoji)
                        relaunched.signOut()
                    }
                    assertEquals(selfie, bob.replies(b.id).last().realMoji)
                    assertTrue(alice.selfie(2).contentEquals(bob.reaction(original.id)))
                    alice.saveSelfie(2, jpeg)
                    val updated = alice.realMojis()[1]
                    assertTrue(selfie.selfie != updated.selfie)
                    assertEquals(updated, bob.replies(b.id).last().realMoji)
                    alice.removeSelfie(2)
                    assertEquals(listOf(reaction, replacement), bob.replies(b.id))
                    assertEquals(404, assertFailsWith<ApiError> { bob.reaction(original.id) }.status)
                    alice.saveSelfie(2, jpeg)
                    assertEquals(404, assertFailsWith<ApiError> { bob.editTitle(a.id, "Oops") }.status)
                    assertEquals(400, assertFailsWith<ApiError> { alice.editTitle(a.id, "x".repeat(65)) }.status)
                    alice.editTitle(a.id, "")
                    assertEquals("", bob.refresh().posts.first { it.id == a.id }.title)
                    bob.setFriend("alice", false)
                    assertTrue(bob.replies(b.id).isEmpty())
                    assertEquals(404, assertFailsWith<ApiError> { bob.reaction(original.id) }.status)
                    assertEquals(404, assertFailsWith<ApiError> { bob.reaction(reaction.id) }.status)
                    assertTrue(alice.friends().isEmpty())
                    assertEquals(404, assertFailsWith<ApiError> { bob.profile("alice") }.status)
                    assertEquals(404, assertFailsWith<ApiError> { alice.photo(b.id, Camera.FRONT) }.status)
                    bob.deletePost(b.id)
                    assertTrue(bob.memories().isEmpty())
                    assertFalse(bob.refresh().unlocked)
                    assertEquals(404, assertFailsWith<ApiError> { bob.photo(a.id, Camera.REAR) }.status)
                    bob.signOut()
                    assertNull(bob.updates)
                    alice.deletePost(a.id)
                    alice.signOut()
                }
            }
        } finally {
            engine.close()
        }
    }
}
