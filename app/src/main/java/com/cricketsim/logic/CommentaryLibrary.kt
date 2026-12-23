package com.cricketsim.logic

import kotlin.random.Random

/**
 * Ported from helpers/commentaryLibrary.tsx (the Floot/React web app
 * remains the source of truth for gameplay design). Pure Kotlin, no
 * Android dependencies.
 *
 * Defines the pre-built library of duo commentary banter used by the
 * AI voice commentary system. Each event category has several
 * variants; each variant is a pair of lines — an "excited" lead
 * commentator line and a "calm" co-commentator reply — designed to
 * sound like two people talking to each other during the match. A
 * random variant is chosen each time so common events (dot balls,
 * singles) don't feel repetitive.
 *
 * Categories are split wherever the on-screen/TTS commentary text can
 * describe the ball differently (clean shot vs. edge, bowled vs. lbw
 * vs. caught, edge-caught vs. caught in the outfield) so that
 * categorizeBallOutcome() always picks the AI voice category that
 * matches the same descriptive detail used in the text commentary and
 * the scorecard. See MatchEngine.generateCommentary and
 * BallOutcome.dismissalType / isEdge.
 *
 * Beyond per-ball categories, there are also "special event"
 * categories (milestones, back-to-back boundaries, three boundaries in
 * an over, tight/expensive overs, partnership milestones, bowler
 * wicket hauls, hat-tricks) that aren't derived from a single ball
 * outcome alone — the eventual match-screen equivalent of
 * pages/match.tsx needs to track the running state that detects these
 * (a batsman's running total, the previous ball's type, counts within
 * the current over, a bowler's consecutive-wicket streak) and enqueue
 * them alongside the normal per-ball commentary when they fire. The
 * getMilestoneCrossed / getPartnershipMilestoneCrossed /
 * getBowlerWicketMilestoneCrossed / getHatTrickCategory helpers below
 * are the pure functions that do that detection once the running state
 * is available; nothing here tracks that state itself.
 *
 * Audio is generated via ElevenLabs text-to-speech (Arnold voice for
 * the excited lead commentator, Antoni voice for the calm
 * co-commentator) and uploaded to Floot's static storage — an
 * infrastructure detail specific to the web app's hosting, not
 * reproduced here. All audioUrl values below are carried over verbatim
 * from the web source (`/_cdn/commentary/<line id>.mp3`); they won't
 * resolve from an Android build without the equivalent audio assets
 * being bundled or fetched from an equivalent CDN, which is out of
 * scope for this pure-logic pass (see PORTING_NOTES.md's "Audio"
 * entry). The ids and text are what actually matter for this file.
 *
 * The 30 clips this file's own doc comment used to list as "pending
 * generation" (partnership150/200, bowler 3/5/10-wicket hauls, every
 * hat-trick line) were generated in the DRS audio pass alongside the
 * new REVIEW_* categories below — see tools/fetch_audio.sh and
 * DRS_NOTES.md. All 206 clips this library references now exist.
 *
 * The four REVIEW_* categories (REVIEW_REQUESTED / REVIEW_OVERTURNED /
 * REVIEW_UMPIRES_CALL / REVIEW_STANDS) have NO web-app equivalent — the
 * Decision Review System is Android-only (see DrsSystem.kt). They
 * follow the exact same category/pair/audioUrl shape as every other
 * category here so DrsScreens.kt can drive them through
 * SoundEngine.enqueueCommentary exactly like any ball-outcome category,
 * and were generated the same way (ElevenLabs, uploaded to the same
 * Floot storage the rest of this library already points at) rather
 * than through a genuinely separate pipeline. Between them, this
 * library now references 206 clips in total (190 + these 16).
 *
 * Every category, every line's id/text/audioUrl, and all
 * milestone/hat-trick thresholds are exact matches to the web source,
 * except the four REVIEW_* categories, which are new.
 */

enum class CommentaryCategory {
    DOT, SINGLE, TWO, THREE, FIVE, FOUR_CLEAN, FOUR_EDGE, SIX_CLEAN, SIX_EDGE,
    WICKET_BOWLED, WICKET_LBW, WICKET_CAUGHT_EDGE, WICKET_CAUGHT_OUTFIELD,
    WIDE, NO_BALL, OVER_COMPLETE, INNINGS_BREAK, MATCH_WIN,
    // Patch 597: a wide worth more than one run, and a stumping off a wide. The engine is growing all three; until it
    // does, nothing is routed here and these clips simply wait in the pack.
    WIDE_FIVE, WIDE_RUNS, WICKET_STUMPED_WIDE,
    // Patch 612: two moments the pack had no line for at all. A man who retires hurt is not out, so none of the
    // wicket categories may be used for him; a ball that hits the pad and brings the appeal up is a dot ball by the
    // rules, which is why it used to be described as one. Both are recorded in the same two voices as the rest.
    RETIRED_HURT, PAD_HIT,
    MILESTONE_50, MILESTONE_100, MILESTONE_150, MILESTONE_200, MILESTONE_250,
    BACK_TO_BACK_FOUR, BACK_TO_BACK_SIX, TRIPLE_FOUR_OVER, TRIPLE_SIX_OVER,
    TIGHT_OVER, EXPENSIVE_OVER,
    PARTNERSHIP_50, PARTNERSHIP_100, PARTNERSHIP_150, PARTNERSHIP_200,
    BOWLER_3_WICKETS, BOWLER_5_WICKETS, BOWLER_10_WICKETS,
    HAT_TRICK, ON_HAT_TRICK, DOUBLE_HAT_TRICK,
    TOSS_BAT, TOSS_BOWL, FIELDING_CHANGE, RAIN_START, RAIN_STOP, DLS_REVISED,
    // Decision Review System (Android-only — see this file's doc comment).
    REVIEW_REQUESTED, REVIEW_OVERTURNED, REVIEW_UMPIRES_CALL, REVIEW_STANDS,
    // Run outs, stumpings, caught and bowled, and the drinks break (clips generated with the same voices).
    WICKET_RUN_OUT, WICKET_STUMPED, WICKET_CAUGHT_AND_BOWLED, DRINKS_START, DRINKS_END,
    SUPER_OVER_ANNOUNCE, SUPER_OVER_START,
    ANTHEM_FIRST, ANTHEM_SECOND,
    // Tournaments: the champions are decided, and the Player of the Series is named.
    TOURNAMENT_CHAMPIONS, TOURNAMENT_CROWNED, PLAYER_OF_SERIES,
    // Five-day Test: sessions and days, the new ball, declarations, the end of an innings, the follow-on and a draw.
    TEST_SESSION_END, TEST_DAY_END, TEST_SESSION_START, TEST_DAY_START, TEST_NEW_BALL,
    TEST_DECLARATION, TEST_INNINGS_END, TEST_FOLLOW_ON, TEST_DRAW,
    // Manual fielding: a dropped catch, a missed stumping, a missed run out, a run saved by a good stop.
    DROPPED_CATCH, STUMPING_MISSED, RUN_OUT_MISSED, GOOD_STOP,
    // Byes and leg byes: runs that did not come off the bat (patch 128).
    BYE, LEG_BYE,
    // The pitch report before the toss (patch 134): the commentators on the pitch, the ground, the dew, the weather and what to do at the toss.
    PITCH_INTRO, GREETING_MORNING, GREETING_AFTERNOON, GREETING_EVENING, PITCH_BATTING, PITCH_BOWLING, PITCH_BALANCED,
    PITCH_DUSTY, PITCH_GREEN, BOUNDARY_SMALL, BOUNDARY_MEDIUM,
    BOUNDARY_LARGE, DEW_HEAVY, DEW_LIGHT, WEATHER_CLEAR,
    WEATHER_PARTLY_CLOUDY, WEATHER_OVERCAST, WEATHER_HUMID, WEATHER_LIGHT_RAIN,
    ADVICE_BAT, ADVICE_BOWL, ADVICE_EITHER,
    // Moments that had no line at all (patch 258): a maiden, a new man in, a free hit, the innings
    // changing gear, a chase getting away and a finish coming down to the last few balls.
    MAIDEN_OVER, NEW_BATTER, FREE_HIT, POWERPLAY_END, DEATH_OVERS, CHASE_PRESSURE, CLOSE_FINISH,
    // Patch 460: the moments whose clips shipped with patch 459 and had no line to play them: the match beginning, the reply beginning, the team's
    // fifty and hundred, a wicket maiden, a change of bowler, the batting side's last review, and the Player of the Match. Each is a moment the engine
    // already knows about; none of them is a new event. The clips are already in the pack, so this patch adds no audio and no archive.
    INNINGS_START, CHASE_ON, TEAM_50, TEAM_100, WICKET_MAIDEN, NEW_BOWLER, NO_REVIEWS, PLAYER_OF_MATCH,
    // Patch 512: the commentary box reacting to a career sledge, played by the sledge page after his answer. The clips come through
    // tools/commentary_overrides rather than the shipped archive, so a Fetch audio run is what puts them in the pack.
    SLEDGE_REACTION
}

data class CommentaryLine(val id: String, val text: String, val audioUrl: String? = null)

data class CommentaryPair(val excited: CommentaryLine, val calm: CommentaryLine)

/**
 * What the duo should say about one ball: the headline, and the second thing worth saying when the
 * ball was two things at once.
 *
 * This exists for a no ball the batter hit. [CommentaryLibrary.categorizeBallOutcome] answers "no
 * ball" first, and that is right: the umpire's call is the news, and a no ball that was hit is still
 * a no ball. But the shot is news too, and a real commentator says both ("No ball! And he has put it
 * over mid-wicket for six"). One return value meant one of the two facts was always lost, and the
 * six was the one that went (patch 302).
 *
 * Callers that want the single headline keep using categorizeBallOutcome; this is for the callers
 * that speak.
 */
data class BallCall(val headline: CommentaryCategory, val also: CommentaryCategory? = null)


/**
 * What actually happened on the ball a line is played over, in the terms the lines themselves use.
 *
 * The library only knows a ball's CATEGORY (a dot, a four, an end of over), but most of its lines
 * describe a particular KIND of that category: "left alone", "cut late", "pulled over deep square
 * leg", "they take a drink out there", "gets off the mark first ball". Until now the bag dealt any
 * line in the category, so a line describing a leave could land on a ball the batter drove, and the
 * variety added on 10 Dec multiplied that: the ear hears a specific description of something that
 * did not happen. Every line that asserts a fact now says so in CommentaryLibrary.PAIR_FACTS, and is
 * only dealt over a ball whose facts it does not contradict.
 *
 * [unknown] is the escape hatch for a ball whose facts we do not have (an older save, a server that
 * does not send the shot, a replayed ball): then no line is ruled out, exactly as before.
 */
data class BallFacts(
    /** The shot he actually played; null when the ball was left alone or the facts are unknown. */
    val shot: NamedShot? = null,
    val leftAlone: Boolean = false,
    val edge: Boolean = false,
    val runs: Int = 0,
    /** Runs off this over BEFORE this ball. */
    val overRunsBefore: Int = 0,
    /** What the over finished on; -1 when this ball did not end an over. */
    val overRuns: Int = -1,
    val wicketInOver: Boolean = false,
    /** The bowler of this ball is a spinner. */
    val bowlerSpin: Boolean = false,
    val unknown: Boolean = false
) {
    /** He played a shot (not a leave), and it was one of [shots]. */
    fun played(vararg shots: NamedShot): Boolean {
        val played = shot ?: return false
        return !unknown && !leftAlone && shots.any { it == played }
    }

    fun defended(): Boolean = played(NamedShot.FORWARD_DEFENSE, NamedShot.BACKWARD_DEFENSE)

    fun drove(): Boolean = played(
        NamedShot.STRAIGHT_DRIVE, NamedShot.OFF_DRIVE, NamedShot.COVER_DRIVE,
        NamedShot.ON_DRIVE, NamedShot.SQUARE_DRIVE
    )

    /** A big swing at the ball: the shots that look like one when it beats the bat. */
    fun swung(): Boolean = played(
        NamedShot.PULL_SHOT, NamedShot.HOOK_SHOT, NamedShot.UPPER_CUT, NamedShot.SCOOP_SHOT,
        NamedShot.HELICOPTER_SHOT, NamedShot.SWITCH_HIT, NamedShot.SWEEP_SHOT, NamedShot.REVERSE_SWEEP
    )
}


enum class CommentaryVoice { EXCITED, CALM }

/** One flat entry from CommentaryLibrary.getAllCommentaryLines() — used by a one-time audio generation script on the web side. */
data class CommentaryLineEntry(val id: String, val text: String, val voice: CommentaryVoice)

object CommentaryLibrary {

