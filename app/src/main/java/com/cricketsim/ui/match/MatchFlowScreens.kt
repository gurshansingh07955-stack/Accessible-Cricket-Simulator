package com.cricketsim.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.quickActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState

/**
 * The full-screen "the match has stopped" moments: rain, the innings
 * break, the end of the match, and the confirmation before leaving a
 * match. Each replaces the match screen (like the gesture and selection
 * screens do) and has the same shape on purpose — a heading that carries
 * the news, a few plain lines, then the buttons — so TalkBack lands on
 * the important thing first and the layout is instantly familiar.
 *
 * The heading is where the news goes because it's what TalkBack reads on
 * arrival: "Innings break. Target is 165.", "Match completed. India won
 * by 5 wickets.". The lines under it are the detail.
 *
 * RainDelayScreen follows the web's RainDelayDialog wording and
 * behaviour: it blocks play until Resume, and explains what changed
 * (overs cut, revised target) in plain language rather than showing the
 * raw resource-percentage numbers. Its detail is ONE paragraph rather
 * than several lines, so it is a single swipe stop. The web auto-focuses
 * the Resume button; here focus is deliberately left on the heading, so
 * a TalkBack user hears what happened before they can dismiss it.
 *
 * InningsBreakScreen and MatchResultScreen are additions: the web only
 * announces "Innings Break. Target is N." and shows a bare "Match
 * Completed" page. Here the break also says how the chase looks and
 * which side you're on, and the result also gives both innings totals
 * and the last ball, which would otherwise never be heard (the result
 * screen replaces the match screen at the very moment the final ball's
 * outcome would have been announced).
 *
 * ConfirmLeaveScreen guards the button that takes you out of the match.
 * The match is autosaved after every change, so leaving no longer throws
 * anything away — but it still ends the current session and drops you on
 * the first screen, so it asks first, and says plainly that the match is
 * safe and how to get back to it. "Keep playing" is FIRST, so it is the
 * default an unsure user lands on, and the heading is a question.
 */

@Composable
private fun InfoScreen(
    title: String,
    lines: List<String>,
    actions: List<Pair<String, () -> Unit>>,
    // Patch 477: an optional picture under the title. Null everywhere it is not wanted, so every other screen that uses this is unchanged
    // in what it draws and in what TalkBack reads.
    picture: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        // Patch 168: the screen's buttons are also TalkBack actions (View scorecard, Share scorecard, Return to home ...); patch 171: on every button, not only the heading.
        val headingActions = actions.map { (label, run) -> QuickAction(label, run) }
        RegisterScreenActions(headingActions)
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }.quickActions(headingActions)
        )
        picture?.let { draw ->
            Spacer(modifier = Modifier.height(Space.s16))
            draw()
        }
        lines.forEach { line ->
            Spacer(modifier = Modifier.height(Space.s8))
            Text(line, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(modifier = Modifier.height(Space.s24))
        actions.forEachIndexed { index, (label, onClick) ->
            if (index > 0) Spacer(modifier = Modifier.height(Space.s8))
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label) }
        }
    }
}

@Composable
fun RainDelayScreen(
    format: MatchFormat,
    newOversLimit: Int,
    innings: Int,
    dlsRevised: Boolean,
    revisedTarget: Int?,
    onResume: () -> Unit
) {
    val detail = buildList {
        add(
            if (innings == 1) {
                "The heavens have opened and the covers are on. The ground staff expect this innings to be shortened."
            } else {
                "The heavens have opened and the covers are on mid-chase. The ground staff expect this innings to be shortened."
            }
        )
        val cutNote = if (format != MatchFormat.TEST) " (down from the original limit)." else "."
        add("When play resumes, this innings will be capped at ${countOf(newOversLimit, "over")}$cutNote")
        if (dlsRevised && revisedTarget != null) {
            add("Under the Duckworth-Lewis-Stern method, the revised target is now ${countOf(revisedTarget, "run")} to win.")
        }
        if (innings == 1) {
            add("The chasing target will be finalized, and revised by DLS if needed, once this innings is complete.")
        }
    }.joinToString(" ")

    InfoScreen(
        title = "Rain stops play.",
        lines = listOf(detail),
        actions = listOf("Resume play" to onResume)
    )
}

/** The drinks break: a heading, then where the match stands and how the last stretch went. */
@Composable
fun DrinksBreakScreen(title: String, lines: List<String>, onResume: () -> Unit) {
    InfoScreen(
        title = title,
        lines = lines,
        actions = listOf("Resume play" to onResume)
    )
}

