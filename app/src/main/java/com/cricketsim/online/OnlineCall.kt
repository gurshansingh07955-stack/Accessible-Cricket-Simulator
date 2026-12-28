package com.cricketsim.online

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cricketsim.audio.GameServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Patch 524: the voice call, from the phone's side.
 *
 * A CALL IS A SESSION, NOT A SCREEN. Everything about a call lives here, in one object that outlives every page: the state it is in, who it is with,
 * the ring, and the microphone and earpiece (CallAudio.kt). That is what makes his own case work - ring a friend, set a match up, play it, keep talking -
 * because walking from the friends page into a match is a change of page, and a call that lived in a page would have ended at the first step.
 *
 * WHAT IT SAYS OUT LOUD, AND WHEN. Every change of state is one sentence, said through the game's own announcement path, so a blind player hears the
 * ring, hears that the call was answered, hears who ended it and why, and is never left guessing whether he is still connected:
 *
 *   "Incoming call from Asha. Answer, decline, or reply with a message."
 *   "Calling Asha. Waiting for them to answer."
 *   "You are on a call with Asha."
 *   "Asha ended the call." / "Asha declined the call." / "Asha cannot talk now: in a match, call me later." / "Asha did not answer."
 *   "Muted." / "Unmuted."
 *
 * THE RING IS ASKED FOR CONTINUOUSLY, ON EVERY PAGE. [watchRings] holds one request open to the server while he is signed in, from the friends page, the
 * hub, a match, anywhere. That is the whole of the "in the app" rule: the server rings whoever is holding that request (CallApi), so a friend whose
 * phone is not in the app is told to the caller at once, and no push service is involved.
 *
 * THE RING SOUND. This first build rings with the phone's own ringtone (RingtoneManager's default), so nothing has to be chosen before it can work.
 * The choice he asked for - the game's own ring, the phone's system ringtones, or a file he picks - lands on top of this, and this stays the fallback
 * whenever the chosen one cannot be read.
 */
internal object OnlineCall {
    /** Where a call is. IDLE and ENDED are the two a page can sit on; the rest are live. */
    enum class State { IDLE, RINGING_OUT, RINGING_IN, CONNECTED, ENDED }

    var state by mutableStateOf(State.IDLE)
        private set
    /** The other player's name, as the server knows it. */
    var peer by mutableStateOf("")
        private set
    /**
     * Patch 545: everybody on the call, by name, when it is a call across a whole side. Empty for a two person call, where [peer] is the whole story.
     */
    var sideCallers by mutableStateOf<List<String>>(emptyList())
        private set
    /** Who rang, for the page that answers. */
    var incomingFrom by mutableStateOf("")
        private set
    /** What to show and what was last said. */
    var message by mutableStateOf("")
        private set
    /** Why the last call ended, as a short code the page can use. */
    var endedReason by mutableStateOf("")
        private set
    /** Something the phone could not do (the microphone, the connection), said out loud and shown. */
    var problem by mutableStateOf("")
        private set
    var muted by mutableStateOf(false)
        private set
    /** False when the microphone was refused: the call runs, and this phone only listens. */
    var micAllowed by mutableStateOf(true)
        private set

    private var callId: String = ""
    private var services: GameServices? = null
    private var context: Context? = null
    private var audio: CallAudio? = null
    // Patch 528: the ring, the ringback and the vibration, in one object that starts and stops them together (CallSounds.kt).
    private var ringer: CallRinger? = null
    private var statusJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    /** The one thing this object cannot make for itself: the game's voice and the game's sound. Called once by the online flow. */
    /** Patch 545: who is on the call, said out loud: the side by name, or the one person a two person call is with. */
    fun callersLine(): String = when {
        sideCallers.size > 2 -> "On the call: " + sideCallers.joinToString(", ") + "."
        peer.isEmpty() -> "Nobody is on the call."
        else -> "You are on a call with " + peer + "."
    }

    fun attach(services: GameServices, context: Context) {
        this.services = services
        this.context = context.applicationContext
    }

