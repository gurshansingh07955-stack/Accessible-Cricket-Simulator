package com.cricketsim.audio

import android.os.SystemClock

/**
 * Patch 504: the trigger map for on-field chatter.
 *
 * Eighteen moments in a match can carry a chatter line, and every one of them is a moment the code already knows about: the
 * end of an over, a wicket, a new batter, a boundary, a batter beaten, a tight over, drinks, the innings break, a chase
 * getting away, rain, a change of bowler, an appeal, the run page, the catch page, the toss, a Test session or day, a Super
 * Over and the end of the match. Each of them calls [ChatterDirector.onMoment] from the place that already decides it, and
 * this file decides whether the moment is allowed to speak.
 *
 * THREE RULES, AND THEY ARE THE WHOLE POINT.
 *
 *  1. NOT EVERY MOMENT IS LIVE. [LIVE] names the moments that actually speak. It ships with the end of the over alone,
 *     because the ducking has to be heard on a phone and approved before eighteen behaviours depend on it: if the level is
 *     wrong, one number changes, not eighteen. Adding a moment is adding it to that set.
 *
 *  2. A FLOOR BETWEEN LINES. Two chatter lines inside [FLOOR_MS] of each other is not atmosphere, it is a second commentary
 *     team. The floor is measured from the moment a line was last allowed, not from when it finished, so a long line cannot
 *     pull the next one closer.
 *
 *  3. A CAP PER INNINGS. [MAX_PER_INNINGS] is the wall that stops it becoming wallpaper in a long innings or a five-day
 *     match. It resets with the innings, because a new innings is a new match to the ear.
 *
 * The line itself is not chosen here: the moment only says where it may speak. Which words, in which language and in which
 * voice is the clip layer's job, and until those clips exist every live moment plays the placeholder.
 */
enum class ChatterMoment {
    OVER_END,
    WICKET,
    NEW_BATTER,
    BOUNDARY,
    BEATEN,
    TIGHT_OVER,
    DRINKS,
    INNINGS_BREAK,
    CHASE,
    RAIN,
    BOWLER_CHANGE,
    APPEAL,
    RUN,
    CATCH,
    TOSS,
    TEST_BREAK,
    SUPER_OVER,
    MATCH_END
}

object ChatterDirector {

    /**
     * The moments that actually speak. Patch 504: the end of the over alone, until the ducking has been heard and approved.
     * The other seventeen are wired and inert; adding one here is the whole of switching it on.
     */
    val LIVE: Set<ChatterMoment> = setOf(ChatterMoment.OVER_END)

    /** How close two chatter lines may be. */
    const val FLOOR_MS = 30_000L

    /** How many chatter lines one innings may have, whatever the moments offer. */
    const val MAX_PER_INNINGS = 8

    private var lastAllowedAt = 0L
    private var allowedThisInnings = 0

    /** Patch 511: the next live moment speaks nothing. A career sledge is on its way to the screen and it does the talking. */
    private var holdOne = false

    /**
     * True while an online match is on screen. An online match can never produce a chatter line, whatever else calls in here:
     * this is the one gate, and it is set by the online match screen itself (OnlineMatchAudio.start and stop) rather than by
     * each caller remembering to check.
     *
     * WHY CHATTER IS OFFLINE ONLY, as a deliberate exception to the standing rule that an online match has every offline
     * feature. The server plays an online match, so the phone does not know what is about to happen: it learns the ball
     * after the fact from the view, a second or so late. A chatter line has to be chosen and started BEFORE the moment
     * arrives to be worth hearing, and the one rule this layer cannot break is that it never covers the ball. Offline the
     * phone owns the next ball and can hold the line until the ball's own commentary is done; online it cannot, so a line
     * would land on the ball it was meant to come before. It is a missing feature on purpose, not an oversight, and it
     * should be revisited only if the server ever sends the moment before the ball.
     */
    @Volatile
    private var suppressed = false

    /** Called by the online match screen: no chatter at all while it is up. */
    fun setSuppressed(value: Boolean) {
        suppressed = value
    }

    /**
     * Patch 511: the next live moment is not spoken. A career sledge is about to take the ear for itself, and two voices saying
     * different things about the same ball is worse than one. One-shot, used up by the next moment that would have spoken, and
     * cleared with the match and the innings so a hold can never outlive the moment it was set for.
     */
    fun holdNextLine() { holdOne = true }

    /** A new match: forget the floor, the count and any hold. */
    fun reset() {
        lastAllowedAt = 0L
        allowedThisInnings = 0
        holdOne = false
    }

    /** A new innings: the count starts again, and so does the floor, so the first line of an innings is never blocked by the last. */
    fun newInnings() {
        lastAllowedAt = 0L
        allowedThisInnings = 0
        holdOne = false
    }

    /**
     * The one question every moment asks. True when the moment is live and the floor and the cap allow it. The line itself
     * waits for the ball's own line to finish inside the engine (playChatterWhenClear), so a moment that arrives
     * while the ball is still being described is not lost, it is simply later.
     */
    fun onMoment(moment: ChatterMoment, sound: SoundEngine): Boolean {
        if (suppressed) return false
        if (moment !in LIVE) return false
        if (holdOne) {
            holdOne = false
            return false
        }
        if (allowedThisInnings >= MAX_PER_INNINGS) return false
        val now = SystemClock.elapsedRealtime()
        if (lastAllowedAt != 0L && now - lastAllowedAt < FLOOR_MS) return false
        val role = roleFor(moment)
        val count = LINES[moment]?.get(role) ?: return false
        val n = if (count <= 1) 1 else 1 + kotlin.random.Random.nextInt(count)
        val id = "ch_" + keyOf(moment) + "_" + role + "_" + n + if (sound.isChatterHindi()) "_hi" else ""
        lastAllowedAt = now
        allowedThisInnings++
        sound.playChatterWhenClear(id)
        return true
    }

