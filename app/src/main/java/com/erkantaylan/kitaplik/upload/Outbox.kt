package com.erkantaylan.kitaplik.upload

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.UUID

/** A copy of a file someone picked or shared, waiting to be sent. */
data class OutgoingFile(val file: File, val filename: String)

/**
 * Files on their way to the site. Copied first, because the permission to read
 * what another app shared ends with the screen, and sending goes on after it.
 */
class Outbox(private val root: File) {

    fun take(resolver: ContentResolver, uri: Uri): OutgoingFile {
        root.mkdirs()
        val copy = File(root, UUID.randomUUID().toString())
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("The file could not be opened.")
            input.use { from -> copy.outputStream().use { from.copyTo(it) } }
        } catch (e: SecurityException) {
            copy.delete()
            throw IOException("The app is not allowed to read that file.", e)
        } catch (e: IOException) {
            copy.delete()
            throw e
        }
        return OutgoingFile(copy, nameOf(resolver, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "book")
    }

    /** What was left behind by a send that was given up on long ago. */
    fun clean(now: Long = System.currentTimeMillis()) {
        root.listFiles().orEmpty()
            .filter { now - it.lastModified() > KEEP_MILLIS }
            .forEach { it.delete() }
    }

    private fun nameOf(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.ifBlank { null } else null
        }
    }.getOrNull()

    private companion object {
        const val KEEP_MILLIS = 30L * 24 * 60 * 60 * 1000
    }
}