    /** Says a line through the game's own announcement path, on the main thread, where announcements belong. */
    private fun say(text: String) {
        val speaker = services ?: return
        if (text.isEmpty()) return
        main.post { speaker.announceSpoken(text) }
    }

    // ------------------------------------------------------------ the ring, always listening

    /**
     * Holds one ring question open at a time, for as long as this is running. It stands down while a call is up, so a second call cannot arrive in the
     * middle of one, and starts again the moment that call is over.
     */
    suspend fun watchRings() {
        while (true) {
            if (!OnlineSession.signedIn()) {
                delay(3_000)
                continue
            }
            // Patch 667: a call that has just ended still counts as a phone that is in the app. Standing down until the result had been cleared is
            // what made him unreachable after a call: nobody could ring him again until he happened to open and leave the call page.
            if (callIsUp()) {
                delay(1_500)
                continue
            }
            val result = OnlineApi.call("GET", "/api/call/ring", null, 25_000)
            val ring = result.json?.obj("call")
            val id = ring?.str("callId")
            if (result.ok && ring != null && id != null) {
                val from = ring.str("from") ?: "A friend"
                callId = id
                peer = from
                incomingFrom = from
                // Patch 545: a call across a side says so, and names the side, rather than looking like one person ringing.
                sideCallers = ring.arr("participants")?.strings().orEmpty()
                endedReason = ""
                problem = ""
                muted = false
                message = if (sideCallers.size > 2) "Incoming call from " + from + ", for your side." else "Incoming call from " + from + "."
                state = State.RINGING_IN
                startRing()
                say(
                    if (sideCallers.size > 2) "Incoming call from " + from + ", for your side. Answer, decline, or reply with a message."
                    else "Incoming call from " + from + ". Answer, decline, or reply with a message."
                )
                watchStatus()
            } else if (!result.ok) {
                // A server that is asleep or a line that is down: wait and ask again. Nothing is said, because nothing has happened.
                delay(3_000)
            } else {
                // The server answered at once with nothing (it has no held request to spare). A short pause keeps this from becoming a hot loop.
                delay(1_000)
            }
        }
    }

    /** Asks the server where the call stands, until it is over. This is how a phone learns it has been answered, or that it was not. */
    private fun watchStatus() {
        statusJob?.cancel()
        statusJob = scope.launch {
            while (state == State.RINGING_IN || state == State.RINGING_OUT || state == State.CONNECTED) {
                val result = OnlineApi.call("GET", "/api/call/status?callId=" + callId, null, 15_000)
                val json = result.json
                if (result.ok && json != null) {
                    // Patch 545: the side, as it stands, so somebody who answered after this phone did is on the list too.
                    // Patch 667: and said out loud when it changes, because a blind player cannot see who has come into the call or who has left it.
                    noteCallers(json.arr("participants")?.strings().orEmpty())
                    when (json.str("state")) {
                        "connected" -> if (state != State.CONNECTED) becomeConnected(json.str("peer") ?: peer)
                        "ended" -> {
                            finishCall(json.str("reason") ?: "", json.str("endedBy") ?: "", json.str("reply") ?: "")
                            return@launch
                        }
                    }
                } else if (result.error == "no_call") {
                    finishCall("gone", "", "")
                    return@launch
                }
                delay(1_200)
            }
        }
    }

    /**
     * Patch 667: who is on the call now, said out loud when it changes.
     *
     * A side call is a room that people come into and leave, and this phone polls where it stands every second or so. Without this the list changed in
     * silence: a teammate answering after him, or one stepping out because he is busy, was something he could only find by asking. The whole call is
     * named once by [callersLine] when it connects; from then on only the change is said, so it does not talk over the conversation.
     */
    private fun noteCallers(on: List<String>) {
        if (on.isEmpty()) return
        val before = sideCallers
        if (before.isEmpty()) {
            sideCallers = on
            return
        }
        if (before == on) return
        sideCallers = on
        val joined = on.filter { it !in before }
        val left = before.filter { it !in on }
        if (joined.isNotEmpty()) {
            say(if (joined.size == 1) joined[0] + " joined the call." else joined.joinToString(", ") + " joined the call.")
        }
        if (left.isNotEmpty()) {
            say(if (left.size == 1) left[0] + " left the call." else left.joinToString(", ") + " left the call.")
        }
    }

