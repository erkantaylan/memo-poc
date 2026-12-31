package com.erkantaylan.kitaplik.catalog

import com.erkantaylan.kitaplik.auth.Session
import okhttp3.Request
import java.io.IOException
import java.time.Instant

/** The shared library on the site, read through its API as the person signed in. */
class SiteCatalogSource(
    private val api: LibraryApi,
    private val session: Session,
    host: String,
) : CatalogSource {

    override val name = host

    override suspend fun fetchCatalog(): Catalog {
        val items = api.books().map(SiteBook::toItem)
        // Only for showing who is signed in, so not worth failing the list for.
        try {
            session.named(api.name())
        } catch (_: IOException) {
        }
        return Catalog(
            schemaVersion = SUPPORTED_SCHEMA_VERSION,
            generatedAt = Instant.now().toString(),
            count = items.size,
            items = items,
        )
    }

    override suspend fun fileRequest(item: LibraryItem): Request = api.fileRequest(item)

    override suspend fun renew(refused: Request): Boolean {
        api.renew(refused)
        return true
    }
}
