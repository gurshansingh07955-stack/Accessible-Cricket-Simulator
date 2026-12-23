package com.cricketsim.online

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.io.File

/**
 * Patch 393: notices, the admin's side of the phone.
 *
 * Two screens. One composes and sends, the other shows what has been sent and takes one back.
 *
 * THE RECORDING. There is no file picker anywhere, because a file picker is the one thing a blind man cannot use. The game
 * records with the phone's own microphone, into its own cache, and the screen says what to do at every step: Record, Stop,
 * Play it back, Send. Sixty seconds at most, and the screen says when it stops by itself.
 *
 * SEND IT TO MYSELF FIRST is the button that matters most here: it puts the notice in his own list exactly as players will
 * get it, so what he is about to publish can be heard before anybody else hears it.
 *
 * Every notice carries the name of whoever sent it, the owner included, and the server writes that name into the row.
 */

/** One notice the admin has sent, as the list shows it. */
private class SentNotice(
    val id: Long,
    val from: String,
    val body: String,
    val seconds: Int,
    val audience: String,
    val readBy: Long
)

private fun sentWords(n: SentNotice): String {
    val who = if (n.audience == "all") "everybody" else "one account"
    val what = if (n.seconds > 0) "A voice message, " + n.seconds + " seconds." else n.body
    val reads = if (n.readBy == 1L) "1 person has read it." else n.readBy.toString() + " people have read it."
    return "From " + n.from + ", to " + who + ". " + what + " " + reads
}

@Composable
internal fun AdminNoticesPage(onBack: () -> Unit) {
    var rows by remember { mutableStateOf(listOf<SentNotice>()) }
    var problem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SentNotice?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/notices")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            rows = listOf()
            return@LaunchedEffect
        }
        val list = ArrayList<SentNotice>()
        for (item in json.arr("notices").objects()) {
            list.add(
                SentNotice(
                    id = item.long("id") ?: 0L,
                    from = item.str("from") ?: "the admin",
                    body = item.str("body") ?: "",
                    seconds = item.int("audioSeconds") ?: 0,
                    audience = item.str("audience") ?: "all",
                    readBy = item.long("readBy") ?: 0L
                )
            )
        }
        rows = list
    }

    val target = deleting
    if (target != null) {
        val remove: () -> Unit = {
            scope.launch {
                val r = OnlineApi.call("POST", "/api/admin/notice/delete", mapOf("id" to target.id))
                message = r.message
                if (!r.ok) problem = r.message
                deleting = null
                tick++
            }
        }
        AdminFrame("Delete this notice", onBack = { deleting = null }) {
            Text(sentWords(target), style = MaterialTheme.typography.bodyLarge)
            Gap()
            Text("It will go from every list at once. Nobody's account is touched.", style = MaterialTheme.typography.bodyLarge)
            Gap()
            ActionButton("Yes, delete it", emphasised = true, onClick = remove)
            ActionButton("No, keep it", onClick = { deleting = null })
        }
    } else if (writing) {
        AdminNoticeComposePage(onBack = { writing = false; tick++ })
    } else {
        AdminFrame("Notices", onBack) {
            if (problem.isNotEmpty()) Notice(problem, error = true)
            if (message.isNotEmpty()) Notice(message)
            ActionButton("Write a notice", emphasised = true, onClick = { writing = true })
            Gap()
            Text("Sent, newest first. What each one says and how many have read it.", style = MaterialTheme.typography.bodyLarge)
            if (rows.isEmpty() && problem.isEmpty()) Notice("Nothing has been sent yet.")
            for (row in rows) {
                Text(sentWords(row), style = MaterialTheme.typography.bodyLarge)
                ActionButton("Delete this notice") { deleting = row }
                Gap()
            }
            ActionButton("Read it again", onClick = { tick++ })
        }
    }
}

