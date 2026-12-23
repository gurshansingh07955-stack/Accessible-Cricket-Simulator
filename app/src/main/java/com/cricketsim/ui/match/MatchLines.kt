package com.cricketsim.ui.match

import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.BattingDecision
import com.cricketsim.logic.BattingSystem
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.InningsData
import com.cricketsim.logic.MatchEngine
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.PendingDismissal
import com.cricketsim.logic.StaminaSystem
import com.cricketsim.logic.SuperOver
import com.cricketsim.logic.Partnership
import java.util.Locale

/**
 * Every line of spoken match information, as plain strings, kept out of
 * the composables so the wording lives in one place and can be tested
 * without Compose. Wording follows the web app's match screen
 * (pages/match.tsx) and MatchScorecard, which were tuned with a real
 * screen-reader user — one short, self-contained sentence per line so
 * each is a single swipe stop.
 */

/** "Virat Kohli at long-on" / "MS Dhoni behind the stumps"; just the name when no place is known. */
private fun caughtByText(by: String, at: String?): String = if (at != null) "$by $at" else by

internal fun countOf(n: Int, singular: String, plural: String = singular + "s"): String =
    "$n ${if (n == 1) singular else plural}"

private fun formatDecimal(value: Double, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)

object MatchLines {

    fun strikerLine(state: MatchState): String {
        val striker = state.currentBatsmen.first
        val stats = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }
        return "Striker: ${striker.name}, ${countOf(stats?.runs ?: 0, "run")} off ${countOf(stats?.ballsFaced ?: 0, "ball")}." +
            staminaClause(StaminaSystem.batterStamina(state, striker))
    }

    fun nonStrikerLine(state: MatchState): String {
        val nonStriker = state.currentBatsmen.second
        val stats = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == nonStriker.id }
        return "Non-striker: ${nonStriker.name}, ${countOf(stats?.runs ?: 0, "run")} off ${countOf(stats?.ballsFaced ?: 0, "ball")}."
    }

    fun bowlerLine(state: MatchState): String {
        val bowler = state.currentBowler
        val stats = state.currentInningsData.bowlerStats.firstOrNull { it.playerId == bowler.id }
        val overs = "${stats?.overs ?: 0}.${stats?.balls ?: 0} overs"
        return "Bowler: ${bowler.name}, $overs, ${countOf(stats?.runsConceded ?: 0, "run")}, ${countOf(stats?.wickets ?: 0, "wicket")}." +
            staminaClause(StaminaSystem.bowlerStamina(state, bowler))
    }

    /**
     * Patch 569: how much a man has left, in the words a player already hears.
     *
     * This is the only place stamina is spoken, and it is deliberately the two lines that already exist: the striker line
     * and the bowler line are what the situation announcement reads out and what the match screen prints, so a man who
     * asks for the situation hears it and a man who never asks still sees it on the strip. Nothing new is added to the
     * delivery reveal and nothing is added to the scorecard.
     *
     * It says what he is, never why: "he is tiring" is a thing you can see from the boundary, and the reason (the spell,
     * the heat, the innings behind him) is the player's to work out. A fresh man says nothing at all, because a line
     * that always says something is noise.
     */
    internal fun staminaClause(stamina: Double): String {
        // Patch 589: the same forty and twenty-five the player was promised, read off the scale he is shown.
        val left = StaminaSystem.percent(stamina)
        return when {
            left <= 0 -> " He is running on empty."
            left <= 25 -> " He is running on empty, $left per cent."
            left <= 40 -> " He is tiring, $left per cent."
            else -> ""
        }
    }

    fun scoreLine(state: MatchState): String =
        "Score: ${state.score.runs} for ${state.score.wickets} in ${state.score.overs}.${state.score.balls} overs."

    fun currentRunRateLine(state: MatchState): String {
        val oversBowled = state.score.overs + state.score.balls / 6.0
        val rate = if (oversBowled > 0) state.score.runs / oversBowled else 0.0
        return "Current run rate: ${formatDecimal(rate, 2)} runs per over."
    }

    private data class Chase(val runsNeeded: Int, val ballsRemaining: Int, val requiredRunRate: Double)

    /**
     * Second innings only. Reads `state.oversLimit` (not a fixed
     * format-based total) so a rain-reduced match immediately shows the
     * revised requirement instead of one measured against the original
     * over count — the same reason the web does.
     */
    private fun chase(state: MatchState): Chase? {
        val target = state.target ?: return null
        if (state.currentInnings != (if (state.test != null) com.cricketsim.logic.TestMatch.inningsCount(state) else 2)) return null
        val runsNeeded = maxOf(target - state.score.runs, 0)
        val ballsBowled = state.score.overs * 6 + state.score.balls
        val ballsRemaining = if (state.test != null) com.cricketsim.logic.TestMatch.ballsLeft(state) else maxOf(state.oversLimit * 6 - ballsBowled, 0)
        val oversRemaining = ballsRemaining / 6.0
        val requiredRunRate = if (oversRemaining > 0) runsNeeded / oversRemaining else 0.0
        return Chase(runsNeeded, ballsRemaining, requiredRunRate)
    }

    fun runsNeededLine(state: MatchState): String? =
        chase(state)?.let { "${countOf(it.runsNeeded, "run")} needed off ${countOf(it.ballsRemaining, "ball")}." }

    fun requiredRunRateLine(state: MatchState): String? =
        chase(state)?.let { "Required run rate: ${formatDecimal(it.requiredRunRate, 2)} runs per over." }

    /**
     * The batting side's chance of winning, from MatchEngine's own
     * calculateWinProbability. Not on the web's match screen (it only uses
     * that number to drive the crowd-tension audio) — added here on request.
     * Patch 153: shown in BOTH innings of a limited-overs match and worked out
     * by WinProbability, a smooth estimate that changes with every ball (the
     * old figure was a chase-only table of five bands that moved in steps).
     * It names both teams, the batting side first.
     */
    fun winProbabilityLine(state: MatchState): String? {
        val percent = com.cricketsim.logic.WinProbability.percentForBatting(state) ?: return null
        return "Win probability: ${state.battingTeam.name} $percent percent, ${state.bowlingTeam.name} ${100 - percent} percent."
    }

    /** Under the win percentage in the first innings (patch 157): where the innings is heading, from the run rate so far and the wickets in hand. */
    fun projectedScoreLine(state: MatchState): String? {
        val projected = com.cricketsim.logic.WinProbability.projectedScore(state) ?: return null
        return "Projected score: about $projected, from the run rate so far and the wickets in hand."
    }

    fun targetLine(state: MatchState): String? {
        val target = state.target ?: return null
        return if (state.dlsRevised) "Target: $target (revised for rain)." else "Target: $target."
    }

    /** The wicket announcement, worded like the web's Wicket! dialog. */
    fun dismissalSummary(dismissal: PendingDismissal): String {
        val how = when (dismissal.dismissalType) {
            DismissalType.BOWLED -> "Bowled, bowled by ${dismissal.dismissedBy}."
            DismissalType.LBW -> "LBW, bowled by ${dismissal.dismissedBy}."
            DismissalType.RUN_OUT -> "Run out, with ${dismissal.dismissedBy} involved."
            DismissalType.STUMPED -> if (dismissal.caughtBy != null) "Stumped by ${dismissal.caughtBy}, bowled by ${dismissal.dismissedBy}." else "Stumped, bowled by ${dismissal.dismissedBy}."
            DismissalType.CAUGHT_AND_BOWLED -> "Caught and bowled by ${dismissal.dismissedBy}."
            else -> if (dismissal.caughtBy != null) {
                "Caught by ${caughtByText(dismissal.caughtBy ?: "", dismissal.caughtAt)}, bowled by ${dismissal.dismissedBy}."
            } else {
                "Caught, bowled by ${dismissal.dismissedBy}."
            }
        }
        return "${dismissal.playerName} is out for ${countOf(dismissal.runs, "run")} off " +
            "${countOf(dismissal.ballsFaced, "ball")}. $how"
    }

    /**
     * What just happened on a ball, worded like the web's
     * formatBallOutcomeText (minus its "Last ball:" prefix, which the
     * screen adds so older balls can reuse this text): the result and
     * commentary, how good the bowling was, and — for either side's
     * batting — the shot played and how well it was timed. The last two
     * are what let a batter learn from a ball.
     *
     * [swingNote] is the early/late feedback on the user's own swing
     * ("You swung early."), which used to be shown on a separate result
     * screen after the timing step and now lives here instead. It is
     * only ever supplied for the user's own batting, and is appended
     * right after the timing tier it explains. Null (an AI batter, or a
     * Perfect swing) adds nothing.
     */
    fun ballSummary(outcome: BallOutcome, decision: BattingDecision?, swingNote: String? = null, sixMetres: Int? = null, freeHitNext: Boolean = true): String {
        // Patch 225: the wording lives in logic/BallLines.kt now, because the server compiles the engine and not this file, and an online match has to say a ball the same way.
        return com.cricketsim.logic.BallLines.summary(outcome, decision, swingNote, sixMetres, freeHitNext)
    }

    /** Both innings' totals, for the match-result screen. */
    fun resultSummaryLines(state: MatchState): List<String> = listOfNotNull(
        com.cricketsim.logic.PlayerAwards.playerOfTheMatch(state)?.let {
            "Player of the match: ${it.name}, ${it.teamName}. ${it.summary}."
        },
    ) + (if (state.test != null) {
        com.cricketsim.logic.TestMatch.inningsSummaryLines(state)
    } else {
        listOfNotNull(
            state.firstInningsData?.let { "First innings: ${ScorecardLines.inningsHeader(it)}" },
            "Second innings: ${ScorecardLines.inningsHeader(state.currentInningsData)}"
        )
    }) + SuperOver.summaryLines(state)
}

