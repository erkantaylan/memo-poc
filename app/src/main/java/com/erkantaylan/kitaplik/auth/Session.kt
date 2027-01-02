package com.erkantaylan.kitaplik.auth

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface Account {
    data object SignedOut : Account

    /** The site stopped accepting the sign-in: too long unused, revoked, or access taken away. */
    data object Ended : Account

    data class SignedIn(val name: String) : Account
}

/**
 * Who is signed in, and a working access token for whoever needs one.
 *
 * There is one of these in the process. A refresh token works once, so two parts
 * of the app refreshing side by side could end the session for both; the mutex
 * here is what prevents that.
 */
class Session(
    private val store: SessionStore,
    private val oauth: OAuthClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _account = MutableStateFlow(accountOf(store.load()))
    val account: StateFlow<Account> = _account.asStateFlow()

    /** Starts a sign-in and returns the address to open in the browser. */
    suspend fun begin(): String = mutex.withLock {
        val pending = PendingSignIn.new()
        // Asking again replaces the earlier question, so a cancelled attempt
        // leaves nothing behind that could still be answered.
        write(store.load().copy(pending = pending))
        oauth.authorizeUrl(pending)
    }

    /**
     * Finishes a sign-in with what the browser came back with; [answer] reads one
     * query parameter. False for an answer to a question this app did not ask,
     * which is left alone.
     */
    suspend fun finish(answer: (String) -> String?): Boolean = mutex.withLock {
        val saved = store.load()
        val pending = saved.pending ?: return@withLock false
        if (answer("state") != pending.state) return@withLock false
        write(saved.copy(pending = null))

        val issuer = answer("iss")
        if (issuer != null && issuer.trimEnd('/') != oauth.issuer) {
            throw IOException("The answer to the sign-in came from another site.")
        }
        val code = answer("code")
        if (code.isNullOrEmpty()) {
            throw IOException(
                if (answer("error") == "access_denied") "Not signed in: access was not allowed."
                else answer("error_description") ?: "The site did not finish the sign-in."
            )
        }
        withContext(NonCancellable) {
            write(SavedSession(tokens = oauth.exchange(code, pending.verifier)))
        }
        true
    }

    /** A token that works now, refreshed a little early so no request starts on its last second. */
    suspend fun accessToken(): String = mutex.withLock {
        val tokens = current()
        if (now() < tokens.expiresAtMillis - EARLY_MILLIS) tokens.access
        else refresh(tokens).access
    }

    /**
     * After the site refused the token [refused] with a 401: makes sure there is
     * another one to try, so a refusal costs one refresh and one retry.
     */
    suspend fun renew(refused: String) {
        mutex.withLock {
            val tokens = current()
            // Otherwise someone else refreshed while this request was on its way.
            if (tokens.access == refused) refresh(tokens)
        }
    }

    /** The person's name on the site, once it is known. */
    suspend fun named(name: String) = mutex.withLock {
        val saved = store.load()
        if (saved.tokens != null && saved.name != name) write(saved.copy(name = name))
    }

    suspend fun signOut() {
        val tokens = mutex.withLock {
            store.load().tokens.also { write(SavedSession()) }
        }
        tokens?.let { oauth.revoke(it) }
    }

    private fun current(): Tokens {
        val saved = store.load()
        return saved.tokens
            ?: throw if (saved.ended) SessionEndedException() else SignedOutException()
    }

    private suspend fun refresh(tokens: Tokens): Tokens = try {
        // Not cancellable: once the site has answered, the old refresh token is
        // spent, and a screen being closed must not lose the new one.
        withContext(NonCancellable) {
            oauth.refresh(tokens).also { write(store.load().copy(tokens = it)) }
        }
    } catch (e: SessionEndedException) {
        write(SavedSession(ended = true))
        throw e
    }

    private fun write(session: SavedSession) {
        store.save(session)
        _account.value = accountOf(session)
    }

    private companion object {
        const val EARLY_MILLIS = 60_000L

        fun accountOf(saved: SavedSession): Account = when {
            saved.tokens != null -> Account.SignedIn(saved.name)
            saved.ended -> Account.Ended
            else -> Account.SignedOut
        }
    }
}