    val LIBRARY: Map<CommentaryCategory, List<CommentaryPair>> = mapOf(
        CommentaryCategory.DOT to listOf(
            CommentaryPair(
                CommentaryLine("dot_1_excited", "Beaten! That was a fantastic ball, right on the money!", "/_cdn/commentary/dot_1_excited.mp3"),
                CommentaryLine("dot_1_calm", "Yes, good discipline there, nothing to score off.", "/_cdn/commentary/dot_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_2_excited", "No run there, but what a battle between bat and ball!", "/_cdn/commentary/dot_2_excited.mp3"),
                CommentaryLine("dot_2_calm", "Exactly, patience is key at this stage of the innings.", "/_cdn/commentary/dot_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_3_excited", "Dot ball! Superb line and length there, nothing given away!", "/_cdn/commentary/dot_3_excited.mp3"),
                CommentaryLine("dot_3_calm", "Yes, really tight bowling, building the pressure nicely.", "/_cdn/commentary/dot_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_4_excited", "Left alone, smart leave there, reading the length well!", "/_cdn/commentary/dot_4_excited.mp3"),
                CommentaryLine("dot_4_calm", "Good judgment outside off, no room for anything loose.", "/_cdn/commentary/dot_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_5_excited", "Dot ball, and the pressure is starting to tell!", "/_cdn/commentary/dot_5_excited.mp3"),
                CommentaryLine("dot_5_calm", "It is building nicely, he has not scored for a while now.", "/_cdn/commentary/dot_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_6_excited", "Defended, straight back to the bowler, no run.", "/_cdn/commentary/dot_6_excited.mp3"),
                CommentaryLine("dot_6_calm", "Textbook, playing with soft hands and a straight bat.", "/_cdn/commentary/dot_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_7_excited", "Swing and a miss, the ball just shaped away late!", "/_cdn/commentary/dot_7_excited.mp3"),
                CommentaryLine("dot_7_calm", "That one moved, he was through the shot too early.", "/_cdn/commentary/dot_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dot_8_excited", "No run, driven hard but straight at the fielder.", "/_cdn/commentary/dot_8_excited.mp3"),
                CommentaryLine("dot_8_calm", "Good fielding that, he picked it up and cut off the single.", "/_cdn/commentary/dot_8_calm.mp3")
            )
        ),
        CommentaryCategory.SINGLE to listOf(
            CommentaryPair(
                CommentaryLine("runs_1_excited", "They're off and running, quick single taken there!", "/_cdn/commentary/runs_1_excited.mp3"),
                CommentaryLine("runs_1_calm", "Smart cricket, it's always good to rotate the strike.", "/_cdn/commentary/runs_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("runs_2_excited", "Good running between the wickets, they've stolen a run!", "/_cdn/commentary/runs_2_excited.mp3"),
                CommentaryLine("runs_2_calm", "Yes, that's how you build pressure, one run at a time.", "/_cdn/commentary/runs_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_3_excited", "Quick single, well judged there by the batters!", "/_cdn/commentary/single_3_excited.mp3"),
                CommentaryLine("single_3_calm", "Good communication in the middle, that's how singles are found.", "/_cdn/commentary/single_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_4_excited", "Nicely worked away for one, keeping the scoreboard moving!", "/_cdn/commentary/single_4_excited.mp3"),
                CommentaryLine("single_4_calm", "Sensible cricket, ticking the total along steadily.", "/_cdn/commentary/single_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_5_excited", "Tucked off the hip, they take a comfortable single!", "/_cdn/commentary/single_5_excited.mp3"),
                CommentaryLine("single_5_calm", "Good placement into the gap, easy run.", "/_cdn/commentary/single_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_6_excited", "Pushed into the covers and they are off for one!", "/_cdn/commentary/single_6_excited.mp3"),
                CommentaryLine("single_6_calm", "Nice bit of placement, keeping the scoreboard ticking.", "/_cdn/commentary/single_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_7_excited", "Dropped into the off side, quick single, good running!", "/_cdn/commentary/single_7_excited.mp3"),
                CommentaryLine("single_7_calm", "They are alive between the wickets, that was well called.", "/_cdn/commentary/single_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("single_8_excited", "Nudged behind square, one run, strike rotated!", "/_cdn/commentary/single_8_excited.mp3"),
                CommentaryLine("single_8_calm", "Exactly what is needed, keep the good bowler off strike.", "/_cdn/commentary/single_8_calm.mp3")
            )
        ),
        CommentaryCategory.TWO to listOf(
            CommentaryPair(
                CommentaryLine("two_1_excited", "They've come back for two! Good hustle between the wickets!", "/_cdn/commentary/two_1_excited.mp3"),
                CommentaryLine("two_1_calm", "Excellent running there, that's worth its weight in gold.", "/_cdn/commentary/two_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_2_excited", "Two runs added, quick thinking to turn back for the second!", "/_cdn/commentary/two_2_excited.mp3"),
                CommentaryLine("two_2_calm", "Smart cricket, always looking for that extra run.", "/_cdn/commentary/two_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_3_excited", "Well spotted, straight into the gap and they've nicked two!", "/_cdn/commentary/two_3_excited.mp3"),
                CommentaryLine("two_3_calm", "Good placement, finding the space between the fielders.", "/_cdn/commentary/two_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_4_excited", "Driven into the gap, they come back for two!", "/_cdn/commentary/two_4_excited.mp3"),
                CommentaryLine("two_4_calm", "Well run, he picked the gap and ran hard.", "/_cdn/commentary/two_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_5_excited", "Clipped wide of the fielder, two more, superb running!", "/_cdn/commentary/two_5_excited.mp3"),
                CommentaryLine("two_5_calm", "That is relentless running, turning ones into twos.", "/_cdn/commentary/two_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_6_excited", "Two runs, well judged, the throw was not good enough!", "/_cdn/commentary/two_6_excited.mp3"),
                CommentaryLine("two_6_calm", "Sloppy fielding, and they punished it.", "/_cdn/commentary/two_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_7_excited", "Worked into the deep, they push for the second and get it!", "/_cdn/commentary/two_7_excited.mp3"),
                CommentaryLine("two_7_calm", "Good awareness, he knew the fielder was slow.", "/_cdn/commentary/two_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("two_8_excited", "Two! Cut square and they scamper back for the second!", "/_cdn/commentary/two_8_excited.mp3"),
                CommentaryLine("two_8_calm", "Sharp running, the fielder had to go a long way.", "/_cdn/commentary/two_8_calm.mp3")
            )
        ),
        CommentaryCategory.THREE to listOf(
            CommentaryPair(
                CommentaryLine("three_1_excited", "Three runs! Brilliant running, they've really pushed hard there!", "/_cdn/commentary/three_1_excited.mp3"),
                CommentaryLine("three_1_calm", "Tremendous effort, that's not easy to find in this format.", "/_cdn/commentary/three_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("three_2_excited", "They've turned a two into a three, superb hustle!", "/_cdn/commentary/three_2_excited.mp3"),
                CommentaryLine("three_2_calm", "Fantastic fitness on display, that third run is priceless.", "/_cdn/commentary/three_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("three_3_excited", "Three more! They are running everything!", "/_cdn/commentary/three_3_excited.mp3"),
                CommentaryLine("three_3_calm", "Superb fitness, and the fielder had to go a long way.", "/_cdn/commentary/three_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("three_4_excited", "Three runs, and the throw comes in too late!", "/_cdn/commentary/three_4_excited.mp3"),
                CommentaryLine("three_4_calm", "Good running, and a sloppy bit of fielding to go with it.", "/_cdn/commentary/three_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("three_5_excited", "They push for the third and get it!", "/_cdn/commentary/three_5_excited.mp3"),
                CommentaryLine("three_5_calm", "That is the sort of running that wins the tight ones.", "/_cdn/commentary/three_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("three_6_excited", "Three! Cut off in the deep, but they have taken all three!", "/_cdn/commentary/three_6_excited.mp3"),
                CommentaryLine("three_6_calm", "Clever cricket, they knew exactly what was on offer there.", "/_cdn/commentary/three_6_calm.mp3")
            )
        ),
        CommentaryCategory.FIVE to listOf(
            CommentaryPair(
                CommentaryLine("five_1_excited", "Five runs! That is a rare sight, what a mix-up out there!", "/_cdn/commentary/five_1_excited.mp3"),
                CommentaryLine("five_1_calm", "Doesn't happen often, overthrows will have contributed to that total.", "/_cdn/commentary/five_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("five_2_excited", "Five on the board! A real bonus for the batting side there!", "/_cdn/commentary/five_2_excited.mp3"),
                CommentaryLine("five_2_calm", "You don't see that every day, credit to some alert running.", "/_cdn/commentary/five_2_calm.mp3")
            )
        ),
        CommentaryCategory.FOUR_CLEAN to listOf(
            CommentaryPair(
                CommentaryLine("four_1_excited", "Four! What a magnificent shot, that raced away to the boundary!", "/_cdn/commentary/four_1_excited.mp3"),
                CommentaryLine("four_1_calm", "Beautifully timed, the fielder had no chance there.", "/_cdn/commentary/four_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_2_excited", "Cracking shot! That's four more runs on the board!", "/_cdn/commentary/four_2_excited.mp3"),
                CommentaryLine("four_2_calm", "Textbook technique, you could not have placed that any better.", "/_cdn/commentary/four_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_5_excited", "Four! Timed to perfection, straight past the bowler!", "/_cdn/commentary/four_5_excited.mp3"),
                CommentaryLine("four_5_calm", "Beautifully played, that was all timing.", "/_cdn/commentary/four_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_6_excited", "Cracked through the covers, that is four all day!", "/_cdn/commentary/four_6_excited.mp3"),
                CommentaryLine("four_6_calm", "Superb placement, he found the gap and kept it down.", "/_cdn/commentary/four_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_7_excited", "Four runs! Driven hard and low past mid off!", "/_cdn/commentary/four_7_excited.mp3"),
                CommentaryLine("four_7_calm", "Great shot, he kept it along the ground the whole way.", "/_cdn/commentary/four_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_8_excited", "That is four! Picked up off the pads and whipped away!", "/_cdn/commentary/four_8_excited.mp3"),
                CommentaryLine("four_8_calm", "Beautifully balanced, he just used the pace of the ball.", "/_cdn/commentary/four_8_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_9_excited", "Four! Cut late and it flies through the gap!", "/_cdn/commentary/four_9_excited.mp3"),
                CommentaryLine("four_9_calm", "Clever batting, waiting for the ball and using the width.", "/_cdn/commentary/four_9_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_10_excited", "Four! Swept fine and it beats the man at the rope!", "/_cdn/commentary/four_10_excited.mp3"),
                CommentaryLine("four_10_calm", "Wonderful touch, he placed that into the gap perfectly.", "/_cdn/commentary/four_10_calm.mp3")
            )
        ),
        CommentaryCategory.FOUR_EDGE to listOf(
            CommentaryPair(
                CommentaryLine("four_3_excited", "Edged and away for four! Lives to fight another ball!", "/_cdn/commentary/four_3_excited.mp3"),
                CommentaryLine("four_3_calm", "A thick outside edge, but full value for the runs all the same.", "/_cdn/commentary/four_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_4_excited", "Chance there! It flies through the gap and races for four!", "/_cdn/commentary/four_4_excited.mp3"),
                CommentaryLine("four_4_calm", "Not the cleanest connection, but it will only count as four.", "/_cdn/commentary/four_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_11_excited", "Off the edge and away! Four more, and he did not mean that one bit!", "/_cdn/commentary/four_11_excited.mp3"),
                CommentaryLine("four_11_calm", "Nothing wrong with the result, even if the shot was not the one he planned.", "/_cdn/commentary/four_11_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_12_excited", "Thick edge, and it flies past the keeper for four!", "/_cdn/commentary/four_12_excited.mp3"),
                CommentaryLine("four_12_calm", "The slip cordon watched that one go, it was always travelling.", "/_cdn/commentary/four_12_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_13_excited", "Outside edge, and it beats the diving fielder to the rope!", "/_cdn/commentary/four_13_excited.mp3"),
                CommentaryLine("four_13_calm", "A foot either way and that is a catch instead of four.", "/_cdn/commentary/four_13_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("four_14_excited", "Squirted away off the edge, and it runs away for four!", "/_cdn/commentary/four_14_excited.mp3"),
                CommentaryLine("four_14_calm", "Luck with the placement, but the scoreboard does not care.", "/_cdn/commentary/four_14_calm.mp3")
            )
        ),
        CommentaryCategory.SIX_CLEAN to listOf(
            CommentaryPair(
                CommentaryLine("six_1_excited", "Six! That is absolutely massive, into the stands it goes!", "/_cdn/commentary/six_1_excited.mp3"),
                CommentaryLine("six_1_calm", "Incredible power, that ball has landed a long way back.", "/_cdn/commentary/six_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_2_excited", "Huge hit! The crowd is on its feet for that one!", "/_cdn/commentary/six_2_excited.mp3"),
                CommentaryLine("six_2_calm", "Remarkable clean striking, that's as good as it gets.", "/_cdn/commentary/six_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_5_excited", "Six! Straight down the ground and over the sightscreen!", "/_cdn/commentary/six_5_excited.mp3"),
                CommentaryLine("six_5_calm", "Enormous hit, that came right out of the middle.", "/_cdn/commentary/six_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_6_excited", "Six more! Pulled over deep square leg, that is huge!", "/_cdn/commentary/six_6_excited.mp3"),
                CommentaryLine("six_6_calm", "He picked the length early and gave it everything.", "/_cdn/commentary/six_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_7_excited", "Six! Lofted over long on and it keeps going!", "/_cdn/commentary/six_7_excited.mp3"),
                CommentaryLine("six_7_calm", "Beautifully struck, high and handsome.", "/_cdn/commentary/six_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_8_excited", "That is six! Slog swept over midwicket and into the crowd!", "/_cdn/commentary/six_8_excited.mp3"),
                CommentaryLine("six_8_calm", "Bold shot, and he got the connection perfectly.", "/_cdn/commentary/six_8_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_9_excited", "Six! No respect for the spinner, straight back over his head!", "/_cdn/commentary/six_9_excited.mp3"),
                CommentaryLine("six_9_calm", "That is confident batting, he took the attack to him.", "/_cdn/commentary/six_9_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_10_excited", "Six! Hooked off the front, it clears the boundary easily!", "/_cdn/commentary/six_10_excited.mp3"),
                CommentaryLine("six_10_calm", "Superb bat speed, he got under it and it flew.", "/_cdn/commentary/six_10_calm.mp3")
            )
        ),
        CommentaryCategory.SIX_EDGE to listOf(
            CommentaryPair(
                CommentaryLine("six_3_excited", "Top edge! But it's carried all the way for six, what fortune!", "/_cdn/commentary/six_3_excited.mp3"),
                CommentaryLine("six_3_calm", "Not the intended shot, but the batting side won't mind at all.", "/_cdn/commentary/six_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("six_4_excited", "Miscued it, but it's gone the distance regardless, six runs!", "/_cdn/commentary/six_4_excited.mp3"),
                CommentaryLine("six_4_calm", "Pure luck there, but six is six on the scoreboard.", "/_cdn/commentary/six_4_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_BOWLED to listOf(
            CommentaryPair(
                CommentaryLine("wicket_1_excited", "Out! What a moment, the crowd erupts as the wicket falls!", "/_cdn/commentary/wicket_1_excited.mp3"),
                CommentaryLine("wicket_1_calm", "A big breakthrough there, that changes the complexion of the innings.", "/_cdn/commentary/wicket_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_bowled_2_excited", "Bowled him! All timber, that's absolutely castled!", "/_cdn/commentary/wicket_bowled_2_excited.mp3"),
                CommentaryLine("wicket_bowled_2_calm", "Peach of a delivery, nothing the batter could do about that.", "/_cdn/commentary/wicket_bowled_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_LBW to listOf(
            CommentaryPair(
                CommentaryLine("wicket_2_excited", "Got him! That is a huge wicket at this stage!", "/_cdn/commentary/wicket_2_excited.mp3"),
                CommentaryLine("wicket_2_calm", "Composed bowling, patience finally rewarded with a wicket.", "/_cdn/commentary/wicket_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_lbw_2_excited", "LBW! Given out plumb in front, the umpire had no hesitation!", "/_cdn/commentary/wicket_lbw_2_excited.mp3"),
                CommentaryLine("wicket_lbw_2_calm", "That looked out from the moment it struck the pad.", "/_cdn/commentary/wicket_lbw_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_CAUGHT_EDGE to listOf(
            CommentaryPair(
                CommentaryLine("wicket_3_excited", "Edged and taken! A sharp catch to remove the danger man!", "/_cdn/commentary/wicket_3_excited.mp3"),
                CommentaryLine("wicket_3_calm", "Fine take behind the stumps, the faintest of edges there.", "/_cdn/commentary/wicket_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_4_excited", "There's the edge, and safely pouched! Another wicket falls!", "/_cdn/commentary/wicket_4_excited.mp3"),
                CommentaryLine("wicket_4_calm", "Good carry to the keeper, a well deserved reward for that probing line.", "/_cdn/commentary/wicket_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_5_excited", "Feathered behind, and the keeper makes no mistake!", "/_cdn/commentary/wicket_5_excited.mp3"),
                CommentaryLine("wicket_5_calm", "Barely a sound off the bat, and the umpire had no doubt.", "/_cdn/commentary/wicket_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_6_excited", "Edge, and it carries comfortably to the slips!", "/_cdn/commentary/wicket_6_excited.mp3"),
                CommentaryLine("wicket_6_calm", "The line did the work there, he had to play at it.", "/_cdn/commentary/wicket_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_7_excited", "Taken behind! A thin edge and a simple catch!", "/_cdn/commentary/wicket_7_excited.mp3"),
                CommentaryLine("wicket_7_calm", "You could see it coming, that ball was always going to find the edge.", "/_cdn/commentary/wicket_7_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_8_excited", "Off the outside edge, and up goes the finger!", "/_cdn/commentary/wicket_8_excited.mp3"),
                CommentaryLine("wicket_8_calm", "Good ball, good catch.", "/_cdn/commentary/wicket_8_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_CAUGHT_OUTFIELD to listOf(
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_1_excited", "Skied it! And it's safely taken in the deep, what a catch!", "/_cdn/commentary/wicket_caught_outfield_1_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_1_calm", "Completely mistimed that shot, straight into the fielder's hands.", "/_cdn/commentary/wicket_caught_outfield_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_2_excited", "Caught! Well judged in the outfield, that's a well earned wicket!", "/_cdn/commentary/wicket_caught_outfield_2_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_2_calm", "Good take under pressure, the batter will be disappointed with that shot selection.", "/_cdn/commentary/wicket_caught_outfield_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_3_excited", "Up in the air, and taken in the deep!", "/_cdn/commentary/wicket_caught_outfield_3_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_3_calm", "He went for the big one and picked out the man on the rope.", "/_cdn/commentary/wicket_caught_outfield_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_4_excited", "Caught! A safe pair of hands out there, and the batter has to go!", "/_cdn/commentary/wicket_caught_outfield_4_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_4_calm", "Never quite got under it, and the fielder did the rest.", "/_cdn/commentary/wicket_caught_outfield_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_5_excited", "Skied, and the fielder settles under it!", "/_cdn/commentary/wicket_caught_outfield_5_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_5_calm", "The field was set for exactly that shot.", "/_cdn/commentary/wicket_caught_outfield_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicket_caught_outfield_6_excited", "Straight down the throat of the fielder, and he is gone!", "/_cdn/commentary/wicket_caught_outfield_6_excited.mp3"),
                CommentaryLine("wicket_caught_outfield_6_calm", "A poor choice of shot at a poor time.", "/_cdn/commentary/wicket_caught_outfield_6_calm.mp3")
            )
        ),
        CommentaryCategory.WIDE to listOf(
            CommentaryPair(
                CommentaryLine("wide_1_excited", "Wide ball there, the umpire's arm goes out!", "/_cdn/commentary/wide_1_excited.mp3"),
                CommentaryLine("wide_1_calm", "A little bit of pressure creeping in for the bowler.", "/_cdn/commentary/wide_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide_2_excited", "Strays down the leg side, that's called wide!", "/_cdn/commentary/wide_2_excited.mp3"),
                CommentaryLine("wide_2_calm", "Small lapse in discipline, an extra run added to the total.", "/_cdn/commentary/wide_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide_3_excited", "That one is away down the leg side, wide called!", "/_cdn/commentary/wide_3_excited.mp3"),
                CommentaryLine("wide_3_calm", "He is losing his line under pressure.", "/_cdn/commentary/wide_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide_4_excited", "Too wide to be playing at, and the umpire agrees!", "/_cdn/commentary/wide_4_excited.mp3"),
                CommentaryLine("wide_4_calm", "An easy call for the umpire, and a free run for the batting side.", "/_cdn/commentary/wide_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide_5_excited", "That is a wide, and the bowler knows it!", "/_cdn/commentary/wide_5_excited.mp3"),
                CommentaryLine("wide_5_calm", "The frustration is starting to show out there.", "/_cdn/commentary/wide_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide_6_excited", "Drifting down the leg side, and that is another extra!", "/_cdn/commentary/wide_6_excited.mp3"),
                CommentaryLine("wide_6_calm", "Extras are creeping in at the wrong time.", "/_cdn/commentary/wide_6_calm.mp3")
            )
        ),
        // Patch 597: the wide that cost five, the wide the keeper could not reach, and the stumping off a wide. Each is
        // its own moment and none of them is the one-run wide the WIDE block above already covers.
        CommentaryCategory.WIDE_FIVE to listOf(
            CommentaryPair(
                CommentaryLine("wide5_1_excited", "That has gone all the way! Five wides, and the keeper never moved!", "/_cdn/commentary/wide5_1_excited.mp3"),
                CommentaryLine("wide5_1_calm", "Five to the total, and not a bat involved.", "/_cdn/commentary/wide5_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide5_2_excited", "Past everybody and into the rope! Five wides!", "/_cdn/commentary/wide5_2_excited.mp3"),
                CommentaryLine("wide5_2_calm", "That is a long walk back for the bowler.", "/_cdn/commentary/wide5_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wide5_3_excited", "Wide called, and it rolls on! Four more before the rope!", "/_cdn/commentary/wide5_3_excited.mp3"),
                CommentaryLine("wide5_3_calm", "Five in one go, the scoreboard moving without a shot.", "/_cdn/commentary/wide5_3_calm.mp3")
            )
        ),
        CommentaryCategory.WIDE_RUNS to listOf(
            CommentaryPair(
                CommentaryLine("wideruns_1_excited", "Wide, and they are running! The keeper cannot get across!", "/_cdn/commentary/wideruns_1_excited.mp3"),
                CommentaryLine("wideruns_1_calm", "Two more with the extra, and the total climbs.", "/_cdn/commentary/wideruns_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wideruns_2_excited", "The keeper is beaten, and there is another run!", "/_cdn/commentary/wideruns_2_excited.mp3"),
                CommentaryLine("wideruns_2_calm", "Every one of those counts against the bowler.", "/_cdn/commentary/wideruns_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_STUMPED_WIDE to listOf(
            CommentaryPair(
                CommentaryLine("widestump_1_excited", "Stumped! And it came off a wide on the leg side!", "/_cdn/commentary/widestump_1_excited.mp3"),
                CommentaryLine("widestump_1_calm", "Quick hands from the keeper, and the batter is well short.", "/_cdn/commentary/widestump_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("widestump_2_excited", "Wide called, but look at the keeper! He has him stumped!", "/_cdn/commentary/widestump_2_excited.mp3"),
                CommentaryLine("widestump_2_calm", "Beaten outside the crease, and there is no way back.", "/_cdn/commentary/widestump_2_calm.mp3")
            )
        ),
        // Patch 612: the two new moments, in the same two voices as everything else around them.
        CommentaryCategory.RETIRED_HURT to listOf(
            CommentaryPair(
                CommentaryLine("retired_1_excited", "He is off, and that is retired hurt. The wickets do not move.", "/_cdn/commentary/retired_1_excited.mp3"),
                CommentaryLine("retired_1_calm", "He can bat again later, but his side is a man short for now.", "/_cdn/commentary/retired_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("retired_2_excited", "Retired hurt, and he walks off with the physio.", "/_cdn/commentary/retired_2_excited.mp3"),
                CommentaryLine("retired_2_calm", "No wicket on the card, and the innings carries on without him.", "/_cdn/commentary/retired_2_calm.mp3")
            )
        ),
        CommentaryCategory.PAD_HIT to listOf(
            CommentaryPair(
                CommentaryLine("padhit_1_excited", "Thud into the pad, and up they all go!", "/_cdn/commentary/padhit_1_excited.mp3"),
                CommentaryLine("padhit_1_calm", "No bat involved. The umpire has a decision to make.", "/_cdn/commentary/padhit_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("padhit_2_excited", "That has hit him in line, and the appeal is loud!", "/_cdn/commentary/padhit_2_excited.mp3"),
                CommentaryLine("padhit_2_calm", "The umpire will take his time over that one.", "/_cdn/commentary/padhit_2_calm.mp3")
            )
        ),
        CommentaryCategory.NO_BALL to listOf(
            CommentaryPair(
                CommentaryLine("noball_1_excited", "No ball! And that means a free hit is coming up!", "/_cdn/commentary/noball_1_excited.mp3"),
                CommentaryLine("noball_1_calm", "Costly overstep there, the batting side will be pleased.", "/_cdn/commentary/noball_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noball_2_excited", "Front foot error, no ball called by the umpire!", "/_cdn/commentary/noball_2_excited.mp3"),
                CommentaryLine("noball_2_calm", "That will sting the bowler, handing away a free run.", "/_cdn/commentary/noball_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noball_3_excited", "Over the line, and the umpire has called it!", "/_cdn/commentary/noball_3_excited.mp3"),
                CommentaryLine("noball_3_calm", "A free run, and a free swing to come.", "/_cdn/commentary/noball_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noball_4_excited", "No ball! The front foot is well over!", "/_cdn/commentary/noball_4_excited.mp3"),
                CommentaryLine("noball_4_calm", "That is careless, and it costs his side.", "/_cdn/commentary/noball_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noball_5_excited", "That is a no ball, and the free hit is on!", "/_cdn/commentary/noball_5_excited.mp3"),
                CommentaryLine("noball_5_calm", "The batter will be licking his lips at that.", "/_cdn/commentary/noball_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noball_6_excited", "Called for overstepping, and it is an expensive mistake!", "/_cdn/commentary/noball_6_excited.mp3"),
                CommentaryLine("noball_6_calm", "A run given away, and a ball he has to bowl again.", "/_cdn/commentary/noball_6_calm.mp3")
            )
        ),
        CommentaryCategory.OVER_COMPLETE to listOf(
            CommentaryPair(
                CommentaryLine("over_1_excited", "That's the end of the over, what a passage of play that was!", "/_cdn/commentary/over_1_excited.mp3"),
                CommentaryLine("over_1_calm", "A solid over overall, let's see who comes on to bowl next.", "/_cdn/commentary/over_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_2_excited", "Over complete! The energy out there is fantastic right now!", "/_cdn/commentary/over_2_excited.mp3"),
                CommentaryLine("over_2_calm", "Good tidy work there, keeping things in check.", "/_cdn/commentary/over_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_3_excited", "End of the over, and that one belonged to the bowler!", "/_cdn/commentary/over_3_excited.mp3"),
                CommentaryLine("over_3_calm", "Yes, he has settled into a good rhythm here.", "/_cdn/commentary/over_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_4_excited", "That is the over, just a few runs off it.", "/_cdn/commentary/over_4_excited.mp3"),
                CommentaryLine("over_4_calm", "Tidy work, he is keeping the lid on this innings.", "/_cdn/commentary/over_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_5_excited", "Over done, and the run rate is climbing!", "/_cdn/commentary/over_5_excited.mp3"),
                CommentaryLine("over_5_calm", "It is, they will be looking for a big finish now.", "/_cdn/commentary/over_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_6_excited", "End of the over, and a change of bowling is coming.", "/_cdn/commentary/over_6_excited.mp3"),
                CommentaryLine("over_6_calm", "Good move, this partnership needs breaking.", "/_cdn/commentary/over_6_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("over_7_excited", "That is the over, six balls that changed the momentum.", "/_cdn/commentary/over_7_excited.mp3"),
                CommentaryLine("over_7_calm", "Absolutely, the crowd has come alive after that.", "/_cdn/commentary/over_7_calm.mp3")
            )
        ),
        CommentaryCategory.INNINGS_BREAK to listOf(
            CommentaryPair(
                CommentaryLine("innings_1_excited", "And that's the innings wrapped up, what a total to chase!", "/_cdn/commentary/innings_1_excited.mp3"),
                CommentaryLine("innings_1_calm", "A competitive total on the board, the second innings should be fascinating.", "/_cdn/commentary/innings_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("innings_2_excited", "Innings over! Now it's time for the chase to begin!", "/_cdn/commentary/innings_2_excited.mp3"),
                CommentaryLine("innings_2_calm", "Both teams will fancy their chances from here.", "/_cdn/commentary/innings_2_calm.mp3")
            )
        ),
        CommentaryCategory.MATCH_WIN to listOf(
            CommentaryPair(
                CommentaryLine("win_1_excited", "That's the winning moment! What an incredible finish to this match!", "/_cdn/commentary/win_1_excited.mp3"),
                CommentaryLine("win_1_calm", "A thoroughly deserved victory, both sides gave it everything today.", "/_cdn/commentary/win_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("win_2_excited", "Game over! What a thrilling contest that turned out to be!", "/_cdn/commentary/win_2_excited.mp3"),
                CommentaryLine("win_2_calm", "A fitting finish, we've witnessed a wonderful contest of cricket.", "/_cdn/commentary/win_2_calm.mp3")
            )
        ),
        CommentaryCategory.MILESTONE_50 to listOf(
            CommentaryPair(
                CommentaryLine("milestone50_1_excited", "Fifty! A superb knock, raising the bat to the crowd!", "/_cdn/commentary/milestone50_1_excited.mp3"),
                CommentaryLine("milestone50_1_calm", "Well constructed innings, a real platform being built there.", "/_cdn/commentary/milestone50_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("milestone50_2_excited", "Half-century! What a milestone to reach at this stage!", "/_cdn/commentary/milestone50_2_excited.mp3"),
                CommentaryLine("milestone50_2_calm", "Composed and classy, exactly the innings the team needed.", "/_cdn/commentary/milestone50_2_calm.mp3")
            )
        ),
        CommentaryCategory.MILESTONE_100 to listOf(
            CommentaryPair(
                CommentaryLine("milestone100_1_excited", "A century! What a magnificent achievement, take a bow!", "/_cdn/commentary/milestone100_1_excited.mp3"),
                CommentaryLine("milestone100_1_calm", "Superbly crafted hundred, that is a special innings.", "/_cdn/commentary/milestone100_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("milestone100_2_excited", "Three figures! The crowd rises for a wonderful century!", "/_cdn/commentary/milestone100_2_excited.mp3"),
                CommentaryLine("milestone100_2_calm", "A captain's innings if ever there was one, brilliantly played.", "/_cdn/commentary/milestone100_2_calm.mp3")
            )
        ),
        CommentaryCategory.MILESTONE_150 to listOf(
            CommentaryPair(
                CommentaryLine("milestone150_1_excited", "One hundred and fifty! An extraordinary display of batting!", "/_cdn/commentary/milestone150_1_excited.mp3"),
                CommentaryLine("milestone150_1_calm", "Remarkable consistency, this innings just keeps growing.", "/_cdn/commentary/milestone150_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("milestone150_2_excited", "A magnificent one-fifty, this is a career-defining innings!", "/_cdn/commentary/milestone150_2_excited.mp3"),
                CommentaryLine("milestone150_2_calm", "Outstanding concentration to still be building at this total.", "/_cdn/commentary/milestone150_2_calm.mp3")
            )
        ),
        CommentaryCategory.MILESTONE_200 to listOf(
            CommentaryPair(
                CommentaryLine("milestone200_1_excited", "A double century! This is an innings for the history books!", "/_cdn/commentary/milestone200_1_excited.mp3"),
                CommentaryLine("milestone200_1_calm", "Extraordinary hunger for runs, a truly monumental effort.", "/_cdn/commentary/milestone200_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("milestone200_2_excited", "Two hundred! What an incredible achievement out in the middle!", "/_cdn/commentary/milestone200_2_excited.mp3"),
                CommentaryLine("milestone200_2_calm", "Sheer class from start to finish, a genuinely special innings.", "/_cdn/commentary/milestone200_2_calm.mp3")
            )
        ),
        CommentaryCategory.MILESTONE_250 to listOf(
            CommentaryPair(
                CommentaryLine("milestone250_1_excited", "Two hundred and fifty! This innings is simply breathtaking!", "/_cdn/commentary/milestone250_1_excited.mp3"),
                CommentaryLine("milestone250_1_calm", "Words don't do justice to an innings of this magnitude.", "/_cdn/commentary/milestone250_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("milestone250_2_excited", "An astonishing two-fifty, one of the great innings you will see!", "/_cdn/commentary/milestone250_2_excited.mp3"),
                CommentaryLine("milestone250_2_calm", "Remarkable endurance and skill on show for the entire day.", "/_cdn/commentary/milestone250_2_calm.mp3")
            )
        ),
        CommentaryCategory.BACK_TO_BACK_FOUR to listOf(
            CommentaryPair(
                CommentaryLine("b2bfour_1_excited", "Another four! Back to back boundaries, this batter is flowing!", "/_cdn/commentary/b2bfour_1_excited.mp3"),
                CommentaryLine("b2bfour_1_calm", "Two in a row now, real fluency starting to show.", "/_cdn/commentary/b2bfour_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("b2bfour_2_excited", "Back to back fours! The bowler will want this over to end!", "/_cdn/commentary/b2bfour_2_excited.mp3"),
                CommentaryLine("b2bfour_2_calm", "Consecutive boundaries, the pressure has shifted completely.", "/_cdn/commentary/b2bfour_2_calm.mp3")
            )
        ),
        CommentaryCategory.BACK_TO_BACK_SIX to listOf(
            CommentaryPair(
                CommentaryLine("b2bsix_1_excited", "Another six! Back to back maximums, this is astonishing hitting!", "/_cdn/commentary/b2bsix_1_excited.mp3"),
                CommentaryLine("b2bsix_1_calm", "Two sixes in a row, that is serious power.", "/_cdn/commentary/b2bsix_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("b2bsix_2_excited", "Back to back sixes! The crowd cannot believe what they're seeing!", "/_cdn/commentary/b2bsix_2_excited.mp3"),
                CommentaryLine("b2bsix_2_calm", "Consecutive maximums, complete control from the batter right now.", "/_cdn/commentary/b2bsix_2_calm.mp3")
            )
        ),
        CommentaryCategory.TRIPLE_FOUR_OVER to listOf(
            CommentaryPair(
                CommentaryLine("triplefour_1_excited", "Three fours in the over! What a punishing spell for the batting side!", "/_cdn/commentary/triplefour_1_excited.mp3"),
                CommentaryLine("triplefour_1_calm", "That over has completely gotten away from the bowler.", "/_cdn/commentary/triplefour_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("triplefour_2_excited", "A hat-trick of boundaries this over, the batter is dominating!", "/_cdn/commentary/triplefour_2_excited.mp3"),
                CommentaryLine("triplefour_2_calm", "Three boundaries in one over, real momentum building now.", "/_cdn/commentary/triplefour_2_calm.mp3")
            )
        ),
        CommentaryCategory.TRIPLE_SIX_OVER to listOf(
            CommentaryPair(
                CommentaryLine("triplesix_1_excited", "Three sixes in the over! That is simply extraordinary hitting!", "/_cdn/commentary/triplesix_1_excited.mp3"),
                CommentaryLine("triplesix_1_calm", "An over the bowler will want to forget in a hurry.", "/_cdn/commentary/triplesix_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("triplesix_2_excited", "A hat-trick of maximums this over, unbelievable power on display!", "/_cdn/commentary/triplesix_2_excited.mp3"),
                CommentaryLine("triplesix_2_calm", "Three sixes in a single over, total carnage from the batter.", "/_cdn/commentary/triplesix_2_calm.mp3")
            )
        ),
        CommentaryCategory.TIGHT_OVER to listOf(
            CommentaryPair(
                CommentaryLine("tightover_1_excited", "Excellent over! Barely anything given away there, superb control!", "/_cdn/commentary/tightover_1_excited.mp3"),
                CommentaryLine("tightover_1_calm", "Really disciplined bowling, exactly what the team needed.", "/_cdn/commentary/tightover_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tightover_2_excited", "What a tight over! The pressure is building beautifully!", "/_cdn/commentary/tightover_2_excited.mp3"),
                CommentaryLine("tightover_2_calm", "Outstanding execution, dot balls doing the job nicely.", "/_cdn/commentary/tightover_2_calm.mp3")
            )
        ),
        CommentaryCategory.EXPENSIVE_OVER to listOf(
            CommentaryPair(
                CommentaryLine("expensiveover_1_excited", "What an expensive over! The batting side has taken full toll!", "/_cdn/commentary/expensiveover_1_excited.mp3"),
                CommentaryLine("expensiveover_1_calm", "That over will hurt the bowling figures significantly.", "/_cdn/commentary/expensiveover_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("expensiveover_2_excited", "Runs flowing freely there, a costly over for the bowler!", "/_cdn/commentary/expensiveover_2_excited.mp3"),
                CommentaryLine("expensiveover_2_calm", "Line and length went missing in that over, a tough one to take.", "/_cdn/commentary/expensiveover_2_calm.mp3")
            )
        ),
        CommentaryCategory.PARTNERSHIP_50 to listOf(
            CommentaryPair(
                CommentaryLine("partnership50_1_excited", "Fifty partnership! A really valuable stand building here!", "/_cdn/commentary/partnership50_1_excited.mp3"),
                CommentaryLine("partnership50_1_calm", "Good understanding between these two, steadying the innings nicely.", "/_cdn/commentary/partnership50_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("partnership50_2_excited", "That's fifty for the partnership, exactly what the team needed!", "/_cdn/commentary/partnership50_2_excited.mp3"),
                CommentaryLine("partnership50_2_calm", "Solid teamwork out there, complementing each other well.", "/_cdn/commentary/partnership50_2_calm.mp3")
            )
        ),
        CommentaryCategory.PARTNERSHIP_100 to listOf(
            CommentaryPair(
                CommentaryLine("partnership100_1_excited", "A hundred partnership! What a fantastic stand between these two!", "/_cdn/commentary/partnership100_1_excited.mp3"),
                CommentaryLine("partnership100_1_calm", "Excellent teamwork, this partnership has really taken the game away.", "/_cdn/commentary/partnership100_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("partnership100_2_excited", "Century stand! This has been a match-defining partnership!", "/_cdn/commentary/partnership100_2_excited.mp3"),
                CommentaryLine("partnership100_2_calm", "Two players in complete control, a wonderful display of batting.", "/_cdn/commentary/partnership100_2_calm.mp3")
            )
        ),
        CommentaryCategory.PARTNERSHIP_150 to listOf(
            CommentaryPair(
                CommentaryLine("partnership150_1_excited", "One hundred and fifty for this partnership, absolutely outstanding!", "/_cdn/commentary/partnership150_1_excited.mp3"),
                CommentaryLine("partnership150_1_calm", "Remarkable consistency between these two batters.", "/_cdn/commentary/partnership150_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("partnership150_2_excited", "A magnificent one-fifty stand, this is taking the game away completely!", "/_cdn/commentary/partnership150_2_excited.mp3"),
                CommentaryLine("partnership150_2_calm", "Superb concentration and understanding, a truly special partnership.", "/_cdn/commentary/partnership150_2_calm.mp3")
            )
        ),
        CommentaryCategory.PARTNERSHIP_200 to listOf(
            CommentaryPair(
                CommentaryLine("partnership200_1_excited", "Two hundred for the partnership! An extraordinary stand out there!", "/_cdn/commentary/partnership200_1_excited.mp3"),
                CommentaryLine("partnership200_1_calm", "This is now one of the great partnerships of the match.", "/_cdn/commentary/partnership200_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("partnership200_2_excited", "A double century stand! What an incredible display of batting together!", "/_cdn/commentary/partnership200_2_excited.mp3"),
                CommentaryLine("partnership200_2_calm", "Sustained excellence from both batters, a truly memorable partnership.", "/_cdn/commentary/partnership200_2_calm.mp3")
            )
        ),
        CommentaryCategory.BOWLER_3_WICKETS to listOf(
            CommentaryPair(
                CommentaryLine("bowler3wkts_1_excited", "Three wickets now for the bowler, a superb spell in progress!", "/_cdn/commentary/bowler3wkts_1_excited.mp3"),
                CommentaryLine("bowler3wkts_1_calm", "Really impressive work, right among the wickets today.", "/_cdn/commentary/bowler3wkts_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bowler3wkts_2_excited", "Three scalps in the bag, this bowler is right on top!", "/_cdn/commentary/bowler3wkts_2_excited.mp3"),
                CommentaryLine("bowler3wkts_2_calm", "A fine display of skill and control from the bowler.", "/_cdn/commentary/bowler3wkts_2_calm.mp3")
            )
        ),
        CommentaryCategory.BOWLER_5_WICKETS to listOf(
            CommentaryPair(
                CommentaryLine("bowler5wkts_1_excited", "Five wickets! What a magnificent haul for the bowler!", "/_cdn/commentary/bowler5wkts_1_excited.mp3"),
                CommentaryLine("bowler5wkts_1_calm", "A superb five-for, that is a career highlight.", "/_cdn/commentary/bowler5wkts_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bowler5wkts_2_excited", "Five-wicket haul complete! An outstanding bowling performance!", "/_cdn/commentary/bowler5wkts_2_excited.mp3"),
                CommentaryLine("bowler5wkts_2_calm", "Brilliant skill on display, thoroughly deserved reward.", "/_cdn/commentary/bowler5wkts_2_calm.mp3")
            )
        ),
        CommentaryCategory.BOWLER_10_WICKETS to listOf(
            CommentaryPair(
                CommentaryLine("bowler10wkts_1_excited", "Ten wickets! An extraordinary achievement for the bowler!", "/_cdn/commentary/bowler10wkts_1_excited.mp3"),
                CommentaryLine("bowler10wkts_1_calm", "That is a truly outstanding all-round bowling performance.", "/_cdn/commentary/bowler10wkts_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bowler10wkts_2_excited", "Every single wicket! What a phenomenal display from the bowler!", "/_cdn/commentary/bowler10wkts_2_excited.mp3"),
                CommentaryLine("bowler10wkts_2_calm", "One of the finest bowling performances you will ever see.", "/_cdn/commentary/bowler10wkts_2_calm.mp3")
            )
        ),
        CommentaryCategory.HAT_TRICK to listOf(
            CommentaryPair(
                CommentaryLine("hattrick_1_excited", "A hat-trick! Unbelievable scenes, three wickets in three balls!", "/_cdn/commentary/hattrick_1_excited.mp3"),
                CommentaryLine("hattrick_1_calm", "Extraordinary achievement, that will go down in the history books.", "/_cdn/commentary/hattrick_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("hattrick_2_excited", "Hat-trick! The bowler has done it, what an incredible feat!", "/_cdn/commentary/hattrick_2_excited.mp3"),
                CommentaryLine("hattrick_2_calm", "Remarkable skill under pressure, a truly special moment.", "/_cdn/commentary/hattrick_2_calm.mp3")
            )
        ),
        CommentaryCategory.ON_HAT_TRICK to listOf(
            CommentaryPair(
                CommentaryLine("onhattrick_1_excited", "The bowler is on a hat-trick! The tension in the crowd is unbelievable!", "/_cdn/commentary/onhattrick_1_excited.mp3"),
                CommentaryLine("onhattrick_1_calm", "Everyone on their feet, this could be a special moment right here.", "/_cdn/commentary/onhattrick_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("onhattrick_2_excited", "Hat-trick ball coming up! What a moment this is for the bowler!", "/_cdn/commentary/onhattrick_2_excited.mp3"),
                CommentaryLine("onhattrick_2_calm", "The whole ground holds its breath, anticipation building beautifully.", "/_cdn/commentary/onhattrick_2_calm.mp3")
            )
        ),
        CommentaryCategory.DOUBLE_HAT_TRICK to listOf(
            CommentaryPair(
                CommentaryLine("doublehattrick_1_excited", "A double hat-trick! This is simply sensational, four wickets in a row!", "/_cdn/commentary/doublehattrick_1_excited.mp3"),
                CommentaryLine("doublehattrick_1_calm", "Utterly remarkable, one of the rarest feats in the sport.", "/_cdn/commentary/doublehattrick_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("doublehattrick_2_excited", "Four in a row! An extraordinary double hat-trick from the bowler!", "/_cdn/commentary/doublehattrick_2_excited.mp3"),
                CommentaryLine("doublehattrick_2_calm", "Words cannot describe what we have just witnessed out there.", "/_cdn/commentary/doublehattrick_2_calm.mp3")
            )
        ),
        CommentaryCategory.TOSS_BAT to listOf(
            CommentaryPair(
                CommentaryLine("tossbat_1_excited", "And they've won the toss, and this side will bat first!", "/_cdn/commentary/tossbat_1_excited.mp3"),
                CommentaryLine("tossbat_1_calm", "Good decision, get some runs on the board and see how the pitch behaves.", "/_cdn/commentary/tossbat_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tossbat_2_excited", "The toss goes their way, and it's an easy choice, batting first!", "/_cdn/commentary/tossbat_2_excited.mp3"),
                CommentaryLine("tossbat_2_calm", "Sensible call, put a total up and put the pressure back on the chase.", "/_cdn/commentary/tossbat_2_calm.mp3")
            )
        ),
        CommentaryCategory.TOSS_BOWL to listOf(
            CommentaryPair(
                CommentaryLine("tossbowl_1_excited", "They've won the toss, and they're sending the opposition in to bat first!", "/_cdn/commentary/tossbowl_1_excited.mp3"),
                CommentaryLine("tossbowl_1_calm", "Bowl first, defend a target, a fairly common strategy in these conditions.", "/_cdn/commentary/tossbowl_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tossbowl_2_excited", "Toss goes their way, and straight away the decision is to bowl!", "/_cdn/commentary/tossbowl_2_excited.mp3"),
                CommentaryLine("tossbowl_2_calm", "Good thinking, have a look at the pitch and know exactly what you're chasing.", "/_cdn/commentary/tossbowl_2_calm.mp3")
            )
        ),
        CommentaryCategory.FIELDING_CHANGE to listOf(
            CommentaryPair(
                CommentaryLine("fieldingchange_1_excited", "And we've got a change in the field here, the captain's clearly got a plan!", "/_cdn/commentary/fieldingchange_1_excited.mp3"),
                CommentaryLine("fieldingchange_1_calm", "Yes, a little rethink from the fielding side, trying to cut off the scoring options.", "/_cdn/commentary/fieldingchange_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("fieldingchange_2_excited", "Fielders on the move! Something's been set up for this next delivery!", "/_cdn/commentary/fieldingchange_2_excited.mp3"),
                CommentaryLine("fieldingchange_2_calm", "Smart captaincy, always adjusting based on how the batter is playing.", "/_cdn/commentary/fieldingchange_2_calm.mp3")
            )
        ),
        CommentaryCategory.RAIN_START to listOf(
            CommentaryPair(
                CommentaryLine("rainstart_1_excited", "And there's the rain! The players are being taken off the field right away!", "/_cdn/commentary/rainstart_1_excited.mp3"),
                CommentaryLine("rainstart_1_calm", "Yes, the covers are coming on, we'll have to wait this one out.", "/_cdn/commentary/rainstart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("rainstart_2_excited", "Play has been stopped for rain! Not the interruption anyone wanted at this stage!", "/_cdn/commentary/rainstart_2_excited.mp3"),
                CommentaryLine("rainstart_2_calm", "Frustrating for both sides, but nothing to be done until it clears.", "/_cdn/commentary/rainstart_2_calm.mp3")
            )
        ),
        CommentaryCategory.RAIN_STOP to listOf(
            CommentaryPair(
                CommentaryLine("rainstop_1_excited", "Good news, the rain has passed and we are ready to continue!", "/_cdn/commentary/rainstop_1_excited.mp3"),
                CommentaryLine("rainstop_1_calm", "The ground staff have done a fine job getting us back under way.", "/_cdn/commentary/rainstop_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("rainstop_2_excited", "We are back in business! Play is set to resume right now!", "/_cdn/commentary/rainstop_2_excited.mp3"),
                CommentaryLine("rainstop_2_calm", "A shortened passage of play now, so things will move quickly from here.", "/_cdn/commentary/rainstop_2_calm.mp3")
            )
        ),
        CommentaryCategory.DLS_REVISED to listOf(
            CommentaryPair(
                CommentaryLine("dlsrevised_1_excited", "And here comes the revised target, straight off the Duckworth-Lewis-Stern method!", "/_cdn/commentary/dlsrevised_1_excited.mp3"),
                CommentaryLine("dlsrevised_1_calm", "A whole new equation for the chasing side to work out now.", "/_cdn/commentary/dlsrevised_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dlsrevised_2_excited", "The par score has been recalculated, and the target has changed!", "/_cdn/commentary/dlsrevised_2_excited.mp3"),
                CommentaryLine("dlsrevised_2_calm", "Everyone will need to recheck the numbers before the next ball.", "/_cdn/commentary/dlsrevised_2_calm.mp3")
            )
        ),

        // --- Decision Review System (Android-only — see this file's doc comment) ---

        CommentaryCategory.REVIEW_REQUESTED to listOf(
            CommentaryPair(
                CommentaryLine("review_requested_1_excited", "They've sent it upstairs! The players are looking to the big screen for a review!", "/_cdn/commentary/review_requested_1_excited.mp3"),
                CommentaryLine("review_requested_1_calm", "A big call to make here, let's see what the third umpire makes of it.", "/_cdn/commentary/review_requested_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("review_requested_2_excited", "A review is under way! The whole ground holds its breath waiting on this one!", "/_cdn/commentary/review_requested_2_excited.mp3"),
                CommentaryLine("review_requested_2_calm", "Every angle will be checked now before we get a final answer.", "/_cdn/commentary/review_requested_2_calm.mp3")
            )
        ),
        CommentaryCategory.REVIEW_OVERTURNED to listOf(
            CommentaryPair(
                CommentaryLine("review_overturned_1_excited", "Not out! The decision is overturned, and what a turnaround that is!", "/_cdn/commentary/review_overturned_1_excited.mp3"),
                CommentaryLine("review_overturned_1_calm", "The technology has come to the rescue there, a huge reprieve.", "/_cdn/commentary/review_overturned_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("review_overturned_2_excited", "Overturned! The third umpire has seen something completely different!", "/_cdn/commentary/review_overturned_2_excited.mp3"),
                CommentaryLine("review_overturned_2_calm", "Credit to the review system, that decision needed a second look.", "/_cdn/commentary/review_overturned_2_calm.mp3")
            )
        ),
        CommentaryCategory.REVIEW_UMPIRES_CALL to listOf(
            CommentaryPair(
                CommentaryLine("review_umpires_call_1_excited", "Umpire's call! It stays as it was, the tiniest of margins there!", "/_cdn/commentary/review_umpires_call_1_excited.mp3"),
                CommentaryLine("review_umpires_call_1_calm", "As close as it gets, the on-field call simply could not be overturned.", "/_cdn/commentary/review_umpires_call_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("review_umpires_call_2_excited", "Umpire's call! So agonizingly close, but the on-field decision stands!", "/_cdn/commentary/review_umpires_call_2_excited.mp3"),
                CommentaryLine("review_umpires_call_2_calm", "Right on the margins there, that is why the on-field call carries the benefit of the doubt.", "/_cdn/commentary/review_umpires_call_2_calm.mp3")
            )
        ),
        CommentaryCategory.REVIEW_STANDS to listOf(
            CommentaryPair(
                CommentaryLine("review_stands_1_excited", "Review is unsuccessful! The original decision stands, and that review is gone!", "/_cdn/commentary/review_stands_1_excited.mp3"),
                CommentaryLine("review_stands_1_calm", "No change there, the on-field umpire had it right all along.", "/_cdn/commentary/review_stands_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("review_stands_2_excited", "Not enough to overturn it! The soft signal stays as given!", "/_cdn/commentary/review_stands_2_excited.mp3"),
                CommentaryLine("review_stands_2_calm", "That was always going to be a tough ask, the evidence backed up the umpire.", "/_cdn/commentary/review_stands_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_RUN_OUT to listOf(
            CommentaryPair(
                CommentaryLine("runout_1_excited", "Run out! There's been a terrible mix-up out in the middle, and one batter is stranded!", "/_cdn/commentary/runout_1_excited.mp3"),
                CommentaryLine("runout_1_calm", "A direct hit from the fielder, and the batter was miles short of his ground.", "/_cdn/commentary/runout_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("runout_2_excited", "He's gone! A brilliant bit of fielding and the stumps are shattered, that's a run out!", "/_cdn/commentary/runout_2_excited.mp3"),
                CommentaryLine("runout_2_calm", "That's the danger of a quick single, there's no room for error against a sharp fielder.", "/_cdn/commentary/runout_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_STUMPED to listOf(
            CommentaryPair(
                CommentaryLine("stumped_1_excited", "He's out of his crease and the keeper whips the bails off! Stumped!", "/_cdn/commentary/stumped_1_excited.mp3"),
                CommentaryLine("stumped_1_calm", "Lightning quick work from the wicketkeeper, the batter simply could not get back in time.", "/_cdn/commentary/stumped_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("stumped_2_excited", "Stumped! He charged down the pitch, missed it completely, and the keeper does the rest!", "/_cdn/commentary/stumped_2_excited.mp3"),
                CommentaryLine("stumped_2_calm", "Tempted out of the crease by the flight, and punished instantly behind the stumps.", "/_cdn/commentary/stumped_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_CAUGHT_AND_BOWLED to listOf(
            CommentaryPair(
                CommentaryLine("caughtandbowled_1_excited", "Caught and bowled! The ball goes straight back, and the bowler holds on to a stunning catch!", "/_cdn/commentary/caughtandbowled_1_excited.mp3"),
                CommentaryLine("caughtandbowled_1_calm", "A rare sight, the bowler had almost no time to react and still took it cleanly.", "/_cdn/commentary/caughtandbowled_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("caughtandbowled_2_excited", "What a catch by the bowler himself! Caught and bowled, and the batter can't believe it!", "/_cdn/commentary/caughtandbowled_2_excited.mp3"),
                CommentaryLine("caughtandbowled_2_calm", "A sharp reflex catch right in front of him, he barely had to move.", "/_cdn/commentary/caughtandbowled_2_calm.mp3")
            )
        ),
        CommentaryCategory.DRINKS_START to listOf(
            CommentaryPair(
                CommentaryLine("drinksstart_1_excited", "And that's the drinks break! The players are heading off for a well-earned drink!", "/_cdn/commentary/drinksstart_1_excited.mp3"),
                CommentaryLine("drinksstart_1_calm", "A good chance for both sides to catch their breath and talk over the plan.", "/_cdn/commentary/drinksstart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("drinksstart_2_excited", "The umpires have called for drinks! The water bottles are out on the field!", "/_cdn/commentary/drinksstart_2_excited.mp3"),
                CommentaryLine("drinksstart_2_calm", "Time for the captains to regroup before the next stage of the innings.", "/_cdn/commentary/drinksstart_2_calm.mp3")
            ),
            // Written as an end-of-over line (patch 260) but it describes a drinks break, which the
            // game already has its own moment for. It plays there now, so no ordinary over tells the
            // player a drink is being taken. The clip ids are its file names and do not change.
            CommentaryPair(
                CommentaryLine("over_8_excited", "Over complete, and they take a drink out there.", "/_cdn/commentary/over_8_excited.mp3"),
                CommentaryLine("over_8_calm", "Good time for it, let them gather themselves.", "/_cdn/commentary/over_8_calm.mp3")
            )
        ),
        CommentaryCategory.DRINKS_END to listOf(
            CommentaryPair(
                CommentaryLine("drinksend_1_excited", "And the drinks break is over, the players are walking back out, it's time to get going again!", "/_cdn/commentary/drinksend_1_excited.mp3"),
                CommentaryLine("drinksend_1_calm", "Refreshed and ready, let's see which side has used that break better.", "/_cdn/commentary/drinksend_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("drinksend_2_excited", "Back to the action! The bottles are cleared and play is about to resume!", "/_cdn/commentary/drinksend_2_excited.mp3"),
                CommentaryLine("drinksend_2_calm", "The batters will want to keep their momentum, and the bowlers will want to break it.", "/_cdn/commentary/drinksend_2_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_SESSION_END to listOf(
            CommentaryPair(
                CommentaryLine("testsessionend_1_excited", "And that's the end of the session! The players are heading off the field!", "/_cdn/commentary/testsessionend_1_excited.mp3"),
                CommentaryLine("testsessionend_1_calm", "A good time for both sides to take stock and go over what they need to do next.", "/_cdn/commentary/testsessionend_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testsessionend_2_excited", "The umpires have taken the players off, that's the close of the session!", "/_cdn/commentary/testsessionend_2_excited.mp3"),
                CommentaryLine("testsessionend_2_calm", "Plenty to think about for both captains during this break.", "/_cdn/commentary/testsessionend_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testsessionend_3_excited", "That's the session done! What a spell of Test cricket that was!", "/_cdn/commentary/testsessionend_3_excited.mp3"),
                CommentaryLine("testsessionend_3_calm", "Every ball matters in this format, and both teams will feel they have something to build on.", "/_cdn/commentary/testsessionend_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_DAY_END to listOf(
            CommentaryPair(
                CommentaryLine("testdayend_1_excited", "And that's stumps! The day's play is over!", "/_cdn/commentary/testdayend_1_excited.mp3"),
                CommentaryLine("testdayend_1_calm", "A tough day's cricket for both sides, they will be glad of the rest tonight.", "/_cdn/commentary/testdayend_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdayend_2_excited", "The umpires have called stumps, that's the end of play for the day!", "/_cdn/commentary/testdayend_2_excited.mp3"),
                CommentaryLine("testdayend_2_calm", "The match will look different tomorrow, the pitch will have changed overnight.", "/_cdn/commentary/testdayend_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdayend_3_excited", "Stumps are drawn, and what a day of Test cricket that has been!", "/_cdn/commentary/testdayend_3_excited.mp3"),
                CommentaryLine("testdayend_3_calm", "Everything to play for when the sides return in the morning.", "/_cdn/commentary/testdayend_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_SESSION_START to listOf(
            CommentaryPair(
                CommentaryLine("testsessionstart_1_excited", "And we're back, the players are walking out for the next session!", "/_cdn/commentary/testsessionstart_1_excited.mp3"),
                CommentaryLine("testsessionstart_1_calm", "The first few overs after a break can be decisive, so concentration is vital.", "/_cdn/commentary/testsessionstart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testsessionstart_2_excited", "Play is about to resume, and the new session is under way!", "/_cdn/commentary/testsessionstart_2_excited.mp3"),
                CommentaryLine("testsessionstart_2_calm", "The bowlers will want to strike early, and the batters will want to settle in.", "/_cdn/commentary/testsessionstart_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testsessionstart_3_excited", "The umpires are out and the next session of the day begins!", "/_cdn/commentary/testsessionstart_3_excited.mp3"),
                CommentaryLine("testsessionstart_3_calm", "Let's see which side has used that break the better.", "/_cdn/commentary/testsessionstart_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_DAY_START to listOf(
            CommentaryPair(
                CommentaryLine("testdaystart_1_excited", "Welcome to a brand new day of Test cricket, the players are walking out!", "/_cdn/commentary/testdaystart_1_excited.mp3"),
                CommentaryLine("testdaystart_1_calm", "A fresh day and a pitch that has aged overnight, that can change everything.", "/_cdn/commentary/testdaystart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdaystart_2_excited", "A new day begins, and the crowd is settling in for another long day!", "/_cdn/commentary/testdaystart_2_excited.mp3"),
                CommentaryLine("testdaystart_2_calm", "Patience wins Test matches, and today will test that patience.", "/_cdn/commentary/testdaystart_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdaystart_3_excited", "It's the start of another day, the umpires are out and play is about to resume!", "/_cdn/commentary/testdaystart_3_excited.mp3"),
                CommentaryLine("testdaystart_3_calm", "The first hour of a morning is always crucial in a Test match.", "/_cdn/commentary/testdaystart_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_NEW_BALL to listOf(
            CommentaryPair(
                CommentaryLine("testnewball_1_excited", "The new ball has been taken! The fast bowlers will love this!", "/_cdn/commentary/testnewball_1_excited.mp3"),
                CommentaryLine("testnewball_1_calm", "A fresh ball will swing and seam, and the batters must be at their sharpest.", "/_cdn/commentary/testnewball_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testnewball_2_excited", "The fielding captain has called for the new ball, here we go!", "/_cdn/commentary/testnewball_2_excited.mp3"),
                CommentaryLine("testnewball_2_calm", "Eighty overs of wear and tear, and now a shiny new ball to attack with.", "/_cdn/commentary/testnewball_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testnewball_3_excited", "A brand new ball is coming out of the box, the bowlers are rubbing their hands!", "/_cdn/commentary/testnewball_3_excited.mp3"),
                CommentaryLine("testnewball_3_calm", "The next few overs could change the shape of this innings.", "/_cdn/commentary/testnewball_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_DECLARATION to listOf(
            CommentaryPair(
                CommentaryLine("testdeclaration_1_excited", "And the captain has declared the innings! The batters are walking off!", "/_cdn/commentary/testdeclaration_1_excited.mp3"),
                CommentaryLine("testdeclaration_1_calm", "A bold decision, now they will need to bowl the opposition out in the time left.", "/_cdn/commentary/testdeclaration_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdeclaration_2_excited", "Declaration! The team has seen enough runs and wants to attack!", "/_cdn/commentary/testdeclaration_2_excited.mp3"),
                CommentaryLine("testdeclaration_2_calm", "The captain has weighed up the runs against the time left, and decided to go for it.", "/_cdn/commentary/testdeclaration_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdeclaration_3_excited", "They have called the batters in, the innings is declared!", "/_cdn/commentary/testdeclaration_3_excited.mp3"),
                CommentaryLine("testdeclaration_3_calm", "That puts the pressure back on the bowlers to deliver the win.", "/_cdn/commentary/testdeclaration_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_INNINGS_END to listOf(
            CommentaryPair(
                CommentaryLine("testinningsend_1_excited", "That's the end of the innings, the batting side are all out!", "/_cdn/commentary/testinningsend_1_excited.mp3"),
                CommentaryLine("testinningsend_1_calm", "A hard-fought innings, now the match moves into its next phase.", "/_cdn/commentary/testinningsend_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testinningsend_2_excited", "All out! The innings comes to a close!", "/_cdn/commentary/testinningsend_2_excited.mp3"),
                CommentaryLine("testinningsend_2_calm", "The runs on the board will shape everything from here on.", "/_cdn/commentary/testinningsend_2_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_FOLLOW_ON to listOf(
            CommentaryPair(
                CommentaryLine("testfollowon_1_excited", "The follow-on has been enforced! The side has to bat again straight away!", "/_cdn/commentary/testfollowon_1_excited.mp3"),
                CommentaryLine("testfollowon_1_calm", "A big decision by the captain, and it puts huge pressure on the batters.", "/_cdn/commentary/testfollowon_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testfollowon_2_excited", "They've been asked to follow on! That's a heavy blow for the batting side!", "/_cdn/commentary/testfollowon_2_excited.mp3"),
                CommentaryLine("testfollowon_2_calm", "The lead was big enough, and the captain wants to finish this match quickly.", "/_cdn/commentary/testfollowon_2_calm.mp3")
            )
        ),
        CommentaryCategory.TEST_DRAW to listOf(
            CommentaryPair(
                CommentaryLine("testdraw_1_excited", "And that's it, the match is drawn! The time has run out!", "/_cdn/commentary/testdraw_1_excited.mp3"),
                CommentaryLine("testdraw_1_calm", "A hard-fought draw, neither side could force the result over the five days.", "/_cdn/commentary/testdraw_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("testdraw_2_excited", "The match ends in a draw, after five days of gripping Test cricket!", "/_cdn/commentary/testdraw_2_excited.mp3"),
                CommentaryLine("testdraw_2_calm", "Both sides will feel they could have done more, but the draw is the result.", "/_cdn/commentary/testdraw_2_calm.mp3")
            )
        ),
        CommentaryCategory.SUPER_OVER_ANNOUNCE to listOf(
            CommentaryPair(
                CommentaryLine("superoverannounce_1_excited", "It's a tie! The scores are level, and we are going to a Super Over!", "/_cdn/commentary/superoverannounce_1_excited.mp3"),
                CommentaryLine("superoverannounce_1_calm", "Nothing could separate these two sides, so one more over each will decide it.", "/_cdn/commentary/superoverannounce_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("superoverannounce_2_excited", "Unbelievable scenes! The match is tied and it all comes down to a Super Over!", "/_cdn/commentary/superoverannounce_2_excited.mp3"),
                CommentaryLine("superoverannounce_2_calm", "One over, two wickets, and a place in history for whoever holds their nerve.", "/_cdn/commentary/superoverannounce_2_calm.mp3")
            )
        ),
        CommentaryCategory.SUPER_OVER_START to listOf(
            CommentaryPair(
                CommentaryLine("superoverstart_1_excited", "And here we go, the Super Over is underway, every single ball is going to count!", "/_cdn/commentary/superoverstart_1_excited.mp3"),
                CommentaryLine("superoverstart_1_calm", "Six balls, two wickets, and all of the pressure in the world on both sides.", "/_cdn/commentary/superoverstart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("superoverstart_2_excited", "The Super Over begins! The batters are walking out and the bowler has the ball!", "/_cdn/commentary/superoverstart_2_excited.mp3"),
                CommentaryLine("superoverstart_2_calm", "A tense moment, the nominated players know there is no room for error.", "/_cdn/commentary/superoverstart_2_calm.mp3")
            )
        ),
        CommentaryCategory.ANTHEM_FIRST to listOf(
            CommentaryPair(
                CommentaryLine("anthemfirst_1_excited", "Ladies and gentlemen, please rise for the national anthems!", "/_cdn/commentary/anthemfirst_1_excited.mp3"),
                CommentaryLine("anthemfirst_1_calm", "The players line up together, a proud moment before the contest begins.", "/_cdn/commentary/anthemfirst_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("anthemfirst_2_excited", "It is time for the national anthems, and the first one is about to begin!", "/_cdn/commentary/anthemfirst_2_excited.mp3"),
                CommentaryLine("anthemfirst_2_calm", "Every player standing tall, with the whole crowd behind them.", "/_cdn/commentary/anthemfirst_2_calm.mp3")
            )
        ),
        CommentaryCategory.ANTHEM_SECOND to listOf(
            CommentaryPair(
                CommentaryLine("anthemsecond_1_excited", "And now, the national anthem of the other side!", "/_cdn/commentary/anthemsecond_1_excited.mp3"),
                CommentaryLine("anthemsecond_1_calm", "A moment of respect from everyone here before the action begins.", "/_cdn/commentary/anthemsecond_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("anthemsecond_2_excited", "Now the second anthem rings out around the ground!", "/_cdn/commentary/anthemsecond_2_excited.mp3"),
                CommentaryLine("anthemsecond_2_calm", "Two nations, one game, and a lot of pride out in the middle.", "/_cdn/commentary/anthemsecond_2_calm.mp3")
            )
        ),
        CommentaryCategory.TOURNAMENT_CHAMPIONS to listOf(
            CommentaryPair(
                CommentaryLine("tournament_champions_1_excited", "That's it! They've done it! Champions of the Caribbean Premier League! What a night, what a season!", "/_cdn/commentary/tournament_champions_1_excited.mp3"),
                CommentaryLine("tournament_champions_1_calm", "Absolutely deserved. Weeks of hard work, and now the trophy is theirs.", "/_cdn/commentary/tournament_champions_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tournament_champions_2_excited", "The trophy is lifted! Fireworks over the ground and the crowd is on its feet!", "/_cdn/commentary/tournament_champions_2_excited.mp3"),
                CommentaryLine("tournament_champions_2_calm", "A season to remember, and a champion side to be proud of.", "/_cdn/commentary/tournament_champions_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tournament_champions_3_excited", "Champions! Champions! The celebrations are only just beginning out here!", "/_cdn/commentary/tournament_champions_3_excited.mp3"),
                CommentaryLine("tournament_champions_3_calm", "You could not script it better. Take a bow, every single one of them.", "/_cdn/commentary/tournament_champions_3_calm.mp3")
            )
        ),
        CommentaryCategory.TOURNAMENT_CROWNED to listOf(
            CommentaryPair(
                CommentaryLine("tournament_crowned_1_excited", "And that's the tournament! The champions are crowned, and what a Final it was!", "/_cdn/commentary/tournament_crowned_1_excited.mp3"),
                CommentaryLine("tournament_crowned_1_calm", "A fine season from everyone, and a worthy winner at the end of it.", "/_cdn/commentary/tournament_crowned_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("tournament_crowned_2_excited", "The trophy has found its home for the year! Congratulations to the champions!", "/_cdn/commentary/tournament_crowned_2_excited.mp3"),
                CommentaryLine("tournament_crowned_2_calm", "There is always next season, but tonight belongs to the winners.", "/_cdn/commentary/tournament_crowned_2_calm.mp3")
            )
        ),
        CommentaryCategory.PLAYER_OF_SERIES to listOf(
            CommentaryPair(
                CommentaryLine("series_award_1_excited", "And the Player of the Series award goes to a true star of this tournament! Brilliant from start to finish!", "/_cdn/commentary/series_award_1_excited.mp3"),
                CommentaryLine("series_award_1_calm", "Consistent all season long, and always there when the team needed it most.", "/_cdn/commentary/series_award_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("series_award_2_excited", "What a tournament that was! Player of the Series, and nobody can argue with that!", "/_cdn/commentary/series_award_2_excited.mp3"),
                CommentaryLine("series_award_2_calm", "A standout across the whole season. Richly deserved.", "/_cdn/commentary/series_award_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("series_award_3_excited", "Give them a huge round of applause! Player of the Series, a performance to remember!", "/_cdn/commentary/series_award_3_excited.mp3"),
                CommentaryLine("series_award_3_calm", "Match after match, they delivered. That is exactly what this award is for.", "/_cdn/commentary/series_award_3_calm.mp3")
            )
        ),
        CommentaryCategory.DROPPED_CATCH to listOf(
            CommentaryPair(
                CommentaryLine("dropcatch_1_excited", "Oh no, he's put it down! That was a straightforward chance, and the batter will hardly believe his luck!", "/_cdn/commentary/dropcatch_1_excited.mp3"),
                CommentaryLine("dropcatch_1_calm", "A real let-off. Those are the moments that can turn an innings.", "/_cdn/commentary/dropcatch_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dropcatch_2_excited", "Dropped! The ball burst through the hands, what a costly mistake!", "/_cdn/commentary/dropcatch_2_excited.mp3"),
                CommentaryLine("dropcatch_2_calm", "Pressure does funny things. The fielding side will be kicking themselves.", "/_cdn/commentary/dropcatch_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dropcatch_3_excited", "Down it goes! The catch is spilled, and the batter survives!", "/_cdn/commentary/dropcatch_3_excited.mp3"),
                CommentaryLine("dropcatch_3_calm", "He got both hands to it, but just couldn't hold on. Unlucky, but it will hurt.", "/_cdn/commentary/dropcatch_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dropcatch_4_excited", "A dropped catch! That could be the most expensive misfield of the day!", "/_cdn/commentary/dropcatch_4_excited.mp3"),
                CommentaryLine("dropcatch_4_calm", "Absolutely. Give a good batter a second chance and he will make you pay.", "/_cdn/commentary/dropcatch_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dropcatch_5_excited", "He has grassed it! Everyone saw that one, and the bowler cannot believe it!", "/_cdn/commentary/dropcatch_5_excited.mp3"),
                CommentaryLine("dropcatch_5_calm", "You can see the frustration. A wicket was there for the taking.", "/_cdn/commentary/dropcatch_5_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("dropcatch_6_excited", "Chance goes begging! The fielder can't hang on, and the batter lives to fight another day!", "/_cdn/commentary/dropcatch_6_excited.mp3"),
                CommentaryLine("dropcatch_6_calm", "Catches win matches, as they say, and this one has cost them.", "/_cdn/commentary/dropcatch_6_calm.mp3")
            )
        ),
        CommentaryCategory.STUMPING_MISSED to listOf(
            CommentaryPair(
                CommentaryLine("stumpmiss_1_excited", "The keeper whips off the bails, but he's too slow! The batter scrambles back in time!", "/_cdn/commentary/stumpmiss_1_excited.mp3"),
                CommentaryLine("stumpmiss_1_calm", "Just a fraction late. Another inch and he would have been gone.", "/_cdn/commentary/stumpmiss_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("stumpmiss_2_excited", "Missed stumping! The batter was out of his crease and got away with it!", "/_cdn/commentary/stumpmiss_2_excited.mp3"),
                CommentaryLine("stumpmiss_2_calm", "A lovely chance for the keeper, and he just couldn't gather it cleanly.", "/_cdn/commentary/stumpmiss_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("stumpmiss_3_excited", "What a let-off! The bails are off, but the bat is back behind the line!", "/_cdn/commentary/stumpmiss_3_excited.mp3"),
                CommentaryLine("stumpmiss_3_calm", "Quick work from the batter. He will not step out like that again.", "/_cdn/commentary/stumpmiss_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("stumpmiss_4_excited", "The keeper fumbles it! He had the batter stranded, and now he's safe!", "/_cdn/commentary/stumpmiss_4_excited.mp3"),
                CommentaryLine("stumpmiss_4_calm", "That is the difference between a wicket and a lucky escape.", "/_cdn/commentary/stumpmiss_4_calm.mp3")
            )
        ),
        CommentaryCategory.RUN_OUT_MISSED to listOf(
            CommentaryPair(
                CommentaryLine("runoutmiss_1_excited", "Direct hit needed, and it's missed! The batter is home safe!", "/_cdn/commentary/runoutmiss_1_excited.mp3"),
                CommentaryLine("runoutmiss_1_calm", "A good throw, but just off the stumps. Great running between the wickets.", "/_cdn/commentary/runoutmiss_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("runoutmiss_2_excited", "Oh, that was close! The throw is wide and they get away with the run!", "/_cdn/commentary/runoutmiss_2_excited.mp3"),
                CommentaryLine("runoutmiss_2_calm", "There was a chance there, but the fielder couldn't make it count.", "/_cdn/commentary/runoutmiss_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("runoutmiss_3_excited", "He was short, but the bails stay on! What a reprieve!", "/_cdn/commentary/runoutmiss_3_excited.mp3"),
                CommentaryLine("runoutmiss_3_calm", "The fielding side will feel they should have had that one.", "/_cdn/commentary/runoutmiss_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("runoutmiss_4_excited", "A mix-up in the middle, and the fielder can't take advantage!", "/_cdn/commentary/runoutmiss_4_excited.mp3"),
                CommentaryLine("runoutmiss_4_calm", "Sloppy fielding at the crucial moment, and the batters will be relieved.", "/_cdn/commentary/runoutmiss_4_calm.mp3")
            )
        ),
        CommentaryCategory.GOOD_STOP to listOf(
            CommentaryPair(
                CommentaryLine("goodstop_1_excited", "Superb stop in the field! A run saved, and the fielder is right on it!", "/_cdn/commentary/goodstop_1_excited.mp3"),
                CommentaryLine("goodstop_1_calm", "Great anticipation. Those little things add up to a lot of pressure.", "/_cdn/commentary/goodstop_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("goodstop_2_excited", "He dives and cuts it off! That's brilliant fielding, one run fewer!", "/_cdn/commentary/goodstop_2_excited.mp3"),
                CommentaryLine("goodstop_2_calm", "Excellent effort. The batters thought there was a run there, and he said no.", "/_cdn/commentary/goodstop_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("goodstop_3_excited", "Great fielding! They had two on, but the fielder got there to hold them to less!", "/_cdn/commentary/goodstop_3_excited.mp3"),
                CommentaryLine("goodstop_3_calm", "Quick hands and a sharp mind. That is how you squeeze the scoring.", "/_cdn/commentary/goodstop_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("goodstop_4_excited", "What a save! The ball is stopped dead, and the runs dry up!", "/_cdn/commentary/goodstop_4_excited.mp3"),
                CommentaryLine("goodstop_4_calm", "Sharp fielding, and the bowler will appreciate that effort.", "/_cdn/commentary/goodstop_4_calm.mp3")
            )
        ),
        // Byes and leg byes (patch 128).
        CommentaryCategory.BYE to listOf(
            CommentaryPair(
                CommentaryLine("bye_1_excited", "Beats the bat and the keeper, and they sneak through for byes!", "/_cdn/commentary/bye_1_excited.mp3"),
                CommentaryLine("bye_1_calm", "Not a pretty one for the wicketkeeper, but those runs all count.", "/_cdn/commentary/bye_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bye_2_excited", "Byes! The ball slips past everyone and they take the runs!", "/_cdn/commentary/bye_2_excited.mp3"),
                CommentaryLine("bye_2_calm", "A moment's lapse behind the stumps, and the extras column grows.", "/_cdn/commentary/bye_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bye_3_excited", "Missed by the batter and missed by the keeper, they scamper through for byes!", "/_cdn/commentary/bye_3_excited.mp3"),
                CommentaryLine("bye_3_calm", "Sometimes the best ball of the over earns the batting side some free runs.", "/_cdn/commentary/bye_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bye_4_excited", "The keeper cannot hold on to it, and the batters are off for byes!", "/_cdn/commentary/bye_4_excited.mp3"),
                CommentaryLine("bye_4_calm", "Good awareness from the batters, they spotted the chance straight away.", "/_cdn/commentary/bye_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("bye_5_excited", "Extras! Not off the bat, but they all go on the scoreboard!", "/_cdn/commentary/bye_5_excited.mp3"),
                CommentaryLine("bye_5_calm", "Every run matters in the end, whether it comes off the bat or not.", "/_cdn/commentary/bye_5_calm.mp3")
            )
        ),
        CommentaryCategory.LEG_BYE to listOf(
            CommentaryPair(
                CommentaryLine("legbye_1_excited", "Off the pads and away! They scamper through for leg byes!", "/_cdn/commentary/legbye_1_excited.mp3"),
                CommentaryLine("legbye_1_calm", "No bat on that one, but the runs still go on the board.", "/_cdn/commentary/legbye_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("legbye_2_excited", "It clips the batter's body and trickles away, leg byes!", "/_cdn/commentary/legbye_2_excited.mp3"),
                CommentaryLine("legbye_2_calm", "A bit of luck for the batting side. They will happily take the runs.", "/_cdn/commentary/legbye_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("legbye_3_excited", "Struck on the pad, and the ball rolls into the gap! They run leg byes!", "/_cdn/commentary/legbye_3_excited.mp3"),
                CommentaryLine("legbye_3_calm", "Smart running, they were up and going the moment it hit the pad.", "/_cdn/commentary/legbye_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("legbye_4_excited", "Leg byes! It deflects off the thigh pad and dribbles away!", "/_cdn/commentary/legbye_4_excited.mp3"),
                CommentaryLine("legbye_4_calm", "Free runs. The bowler will feel that was well bowled and unrewarded.", "/_cdn/commentary/legbye_4_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("legbye_5_excited", "Off the body and away, they take the leg byes!", "/_cdn/commentary/legbye_5_excited.mp3"),
                CommentaryLine("legbye_5_calm", "Awkward for the batter, but it all adds to the total.", "/_cdn/commentary/legbye_5_calm.mp3")
            )
        ),
        // Patch 176: the greeting at the start of the pitch report, by the time of the match (MatchTime): the lead commentator, then his co-commentator.
        CommentaryCategory.GREETING_MORNING to listOf(
            CommentaryPair(
                CommentaryLine("gr_morning_1_excited", "Good morning, everyone, and a very warm welcome to the ground!", "/_cdn/commentary/gr_morning_1_excited.mp3"),
                CommentaryLine("gr_morning_1_calm", "Good morning! A fresh start to the day, and the cool morning air will make things interesting.", "/_cdn/commentary/gr_morning_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("gr_morning_2_excited", "Good morning, cricket lovers! We are all set for a morning start!", "/_cdn/commentary/gr_morning_2_excited.mp3"),
                CommentaryLine("gr_morning_2_calm", "A very good morning to you all. The sun is up and the players are ready.", "/_cdn/commentary/gr_morning_2_calm.mp3")
            )
        ),
        CommentaryCategory.GREETING_AFTERNOON to listOf(
            CommentaryPair(
                CommentaryLine("gr_afternoon_1_excited", "Good afternoon, everyone, and welcome to the ground!", "/_cdn/commentary/gr_afternoon_1_excited.mp3"),
                CommentaryLine("gr_afternoon_1_calm", "Good afternoon! A warm afternoon of cricket is ahead of us.", "/_cdn/commentary/gr_afternoon_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("gr_afternoon_2_excited", "Good afternoon, cricket lovers! The afternoon sun is shining on the ground!", "/_cdn/commentary/gr_afternoon_2_excited.mp3"),
                CommentaryLine("gr_afternoon_2_calm", "A very good afternoon to you all. The players are warming up in the heat.", "/_cdn/commentary/gr_afternoon_2_calm.mp3")
            )
        ),
        CommentaryCategory.GREETING_EVENING to listOf(
            CommentaryPair(
                CommentaryLine("gr_evening_1_excited", "Good evening, everyone, and welcome to a night under the lights!", "/_cdn/commentary/gr_evening_1_excited.mp3"),
                CommentaryLine("gr_evening_1_calm", "Good evening! The floodlights are on and the atmosphere is building.", "/_cdn/commentary/gr_evening_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("gr_evening_2_excited", "Good evening, cricket lovers! It is time for cricket under the lights!", "/_cdn/commentary/gr_evening_2_excited.mp3"),
                CommentaryLine("gr_evening_2_calm", "A very good evening to you all. What a setting for a match.", "/_cdn/commentary/gr_evening_2_calm.mp3")
            )
        ),
        // The pitch report (patch 134).
        CommentaryCategory.PITCH_INTRO to listOf(
            CommentaryPair(
                CommentaryLine("pr_intro_1_excited", "Hello and welcome to the pitch report, everyone! Let us have a look at the conditions before the toss!", "/_cdn/commentary/pr_intro_1_excited.mp3"),
                CommentaryLine("pr_intro_1_calm", "Good to be here. The surface and the sky will both play a part today, so let us see what they have in store.", "/_cdn/commentary/pr_intro_1_calm.mp3")
            )
        ),
        CommentaryCategory.PITCH_BATTING to listOf(
            CommentaryPair(
                CommentaryLine("pr_bat_1_excited", "This one looks a belter of a batting track! Hard, flat and true, with plenty of runs in it!", "/_cdn/commentary/pr_bat_1_excited.mp3"),
                CommentaryLine("pr_bat_1_calm", "A good, even bounce here, and the ball should come nicely onto the bat. Bowlers will have to be very accurate.", "/_cdn/commentary/pr_bat_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("pr_bat_2_excited", "Runs, runs and more runs! This surface is made for stroke makers!", "/_cdn/commentary/pr_bat_2_excited.mp3"),
                CommentaryLine("pr_bat_2_calm", "Very little for the bowlers to work with, unless the conditions help them. Expect a high scoring game.", "/_cdn/commentary/pr_bat_2_calm.mp3")
            )
        ),
        CommentaryCategory.PITCH_BOWLING to listOf(
            CommentaryPair(
                CommentaryLine("pr_bowl_1_excited", "There is something in this pitch for the bowlers! Pace, bounce and carry, and the batters will need to work hard!", "/_cdn/commentary/pr_bowl_1_excited.mp3"),
                CommentaryLine("pr_bowl_1_calm", "A tricky surface to start on. Runs will be hard to come by, and wickets will come in clusters.", "/_cdn/commentary/pr_bowl_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("pr_bowl_2_excited", "This one has some life in it! The quicker bowlers will be licking their lips!", "/_cdn/commentary/pr_bowl_2_excited.mp3"),
                CommentaryLine("pr_bowl_2_calm", "Batters need to be patient and respect the new ball. Once they get set, there are still runs to be had.", "/_cdn/commentary/pr_bowl_2_calm.mp3")
            )
        ),
        CommentaryCategory.PITCH_BALANCED to listOf(
            CommentaryPair(
                CommentaryLine("pr_bal_1_excited", "A fair pitch for both bat and ball. That makes for a proper contest!", "/_cdn/commentary/pr_bal_1_excited.mp3"),
                CommentaryLine("pr_bal_1_calm", "Bowlers will get something early, and batters will enjoy it once they are in. Good cricket will be rewarded.", "/_cdn/commentary/pr_bal_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("pr_bal_2_excited", "Nothing too extreme about this one. It should be a real test of skill!", "/_cdn/commentary/pr_bal_2_excited.mp3"),
                CommentaryLine("pr_bal_2_calm", "An even surface like this rewards the side that adapts quickest.", "/_cdn/commentary/pr_bal_2_calm.mp3")
            )
        ),
        CommentaryCategory.PITCH_DUSTY to listOf(
            CommentaryPair(
                CommentaryLine("pr_dust_1_excited", "Dry, dusty and cracking in places! The spinners are going to love this one!", "/_cdn/commentary/pr_dust_1_excited.mp3"),
                CommentaryLine("pr_dust_1_calm", "The pitch will slow down and turn more as the game goes on, so batting last could be hard work.", "/_cdn/commentary/pr_dust_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("pr_dust_2_excited", "Look at that surface! It is a dust bowl, and the turners will be right in the game!", "/_cdn/commentary/pr_dust_2_excited.mp3"),
                CommentaryLine("pr_dust_2_calm", "Strokeplay will not be easy once the ball starts gripping. Spin and patience will decide this match.", "/_cdn/commentary/pr_dust_2_calm.mp3")
            )
        ),
        CommentaryCategory.PITCH_GREEN to listOf(
            CommentaryPair(
                CommentaryLine("pr_green_1_excited", "There is a lovely covering of grass on this pitch! The seamers will be rubbing their hands!", "/_cdn/commentary/pr_green_1_excited.mp3"),
                CommentaryLine("pr_green_1_calm", "Early movement off the seam is likely, so the first hour or so will be tricky. It should ease up later.", "/_cdn/commentary/pr_green_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("pr_green_2_excited", "Green and juicy! The new ball could do plenty here!", "/_cdn/commentary/pr_green_2_excited.mp3"),
                CommentaryLine("pr_green_2_calm", "Batters will need to see off the new ball. Those who survive will find the pitch gets better to bat on.", "/_cdn/commentary/pr_green_2_calm.mp3")
            )
        ),
        CommentaryCategory.BOUNDARY_SMALL to listOf(
            CommentaryPair(
                CommentaryLine("pr_bsmall_1_excited", "And the boundaries here are short! Mishits could still clear the rope!", "/_cdn/commentary/pr_bsmall_1_excited.mp3"),
                CommentaryLine("pr_bsmall_1_calm", "Bowlers will need to be extra careful with their lengths on a ground this size.", "/_cdn/commentary/pr_bsmall_1_calm.mp3")
            )
        ),
        CommentaryCategory.BOUNDARY_MEDIUM to listOf(
            CommentaryPair(
                CommentaryLine("pr_bmed_1_excited", "The boundaries are of a decent, standard size, so fours and sixes will have to be earned!", "/_cdn/commentary/pr_bmed_1_excited.mp3"),
                CommentaryLine("pr_bmed_1_calm", "A fair ground. Good hitting will be rewarded, and good bowling will be too.", "/_cdn/commentary/pr_bmed_1_calm.mp3")
            )
        ),
        CommentaryCategory.BOUNDARY_LARGE to listOf(
            CommentaryPair(
                CommentaryLine("pr_blarge_1_excited", "A big ground out here! There is plenty of room in the outfield!", "/_cdn/commentary/pr_blarge_1_excited.mp3"),
                CommentaryLine("pr_blarge_1_calm", "Running between the wickets will be important, and the twos will come easily.", "/_cdn/commentary/pr_blarge_1_calm.mp3")
            )
        ),
        CommentaryCategory.DEW_HEAVY to listOf(
            CommentaryPair(
                CommentaryLine("pr_dewh_1_excited", "Dew is expected here later in the day! That could make the ball slippery for the bowlers!", "/_cdn/commentary/pr_dewh_1_excited.mp3"),
                CommentaryLine("pr_dewh_1_calm", "That is a big factor for the toss. Chasing under the dew is usually easier.", "/_cdn/commentary/pr_dewh_1_calm.mp3")
            )
        ),
        CommentaryCategory.DEW_LIGHT to listOf(
            CommentaryPair(
                CommentaryLine("pr_dewl_1_excited", "There is little dew expected here, so the ball should stay dry!", "/_cdn/commentary/pr_dewl_1_excited.mp3"),
                CommentaryLine("pr_dewl_1_calm", "Both teams will be able to grip the ball, so the toss will not be a big issue.", "/_cdn/commentary/pr_dewl_1_calm.mp3")
            )
        ),
        CommentaryCategory.WEATHER_CLEAR to listOf(
            CommentaryPair(
                CommentaryLine("pr_clear_1_excited", "And what a day for cricket! Clear skies and plenty of sun!", "/_cdn/commentary/pr_clear_1_excited.mp3"),
                CommentaryLine("pr_clear_1_calm", "No cloud cover to help the swing, and no rain to worry about.", "/_cdn/commentary/pr_clear_1_calm.mp3")
            )
        ),
        CommentaryCategory.WEATHER_PARTLY_CLOUDY to listOf(
            CommentaryPair(
                CommentaryLine("pr_pcloud_1_excited", "A few clouds around, but nothing to worry about!", "/_cdn/commentary/pr_pcloud_1_excited.mp3"),
                CommentaryLine("pr_pcloud_1_calm", "They could help the bowlers a little with swing early on.", "/_cdn/commentary/pr_pcloud_1_calm.mp3")
            )
        ),
        CommentaryCategory.WEATHER_OVERCAST to listOf(
            CommentaryPair(
                CommentaryLine("pr_over_1_excited", "Overcast skies above us! The swing bowlers will love this!", "/_cdn/commentary/pr_over_1_excited.mp3"),
                CommentaryLine("pr_over_1_calm", "The ball is likely to move around in the air, so the new ball could be a handful.", "/_cdn/commentary/pr_over_1_calm.mp3")
            )
        ),
        CommentaryCategory.WEATHER_HUMID to listOf(
            CommentaryPair(
                CommentaryLine("pr_humid_1_excited", "It is hot and sticky out here! Players will need plenty of water!", "/_cdn/commentary/pr_humid_1_excited.mp3"),
                CommentaryLine("pr_humid_1_calm", "Humid air helps the ball swing, and the fielders will tire quickly.", "/_cdn/commentary/pr_humid_1_calm.mp3")
            )
        ),
        CommentaryCategory.WEATHER_LIGHT_RAIN to listOf(
            CommentaryPair(
                CommentaryLine("pr_rain_1_excited", "There is a threat of rain in the air today! We might see some interruptions!", "/_cdn/commentary/pr_rain_1_excited.mp3"),
                CommentaryLine("pr_rain_1_calm", "If the weather does close in, a revised target could decide this game.", "/_cdn/commentary/pr_rain_1_calm.mp3")
            )
        ),
        CommentaryCategory.ADVICE_BAT to listOf(
            CommentaryPair(
                CommentaryLine("pr_advbat_1_excited", "So, what would I do at the toss? I would bat first and put runs on the board!", "/_cdn/commentary/pr_advbat_1_excited.mp3"),
                CommentaryLine("pr_advbat_1_calm", "I agree. The conditions favor setting a total and putting pressure on the chasing side.", "/_cdn/commentary/pr_advbat_1_calm.mp3")
            )
        ),
        CommentaryCategory.ADVICE_BOWL to listOf(
            CommentaryPair(
                CommentaryLine("pr_advbowl_1_excited", "My advice at the toss: bowl first and make the most of these conditions!", "/_cdn/commentary/pr_advbowl_1_excited.mp3"),
                CommentaryLine("pr_advbowl_1_calm", "Yes, the early conditions favor the bowlers, and the chase should get easier later.", "/_cdn/commentary/pr_advbowl_1_calm.mp3")
            )
        ),
        CommentaryCategory.ADVICE_EITHER to listOf(
            CommentaryPair(
                CommentaryLine("pr_adveither_1_excited", "It is a tough call at the toss today! Either decision could work!", "/_cdn/commentary/pr_adveither_1_excited.mp3"),
                CommentaryLine("pr_adveither_1_calm", "Nothing in the conditions clearly favors one side. It all comes down to the captain's instinct.", "/_cdn/commentary/pr_adveither_1_calm.mp3")
            )
        ),
        CommentaryCategory.MAIDEN_OVER to listOf(
            CommentaryPair(
                CommentaryLine("maiden_1_excited", "A maiden over! Six balls, not a single run off it!", "/_cdn/commentary/maiden_1_excited.mp3"),
                CommentaryLine("maiden_1_calm", "Outstanding, that is as good a spell as you will see.", "/_cdn/commentary/maiden_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("maiden_2_excited", "Maiden over, and the pressure is enormous now!", "/_cdn/commentary/maiden_2_excited.mp3"),
                CommentaryLine("maiden_2_calm", "Six dots in a row, he has the batter guessing every ball.", "/_cdn/commentary/maiden_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("maiden_3_excited", "That is a maiden, and the crowd knows how good that was!", "/_cdn/commentary/maiden_3_excited.mp3"),
                CommentaryLine("maiden_3_calm", "Real discipline, he did not give him a single loose ball.", "/_cdn/commentary/maiden_3_calm.mp3")
            )
        ),
        CommentaryCategory.NEW_BATTER to listOf(
            CommentaryPair(
                CommentaryLine("newbatter_1_excited", "New man in, and he is taking his time to get going.", "/_cdn/commentary/newbatter_1_excited.mp3"),
                CommentaryLine("newbatter_1_calm", "Sensible, he needs to watch a few before he plays a shot.", "/_cdn/commentary/newbatter_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("newbatter_2_excited", "First ball for the new batter, and he leaves it alone.", "/_cdn/commentary/newbatter_2_excited.mp3"),
                CommentaryLine("newbatter_2_calm", "Good judgment, no need to chase anything early.", "/_cdn/commentary/newbatter_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("newbatter_3_excited", "The new batter is in, and the bowler is right at him!", "/_cdn/commentary/newbatter_3_excited.mp3"),
                CommentaryLine("newbatter_3_calm", "He will be tested straight away, that is the game.", "/_cdn/commentary/newbatter_3_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("newbatter_4_excited", "New batter at the crease, and he gets off the mark first ball!", "/_cdn/commentary/newbatter_4_excited.mp3"),
                CommentaryLine("newbatter_4_calm", "That will settle him, nothing worse than a long wait for a run.", "/_cdn/commentary/newbatter_4_calm.mp3")
            )
        ),
        CommentaryCategory.FREE_HIT to listOf(
            CommentaryPair(
                CommentaryLine("freehit_1_excited", "Free hit coming up, and he is going to have a swing!", "/_cdn/commentary/freehit_1_excited.mp3"),
                CommentaryLine("freehit_1_calm", "Why not, there is no wicket to lose on this ball.", "/_cdn/commentary/freehit_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("freehit_2_excited", "Free hit! He swings hard and misses, no harm done.", "/_cdn/commentary/freehit_2_excited.mp3"),
                CommentaryLine("freehit_2_calm", "Exactly, a free swing and nothing given away.", "/_cdn/commentary/freehit_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("freehit_3_excited", "Free hit, and he finds the gap for a couple!", "/_cdn/commentary/freehit_3_excited.mp3"),
                CommentaryLine("freehit_3_calm", "Good use of it, two runs with no risk.", "/_cdn/commentary/freehit_3_calm.mp3")
            )
        ),
        CommentaryCategory.POWERPLAY_END to listOf(
            CommentaryPair(
                CommentaryLine("powerplay_end_1_excited", "That is the end of the powerplay, and the field goes back.", "/_cdn/commentary/powerplay_end_1_excited.mp3"),
                CommentaryLine("powerplay_end_1_calm", "Now the hard work starts, the gaps are harder to find.", "/_cdn/commentary/powerplay_end_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("powerplay_end_2_excited", "Powerplay done, and they have made a solid start.", "/_cdn/commentary/powerplay_end_2_excited.mp3"),
                CommentaryLine("powerplay_end_2_calm", "A good platform, they will want to build on it.", "/_cdn/commentary/powerplay_end_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("powerplay_end_3_excited", "End of the powerplay, and the spinners will fancy this.", "/_cdn/commentary/powerplay_end_3_excited.mp3"),
                CommentaryLine("powerplay_end_3_calm", "The ball is turning, this is the interesting part.", "/_cdn/commentary/powerplay_end_3_calm.mp3")
            )
        ),
        CommentaryCategory.DEATH_OVERS to listOf(
            CommentaryPair(
                CommentaryLine("deathovers_1_excited", "Into the death overs now, and the field is all the way back.", "/_cdn/commentary/deathovers_1_excited.mp3"),
                CommentaryLine("deathovers_1_calm", "This is where the game is won and lost.", "/_cdn/commentary/deathovers_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("deathovers_2_excited", "Death overs, and the big hitting has to start now.", "/_cdn/commentary/deathovers_2_excited.mp3"),
                CommentaryLine("deathovers_2_calm", "They will be looking for ten an over from here.", "/_cdn/commentary/deathovers_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("deathovers_3_excited", "Last few overs coming up, and the pressure is on the bowlers.", "/_cdn/commentary/deathovers_3_excited.mp3"),
                CommentaryLine("deathovers_3_calm", "He has to hold his nerve, the batter is set.", "/_cdn/commentary/deathovers_3_calm.mp3")
            )
        ),
        CommentaryCategory.CHASE_PRESSURE to listOf(
            CommentaryPair(
                CommentaryLine("chase_1_excited", "The run rate is climbing, they need boundaries now!", "/_cdn/commentary/chase_1_excited.mp3"),
                CommentaryLine("chase_1_calm", "It is getting away from them, someone has to take charge.", "/_cdn/commentary/chase_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("chase_2_excited", "Required rate up over ten, and the field is spread.", "/_cdn/commentary/chase_2_excited.mp3"),
                CommentaryLine("chase_2_calm", "They have to find the gaps, twos will not do it now.", "/_cdn/commentary/chase_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("chase_3_excited", "The chase is on, and every dot ball hurts them!", "/_cdn/commentary/chase_3_excited.mp3"),
                CommentaryLine("chase_3_calm", "Exactly, they cannot afford to let the rate climb.", "/_cdn/commentary/chase_3_calm.mp3")
            )
        ),
        CommentaryCategory.CLOSE_FINISH to listOf(
            CommentaryPair(
                CommentaryLine("closefinish_1_excited", "Last over, and this one is going right to the wire!", "/_cdn/commentary/closefinish_1_excited.mp3"),
                CommentaryLine("closefinish_1_calm", "You can feel it, nobody is sitting down out there.", "/_cdn/commentary/closefinish_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("closefinish_2_excited", "A few runs needed, and the field is in tight!", "/_cdn/commentary/closefinish_2_excited.mp3"),
                CommentaryLine("closefinish_2_calm", "Every ball matters now, one mistake decides it.", "/_cdn/commentary/closefinish_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("closefinish_3_excited", "It has come down to the last few balls, what a finish!", "/_cdn/commentary/closefinish_3_excited.mp3"),
                CommentaryLine("closefinish_3_calm", "This is what they play for, pure nerve now.", "/_cdn/commentary/closefinish_3_calm.mp3")
            )
        ),
        CommentaryCategory.INNINGS_START to listOf(
            CommentaryPair(
                CommentaryLine("inningsstart_1_excited", "And we are under way here!", "/_cdn/commentary/inningsstart_1_excited.mp3"),
                CommentaryLine("inningsstart_1_calm", "The crowd has settled, and the players are ready for this one.", "/_cdn/commentary/inningsstart_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("inningsstart_2_excited", "First ball coming up, and the ground is full!", "/_cdn/commentary/inningsstart_2_excited.mp3"),
                CommentaryLine("inningsstart_2_calm", "A big occasion, and the players know it.", "/_cdn/commentary/inningsstart_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("inningsstart_3_excited", "Here we go, the match is on!", "/_cdn/commentary/inningsstart_3_excited.mp3"),
                CommentaryLine("inningsstart_3_calm", "Everything to play for from the very first ball.", "/_cdn/commentary/inningsstart_3_calm.mp3")
            )
        ),
        CommentaryCategory.CHASE_ON to listOf(
            CommentaryPair(
                CommentaryLine("chaseon_1_excited", "The chase is on, and the field is spread!", "/_cdn/commentary/chaseon_1_excited.mp3"),
                CommentaryLine("chaseon_1_calm", "They know exactly what is needed, and they will go about it their own way.", "/_cdn/commentary/chaseon_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("chaseon_2_excited", "Second innings, and the target is set!", "/_cdn/commentary/chaseon_2_excited.mp3"),
                CommentaryLine("chaseon_2_calm", "Now it is only about how they get there.", "/_cdn/commentary/chaseon_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("chaseon_3_excited", "The reply begins, and the crowd is up for it!", "/_cdn/commentary/chaseon_3_excited.mp3"),
                CommentaryLine("chaseon_3_calm", "Every run counts from here.", "/_cdn/commentary/chaseon_3_calm.mp3")
            )
        ),
        CommentaryCategory.TEAM_50 to listOf(
            CommentaryPair(
                CommentaryLine("team50_1_excited", "That is the fifty up for the team!", "/_cdn/commentary/team50_1_excited.mp3"),
                CommentaryLine("team50_1_calm", "A solid platform, and something to build on.", "/_cdn/commentary/team50_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("team50_2_excited", "Fifty on the board, and they are moving!", "/_cdn/commentary/team50_2_excited.mp3"),
                CommentaryLine("team50_2_calm", "The rate is healthy, and the captain will be pleased.", "/_cdn/commentary/team50_2_calm.mp3")
            )
        ),
        CommentaryCategory.TEAM_100 to listOf(
            CommentaryPair(
                CommentaryLine("team100_1_excited", "That is the hundred up!", "/_cdn/commentary/team100_1_excited.mp3"),
                CommentaryLine("team100_1_calm", "A good total from here, if they kick on.", "/_cdn/commentary/team100_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("team100_2_excited", "One hundred on the board!", "/_cdn/commentary/team100_2_excited.mp3"),
                CommentaryLine("team100_2_calm", "The platform is there for a big finish.", "/_cdn/commentary/team100_2_calm.mp3")
            )
        ),
        CommentaryCategory.WICKET_MAIDEN to listOf(
            CommentaryPair(
                CommentaryLine("wicketmaiden_1_excited", "A wicket and not a run off the over!", "/_cdn/commentary/wicketmaiden_1_excited.mp3"),
                CommentaryLine("wicketmaiden_1_calm", "That is as good an over as you will see.", "/_cdn/commentary/wicketmaiden_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicketmaiden_2_excited", "A wicket maiden! Nothing given, everything taken!", "/_cdn/commentary/wicketmaiden_2_excited.mp3"),
                CommentaryLine("wicketmaiden_2_calm", "He has the batters guessing out there.", "/_cdn/commentary/wicketmaiden_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("wicketmaiden_3_excited", "A wicket, and six dots to go with it!", "/_cdn/commentary/wicketmaiden_3_excited.mp3"),
                CommentaryLine("wicketmaiden_3_calm", "Pressure like that changes a match.", "/_cdn/commentary/wicketmaiden_3_calm.mp3")
            )
        ),
        CommentaryCategory.NEW_BOWLER to listOf(
            CommentaryPair(
                CommentaryLine("newbowler_1_excited", "A change of bowling, and here comes a fresh one!", "/_cdn/commentary/newbowler_1_excited.mp3"),
                CommentaryLine("newbowler_1_calm", "A good time to change it, this partnership needs breaking.", "/_cdn/commentary/newbowler_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("newbowler_2_excited", "New bowler into the attack!", "/_cdn/commentary/newbowler_2_excited.mp3"),
                CommentaryLine("newbowler_2_calm", "A different angle, and a different challenge for the batter.", "/_cdn/commentary/newbowler_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("newbowler_3_excited", "He hands the ball to a new man!", "/_cdn/commentary/newbowler_3_excited.mp3"),
                CommentaryLine("newbowler_3_calm", "Let us see what he has got today.", "/_cdn/commentary/newbowler_3_calm.mp3")
            )
        ),
        CommentaryCategory.NO_REVIEWS to listOf(
            CommentaryPair(
                CommentaryLine("noreviews_1_excited", "And there are no reviews left!", "/_cdn/commentary/noreviews_1_excited.mp3"),
                CommentaryLine("noreviews_1_calm", "They will have to take the umpire at his word from here.", "/_cdn/commentary/noreviews_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("noreviews_2_excited", "That is the last review gone!", "/_cdn/commentary/noreviews_2_excited.mp3"),
                CommentaryLine("noreviews_2_calm", "No more second chances in this innings.", "/_cdn/commentary/noreviews_2_calm.mp3")
            )
        ),
        CommentaryCategory.PLAYER_OF_MATCH to listOf(
            CommentaryPair(
                CommentaryLine("potm_1_excited", "And the Player of the Match is named!", "/_cdn/commentary/potm_1_excited.mp3"),
                CommentaryLine("potm_1_calm", "Nobody in this ground will argue with that.", "/_cdn/commentary/potm_1_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("potm_2_excited", "Player of the Match, and it is thoroughly deserved!", "/_cdn/commentary/potm_2_excited.mp3"),
                CommentaryLine("potm_2_calm", "He has been the difference between the two sides.", "/_cdn/commentary/potm_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("potm_3_excited", "The award goes to the man who made it count!", "/_cdn/commentary/potm_3_excited.mp3"),
                CommentaryLine("potm_3_calm", "A performance to remember.", "/_cdn/commentary/potm_3_calm.mp3")
            )
        ),
        // Patch 512: the box reacting to a career sledge. Two pairs, so the co-commentator varies and the lead line repeats, which is what a box
        // does: the lead calls the moment and the man beside him adds the colour. The words are Gurshan's approved lines of 19 December, recorded
        // in the pack's own two voices; the clips arrive through tools/commentary_overrides, and until a Fetch audio run packs them patch 411's
        // rule says the words in the phone's voice rather than nothing.
        CommentaryCategory.SLEDGE_REACTION to listOf(
            CommentaryPair(
                CommentaryLine("sledge_1_excited", "And there is a word from the fielder for the batter.", "/_cdn/commentary/sledge_1_excited.mp3"),
                CommentaryLine("sledge_2_calm", "The stump mic has picked that up. He has had a go.", "/_cdn/commentary/sledge_2_calm.mp3")
            ),
            CommentaryPair(
                CommentaryLine("sledge_1_excited", "And there is a word from the fielder for the batter.", "/_cdn/commentary/sledge_1_excited.mp3"),
                CommentaryLine("sledge_3_calm", "Not much love lost out there, and you can hear it.", "/_cdn/commentary/sledge_3_calm.mp3")
            )
        )
    )

    /**
     * Patch 457: the title each star player is called by, as a two-line exchange in the same shape as every other family, keyed by the name the roster uses.
     *
     * The lead commentator calls the title and the co-commentator answers, because that is what the rest of the library does and a lone shout over a fanfare reads as a
     * sound effect rather than as two men in a box. They are not in LIBRARY, which is one list per category, because these are one pair per player: pickCommentaryPair
     * never deals them and MatchAudioDirector plays the pair for the man making his entrance.
     *
     * Twelve are the players' own titles. Ten were invented on Gurshan's instruction (2026-12-15) that every 90-plus player is announced, for players with no
     * established one: The Metronome, Lightning Left, The Game Changer, The Express, The Craftsman, The Rocket, The Hunter, The Bullet, The Destroyer, The Gentleman,
     * The Magician. King is Kohli's at his own request, against the objection that he asked people not to call him that in 2024; it is recorded here so nobody
     * re-opens it by accident.
     *
     * Josh Hazlewood is deliberately absent. His title is Hoff, and three recordings of it came back as "half" in every voice tried, so on Gurshan's instruction
     * (2026-12-15) he keeps the fanfare alone rather than being announced with a word nobody can understand. See NO_TITLE below, which is what the test reads.
     *
     * The calm line's text is the words as delivered, taken from the clip itself rather than from a script, so it is what the phone says if that clip is ever missing.
     */
    val TITLES: Map<String, CommentaryPair> = mapOf(
        "Anrich Nortje" to CommentaryPair(
            CommentaryLine("title_nortje_excited", "The Bullet!", "/_cdn/commentary/title_nortje_excited.mp3"),
            CommentaryLine("title_nortje_calm", "That is as quick as it gets.", "/_cdn/commentary/title_nortje_calm.mp3")
        ),
        "Babar Azam" to CommentaryPair(
            CommentaryLine("title_bobby_excited", "Bobby!", "/_cdn/commentary/title_bobby_excited.mp3"),
            CommentaryLine("title_bobby_calm", "Silk. Right from the first ball.", "/_cdn/commentary/title_bobby_calm.mp3")
        ),
        "Heinrich Klaasen" to CommentaryPair(
            CommentaryLine("title_klaasen_excited", "The Destroyer!", "/_cdn/commentary/title_klaasen_excited.mp3"),
            CommentaryLine("title_klaasen_calm", "Spinners do not like seeing him walk out.", "/_cdn/commentary/title_klaasen_calm.mp3")
        ),
        "Jasprit Bumrah" to CommentaryPair(
            CommentaryLine("title_boom_excited", "Boom!", "/_cdn/commentary/title_boom_excited.mp3"),
            CommentaryLine("title_boom_calm", "Nobody has an answer to that action.", "/_cdn/commentary/title_boom_calm.mp3")
        ),
        "Joe Root" to CommentaryPair(
            CommentaryLine("title_root_excited", "The Craftsman!", "/_cdn/commentary/title_root_excited.mp3"),
            CommentaryLine("title_root_calm", "Watch the hands. Watch the patience.", "/_cdn/commentary/title_root_calm.mp3")
        ),
        "Jofra Archer" to CommentaryPair(
            CommentaryLine("title_archer_excited", "The Express!", "/_cdn/commentary/title_archer_excited.mp3"),
            CommentaryLine("title_archer_calm", "Nothing gentle about this one.", "/_cdn/commentary/title_archer_calm.mp3")
        ),
        "Jos Buttler" to CommentaryPair(
            CommentaryLine("title_buttler_excited", "The Game Changer!", "/_cdn/commentary/title_buttler_excited.mp3"),
            CommentaryLine("title_buttler_calm", "He can take this away from you in ten minutes.", "/_cdn/commentary/title_buttler_calm.mp3")
        ),
        "Kagiso Rabada" to CommentaryPair(
            CommentaryLine("title_kg_excited", "KG!", "/_cdn/commentary/title_kg_excited.mp3"),
            CommentaryLine("title_kg_calm", "The whole stadium feels that run up.", "/_cdn/commentary/title_kg_calm.mp3")
        ),
        "Kane Williamson" to CommentaryPair(
            CommentaryLine("title_williamson_excited", "The Gentleman!", "/_cdn/commentary/title_williamson_excited.mp3"),
            CommentaryLine("title_williamson_calm", "Then he takes you apart without saying a word.", "/_cdn/commentary/title_williamson_calm.mp3")
        ),
        "Mark Wood" to CommentaryPair(
            CommentaryLine("title_wood_excited", "The Rocket!", "/_cdn/commentary/title_wood_excited.mp3"),
            CommentaryLine("title_wood_calm", "Pure pace, and he knows it.", "/_cdn/commentary/title_wood_calm.mp3")
        ),
        "Mitchell Starc" to CommentaryPair(
            CommentaryLine("title_starc_excited", "Lightning Left!", "/_cdn/commentary/title_starc_excited.mp3"),
            CommentaryLine("title_starc_calm", "That angle from over the wicket is brutal.", "/_cdn/commentary/title_starc_calm.mp3")
        ),
        "Pat Cummins" to CommentaryPair(
            CommentaryLine("title_cummins_excited", "The Metronome!", "/_cdn/commentary/title_cummins_excited.mp3"),
            CommentaryLine("title_cummins_calm", "Same length, same line, over after over.", "/_cdn/commentary/title_cummins_calm.mp3")
        ),
        "Quinton de Kock" to CommentaryPair(
            CommentaryLine("title_quinny_excited", "Quinny!", "/_cdn/commentary/title_quinny_excited.mp3"),
            CommentaryLine("title_quinny_calm", "Left hand, and he starts fast.", "/_cdn/commentary/title_quinny_calm.mp3")
        ),
        "Rashid Khan" to CommentaryPair(
            CommentaryLine("title_rashid_excited", "The Magician!", "/_cdn/commentary/title_rashid_excited.mp3"),
            CommentaryLine("title_rashid_calm", "You cannot pick him out of the hand.", "/_cdn/commentary/title_rashid_calm.mp3")
        ),
        "Rohit Sharma" to CommentaryPair(
            CommentaryLine("title_hitman_excited", "The Hitman!", "/_cdn/commentary/title_hitman_excited.mp3"),
            CommentaryLine("title_hitman_calm", "The crowd is on its feet before he has faced a ball.", "/_cdn/commentary/title_hitman_calm.mp3")
        ),
        "Shaheen Afridi" to CommentaryPair(
            CommentaryLine("title_shaheen_excited", "The Hunter!", "/_cdn/commentary/title_shaheen_excited.mp3"),
            CommentaryLine("title_shaheen_calm", "New ball in hand, and he can smell it.", "/_cdn/commentary/title_shaheen_calm.mp3")
        ),
        "Shubman Gill" to CommentaryPair(
            CommentaryLine("title_prince_excited", "Prince!", "/_cdn/commentary/title_prince_excited.mp3"),
            CommentaryLine("title_prince_calm", "Everything about that cover drive says class.", "/_cdn/commentary/title_prince_calm.mp3")
        ),
        "Steve Smith" to CommentaryPair(
            CommentaryLine("title_smudge_excited", "Smudge!", "/_cdn/commentary/title_smudge_excited.mp3"),
            CommentaryLine("title_smudge_calm", "Never in a hurry. Always in control.", "/_cdn/commentary/title_smudge_calm.mp3")
        ),
        "Suryakumar Yadav" to CommentaryPair(
            CommentaryLine("title_sky_excited", "Sky!", "/_cdn/commentary/title_sky_excited.mp3"),
            CommentaryLine("title_sky_calm", "You never know where this one is going.", "/_cdn/commentary/title_sky_calm.mp3")
        ),
        "Travis Head" to CommentaryPair(
            CommentaryLine("title_heady_excited", "Heady!", "/_cdn/commentary/title_heady_excited.mp3"),
            CommentaryLine("title_heady_calm", "Straight into it from the very first ball.", "/_cdn/commentary/title_heady_calm.mp3")
        ),
        "Trent Boult" to CommentaryPair(
            CommentaryLine("title_boulty_excited", "Boulty!", "/_cdn/commentary/title_boulty_excited.mp3"),
            CommentaryLine("title_boulty_calm", "Swinging it both ways at the top.", "/_cdn/commentary/title_boulty_calm.mp3")
        ),
        "Virat Kohli" to CommentaryPair(
            CommentaryLine("title_king_excited", "King!", "/_cdn/commentary/title_king_excited.mp3"),
            CommentaryLine("title_king_calm", "Every single person in this ground is watching him.", "/_cdn/commentary/title_king_calm.mp3")
        )
    )

    /**
     * The players rated 90 or more who deliberately have no title, and why. Every name here is still a star the fanfare plays for; only the voice is missing, so a
     * person listening hears the horn and drum and no announcement rather than an announcement he cannot make out.
     */
    val NO_TITLE: Map<String, String> = mapOf(
        "Josh Hazlewood" to "his title, Hoff, was recorded three times and heard as half every time, so he is not announced"
    )

    /** The title for a player, by the name the roster uses, or null when the game has none for him. */
    fun titleFor(name: String): CommentaryPair? = TITLES[name]

    /**
     * Patch 458: the crowd's chant of a title, keyed by the title word itself.
     *
     * Six titles have a chant, because those are the six Gurshan approved a crowd recording of. A player whose title is not here is announced by his title line and
     * nothing more: there is no fallback to a name and no chant is invented for a title nobody has recorded.
     */
    val TITLE_CHANTS: Map<String, String> = mapOf(
        "King" to "chant_king.mp3",
        "Hitman" to "chant_hitman.mp3",
        "Prince" to "chant_prince.mp3",
        "Boom" to "chant_boom.mp3",
        "KG" to "chant_kg.mp3",
        "Sky" to "chant_sky.mp3"
    )

    /** The wordless roar for a milestone. It belongs to no player and to no title, so any player's milestone can play it. */
    const val MILESTONE_CELEBRATION_CLIP: String = "milestone_celebration.mp3"

    /**
     * Patch 462: one approved match music track: the piece that plays for an entrance and the piece that plays for a boundary.
     *
     * Gurshan picked three by ear on 2026-12-15 (A, D and E) and rejected the rest, and the game rotates through them so the same loop is not heard twice running.
     * All three are his own mixes, already blended into his crowd loop, so nothing in the pipeline levels, re-blends or normalises them: the balance inside the
     * file is the balance he approved, and the only thing the app decides is where the music sits against the crowd (SoundEngine.MATCH_MUSIC_GAIN for an entrance,
     * SoundEngine.BOUNDARY_MUSIC_GAIN for a four or a six). The names
     * deliberately avoid the _excited and _calm suffixes, which is what keeps them out of the commentary levelling pass in tools/fetch_audio.sh.
     */
    data class MatchMusicTrack(val name: String, val entranceClip: String, val boundaryClip: String)

    /** The rotation, in the order it plays: A, then D, then E. Three entries are what make "never the same track twice running" true.
     *
     * Adding a fourth is one line here and nothing else: SoundEngine cycles whatever this list holds.
     */
    val MUSIC_TRACKS: List<MatchMusicTrack> = listOf(
        MatchMusicTrack("A", "music_entrance_low.mp3", "music_celebration_low.mp3"),
        MatchMusicTrack("D", "music_entrance_d.mp3", "music_celebration_d.mp3"),
        MatchMusicTrack("E", "music_entrance_e.mp3", "music_celebration_e.mp3")
    )

    /**
     * The chant clip for a player, by the name the roster uses, or null when there is none.
     *
     * The word is read out of his title pair's lead line, which is how the two stay in step: a title is recorded, and its chant is added here under the same word.
     * The exclamation is stripped, so "King!" looks for "King" and finds it. A title like "The Bullet!" looks for "The Bullet" and finds nothing, which is correct.
     */
    fun chantFor(name: String): String? {
        // The roster's own spelling first, then the same name compared without case or doubled spaces: an online match sends the server's string for the striker,
        // which is the same person but not always the same characters. A name that still does not match returns null, so an unknown name is silent rather than wrong.
        val key = normalisedName(name)
        val title = titleFor(name) ?: TITLES.entries.firstOrNull { normalisedName(it.key) == key }?.value ?: return null
        // "The Hitman!" and "Hitman" are the same chant, so a leading "The" is dropped before the lookup. Only the leading one: "The Destroyer" keeps its noun.
        val word = title.excited.text.trim().trimEnd('!', '.', ',').trim()
        val bare = if (word.startsWith("The ", ignoreCase = true)) word.substring(4).trim() else word
        return TITLE_CHANTS[bare]
    }

    private fun normalisedName(name: String): String = name.trim().replace(Regex("\\s+"), " ").lowercase()

    /**
     * What each line asserts about the ball it is played over, keyed by its excited line's id.
     *
     * A pair with no entry here fits any ball in its category. An entry is a fact the ball itself
     * carries (its shot, a leave, an edge, the runs, whether the bowler spins) or a fact about the
     * over so far, so a line is only ever dealt over a ball it does not contradict. This is the
     * voice half of what patch 158 did for the text: the words now describe the ball that was bowled.
     */
    private val PAIR_FACTS: Map<String, (BallFacts) -> Boolean> = mapOf(
        // A dot is a dot, but a leave, a block, a swing and a miss and a drive at the fielder are not each other.
        "dot_1_excited" to { f -> !f.leftAlone && !f.defended() },
        "dot_4_excited" to { f -> f.leftAlone },
        "dot_5_excited" to { f -> f.overRunsBefore == 0 },
        "dot_6_excited" to { f -> f.defended() },
        "dot_7_excited" to { f -> f.swung() },
        "dot_8_excited" to { f -> f.drove() },

        // Singles and twos: where the ball went, and the shot that sent it there.
        "single_5_excited" to { f -> f.played(NamedShot.LEG_GLANCE_FLICK, NamedShot.PULL_SHOT) },
        "single_6_excited" to { f ->
            f.played(NamedShot.COVER_DRIVE, NamedShot.OFF_DRIVE, NamedShot.SQUARE_DRIVE, NamedShot.SHORT_PUNCH)
        },
        "single_7_excited" to { f ->
            f.played(
                NamedShot.COVER_DRIVE, NamedShot.OFF_DRIVE, NamedShot.SQUARE_DRIVE,
                NamedShot.SHORT_PUNCH, NamedShot.FORWARD_DEFENSE
            )
        },
        "single_8_excited" to { f ->
            f.played(
                NamedShot.LEG_GLANCE_FLICK, NamedShot.CUT_SHOT, NamedShot.LATE_CUT,
                NamedShot.UPPER_CUT, NamedShot.SCOOP_SHOT, NamedShot.REVERSE_SWEEP
            )
        },
        "two_4_excited" to { f -> f.drove() },
        "two_5_excited" to { f -> f.played(NamedShot.LEG_GLANCE_FLICK, NamedShot.ON_DRIVE, NamedShot.PULL_SHOT) },
        "two_7_excited" to { f ->
            f.played(
                NamedShot.LEG_GLANCE_FLICK, NamedShot.ON_DRIVE, NamedShot.PULL_SHOT,
                NamedShot.COVER_DRIVE, NamedShot.SWEEP_SHOT
            )
        },
        "two_8_excited" to { f ->
            f.played(NamedShot.CUT_SHOT, NamedShot.SQUARE_DRIVE, NamedShot.SHORT_PUNCH, NamedShot.UPPER_CUT)
        },

        // Fours and sixes: each of these says where the ball went and how it got there.
        "four_5_excited" to { f ->
            f.played(NamedShot.STRAIGHT_DRIVE, NamedShot.OFF_DRIVE, NamedShot.ON_DRIVE)
        },
        "four_6_excited" to { f ->
            f.played(NamedShot.COVER_DRIVE, NamedShot.OFF_DRIVE, NamedShot.SQUARE_DRIVE)
        },
        "four_7_excited" to { f ->
            f.played(NamedShot.OFF_DRIVE, NamedShot.COVER_DRIVE, NamedShot.STRAIGHT_DRIVE)
        },
        "four_8_excited" to { f ->
            f.played(NamedShot.LEG_GLANCE_FLICK, NamedShot.ON_DRIVE, NamedShot.PULL_SHOT, NamedShot.SWEEP_SHOT)
        },
        "four_9_excited" to { f ->
            f.played(NamedShot.CUT_SHOT, NamedShot.LATE_CUT, NamedShot.UPPER_CUT, NamedShot.SHORT_PUNCH)
        },
        "four_10_excited" to { f ->
            f.played(NamedShot.SWEEP_SHOT, NamedShot.REVERSE_SWEEP, NamedShot.SCOOP_SHOT)
        },
        "six_5_excited" to { f ->
            f.played(NamedShot.STRAIGHT_DRIVE, NamedShot.OFF_DRIVE, NamedShot.ON_DRIVE)
        },
        "six_6_excited" to { f -> f.played(NamedShot.PULL_SHOT) },
        "six_7_excited" to { f ->
            f.played(NamedShot.ON_DRIVE, NamedShot.STRAIGHT_DRIVE, NamedShot.HELICOPTER_SHOT)
        },
        "six_8_excited" to { f -> f.played(NamedShot.SWEEP_SHOT) },
        // "No respect for the spinner" is only true when a spinner is bowling it.
        "six_9_excited" to { f -> f.bowlerSpin },
        "six_10_excited" to { f -> f.played(NamedShot.HOOK_SHOT, NamedShot.PULL_SHOT, NamedShot.UPPER_CUT) },

        // The end of an over: how the six balls actually went. (over_8, "they take a drink out there",
        // is a drinks break, not an end of over, and has moved to DRINKS_START.)
        "over_3_excited" to { f -> f.overRuns in 0..4 || f.wicketInOver },
        "over_4_excited" to { f -> f.overRuns in 0..4 },
        "over_5_excited" to { f -> f.overRuns >= 8 },
        "over_7_excited" to { f -> f.overRuns >= 10 || f.wicketInOver },

        // The new man's first ball: "leaves it alone" and "off the mark first ball" are not each other.
        "newbatter_1_excited" to { f -> f.runs == 0 },
        "newbatter_2_excited" to { f -> f.leftAlone },
        "newbatter_4_excited" to { f -> f.runs > 0 },

        // A free hit: "swings hard and misses" and "finds the gap for a couple" describe the ball, not
        // the idea of a free hit. freehit_1 ("coming up... going to have a swing") belongs to the
        // delivery before the ball, which the umpire and the reveal already say, so it is not dealt here.
        "freehit_1_excited" to { _ -> false },
        "freehit_2_excited" to { f -> f.runs == 0 && !f.leftAlone },
        "freehit_3_excited" to { f -> f.runs in 1..3 },

        // The powerplay is over: "the ball is turning" only when a spinner is the one bowling it.
        "powerplay_end_3_excited" to { f -> f.bowlerSpin }
    )

    /**
     * Maps a ball outcome to the commentary category used for the AI
     * voice duo banter. Reads the exact same fields (dismissalType,
     * isEdge) that MatchEngine.generateCommentary() used to pick the
     * on-screen text, so the AI voice and the text always describe the
     * ball the same way.
     */
    fun categorizeBallOutcome(outcome: BallOutcome): CommentaryCategory {
        // Manual fielding: a dropped catch, a missed stumping or run out, a run saved. (Not wickets, whatever runs they score.)
        if (outcome.droppedCatch) return CommentaryCategory.DROPPED_CATCH
        when (outcome.fieldingEvent) {
            "missedStumping" -> return CommentaryCategory.STUMPING_MISSED
            "missedRunOut" -> return CommentaryCategory.RUN_OUT_MISSED
            "stopped" -> return CommentaryCategory.GOOD_STOP
        }
        if (outcome.isWicket) {
            if (outcome.dismissalType == DismissalType.RUN_OUT) return CommentaryCategory.WICKET_RUN_OUT
            // Patch 597: a stumping can come off a wide, and that is its own moment rather than the plain stumping.
            if (outcome.dismissalType == DismissalType.STUMPED) return if (outcome.isWide) {
                CommentaryCategory.WICKET_STUMPED_WIDE
            } else {
                CommentaryCategory.WICKET_STUMPED
            }
            if (outcome.dismissalType == DismissalType.CAUGHT_AND_BOWLED) return CommentaryCategory.WICKET_CAUGHT_AND_BOWLED
            if (outcome.dismissalType == DismissalType.BOWLED) return CommentaryCategory.WICKET_BOWLED
            if (outcome.dismissalType == DismissalType.LBW) return CommentaryCategory.WICKET_LBW
            // caught
            return if (outcome.isEdge == true) CommentaryCategory.WICKET_CAUGHT_EDGE else CommentaryCategory.WICKET_CAUGHT_OUTFIELD
        }
        // Patch 611: a wide's worth lives in extraRuns and nowhere else. Patch 601 books every wide at extraRuns 1, 2, 3
        // or 5 with runs and byes left at zero, so 597's test on byes and runs could never be true: every wide came out as
        // the plain one-run WIDE, and a five-wide played a recorded line saying "an extra run added to the total". Patch
        // 610 fixed the same mistake in the written entry; this is the fix for the voice.
        if (outcome.isWide) return when {
            outcome.extraRuns >= 5 -> CommentaryCategory.WIDE_FIVE
            outcome.extraRuns > 1 -> CommentaryCategory.WIDE_RUNS
            else -> CommentaryCategory.WIDE
        }
        if (outcome.isNoBall) return CommentaryCategory.NO_BALL
        if (outcome.byes > 0) return CommentaryCategory.BYE
        if (outcome.legByes > 0) return CommentaryCategory.LEG_BYE
        // Patch 612: the ball hit the pad. Patch 598 gave the written entry its own line for that moment, and the voice
        // kept calling it the dot ball it is by the rules, so the player read "hit on the pad, everybody goes up" and
        // heard a line about nothing happening. The test here is the written entry's own test, so the two cannot drift
        // apart; a wicket, a wide, a no-ball, a bye and a leg-bye all return above this and keep their own line.
        if (outcome.padHit && !outcome.isWicket && outcome.byes == 0 && outcome.legByes == 0) return CommentaryCategory.PAD_HIT
        if (outcome.runs == 6) return if (outcome.isEdge == true) CommentaryCategory.SIX_EDGE else CommentaryCategory.SIX_CLEAN
        if (outcome.runs == 4) return if (outcome.isEdge == true) CommentaryCategory.FOUR_EDGE else CommentaryCategory.FOUR_CLEAN
        if (outcome.runs == 5) return CommentaryCategory.FIVE
        if (outcome.runs == 3) return CommentaryCategory.THREE
        if (outcome.runs == 2) return CommentaryCategory.TWO
        if (outcome.runs == 1) return CommentaryCategory.SINGLE
        return CommentaryCategory.DOT
    }

    /**
     * The same answer as [categorizeBallOutcome], plus the second thing worth saying when the ball
     * was two things at once: a no ball the batter also scored off (patch 302).
     *
     * The no ball stays the headline, so nothing about how a no ball is called changes. What changes
     * is that the shot is no longer lost: the duo plays [BallCall.also] and then [BallCall.headline],
     * which is the order a commentator says them in, and it is the same pair of facts the text
     * commentary has always printed for that ball ("No ball! Starc oversteps. Six! ...").
     */
    fun categorizeBall(outcome: BallOutcome): BallCall {
        val headline = categorizeBallOutcome(outcome)
        // Runs off the bat (or run as byes) on a no ball are the batter's, not the umpire's, and are
        // said as well. Worked out with the no-ball flag cleared, because categorizeBallOutcome
        // answers "no ball" before it ever looks at the runs.
        val also = if (outcome.isNoBall && !outcome.isWicket &&
            (outcome.runs > 0 || outcome.byes > 0 || outcome.legByes > 0)
        ) {
            categorizeBallOutcome(outcome.copy(isNoBall = false))
        } else {
            null
        }
        return BallCall(headline, also?.takeIf { it != headline })
    }

    private val MILESTONE_THRESHOLDS: List<Pair<Int, CommentaryCategory>> = listOf(
        250 to CommentaryCategory.MILESTONE_250,
        200 to CommentaryCategory.MILESTONE_200,
        150 to CommentaryCategory.MILESTONE_150,
        100 to CommentaryCategory.MILESTONE_100,
        50 to CommentaryCategory.MILESTONE_50
    )

    /**
     * Given a batsman's runs total just before and just after a ball,
     * finds the highest milestone category crossed by that ball (if
     * any). Returns null if no milestone (50/100/150/200/250) was
     * crossed.
     */
    fun getMilestoneCrossed(prevRuns: Int, newRuns: Int): CommentaryCategory? {
        for ((threshold, category) in MILESTONE_THRESHOLDS) {
            if (prevRuns < threshold && newRuns >= threshold) return category
        }
        return null
    }

    private val PARTNERSHIP_MILESTONE_THRESHOLDS: List<Pair<Int, CommentaryCategory>> = listOf(
        200 to CommentaryCategory.PARTNERSHIP_200,
        150 to CommentaryCategory.PARTNERSHIP_150,
        100 to CommentaryCategory.PARTNERSHIP_100,
        50 to CommentaryCategory.PARTNERSHIP_50
    )

    /**
     * Given a partnership's total runs just before and just after a
     * ball, finds the highest partnership milestone crossed (if any).
     * Returns null if no milestone (50/100/150/200) was crossed.
     */
    fun getPartnershipMilestoneCrossed(prevRuns: Int, newRuns: Int): CommentaryCategory? {
        for ((threshold, category) in PARTNERSHIP_MILESTONE_THRESHOLDS) {
            if (prevRuns < threshold && newRuns >= threshold) return category
        }
        return null
    }

    private val BOWLER_WICKET_MILESTONE_THRESHOLDS: List<Pair<Int, CommentaryCategory>> = listOf(
        10 to CommentaryCategory.BOWLER_10_WICKETS,
        5 to CommentaryCategory.BOWLER_5_WICKETS,
        3 to CommentaryCategory.BOWLER_3_WICKETS
    )

    /**
     * Given a bowler's wicket count just before and just after a ball,
     * finds the highest wicket-haul milestone crossed (if any). Returns
     * null if no milestone (3/5/10) was crossed.
     */
    fun getBowlerWicketMilestoneCrossed(prevWickets: Int, newWickets: Int): CommentaryCategory? {
        for ((threshold, category) in BOWLER_WICKET_MILESTONE_THRESHOLDS) {
            if (prevWickets < threshold && newWickets >= threshold) return category
        }
        return null
    }

    /**
     * Given a bowler's current consecutive-wicket streak (after taking
     * a wicket on this ball), returns the matching commentary category:
     * 2 in a row means the next ball is a hat-trick ball, 3 in a row is
     * the hat-trick itself, 4 in a row is a double hat-trick. Returns
     * null for any other streak length.
     */
    fun getHatTrickCategory(streak: Int): CommentaryCategory? = when (streak) {
        2 -> CommentaryCategory.ON_HAT_TRICK
        3 -> CommentaryCategory.HAT_TRICK
        4 -> CommentaryCategory.DOUBLE_HAT_TRICK
        else -> null
    }

    /** False in a Test, where there is no free hit: a line that talks about one is not chosen (patch 149). Set by MatchAudioDirector for every ball. */
    @Volatile
    var freeHitsApply: Boolean = true

    /**
     * One bag of variant positions per category AND per pool, dealt out in a shuffled order and
     * refilled only when it runs dry, plus the position that played last so a fresh bag never opens
     * on it.
     */
    private val bags = HashMap<String, MutableList<Int>>()
    private val lastPlayed = HashMap<String, Int>()

    /**
     * Deal every variant in the category once before any of them plays again.
     *
     * This used to be a plain random draw with no memory of the ball before it, so with four
     * dot-ball pairs one dot ball in four played the same line as the one before it. That reads as
     * broken rather than as a small set: the ear hears the last thing it heard come back, not
     * variety. A bag per category makes four lines behave like four, and a new bag never opens on
     * the line that just played, so the same pair cannot land twice in a row across a refill.
     */
    fun getRandomCommentaryPair(category: CommentaryCategory): CommentaryPair =
        pickCommentaryPair(category, null)!!

    /**
     * The pair to play over a ball, or null when every line the category has would contradict it.
     *
     * [facts] is what the ball actually was (see [BallFacts]); null means "no filtering", which is
     * what the pitch report, the toss and the other moments that are not a delivery use. A category
     * with no entry in [PAIR_FACTS] never returns null: every one of its lines fits any ball.
     */
    fun pickCommentaryPair(category: CommentaryCategory, facts: BallFacts? = null): CommentaryPair? {
        val every = LIBRARY.getValue(category)
        var variants = if (freeHitsApply) every else every.filter {
            !it.excited.text.contains("free hit", ignoreCase = true) && !it.calm.text.contains("free hit", ignoreCase = true)
        }.ifEmpty { every }
        if (facts != null && !facts.unknown) {
            val fitting = variants.filter { PAIR_FACTS[it.excited.id]?.invoke(facts) ?: true }
            variants = if (fitting.isNotEmpty()) {
                fitting
            } else {
                // Nothing specific fits, so the lines that assert nothing still do. A category made
                // entirely of specific descriptions has nothing to say about this ball, and saying
                // nothing is right where describing a different ball is not.
                val neutral = variants.filter { PAIR_FACTS[it.excited.id] == null }
                if (neutral.isEmpty()) return null
                neutral
            }
        }
        return deal(category, variants)
    }

    /**
     * The bag is keyed by the pool it was dealt from, not just by the category: the pool now changes
     * from ball to ball (a leave's lines are not a drive's), and a bag dealt from one pool cannot be
     * used to index another.
     */
    private fun deal(category: CommentaryCategory, variants: List<CommentaryPair>): CommentaryPair {
        val key = category.name + "|" + variants.joinToString(",") { it.excited.id }
        val bag = bags.getOrPut(key) { mutableListOf() }
        if (bag.isEmpty()) {
            bag.addAll(variants.indices)
            bag.shuffle()
            val last = lastPlayed[key]
            if (variants.size > 1 && last != null && bag[0] == last) {
                val swap = 1 + Random.nextInt(bag.size - 1)
                val hold = bag[0]
                bag[0] = bag[swap]
                bag[swap] = hold
            }
        }
        val index = bag.removeAt(0)
        lastPlayed[key] = index
        return variants[index]
    }

    /**
     * Flat list of every commentary line in the library — used by the
     * web source's one-time audio generation script. Kept for parity;
     * an Android equivalent would use this the same way if it ever
     * needs to drive its own audio-asset generation/bundling pipeline.
     */
    fun getAllCommentaryLines(): List<CommentaryLineEntry> {
        val lines = mutableListOf<CommentaryLineEntry>()
        for (category in CommentaryCategory.values()) {
            for (pair in LIBRARY.getValue(category)) {
                lines.add(CommentaryLineEntry(pair.excited.id, pair.excited.text, CommentaryVoice.EXCITED))
                lines.add(CommentaryLineEntry(pair.calm.id, pair.calm.text, CommentaryVoice.CALM))
            }
        }
        return lines
    }
}
