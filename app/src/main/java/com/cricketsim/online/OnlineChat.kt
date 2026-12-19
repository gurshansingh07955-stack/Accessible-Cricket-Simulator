package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.google.gson.JsonObject
import kotlinx.coroutines.launch

/**
 * Patch 519: the chat between the two players of an online match.
 *
 * One page, reached three ways (the gesture, the swipe menu, the button), and it shows EVERY message of the match in order, oldest first, above the box a
 * message is typed in. The newest few lines ride in the match's own view so a message is read out as it arrives; this page asks the server for the whole
 * conversation when it opens, because a conversation read out once and then lost is not a conversation.
 *
 * Nothing here is spoken by the phone: every line is Text, so TalkBack reads it when the cursor reaches it, exactly as every other page in the game works.
 * "Read the chat again" says the lot in one go, for a player who would rather hear it that way.
 */

/** Patch 519: one line of the chat, as the server sends it. */
internal class ChatLine(
    val id: Long,
    val from: String,
    val text: String,
    val seconds: Int,
    val voice: Boolean,
    val mine: Boolean
)

/** One line out of the server's JSON. */
internal fun chatLineOf(o: JsonObject): ChatLine = ChatLine(
    id = o.long("id") ?: 0L,
    from = o.str("from") ?: "The other player",
    text = o.str("text") ?: "",
    seconds = o.int("seconds") ?: 0,
    voice = o.bool("voice") == true,
    mine = o.bool("mine") == true
)

/** The lines a view carries (the newest few), oldest first. */
internal fun chatLinesOf(v: JsonObject?): List<ChatLine> {
    val arr = v?.arr("chat") ?: return emptyList()
    return arr.objects().map { chatLineOf(it) }
}

/** What one line says, in the words the player hears. */
internal fun chatLineWords(line: ChatLine): String = when {
    line.voice && line.mine -> "Your voice message, " + line.seconds + " seconds."
    line.voice -> "Voice message from " + line.from + ", " + line.seconds + " seconds."
    line.mine -> "You said: " + line.text
    else -> line.from + ": " + line.text
}

@Composable
internal fun OnlineChatPage(matchId: String, view: JsonObject?, onBack: () -> Unit, onChanged: () -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var lines by remember(matchId) { mutableStateOf(chatLinesOf(view)) }
    var text by remember(matchId) { mutableStateOf("") }
    var busy by remember(matchId) { mutableStateOf(false) }
    var problem by remember(matchId) { mutableStateOf("") }
    var message by remember(matchId) { mutableStateOf("") }
    var tick by remember(matchId) { mutableStateOf(0) }
    val newest = chatLinesOf(view).lastOrNull()?.id ?: 0L

    // Patch 519: the whole conversation, asked for when the page opens and again whenever a new line reaches the match's view. It is one call, not a poll.
    LaunchedEffect(tick, newest) {
        val r = OnlineApi.call("GET", "/api/match/chat?id=" + matchId)
        val json = r.json
        if (!r.ok || json == null) {
            if (lines.isEmpty()) problem = r.message
            return@LaunchedEffect
        }
        problem = ""
        lines = json.arr("chat").objects().map { chatLineOf(it) }
    }

    val send: () -> Unit = {
        val body = text.trim()
        if (!busy && body.isNotEmpty()) {
            busy = true
            scope.launch {
                val r = OnlineApi.call("POST", "/api/match/chat", mapOf("id" to matchId, "text" to body))
                if (r.ok) {
                    text = ""
                    problem = ""
                    message = "Sent."
                    tick++
                } else {
                    problem = r.message
                    services?.announceSpoken(r.message)
                }
                busy = false
                onChanged()
            }
        }
    }

    val readAgain: () -> Unit = {
        if (lines.isEmpty()) {
            services?.announceSpoken("Nothing has been said yet.")
        } else {
            val all = lines.joinToString(" ") { chatLineWords(it) }
            services?.announceSpoken(all)
            services?.sound?.voiceHoldFor((all.length * 60L + 900L).coerceIn(1_500L, 20_000L))
        }
    }

    BackHandler(onBack = onBack)
    PageColumn {
        BackButton(onBack)
        PageHeading("Chat")
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (message.isNotEmpty()) Notice(message)
        Text(
            "Everything said in this match, oldest first. It is kept only while the match is on.",
            style = MaterialTheme.typography.bodyLarge
        )
        if (lines.isEmpty() && problem.isEmpty()) Notice("Nothing has been said yet.")
        for (line in lines) {
            Text(chatLineWords(line), style = MaterialTheme.typography.bodyLarge)
        }
        Gap()
        TextEntry("Your message", text, { text = it }, last = true, onDone = send)
        ActionButton(
            if (busy) "Sending" else "Send it",
            emphasised = true,
            enabled = !busy && text.trim().isNotEmpty(),
            onClick = send
        )
        ActionButton("Read the chat again") { readAgain() }
    }
}
