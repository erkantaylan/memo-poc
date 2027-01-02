package com.erkantaylan.kitaplik.upload

import com.erkantaylan.kitaplik.catalog.ItemKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(contents: ByteArray): File = folder.newFile().apply { writeBytes(contents) }
    private fun of(contents: ByteArray, name: String) = FileDetails.of(file(contents), name)

    @Test fun `an epub's own title and authors`() {
        val epub = epubOf(
            """<?xml version="1.0"?><!DOCTYPE package SYSTEM "http://elsewhere.example/x.dtd">
            <package xmlns="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title>Dune
               Messiah</dc:title><dc:creator>Frank Herbert</dc:creator><dc:creator>Someone Else</dc:creator>
            </metadata></package>"""
        )
        assertEquals(FileDetails("Dune Messiah", "Frank Herbert, Someone Else"), of(epub, "whatever.epub"))
    }

    @Test fun `a broken epub falls back to its name`() {
        assertEquals(FileDetails("The Trial", ""), of("not a zip".toByteArray(), "The_Trial.epub"))
    }

    @Test fun `a pdf's xmp packet, also across the edge of a chunk`() {
        val xmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title><rdf:Alt><rdf:li xml:lang="x-default">Kürk Mantolu Madonna</rdf:li></rdf:Alt></dc:title>
            <dc:creator><rdf:Seq><rdf:li>Sabahattin Ali</rdf:li></rdf:Seq></dc:creator>
            </rdf:Description></rdf:RDF></x:xmpmeta>"""
        for (before in listOf(10, 256 * 1024 - 5, 256 * 1024 - 60)) {
            val pdf = "%PDF-1.7".toByteArray() + ByteArray(before) + xmp.toByteArray() + ByteArray(300_000)
            assertEquals(FileDetails("Kürk Mantolu Madonna", "Sabahattin Ali"), of(pdf, "scan.pdf"))
        }
    }

    @Test fun `titles nobody wrote are passed over`() {
        val xmp = """<x:xmpmeta xmlns:x="a"><t xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>
            <li>Microsoft Word - final2.doc</li></dc:title></t></x:xmpmeta>"""
        assertEquals("My report", of("%PDF-1.4 $xmp".toByteArray(), "My report.pdf").title)
        assertEquals("plain", of("%PDF-1.4".toByteArray(), "plain.pdf").title)
    }

    @Test fun `markdown front matter wins over the heading`() {
        assertEquals(FileDetails("Real title", "Me"),
            of("---\ntitle: \"Real title\"\nauthor: Me\n---\n# Heading\n".toByteArray(), "x.md"))
        assertEquals(FileDetails("Heading", ""), of("intro\n\n# Heading\n".toByteArray(), "x.md"))
        assertEquals(FileDetails("my notes", ""), of("just text".toByteArray(), "my_notes.md"))
        assertEquals(FileDetails("empty", ""), of(ByteArray(0), "empty.md"))
    }

    @Test fun `a file without a proper name is recognised by its contents`() {
        assertEquals(ItemKind.PDF, FileDetails.kindOf(file("%PDF-1.4".toByteArray()), "1000004711"))
        assertEquals(ItemKind.EPUB, FileDetails.kindOf(file(epubOf("<package/>")), "document"))
        assertEquals(ItemKind.UNKNOWN, FileDetails.kindOf(file(byteArrayOf(1, 2, 3)), "photo.jpg"))
    }
}

fun epubOf(opf: String): ByteArray = java.io.ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip ->
        zip.setMethod(ZipOutputStream.STORED)
        fun put(name: String, text: String) {
            val bytes = text.toByteArray()
            zip.putNextEntry(ZipEntry(name).apply {
                size = bytes.size.toLong()
                crc = java.util.zip.CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
        }
        put("mimetype", "application/epub+zip")
        put("META-INF/container.xml", """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
            <rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""")
        put("OEBPS/content.opf", opf)
    }
}.toByteArray()
