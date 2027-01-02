package com.erkantaylan.kitaplik

import com.erkantaylan.kitaplik.auth.OAuthClient
import com.erkantaylan.kitaplik.auth.SavedSession
import com.erkantaylan.kitaplik.auth.Session
import com.erkantaylan.kitaplik.auth.SessionStore
import com.erkantaylan.kitaplik.auth.Tokens
import com.erkantaylan.kitaplik.catalog.LibraryItem
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import java.security.MessageDigest

class MemorySessionStore(var saved: SavedSession = SavedSession()) : SessionStore {
    override fun load() = saved
    override fun save(session: SavedSession) {
        saved = session
    }
}

const val NOW = 1_800_000_000_000L

fun signedIn(expiresInMillis: Long = 3_600_000) =
    MemorySessionStore(SavedSession(Tokens("old-access", "old-refresh", NOW + expiresInMillis)))

fun MockWebServer.session(store: SessionStore, client: OkHttpClient = OkHttpClient()) =
    Session(store, OAuthClient(url("/"), client) { NOW }) { NOW }

fun json(body: String, code: Int = 200) =
    MockResponse.Builder().code(code).setHeader("Content-Type", "application/json").body(body).build()

fun newTokens(access: String = "new-access", refresh: String = "new-refresh") =
    json("""{"access_token":"$access","token_type":"Bearer","expires_in":3600,"refresh_token":"$refresh"}""")

fun md5(bytes: ByteArray): String =
    MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

fun item(
    id: String,
    contents: ByteArray = id.toByteArray(),
    format: String = "epub",
    title: String = "Title $id",
    author: String = "",
    category: String = "fiction",
) = LibraryItem(
    id = id, title = title, filename = "$id.$format", category = category, author = author, format = format,
    path = "/api/books/$id/file", bytes = contents.size.toLong(), modified = 0, md5 = md5(contents),
)
