package com.cricketsim.logic

/**
 * CAREER MODE: the opposition has a word, and he answers it (patch 511).
 *
 * WHAT HE ASKED FOR. On 17 December he wanted a chat feature, and on the 19th he narrowed it himself: "Dad feature was for career
 * model like we can choose our reply when anyone sledge us or when anyone like any other pair talk with us." So this is career
 * mode, not online: an opponent has a word with his own player, he picks one of three answers, and the answer is said out loud
 * before the next ball. The page is ui/match/SledgeScreen.kt; the match screen decides when to ask, and this file decides
 * whether the ball just bowled is the moment and what the words are.
 *
 * WHAT IT CHANGES IN THE MATCH: NOTHING. Not a run, not a wicket, not a rating, not a confidence figure, not a selection, not
 * the field. A sledge is talk: it is heard, it is answered, the umpire calls play on. That is deliberate. He asked to answer
 * back, not for his words to move the game, and a career whose results turned on a choice of small talk would be a different
 * game from the one he is building.
 *
 * WHEN IT HAPPENS. A career match only, with his own player at the crease and about to face the next over, at the end of an
 * over that falls on a multiple of the gap. The gap follows the length of the innings, so a T20 gets three of them (overs 5, 10
 * and 15), a fifty-over innings three (12, 24, 36) and a Test innings three spread wide. Never before he has faced
 * [MIN_BALLS_FACED] balls, never on the over that ends an innings, never during rain, a drinks break or a Super Over.
 *
 * WHY [due] IS A PURE FUNCTION OF THE TWO STATES. There is no counter anywhere and nothing to save: the answer is computed
 * from the match state on either side of the ball, so a match saved and resumed asks the same question at the same over, cannot
 * ask twice, and cannot lose the chance by being closed at the wrong moment. [MatchState.careerPlayerId] and the over number
 * are already in the save; that is the whole of the memory this needs.
 *
 * THE WORDS. Four sledges, each with three answers in different tones and what comes back to each. They carry no score, no
 * figure and no name of his own, because nothing here knows how the innings is going and a sledge that was wrong about the
 * match would be worse than none at all. The one fact used is the bowler's name - the man who actually bowled the over - and
 * the sledge itself is written so it is true whenever it is said: he is bowling to him, and he is trying to get him out.
 */
object CareerSledge {

    /** How many balls he must have faced in the innings before anybody bothers to talk to him. */
    const val MIN_BALLS_FACED = 6

    /** The most sledges one innings has, whatever its length. */
    const val MAX_PER_INNINGS = 3

    /** The closest two sledges can be, in overs, however short the innings. */
    const val SHORTEST_GAP_OVERS = 4

    /**
     * One answer: what he says, the tone it is said in, and what comes back. [words] is empty for the answer that is no answer
     * at all, which is why silence is one of the three: there is always a way past the page that costs him nothing.
     */
    class Reply(val words: String, val tone: String, val comeback: String) {
        val isSilence: Boolean get() = words.isEmpty()

        /** The answer and the reply to it as one announcement, so the two are never read as two separate things. */
        val spoken: String
            get() = (if (isSilence) "You say nothing." else "You say: $words") + " He says: $comeback"
    }

    /** One sledge: who said it, what he said, and the three answers. */
    class Sledge(val speaker: String, val line: String, val replies: List<Reply>) {
        /** Who it is and what he said, as one announcement. */
        val spoken: String get() = "$speaker says: $line"
    }

    private class Written(val line: String, val replies: List<Reply>)

    private fun said(words: String, tone: String, comeback: String) = Reply(words, tone, comeback)

