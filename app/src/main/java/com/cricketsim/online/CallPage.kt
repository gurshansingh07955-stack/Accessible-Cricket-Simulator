package com.cricketsim.online

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading

/**
 * Patch 524: the call page, and the microphone question that goes with it.
 *
 * ONE PAGE, FOUR FACES: it rings, it is ringing out, it is connected, it is over. Every face is a heading, a sentence and at most three buttons, in the
 * same order every other page in the game uses, so a swipe falls where it always falls. Nothing on this page is spoken by the phone except the state
 * changes themselves (OnlineCall), which means TalkBack reads the page as a page and the announcements arrive as announcements.
 *
 * BACK DOES NOT HANG UP. A call is a session (OnlineCall), so leaving this page leaves the call running: that is what lets him answer, go back to a
 * match and keep talking. Back says so rather than doing something he did not ask for, and Hang up is always one button away, on this page, in the
 * match screen's own menu and on the chat panel.
 */

/** True while a call is ringing or up, which is what the match screen and the chat panel ask before offering a call control. */
internal fun callIsUp(): Boolean = when (OnlineCall.state) {
    OnlineCall.State.RINGING_IN, OnlineCall.State.RINGING_OUT, OnlineCall.State.CONNECTED -> true
    else -> false
}

/** What the call control is called, wherever it appears outside the call page itself. */
internal fun callShortcutLabel(): String = when (OnlineCall.state) {
    OnlineCall.State.RINGING_IN -> "Answer the call from " + OnlineCall.incomingFrom
    OnlineCall.State.RINGING_OUT -> "The call to " + OnlineCall.peer + " is ringing"
    OnlineCall.State.CONNECTED -> "Open the call with " + OnlineCall.peer
    else -> "Voice call"
}

/**
 * Patch 524: the microphone permission, asked at the moment it is needed and not before.
 *
 * It is asked when he presses Answer or Call, never at startup, which is the rule the rest of the game already follows for the microphone (a voice
 * message asks on Record). The answer does not block the call: a refusal means the call runs and this phone only listens, and the page says that in
 * words. Android's own permission dialog is a system screen, so TalkBack reads it in its own words; Cancel leaves everything as it was.
 */
@Composable
internal fun rememberCallStarter(onStart: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onStart() }
    // Patch 618: the microphone's own screen comes first, and only while the permission has not been given. Continue puts Android's dialog up; Not now
    // leaves everything as it was, and the call itself can still be made, listened to only.
    var micAsk by remember { mutableStateOf(false) }
    if (micAsk) {
        MicDisclosure(
            MIC_FOR_CALL,
            onAllow = {
                micAsk = false
                ask.launch(Manifest.permission.RECORD_AUDIO)
            },
            onNot = { micAsk = false }
        )
    }
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onStart()
        } else {
            micAsk = true
        }
    }
}

@Composable
internal fun CallPage(onBack: () -> Unit) {
    val services = LocalGameServices.current
    val state = OnlineCall.state
    var replying by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val answer = rememberCallStarter { OnlineCall.answer() }

    val leave: () -> Unit = {
        if (state == OnlineCall.State.ENDED || state == OnlineCall.State.IDLE) {
            OnlineCall.clear()
            onBack()
        } else {
            services?.announceSpoken("The call is still on. Go back to the match or to the hub; it stays up, and Hang up is here and in the match menu.")
            onBack()
        }
    }

    BackHandler(onBack = leave)
    PageColumn {
        BackButton(leave)
        PageHeading("Voice call")
        if (OnlineCall.problem.isNotEmpty()) Notice(OnlineCall.problem, error = true)
        when (state) {
            OnlineCall.State.RINGING_IN -> {
                Text(
                    // Patch 545: a call across a side says so rather than looking like one person ringing.
                    if (OnlineCall.sideCallers.size > 2) "Incoming call from " + OnlineCall.incomingFrom + ", for your side."
                    else "Incoming call from " + OnlineCall.incomingFrom + ".",
                    style = MaterialTheme.typography.titleMedium
                )
                Gap()
                ActionButton("Answer", emphasised = true) { answer() }
                ActionButton("Decline") { OnlineCall.decline() }
                ActionButton("Reply with a message instead") { replying = !replying }
                if (replying) {
                    TextEntry("What to tell them", text, { text = it }, last = true, onDone = {
                        if (text.trim().isNotEmpty()) OnlineCall.replyWith(text)
                    })
                    ActionButton("Send it", enabled = text.trim().isNotEmpty()) {
                        OnlineCall.replyWith(text)
                    }
                }
            }
            OnlineCall.State.RINGING_OUT -> {
                Text(OnlineCall.message.ifEmpty { "Calling " + OnlineCall.peer + "." }, style = MaterialTheme.typography.titleMedium)
                Gap()
                Text("It rings only while they have the game open.", style = MaterialTheme.typography.bodyLarge)
                Gap()
                ActionButton("Hang up", emphasised = true) { OnlineCall.hangUp() }
            }
            OnlineCall.State.CONNECTED -> {
                Text(OnlineCall.message.ifEmpty { "You are on a call with " + OnlineCall.peer + "." }, style = MaterialTheme.typography.titleMedium)
                Gap()
                ActionButton(if (OnlineCall.muted) "Unmute me" else "Mute me", emphasised = true) { OnlineCall.toggleMute() }
                ActionButton("Hang up") { OnlineCall.hangUp() }
                // Patch 545: who is on the call, by name, which is what makes a side call a side rather than a mystery.
                if (OnlineCall.sideCallers.size > 2) {
                    ActionButton("Hear who is on the call") { services?.announceSpoken(OnlineCall.callersLine()) }
                }
                Gap()
                Text(
                    "The call stays on if you leave this page. In a match, two fingers to the right mutes and unmutes, and the swipe menu has the call.",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            OnlineCall.State.ENDED -> {
                Text(OnlineCall.message.ifEmpty { "The call is over." }, style = MaterialTheme.typography.titleMedium)
                Gap()
                ActionButton("Back", emphasised = true) {
                    OnlineCall.clear()
                    onBack()
                }
            }
            OnlineCall.State.IDLE -> {
                Text("There is no call.", style = MaterialTheme.typography.bodyLarge)
                Gap()
                ActionButton("Back", emphasised = true) {
                    OnlineCall.clear()
                    onBack()
                }
            }
        }
    }
}
