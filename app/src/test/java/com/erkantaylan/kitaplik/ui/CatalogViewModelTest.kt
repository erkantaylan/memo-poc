package com.erkantaylan.kitaplik.ui

import com.erkantaylan.kitaplik.auth.Account
import com.erkantaylan.kitaplik.auth.SessionEndedException
import com.erkantaylan.kitaplik.catalog.Catalog
import com.erkantaylan.kitaplik.catalog.CatalogCache
import com.erkantaylan.kitaplik.catalog.CatalogSource
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.catalog.SUPPORTED_SCHEMA_VERSION
import com.erkantaylan.kitaplik.download.DownloadState
import com.erkantaylan.kitaplik.download.Downloader
import com.erkantaylan.kitaplik.item
import com.erkantaylan.kitaplik.storage.CarryOver
import com.erkantaylan.kitaplik.storage.LibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogViewModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun start() = Dispatchers.setMain(dispatcher)
    @After fun stop() = Dispatchers.resetMain()

    private class FakeSource(var answer: () -> List<LibraryItem>) : CatalogSource {
        var asked = 0
        override val name = "fake"
        override suspend fun fetchCatalog(): Catalog {
            asked++
            return answer().let { Catalog(SUPPORTED_SCHEMA_VERSION, "2026-12-31T10:00:00Z", it.size, it) }
        }
        override suspend fun fileRequest(item: LibraryItem): Request = throw IOException("not here")
    }

    private val library by lazy { File(folder.root, "library") }
    private val store by lazy { LibraryStore(library) }
    private val cache by lazy { CatalogCache(File(folder.root, "catalog.json")) }
    private val account = MutableStateFlow<Account>(Account.SignedIn(""))
    private val moved = mutableListOf<Pair<String, String>>()

    private fun model(source: CatalogSource) = CatalogViewModel(
        source, store, Downloader(source, store), account, cache,
        CarryOver(store, { a, b -> moved += a to b }, { null }), disk = dispatcher,
    )

    private fun put(name: String, contents: String) {
        library.mkdirs()
        File(library, name).writeText(contents)
    }

    private fun CatalogViewModel.ids() = state.value.catalog?.items.orEmpty().map { it.id }

    private val dune = item("1", "dune".toByteArray(), title = "Dune", author = "Frank Herbert")
    private val memed = item("2", "memed".toByteArray(), title = "İnce Memed", author = "Yaşar Kemal")

    @Test fun `updating from the first version keeps what was downloaded`() {
        put("fiction-dune-epub.epub", "dune")
        put("gone.md", "not in the library")
        val vm = model(FakeSource { listOf(dune, memed) })

        assertEquals(listOf("1", "2", "gone"), vm.ids())
        assertEquals(DownloadState.Done, vm.state.value.downloadStateOf(dune))
        assertEquals(DownloadState.Absent, vm.state.value.downloadStateOf(memed))
        assertEquals(listOf("fiction-dune-epub" to "1"), moved)
        assertTrue(vm.itemOf("gone")!!.onlyHere)
    }

    @Test fun `the last list is there without a connection`() {
        model(FakeSource { listOf(dune, memed) })
        val source = FakeSource { throw UnknownHostException("etaylan.com") }
        val vm = model(source)
        assertEquals(1, source.asked)
        assertEquals(listOf("1", "2"), vm.ids())
        assertEquals("No connection to the library.", vm.state.value.error)
        assertFalse(vm.state.value.loading)

        source.answer = { listOf(dune) }
        vm.refresh()
        assertEquals(listOf("1"), vm.ids())
        assertNull(vm.state.value.error)
    }

    @Test fun `without ever signing in, books on the phone are there and nothing is asked`() {
        put("fiction-dune-epub.epub", "dune")
        account.value = Account.SignedOut
        val source = FakeSource { listOf(dune) }
        val vm = model(source)
        assertEquals(listOf("fiction-dune-epub"), vm.ids())
        assertEquals("Fiction dune epub", vm.itemOf("fiction-dune-epub")!!.title)
        assertEquals(0, source.asked)

        account.value = Account.SignedIn("")
        assertEquals(listOf("1"), vm.ids())
        account.value = Account.SignedIn("bender")
        assertEquals("learning the name is no reason to fetch again", 1, source.asked)
    }

    @Test fun `signing out leaves what was downloaded, also after a restart`() {
        put("1.epub", "dune")
        val vm = model(FakeSource { listOf(dune, memed) })
        account.value = Account.SignedOut
        assertEquals(listOf("1"), vm.ids())
        assertEquals("Dune", vm.itemOf("1")!!.title)
        assertEquals(listOf("1"), model(FakeSource { emptyList() }).ids())
    }

    @Test fun `finding out that the session ended is not also an error over the list`() {
        cache.save(Catalog(SUPPORTED_SCHEMA_VERSION, "2026-12-31T10:00:00Z", 1, listOf(dune)))
        val vm = model(FakeSource { throw SessionEndedException() })

        assertEquals(listOf("1"), vm.ids())
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.refreshing)
    }

    @Test fun `a connection that drops is told in plain words`() {
        val dropped = IOException("unexpected end of stream on http://localhost/...", java.io.EOFException())

        assertEquals("The connection to the library was lost.", messageOf(dropped))
    }

    @Test fun `a session that ended keeps the list on screen`() {
        val vm = model(FakeSource { listOf(dune) })
        account.value = Account.Ended
        assertEquals(listOf("1"), vm.ids())
        assertFalse(vm.state.value.loading)
    }

    @Test fun `each tab offers the formats it lists`() {
        put("1.epub", "dune")
        put("mine.md", "only here")
        val pdf = item("3", "pdf".toByteArray(), format = "pdf")
        val vm = model(FakeSource { listOf(dune, pdf) })
        assertEquals(listOf("epub", "pdf"), vm.state.value.formats(onDevice = false))
        assertEquals(listOf("epub", "md"), vm.state.value.formats(onDevice = true))

        // Chosen on one tab, it can still be turned off on the other.
        vm.onFormatFilterToggle("md")
        assertEquals(listOf("epub", "md", "pdf"), vm.state.value.formats(onDevice = false))
    }

    @Test fun `an empty library offers no formats, whatever is on the phone`() {
        put("mine.md", "only here")
        val vm = model(FakeSource { emptyList() })
        assertEquals(emptyList<String>(), vm.state.value.formats(onDevice = false))
    }

    @Test fun `search ignores accents and the order of words`() {
        val vm = model(FakeSource { listOf(dune, memed) })
        fun found(query: String): List<String> {
            vm.onQueryChange(query)
            return vm.state.value.sections.flatMap { s -> s.items.map { it.id } }
        }
        assertEquals(listOf("1"), found("herbert dune"))
        assertEquals(listOf("2"), found("yasar"))
        assertEquals(listOf("2"), found("INCE"))
        assertEquals(emptyList<String>(), found("dune yasar"))
        assertEquals(2, found(" ").size)
    }
}
