package com.cricketsim.online

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.cricketsim.audio.GameServices
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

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

/** Patch 531: what a player's chat page says about itself. The watchers' room says its own version (WatchScreen). */
private const val CHAT_PLAYERS_BLURB = "Everything said in this match, oldest first. Text and voice are kept only while the match is on. A voice " +
    "message can be played again: the server keeps it for three minutes, and after that this phone's own copy is what plays."
/** Patch 537: which room a chat is. The server keeps the two rooms' messages apart, and a report has to name the right one. */
private const val ROOM_PLAYERS = "players"
private const val ROOM_WATCHERS = "watchers"

/** Patch 519: one line of the chat, as the server sends it. */
internal class ChatLine(
    val id: Long,
    val from: String,
    val text: String,
    val seconds: Int,
    val voice: Boolean,
    val mine: Boolean,
    // Patch 531: a line the room says about itself ("Asha is now watching.") rather than one a person wrote. Only the watchers' room has these.
    val system: Boolean = false,
    // Patch 543: a line said to your own side only, which the other side never received.
    val side: Boolean = false
)

/** One line out of the server's JSON. */
internal fun chatLineOf(o: JsonObject): ChatLine = ChatLine(
    id = o.long("id") ?: 0L,
    from = o.str("from") ?: "The other player",
    text = o.str("text") ?: "",
    seconds = o.int("seconds") ?: 0,
    voice = o.bool("voice") == true,
    mine = o.bool("mine") == true,
    system = o.bool("system") == true,
    side = o.bool("side") == true
)

/** The lines a view carries (the newest few), oldest first. */
internal fun chatLinesOf(v: JsonObject?): List<ChatLine> {
    val arr = v?.arr("chat") ?: return emptyList()
    return arr.objects().map { chatLineOf(it) }
}

/** What one line says, in the words the player hears. */
internal fun chatLineWords(line: ChatLine): String = when {
    // Patch 531: the room talking about itself is its own sentence, not something somebody said.
    line.system -> line.text
    // Patch 543: a line said to your own side says so, so nobody mistakes it for something the other side heard.
    line.side && line.voice && line.mine -> "Your voice message to your side, " + line.seconds + " seconds."
    line.side && line.voice -> "Voice message from " + line.from + " to his side, " + line.seconds + " seconds."
    line.side && line.mine -> "You said to your side: " + line.text
    line.side -> line.from + ", to his side: " + line.text
    line.voice && line.mine -> "Your voice message, " + line.seconds + " seconds."
    line.voice -> "Voice message from " + line.from + ", " + line.seconds + " seconds."
    line.mine -> "You said: " + line.text
    else -> line.from + ": " + line.text
}

/**
 * Patch 520: one voice message, played, with the match's own sound held down under it for as long as it lasts.
 *
 * The hold is the same one the chat's read-out uses (SoundEngine.voiceHoldStart/End): the crowd dips, the music ducks, and a commentary line already
 * speaking is stopped. It is taken the moment playback starts and given back the moment it ends, including when it is stopped early or when the page goes,
 * so the crowd can never be left down for the rest of the match.
 */
internal class ChatVoicePlayer(private val services: GameServices?) {
    private var player: MediaPlayer? = null

    /** Plays a recording. [onDone] runs once, whether it played out, failed to start, or was stopped. */
    fun play(context: Context, bytes: ByteArray, onDone: () -> Unit) {
        stop()
        try {
            val file = File(context.cacheDir, "chat-voice.m4a")
            file.writeBytes(bytes)
            val p = MediaPlayer()
            p.setDataSource(file.absolutePath)
            p.prepare()
            p.setOnCompletionListener {
                finish()
                onDone()
            }
            player = p
            services?.sound?.voiceHoldStart()
            p.start()
        } catch (e: Exception) {
            finish()
            onDone()
        }
    }

    /** Stops whatever is playing and gives the sound back. Safe to call when nothing is playing. */
    fun stop() {
        val p = player ?: return
        player = null
        runCatching { p.stop() }
        runCatching { p.release() }
        services?.sound?.voiceHoldEnd()
    }