@Composable
internal fun AdminNoticeComposePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var byVoice by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var clip by remember { mutableStateOf<File?>(null) }
    var seconds by remember { mutableStateOf(0) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var toEveryone by remember { mutableStateOf(true) }
    var toName by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var micAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micAllowed = granted }

    // Patch 618: the microphone's own screen, the same one the match asks with, shown before Android's dialog.
    var micAsk by remember { mutableStateOf("") }
    if (micAsk.isNotEmpty()) {
        MicDisclosure(
            micAsk,
            onAllow = {
                micAsk = ""
                askMic.launch(Manifest.permission.RECORD_AUDIO)
            },
            onNot = { micAsk = "" }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder?.let { runCatching { it.release() } }
            player?.let { runCatching { it.release() } }
        }
    }

    val startRecording: () -> Unit = {
        if (!micAllowed) {
            micAsk = MIC_FOR_NOTICE
        } else {
            try {
                val file = File(context.cacheDir, "notice.m4a")
                if (file.exists()) file.delete()
                val r = MediaRecorder()
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(64000)
                r.setAudioSamplingRate(44100)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                recorder = r
                clip = file
                recording = true
                seconds = 0
                message = "Recording. Press Stop when you have finished. It stops by itself after a minute."
                problem = ""
            } catch (e: Exception) {
                problem = "This phone would not start recording. Check that no other app is using the microphone."
            }
        }
    }

    val stopRecording: () -> Unit = {
        val r = recorder
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
            recorder = null
        }
        recording = false
        val f = clip
        seconds = if (f != null) (f.length() / 8000L).toInt().coerceIn(1, 60) else 0
        message = "Recorded about " + seconds + " seconds. Play it back to hear it, or send it."
    }

    val playBack: () -> Unit = {
        val f = clip
        if (f != null && f.exists()) {
            try {
                player?.let { runCatching { it.release() } }
                val p = MediaPlayer()
                p.setDataSource(f.absolutePath)
                p.prepare()
                p.start()
                player = p
                message = "Playing it back."
            } catch (e: Exception) {
                problem = "That recording could not be played back."
            }
        }
    }

    val send: () -> Unit = {
        if (!busy) {
            busy = true
            problem = ""
            scope.launch {
                val audience = if (toEveryone) "all" else "one"
                val who = toName.trim()
                val r = if (!byVoice) {
                    OnlineApi.call(
                        "POST", "/api/admin/notice",
                        mapOf("kind" to "notice", "body" to text.trim(), "audience" to audience, "to" to who, "confirm" to confirm.trim())
                    )
                } else {
                    val f = clip
                    if (f == null || !f.exists()) {
                        busy = false
                        problem = "There is no recording to send. Record one first."
                        return@launch
                    }
                    val query = "/api/admin/notice/voice?seconds=" + seconds + "&audience=" + audience +
                        "&to=" + java.net.URLEncoder.encode(who, "UTF-8") +
                        "&confirm=" + java.net.URLEncoder.encode(confirm.trim(), "UTF-8")
                    OnlineApi.upload(query, f.readBytes(), "audio/mp4")
                }
                if (r.ok) {
                    message = r.message
                    text = ""
                    clip = null
                    seconds = 0
                    confirm = ""
                } else {
                    problem = r.message
                }
                busy = false
            }
        }
    }

    val sendToMyself: () -> Unit = {
        if (!busy) {
            busy = true
            problem = ""
            scope.launch {
                val me = OnlineSession.username ?: ""
                val r = if (!byVoice) {
                    OnlineApi.call(
                        "POST", "/api/admin/notice",
                        mapOf("kind" to "notice", "body" to text.trim(), "audience" to "one", "to" to me, "confirm" to "")
                    )
                } else {
                    val f = clip
                    if (f == null || !f.exists()) {
                        busy = false
                        problem = "There is no recording to send. Record one first."
                        return@launch
                    }
                    val query = "/api/admin/notice/voice?seconds=" + seconds + "&audience=one" +
                        "&to=" + java.net.URLEncoder.encode(me, "UTF-8") + "&confirm="
                    OnlineApi.upload(query, f.readBytes(), "audio/mp4")
                }
                message = if (r.ok) "Sent to yourself. It is in your notifications now, exactly as players will get it." else r.message
                if (!r.ok) problem = r.message
                busy = false
            }
        }
    }

    val ready = if (toEveryone) confirm.trim().equals("SEND", ignoreCase = true) else toName.trim().isNotEmpty()
    val hasSomething = if (byVoice) clip != null else text.trim().isNotEmpty()

    AdminFrame("Write a notice", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (message.isNotEmpty()) Notice(message)
        Text("Two ways to send it. Choose one.", style = MaterialTheme.typography.bodyLarge)
        Gap()
        ActionButton(if (!byVoice) "Type it. Chosen." else "Type it", onClick = { byVoice = false })
        ActionButton(if (byVoice) "Record it. Chosen." else "Record it", onClick = { byVoice = true })
        Gap()
        if (!byVoice) {
            TextEntry("What to say", text, { text = it })
        } else {
            if (recording) {
                ActionButton("Stop", emphasised = true, onClick = stopRecording)
            } else {
                ActionButton("Record", onClick = startRecording)
            }
            if (clip != null && !recording) {
                Text("About " + seconds + " seconds recorded.", style = MaterialTheme.typography.bodyLarge)
                ActionButton("Play it back", onClick = playBack)
                ActionButton("Record again", onClick = startRecording)
            }
            if (!micAllowed) {
                Text("The game needs permission to use the microphone before it can record.", style = MaterialTheme.typography.bodyLarge)
            }
        }
        Gap()
        Text("Who it goes to.", style = MaterialTheme.typography.bodyLarge)
        ActionButton(if (toEveryone) "Everyone. Chosen." else "Everyone", onClick = { toEveryone = true })
        ActionButton(if (!toEveryone) "One account. Chosen." else "One account", onClick = { toEveryone = false })
        if (!toEveryone) {
            TextEntry("The account's name", toName, { toName = it })
        } else {
            TextEntry("Type SEND to confirm it goes to everybody", confirm, { confirm = it })
        }
        Gap()
        ActionButton(
            text = if (busy) "Sending" else "Send it to myself first",
            enabled = hasSomething && !busy,
            onClick = sendToMyself
        )
        ActionButton(
            text = if (busy) "Sending" else if (toEveryone) "Send it to everybody" else "Send it to that account",
            emphasised = true,
            enabled = hasSomething && ready && !busy,
            onClick = send
        )
        Gap()
        Text("A notice is kept for three months and then goes. Nothing a player has to act on is ever only in a notice.", style = MaterialTheme.typography.bodyLarge)
    }
}
