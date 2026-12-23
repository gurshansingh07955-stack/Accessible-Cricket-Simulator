package com.cricketsim.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Patch 391: the two pages on the web that the game itself has to be able to open.
 *
 * Play asks for both: a privacy policy a person can reach, and a way to find out how to delete an account that does not
 * depend on the game still being installed. They are on GitHub Pages, which serves this repository from docs/, so the two
 * addresses are one string each and live here rather than being written into a button.
 *
 * The pages are plain HTML with no script and no tracking, and they open in whatever browser the phone has, over the game.
 * Coming back is the back button, and the game is exactly where it was because nothing about it is touched by leaving.
 */
object LegalPages {
    const val BASE = "https://gurshansingh07955-stack.github.io/Accessible-Cricket-Simulator/"
    const val PRIVACY = BASE + "privacy.html"
    const val DELETE_ACCOUNT = BASE + "delete-account.html"
    // Patch 620: the rules for the online part. Play asks for a terms of use a player can reach, the same way it asks for the other two.
    const val TERMS = BASE + "terms.html"
}

/**
 * Opens one of those pages in the browser. Returns "" when it worked, or a sentence to read out when this phone has nothing
 * that can open a web address, because a button that does nothing and says nothing is the worst outcome for somebody who
 * cannot see that nothing happened.
 */
fun openInBrowser(context: Context, url: String): String = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    ""
} catch (e: Exception) {
    "This phone could not open a browser for that page. The address is " + url + "."
}
