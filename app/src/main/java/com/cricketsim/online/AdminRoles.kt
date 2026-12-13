package com.cricketsim.online

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/**
 * Patch 377: three levels, and the screens that show them.
 *
 * The owner is one account: every power, always, and the only one who can hand ownership on. An admin is a set of powers
 * and nothing more, chosen by the owner. Everyone else is an ordinary player. The server checks the specific power on every
 * endpoint, so a button that is not shown is not the guard: these screens only stop him being offered things that would be
 * refused.
 */

/** Who is looking: whether this account is the owner, and which powers it holds. */
internal class AdminMe(val isOwner: Boolean, val powers: Set<String>) {
    fun can(power: String): Boolean = isOwner || power in powers
}

/** The six powers in the order the screens show them. */
private val POWER_ORDER = listOf("ban", "end_match", "clear_queue", "maintenance", "read", "make_admin")

private fun powerWords(power: String): String = when (power) {
    "ban" -> "Block and unblock accounts"
    "end_match" -> "End a match that is being played"
    "clear_queue" -> "Clear the queue"
    "maintenance" -> "Turn maintenance on and off"
    "read" -> "Read the trail and the flags"
    "make_admin" -> "Make other people admins"
    else -> power
}

/** One account, seen by an admin: what it is, and what can be done to it. */
@Composable
internal fun AdminAccountPage(account: AdminAccount, me: AdminMe, onBack: () -> Unit) {
    var blocking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var handing by remember { mutableStateOf(false) }

    if (blocking) { AdminBanPage(account = account, onBack = { blocking = false }); return }
    if (editing) { AdminPowersPage(account = account, me = me, onBack = { editing = false }); return }
    if (handing) { AdminOwnerPage(account = account, onBack = { handing = false }); return }

    AdminFrame(account.username, onBack) {
        var facts = "Rating " + account.rating + ", " + account.matches + " matches"
        if (account.banned) facts = facts + ", blocked"
        if (account.owner) facts = facts + ", the owner of the server"
        else if (account.admin) facts = facts + ", an admin"
        Text(facts + ".", style = MaterialTheme.typography.bodyLarge)
        if (account.admin && !account.owner) {
            if (account.powers.isEmpty()) {
                Text("He can do nothing in the admin section yet.", style = MaterialTheme.typography.bodyLarge)
            } else {
                var line = "He can "
                var first = true
                for (p in POWER_ORDER) {
                    if (p in account.powers) {
                        line = line + (if (first) "" else ", ") + powerWords(p).lowercase()
                        first = false
                    }
                }
                Text(line + ".", style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (account.owner) Text("The owner has every power, and cannot be changed from here.", style = MaterialTheme.typography.bodyLarge)
        Gap()
        if (me.can("ban") && !account.owner) {
            ActionButton(if (account.banned) "Unblock this account" else "Block this account") { blocking = true }
        }
        if (me.can("make_admin") && !account.owner) {
            ActionButton(if (account.admin) "Change what this admin may do" else "Make this account an admin") { editing = true }
        }
        if (me.isOwner && account.admin && !account.owner) {
            ActionButton("Hand over ownership") { handing = true }
        }
        if (!me.can("ban") && !me.can("make_admin") && !me.isOwner) {
            Text("Your account can see this list but not change it.", style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Choosing what one admin may do. Nothing changes until the account's name is typed and the button is pressed. */
@Composable
internal fun AdminPowersPage(account: AdminAccount, me: AdminMe, onBack: () -> Unit) {
    var chosen by remember { mutableStateOf(account.powers) }
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = typed.trim().equals(account.username, ignoreCase = true)

    val save: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/role",
                    mapOf(
                        "userId" to account.id,
                        "admin" to true,
                        "confirm" to typed.trim(),
                        "powers" to POWER_ORDER.filter { it in chosen }.joinToString(",")
                    )
                )
                message = r.message
                busy = false
            }
        }
    }
    val remove: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/role",
                    mapOf("userId" to account.id, "admin" to false, "confirm" to typed.trim(), "powers" to "")
                )
                message = r.message
                busy = false
            }
        }
    }

    AdminFrame(if (account.admin) "What " + account.username + " may do" else "Make " + account.username + " an admin", onBack) {
        Text("Press a power to turn it on or off for this account. Nothing changes until you save.", style = MaterialTheme.typography.bodyLarge)
        for (p in POWER_ORDER) {
            val has = p in chosen
            ActionButton(
                text = powerWords(p) + (if (has) ". Allowed." else ". Not allowed."),
                onClick = { chosen = if (has) chosen - p else chosen + p }
            )
        }
        if (!me.isOwner) {
            Text("Only the owner can give a power he does not hold himself, and only the owner can give this one away.", style = MaterialTheme.typography.bodyLarge)
        }
        Gap()
        TextEntry("Type the account's name to confirm", typed, { typed = it }, last = true, onDone = save)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = false)
        ActionButton(
            text = if (busy) "Working" else if (account.admin) "Save these powers" else "Make this account an admin",
            emphasised = true,
            enabled = ready && !busy,
            onClick = save
        )
        if (account.admin) {
            Gap()
            ActionButton(
                text = if (busy) "Working" else "Remove this account as an admin",
                enabled = ready && !busy,
                onClick = remove
            )
        }
    }
}

/** Handing the server over. Two things typed: the account's name, and the word OWNER. */
@Composable
internal fun AdminOwnerPage(account: AdminAccount, onBack: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = typed.trim().equals(account.username, ignoreCase = true) && word.trim().equals("OWNER", ignoreCase = true)

    val submit: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/owner",
                    mapOf("userId" to account.id, "confirm" to typed.trim(), "word" to word.trim())
                )
                message = r.message
                busy = false
            }
        }
    }

    AdminFrame("Hand over ownership", onBack) {
        Text(
            "This makes " + account.username + " the owner of the server, with every power. Your own account becomes an " +
                "ordinary admin with every power except this one: you will not be able to make admins or hand ownership " +
                "on again. There is one owner at a time. Type the account's name and the word OWNER to confirm.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        TextEntry("Account name", typed, { typed = it })
        TextEntry("Type OWNER", word, { word = it }, last = true, onDone = submit)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = false)
        ActionButton(
            text = if (busy) "Working" else "Make " + account.username + " the owner",
            emphasised = true,
            enabled = ready && !busy,
            onClick = submit
        )
    }
}
