package com.cricketsim.online

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * Patch 618: the microphone disclosure.
 *
 * Play's user data policy asks for the app's own screen, in its own words, before the system permission dialog appears, saying what the microphone is
 * for. The game had none: pressing Record or answering a call put Android's dialog up first, so the first thing a player met was a system question with
 * no reason given for it. This is that screen, and it is the same screen at all three places the game asks: a voice message in a match, a call, and an
 * admin recording a notice. It is shown only while the permission has not been given, because once it has there is nothing to ask.
 *
 * It is a dialog rather than a page on purpose: it has to be answered before the system dialog, and it must not become a place the match screen can
 * navigate to, because the match screen's pages are counted and checked (tools/check_match_screen.js) and nothing about them should move for this.
 */
@Composable
internal fun MicDisclosure(what: String, onAllow: () -> Unit, onNot: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNot,
        title = { Text("The microphone") },
        text = { Text(what) },
        confirmButton = { TextButton(onClick = onAllow) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onNot) { Text("Not now") } }
    )
}

/** The microphone, for a voice message in a match. */
internal const val MIC_FOR_MESSAGE =
    "This records up to thirty seconds of your voice and sends it to the other player in this match. Nothing else is recorded, and the recording is gone when the match ends."

/** The microphone, for a call. */
internal const val MIC_FOR_CALL =
    "This turns the microphone on so the person you are calling can hear you. Nothing is recorded or kept."

/** The microphone, for an admin's spoken notice. */
internal const val MIC_FOR_NOTICE =
    "This records a spoken notice that players hear when they open the game. It is kept on the server for ninety days."