/** Scorecard rows, one self-contained sentence each. */
object ScorecardLines {

    fun inningsHeader(innings: InningsData): String =
        "${innings.battingTeamName}, ${innings.totalRuns} for ${innings.totalWickets} in ${innings.totalOvers}.${innings.totalBalls} overs."

    internal fun dismissalPhrase(type: DismissalType?, by: String?, caughtBy: String? = null, caughtAt: String? = null): String = when (type) {
        DismissalType.BOWLED -> if (by != null) "bowled by $by" else "bowled"
        DismissalType.LBW -> if (by != null) "lbw, bowled by $by" else "lbw"
        DismissalType.CAUGHT -> when {
            caughtBy != null && by != null -> "caught by ${caughtByText(caughtBy, caughtAt)}, bowled by $by"
            by != null -> "caught, bowler $by"
            else -> "caught"
        }
        DismissalType.RUN_OUT -> if (by != null) "run out, $by" else "run out"
        DismissalType.STUMPED -> when {
            caughtBy != null && by != null -> "stumped by $caughtBy, bowled by $by"
            caughtBy != null -> "stumped by $caughtBy"
            by != null -> "stumped, bowled by $by"
            else -> "stumped"
        }
        DismissalType.CAUGHT_AND_BOWLED -> if (by != null) "caught and bowled by $by" else "caught and bowled"
        // Patch 594: the injury is carried in the same field the other dismissals use for the bowler, so the card reads
        // "retired hurt, with a hamstring strain" without a new field or a new screen.
        DismissalType.RETIRED_HURT -> if (by != null) "retired hurt, with $by" else "retired hurt"
        else -> "out"
    }

