package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder

private val FORMAT_LABELS = mapOf(
    "T20" to "T20, 20 overs a side",
    "T10" to "T10, 10 overs a side",
    "FIVE_OVERS" to "five overs a side",
    "ONE_OVER" to "one over a side",
    // Patch 267: patch 262 adds One Day International to the formats a player can choose online, so a challenge for one has a name to be read
    // with. Without this line the row falls back to "a match" and the format the challenge is for is never said.
    "ODI" to "one day international, 50 overs a side"
)

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = Space.s16, bottom = Space.s8).semantics { heading() }
    )
}

// ---------------------------------------------------------------- the friend list

@Composable
internal fun FriendsPage(notice: String, eventTick: Int, onBack: () -> Unit, onSearch: () -> Unit, onFriend: (String) -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    var friends by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var incoming by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var outgoing by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(notice) }
    var failure by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    LaunchedEffect(eventTick, reload) {
        val res = OnlineApi.call("GET", "/api/friends")
        val json = res.json
        if (res.ok && json != null) {
            friends = json.arr("friends").objects()
            incoming = json.arr("incoming").objects()
            outgoing = json.arr("outgoing").objects()
            loaded = true
            failure = ""
        } else {
            failure = res.message
        }
    }
    val act: (String, String) -> Unit = { path, name ->
        scope.launch {
            val r = OnlineApi.call("POST", path, mapOf("username" to name))
            message = r.message.ifEmpty { "Done." }
            services?.announceSpoken(message)
            reload++
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Friends")
        Notice(message)
        Notice(failure, error = true)
        ActionButton("Find a player and send a friend request", emphasised = true, onClick = onSearch)
        if (!loaded && failure.isEmpty()) Notice("Loading your friends.")
        if (incoming.isNotEmpty()) {
            SectionTitle("Friend requests for you")
            for (p in incoming) {
                val name = p.str("username") ?: ""
                Text("$name wants to be your friend.", style = MaterialTheme.typography.bodyLarge)
                Gap(6)
                ActionButton("Accept $name", emphasised = true) { act("/api/friends/accept", name) }
                ActionButton("Decline $name") { act("/api/friends/decline", name) }
            }
        }
        SectionTitle("Your friends (${friends.size})")
        if (friends.isEmpty() && loaded) {
            Text("You have no friends yet. Use Find a player to send a request.", style = MaterialTheme.typography.bodyLarge)
            Gap(8)
        }
        for (f in friends) {
            val name = f.str("username") ?: ""
            val online = f.bool("online") == true
            // Patch 531: a friend who is playing is said to be playing, so the row itself tells him there is a match to watch before he opens it.
            val playing = f.bool("playing") == true
            ActionButton("$name, ${if (online) "online" else "offline"}${if (playing) ", playing a match" else ""}. Options") { onFriend(name) }
        }
        if (outgoing.isNotEmpty()) {
            SectionTitle("Requests you sent")
            for (p in outgoing) {
                val name = p.str("username") ?: ""
                Text("Waiting for $name to answer.", style = MaterialTheme.typography.bodyLarge)
                Gap(6)
                ActionButton("Cancel the request to $name") { act("/api/friends/cancel", name) }
            }
        }
    }
}

// ---------------------------------------------------------------- finding players

