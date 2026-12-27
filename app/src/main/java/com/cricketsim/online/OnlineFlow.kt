package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.Team
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.setup.PlayingXIScreen
import com.cricketsim.ui.setup.StadiumSelectionScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a player is setting a match up for (the same two steps, format then team, serve all four). */
internal sealed interface Purpose {
    object Queue : Purpose
    object Practice : Purpose
    class Challenge(val username: String) : Purpose
    class Accept(val challengeId: String, val from: String) : Purpose
}

internal sealed interface OPage {
    object Loading : OPage
    object Welcome : OPage
    object SignIn : OPage
    object SignUp : OPage
    object Recover : OPage
    class ShowCode(val code: String) : OPage
    // Patch 621: the rules for the online part, shown once to an account that has not accepted them.
    object Terms : OPage
    object Hub : OPage
    class Setup(val purpose: Purpose) : OPage
    object Queue : OPage
    object Friends : OPage
    object Search : OPage
    class FriendMenu(val username: String) : OPage
    object Challenges : OPage
    object Leaderboard : OPage
    object Profile : OPage
    class Match(val matchId: String) : OPage
    // Patch 541: a captain has asked this player to play on his side. A question, not a match, so it has a page of its own.
    class Invite(val matchId: String, val from: String) : OPage
    // Patch 531: somebody else's match, watched from the friend's menu. Its own page, because nothing on it acts on the match.
    class Watch(val matchId: String) : OPage
    // Patch 524: the voice call, a page of its own so a ring can take the screen and a call can be read from the friend list, the hub or a match.
    object Call : OPage
    object Admin : OPage
    object Claim : OPage
    object Notices : OPage
}

internal class Choice(val key: String, val name: String)
internal class Catalog(val formats: List<Choice>, val teams: List<Choice>)

private val USERNAME_RULE = Regex("^[A-Za-z][A-Za-z0-9_]{2,19}$")

// ---------------------------------------------------------------- small shared pieces (also used by the friends and match pages)

@Composable
internal fun Gap(size: Int = 12) {
    Spacer(modifier = Modifier.height(size.dp))
}

/** A message (read out as a live region): an error is read at once, anything else politely. */
@Composable
internal fun Notice(text: String, error: Boolean = false) {
    if (text.isNotEmpty()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .padding(vertical = Space.s8)
                .semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite }
        )
    }
}

@Composable
internal fun ActionButton(text: String, emphasised: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    if (emphasised) {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text(text) }
    }
    Gap(10)
}

@Composable
internal fun TextEntry(label: String, value: String, onChange: (String) -> Unit, password: Boolean = false, last: Boolean = false, onDone: () -> Unit = {}) {
    // Patch 514: a password box is the one thing on these pages a blind player cannot check. He cannot see the bullets, so a
    // character the keyboard delivered and he did not intend is invisible to him, and he learns about it only as "wrong
    // username or password". A password box can now be shown: while it is shown TalkBack reads what is actually in it, and
    // the words said when it is switched say which state it is in. The value itself is never changed either way.
    var showing by remember { mutableStateOf(false) }
    val services = LocalGameServices.current
    val toggle: (@Composable () -> Unit)? = if (!password) null else ({
        TextButton(onClick = {
            showing = !showing
            services?.announceSpoken(
                if (showing) "The password is showing. TalkBack will read what is in the box."
                else "The password is hidden again."
            )
        }) { Text(if (showing) "Hide password" else "Show password") }
    })
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password && !showing) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (last) ImeAction.Done else ImeAction.Next
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = toggle,
        modifier = Modifier.fillMaxWidth()
    )
    Gap(10)
}

private suspend fun loadCatalog(): Catalog? {
    val res = OnlineApi.call("GET", "/api/match/teams")
    val json = res.json
    if (!res.ok || json == null) return null
    val formats = json.arr("formats").objects().map { Choice(it.str("key") ?: "", it.str("name") ?: "") }
    val teams = json.arr("teams").objects().map { Choice(it.str("id") ?: "", it.str("name") ?: "") }
    return Catalog(formats, teams)
}

// ---------------------------------------------------------------- the flow

/**
 * Online play (patch 196): sign in with a username and password, friends, challenges, random matches, practice against the computer, the leaderboard, and the live match.
 * Every page starts with Back, then its heading; every message is a live region and is also announced; a notification (a friend request, a challenge, a match found) is
 * announced with a sound by [OnlineEventWatcher] on every page.
 */
