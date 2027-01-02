package com.erkantaylan.kitaplik

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import com.erkantaylan.kitaplik.auth.EncryptedSessionStore
import com.erkantaylan.kitaplik.auth.OAuthClient
import com.erkantaylan.kitaplik.auth.Session
import com.erkantaylan.kitaplik.catalog.CatalogCache
import com.erkantaylan.kitaplik.catalog.LibraryApi
import com.erkantaylan.kitaplik.catalog.SiteCatalogSource
import com.erkantaylan.kitaplik.reader.BookmarkStore
import com.erkantaylan.kitaplik.reader.ReadingProgressStore
import com.erkantaylan.kitaplik.storage.CarryOver
import com.erkantaylan.kitaplik.storage.LibraryStore
import com.erkantaylan.kitaplik.upload.Outbox
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What there is one of in the process. The session above all: it is shared by
 * the screens and by the job that sends books in the background, and each of
 * them refreshing on its own would end it (see [Session]).
 */
class Kitaplik : Application() {

    private val site = BuildConfig.SITE.toHttpUrl()
    private val client = OkHttpClient()

    val session by lazy { Session(EncryptedSessionStore(this), OAuthClient(site, client)) }
    val api by lazy { LibraryApi(site, session, client) }

    /** The site checks and stores a whole book before it answers, which can take a while. */
    val uploadApi by lazy {
        val patient = client.newBuilder()
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(1, TimeUnit.MINUTES)
            .build()
        LibraryApi(site, session, patient)
    }

    val source by lazy { SiteCatalogSource(api, session, site.host) }
    val store by lazy { LibraryStore(File(filesDir, "library")) }
    val cache by lazy { CatalogCache(File(filesDir, "catalog.json")) }
    val outbox by lazy { Outbox(File(filesDir, "outbox")) }
    val progress by lazy { ReadingProgressStore(this) }
    val bookmarks by lazy { BookmarkStore(this) }

    val carryOver by lazy {
        CarryOver(
            store,
            moveMarks = { from, to ->
                progress.move(from, to)
                bookmarks.move(from, to)
            },
            titleOf = { id ->
                progress.of(id)?.title ?: bookmarks.forBook(id).firstOrNull()?.bookTitle
            },
            authorOf = { id ->
                progress.of(id)?.author?.ifBlank { null }
                    ?: bookmarks.forBook(id).firstOrNull { it.author.isNotBlank() }?.author
            },
        )
    }

    /** The book on screen, whose id must not change under it. */
    @Volatile
    var openBookId: String? = null

    /** Debug builds only: the static dev server instead of the site. */
    var useDevServer: Boolean
        get() = BuildConfig.DEBUG && settings().getBoolean(DEV_SERVER, false)
        set(value) = settings().edit { putBoolean(DEV_SERVER, value) }

    override fun onCreate() {
        super.onCreate()
        EncryptedSessionStore.eraseOldCredentials(this)
        outbox.clean()
    }

    private fun settings() = getSharedPreferences("settings", Context.MODE_PRIVATE)

    private companion object {
        const val DEV_SERVER = "dev_server"
    }
}
