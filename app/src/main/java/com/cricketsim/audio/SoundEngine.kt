package com.cricketsim.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.cricketsim.logic.BallFacts
import com.cricketsim.persistence.CrashGuard
import com.cricketsim.logic.CommentaryCategory
import com.cricketsim.logic.CommentaryPair
import com.cricketsim.logic.CommentaryLibrary
import com.cricketsim.logic.MusicRotation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * The Android counterpart of helpers/audioManager.tsx and
 * helpers/commentaryVoice.tsx. It is a rewrite around Android's audio
 * APIs, not a translation of Web Audio, but it keeps the web's behaviour
 * and constants:
 *
 * - ONE-SHOT EFFECTS. Recordings (bat hit, cheers, coin flip, thunder)
 *   play through SoundPool; everything else, and every recording's
 *   stand-in, is synthesized PCM (Synth) played through AudioTrack.
 *   Outcome sounds follow the web's mapping: wicket = the wicket sweep
 *   then a big roar 800ms later; a six = boundary arpeggio then a big roar
 *   500ms later; a four/five = boundary then a small cheer; anything else
 *   = bat hit. Each also ducks then swells the crowd exactly as the web
 *   does.
 * - TIMING TICK. A pre-built low-latency AudioTrack per tick, replayed by
 *   rewinding it, so the pulse fires as close to instantly as Android
 *   allows. The accented final pulse is what lets you find the beat by
 *   ear. See INPUT LATENCY below.
 * - AIM TONE. A continuous, non-speech tone used by the pitching/batting
 *   two-finger drag gestures (see PitchingScreen's AimStep) — a short
 *   looping sine (Synth.aimTone) whose PLAYBACK RATE is set live as the
 *   drag moves, exactly the same AudioTrack.setPlaybackRate mechanism the
 *   crowd bed's tension creep already uses, just swept across a much
 *   wider range so the pitch change is obvious rather than subtle. It
 *   never speaks during the drag itself — see updateAimTone's doc
 *   comment for why. It can never outlive its gesture: besides the
 *   screens stopping it on release, cancel and disposal, the app going to
 *   the background stops it and a watchdog cuts it off if nothing has
 *   touched it for AIM_TONE_WATCHDOG_MS (see startAimTone).
 * - CROWD AMBIENCE. A looping bed whose volume is the product of four
 *   things, recomputed together so they never fight: tension (the crowd's
 *   mood, from match closeness), ducking (a dip under commentary and
 *   effects), swelling (a boost after a boundary or wicket) and the
 *   user's crowd-volume setting; its playback rate also creeps up with
 *   tension. All the web's constants are kept. One improvement: ducking
 *   is a COUNT of things asking for quiet, not a single flag, because on
 *   the web a short effect-duck ending could un-duck the crowd in the
 *   middle of a commentary sequence.
 * - RAIN. A looping rain bed plus a thunder crack, ducking the crowd for
 *   as long as it runs.
 * - FADING-OUT LOOPS. Stopping the crowd or rain fades it out over about a
 *   second and only then really stops the player. During that second the
 *   channel is no longer the crowd's or rain's own, so it is tracked in
 *   `retiringChannels`: pausing for the background pauses it too, and
 *   release() stops it on the spot. Without that, closing the app inside
 *   the fade (which is exactly what happens when the match screen leaves
 *   composition as the activity is destroyed) cancelled the delayed stop
 *   and left the bed playing with nothing holding it.
 * - COMMENTARY. The AI voice duo clips, queued so a wicket's comment, an
 *   over-complete comment and an innings-break comment play as one
 *   conversation rather than over each other; the crowd ducks for the
 *   whole sequence. Each clip plays from the bundled, encrypted audio pack
 *   (AudioPack.kt) when it contains that clip — instant, offline, straight
 *   from memory via a custom MediaDataSource, no temp file — and otherwise
 *   STREAMS from the web app's host. A clip that can't be played either
 *   way is skipped. There is no text-to-speech fallback for these on
 *   purpose: the same line is already on screen and spoken by TalkBack,
 *   and a second synthetic voice would just talk over it.
 * - DECISION REVIEW SYSTEM (see DrsSystem.kt / DrsScreens.kt — Android
 *   only, no web-app equivalent). Three new one-shot recordings
 *   (RecordedAsset.DRS_THIRD_UMPIRE_CHECK / DRS_FIRECRACKER / DRS_LOSE /
 *   DRS_UMPIRES_CALL_AGAINST, all four via the same SoundPool path as
 *   THUNDER etc.) plus two longer ones played as plain, non-looping
 *   MediaPlayer instances sized to the review's own fixed 10-second
 *   length (DRS_HEARTBEAT, DRS_BGM — see startDrsReviewAudio). The crowd
 *   ducks for as long as the heartbeat/bgm play, same convention as every
 *   other effect. The music bed is deliberately quiet (DRS_BGM_GAIN) —
 *   it adds tension under the heartbeat and the spoken tracking steps,
 *   not over them.
 *
 * INPUT LATENCY. Android audio output has latency the web doesn't (tens
 * of milliseconds, device-dependent). The timing score is measured against
 * the SCHEDULED pulse time, so a tick that sounds late makes a player who
 * taps on the sound systematically late. The haptic buzz is unaffected.
 * If that turns out to matter on real devices, compensate with the
 * *_INPUT_LATENCY_COMPENSATION_MS constants in the two timing screens.
 *
 * Everything is on the main thread (MediaPlayer, SoundPool and
 * AudioTrack calls are cheap; asset downloads use withContext).
 */
class SoundEngine(context: Context) {

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var settings: GameSettings = GameSettings()
        private set

    private var paused = false

    // --- Synthesized buffers ---

    private enum class Fx { TICK, TICK_ACCENT, BAT_HIT, BOUNDARY, WICKET, WHOOSH, CHEER_BIG, CHEER_SMALL, COIN, THUNDER, RAIN, CROWD, AIM_TONE, SIREN, GLOVES, CELEBRATION, GAVEL }

    private val synthCache = HashMap<Fx, ShortArray>()

    private fun pcmFor(fx: Fx): ShortArray = synchronized(synthCache) {
        synthCache.getOrPut(fx) {
            when (fx) {
                Fx.TICK -> Synth.tick(false)
                Fx.TICK_ACCENT -> Synth.tick(true)
                Fx.BAT_HIT -> Synth.batHit()
                Fx.BOUNDARY -> Synth.boundary()
                Fx.WICKET -> Synth.wicket()
                Fx.WHOOSH -> Synth.whoosh()
                Fx.CHEER_BIG -> Synth.cheer(true)
                Fx.CHEER_SMALL -> Synth.cheer(false)
                Fx.COIN -> Synth.coin()
                Fx.THUNDER -> Synth.thunder()
                Fx.RAIN -> Synth.rainLoop()
                Fx.CROWD -> Synth.crowdBed()
                Fx.AIM_TONE -> Synth.aimTone()
                Fx.SIREN -> Synth.siren()
                Fx.GLOVES -> Synth.gloves()
                Fx.CELEBRATION -> Synth.celebration()
                Fx.GAVEL -> Synth.gavel()
            }
        }
    }

