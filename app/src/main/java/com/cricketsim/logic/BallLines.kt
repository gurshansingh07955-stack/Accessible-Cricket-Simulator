package com.cricketsim.logic

/**
 * Patch 225: what was said about one ball, in the words the game has always used for it, kept in the engine so that both the phone and the server can say it the same way.
 *
 * It used to live only in ui/match/MatchLines.kt, which the server does not compile, so an online match could show nothing but the raw commentary: no ball quality, no shot,
 * no timing, no early or late note, no length for a six. Moved here word for word, and MatchLines.ballSummary now calls it, so there is still exactly one wording.
 */
object BallLines {

    private fun countOf(n: Int, singular: String, plural: String = singular + "s"): String =
        if (n == 1) "1 $singular" else "$n $plural"

    /**
     * One ball, as it is read out: what it was worth and what happened, then the quality of the delivery, then the shot, the timing and the early or late note, then how
     * far a six went. [swingNote] is the early or late feedback on the player's own swing ("You swung early."); null for the computer's batters and for a perfect swing.
     */
    fun summary(
        outcome: BallOutcome,
        decision: BattingDecision?,
        swingNote: String? = null,
        sixMetres: Int? = null,
        freeHitNext: Boolean = true
    ): String {
        // Patch 598: the number belongs to the ball, not to whoever wrote the words. A dropped catch, a missed
        // stumping, a run saved and a run out in manual running are all worded outside BallCommentary, and they were the
        // entries with no place in the innings. Added here, at the one point every entry passes through, and only when
        // the commentary does not already carry it.
        val number = BallCommentary.numberPrefix(outcome)
        // Patch 625: the number was going on an entry that already carried it, so a ball read "15.3 1 run. 15.3 Jason Behrendorff
        // to ..." (patch 594 puts it in the commentary, patch 598 adds it again for the entries worded outside BallCommentary). The
        // ball's own words give it up here and the entry is numbered once, at the front, which is where Cricbuzz has it.
        val words = if (number.isNotEmpty() && outcome.commentary.startsWith(number)) {
            outcome.commentary.removePrefix(number).trimStart()
        } else {
            outcome.commentary
        }
        val base = when {
            // Patch 632: "WICKET." is gone. The header says OUT a few words later and the number sits in front of it, so
            // the word only made a listener hear the same fact twice before anything had happened.
            outcome.isWicket -> words
            outcome.isWide -> "Wide, 1 run. $words"
            outcome.isNoBall -> {
                // The batter plays a no-ball: what he hit counts, plus the one extra.
                val total = outcome.runs + outcome.extraRuns
                val split = when {
                    outcome.byes > 0 -> " (1 extra, ${countOf(outcome.byes, "bye")})"
                    outcome.legByes > 0 -> " (1 extra, ${countOf(outcome.legByes, "leg bye")})"
                    outcome.runs > 0 -> " (${outcome.runs} off the bat, 1 extra)"
                    else -> ""
                }
                "No ball, ${countOf(total, "run")}$split. $words${if (freeHitNext) " Free hit next ball." else ""}"
            }
            outcome.byes > 0 -> "${countOf(outcome.byes, "bye")}. $words"
            outcome.legByes > 0 -> "${countOf(outcome.legByes, "leg bye")}. $words"
            else -> "${countOf(outcome.runs, "run")}. $words"
        }
        val quality = outcome.bowlingQualityTier?.let { " Ball quality: ${BowlingSystem.qualityTierLabel(it)}." } ?: ""
        val shot = decision?.let {
            " Shot played: ${BattingSystem.shotLabel(it.shot)}." +
                (if (it.shot == NamedShot.LEAVE) "" else " Timing: ${BowlingSystem.qualityTierLabel(it.timingTier)}.") +
                (swingNote?.let { note -> " $note" } ?: "")
        } ?: ""
        // A six says how long it was, after the ball quality and the timing (SixDistance).
        val six = sixMetres?.let { " That six was $it metres long." } ?: ""
        val entry = if (number.isEmpty() || base.startsWith(number)) base else number + base
        return entry + quality + shot + six
    }
}
