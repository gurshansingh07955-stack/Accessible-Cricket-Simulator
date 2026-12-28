package com.cricketsim.online

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.cricketsim.audio.GameServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Patch 524: the microphone and the earpiece of a voice call, and nothing else.
 *
 * TWO LOOPS, BOTH ON A BACKGROUND DISPATCHER, AND NEITHER KNOWS ABOUT SCREENS. The recording loop reads a quarter of a second of the microphone,
 * compresses it (Adpcm.kt) and posts it to the server. The playing loop asks the server for the next chunk, waits there when there is none, and
 * writes what comes back into a streaming AudioTrack. Both stop the moment [stop] is called, so a call cannot outlive its page, its match or the app.
 *
 * THE MICROPHONE IS NOT SENT WHEN NOBODY IS TALKING. A quarter second whose level is below [SILENCE] is read and dropped. Two things come of that:
 * the call costs nothing while two people are listening to a ball being bowled, and the other phone can tell when somebody is actually speaking -
 * which is what the game's own sound steps back for (see [holdVoice]). Nothing is decided on the phone about what is a word; the level is all.
 *
 * THE PHONE'S OWN ECHO CANCELLING IS ASKED FOR, AND NEVER RELIED ON. A blind player holds the phone at speaker volume, so the commentary goes into
 * the microphone along with his voice. Where the phone offers echo cancelling and noise suppression (AcousticEchoCanceler, NoiseSuppressor), this
 * asks for them; where it does not, the call still works and the other player hears some of the game. Saying otherwise would be a promise this code
 * cannot keep on every device.
 *
 * NOTHING IS WRITTEN TO DISK. The voice of a call exists as bytes in memory for a quarter of a second in each direction, which is what the server
 * does with it too (CallApi). There is no recording of a call anywhere, on either phone or on the server.
 *
 * PATCH 666, THE DELAY. Both loops used to wait for a whole round trip for every quarter second of voice, which is fine on a short line and hopeless on a
 * long one: 250 ms of speech plus a 190 ms round trip is 440 ms to carry 250 ms, so the microphone's own buffer filled up and every chunk sent was a
 * second old. Now the microphone hands its chunks to a sender and reads on (sendLoop), and both directions carry up to a second of voice per request
 * (CallFrames, and the max and batch flags in CallApi). The capture loop's work no longer depends on the line at all, and one request carries four
 * chunks instead of one.
 */