    private val effectAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val speechAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun buildTrack(pcm: ShortArray, looping: Boolean, lowLatency: Boolean): AudioTrack? = try {
        val builder = AudioTrack.Builder()
            .setAudioAttributes(effectAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Synth.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
        if (lowLatency && Build.VERSION.SDK_INT >= 26) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val track = builder.build()
        track.write(pcm, 0, pcm.size)
        if (looping) track.setLoopPoints(0, pcm.size, -1)
        track
    } catch (e: Exception) {
        null
    }

    // --- Settings, lifecycle ---

    fun applySettings(new: GameSettings) {
        val old = settings
        settings = new
        if (old.soundEffects && !new.soundEffects) {
            stopMenuMusic()
            stopCrowdAmbience()
            stopRainAmbience()
            stopAimTone()
            stopDrsReviewAudio()
        }
        if (old.aiCommentaryMode != AiCommentaryMode.OFF && new.aiCommentaryMode == AiCommentaryMode.OFF) {
            stopCommentary()
        }
        if (old.crowdVolume != new.crowdVolume) applyCrowdGain(0.3f)
        if (old.musicVolume != new.musicVolume) musicRamp?.rampTo(musicTarget(), 0.3f)
    }

    /**
     * Builds every synthesized buffer off the main thread, the timing ticks,
     * and loads the recordings the pack has. Cheap to call more than once.
     *
     * Patch 414: nothing is fetched any more. The crowd and rain beds used to be downloaded here in the background so that a
     * later lookup would find a file; a bed the pack does not have is now the synthesised one, which is what played when the
     * network was slow or absent and now also when the pack is.
     */
    fun warmUp() {
        scope.launch {
            // Patch 521: the two timing ticks are built FIRST, and each synthesized buffer is built on its own, so that one
            // that will not build cannot take the rest of the warm-up - the ticks included - down with it. The ticks used to
            // come after the whole buffer sweep, so a single failure in it meant no tick for the rest of the process.
            if (tickTrack == null) buildTickTrack(accent = false)
            if (accentTickTrack == null) buildTickTrack(accent = true)
            withContext(Dispatchers.Default) { Fx.values().forEach { runCatching { pcmFor(it) } } }
            val assets = if (USE_USER_SOUNDS) ONE_SHOT_ASSETS + USER_ONE_SHOTS else ONE_SHOT_ASSETS
            val loads = assets.map { asset -> launch { loadOneShot(asset) } }
            launch {
                loads.forEach { it.join() }
                // Patch 414: one line about what the pack did not have, written once the answers are all in, so the report
                // names the missing sounds instead of leaving them to be guessed at from what was heard.
                noteMissingSounds()
            }
        }
    }

    /**
     * The app left the foreground: nothing may keep making noise behind
     * another app. The crowd and rain are paused (and come back on
     * foregrounding); anything fading out is paused too; the aim tone, the
     * review's heartbeat/music and commentary are simply stopped, since
     * resuming them mid-gesture/mid-clip would be meaningless.
     */
    fun onAppBackgrounded() {
        paused = true
        crowdChannel?.pause()
        musicChannel?.pause()
        rainChannel?.pause()
        retiringChannels.toList().forEach { it.pause() }
        stopAimTone()
        stopDrsReviewAudio()
        stopCommentary()
        // Patch 462: the music is a one-shot with no pause state of its own, so it is stopped rather than resumed, like the anthem.
        stopMatchMusic()
        stopAnthem()
    }

    fun onAppForegrounded() {
        paused = false
        crowdChannel?.resume()
        musicChannel?.resume()
        rainChannel?.resume()
    }

    fun release() {
        stopCommentary()
        // Patch 458: a chant or a roar still sounding when the match screen goes is the one sound that would otherwise outlive the engine.
        stopChant()
        stopMilestoneCelebration()
        // Patch 462: and the match music, for the same reason.
        stopMatchMusic()
        stopAnthem()
        crowdRamp?.cancel()
        crowdRamp = null
        rainRamp?.cancel()
        rainRamp = null
        crowdChannel?.stop()
        crowdChannel = null
        rainChannel?.stop()
        rainChannel = null
        // Anything still fading out has a delayed stop that cancelling the
        // scope below would drop — stop it now instead.
        retiringChannels.toList().forEach { it.stop() }
        retiringChannels.clear()
        aimWatchdog?.cancel()
        aimWatchdog = null
        aimToneChannel?.stop()
        aimToneChannel = null
        stopDrsReviewAudio()
        runCatching { tickTrack?.release() }
        runCatching { accentTickTrack?.release() }
        runCatching { soundPool.release() }
        scope.cancel()
    }

    /** Runs `block` after `delayMs`, on the main thread, cancelled with the engine. */
    fun schedule(delayMs: Long, block: () -> Unit) {
        scope.launch {
            delay(delayMs)
            block()
        }
    }

    // --- Recorded one-shots (SoundPool) ---

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(effectAttributes)
        .build()
    private val soundIds = HashMap<RecordedAsset, Int>()
    private val loadedSoundIds = HashSet<Int>()

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) synchronized(loadedSoundIds) { loadedSoundIds.add(sampleId) }
        }
    }

    /**
     * Patch 414: the pack, or nothing. Your own sounds used to be the only ones that never went to the network; now every
     * recording is looked for in the same two places and a miss is remembered for the report.
     */
    private suspend fun loadOneShot(asset: RecordedAsset) {
        val source = AudioAssets.find(appContext, asset)
        if (source == null) {
            missingSounds.add(asset)
            return
        }
        val id = when (source) {
            is AssetSource.Raw -> soundPool.load(appContext, source.resId, 1)
            is AssetSource.Local -> soundPool.load(source.file.absolutePath, 1)
            is AssetSource.Bytes -> loadBytesIntoSoundPool(source.bytes)
        }
        soundIds[asset] = id
    }

    // Patch 414: the recordings the pack did not have. Filled while the sounds load, read once afterwards, so the report
    // carries one line naming them rather than one line each.
    private val missingSounds = java.util.Collections.synchronizedSet(java.util.LinkedHashSet<RecordedAsset>())

    /** Patch 414: one line naming every sound the pack did not have, or nothing at all when it had them all. */
    private fun noteMissingSounds() {
        val missing = synchronized(missingSounds) { missingSounds.toList() }
        if (missing.isEmpty()) return
        runCatching {
            CrashGuard.recordAudioNote(
                appContext,
                "the pack has no sound for " + missing.size + " of the game's effects (" +
                    missing.joinToString(", ") { it.fileName } +
                    "); each one plays its own stand-in, or stays silent where it has none"
            )
        }
    }

    /**
     * Patch 414: what to play when the pack does not have a recording at all.
     *
     * Only the sounds that used to fall through to silence are here. Every site that already had a stand-in of its own keeps
     * it, so nothing is played twice and no sound the pack does provide is touched. A new recording needs an entry here, and
     * a `null` is a deliberate choice that silence is better than the nearest synthesised sound.
     */
    private fun standInFor(asset: RecordedAsset): Fx? = when (asset) {
        RecordedAsset.US_BAT_SWING, RecordedAsset.US_BOWL_RELEASE -> Fx.WHOOSH
        RecordedAsset.US_MENU_OPEN -> Fx.TICK
        RecordedAsset.BIG_ROAR -> Fx.CHEER_BIG
        RecordedAsset.AUCTION_GAVEL -> Fx.GAVEL
        RecordedAsset.DRS_LOSE, RecordedAsset.DRS_UMPIRES_CALL_AGAINST -> Fx.CHEER_SMALL
        else -> null
    }

    /** Patch 414: the recording if the pack has it, and the stand-in above if it does not. */
    private fun playRecordedOrStandIn(asset: RecordedAsset, gain: Float) {
        if (playRecorded(asset, gain)) return
        val standIn = standInFor(asset) ?: return
        playPcm(standIn, gain)
    }

    /**
     * SoundPool only loads from a path or file descriptor, never from a
     * plain byte array, so the decrypted bytes are written to a short-lived
     * temp file, loaded, then removed — SoundPool copies the audio into its
     * own buffers once loaded, so the temp file is only needed for that
     * brief window, and this is the only place a plaintext copy of any
     * bundled sound ever touches disk.
     */
    private suspend fun loadBytesIntoSoundPool(bytes: ByteArray): Int = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("sfx_", ".mp3", appContext.cacheDir)
        temp.writeBytes(bytes)
        val id = soundPool.load(temp.absolutePath, 1)
        scope.launch {
            delay(5_000)
            runCatching { temp.delete() }
        }
        id
    }

    /** Plays a recording if it has loaded. Returns false if it isn't ready (so the caller can use a stand-in). */
    private fun playRecorded(asset: RecordedAsset, gain: Float): Boolean {
        val id = soundIds[asset] ?: return false
        val ready = synchronized(loadedSoundIds) { id in loadedSoundIds }
        if (!ready) return false
        soundPool.play(id, gain, gain, 1, 0, 1f)
        return true
    }

    // --- Synthesized one-shots ---

    private fun playPcm(fx: Fx, gain: Float) {
        val pcm = pcmFor(fx)
        val track = buildTrack(pcm, looping = false, lowLatency = false) ?: return
        runCatching {
            track.setVolume(gain)
            track.play()
        }
        val lifetimeMs = pcm.size * 1000L / Synth.SAMPLE_RATE + 300L
        scope.launch {
            delay(lifetimeMs)
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    // --- The timing tick ---

    private var tickTrack: AudioTrack? = null
    private var accentTickTrack: AudioTrack? = null

    /**
     * Patch 521: builds the tick's own track, the first time one is wanted as well as during the warm-up.
     *
     * Low latency first, because that is what makes a pulse land where it was scheduled; a plain track if the device will
     * not have that one, because a slightly late tick is worth more than none. The track is kept, so in a whole process this
     * normally builds each of the two once.
     */
    private fun buildTickTrack(accent: Boolean): AudioTrack? {
        val pcm = pcmFor(if (accent) Fx.TICK_ACCENT else Fx.TICK)
        val track = buildTrack(pcm, looping = false, lowLatency = true)
            ?: buildTrack(pcm, looping = false, lowLatency = false)
        if (accent) {
            if (accentTickTrack == null) accentTickTrack = track
            return accentTickTrack
        }
        if (tickTrack == null) tickTrack = track
        return tickTrack
    }

    /**
     * One pulse of the batting/fielding rhythm. The accent is the final pulse.
     *
     * Patch 521: THE TICK NEVER GOES SILENT, and it never waits for the buzz. Until now the audible pulse had exactly one
     * way to sound - the pre-built low-latency track - and every failure in that one way was swallowed: `?: return` when
     * the track was missing, runCatching when its play call failed. A phone whose track would not build, or whose warm-up
     * never reached it, gave a rhythm with a buzz and no beep at all, and a player with vibration off had nothing left to
     * play by. There are two ways now, and the second is the same one-shot path every other effect in the engine already
     * uses, so a pulse is heard even when the track is not there.
     */
    fun playTimingTick(accent: Boolean) {
        if (!settings.soundEffects) return
        val track = (if (accent) accentTickTrack else tickTrack) ?: buildTickTrack(accent)
        if (track != null && playStatic(track)) return
        playPcm(if (accent) Fx.TICK_ACCENT else Fx.TICK, 1f)
    }

    /** Rewinds and fires a pre-built static track. False, never an exception, when the device will not play it. */
    private fun playStatic(track: AudioTrack): Boolean = runCatching {
        track.stop()
        track.reloadStaticData()
        track.setVolume(1f)
        track.play()
        true
    }.getOrDefault(false)

    /**
     * Patch 521: opens the audio path just before a rhythm starts.
     *
     * A phone lets its audio output go to sleep between sounds, and the first pulse of a rhythm comes after a silent wait:
     * the lead-in, and on the fielding page the call before it. On some devices that first play is swallowed while the
     * output wakes up, which is a missing pulse at the very moment the rhythm is being learned, and the player with
     * vibration off has nothing else to go on. Playing the tick's own track once at zero volume opens the path, so the
     * first pulse that matters is heard.
     */
    fun primeTimingTicks() {
        if (!settings.soundEffects) return
        val track = tickTrack ?: buildTickTrack(accent = false) ?: return
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.setVolume(0f)
            track.play()
        }
    }

    // --- Match effects ---

    fun playBallDelivery() {
        if (!settings.soundEffects) return
        // The bowler's run-up, as the delivery starts and the batter's choices open. The old whoosh if there is none.
        if (!playRecorded(RecordedAsset.US_BOWLER_STEPS, USER_SOUND_GAIN)) playPcm(Fx.WHOOSH, MASTER)
    }

    /** The bat swinging, as the batter chooses his intent. */
    fun playBatSwing() {
        if (!settings.soundEffects) return
        playRecordedOrStandIn(RecordedAsset.US_BAT_SWING, USER_SOUND_GAIN)
    }

    /** The ball leaving the bowler's hand: the moment the shot, its intent and its timing are all done. */
    fun playBowlRelease() {
        if (!settings.soundEffects) return
        playRecordedOrStandIn(RecordedAsset.US_BOWL_RELEASE, USER_SOUND_GAIN)
    }

    /** A menu opening. */
    fun playMenuOpen() {
        if (!settings.soundEffects) return
        playRecordedOrStandIn(RecordedAsset.US_MENU_OPEN, USER_SOUND_GAIN)
    }

    /**
     * Patch 420: the end-of-over sting. A short three-note arpeggio that marks the end of an over without saying anything.
     *
     * It is a one-shot beside the OVER_COMPLETE line, not a line in the commentary queue: it returns immediately, so it cannot
     * delay the next ball, and it cannot cut a line short. It plays at the same instant as the over line, at a level well
     * below the voice, so it marks the moment without covering the words.
     *
     * It is decorative, so a pack without it means silence and a line in the report - which patch 414 already writes for
     * every recording the pack is missing, and this one is loaded with the rest so it is named there. OVER_STING is
     * deliberately not in standInFor: a substitute would be a different sound, and this one carries no information that
     * silence would lose.
     */
    fun playOverSting() {
        if (!settings.soundEffects) return
        // The two numbers his ear owns, both named in one place below: how long after the over line, and how loud.
        val delayMs = OVER_STING_DELAY_MS
        if (delayMs <= 0L) {
            playRecordedOrStandIn(RecordedAsset.OVER_STING, OVER_STING_GAIN)
        } else {
            schedule(delayMs) { playRecordedOrStandIn(RecordedAsset.OVER_STING, OVER_STING_GAIN) }
        }
    }

    /** Many fielders appealing for an out together (a different recording each time). */
    fun playAppeal() {
        // Patch 503: an appeal is the one moment with a hard deadline (the umpire speaks about 1.7 seconds later).
        stopChatter()
        if (!settings.soundEffects) return
        for (asset in APPEAL_ASSETS.shuffled()) {
            if (playRecorded(asset, 0.95f)) {
                duckFor(1800)
                return
            }
        }
    }

    /**
     * The umpires' recorded voices (see audio/UmpireLines.kt): one queue on its own player, so a line never cuts off
     * another. Different voices from the commentators and the auctioneer.
     */
    internal val umpireVoice: AuctionVoice by lazy { AuctionVoice(appContext) }

    /** Says the clips in order in the umpire's voice. False if any is missing (or sound effects are off): the caller then speaks the text itself. */
    fun playUmpire(vararg clipIds: String): Boolean {
        // Patch 503: the umpire owns the audio outright. Chatter is stopped for him, never ducked under him.
        stopChatter()
        if (!settings.soundEffects) return false
        return umpireVoice.play(clipIds.toList())
    }

    // ---- The career press conference: the reporters and the player share one queue (a clip cuts off the one before), the room's own
    // sounds (camera flashes, murmur, a hush, applause) have another, so a sound can play under or between the voices.
    internal val pressVoice: AuctionVoice by lazy { AuctionVoice(appContext) }
    internal val pressRoom: AuctionVoice by lazy { AuctionVoice(appContext) }

    /** True if this press conference clip is in the audio pack and sound effects are on. */
    fun hasPressClip(id: String): Boolean = settings.soundEffects && AudioPack.bytesFor(appContext, "$id.mp3") != null

    /** Plays a press conference voice clip now, cutting off the one before. False if it is missing (or sound effects are off): the caller then speaks the text itself. */
    fun playPress(id: String): Boolean {
        if (!settings.soundEffects) return false
        return pressVoice.play(listOf(id), interrupt = true)
    }

    /** A press room sound (press_camera, press_murmur, press_hush, press_applause). False if it is missing; nothing is said instead. */
    fun playPressRoom(id: String): Boolean {
        if (!settings.soundEffects) return false
        return pressRoom.play(listOf(id), interrupt = true)
    }

    fun isPressSpeaking(): Boolean = pressVoice.isSpeaking

    /** The toss presentation (patch 132): the presenter's and the captains' clips one after the other, cutting off whatever was playing. False if one is missing or sound effects are off. */
    fun playToss(ids: List<String>): Boolean {
        if (!settings.soundEffects) return false
        return pressVoice.play(ids, interrupt = true)
    }

    /** The same, after whatever is already playing. */
    fun queueToss(ids: List<String>): Boolean {
        if (!settings.soundEffects) return false
        return pressVoice.play(ids, interrupt = false)
    }

    /** Stops the voices only; a room sound that is playing finishes (the applause as the page closes). */
    fun stopPressVoice() {
        pressVoice.stop()
    }

    fun stopPress() {
        pressVoice.stop()
        pressRoom.stop()
    }

    // True from the moment the no-ball siren sounds until the ball it was for has been
    // resolved, so the same no-ball is never given two sirens (see takeSirenSounded).
    private var sirenSounded = false

    /**
     * The no-ball siren. Ducks the crowd so it cuts through, and buzzes. When the user is
     * batting it sounds the moment the delivery is revealed (BattingScreen), before the shot
     * is chosen; when the user is bowling it sounds as the ball is resolved
     * (MatchAudioDirector.onBallResolved).
     */
    fun playNoBallSiren() {
        if (!settings.soundEffects) return
        sirenSounded = true
        // Your no-ball recording and the old siren take turns at random (both are liked).
        if (!(Math.random() < 0.5 && playRecorded(RecordedAsset.US_NOBALL, USER_SOUND_GAIN))) playPcm(Fx.SIREN, MASTER * 1.4f)
        duckFor(1700)
        vibrate(120, 80, 120)
    }

    /**
     * True (once) if the siren already sounded for the ball now being resolved; the caller
     * then does not sound it again. Always clears the flag.
     */
    fun takeSirenSounded(): Boolean {
        val was = sirenSounded
        sirenSounded = false
        return was
    }

    /** The stumps are hit: your "bowled" sound (the old wicket sound if it is missing). Played in an LBW review at "Wickets: hitting". */
    fun playBowledHit() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.US_BOWLED, HIGHLIGHT_GAIN)) playPcm(Fx.WICKET, MASTER)
        duckFor(300)
    }

    /** The bat is involved (a spike in a review): your "edge of bat" sound (the old bat hit if it is missing). Played in an LBW or caught-behind review at "There is a spike". */
    fun playEdgeHit() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.US_EDGE_OF_BAT, USER_SOUND_GAIN)) playPcm(Fx.BAT_HIT, MASTER)
        duckFor(250)
    }

    /** Plays a recording with separate left and right volumes (pan: -1 = left, 0 = centre, 1 = right) and a playback rate. The louder side keeps full `gain`. False if not loaded. */
    private fun playRecordedPanned(asset: RecordedAsset, gain: Float, pan: Float, rate: Float): Boolean {
        val id = soundIds[asset] ?: return false
        val ready = synchronized(loadedSoundIds) { id in loadedSoundIds }
        if (!ready) return false
        val left = if (pan > 0f) gain * (1f - pan) else gain
        val right = if (pan < 0f) gain * (1f + pan) else gain
        soundPool.play(id, left.coerceIn(0f, 1f), right.coerceIn(0f, 1f), 1, 0, rate)
        return true
    }

    /**
     * The stadium celebration (patch 175): a stadium horn and a drum, started together, each played two or three times in a row, quietly. The horn is one of the two
     * horn clips and the drum is the first or the fourth drum clip, chosen at random. They sit on opposite sides (one in the left speaker, one in the right) and swap sides
     * on every repeat, each repeat a little quieter and a touch different in pitch. Used for a 90+ player's entrance and for milestones (see MatchAudioDirector).
     */
    fun playStadiumCelebration() {
        if (!USE_STADIUM_CELEBRATION || !settings.soundEffects) return
        val firstHorn = Math.random() < 0.5
        val horn = if (firstHorn) RecordedAsset.STADIUM_HORN_1 else RecordedAsset.STADIUM_HORN_2
        val hornNorm = if (firstHorn) HORN_NORM_1 else HORN_NORM_2
        val firstDrum = Math.random() < 0.5
        val drum = if (firstDrum) RecordedAsset.STADIUM_DRUM_1 else RecordedAsset.STADIUM_DRUM_4
        val drumNorm = if (firstDrum) DRUM_NORM_1 else DRUM_NORM_4
        val hornReps = if (Math.random() < 0.5) 2 else 3
        val drumReps = if (Math.random() < 0.5) 2 else 3
        val hornStartsLeft = Math.random() < 0.5
        scope.launch {
            for (i in 0 until hornReps) {
                if (paused) return@launch
                val onLeft = (i % 2 == 0) == hornStartsLeft
                val fade = Math.pow(STADIUM_REP_FALLOFF.toDouble(), i.toDouble()).toFloat()
                playRecordedPanned(horn, HORN_LEVEL * hornNorm * fade, if (onLeft) -STADIUM_PAN else STADIUM_PAN, 0.98f + Math.random().toFloat() * 0.04f)
                if (i < hornReps - 1) delay(HORN_GAP_MS)
            }
        }
        scope.launch {
            for (j in 0 until drumReps) {
                if (paused) return@launch
                val onLeft = (j % 2 == 0) != hornStartsLeft
                val fade = Math.pow(STADIUM_REP_FALLOFF.toDouble(), j.toDouble()).toFloat()
                playRecordedPanned(drum, DRUM_LEVEL * drumNorm * fade, if (onLeft) -STADIUM_PAN else STADIUM_PAN, 0.98f + Math.random().toFloat() * 0.04f)
                if (j < drumReps - 1) delay(DRUM_GAP_MS)
            }
        }
    }

    /**
     * Patch 458: the crowd chanting a player's title.
     *
     * The three rules live here rather than at each call site, because each one is about what the player hears at that instant:
     *  - never over a commentary line. A chant that arrives while a line is speaking is dropped, not queued: the ball's line is the news and a chant is colour.
     *  - one at a time, with a gap. A chant that arrives while one is sounding, or within CHANT_GAP_MS of the last one ending, is dropped, so a six off the first ball
     *    of an over cannot stack on an entrance chant.
     *  - at the level he approved: CHANT_SHARE of the crowd bed's own gain, so it reads as the crowd and not as an effect laid over it.
     *
     * Returns true only if it actually started, so a caller that wants to know (a test, or a future rule) can.
     */
    fun playTitleChant(clipName: String): Boolean {
        if (!settings.soundEffects) return false
        if (commentaryPlaying || chantPlaying) return false
        if (SystemClock.elapsedRealtime() - chantEndedAt < CHANT_GAP_MS) return false
        val bytes = AudioPack.bytesFor(appContext, clipName) ?: return false
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(effectAttributes)
            player.setDataSource(ByteArrayMediaDataSource(bytes))
            val level = chantLevel()
            player.setVolume(level, level)
            player.setOnPreparedListener { if (!paused) it.start() else stopChant() }
            player.setOnCompletionListener { finishChant(player) }
            player.setOnErrorListener { _, _, _ ->
                CrashGuard.recordAudioNote(appContext, "chant could not play: " + clipName)
                finishChant(player)
                true
            }
            chantPlayer = player
            chantPlaying = true
            player.prepareAsync()
            true
        } catch (e: Throwable) {
            CrashGuard.recordAudioNote(appContext, "chant could not be prepared: " + clipName + ": " + e.javaClass.name)
            runCatching { player.release() }
            chantPlaying = false
            false
        }
    }

    /**
     * Patch 507: a chant waits for the commentary line instead of being dropped.
     *
     * It used to be dropped whenever a line was speaking, and both moments a chant is wanted - a titled player walking out, and a four or a six - happen
     * while the commentary is speaking. So the six recordings were in the pack and the code asked for them correctly, and the rule that protects the
     * ball's line silenced every one of them. This waits the line out, the way a chatter line does, and gives up after about twelve seconds rather than
     * holding a chant for a whole over. The one-at-a-time rule and the gap between chants are unchanged: those are what stop it becoming wallpaper.
     */
    fun playTitleChantWhenClear(clipName: String) {
        if (!settings.soundEffects) return
        if (!commentaryPlaying) {
            playTitleChant(clipName)
            return
        }
        // Patch 509: held, not polled. The twelve-second ceiling 507 gave this was the same fault the chatter had: at a boundary the queue is the ball's line
        // plus the boundary line and often a milestone after it, four or five seconds each, so the chant gave up before the sequence it was waiting for ended.
        pendingChant = clipName
        val token = ++pendingChantToken
        scope.launch {
            delay(CHATTER_GIVE_UP_MS)
            if (token == pendingChantToken && pendingChant == clipName) pendingChant = null
        }
    }

    /** Patch 509: the commentary sequence has finished. If a chant was waiting for that, the crowd sings now. */
    private fun startPendingChant() {
        val clipName = pendingChant ?: return
        pendingChant = null
        pendingChantToken++
        playTitleChant(clipName)
    }

    private fun finishChant(player: MediaPlayer) {
        if (chantPlayer !== player) return
        chantPlaying = false
        chantEndedAt = SystemClock.elapsedRealtime()
        chantPlayer = null
        runCatching { player.release() }
    }

    /** Stops a chant that is still sounding. Safe to call at any time. */
    fun stopChant() {
        val player = chantPlayer ?: return
        chantPlayer = null
        chantPlaying = false
        chantEndedAt = SystemClock.elapsedRealtime()
        runCatching { player.stop() }
        runCatching { player.release() }
    }

    /** The chant's volume: CHANT_SHARE of whatever the crowd bed is playing at, so the two rise and fall together. */
    private fun chantLevel(): Float = (crowdTarget() * CHANT_SHARE).coerceIn(0f, 1f)

    // --- Patch 462: the match music. Three approved tracks (A, D and E), each with an entrance piece and a boundary piece. Nothing here levels or re-blends them;
    // they are played exactly as shipped, at a gain of their own, and they pull back whenever a voice is speaking.
    private var matchMusicPlayer: MediaPlayer? = null
    private var matchMusicPlaying = false
    // Patch 501: the gain this track plays at, set when it starts, because the entrance and the boundary no longer share one number.
    private var matchMusicBaseGain = MATCH_MUSIC_GAIN
    // Patch 501: which waiting boundary track is the live one. Anything that stops the music moves it on, so a track that was still waiting its turn never starts.
    private var boundaryMusicToken = 0
    // Patch 509: whether the boundary music has been asked for at all in this process, so the report can tell "never called" from "called and silent".
    private var boundaryMusicAsked = false
    // Patch 462: one rotation per kind of trigger, so the entrance and the boundary each cycle A, D, E, A on their own. The cycling itself is MusicRotation, which
    // is plain Kotlin with no phone in it, so its order is tested rather than assumed.
    private val entranceRotation = MusicRotation(CommentaryLibrary.MUSIC_TRACKS.size)
    private val boundaryRotation = MusicRotation(CommentaryLibrary.MUSIC_TRACKS.size)

    /** The music for a titled player walking out. The caller starts it WITH his announcement, so it runs underneath the commentator rather than after him. */
    fun playEntranceMusic(): Boolean = playNextMatchMusic(entrance = true)

    /** The music for a four or a six. */
    fun playBoundaryMusic(): Boolean = playNextMatchMusic(entrance = false)

    /**
     * Patch 501: the music for a four or a six, started a moment after the ball rather than on it.
     *
     * The ball's own sound, the crowd swell and the cheer all land inside the first second, and the music used to start underneath them: it was 29 dB under the
     * boundary sound and 11 dB under the swell, so what he heard was a quarter-second blip. Starting it late lets the six or the four be the unmistakable cue it
     * already was, and gives the track the room after it. The wait is cancelled by anything that stops the music (leaving the screen, backgrounding, the next
     * ball), so a track can never start on the scorecard.
     */
    fun playBoundaryMusicAfter(delayMs: Long) {
        // Patch 509: the first boundary of the match says it asked, so a report with no music lines at all now means "never reached" rather than "unknown".
        if (!boundaryMusicAsked) {
            boundaryMusicAsked = true
            CrashGuard.recordAudioNote(appContext, "boundary music asked for, starting " + delayMs + " ms after the ball")
        }
        val token = ++boundaryMusicToken
        scope.launch {
            delay(delayMs)
            if (token == boundaryMusicToken && !paused) playBoundaryMusic()
        }
    }

    /**
     * The next track in its own rotation: the entrance goes A, D, E, A, and the boundary goes A, D, E, A, on a separate counter, so an entrance and a boundary never
     * have to agree about whose turn it is. The rotation moves on even when the music is dropped for something already sounding: the point is that the next one that
     * IS heard is a different track, not that a dropped one is refunded.
     */
    private fun playNextMatchMusic(entrance: Boolean): Boolean {
        val tracks = CommentaryLibrary.MUSIC_TRACKS
        if (tracks.isEmpty()) return false
        val track = tracks[if (entrance) entranceRotation.take() else boundaryRotation.take()]
        // Patch 501: the entrance keeps the number he approved for it; a boundary gets its own, because it is heard against a swelling crowd and a full-gain
        // boundary sound rather than against a quiet ground.
        return playMatchMusic(
            if (entrance) track.entranceClip else track.boundaryClip,
            if (entrance) MATCH_MUSIC_GAIN else BOUNDARY_MUSIC_GAIN
        )
    }

    /**
     * One piece of match music at a time: a boundary that lands while the entrance music is still sounding is dropped rather than stacked on top of it, the same
     * rule the chants follow. It is deliberately NOT refused while commentary is speaking, because that is the whole point of it: the music starts with the
     * announcement and ducks under it. Returns true only if it actually started.
     */
    private fun playMatchMusic(clipName: String, baseGain: Float): Boolean {
        if (!USE_MATCH_MUSIC || !settings.soundEffects) return noteMusicRefusal("sound effects are off or the music is switched off")
        if (matchMusicPlaying) return noteMusicRefusal("a track is still marked as playing")
        val bytes = AudioPack.bytesFor(appContext, clipName) ?: return noteMusicRefusal("the pack has no " + clipName)
        matchMusicBaseGain = baseGain
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(effectAttributes)
            player.setDataSource(ByteArrayMediaDataSource(bytes))
            val level = musicLevel()
            player.setVolume(level, level)
            player.setOnPreparedListener { if (!paused) it.start() else stopMatchMusic() }
            player.setOnCompletionListener { finishMatchMusic(player) }
            player.setOnErrorListener { _, _, _ ->
                CrashGuard.recordAudioNote(appContext, "match music could not play: " + clipName)
                finishMatchMusic(player)
                true
            }
            matchMusicPlayer = player
            matchMusicPlaying = true
            player.prepareAsync()
            // Patch 509: the success path is written down too. Without this the report was silent both when the music played and when it was never asked for,
            // so "no music line" meant nothing and cost a round of asking him to listen harder.
            noteMusicStarted(clipName, level)
            true
        } catch (e: Throwable) {
            CrashGuard.recordAudioNote(appContext, "match music could not be prepared: " + clipName + ": " + e.javaClass.name)
            runCatching { player.release() }
            matchMusicPlaying = false
            false
        }
    }

    /**
     * Patch 507: the one place that says why a piece of match music did not start, written to the audio report Settings already shows. He reported the
     * boundary music as not playing at all, and the only refusal that left no trace was the one that is hardest to see from outside: a track still marked
     * as playing. Once per reason, so a match full of boundaries cannot fill the report.
     */
    private var lastMusicRefusal: String? = null
    private var lastMusicStarted: String? = null

    /** Patch 509: one line when a track actually starts, naming it and the level it was set to. Once per track, so a match does not fill the report. */
    private fun noteMusicStarted(clipName: String, level: Float) {
        val line = clipName + " at " + "%.3f".format(level)
        if (line == lastMusicStarted) return
        lastMusicStarted = line
        CrashGuard.recordAudioNote(appContext, "match music started: " + line)
    }
    private fun noteMusicRefusal(why: String): Boolean {
        if (why != lastMusicRefusal) {
            lastMusicRefusal = why
            CrashGuard.recordAudioNote(appContext, "match music did not start: " + why)
        }
        return false
    }

    private fun finishMatchMusic(player: MediaPlayer) {
        if (matchMusicPlayer !== player) return
        matchMusicPlaying = false
        matchMusicPlayer = null
        runCatching { player.release() }
    }

    /** Stops the match music if it is still sounding. Safe to call at any time. */
    fun stopMatchMusic() {
        // Patch 501: a boundary track still waiting its moment must not start after this.
        boundaryMusicToken++
        // Patch 507: the flag is cleared before the early return, not after it. It used to sit below the line that returns when there is no player, so the
        // one state where there is no player but the flag is still set - the state that makes every later track refuse to start - could never be cleared.
        matchMusicPlaying = false
        val player = matchMusicPlayer ?: return
        matchMusicPlayer = null
        runCatching { player.stop() }
        runCatching { player.release() }
    }

    /**
     * Where the music sits: its own gain under the Music slider, pulled down while a commentary line is speaking so the words always win. Patch 501: it reads the
     * voice's own counter (musicDuckHolds), not the crowd bed's, so an effect ducking the crowd - a bat hit, a boundary sound, the siren - leaves the music where it is.
     */
    private fun musicLevel(): Float {
        val ducked = if (musicDuckHolds > 0) MATCH_MUSIC_DUCK_FACTOR else 1f
        // Patch 510: the music volume is deliberately NOT in this number any more.
        //
        // Gurshan's rule of 18 December: the things the game does during play work through the Sound effects setting, and the Music slider is for the ambient
        // music only. This one was the exception - gated by sound effects but levelled by the music slider - and it is exactly what went wrong: his music was at
        // zero, so a PA sting that had nothing to do with ambient music was silent and looked like a broken trigger. The menu music still follows the slider,
        // through musicTarget; nothing else does.
        return (matchMusicBaseGain * ducked).coerceIn(0f, 1f)
    }

    /** Applies the current duck state to music that is already sounding, so a line starting or ending moves it at once. */
    private fun applyMusicGain() {
        val player = matchMusicPlayer ?: return
        val level = musicLevel()
        runCatching { player.setVolume(level, level) }
    }

    /**
     * Patch 458: the milestone roar. His own crowd loop swelling into a roar with the many-voice hey under it, five seconds, wordless, for any player.
     *
     * It is the crowd, so it ducks nothing and nothing ducks it. It plays at the same share of the bed as a chant, which leaves it louder in practice only because
     * the recording itself is louder: that is the balance he approved.
     */
    fun playMilestoneCelebration() {
        if (!settings.soundEffects) return
        // Patch 535: a clip that is not in the pack now leaves a line behind. A silent roar and a pack without its clip looked the same from outside.
        val bytes = AudioPack.bytesFor(appContext, CommentaryLibrary.MILESTONE_CELEBRATION_CLIP)
        if (bytes == null) {
            CrashGuard.recordAudioNote(appContext, "milestone roar did not start: the clip is not in the pack")
            return
        }
        stopMilestoneCelebration()
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(effectAttributes)
            player.setDataSource(ByteArrayMediaDataSource(bytes))
            val level = chantLevel()
            player.setVolume(level, level)
            // Patch 535: THE ROAR NEVER STARTED. prepareAsync() only prepares a player; something has to start it, and this was the one player in
            // the engine with no prepared listener. So every milestone since patch 458 prepared the clip and left it sitting there, silent, while the
            // chant and the match music - which do start in their own prepared listeners - were heard. That is why a star's chant worked and the
            // wordless roar that belongs to every player never did.
            player.setOnPreparedListener { if (!paused) it.start() else stopMilestoneCelebration() }
            player.setOnCompletionListener { stopMilestoneCelebration() }
            player.setOnErrorListener { _, _, _ -> stopMilestoneCelebration(); true }
            milestonePlayer = player
            player.prepareAsync()
            // Patch 535: the success path is written down too, so the report can tell "asked for and played" from "never asked for".
            CrashGuard.recordAudioNote(appContext, "milestone roar started at " + "%.3f".format(level))
        } catch (e: Throwable) {
            CrashGuard.recordAudioNote(appContext, "milestone roar could not be prepared: " + e.javaClass.name)
            runCatching { player.release() }
            if (milestonePlayer === player) milestonePlayer = null
        }
    }

    /** Stops the milestone roar if it is still sounding. Safe to call at any time. */
    fun stopMilestoneCelebration() {
        val player = milestonePlayer ?: return
        milestonePlayer = null
        runCatching { player.stop() }
        runCatching { player.release() }
    }

    /** The batters run (patch 176): one of two recordings of two people sprinting on grass, at random. False if sound effects are off or the clip is not loaded. */
    fun playRunSteps(): Boolean {
        if (!settings.soundEffects) return false
        val asset = if (Math.random() < 0.5) RecordedAsset.RUN_STEPS_1 else RecordedAsset.RUN_STEPS_2
        return playRecorded(asset, 0.85f)
    }

    /** A batter is out for no runs: the duck quacks `times` times (once for a duck, three times for a golden duck), one after the other. Never throws; stops if the app leaves the foreground. */
    fun playDuck(times: Int) {
        if (!USE_DUCK_SOUND || !settings.soundEffects || times <= 0) return
        scope.launch {
            delay(DUCK_START_DELAY_MS)
            repeat(times) { i ->
                if (paused) return@launch
                if (!playRecorded(RecordedAsset.DUCK, HIGHLIGHT_GAIN)) return@launch
                duckFor(900)
                if (i < times - 1) delay(DUCK_GAP_MS)
            }
        }
    }

    /** The sound of what just happened on the ball, with the crowd's reaction. Web mapping, see the class comment. */
    fun playOutcomeSounds(
        isWicket: Boolean,
        runs: Int,
        leftAlone: Boolean = false,
        isEdge: Boolean = false,
        stumpsHit: Boolean = false,
        isWide: Boolean = false
    ) {
        if (!settings.soundEffects) return
        when {
            isWicket -> {
                // Bowled, stumped and run out use your "bowled" recording; caught and lbw keep the old wicket sound.
                if (!(stumpsHit && playRecorded(RecordedAsset.US_BOWLED, HIGHLIGHT_GAIN))) playPcm(Fx.WICKET, MASTER)
                crowdReact(CrowdEngine.Reaction.WICKET)
                duckFor(300)
                swellCrowd(2200)
                schedule(800) { playCheer(big = true) }
            }
            runs == 6 -> {
                // A clean six has its own sound; a six off the edge plays the edge sound.
                val ownSound = if (isEdge) RecordedAsset.US_EDGE_OF_BAT else RecordedAsset.US_SIX_RUNS
                if (!playRecorded(ownSound, if (isEdge) USER_SOUND_GAIN else HIGHLIGHT_GAIN)) playPcm(Fx.BOUNDARY, MASTER)
                crowdReact(CrowdEngine.Reaction.SIX)
                duckFor(180)
                swellCrowd(2400)
                schedule(500) { playCheer(big = true) }
            }
            runs >= 4 -> {
                // A four that is not off the edge has its own sound; an edged four plays the edge sound.
                val ownSound = if (isEdge) RecordedAsset.US_EDGE_OF_BAT else RecordedAsset.US_FOUR_RUNS
                if (!playRecorded(ownSound, if (isEdge) USER_SOUND_GAIN else HIGHLIGHT_GAIN)) playPcm(Fx.BOUNDARY, MASTER)
                crowdReact(CrowdEngine.Reaction.FOUR)
                duckFor(180)
                swellCrowd(2400)
                schedule(500) { playCheer(big = false) }
            }
            leftAlone -> {
                // The batter let it go: the ball thuds into the keeper's gloves, with no bat on it.
                playPcm(Fx.GLOVES, MASTER)
                duckFor(150)
            }
            isWide -> {
                // Nothing touched the ball: no bat sound.
                duckFor(150)
            }
            else -> {
                // An edge, a dot ball (defensive shot) or 1, 2 or 3 runs each have their own sound; the old bat hit if missing.
                val ownSound = when {
                    isEdge -> RecordedAsset.US_EDGE_OF_BAT
                    runs == 0 -> RecordedAsset.US_DEFENSIVE_SHOT
                    else -> RecordedAsset.US_RUNS_1_2_3
                }
                if (!playRecorded(ownSound, if (ownSound == RecordedAsset.US_RUNS_1_2_3) HIGHLIGHT_GAIN else USER_SOUND_GAIN) && !playRecorded(RecordedAsset.BAT_HIT, 0.9f * MASTER)) {
                    playPcm(Fx.BAT_HIT, MASTER)
                }
                // A dot ball in a tense moment draws a group "ooh" now and then.
                if (runs == 0 && tension > 0.55f && Math.random() < 0.3) crowdReact(CrowdEngine.Reaction.GASP)
                duckFor(250)
            }
        }
    }

    private fun playCheer(big: Boolean) {
        if (!settings.soundEffects) return
        val recorded = if (big) RecordedAsset.BIG_ROAR else RecordedAsset.SMALL_CHEER
        val gain = (if (big) 0.85f else 0.8f) * MASTER
        if (!playRecorded(recorded, gain)) playPcm(if (big) Fx.CHEER_BIG else Fx.CHEER_SMALL, MASTER)
    }

    fun playCoinFlip() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.COIN_FLIP, 0.8f * MASTER)) playPcm(Fx.COIN, MASTER)
    }

    /**
     * The tournament-winning celebration: a synthesized brass fanfare with fireworks and a crowd roar,
     * with the recorded big roar layered over it when that recording is there, and a burst of vibration.
     */
    fun playTournamentCelebration() {
        if (settings.soundEffects) {
            playPcm(Fx.CELEBRATION, MASTER)
            playRecordedOrStandIn(RecordedAsset.BIG_ROAR, 0.7f * MASTER)
        }
        vibrate(0L, 120L, 80L, 120L, 80L, 350L)
    }

    /**
     * Patch 660: a purchase in the career shop. Played only after CareerShop.buy has returned a changed profile (see EarningsPage), so a
     * purchase that fails, and one he cancels, are silent: this sound only ever means "done".
     */
    fun playCareerPurchase() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.CAREER_PURCHASE, PURCHASE_GAIN)) {
            CrashGuard.recordAudioNote(appContext, "the shop's purchase sound did not play: the clip is not in the pack")
        }
    }

    /**
     * Patch 660: winning a match, played at the end of one his team has won (see MatchAudioDirector.onMatchEnded). The crowd is still
     * running underneath it and the commentary is still speaking, so its level sits under the voice rather than over it.
     */
    fun playMatchVictory() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.MATCH_VICTORY, VICTORY_GAIN)) {
            CrashGuard.recordAudioNote(appContext, "the victory sound did not play: the clip is not in the pack")
        }
    }

    /**
     * Patch 660: true while a crowd bed is actually sounding. The end of a match asks this before it decides to keep the ground: a
     * win keeps a crowd that is there, and falls back to the old ending when there is nothing to keep, so the menu music comes back.
     */
    fun isCrowdSounding(): Boolean = crowdChannel != null

    /**
     * Patch 661: losing a match, played at the end of one his team has lost (see MatchAudioDirector.onMatchEnded).
     *
     * A one-shot through SoundPool, like every other recording: it is not looped, its tail is the recording's own decay, and nothing ducks
     * it. The crowd carries on underneath it and is deliberately left alone rather than dipped, so the note lands on a ground that is
     * still there instead of on silence.
     */
    fun playMatchLoss() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.MATCH_LOSS, LOSS_GAIN)) {
            CrashGuard.recordAudioNote(appContext, "the loss sound did not play: the clip is not in the pack")
        }
    }

    /** The auctioneer's hammer when a player is sold. */
    fun playAuctionHammer() {
        if (settings.soundEffects) {
            // The real (public-domain) gavel recording when it is in the pack; the synthesized knock otherwise.
            // Both, so there is always a knock: the synthesized one underneath, and the real recording
            // on top when it has loaded. Full volume: it is one short sound and must cut through speech.
            playPcm(Fx.GAVEL, 0.7f)
            playRecordedOrStandIn(RecordedAsset.AUCTION_GAVEL, 1.0f)
        }
        vibratePulse(45L)
    }

    private fun playThunder() {
        if (!playRecorded(RecordedAsset.THUNDER, 0.75f * MASTER)) playPcm(Fx.THUNDER, 0.75f * MASTER)
    }

    // --- Decision Review System (see DrsSystem.kt / DrsScreens.kt) ---

    private var drsHeartbeatPlayer: MediaPlayer? = null
    private var drsBgmPlayer: MediaPlayer? = null

    /** The third umpire's checking tone, once, right as a review begins. */
    fun playDrsReviewCheck() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.DRS_THIRD_UMPIRE_CHECK, 0.8f * MASTER)) playPcm(Fx.WHOOSH, 0.4f * MASTER)
    }

    /**
     * Starts the review's heartbeat and background music bed and ducks the
     * crowd for as long as they play — every duck needs a matching
     * duckEnd(), which stopDrsReviewAudio provides. Both are plain,
     * non-looping recordings generated to the review's own fixed length
     * (DrsSystem.REVIEW_DURATION_MS) rather than a shorter clip looped, and
     * are explicitly stopped by stopDrsReviewAudio when the process stage
     * ends, in case that is ever sooner. The music bed is deliberately
     * quiet (DRS_BGM_GAIN) — it adds tension under the heartbeat and the
     * spoken tracking steps, not over them.
     */
    fun startDrsReviewAudio() {
        // Patch 503: the review has its own heartbeat, music bed and third umpire. Nothing else speaks in there.
        stopChatter()
        if (!settings.soundEffects) return
        duckStart()
        // Patch 178: the heartbeat plays at FULL volume and LOOPS for as long as the review lasts, until the umpire is about to announce the result (stopDrsReviewAudio is called
        // when the checks end and the verdict follows). It used to play once, quietly, and ran out after 11 seconds, before the longer reviews were over.
        val heartbeat = playOneShotMedia(RecordedAsset.DRS_HEARTBEAT, DRS_HEARTBEAT_GAIN, loop = true)
        drsHeartbeatPlayer = heartbeat
        // Safety: if nothing ever stops it, it stops itself.
        if (heartbeat != null) {
            scope.launch {
                delay(DRS_HEARTBEAT_MAX_MS)
                if (drsHeartbeatPlayer === heartbeat) stopDrsReviewAudio()
            }
        }
        drsBgmPlayer = playOneShotMedia(RecordedAsset.DRS_BGM, DRS_BGM_GAIN * MASTER)
    }

    /** Safe to call even if startDrsReviewAudio was never called, or has already been stopped. */
    fun stopDrsReviewAudio() {
        val wasRunning = drsHeartbeatPlayer != null || drsBgmPlayer != null
        drsHeartbeatPlayer?.let { runCatching { it.stop() }; runCatching { it.release() } }
        drsHeartbeatPlayer = null
        drsBgmPlayer?.let { runCatching { it.stop() }; runCatching { it.release() } }
        drsBgmPlayer = null
        if (wasRunning) duckEnd()
    }

    /** The review favored the listener: a firecracker. See DrsScreens.kt's DrsResultStage for when each of these three plays. */
    fun playDrsFirecracker() {
        if (!settings.soundEffects) return
        if (!playRecorded(RecordedAsset.DRS_FIRECRACKER, 0.85f * MASTER)) playPcm(Fx.CHEER_BIG, MASTER)
    }

    /** The review went against the listener outright (a decision stands, review lost — or an opponent's overturn). */
    fun playDrsLose() {
        if (!settings.soundEffects) return
        playRecordedOrStandIn(RecordedAsset.DRS_LOSE, 0.8f * MASTER)
    }

    /** An Umpire's Call that went against the listener — distinct from playDrsLose, on request. */
    fun playDrsUmpiresCallAgainst() {
        if (!settings.soundEffects) return
        playRecordedOrStandIn(RecordedAsset.DRS_UMPIRES_CALL_AGAINST, 0.8f * MASTER)
    }

    /** The drinks break: a person drinking water (generated with ElevenLabs' sound-generation, like the DRS sounds). */
    fun playDrinksBreak() {
        if (!settings.soundEffects) return
        playRecorded(RecordedAsset.DRINKS_BREAK, 0.9f * MASTER)
    }

    /**
     * A plain, non-looping MediaPlayer for a recording found via
     * AudioAssets — the same bundled-pack-then-stream lookup every other
     * recording uses, but without SoundPool's whole-file-into-memory
     * preload, so it suits DRS_HEARTBEAT/DRS_BGM's longer (~10s) length
     * better than the SoundPool path the short one-shots above use.
     * Returns null (and plays nothing) if the asset can't be found at all;
     * the caller decides whether that's worth a fallback.
     */
    private fun playOneShotMedia(asset: RecordedAsset, volume: Float, loop: Boolean = false): MediaPlayer? {
        val source = AudioAssets.find(appContext, asset) ?: return null
        return try {
            val player = MediaPlayer()
            player.setAudioAttributes(effectAttributes)
            when (source) {
                is AssetSource.Raw -> appContext.resources.openRawResourceFd(source.resId).use { afd ->
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                is AssetSource.Local -> player.setDataSource(source.file.absolutePath)
                is AssetSource.Bytes -> player.setDataSource(ByteArrayMediaDataSource(source.bytes))
            }
            player.setVolume(volume, volume)
            // Patch 178: a looping player keeps going until it is stopped (the review's heartbeat).
            player.isLooping = loop
            player.setOnPreparedListener { if (!paused) it.start() }
            player.setOnCompletionListener { runCatching { it.release() } }
            player.setOnErrorListener { _, _, _ -> true }
            player.prepareAsync()
            player
        } catch (e: Exception) {
            null
        }
    }

    // --- Looping channels (crowd, rain, aim tone) ---

    private interface LoopChannel {
        fun start()
        fun pause()
        fun resume()
        fun stop()
        fun setVolume(volume: Float)
        fun setRate(rate: Float)
    }

    private class SynthLoop(private val track: AudioTrack) : LoopChannel {
        private val baseRate = track.playbackRate
        override fun start() { runCatching { track.play() } }
        override fun pause() { runCatching { track.pause() } }
        override fun resume() { runCatching { track.play() } }
        override fun stop() {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        override fun setVolume(volume: Float) { runCatching { track.setVolume(volume) } }
        override fun setRate(rate: Float) { runCatching { track.setPlaybackRate((baseRate * rate).toInt()) } }
    }

    private class MediaLoop(private val player: MediaPlayer, private val allowRate: Boolean = true) : LoopChannel {
        private var prepared = false
        private var wantPlaying = false

        fun onPrepared() {
            prepared = true
            if (wantPlaying) runCatching { player.start() }
        }

        override fun start() {
            wantPlaying = true
            if (prepared) runCatching { player.start() }
        }
        override fun pause() {
            wantPlaying = false
            if (prepared) runCatching { if (player.isPlaying) player.pause() }
        }
        override fun resume() = start()
        override fun stop() {
            wantPlaying = false
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        override fun setVolume(volume: Float) { runCatching { player.setVolume(volume, volume) } }
        override fun setRate(rate: Float) {
            // Setting a non-zero speed on a MediaPlayer also STARTS it, so
            // only touch it while it is genuinely playing.
            // (A music loop keeps its tempo: allowRate = false.)
            if (allowRate && prepared) runCatching {
                if (player.isPlaying) player.playbackParams = player.playbackParams.setSpeed(rate)
            }
        }
    }

    /**
     * Wraps the live stereo crowd (CrowdEngine) so it can be driven like any other loop.
     * The engine has no playback speed, so the "rate" the crowd code already sends
     * (0.97 calm .. 1.05 tense) is read back as the match tension and becomes the
     * engine's excitement: filters move instead of a recording being sped up.
     */
    private class EngineLoop(val engine: CrowdEngine) : LoopChannel {
        override fun start() = engine.resume()
        override fun pause() = engine.pause()
        override fun resume() = engine.resume()
        override fun stop() = engine.stop()
        override fun setVolume(volume: Float) = engine.setVolume(volume)
        override fun setRate(rate: Float) = engine.setExcitement((rate - 0.97f) / 0.08f)
    }

    /** Wraps the recorded-crowd stereo stream (CrowdBedEngine); the playback "rate" the crowd code sends is read back as tension. */
    private class BedLoop(val engine: CrowdBedEngine) : LoopChannel {
        override fun start() = engine.resume()
        override fun pause() = engine.pause()
        override fun resume() = engine.resume()
        override fun stop() = engine.stop()
        override fun setVolume(volume: Float) = engine.setVolume(volume)
        override fun setRate(rate: Float) = engine.setExcitement((rate - 0.97f) / 0.08f)
    }

    /**
     * Starts the real crowd recording as a live stereo stream, or returns null if there is no
     * recording yet. If the recording can't be decoded later, the crowd is relaunched with the
     * plain looping player so the match is never left without crowd sound.
     */
    private fun startBedCrowd(): LoopChannel? {
        if (!USE_RECORDED_STEREO_CROWD) return null
        val bedSource = AudioAssets.find(appContext, RecordedAsset.CROWD_BED) ?: return null
        var created: CrowdBedEngine? = null
        val engine = CrowdBedEngine(appContext, bedSource, effectAttributes) {
            scope.launch {
                val current = crowdChannel
                if (current is BedLoop && current.engine === created) {
                    stopCrowdNow()
                    launchCrowd(useSynth = false, allowBed = false)
                }
            }
        }
        created = engine
        engine.start()
        return BedLoop(engine)
    }

    /** Starts the live stereo crowd, or null if this phone won't open a stereo stream (the caller then uses the recording). */
    private fun startLiveCrowd(): LoopChannel? {
        if (!USE_LIVE_CROWD) return null
        val engine = CrowdEngine(effectAttributes)
        return if (engine.start()) EngineLoop(engine) else null
    }

    /** True while your background loop is the crowd channel: it has its own gain (see crowdTarget). */
    private var backgroundLoopActive = false
    private var backgroundLoopFailed = false

    /**
     * Your background loop (tools/user_sounds/background_loop), played as a plain looping track at its normal
     * speed and volume-controlled by the "Background music volume" setting. Null if the file is not in the pack,
     * so the old crowd plays; if it cannot be played the old crowd takes over (see backgroundLoopFailed).
     */
    private fun startBackgroundLoop(): LoopChannel? {
        if (!USE_USER_SOUNDS || !USE_BACKGROUND_LOOP || backgroundLoopFailed) return null
        val source = AudioAssets.find(appContext, RecordedAsset.US_BACKGROUND_LOOP) ?: return null
        var channel: LoopChannel? = null
        channel = mediaLoop(source, allowRate = false) {
            scope.launch {
                if (crowdChannel === channel) {
                    backgroundLoopFailed = true
                    stopCrowdNow()
                    launchCrowd(useSynth = false)
                }
            }
        }
        backgroundLoopActive = channel != null
        return channel
    }

    // --- The main-menu music (tools/user_sounds/mainmenu): plays wherever there is no crowd, i.e. in the menus,
    // and fades out when the crowd starts (toss, anthems, a match) and back in when the crowd stops. ---
    private var musicChannel: LoopChannel? = null
    private var musicRamp: Ramper? = null

    private fun musicTarget(): Float = MENU_MUSIC_GAIN * settings.musicVolume

    fun startMenuMusic() {
        if (!USE_USER_SOUNDS || !USE_MENU_MUSIC || !settings.soundEffects || musicChannel != null || crowdChannel != null) return
        val source = AudioAssets.find(appContext, RecordedAsset.US_MAIN_MENU) ?: return
        var channel: LoopChannel? = null
        channel = mediaLoop(source, allowRate = false) {
            scope.launch { if (musicChannel === channel) stopMenuMusic() }
        }
        val active = channel ?: return
        val ramp = Ramper(scope) { active.setVolume(it) }
        musicChannel = active
        musicRamp = ramp
        ramp.set(0f)
        if (!paused) active.start()
        ramp.rampTo(musicTarget(), 2f)
    }

    fun stopMenuMusic() {
        val channel = musicChannel ?: return
        val ramp = musicRamp
        musicChannel = null
        musicRamp = null
        ramp?.rampTo(0f, 0.8f)
        retire(channel, 900)
    }

    /** Lets the live crowd react to something that just happened (no effect on the old recorded bed). */
    private fun crowdReact(reaction: CrowdEngine.Reaction) {
        (crowdChannel as? EngineLoop)?.engine?.react(reaction)
        (crowdChannel as? BedLoop)?.engine?.react(reaction)
    }

    private fun synthLoop(fx: Fx): LoopChannel? =
        buildTrack(pcmFor(fx), looping = true, lowLatency = false)?.let { SynthLoop(it) }

    private fun mediaLoop(source: AssetSource, allowRate: Boolean = true, onError: () -> Unit): LoopChannel? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(effectAttributes)
            when (source) {
                is AssetSource.Raw -> appContext.resources.openRawResourceFd(source.resId).use { afd ->
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                is AssetSource.Local -> player.setDataSource(source.file.absolutePath)
                is AssetSource.Bytes -> player.setDataSource(ByteArrayMediaDataSource(source.bytes))
            }
            player.isLooping = true
            player.setVolume(0f, 0f)
            val loop = MediaLoop(player, allowRate)
            player.setOnPreparedListener { loop.onPrepared() }
            player.setOnErrorListener { _, _, _ ->
                onError()
                true
            }
            player.prepareAsync()
            loop
        } catch (e: Exception) {
            runCatching { player.release() }
            null
        }
    }

    /**
     * Channels that have been detached from the crowd/rain slot and are
     * fading out, each with a delayed stop pending. Tracked so that
     * pausing for the background and release() can reach them — see the
     * class comment's FADING-OUT LOOPS.
     */
    private val retiringChannels = HashSet<LoopChannel>()

    /** Lets `channel` fade for `fadeMs`, then really stops it — unless release() or a second stop gets there first. */
    private fun retire(channel: LoopChannel, fadeMs: Long) {
        retiringChannels.add(channel)
        scope.launch {
            delay(fadeMs)
            if (retiringChannels.remove(channel)) channel.stop()
        }
    }

    /** Ramps a value to a target over a duration on the main thread; a new ramp replaces the old one. */
    private class Ramper(private val scope: CoroutineScope, private val apply: (Float) -> Unit) {
        var current = 0f
            private set
        private var job: Job? = null

        fun set(value: Float) {
            job?.cancel()
            current = value
            apply(value)
        }

        fun rampTo(target: Float, seconds: Float) {
            job?.cancel()
            val from = current
            val steps = max(1, (seconds * 1000f / STEP_MS).toInt())
            job = scope.launch {
                for (step in 1..steps) {
                    delay(STEP_MS)
                    current = from + (target - from) * step / steps
                    apply(current)
                }
            }
        }

        fun cancel() {
            job?.cancel()
        }

        private companion object {
            const val STEP_MS = 30L
        }
    }

    // --- Crowd ambience ---

    private var crowdChannel: LoopChannel? = null
    private var crowdRamp: Ramper? = null
    private var tension = 0f
    private var duckHolds = 0
    private var swellUntilMs = 0L
    private var swellJob: Job? = null

    private fun crowdTarget(): Float {
        if (backgroundLoopActive) {
            // The music loop: a steady level set by the slider, dipping under speech and the no-ball sound.
            return BACKGROUND_LOOP_GAIN * settings.crowdVolume * (if (duckHolds > 0) BACKGROUND_DUCK_FACTOR else 1f)
        }
        val inSwell = SystemClock.elapsedRealtime() < swellUntilMs
        val baseline = CROWD_BASE_GAIN_CALM + (CROWD_BASE_GAIN_TENSE - CROWD_BASE_GAIN_CALM) * tension
        val gain = if (inSwell) CROWD_SWELL_GAIN else baseline * (if (duckHolds > 0) CROWD_DUCK_FACTOR else 1f)
        return gain * settings.crowdVolume * MASTER
    }

    private fun applyCrowdGain(rampSeconds: Float) {
        crowdRamp?.rampTo(crowdTarget(), max(0.01f, rampSeconds))
    }

    fun startCrowdAmbience() {
        stopMenuMusic() // the crowd takes over from the menu music
        if (!settings.soundEffects || crowdChannel != null) return
        launchCrowd(useSynth = false)
    }

    private fun launchCrowd(useSynth: Boolean, allowBed: Boolean = true) {
        swellJob?.cancel()
        swellUntilMs = 0L

        // First choice: the live stereo crowd. The recording and the old synthesized bed
        // are kept as fallbacks for a phone that refuses a stereo stream.
        backgroundLoopActive = false
        val live = if (useSynth) null else (startBackgroundLoop() ?: (if (allowBed) startBedCrowd() else null) ?: startLiveCrowd())
        val source = if (useSynth || live != null) null else AudioAssets.find(appContext, RecordedAsset.CROWD_BED)
        var channel: LoopChannel? = null
        if (source != null) {
            channel = mediaLoop(source) {
                // The recording wouldn't play: fall back to the synthesized bed.
                scope.launch {
                    if (crowdChannel === channel) {
                        stopCrowdNow()
                        launchCrowd(useSynth = true)
                    }
                }
            }
        }
        val active = live ?: channel ?: synthLoop(Fx.CROWD) ?: return
        val ramp = Ramper(scope) { active.setVolume(it) }
        crowdChannel = active
        crowdRamp = ramp
        ramp.set(0f)
        if (!paused) active.start()
        applyCrowdGain(2.5f) // fade in to the current baseline/duck/swell state
        active.setRate(0.97f + 0.08f * tension)
    }

    private fun stopCrowdNow() {
        crowdRamp?.cancel()
        crowdRamp = null
        crowdChannel?.stop()
        crowdChannel = null
    }

    fun stopCrowdAmbience() {
        // With no crowd to stop, make sure the menu music is playing (menus, setup screens, the tournament lists).
        val channel = crowdChannel ?: run {
            startMenuMusic()
            return
        }
        val ramp = crowdRamp
        crowdChannel = null
        crowdRamp = null
        swellJob?.cancel()
        swellUntilMs = 0L
        ramp?.rampTo(0f, 1f)
        retire(channel, 1100)
        startMenuMusic() // the crowd has gone: the menu music comes back
    }

    /** 0 = a decided, one-sided match; 1 = a nail-biter. Ramped slowly, like a crowd's mood. */
    fun setCrowdTension(fraction: Float) {
        tension = fraction.coerceIn(0f, 1f)
        if (crowdChannel == null) return
        applyCrowdGain(2.5f)
        crowdChannel?.setRate(0.97f + 0.08f * tension)
    }

    /** Dip the crowd so commentary or an effect is heard clearly. Every start needs one matching duckEnd(). */
    fun duckStart() {
        duckHolds++
        applyCrowdGain(0.12f)
    }

    fun duckEnd() {
        duckHolds = max(0, duckHolds - 1)
        applyCrowdGain(0.6f)
    }

    /**
     * Patch 519: another person's voice is playing - a chat message being read out, or a voice message (patch 520) - and the match's own sound steps out of
     * its way for as long as it lasts.
     *
     * This is the same rule the engine already follows everywhere else: the words always win. The crowd bed takes the commentary dip it already knows (so
     * nothing jumps), the match music ducks, and a commentary line that is already speaking is stopped rather than talked over. Nothing is invented here:
     * every one of the three is the mechanism a commentary line and a review already use.
     *
     * The counter is its own, so two of these can overlap (a chat line arriving while a voice message plays) and the sound only comes back when the last one
     * has finished. Every start needs one matching end; a stray end is ignored rather than dropping the counter below zero, so nothing can leave the crowd
     * down for the rest of the match.
     */
    private var voiceHolds = 0

    /**
     * Patch 546: the hold a voice CALL takes, which is not the hold a chat read-out takes.
     *
     * The old rule stopped the commentary under any voice, which is right for a chat read-out - a person chose to hear that - and wrong for a call of six
     * people, where somebody is talking nearly all the time and the commentary is how a blind player follows the match. So a call steps the beds back
     * and leaves the words alone: the crowd and the music dip while there is voice on the call, and a commentary line that is speaking carries on. The
     * phone's own call audio sits a little under the commentary while it speaks (CallAudio), so when both are talking the match is still the thing that
     * can be made out.
     */
    private var callHolds = 0

    fun callHoldStart() {
        callHolds++
        if (callHolds == 1) {
            duckStart()
            musicDuckStart()
        }
    }

    fun callHoldEnd() {
        if (callHolds <= 0) return
        callHolds--
        if (callHolds == 0) {
            duckEnd()
            musicDuckEnd()
        }
    }

    /** Patch 546: whether a commentary line is speaking right now, so a call can sit under it rather than over it. */
    fun commentaryIsSpeaking(): Boolean = commentaryPlaying

    fun voiceHoldStart() {
        voiceHolds++
        if (voiceHolds == 1) {
            duckStart()
            musicDuckStart()
            stopCommentary()
        }
    }

    fun voiceHoldEnd() {
        if (voiceHolds <= 0) return
        voiceHolds--
        if (voiceHolds == 0) {
            duckEnd()
            musicDuckEnd()
        }
    }

    /**
     * Patch 520: a new chat message arriving - the three rising notes he chose on 19 December, played inside the same hold the read-out takes, so the
     * match's own sound ducks under it exactly as it ducks under the words that follow.
     *
     * THE FILE ITSELF, NOT A STAND-IN. It is his sample exactly: app/src/main/assets/chat_chime.mp3.b64 is the mp3 he approved, base64 so a patch can
     * carry it, decoded once into the app's own cache the first time it is needed and played with MediaPlayer. Its md5 is b4121957125f924943c5cd91192190c3
     * and its length 5060 bytes, the same bytes that were sent to his phone. Nothing has to be fetched or packed: the file ships inside the app, so this
     * needs no Fetch audio run and no upload.
     *
     * It is deliberately not in tools/commentary_voice_manifest.txt: that list is the commentary clips in the downloaded pack, and tools/fetch_audio.sh
     * fails the run when a listed clip is not there. This sound is not a commentary clip and is not in the pack, so a line for it would break that run
     * rather than describe anything.
     */
    private var chatChimeFile: File? = null
    private var chatChimePreparing = false

    fun playChatChime() {
        if (!settings.soundEffects) return
        val file = chatChimeFile
        if (file == null) {
            prepareChatChime()
            return
        }
        if (!file.exists()) {
            chatChimeFile = null
            prepareChatChime()
            return
        }
        runCatching {
            val p = MediaPlayer()
            p.setDataSource(file.absolutePath)
            p.prepare()
            p.setOnCompletionListener { runCatching { it.release() } }
            p.start()
        }
    }

    /** Decodes the chime out of the app's own assets once, into the cache, the first time a message arrives. */
    private fun prepareChatChime() {
        if (chatChimePreparing) return
        chatChimePreparing = true
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val text = appContext.assets.open("chat_chime.mp3.b64").use { it.readBytes().toString(Charsets.UTF_8) }
                    val bytes = android.util.Base64.decode(text, android.util.Base64.DEFAULT)
                    val f = File(appContext.cacheDir, "chat_chime.mp3")
                    f.writeBytes(bytes)
                    f
                }.getOrNull()
            }
            chatChimeFile = file
            chatChimePreparing = false
        }
    }

    /** Patch 519: hold for a known length - a chat line being read out, which has no callback to end it. */
    fun voiceHoldFor(durationMs: Long) {
        voiceHoldStart()
        scope.launch {
            delay(durationMs)
            voiceHoldEnd()
        }
    }

    /**
     * Patch 501: the music ducks for the VOICE only.
     *
     * Until this patch it rode the crowd's own counter, so every effect duck pulled the music down as well - and the boundary music was started at the same instant
     * as the loudest effect of the match, so it lost 8 dB at the one moment it most needed them. Effects no longer touch it. A commentary line still does, because
     * the words always win, and the counter is its own so the two can never be mistaken for each other.
     */
    private var musicDuckHolds = 0

    private fun musicDuckStart() {
        musicDuckHolds++
        applyMusicGain()
    }

    private fun musicDuckEnd() {
        musicDuckHolds = max(0, musicDuckHolds - 1)
        applyMusicGain()
    }

    private fun duckFor(durationMs: Long) {
        duckStart()
        scope.launch {
            delay(durationMs)
            duckEnd()
        }
    }

    /** Lift the crowd above baseline for a moment, then let it settle: the crowd reacting. */
    fun swellCrowd(durationMs: Long = 1800) {
        swellUntilMs = SystemClock.elapsedRealtime() + durationMs
        applyCrowdGain(0.15f)
        swellJob?.cancel()
        swellJob = scope.launch {
            delay(durationMs)
            applyCrowdGain(1.4f)
        }
    }

    // --- Rain ---

    private var rainChannel: LoopChannel? = null
    private var rainRamp: Ramper? = null
    private var rainActive = false

    /** A thunder crack and a looping rain bed; the crowd ducks for as long as it runs. */
    fun startRainAmbience() {
        if (!settings.soundEffects || rainActive) return
        rainActive = true
        duckStart()
        playThunder()

        val source = AudioAssets.find(appContext, RecordedAsset.RAIN)
        var channel: LoopChannel? = null
        if (source != null) channel = mediaLoop(source) { /* falls silent; the rain screen still says it is raining */ }
        val active = channel ?: synthLoop(Fx.RAIN) ?: return
        val ramp = Ramper(scope) { active.setVolume(it) }
        rainChannel = active
        rainRamp = ramp
        ramp.set(0f)
        if (!paused) active.start()
        ramp.rampTo(RAIN_GAIN * MASTER, 1.5f)
    }

    fun stopRainAmbience() {
        if (!rainActive) return
        rainActive = false
        duckEnd()
        val channel = rainChannel ?: return
        val ramp = rainRamp
        rainChannel = null
        rainRamp = null
        ramp?.rampTo(0f, 1f)
        retire(channel, 1100)
    }

    // --- Aim tone (pitching/batting two-finger gesture feedback) ---

    private var aimToneChannel: LoopChannel? = null
    private var aimWatchdog: Job? = null
    private var aimLastActivityMs = 0L

    /**
     * Starts the continuous aim-drag tone, silent until the first
     * updateAimTone call. Ducks the crowd for as long as it plays, same as
     * any other effect — the point of a drag gesture is to hear the tone
     * clearly, not the ambience under it. Safe to call again while already
     * running (it only counts as activity).
     *
     * A watchdog stops the tone if nothing has started or updated it for
     * AIM_TONE_WATCHDOG_MS. The screens stop it on release, cancel and
     * disposal, so this should never fire — it exists so that a missed
     * stop (an odd gesture ending, a screen torn down mid-touch) can never
     * leave a tone droning on, which is exactly the failure that was
     * reported.
     */
    fun startAimTone() {
        if (!settings.soundEffects) return
        aimLastActivityMs = SystemClock.elapsedRealtime()
        if (aimToneChannel != null) return
        val channel = synthLoop(Fx.AIM_TONE) ?: return
        aimToneChannel = channel
        duckStart()
        channel.setVolume(0f)
        if (!paused) channel.start()
        aimWatchdog?.cancel()
        aimWatchdog = scope.launch {
            while (true) {
                delay(AIM_TONE_WATCHDOG_MS / 4)
                if (SystemClock.elapsedRealtime() - aimLastActivityMs > AIM_TONE_WATCHDOG_MS) {
                    stopAimTone()
                    break
                }
            }
        }
    }

    /**
     * Sets the tone's pitch live from a 0..1 drag position, linearly across
     * AIM_TONE_MIN_RATE..AIM_TONE_MAX_RATE. Called continuously as a
     * two-finger drag moves — deliberately the ONLY feedback during the
     * drag itself (see the gesture redesign plan's core principle: a
     * continuous tone during the drag, a spoken announcement only when the
     * screen's own zone-crossing logic decides one is warranted — never
     * speech driven directly off every touch-move event, which would
     * overrun TalkBack's speech queue and stutter). A no-op if
     * startAimTone was never called or has already been stopped.
     */
    fun updateAimTone(fraction: Float) {
        val channel = aimToneChannel ?: return
        aimLastActivityMs = SystemClock.elapsedRealtime()
        val clamped = fraction.coerceIn(0f, 1f)
        channel.setRate(AIM_TONE_MIN_RATE + (AIM_TONE_MAX_RATE - AIM_TONE_MIN_RATE) * clamped)
        channel.setVolume(AIM_TONE_GAIN * MASTER)
    }

    /** Safe to call any number of times, from anywhere; a no-op when no tone is playing. */
    fun stopAimTone() {
        aimWatchdog?.cancel()
        aimWatchdog = null
        val channel = aimToneChannel ?: return
        aimToneChannel = null
        channel.stop()
        duckEnd()
    }

    // --- AI voice commentary ---

    // Root-relative paths as stored in the commentary library, e.g.
    // "/_cdn/commentary/dot_1_excited.mp3". Resolved to a bundled asset or a
    // URL only when a clip is about to play.
    // Patch 411: a queued commentary line carries its words as well as its clip. A line whose clip is not in the pack is
    // spoken by the phone, so the player needs the words at play time, not only the path.
    // Patch 503: a queued line now says whether it is the ball's own line or a moment's line. The chatter layer's one rule
    // is that a chatter line may never cover the ball, and that can only be enforced if the queue knows which is which.
    private class QueuedLine(val path: String, val text: String, val ball: Boolean = false)
    // Patch 458: the crowd's title chant and the milestone roar. Both are the crowd rather than an effect, so they have their own players and their own rules
    // (see playTitleChant), and neither goes through the commentary queue: a chant that waited its turn would land after the moment it belongs to.
    private var chantPlayer: MediaPlayer? = null
    private var chantPlaying = false
    private var chantEndedAt = 0L
    private var milestonePlayer: MediaPlayer? = null

    private val commentaryQueue = ArrayDeque<QueuedLine>()
    // The phone's own voice, for a line the pack does not hold. Created on first use, like the rest of the engine's
    // players, so it costs nothing until a line actually needs it.
    private val spokenFallback by lazy { PhoneSpeech(appContext).also { it.warmUp() } }
    private var commentaryPlayer: MediaPlayer? = null
    private var commentaryPlaying = false
    private var commentaryToken = 0
    // Bumped by stopCommentary(), which is what a new delivery does. A line scheduled for a ball is
    // dropped if the next ball has started before it was queued (see scheduleCommentary).
    private var commentaryGeneration = 0

    /**
     * Queues the duo banter for an event, respecting the commentary mode,
     * and starts playing if nothing is. Both voices play in order (excited
     * lead, then calm co-commentator) unless a single-voice mode is set.
     */
    fun enqueueCommentary(category: CommentaryCategory, facts: BallFacts? = null, ball: Boolean = false) {
        val mode = settings.aiCommentaryMode
        if (mode == AiCommentaryMode.OFF) return
        // A ball that no line in this category fits says nothing, rather than describing a ball that
        // did not happen (see CommentaryLibrary.BallFacts and PAIR_FACTS).
        val pair = CommentaryLibrary.pickCommentaryPair(category, facts) ?: return
        // Patch 411: a line is queued with its words whether or not it has a clip. A line with no clip used to be dropped
        // silently, and a clip missing from the pack used to be streamed from the web app; both are said by the phone now.
        val queued = mutableListOf<QueuedLine>()
        if (mode == AiCommentaryMode.DUO || mode == AiCommentaryMode.EXCITED) {
            queued.add(QueuedLine(pair.excited.audioUrl ?: "", pair.excited.text, ball))
        }
        if (mode == AiCommentaryMode.DUO || mode == AiCommentaryMode.CALM) {
            queued.add(QueuedLine(pair.calm.audioUrl ?: "", pair.calm.text, ball))
        }
        if (queued.isEmpty()) return
        commentaryQueue.addAll(queued)
        if (!commentaryPlaying) playNextCommentary() else prefetchNextCommentary()
    }

    /**
     * One line of a category's pair (patch 134): the lead commentator's (excited) or the co-commentator's (calm), queued after what is playing. In a single-voice
     * commentary mode that voice speaks it; with the commentary off nothing is queued.
     */
    /**
     * Patch 457: one exact pair, by its own record rather than by category. Used for a star player's title, which is one pair per player rather than one list per
     * moment. The same two lines, in the same order, through the same queue as every other pair, so the two voices keep their spacing and a single-voice
     * commentary mode says the half it is set to.
     */
    fun enqueueCommentaryPair(pair: CommentaryPair) {
        val mode = settings.aiCommentaryMode
        if (mode == AiCommentaryMode.OFF) return
        val queued = mutableListOf<QueuedLine>()
        if (mode == AiCommentaryMode.DUO || mode == AiCommentaryMode.EXCITED) {
            queued.add(QueuedLine(pair.excited.audioUrl ?: "", pair.excited.text))
        }
        if (mode == AiCommentaryMode.DUO || mode == AiCommentaryMode.CALM) {
            queued.add(QueuedLine(pair.calm.audioUrl ?: "", pair.calm.text))
        }
        if (queued.isEmpty()) return
        commentaryQueue.addAll(queued)
        if (!commentaryPlaying) playNextCommentary() else prefetchNextCommentary()
    }

    fun enqueueCommentaryLine(category: CommentaryCategory, excited: Boolean) {
        val mode = settings.aiCommentaryMode
        if (mode == AiCommentaryMode.OFF) return
        val pair = CommentaryLibrary.getRandomCommentaryPair(category)
        val useExcited = when (mode) {
            AiCommentaryMode.EXCITED -> true
            AiCommentaryMode.CALM -> false
            else -> excited
        }
        // Patch 411: as above. The words travel with the line, clip or no clip.
        val line = if (useExcited) pair.excited else pair.calm
        commentaryQueue.add(QueuedLine(line.audioUrl ?: "", line.text))
        if (!commentaryPlaying) playNextCommentary() else prefetchNextCommentary()
    }

    // --- Commentary look-ahead ---
    // WHY: each clip used to be loaded only once the previous one had ended, so there was a
    // small, uneven silence between the two commentators (longer for a clip streamed over
    // the network). Now the next clip is loaded while the current one is still speaking, and
    // starts after a short natural breath. If anything about this misbehaves, set
    // COMMENTARY_PREFETCH to false and the old one-at-a-time behaviour is back.

    private class PrefetchedClip(val path: String, val player: MediaPlayer) {
        @Volatile var ready = false
    }

    private var prefetched: PrefetchedClip? = null

    /**
     * Patch 533: the bytes for one commentary clip, from whichever pack the language setting asks for.
     *
     * The Hindi set is a second pack carrying the same clip names (see HindiPack), so the choice is which pack to read
     * and never which name to build. A Hindi pack that is absent, half-installed or unreadable answers null here and the
     * English pack answers instead: the worst case is commentary in the wrong language, never silence, and never the
     * phone's own voice reading a line that has a recording.
     */
    private fun commentaryBytes(fileName: String): ByteArray? {
        if (fileName.isEmpty()) return null
        if (settings.commentaryHindi) {
            HindiPack.bytesFor(appContext, fileName)?.let { return it }
        }
        return AudioPack.bytesFor(appContext, fileName)
    }

    /** A commentary player pointed at its source (bundled copy, or the web if not bundled), not yet prepared. */
    private fun buildCommentaryPlayer(path: String): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(speechAttributes)
            // Patch 411: the pack is the only source. A clip it does not hold is not prefetched, and the player that
            // would have streamed it says the words instead.
            // Patch 533: the language setting decides which pack answers, not the clip name.
            val bundled = commentaryBytes(path.substringAfterLast('/'))
            if (bundled == null) {
                runCatching { player.release() }
                return null
            }
            player.setDataSource(ByteArrayMediaDataSource(bundled))
            player.setVolume(commentaryGain, commentaryGain)
            player
        } catch (e: Exception) {
            runCatching { player.release() }
            null
        }
    }

    /** Starts loading the clip that will play after the current one. */
    private fun prefetchNextCommentary() {
        if (!COMMENTARY_PREFETCH || prefetched != null) return
        val queued = commentaryQueue.firstOrNull() ?: return
        val path = queued.path
        val player = buildCommentaryPlayer(path) ?: return
        val clip = PrefetchedClip(path, player)
        prefetched = clip
        player.setOnPreparedListener { clip.ready = true }
        player.setOnErrorListener { _, _, _ ->
            if (prefetched === clip) prefetched = null
            runCatching { player.release() }
            true
        }
        try {
            player.prepareAsync()
        } catch (e: Exception) {
            if (prefetched === clip) prefetched = null
            runCatching { player.release() }
        }
    }

    private fun dropPrefetched() {
        prefetched?.let { runCatching { it.player.release() } }
        prefetched = null
    }

    private fun releaseCommentaryPlayer() {
        commentaryPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        commentaryPlayer = null
    }

    private fun playNextCommentary() {
        releaseCommentaryPlayer()
        val queued = commentaryQueue.removeFirstOrNull()
        val path = queued?.path ?: ""
        if (queued == null) {
            // The whole sequence has finished: let the crowd come back up.
            if (commentaryPlaying) {
                duckEnd()
                // Patch 501: the music comes back up with the crowd, and only with the voice.
                musicDuckEnd()
            }
            // Patch 506: the line that was speaking has finished and nothing is queued, so the chatter rule must stop
            // refusing. This is where a ball's own line ends in the ordinary way.
            currentLineIsBall = false
            commentaryPlaying = false
            // Patch 508: the commentator has finished the over, so a chatter line that was waiting for exactly this speaks now.
            startPendingChatter()
            // Patch 509: and the crowd's chant, which was waiting for the same thing.
            startPendingChant()
            return
        }
        if (!commentaryPlaying) {
            // First clip of a fresh sequence: duck for the whole sequence, not one clip.
            commentaryPlaying = true
            duckStart()
            // Patch 501: and the music, for the same stretch: one hold per sequence, released with the crowd's.
            musicDuckStart()
        }

        val token = ++commentaryToken
        // Patch 503: remembered for as long as this line speaks, because the chatter rule is about what is speaking, not only
        // about what is queued.
        currentLineIsBall = queued.ball
        val ahead = prefetched
        if (COMMENTARY_PREFETCH && ahead != null && ahead.path == path && ahead.ready) {
            // Already loaded while the last clip was speaking: no loading gap. A short breath
            // (like one speaker handing over to the other) and then it plays.
            prefetched = null
            commentaryPlayer = ahead.player
            // Patch 503: the clip was loaded before the level last changed, so it is set again here or it comes back at the
            // wrong volume in the middle of a chatter line.
            runCatching { ahead.player.setVolume(commentaryGain, commentaryGain) }
            ahead.player.setOnCompletionListener { if (token == commentaryToken) playNextCommentary() }
            ahead.player.setOnErrorListener { _, _, _ ->
                if (token == commentaryToken) playNextCommentary()
                true
            }
            scope.launch {
                delay(COMMENTARY_HANDOVER_MS)
                if (token == commentaryToken && !paused) {
                    runCatching { ahead.player.start() }
                    prefetchNextCommentary()
                }
            }
            return
        }
        dropPrefetched()
        var started = false
        val fileName = path.substringAfterLast('/')
        val player = MediaPlayer()
        commentaryPlayer = player
        try {
            player.setAudioAttributes(speechAttributes)
            // Patch 411: the pack is the only source for a commentary clip. It used to stream from the web app when the
            // clip was not bundled, and the web app's commentary is the ElevenLabs set this game no longer uses. That is
            // how a voice we removed came back, and it is why a phone with no network said nothing at all.
            // Patch 533: as above: Hindi when the setting asks for it and the pack holds the clip, English otherwise.
            val bundledBytes = commentaryBytes(fileName)
            if (bundledBytes == null) {
                // No clip in the pack: the phone says the line. Never the network, never silence.
                runCatching { player.release() }
                commentaryPlayer = null
                spokenFallback.speak(queued.text, speechAttributes)
                playNextCommentary()
                return
            }
            player.setDataSource(ByteArrayMediaDataSource(bundledBytes))
            player.setVolume(commentaryGain, commentaryGain)
            player.setOnPreparedListener {
                started = true
                it.start()
                prefetchNextCommentary()
            }
            player.setOnCompletionListener { if (token == commentaryToken) playNextCommentary() }
            player.setOnErrorListener { _, what, extra ->
                // Patch 410: a clip that will not play is silent otherwise, and whether it came from the pack or the
                // network decides what to fix.
                CrashGuard.recordAudioNote(appContext, "commentary error " + what + "/" + extra + " for " + fileName + (if (bundledBytes != null) " from the pack" else " from the network"))
                if (token == commentaryToken) playNextCommentary()
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            CrashGuard.recordAudioNote(appContext, "commentary could not be prepared for " + fileName + ": " + e.javaClass.name + ": " + (e.message ?: "no message"))
            playNextCommentary()
            return
        }
        // A clip that never starts (offline, a hung connection) must not
        // leave the crowd ducked and the queue stuck forever.
        scope.launch {
            delay(COMMENTARY_START_TIMEOUT_MS)
            if (token == commentaryToken && !started) playNextCommentary()
        }
    }

    // --- On-field chatter (patch 503) ---
    //
    // The engine half of the chatter layer. Nothing here decides WHICH moment it is or which line to say: that is the
    // trigger map's job (MatchAudioDirector). What lives here is the four rules the design settled on, so that no caller
    // can get them wrong:
    //   1. A chatter line speaks on its own player, never through the commentary queue, because that queue is first in,
    //      first out with no priority and the next delivery clears it.
    //   2. It may start only when no ball line is speaking or still queued (canChatterStart).
    //   3. While it speaks, the commentary is turned down and comes back on its own when the line ends or is cut.
    //   4. Anything that owns the audio stops it: stopCommentary (which every delivery calls), the umpire, an appeal and
    //      a review.

    // Patch 505: the recordings themselves. An AuctionVoice of its own, so a line is cut off by stopChatter without
    // touching the commentary players, and so the engine can ask whether it is still speaking.
    internal val chatterVoice: AuctionVoice by lazy { AuctionVoice(appContext) }
    private var chatterPlaying = false
    private var chatterToken = 0
    // Patch 508: a chatter line that arrived while the commentary was still speaking, waiting for the sequence to end.
    private var pendingChatter: String? = null
    private var pendingChatterToken = 0
    // Patch 509: the same for a title chant, which waits for the same reason and was losing the same race.
    private var pendingChant: String? = null
    private var pendingChantToken = 0
    private var currentLineIsBall = false
    private var speechDuckHolds = 0
    private var commentaryGain = COMMENTARY_VOLUME
    private var commentaryRamp: Job? = null

    /** True while the ball's own line is speaking or still queued: a chatter line may not start. */
    fun isBallLineBusy(): Boolean = currentLineIsBall || commentaryQueue.any { it.ball }

    /** The one rule, asked in one place: the trigger map calls this before every chatter line. */
    fun canChatterStart(): Boolean = !chatterPlaying && !isBallLineBusy()

    /** True while a chatter line is speaking. The placeholder counts, so its timing can be tested. */
    fun isChatterBusy(): Boolean = chatterPlaying

    private fun speechLevel(): Float = if (speechDuckHolds > 0) COMMENTARY_DUCK_LEVEL else COMMENTARY_VOLUME

    /** Puts the current level on both commentary players. The prefetched one is included, or it returns at full volume. */
    private fun applySpeechLevel(level: Float) {
        runCatching { commentaryPlayer?.setVolume(level, level) }
        runCatching { prefetched?.player?.setVolume(level, level) }
    }

    /**
     * Moves the commentary to [speechLevel] over COMMENTARY_RAMP_MS rather than in one step. setVolume lands at the next
     * buffer, so a step does not cut a word in half, but on some devices it clicks, and a click under a spoken line is
     * the one thing this layer must never add.
     */
    private fun rampSpeechLevel() {
        val target = speechLevel()
        val from = commentaryGain
        if (target == from) return
        commentaryGain = target
        commentaryRamp?.cancel()
        commentaryRamp = scope.launch {
            for (i in 1..COMMENTARY_RAMP_STEPS) {
                applySpeechLevel(from + (target - from) * i / COMMENTARY_RAMP_STEPS)
                delay(COMMENTARY_RAMP_MS / COMMENTARY_RAMP_STEPS)
            }
            applySpeechLevel(target)
        }
    }

    /** Turns the commentary down under a chatter line. Every start needs one matching commentaryDuckEnd(). */
    fun commentaryDuckStart() {
        speechDuckHolds++
        rampSpeechLevel()
    }

    fun commentaryDuckEnd() {
        speechDuckHolds = max(0, speechDuckHolds - 1)
        rampSpeechLevel()
    }

    /** Stops a chatter line where it stands and gives the commentary its level back. Safe to call any number of times. */
    fun stopChatter() {
        chatterToken++
        val was = chatterPlaying
        chatterPlaying = false
        runCatching { chatterVoice.stop() }
        if (was) commentaryDuckEnd()
    }

    /**
     * Patch 505: speaks one real chatter line. False when it could not start, which the caller reads as "nothing was said":
     * sound effects off, chatter off in the settings, the ball's own line still speaking or still queued, or a clip that is
     * not in the pack.
     */
    fun playChatterClip(id: String): Boolean {
        if (!settings.soundEffects || !settings.chatterOn) return false
        if (!canChatterStart()) return false
        if (AudioPack.bytesFor(appContext, "$id.mp3") == null) return false
        chatterPlaying = true
        val token = ++chatterToken
        commentaryDuckStart()
        if (!chatterVoice.play(listOf(id), interrupt = true)) {
            chatterPlaying = false
            commentaryDuckEnd()
            return false
        }
        scope.launch {
            while (token == chatterToken && chatterVoice.isSpeaking) delay(CHATTER_POLL_MS)
            if (token == chatterToken) stopChatter()
        }
        return true
    }

    /**
     * Patch 508: the line waits for the commentary SEQUENCE to end, not for a twelve-second timer.
     *
     * It used to look every 300 ms and give up after forty tries. At the end of an over the queue is not one line but four or five - the ball's own line, the
     * over-complete line, and often a summary or a moment line after it - so the timer expired before the sequence ended and the line was lost on every
     * single over. The sequence now says when it is done: playNextCommentary's empty-queue branch calls startPendingChatter, which is the exact moment the
     * commentator has finished the over. The backstop is only there so a held line can never fire much later, on a different ball: it expires rather than
     * playing late.
     */
    fun playChatterWhenClear(id: String) {
        if (!settings.soundEffects || !settings.chatterOn) return
        if (canChatterStart()) {
            playChatterClip(id)
            return
        }
        pendingChatter = id
        val token = ++pendingChatterToken
        scope.launch {
            delay(CHATTER_GIVE_UP_MS)
            if (token == pendingChatterToken && pendingChatter == id) pendingChatter = null
        }
    }

    /** Patch 508: the commentary sequence has finished. If a chatter line was waiting for that, it speaks now. */
    private fun startPendingChatter() {
        val id = pendingChatter ?: return
        pendingChatter = null
        pendingChatterToken++
        if (canChatterStart()) playChatterClip(id)
    }

    /** True when the chatter speaks Hindi. The trigger map asks this to choose the clip, since every line exists in both. */
    fun isChatterHindi(): Boolean = settings.chatterHindi

    /** Clears queued and playing commentary, so it never lags behind the game. */
    fun stopCommentary() {
        // Patch 503: the chatter goes with it. This is the one call a new delivery makes, and a chatter line must never be
        // speaking when the next ball's line begins. Doing it here means every present and future caller is covered.
        stopChatter()
        commentaryToken++
        commentaryGeneration++
        commentaryQueue.clear()
        // Patch 508: a line held for the end of the last over is not the right thing to say once a new ball is being bowled.
        pendingChatter = null
        pendingChatterToken++
        // Patch 509: and neither is a chant held for that moment.
        pendingChant = null
        pendingChantToken++
        // Patch 506: nothing is speaking any more, so nothing may still be marked as the ball's line. Without this the
        // flag that 503 set when a ball line began stayed true for the life of the engine, canChatterStart() answered
        // false for ever, and no chatter line could ever start: the end of the over waited twelve seconds and gave up.
        currentLineIsBall = false
        dropPrefetched()
        releaseCommentaryPlayer()
        if (commentaryPlaying) {
            duckEnd()
            // Patch 501: the music is released with the voice, never left held down by a line that was cut off.
            musicDuckEnd()
        }
        commentaryPlaying = false
    }

    // --- National anthems ---
    // A team's ten-second anthem, played from the audio pack between the toss and the first ball.

    private var anthemPlayer: MediaPlayer? = null
    private var anthemToken = 0
    private var anthemDucking = false

    /** True while commentary is speaking or waiting to speak (the anthem screen waits for its introduction to end). */
    fun isCommentaryBusy(): Boolean = commentaryPlaying || commentaryQueue.isNotEmpty()

    /**
     * Runs [block] after [delayMs], unless a new delivery has started in the meantime.
     *
     * A ball's commentary is queued 400ms after it (1500ms on a no ball, to let the siren finish) and
     * nothing used to cancel that. Start the next ball inside the delay and the previous ball's line
     * was queued DURING the new ball: the ear heard "No ball!" over a ball that was not one, and the
     * new ball's own line was queued behind it and then wiped by the delivery after. [stopCommentary]
     * is what a delivery does, so a line that belongs to the ball before it is dropped instead of
     * being played over the wrong one.
     */
    fun scheduleCommentary(delayMs: Long, block: () -> Unit) {
        val generation = commentaryGeneration
        scope.launch {
            delay(delayMs)
            if (generation == commentaryGeneration) block()
        }
    }

    /** Whether this anthem is in the audio pack (it is missing until "Fetch audio into the app" has been run). */
    fun hasAnthem(fileName: String): Boolean = AudioPack.bytesFor(appContext, fileName) != null

    /**
     * Plays an anthem. Returns false, and never calls [onFinished], if the file isn't in the pack.
     * [onFinished] runs once, when the anthem ends, fails, or is stopped by the safety timer.
     */
    fun playAnthem(fileName: String, onFinished: () -> Unit): Boolean {
        stopAnthem()
        val data = AudioPack.bytesFor(appContext, fileName) ?: return false
        val token = ++anthemToken
        val player = MediaPlayer()
        val finish: () -> Unit = {
            if (token == anthemToken) {
                stopAnthem()
                onFinished()
            }
        }
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(ByteArrayMediaDataSource(data))
            player.setVolume(ANTHEM_VOLUME, ANTHEM_VOLUME)
            player.setOnPreparedListener { if (token == anthemToken) it.start() }
            player.setOnCompletionListener { finish() }
            player.setOnErrorListener { _, _, _ ->
                finish()
                true
            }
            anthemPlayer = player
            anthemDucking = true
            duckStart()
            player.prepareAsync()
            scope.launch {
                delay(ANTHEM_MAX_MS)
                finish()
            }
            true
        } catch (e: Exception) {
            runCatching { player.release() }
            false
        }
    }

    fun stopAnthem() {
        anthemToken++
        anthemPlayer?.let { runCatching { it.release() } }
        anthemPlayer = null
        if (anthemDucking) {
            anthemDucking = false
            duckEnd()
        }
    }

    /** A soft tick for the last seconds of the auto-bowl countdown. */
    fun playCountdownTick() {
        if (!settings.soundEffects) return
        playPcm(Fx.TICK, 0.7f * MASTER)
    }

    // --- Vibration ---

    // Android 12+ hands out vibrators through VibratorManager; asking for the
    // old VIBRATOR_SERVICE still works but some OEM skins (realme UI / ColorOS)
    // route it differently, so use the manager's default vibrator when we can.
    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                ?: (appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
        } else {
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    // WHY ALARM USAGE: a vibration sent with no attributes is classed by Android 13+
    // as "unknown/media" haptics, which the user can switch off in system settings
    // (and several skins, realme UI among them, ship with it low or off, or tie it to
    // the touch-feedback switch). The batting rhythm then silently never buzzes
    // although the VIBRATE permission is fine. The rhythm buzz is the player's only
    // cue they can feel, so it is sent as an ALARM-usage vibration, which follows the
    // alarm vibration setting and is not blocked by the media/touch switches.
    private val vibrationAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Plays an effect with the attributes above; if the device rejects that, plays it plainly rather than not at all. */
    @Suppress("DEPRECATION")
    private fun fire(device: Vibrator, effect: VibrationEffect) {
        try {
            device.vibrate(effect, vibrationAttributes)
        } catch (e: Exception) {
            runCatching { device.vibrate(effect) }
        }
    }
    private val hasAmplitudeControl: Boolean by lazy {
        Build.VERSION.SDK_INT >= 26 && vibrator?.hasAmplitudeControl() == true
    }

    /** A pattern in milliseconds, on-off-on-... as the web's navigator.vibrate takes it. */
    @Suppress("DEPRECATION")
    fun vibrate(vararg pattern: Long) {
        if (!settings.vibration) return
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        val timings = longArrayOf(0L) + pattern
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                if (hasAmplitudeControl) {
                    // Explicit full amplitude on every "on" segment (odd
                    // indices, since index 0 is the leading silent delay)
                    // rather than the device's own default -- see
                    // vibratePulse's doc comment for why: a weak/cheap
                    // vibration motor has the best chance of being felt
                    // at all when it's always driven at full strength.
                    val amplitudes = IntArray(timings.size) { i -> if (i % 2 == 1) 255 else 0 }
                    fire(device, VibrationEffect.createWaveform(timings, amplitudes, -1))
                } else {
                    fire(device, VibrationEffect.createWaveform(timings, -1))
                }
            } else {
                device.vibrate(timings, -1)
            }
        }
    }

    /**
     * A single short buzz for time-critical rhythm cues (the batting
     * timing minigame's per-pulse buzz), where both low latency and a
     * duration long enough to actually be felt matter.
     *
     * Deliberately NOT routed through Compose's
     * HapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
     * (as BattingScreen's rhythm pulse previously did) -- that API
     * dispatches to a per-OEM SEMANTIC "a long press was recognized"
     * system haptic, not a raw timed buzz: its whole contract is
     * "signal that a long press occurred," not "vibrate for exactly N
     * ms right now," so different Android skins are free to implement
     * it with their own duration, strength, and even an added
     * recognition delay before it fires. That lines up with reports of
     * it feeling laggy and inconsistent specifically on cheaper-motor
     * devices: a weak ERM (eccentric rotating mass) vibration motor
     * already has real spin-up lag of its own (commonly 30-80ms before
     * it reaches useful amplitude) before the buzz is even felt, and
     * stacking an OEM's own unpredictable haptic-constant handling on
     * top of that compounds it further. Calling VibrationEffect
     * directly here, exactly like vibrate() above already does for
     * every other buzz in the app (wicket/boundary effects), removes
     * that OEM-defined semantic layer entirely -- what's left is
     * genuine motor hardware variance, which durationMs and full
     * amplitude below are chosen to give the best realistic chance
     * against, but can't eliminate outright on a device with a
     * genuinely weak motor.
     *
     * durationMs defaults to 60ms: long enough to clear a cheap ERM
     * motor's typical rise time while still comfortably shorter than
     * the fastest interval the batting rhythm ever uses
     * (BattingSystem.FASTEST_INTERVAL_MS, 185ms), so consecutive pulses
     * never run into each other.
     */
    fun vibratePulse(durationMs: Long = 60L) {
        if (!settings.vibration) return
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                val amplitude = if (hasAmplitudeControl) 255 else VibrationEffect.DEFAULT_AMPLITUDE
                fire(device, VibrationEffect.createOneShot(durationMs, amplitude))
            } else {
                @Suppress("DEPRECATION")
                device.vibrate(durationMs)
            }
        }
    }

    private companion object {
        // The web's master gain. Applied to effects and the crowd, not to the
        // timing tick (a functional cue) or to commentary (which has its own).
        const val MASTER = 0.5f

        const val CROWD_BASE_GAIN_CALM = 0.09f
        const val CROWD_BASE_GAIN_TENSE = 0.2f
        const val CROWD_SWELL_GAIN = 0.4f
        const val CROWD_DUCK_FACTOR = 0.32f
        const val RAIN_GAIN = 0.45f
        /**
         * Full gain. This was 0.85, which threw away 1.4 dB of every commentary clip before it
         * reached the mix. The clips are levelled so that unity still leaves the loudest excited
         * clip 0.9 dB below full scale, so holding them back bought nothing and cost audibility.
         */
        const val COMMENTARY_VOLUME = 1.0f
        const val COMMENTARY_START_TIMEOUT_MS = 8_000L
        // Patch 503: the chatter layer's levels and timings. Half is about 6 dB down, which is enough to hear a player over
        // a commentator without losing the words, and the ramp keeps the change from clicking.
        const val COMMENTARY_DUCK_LEVEL = 0.5f
        const val COMMENTARY_RAMP_MS = 50L
        const val COMMENTARY_RAMP_STEPS = 4
        const val CHATTER_POLL_MS = 120L
        const val CHATTER_WAIT_MS = 300L
        const val CHATTER_WAIT_STEPS = 40

        /**
         * Patch 458: a title chant plays at this share of whatever the crowd bed is playing at, so it keeps its place when the crowd swells or ducks.
         *
         * Patch 501: 1.0, not 0.16. At 0.16 a chant played at about 0.005 of full scale, roughly 16 dB UNDER the bed it is meant to sit on, so a chant that was
         * in the pack could not be picked out of the crowd at all. At 1.0 it is level with the bed: the same crowd, saying a name. The two rules that guard it - never
         * over a line, and six seconds apart - are what keep a louder chant from ever becoming an interruption.
         */
        const val CHANT_SHARE = 1.0f

        /** Patch 458: silence between one chant and the next, so a six off the first ball of an over cannot stack on an entrance chant. */
        const val CHANT_GAP_MS = 6_000L
        /** Patch 507: how long a chant waits for a commentary line before giving up, and how often it looks. */
        const val CHANT_WAIT_MS = 300L
        const val CHANT_WAIT_STEPS = 40
        /** Patch 508: the ceiling on a held chatter line. It is a backstop, not the trigger: the trigger is the sequence ending. */
        const val CHATTER_GIVE_UP_MS = 30_000L

        /** Patch 462: whether the match music plays at all. False leaves the entrance and boundary music out and changes nothing else. */
        const val USE_MATCH_MUSIC = true

        /**
         * Patch 462: where the ENTRANCE music sits: a titled player walking out, under his announcement. At the default Music slider of 0.6 this is 0.042, a little
         * above the calm crowd bed (0.0315), which is what he hears it against - nothing is swelling and nothing is playing at full gain at that moment.
         */
        const val MATCH_MUSIC_GAIN = 0.07f

        /**
         * Patch 501: where the BOUNDARY music sits, a number of its own, because a four or a six is a completely different moment from an entrance.
         *
         * On that ball the six or four sound plays at full gain, the crowd swells to 0.14 and a cheer lands, all inside the first second. At 0.07 (0.042 at the
         * default slider) the track measured about 11 dB under that swell and 29 dB under the boundary sound: a quarter-second blip, then gone. At 0.30 it plays
         * at 0.18 at the default slider, about 15 dB above the calm bed and level with the swell - a PA over the crowd rather than a whisper under it - and still
         * well under the voice.
         */
        // Patch 510: 0.30 -> 0.55. With the music slider out of the sum that is 0.22 under a commentary line and 0.55 after it, against 0.072 and 0.18
        // before: about +9.7 dB, and 1.6 times the crowd bed at the swell rather than half of it.
        const val BOUNDARY_MUSIC_GAIN = 0.55f

        /** Patch 462: how far the music comes down while a commentary line is speaking (the crowd itself ducks to 0.32). Patch 501: the voice only. */
        const val MATCH_MUSIC_DUCK_FACTOR = 0.4f

        /** Load the next commentary clip while the current one speaks (false = old one-at-a-time behaviour). */
        const val COMMENTARY_PREFETCH = true

        /** Breath between the two commentators when the next clip is already loaded. */
        const val COMMENTARY_HANDOVER_MS = 140L

        /**
         * Play the real crowd recording as a live stereo stream (wide, seamless, breathing, opens
         * up with tension). False = the old plain looping player, exactly as before.
         */
        const val USE_RECORDED_STEREO_CROWD = true

        /** Use the live synthesised stereo crowd (false = the old recorded crowd loop). */
        const val USE_LIVE_CROWD = false

        /** Anthem loudness, and the longest one is allowed to play (they are cut to 10 s) before a safety stop. */
        const val ANTHEM_VOLUME = 0.9f
        const val ANTHEM_MAX_MS = 13_000L

        // The aim tone's playback-rate sweep — a wide range so the pitch
        // change across a drag is obvious, not subtle. Unmeasured on a real
        // device yet; if a drag feels like it needs finer resolution at one
        // end, narrow the range or make the mapping non-linear rather than
        // widening it further.
        const val AIM_TONE_MIN_RATE = 0.6f
        const val AIM_TONE_MAX_RATE = 2.4f
        const val AIM_TONE_GAIN = 0.55f

        // How long the aim tone may run with no start/update before the
        // watchdog cuts it off. Generous on purpose: a finger held still
        // while deciding sends no updates, and that must not silence the
        // tone. It only has to be finite.
        const val AIM_TONE_WATCHDOG_MS = 8_000L

        // DRS heartbeat/bgm gains, applied on top of MASTER like every
        // other effect. The user explicitly asked for the music bed to
        // stay quiet, so DRS_BGM_GAIN sits well under DRS_HEARTBEAT_GAIN —
        // the heartbeat should read as the main tension cue, the music as
        // a bed underneath it and the spoken tracking steps.
        // Patch 178: full volume (it was 0.55 x MASTER, about a quarter). Lower this if it drowns the third umpire's voice.
        // Patch 284: it did drown him. At 1.0 the heartbeat measures -14.0 LUFS, 9.4 dB ABOVE the third umpire's
        // lines (-23.4), so on a phone his tracking steps were the quietest thing in the review. 0.3 puts the bed at
        // about -24.5 LUFS, roughly where it sat before 178 (0.55 x MASTER = 0.275), and leaves the voice 5 dB on top.
        const val DRS_HEARTBEAT_GAIN = 0.3f
        const val DRS_HEARTBEAT_MAX_MS = 90_000L
        const val DRS_BGM_GAIN = 0.18f

        // Patch 174: the duck quack. USE_DUCK_SOUND = false switches it off; the start delay lets the wicket sound and the crowd's roar come first; the gap is the quack's length plus a breath.
        const val USE_DUCK_SOUND = true
        const val DUCK_START_DELAY_MS = 1200L
        const val DUCK_GAP_MS = 1100L

        // Patch 175: the stadium celebration (horn + drum together, each 2 or 3 times, quietly, swinging between the left and right speakers).
        // USE_STADIUM_CELEBRATION = false switches it off.
        const val USE_STADIUM_CELEBRATION = true
        // LEVELS: how loud the whole thing is. They are low on purpose: about 6 dB under the crowd's cheer, so commentary and the game stay clear. Raise or lower these two first.
        const val HORN_LEVEL = 0.42f
        const val DRUM_LEVEL = 0.55f
        // CALIBRATION: the four clips were measured (average level of the part that sounds): horn 1 -8.5 dBFS, horn 2 -7.7, drum 1 -17.9, drum 4 -16.5, with the horns peaking
        // over full scale. Each clip is scaled to the level of drum 1, so whichever one is picked sounds equally loud. Do not change these unless the clips are regenerated.
        const val HORN_NORM_1 = 0.335f
        const val HORN_NORM_2 = 0.308f
        const val DRUM_NORM_1 = 1.0f
        const val DRUM_NORM_4 = 0.842f
        // Gap between repeats (a horn clip is 3 s, a drum clip 5 s, so the repeats run into each other's tails), and how much quieter each repeat is.
        const val HORN_GAP_MS = 2200L
        const val DRUM_GAP_MS = 3800L
        const val STADIUM_REP_FALLOFF = 0.82f
        // PAN: how far to one side each repeat goes (0 = centre, 1 = fully one side). The horn and the drum are always on OPPOSITE sides and swap sides on every repeat.
        const val STADIUM_PAN = 0.7f

        val ONE_SHOT_ASSETS = listOf(
            RecordedAsset.BAT_HIT,
            RecordedAsset.SMALL_CHEER,
            RecordedAsset.BIG_ROAR,
            RecordedAsset.COIN_FLIP,
            RecordedAsset.THUNDER,
            RecordedAsset.DRS_THIRD_UMPIRE_CHECK,
            RecordedAsset.DRS_FIRECRACKER,
            RecordedAsset.DRS_LOSE,
            RecordedAsset.DRS_UMPIRES_CALL_AGAINST,
            RecordedAsset.DRINKS_BREAK,
            RecordedAsset.AUCTION_GAVEL,
            RecordedAsset.DUCK,
            RecordedAsset.STADIUM_HORN_1,
            RecordedAsset.STADIUM_HORN_2,
            RecordedAsset.STADIUM_DRUM_1,
            RecordedAsset.STADIUM_DRUM_4,
            RecordedAsset.RUN_STEPS_1,
            RecordedAsset.RUN_STEPS_2,
            RecordedAsset.APPEAL_1,
            RecordedAsset.APPEAL_2,
            RecordedAsset.APPEAL_3,
            RecordedAsset.APPEAL_4,
            RecordedAsset.APPEAL_5,
            RecordedAsset.APPEAL_6,
            // Patch 420: the end-of-over sting. Loaded here with the rest, so a pack without it is named in the report.
            RecordedAsset.OVER_STING,
            // Patch 660: the shop's confirmation and the victory sting, loaded the same way, so a pack without either is named in the report.
            RecordedAsset.CAREER_PURCHASE,
            RecordedAsset.MATCH_VICTORY,
            RecordedAsset.MATCH_LOSS
        )

        /** The appeal clips: one is played at random each time. */
        val APPEAL_ASSETS = listOf(
            RecordedAsset.APPEAL_1,
            RecordedAsset.APPEAL_2,
            RecordedAsset.APPEAL_3,
            RecordedAsset.APPEAL_4,
            RecordedAsset.APPEAL_5,
            RecordedAsset.APPEAL_6
        )

        // --- Your own sounds (tools/user_sounds, see USER_SOUNDS.md) ---

        /** Switch off to get every sound the game had before your own ones. */
        const val USE_USER_SOUNDS = true

        /** Switch off to get the old crowd back instead of your background_loop crowd sound. */
        const val USE_BACKGROUND_LOOP = true

        /** Switch off to have no main-menu music. */
        const val USE_MENU_MUSIC = true

        /** The main-menu music's full level at 100% on the "Background music volume" slider. */
        const val MENU_MUSIC_GAIN = 0.7f

        /** Loudness of your short sounds (the old effects are 0.5 x 0.9); lower it if they are louder than the rest. */
        const val USER_SOUND_GAIN = 0.9f

        /**
         * Patch 420: the end-of-over sting's level, and how long after the over line it starts.
         *
         * Both live here, named, so the ear that owns the sound can move them without a search. The gain is well below the
         * voice - MASTER is 0.5 and a recording plays at about 0.9 - so the sting marks the moment without covering the
         * words. The delay is 0, which puts it at the same instant as the over line; raise it to move the sting later.
         */
        const val OVER_STING_GAIN = 0.35f
        const val OVER_STING_DELAY_MS = 0L

        /**
         * Patch 660: the two new stings' levels, and the only dials they have.
         *
         * The shop's confirmation is short and has nothing under it, so it plays near a user sound. The victory sting has the crowd
         * still running underneath it and a commentary line over it, so it sits lower than a plain effect: it marks the win without
         * covering the words. One number each, named here, so the ear that owns the sound can move them without a search.
         */
        const val PURCHASE_GAIN = 0.85f
        const val VICTORY_GAIN = 0.7f

        /**
         * Patch 661: the loss note's level, and the one place it is decided.
         *
         * The recording is a struck note at 0.149 RMS and the victory sting is 0.112, so at the victory's own 0.7 it would be the louder
         * of the two, which a loss must not be. 0.5 puts it at 0.075 against the victory's 0.078: level with it, never over it. It is
         * still far above the crowd bed that carries on underneath (about 0.075 peak at full tension), so a short note is heard plainly.
         */
        const val LOSS_GAIN = 0.5f

        /**
         * Playing level of the sounds that must stand out (1, 2 or 3 runs, a four, a six, a bowled batter): the loudest a
         * sound can be played. The extra loudness comes from the boost tools/fetch_audio.sh gives those four files
         * (HIGHLIGHT_BOOST_DB there), so run "Fetch audio into the app" again to hear it.
         */
        const val HIGHLIGHT_GAIN = 1.0f

        /** The crowd loop's full level at 100% on the "Crowd volume" slider, and how far it dips under speech and the no-ball sound. */
        const val BACKGROUND_LOOP_GAIN = 0.8f
        const val BACKGROUND_DUCK_FACTOR = 0.3f

        val USER_ONE_SHOTS = listOf(
            RecordedAsset.US_BAT_SWING,
            RecordedAsset.US_BOWLER_STEPS,
            RecordedAsset.US_BOWL_RELEASE,
            RecordedAsset.US_BOWLED,
            RecordedAsset.US_DEFENSIVE_SHOT,
            RecordedAsset.US_EDGE_OF_BAT,
            RecordedAsset.US_FOUR_RUNS,
            RecordedAsset.US_MENU_OPEN,
            RecordedAsset.US_NOBALL,
            RecordedAsset.US_RUNS_1_2_3,
            RecordedAsset.US_SIX_RUNS
        )
    }
}
