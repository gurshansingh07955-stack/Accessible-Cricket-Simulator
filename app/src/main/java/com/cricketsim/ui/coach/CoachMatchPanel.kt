package com.cricketsim.ui.coach

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.cricketsim.logic.MatchState
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.match.MatchLines
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 678: the coach's match screen - the page he sits on while his side plays.
 *
 * WHY THIS PAGE EXISTS AT ALL. Career mode's ordinary match screen is built around one action, "Face next ball": the player's own timing is
 * the game. A coach has no such action, so that page is wrong for him twice over - it offers him a shot he must not take, and it buries the
 * only thing he can do, which is decide how fast to watch. This is his page instead: what the match is doing, read out, then the controls
 * that decide the pace.
 *
 * WHAT IS ON IT, in reading order, so a TalkBack user hears the match before he touches anything: the score, the latest thing the match said,
 * then the controls. Next ball plays one ball and stops. Next over plays the rest of the over and stops at its end. To my next decision plays
 * on until the match needs him - an opener, a bowler, the field, a review, a break - and the ordinary pages for those decisions are the ones
 * the game already has. Simulate the rest hands a stretch to the computer on the match's own simulate page.
 *
 * Nothing here plays cricket for him: every ball is played by his players, and every decision is his.
 */
@Composable
fun CoachMatchPanel(
    matchState: MatchState,
    lastBallLine: String,
    matchOver: Boolean,
    skipping: Boolean,
    onNextBall: () -> Unit,
    onNextOver: () -> Unit,
    onNextDecision: () -> Unit,
    onStopSkipping: () -> Unit,
    onSimulate: () -> Unit,
    onScorecard: () -> Unit,
    onLeave: () -> Unit
) {
    PageColumn {
        Text("You are watching", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Spacer(modifier = Modifier.height(Space.s8))
        Text(MatchLines.scoreLine(matchState), style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s8))
        Text(lastBallLine, style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s8))
        Text(MatchLines.strikerLine(matchState), style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s4))
        Text(MatchLines.bowlerLine(matchState), style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s24))
        if (matchOver) {
            Text("The match is over.", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))
        } else {
            Button(
                onClick = onNextBall,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.huge)
            ) { Text("Next ball") }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(
                onClick = onNextOver,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text("Next over") }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(
                onClick = onNextDecision,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text("To my next decision") }
            if (skipping) {
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = onStopSkipping,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Stop the fast play") }
            }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(
                onClick = onSimulate,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text("Simulate the rest") }
        }
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedButton(
            onClick = onScorecard,
            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
        ) { Text("Scorecard") }
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedButton(
            onClick = onLeave,
            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
        ) { Text("Leave the match") }
    }
}