@Composable
fun OnlineFlow(onExit: () -> Unit) {
    val context = LocalContext.current
    remember { OnlineSession.init(context); true }
    var page by remember { mutableStateOf<OPage>(if (OnlineSession.signedIn()) OPage.Loading else OPage.Welcome) }
    var signedIn by remember { mutableStateOf(OnlineSession.signedIn()) }
    // Patch 621: whether this phone has accepted the rules for the online part. Read once, and set when the page or the account form takes it.
    var termsOk by remember { mutableStateOf(Terms.accepted(context)) }
    var notice by remember { mutableStateOf("") }
    var eventTick by remember { mutableStateOf(0) }
    // Patch 236: the match whose result the match screen has already said aloud, so the notification watcher does not say it a second time when it starts up again after it.
    var lastMatchId by remember { mutableStateOf("") }
    var catalog by remember { mutableStateOf<Catalog?>(null) }
    val scope = rememberCoroutineScope()

    val goHub: (String) -> Unit = { message ->
        notice = message
        page = OPage.Hub
    }
    val onSignedIn: (String, String, String?) -> Unit = { token, name, code ->
        OnlineSession.save(token, name)
        signedIn = true
        notice = ""
        page = if (code != null) OPage.ShowCode(code) else OPage.Hub
    }
    val signOut: () -> Unit = {
        val token = OnlineApi.token
        OnlineSession.clear()
        signedIn = false
        notice = "You are signed out."
        page = OPage.Welcome
        if (token != null) {
            // Tell the server too, so the token stops working. The answer does not matter.
            scope.launch { OnlineApi.signOutRequest(token) }
        }
    }

    LaunchedEffect(page) {
        val open = page
        if (open is OPage.Match) lastMatchId = open.matchId
    }

    // Patch 514: the online calls need the one thing they cannot have themselves, a way to say a wait out loud. It is handed
    // in here, once, because this is where the online side meets the GameServices that can speak.
    val services = LocalGameServices.current
    LaunchedEffect(services) {
        OnlineApi.say = { text -> services?.announceSpoken(text) }
    }

    // Patch 524: the voice call. Two things live here and nowhere else. The ring question is held for as long as he is signed in, on every page
    // including a match, because a call can arrive while he is playing - that is the whole of the "only while they are in the app" rule (OnlineCall).
    // And a call that starts ringing takes the screen unless he is in a match, where taking it away would cost him a ball: there the match screen
    // offers the call in its own menu instead, and says so out loud.
    var callReturn by remember { mutableStateOf<OPage>(OPage.Hub) }
    LaunchedEffect(signedIn) {
        val speak = services ?: return@LaunchedEffect
        OnlineCall.attach(speak, context)
        if (signedIn) OnlineCall.watchRings()
    }
    val callState = OnlineCall.state
    LaunchedEffect(callState) {
        if (callState == OnlineCall.State.RINGING_IN && page !is OPage.Match && page !is OPage.Call) {
            callReturn = page
            page = OPage.Call
        }
    }
    DisposableEffect(Unit) { onDispose { OnlineCall.shutdown() } }

    // Patch 236: the watcher stands down while a match is on screen. The match screen is already asking the server what the match is doing - twice a second while the ball is
    // being played - so nothing the watcher could say is news there, and its own poll every four and a half seconds was load the free server does not need. It starts again the
    // moment the player leaves the match.
    if (signedIn && page !is OPage.Match) {
        OnlineEventWatcher(speakResults = true, quietResultFor = lastMatchId) { e ->
            eventTick++
            if (e.kind == "match_found") {
                val id = e.data?.str("matchId")
                if (id != null && page !is OPage.Match) page = OPage.Match(id)
            }
            // Patch 541: somebody asked this player to play on his side. It is a question rather than a match, so it opens a page that says who is asking
            // and is joined by hand: nobody is put into somebody else's side by a notification.
            if (e.kind == "team_invite") {
                val id = e.data?.str("matchId")
                if (id != null && page !is OPage.Match && page !is OPage.Invite) page = OPage.Invite(id, e.from)
            }
        }
    }

    // Patch 621: an account that has not accepted the rules for the online part meets that page before anything else in here opens. The offline game is
    // not behind this: it needs no account and it is not reached through this screen.
    val gated: OPage = when {
        !signedIn || termsOk -> page
        page is OPage.Terms || page is OPage.Loading || page is OPage.ShowCode -> page
        else -> OPage.Terms
    }
    when (val current = gated) {
        is OPage.Loading -> LoadingPage(
            onReady = { activeId -> page = if (activeId != null) OPage.Match(activeId) else OPage.Hub },
            onSignedOut = {
                OnlineSession.clear()
                signedIn = false
                notice = "Please sign in again."
                page = OPage.Welcome
            },
            onExit = onExit
        )
        is OPage.Terms -> TermsPage(
            onAccept = { termsOk = true },
            onBack = onExit
        )
        is OPage.Welcome -> WelcomePage(
            notice = notice,
            onSignIn = { notice = ""; page = OPage.SignIn },
            onSignUp = { notice = ""; page = OPage.SignUp },
            onExit = onExit
        )
        is OPage.SignIn -> SignInPage(
            onBack = { page = OPage.Welcome },
            onForgot = { page = OPage.Recover },
            onDone = onSignedIn
        )
        is OPage.SignUp -> SignUpPage(onBack = { page = OPage.Welcome }, onDone = onSignedIn)
        is OPage.Recover -> RecoverPage(onBack = { page = OPage.SignIn }, onDone = onSignedIn)
        is OPage.ShowCode -> ShowCodePage(code = current.code, onContinue = { page = OPage.Hub })
        is OPage.Hub -> HubPage(
            notice = notice,
            eventTick = eventTick,
            onExit = onExit,
            onOpen = { next -> notice = ""; page = next },
            onSignOut = signOut
        )
        is OPage.Setup -> SetupPage(
            purpose = current.purpose,
            catalog = catalog,
            onNeedCatalog = { catalog = loadCatalog() },
            onBack = {
                page = when (val p = current.purpose) {
                    is Purpose.Challenge -> OPage.FriendMenu(p.username)
                    is Purpose.Accept -> OPage.Challenges
                    else -> OPage.Hub
                }
            },
            onMatch = { id -> page = OPage.Match(id) },
            onQueue = { page = OPage.Queue },
            onChallengeSent = { message -> notice = message; page = OPage.Friends }
        )
        is OPage.Queue -> QueuePage(
            onMatch = { id -> page = OPage.Match(id) },
            onCancel = { goHub("You left the queue.") },
            onPractice = { page = OPage.Setup(Purpose.Practice) }
        )
        is OPage.Friends -> FriendsPage(
            notice = notice,
            eventTick = eventTick,
            onBack = { goHub("") },
            onSearch = { notice = ""; page = OPage.Search },
            onFriend = { name -> notice = ""; page = OPage.FriendMenu(name) }
        )
        is OPage.Search -> SearchPage(onBack = { page = OPage.Friends })
        is OPage.FriendMenu -> FriendMenuPage(
            username = current.username,
            onBack = { page = OPage.Friends },
            onChallenge = { page = OPage.Setup(Purpose.Challenge(current.username)) },
            // Patch 524: Call, beside Send challenge, Remove and Block. It rings only while they have the game open, which the server answers.
            onCall = {
                callReturn = OPage.Friends
                page = OPage.Call
                OnlineCall.startCall(current.username)
            },
            // Patch 531: watch their match. The watch screen itself asks to join, so a friend whose match has just ended is told there rather than here.
            onWatch = { id -> page = OPage.Watch(id) },
            onChanged = { message -> notice = message; page = OPage.Friends }
        )
        is OPage.Call -> CallPage(onBack = { page = callReturn })
        is OPage.Challenges -> ChallengesPage(
            eventTick = eventTick,
            onBack = { goHub("") },
            onAccept = { id, from -> page = OPage.Setup(Purpose.Accept(id, from)) },
            onMatch = { id -> page = OPage.Match(id) }
        )
        is OPage.Leaderboard -> LeaderboardPage(onBack = { goHub("") })
        is OPage.Profile -> ProfilePage(onBack = { goHub("") })
        is OPage.Match -> OnlineMatchScreen(matchId = current.matchId, onLeave = { goHub("The match is over.") })
        // Patch 541: a captain's invitation to play on his side, answered here and then joined in the lobby.
        is OPage.Invite -> InvitePage(
            matchId = current.matchId,
            from = current.from,
            onJoined = { page = OPage.Match(current.matchId) },
            onNo = { goHub("") }
        )
        // Patch 531: somebody else's match, watched. Leaving it says nothing to the hub: no match of his has ended.
        is OPage.Watch -> WatchScreen(matchId = current.matchId, onLeave = { goHub("") })
        is OPage.Admin -> AdminFlow(onExit = { goHub("") })
        is OPage.Claim -> ClaimPage(onExit = { goHub("") })
        // Patch 394: the notices this player has been sent, and the way to hear one.
        is OPage.Notices -> NoticesPage(onBack = { goHub("") })
    }
}