    /**
     * Patch 594: what the match says when a man goes off hurt, in one sentence, in the place dismissals are already
     * spoken. Null when nobody has retired in this innings, so nothing extra is said in an ordinary match.
     */
    fun retiredHurtLine(state: MatchState, playerId: String? = null): String? {
        // Patch 622: with an id it names that man, so a second man going off in one innings cannot be announced with the
        // first man's name; with none it behaves exactly as it did.
        val retired = state.currentInningsData.batsmanStats.firstOrNull {
            it.dismissalType == DismissalType.RETIRED_HURT && (playerId == null || it.playerId == playerId)
        } ?: return null
        val injury = retired.dismissedBy
        return if (injury != null) "${retired.playerName} has retired hurt, with $injury."
        else "${retired.playerName} has retired hurt."
    }

    /** A player's name with his job when he has one: "Babar Azam (captain and wicketkeeper)". */
    fun named(name: String, playerId: String, roles: Map<String, String>): String =
        roles[playerId]?.let { "$name ($it)" } ?: name

    fun battingRows(innings: InningsData, roles: Map<String, String> = emptyMap()): List<String> {
        val batters = innings.batsmanStats.map { stats ->
            val status = if (stats.isOut) dismissalPhrase(stats.dismissalType, stats.dismissedBy, stats.caughtBy, stats.caughtAt) else "not out"
            "${named(stats.playerName, stats.playerId, roles)}, $status, ${countOf(stats.runs, "run")} off ${countOf(stats.ballsFaced, "ball")}, " +
                "${countOf(stats.fours, "four")}, ${countOf(stats.sixes, "six", "sixes")}, " +
                "strike rate ${formatDecimal(stats.strikeRate, 1)}."
        }
        val extras = innings.extras
        val extrasRow = "Extras: ${extras.total}, ${countOf(extras.wides, "wide")}, ${countOf(extras.noBalls, "no ball")}" +
            (if (extras.byes > 0) ", ${countOf(extras.byes, "bye")}" else "") +
            (if (extras.legByes > 0) ", ${countOf(extras.legByes, "leg bye")}" else "") + "."
        val totalRow = "Total: ${innings.totalRuns} for ${innings.totalWickets} in ${innings.totalOvers}.${innings.totalBalls} overs."
        return batters + extrasRow + totalRow
    }

