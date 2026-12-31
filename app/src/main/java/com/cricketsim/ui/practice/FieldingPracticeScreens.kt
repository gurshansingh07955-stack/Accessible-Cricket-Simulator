package com.cricketsim.ui.practice

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.CatchChance
import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.FieldingDrill
import com.cricketsim.logic.FieldingKind
import com.cricketsim.logic.FieldingPractice
import com.cricketsim.logic.Player
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.CatchScreen
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import kotlinx.coroutines.delay

/**
 * Home > Net practice > Fielding practice (patch 668): the pages, alongside batting practice (patch 135) and bowling practice
 * (patch 136). Every page starts with Back, then its heading, and the main action comes before the long text, as in the other
 * two practices.
 *
 * THE SESSION is the match's own chance page ([CatchScreen]) with the match's own judgement behind it, so what is learned here
 * is what a match asks for: the phone's voice names the fielder, his rating and which way the ball comes; the buzzes run at the
 * speed of the ball; the swipe belongs on the last buzz, with two seconds after it; and a better fielder forgives more. The only
 * difference from a match is where the chance comes from: the drill deals one every time, so a run out or a stumping can be
 * practised as often as wanted, and the coach explains each one afterwards.
 */
private enum class FieldPhase { READY, CHANCE, RESULT, SUMMARY }

/** The judge's own wording for how a chance ended, held across the two callbacks the chance page makes. */
private class ReasonHolder(var text: String = "")

/** What do you want to practise? The four drills. */
@Composable
internal fun FieldDrillPage(onPick: (FieldingDrill) -> Unit, onBack: () -> Unit) {
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading(
            "What do you want to practise?",
            listOf(
                QuickAction("Catches", { onPick(FieldingDrill.CATCHES) }),
                QuickAction("Run outs", { onPick(FieldingDrill.RUN_OUTS) }),
                QuickAction("Stumpings", { onPick(FieldingDrill.STUMPINGS) }),
                QuickAction("All three", { onPick(FieldingDrill.MIXED) })
            )
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            "Fielding practice brings you one chance at a time, the same way a match does, and your coach tells you what it " +
                "wanted and what to change.",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(Space.s16))
        FieldingDrill.values().forEach { drill ->
            OptionButton(
                title = drill.label,
                description = drillDescription(drill),
                enabled = true,
                emphasised = false,
                onClick = { onPick(drill) }
            )
            Spacer(modifier = Modifier.height(Space.s12))
        }
    }
}

private fun drillDescription(drill: FieldingDrill): String = when (drill) {
    FieldingDrill.CATCHES ->
        "A catch comes to you, from straight on, from the left or from the right. Swipe up, left or right on the last buzz."
    FieldingDrill.RUN_OUTS ->
        "A batter is short of his ground and you have the ball. Swipe down twice, quickly, the first on the last buzz."
    FieldingDrill.STUMPINGS ->
        "A batter is out of his crease and the keeper has the ball. Swipe down on the last buzz."
    FieldingDrill.MIXED ->
        "Catches, run outs and stumpings in one session, catches most often because they come most often in a match."
}

/** Who fields: the game's best fielders, or its best keepers for stump fielding. */
@Composable
internal fun FieldPickPage(drill: FieldingDrill, onPick: (Player) -> Unit, onBack: () -> Unit) {
    val keepers = drill == FieldingDrill.STUMPINGS
    val players = remember(drill) { if (keepers) FieldingPractice.keepers() else FieldingPractice.fielders() }
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading(if (keepers) "Choose your wicketkeeper" else "Choose your fielder")
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            if (keepers) "He takes every stumping in the session."
            else "He takes every catch and every run out in the session. A better fielder forgives a swipe further from the last buzz.",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(Space.s16))
        players.forEach { player ->
            val country = CricketData.getTeamById(player.teamId)?.name.orEmpty()
            OptionButton(
                title = player.name,
                description = "Fielding rating ${player.fieldingRating}. $country".trim(),
                enabled = true,
                emphasised = false,
                onClick = { onPick(player) }
            )
            Spacer(modifier = Modifier.height(Space.s12))
        }
    }
}

