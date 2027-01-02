package com.erkantaylan.kitaplik.storage

import com.erkantaylan.kitaplik.catalog.ItemKind
import com.erkantaylan.kitaplik.catalog.LibraryItem
import java.io.File

/** The shelf that files the site does not have are shown on. */
const val ONLY_HERE_SHELF = "only on this phone"

/**
 * Keeps what is already on the phone when the list it came from changes.
 *
 * Files are stored under the id their list gave them. Ids from the first
 * version of the app, and of a book the site no longer has, mean nothing to the
 * current list, so a file is recognised by its contents instead: the same MD5 is
 * the same book. Its position and bookmarks are kept under the id too and move
 * with it. A file that matches nothing stays where it is and can still be read.
 */
class CarryOver(
    private val store: LibraryStore,
    /** Moves positions and bookmarks from one id to another. */
    private val moveMarks: (from: String, to: String) -> Unit,
    /** What the marks call a book, for a file no list knows. */
    private val titleOf: (id: String) -> String?,
    /** Who the marks say wrote it, for a file whose list did not say. */
    private val authorOf: (id: String) -> String? = { null },
) {
    private data class Seen(val length: Long, val modified: Long, val md5: String)

    private val hashes = HashMap<String, Seen>()

    /**
     * Gives every file that the list has under another id that id. [isOpen] is
     * asked right before each one: a book being read keeps its id until next time.
     */
    @Synchronized
    fun adopt(items: List<LibraryItem>, isOpen: (id: String) -> Boolean) {
        val known = items.mapTo(HashSet()) { it.id }
        val byContents = items.filter { it.md5 != null }
            .associateBy { it.format to it.md5!!.lowercase() }

        for (file in store.files()) {
            val id = file.nameWithoutExtension
            if (id in known) continue
            val item = byContents[file.extension to md5(file)] ?: continue
            if (isOpen(id)) continue

            // Marks first: if the app dies in between, the file is still under
            // its old id and the next run finishes the job.
            moveMarks(id, item.id)
            if (store.isDownloaded(item)) file.delete() else file.renameTo(store.fileFor(item))
        }
    }

    /**
     * The files on the phone that [items] does not have, as items of their own.
     * [previous] is the last list, which may still know what they are called.
     */
    fun leftovers(items: List<LibraryItem>, previous: List<LibraryItem> = emptyList()): List<LibraryItem> {
        val known = items.mapTo(HashSet()) { it.id }
        val before = previous.associateBy { it.id }
        return store.files()
            .filter { it.nameWithoutExtension !in known && ItemKind.of(it.extension) != ItemKind.UNKNOWN }
            .map { file ->
                val id = file.nameWithoutExtension
                val item = before[id]?.copy(category = ONLY_HERE_SHELF, bytes = file.length(), onlyHere = true)
                    ?: LibraryItem(
                        id = id,
                        title = titleOf(id) ?: id.replace('-', ' ').replace('_', ' ').trim()
                            .replaceFirstChar(Char::uppercase),
                        filename = file.name,
                        category = ONLY_HERE_SHELF,
                        format = file.extension,
                        path = "",
                        bytes = file.length(),
                        modified = file.lastModified() / 1000,
                        onlyHere = true,
                    )
                // The last list may be one this made before, without an author.
                if (item.author.isBlank()) item.copy(author = authorOf(id).orEmpty()) else item
            }
            .sortedBy { it.title }
    }

    /** Hashing tens of megabytes on every refresh would be a waste of battery. */
    private fun md5(file: File): String {
        val seen = hashes[file.name]
        if (seen != null && seen.length == file.length() && seen.modified == file.lastModified()) {
            return seen.md5
        }
        return LibraryStore.md5(file).also {
            hashes[file.name] = Seen(file.length(), file.lastModified(), it)
        }
    }
}
