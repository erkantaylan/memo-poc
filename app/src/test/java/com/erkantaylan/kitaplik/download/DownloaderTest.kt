package com.erkantaylan.kitaplik.download

import com.erkantaylan.kitaplik.catalog.LibraryApi
import com.erkantaylan.kitaplik.catalog.RefusedException
import com.erkantaylan.kitaplik.catalog.SiteCatalogSource
import com.erkantaylan.kitaplik.item
import com.erkantaylan.kitaplik.newTokens
import com.erkantaylan.kitaplik.session
import com.erkantaylan.kitaplik.signedIn
import com.erkantaylan.kitaplik.storage.LibraryStore
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class DownloaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val contents = ByteArray(100_000) { (it % 251).toByte() }
    private val book = item("7", contents)

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private val store by lazy { LibraryStore(folder.root) }

    private fun downloader(): Downloader {
        val session = server.session(signedIn())
        return Downloader(SiteCatalogSource(LibraryApi(server.url("/"), session, OkHttpClient()), session, "x"), store)
    }

    private fun answer(bytes: ByteArray, code: Int = 200) =
        MockResponse.Builder().code(code).body(okio.Buffer().write(bytes)).build()

    @Test fun `a book arrives whole`() = runBlocking {
        server.enqueue(answer(contents))
        val file = downloader().download(book)
        assertArrayEquals(contents, file.readBytes())
        assertEquals("Bearer old-access", server.takeRequest().headers["Authorization"])
    }

    @Test fun `a token that ran out halfway is renewed and the rest is fetched`() = runBlocking {
        store.partFileFor(book).writeBytes(contents.copyOf(40_000))
        server.enqueue(MockResponse(code = 401))
        server.enqueue(newTokens())
        server.enqueue(answer(contents.copyOfRange(40_000, contents.size), 206))

        assertArrayEquals(contents, downloader().download(book).readBytes())

        assertEquals("bytes=40000-", server.takeRequest().headers["Range"])
        server.takeRequest()
        val again = server.takeRequest()
        assertEquals("bytes=40000-", again.headers["Range"])
        assertEquals("Bearer new-access", again.headers["Authorization"])
    }

    @Test fun `a refusal after renewing is reported, not repeated`() {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(newTokens())
        server.enqueue(MockResponse(code = 401))
        assertThrows(RefusedException::class.java) { runBlocking { downloader().download(book) } }
        assertEquals(3, server.requestCount)
    }

    @Test fun `a leftover that is too long is started over`() = runBlocking {
        store.partFileFor(book).writeBytes(ByteArray(contents.size))
        server.enqueue(answer(contents))
        assertArrayEquals(contents, downloader().download(book).readBytes())
        assertEquals(null, server.takeRequest().headers["Range"])
    }

    @Test fun `other bytes than the list promised are not kept`() {
        server.enqueue(answer(ByteArray(contents.size)))
        assertThrows(IOException::class.java) { runBlocking { downloader().download(book) } }
        assertFalse(store.isDownloaded(book))
        assertFalse(store.partFileFor(book).exists())
    }
}