@Composable
fun InningsBreakScreen(state: MatchState, lastBall: String, onStart: () -> Unit, onScorecard: () -> Unit) {
    val targetWord = if (state.dlsRevised) "DLS-revised target" else "Target"
    val first = state.firstInningsData
    val lines = listOfNotNull(
        first?.let { "${it.battingTeamName} scored ${it.totalRuns} for ${it.totalWickets} in ${it.totalOvers}.${it.totalBalls} overs." },
        if (lastBall.isNotEmpty()) "Last ball: $lastBall" else null,
        MatchLines.runsNeededLine(state),
        MatchLines.requiredRunRateLine(state),
        if (state.battingTeam.id == state.userTeam.id) "You are batting next." else "You are bowling next."
    )
    InfoScreen(
        title = "Innings break. $targetWord is ${state.target}.",
        lines = lines,
        actions = listOf(
            "Start second innings" to onStart,
            "Scorecard" to onScorecard
        ),
        // Patch 477: the first innings, drawn, while he is told what he is chasing: the same chart the scorecard's wickets section shows. It
        // clears itself from the accessibility tree, so it adds no stop and no reading; the lines below say the same thing in words. With
        // Graphics off, or with no wicket down, nothing is drawn at all.
        picture = if (LocalGameServices.current?.settings?.graphics == true && first != null && first.fallOfWickets.isNotEmpty()) {
            { FallOfWicketsChart(innings = first) }
        } else {
            null
        }
    )
}

@Composable
fun MatchResultScreen(
    resultText: String,
    summaryLines: List<String>,
    lastBall: String?,
    onScorecard: () -> Unit,
    onHome: () -> Unit,
    onShare: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    // Patch 479: the finished match, carried in the way the batting screen carries its figures, so the result can draw the two innings that were
    // actually played rather than nothing. Null draws nothing, which is what every screen that has no state gets.
    state: MatchState? = null
) {
    val lines = summaryLines + listOfNotNull(lastBall?.let { "Last ball: $it" })
    val inningsPlayed = listOfNotNull(state?.firstInningsData, state?.currentInningsData)
    InfoScreen(
        title = "Match completed. $resultText",
        lines = lines,
        actions = listOfNotNull(
            "View scorecard" to onScorecard,
            onShare?.let { "Share scorecard" to it },
            onCopy?.let { "Copy scorecard" to it },
            "Return to home" to onHome
        ),
        // Patch 479: the two innings, drawn: each side's score and the shape of its wickets, from the state that was carried in. The card clears
        // itself from the accessibility tree, so it adds no stop and no reading; the summary lines say all of it. With Graphics off it is not
        // composed at all.
        picture = if (LocalGameServices.current?.settings?.graphics == true && inningsPlayed.isNotEmpty()) {
            { ResultInningsCard(innings = inningsPlayed) }
        } else {
            null
        }
    )
}

/**
 * Patch 479: the two innings of a finished match, drawn.
 *
 * WHAT IT IS. For each innings that was played: the team, its score and its overs, and the fall of wickets chart from patch 476 underneath, side by
 * side, so the shape of the match is visible at a glance.
 *
 * NOTHING IS INVENTED. There is no winning margin here, and no run curve, because the engine keeps neither in a form this screen is given: the margin
 * is in the result sentence it already prints, and the per-ball score is not kept at all. What is drawn is the two innings' recorded totals and the
 * recorded falls of wicket.
 *
 * IT SAYS NOTHING. The card is cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading.
 */
@Composable
private fun ResultInningsCard(innings: List<com.cricketsim.logic.InningsData>) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.large)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceVariant)
            .border(LineWidth.hairline, colors.outlineVariant, shape)
            .padding(Space.s16)
            .clearAndSetSemantics { }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s12)) {
            innings.forEach { played ->
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${played.battingTeamName} ${played.totalRuns}/${played.totalWickets}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${played.totalOvers}.${played.totalBalls} overs",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(Space.s8))
                    FallOfWicketsChart(innings = played)
                }
            }
        }
    }
}

@Composable
fun ConfirmLeaveScreen(onStay: () -> Unit, onLeave: () -> Unit, saved: Boolean = true, inTournament: Boolean = false) {
    if (!saved) {
        // A tournament match is not saved part-way.
        InfoScreen(
            title = "Leave this match?",
            lines = listOf(
                "A tournament match is not saved part-way. If you leave now, you will play this match again from the toss."
            ),
            actions = listOf(
                "Keep playing" to onStay,
                "Leave match" to onLeave
            )
        )
        return
    }
    InfoScreen(
        title = "Save and leave this match?",
        lines = listOf(
            if (inTournament) {
                "Your match is saved automatically. You can pick it up again from the CPL 2026 tournament page, with Resume match."
            } else {
                "Your match is saved automatically. You can pick it up again from the first screen with Resume saved match."
            }
        ),
        actions = listOf(
            "Keep playing" to onStay,
            "Save and leave" to onLeave
        )
    )
}