internal class CallAudio(
    private val callId: String,
    private val services: GameServices?,
    private val onProblem: (String) -> Unit
) {
    /** 16 kHz is what speech needs; anything more is bytes nobody hears on a phone speaker. */
    private val sampleRate = 16_000

    /** One chunk: a quarter of a second, which is the trade between delay and requests. */
    private val frameSamples = 4_000

    /**
     * Patch 666: how many chunks one request may carry, each way, and how many may wait to go up. Four is a second of voice, which is what one round
     * trip can afford to carry and still keep a conversation live.
     */
    private val batch = 4

    /** Below this mean level (of 32767) a quarter second is treated as silence and not sent. About -43 dBFS: a quiet room, not a whisper. */
    private val silence = 220.0

    /** How long the game's own sound stays down after the last chunk from the other player. Long enough not to pump between words, short enough to play. */
    private val holdTailMs = 900L

    /**
     * Patch 546: how loud the call is while a commentary line is speaking. A little under, not off: the words are how a blind player follows the match, and
     * the voices are the people he is playing with, so both have to be there and the match has to be the one that is easy to make out.
     */
    private val CALL_UNDER_COMMENTARY = 0.7f

    @Volatile var muted: Boolean = false
    /** False when the microphone was refused: the call still runs, and this phone only listens. */
    @Volatile var micAllowed: Boolean = true
        private set

    @Volatile private var running = false
    private var scope: CoroutineScope? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echoCanceller: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var encoding = Adpcm.State()
    /** Patch 666: what the microphone has already given and the sender has not carried yet. The oldest goes first when it is full. */
    private val outgoing = ArrayDeque<ByteArray>()
    @Volatile private var holding = false
    @Volatile private var holdUntil = 0L

    /** Starts both loops. Safe to call twice: the second call does nothing. */
    fun start(context: Context) {
        if (running) return
        running = true
        val job = SupervisorJob()
        val newScope = CoroutineScope(job + Dispatchers.IO)
        scope = newScope
        micAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micAllowed) newScope.launch { recordLoop() }
        // Patch 666: the microphone never waits for the line. It hands each chunk to the sender and reads the next one at once.
        newScope.launch { sendLoop() }
        newScope.launch { playLoop() }
        newScope.launch { holdLoop() }
    }

    /** Stops everything and gives the game's own sound back. Safe to call when nothing is running. */
    fun stop() {
        running = false
        scope?.cancel()
        scope = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        runCatching { echoCanceller?.release() }
        echoCanceller = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        releaseHold()
    }

    // ------------------------------------------------------------ up: the microphone

    private suspend fun recordLoop() {
        val recorder = openRecorder() ?: run {
            onProblem("This phone would not open the microphone, so they cannot hear you. The call is still on.")
            return
        }
        record = recorder
        val buffer = ShortArray(frameSamples)
        try {
            recorder.startRecording()
            while (running) {
                var filled = 0
                while (filled < frameSamples && running) {
                    val read = recorder.read(buffer, filled, frameSamples - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled < frameSamples) {
                    // Patch 666: a short read is the microphone having nothing yet. Without this the loop spins at full speed, which on a phone is a
                    // core burnt for nothing and everything else, the voice coming down included, made to wait for it.
                    delay(10)
                    continue
                }
                if (muted) continue
                if (level(buffer) < silence) {
                    // Patch 666: the compressor's state belongs to the speech it was last fed, so it starts again after a quiet spell instead of
                    // carrying a stale prediction into the next word.
                    encoding = Adpcm.State()
                    continue
                }
                val chunk = Adpcm.encode(buffer, 0, frameSamples, encoding)
                // Patch 666: handed to the sender, not uploaded from here. Uploading here is what made a call late: the next quarter second could not
                // be read until the last one had made a whole round trip, so on any line slower than four round trips a second the microphone's own
                // buffer filled up and every chunk sent was a second old.
                offer(chunk)
            }
        } catch (e: Exception) {
            if (running) onProblem("The microphone stopped working, so they cannot hear you. The call is still on.")
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            if (record === recorder) record = null
        }
    }

    /**
     * Patch 666: carries what the microphone has already given, and never makes the microphone wait for it.
     *
     * Up to [batch] chunks ride in one request (CallFrames, and CallApi's batch flag), so a slow line sends fewer, larger requests instead of falling a
     * little further behind every second. A chunk that cannot be sent is a syllable lost, exactly as before: one attempt, no retry, nothing kept, and
     * nothing said about it.
     */
    private suspend fun sendLoop() {
        while (running) {
            val chunks = takeBatch()
            if (chunks.isEmpty()) continue
            OnlineApi.upload("/api/call/say?callId=" + callId + "&batch=1", CallFrames.frame(chunks), "application/octet-stream", 8_000)
        }
    }

    /** One chunk for the sender, and the oldest goes when a second is already waiting: old speech is worth less than new speech. Never waits. */
    private fun offer(chunk: ByteArray) {
        synchronized(outgoing) {
            if (outgoing.size >= batch) outgoing.removeFirst()
            outgoing.addLast(chunk)
        }
    }

    /** Waits up to a second for something to send, then takes whatever else is in hand, up to [batch]. */
    private suspend fun takeBatch(): List<ByteArray> {
        val first = synchronized(outgoing) { outgoing.removeFirstOrNull() }
        if (first == null) {
            delay(1_000)
            return emptyList()
        }
        val out = ArrayList<ByteArray>(batch)
        out.add(first)
        synchronized(outgoing) {
            while (out.size < batch) {
                val next = outgoing.removeFirstOrNull() ?: break
                out.add(next)
            }
        }
        return out
    }

    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        // Patch 666: half a second of microphone, not a whole one. A buffer is only ever a backlog, so a smaller one means less stale speech if the
        // phone is ever slow, and the sender no longer makes it wait in the first place.
        val bytes = maxOf(minBuffer, frameSamples * 2 * 2)
        val wanted = intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
        for (source in wanted) {
            val made = try {
                AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bytes)
            } catch (e: Exception) {
                null
            }
            if (made != null && made.state == AudioRecord.STATE_INITIALIZED) {
                runCatching { if (AcousticEchoCanceler.isAvailable()) echoCanceller = AcousticEchoCanceler.create(made.audioSessionId) }
                runCatching { if (NoiseSuppressor.isAvailable()) noiseSuppressor = NoiseSuppressor.create(made.audioSessionId) }
                runCatching { echoCanceller?.enabled = true }
                runCatching { noiseSuppressor?.enabled = true }
                return made
            }
            runCatching { made?.release() }
        }
        return null
    }

    private fun level(buffer: ShortArray): Double {
        var total = 0L
        for (s in buffer) total += abs(s.toInt()).toLong()
        return total.toDouble() / buffer.size
    }

    // ------------------------------------------------------------ down: the other player

    private suspend fun playLoop() {
        var misses = 0
        while (running) {
            val askedAt = System.currentTimeMillis()
            val got = OnlineApi.download("/api/call/hear?callId=" + callId + "&max=" + batch, 12_000)
            if (!got.ok) {
                misses++
                if (misses >= 12) {
                    onProblem("The call lost its connection.")
                    return
                }
                delay(400)
                continue
            }
            misses = 0
            val bytes = got.bytes
            if (bytes == null || bytes.isEmpty()) {
                // Patch 666: an empty answer is normally the server's own three second hold coming back with nothing, and asking again at once is
                // right. An answer that came back in a flash means the server had no held request to spare, and hammering it would only make that
                // worse for every call on it.
                if (System.currentTimeMillis() - askedAt < 300L) delay(200)
                continue
            }
            // Patch 666: one answer may carry up to a second of voice. It says so in its content type, so an answer of one chunk is read exactly as it
            // always was and neither side has to guess at the bytes.
            val chunks = if (got.contentType.contains("batch")) CallFrames.unframe(bytes) else listOf(bytes)
            for (chunk in chunks) {
                val pcm = ShortArray(frameSamples)
                val count = Adpcm.decode(chunk, pcm, 0)
                if (count > 0) play(pcm, count)
            }
        }
    }

    private suspend fun play(pcm: ShortArray, count: Int) {
        val out = track ?: openTrack().also { track = it } ?: return
        holdVoice()
        runCatching { out.write(pcm, 0, count) }
    }

    private fun openTrack(): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val made = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                // Patch 666: half a second of playback buffer, not a whole one, so a batch of chunks is heard rather than parked.
                .setBufferSizeInBytes(maxOf(minBuffer, frameSamples * 2 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            null
        }
        if (made == null || made.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { made?.release() }
            return null
        }
        made.play()
        return made
    }

    // ------------------------------------------------------------ the game's own sound

    /**
     * Somebody on the call is speaking, so the match steps back a little: the crowd dips and the music ducks, and the commentary carries on (patch 546,
     * SoundEngine.callHoldStart). Taken only while there is voice and given back shortly after the last of it, exactly as before; what changed is that a
     * call no longer stops the words a blind player is following the match by.
     */
    private fun holdVoice() {
        holdUntil = System.currentTimeMillis() + holdTailMs
        if (!holding) {
            holding = true
            services?.sound?.callHoldStart()
        }
        // Patch 546: the voices sit a little under the commentary while it speaks, so both can be heard and the match stays the thing that is intelligible.
        val speaking = services?.sound?.commentaryIsSpeaking() == true
        runCatching { track?.setVolume(if (speaking) CALL_UNDER_COMMENTARY else 1f) }
    }

    private fun releaseHold() {
        if (!holding) return
        holding = false
        services?.sound?.callHoldEnd()
        runCatching { track?.setVolume(1f) }
    }

    private suspend fun holdLoop() {
        while (running) {
            delay(200)
            if (holding && System.currentTimeMillis() > holdUntil) releaseHold()
        }
    }
}
