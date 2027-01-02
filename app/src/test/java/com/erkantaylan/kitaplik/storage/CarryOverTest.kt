package com.erkantaylan.kitaplik.storage

import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CarryOverTest {
    @get:Rule val folder = TemporaryFolder()
    private val store by lazy { LibraryStore(folder.root) }
    private val moved = mutableListOf<Pair<String, String>>()
    private val titles = mutableMapOf<String, String>()
    private val carryOver by lazy { CarryOver(store, { from, to -> moved += from to to }, titles::get) }

    private fun put(name: String, contents: String) = File(folder.root, name).writeText(contents)

    @Test fun `a book downloaded by the first version is recognised by its contents`() {
        put("fiction-dune-epub.epub", "dune")
        put("fiction-dune-pdf.pdf", "dune as pdf")
        put("notes.md", "nobody has this")
        val dune = item("12", "dune".toByteArray())
        val other = item("13", "something else".toByteArray())

        carryOver.adopt(listOf(dune, other)) { false }

        assertTrue(store.isDownloaded(dune))
        assertFalse(store.isDownloaded(other))
        assertFalse(File(folder.root, "fiction-dune-epub.epub").exists())
        assertEquals(listOf("fiction-dune-epub" to "12"), moved)
        assertEquals("nobody has this", File(folder.root, "notes.md").readText())
    }

    @Test fun `the same contents in another format is another book`() {
        put("a.md", "same")
        carryOver.adopt(listOf(item("1", "same".toByteArray(), format = "epub"))) { false }
        assertTrue(File(folder.root, "a.md").exists())
    }

    @Test fun `a book being read waits until it is closed`() {
        put("old.epub", "dune")
        val dune = item("12", "dune".toByteArray())
        carryOver.adopt(listOf(dune)) { it == "old" }
        assertTrue(File(folder.root, "old.epub").exists())
        assertTrue(moved.isEmpty())
        carryOver.adopt(listOf(dune)) { false }
        assertTrue(store.isDownloaded(dune))
    }

    @Test fun `a second copy goes, its marks do not`() {
        put("old.epub", "dune")
        put("12.epub", "dune")
        carryOver.adopt(listOf(item("12", "dune".toByteArray()))) { false }
        assertEquals(listOf("12.epub"), store.files().map { it.name })
        assertEquals(listOf("old" to "12"), moved)
    }

    @Test fun `what no list has can still be read, under the best name there is`() {
        put("99.epub", "taken off the site")
        put("my-old_book.md", "x")
        put("opened.pdf", "y")
        put("12.epub", "dune")
        put("5.epub.part", "half")
        titles["opened"] = "A book I opened"
        val dune = item("12", "dune".toByteArray())

        val left = carryOver.leftovers(listOf(dune), previous = listOf(item("99", title = "Known before")))

        assertEquals(listOf("A book I opened", "Known before", "My old book"), left.map { it.title })
        assertTrue(left.all { it.onlyHere && it.category == ONLY_HERE_SHELF && store.isDownloaded(it) })
    }

    @Test fun `what no list has keeps its author, also when an earlier list lost it`() {
        put("opened.epub", "x")
        put("listed.epub", "y")
        put("unknown.epub", "z")
        val authors = mapOf("opened" to "Frank Herbert", "listed" to "Someone else")
        val carryOver = CarryOver(store, { _, _ -> }, { null }, authors::get)
        fun authorsOf(left: List<LibraryItem>) = left.associate { it.id to it.author }
        val expected = mapOf("opened" to "Frank Herbert", "listed" to "Yaşar Kemal", "unknown" to "")

        val previous = listOf(item("opened"), item("listed", author = "Yaşar Kemal"))
        assertEquals(expected, authorsOf(carryOver.leftovers(emptyList(), previous)))
        assertEquals("Frank Herbert", authorsOf(carryOver.leftovers(emptyList()))["opened"])
    }
}
