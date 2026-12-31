package com.erkantaylan.kitaplik.upload

import com.erkantaylan.kitaplik.catalog.ItemKind
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * What a file says about itself, as a starting point for the person to correct.
 *
 * Read on the phone, before anything is sent, so that sending is decided on the
 * same screen. Files are often wrong or silent about themselves, and a file that
 * cannot be understood here is no reason to refuse it: the site decides that.
 */
data class FileDetails(val title: String, val author: String) {

    companion object {
        fun of(file: File, filename: String): FileDetails {
            val found = runCatching {
                when (kindOf(file, filename)) {
                    ItemKind.EPUB -> fromEpub(file)
                    ItemKind.PDF -> fromPdf(file)
                    ItemKind.MARKDOWN -> fromMarkdown(file)
                    ItemKind.UNKNOWN -> null
                }
            }.getOrNull()
            return FileDetails(
                title = found?.title?.tidy()?.takeUnless(::isPlaceholder) ?: titleFrom(filename),
                author = found?.author?.tidy().orEmpty(),
            )
        }

        /** By name first; a file shared without a proper one is recognised by its first bytes. */
        fun kindOf(file: File, filename: String): ItemKind {
            when (filename.substringAfterLast('.', "").lowercase()) {
                "epub" -> return ItemKind.EPUB
                "pdf" -> return ItemKind.PDF
                "md", "markdown" -> return ItemKind.MARKDOWN
            }
            val start = file.inputStream().use { it.readUpTo(1024) }
            val text = String(start, Charsets.ISO_8859_1)
            return when {
                text.startsWith("PK") && "application/epub+zip" in text -> ItemKind.EPUB
                "%PDF-" in text -> ItemKind.PDF
                else -> ItemKind.UNKNOWN
            }
        }

        private fun titleFrom(filename: String): String =
            filename.substringBeforeLast('.').replace('_', ' ').tidy().ifEmpty { filename }

        // -------------------------------------------------------------- epub

        private fun fromEpub(file: File): FileDetails = ZipFile(file).use { zip ->
            fun parse(name: String): Element = zip.getInputStream(zip.getEntry(name)).use(::parseXml)

            val opf = parse("META-INF/container.xml").all("rootfile").first().getAttribute("full-path")
            val metadata = parse(opf).all("metadata").first()
            FileDetails(
                title = metadata.all("title").firstOrNull()?.textContent.orEmpty(),
                author = metadata.all("creator").joinToString(", ") { it.textContent.tidy() },
            )
        }

        // --------------------------------------------------------------- pdf

        /** The XMP packet, which PDF keeps uncompressed so that it can be found like this. */
        private fun fromPdf(file: File): FileDetails? {
            val packet = findPacket(file) ?: return null
            val root = parseXml(packet.byteInputStream(Charsets.ISO_8859_1))
            fun values(name: String) = root.all(name).firstOrNull()?.all("li").orEmpty()
                .map { it.textContent.tidy() }.filter { it.isNotEmpty() }
            return FileDetails(
                title = values("title").firstOrNull().orEmpty(),
                author = values("creator").joinToString(", "),
            )
        }

        private fun findPacket(file: File): String? {
            val from = "<x:xmpmeta"
            val to = "</x:xmpmeta>"
            file.inputStream().buffered().use { input ->
                var tail = ""
                while (true) {
                    val chunk = input.readUpTo(256 * 1024)
                    if (chunk.isEmpty()) return null
                    val text = tail + String(chunk, Charsets.ISO_8859_1)
                    val start = text.indexOf(from)
                    if (start < 0) {
                        tail = text.takeLast(from.length)
                        continue
                    }
                    var packet = text.substring(start)
                    while (to !in packet) {
                        val more = input.readUpTo(256 * 1024)
                        if (more.isEmpty() || packet.length > 4 * 1024 * 1024) return null
                        packet += String(more, Charsets.ISO_8859_1)
                    }
                    return packet.substringBefore(to) + to
                }
            }
        }

        // ---------------------------------------------------------- markdown

        private fun fromMarkdown(file: File): FileDetails {
            val lines = String(file.inputStream().use { it.readUpTo(64 * 1024) }, Charsets.UTF_8)
                .removePrefix("\uFEFF").lines()
            val front = if (lines.first().trim() == "---") {
                lines.drop(1).takeWhile { it.trim() != "---" }.filter { ':' in it }.associate {
                    it.substringBefore(':').trim().lowercase() to
                        it.substringAfter(':').trim().trim('"', '\'')
                }
            } else {
                emptyMap()
            }
            val heading = lines.firstOrNull { it.startsWith("# ") }?.removePrefix("# ")
            return FileDetails(
                title = front["title"]?.ifBlank { null } ?: heading.orEmpty(),
                author = front["author"].orEmpty(),
            )
        }

        // ----------------------------------------------------------- helpers

        /** Titles that programs put there when nobody did. */
        private fun isPlaceholder(title: String): Boolean =
            title.isEmpty() || title.lowercase().let {
                it == "untitled" || it == "unknown" || it.startsWith("microsoft word -") ||
                    it.endsWith(".doc") || it.endsWith(".docx") || it.endsWith(".indd")
            }

        private fun String.tidy() = replace(Regex("\\s+"), " ").trim()

        private fun parseXml(input: InputStream): Element {
            val builder = DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
            // A book has no business making the app read other files or addresses.
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            return builder.parse(input).documentElement
        }

        private fun Element.all(localName: String): List<Element> =
            getElementsByTagNameNS("*", localName).let { nodes ->
                List(nodes.length) { nodes.item(it) as Element }
            }

        private fun InputStream.readUpTo(count: Int): ByteArray {
            val buffer = ByteArray(count)
            var filled = 0
            while (filled < count) {
                val read = read(buffer, filled, count - filled)
                if (read < 0) break
                filled += read
            }
            return buffer.copyOf(filled)
        }
    }
}
