package com.cricketsim.online

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/**
 * Patch 537: the reports, where the owner reads them.
 *
 * Play's rule is that a game with chat must let a player report somebody; that rule is only met if the report reaches a
 * person who can act on it. This is the place it reaches: newest first, each one showing who reported whom, why, and the
 * words themselves, which the server copied out of the match when the report was made rather than trusting the reporter
 * to have quoted them.
 *
 * Blocking sits beside it, and it is the ban screen that already exists rather than a second way to block: the account is
 * looked up by name so the button says what it will really do ("Block" or "Unblock") rather than guessing. Marking a report
 * handled is bookkeeping only; it changes nothing about the account.
 */

/** One report, as the list shows it. */
internal class AdminReport(
    val id: Long,
    val reporter: String,
    val reportedId: Long,
    val reported: String,
    val matchId: String,
    val room: String,
    val kind: String,
    val text: String,
    val seconds: Int,
    val reason: String,
    val handled: Boolean,
    val at: String
)

/** The five reasons in the words the owner reads, the same five the person reporting was offered. */
internal fun reportReasonWords(code: String): String = when (code) {
    "abuse" -> "Insults or abuse"
    "threats" -> "Threats or frightening words"
    "sexual" -> "Sexual words or suggestions"
    "spam" -> "Spam or advertising"
    else -> "Something else"
}

/** A time as the server sends it (UTC, ISO), said in this phone's own time: "21 December 2026 at 14:05". */
internal fun reportWhen(iso: String): String {
    if (iso.length < 19) return iso
    return try {
        val incoming = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ENGLISH)
        incoming.timeZone = java.util.TimeZone.getTimeZone("UTC")
        val moment = incoming.parse(iso.substring(0, 19)) ?: return iso
        java.text.SimpleDateFormat("d MMMM yyyy 'at' HH:mm", java.util.Locale.ENGLISH).format(moment)
    } catch (e: Exception) {
        iso
    }
}

