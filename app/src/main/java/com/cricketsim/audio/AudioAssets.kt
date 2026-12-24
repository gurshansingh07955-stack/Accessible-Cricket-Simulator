package com.cricketsim.audio

import android.content.Context
import java.io.File

/**
 * Patch 414: the real recordings the web app uses, and the two places Android looks for one. There is no third place.
 *
 *   1. Decrypted from the bundled R.raw.audio_pack (see AudioPack.kt) —
 *      instant, offline, and the only copy of it that ships in the APK
 *      (no individually-named, directly playable file sitting in the app;
 *      see AudioPack.kt's doc comment for exactly what that does and does
 *      not protect against).
 *   2. A copy already in the app's private storage, left there by an older
 *      build that still downloaded one.
 *
 * Nothing is fetched over the network any more. A recording that the pack did not have used to be downloaded from the web
 * app's host, so the same phone played different sounds depending on its signal, an offline player got silence, and nothing
 * anywhere said which of the two had happened. When neither place has the recording, SoundEngine plays its own synthesised
 * stand-in (Synth.kt) and writes the recording's name into the report (see standInFor and noteMissingSounds there), so the
 * game is never silent and the gap is never invisible.
 *
 * VERIFIED: every path below answers HTTP 200 (audio/mpeg) on the web
 * app's public host, and the paths are copied verbatim from
 * helpers/audioManager.tsx — except the six DRS_* entries, which have no
 * web-app equivalent (Decision Review System is Android-only; see
 * DrsSystem.kt) and were generated straight onto that same host by
 * tools/fetch_audio.sh's ElevenLabs generation pass instead.
 *
 * LICENCE: the crowd recording's file name suggests a third-party stock
 * source, and it is bundled (inside the encrypted pack) in every APK.
 * Check its licence before distributing.
 *
 * The AI commentary clips (`/_cdn/commentary/<id>.mp3`) are handled by SoundEngine rather than here, and since patch 411
 * they come from the pack only, with the line's text spoken when the pack has no clip.
 *
 * RecordedAsset.path is kept as the record of where each sound came from (tools/fetch_audio.sh fetches them by it). Nothing
 * in the app reads it any more.
 */
enum class RecordedAsset(val fileName: String, val path: String, val rawName: String) {
    CROWD_BED(
        "crowd_ambience.mp3",
        "/_cdn/static/1dd47f8a-7a8c-4ede-acef-ca28b4493556-arunangshubanerjee-live-football-match-stadium-crowd-cheering-5634.mp3",
        "crowd_ambience"
    ),
    SMALL_CHEER("small_crowd_cheer.mp3", "/_cdn/sfx/small_crowd_cheer.mp3", "small_crowd_cheer"),
    BIG_ROAR("big_crowd_roar.mp3", "/_cdn/sfx/big_crowd_roar.mp3", "big_crowd_roar"),
    COIN_FLIP("coin_flip.mp3", "/_cdn/sfx/coin_flip.mp3", "coin_flip"),
    // Patch 174: the duck quack (a batter out for no runs); ElevenLabs sound effect, made stereo by the audio step (tools/fetch_audio.sh).
    DUCK("duck_quack.mp3", "/_cdn/sfx/duck_quack.mp3", "duck_quack"),
    // Patch 175: the stadium horns and drums (ElevenLabs sound effects, real stereo) played together for a star player's entrance and for milestones.
    STADIUM_HORN_1("stadium_horn_1.mp3", "/_cdn/sfx/stadium_horn_1.mp3", "stadium_horn_1"),
    STADIUM_HORN_2("stadium_horn_2.mp3", "/_cdn/sfx/stadium_horn_2.mp3", "stadium_horn_2"),
    STADIUM_DRUM_1("stadium_drum_1.mp3", "/_cdn/sfx/stadium_drum_1.mp3", "stadium_drum_1"),
    STADIUM_DRUM_4("stadium_drum_4.mp3", "/_cdn/sfx/stadium_drum_4.mp3", "stadium_drum_4"),
    // Patch 176: two recordings of two people sprinting on grass, for running between the wickets.
    RUN_STEPS_1("run_steps_1.mp3", "/_cdn/sfx/run_steps_1.mp3", "run_steps_1"),
    RUN_STEPS_2("run_steps_2.mp3", "/_cdn/sfx/run_steps_2.mp3", "run_steps_2"),
    BAT_HIT(
        "bat_hit.mp3",
        "/_cdn/static/90a609ea-4f7c-42a2-aa68-e04a150e343c-NoiseFree_1788362501831.mp3",
        "bat_hit"
    ),
    RAIN("rain_ambience.mp3", "/_cdn/sfx/rain_ambience.mp3", "rain_ambience"),
    THUNDER("thunder_crack.mp3", "/_cdn/sfx/thunder_crack.mp3", "thunder_crack"),

