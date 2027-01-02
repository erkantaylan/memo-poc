package com.erkantaylan.kitaplik.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.erkantaylan.kitaplik.auth.Account
import com.erkantaylan.kitaplik.auth.SessionEndedException
import com.erkantaylan.kitaplik.catalog.Catalog
import com.erkantaylan.kitaplik.catalog.CatalogCache
import com.erkantaylan.kitaplik.catalog.CatalogSource
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.catalog.SUPPORTED_SCHEMA_VERSION
import com.erkantaylan.kitaplik.catalog.folded
import com.erkantaylan.kitaplik.download.DownloadState
import com.erkantaylan.kitaplik.download.Downloader
import com.erkantaylan.kitaplik.storage.CarryOver
import com.erkantaylan.kitaplik.storage.LibraryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One category and the items under it, ready to render. */
data class CatalogSection(val category: String, val items: List<LibraryItem>)

data class CatalogUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** The last list there was. Kept when a refresh fails: an old list beats none. */
    val catalog: Catalog? = null,
    val error: String? = null,
    val query: String = "",
    val formatFilter: String? = null,
    val downloads: Map<String, DownloadState> = emptyMap(),
) {
    /** Items matching the current query and format filter, grouped by category. */
    val sections: List<CatalogSection> by lazy {
        // Every word has to be there somewhere, so "herbert dune" finds Dune.
        val words = query.folded().split(' ').filter { it.isNotEmpty() }

        catalog?.items.orEmpty().asSequence()
            .filter { formatFilter == null || it.format == formatFilter }
            .filter { item ->
                words.isEmpty() || item.searchText().let { text -> words.all { it in text } }
            }
            .groupBy { it.category }
            .toSortedMap()
            .map { (category, items) -> CatalogSection(category, items.sortedBy { it.title.folded() }) }
    }

    /**
     * Whether a tab lists the item at all. "On device" has what is downloaded;
     * the library has everything but what only this phone has.
     */
    fun lists(item: LibraryItem, onDevice: Boolean): Boolean =
        if (onDevice) downloadStateOf(item) is DownloadState.Done else !item.onlyHere

    /** The formats a tab can be narrowed to. The active one stays, so that it can be turned off. */
    fun formats(onDevice: Boolean): List<String> =
        (catalog?.items.orEmpty().filter { lists(it, onDevice) }.map { it.format } + listOfNotNull(formatFilter))
            .distinct()
            .sortedBy { FORMAT_RANK[it] ?: Int.MAX_VALUE }

    fun downloadStateOf(item: LibraryItem): DownloadState =
        downloads[item.id] ?: DownloadState.Absent
}

private fun LibraryItem.searchText() =
    "$title $author $series ${category.replace('-', ' ')}".folded()

private val FORMAT_RANK = mapOf("epub" to 0, "md" to 1, "pdf" to 2)

