package com.erkantaylan.kitaplik

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.erkantaylan.kitaplik.auth.Account
import com.erkantaylan.kitaplik.auth.OAuthClient
import com.erkantaylan.kitaplik.auth.SignInBrowser
import com.erkantaylan.kitaplik.catalog.HttpCatalogSource
import com.erkantaylan.kitaplik.catalog.ItemKind
import com.erkantaylan.kitaplik.catalog.LibraryItem
import com.erkantaylan.kitaplik.download.DownloadState
import com.erkantaylan.kitaplik.download.Downloader
import com.erkantaylan.kitaplik.reader.ReaderPreferences
import com.erkantaylan.kitaplik.reader.ReaderViewModel
import com.erkantaylan.kitaplik.ui.AddBookScreen
import com.erkantaylan.kitaplik.ui.AppShell
import com.erkantaylan.kitaplik.ui.Banner
import com.erkantaylan.kitaplik.ui.CatalogScreen
import com.erkantaylan.kitaplik.ui.CatalogViewModel
import com.erkantaylan.kitaplik.ui.HomeScreen
import com.erkantaylan.kitaplik.ui.ReaderScreen
import com.erkantaylan.kitaplik.ui.SettingsScreen
import com.erkantaylan.kitaplik.ui.SignInPanel
import com.erkantaylan.kitaplik.ui.Tab
import com.erkantaylan.kitaplik.ui.UploadStrip
import com.erkantaylan.kitaplik.ui.messageOf
import com.erkantaylan.kitaplik.ui.theme.KitaplikTheme
import com.erkantaylan.kitaplik.ui.theme.Palette
import com.erkantaylan.kitaplik.upload.AddBookViewModel
import com.erkantaylan.kitaplik.upload.AddState
import com.erkantaylan.kitaplik.upload.Upload
import com.erkantaylan.kitaplik.upload.UploadWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private val app get() = application as Kitaplik

    /** Why the last attempt to sign in came to nothing, until the next one. */
    private var signInProblem by mutableStateOf<String?>(null)

    private val adding: AddBookViewModel by viewModels {
        viewModelFactory {
            initializer {
                AddBookViewModel(
                    outbox = app.outbox,
                    libraryItems = { app.cache.load()?.items.orEmpty() },
                    fetchShelves = { app.api.shelves() },
                    send = { UploadWorker.start(app, it) },
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val readerPrefs = ReaderPreferences(this)
        // Before the first frame, so the app never flashes the other theme.
        Palette.scheme = readerPrefs.scheme

        // Not again after a rotation: the code in it works once.
        if (savedInstanceState == null) answer(intent)

        setContent {
            // Window insets are handled once, here: every screen below draws
            // inside the safe area, including the reader, which sits outside
            // the tab bar. The phone keeps its system navigation buttons on.
            KitaplikTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Palette.bg)
                        .safeDrawingPadding()
                ) {
                    var devServer by remember { mutableStateOf(app.useDevServer) }
                    // Keyed so switching backend rebuilds the graph rather than
                    // leaving a view model pointed at the old one.
                    key(devServer) {
                        Screens(readerPrefs, devServer) { app.useDevServer = it; devServer = it }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        answer(intent)
    }

    /** What the app was opened with: the browser coming back, or a shared book. */
    private fun answer(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
                ?.takeIf { it.path == OAuthClient.CALLBACK_PATH }
                ?.let(::finishSignIn)

            Intent.ACTION_SEND -> IntentCompat
                .getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.let(::add)
        }
    }

    /** Only what another app may hand over: a content address, never a path into this app. */
    private fun add(uri: Uri) {
        if (uri.scheme == "content" && uri.authority != "$packageName.fileprovider") {
            adding.open(contentResolver, uri)
        } else {
            Toast.makeText(this, "That file cannot be read.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startSignIn() {
        signInProblem = null
        lifecycleScope.launch {
            if (!SignInBrowser.open(this@MainActivity, app.session.begin())) {
                signInProblem = "This phone has no browser to sign in with."
            }
        }
    }

    private fun finishSignIn(uri: Uri) {
        lifecycleScope.launch {
            try {
                if (app.session.finish(uri::getQueryParameter)) signInProblem = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                signInProblem = messageOf(t)
                Toast.makeText(this@MainActivity, messageOf(t), Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    private fun Screens(
        readerPrefs: ReaderPreferences,
        devServer: Boolean,
        onDevServer: (Boolean) -> Unit,
    ) {
        val source = remember { if (devServer) HttpCatalogSource(DEV_LIBRARY_URL) else app.source }
        val vm: CatalogViewModel = viewModel(
            key = "catalog-$devServer",
            factory = viewModelFactory {
                initializer {
                    val downloader = Downloader(source, app.store)
                    if (devServer) CatalogViewModel(source, app.store, downloader)
                    else CatalogViewModel(
                        source, app.store, downloader, app.session.account, app.cache, app.carryOver,
                        isOpen = { it == app.openBookId },
                    )
                }
            },
        )
        val account by app.session.account.collectAsStateWithLifecycle()
        val signedIn = account is Account.SignedIn
        val state by vm.state.collectAsStateWithLifecycle()
        val addState by adding.state.collectAsStateWithLifecycle()
        val shelves by adding.shelves.collectAsStateWithLifecycle()
        val uploads by remember { UploadWorker.uploads(app) }
            .collectAsStateWithLifecycle(emptyList())

        var tab by remember {
            mutableStateOf(if (devServer || app.session.account.value is Account.SignedIn) Tab.HOME else Tab.CLOUD)
        }
        // Non-null while reading: the reader takes the whole screen, tab bar
        // included, the way a book should.
        // Item plus an optional offset, set when opening a bookmark.
        var reading by remember { mutableStateOf<Pair<LibraryItem, Int?>?>(null) }
        SideEffect { app.openBookId = reading?.first?.id }

        // A book that has just been added belongs in the list.
        val added = uploads.filterIsInstance<Upload.Added>().map { it.bookId }.toSet()
        LaunchedEffect(added) { if (added.any { vm.itemOf(it) == null }) vm.refresh() }
        LaunchedEffect(signedIn, addState is AddState.Details) {
            if (signedIn && addState is AddState.Details) adding.loadShelves()
        }

        val open: (LibraryItem) -> Unit = { reading = it to null }
        // Straight into the book where the app can, otherwise to its place in the list.
        val openOrFind: (LibraryItem) -> Unit = { item ->
            val here = vm.state.value.downloadStateOf(item) is DownloadState.Done
            tab = Tab.CLOUD
            reading = if (here && item.kind != ItemKind.PDF) item to null else null
            if (reading == null) vm.find(item)
        }
        val openById: (String, Int?) -> Unit = { id, offset ->
            val item = vm.itemOf(id)
            if (item == null) {
                Toast.makeText(this, "That book is not on this phone or in the list.", Toast.LENGTH_SHORT).show()
            } else {
                reading = item to offset
            }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) add(uri)
        }

        val current = reading
        // The back stack, such as it is: reading goes back to the tab you came
        // from, any tab goes back to Home, and only Home hands back to the
        // system and leaves the app. Screens with dismissable state of their
        // own — the catalog's search and filter — register their own handler
        // further down the tree, which takes precedence over this one.
        BackHandler(enabled = addState != AddState.Closed || current != null || tab != Tab.HOME) {
            when {
                addState != AddState.Closed -> adding.close()
                current != null -> reading = null
                else -> tab = Tab.HOME
            }
        }

        when {
            addState != AddState.Closed -> AddBookScreen(
                state = addState,
                shelves = shelves,
                signIn = if (signedIn) null else {
                    { SignInPanel(app.source.name, signInProblem, ::startSignIn) }
                },
                onChange = adding::change,
                onSend = {
                    adding.send()
                    reading = null
                    tab = Tab.CLOUD
                },
                onOpenExisting = { item ->
                    adding.close()
                    openOrFind(item)
                },
                onClose = adding::close,
            )

            current != null -> {
                val (item, offset) = current
                val readerVm: ReaderViewModel = viewModel(
                    key = "reader-${item.id}-${offset ?: -1}",
                    factory = viewModelFactory {
                        initializer {
                            ReaderViewModel(item, app.store, app.progress, app.bookmarks,
                                            readerPrefs, File(cacheDir, "text"), offset)
                        }
                    },
                )
                ReaderScreen(readerVm, onBack = { reading = null })
            }

            else -> AppShell(selected = tab, onSelect = { tab = it }) {
                when (tab) {
                    Tab.HOME -> {
                        // The stores are plain files, not flows, so a removal has
                        // to say it happened or the row stays on screen until you
                        // leave the tab. A new list can move them to other ids.
                        var revision by remember { mutableStateOf(0) }
                        val marks = remember(revision, state.catalog) { app.bookmarks.recent() }
                        HomeScreen(
                            // Re-read on every visit so returning from the reader
                            // shows the position just recorded.
                            inProgress = app.progress.inProgress(),
                            recent = app.progress.recent(),
                            bookmarks = marks,
                            onOpen = { openById(it, null) },
                            onOpenBookmark = { openById(it.itemId, it.charOffset) },
                            onRemoveBookmark = { app.bookmarks.remove(it); revision++ },
                            onBrowse = { tab = Tab.CLOUD },
                        )
                    }

                    Tab.CLOUD -> CatalogScreen(
                        vm,
                        title = "CLOUD",
                        onOpen = open,
                        onAdd = if (!devServer && signedIn) {
                            { picker.launch(BOOK_TYPES) }
                        } else null,
                        instead = if (!devServer && account == Account.SignedOut) {
                            { SignInPanel(app.source.name, signInProblem, ::startSignIn) }
                        } else null,
                    ) {
                        if (!devServer) {
                            if (account == Account.Ended) {
                                Banner(
                                    signInProblem ?: "Your sign-in has ended.",
                                    action = "Sign in", tag = "sign_in", onAction = ::startSignIn,
                                )
                            }
                            UploadStrip(
                                uploads,
                                onOpen = { id -> vm.itemOf(id)?.let(openOrFind) },
                                onAgain = {
                                    UploadWorker.clearFinished(app)
                                    UploadWorker.start(app, it)
                                },
                                onClearFinished = { UploadWorker.clearFinished(app) },
                            )
                        }
                    }

                    Tab.DOWNLOADED -> CatalogScreen(
                        vm, title = "ON DEVICE", onlyDownloaded = true, onOpen = open)

                    Tab.SETTINGS -> SettingsScreen(
                        viewModel = vm,
                        sourceLabel = if (devServer) DEV_LIBRARY_URL else source.name,
                        account = account,
                        onSignIn = ::startSignIn,
                        onSignOut = { lifecycleScope.launch { app.session.signOut() } },
                        devServer = if (BuildConfig.DEBUG) devServer else null,
                        onDevServer = onDevServer,
                    )
                }
            }
        }
    }

    private companion object {
        /** Many file managers call Markdown plain text, or do not know what it is. */
        val BOOK_TYPES = arrayOf(
            "application/epub+zip", "application/pdf", "text/markdown", "text/x-markdown", "text/plain",
            "application/octet-stream",
        )
    }
}
