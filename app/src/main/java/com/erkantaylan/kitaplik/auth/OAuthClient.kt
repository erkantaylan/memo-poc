package com.erkantaylan.kitaplik.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** The site no longer accepts this sign-in; only signing in again helps. */
class SessionEndedException : IOException("Your sign-in has ended. Sign in again to reach the library.")

class SignedOutException : IOException("Sign in to reach the library.")

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val access: String,
    @SerialName("refresh_token") val refresh: String = "",
    @SerialName("expires_in") val expiresIn: Long = 3600,
)

@Serializable
private data class OAuthError(
    val error: String = "",
    @SerialName("error_description") val description: String? = null,
)

/**
 * The site's OAuth server, as this app uses it: authorization code with PKCE,
 * no client secret (an installed app cannot keep one), and tokens that open the
 * library and nothing else on the site.
 */
class OAuthClient(
    private val site: HttpUrl,
    private val client: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** The site's address without the trailing slash, which is how it names itself. */
    val issuer: String = site.toString().trimEnd('/')

    private val redirectUri = issuer + CALLBACK_PATH
    private val resource = issuer + RESOURCE_PATH

    fun authorizeUrl(pending: PendingSignIn): String =
        endpoint("authorize").newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("scope", SCOPE)
            .addQueryParameter("resource", resource)
            .addQueryParameter("state", pending.state)
            .addQueryParameter("code_challenge", pending.challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()

    suspend fun exchange(code: String, verifier: String): Tokens = token(
        FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", verifier),
    )

    /** Throws [SessionEndedException] when the site says no; any other failure may pass. */
    suspend fun refresh(tokens: Tokens): Tokens = token(
        FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", tokens.refresh),
        previousRefresh = tokens.refresh,
    )

    /** Tells the site to forget this sign-in. Best effort: signing out works offline too. */
    suspend fun revoke(tokens: Tokens) {
        withContext(Dispatchers.IO) {
            runCatching {
                val body = FormBody.Builder()
                    .add("client_id", CLIENT_ID)
                    .add("token", tokens.refresh)
                    .add("token_type_hint", "refresh_token")
                    .build()
                client.newCall(Request.Builder().url(endpoint("revoke")).post(body).build())
                    .execute().close()
            }
        }
    }

    private suspend fun token(form: FormBody.Builder, previousRefresh: String? = null): Tokens =
        withContext(Dispatchers.IO) {
            val body = form.add("client_id", CLIENT_ID).add("resource", resource).build()
            val request = Request.Builder().url(endpoint("token")).post(body).build()
            client.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) {
                    val error = runCatching { json.decodeFromString<OAuthError>(text) }.getOrNull()
                    if (previousRefresh != null && error?.error == "invalid_grant") {
                        throw SessionEndedException()
                    }
                    val reason = error?.description?.ifBlank { null } ?: "HTTP ${response.code}"
                    throw IOException("The site did not accept the sign-in: $reason")
                }
                val answer = json.decodeFromString<TokenResponse>(text)
                Tokens(
                    access = answer.access,
                    refresh = answer.refresh.ifBlank { previousRefresh.orEmpty() },
                    expiresAtMillis = now() + answer.expiresIn * 1000,
                )
            }
        }

    private fun endpoint(name: String): HttpUrl = site.newBuilder().addPathSegment(name).build()

    companion object {
        const val CLIENT_ID = "kitaplik"
        const val SCOPE = "books offline_access"
        const val RESOURCE_PATH = "/api/books"

        /** Must match the intent filter in the manifest and the address the site returns to. */
        const val CALLBACK_PATH = "/app/kitaplik/signed-in"
    }
}
