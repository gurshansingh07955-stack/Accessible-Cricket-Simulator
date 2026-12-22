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
                if (filled < frameSamples) continue
                if (muted) continue
                if (level(buffer) < silence) continue
                val chunk = Adpcm.encode(buffer, 0, frameSamples, encoding)
                // One attempt, no retry and no announcement: a chunk that does not arrive is a syllable lost, and the call carries on.
                OnlineApi.upload("/api/call/say?callId=" + callId, chunk, "application/octet-stream", 8_000)
            }
        } catch (e: Exception) {
            if (running) onProblem("The microphone stopped working, so they cannot hear you. The call is still on.")
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            if (record === recorder) record = null
        }
    }

    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val bytes = maxOf(minBuffer, frameSamples * 2 * 4)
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
            val got = OnlineApi.download("/api/call/hear?callId=" + callId, 12_000)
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
            if (bytes == null || bytes.isEmpty()) continue
            val pcm = ShortArray(frameSamples)
            val count = Adpcm.decode(bytes, pcm, 0)
            if (count > 0) play(pcm, count)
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
                .setBufferSizeInBytes(maxOf(minBuffer, frameSamples * 2 * 4))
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
