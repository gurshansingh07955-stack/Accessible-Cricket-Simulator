package com.cricketsim.ui.match

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.MatchState
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.quickActions

/**
 * The match screen's heading with its TalkBack actions (patch 168, moved here by patch 170).
 *
 * WHY THIS IS ITS OWN FUNCTION. In patch 168 the list of actions was built inside `MatchScreen`, after about forty early `return`s, with lambdas that
 * capture the match state; the app crashed there (ArrayIndexOutOfBoundsException, length=0, index=0, MatchScreen.kt line 1479) as soon as the match screen
 * appeared after the toss. The Compose compiler handles a composable full of early returns badly when it also has to remember such lambdas. Here the
 * function is small and has no early return, and `MatchScreen` passes in plain values and four tiny callbacks (the same shape as its buttons).
 * The speech lines are worked out only when an action is chosen, so nothing here costs anything while the screen is drawn.
 */
@Composable
internal fun MatchHeading(
    title: String,
    matchState: MatchState,
    lastBallLine: String,
    onScorecard: () -> Unit,
    onMatchInfo: () -> Unit,
    onSettings: () -> Unit,
    onLeave: () -> Unit
) {
    val services = LocalGameServices.current
    val actions = listOf(
        QuickAction("Hear the score") { services?.announceSpoken(MatchLines.scoreLine(matchState)) },
        QuickAction("Hear the last ball") { services?.announceSpoken(lastBallLine) },
        QuickAction("Hear the situation") {
            services?.announceSpoken(
                listOfNotNull(
                    MatchLines.targetLine(matchState), MatchLines.runsNeededLine(matchState), MatchLines.currentRunRateLine(matchState),
                    MatchLines.requiredRunRateLine(matchState), MatchLines.winProbabilityLine(matchState), MatchLines.projectedScoreLine(matchState)
                ).joinToString(" ")
            )
        },
        QuickAction("Hear the batters and the bowler") {
            services?.announceSpoken(
                listOf(MatchLines.strikerLine(matchState), MatchLines.nonStrikerLine(matchState), MatchLines.bowlerLine(matchState)).joinToString(" ")
            )
        },
        QuickAction("Open the scorecard") { onScorecard() },
        QuickAction("Open match info") { onMatchInfo() },
        QuickAction("Open settings") { onSettings() },
        QuickAction("Leave match") { onLeave() }
    )
    // Patch 171: the actions are on every button of the match screen too (this function is tiny and has no early return, as patch 170 required).
    RegisterScreenActions(actions)
    Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() }.quickActions(actions)
    )
}
