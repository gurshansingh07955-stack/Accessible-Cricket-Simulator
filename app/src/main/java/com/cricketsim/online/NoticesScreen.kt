package com.cricketsim.online

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import kotlinx.coroutines.launch
import java.io.File

/**
 * Patch 394: notices, the player's side.
 *
 * One screen, and it does the four things a notice needs: it is read out, a voice one is played, it can be marked read, and
 * it can be taken off this player's list. Hiding is the player's own: the notice itself, and the admin's record of who has
 * read it, are untouched, so nothing here is a way to erase what was said.
 *
 * The unread count comes from the same request as the list, so the number on the hub and the number at the top of this
 * screen can never disagree.
 */

/** One notice as this player sees it. */
private class PlayerNotice(
    val id: Long,
    val from: String,
    val body: String,
    val seconds: Int,
    val hasAudio: Boolean,
    val read: Boolean
)

private fun noticeWords(n: PlayerNotice): String {
    val what = if (n.seconds > 0) "A voice message, " + n.seconds + " seconds." else n.body
    val read = if (n.read) "" else " Not read yet."
    return "From " + n.from + ". " + what + read
}

@Composable
internal fun NoticesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rows by remember { mutableStateOf(listOf<PlayerNotice>()) }
    var unread by remember { mutableStateOf(0) }
    var problem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var working by remember { mutableStateOf(0L) }
    BackHandler(onBack = onBack)

    DisposableEffect(Unit) {
        onDispose { player?.let { runCatching { it.release() } } }
    }

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/notices")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            rows = listOf()
            unread = 0
            return@LaunchedEffect
        }
        val list = ArrayList<PlayerNotice>()
        for (item in json.arr("notices").objects()) {
            list.add(
                PlayerNotice(
                    id = item.long("id") ?: 0L,
                    from = item.str("from") ?: "the admin",
                    body = item.str("body") ?: "",
                    seconds = item.int("audioSeconds") ?: 0,
                    hasAudio = item.bool("hasAudio") == true,
                    read = item.bool("read") == true
                )
            )
        }
        rows = list
        unread = json.int("unread") ?: 0
    }

    val play: (PlayerNotice) -> Unit = { n ->
        if (working == 0L) {
            working = n.id
            message = "Getting the recording."
            problem = ""
            scope.launch {
                val got = OnlineApi.download("/api/notices/audio?id=" + n.id)
                val bytes = got.bytes
                if (!got.ok || bytes == null) {
                    problem = got.message
                    message = ""
                } else {
                    try {
                        val file = File(context.cacheDir, "notice-" + n.id + ".m4a")
                        file.writeBytes(bytes)
                        player?.let { runCatching { it.release() } }
                        val p = MediaPlayer()
                        p.setDataSource(file.absolutePath)
                        p.prepare()
                        p.start()
                        player = p
                        message = "Playing the notice from " + n.from + "."
                    } catch (e: Exception) {
                        problem = "That recording could not be played."
                        message = ""
                    }
                }
                working = 0L
            }
        }
    }

    val markRead: (PlayerNotice) -> Unit = { n ->
        if (working == 0L) {
            working = n.id
            scope.launch {
                val r = OnlineApi.call("POST", "/api/notices/read", mapOf("id" to n.id))
                if (!r.ok) problem = r.message
                working = 0L
                tick++
            }
        }
    }

    val hide: (PlayerNotice) -> Unit = { n ->
        if (working == 0L) {
            working = n.id
            scope.launch {
                val r = OnlineApi.call("POST", "/api/notices/hide", mapOf("id" to n.id))
                message = r.message
                if (!r.ok) problem = r.message
                working = 0L
                tick++
            }
        }
    }

    val markAll: () -> Unit = {
        if (working == 0L) {
            working = -1L
            scope.launch {
                val r = OnlineApi.call("POST", "/api/notices/read-all")
                message = r.message
                if (!r.ok) problem = r.message
                working = 0L
                tick++
            }
        }
    }

    PageColumn {
        BackButton(onBack)
        PageHeading("Notices")
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (message.isNotEmpty()) Notice(message)
        Text(
            if (unread == 0) "Nothing new." else if (unread == 1) "One notice you have not read." else "" + unread + " notices you have not read.",
            style = MaterialTheme.typography.bodyLarge
        )
        if (rows.isEmpty() && problem.isEmpty()) Notice("There are no notices.")
        for (n in rows) {
            Text(noticeWords(n), style = MaterialTheme.typography.bodyLarge)
            if (n.hasAudio) ActionButton(if (working == n.id) "Getting it" else "Play it") { play(n) }
            if (!n.read) ActionButton("Mark it read") { markRead(n) }
            ActionButton("Take it off my list") { hide(n) }
            Gap()
        }
        if (unread > 0) ActionButton("Mark everything read", onClick = markAll)
        ActionButton("Read it again") { tick++ }
    }
}
