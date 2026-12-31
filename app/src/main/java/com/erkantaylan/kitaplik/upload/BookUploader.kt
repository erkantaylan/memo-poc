package com.erkantaylan.kitaplik.upload

import com.erkantaylan.kitaplik.catalog.ItemKind
import com.erkantaylan.kitaplik.catalog.LibraryApi
import com.erkantaylan.kitaplik.catalog.SiteBook
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException

/** A book and what the person said about it. */
data class NewBook(
    val file: File,
    val filename: String,
    val title: String,
    val author: String,
    /** A shelf's key, or empty for none. */
    val shelf: String,
)

/** [alreadyThere] when the site had the very same file, which then stays as it is. */
data class AddedBook(val book: SiteBook, val alreadyThere: Boolean)

/** Sends one book to the shared library: ask, send the file, say what it is. */
class BookUploader(private val api: LibraryApi) {

    suspend fun add(book: NewBook, onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> }): AddedBook {
        val total = book.file.length()
        if (total == 0L) throw IOException("The file is empty.")

        api.checkUpload(total)
        val answer = api.upload(nameWithExtension(book), FileBody(book.file, onProgress))
        answer.existing?.let { return AddedBook(it, alreadyThere = true) }

        val uploadId = answer.uploadId ?: throw IOException("The site did not say where it put the file.")
        return AddedBook(api.save(uploadId, book.title, book.author, book.shelf), alreadyThere = false)
    }

    /** The site goes by the name's ending, which a shared file sometimes lacks. */
    private fun nameWithExtension(book: NewBook): String {
        val kind = FileDetails.kindOf(book.file, book.filename)
        val ending = book.filename.substringAfterLast('.', "").lowercase()
        return if (kind == ItemKind.UNKNOWN || ending == kind.format || ending == "markdown") book.filename
        else "${book.filename}.${kind.format}"
    }

    private class FileBody(
        private val file: File,
        private val onProgress: (sent: Long, total: Long) -> Unit,
    ) : RequestBody() {

        override fun contentType() = "application/octet-stream".toMediaType()

        override fun contentLength() = file.length()

        override fun writeTo(sink: BufferedSink) {
            val total = contentLength()
            var sent = 0L
            var reported = 0L
            onProgress(0, total)
            file.source().use { source ->
                while (true) {
                    val read = source.read(sink.buffer, 64 * 1024)
                    if (read < 0) break
                    sink.emitCompleteSegments()
                    sent += read
                    if (sent - reported >= 256 * 1024) {
                        onProgress(sent, total)
                        reported = sent
                    }
                }
            }
            onProgress(sent, total)
        }
    }
}