/** How fielding practice works, in the same shape as the batting and bowling instructions. */
@Composable
internal fun FieldInstructionsPage(
    drill: FieldingDrill,
    fielder: Player,
    coachHints: Boolean,
    onToggleCoach: () -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit
) {
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s12))
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Start practice") }
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedButton(onClick = onToggleCoach, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
            Text(
                if (coachHints) "Coach tips on the practice screen: on. Tap to turn off."
                else "Coach tips on the practice screen: off. Tap to turn on."
            )
        }
        Spacer(modifier = Modifier.height(Space.s24))
        PageHeading("How fielding practice works")
        fieldHelp(drill, fielder).forEach { (title, body) ->
            Spacer(modifier = Modifier.height(Space.s24))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(Space.s8))
            Text(text = body, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(modifier = Modifier.height(Space.s24))
    }
}

private fun fieldHelp(drill: FieldingDrill, fielder: Player): List<Pair<String, String>> = listOf(
    "The practice" to
        "You are fielding in the nets. Choose Next chance and one chance comes to you: ${drill.label.lowercase()}. " +
        "Nothing ends the practice but Stop practice, and a chance you miss costs nothing: it is counted and you carry on. " +
        "Every chance is the one a match gives you, with the same buzzes and the same swipe, so what you learn here is what a match asks for.",
    "Who fields" to
        "${fielder.name}, fielding rating ${fielder.fieldingRating}, takes every chance in this session. " +
        "A better fielder forgives more: the swipe may be further from the last buzz and still count. In a match the game tells you " +
        "which fielder the ball has gone to, and you field for him.",
    "What you hear" to
        "The phone's own voice says who is fielding, where he is, his fielding rating and which way the ball is coming. " +
        "Then the buzzes start: a vibration and a tick each, the last one the highest and the loudest. " +
        "The gap between the buzzes follows the speed of the ball, so a faster ball gives you less time.",
    "What you do" to
        "Swipe with two fingers on the last buzz; without a screen reader, one finger works. " +
        "Up, left or right for a catch or a ball to stop, matching where it comes from. " +
        "Down for a stumping. Down twice, quickly, for a run out. " +
        "You have two seconds after the last buzz, so a swipe just after it still counts. " +
        "Swiping before the last buzz is too early unless it is inside your fielder's allowance.",
    "A catch" to
        "A catch coming from straight on wants a swipe up. From the left, a swipe left. From the right, a swipe right. " +
        "The voice always says which.",
    "A run out" to
        "A batter is short of his ground and the fielder has the ball. Swipe down twice within a second, the first swipe on the " +
        "last buzz. One swipe down is not enough.",
    "A stumping" to
        "A batter is out of his crease and the keeper has the ball. Swipe down once, on the last buzz.",
    "After every chance" to
        "Your coach says whether it was taken, which way it came, the swipe it wanted, and whether you were early, late, the wrong " +
        "way or did not swipe at all. Then choose Next chance, or Stop practice for your summary.",
    "In a match" to
        "These chances come to you in a match only when Settings, Manual fielding is on: Half manual fielding gives you the " +
        "catches, and Full manual fielding gives you the catches, the run outs and the stumpings. Practice works whatever that " +
        "setting says."
)

private fun coachTip(drill: FieldingDrill): String = when (drill) {
    FieldingDrill.CATCHES -> "Coach tip: up for a ball straight on, left for one from the left, right for one from the right. Swipe on the last buzz."
    FieldingDrill.RUN_OUTS -> "Coach tip: two swipes down, quickly, the first on the last buzz."
    FieldingDrill.STUMPINGS -> "Coach tip: one swipe down, on the last buzz."
    FieldingDrill.MIXED -> "Coach tip: listen to the voice. Up, left or right for a catch, down for a stumping, down twice for a run out."
}

