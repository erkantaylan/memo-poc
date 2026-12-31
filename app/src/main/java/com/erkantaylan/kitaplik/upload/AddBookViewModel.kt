package com.erkantaylan.kitaplik.upload

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.erkantaylan.kitaplik.catalog.ItemKind
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.catalog.Shelf
import com.erkantaylan.kitaplik.storage.LibraryStore
import com.erkantaylan.kitaplik.ui.messageOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AddState {
    data object Closed : AddState
    data object Reading : AddState
    data class Problem(val message: String) : AddState

    /** The library has this very file. Nothing is sent. */
    data class AlreadyThere(val item: LibraryItem) : AddState

    data class Details(
        val outgoing: OutgoingFile,
        val title: String,
        val author: String,
        val shelf: String = "",
    ) : AddState
}

/** The screen between choosing a file and sending it. */
class AddBookViewModel(
    private val outbox: Outbox,
    private val libraryItems: () -> List<LibraryItem>,
    private val fetchShelves: suspend () -> List<Shelf>,
    private val send: (NewBook) -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow<AddState>(AddState.Closed)
    val state: StateFlow<AddState> = _state.asStateFlow()

    private val _shelves = MutableStateFlow<List<Shelf>>(emptyList())
    val shelves: StateFlow<List<Shelf>> = _shelves.asStateFlow()

    private var reading: Job? = null

    fun open(resolver: ContentResolver, uri: Uri) {
        close()
        _state.value = AddState.Reading
        reading = viewModelScope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) { look(resolver, uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AddState.Problem(messageOf(t))
            }
        }
        loadShelves()
    }

    /** Nice to have when adding, never in the way of it. */
    fun loadShelves() {
        if (_shelves.value.isNotEmpty()) return
        viewModelScope.launch { runCatching { fetchShelves() }.onSuccess { _shelves.value = it } }
    }

    fun change(details: AddState.Details) = _state.update { if (it is AddState.Details) details else it }

    fun send() {
        val details = _state.value as? AddState.Details ?: return
        val title = details.title.trim()
        if (title.isEmpty()) return
        // Closed first: from here on the file belongs to the job that sends it.
        _state.value = AddState.Closed
        send(NewBook(details.outgoing.file, details.outgoing.filename, title, details.author.trim(), details.shelf))
    }

    fun close() {
        reading?.cancel()
        (_state.value as? AddState.Details)?.outgoing?.file?.delete()
        _state.value = AddState.Closed
    }

    private fun look(resolver: ContentResolver, uri: Uri): AddState {
        val outgoing = outbox.take(resolver, uri)
        if (FileDetails.kindOf(outgoing.file, outgoing.filename) == ItemKind.UNKNOWN) {
            outgoing.file.delete()
            return AddState.Problem("Only EPUB, PDF and Markdown files can be added.")
        }
        val md5 = LibraryStore.md5(outgoing.file)
        val same = libraryItems().firstOrNull { !it.onlyHere && it.md5.equals(md5, ignoreCase = true) }
        if (same != null) {
            outgoing.file.delete()
            return AddState.AlreadyThere(same)
        }
        val found = FileDetails.of(outgoing.file, outgoing.filename)
        return AddState.Details(outgoing, found.title, found.author)
    }
}
