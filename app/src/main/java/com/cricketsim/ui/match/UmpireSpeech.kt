package com.cricketsim.ui.match

import com.cricketsim.audio.GameServices
import com.cricketsim.audio.UmpireLines
import kotlinx.coroutines.delay

/**
 * Plays the umpire's recorded clip(s) in the umpire's own voice (see audio/UmpireLines.kt). If a clip is not in the
 * pack, or sound effects are off, the phone's own speech says `fallback` instead, so a decision is never silent.
 */
fun GameServices.umpireSay(ids: List<String>, fallback: String) {
    if (!sound.playUmpire(*ids.toTypedArray())) announceSpoken(fallback)
}

/** Waits until the umpire has finished speaking (at most `maxMs`), so the next thing starts in step with him. */
suspend fun GameServices.awaitUmpire(maxMs: Long = 9000L) {
    var waited = 0L
    while (sound.umpireVoice.isSpeaking && waited < maxMs) {
        delay(100L)
        waited += 100L
    }
}

/**
 * Patch 173: the TV director's cue before a review step ("Front on view, showing in three, two, one."), in his own recorded voice, and it returns when he has
 * finished. A step with no cue returns at once. With no recording the phone's voice reads the cue (and a pause is left for it).
 */
suspend fun GameServices.directorCue(spoken: String) {
    val id = UmpireLines.directorClipFor(spoken) ?: return
    if (sound.playUmpire(id)) {
        awaitUmpire()
        delay(250L)
    } else {
        announceSpoken(UmpireLines.directorTextFor(id))
        delay(2200L)
    }
}
