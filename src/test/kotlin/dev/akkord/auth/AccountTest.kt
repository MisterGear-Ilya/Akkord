package dev.akkord.auth

import kotlinx.coroutines.runBlocking
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountTest {
    @Test
    fun `demo plus account unlocks remote scores`() = runBlocking {
        val account = AccountClient.login("", "plus@akkord.local", "plus")
        assertTrue(account.signedIn)
        assertEquals(AccountTier.PLUS, account.activeTier)
        assertTrue(account.has(Privilege.REMOTE_SCORE))
        assertFalse(account.has(Privilege.CLOUD_SYNC))
    }

    @Test
    fun `demo pro account unlocks cloud sync`() = runBlocking {
        val account = AccountClient.login("local", "pro@akkord.local", "pro")
        assertEquals(AccountTier.PRO, account.activeTier)
        assertTrue(account.has(Privilege.REMOTE_SCORE))
        assertTrue(account.has(Privilege.CLOUD_SYNC))
        assertTrue(account.has(Privilege.MUSIC_GENERATION))
    }

    @Test
    fun `free account keeps remote scores locked`() = runBlocking {
        val account = AccountClient.login("", "free@akkord.local", "free")
        assertEquals(AccountTier.FREE, account.activeTier)
        assertFalse(account.has(Privilege.REMOTE_SCORE))
    }

    @Test
    fun `wrong demo password is rejected`() {
        assertFails { runBlocking { AccountClient.login("", "plus@akkord.local", "wrong") } }
    }

    @Test
    fun `expired account loses privileges`() {
        val account = Account(
            id = "1",
            email = "plus@akkord.local",
            tier = AccountTier.PLUS,
            token = "token",
            expiresAt = System.currentTimeMillis() - 1_000,
        )
        assertTrue(account.expired)
        assertEquals(AccountTier.GUEST, account.activeTier)
        assertFalse(account.has(Privilege.REMOTE_SCORE))
    }

    @Test
    fun `explicit privilege works without a high tier`() {
        val account = Account(
            id = "2",
            email = "free@akkord.local",
            tier = AccountTier.FREE,
            token = "token",
            privileges = setOf(Privilege.REMOTE_SCORE),
        )
        assertTrue(account.has(Privilege.REMOTE_SCORE))
    }

    @Test
    fun `remote login parses token and tier`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/login") { exchange ->
            val bytes = """
                {
                  "token": "server-token",
                  "account": {
                    "id": "user-1",
                    "email": "reader@example.com",
                    "name": "Читатель",
                    "tier": "PRO",
                    "expiresAt": 0
                  }
                }
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val account = AccountClient.login(
                "http://127.0.0.1:${server.address.port}",
                "reader@example.com",
                "secret",
            )
            assertEquals("server-token", account.token)
            assertEquals("Читатель", account.title)
            assertEquals(AccountTier.PRO, account.activeTier)
            assertTrue(account.has(Privilege.CLOUD_SYNC))
        } finally {
            server.stop(0)
        }
    }
}
