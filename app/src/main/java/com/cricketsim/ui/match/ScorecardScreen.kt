package com.cricketsim.ui.match

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import com.cricketsim.ui.accessibility.selectable
import androidx.compose.foundation.selection.selectableGroup
import com.cricketsim.ui.accessibility.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.TestMatch

/**
 * The scorecard: the web's MatchScorecard (an innings switch, then
 * Batting / Bowling / Partnerships / Fall of Wickets tables) rebuilt for
 * a linear screen reader. Tables become one self-contained sentence per
 * row (wording in ScorecardLines), so each row is a single swipe stop
 * rather than a grid a user has to navigate cell by cell.
 *
 * Selectors are `Modifier.selectable(role = Role.Tab)` inside a
 * `selectableGroup()`, i.e. foundation's own accessible pattern, so
 * TalkBack announces them as tabs with selected state. They sit in a
 * horizontally scrollable row so long labels ("Partnerships") and large
 * font sizes don't get squeezed.
 *
 * Focus order is deliberate: Back to match FIRST (this is a long,
 * scrollable page, so Back is at the top rather than nine or more swipes
 * away at the bottom), then the heading, the innings switch (only once a
 * first innings exists), the innings total, the section switch, then
 * the rows. The rows are a LazyColumn, so the section switch and the
 * innings total stay put while the rows scroll.
 *
 * `startOnFirstInnings` opens on the first innings' card instead of the
 * current one — used from the innings break, where the second innings
 * has no balls in it yet and the first innings is what you want to hear.
 *
 * Maidens and fall of wickets (wicket number in the order they actually
 * fell, plus the team score at each) come from MatchStats — two
 * additions beyond the web source, documented in its file header.
 */

private enum class CardSection(val label: String) {
    BATTING("Batting"),
    BOWLING("Bowling"),
    PARTNERSHIPS("Partnerships"),
    WICKETS("Wickets")
}

@Composable
fun ScorecardScreen(state: MatchState, onBack: () -> Unit, startOnFirstInnings: Boolean = false) {
    val firstInnings = state.firstInningsData
    var showFirstInnings by remember { mutableStateOf(startOnFirstInnings) }
    var section by remember { mutableStateOf(CardSection.BATTING) }
    // A five-day Test has up to four innings: one tab each, the latest showing first.
    val testInnings = if (state.test != null) TestMatch.allInnings(state) else emptyList()
    var testPick by remember { mutableStateOf(-1) }
    val testIndex = if (testInnings.isEmpty()) -1 else if (testPick in testInnings.indices) testPick else testInnings.lastIndex

    // firstInningsData only exists once the second innings is under way.
    val viewingFirst = if (testIndex >= 0) testIndex != testInnings.lastIndex else showFirstInnings && firstInnings != null
    val innings = if (testIndex >= 0) testInnings[testIndex] else if (viewingFirst && firstInnings != null) firstInnings else state.currentInningsData

    // Who is captain, vice-captain and wicketkeeper, shown beside each name and in a line at the top of each side's table.
    val roles = remember(state.userTeam, state.opponentTeam) { ScorecardText.roleMap(state) }
    val battingTeam = if (innings.battingTeamName == state.userTeam.name) state.userTeam else state.opponentTeam
    val bowlingTeam = if (battingTeam.id == state.userTeam.id) state.opponentTeam else state.userTeam
    val rows = when (section) {
        CardSection.BATTING -> listOf(ScorecardText.leadersLine(battingTeam)) + ScorecardLines.battingRows(innings, roles)
        CardSection.BOWLING -> listOf(ScorecardText.leadersLine(bowlingTeam)) +
            ScorecardLines.bowlingRows(innings, if (viewingFirst) null else state.currentBowler.id, roles)
        CardSection.PARTNERSHIPS -> ScorecardLines.partnershipRows(innings, roles)
        CardSection.WICKETS -> ScorecardLines.wicketRows(innings, roles)
    }

    Column(modifier = Modifier.fillMaxSize().padding(Space.s16)) {
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to match") }
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Scorecard",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        state.tournamentName?.let { tournament ->
            Spacer(modifier = Modifier.height(Space.s4))
            Text(text = tournament, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(modifier = Modifier.height(Space.s8))

        if (testInnings.isNotEmpty()) {
            TabStrip(
                labels = testInnings.mapIndexed { i, inn -> "Innings ${i + 1}, ${inn.battingTeamName}" },
                selectedIndex = testIndex,
                onSelect = { index -> testPick = index }
            )
            Spacer(modifier = Modifier.height(Space.s8))
        } else if (firstInnings != null) {
            TabStrip(
                labels = listOf("Second innings", "First innings"),
                selectedIndex = if (viewingFirst) 1 else 0,
                onSelect = { index -> showFirstInnings = index == 1 }
            )
            Spacer(modifier = Modifier.height(Space.s8))
        }

        Text(
            text = ScorecardLines.inningsHeader(innings),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))

        TabStrip(
            labels = CardSection.values().map { it.label },
            selectedIndex = section.ordinal,
            onSelect = { index -> section = CardSection.values()[index] }
        )
        Spacer(modifier = Modifier.height(Space.s8))

        // Patch 476: the fall of wickets, drawn, on the section that lists them. Cleared inside FallOfWicketsChart, so it adds no stop and no
        // reading; the rows below say every wicket in words. With Graphics off, or with no wickets down, it is not composed at all.
        if (section == CardSection.WICKETS && LocalGameServices.current?.settings?.graphics == true && innings.fallOfWickets.isNotEmpty()) {
            FallOfWicketsChart(innings = innings)
            Spacer(modifier = Modifier.height(Space.s8))
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(rows) { row ->
                Text(
                    text = row,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Space.s8, horizontal = Space.s4)
                )
            }
        }
    }
}

@Composable
private fun TabStrip(labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textDecoration = if (selected) TextDecoration.Underline else null,
                modifier = Modifier
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = Space.s16, vertical = Space.s12)
            )
        }
    }
}
