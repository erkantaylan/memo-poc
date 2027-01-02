package com.erkantaylan.kitaplik.catalog

import com.erkantaylan.kitaplik.item
import com.erkantaylan.kitaplik.json
import com.erkantaylan.kitaplik.newTokens
import com.erkantaylan.kitaplik.session
import com.erkantaylan.kitaplik.signedIn
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException

class LibraryApiTest {
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun api() = LibraryApi(server.url("/"), server.session(signedIn()), OkHttpClient())

    private fun book(id: Int, year: String = "1965") = """{"id":$id,"title":"Book $id","filename":"b$id.epub",
        "category":null,"author":"A","year":$year,"series":null,"language":"en","format":"epub",
        "path":"/api/books/$id/file","bytes":10,"modified":1700000000,"md5":"aa","sha256":"bb","uploader":"x"}"""

    @Test fun `the whole list is fetched, page by page, with the token on it`() = runBlocking {
        val first = (1..200).joinToString(",") { book(it) }
        server.enqueue(json("""{"total":201,"page":1,"pageSize":200,"items":[$first]}"""))
        // A book added in between pushes one onto the next page: it must not appear twice.
        server.enqueue(json("""{"total":202,"page":2,"pageSize":200,"items":[${book(200)},${book(201, "null")}]}"""))

        val books = api().books()

        assertEquals(201, books.size)
        val request = server.takeRequest()
        assertEquals("/api/books", request.url.encodedPath)
        assertEquals("200", request.url.queryParameter("pageSize"))
        assertEquals("Bearer old-access", request.headers["Authorization"])
        assertEquals("2", server.takeRequest().url.queryParameter("page"))

        val item = books.first().toItem()
        assertEquals("1", item.id)
        assertEquals("other", item.category)
        assertEquals("1965", item.year)
        assertEquals("", item.series)
        assertEquals("", books.last().toItem().year)
    }

    @Test fun `an expired token costs one refresh and one more try`() = runBlocking {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(newTokens())
        server.enqueue(json("""[{"key":"fiction","name":"Fiction"}]"""))
        assertEquals(listOf(Shelf("fiction", "Fiction")), api().shelves())
        server.takeRequest()
        assertEquals("/token", server.takeRequest().url.encodedPath)
        assertEquals("Bearer new-access", server.takeRequest().headers["Authorization"])
    }

    @Test fun `a second refusal is final`() {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(newTokens())
        server.enqueue(MockResponse(code = 401))
        val e = assertThrows(RefusedException::class.java) { runBlocking { api().shelves() } }
        assertEquals(401, e.code)
        assertEquals(3, server.requestCount)
    }

    @Test fun `the site's own reason is what the person reads`() {
        server.enqueue(json("""{"title":"Too large","detail":"The library takes books up to 200 MB."}""", 413))
        val e = assertThrows(RefusedException::class.java) { runBlocking { api().checkUpload(1) } }
        assertEquals("The library takes books up to 200 MB.", e.message)
    }

    @Test fun `the token never goes to another address`() {
        val elsewhere = item("1").copy(path = "https://elsewhere.example/api/books/1/file")
        assertThrows(IOException::class.java) { runBlocking { api().fileRequest(elsewhere) } }
        val request = runBlocking { api().fileRequest(item("1")) }
        assertEquals(server.url("/api/books/1/file"), request.url)
    }
}
