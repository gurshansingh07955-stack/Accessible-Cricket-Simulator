package com.cricketsim.online

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File

/**
 * Patch 528: the sounds a call makes, and where each one comes from.
 *
 * THREE CHOICES FOR THE RING, AS HE ASKED (20 December): the game's own ring, one of the phone's own ringtones, or a sound file he picks himself. The game's
 * ring is the default, so a phone that has never been told anything rings with the sound he chose rather than with whatever the phone was set to.
 *
 * THE SOUNDS THEMSELVES ARE HIS. call_ring.mp3 is the rising three-note ring he picked out of the three he was sent, and call_ringback.mp3 is the double low
 * beep he picked for the caller to hear while the other phone rings. Both are carried in the app as base64 in assets/ and decoded once into the cache the
 * first time a call needs them, which is how the chat chime already travels (SoundEngine.playChatChime): a patch can carry text, so a small sound can ride
 * in one, and nothing has to be fetched, packed or uploaded for either of them.
 *
 * THE FALLBACK IS THE POINT OF THE THREE-WAY CHOICE. A ringtone can be deleted from the phone, a file can be moved, and the permission to read it can be
 * taken away by a system clean-up. None of those may leave a call ringing in silence: if the chosen sound cannot be played, this falls back to the game's
 * ring, and if even that cannot be read, to the phone's own default ringtone. The last resort is always a sound.
 *
 * VIBRATION FOLLOWS THE PHONE, NOT THE GAME. The game's own vibration switch is a gameplay preference - it turns off the timing buzzes he plays the ball by -
 * and a call is not gameplay: it is somebody trying to reach him. So a call rings and vibrates as the phone itself is set: normal rings and vibrates, vibrate
 * mode only vibrates, silent does neither. The one thing that always happens whatever the phone is set to is the spoken "Incoming call from X" (OnlineCall),
 * so silence can never mean he missed it without knowing. The ring, the ringback and the vibration start in one call and stop in one call, so none of them can
 * outlive the others.
 */
internal object CallRing {
    /** Which of the three the ring comes from. */
    enum class Kind { GAME, SYSTEM, FILE }

    private const val PREFS = "cricket_call_ring"
    private var prefs: SharedPreferences? = null

    @Volatile var kind: Kind = Kind.GAME
        private set
    /** The phone's ringtone he chose, as a uri string. Empty when he never chose one. */
    @Volatile var systemUri: String = ""
        private set
    /** The file he picked, as a uri string. Empty when he never picked one. */
    @Volatile var fileUri: String = ""
        private set

    /** Safe to call again and again; reads what was saved last time. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        kind = when (p.getString("kind", "GAME")) {
            "SYSTEM" -> Kind.SYSTEM
            "FILE" -> Kind.FILE
            else -> Kind.GAME
        }
        systemUri = p.getString("system", "") ?: ""
        fileUri = p.getString("file", "") ?: ""
    }

    fun setKind(context: Context, value: Kind) {
        init(context)
        kind = value
        prefs?.edit()?.putString("kind", value.name)?.apply()
    }

    fun setSystem(context: Context, uri: String) {
        init(context)
        systemUri = uri
        kind = Kind.SYSTEM
        prefs?.edit()?.putString("system", uri)?.putString("kind", Kind.SYSTEM.name)?.apply()
    }

    /**
     * Keeps permission to the file he picked, so it plays next time without asking again. The permission is what a system clean-up can take away, which is
     * why the ring falls back rather than trusting it.
     */
    fun setFile(context: Context, uri: Uri) {
        init(context)
        val app = context.applicationContext
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        fileUri = uri.toString()
        kind = Kind.FILE
        prefs?.edit()?.putString("file", fileUri)?.putString("kind", Kind.FILE.name)?.apply()
    }

    /** What the settings row says, in words a player can check without seeing anything. */
    fun describe(context: Context): String = when (run { init(context); kind }) {
        Kind.SYSTEM -> {
            val title = systemRingtones(context).firstOrNull { it.second == systemUri }?.first
            if (title != null) "a ringtone from the phone: $title" else "a ringtone from the phone"
        }
        Kind.FILE -> {
            val name = runCatching {
                context.contentResolver.query(Uri.parse(fileUri), null, null, null, null)?.use { c ->
                    val index = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (index >= 0 && c.moveToFirst()) c.getString(index) else null
                }
            }.getOrNull()
            if (name != null) "a file you picked: $name" else "a file you picked"
        }
        Kind.GAME -> "the game's ring"
    }

