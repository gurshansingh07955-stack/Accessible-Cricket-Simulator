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
import androidx.compose.runtime.LaunchedEffect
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
 * Patch 372: the admin section, first part. The way in, the overview, the accounts, and blocking one.
 *
 * Everything here is plain text and buttons: a heading, a line, a text field, an action. Nothing needs a gesture he cannot
 * make, nothing is timed, and every list is read out as it is focused. The actions that can cut a game off come in the next
 * patch, each with the word he has to type before it will go.
 */

/** One account, as the list shows it. */
internal class AdminAccount(
    val id: Long,
    val username: String,
    val rating: Int,
    val matches: Int,
    val banned: Boolean,
    val admin: Boolean,
    val owner: Boolean,
    val powers: Set<String>
)

/** The frame every admin screen sits in: a way back, a heading, and whatever the screen is. */
@Composable
internal fun AdminFrame(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    // Patch 400: the system back button, on every admin page at once.
    //
    // Every other page in the game registers a BackHandler for itself; the admin pages never did, and none of them is one of
    // MainActivity's screens, so the press fell through to whatever was above and left online play altogether. Putting it in
    // the frame means the home, the accounts, an account's page, the powers page, matches, the queue, maintenance, flags, the
    // trail, the notices list, the compose screen and the server-code page all get it from one line, and a page added later
    // cannot forget it.
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.s16)) {
        ActionButton("Back", onClick = onBack)
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Gap(12)
        content()
    }
}

/**
 * Entering the server code. Reachable from the hub by anybody signed in, because until the code is used there is no admin
 * to reach this section with. The server refuses a second claim and says so in words.
 */
