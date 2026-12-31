package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cricketsim.logic.CoachTactics
import com.cricketsim.logic.MatchState
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.match.MatchLines
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 678: the coach's match screen - the page he sits on while his side plays. Patch 681: the aggression control on it.
 *
 * WHY THIS PAGE EXISTS AT ALL. Career mode's ordinary match screen is built around one action, "Face next ball": the player's own timing is the
 * game. A coach has no such action, so that page is wrong for him twice over - it offers him a shot he must not take, and it buries the only
 * thing he can do, which is decide how fast to watch and how hard his side goes. This is his page instead.
 *
 * THE MAIN CONTROL IS THE AGGRESSION (patch 681). It takes the place career mode gives to Face next ball: the first control on the page, one tap
 * away, saying the level in force ("Aggression, Normal"). It opens the four levels and Follow the match, each read with the line that says what it
 * does to the cricket; choosing one speaks it and comes back. Below the pace controls come the two men it can be set for on their own: the striker
 * and the bowler, each opening his own batting, bowling and fielding aggression - so an all-rounder can be told to bat carefully and bowl flat out.
 * Fielding has no field shape of its own (there is one field per side); a player's fielding level is how hard he goes at the ball, which is what the
 * engine can honestly do with it.
 *
 * THE PACE CONTROLS. Next ball plays one ball and stops. Next over plays the rest of the over and stops at its end. To my next decision plays on
 * until the match needs him - an opener, a bowler, the field, a review, a break. Simulate the rest hands a stretch to the computer on the match's own
 * simulate page. Nothing here plays cricket for him: every ball is played by his players, and every decision is his.
 */
private enum class PanelPage { Main, TeamAggression, PlayerAggression }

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
    onLeave: () -> Unit,
    onTeamLevel: (String?) -> Unit,
    onPlayerLevel: (String, String, String?) -> Unit
) {
    var page by remember { mutableStateOf(PanelPage.Main) }
    var playerId by remember { mutableStateOf("") }
    var playerName by remember { mutableStateOf("") }
    var said by remember { mutableStateOf<String?>(null) }
    val striker = matchState.currentBatsmen.first
    val bowler = matchState.currentBowler
    val teamLevel = CoachTactics.find(matchState.coachAggression)?.label ?: "Follow the match"

    when (page) {
        PanelPage.Main -> {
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
                said?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s24))
                // The main control, in the place career mode gives to Face next ball.
                Button(
                    onClick = { page = PanelPage.TeamAggression; said = null },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.huge)
                ) { Text("Aggression, $teamLevel") }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = { playerId = striker.id; playerName = striker.name; page = PanelPage.PlayerAggression; said = null },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Aggression for ${striker.name}") }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = { playerId = bowler.id; playerName = bowler.name; page = PanelPage.PlayerAggression; said = null },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Aggression for ${bowler.name}") }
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

        PanelPage.TeamAggression -> {
            val back = { page = PanelPage.Main }
            BackHandler(onBack = back)
            PageColumn {
                OutlinedButton(onClick = back, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) { Text("Back") }
                Spacer(modifier = Modifier.height(Space.s16))
                Text("Your aggression", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s8))
                Text(CoachTactics.describe(matchState), style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                CoachTactics.LEVELS.forEach { level ->
                    OptionButton(
                        title = level.label,
                        description = level.line,
                        enabled = true,
                        emphasised = level.label == matchState.coachAggression
                    ) {
                        onTeamLevel(level.label)
                        said = "Your side is on ${level.label.lowercase()}."
                        page = PanelPage.Main
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                OptionButton(
                    title = "Follow the match",
                    description = "Hand it back to your players: they read the situation themselves, as they do when you have said nothing.",
                    enabled = true,
                    emphasised = matchState.coachAggression == null
                ) {
                    onTeamLevel(null)
                    said = "Your side follows the match again."
                    page = PanelPage.Main
                }
            }
        }

        PanelPage.PlayerAggression -> {
            val back = { page = PanelPage.Main }
            BackHandler(onBack = back)
            PageColumn {
                OutlinedButton(onClick = back, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) { Text("Back") }
                Spacer(modifier = Modifier.height(Space.s16))
                Text(playerName, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s8))
                Text("Set his own aggression, or leave him on the side's.", style = MaterialTheme.typography.bodyLarge)
                listOf(
                    "batting" to matchState.coachBattingAggression?.get(playerId),
                    "bowling" to matchState.coachBowlingAggression?.get(playerId),
                    "fielding" to matchState.coachFieldAggression?.get(playerId)
                ).forEach { (kind, current) ->
                    Spacer(modifier = Modifier.height(Space.s16))
                    Text(
                        text = "${kind.replaceFirstChar { it.uppercase() }}: ${current ?: "the side's level"}.",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(Space.s8))
                    CoachTactics.LEVELS.forEach { level ->
                        OptionButton(
                            title = level.label,
                            description = if (kind == "fielding") {
                                "He goes at the ball " + when (level.label) {
                                    CoachTactics.ALL_OUT -> "as hard as he can: he reaches balls at the edge of his range, and the odd one gets past him."
                                    CoachTactics.POSITIVE -> "harder than usual: a little more reach, a little more risk."
                                    CoachTactics.DEFENSIVE -> "carefully: he holds his ground and gives up the single."
                                    else -> "as he reads it."
                                }
                            } else level.line,
                            enabled = true,
                            emphasised = current == level.label
                        ) {
                            onPlayerLevel(playerId, kind, level.label)
                            said = "$playerName: $kind ${level.label.lowercase()}."
                            page = PanelPage.Main
                        }
                        Spacer(modifier = Modifier.height(Space.s4))
                    }
                    OptionButton(
                        title = "Use the side's level",
                        description = "Take his own setting off.",
                        enabled = true,
                        emphasised = current == null
                    ) {
                        onPlayerLevel(playerId, kind, null)
                        said = "$playerName: $kind back on the side's level."
                        page = PanelPage.Main
                    }
                }
            }
        }
    }
}
