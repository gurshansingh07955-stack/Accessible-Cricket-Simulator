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
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.google.gson.JsonObject
import kotlinx.coroutines.launch

/**
 * Patch 540: the lobby, where a side becomes a group.
 *
 * A match between friends opens here instead of at the toss. The captain asks his friends to play, each of them joins his side, he gives out the parts -
 * the batting, the bowling, any set of the eleven - and the match starts when both captains have said so. Everybody else sees the same page without the
 * captain's buttons, so a person who has been asked can see that he is on the side and wait for his captain rather than wondering whether it worked.
 *
 * It is a page of the match screen rather than a page of its own, so it is reached, polled and left exactly as the scorecard and the chat are, and a
 * person who closes the app and comes back lands back in the lobby.
 */
@Composable
internal fun OnlineLobbyPage(
    view: JsonObject?,
    message: String,
    onPost: (String, Map<String, Any?>) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val youAreCaptain = view?.bool("youAreCaptain") == true
    val yourSide = view?.arr("yourSide")?.objects().orEmpty()
    val otherSide = view?.arr("otherSide")?.objects().orEmpty()
    val ready = view?.obj("lobby")?.bool("ready") == true
    val otherReady = view?.obj("lobby")?.bool("otherReady") == true
    var asking by remember { mutableStateOf(false) }
    var friend by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf("") }
    var inviteFriends by remember { mutableStateOf<List<JsonObject>?>(null) }
    var inviteFriendsRequested by remember { mutableStateOf(false) }
    LaunchedEffect(youAreCaptain) {
        if (youAreCaptain && !inviteFriendsRequested) {
            inviteFriendsRequested = true
            val result = OnlineApi.call("GET", "/api/friends")
            val friends = result.json?.arr("friends")
            if (result.ok && friends != null) inviteFriends = friends.objects()
        }
    }

    PageColumn {
        PageHeading("The team lobby")
        Text(
            "This match has not started yet. A side is the people on it, and each person plays the players his captain gives him.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap(8)
        Text(
            if (ready && otherReady) "Both captains are ready. The match starts as soon as the server has set it up."
            else if (ready) "Your side is ready. Waiting for the other captain."
            else if (otherReady) "The other captain is ready and waiting for you."
            else "Waiting for the captains to start.",
            style = MaterialTheme.typography.bodyLarge
        )
        Notice(message, error = message.isNotEmpty())
        Gap(8)

        // ------------------------------------------------ your side
        PageHeading("Your side, " + peopleCount(yourSide.size, "person", "people"))
        for (p in yourSide) {
            val name = p.str("name") ?: "a player"
            val mine = p.bool("you") == true
            val captain = p.bool("captain") == true
            val away = p.bool("away") == true
            val players = p.arr("players")?.strings().orEmpty()
            val who = when {
                mine && captain -> "You, the captain."
                mine -> "You."
                captain -> "$name, the captain."
                else -> "$name."
            }
            val job = if (players.isEmpty()) "No players yet." else peopleCount(players.size, "player", "players") + " of the eleven."
            Text(
                who + " " + job + if (away) " The computer is playing his players." else "",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap(4)
        }

        if (youAreCaptain) {
            Gap(8)
            if (!asking) {
                ActionButton("Ask a friend to play on your side") { asking = true; friend = "" }
            } else {
                val friends = inviteFriends
                if (friends != null) {
                    if (friends.isEmpty()) {
                        Text("You have no friends yet. Type a username below to invite someone.", style = MaterialTheme.typography.bodyLarge)
                        Gap(8)
                    } else {
                        PageHeading("Choose a friend to play on your side")
                        for (f in friends) {
                            val name = f.str("username")?.takeIf { it.isNotBlank() } ?: continue
                            ActionButton(name) {
                                onPost("invite", mapOf("username" to name))
                                asking = false
                            }
                        }
                        Gap(8)
                    }
                }
                TextEntry(
                    label = "Your friend's username",
                    value = friend,
                    onChange = { friend = it },
                    last = true,
                    onDone = {
                        if (friend.isNotBlank()) onPost("invite", mapOf("username" to friend.trim()))
                        asking = false
                    }
                )
                ActionButton("Ask " + (if (friend.isBlank()) "this player" else friend.trim()), emphasised = true) {
                    if (friend.isNotBlank()) onPost("invite", mapOf("username" to friend.trim()))
                    asking = false
                }
                ActionButton("Cancel") { asking = false }
            }
            Gap(8)
            // The parts. A captain gives a person a set of his eleven, and the server refuses a player who is not in it.
            for (p in yourSide) {
                val name = p.str("name") ?: continue
                if (p.bool("you") == true) continue
                Text("What " + name + " plays", style = MaterialTheme.typography.bodyLarge)
                ActionButton("Give " + name + " the batting") { onPost("part", mapOf("username" to name, "preset" to "batting")) }
                ActionButton("Give " + name + " the bowling") { onPost("part", mapOf("username" to name, "preset" to "bowling")) }
                ActionButton("Give " + name + " every player") { onPost("part", mapOf("username" to name, "preset" to "all")) }
                if (removing == name) {
                    ActionButton("Yes, remove " + name + " from your side", emphasised = true) {
                        onPost("kick", mapOf("username" to name))
                        removing = ""
                    }
                    ActionButton("No, keep " + name) { removing = "" }
                } else {
                    ActionButton("Remove " + name + " from your side") { removing = name }
                }
                Gap(6)
            }
            Gap(8)
            ActionButton(if (ready) "Your side is ready" else "Start the match", emphasised = true, enabled = !ready) {
                onPost("start", emptyMap())
            }
        } else {
            Gap(8)
            Text(
                "Your captain asks the others and starts the match. You do not have to do anything here.",
                style = MaterialTheme.typography.bodyLarge
            )
        }

        // ------------------------------------------------ their side
        Gap(10)
        PageHeading("Their side, " + peopleCount(otherSide.size, "person", "people"))
        for (p in otherSide) {
            val name = p.str("name") ?: "a player"
            val captain = p.bool("captain") == true
            Text(if (captain) "$name, the captain." else "$name.", style = MaterialTheme.typography.bodyLarge)
            Gap(4)
        }

        Gap(10)
        ActionButton("Leave the match") {
            onPost("leave-lobby", emptyMap())
            onBack()
        }
        BackButton(onBack = onBack)
    }
}

/** "1 person" / "3 people", so a blind player hears a sentence rather than a number and a word that do not fit together. */
internal fun peopleCount(n: Int, one: String, many: String): String = if (n == 1) "1 " + one else n.toString() + " " + many

/**
 * Patch 541: somebody's captain has asked this player to play on his side. The page says who is asking and joins his side only when he says so, because a
 * notification must never put a person into another person's side by itself.
 */
@Composable
internal fun InvitePage(matchId: String, from: String, onJoined: () -> Unit, onNo: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onNo)
    PageColumn {
        PageHeading(from + " asked you to play")
        Gap(8)
        Text(
            from + " wants you on his side for an online match. If you join, you go into the lobby with his side, and his captain gives you the players you will control. The match starts when both captains say so.",
            style = MaterialTheme.typography.bodyLarge
        )
        Notice(problem, error = problem.isNotEmpty())
        ActionButton(if (busy) "Joining" else "Join his side", emphasised = true, enabled = !busy) {
            busy = true
            scope.launch {
                val res = OnlineApi.call("POST", "/api/match/join", mapOf("id" to matchId), 20_000)
                busy = false
                if (res.ok) onJoined() else problem = res.message
            }
        }
        ActionButton("No thanks") { onNo() }
        BackButton(onBack = onNo)
    }
}

/**
 * Patch 542: your side, said out loud. Each person on it by name, whether he is the captain, how many of the eleven he controls, and whether the computer has
 * taken his players - which is the one fact a person needs in the middle of a match and has no other way to learn.
 */
internal fun sideLine(v: JsonObject?): String {
    val side = v?.arr("yourSide")?.objects().orEmpty()
    if (side.isEmpty()) return "You are on your own in this match."
    val parts = ArrayList<String>()
    for (p in side) {
        val name = p.str("name") ?: "a player"
        val mine = p.bool("you") == true
        val captain = p.bool("captain") == true
        val away = p.bool("away") == true
        val players = p.arr("players")?.strings().orEmpty()
        var line = if (mine) "You" else name
        if (captain) line += ", the captain"
        line += if (players.isEmpty()) ", with no players yet" else ", with " + peopleCount(players.size, "player", "players")
        if (away) line += ", and the computer is playing his players"
        parts.add(line)
    }
    return "Your side: " + parts.joinToString(". ") + "."
}