@Composable
internal fun SearchPage(onBack: () -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<JsonObject>?>(null) }
    var message by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val runSearch: () -> Unit = {
        if (!busy) {
            if (query.trim().length < 2) {
                message = "Type at least two letters of the username."
                isError = true
                services?.announceSpoken(message)
            } else {
                busy = true
                message = "Searching."
                isError = false
                scope.launch {
                    val r = OnlineApi.call("GET", "/api/users/search?q=" + URLEncoder.encode(query.trim(), "UTF-8"))
                    busy = false
                    if (r.ok) {
                        val list = r.json?.arr("players").objects()
                        results = list
                        message = if (list.isEmpty()) "No players found." else "${list.size} players found."
                        isError = false
                    } else {
                        message = r.message
                        isError = true
                    }
                    services?.announceSpoken(message)
                }
            }
        }
    }
    val act: (String, String) -> Unit = { path, name ->
        scope.launch {
            val r = OnlineApi.call("POST", path, mapOf("username" to name))
            message = r.message.ifEmpty { "Done." }
            isError = !r.ok
            services?.announceSpoken(message)
            if (r.ok) runSearch()
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Find a player")
        Gap(8)
        TextEntry("Start of the username", query, { query = it }, last = true, onDone = runSearch)
        ActionButton("Search", emphasised = true, enabled = !busy, onClick = runSearch)
        Notice(message, error = isError)
        val list = results
        if (list != null) {
            for (p in list) {
                val name = p.str("username") ?: ""
                when (p.str("relation")) {
                    "friend" -> ActionButton("$name. Already your friend.", enabled = false) { }
                    "requested" -> ActionButton("$name. Request already sent.", enabled = false) { }
                    "incoming" -> ActionButton("$name wants to be your friend. Accept") { act("/api/friends/accept", name) }
                    else -> ActionButton("$name. Send a friend request") { act("/api/friends/request", name) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- one friend

@Composable
internal fun FriendMenuPage(
    username: String,
    onBack: () -> Unit,
    onChallenge: () -> Unit,
    // Patch 524: the voice call, beside Send challenge, Remove and Block, as he asked for it on 20 December.
    onCall: () -> Unit,
    // Patch 531: watch their match, offered only while they are in one.
    onWatch: (String) -> Unit,
    onChanged: (String) -> Unit
) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    // Patch 524: the microphone is asked for when he presses Call, not before, and a refusal still lets the call go out: it just means this
    // phone will only listen.
    val call = rememberCallStarter { onCall() }
    var confirming by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    // Patch 531: whether this friend is playing right now, so the way to watch is offered only when there is a match to watch. The friends list already says so;
    // this asks it again because a friend's menu can also be reached straight after a challenge.
    var watchId by remember(username) { mutableStateOf("") }
    LaunchedEffect(username) {
        val r = OnlineApi.call("GET", "/api/friends")
        val json = r.json
        if (r.ok && json != null) {
            watchId = json.arr("friends").objects().firstOrNull { it.str("username") == username }?.str("matchId") ?: ""
        }
    }
    BackHandler(onBack = onBack)
    val perform: (String) -> Unit = { path ->
        scope.launch {
            val r = OnlineApi.call("POST", path, mapOf("username" to username))
            if (r.ok) {
                onChanged(r.message.ifEmpty { "Done." })
            } else {
                message = r.message
                services?.announceSpoken(message)
            }
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading(username)
        Gap(8)
        Notice(message, error = true)
        if (confirming.isEmpty()) {
            ActionButton("Challenge $username to a match", emphasised = true, onClick = onChallenge)
            // Patch 531: their match, watched and not joined. It is offered only while they are playing one.
            if (watchId.isNotEmpty()) ActionButton("Watch $username's match", onClick = { onWatch(watchId) })
            // Patch 524: the call. It only rings while they have the game open, and the server says so when they do not.
            ActionButton("Call $username", onClick = call)
            ActionButton("Remove $username from my friends") { confirming = "remove" }
            ActionButton("Block $username") { confirming = "block" }
        } else {
            val what = if (confirming == "remove") "Remove $username from your friends?" else "Block $username? They will not be able to find you, send you requests or challenge you."
            Text(what, style = MaterialTheme.typography.bodyLarge)
            Gap(8)
            ActionButton("Yes", emphasised = true) {
                perform(if (confirming == "remove") "/api/friends/remove" else "/api/block")
                confirming = ""
            }
            ActionButton("No, go back") { confirming = "" }
        }
    }
}

// ---------------------------------------------------------------- challenges

@Composable
internal fun ChallengesPage(eventTick: Int, onBack: () -> Unit, onAccept: (String, String) -> Unit, onMatch: (String) -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var incoming by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var outgoing by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    BackHandler(onBack = onBack)
    LaunchedEffect(eventTick, reload) {
        while (true) {
            val res = OnlineApi.call("GET", "/api/match/challenges")
            val json = res.json
            if (res.ok && json != null) {
                incoming = json.arr("incoming").objects()
                outgoing = json.arr("outgoing").objects()
                loaded = true
                failure = ""
            } else {
                failure = res.message
            }
            delay(3000)
        }
    }
    val end: (String, String) -> Unit = { path, id ->
        scope.launch {
            val r = OnlineApi.call("POST", path, mapOf("challengeId" to id))
            message = if (r.ok) "Done." else r.message
            services?.announceSpoken(message)
            reload++
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Challenges")
        Notice(message)
        Notice(failure, error = true)
        if (!loaded && failure.isEmpty()) Notice("Loading.")
        SectionTitle("Challenges for you")
        if (incoming.isEmpty() && loaded) {
            Text("Nobody has challenged you right now. A challenge lasts 3 minutes.", style = MaterialTheme.typography.bodyLarge)
            Gap(8)
        }
        for (c in incoming) {
            val from = c.str("from") ?: ""
            val id = c.str("challengeId") ?: ""
            val format = FORMAT_LABELS[c.str("format") ?: ""] ?: "a match"
            Text("$from challenges you: $format.", style = MaterialTheme.typography.bodyLarge)
            Gap(6)
            ActionButton("Accept $from's challenge", emphasised = true) { onAccept(id, from) }
            ActionButton("Decline $from's challenge") { end("/api/match/challenge/decline", id) }
        }
        if (outgoing.isNotEmpty()) {
            SectionTitle("Challenges you sent")
            for (c in outgoing) {
                val to = c.str("to") ?: ""
                val id = c.str("challengeId") ?: ""
                val matchId = c.str("matchId")
                when (c.str("status")) {
                    "pending" -> {
                        Text("Waiting for $to to answer.", style = MaterialTheme.typography.bodyLarge)
                        Gap(6)
                        ActionButton("Cancel the challenge to $to") { end("/api/match/challenge/cancel", id) }
                    }
                    "accepted" -> {
                        if (matchId != null) ActionButton("$to accepted. Open the match", emphasised = true) { onMatch(matchId) }
                        else Text("$to accepted.", style = MaterialTheme.typography.bodyLarge)
                    }
                    "declined" -> Text("$to declined.", style = MaterialTheme.typography.bodyLarge)
                    "expired" -> Text("The challenge to $to ran out of time.", style = MaterialTheme.typography.bodyLarge)
                    else -> Text("The challenge to $to was cancelled.", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
