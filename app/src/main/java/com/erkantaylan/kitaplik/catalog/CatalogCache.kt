package com.erkantaylan.kitaplik.catalog

import java.io.File

/**
 * The last list the site gave, so the library can be looked through and
 * downloaded books opened without a connection, or signed out.
 */
class CatalogCache(private val file: File) {

    fun load(): Catalog? =
        runCatching { parseCatalog(file.readText()) }.getOrNull()

    fun save(catalog: Catalog) {
        // Written beside it and moved into place: half a list is worse than an old one.
        val next = File(file.path + ".new")
        runCatching {
            next.writeText(catalogJson.encodeToString(catalog))
            next.renameTo(file)
        }.onFailure { next.delete() }
    }
}