/** The session itself: Next chance, the chance page, the coach, and the summary. */
@Composable
internal fun FieldingSessionPage(
    drill: FieldingDrill,
    fielder: Player,
    startCoach: Boolean,
    onRestart: () -> Unit,
    onChangeSetup: () -> Unit,
    onExit: () -> Unit
) {
    val services = LocalGameServices.current
    // The match crowd is in the nets too, as in batting and bowling practice: it starts with the session and fades out when it is left.
    DisposableEffect(services) {
        services?.sound?.startCrowdAmbience()
        onDispose { services?.sound?.stopCrowdAmbience() }
    }
    val keeper = remember(fielder.id) { FieldingPractice.keeperFor(fielder) }
    var phase by remember { mutableStateOf(FieldPhase.READY) }
    var showHelp by remember { mutableStateOf(false) }
    var coach by remember { mutableStateOf(startCoach) }
    var tally by remember { mutableStateOf(FieldingPractice.Tally()) }
    var chance by remember { mutableStateOf<CatchChance?>(null) }
    var lastKind by remember { mutableStateOf<FieldingKind?>(null) }
    var resultLines by remember { mutableStateOf(emptyList<String>()) }
    var resultKey by remember { mutableStateOf(0) }
    val reason = remember { ReasonHolder() }

    // The coach, a moment after the chance's own sounds have finished.
    LaunchedEffect(resultKey) {
        if (resultKey > 0) {
            delay(600)
            services?.announceSpoken(resultLines.joinToString(" "))
        }
    }
    // The summary, spoken as it opens.
    LaunchedEffect(phase) {
        if (phase == FieldPhase.SUMMARY) {
            delay(300)
            services?.announceSpoken(FieldingPractice.summaryLines(tally, fielder.name).joinToString(" "))
        }
    }

    fun deal() {
        val next = FieldingPractice.chance(drill, fielder, keeper, lastKind)
        chance = next
        lastKind = next.kind
        reason.text = ""
        phase = FieldPhase.CHANCE
    }

    fun finished(outcome: CatchOutcome) {
        val c = chance ?: return
        if (outcome == CatchOutcome.COMPUTER) {
            tally = FieldingPractice.skip(tally)
            resultLines = listOf("You left that chance alone. It is not counted.")
        } else {
            val taken = outcome == CatchOutcome.TAKEN
            tally = FieldingPractice.record(tally, c, taken, reason.text)
            resultLines = FieldingPractice.feedback(c, taken, reason.text)
        }
        resultKey += 1
        phase = FieldPhase.RESULT
    }

    if (showHelp) {
        BackHandler { showHelp = false }
        FieldInstructionsPage(
            drill = drill,
            fielder = fielder,
            coachHints = coach,
            onToggleCoach = { coach = !coach },
            onStart = { showHelp = false },
            onBack = { showHelp = false }
        )
        return
    }

    // The chance page handles its own Back (it is a swipe page, as in a match); everywhere else Back asks for the summary.
    BackHandler(enabled = phase != FieldPhase.CHANCE) {
        if (phase == FieldPhase.SUMMARY) onExit() else phase = FieldPhase.SUMMARY
    }

    val current = chance
    if (phase == FieldPhase.CHANCE && current != null) {
        CatchScreen(
            chance = current,
            onResolved = { outcome -> finished(outcome) },
            fallbackLabel = "Skip this one",
            onReason = { text -> reason.text = text }
        )
        return
    }

    if (phase == FieldPhase.SUMMARY) {
        PageColumn {
            Button(onClick = onRestart, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Practise again") }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(onClick = onChangeSetup, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                Text("Choose a different practice")
            }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                Text("Back to Net practice")
            }
            Spacer(modifier = Modifier.height(Space.s24))
            PageHeading("Practice summary")
            Spacer(modifier = Modifier.height(Space.s12))
            FieldingPractice.summaryLines(tally, fielder.name).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s12))
            }
        }
        return
    }

    if (phase == FieldPhase.RESULT) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Space.s24)
        ) {
            Button(onClick = { deal() }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Next chance") }
            Spacer(modifier = Modifier.height(Space.s12))
            OutlinedButton(onClick = { phase = FieldPhase.SUMMARY }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                Text("Stop practice")
            }
            Spacer(modifier = Modifier.height(Space.s24))
            Text(
                text = "Chance result",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(Space.s12))
            resultLines.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s12))
            }
        }
        return
    }

    // READY: the next chance is about to come.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = "Net practice: fielding",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            "Chance ${tally.chances + 1}. ${drill.label}.",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            "${fielder.name} is fielding, fielding rating ${fielder.fieldingRating}.",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(FieldingPractice.tallyLine(tally), style = MaterialTheme.typography.bodyLarge)
        if (coach) {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(coachTip(drill), style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(modifier = Modifier.height(Space.s16))
        Button(onClick = { deal() }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Next chance") }
        Spacer(modifier = Modifier.height(Space.s16))
        OutlinedButton(onClick = { showHelp = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
            Text("Instructions")
        }
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedButton(onClick = { phase = FieldPhase.SUMMARY }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
            Text("Stop practice")
        }
    }
}
