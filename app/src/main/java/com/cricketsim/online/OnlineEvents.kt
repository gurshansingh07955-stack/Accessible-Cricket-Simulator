package com.cricketsim.online

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.cricketsim.audio.LocalGameServices
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** One notification from the server (a friend request, a challenge, a match found ...). */
class OnlineEvent(val id: Long, val kind: String, val from: String, val data: JsonObject?)

private val FORMAT_WORDS = mapOf(
    "T20" to "T20 match",
    "T10" to "T10 match",
    "FIVE_OVERS" to "five over match",
    "ONE_OVER" to "one over match",
    // Patch 267: the same for the sentence spoken when a challenge arrives (patch 262 adds the format). Without it he hears "challenges you to a match"
    // and is never told which format it is.
    "ODI" to "one day international match"
)

/** The sentence spoken (and shown) for an event. */
fun describeEvent(e: OnlineEvent): String = when (e.kind) {
    "friend_request" -> "${e.from} sent you a friend request."
    "request_accepted" -> "${e.from} accepted your friend request. You are now friends."
    "match_challenge" -> "${e.from} challenges you to a ${FORMAT_WORDS[e.data?.str("format") ?: ""] ?: "match"}. Open Challenges to answer."
    "match_found" -> "Match found against ${e.from}. Get ready."
    "challenge_declined" -> "${e.from} declined your challenge."
    "team_invite" -> "${e.from} asked you to play on his side."
    "match_result" -> e.data?.let { data ->
        val result = data.str("text") ?: "Your match is over."
        val matchup = data.str("matchup")?.takeIf { it.isNotBlank() }
        if (matchup == null) result else "$matchup. $result"
    } ?: "Your match is over."
    else -> "A new notification."
}

/**
 * Polls the server for notifications every few seconds while it is on screen (patch 196). Patch 236 stops it altogether while a match is on screen: the match screen is
 * asking the server about the match itself, and a notification can wait until the player comes out of it. For each new event it plays a sound, waits a moment (a screen reader lowers every
 * other sound while it speaks), then announces the sentence for TalkBack, and hands the event to [onEvent] so the page can refresh or open a match.
 * The first poll after signing in only learns the latest number, so old events are not announced again. Notifications while the app is closed are not possible without
 * Google's push service; they wait until the app is opened.
 */
@Composable
fun OnlineEventWatcher(speakResults: Boolean = true, quietResultFor: String = "", onEvent: (OnlineEvent) -> Unit) {
    val services = LocalGameServices.current
    val currentOnEvent by rememberUpdatedState(onEvent)
    // The live match screen speaks its own result, so the sentence for a finished match is spoken here only when the player is somewhere else.
    val currentSpeakResults by rememberUpdatedState(speakResults)
    // Patch 236: the match whose result the match screen has already said aloud. Its result event is not announced here a second time.
    val currentQuiet by rememberUpdatedState(quietResultFor)
    LaunchedEffect(Unit) {
        while (isActive) {
            if (OnlineSession.signedIn()) {
                val after = OnlineSession.lastEventId
                val result = OnlineApi.call("GET", "/api/events?after=$after")
                val json = result.json
                if (result.ok && json != null) {
                    val events = json.arr("events").objects().map { o ->
                        OnlineEvent(o.long("id") ?: 0L, o.str("kind") ?: "", o.str("from") ?: "", o.obj("data"))
                    }
                    for (e in events) {
                        val text = describeEvent(e)
                        val me = OnlineSession.username
                        // Patch 236: the result of the match he has just come out of was said on the match screen, so it is not said again here, with no sound and no
                        // sentence. Its number is still taken, so it can never turn up later either.
                        val alreadySaid = e.kind == "match_result" && currentQuiet.isNotEmpty() && e.data?.str("matchId") == currentQuiet
                        if (!alreadySaid) {
                            when (e.kind) {
                                "match_challenge" -> services?.sound?.playAppeal()
                                "match_found" -> services?.sound?.playCoinFlip()
                                "match_result" -> {
                                    val winner = e.data?.str("winner") ?: ""
                                    if (winner.isNotEmpty() && winner == me) services?.sound?.playStadiumCelebration()
                                    else if (winner.isNotEmpty()) services?.sound?.playDrsLose()
                                }
                                else -> services?.sound?.playMenuOpen()
                            }
                            delay(700)
                            if (e.kind != "match_result" || currentSpeakResults) services?.announceSpoken(text)
                        }
                        currentOnEvent(e)
                    }
                    val last = json.long("lastId")
                    if (last != null && last > after) OnlineSession.lastEventId = last
                    else if (after < 0 && last != null) OnlineSession.lastEventId = last
                }
            }
            delay(4500)
        }
    }
}