    /**
     * Patch 505: how many lines exist for each moment and each role. The recordings are named ch_<moment>_<role>_<n>, and
     * every one of them exists in English and in Hindi (the Hindi adds _hi), so the same number is valid in both languages.
     * A moment with no entry speaks nothing, which is why a missing lookup returns false rather than a guess.
     *
     * PATCH 511: THESE ARE THE ENGLISH LINES, NOT THE FILES. Every number here was the count of the recordings, and since
     * every line is recorded twice, once in each language, every one of them was exactly double what the picker above can
     * use: the end of an over asked for ch_over_captain_4, 5 and 6, none of which is in the pack, so half of the lines for
     * every moment were chosen, refused by the clip layer and gone without a sound. Counted from the pack itself, these are
     * the real counts.
     */
    private val LINES: Map<ChatterMoment, Map<String, Int>> = mapOf(
        ChatterMoment.OVER_END to mapOf("captain" to 3, "teammate" to 3, "opponent" to 3),
        ChatterMoment.WICKET to mapOf("captain" to 3, "teammate" to 3, "opponent" to 2),
        ChatterMoment.NEW_BATTER to mapOf("captain" to 3, "teammate" to 3, "opponent" to 3),
        ChatterMoment.BOUNDARY to mapOf("captain" to 3, "teammate" to 3, "opponent" to 3),
        ChatterMoment.BEATEN to mapOf("captain" to 3, "teammate" to 3, "opponent" to 3),
        ChatterMoment.TIGHT_OVER to mapOf("captain" to 3, "teammate" to 3, "opponent" to 2),
        ChatterMoment.DRINKS to mapOf("captain" to 3, "teammate" to 3, "opponent" to 2),
        ChatterMoment.INNINGS_BREAK to mapOf("captain" to 3, "teammate" to 2),
        ChatterMoment.CHASE to mapOf("captain" to 3, "teammate" to 3, "opponent" to 2),
        ChatterMoment.RAIN to mapOf("captain" to 3, "teammate" to 2),
        ChatterMoment.BOWLER_CHANGE to mapOf("captain" to 3, "teammate" to 2, "opponent" to 2),
        ChatterMoment.APPEAL to mapOf("captain" to 3, "teammate" to 3, "opponent" to 3),
        ChatterMoment.RUN to mapOf("captain" to 2, "teammate" to 3, "opponent" to 2),
        ChatterMoment.CATCH to mapOf("captain" to 2, "teammate" to 2, "opponent" to 2),
        ChatterMoment.TOSS to mapOf("captain" to 3, "teammate" to 2),
        ChatterMoment.TEST_BREAK to mapOf("captain" to 3, "teammate" to 2),
        ChatterMoment.SUPER_OVER to mapOf("captain" to 2, "teammate" to 2),
        ChatterMoment.MATCH_END to mapOf("captain" to 2, "teammate" to 2, "opponent" to 2)
    )

    /** The name a moment carries in a clip id: ch_over_captain_1 is the end of an over. */
    private fun keyOf(moment: ChatterMoment): String = when (moment) {
        ChatterMoment.OVER_END -> "over"
        ChatterMoment.WICKET -> "wicket"
        ChatterMoment.NEW_BATTER -> "newbatter"
        ChatterMoment.BOUNDARY -> "boundary"
        ChatterMoment.BEATEN -> "beaten"
        ChatterMoment.TIGHT_OVER -> "tight"
        ChatterMoment.DRINKS -> "drinks"
        ChatterMoment.INNINGS_BREAK -> "innings"
        ChatterMoment.CHASE -> "chase"
        ChatterMoment.RAIN -> "rain"
        ChatterMoment.BOWLER_CHANGE -> "bowler"
        ChatterMoment.APPEAL -> "appeal"
        ChatterMoment.RUN -> "run"
        ChatterMoment.CATCH -> "catch"
        ChatterMoment.TOSS -> "toss"
        ChatterMoment.TEST_BREAK -> "test"
        ChatterMoment.SUPER_OVER -> "superover"
        ChatterMoment.MATCH_END -> "end"
    }

    /**
     * Who speaks at each moment. The captain talks to his bowler at the end of an over and at a change of bowler; a team-mate
     * says the encouraging thing at a boundary, a run or a catch; the opposition is the one talking when a batter is beaten or
     * an appeal goes up, which is the only time the other side has anything to say. Every role named here has lines in [LINES]
     * for that moment, so the lookup cannot come back empty.
     */
    private fun roleFor(moment: ChatterMoment): String = when (moment) {
        ChatterMoment.WICKET -> "opponent"
        ChatterMoment.BEATEN -> "opponent"
        ChatterMoment.APPEAL -> "opponent"
        ChatterMoment.BOUNDARY -> "teammate"
        ChatterMoment.RUN -> "teammate"
        ChatterMoment.CATCH -> "teammate"
        ChatterMoment.RAIN -> "teammate"
        ChatterMoment.INNINGS_BREAK -> "teammate"
        ChatterMoment.CHASE -> "teammate"
        else -> "captain"
    }
}