    fun bowlingRows(innings: InningsData, currentBowlerId: String?, roles: Map<String, String> = emptyMap()): List<String> =
        innings.bowlerStats.map { stats ->
            val marker = if (stats.playerId == currentBowlerId) " (currently bowling)" else ""
            "${named(stats.playerName, stats.playerId, roles)}$marker, ${stats.overs}.${stats.balls} overs, ${countOf(stats.maidens, "maiden")}, " +
                "${countOf(stats.runsConceded, "run")}, ${countOf(stats.wickets, "wicket")}, " +
                "economy ${formatDecimal(stats.economy, 2)}, " +
                "${countOf(stats.wides, "wide")}, ${countOf(stats.noBalls, "no ball")}."
        }

    private fun describe(p: Partnership, roles: Map<String, String>): String =
        "${named(p.batsman1Name, p.batsman1Id, roles)} ${p.batsman1Runs} and ${named(p.batsman2Name, p.batsman2Id, roles)} ${p.batsman2Runs}, " +
            "${countOf(p.totalRuns, "run")}${if (p.extras > 0) " including ${countOf(p.extras, "extra")}" else ""} off ${countOf(p.balls, "ball")}."

    fun partnershipRows(innings: InningsData, roles: Map<String, String> = emptyMap()): List<String> {
        // The live partnership first: it's the one that matters mid-match,
        // and it saves a TalkBack user swiping past every finished one.
        val current = "Current partnership: ${describe(innings.currentPartnership, roles)}"
        val finished = innings.partnerships.mapIndexed { index, p -> "Partnership ${index + 1}: ${describe(p, roles)}" }
        return listOf(current) + finished
    }

    /** In the order the wickets actually fell, with the team score at each. */
    fun wicketRows(innings: InningsData, roles: Map<String, String> = emptyMap()): List<String> {
        if (innings.fallOfWickets.isEmpty()) return listOf("No wickets have fallen yet.")
        return innings.fallOfWickets.map { w ->
            "Wicket ${w.wicketNumber}: ${named(w.batsmanName, w.batsmanId, roles)}, ${countOf(w.batsmanRuns, "run")} off ${countOf(w.batsmanBalls, "ball")}, " +
                "${dismissalPhrase(w.dismissalType, w.dismissedBy, w.caughtBy, w.caughtAt)}. " +
                "Team ${w.teamRuns} for ${w.wicketNumber} after ${w.overs}.${w.balls} overs."
        }
    }
}