class CatalogViewModel(
    private val source: CatalogSource,
    private val store: LibraryStore,
    private val downloader: Downloader,
    /** The rest is for the shared library; the dev server has no account and nothing to keep. */
    private val account: StateFlow<Account>? = null,
    private val cache: CatalogCache? = null,
    private val carryOver: CarryOver? = null,
    private val isOpen: (id: String) -> Boolean = { false },
    private val disk: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(CatalogUiState())
    val state: StateFlow<CatalogUiState> = _state.asStateFlow()

    /** In-flight downloads, so a second tap can cancel. */
    private val jobs = mutableMapOf<String, Job>()
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            // What is on the phone first: it is there at once and needs no network.
            val kept = withContext(disk) { keptItems() }
            if (kept != null) show(kept)

            if (account == null) refresh()
            else account.distinctUntilChangedBy { it::class }.collect { who ->
                when (who) {
                    is Account.SignedIn -> refresh()
                    Account.SignedOut -> forgetOthers()
                    Account.Ended -> _state.update { it.copy(loading = false) }
                }
            }
        }
    }

    fun onQueryChange(query: String) = _state.update { it.copy(query = query) }

    /** Back with a search or a filter showing clears them before leaving the tab. */
    fun clearFilters() = _state.update { it.copy(query = "", formatFilter = null) }

    /** Tapping the active format clears the filter. */
    fun onFormatFilterToggle(format: String) = _state.update {
        it.copy(formatFilter = if (it.formatFilter == format) null else format)
    }

    /** Narrows the list down to one book. */
    fun find(item: LibraryItem) = _state.update { it.copy(query = item.title, formatFilter = null) }

    fun fileFor(item: LibraryItem): File = store.fileFor(item)

    fun itemOf(id: String): LibraryItem? = state.value.catalog?.items?.firstOrNull { it.id == id }

    fun download(item: LibraryItem) {
        if (item.onlyHere || jobs.containsKey(item.id)) return
        setDownloadState(item.id, DownloadState.InProgress(0, item.bytes))

        jobs[item.id] = viewModelScope.launch {
            try {
                downloader.download(item) { read, total ->
                    setDownloadState(item.id, DownloadState.InProgress(read, total))
                }
                setDownloadState(item.id, DownloadState.Done)
            } catch (_: CancellationException) {
                setDownloadState(item.id, DownloadState.Absent)
            } catch (t: Throwable) {
                setDownloadState(item.id, DownloadState.Failed(messageOf(t)))
            } finally {
                jobs.remove(item.id)
            }
        }
    }

    /** Leaves the .part file in place so the next attempt resumes. */
    fun cancel(item: LibraryItem) {
        jobs.remove(item.id)?.cancel()
        setDownloadState(item.id, DownloadState.Absent)
    }

    fun delete(item: LibraryItem) {
        jobs.remove(item.id)?.cancel()
        store.delete(item)
        setDownloadState(item.id, DownloadState.Absent)
        if (item.onlyHere) {
            _state.update { s ->
                s.copy(catalog = s.catalog?.let { c -> catalogOf(c.items - item, c.generatedAt) })
            }
        }
    }

    fun refresh() {
        if (loading?.isActive == true) return
        if (account != null && account.value !is Account.SignedIn) {
            _state.update { it.copy(loading = false, refreshing = false) }
            return
        }
        _state.update { it.copy(loading = it.catalog == null, refreshing = it.catalog != null, error = null) }
        loading = viewModelScope.launch {
            try {
                val fetched = source.fetchCatalog()
                show(withContext(disk) { settle(fetched) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionEndedException) {
                // The screen says so from the account, with a way to sign in.
                _state.update { it.copy(loading = false, refreshing = false) }
            } catch (t: Throwable) {
                _state.update { it.copy(loading = false, refreshing = false, error = messageOf(t)) }
            }
        }
    }

    private fun setDownloadState(id: String, downloadState: DownloadState) {
        _state.update { it.copy(downloads = it.downloads + (id to downloadState)) }
    }

    /** The last list with whatever else is on the phone, or null when there is neither. */
    private fun keptItems(): Catalog? {
        val last = cache?.load()
        val items = last?.items.orEmpty().filter { !it.onlyHere }
        val all = items + (carryOver?.leftovers(items, last?.items.orEmpty()) ?: return last)
        return if (all.isEmpty()) null else catalogOf(all, last?.generatedAt.orEmpty())
    }

    /** Matches a fresh list with the files on the phone, and keeps the result. */
    private fun settle(fetched: Catalog): Catalog {
        if (carryOver == null) return fetched
        carryOver.adopt(fetched.items, isOpen)
        val previous = cache?.load()?.items.orEmpty()
        val all = catalogOf(fetched.items + carryOver.leftovers(fetched.items, previous), fetched.generatedAt)
        cache?.save(all)
        return all
    }

    /** After signing out only what was downloaded stays: it is on the phone and can be read. */
    private suspend fun forgetOthers() {
        loading?.cancel()
        jobs.values.toList().forEach { it.cancel() }
        val kept = withContext(disk) {
            keptItems()?.let { c -> catalogOf(c.items.filter(store::isDownloaded), c.generatedAt) }
                ?.also { cache?.save(it) }
        }
        if (kept != null) show(kept)
        else _state.update { it.copy(loading = false, refreshing = false, catalog = null, error = null) }
    }

    private suspend fun show(catalog: Catalog) {
        // Anything already on disk shows as downloaded straight away.
        val done = withContext(disk) { catalog.items.filter(store::isDownloaded) }
            .associate { it.id to (DownloadState.Done as DownloadState) }
        _state.update {
            it.copy(
                loading = false,
                refreshing = false,
                catalog = catalog,
                error = null,
                downloads = done + it.downloads.filterValues { s -> s is DownloadState.InProgress },
            )
        }
    }

    private fun catalogOf(items: List<LibraryItem>, generatedAt: String) =
        Catalog(SUPPORTED_SCHEMA_VERSION, generatedAt, items.size, items)
}

/** What went wrong, in a sentence. OkHttp's own messages are for developers. */
internal fun messageOf(t: Throwable): String = when (t) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
        "No connection to the library."
    is java.net.SocketTimeoutException -> "The library took too long to answer."
    is java.net.SocketException, is javax.net.ssl.SSLException, is java.io.EOFException, is java.net.ProtocolException ->
        "The connection to the library was lost."
    // How OkHttp reports a connection closed before the answer came.
    else -> if (t.cause is java.io.EOFException) "The connection to the library was lost." else t.message ?: t::class.simpleName ?: "Unknown error"
}
