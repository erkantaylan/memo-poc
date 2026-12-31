package com.erkantaylan.kitaplik.auth

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * A sign-in that is waiting for the browser to come back.
 *
 * Kept with the tokens, because Android may well close the app while the
 * browser is in front of it. [verifier] is what makes the returned code useless
 * to anyone else; [state] ties the answer to the question this app asked.
 */
@Serializable
data class PendingSignIn(val state: String, val verifier: String) {

    /** The verifier's SHA-256, which is all the browser ever sees of it. */
    val challenge: String
        get() = url64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    companion object {
        fun new(random: SecureRandom = SecureRandom()) =
            PendingSignIn(state = token(random), verifier = token(random))

        private fun token(random: SecureRandom): String =
            url64(ByteArray(32).also(random::nextBytes))

        private fun url64(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