@Composable
internal fun ClaimPage(onExit: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val submit: () -> Unit = {
        if (!busy && code.isNotBlank()) {
            busy = true
            scope.launch {
                val r = OnlineApi.call("POST", "/api/admin/claim", mapOf("code" to code.trim()))
                message = if (r.ok) "This account is now the server's admin." else r.message
                done = r.ok
                busy = false
            }
        }
    }
    AdminFrame("Enter a server code", onExit) {
        Text(
            "The code is the value of ADMIN_CODE in the server's settings, or the line the server prints when it starts " +
                "without one. Typing it here makes this account the server's admin, once, and the code stops working.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        TextEntry("Server code", code, { code = it }, last = true, onDone = submit)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = !done)
        ActionButton(
            text = if (busy) "Checking" else "Use this code",
            emphasised = true,
            enabled = !busy && code.isNotBlank(),
            onClick = submit
        )
    }
}

/** The admin section: the overview, and the way to the accounts. */
@Composable
internal fun AdminFlow(onExit: () -> Unit) {
    var screen by remember { mutableStateOf("home") }
    // Patch 377: who is looking and what he may do, read once when the section opens. The server checks all of it again.
    var me by remember { mutableStateOf(AdminMe(false, emptySet())) }
    LaunchedEffect(Unit) {
        val r = OnlineApi.call("GET", "/api/me")
        val json = r.json
        if (json != null) {
            val powers = (json.arr("powers")?.map { it.asString } ?: emptyList()).toSet()
            me = AdminMe(isOwner = json.bool("isOwner") == true, powers = powers)
        }
    }
    when (screen) {
        "accounts" -> AdminAccountsPage(onBack = { screen = "home" }, me = me)
        "matches" -> AdminMatchesPage(onBack = { screen = "home" })
        "queue" -> AdminQueuePage(onBack = { screen = "home" })
        "maintenance" -> AdminMaintenancePage(onBack = { screen = "home" })
        "flags" -> AdminFlagsPage(onBack = { screen = "home" })
        "trail" -> AdminTrailPage(onBack = { screen = "home" })
        // Patch 537: the reports players and watchers send, beside the trail and the flags.
        "reports" -> AdminReportsPage(onBack = { screen = "home" }, me = me)
        // Patch 393: notices, the one place the admin talks to everybody at once.
        "notices" -> AdminNoticesPage(onBack = { screen = "home" })
        else -> AdminHomePage(onBack = onExit, me = me, onGo = { screen = it })
    }
}

@Composable
private fun AdminHomePage(onBack: () -> Unit, me: AdminMe, onGo: (String) -> Unit) {
    var lines by remember { mutableStateOf(listOf<String>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/overview")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            lines = listOf()
            return@LaunchedEffect
        }
        val health = json.obj("health")
        val out = ArrayList<String>()
        out.add("The server is running.")
        val uptime = health?.long("uptimeSeconds") ?: 0L
        out.add("Up for " + (uptime / 3600) + " hours and " + ((uptime % 3600) / 60) + " minutes.")
        out.add("Using " + (health?.long("usedMemoryMb") ?: 0L) + " of " + (health?.long("maxMemoryMb") ?: 0L) + " megabytes.")
        val accounts = json.long("accounts") ?: -1L
        val banned = json.long("banned") ?: -1L
        out.add(if (accounts < 0) "The database could not say how many accounts there are." else "Accounts: " + accounts + ", of them " + banned + " blocked.")
        out.add("Matches being played now: " + (json.long("liveMatches") ?: 0L) + ".")
        val queue = json.long("queue") ?: 0L
        out.add(if (queue == 0L) "Nobody is waiting in the queue." else "Players waiting in the queue: " + queue + ".")
        val maintState = json.obj("maintenance")
        val maint = maintState?.bool("on") == true
        out.add(
            if (maint) "The server is in maintenance for another " + (maintState?.int("minutesLeft") ?: 0) + " minutes."
            else "The server is serving everyone."
        )
        lines = out
    }
    AdminFrame("Admin", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        for (line in lines) Text(line, style = MaterialTheme.typography.bodyLarge)
        Gap()
        ActionButton("Accounts", emphasised = true, onClick = { onGo("accounts") })
        if (me.can("end_match")) ActionButton("Matches", onClick = { onGo("matches") })
        if (me.can("clear_queue")) ActionButton("The queue", onClick = { onGo("queue") })
        if (me.can("maintenance")) ActionButton("Maintenance", onClick = { onGo("maintenance") })
        if (me.can("read")) ActionButton("Flags", onClick = { onGo("flags") })
        if (me.can("read")) ActionButton("What has been done", onClick = { onGo("trail") })
        if (me.can("read")) ActionButton("Reports", onClick = { onGo("reports") })
        if (me.can("notices")) ActionButton("Notices", onClick = { onGo("notices") })
        ActionButton("Read it again", onClick = { tick++ })
    }
}

@Composable
private fun AdminAccountsPage(onBack: () -> Unit, me: AdminMe) {
    var query by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(listOf<AdminAccount>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var asking by remember { mutableStateOf<AdminAccount?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick, query) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/accounts?q=" + java.net.URLEncoder.encode(query, "UTF-8") + "&limit=25")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            rows = listOf()
            return@LaunchedEffect
        }
        val list = ArrayList<AdminAccount>()
        for (item in json.arr("accounts").objects()) {
            list.add(
                AdminAccount(
                    id = item.long("id") ?: 0L,
                    username = item.str("username") ?: "",
                    rating = item.int("rating") ?: 0,
                    matches = item.int("matches") ?: 0,
                    banned = item.bool("banned") == true,
                    admin = item.bool("isAdmin") == true,
                    owner = item.bool("isOwner") == true,
                    powers = (item.str("powers") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                )
            )
        }
        rows = list
    }

    val target = asking
    if (target != null) {
        AdminAccountPage(
            account = target,
            me = me,
            onBack = { asking = null; tick++ }
        )
        return
    }

    AdminFrame("Accounts", onBack) {
        TextEntry("Search by name", query, { query = it }, last = true, onDone = { tick++ })
        Gap()
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (rows.isEmpty() && problem.isEmpty()) Notice("No accounts to show.")
        for (row in rows) {
            var words = row.username + ", rating " + row.rating + ", " + row.matches + " matches"
            if (row.banned) words = words + ", blocked"
            if (row.owner) words = words + ", the owner" else if (row.admin) words = words + ", an admin"
            ActionButton(words) { asking = row }
        }
    }
}

/** Blocking or unblocking one account. The server will not act until the account's own name is typed here. */
@Composable
internal fun AdminBanPage(account: AdminAccount, onBack: () -> Unit) {
    val wanted = !account.banned
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = typed.trim().equals(account.username, ignoreCase = true)
    val submit: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/ban",
                    mapOf(
                        "userId" to account.id,
                        "banned" to wanted,
                        "reason" to if (wanted) "Blocked from the admin screen." else "Unblocked from the admin screen.",
                        "confirm" to typed.trim()
                    )
                )
                message = r.message
                busy = false
            }
        }
    }
    AdminFrame(if (wanted) "Block " + account.username else "Unblock " + account.username, onBack) {
        Text(
            if (wanted) "This stops " + account.username + " signing in and stops any match he is in from answering. Type the account's name to confirm."
            else "This lets " + account.username + " sign in again. Type the account's name to confirm.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        TextEntry("Account name", typed, { typed = it }, last = true, onDone = submit)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = false)
        ActionButton(
            text = if (busy) "Working" else if (wanted) "Block this account" else "Unblock this account",
            emphasised = true,
            enabled = ready && !busy,
            onClick = submit
        )
    }
}