// ---------------------------------------------------------------- loading, welcome, signing in

@Composable
private fun LoadingPage(onReady: (String?) -> Unit, onSignedOut: () -> Unit, onExit: () -> Unit) {
    val services = LocalGameServices.current
    var message by remember { mutableStateOf("Connecting to the online server. The first connection can take up to 20 seconds.") }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    BackHandler(onBack = onExit)
    LaunchedEffect(attempt) {
        failed = false
        message = "Connecting to the online server. The first connection can take up to 20 seconds."
        services?.announceSpoken(message)
        val res = OnlineApi.call("GET", "/api/match/active")
        if (res.ok) {
            onReady(res.json?.str("matchId"))
        } else if (res.status == 401) {
            onSignedOut()
        } else {
            failed = true
            message = res.message
            services?.announceSpoken(res.message)
        }
    }
    PageColumn {
        BackButton(onExit)
        Gap(16)
        PageHeading("Online play")
        Notice(message, error = failed)
        if (failed) ActionButton("Try again", emphasised = true) { attempt++ }
    }
}

@Composable
private fun WelcomePage(notice: String, onSignIn: () -> Unit, onSignUp: () -> Unit, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    PageColumn {
        BackButton(onExit)
        Gap(16)
        PageHeading("Online play")
        Text("Play other players over the internet: random matches, matches against your friends, a rating and a leaderboard.", style = MaterialTheme.typography.bodyLarge)
        // Patch 405: the address is for whoever runs the server, not for players. Signed out there is no account to ask the
        // server about, so this shows in the one case it helps: this phone's last account was the owner or an admin, and the
        // address from the game's file could not be reached. A player hears nothing here at all.
        val context = LocalContext.current
        ServerAddress.signInLine(context)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        Notice(notice)
        Gap(12)
        ActionButton("Sign in", emphasised = true, onClick = onSignIn)
        ActionButton("Create an account", onClick = onSignUp)
    }
}

