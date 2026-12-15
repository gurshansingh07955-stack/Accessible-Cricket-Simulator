package com.cricketsim.logic

/**
 * Patch 462: which music track plays next. A, then D, then E, then A again, for ever: the same track is never the answer to two triggers running.
 *
 * It lives here rather than inside SoundEngine so its order can be tested without a phone. SoundEngine keeps one of these for the entrance music and one for the
 * boundary music, which is what lets an entrance and a boundary cycle independently instead of taking turns out of one shared place.
 */
class MusicRotation(private val trackCount: Int) {

    private var next = 0

    /** The track to play now, and moves on to the one after it. A list with nothing in it answers 0 and nothing else happens. */
    fun take(): Int {
        if (trackCount <= 0) return 0
        val index = next % trackCount
        next++
        return index
    }
}
