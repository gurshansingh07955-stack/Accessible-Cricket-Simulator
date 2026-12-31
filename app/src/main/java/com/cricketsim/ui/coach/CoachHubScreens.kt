package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.cricketsim.logic.CoachProfile
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 673: the coach's hub - the page he lives on between matches.
 *
 * Six tabs, the same shape as My Player's hub and the same Material tab bar, so a TalkBack user meets one control he already knows:
 * Home, Squad, Game play, Calendar, Table, Coach. Each tab is one page of short spoken lines, and the tab bar is how he moves between
 * them; Back leaves the hub for the coach menu.
 *
 * WHAT IS REAL ON THIS PAGE, AND WHAT IS NOT YET. This is the frame, and the frame says so rather than filling the pages with things
 * that do nothing:
 *  - Home is real: who he is, the level he coaches at, the season, what the game's cricket makes of him and how patient the board is.
 *  - Coach is real: the same standing, said as a record - nothing coached yet, no trophies, no promotions.
 *  - Squad, Game play, Calendar and Table each say plainly what will be there and when. They are the next parts of the mode: the
 *    squad is made when the season is, the fixtures come from the season, and the table fills as matches are played.
 * Nothing on this page pretends to work. A page that looks finished and does nothing is worse for a player who cannot see it than a
 * page that says what is coming.
 */
private enum class CoachTab(val label: String) {
    Home("Home"),
    Squad("Squad"),
    Play("Game play"),
    Calendar("Calendar"),
    Table("Table"),
    Coach("Coach")
}

@Composable
fun CoachHub(coach: CoachProfile, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(CoachTab.Home) }
    BackHandler(onBack = onBack)
    Scaffold(
        bottomBar = {
            NavigationBar {
                CoachTab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Spacer(modifier = Modifier.size(Space.s0)) },
                        label = { Text(t.label) },
                        alwaysShowLabel = true
                    )
                }
            }
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(Space.s24)
        ) {
            when (tab) {
                CoachTab.Home -> {
                    Text(coach.fullName, style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.describe(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.levelLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.standingLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    val objectives = coach.objectiveLines()
                    Text(
                        text = if (objectives.isEmpty()) "The board has not set this season's objectives yet." else "The board wants: " + objectives.joinToString(" "),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "Your next match: the season is built in the next part of coach mode.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                CoachTab.Squad -> {
                    Text("Squad", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "Your squad is made when the season is built: the club's players with their ratings, form and the cricket they have played this season. Picking the eleven, the batting order and the captain comes with it.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                CoachTab.Play -> {
                    Text("Game play", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "Your next match is played from here: the side, the toss and then the match itself, which you watch and call rather than play. It comes with the season.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                CoachTab.Calendar -> {
                    Text("Calendar", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "The season's fixtures, week by week, with the competitions and the grounds. It comes with the season.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                CoachTab.Table -> {
                    Text("Table", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text("No matches have been played yet, so the table is empty.", style = MaterialTheme.typography.bodyLarge)
                }

                CoachTab.Coach -> {
                    Text("Coach", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.standingLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "Matches coached: 0. Seasons completed: 0. Trophies: none yet.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
            Spacer(modifier = Modifier.height(Space.s24))
            Button(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text("Back to coach mode") }
        }
    }
}