    /**
     * The four sledges. Playful rather than cruel: this is a game for blind players of every age, the words are spoken into the
     * player's ear, and the point is the contest, not the insult. Each one is about the ball he is about to face, which is what
     * a bowler actually talks about.
     */
    private val SLEDGES: List<Written> = listOf(
        Written(
            "You are not going to last long out here. This pitch is doing plenty for me.",
            listOf(
                said("I have heard that from every bowler this season. I am still here.", "Talk back", "Then I will be the one who was right."),
                said("Good. Bowl it, and we will find out.", "Calm", "Straight bat. I like that."),
                said("", "Say nothing", "Nothing to say? That is what I thought.")
            )
        ),
        Written(
            "Two slips are waiting for you. One edge and you are walking.",
            listOf(
                said("Then bowl something worth edging.", "Talk back", "Careful what you ask for."),
                said("Two slips? You must think I can bat.", "Cheeky", "The worst one I have seen all year."),
                said("", "Say nothing", "That silence will not keep you in.")
            )
        ),
        Written(
            "You have been out here long enough. Time to give someone else a turn.",
            listOf(
                said("I will decide when my innings is over.", "Calm", "Suit yourself."),
                said("After you.", "Cheeky", "Very funny. Let us see how funny it is after this ball."),
                said("", "Say nothing", "Head down. Good.")
            )
        ),
        Written(
            "Every ball from me is going to be at your throat.",
            listOf(
                said("Then I will hit you back over your head.", "Talk back", "Try it."),
                said("I have faced quicker than you in the nets.", "Confident", "The nets are not out here."),
                said("", "Say nothing", "Quiet. That is fine by me.")
            )
        )
    )

    /**
     * The sledge this ball has earned, or null. [before] and [after] are the states either side of the ball just bowled; the
     * over is the only thing read from the pair, because "an over just ended" is the one thing a ball can do to a match that
     * nothing else in this file needs to know about.
     */
    fun due(before: MatchState, after: MatchState): Sledge? {
        val pid = after.careerPlayerId ?: return null
        if (after.matchStatus != MatchStatus.IN_PROGRESS) return null
        // Only while his own side is batting and he is the one about to face: a bowler talks to the man in front of him.
        if (after.battingTeam.id != after.userTeam.id) return null
        if (after.currentBatsmen.first.id != pid) return null
        // Never on top of anything else the match is already waiting to show him.
        if (after.pendingDismissal != null) return null
        if (after.drinksBreak != null) return null
        if (after.activeRainDelay != null) return null
        if (after.superOverNominating || after.superOverRound > 0) return null
        // A Test's own pauses come first: lunch, tea and stumps, and the follow-on question.
        if ((after.test?.breakPhase ?: 0) != 0) return null
        if (after.test?.followOnPending == true) return null
        val over = after.score.overs
        // The ball has to have finished an over, and that over must not be the one that ends the innings.
        if (over <= before.score.overs) return null
        if (over >= after.oversLimit) return null
        val gap = gapOvers(after.oversLimit)
        if (over % gap != 0) return null
        val which = over / gap
        if (which > MAX_PER_INNINGS) return null
        val faced = after.currentInningsData.batsmanStats.firstOrNull { it.playerId == pid }?.ballsFaced ?: 0
        if (faced < MIN_BALLS_FACED) return null
        val speaker = bowlerName(after) ?: return null
        val written = SLEDGES[Math.floorMod(which - 1 + (after.currentInnings - 1), SLEDGES.size)]
        return Sledge(speaker, written.line, written.replies)
    }

    /** Three an innings whatever the length: the gap grows with the innings rather than the number of sledges. */
    private fun gapOvers(limit: Int): Int = maxOf(SHORTEST_GAP_OVERS, limit / (MAX_PER_INNINGS + 1))

    /** The man who bowled the over that just ended: the ball's own record first, the current bowler if the record has none. */
    private fun bowlerName(state: MatchState): String? {
        val id = state.ballByBall.lastOrNull()?.bowlerId
        val fromRecord = if (id == null) null else state.bowlingTeam.players.firstOrNull { it.id == id }
        return fromRecord?.name ?: state.currentBowler.name
    }
}