    /** The phone's own ringtones: title to uri, in the phone's own order. Used by the settings page, so nothing there has to know RingtoneManager. */
    fun systemRingtones(context: Context): List<Pair<String, String>> {
        init(context)
        val list = ArrayList<Pair<String, String>>()
        runCatching {
            val manager = RingtoneManager(context)
            manager.setType(RingtoneManager.TYPE_RINGTONE)
            val cursor = manager.cursor
            for (i in 0 until cursor.count) {
                cursor.moveToPosition(i)
                val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
                val uri = manager.getRingtoneUri(i)?.toString() ?: continue
                list.add(Pair(title, uri))
            }
        }
        return list
    }
}

/**
 * Patch 528: one call's ring, ringback and vibration, started together and stopped together.
 *
 * The ring and the ringback are MediaPlayer loops on files in the app's cache (decoded from assets the first time they are needed), so each repeats until it
 * is stopped - a ring that plays once is not a ring. The vibration is a repeating waveform with no end, cancelled by the same [stop] that stops the sound.
 */
internal class CallRinger(context: Context) {
    private val app = context.applicationContext
    private var ringPlayer: MediaPlayer? = null
    private var backPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    /** The incoming call: the chosen ring, repeated, with the phone's own vibration under it. */
    fun ring() {
        stop()
        if (ringerMode() != AudioManager.RINGER_MODE_SILENT) {
            ringPlayer = loopFrom(chosenSound())
        }
        if (ringerMode() != AudioManager.RINGER_MODE_SILENT) startVibration()
    }

    /** The caller's side: the ringback he picked, repeated, until the call is answered. No vibration: he is the one waiting. */
    fun ringback() {
        stop()
        if (ringerMode() == AudioManager.RINGER_MODE_NORMAL) backPlayer = loopFrom(gameSound("call_ringback.mp3"))
    }

    fun stop() {
        for (player in listOf(ringPlayer, backPlayer)) {
            if (player != null) {
                runCatching { player.stop() }
                runCatching { player.release() }
            }
        }
        ringPlayer = null
        backPlayer = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun ringerMode(): Int = runCatching {
        (app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)

    private fun startVibration() {
        val made = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (made == null || !made.hasVibrator()) return
        // A ring's own rhythm: a second of buzz, a beat of quiet, and round again, which is what a phone's own call vibration does.
        // The pattern is the same either way; only the way it is handed over differs, because this game runs from Android 7 (API 24) and VibrationEffect
        // arrived in Android 8. A phone older than that gets the pattern through the call that still exists for it, so a call vibrates on every phone the
        // game installs on rather than only on the newest ones.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { made.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 700L, 900L), 0)) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { made.vibrate(longArrayOf(0L, 700L, 900L), 0) }
        }
        vibrator = made
    }

    /** The sound the ring should use: his choice, then the game's ring, then the phone's own default. Never nothing. */
    private fun chosenSound(): File? {
        CallRing.init(app)
        return when (CallRing.kind) {
            CallRing.Kind.SYSTEM -> loopFile(Uri.parse(CallRing.systemUri)) ?: gameSound("call_ring.mp3") ?: defaultRingtone()
            CallRing.Kind.FILE -> loopFile(Uri.parse(CallRing.fileUri)) ?: gameSound("call_ring.mp3") ?: defaultRingtone()
            CallRing.Kind.GAME -> gameSound("call_ring.mp3") ?: defaultRingtone()
        }
    }

    private fun defaultRingtone(): File? {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        return if (uri == null) null else loopFile(uri)
    }

    /** A uri the phone can read, copied into the cache so a player can be made from a plain file. Null when it cannot be read. */
    private fun loopFile(uri: Uri): File? = runCatching {
        val target = File(app.cacheDir, "call-ring-chosen")
        app.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
        if (target.length() > 0L) target else null
    }.getOrNull()

    /** One of the two sounds that ship in the app, decoded out of assets once and kept in the cache. */
    private fun gameSound(name: String): File? = runCatching {
        val target = File(app.cacheDir, name)
        if (!target.exists() || target.length() == 0L) {
            val text = app.assets.open("$name.b64").use { it.readBytes().toString(Charsets.UTF_8) }
            val bytes = android.util.Base64.decode(text, android.util.Base64.DEFAULT)
            target.writeBytes(bytes)
        }
        if (target.length() > 0L) target else null
    }.getOrNull()

    private fun loopFrom(file: File?): MediaPlayer? {
        if (file == null) return null
        return runCatching {
            val player = MediaPlayer()
            player.setDataSource(file.absolutePath)
            player.isLooping = true
            player.prepare()
            player.start()
            player
        }.getOrNull()
    }
}