    // --- Decision Review System (see DrsSystem.kt / DrsScreens.kt) ---
    // Generated via ElevenLabs' sound-generation endpoint, not recorded —
    // "Recorded" here just means "a real audio file", the same as THUNDER
    // and the crowd/rain beds above, all of which SoundEngine treats
    // identically regardless of how they were produced.
    DRS_THIRD_UMPIRE_CHECK("drs_third_umpire_check.mp3", "/_cdn/sfx/drs_third_umpire_check.mp3", "drs_third_umpire_check"),
    DRS_HEARTBEAT("drs_heartbeat.mp3", "/_cdn/sfx/drs_heartbeat.mp3", "drs_heartbeat"),
    DRS_BGM("drs_bgm.mp3", "/_cdn/sfx/drs_bgm.mp3", "drs_bgm"),
    DRS_FIRECRACKER("drs_firecracker.mp3", "/_cdn/sfx/drs_firecracker.mp3", "drs_firecracker"),
    DRS_LOSE("drs_lose.mp3", "/_cdn/sfx/drs_lose.mp3", "drs_lose"),
    DRS_UMPIRES_CALL_AGAINST("drs_umpires_call_against.mp3", "/_cdn/sfx/drs_umpires_call_against.mp3", "drs_umpires_call_against"),

    // --- Drinks break ---
    DRINKS_BREAK("drinks_break_drinking.mp3", "/_cdn/sfx/drinks_break_drinking.mp3", "drinks_break_drinking"),

    // --- IPL auction: a real gavel (public domain), fetched and trimmed by tools/fetch_audio.sh ---
    AUCTION_GAVEL("auction_gavel.mp3", "/_cdn/sfx/auction_gavel.mp3", "auction_gavel"),

    // --- The fielders' appeal for an out (ElevenLabs sound effects, /_cdn/sfx/appeal_<n>.mp3): one is played at random. ---
    APPEAL_1("appeal_1.mp3", "/_cdn/sfx/appeal_1.mp3", "appeal_1"),
    APPEAL_2("appeal_2.mp3", "/_cdn/sfx/appeal_2.mp3", "appeal_2"),
    APPEAL_3("appeal_3.mp3", "/_cdn/sfx/appeal_3.mp3", "appeal_3"),
    APPEAL_4("appeal_4.mp3", "/_cdn/sfx/appeal_4.mp3", "appeal_4"),
    APPEAL_5("appeal_5.mp3", "/_cdn/sfx/appeal_5.mp3", "appeal_5"),
    APPEAL_6("appeal_6.mp3", "/_cdn/sfx/appeal_6.mp3", "appeal_6"),

