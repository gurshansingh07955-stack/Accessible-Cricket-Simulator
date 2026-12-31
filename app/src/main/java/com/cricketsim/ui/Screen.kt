package com.cricketsim.ui

import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossResult
import com.cricketsim.persistence.MatchSnapshot

/**
 * The app's screen graph, modeled as a plain sealed interface switched
 * on in a single composable (see MainActivity.CricketSimApp) rather
 * than pulling in the Navigation-Compose library. The setup flow is
 * short and linear (format -> stadium -> teams -> playing XI -> toss
 * -> match), so a hand-rolled `when` is simpler to reason about than a
 * nav graph for now.
 */
sealed interface Screen {
    /** The front door: Play match, Resume match, Settings, About. */
    object Home : Screen

    /** The welcome screens, shown the first time the game is opened (patch 160): what the game is, credits, difficulty, then the tutorial or the home page. */
    object Welcome : Screen

    /** Challenge mode (patch 161): five new challenges a day, each a match situation to win. */
    object Challenge : Screen

    /** What this game is and how it is played. */
    object About : Screen

    /** Tournaments (CPL 2026 first): a self-contained flow, see ui/tournament/TournamentScreens.kt. */
    object Tournament : Screen

    /** My Player: the career mode (ui/career). */
    object Career : Screen

    /** Coach mode (patch 672): be the coach of a side - pick it, make the calls, watch the match - and never the player (ui/coach). */
    object Coach : Screen

    /** Full statistics: the records of every match the player has played, except Career mode (ui/statistics). */
    object FullStatistics : Screen

    /** Trophies: every tournament the player has won, with the final's scorecard (ui/trophies). */
    object Trophies : Screen

    /** Credits: who made the game and its voices (ui/home). */
    object Credits : Screen

    /** Net practice: batting, bowling and fielding practice with a coach (ui/practice). */
    object NetPractice : Screen

    /** Advanced Customisation: custom match formats now; custom teams and tournaments to come (ui/custom). */
    object AdvancedCustomisation : Screen

    /** Online play: sign in, friends, challenges, random matches, the leaderboard (online). */
    object Online : Screen

    /** Home's Play match: Quick match or Play series (ui/series). */
    object PlayMenu : Screen

    /** Play series: new series, resume series (ui/series). */
    object Series : Screen

    /** A saved series being played: the tournament screens opened straight at the series' kind ("custom:<id>"). */
    data class SeriesPlay(val kind: String) : Screen

    /** Step 1 of setting up a NEW match (reached from Play match > Quick match). */
    object FormatSelection : Screen

    /**
     * The settings page, opened from Home. `returnTo` is where Back goes.
     * (Inside a match, settings is an overlay on the match screen instead —
     * leaving the match screen would take the live match with it.)
     */
    data class Settings(val returnTo: Screen) : Screen

    /**
     * Settings > Your data (patch 309): save a copy of everything the game keeps on this phone into one file, or put a
     * copy back. `returnTo` is where Back goes, the same as [Settings].
     */
    data class YourData(val returnTo: Screen) : Screen

    data class StadiumSelection(val format: MatchFormat) : Screen

    data class TeamSelection(val format: MatchFormat, val stadium: Stadium) : Screen

    /** Match time (patch 165): morning, afternoon or evening (a Test: morning or day-night), between the teams and the Playing XI of a quick match. */
    data class MatchTimeSelection(val format: MatchFormat, val stadium: Stadium, val userTeam: Team, val opponentTeam: Team) : Screen

    // userTeam/opponentTeam here are full squads — PlayingXIScreen
    // narrows the user's own down to an 11-player XI; the opponent's
    // XI is auto-picked (CricketData.autoSelectPlayingXI) once this
    // step completes, before advancing to TossSelection.
    data class PlayingXISelection(val format: MatchFormat, val stadium: Stadium, val userTeam: Team, val opponentTeam: Team) : Screen

    // Both teams here are already finalized 11-player XIs.
    data class TossSelection(val format: MatchFormat, val stadium: Stadium, val userTeam: Team, val opponentTeam: Team) : Screen

    /** The national anthems, played between the toss and the first ball (see AnthemScreen). */
    data class Anthems(val format: MatchFormat, val stadium: Stadium, val userTeam: Team, val opponentTeam: Team, val toss: TossResult) : Screen

    /**
     * The match itself: a real, user-controlled match against an AI
     * opponent. See MatchScreen.kt's own doc comment. `resume` is set when
     * this is a saved match being picked back up rather than a new one;
     * the other fields are then just taken from it.
     */
    data class Match(
        val format: MatchFormat,
        val stadium: Stadium,
        val userTeam: Team,
        val opponentTeam: Team,
        val toss: TossResult,
        val resume: MatchSnapshot? = null
    ) : Screen
}