@Composable
private fun SignInPage(onBack: () -> Unit, onForgot: () -> Unit, onDone: (String, String, String?) -> Unit) {
    val services = LocalGameServices.current
    // Patch 516: the page says which page it is when it opens. Nothing did before: the heading is a heading, so TalkBack
    // reads it when focus reaches it, but on arrival the focus is whatever TalkBack picks next, and the first two boxes
    // are called the same thing on both pages. The short pause lets TalkBack finish what it was saying, and the sentence
    // names the boxes too, so the shape of the page says which page it is even if the title is missed.
    LaunchedEffect(Unit) {
        delay(500)
        services?.announceSpoken("Sign in. Username, then password.")
    }
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val submit: () -> Unit = {
        if (!busy) {
            if (username.isBlank() || password.isEmpty()) {
                message = "Type your username and your password."
                services?.announceSpoken(message)
            } else {
                busy = true
                message = "Signing in. The first connection can take up to 20 seconds."
                scope.launch {
                    val res = OnlineApi.call("POST", "/api/login", mapOf("username" to username.trim(), "password" to password, "device" to android.os.Build.MODEL))
                    busy = false
                    val token = res.json?.str("token")
                    val name = res.json?.obj("user")?.str("username")
                    if (res.ok && token != null && name != null) {
                        onDone(token, name, null)
                    } else {
                        message = res.message
                        services?.announceSpoken(res.message)
                    }
                }
            }
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Sign in")
        Gap(8)
        TextEntry("Username", username, { username = it })
        // Patch 514: the name can be heard back before it is sent. A username is not a secret, so it is safe to say out loud,
        // and it is the only way a blind player can tell the name he typed from the name he meant.
        ActionButton("Read my username back to me") {
            val typed = username.trim()
            services?.announceSpoken(
                if (typed.isEmpty()) "The username box is empty."
                else "Username: " + typed + ". " + typed.length + " characters."
            )
        }
        TextEntry("Password", password, { password = it }, password = true, last = true, onDone = submit)
        Notice(message, error = !busy && message.isNotEmpty())
        ActionButton("Sign in", emphasised = true, enabled = !busy, onClick = submit)
        ActionButton("I forgot my password", onClick = onForgot)
    }
}

@Composable
private fun SignUpPage(onBack: () -> Unit, onDone: (String, String, String?) -> Unit) {
    // Patch 621: the rules for the online part, accepted here before the account is made, because the account is what lets a person send anything.
    val termsContext = LocalContext.current
    var agreed by remember { mutableStateOf(false) }
    val services = LocalGameServices.current
    // Patch 516: the same announcement on the page where an account is made, and this one names the third box, which is
    // the only thing that tells the two pages apart by ear.
    LaunchedEffect(Unit) {
        delay(500)
        services?.announceSpoken("Create an account. Username, password, then the password again.")
    }
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val submit: () -> Unit = {
        if (!busy) {
            val problem: String? = when {
                !agreed -> "Read and accept the rules for the online part before making an account."
                !USERNAME_RULE.matches(username.trim()) -> "The username must be 3 to 20 letters, numbers or underscores, and start with a letter."
                // Patch 516: the local checks run on the trimmed value, which is the value the server hashes. Before this, a
                // password that reached eight characters only by a trailing space passed here and was then refused by the
                // server with a different sentence, which reads as a contradiction to the player.
                password.trim().length < 8 -> "The password must be at least 8 characters."
                password.trim() != confirm.trim() -> "The two passwords are not the same."
                else -> null
            }
            if (problem != null) {
                message = problem
                services?.announceSpoken(problem)
            } else {
                busy = true
                message = "Creating your account. The first connection can take up to 20 seconds."
                scope.launch {
                    val res = OnlineApi.call("POST", "/api/register", mapOf("username" to username.trim(), "password" to password, "device" to android.os.Build.MODEL))
                    busy = false
                    val token = res.json?.str("token")
                    val code = res.json?.str("recoveryCode")
                    val name = res.json?.obj("user")?.str("username")
                    if (res.ok && token != null && code != null && name != null) {
                        Terms.accept(termsContext)
                        onDone(token, name, code)
                    } else {
                        message = res.message
                        services?.announceSpoken(res.message)
                    }
                }
            }
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Create an account")
        Text("Choose a username of 3 to 20 letters, numbers or underscores, starting with a letter, and a password of at least 8 characters. You will get a recovery code to write down.", style = MaterialTheme.typography.bodyLarge)
        Gap(8)
        TextEntry("Username", username, { username = it })
        // Patch 514: the same read-back on the page where the name is chosen, before it is sent.
        ActionButton("Read my username back to me") {
            val typed = username.trim()
            services?.announceSpoken(
                if (typed.isEmpty()) "The username box is empty."
                else "Username: " + typed + ". " + typed.length + " characters."
            )
        }
        TextEntry("Password", password, { password = it }, password = true)
        TextEntry("Type the password again", confirm, { confirm = it }, password = true, last = true, onDone = submit)
        TermsAgreeRow(agreed) { agreed = it }
        Notice(message, error = !busy && message.isNotEmpty())
        ActionButton("Create account", emphasised = true, enabled = !busy, onClick = submit)
    }
}

@Composable
private fun RecoverPage(onBack: () -> Unit, onDone: (String, String, String?) -> Unit) {
    val services = LocalGameServices.current
    LaunchedEffect(Unit) {
        delay(500)
        services?.announceSpoken("Reset your password. Username, recovery code, then new password.")
    }
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val submit: () -> Unit = {
        if (!busy) {
            val trimmedPassword = password.trim()
            if (username.isBlank() || code.isBlank() || trimmedPassword.length < 8) {
                message = "Type your username, your recovery code, and a new password of at least 8 characters."
                services?.announceSpoken(message)
            } else {
                busy = true
                message = "Checking your recovery code."
                scope.launch {
                    val res = OnlineApi.call(
                        "POST", "/api/recover",
                        mapOf("username" to username.trim(), "recoveryCode" to code.trim(), "newPassword" to trimmedPassword, "device" to android.os.Build.MODEL)
                    )
                    busy = false
                    val token = res.json?.str("token")
                    val newCode = res.json?.str("recoveryCode")
                    val name = res.json?.obj("user")?.str("username")
                    if (res.ok && token != null && newCode != null && name != null) {
                        onDone(token, name, newCode)
                    } else {
                        message = res.message
                        services?.announceSpoken(res.message)
                    }
                }
            }
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Reset your password")
        Text("Type your username, the recovery code you wrote down when you made the account, and a new password. You will get a new recovery code.", style = MaterialTheme.typography.bodyLarge)
        Gap(8)
        TextEntry("Username", username, { username = it })
        TextEntry("Recovery code", code, { code = it })
        TextEntry("New password", password, { password = it }, password = true, last = true, onDone = submit)
        Notice(message, error = !busy && message.isNotEmpty())
        ActionButton("Reset password", emphasised = true, enabled = !busy, onClick = submit)
    }
}

@Composable
private fun ShowCodePage(code: String, onContinue: () -> Unit) {
    val services = LocalGameServices.current
    val clipboard = LocalClipboardManager.current
    val spoken = remember(code) { code.map { if (it == '-') "dash" else it.toString() }.joinToString(", ") }
    var copied by remember { mutableStateOf("") }
    // The code is shown once: going back is not allowed until the player says it is written down.
    BackHandler { }
    LaunchedEffect(code) {
        delay(500)
        services?.announceSpoken("Your recovery code is $spoken. Write it down now. It will not be shown again.")
    }
    PageColumn {
        PageHeading("Write down your recovery code")
        Gap(8)
        Text(
            "If you forget your password, this code is the only way back into your account. Write it down and keep it safe. It will not be shown again.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap(12)
        Text(
            text = code,
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.semantics { contentDescription = "Recovery code: $spoken" }
        )
        Gap(12)
        ActionButton("Hear the code again") { services?.announceSpoken("Your recovery code is $spoken.") }
        ActionButton("Copy the code") {
            clipboard.setText(AnnotatedString(code))
            copied = "The code is copied."
        }
        Notice(copied)
        ActionButton("I have written it down. Continue", emphasised = true, onClick = onContinue)
    }
}

// ---------------------------------------------------------------- the menu

@Composable
private fun HubPage(notice: String, eventTick: Int, onExit: () -> Unit, onOpen: (OPage) -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf("") }
    var activeId by remember { mutableStateOf<String?>(null) }
    // Patch 372: whether this account is the server's admin, which is the only thing that puts the admin entry on the hub.
    var isAdmin by remember { mutableStateOf(false) }
    // Patch 376: whether the server already has an admin. Null until /api/me has answered, and the way in is offered only
    // when the server has said there is none, so it goes away for everyone the moment the code is used.
    var adminExists by remember { mutableStateOf<Boolean?>(null) }
    // Patch 394: how many notices this player has not read. The same request that fills the notices screen fills this, so the
    // number on this button and the number at the top of that screen cannot disagree.
    var unreadNotices by remember { mutableStateOf(0) }
    BackHandler(onBack = onExit)
    LaunchedEffect(eventTick) {
        val profile = OnlineApi.call("GET", "/api/profile")
        val p = profile.json?.obj("profile")
        if (profile.ok && p != null) {
            val rank = p.int("rank") ?: 0
            summary = "Signed in as ${p.str("username")}. Rating ${p.int("rating")}" +
                (if (rank > 0) ", rank $rank" else ", not ranked yet") + ". ${p.int("wins")} wins, ${p.int("losses")} losses."
        }
        val active = OnlineApi.call("GET", "/api/match/active")
        activeId = active.json?.str("matchId")
        val me = OnlineApi.call("GET", "/api/me")
        isAdmin = me.json?.bool("isAdmin") == true
        // Patch 405: the same answer decides whether this phone counts as an operator's for the welcome screen's
        // address line, and it is written every time, so an ordinary account signing in here clears it.
        ServerAddress.rememberOperator(context, isAdmin)
        adminExists = me.json?.bool("adminExists")
        val notices = OnlineApi.call("GET", "/api/notices")
        unreadNotices = notices.json?.int("unread") ?: 0
    }
    PageColumn {
        BackButton(onExit)
        Gap(16)
        PageHeading("Online play")
        Notice(notice)
        if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodyLarge)
        // Patch 405: only the owner and admins hear which server is in use. A normal player hears nothing here, not even when
        // the built-in address has taken over; the fallback itself works exactly as it did.
        ServerAddress.inUseLineFor(isAdmin)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        Gap(12)
        val resumeId = activeId
        if (resumeId != null) ActionButton("Return to your match", emphasised = true) { onOpen(OPage.Match(resumeId)) }
        ActionButton("Play a random match", emphasised = resumeId == null) { onOpen(OPage.Setup(Purpose.Queue)) }
        ActionButton("Practice against the computer") { onOpen(OPage.Setup(Purpose.Practice)) }
        ActionButton("Friends") { onOpen(OPage.Friends) }
        ActionButton("Challenges") { onOpen(OPage.Challenges) }
        ActionButton("Leaderboard") { onOpen(OPage.Leaderboard) }
        ActionButton("My profile") { onOpen(OPage.Profile) }
        ActionButton(if (unreadNotices > 0) "Notices, " + unreadNotices + " new" else "Notices") { onOpen(OPage.Notices) }
        if (isAdmin) ActionButton("Admin") { onOpen(OPage.Admin) }
        if (adminExists == false) ActionButton("Enter a server code") { onOpen(OPage.Claim) }
        ActionButton("Sign out", onClick = onSignOut)
    }
}

// ---------------------------------------------------------------- choosing a format, a ground, a team and an eleven

/**
 * Patch 662: the steps a player goes through before his online match is made, in the ordinary game's order: format, ground, team, playing eleven.
 *
 * Each step is the screen the ordinary game already uses for that question - the same ground picker (ui/setup/StadiumSelectionScreen) and the same Playing XI
 * screen (ui/setup/PlayingXIScreen) - so a player working by ear hears the same options, in the same order, in an online match as in a match against the
 * computer. Nothing here is a second version of either screen.
 */
private enum class SetupStep { FORMAT, GROUND, TEAM, XI, SENDING }

@Composable
private fun SetupPage(
    purpose: Purpose,
    catalog: Catalog?,
    onNeedCatalog: suspend () -> Unit,
    onBack: () -> Unit,
    onMatch: (String) -> Unit,
    onQueue: () -> Unit,
    onChallengeSent: (String) -> Unit
) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    val needsFormat = purpose !is Purpose.Accept
    var step by remember { mutableStateOf(if (needsFormat) SetupStep.FORMAT else SetupStep.GROUND) }
    var format by remember { mutableStateOf<String?>(null) }
    // Patch 662: the ground he picked, the team he picked, and the eleven he confirmed on the ordinary Playing XI screen.
    var ground by remember { mutableStateOf<Stadium?>(null) }
    var team by remember { mutableStateOf<Choice?>(null) }
    var eleven by remember { mutableStateOf<Team?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val heading = when (purpose) {
        is Purpose.Queue -> "Random match"
        is Purpose.Practice -> "Practice against the computer"
        is Purpose.Challenge -> "Challenge ${purpose.username}"
        is Purpose.Accept -> "Accept ${purpose.from}'s challenge"
    }
    // Back goes to the step before this one, and off the flow from the first: the same order the ordinary pre-match screens go back in.
    val back: () -> Unit = {
        when (step) {
            SetupStep.FORMAT -> onBack()
            SetupStep.GROUND -> if (needsFormat) step = SetupStep.FORMAT else onBack()
            SetupStep.TEAM -> step = SetupStep.GROUND
            SetupStep.XI -> step = SetupStep.TEAM
            SetupStep.SENDING -> step = SetupStep.XI
        }
    }
    BackHandler(onBack = back)
    LaunchedEffect(catalog) {
        if (catalog == null) onNeedCatalog()
    }

    /**
     * Patch 662: makes the match, with what he picked. The ground and the eleven go with the request that makes it, because the match does not exist until this
     * answers: his eleven is the side he plays, and his ground is one of the two the server tosses a coin between.
     */
    val send: (Choice, Team?) -> Unit = send@{ picked, squad ->
        if (busy) return@send
        busy = true
        message = "Starting. The first connection can take up to 20 seconds."
        scope.launch {
            val body = LinkedHashMap<String, Any?>()
            if (needsFormat) body["format"] = format
            body["teamId"] = picked.key
            ground?.let { body["stadiumId"] = it.id }
            squad?.let { xi ->
                // Patch 663: the eleven goes as the players' names. A player's id is a fresh UUID made when this phone builds its squads, so the server has
                // never seen it and every ordinary eleven was refused; a name is what both sides hold for the same player.
                body["xiNames"] = xi.players.map { it.name }
                xi.captainId?.let { id -> xi.players.firstOrNull { it.id == id }?.let { body["captainName"] = it.name } }
                xi.viceCaptainId?.let { id -> xi.players.firstOrNull { it.id == id }?.let { body["viceCaptainName"] = it.name } }
                xi.wicketkeeperId?.let { id -> xi.players.firstOrNull { it.id == id }?.let { body["wicketkeeperName"] = it.name } }
            }
            val res = when (purpose) {
                is Purpose.Queue -> OnlineApi.call("POST", "/api/match/queue", body)
                // Patch 264: the difficulty he set on this phone, so a practice match against the computer is played at his level. The server reads EASY, MEDIUM, HARD or
                // HARDEST and treats anything else as MEDIUM, which is what every practice match played before this patch. Patch 263 on the server is the other half.
                is Purpose.Practice -> {
                    body["difficulty"] = services?.settings?.difficulty?.name
                    OnlineApi.call("POST", "/api/match/practice", body)
                }
                is Purpose.Challenge -> {
                    body["username"] = purpose.username
                    OnlineApi.call("POST", "/api/match/challenge", body)
                }
                is Purpose.Accept -> {
                    body["challengeId"] = purpose.challengeId
                    OnlineApi.call("POST", "/api/match/challenge/accept", body)
                }
            }
            busy = false
            val matchId = res.json?.str("matchId")
            if (res.ok) {
                when (purpose) {
                    is Purpose.Queue -> if (matchId != null) onMatch(matchId) else onQueue()
                    is Purpose.Practice, is Purpose.Accept -> if (matchId != null) onMatch(matchId)
                    is Purpose.Challenge -> onChallengeSent(res.message)
                }
            } else if (res.error == "already_in_match" && matchId != null) {
                onMatch(matchId)
            } else {
                // Patch 662: the refusal stays on the screen with the words the server used, and there is a way back to the eleven, so a side that could not be
                // made does not leave him on a page with nothing on it.
                message = res.message
                services?.announceSpoken(res.message)
                step = SetupStep.SENDING
            }
        }
    }

    // A team he has picked, from this phone's own copy of the squads: the ordinary Playing XI screen needs the players, not just the name.
    val chosenTeam = team
    val squadTeam = remember(chosenTeam) { chosenTeam?.let { CricketData.getTeamById(it.key) } }
    // Picking a team goes on to the eleven. A team this phone does not hold (which an older build of the game could not be) goes straight on, and the server
    // picks that side's eleven itself, exactly as it did before this patch.
    val pickTeam: (Choice) -> Unit = { picked ->
        if (!busy) {
            team = picked
            if (CricketData.getTeamById(picked.key) != null) {
                step = SetupStep.XI
            } else {
                step = SetupStep.SENDING
                send(picked, null)
            }
        }
    }

    if (step == SetupStep.GROUND) {
        // The ordinary game's own ground picker, unchanged: a country, then the grounds in it.
        StadiumSelectionScreen(
            onStadiumSelected = { picked ->
                ground = picked
                step = SetupStep.TEAM
            },
            onBack = { if (needsFormat) step = SetupStep.FORMAT else onBack() }
        )
    } else if (step == SetupStep.XI && chosenTeam != null && squadTeam != null) {
        // The ordinary game's own Playing XI screen, unchanged: the squad under its headings, Auto-pick, last match's XI, then captain, vice-captain and
        // wicketkeeper, in that order, with the same words.
        PlayingXIScreen(
            userTeam = squadTeam,
            onXIConfirmed = { confirmed ->
                eleven = confirmed
                step = SetupStep.SENDING
                send(chosenTeam, confirmed)
            },
            onBack = { step = SetupStep.TEAM }
        )
    } else {
        PageColumn {
            BackButton(back)
            Gap(16)
            PageHeading(heading)
            Gap(8)
            if (step == SetupStep.SENDING) {
                Notice(if (message.isEmpty()) "Starting your match." else message, error = message.isNotEmpty() && !busy)
                Gap(8)
                if (busy) {
                    Text(
                        "Waiting for the server. The first connection can take up to 20 seconds.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                } else {
                    ActionButton("Try again", emphasised = true) { chosenTeam?.let { send(it, eleven) } }
                    ActionButton("Choose your eleven again") { step = SetupStep.XI }
                    ActionButton("Choose a different team") { step = SetupStep.TEAM }
                }
            } else if (catalog == null) {
                Notice("Loading the teams and formats. The first connection can take up to 20 seconds.")
            } else if (step == SetupStep.FORMAT) {
                Text("Choose the format.", style = MaterialTheme.typography.titleMedium)
                Gap(8)
                // A ground already picked stays picked, so going back for a different format does not ask for it twice.
                for (f in catalog.formats) ActionButton(f.name) {
                    format = f.key
                    step = if (ground == null) SetupStep.GROUND else SetupStep.TEAM
                }
            } else {
                Text(
                    if (needsFormat) "Choose your team." else "Choose your team. You must pick a different team from ${(purpose as Purpose.Accept).from}'s.",
                    style = MaterialTheme.typography.titleMedium
                )
                Gap(8)
                Notice(message, error = !busy && message.isNotEmpty())
                // Patch 662: the ground he picked, said here so it is not a fact he has to remember across two screens.
                ground?.let { picked ->
                    Text(
                        "Your ground: " + picked.name + ". If your opponent picks a ground too, the server tosses a coin between the two.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Gap(8)
                }
                if (needsFormat) ActionButton("Choose a different format", enabled = !busy) { step = SetupStep.FORMAT }
                for (t in catalog.teams) ActionButton(t.name, enabled = !busy) { pickTeam(t) }
            }
        }
    }
}

// ---------------------------------------------------------------- waiting for a random opponent

@Composable
private fun QueuePage(onMatch: (String) -> Unit, onCancel: () -> Unit, onPractice: () -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var waited by remember { mutableStateOf(0L) }
    var message by remember { mutableStateOf("Looking for an opponent. This can take a while if nobody else is online.") }
    // Patch 238: where he stands in the queue and, when the server is full, why nobody has joined him yet - the server's own sentence, shown and said once when it changes.
    var note by remember { mutableStateOf("") }
    val cancel: () -> Unit = {
        scope.launch {
            OnlineApi.call("POST", "/api/match/queue/cancel", emptyMap(), 15_000)
            onCancel()
        }
    }
    BackHandler(onBack = cancel)
    LaunchedEffect(Unit) {
        services?.announceSpoken(message)
        var lastSpoken = 0L
        while (true) {
            val res = OnlineApi.call("GET", "/api/match/queue")
            val json = res.json
            if (res.ok && json != null) {
                val matchId = json.str("matchId")
                if (matchId != null) {
                    onMatch(matchId)
                    return@LaunchedEffect
                }
                waited = json.long("waitedSeconds") ?: waited
                val fresh = json.str("note") ?: ""
                if (fresh.isNotEmpty() && fresh != note) {
                    note = fresh
                    services?.announceSpoken(fresh)
                }
                if (json.bool("inQueue") == false) {
                    message = "You are no longer in the queue."
                    return@LaunchedEffect
                }
                if (waited - lastSpoken >= 20) {
                    lastSpoken = waited
                    message = "Still searching. $waited seconds."
                    services?.announceSpoken(message)
                }
            }
            delay(2000)
        }
    }
    PageColumn {
        PageHeading("Looking for an opponent")
        Gap(8)
        Notice(message)
        // Patch 238: where he stands, in the server's words, right under the heading.
        if (note.isNotEmpty()) {
            Text(note, style = MaterialTheme.typography.bodyLarge)
        }
        Text("Waited $waited seconds.", style = MaterialTheme.typography.bodyLarge)
        Gap(12)
        if (waited >= 40) {
            Text("Nobody has joined yet. You can keep waiting, or play against the computer instead.", style = MaterialTheme.typography.bodyLarge)
            Gap(8)
            ActionButton("Play the computer instead", emphasised = true) {
                scope.launch {
                    OnlineApi.call("POST", "/api/match/queue/cancel", emptyMap(), 15_000)
                    onPractice()
                }
            }
        }
        ActionButton("Stop searching", onClick = cancel)
    }
}

// ---------------------------------------------------------------- leaderboard and profile

@Composable
private fun LeaderboardPage(onBack: () -> Unit) {
    var rows by remember { mutableStateOf<List<String>?>(null) }
    var mine by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) {
        val res = OnlineApi.call("GET", "/api/leaderboard?limit=30")
        val json = res.json
        if (res.ok && json != null) {
            rows = json.arr("players").objects().map { p ->
                "${p.int("rank")}. ${p.str("username")}, rating ${p.int("rating")}, ${p.int("wins")} wins, ${p.int("losses")} losses, ${p.int("ties")} ties"
            }
        } else {
            failure = res.message
        }
        val me = OnlineApi.call("GET", "/api/profile").json?.obj("profile")
        if (me != null) {
            val rank = me.int("rank") ?: 0
            mine = "You: rating ${me.int("rating")}, " + (if (rank > 0) "rank $rank" else "not ranked yet. Play a rated match against another player to be ranked.")
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("Leaderboard")
        Gap(8)
        Notice(mine)
        Notice(failure, error = true)
        val list = rows
        if (list == null && failure.isEmpty()) Notice("Loading.")
        if (list != null && list.isEmpty()) Text("Nobody is ranked yet. Ratings change in rated matches between two players.", style = MaterialTheme.typography.bodyLarge)
        if (list != null) {
            for (line in list) {
                Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s8))
            }
        }
    }
}

@Composable
private fun ProfilePage(onBack: () -> Unit) {
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var failure by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) {
        val res = OnlineApi.call("GET", "/api/profile")
        val p = res.json?.obj("profile")
        if (res.ok && p != null) {
            val rank = p.int("rank") ?: 0
            lines = listOf(
                "Username: ${p.str("username")}",
                "Rating: ${p.int("rating")}",
                if (rank > 0) "Rank: $rank" else "Rank: not ranked yet",
                "Rated matches played: ${p.int("matches")}",
                "Wins: ${p.int("wins")}",
                "Losses: ${p.int("losses")}",
                "Ties: ${p.int("ties")}"
            )
        } else {
            failure = res.message
        }
    }
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("My profile")
        Gap(8)
        Notice(failure, error = true)
        if (lines.isEmpty() && failure.isEmpty()) Notice("Loading.")
        for (line in lines) Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s8))
    }
}
