package com.erkantaylan.kitaplik.auth

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri

/**
 * Opens the site's own sign-in page in a Custom Tab: the person's browser, with
 * the site already signed in if it is there, and never a page inside this app
 * that could read what is typed.
 */
object SignInBrowser {

    /** False when the phone has no browser at all. */
    fun open(context: Context, url: String): Boolean = try {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .build()
            .launchUrl(context, url.toUri())
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