    // --- Your own sounds: tools/user_sounds/<name>.<any format>, packed by tools/fetch_audio.sh as us_<name>.mp3.
    // They exist only in the pack (the path is a placeholder that is never downloaded), and every one is
    // optional: if a file is missing the game uses the sound it used before. See USER_SOUNDS.md. ---
    US_BACKGROUND_LOOP("us_background_loop.mp3", "/_cdn/user/us_background_loop.mp3", "us_background_loop"),
    US_MAIN_MENU("us_mainmenu.mp3", "/_cdn/user/us_mainmenu.mp3", "us_mainmenu"),
    US_BAT_SWING("us_bat_swing.mp3", "/_cdn/user/us_bat_swing.mp3", "us_bat_swing"),
    US_BOWLER_STEPS("us_bowler_steps.mp3", "/_cdn/user/us_bowler_steps.mp3", "us_bowler_steps"),
    US_BOWL_RELEASE("us_bowl_release.mp3", "/_cdn/user/us_bowl_release.mp3", "us_bowl_release"),
    US_BOWLED("us_bowled.mp3", "/_cdn/user/us_bowled.mp3", "us_bowled"),
    US_DEFENSIVE_SHOT("us_defensive_shot.mp3", "/_cdn/user/us_defensive_shot.mp3", "us_defensive_shot"),
    US_EDGE_OF_BAT("us_edge_of_bat.mp3", "/_cdn/user/us_edge_of_bat.mp3", "us_edge_of_bat"),
    US_FOUR_RUNS("us_four_runs.mp3", "/_cdn/user/us_four_runs.mp3", "us_four_runs"),
    US_MENU_OPEN("us_menuopen.mp3", "/_cdn/user/us_menuopen.mp3", "us_menuopen"),
    US_NOBALL("us_noball.mp3", "/_cdn/user/us_noball.mp3", "us_noball"),
    US_RUNS_1_2_3("us_runs_1_2_3.mp3", "/_cdn/user/us_runs_1_2_3.mp3", "us_runs_1_2_3"),
    US_SIX_RUNS("us_six_runs.mp3", "/_cdn/user/us_six_runs.mp3", "us_six_runs"),

    /**
     * Patch 420: the end-of-over sting, a three-note arpeggio made for this game and sampled from nothing.
     *
     * It never came from the web app, so it has no host path, and the empty string is the truth rather than a missing value:
     * the file lives in tools/sfx_overrides/over_sting.mp3.b64, and tools/fetch_audio.sh decodes it into the pack like any
     * other recording. Nothing reads path since patch 414.
     */
    OVER_STING("over_sting.mp3", "", "over_sting"),

    /**
     * Patch 660: the career shop's confirmation, and the sound of winning a match.
     *
     * Both were made for this game and sampled from nothing: the shop's sound is a kit bag set down, a hand on leather and a warm
     * two-note bell, and the victory sting is a timpani roll into a brass fanfare over a crowd, built on his own licence-free crowd
     * recording. Neither came from the web app, so neither has a host path and the empty string is the truth rather than a missing
     * value: the files live in tools/sfx_overrides/<name>.mp3.b64, and tools/fetch_audio.sh decodes them into the pack like any other
     * recording. He chose both by ear from three candidates each.
     */
    CAREER_PURCHASE("career_purchase.mp3", "", "career_purchase"),
    MATCH_VICTORY("match_victory.mp3", "", "match_victory"),

    /**
     * Patch 661: losing a match. One low struck note (C4) left to die: no melody, no second note, nothing after it. A full stop rather
     * than a scene - he chose it by ear from three, and turned down the same bell as the shop's confirmation falling instead, which was
     * the cleverer idea and the plainer object won. No crowd and no foley in it, and nothing that needs a stadium to make sense.
     *
     * Made for this game, so it has no host path: the file lives in tools/sfx_overrides/match_loss.mp3.b64 and tools/fetch_audio.sh
     * decodes it into the pack like any other recording.
     */
    MATCH_LOSS("match_loss.mp3", "", "match_loss")
}

sealed interface AssetSource {
    data class Raw(val resId: Int) : AssetSource
    data class Local(val file: File) : AssetSource

    /** Decrypted straight from the bundled pack, held in memory only — see AudioPack.kt. */
    data class Bytes(val bytes: ByteArray) : AssetSource
}

object AudioAssets {

    /** A copy that is available right now (bundled, or already in the app's storage), or null. Never touches the network. */
    fun find(context: Context, asset: RecordedAsset): AssetSource? {
        AudioPack.bytesFor(context, asset.fileName)?.let { return AssetSource.Bytes(it) }
        // Legacy fallback: an older build's loose named resource, if one
        // somehow still exists. Harmless dead code once the pack is in use
        // (nothing is ever shipped there any more — see tools/fetch_audio.sh).
        val resId = context.resources.getIdentifier(asset.rawName, "raw", context.packageName)
        if (resId != 0) return AssetSource.Raw(resId)
        val file = cacheFile(context, asset)
        return if (file.exists() && file.length() > 0L) AssetSource.Local(file) else null
    }

    private fun cacheFile(context: Context, asset: RecordedAsset): File {
        val directory = File(context.filesDir, "audio")
        directory.mkdirs()
        return File(directory, asset.fileName)
    }
}
