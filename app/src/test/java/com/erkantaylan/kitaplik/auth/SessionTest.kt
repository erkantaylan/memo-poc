package com.erkantaylan.kitaplik.auth

import com.erkantaylan.kitaplik.MemorySessionStore
import com.erkantaylan.kitaplik.NOW
import com.erkantaylan.kitaplik.json
import com.erkantaylan.kitaplik.newTokens
import com.erkantaylan.kitaplik.session
import com.erkantaylan.kitaplik.signedIn
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.URLDecoder

class SessionTest {
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun formOf(body: String) = body.split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private inline fun <reified T : Throwable> fails(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw t
        }
        throw AssertionError("Expected ${T::class.simpleName}")
    }

    @Test fun `the challenge is the one in the PKCE standard's own example`() {
        // RFC 7636, appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            PendingSignIn("s", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").challenge,
        )
    }

    @Test fun `signing in asks for the library only and exchanges the code with the verifier`() = runBlocking {
        val store = MemorySessionStore()
        val session = server.session(store)
        val url = session.begin().toHttpUrl()
        val site = server.url("/").toString().trimEnd('/')

        assertEquals("/authorize", url.encodedPath)
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals("kitaplik", url.queryParameter("client_id"))
        assertEquals("$site/app/kitaplik/signed-in", url.queryParameter("redirect_uri"))
        assertEquals("books offline_access", url.queryParameter("scope"))
        assertEquals("$site/api/books", url.queryParameter("resource"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertFalse(url.toString().contains(store.saved.pending!!.verifier))

        val pending = store.saved.pending!!
        server.enqueue(newTokens())
        val answer = mapOf("state" to pending.state, "code" to "the-code", "iss" to site)
        assertTrue(session.finish(answer::get))

        val request = server.takeRequest()
        val form = formOf(request.body!!.utf8())
        assertEquals("/token", request.url.encodedPath)
        assertEquals("authorization_code", form["grant_type"])
        assertEquals("the-code", form["code"])
        assertEquals(pending.verifier, form["code_verifier"])
        assertEquals("$site/app/kitaplik/signed-in", form["redirect_uri"])
        assertEquals(Tokens("new-access", "new-refresh", NOW + 3_600_000), store.saved.tokens)
        assertNull(store.saved.pending)
        assertEquals(Account.SignedIn(""), session.account.value)
    }

    @Test fun `an answer to a question the app did not ask changes nothing`() = runBlocking {
        val store = signedIn()
        val session = server.session(store)
        assertFalse(session.finish(mapOf("state" to "x", "code" to "stolen")::get))
        session.begin()
        val before = store.saved
        assertFalse(session.finish(mapOf("state" to "x", "code" to "stolen")::get))
        assertEquals(before, store.saved)
        assertEquals(0, server.requestCount)
    }

    @Test fun `an answer from another site is refused`() = runBlocking {
        val store = MemorySessionStore()
        val session = server.session(store)
        session.begin()
        val answer = mapOf("state" to store.saved.pending!!.state, "code" to "c", "iss" to "https://elsewhere.example")
        fails<IOException> { session.finish(answer::get) }
        assertEquals(0, server.requestCount)
        assertEquals(Account.SignedOut, session.account.value)
    }

    @Test fun `saying no on the site leaves the app signed out and able to ask again`() = runBlocking {
        val store = MemorySessionStore()
        val session = server.session(store)
        val first = session.begin()
        val answer = mapOf("state" to store.saved.pending!!.state, "error" to "access_denied")
        val e = fails<IOException> { session.finish(answer::get) }
        assertEquals("Not signed in: access was not allowed.", e.message)
        assertEquals(Account.SignedOut, session.account.value)
        assertNotEquals(first, session.begin())
    }

    @Test fun `a token about to run out is refreshed, once, however many ask`() = runBlocking {
        val store = signedIn(expiresInMillis = 30_000)
        val session = server.session(store)
        server.enqueue(newTokens())
        val tokens = List(8) { async { session.accessToken() } }.awaitAll()
        assertEquals(setOf("new-access"), tokens.toSet())
        assertEquals(1, server.requestCount)
        val form = formOf(server.takeRequest().body!!.utf8())
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("old-refresh", form["refresh_token"])
        assertEquals("new-refresh", store.saved.tokens!!.refresh)
    }

    @Test fun `a refused token is replaced once for everyone it was refused to`() = runBlocking {
        val session = server.session(signedIn())
        server.enqueue(newTokens())
        List(5) { async { session.renew("old-access") } }.awaitAll()
        assertEquals(1, server.requestCount)
        assertEquals("new-access", session.accessToken())
    }

    @Test fun `a refused refresh ends the session and says so`() = runBlocking {
        val store = signedIn(expiresInMillis = 0)
        val session = server.session(store)
        server.enqueue(json("""{"error":"invalid_grant"}""", 400))
        fails<SessionEndedException> { session.accessToken() }
        assertEquals(Account.Ended, session.account.value)
        assertNull(store.saved.tokens)
        // Still so after the app is started again, and without asking the site again.
        assertEquals(Account.Ended, server.session(store).account.value)
        fails<SessionEndedException> { session.accessToken() }
        assertEquals(1, server.requestCount)
    }

    @Test fun `a site in trouble does not end the session`() = runBlocking {
        val store = signedIn(expiresInMillis = 0)
        val session = server.session(store)
        server.enqueue(MockResponse(code = 503))
        fails<IOException> { session.accessToken() }
        assertEquals("old-refresh", store.saved.tokens!!.refresh)
        server.enqueue(newTokens())
        assertEquals("new-access", session.accessToken())
    }

    @Test fun `signing out forgets the tokens even when the site cannot be told`() = runBlocking {
        val store = signedIn()
        val session = server.session(store)
        server.enqueue(MockResponse(code = 500))
        session.signOut()
        assertEquals(SavedSession(), store.saved)
        assertEquals(Account.SignedOut, session.account.value)
        val request = server.takeRequest()
        assertEquals("/revoke", request.url.encodedPath)
        assertEquals("old-refresh", formOf(request.body!!.utf8())["token"])
        fails<SignedOutException> { session.accessToken() }
        Unit
    }
}
