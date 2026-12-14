package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * Patch 384: deleting the account, from inside the game.
 *
 * Play requires that an app which lets people make an account lets them remove it without asking anybody, so this is a screen
 * in Settings rather than an address to write to. Two things are typed, the account's own name and the word DELETE, because
 * there is no undo and nothing is kept that could bring it back.
 *
 * What it says before it does anything is the whole truth: what goes, what stays, and what happens to a match that is being
 * played at the time. The server is the one that does the deleting; this screen only says what will happen and then asks.
 */
@Composable
internal fun DeleteAccountScreen(onBack: () -> Unit) {
    // Patch 400: back goes back to Settings, not out of Settings. This screen is drawn inside the Settings screen rather than
    // being a screen of its own, so without this the press fell through to Settings' own handler and left Settings entirely.
    BackHandler(onBack = onBack)
    val name = OnlineSession.username ?: ""
    var typedName by remember { mutableStateOf("") }
    var typedWord by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val ready = name.isNotEmpty() && typedName.trim().equals(name, ignoreCase = true) &&
        typedWord.trim().equals("DELETE", ignoreCase = true)

    val submit: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/account/delete",
                    mapOf("confirm" to typedName.trim(), "word" to typedWord.trim())
                )
                if (r.ok) {
                    // Signed out at once, so nothing on this phone keeps trying to use an account that no longer exists.
                    OnlineSession.clear()
                    message = r.message
                    done = true
                } else {
                    problem = r.message
                }
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.s24)) {
        ActionButton(if (done) "Back to settings" else "Back", onClick = onBack)
        Text("Delete my account", style = MaterialTheme.typography.headlineSmall)
        Gap()
        if (done) {
            Notice(message)
            Gap()
            Text(
                "Everything on this phone is still here: your careers, a match in progress, your statistics and the teams you " +
                    "made. The game can be played without an account, and you can make a new one whenever you want.",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap()
            ActionButton("Done", emphasised = true, onClick = onBack)
        } else if (name.isEmpty()) {
            Text(
                "You are not signed in to the online side, so there is no account to delete. If you make one later, this is " +
                    "where it can be removed.",
                style = MaterialTheme.typography.bodyLarge
            )
        } else {
            Text(
                "This deletes your online account for good. There is no undo, and nothing is kept that could bring it back.",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap()
            Text(
                "What goes: your name, your password, your rating and your record, your friends, the people you have blocked, " +
                    "and any match you are playing right now. That match ends, and the other player is told; nobody's rating changes.",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap()
            Text(
                "What stays: the record of matches already finished, which belongs to the other player as much as to you, and " +
                    "which will no longer have your name on it.",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap()
            Text("Type your account's name, then the word DELETE.", style = MaterialTheme.typography.bodyLarge)
            Gap()
            TextEntry("Your account's name", typedName, { typedName = it })
            TextEntry("Type DELETE", typedWord, { typedWord = it }, last = true, onDone = submit)
            Gap()
            if (problem.isNotEmpty()) Notice(problem, error = true)
            ActionButton(
                text = if (busy) "Deleting" else "Delete my account for good",
                emphasised = true,
                enabled = ready && !busy,
                onClick = submit
            )
        }
    }
}
