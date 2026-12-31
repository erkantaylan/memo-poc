package com.erkantaylan.kitaplik.upload

import com.erkantaylan.kitaplik.catalog.LibraryApi
import com.erkantaylan.kitaplik.catalog.RefusedException
import com.erkantaylan.kitaplik.json
import com.erkantaylan.kitaplik.newTokens
import com.erkantaylan.kitaplik.session
import com.erkantaylan.kitaplik.signedIn
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookUploaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val contents = "%PDF-1.7".toByteArray() + ByteArray(700_000) { it.toByte() }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun uploader() =
        BookUploader(LibraryApi(server.url("/"), server.session(signedIn()), OkHttpClient()))

    private fun book(filename: String = "scan.pdf") =
        NewBook(folder.newFile().apply { writeBytes(contents) }, filename, "Dune", "Frank Herbert", "fiction")

    private val saved = """{"id":5,"title":"Dune","filename":"scan.pdf","format":"pdf",
        "path":"/api/books/5/file","bytes":${contents.size},"modified":1}"""

    @Test fun `asks, sends the file, then says what it is`() = runBlocking {
        server.enqueue(MockResponse(code = 204))
        server.enqueue(json("""{"uploadId":31,"existing":null,"title":"Guess"}""", 201))
        server.enqueue(json(saved, 201))
        val progress = mutableListOf<Long>()

        val added = uploader().add(book()) { sent, _ -> progress += sent }

        assertEquals(5L, added.book.id)
        assertFalse(added.alreadyThere)
        assertEquals("${contents.size}", server.takeRequest().url.queryParameter("bytes"))
        val upload = server.takeRequest()
        assertEquals("scan.pdf", upload.url.queryParameter("name"))
        assertArrayEquals(contents, upload.body!!.toByteArray())
        val save = server.takeRequest()
        assertEquals("""{"uploadId":31,"title":"Dune","author":"Frank Herbert","category":"fiction"}""",
            save.body!!.utf8())
        assertEquals(contents.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test fun `a book the library has is not saved again`() = runBlocking {
        server.enqueue(MockResponse(code = 204))
        server.enqueue(json("""{"uploadId":null,"existing":$saved}"""))
        val added = uploader().add(book())
        assertTrue(added.alreadyThere)
        assertEquals(2, server.requestCount)
    }

    @Test fun `a refusal comes before the file is sent`() {
        server.enqueue(json("""{"detail":"There is no room left."}""", 507))
        val e = assertThrows(RefusedException::class.java) { runBlocking { uploader().add(book()) } }
        assertEquals("There is no room left.", e.message)
        assertEquals(1, server.requestCount)
    }

    @Test fun `a token that runs out while sending does not lose the book`() = runBlocking {
        server.enqueue(MockResponse(code = 204))
        server.enqueue(MockResponse(code = 401))
        server.enqueue(newTokens())
        server.enqueue(json("""{"uploadId":31}""", 201))
        server.enqueue(json(saved, 201))
        assertEquals(5L, uploader().add(book()).book.id)
    }

    @Test fun `a shared file without an ending gets the right one`() = runBlocking {
        server.enqueue(MockResponse(code = 204))
        server.enqueue(json("""{"uploadId":31}""", 201))
        server.enqueue(json(saved, 201))
        uploader().add(book(filename = "document 12"))
        server.takeRequest()
        assertEquals("document 12.pdf", server.takeRequest().url.queryParameter("name"))
    }
}
