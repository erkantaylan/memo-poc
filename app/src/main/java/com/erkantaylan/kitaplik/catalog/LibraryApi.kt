package com.erkantaylan.kitaplik.catalog

import com.erkantaylan.kitaplik.auth.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** One book as the site describes it. */
@Serializable
data class SiteBook(
    val id: Long,
    val title: String,
    val filename: String,
    val category: String = "",
    val author: String = "",
    val year: Int? = null,
    val series: String = "",
    val format: String,
    val path: String,
    val bytes: Long,
    val modified: Long = 0,
    val md5: String? = null,
) {
    fun toItem() = LibraryItem(
        id = id.toString(),
        title = title,
        filename = filename,
        category = category.ifBlank { "other" },
        author = author,
        year = year?.toString().orEmpty(),
        series = series,
        format = format,
        path = path,
        bytes = bytes,
        modified = modified,
        md5 = md5,
    )
}

@Serializable
private data class SitePage(val total: Int, val items: List<SiteBook>)

@Serializable
data class Shelf(val key: String, val name: String)

@Serializable
private data class Caller(val name: String = "")

@Serializable
data class UploadAnswer(val uploadId: Long? = null, val existing: SiteBook? = null)

@Serializable
private data class SaveBook(
    val uploadId: Long,
    val title: String,
    val author: String,
    val category: String?,
)

@Serializable
private data class Problem(val detail: String? = null, val title: String? = null)

/** The site said no, in words meant for the person. */
class RefusedException(val code: Int, message: String) : IOException(message)

/**
 * The shared library's API on the site. Every call carries the person's token,
 * and one that is refused as expired is sent once more with a new one.
 */
class LibraryApi(
    private val site: HttpUrl,
    private val session: Session,
    private val client: OkHttpClient,
) {
    /** The whole list. The site hands it out in pages. */
    suspend fun books(): List<SiteBook> {
        val all = LinkedHashMap<Long, SiteBook>()
        var page = 1
        while (true) {
            val url = library().newBuilder()
                .addQueryParameter("sort", "added")
                .addQueryParameter("pageSize", PAGE_SIZE.toString())
                .addQueryParameter("page", page.toString())
                .build()
            val answer = call(Request.Builder().url(url)) { read<SitePage>(it) }
            // Newest first, so a book added meanwhile shows up twice at worst.
            answer.items.forEach { all.putIfAbsent(it.id, it) }
            if (answer.items.isEmpty() || page * PAGE_SIZE >= answer.total) return all.values.toList()
            page++
        }
    }

    suspend fun shelves(): List<Shelf> =
        call(Request.Builder().url(library("categories"))) { read(it) }

    /** The name the person goes by on the site. */
    suspend fun name(): String =
        call(Request.Builder().url(library("me"))) { read<Caller>(it).name }

    /**
     * Asks whether a file of this size would be taken. A refusal in the middle
     * of a long upload often arrives as a broken connection with no reason in
     * it, so the question comes first.
     */
    suspend fun checkUpload(bytes: Long) {
        val url = library("uploads").newBuilder()
            .addQueryParameter("bytes", bytes.toString())
            .build()
        call(Request.Builder().url(url)) { }
    }

    suspend fun upload(filename: String, body: RequestBody): UploadAnswer {
        val url = library("uploads").newBuilder().addQueryParameter("name", filename).build()
        return call(Request.Builder().url(url).post(body)) { read(it) }
    }

    suspend fun save(uploadId: Long, title: String, author: String, category: String?): SiteBook {
        val body = catalogJson
            .encodeToString(SaveBook(uploadId, title, author, category?.ifBlank { null }))
            .toRequestBody("application/json".toMediaType())
        return call(Request.Builder().url(library()).post(body)) { read(it) }
    }

    /** A request for a book's bytes, with the token already on it. */
    suspend fun fileRequest(item: LibraryItem): Request {
        val url = site.resolve(item.path)
        // The token goes to the site and nowhere else, whatever a list says.
        if (url == null || url.host != site.host || url.port != site.port || url.scheme != site.scheme) {
            throw IOException("\"${item.title}\" is not on the site.")
        }
        return authorized(Request.Builder().url(url))
    }

    /** After a 401 to [refused]: gets a new token, or says why there is none. */
    suspend fun renew(refused: Request) {
        session.renew(refused.header("Authorization").orEmpty().removePrefix(BEARER))
    }

    private suspend fun <T> call(request: Request.Builder, use: (Response) -> T): T =
        withContext(Dispatchers.IO) {
            val first = authorized(request)
            val response = client.newCall(first).execute()
            if (response.code != 401) return@withContext response.use { use(checked(it)) }

            response.close()
            renew(first)
            client.newCall(authorized(request)).execute().use { use(checked(it)) }
        }

    private suspend fun authorized(request: Request.Builder): Request =
        request.header("Authorization", BEARER + session.accessToken()).build()

    private fun library(vararg segments: String): HttpUrl =
        site.newBuilder().addPathSegments("api/books")
            .apply { segments.forEach(::addPathSegment) }
            .build()

    private inline fun <reified T> read(response: Response): T =
        catalogJson.decodeFromString(response.body.string())

    companion object {
        private const val PAGE_SIZE = 200
        private const val BEARER = "Bearer "

        fun checked(response: Response): Response {
            if (response.isSuccessful) return response
            throw RefusedException(response.code, reasonOf(response))
        }

        /** The site's own sentence where it gave one. */
        fun reasonOf(response: Response): String {
            val problem = runCatching {
                catalogJson.decodeFromString<Problem>(response.peekBody(64 * 1024).string())
            }.getOrNull()
            return problem?.detail?.ifBlank { null } ?: when (response.code) {
                401 -> "The site did not accept the sign-in."
                403 -> "Your account does not have access to the library."
                413 -> "The file is too large for the site."
                429 -> "Too many requests at once. Try again in a minute."
                in 500..599 -> "The site has a problem (HTTP ${response.code}). Try again later."
                else -> "The site answered HTTP ${response.code}."
            }
        }
    }
}