/** The reports, and the three lists he can look at: waiting, dealt with, or all of them. */
@Composable
internal fun AdminReportsPage(onBack: () -> Unit, me: AdminMe) {
    var which by remember { mutableStateOf("open") }
    var rows by remember { mutableStateOf(listOf<AdminReport>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var opened by remember { mutableStateOf<AdminReport?>(null) }

    LaunchedEffect(tick, which) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/reports?handled=" + which + "&limit=30")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            rows = listOf()
            return@LaunchedEffect
        }
        val list = ArrayList<AdminReport>()
        for (item in json.arr("reports").objects()) {
            list.add(
                AdminReport(
                    id = item.long("id") ?: 0L,
                    reporter = item.str("reporter") ?: "",
                    reportedId = item.long("reportedId") ?: 0L,
                    reported = item.str("reported") ?: "",
                    matchId = item.str("matchId") ?: "",
                    room = item.str("room") ?: "",
                    kind = item.str("kind") ?: "person",
                    text = item.str("text") ?: "",
                    seconds = item.int("seconds") ?: 0,
                    reason = item.str("reason") ?: "",
                    handled = item.bool("handled") == true,
                    at = item.str("at") ?: ""
                )
            )
        }
        rows = list
    }

    val report = opened
    if (report != null) {
        AdminReportPage(report = report, me = me, onBack = { opened = null; tick++ })
        return
    }

    AdminFrame("Reports", onBack) {
        Text(
            "Every report a player or a watcher has sent, newest first. The words beside one are the server's own copy of " +
                "what was said, taken when the report was made, so a report is what somebody told you and not a quotation " +
                "the reporter typed.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        ActionButton("Reports to deal with", emphasised = which == "open") { which = "open" }
        ActionButton("Reports already dealt with", emphasised = which == "done") { which = "done" }
        ActionButton("All reports", emphasised = which == "all") { which = "all" }
        Gap()
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (rows.isEmpty() && problem.isEmpty()) Notice(if (which == "open") "No reports are waiting." else "Nothing to show.")
        for (row in rows) {
            var line = row.reporter + " reported " + row.reported + ", " + reportReasonWords(row.reason).lowercase()
            if (row.kind == "voice") line = line + ", a voice message" else if (row.kind == "text") line = line + ", a message"
            if (row.handled) line = line + ", dealt with"
            if (row.at.isNotEmpty()) line = line + ". " + reportWhen(row.at)
            ActionButton(line) { opened = row }
        }
        Gap()
        ActionButton("Read it again") { tick++ }
    }
}

/** One report, in full, with the two things that can be done about it: block the account, or mark it dealt with. */
@Composable
private fun AdminReportPage(report: AdminReport, me: AdminMe, onBack: () -> Unit) {
    var account by remember(report.id) { mutableStateOf<AdminAccount?>(null) }
    var looked by remember(report.id) { mutableStateOf(false) }
    var blocking by remember(report.id) { mutableStateOf(false) }
    var handled by remember(report.id) { mutableStateOf(report.handled) }
    var message by remember(report.id) { mutableStateOf("") }
    var problem by remember(report.id) { mutableStateOf("") }
    var busy by remember(report.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // The account, as it really is, so the block button says what it will do. A report about a deleted account is still a
    // report: the row keeps the name, and there is simply nothing left to block.
    LaunchedEffect(report.id) {
        val r = OnlineApi.call("GET", "/api/admin/accounts?q=" + java.net.URLEncoder.encode(report.reported, "UTF-8") + "&limit=10")
        val json = r.json
        val found = json?.arr("accounts").objects().firstOrNull { it.str("username") == report.reported }
        account = found?.let {
            AdminAccount(
                id = it.long("id") ?: 0L,
                username = it.str("username") ?: report.reported,
                rating = it.int("rating") ?: 0,
                matches = it.int("matches") ?: 0,
                banned = it.bool("banned") == true,
                admin = it.bool("isAdmin") == true,
                owner = it.bool("isOwner") == true,
                powers = (it.str("powers") ?: "").split(",").map { p -> p.trim() }.filter { p -> p.isNotEmpty() }.toSet()
            )
        }
        looked = true
    }

    val loaded = account
    if (blocking && loaded != null) {
        AdminBanPage(account = loaded, onBack = { blocking = false })
        return
    }

    val setHandled: (Boolean) -> Unit = { wanted ->
        if (!busy) {
            busy = true
            problem = ""
            scope.launch {
                val r = OnlineApi.call("POST", "/api/admin/reports/handled", mapOf("id" to report.id, "handled" to wanted))
                if (r.ok) {
                    handled = wanted
                    message = r.message
                } else {
                    problem = r.message
                }
                busy = false
            }
        }
    }

    AdminFrame("A report", onBack) {
        Text(report.reporter + " reported " + report.reported + ".", style = MaterialTheme.typography.bodyLarge)
        Text("Why: " + reportReasonWords(report.reason).lowercase() + ".", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (report.room == "watchers") "It was sent in the watchers' room of the match."
            else "It was sent in the players' chat of the match.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        when (report.kind) {
            "voice" -> Text(
                "What was reported: a voice message from " + report.reported + ", " + report.seconds + " seconds long. The " +
                    "recording itself is gone, because a voice message is deleted three minutes after it arrives; what is kept " +
                    "is who sent it, how long it was and when.",
                style = MaterialTheme.typography.bodyLarge
            )
            "text" -> {
                Text("What was said, copied when the report was made:", style = MaterialTheme.typography.bodyLarge)
                Text("\"" + report.text + "\"", style = MaterialTheme.typography.bodyLarge)
            }
            else -> Text(
                "No message was named: the report is about the account itself, not about one thing it said.",
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Text(
            "Match " + report.matchId + ", reported " + reportWhen(report.at) + ".",
            style = MaterialTheme.typography.bodyLarge
        )
        if (message.isNotEmpty()) Notice(message)
        if (problem.isNotEmpty()) Notice(problem, error = true)
        Gap()
        if (handled) {
            ActionButton("Put this report back in the open list", enabled = !busy) { setHandled(false) }
        } else {
            ActionButton("Mark this report as handled", emphasised = true, enabled = !busy) { setHandled(true) }
        }
        if (me.can("ban")) {
            when {
                !looked -> Text("Looking up the account.", style = MaterialTheme.typography.bodyLarge)
                loaded == null -> Text(
                    "That account has been deleted, so there is nothing left to block.",
                    style = MaterialTheme.typography.bodyLarge
                )
                else -> ActionButton(if (loaded.banned) "Unblock " + loaded.username else "Block " + loaded.username) { blocking = true }
            }
        } else {
            Text(
                "Your account cannot block anyone. The owner of the server decides what each admin can do.",
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}