    // ------------------------------------------------------------ the three things a player does

    /** Ring a friend. The server refuses at once when their phone is not in the app, and the refusal is said as it is. */
    fun startCall(to: String) {
        if (state == State.RINGING_OUT || state == State.RINGING_IN || state == State.CONNECTED) return
        peer = to
        callId = ""
        problem = ""
        endedReason = ""
        message = "Calling " + to + "."
        state = State.RINGING_OUT
        // Patch 528: the ringback starts with the call and stops the moment it is answered, declined or over (becomeConnected and finishCall both stop it).
        startRingback()
        scope.launch {
            val result = OnlineApi.call("POST", "/api/call/start", mapOf("to" to to), 20_000)
            val id = result.json?.str("callId")
            if (result.ok && id != null) {
                callId = id
                message = "Calling " + to + ". Waiting for them to answer."
                say(message)
                watchStatus()
            } else {
                // Patch 528: the ringback stops the moment the call is refused, so a friend who is not in the app does not leave him listening to a ring
                // that is ringing nothing.
                stopRing()
                state = State.ENDED
                endedReason = result.error
                message = result.message
                say(result.message)
            }
        }
    }

    /**
     * Patch 545: call the whole side. The server rings everybody on it whose phone is in the app, and the ones it cannot reach are left out rather than
     * failing the call; if there is nobody to ring, the refusal says so and the ringback stops, the way a call to one friend already does.
     */
    fun startSideCall(matchId: String) {
        if (state == State.RINGING_OUT || state == State.RINGING_IN || state == State.CONNECTED) return
        callId = ""
        problem = ""
        endedReason = ""
        sideCallers = emptyList()
        message = "Calling your side."
        state = State.RINGING_OUT
        startRingback()
        scope.launch {
            val result = OnlineApi.call("POST", "/api/call/start-side", mapOf("matchId" to matchId), 20_000)
            val id = result.json?.str("callId")
            if (result.ok && id != null) {
                callId = id
                sideCallers = result.json?.arr("participants")?.strings().orEmpty()
                // Patch 667: how many of the side the call actually reached, said out loud, so nobody has to wonder whether the whole side is being
                // rung or only the one friend whose phone happened to be open.
                val rang = (result.json?.int("rang") ?: (sideCallers.size - 1)).coerceAtLeast(0)
                message = when (rang) {
                    0 -> "Calling your side."
                    1 -> "Calling your side. One other player is being rung."
                    else -> "Calling your side. " + rang + " other players are being rung."
                }
                say(message)
                watchStatus()
            } else {
                stopRing()
                state = State.ENDED
                endedReason = result.error
                message = result.message
                say(result.message)
            }
        }
    }

    /** Pick up a call that is ringing. */
    fun answer() {
        if (state != State.RINGING_IN) return
        stopRing()
        scope.launch {
            val result = OnlineApi.call("POST", "/api/call/answer", mapOf("callId" to callId), 15_000)
            if (result.ok) {
                becomeConnected(result.json?.str("peer") ?: peer)
                watchStatus()
            } else {
                message = result.message
                say(result.message)
                state = State.ENDED
                endedReason = result.error
            }
        }
    }

    /** Turn it down. */
    fun decline() = turnDown(false, "")

    /** Turn it down with a line instead, the way a phone's quick replies work. */
    fun replyWith(text: String) = turnDown(true, text)

    private fun turnDown(withText: Boolean, text: String) {
        if (state != State.RINGING_IN) return
        val id = callId
        stopRing()
        state = State.ENDED
        endedReason = if (withText) "replied" else "declined"
        message = if (withText) "Your message was sent." else "You declined the call."
        say(message)
        scope.launch {
            val body = LinkedHashMap<String, Any?>()
            body["callId"] = id
            if (withText) body["text"] = text.trim()
            OnlineApi.call("POST", if (withText) "/api/call/reply" else "/api/call/decline", body, 15_000)
        }
    }