    private fun finish() {
        val p = player ?: return
        player = null
        runCatching { p.release() }
        services?.sound?.voiceHoldEnd()
    }
}

/**
 * Patch 520: the chat between the two players, text and voice in one list, oldest first.
 *
 * A voice message can be played again from here, which is what he asked for on 19 December. Two things make that work: the server keeps a recording for
 * three minutes (OnlineMatch.CHAT_VOICE_KEEP_MS), and this phone keeps its own copy of anything it has already fetched, in memory, for as long as the match
 * screen is open ([copies], owned by OnlineMatchScreen). Nothing is written to disk and nothing survives the match, so the copy is this phone's memory of
 * this match and not a store of recordings.
 */
@Composable
internal fun OnlineChatPage(
    matchId: String,
    view: JsonObject?,
    copies: Map<Long, ByteArray>,
    onFetched: (Long, ByteArray) -> Unit,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    // Patch 524: the call, alongside the messages. Shown only while there is one to open or answer, so this page is unchanged without a call.
    onCall: () -> Unit = {},
    callLabel: String = "",
    callShown: Boolean = false,
    // Patch 531: the same page for the room of people watching a match, which lives at its own address and says its own rules. A player's chat is the
    // default, so every existing call is exactly as it was.
    base: String = "/api/match",
    title: String = "Chat",
    blurb: String = CHAT_PLAYERS_BLURB,
    // Patch 537: which room this is, so a report names the right one. The two rooms keep their messages apart on the
    // server, and a report has to say which of them it came from.
    room: String = ROOM_PLAYERS
) {
    val services = LocalGameServices.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lines by remember(matchId) { mutableStateOf(chatLinesOf(view)) }
    var text by remember(matchId) { mutableStateOf("") }
    var busy by remember(matchId) { mutableStateOf(false) }
    var problem by remember(matchId) { mutableStateOf("") }
    var message by remember(matchId) { mutableStateOf("") }
    var tick by remember(matchId) { mutableStateOf(0) }
    // Patch 520: which recording is being fetched or played now. Anything already fetched is played from this phone's own copy, so a second play costs
    // nothing and works even after the server's three minutes are up.
    var working by remember(matchId) { mutableStateOf(0L) }
    val voice = remember(matchId) { ChatVoicePlayer(services) }
    DisposableEffect(matchId) { onDispose { voice.stop() } }
    // Patch 537: what is being reported, if anything. A report is a page of its own rather than a dialog: it says back what
    // is being reported, offers the five reasons, and confirms, and every one of those is a thing TalkBack reads in order.
    var reporting by remember(matchId) { mutableStateOf<ReportTarget?>(null) }
    val reportingNow = reporting
    if (reportingNow != null) {
        ChatReportPage(
            matchId = matchId,
            room = room,
            target = reportingNow,
            onBack = { reporting = null },
            onSent = { said ->
                reporting = null
                message = said
                services?.announceSpoken(said)
            },
            onRefused = { said -> services?.announceSpoken(said) }
        )
        return
    }

    val newest = chatLinesOf(view).lastOrNull()?.id ?: 0L

    // Patch 519: the whole conversation, asked for when the page opens and again whenever a new line reaches the match's view. It is one call, not a poll.
    LaunchedEffect(tick, newest) {
        val r = OnlineApi.call("GET", base + "/chat?id=" + matchId)
        val json = r.json
        if (!r.ok || json == null) {
            if (lines.isEmpty()) problem = r.message
            return@LaunchedEffect
        }
        problem = ""
        lines = json.arr("chat").objects().map { chatLineOf(it) }
    }

    // Patch 543: a message can go to everybody in the match or only to your own side. The room is what the server keeps the two apart on, so the other
    // side is never sent a line meant for your own.
    val sendTo: (String) -> Unit = { room ->
        val body = text.trim()
        if (!busy && body.isNotEmpty()) {
            busy = true
            scope.launch {
                val r = OnlineApi.call("POST", base + "/chat", mapOf("id" to matchId, "text" to body, "room" to room))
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
    val send: () -> Unit = { sendTo("all") }

    // Patch 520: hear a voice message, and hear it again. This phone's own copy is used when it has one; otherwise it is fetched, and kept in memory for the
    // rest of the match so the next play costs nothing. The match's own sound steps out of its way while it plays (ChatVoicePlayer).
    val playVoice: (ChatLine) -> Unit = { line ->
        if (working == 0L) {
            val kept = copies[line.id]
            if (kept != null) {
                working = line.id
                voice.play(context, kept) { working = 0L }
            } else {
                working = line.id
                problem = ""
                scope.launch {
                    val got = OnlineApi.download(base + "/chat-audio?id=" + matchId + "&msg=" + line.id)
                    val bytes = got.bytes
                    if (!got.ok || bytes == null) {
                        problem = got.message
                        services?.announceSpoken(got.message)
                        working = 0L
                    } else {
                        onFetched(line.id, bytes)
                        voice.play(context, bytes) { working = 0L }
                    }
                }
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
        PageHeading(title)
        // Patch 524: the call sits at the top of the panel, above the messages, because it is the thing he would reach for first mid-match.
        if (callShown) ActionButton(callLabel, emphasised = true, onClick = onCall)
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (message.isNotEmpty()) Notice(message)
        Text(blurb, style = MaterialTheme.typography.bodyLarge)
        if (lines.isEmpty() && problem.isEmpty()) Notice("Nothing has been said yet.")
        for (line in lines) {
            Text(chatLineWords(line), style = MaterialTheme.typography.bodyLarge)
            if (line.voice && !line.mine) {
                ActionButton(if (working == line.id) "Playing" else "Play it", enabled = working == 0L) { playVoice(line) }
            }
        }
        Gap()
        TextEntry("Your message", text, { text = it }, last = true, onDone = send)
        ActionButton(
            if (busy) "Sending" else "Send it",
            emphasised = true,
            enabled = !busy && text.trim().isNotEmpty(),
            onClick = send
        )
        // Patch 543: the same message, to your own side only. Offered only in a player's chat, and only when the match's own view says there is a side to
        // speak to: one person on his own has nobody on his side to hear him and the server would refuse it.
        if (room == ROOM_PLAYERS && view?.bool("sideChat") == true) {
            ActionButton(
                if (busy) "Sending" else "Send it to your side only",
                enabled = !busy && text.trim().isNotEmpty(),
                onClick = { sendTo("side") }
            )
        }
        ActionButton("Read the chat again") { readAgain() }
        // Patch 537: reporting, at the end of the page and below everything he came here for. A chat of sixty lines would
        // otherwise put sixty buttons between him and the box he types in.
        val reportable = lines.filter { !it.mine && !it.system && it.from.isNotEmpty() }
        if (reportable.isNotEmpty()) {
            Gap()
            SectionTitle("Report a message")
            for (line in reportable) {
                ActionButton(reportLineWords(line)) { reporting = ReportTarget(line.id, line.from, reportMessageWords(line)) }
            }
        }
        // Patch 537: report a person rather than one message. In a match the opponent is here from the start, because what
        // is worth reporting can be how somebody plays as much as what he says; in the watchers' room it is everyone who
        // has spoken.
        val people = ArrayList<String>()
        if (room != ROOM_WATCHERS) {
            val opponent = view?.str("opponent") ?: ""
            if (opponent.isNotEmpty() && view?.bool("opponentIsComputer") != true) people.add(opponent)
        }
        for (line in reportable) {
            if (!people.contains(line.from)) people.add(line.from)
        }
        if (people.isNotEmpty()) {
            Gap()
            SectionTitle("Report someone")
            for (name in people) {
                ActionButton("Report " + name) { reporting = ReportTarget(0L, name, "You are reporting " + name + ". Choose why.") }
            }
        }
    }
}

/** Patch 520: how long a voice message may be. The screen says it, and the recording stops itself at it. */
private const val VOICE_MAX_SECONDS = 30

/**
 * Patch 520: recording a voice message.
 *
 * The same shape as a notice's recorder (AdminNotices.kt), because a blind player must not meet a file picker: the game records with the phone's own
 * microphone into its own cache, and the screen says what to do at every step - Record, Stop, Play it back, Send. It stops itself at half a minute, and the
 * screen says so before it starts.
 */
@Composable
internal fun OnlineVoiceRecordPage(
    matchId: String,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    // Patch 531: the same recorder for the people watching, whose room keeps a recording the same three minutes the players' chat does.
    base: String = "/api/match",
    room: Boolean = false,
    // Patch 547: whether this match has a side of more than one person to send a recording to. False for a match between two, which is why nothing in
    // an ordinary match changes.
    sideShown: Boolean = false
) {
    val context = LocalContext.current
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    var clip by remember { mutableStateOf<File?>(null) }
    var seconds by remember { mutableStateOf(0) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Patch 547: whether this recording is meant for your own side only.
    var toSide by remember(matchId) { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var micAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micAllowed = granted }

    // Patch 618: the microphone's own screen, shown once, before Android's dialog. Nothing is asked here until the player has read what it is for.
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

    val stopRecording: () -> Unit = {
        val r = recorder
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
            recorder = null
        }
        recording = false
        val f = clip
        seconds = if (f != null) (f.length() / 8_000L).toInt().coerceIn(1, VOICE_MAX_SECONDS) else 0
        message = "Recorded about " + seconds + " seconds. Play it back to hear it, or send it."
    }

    val startRecording: () -> Unit = {
        if (!micAllowed) {
            micAsk = MIC_FOR_MESSAGE
        } else {
            try {
                val file = File(context.cacheDir, "chat-voice-record.m4a")
                if (file.exists()) file.delete()
                val r = MediaRecorder()
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(64_000)
                r.setAudioSamplingRate(44_100)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                recorder = r
                clip = file
                recording = true
                seconds = 0
                message = "Recording. Press Stop when you have finished. It stops by itself after " + VOICE_MAX_SECONDS + " seconds."
                problem = ""
            } catch (e: Exception) {
                problem = "This phone would not start recording. Check that no other app is using the microphone."
            }
        }
    }

    // The recording stops itself at the length a message may be, and says so, rather than sending something the server would refuse.
    LaunchedEffect(recording) {
        if (!recording) return@LaunchedEffect
        while (recording && seconds < VOICE_MAX_SECONDS) {
            delay(1_000L)
            if (recording) seconds++
        }
        if (recording) stopRecording()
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
        val f = clip
        if (!busy && f != null && f.exists()) {
            busy = true
            problem = ""
            scope.launch {
                // Patch 547: a recording can go to your own side only, which the server keeps apart from the match's own room.
                val path = base + "/chat/voice?id=" + matchId + "&seconds=" + seconds + (if (toSide) "&room=side" else "")
                val r = OnlineApi.upload(path, f.readBytes(), "audio/mp4")
                if (r.ok) {
                    message = if (toSide) {
                        "Sent to your side. It plays on your side's phones as it arrives, and the other side never receives it."
                    } else if (room) {
                        "Sent. Everyone watching hears it as it arrives, and they can play it again for three minutes."
                    } else {
                        "Sent. It plays on the other phone as it arrives, and they can play it again for three minutes."
                    }
                    clip = null
                    seconds = 0
                    onChanged()
                } else {
                    problem = r.message
                    services?.announceSpoken(r.message)
                }
                busy = false
            }
        }
    }

    BackHandler(onBack = onBack)
    PageColumn {
        BackButton(onBack)
        PageHeading(if (toSide) "A voice message to your side" else "A voice message")
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (message.isNotEmpty()) Notice(message)
        Text(
            if (room) {
                "Everyone watching hears it as it arrives and can play it again for three minutes. After that the server deletes it, and nothing is kept " +
                    "once the match is over."
            } else {
                "The other player hears it as it arrives and can play it again for three minutes. After that the server deletes it, and nothing is kept once " +
                    "the match is over."
            },
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        if (recording) {
            Text("Recording. " + seconds + " seconds so far.", style = MaterialTheme.typography.bodyLarge)
            ActionButton("Stop", emphasised = true, onClick = stopRecording)
        } else {
            ActionButton("Record", emphasised = true, onClick = startRecording)
        }
        // Patch 547: the same recording, to your own side only. Offered only in a player's room and only where the match says there is a side of more than
        // one, because one person on his own has nobody on his side to hear it and the server would refuse it.
        if (sideShown && !room) {
            ActionButton(
                if (toSide) "Send it to everyone instead" else "Send it to your side only",
                onClick = { toSide = !toSide }
            )
        }
        if (clip != null && !recording) {
            Text("About " + seconds + " seconds recorded.", style = MaterialTheme.typography.bodyLarge)
            ActionButton("Play it back", onClick = playBack)
            ActionButton("Record again", onClick = startRecording)
        }
        if (!micAllowed) {
            Text("The game needs permission to use the microphone before it can record.", style = MaterialTheme.typography.bodyLarge)
        }
        Gap()
        ActionButton(
            if (busy) "Sending" else "Send it",
            emphasised = true,
            enabled = !busy && !recording && clip != null,
            onClick = send
        )
    }
}

/** Patch 537: what a report is about: one message in this room, or one of the people in it. */
internal class ReportTarget(val messageId: Long, val person: String, val what: String)

/** Patch 537: the five reasons the server accepts, in the words the player hears. Anything else is refused there. */
private val REPORT_REASONS = listOf(
    "abuse" to "Insults or abuse",
    "threats" to "Threats or frightening words",
    "sexual" to "Sexual words or suggestions",
    "spam" to "Spam or advertising",
    "other" to "Something else"
)

/** Patch 537: the thing being reported, said back before a reason is chosen, so he knows what he is reporting. */
private fun reportMessageWords(line: ChatLine): String = if (line.voice) {
    "You are reporting the voice message from " + line.from + ", " + line.seconds + " seconds long. Choose why."
} else {
    "You are reporting a message from " + line.from + ": " + line.text + ". Choose why."
}

/** Patch 537: one message named in the list of things that can be reported, so two of them can be told apart by ear. */
private fun reportLineWords(line: ChatLine): String {
    if (line.voice) return "Report a voice message from " + line.from + ", " + line.seconds + " seconds"
    val words = line.text.replace("\n", " ")
    val shown = if (words.length > 60) words.take(60) + "..." else words
    return "Report a message from " + line.from + ": " + shown
}

/**
 * Patch 537: reporting a message or a person.
 *
 * Play wants a way to report somebody once a game has chat, and a report is only useful if it reaches the one account that
 * can act on it. This page is the whole of the player's side of that: it says what is being reported, offers the five
 * reasons as buttons, and posts one of them. The phone sends no words of its own - the server copies the message out of the
 * match - so nothing here can put words in somebody's mouth.
 *
 * The same page serves the players' chat and the watchers' room; the room it is opened from is passed in and posted back,
 * because the two rooms keep their messages apart and a message id alone would be ambiguous.
 */
@Composable
internal fun ChatReportPage(
    matchId: String,
    room: String,
    target: ReportTarget,
    onBack: () -> Unit,
    onSent: (String) -> Unit,
    onRefused: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    PageColumn {
        BackButton(onBack)
        PageHeading("Report " + target.person)
        Text(target.what, style = MaterialTheme.typography.bodyLarge)
        Text(
            "Pick the reason that fits. The owner of the server reads the report, with what was said copied into it, and " +
                "nothing is sent to the person you are reporting.",
            style = MaterialTheme.typography.bodyLarge
        )
        if (problem.isNotEmpty()) Notice(problem, error = true)
        for (reason in REPORT_REASONS) {
            ActionButton(reason.second, enabled = !busy) {
                busy = true
                problem = ""
                scope.launch {
                    val body = LinkedHashMap<String, Any?>()
                    body["id"] = matchId
                    body["room"] = room
                    body["reason"] = reason.first
                    if (target.messageId > 0L) {
                        body["messageId"] = target.messageId
                    } else if (room == ROOM_WATCHERS) {
                        body["username"] = target.person
                    }
                    val r = OnlineApi.call("POST", "/api/report", body)
                    busy = false
                    if (r.ok) {
                        onSent(r.message.ifEmpty { "Reported." })
                    } else {
                        problem = r.message
                        onRefused(r.message)
                    }
                }
            }
        }
        Gap()
        ActionButton("Back to the chat", onClick = onBack)
    }
}

