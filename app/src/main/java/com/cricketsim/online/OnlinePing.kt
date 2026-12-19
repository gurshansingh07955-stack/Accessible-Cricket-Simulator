package com.cricketsim.online

import kotlinx.coroutines.delay

/**
 * Patch 518: the ping a player hears during an online match.
 *
 * What he asked for on 19 December was "how much ping is coming, like 50, 45": the round trip from his own phone to the server the match is being
 * played on, in milliseconds, while he is playing. That is what this measures, and nothing else - not the server's own processing time, not the
 * database's, not a keep-awake check. The number is the one thing that tells him whether a slow ball is his line or the game.
 *
 * WHY THREE SAMPLES AND THE MIDDLE ONE. One timing on a mobile network is noise: a single slow packet reads as a terrible line and a single fast one
 * hides a bad one. Three are taken a moment apart and the middle of them is what he hears, which is the honest single number to say out loud.
 *
 * A sleeping free server is not a slow line. The first attempt is given one more try after a pause, because the first knock after a quiet spell can be
 * the server waking rather than the line being bad; if that second knock also does not come back, the answer is that it could not be measured, which is
 * true, rather than a number that is really the server starting up.
 */
internal object OnlinePing {
    private const val SAMPLES = 3
    private const val SAMPLE_TIMEOUT_MS = 5_000
    private const val SAMPLE_GAP_MS = 150L
    private const val WAKE_RETRY_WAIT_MS = 2_000L
    /** At or above this the line is slow enough to say so. */
    private const val SLOW_MS = 400
    /** At or above this it is worth a word, but it is still playable. */
    private const val TOLERABLE_MS = 150

    /** The round trip in milliseconds, or null when it could not be measured at all. */
    suspend fun measure(): Int? {
        val samples = ArrayList<Int>()
        for (i in 0 until SAMPLES) {
            var ms = OnlineApi.pingOnce(SAMPLE_TIMEOUT_MS)
            if (ms == null && i == 0) {
                delay(WAKE_RETRY_WAIT_MS)
                ms = OnlineApi.pingOnce(SAMPLE_TIMEOUT_MS)
            }
            if (ms == null) break
            samples.add(ms)
            if (i < SAMPLES - 1) delay(SAMPLE_GAP_MS)
        }
        if (samples.isEmpty()) return null
        samples.sort()
        return samples[samples.size / 2]
    }

    /** The words for a round trip, said in one breath. */
    fun words(ms: Int?): String = when {
        ms == null -> "The ping could not be measured. Check your connection and try again."
        ms >= SLOW_MS -> "Ping " + ms + " milliseconds. That is slow."
        ms >= TOLERABLE_MS -> "Ping " + ms + " milliseconds. It is a little slow."
        else -> "Ping " + ms + " milliseconds."
    }
}