    /** Hang up, or give up on a call that is still ringing. */
    fun hangUp() {
        if (state == State.IDLE) return
        val id = callId
        val wasRinging = state == State.RINGING_IN || state == State.RINGING_OUT
        stopRing()
        audio?.stop()
        audio = null
        muted = false
        state = State.ENDED
        endedReason = if (wasRinging) "cancelled" else "hung_up"
        message = if (wasRinging) "You ended the call before it was answered." else "You ended the call."
        say(message)
        if (id.isNotEmpty()) {
            scope.launch { OnlineApi.call("POST", "/api/call/end", mapOf("callId" to id), 15_000) }
        }
    }

    /** Mute or unmute this phone's microphone. Two-finger right during a match, as he asked. */
    fun toggleMute() {
        if (state != State.CONNECTED) return
        muted = !muted
        audio?.muted = muted
        say(if (muted) "Muted." else "Unmuted.")
    }

    /** Puts the call back to nothing once its page has been left, so the next one starts clean. */
    fun clear() {
        if (state != State.ENDED) return
        state = State.IDLE
        callId = ""
        peer = ""
        incomingFrom = ""
        message = ""
        problem = ""
        endedReason = ""
        muted = false
        sideCallers = emptyList()
    }

    /** Everything off: used when the online side leaves the screen. */
    fun shutdown() {
        statusJob?.cancel()
        statusJob = null
        stopRing()
        audio?.stop()
        audio = null
        if (state != State.IDLE) {
            val id = callId
            if (id.isNotEmpty()) scope.launch { OnlineApi.call("POST", "/api/call/end", mapOf("callId" to id), 8_000) }
        }
        state = State.IDLE
        callId = ""
        peer = ""
        incomingFrom = ""
        muted = false
        sideCallers = emptyList()
    }

    // ------------------------------------------------------------ connected, and ended

    private fun becomeConnected(name: String) {
        stopRing()
        if (name.isNotEmpty()) peer = name
        state = State.CONNECTED
        // Patch 545: a side call is announced as the side it is, with everybody on it by name.
        message = callersLine()
        say(message)
        val ctx = context ?: return
        val engine = CallAudio(callId, services) { text ->
            problem = text
            say(text)
        }
        audio = engine
        engine.start(ctx)
        micAllowed = engine.micAllowed
        if (!engine.micAllowed) {
            message = callersLine() + " The microphone is not allowed, so they cannot hear you."
            say("The microphone is not allowed, so they cannot hear you. You can still hear them.")
        }
    }

    private fun finishCall(reason: String, by: String, reply: String) {
        stopRing()
        audio?.stop()
        audio = null
        muted = false
        val wasConnected = state == State.CONNECTED
        state = State.ENDED
        endedReason = reason
        val who = by.ifEmpty { peer }
        val words = when (reason) {
            "declined" -> if (by.isEmpty()) "The call was declined." else who + " declined the call."
            "replied" -> if (reply.isNotEmpty()) who + " cannot talk now: " + reply else who + " cannot talk now."
            "hung_up" -> if (by.isEmpty()) "The call ended." else who + " ended the call."
            "cancelled" -> if (by.isEmpty()) "The call was cancelled." else who + " cancelled the call."
            "no_answer" -> if (who.isEmpty()) "Nobody answered." else who + " did not answer."
            "gone" -> "The call ended."
            else -> if (wasConnected) "The call ended." else "The call did not go through."
        }
        message = words
        say(words)
    }

    // ------------------------------------------------------------ the ring itself

    private fun startRing() {
        stopRing()
        val ctx = context ?: return
        val made = CallRinger(ctx)
        ringer = made
        made.ring()
    }

    /** The caller's own sound while the other phone rings: the ringback he picked, so he knows it is ringing rather than wondering whether it went. */
    private fun startRingback() {
        stopRing()
        val ctx = context ?: return
        val made = CallRinger(ctx)
        ringer = made
        made.ringback()
    }

    private fun stopRing() {
        val made = ringer ?: return
        ringer = null
        made.stop()
    }
}
