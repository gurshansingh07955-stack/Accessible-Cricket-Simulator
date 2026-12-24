package com.cricketsim.online

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.BowlingAngle
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.BowlingStyle
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.BowlerStats
import com.cricketsim.logic.BowlingVariation
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsCase
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.Milestones
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.Anthems
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.MatchTime
import com.cricketsim.logic.PendingDismissal
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.WeatherCondition
import com.cricketsim.logic.WeatherSnapshot
import com.cricketsim.logic.SwingType
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.AnthemScreen
import com.cricketsim.ui.match.AppealScreen
import com.cricketsim.ui.match.BattingScreen
import com.cricketsim.ui.match.BowlerSelectionScreen
import com.cricketsim.ui.match.BowlingSetupMemory
import com.cricketsim.ui.match.AutoBowlPanel
import com.cricketsim.ui.match.CatchScreen
import com.cricketsim.ui.match.DeliveryReveal
import com.cricketsim.ui.match.DrinksBreakScreen
import com.cricketsim.ui.match.DrsOutcome
import com.cricketsim.ui.match.DrsReviewScreen
import com.cricketsim.ui.match.FieldingReviewScreen
import com.cricketsim.ui.match.MilestoneScreen
import com.cricketsim.ui.match.NewBatsmanScreen
import com.cricketsim.ui.match.OpenerSelectionScreen
import com.cricketsim.ui.match.PitchingScreen
import com.cricketsim.ui.setup.PitchReportScreen
import com.cricketsim.ui.match.RawBowl
import com.cricketsim.ui.match.ScorecardLines
import com.cricketsim.ui.match.ScorecardText
import com.cricketsim.ui.match.countOf
import com.cricketsim.ui.settings.SettingsScreen
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Things the match screen keeps between recompositions that must not cause one when they change. */
private class MatchRefs {
    var lastSeq: Long = -1L
    var ballNo: Int = 0
    var shotJob: Job? = null
}

private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
    if (name == null) null else enumValues<E>().firstOrNull { it.name == name }

private fun lengthByName(name: String?): DeliveryLength =
    enumOrNull<BowlingLength>(name) ?: enumOrNull<MisExecutedLength>(name) ?: BowlingLength.GOOD_LENGTH

private fun styleOf(name: String?): BowlingStyle = if (name == "SPIN") BowlingStyle.SPIN else BowlingStyle.PACE

/** A stand-in Player for a name the server sent (the screens only read the name, style and rating of a player). */
private fun playerOf(id: String?, name: String?, role: PlayerRole, style: BowlingStyle, bowlingRating: Int): Player =
    Player(id ?: "online", "", name ?: "Player", role, 70, bowlingRating, 50, style)

/** Rebuilds the delivery the server resolved, so the batting screen can announce and play it exactly as in an ordinary match. */
private fun buildReveal(v: JsonObject): DeliveryReveal {
    val d = v.obj("delivery")
    val style = styleOf(v.obj("bowler")?.str("style"))
    val variation = enumOrNull<BowlingVariation>(d?.str("variation")) ?: BowlingVariation.STOCK
    val speed = d?.int("speedKmh") ?: 130
    val quality = BowlingSystem.computeBowlingQuality(0.5, 0.5, speed, BowlingSystem.getSpeedRangeForVariation(style, variation), 60)
    val decision = ResolvedBowlingDecision(
        angle = enumOrNull<BowlingAngle>(d?.str("angle")) ?: BowlingAngle.OVER_THE_WICKET,
        line = enumOrNull<BowlingLine>(d?.str("line")) ?: BowlingLine.OFF_STUMP,
        variation = variation,
        bowlingStyle = style,
        speedKmh = speed,
        intendedLength = BowlingLength.GOOD_LENGTH,
        actualLength = lengthByName(d?.str("actualLength")),
        swingType = enumOrNull<SwingType>(d?.str("swing")) ?: SwingType.NONE,
        qualityScore = quality.finalScore,
        qualityTier = quality.tier,
        quality = quality,
        forcedNoBall = false,
        calledNoBall = d?.bool("noBall") == true
    )
    return DeliveryReveal(decision, "", v.bool("freeHit") == true)
}

/** The matches whose toss this phone has already shown (patch 200): the toss is a moment once per match, not a page that returns every time the match is opened. */
private object TossShown {
    private val ids = HashSet<String>()
    fun seen(id: String): Boolean = ids.contains(id)
    fun mark(id: String) { ids.add(id) }
}

// ---------------------------------------------------------------- the lines of an online match (patch 200)
//
// The same shape as the ordinary match's lines (ui/match/MatchLines.kt), built from what the server's view carries. Nothing is guessed: a line appears only when the
// view has the facts for it, and the wording matches the ordinary match where the fact is the same one ("Striker: ...", "Current run rate: ...").

/** Patch 229: this match's weather, as the server rolled it when the match was made (null when an older server sends none). */
private fun weatherOf(v: JsonObject): WeatherSnapshot? {
    val w = v.obj("matchWeather") ?: return null
    val condition = runCatching { WeatherCondition.valueOf((w.str("condition") ?: "").uppercase()) }.getOrNull() ?: return null
    return WeatherSnapshot(
        condition = condition,
        temperatureC = w.int("temperatureC") ?: 0,
        humidityPercent = w.int("humidityPercent") ?: 0,
        windKph = w.int("windKph") ?: 0,
        rainChancePercent = w.int("rainChancePercent") ?: 0,
        isDayNight = w.bool("isDayNight") == true,
        timeOfDay = runCatching { MatchTime.valueOf((w.str("timeOfDay") ?: "").uppercase()) }.getOrNull()
    )
}

/** "India (you, Gurshan) against Australia (Computer)". */
private fun teamsLine(v: JsonObject): String =
    "${v.str("yourTeam")} (you, ${v.str("you")}) against ${v.str("opponentTeam")} (${v.str("opponent")})"

/**
 * The toss in one line (patch 201): who is calling the coin, what was called, what the coin showed, and what the winner will do first. The server flips the coin when the
 * caller calls it, so nothing here is guessed: before the call the line asks for it (or says who is calling), and after it the line says what the coin showed.
 */
internal fun tossLine(v: JsonObject): String {
    val youCall = v.bool("youCall") == true
    val caller = v.str("tossCaller")
    val call = v.str("tossCall")
    val coin = v.str("tossCoin")
    if (coin == null) {
        // Patch 359: with the flip a step of its own (354), the captain who is not calling is told the call and asked to flip it, in the same words
        // the page shows him. Without this the line said he was still calling a coin he had already called.
        return when {
            youCall -> "You call the coin. Heads or tails."
            call != null && caller != null -> "$caller called $call. Flip the coin."
            caller != null -> "$caller is calling the coin."
            else -> ""
        }
    }
    val note = if (youCall) "You called $call. The coin landed $coin." else "${caller ?: "The other captain"} called $call. The coin landed $coin."
    val winner = v.str("tossWinner") ?: return note
    val youWon = v.bool("youWonToss") == true
    val choice = v.str("tossChoice")
    if (choice == null) {
        return note + " " + if (youWon) "You won the toss. Choose to bat or to bowl first." else "$winner won the toss and is choosing."
    }
    val word = if (choice == "bat") "bat" else "bowl"
    // "will bat first", not "chose to bat first": the server also begins the match itself when the toss winner lets the clock run out, and then nobody chose.
    return note + " " + if (youWon) "You won the toss and will $word first." else "$winner won the toss and will $word first."
}

/** Patch 220: just the coin, worded exactly as an ordinary match words it (ui/setup/TossScreen.kt: "You called heads. The coin landed heads."). */
private fun tossCoinNote(v: JsonObject): String {
    val youCall = v.bool("youCall") == true
    val call = v.str("tossCall") ?: return ""
    val coin = v.str("tossCoin") ?: return ""
    return if (youCall) "You called $call. The coin landed $coin."
    else "${v.str("tossCaller") ?: "The other captain"} called $call. The coin landed $coin."
}

/** Patch 216: "Score: 64 for 2 in 8.3 overs.", worded exactly as the ordinary match words it (MatchLines.scoreLine). */
internal fun scoreLine(v: JsonObject): String? {
    val score = v.obj("score") ?: return null
    return "Score: ${score.int("runs") ?: 0} for ${score.int("wickets") ?: 0} in ${score.int("overs") ?: 0}.${score.int("balls") ?: 0} overs."
}

/**
 * Patch 299: "Over 3, ball 3. " for the ball about to be bowled, so a ball he is asked for twice can be placed in the over by ear. Empty when the view has
 * no score to read, in which case the line simply says "Same ball." and nothing more.
 */
private fun ballPlaceLine(v: JsonObject?): String {
    val sc = v?.obj("score") ?: return ""
    val next = (sc.int("balls") ?: 0) + 1
    val over = (sc.int("overs") ?: 0) + if (next > 6) 1 else 0
    val ball = if (next > 6) 1 else next
    return "Over $over, ball $ball. "
}

/** "Target: 165.", as the ordinary match words it (MatchLines.targetLine). */
internal fun targetLine(v: JsonObject): String? = v.int("target")?.let { "Target: $it." }

/** "12 runs needed off 30 balls." and "Required run rate: 2.40 runs per over.", the ordinary match's own two lines (MatchLines.runsNeededLine, requiredRunRateLine). */
internal fun runsNeededLine(v: JsonObject): String? = chaseLines(v).firstOrNull()
internal fun requiredRunRateLine(v: JsonObject): String? = chaseLines(v).getOrNull(1)

/** Patch 216: "Win probability: India 62 percent, Australia 38 percent.", the ordinary match's own line (MatchLines.winProbabilityLine), from the server's WinProbability. */
internal fun winProbabilityLine(v: JsonObject): String? {
    val percent = v.int("winProbability") ?: return null
    val batting = v.str("battingTeam") ?: return null
    val bowling = v.str("bowlingTeam") ?: return null
    return "Win probability: $batting $percent percent, $bowling ${100 - percent} percent."
}

/** "Projected score: about 165, from the run rate so far and the wickets in hand.", the ordinary match's own line (MatchLines.projectedScoreLine). */
internal fun projectedScoreLine(v: JsonObject): String? =
    v.int("projectedScore")?.let { "Projected score: about $it, from the run rate so far and the wickets in hand." }

internal fun runRateLine(v: JsonObject): String? {
    val score = v.obj("score") ?: return null
    val overs = (score.int("overs") ?: 0) + (score.int("balls") ?: 0) / 6.0
    if (overs <= 0.0) return null
    val rate = (score.int("runs") ?: 0) / overs
    return "Current run rate: ${String.format(Locale.US, "%.2f", rate)} runs per over."
}

/** Second innings only: the runs needed and off how many balls, and the rate that needs, from the target and the overs limit the server sends. */
private fun chaseLines(v: JsonObject): List<String> {
    val score = v.obj("score") ?: return emptyList()
    val target = v.int("target") ?: return emptyList()
    val limit = v.int("oversLimit") ?: return emptyList()
    val runs = score.int("runs") ?: 0
    val ballsBowled = (score.int("overs") ?: 0) * 6 + (score.int("balls") ?: 0)
    val ballsLeft = maxOf(limit * 6 - ballsBowled, 0)
    val needed = maxOf(target - runs, 0)
    if (needed <= 0 || ballsLeft <= 0) return emptyList()
    val oversLeft = ballsLeft / 6.0
    return listOf(
        "${countOf(needed, "run")} needed off ${countOf(ballsLeft, "ball")}.",
        "Required run rate: ${String.format(Locale.US, "%.2f", needed / oversLeft)} runs per over."
    )
}

/**
 * Patch 216: the striker, the non-striker and the bowler with their figures, worded exactly as the ordinary match words them (MatchLines.strikerLine, nonStrikerLine and
 * bowlerLine): "Striker: Virat Kohli, 12 runs off 9 balls.", "Bowler: Jasprit Bumrah, 2.1 overs, 14 runs, 1 wicket." The figures are the server's own, from the match it is
 * playing; a server that does not send them yet simply shows nought rather than an invented number.
 */
internal fun battersLines(v: JsonObject): List<String> = listOfNotNull(
    v.str("striker")?.let { "Striker: $it, ${countOf(v.int("strikerRuns") ?: 0, "run")} off ${countOf(v.int("strikerBalls") ?: 0, "ball")}." },
    v.str("nonStriker")?.let { "Non-striker: $it, ${countOf(v.int("nonStrikerRuns") ?: 0, "run")} off ${countOf(v.int("nonStrikerBalls") ?: 0, "ball")}." },
    v.obj("bowler")?.str("name")?.let { name ->
        val overs = "${v.int("bowlerOvers") ?: 0}.${v.int("bowlerBalls") ?: 0} overs"
        "Bowler: $name, $overs, ${countOf(v.int("bowlerRuns") ?: 0, "run")}, ${countOf(v.int("bowlerWickets") ?: 0, "wicket")}."
    }
)

/** The format, the ground and who the opponent is: the online match's share of what "Match info" shows in an ordinary match. */
private fun infoLines(v: JsonObject): List<String> = listOfNotNull(
    v.str("format")?.let { "Format: $it." },
    v.str("stadium")?.let { "Ground: $it." },
    if (v.bool("opponentIsComputer") == true) "Your opponent is the computer." else null
)

/** Patch 209: the clock, in words, for the "Hear the clock" action. */
private fun clockLine(secondsLeft: Long, yourTurn: Boolean, phase: String): String = when {
    phase == "finished" -> "The match is over."
    // Patch 359: "nobody is waiting on you" sounds like a rebuke. Say what is true.
    !yourTurn -> "It is not your turn. There is no clock on you."
    secondsLeft <= 0L -> "No clock is running."
    secondsLeft == 1L -> "One second left to act."
    else -> "${countOf(secondsLeft.toInt(), "second")} left to act."
}

/** Patch 237: how long the phone asks the server to keep its question open, and the longest it will wait for the answer (the hold plus room for a slow network). */
private const val STATE_HOLD_MS = 12_000L
private const val STATE_ASK_MS = 25_000
// Patch 290: how long a stop waits, with nothing else on screen, while the ball that brought it on is being said. The result comes first; the pop-up follows it.
private const val HOLD_AFTER_BALL_MS = 1_500L

/**
 * Patch 522: how long before the server's deadline a page he is reading is closed, so the ball is never played for him from behind a page.
 *
 * Twenty seconds, not the net's own ten, because once the page is gone he still has to hear the delivery and play the ball, and a batter taken out of
 * the scorecard needs the same room as one who never opened it. The clock's own marks (thirty, ten, five and the rest) are said over a page as well, so
 * he is warned before it happens, and the line that closes the page says how long is left.
 */
private const val PAGE_NET_SECONDS = 20L

/** Patch 522: what a page is called when he is taken out of it, in one place so the match's own reason and the clock's net cannot drift apart. */
private fun pageName(page: String, confirmLeave: Boolean): String = when {
    confirmLeave -> "the leave question"
    page == "scorecard" -> "the scorecard"
    page == "info" -> "the match information"
    page == "field" -> "the field"
    page == "settings" -> "settings"
    page == "bowler" -> "the bowler choice"
    page == "chat" -> "the chat"
    page == "record" -> "the recording"
    // Patch 524: the call, so being taken out of it by the clock says which page it was.
    page == "call" -> "the call"
    else -> "another page"
}

/**
 * Patch 236: how long the match screen waits before asking the server again.
 *
 * The screen used to ask once a second from the first ball to the last, and the notification watcher asked every four and a half seconds as well, which came to about one
 * and a quarter requests a second for every player in a match. The server is one small free machine, so what the phone asks for is now matched to what can actually happen:
 * twice a second while the ball has left the bowler and is being played, because a fielding chance, an appeal or the end of the ball can arrive then and a chance's own window
 * is two seconds long; once a second on this player's own turn and while a ball is in play; and once every three seconds while nothing is happening, which is most of a slow
 * match - the toss, the other player choosing a bowler, a pick, a hold page, the Super Over nomination, and the end.
 */
private fun pollIntervalMs(v: JsonObject?): Long {
    if (v == null) return 1000L
    val phase = v.str("phase") ?: ""
    // The match is over: nothing more will happen.
    if (phase == "finished") return 3000L
    // The ball is being played. A chance's buzzes start when the phone is told about it, so this is the one wait worth halving.
    if (phase == "shot" || phase == "tap") return 500L
    // His own turn, or a ball in play that he is part of.
    if (v.bool("yourTurn") == true) return 1000L
    return when (phase) {
        "delivery", "fielding", "appeal", "review", "field_review", "run" -> 1000L
        // Waiting for the other player, or for a page he is reading: the toss, the bowler choice, a pick, a hold page, the Super Over nomination.
        else -> 3000L
    }
}

/**
 * Patch 533: "Nobody is watching." / "One person is watching." / "3 people are watching." - what the ping is followed by, in his own shape from 21 December.
 */
internal fun watchingCountLine(count: Int): String = when {
    count <= 0 -> "Nobody is watching."
    count == 1 -> "One person is watching."
    else -> "$count people are watching."
}

/** Patch 533: "Asha is watching." / "Asha and Ravi are watching." / "Asha, Ravi and Sam are watching." - the menu's own entry, by name. */
internal fun watchingNamesLine(names: List<String>): String = when {
    names.isEmpty() -> "Nobody is watching."
    names.size == 1 -> names[0] + " is watching."
    names.size == 2 -> names[0] + " and " + names[1] + " are watching."
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last() + " are watching."
}

/** The plain strings of a JSON array (anything that is not a string is skipped). */
internal fun JsonArray?.strings(): List<String> =
    this?.mapNotNull { runCatching { it.asString }.getOrNull() } ?: emptyList()

/**
 * The live online match (patches 196 and 200). The server plays the match; this screen asks it what is happening about once a second and shows what this player must do.
 *
 * Patch 200 gives it the ordinary match's interface and its toss. The toss is a step of its own before any play: the server draws the winner and the winner chooses bat or
 * bowl, so when this player won it the screen asks him, and when the other side won it says what they chose before the match carries on. The match screen itself now carries
 * what the ordinary match screen carries: the heading with the same TalkBack actions (Hear the score, Hear the last ball, Hear the situation, Hear the batters and the
 * bowler, Leave match), the teams, the toss, the score with the target, the runs needed and both rates, the striker, the non-striker and the bowler, the last ball and the
 * earlier balls of the innings, and the format and ground. As in an ordinary match, the bowling and batting screens are opened from the match screen ("Bowl", "Face next
 * ball") instead of appearing by themselves, so the top of the screen is seen and heard first; the server's clock is still running, so the time left is always on screen.
 *
 * Patch 281: this list had been wrong since patches 201-205. The scorecard, the field, the reviews and the coin call are all here now (the server draws the toss winner;
 * the player's choice is bat or bowl). What is still short of an ordinary match is the batting and bowling figures.
 */
@Composable
fun OnlineMatchScreen(matchId: String, onLeave: () -> Unit) {
    val services = LocalGameServices.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val refs = remember { MatchRefs() }
    // The match's sound (patch 198): the crowd bed while this screen is open, and every effect and line the view says happened (see OnlineMatchAudio).
    val audio = remember(services, matchId) { services?.let { OnlineMatchAudio(it) } }
    val soundOn = services?.settings?.soundEffects != false
    DisposableEffect(audio, soundOn) {
        if (soundOn) audio?.start() else audio?.stop()
        onDispose { audio?.stop() }
    }
    var view by remember { mutableStateOf<JsonObject?>(null) }
    var receivedAt by remember { mutableStateOf(0L) }
    var problem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notFound by remember { mutableStateOf(false) }
    var footwork by remember { mutableStateOf(FootworkType.FRONT_FOOT) }
    var memory by remember { mutableStateOf<BowlingSetupMemory?>(null) }
    var bowlSentBall by remember { mutableStateOf(-1) }
    var batDoneBall by remember { mutableStateOf(-1) }
    // Patch 273: the ball whose action the server refused. A refusal means the match is not where this phone thought it was, so the
    // ball is not marked done and the control opens again instead of the player tapping a button that does nothing.
    var refusedBall by remember { mutableStateOf(-1) }
    var confirmLeave by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    // Patch 201: which of the match's own pages is open ("scorecard", "info", or "" for the match screen itself).
    var page by remember(matchId) { mutableStateOf("") }
    // Patch 200: the toss is shown once per match, and each ball's screen is opened by this player rather than by the view arriving.
    var tossDone by remember(matchId) { mutableStateOf(TossShown.seen(matchId)) }
    var bowlReadyBall by remember(matchId) { mutableStateOf(-1) }
    // Patch 229: the pitch report comes before the toss, as it does in an ordinary match, and is read once per match.
    var reportDone by remember(matchId) { mutableStateOf(false) }
    var batReadyBall by remember(matchId) { mutableStateOf(-1) }
    // Patch 523: the ball whose swing has already gone to the server. Before that, backing out of the batting screen costs nothing: the ball is
    // still the server's own and waiting for him, and the same delivery is there when he comes back. After it, the server is timing his tap, so
    // closing the screen would leave it waiting for an answer that is never coming - a timeout he did not choose. Back is allowed on one side of
    // that line and refused in words on the other.
    var swingSentBall by remember(matchId) { mutableStateOf(-1) }
    // Patch 227: what the server said about the arrangement just set, shown on the match screen afterwards in an ordinary match's own place and words, and cleared as soon
    // as the next ball is bowled, exactly as an ordinary match clears it (ui/match/MatchScreen.kt, fieldMessage).
    var fieldMessage by remember(matchId) { mutableStateOf("") }
    // Patch 518: the ping. Its own flag rather than the shared busy one, because a measurement on a bad line can take a few seconds and nothing else
    // on the screen should be waiting behind it.
    var pinging by remember(matchId) { mutableStateOf(false) }
    // Patch 518: whether a screen reader is running. It decides how a two-finger gesture reaches this screen (see MatchGestures.kt), and it is read
    // once, from the same manager the rest of the game reads.
    val touchExploration = remember(context) {
        (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    }
    // Patch 519: which chat lines have been read out, so a message is said once, and whether the conversation that was already there when this screen
    // opened has been taken in silently - it has, because opening a match must not read out everything said before it.
    var chatSaid by remember(matchId) { mutableStateOf(emptySet<Long>()) }
    var chatSeeded by remember(matchId) { mutableStateOf(false) }
    // Patch 520: the voice messages that have been played, one at a time and in the order they arrived, and this phone's own copy of every recording it has
    // fetched. The copies are held in memory for as long as this screen is open - that is what makes a voice message replayable from the panel after the
    // server's three minutes are up - and nothing is written to disk, so they go when the match screen goes.
    var voiceDone by remember(matchId) { mutableStateOf(emptySet<Long>()) }
    var voiceCopies by remember(matchId) { mutableStateOf(mapOf<Long, ByteArray>()) }

    val v = view
    val phase = v?.str("phase") ?: ""
    val role = v?.str("role") ?: ""
    val yourTurn = v?.bool("yourTurn") == true
    val prompt = v?.str("prompt") ?: ""
    val lastBall = v?.str("lastBall") ?: ""
    // Patch 235: the bowling side's own delivery, in an ordinary match's own words, after the ball.
    val yourDelivery = v?.arr("yourDelivery").strings() ?: emptyList()
    val ballNo = v?.int("ballNo") ?: 0
    refs.ballNo = ballNo
    // Patch 305: an ordinary match clears the carried-over bowling setup the moment the over changes, so a new over always starts
    // fresh (PitchingScreen's own doc comment states that rule). This screen kept it for the whole match, which is how a new over's
    // bowler of the other style was handed the previous bowler's variation. Same rule here.
    val overNow = v?.obj("score")?.int("overs") ?: 0
    LaunchedEffect(overNow) { memory = null }

    // Patch 349: he cannot be asked to play a ball from behind a page. The scorecard, the match information, the field, settings
    // and the leave question are all full screens that return before the ball screens do, so while one of them is open the server
    // can be waiting on him and the phone cannot draw the screen that answers it: the clock runs out, the server plays the ball for
    // him, and neither phone says why. The ordinary match has no such hole, because there the ball screen simply takes the screen.
    //
    // Patch 522: THAT RULE WAS TOO WIDE, AND IT IS THE BUG HE REPORTED ON 20 DECEMBER. It closed every page the moment it was his turn,
    // and his turn is most of a match: while he bats the server is waiting on him from the moment the delivery is ready until he plays
    // it, and while he bowls it is waiting from the moment the over's ball is his. So Scorecard, Match info, Settings, Leave match,
    // Set field and Change bowler were opened and shut inside a single frame - buttons that felt like they would not take a tap - and
    // the only control left on the match screen was "Face next ball". A page now closes only when the match is asking for something that
    // ONLY its own screen can give, because those screens are drawn after the pages and a page would hide them: the toss, the bowler
    // choice, the batting side's pick, the run page, the Super Over, a fielding chance, and the umpires' reviews. His own turn is not a
    // reason by itself: the clock's own net below closes any page with twenty seconds still to play, which is what keeps the ball from
    // being played for him. He is told which page and why, as before.
    LaunchedEffect(phase, yourTurn, page, confirmLeave) {
        if (page.isEmpty() && !confirmLeave) return@LaunchedEffect
        if (phase.isEmpty() || phase == "finished") return@LaunchedEffect
        val why = when {
            phase == "toss" -> "the toss is next"
            yourTurn && phase == "bowler" -> "the over is over and you have to choose who bowls the next one"
            yourTurn && phase == "pick" -> "you have to choose your batters"
            yourTurn && phase == "run" -> "the ball is there to run"
            phase == "super_over" -> "the match is tied and your Super Over team has to be chosen"
            yourTurn && phase == "fielding" -> "a chance has come to you"
            page == "bowler" && v?.bool("canChangeBowler") != true -> "the over has started, so the bowler cannot be changed now"
            phase == "appeal" || phase == "review" || phase == "field_review" -> "the umpires are looking at it"
            else -> null
        } ?: return@LaunchedEffect
        val left = pageName(page, confirmLeave)
        page = ""
        confirmLeave = false
        services?.announceSpoken("Back to the match. You were taken out of $left because $why.")
    }
    // Patch 227: cleared when the next ball is bowled, as an ordinary match clears it.
    // Patch 273: a new ball clears this ball's marks. Before this they were only ever set, so a ball whose action the server refused
    // left its screen shut for good: every tap on "Face next ball" or "Bowl" did nothing and the server played the ball for him.
    LaunchedEffect(ballNo) {
        fieldMessage = ""
        bowlSentBall = -1
        batDoneBall = -1
        refusedBall = -1
        // Patch 523: a new ball has had no swing sent for it, so its batting screen can be backed out of until one is.
        swingSentBall = -1
    }
    // Patch 214: the fielding chance, held still for as long as its facts are the same (see the fielding branch below). This screen asks the server about once a second and
    // each answer used to build a brand-new CatchChance object; the ordinary catch screen restarts its voice, its buzzes and its clock whenever the chance it was given
    // changes, so with a fresh object every second the buzzes began again from the first one and a swipe was judged against a clock that had just been put back to zero.
    // The ordinary match hands the screen one object for the whole chance, and from here on this one does too.
    val fieldingJson = v?.obj("fielding")
    val fieldingKey = fieldingJson?.toString()
    val fieldingChance = remember(fieldingKey) { chanceFrom(fieldingJson) }
    // Patch 215: the milestone pop-up's words, held still while they are the same, for the same reason: the ordinary pop-up restarts its applause and its voice whenever the
    // milestone object it was given changes, and this screen replaces the view about once a second.
    val holdJson = v?.obj("hold")
    val holdKey = holdJson?.toString()
    val holdMilestone = remember(holdKey) {
        if (holdJson?.str("kind") == "milestone") {
            Milestones.Milestone(holdJson.str("title") ?: "", holdJson.arr("lines")?.strings() ?: emptyList())
        } else {
            null
        }
    }
    val nowMs = System.currentTimeMillis()
    val secondsLeft = if (v == null || phase == "finished") 0L else maxOf(0L, (v.long("secondsLeft") ?: 0L) - (nowMs - receivedAt) / 1000L + tick * 0L)
    // The toss step: while the server waits for the coin or the winner's choice, or once before the first ball, to say what the other side chose.
    // Patch 207: while the server is still in the toss phase this page always shows, even if this phone had already marked the toss as seen. A stale screen otherwise
    // leaves the bat-or-bowl buttons in place of the coin, and the server refuses those until the coin has been called.
    val tossStep = v != null && phase != "finished" &&
        (phase == "toss" || (!tossDone && v.str("tossChoice") != null && ballNo == 0))
    // Whether this player's own ball screen (the pitch screen or the batting screen) is open, so the page behind it does not speak over it.
    val ballScreenOpen = yourTurn && (
        (phase == "delivery" && role == "bowling" && bowlReadyBall == ballNo && bowlSentBall != ballNo) ||
            ((phase == "shot" || phase == "tap") && role == "batting" && batReadyBall == ballNo && batDoneBall != ballNo)
        )

    // Patch 223: the tie and the start of the Super Over are said once each, in the ordinary match's own words (SuperOver.tieAnnouncement, SuperOver.startAnnouncement).
    val superOverSay = if (v == null) "" else if (phase == "super_over") {
        "tie " + (v.int("superOverRound") ?: 0)
    } else if ((v.int("superOverRound") ?: 0) > 0 && phase != "finished") {
        "start " + (v.int("superOverRound") ?: 0)
    } else {
        ""
    }
    LaunchedEffect(superOverSay) {
        when {
            superOverSay.startsWith("tie ") -> {
                v?.obj("superOver")?.str("announce")?.let { services?.announceSpoken(it) }
            }
            superOverSay.startsWith("start ") -> {
                val team = v?.str("battingTeam") ?: "The batting side"
                val bowler = v?.obj("bowler")?.str("name") ?: "the bowler"
                services?.announceSpoken("Super Over. $team bat first, facing $bowler. One over, two wickets.")
            }
        }
    }

    val accept: (ApiResult) -> Unit = { res ->
        val json = res.json
        if (res.ok && json != null) {
            problem = ""
            if (json.bool("changed") != false) {
                view = json
                receivedAt = System.currentTimeMillis()
                refs.lastSeq = json.long("seq") ?: refs.lastSeq
                audio?.onView(json)
            }
        } else if (res.error == "no_match") {
            notFound = true
        } else {
            problem = res.message
        }
    }
    val refresh: () -> Unit = {
        scope.launch { accept(OnlineApi.call("GET", "/api/match/state?id=$matchId", null, 20_000)) }
    }
    val post: (String, Map<String, Any?>) -> Unit = { action, extra ->
        if (!busy) {
            busy = true
            scope.launch {
                val body = LinkedHashMap<String, Any?>()
                body["id"] = matchId
                body.putAll(extra)
                val res = OnlineApi.call("POST", "/api/match/$action", body, 20_000)
                busy = false
                if (res.ok) {
                    message = ""
                } else {
                    message = res.message
                    services?.announceSpoken(res.message)
                }
                refresh()
            }
        }
    }
    // Patch 534: an action that has to follow another one. The review screen says "no review" and says it has played that out in the same breath, and post()
    // refuses anything while one action is already on its way, so the second half of that answer was dropped every single time: the server, which waits for the
    // side that turned a review down to say it has finished, then waited out its sixty-second backstop, and neither player could do anything for that minute.
    // That is the stall he hit after a wicket, on the way straight on to the next batsman. A follow-up waits its turn instead of being thrown away; the
    // one-action-at-a-time rule stays, because it is what stops a double tap playing two balls.
    val postNext: (String, Map<String, Any?>) -> Unit = { action, extra ->
        scope.launch {
            var waited = 0L
            while (busy && waited < 5_000L) {
                delay(40L)
                waited += 40L
            }
            post(action, extra)
        }
    }

    // Patch 273: what to say when the server refuses an action because the match is not where this phone thought it was. The phone asks
    // again at once afterwards, so he is told where the match actually is rather than left with a message and a control that does nothing.
    val refusedWords = { res: ApiResult ->
        if (res.error == "not_now" || res.error == "not_your_turn") "The match has moved on. Here is where it is now." else res.message
    }

    // Running between the wickets (patch 224): the server asks him to run only if his own settings say he takes his own runs, as an ordinary match does.
    LaunchedEffect(services?.settings?.manualRunning) {
        // Patch 340: true means MANUAL, anything else means AUTO. It used to test for false, so a phone whose settings had
        // not loaded yet told the server MANUAL, the opposite of what it meant, and a person who does not take his own runs
        // could have been given a run page he never asked for. The fielding and difficulty lines below already default the
        // safe way round; this now matches them.
        val mode = if (services?.settings?.manualRunning == true) "MANUAL" else "AUTO"
        OnlineApi.call("POST", "/api/match/running", mapOf("id" to matchId, "runningMode" to mode), 20_000)
    }

    // Manual fielding (patch 204): the server needs to know how this player fields, so it can offer him the chances an ordinary match offers him.
    // Patch 275: this player's own difficulty, so a match between two people is played at each man's own level rather than both at the match's.
    LaunchedEffect(services?.settings?.difficulty) {
        val level = services?.settings?.difficulty?.name ?: "MEDIUM"
        OnlineApi.call("POST", "/api/match/difficulty", mapOf("id" to matchId, "difficulty" to level), 20_000)
    }

    LaunchedEffect(services?.settings?.fieldingMode) {
        val mode = services?.settings?.fieldingMode?.name ?: "AUTOMATIC"
        OnlineApi.call("POST", "/api/match/fielding", mapOf("id" to matchId, "fieldingMode" to mode), 20_000)
    }

    // Patch 236: ask the server as often as the match needs and no more - twice a second while the ball is in the batter's hands, once a second on his own turn and while
    // a ball is in play, and once every three seconds when nothing is happening.
    // Patch 237: and let the server keep the question open instead of answering "nothing has changed" at once, so a ball, a chance, an appeal or a timeout reaches the phone
    // as it happens instead of at the next tick of its own clock. A held question that comes back with nothing simply asks again straight away, because one held question is
    // one request, not one a second. If holding ever fails twice in a row the phone goes back to asking at the intervals above, so a network that will not hold a connection
    // can never leave him waiting for an answer that is not coming.
    LaunchedEffect(matchId) {
        var failures = 0
        var badHolds = 0
        var holdMs = STATE_HOLD_MS
        while (true) {
            val ask = "/api/match/state?id=$matchId&seq=${refs.lastSeq}" + if (holdMs > 0L) "&wait=$holdMs" else ""
            val res = OnlineApi.call("GET", ask, null, if (holdMs > 0L) STATE_ASK_MS else 20_000)
            if (res.ok) {
                failures = 0
                badHolds = 0
            } else {
                failures++
                if (holdMs > 0L && ++badHolds >= 2) holdMs = 0L
            }
            if (res.ok || failures >= 3 || res.error == "no_match") accept(res)
            if (notFound) break
            // Patch 237: a held question that came back with nothing asks again at once; a view that really changed asks again in a moment, so that a question is open almost
            // all the time and the next change goes out the moment it happens. Only when holding is off does the phone fall back to the intervals above.
            val changedNow = res.ok && res.json?.bool("changed") != false
            val heldNothing = res.ok && res.json?.bool("changed") == false && res.json?.bool("held") == true
            delay(
                when {
                    heldNothing -> 200L
                    holdMs > 0L && changedNow -> 300L
                    else -> pollIntervalMs(view)
                }
            )
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }

    // What is said aloud: each ball's description, and what this player must do or is waiting for.
    // Patch 208: the ball is spoken once, and only while this player is on the match screen to hear it - never over the bowling or batting screen, which is showing
    // the delivery itself, and never twice when he comes back to the match screen. The ordinary match works the same way: the gesture screen plays the delivery,
    // that screen closes, and only then does the match screen say what the ball did.
    var spokenBall by remember(matchId) { mutableStateOf(-1) }
    var ballViewSeen by remember(matchId) { mutableStateOf(false) }
    LaunchedEffect(lastBall, ballNo, ballScreenOpen, tossStep, page, v != null) {
        if (v == null) return@LaunchedEffect
        if (!ballViewSeen) {
            // Opening the screen on a match already under way: the last ball is there to read, and is not spoken over the top of it.
            ballViewSeen = true
            spokenBall = ballNo
            return@LaunchedEffect
        }
        // Patch 290: a hold says the ball itself (see the hold branch below), so the ball is not said twice here and cannot be talked over by a stop's own words.
        if (lastBall.isNotEmpty() && ballNo > 0 && spokenBall != ballNo && !ballScreenOpen && !tossStep && page.isEmpty() && phase != "hold") {
            spokenBall = ballNo
            // Patch 235: the bowling side hears his own delivery with the ball, so he does not have to swipe to find out what he bowled.
            services?.announceSpoken(
                if (yourDelivery.isNotEmpty()) "$lastBall Your delivery: ${yourDelivery.joinToString(" ")}" else lastBall
            )
        }
    }
    // Patch 351: whether the run page is open on this phone. The page says everything the run needs in its own voice - where the
    // ball went, who is closing in and where he stands, the risk, and the five seconds - and in the ordinary match it is a page
    // like any other: the match screen under it is quiet. Online it was not, so "Run, or stay?" and the clock marks talked over
    // the opening line and over every "One run completed, he has picked it up at mid wicket" that followed it. That is what he
    // heard as the run page never telling him where the ball went or who was fielding it.
    // Patch 495: and only on the phone that is batting. The page belongs to the batter, so the bowling side is not on it and the match screen under it is
    // the only thing it has: it says the server's own line for the wait ("X is deciding whether to run.") and the clock, exactly as it does while the other
    // side plays a shot. Before this, the bowling side was drawn a page saying the run could not be shown, with a button the server refuses.
    val runPageOpen = v != null && phase == "run" && yourTurn
    // Patch 358: a fielding chance that could not be drawn on this phone. Its page says its own words and shows its own countdown, so the match
    // screen under it stays quiet, exactly as it does under the run page.
    val fieldingPageOpen = v != null && phase == "fielding" && yourTurn && fieldingChance == null
    // Patch 290: keyed on spokenBall too, so this runs again the moment the ball has been said.
    LaunchedEffect(phase, yourTurn, ballNo, ballScreenOpen, tossStep, page, spokenBall, runPageOpen) {
        // The pitch and batting screens speak for themselves when they are open, the toss step says its own line, and the scorecard and Match info pages speak for themselves.
        // Patch 215: a pop-up (a milestone, the innings break) says its own words, so the match screen does not read the same lines over the top of it.
        // Patch 290: and never before the ball that came with it has been said. A prompt half a second behind a six-word result line used to cut the result off, with no
        // review and no pop-up anywhere near it, which is the other half of what he reported.
        if (prompt.isNotEmpty() && !ballScreenOpen && !tossStep && page.isEmpty() && phase != "finished" && phase != "hold" && phase.isNotEmpty() &&
            !runPageOpen && !fieldingPageOpen &&
            // Patch 359: the toss page says the same words itself when it opens ("You call the coin. Heads or tails." / "X is calling the coin."),
            // so the server's prompt is not announced over the top of it. One moment, one voice.
            phase != "toss" &&
            (lastBall.isEmpty() || spokenBall == ballNo)
        ) {
            delay(500)
            services?.announceSpoken(prompt)
        }
    }
    // Patch 519: a message from the other player is read out as it arrives, and the match's own sound steps out of the way for it for as long as reading it
    // takes (SoundEngine.voiceHoldFor: the same hold a voice message uses, which is the rule the whole engine follows - the words always win). Nothing is
    // read out over a ball screen or over a page, because the player is busy there and the chat page has the message itself; it is said when he is back.
    val chatLines = chatLinesOf(v)
    LaunchedEffect(chatLines.joinToString(",") { it.id.toString() }, page, ballScreenOpen, v != null) {
        if (v == null) return@LaunchedEffect
        if (!chatSeeded) {
            chatSeeded = true
            chatSaid = chatLines.map { it.id }.toSet()
            return@LaunchedEffect
        }
        var said = chatSaid
        for (line in chatLines) {
            if (line.id in said) continue
            said = said + line.id
            if (line.mine || line.voice) continue
            if (page.isNotEmpty() || ballScreenOpen) continue
            val spoken = "Message from " + line.from + ": " + line.text
            // Patch 520: the chime he chose, inside the same hold as the words, and a moment for it to finish before the read-out starts.
            services?.sound?.voiceHoldFor((spoken.length * 65L + 1_400L).coerceIn(2_000L, 20_000L))
            services?.sound?.playChatChime()
            delay(380L)
            services?.announceSpoken(spoken)
        }
        chatSaid = said
    }

    // Patch 520: a voice message plays as it arrives, without being asked for, and the match's own sound steps out of its way for as long as it plays
    // (ChatVoicePlayer holds the crowd, the music and any commentary down under it). One at a time and in the order they arrived; nothing plays over a ball
    // screen or over a page, because the player is busy there and the chat page has the recording with its own Play button.
    //
    // With a screen reader running the sender is named first and the recording starts a moment later, so TalkBack's own sentence is not talking over the
    // first words of the message - the same reason the batting screen gives its lead-in longer when a screen reader is running.
    val voicePlayer = remember(matchId) { ChatVoicePlayer(services) }
    DisposableEffect(matchId) { onDispose { voicePlayer.stop() } }
    LaunchedEffect(chatLines.joinToString(",") { it.id.toString() }, page, ballScreenOpen) {
        if (page.isNotEmpty() || ballScreenOpen) return@LaunchedEffect
        for (line in chatLines) {
            if (!line.voice || line.mine || line.id in voiceDone) continue
            voiceDone = voiceDone + line.id
            if (touchExploration) {
                services?.announceSpoken("Voice message from " + line.from + ".")
                delay(1_600L)
            }
            val kept = voiceCopies[line.id]
            val bytes = kept ?: run {
                val got = OnlineApi.download("/api/match/chat-audio?id=" + matchId + "&msg=" + line.id)
                val fetched = got.bytes
                if (!got.ok || fetched == null) null else fetched.also { voiceCopies = voiceCopies + (line.id to it) }
            }
            if (bytes == null) continue
            // Waited for, not left running: the next one starts only when this one has finished, so two can never talk over each other.
            val finished = CompletableDeferred<Unit>()
            voicePlayer.play(context, bytes) { finished.complete(Unit) }
            finished.await()
        }
    }

    // Patch 209: the clock, said aloud. An online match runs on the server's clock (the toss, the bowler choice, the delivery, the shot, the appeal, the review), and
    // three timeouts in a row lose the match, so a player who cannot see the screen must not have to guess how long he has. Said at these marks, once each, and it is
    // said even while the bowling or batting screen is open, because that is exactly when he is acting against the clock.
    var clockSaid by remember(matchId) { mutableStateOf(0L) }
    var clockTurn by remember(matchId) { mutableStateOf("") }
    LaunchedEffect(secondsLeft, yourTurn, phase, ballNo, runPageOpen) {
        // Each phase of each ball is its own deadline, so the marks start again for a new one.
        val turn = "$phase|$ballNo"
        if (turn != clockTurn) {
            clockTurn = turn
            clockSaid = 0L
        }
        // Patch 351: the run page keeps its own clock in its own words ("You have five seconds", then five, four, three), and the
        // server's marks are said straight over it. The bowling side still hears them: it has nothing else on its screen.
        if (runPageOpen || fieldingPageOpen) return@LaunchedEffect
        if (secondsLeft <= 0L || !yourTurn || phase == "finished") return@LaunchedEffect
        val mark = listOf(30L, 10L, 5L, 3L, 2L, 1L).firstOrNull { it == secondsLeft } ?: return@LaunchedEffect
        if (clockSaid == mark) return@LaunchedEffect
        clockSaid = mark
        services?.announceSpoken(if (mark == 1L) "One second left." else "${countOf(mark.toInt(), "second")} left.")
    }
    // The clock's safety net (patch 200): if this player's turn is nearly out and he has not opened the ball screen himself, it opens for him rather than the server
    // playing the ball for him (three timeouts in a row lose the match). The screen then speaks for itself, as it does in an ordinary match.
    //
    // Patch 522: this is now the only thing that closes a page on its own, and it closes it with twenty seconds still to play rather than ten. Patch 349 closed every
    // page the instant it was his turn, which is what he reported; patch 519 had let only the chat and the recording through. A page is closed here before the clock can
    // run out under it, the ball screen opens in the same moment so he has the time to play the ball, and he is told which page it was and how long is left, so
    // nothing vanishes under him without a word.
    LaunchedEffect(phase, ballNo, yourTurn, secondsLeft, page, confirmLeave) {
        if (!yourTurn || phase == "finished") return@LaunchedEffect
        val reading = page.isNotEmpty() || confirmLeave
        val netFrom = if (reading) PAGE_NET_SECONDS else 10L
        if (secondsLeft < 1L || secondsLeft > netFrom) return@LaunchedEffect
        if (reading) {
            val left = pageName(page, confirmLeave)
            val sayIt = !ballScreenOpen
            page = ""
            confirmLeave = false
            if (sayIt) {
                services?.announceSpoken(
                    "Your turn is nearly up, so you were taken out of " + left + ". You have " +
                        countOf(PAGE_NET_SECONDS.toInt(), "second") + " to play this ball."
                )
            }
        }
        if (!ballScreenOpen) {
            // Patch 273: the net is the last chance before the server plays the ball for him, so it clears this ball's mark as well.
            // Without that it could not open the screen it exists to open, because the mark it cannot clear was what kept it shut.
            if (phase == "delivery" && role == "bowling") {
                bowlReadyBall = ballNo
                bowlSentBall = -1
            }
            if ((phase == "shot" || phase == "tap") && role == "batting") {
                batReadyBall = ballNo
                batDoneBall = -1
            }
        }
    }
    LaunchedEffect(phase) {
        if (phase == "finished") {
            val result = view?.obj("result")
            val change = result?.int("ratingChange") ?: 0
            val extra = if (change > 0) " Your rating went up by $change." else if (change < 0) " Your rating went down by ${-change}." else ""
            // Patch 212: the result, then the Player of the match, in one announcement, as the ordinary match says them (MatchScreen.concludeMatchOrSuperOver). The
            // award comes from the server once it sends one; a server that sends none leaves it out rather than inventing a name.
            val pom = result?.obj("playerOfTheMatch")?.str("name")?.let { awardLine(result) }
            delay(800)
            services?.announceSpoken((result?.str("text") ?: "The match is over.") + (pom?.let { " $it" } ?: "") + extra)
        }
    }

    BackHandler {
        // Patch 359: a blind player has no "bottom of the screen"; the action is in his swipe menu.
        message = "Choose Leave match if you want to leave."
        services?.announceSpoken(message)
    }

    // ---------------------------------------------------------------- the toss

    // Patch 229: the pitch report first, exactly as an ordinary match shows it before the coin (ui/setup/TossScreen.kt: the report, then the toss). The ordinary screen, built
    // from this match's own ground and the weather the server rolled for it, with the ordinary commentators and the ordinary "Continue to the toss". The server holds the toss
    // until both players have read it, so nothing is called for a player who is still reading.
    if (v != null && tossStep && !reportDone) {
        val ground = v.str("stadiumId")?.let { StadiumData.getStadiumById(it) }
        if (ground != null) {
            PitchReportScreen(
                stadium = ground,
                onContinue = {
                    reportDone = true
                    post("ready", emptyMap())
                },
                onBack = { confirmLeave = true },
                givenWeather = weatherOf(v)
            )
            return
        }
        if (v.str("stadiumId") == null) {
            // An older server has no ground to report on: go straight to the toss, and tell it the report is read so the toss is not held for it.
            LaunchedEffect(Unit) {
                reportDone = true
                post("ready", emptyMap())
            }
        }
    }

    if (v != null && tossStep) {
        TossStep(
            v = v,
            problem = problem,
            notice = message,
            busy = busy,
            secondsLeft = secondsLeft,
            confirmLeave = confirmLeave,
            onCall = { side -> post("call", mapOf("call" to side)) },
            // Patch 354: the flip is the other captain's action, the way an ordinary match has it.
            onFlip = { post("flip-coin", emptyMap()) },
            onChoose = { decision ->
                TossShown.mark(matchId)
                tossDone = true
                post("toss", mapOf("decision" to decision))
            },
            onContinue = {
                TossShown.mark(matchId)
                tossDone = true
            },
            onAskLeave = { confirmLeave = true },
            onForfeit = {
                scope.launch {
                    OnlineApi.call("POST", "/api/match/forfeit", mapOf("id" to matchId), 20_000)
                    onLeave()
                }
            },
            onStay = { confirmLeave = false }
        )
        return
    }

    // ---------------------------------------------------------------- the bowler for the over (patch 231)

    // An ordinary match stops between overs on "Select your next bowler" (or "Select your opening bowler"): a screen of its own, each row a bowler with his figures. Online
    // had the same choice as a row of buttons on the match screen with only his rating and overs, and an extra "keep him" button offline does not have. This is the same
    // screen offline shows, filled from the same list (MatchSimulation.bowlerChoices) and the same figures.
    if (v != null && phase == "bowler" && yourTurn && page.isEmpty() && v.arr("bowlerOptions").objects().isNotEmpty()) {
        BowlerChoiceFrom(v) { chosen -> post("bowler", mapOf("bowlerId" to chosen.id)) }
        return
    }

    // Patch 358: the bowler choice, when the list of bowlers did not arrive. Nothing safe to answer with, so it says what is being asked.
    if (v != null && phase == "bowler" && yourTurn && page.isEmpty() && v.arr("bowlerOptions").objects().isEmpty()) {
        BackHandler { confirmLeave = true }
        PageColumn {
            PageHeading("Choose the bowler")
            Gap(8)
            Text(
                "The bowlers to choose from did not arrive on this phone. The clock will keep the bowler it has if nobody chooses.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (prompt.isNotEmpty()) Text(prompt, style = MaterialTheme.typography.bodyLarge)
            if (secondsLeft > 0) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    // Patch 232: the same screen, opened by the optional "Change bowler" button an ordinary match offers until the over's first ball.
    if (v != null && page == "bowler" && v.bool("canChangeBowler") == true && v.arr("bowlerOptions").objects().isNotEmpty()) {
        BackHandler { page = "" }
        BowlerChoiceFrom(v) { chosen ->
            page = ""
            post("bowler", mapOf("bowlerId" to chosen.id))
        }
        return
    }

    // ---------------------------------------------------------------- the batting side's own picks (patch 234)

    // An ordinary match makes the batting side pick his own openers at the start of his innings and his own next batter after a wicket (ui/match/SelectionScreens.kt
    // OpenerSelectionScreen and NewBatsmanScreen). Online the engine picked both for him. These are the same two screens, filled from the same lists.
    val pickJson = v?.obj("pick")
    if (v != null && phase == "pick" && yourTurn && pickJson != null) {
        val picked = pickJson.arr("players").objects().map { p ->
            Player(
                id = p.str("id") ?: "",
                teamId = v.str("yourTeamId") ?: "",
                name = p.str("name") ?: "Batter",
                role = runCatching { PlayerRole.valueOf((p.str("role") ?: "").uppercase()) }.getOrDefault(PlayerRole.BATSMAN),
                battingRating = p.int("battingRating") ?: 50,
                bowlingRating = p.int("bowlingRating") ?: 50,
                fieldingRating = p.int("fieldingRating") ?: 50,
                bowlingStyle = runCatching { BowlingStyle.valueOf((p.str("style") ?: "").uppercase()) }.getOrDefault(BowlingStyle.PACE)
            )
        }
        if (picked.isNotEmpty()) {
            if (pickJson.str("kind") == "openers") {
                OpenerSelectionScreen(
                    players = picked,
                    onConfirm = { striker, nonStriker ->
                        post("openers", mapOf("strikerId" to striker.id, "nonStrikerId" to nonStriker.id))
                    }
                )
            } else {
                val d = pickJson.obj("dismissal")
                NewBatsmanScreen(
                    dismissal = PendingDismissal(
                        playerId = d?.str("playerId") ?: "",
                        playerName = d?.str("playerName") ?: "The batter",
                        runs = d?.int("runs") ?: 0,
                        ballsFaced = d?.int("ballsFaced") ?: 0,
                        dismissalType = runCatching { DismissalType.valueOf((d?.str("type") ?: "").uppercase()) }.getOrDefault(DismissalType.BOWLED),
                        dismissedBy = d?.str("dismissedBy") ?: "",
                        caughtBy = d?.str("caughtBy"),
                        caughtAt = d?.str("caughtAt")
                    ),
                    scoreLine = scoreLine(v) ?: "",
                    players = picked,
                    onConfirm = { batsman -> post("batsman", mapOf("batsmanId" to batsman.id)) }
                )
            }
            return
        }
    }

    // Patch 358: the batting side's pick, when the list of players did not arrive or came through empty. There is no safe one-tap answer to a
    // choice like this, so the page says what is being asked and how long is left, and the clock makes the choice as it always did.
    if (v != null && phase == "pick" && yourTurn && (pickJson == null || pickJson.arr("players").objects().isEmpty())) {
        BackHandler { confirmLeave = true }
        PageColumn {
            PageHeading(if (pickJson?.str("kind") == "openers") "Choose the openers" else "Choose the next batter")
            Gap(8)
            Text(
                "The batters to choose from did not arrive on this phone, so there is nothing to pick from. The clock will make the choice if nobody does.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (prompt.isNotEmpty()) Text(prompt, style = MaterialTheme.typography.bodyLarge)
            if (secondsLeft > 0) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    // ---------------------------------------------------------------- the interactive screens

    if (v != null && phase == "delivery" && yourTurn && role == "bowling" && bowlSentBall != ballNo && bowlReadyBall == ballNo) {
        val bowlerInfo = v.obj("bowler")
        val bowler = playerOf(
            bowlerInfo?.str("id"), bowlerInfo?.str("name"), PlayerRole.BOWLER,
            styleOf(bowlerInfo?.str("style")), bowlerInfo?.int("rating") ?: 60
        )
        androidx.compose.runtime.key(ballNo) {
            PitchingScreen(
                bowler = bowler,
                onDeliveryResolved = { },
                onBack = {
                    // Patch 523: back to the match screen, which is what an ordinary match's bowling screen does (ui/match/MatchScreen.kt's
                    // BackHandler around showPitchingScreen). Nothing has been sent to the server at this point - the ball is only bowled when he
                    // bowls it - so this costs him nothing, and the setup he has chosen so far is kept for when he opens it again (memory).
                    // Patch 359 had it say "Choose Leave match if you want to leave", which was a door that did not open: Leave match is on the
                    // match screen, and this screen had no way back to it.
                    bowlReadyBall = -1
                    services?.announceSpoken("Back to the match. Nothing has been bowled. Choose Bowl when you are ready.")
                },
                initialSetup = memory,
                onSetupChanged = { memory = it },
                freeHitFollowsNoBall = true,
                showResult = false,
                onRawBowl = { raw ->
                    bowlSentBall = refs.ballNo
                    scope.launch {
                        val res = OnlineApi.call(
                            "POST", "/api/match/bowl",
                            mapOf(
                                "id" to matchId, "angle" to raw.angle.name, "line" to raw.line.name, "variation" to raw.variation.name,
                                "speedKmh" to raw.speedKmh, "lengthFraction" to raw.lengthFraction, "maxLengthFraction" to raw.maxLengthFraction,
                                "swing" to raw.swing.name
                            ),
                            20_000
                        )
                        if (!res.ok) {
                            // Patch 273: the ball was not bowled, so this ball is not sent and the bowling screen opens again.
                            bowlSentBall = -1
                            refusedBall = refs.ballNo
                            message = refusedWords(res)
                            services?.announceSpoken(message)
                        }
                        refresh()
                    }
                }
            )
        }
        return
    }

    if (v != null && (phase == "shot" || phase == "tap") && yourTurn && role == "batting" && batDoneBall != ballNo && batReadyBall == ballNo) {
        val batter = playerOf(v.str("strikerId"), v.str("striker"), PlayerRole.BATSMAN, BowlingStyle.PACE, 30)
        val screenReader = remember {
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            manager?.isTouchExplorationEnabled == true
        }
        // Patch 523: Back out of a ball he has not played yet, which is what the ordinary match's BackHandler around showBattingScreen does
        // (ui/match/MatchScreen.kt). It is allowed only while the phone can prove nothing has gone to the server: before the swing, the ball is still
        // waiting for him and the same delivery comes back when he reopens the screen. Once the swing has gone the server is timing his tap, so the
        // screen stays and Back says why, rather than closing it silently and leaving the server to time out on an answer that is never coming.
        BackHandler {
            if (swingSentBall == ballNo) {
                services?.announceSpoken(
                    "Your swing has already gone to the server, so this screen cannot be closed. Tap on the fifth pulse. " +
                        "Closing it now would count as a timeout."
                )
            } else {
                batReadyBall = -1
                services?.announceSpoken(
                    "Back to the match. This ball has not been played yet, so it is still waiting. Choose Face next ball when you are ready."
                )
            }
        }
        androidx.compose.runtime.key(ballNo) {
            BattingScreen(
                batsman = batter,
                footwork = footwork,
                generateDelivery = { buildReveal(v) },
                onBallPlayed = { _, decision, _ ->
                    // A shot with timing was already sent when its timer started. Only a shot that is left alone ends here.
                    if (decision.shot == NamedShot.LEAVE) {
                        // Patch 523: the ball is being let go, so from this moment the screen is not his to close.
                        swingSentBall = refs.ballNo
                        scope.launch {
                            val res = OnlineApi.call(
                                "POST", "/api/match/shot",
                                mapOf("id" to matchId, "footwork" to decision.footwork.name, "shot" to NamedShot.LEAVE.name, "screenReader" to screenReader),
                                20_000
                            )
                            if (!res.ok) {
                                message = res.message
                                services?.announceSpoken(res.message)
                            }
                            refresh()
                        }
                    }
                    // Patch 273: a ball the server refused is not done, so the screen opens again and the shot can be sent again.
                    if (refusedBall != refs.ballNo) batDoneBall = refs.ballNo
                },
                menuMode = services?.settings?.menuBatting == true,
                onTimingStarted = { fw, shot, intent ->
                    // Patch 523: the shot goes to the server from here and it is the server that times the tap, so Back is refused from this moment.
                    swingSentBall = refs.ballNo
                    refs.shotJob = scope.launch {
                        val res = OnlineApi.call(
                            "POST", "/api/match/shot",
                            mapOf(
                                "id" to matchId, "footwork" to fw.name, "shot" to shot.name,
                                "intent" to intent?.name, "screenReader" to screenReader
                            ),
                            20_000
                        )
                        if (!res.ok) {
                            // Patch 299: a reply that never came is not a refusal. The phone cannot tell a slow yes from a no, and until now it treated both as a
                            // no: it threw away the shot he had already chosen and made him read the delivery and pick again, which is the worst of it for a player
                            // who is listening rather than looking. So before giving up, ask the server where the match actually is and believe that instead.
                            val now = OnlineApi.call("GET", "/api/match/state?id=$matchId", null, 20_000)
                            val phaseNow = if (now.ok) now.json?.str("phase") ?: "" else ""
                            if (phaseNow == "shot") {
                                // The same ball is still waiting for a shot: it really was refused. Ask again, and say which ball it is, because he cannot see it.
                                refusedBall = refs.ballNo
                                batDoneBall = -1
                                // Patch 523: the server has just said this ball is still waiting for a shot, so nothing has gone and Back is his again.
                                swingSentBall = -1
                                message = "Same ball. " + ballPlaceLine(now.json) +
                                    "The server did not take that shot, so choose it again."
                                services?.announceSpoken(message)
                            }
                            // Any other phase means the server took the shot (tap: his swing is being timed) or the ball has already gone. Either way the shot
                            // stands: the mark is kept, the screen is left where it is, and nothing is said over the ball.
                        }
                    }
                },
                onTimingResult = { signedErrorMs, missed ->
                    scope.launch {
                        refs.shotJob?.join()
                        val res = OnlineApi.call(
                            "POST", "/api/match/tap",
                            mapOf("id" to matchId, "signedErrorMs" to signedErrorMs, "missed" to missed),
                            20_000
                        )
                        if (!res.ok) {
                            // Patch 273: the tap was not taken, so this ball is not done and the screen can be opened again.
                            refusedBall = refs.ballNo
                            batDoneBall = -1
                            message = refusedWords(res)
                            services?.announceSpoken(message)
                        }
                        refresh()
                    }
                }
            )
        }
        return
    }

    // ---------------------------------------------------------------- the match's own pages (patch 201)

    if (page == "scorecard") {
        OnlineScorecardPage(matchId, onBack = { page = "" })
        return
    }
    if (page == "info") {
        OnlineMatchInfoPage(matchId, onBack = { page = "" })
        return
    }
    if (page == "field") {
        OnlineFieldPage(matchId, onBack = { page = "" }, onFieldSet = { said -> fieldMessage = said })
        return
    }
    // Patch 211: Settings, openable in the middle of the match as it is in an ordinary match (sound, vibration, commentary, difficulty and the rest, each kept the moment
    // it is changed). Back closes it and returns to the match, which the server has kept running while the page was open.
    if (page == "settings") {
        BackHandler { page = "" }
        SettingsScreen(onBack = { page = "" })
        return
    }
    // Patch 519: the chat, with every message of this match in it, oldest first, above the box a message is typed in.
    if (page == "chat") {
        OnlineChatPage(
            matchId = matchId,
            view = v,
            copies = voiceCopies,
            onFetched = { id, bytes -> voiceCopies = voiceCopies + (id to bytes) },
            onBack = { page = "" },
            onChanged = { refresh() },
            // Patch 524: the call, alongside the messages, as he asked on 20 December.
            onCall = { page = "call" },
            callLabel = callShortcutLabel(),
            callShown = callIsUp()
        )
        return
    }
    // Patch 524: the call, as a page of the match itself, so it can be answered, muted or ended without leaving the match he is playing.
    if (page == "call") {
        CallPage(onBack = { page = "" })
        return
    }
    // Patch 520: recording a voice message.
    if (page == "record") {
        // Patch 547: the recorder is told whether there is a side to send to, so an ordinary match's page is exactly as it was.
        OnlineVoiceRecordPage(matchId, onBack = { page = "" }, onChanged = { refresh() }, sideShown = v?.bool("sideChat") == true)
        return
    }

    // Patch 540: the lobby, where a side becomes a group. It comes before the pitch report and the toss, because nothing has been bowled yet: the captains
    // ask their friends, hand out the parts, and start the match between them.
    if (phase == "lobby") {
        OnlineLobbyPage(
            view = v,
            message = message,
            onPost = { action, extra -> post(action, extra) },
            onBack = onLeave
        )
        return
    }

    // ---------------------------------------------------------------- leaving (patch 219)

    // Leaving asks first, on a screen of its own with Keep playing FIRST, exactly as an ordinary match asks (ui/match/MatchFlowScreens.kt, ConfirmLeaveScreen). The one
    // thing that differs is what is said: an online match is not saved part-way, so leaving forfeits it, and the words say so instead of promising a resume. This covers
    // the toss as well as the match, because the question is asked from the match's root and every page below it only raises the flag.
    if (v != null && confirmLeave && phase != "finished") {
        BackHandler { confirmLeave = false }
        PageColumn {
            PageHeading("Leave this match?")
            Gap(8)
            // Patch 540: a person leaving a side of several people does not forfeit it. His players are given to the computer and the match carries on, and
            // the question has to say what will really happen rather than promising a forfeit the server will not perform.
            val sideOfSeveral = (v?.arr("yourSide")?.objects().orEmpty().size > 1)
            Text(
                if (sideOfSeveral) {
                    "An online match is not saved part-way. If you leave now, your players are given to the computer and your side carries on without you."
                } else {
                    "An online match is not saved part-way. If you leave now, you forfeit it and your opponent wins."
                },
                style = MaterialTheme.typography.bodyLarge
            )
            Gap(24)
            ActionButton("Keep playing", emphasised = true, onClick = { confirmLeave = false })
            ActionButton("Leave match", onClick = {
                scope.launch {
                    OnlineApi.call("POST", "/api/match/forfeit", mapOf("id" to matchId), 20_000)
                    onLeave()
                }
            })
        }
        return
    }

    // ---------------------------------------------------------------- running between the wickets (patch 224, the throw moved to the server in patch 493)

    // The run page, on its own five-second clock, opened before the ball is counted. The phone says where the ball went and who is closing in, he swipes or presses
    // Run or Stay, and only what he decided goes to the server: the throw, the overthrows and the run out are the server's own (OnlineMatch.runAttempt), and the
    // page says what the server says happened, one step at a time.
    val runJson = v?.obj("run")
    val runStepJson = v?.obj("runStep")
    // Patch 495: the page is the batter's. The bowling side stays on the match screen, which says who is deciding and shows the clock, and is never offered
    // an answer the server would refuse.
    if (v != null && phase == "run" && yourTurn) {
        val runChance = remember(runJson.toString()) { runChanceFrom(runJson) }
        val runStep = runStepFrom(runStepJson)
        // Patch 358: the chance did not parse, so the ordinary page cannot be drawn. A blind player then had nothing at all on his screen and lost
        // every run he had taken to the clock. He is offered the one answer the clock gives when nobody answers - no run - as a real action, so the
        // outcome is the same either way and the choice is his.
        // Patch 493: the same page for a server that keeps no step for the run, which is what an older server looks like from here. The ball would
        // otherwise be played with no runs and nothing said about why.
        if (runChance == null || runStep == null) {
            BackHandler { }
            PageColumn {
                PageHeading(if (runChance == null) "The run could not be shown" else "The run page needs the newer server")
                Gap(8)
                Text(
                    if (runChance == null) {
                        "This phone could not read the run page for this ball. Taking no run is the answer the clock would give, so you can take it now."
                    } else {
                        "This match is being played on an older server, which cannot keep the run page. Taking no run is the answer the clock would give, so you can take it now."
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                if (secondsLeft > 0) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
                Gap(16)
                ActionButton("Take no run", emphasised = true, enabled = !busy) {
                    post("run", mapOf("attempt" to false, "byButtons" to (services?.settings?.runByButtons == true)))
                }
            }
            LaunchedEffect(Unit) {
                services?.announceSpoken(
                    if (runChance == null) {
                        "The run page could not be shown. Taking no run is the answer the clock would give, so you can take it now."
                    } else {
                        "The run page needs the newer server. Taking no run is the answer the clock would give, so you can take it now."
                    }
                )
            }
            return
        }
        if (runChance != null && runStep != null) {
            BackHandler { }
            val byButtons = services?.settings?.runByButtons == true
            OnlineRunPage(
                chance = runChance,
                byButtons = byButtons,
                step = runStep,
                onAnswer = { attempt -> post("run", mapOf("attempt" to attempt, "byButtons" to byButtons)) },
                // Patch 534: a report that follows an answer is queued, never dropped.
                onPlayed = { postNext("run-played", emptyMap()) }
            )
            return
        }
    }

    // ---------------------------------------------------------------- the Super Over (patch 223)

    // The tie, and then the ordinary nomination pages. Both sides are asked at once, each on its own side, as an ordinary match asks the one person in it.
    val superOver = v?.obj("superOver")
    if (v != null && phase == "super_over" && superOver != null) {
        BackHandler { confirmLeave = true }
        SuperOverNominationPage(
            data = superOver,
            busy = busy,
            problem = problem,
            notice = message,
            onNominate = { ids, bowlerId ->
                post("nominate", mapOf("batterIds" to ids, "bowlerId" to bowlerId))
            }
        )
        return
    }

    // Patch 358: the Super Over's nomination, when the object did not arrive. The clock names the captain's choice when nobody does, so this page says
    // what is being asked and how long is left rather than drawing nothing.
    if (v != null && phase == "super_over" && superOver == null) {
        BackHandler { confirmLeave = true }
        PageColumn {
            PageHeading("Choose your Super Over team")
            Gap(8)
            Text(
                "The players to choose from did not arrive on this phone. The clock will name your captain's choice if nobody does.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (prompt.isNotEmpty()) Text(prompt, style = MaterialTheme.typography.bodyLarge)
            if (secondsLeft > 0) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    // ---------------------------------------------------------------- the moments the match stops for (patch 215)

    // The server has stopped the match for something to be read: a milestone, or the innings break. The ordinary match stops in exactly those two places, and nothing
    // happens until it has been read and carried on from, here or by the other player.
    if (v != null && phase == "hold") {
        val hold = v.obj("hold")
        val kind = hold?.str("kind") ?: ""
        val title = hold?.str("title") ?: ""
        val lines = hold?.arr("lines")?.strings() ?: emptyList()
        // Patch 290: a ball's own line is never swallowed by the stop that follows it. If the ball that brought this stop on has not been said yet, it is said first,
        // and nothing else is drawn or spoken until it has been: the stop's own screen is not composed, so no pop-up or anthem can talk over the result. That was the
        // half he noticed first when a review's playback took the screen straight after a ball.
        val ballOwed = lastBall.isNotEmpty() && ballNo > 0 && spokenBall != ballNo
        var holdReady by remember(holdKey) { mutableStateOf(!ballOwed) }
        LaunchedEffect(holdKey) {
            if (!holdReady) {
                spokenBall = ballNo
                services?.announceSpoken(lastBall)
                delay(HOLD_AFTER_BALL_MS)
                holdReady = true
            }
        }
        if (!holdReady) return
        if (kind == "drinks") {
            // Patch 228: the drinks break, which an ordinary match stops for (ui/match/MatchFlowScreens.kt DrinksBreakScreen, words from logic/DrinksBreak.kt). It is read out
            // as it appears, in the ordinary match's own spoken line: the heading, then where the match stands and how the last stretch went.
            LaunchedEffect(holdKey) { services?.announceSpoken("$title ${lines.joinToString(" ")}") }
            DrinksBreakScreen(
                title = title,
                lines = lines,
                onResume = { post("continue", emptyMap()) }
            )
        } else if (kind == "anthems") {
            // Patch 230: the national anthems between the toss and the first ball, exactly as an ordinary match plays them (ui/match/AnthemScreen.kt), in the ordinary order:
            // the home side first, and the two sides shuffled at a neutral ground (logic/Anthems.kt).
            val you = v.str("yourTeamId")?.let { CricketData.getTeamById(it) }
            val them = v.str("opponentTeamId")?.let { CricketData.getTeamById(it) }
            val ground = v.str("stadiumId")?.let { StadiumData.getStadiumById(it) }
            val teams = remember(holdKey) {
                if (you != null && them != null && ground != null) Anthems.order(you, them, ground) else emptyList()
            }
            if (teams.isNotEmpty()) {
                AnthemScreen(teams = teams, onFinished = { post("continue", emptyMap()) })
            } else {
                // An older server, or no ground to order the anthems by: carry on at once so the match is not held for a screen there is nothing to show on.
                LaunchedEffect(holdKey) { post("continue", emptyMap()) }
            }
        } else if (kind == "review") {
            // Patch 281: the third umpire's answer, played on both phones once it has been given. It has no button: the server times it and the match carries on by
            // itself, so neither side can hold the other up here. Read out as it appears, the way every other stop in this match is.
            LaunchedEffect(holdKey) { services?.announceSpoken("$title ${lines.joinToString(" ")}") }
            Column(Modifier.fillMaxWidth().padding(Space.s24)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                for (line in lines) {
                    Gap(12)
                    Text(line, style = MaterialTheme.typography.bodyLarge)
                }
            }
        } else if (kind == "innings") {
            OnlineInningsBreak(
                v = v,
                title = title,
                lines = lines,
                busy = busy,
                onStart = { post("continue", emptyMap()) },
                onScorecard = { page = "scorecard" }
            )
        } else if (holdMilestone != null) {
            // The ordinary milestone pop-up itself (ui/match/MilestoneScreens.kt): the same words, the same applause and the same single OK.
            MilestoneScreen(holdMilestone, onOk = { post("continue", emptyMap()) })
        } else {
            // Patch 307: a hold this screen had no branch for drew NOTHING at all, and a hold is only released when both players carry on, so
            // the match then sat there for its whole two minute clock with no control on either phone. Whatever the stop turns out to be, it is
            // now always readable and always dismissible.
            LaunchedEffect(holdKey) { services?.announceSpoken("$title ${lines.joinToString(" ")}") }
            Column(Modifier.fillMaxWidth().padding(Space.s24)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                for (line in lines) {
                    Gap(12)
                    Text(line, style = MaterialTheme.typography.bodyLarge)
                }
                Gap(16)
                ActionButton("Continue", emphasised = true, enabled = !busy) { post("continue", emptyMap()) }
            }
        }
        return
    }

    // ---------------------------------------------------------------- the appeal and the review (patch 203)

    // A chance for this player's hands (manual fielding, patch 204): the ordinary catch screen, with the chance the server built from the same engine code an ordinary
    // match uses, and his answer sent straight back.
    if (v != null && phase == "fielding" && yourTurn) {
        val chance = fieldingChance
        if (chance != null) {
            CatchScreen(
                chance = chance,
                onResolved = { outcome -> post("fielding-answer", mapOf("outcome" to outcome.name)) }
            )
            return
        }
        // Patch 358: the chance did not parse, so the catch screen cannot be drawn. The clock hands it to the computer when nobody answers, so that
        // answer is offered as a real action instead of leaving him with an empty screen.
        BackHandler { }
        PageColumn {
            PageHeading("The chance could not be shown")
            Gap(8)
            Text(
                "This phone could not read the fielding chance for this ball. Letting the computer take it is the answer the clock would give, so you can take it now.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (secondsLeft > 0) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
            Gap(16)
            ActionButton("Let the computer take it", emphasised = true, enabled = !busy) {
                post("fielding-answer", mapOf("outcome" to CatchOutcome.COMPUTER.name))
            }
        }
        LaunchedEffect(Unit) {
            services?.announceSpoken(
                "The fielding chance could not be shown. Letting the computer take it is the answer the clock would give, so you can take it now."
            )
        }
        return
    }

    // The fielding side's review of a not out (patch 205): the ordinary screen, with the third umpire's answer the server worked out, so what he hears is what the match does.
    // Patch 280: both sides watch a review. The side that is not deciding gets the same screen with no answer to give.
    if (v != null && phase == "field_review") {
        val fr = v.obj("fieldReview")
        FieldingReviewScreen(
            userReviewing = yourTurn,
            kind = reviewKindOf(fr?.str("kind")),
            teamName = fr?.str("teamName") ?: "",
            batterName = fr?.str("batterName") ?: "",
            bowlerName = fr?.str("bowlerName") ?: "",
            reviewsRemaining = fr?.int("reviewsRemaining") ?: 0,
            truthOut = fr?.bool("truthOut") == true,
            qualityTier = tierOrNull(fr?.str("qualityTier")),
            aiChance = 0.0,
            serverVerdict = verdictOrNull(fr?.str("verdict")),
            // Patch 418: the other phone's answer, so this one watches the review instead of rolling its own.
            remoteReview = remoteReviewOf(fr),
            // Patch 494: the verdict is withheld from this phone until it has answered, so the checks wait for it rather than rolling one here.
            awaitServer = true,
            // Patch 280: only the side that is deciding answers. The watching side just watches, and says nothing.
            // Patch 307: same as the batting side's review above: the server is told when the decision is made, not when the checks have finished.
            onDecision = { requested -> if (yourTurn) post("field-review", mapOf("review" to requested)) },
            // Patch 355: the server waits for the phones now, so this says when this one has finished playing the report.
            // Patch 534: the same as the batting side's review above.
            onFinished = { _, _ -> postNext("field-review-played", emptyMap()) }
        )
        return
    }

    // The fielding side's appeal: the ordinary appeal screen, with the umpire's answer the server has already worked out. Nobody has to guess what the umpire saw.
    // Patch 281: both sides watch an appeal. The side that is asked gets the two answers; the other side gets the same screen with nothing to press, which is what
    // the screen already does for a batter in an ordinary match.
    if (v != null && phase == "appeal") {
        val a = v.obj("appeal")
        AppealScreen(
            userIsBowling = yourTurn,
            kind = dismissalOf(a?.str("kind")),
            bowlerName = a?.str("bowlerName") ?: "",
            batterName = a?.str("batterName") ?: "",
            // Patch 494: null until this side has answered, which is when the server sends it. The screen waits for it before the umpire speaks.
            umpireOut = a?.bool("umpireOut"),
            caughtBehind = a?.bool("caughtBehind") == true,
            // Patch 281: only the side that is asked answers.
            onDecided = { appealed -> if (yourTurn) post("appeal", mapOf("appealed" to appealed)) },
            // Patch 494: the umpire's line has been played, so the server can apply the appeal.
            // Patch 534: a report that follows an answer is queued, never dropped.
            onPlayed = { if (yourTurn) postNext("appeal-played", emptyMap()) }
        )
        return
    }

    // The batting side's review: the ordinary review screen, showing the server's own report and verdict, so what he hears is what the match does.
    // Patch 280: the same for the batting side's review. Both phones play it; only the side that is deciding is asked.
    if (v != null && phase == "review") {
        val r = v.obj("review")
        DrsReviewScreen(
            drsCase = DrsCase(
                // Patch 280: the side that asked for the review, which is not this side when this phone is only watching.
                reviewingTeamName = r?.str("reviewingTeam") ?: (v.str("yourTeam") ?: ""),
                batterName = r?.str("batterName") ?: "",
                bowlerName = r?.str("bowlerName") ?: "",
                dismissalType = dismissalOf(r?.str("kind")),
                delivery = null,
                timingTier = timingOf(r?.str("timingTier")),
                caughtBehind = r?.bool("caughtBehind") == true
            ),
            userIsReviewing = yourTurn,
            reviewsRemaining = r?.int("reviewsRemaining") ?: 0,
            nextBatsmanNeeded = r?.bool("nextBatsmanNeeded") == true,
            serverReport = reviewReport(r),
            // Patch 418: the other phone's answer, so this one watches the review instead of rolling its own.
            remoteReview = remoteReviewOf(r),
            // Patch 494: the report is withheld from this phone until it has answered, so the checks wait for it rather than rolling one here.
            awaitServer = true,
            // Patch 280: only the side that is deciding answers.
            // Patch 307: the server is told when the decision is made, which is the moment the ordinary match's own window starts at, rather than when
            // the whole screen is finished. Answering only at the end was why an online review was cut off: the server's ten seconds had already run
            // out while the checks were still playing, so it applied "no review" over the top of the review he was watching.
            onDecision = { wants -> if (yourTurn) post("review", mapOf("review" to wants)) },
            // Patch 352: the server used to end the review on a clock of its own, which cut the report off while it was still playing. It waits for the phones
            // now, so this says when this one has finished: the checks, the verdict, and the Continue at the end of them.
            // Patch 534: queued behind the answer rather than dropped by the busy guard, because the two go out in the same breath. Losing this one is what
            // left the match waiting on its sixty-second backstop after a review he turned down.
            onFinished = { _ -> postNext("review-played", emptyMap()) }
        )
        return
    }

    // ---------------------------------------------------------------- connecting

    if (v == null) {
        PageColumn {
            PageHeading("Online match")
            Gap(8)
            Notice(problem, error = true)
            Notice(message, error = true)
            Notice(if (notFound) "That match was not found. It may have ended when the server restarted." else "Connecting to the match.")
            if (notFound) ActionButton("Back to online play", emphasised = true, onClick = onLeave)
        }
        return
    }

    // ---------------------------------------------------------------- the match screen

    // Patch 518: the ping is measured on this phone, against the server this match is played on, and said in milliseconds - what a player means when he
    // asks how much ping he has. Three timings a moment apart, and the middle one is said (OnlinePing.measure), so a single slow packet does not read as
    // a slow line.
    val sayPing: () -> Unit = {
        if (!pinging) {
            pinging = true
            scope.launch {
                val ms = OnlinePing.measure()
                pinging = false
                // Patch 533: how many people are watching, straight after the ping he asked for - his call on 21 December, in the shape "One person is watching."
                services?.announceSpoken(OnlinePing.words(ms) + " " + watchingCountLine(v?.int("watching") ?: 0))
            }
        }
    }
    // Patch 518: the match screen's own gestures, two fingers at a time: left for the ping, and (patches 519 and 520) down for the chat and right for a
    // voice message. Nothing is taken away from the gestures the ball screens already use: those screens cover this one and have their own surfaces.
    val matchGesture: (MatchGesture) -> Unit = { gesture ->
        when (gesture) {
            MatchGesture.LEFT -> sayPing()
            MatchGesture.DOWN -> page = "chat"
            // Patch 524: two fingers to the right is mute and unmute while a call is up, which is what he asked for on 20 December. Muting wins
            // over recording a voice message, and deliberately: he is already talking to that person live, so a recording for them is not what the
            // gesture can sensibly mean, and the voice message is still one button and one swipe-menu action away. Nothing is taken away.
            MatchGesture.RIGHT -> {
                if (OnlineCall.state == OnlineCall.State.CONNECTED) OnlineCall.toggleMute() else page = "record"
            }
            else -> Unit
        }
    }

    // Patch 524: the call, in the swipe menu where every other control of this screen already is. They are appended after the actions above for
    // the reason patch 518 gives: the ordinary match's own eight stay exactly where they fall, and a ninth action inserted before them would move all
    // of them. Nothing here is shown when there is no call, so the menu is unchanged for a match without one.
    val callActions = ArrayList<QuickAction>()
    if (OnlineCall.state == OnlineCall.State.RINGING_IN) {
        callActions.add(QuickAction("Answer the call from " + OnlineCall.incomingFrom) { page = "call" })
        callActions.add(QuickAction("Decline the call from " + OnlineCall.incomingFrom) { OnlineCall.decline() })
    }
    if (callIsUp()) callActions.add(QuickAction(callShortcutLabel()) { page = "call" })
    if (OnlineCall.state == OnlineCall.State.CONNECTED) {
        callActions.add(QuickAction(if (OnlineCall.muted) "Unmute the call" else "Mute the call") { OnlineCall.toggleMute() })
        callActions.add(QuickAction("Hang up the call with " + OnlineCall.peer) { OnlineCall.hangUp() })
    }

    // Patch 542: the one action a person needs when his players have been handed to the computer, offered only when that has happened, so nobody is
    // shown a button that would do nothing.
    val teamActions = ArrayList<QuickAction>()
    if (v?.arr("yourSide")?.objects().orEmpty().firstOrNull { it.bool("you") == true }?.bool("away") == true) {
        teamActions.add(QuickAction("Take my players back") { post("back", emptyMap()) })
    }
    // Patch 545: call the whole side. Offered only where there is a side of more than one, and only when no call is already up.
    if (v?.bool("sideChat") == true && !callIsUp()) {
        teamActions.add(QuickAction("Call your side") { OnlineCall.startSideCall(matchId) })
    }

    // The heading's TalkBack actions, the same ones the ordinary match screen offers (ui/match/MatchHeading.kt), each worked out when it is chosen.
    val actions = listOf(
        QuickAction("Hear the score") { services?.announceSpoken(scoreLine(v) ?: "The first ball has not been bowled yet.") },
        QuickAction("Hear the last ball") { services?.announceSpoken(if (lastBall.isNotEmpty()) lastBall else "No ball bowled yet.") },
        QuickAction("Hear the situation") {
            val situation = listOfNotNull(
                targetLine(v), runsNeededLine(v), runRateLine(v), requiredRunRateLine(v), winProbabilityLine(v), projectedScoreLine(v)
            ).joinToString(" ")
            // Patch 233: the clock is said here, with the situation, instead of as a ninth action of its own, so the swipe menu is the ordinary match's own eight actions in
            // its own order and each swipe falls where it falls offline. The clock itself is still there, because offline has no clock to copy and a blind player needs it.
            val said = if (situation.isNotEmpty()) situation else "The first ball has not been bowled yet."
            services?.announceSpoken("$said ${clockLine(secondsLeft, yourTurn, phase)}")
        },
        QuickAction("Hear the batters and the bowler") { services?.announceSpoken(battersLines(v).joinToString(" ").ifEmpty { "Nobody is batting yet." }) },
        QuickAction("Open the scorecard") { page = "scorecard" },
        QuickAction("Open match info") { page = "info" },
        QuickAction("Open settings") { page = "settings" },
        QuickAction("Leave match") { confirmLeave = true },
        // Patch 518: added at the END of the list on purpose. The eight actions above are the ordinary match's own eight, in its own order, so each swipe
        // falls where it falls offline; a ninth action inserted anywhere before them would move every one of them.
        QuickAction("Hear the ping") { sayPing() },
        // Patch 519: the chat. Also at the end, for the same reason as the ping.
        QuickAction("Open the chat") { page = "chat" },
        // Patch 520: the voice message.
        QuickAction("Record a voice message") { page = "record" },
        // Patch 533: who is watching, by name. Last for the same reason as the ping: the actions before it must not move.
        QuickAction("Hear who is watching") { services?.announceSpoken(watchingNamesLine(v?.arr("watchers").strings())) },
        // Patch 542: your side, by name, with what each person controls. Last for the same reason as the ping.
        QuickAction("Hear your side") { services?.announceSpoken(sideLine(v)) }
    ) + teamActions + callActions

    PageColumn(modifier = Modifier.matchGestures(touchExploration, matchGesture)) {
        PageHeading("${v.str("yourTeam")} vs ${v.str("opponentTeam")}", actions)
        Gap(8)
        Notice(problem, error = true)
        Notice(message, error = true)
        if (phase == "finished") {
            FinishedBlock(v, matchId, onScorecard = { page = "scorecard" }, onLeave = onLeave)
            return@PageColumn
        }
        // Patch 216: the ordinary match screen's own order, control for control, so a swipe falls on the same thing it falls on offline: Leave match, Scorecard, Match info
        // and Settings first, right under the heading; then the free hit; then this player's own controls, with the striker, the non-striker and the bowler between them;
        // and only then what the ball did and where the match stands. The teams and the toss are gone from here because an ordinary match keeps them on Match info.
        // Patch 219: Leave match sits where an ordinary match puts it, first under the heading, and opens the confirmation screen above.
        ActionButton("Leave match", onClick = { confirmLeave = true })
        Gap(8)
        ActionButton("Scorecard") { page = "scorecard" }
        ActionButton("Match info") { page = "info" }
        ActionButton("Settings") { page = "settings" }
        // Patch 518: the ping, as a control of its own as well as a gesture and a swipe-menu action, because a gesture nobody is told about is not a way in.
        ActionButton("Ping") { sayPing() }
        // Patch 519: the chat, as a control of its own as well as a gesture and a swipe-menu action.
        ActionButton("Chat") { page = "chat" }
        // Patch 520: the voice message, as a control of its own as well as a gesture and a swipe-menu action.
        ActionButton("Voice message") { page = "record" }
        // Patch 524: the call, as a control of its own while there is one, for the same reason.
        if (callIsUp()) ActionButton(callShortcutLabel()) { page = "call" }
        Gap(12)
        if (v.bool("freeHit") == true) {
            // Patch 209: said by TalkBack as it appears, as it is on the ordinary match screen.
            Text(
                "Free hit! The batter cannot be out on the next ball.",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Gap(8)
        }
        when {
            // Patch 207: bat or bowl only once the coin has landed and this player won the toss; before that the caller is offered the coin itself. The server refuses a
            // choice before the coin is called, so offering one here left the player with two buttons that could only produce an error.
            phase == "toss" && v.bool("youWonToss") == true -> {
                ActionButton("Bat first", emphasised = true, enabled = !busy) { post("toss", mapOf("decision" to "bat")) }
                ActionButton("Bowl first", enabled = !busy) { post("toss", mapOf("decision" to "bowl")) }
            }
            phase == "toss" && v.bool("youCall") == true && v.str("tossCoin") == null -> {
                Text("You call the coin. Heads or tails.", style = MaterialTheme.typography.bodyLarge)
                Gap(6)
                ActionButton("Heads", emphasised = true, enabled = !busy) { post("call", mapOf("call" to "heads")) }
                ActionButton("Tails", enabled = !busy) { post("call", mapOf("call" to "tails")) }
            }
            // Bowling, the ordinary match's order: the field, then the striker, the non-striker and the bowler, then the bowler change and the ball.
            role == "bowling" -> {
                ActionButton("Set field") { page = "field" }
                for (line in battersLines(v)) Text(line, style = MaterialTheme.typography.bodyLarge)
                Gap(12)
                if (phase == "delivery" && yourTurn) ActionButton("Bowl", emphasised = true) { bowlReadyBall = ballNo }
                // Patch 232: an ordinary match keeps "Change bowler" under the Bowl button until the over's first ball.
                if (v.bool("canChangeBowler") == true) ActionButton("Change bowler") { page = "bowler" }
            }
            role == "batting" -> {
                // Patch 210: the ordinary match asks for the footwork and starts the ball in one gesture, on the "Face next ball" control itself, so the online match
                // does the same and never asks for the footwork as a separate step. Batting without gestures keeps its plain button, because the menu screen asks for the
                // footwork, the shot and the intent itself, exactly as it does in an ordinary match.
                if ((phase == "shot" || phase == "tap") && yourTurn) {
                    if (services?.settings?.menuBatting == true) {
                        ActionButton("Face next ball", emphasised = true) { batReadyBall = ballNo }
                    } else if (services?.settings?.faceNextBall == false) {
                        // Patch 226: "Face next ball" switched off means the ball comes by itself after the countdown and the footwork comes from tilting the phone, exactly as
                        // an ordinary match does it (ui/match/AutoBowlPanel.kt). Online had only the two other ways, so this setting did nothing here.
                        AutoBowlPanel(
                            seconds = services?.settings?.autoBowlSeconds ?: 10,
                            holdTimer = confirmLeave,
                            onBowl = { chosen ->
                                footwork = chosen
                                batReadyBall = ballNo
                            }
                        )
                    } else {
                        OnlineFaceNextBallControl { chosen ->
                            footwork = chosen
                            batReadyBall = ballNo
                        }
                    }
                }
                Gap(12)
                for (line in battersLines(v)) Text(line, style = MaterialTheme.typography.bodyLarge)
                Gap(12)
                // Read-only field information, after the action it belongs to, as an ordinary match puts it.
                ActionButton("Hear the field") { page = "field" }
            }
            phase == "delivery" && yourTurn -> {
                ActionButton("Bowl", emphasised = true) { bowlReadyBall = ballNo }
            }
        }
        // The server's clock is the one thing an ordinary match does not have, so what this player must do, and how long he has, are said here, where an ordinary match says
        // its notices: before the ball's own lines.
        if (prompt.isNotEmpty()) {
            Gap(8)
            Text(prompt, style = MaterialTheme.typography.titleMedium)
        }
        // Patch 356: "Time left: 1 seconds." was what a person heard with one second to act. countOf is the house answer (MatchLines.kt).
        if (secondsLeft > 0 && yourTurn) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
        // Patch 227: the outcome of setting the field, said politely as it appears, in the order an ordinary match says it (before the illegal-field warning).
        if (fieldMessage.isNotEmpty()) {
            Gap(8)
            Text(
                fieldMessage,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        // Patch 226: an ordinary match's warning that the field is illegal, in its own words, on the match screen until it is fixed.
        v.str("fieldIllegal")?.let { reason ->
            Gap(8)
            Text(
                // Patch 359: "no ball", as every spoken line in the game says it. The offline field warning has the same hyphen and is left alone.
                "Your field is illegal. $reason Every delivery will be a no ball until it is fixed.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Gap(8)
        // Patch 208: the same order as the ordinary match screen - what the ball just did first, then the new score, then the chase, then the rates and the win probability.
        Text(
            // Patch 630: the log carries the over and the milestones as well as the balls now, so the last entry is the latest
            // thing the match said, not always the last delivery. The same change patch 626 made on the ordinary screen.
            if (lastBall.isNotEmpty()) "Latest: $lastBall" else "No ball bowled yet.",
            style = MaterialTheme.typography.bodyLarge
        )
        // Patch 235: his own delivery, in the words an ordinary match puts on the bowler's result page (quality, actual length, swing, line, speed, a no ball). Online the ball
        // is already bowled, so the words come here, straight after the ball, instead of on a page before it.
        if (yourDelivery.isNotEmpty()) {
            Gap(4)
            Text("Your delivery: ${yourDelivery.joinToString(" ")}", style = MaterialTheme.typography.bodyMedium)
        }
        // Patch 209: the score is a polite live region, as on the ordinary match screen.
        Text(
            scoreLine(v) ?: "The first ball has not been bowled yet.",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        targetLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        runsNeededLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        runRateLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        requiredRunRateLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        winProbabilityLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        projectedScoreLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        // Patch 226: "Earlier this innings", exactly as an ordinary match shows it (ui/match/MatchScreen.kt): the heading, then every earlier ball of the innings newest first,
        // with the last ball left out because it is the line above. Patch 216 removed this by mistake; an ordinary match has always carried it.
        val earlier = (v.arr("recent")?.strings() ?: emptyList()).let { if (it.isEmpty()) it else it.dropLast(1) }.reversed()
        if (earlier.isNotEmpty()) {
            Gap(16)
            Text(
                "Earlier this innings",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            Gap(8)
            for (line in earlier) {
                Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Space.s4))
            }
        }
    }
}

/**
 * The toss (patches 200 and 201): the coin first, then the choice. The caller calls heads or tails and the server flips the coin, so this page shows the call, then what the
 * coin showed, then either this player's bat-or-bowl choice when he won it or who won and what they will do. Nothing is drawn on the phone: the winner, the coin and the
 * choice are all the server's, and the coin-flip sound plays the moment the coin lands.
 */
@Composable
private fun TossStep(
    v: JsonObject,
    problem: String,
    notice: String,
    busy: Boolean,
    secondsLeft: Long,
    confirmLeave: Boolean,
    onCall: (String) -> Unit,
    onFlip: () -> Unit,
    onChoose: (String) -> Unit,
    onContinue: () -> Unit,
    onAskLeave: () -> Unit,
    onForfeit: () -> Unit,
    onStay: () -> Unit
) {
    val services = LocalGameServices.current
    val youWon = v.bool("youWonToss") == true
    val youCall = v.bool("youCall") == true
    val caller = v.str("tossCaller") ?: ""
    // Patch 354: the call, which arrives before the coin does now that the other captain flips it.
    val call = v.str("tossCall")
    val coin = v.str("tossCoin")
    val choice = v.str("tossChoice")
    val note = tossLine(v)
    val role = v.str("role")
    val actions = listOf(
        QuickAction("Hear the toss") { services?.announceSpoken(note) },
        QuickAction("Hear the teams") { services?.announceSpoken(teamsLine(v)) },
        QuickAction("Call heads") { if (youCall && coin == null && !busy) onCall("heads") },
        QuickAction("Call tails") { if (youCall && coin == null && !busy) onCall("tails") },
        QuickAction("Flip the coin") { if (!youCall && coin == null && call != null && !busy) onFlip() },
        QuickAction("Leave match") { onAskLeave() }
    )
    // The coin-flip sound once, when the coin lands (not again when the page is opened later on an older view).
    var coinHeard by remember { mutableStateOf(coin) }
    LaunchedEffect(coin) {
        if (coin != null && coin != coinHeard) {
            coinHeard = coin
            services?.sound?.playCoinFlip()
        }
    }
    // Said once when the page appears, and again if it changes (the coin landing, the other side's choice arriving).
    LaunchedEffect(note) {
        if (note.isNotEmpty()) services?.announceSpoken(note)
    }
    // Patch 354: the flipper is on a clock of his own now, so the time left is shown to him as well as to the caller.
    val waiting = secondsLeft > 0 && when {
        coin == null && call == null -> youCall
        coin == null -> !youCall
        else -> choice == null && youWon
    }
    // Patch 220: the toss is read the way an ordinary match reads it (ui/setup/TossScreen.kt): each step has its own heading, and the ordinary words sit under it.
    // "Call the coin" with "The <other team> captain will flip the coin. Call heads or tails."; "Flip the coin"; "<coin> <team> won the toss" with "What would you like to do?"
    // over Bat First and Bowl First; and "<coin> <team> won the toss and chose to bat first." with Continue.
    val winnerName = v.str("tossWinner") ?: ""
    val coinNote = tossCoinNote(v)
    val choseWord = if (choice == "bat") "bat" else "bowl"
    val heading = when {
        coin == null && youCall -> "Call the coin"
        // Patch 354: the call is not in yet, so this side has nothing to do but wait.
        coin == null && call == null -> "Waiting for the call"
        coin == null -> "Flip the coin"
        choice == null && youWon -> "$coinNote $winnerName won the toss"
        choice == null -> note
        else -> "$coinNote $winnerName won the toss and chose to $choseWord first."
    }
    PageColumn {
        PageHeading(heading, actions)
        Gap(8)
        Notice(problem, error = true)
        Notice(notice, error = true)
        Text(teamsLine(v), style = MaterialTheme.typography.bodyLarge)
        // Patch 356: the same, on the toss.
        if (waiting) Text("Time left: ${countOf(secondsLeft.toInt(), "second")}.", style = MaterialTheme.typography.bodyLarge)
        Gap(12)
        when {
            coin == null && youCall -> {
                Text(
                    "The ${caller.ifEmpty { "other" }} captain will flip the coin. Call heads or tails.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Gap(8)
                ActionButton("Heads", emphasised = true, enabled = !busy) { onCall("heads") }
                ActionButton("Tails", enabled = !busy) { onCall("tails") }
            }
            // Patch 354: he is the one flipping. An ordinary match has him press Flip the coin once the other captain has called it, and now this one does too.
            coin == null && call == null -> Text(
                "The ${caller.ifEmpty { "other" }} captain is calling the coin.",
                style = MaterialTheme.typography.bodyLarge
            )
            coin == null -> {
                Text(
                    "The ${caller.ifEmpty { "other" }} captain called $call. Flip the coin.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Gap(8)
                ActionButton("Flip the coin", emphasised = true, enabled = !busy) { onFlip() }
            }
            youWon && choice == null -> {
                // Patch 359: the heading above already said he won the toss, so the question says what it is asking.
                Text("You won the toss. Bat or bowl?", style = MaterialTheme.typography.bodyLarge)
                Gap(8)
                ActionButton("Bat First", emphasised = true, enabled = !busy) { onChoose("bat") }
                ActionButton("Bowl First", enabled = !busy) { onChoose("bowl") }
            }
            // Patch 359: name him. The server sends tossWinner, which is where winnerName above comes from.
            choice == null -> Text(
                if (winnerName.isNotEmpty()) "$winnerName won the toss and is choosing." else "The toss winner is choosing.",
                style = MaterialTheme.typography.bodyLarge
            )
            else -> {
                if (role == "batting") Text("You are batting.", style = MaterialTheme.typography.bodyLarge)
                if (role == "bowling") Text("You are bowling.", style = MaterialTheme.typography.bodyLarge)
                Gap(8)
                ActionButton("Continue", emphasised = true, onClick = onContinue)
            }
        }
        Gap(24)
        // Patch 219: Leave match sits where an ordinary match puts it, under the page, and opens the confirmation screen above.
        ActionButton("Leave match", onClick = onAskLeave)
    }
}

/** Leave match, and the question before it (the same words the ordinary match screen's leave confirmation uses). */
/** Patch 212: "Player of the match: name, team. summary.", worded exactly as the ordinary match words it (MatchLines.resultSummaryLines). */
private fun awardLine(result: JsonObject?): String? {
    val pom = result?.obj("playerOfTheMatch") ?: return null
    val name = pom.str("name") ?: return null
    val team = pom.str("teamName")
    val summary = pom.str("summary")
    val head = if (team != null) "Player of the match: $name, $team." else "Player of the match: $name."
    return if (summary != null) "$head $summary." else head
}

/**
 * Patch 212: the end of an online match, laid out and worded like the ordinary match's own result screen (ui/match/MatchFlowScreens.kt, MatchResultScreen): the heading
 * carries the result, then the Player of the match when the server sends one, the two innings in one line each, the last ball, the rating, and the scorecard.
 *
 * The two innings lines are the server's own card, read once when the match ends, and worded by the ordinary scorecard's own inningsHeader, so an online scorecard and an
 * ordinary one read the same. A card that cannot be read leaves those two lines out rather than making up figures.
 */
@Composable
private fun FinishedBlock(v: JsonObject, matchId: String, onScorecard: () -> Unit, onLeave: () -> Unit) {
    val result = v.obj("result")
    val change = result?.int("ratingChange") ?: 0
    var inningsLines by remember(matchId) { mutableStateOf<List<String>>(emptyList()) }
    // Patch 221: the card and the match info are kept, because the Share and Copy buttons write the whole scorecard out from them.
    var cardJson by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    var infoJson by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    val services = LocalGameServices.current
    val context = LocalContext.current
    LaunchedEffect(matchId) {
        val res = OnlineApi.call("GET", "/api/match/card?id=$matchId", null, 20_000)
        val json = res.json
        if (res.ok && json != null) {
            cardJson = json
            inningsLines = OnlineCard.inningsList(json).mapIndexed { i, inn ->
                (if (i == 0) "First innings: " else "Second innings: ") + ScorecardLines.inningsHeader(inn)
            }
        }
        val info = OnlineApi.call("GET", "/api/match/info?id=$matchId", null, 20_000)
        if (info.ok && info.json != null) infoJson = info.json
    }
    Gap(8)
    Text(
        "Match completed. ${result?.str("text") ?: "The match is over."}",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() }
    )
    infoJson?.let { info ->
        Text(OnlineScorecardText.matchup(info), style = MaterialTheme.typography.bodyLarge)
    }
    awardLine(result)?.let { Gap(4); Text(it, style = MaterialTheme.typography.bodyLarge) }
    for (line in inningsLines) Text(line, style = MaterialTheme.typography.bodyLarge)
    // Patch 223: "Super Over 1: India 12 for 1, Australia 9 for 2.", the line an ordinary result screen carries (SuperOver.summaryLines).
    for (row in v.arr("superOverResults")?.objects() ?: emptyList()) {
        Text(
            "Super Over ${row.int("round") ?: 0}: ${row.str("firstBattingTeam") ?: ""} ${row.int("firstRuns") ?: 0} for ${row.int("firstWickets") ?: 0}, " +
                "${row.str("secondBattingTeam") ?: ""} ${row.int("secondRuns") ?: 0} for ${row.int("secondWickets") ?: 0}.",
            style = MaterialTheme.typography.bodyLarge
        )
    }
    val finalBall = v.str("lastBall")
    if (!finalBall.isNullOrEmpty()) Text("Last ball: $finalBall", style = MaterialTheme.typography.bodyLarge)
    if (v.bool("rated") == true && change != 0) {
        Gap(4)
        Text(if (change > 0) "Your rating went up by $change." else "Your rating went down by ${-change}.", style = MaterialTheme.typography.bodyLarge)
    } else if (v.bool("rated") != true) {
        Gap(4)
        Text(v.str("ratedNote") ?: "This match did not change ratings.", style = MaterialTheme.typography.bodyLarge)
    }
    Gap(16)
    // Patch 221: the ordinary result screen's four buttons in its own order: View scorecard, Share scorecard, Copy scorecard, then out. The two scorecard text buttons say
    // what an ordinary match says when the card is not in hand yet rather than opening an empty share sheet.
    val scorecardText: () -> String? = {
        val card = cardJson
        val info = infoJson
        if (card == null || info == null) null else OnlineScorecardText.build(card, info, v.obj("result"))
    }
    ActionButton("View scorecard", emphasised = true, onClick = onScorecard)
    ActionButton("Share scorecard", onClick = {
        val text = scorecardText()
        val info = infoJson
        if (text == null || info == null) {
            services?.announceSpoken("The scorecard is still being read. Try again in a moment.")
        } else {
            ScorecardText.share(context, OnlineScorecardText.subject(info), text)
        }
    })
    ActionButton("Copy scorecard", onClick = {
        val text = scorecardText()
        if (text == null) {
            services?.announceSpoken("The scorecard is still being read. Try again in a moment.")
        } else {
            ScorecardText.copy(context, text)
        }
    })
    ActionButton("Back to online play", onClick = onLeave)
}

/**
 * Patch 223: naming the Super Over side, on the pages an ordinary match uses (ui/match/SuperOverScreens.kt), with its headings and its words. The steps are the ordinary
 * ones: "Super Over." with the introduction and "Choose my Super Over team", then "Super Over batter 1 of 3" for the striker, the non-striker and the reserve, then
 * "Super Over bowler". Back undoes the last pick. The server decides which players may be named; this page only shows what it was sent, so a phone cannot name anyone else.
 */
@Composable
private fun SuperOverNominationPage(
    data: JsonObject,
    busy: Boolean,
    problem: String,
    notice: String,
    onNominate: (List<String>, String) -> Unit
) {
    // Keyed on the round, so a polled view cannot throw away the picks he has made so far.
    val key = "round " + (data.int("round") ?: 0)
    var started by remember(key) { mutableStateOf(false) }
    var chosen by remember(key) { mutableStateOf<List<String>>(emptyList()) }
    val batters = data.arr("batters")?.objects() ?: emptyList()
    val bowlers = data.arr("bowlers")?.objects() ?: emptyList()
    val intro = data.arr("intro")?.strings() ?: emptyList()
    BackHandler { }

    PageColumn {
        Notice(problem, error = true)
        Notice(notice, error = true)
        if (!started) {
            PageHeading("Super Over.")
            for (line in intro) Text(line, style = MaterialTheme.typography.bodyLarge)
            Gap(16)
            ActionButton("Choose my Super Over team", emphasised = true) { started = true }
            return@PageColumn
        }
        if (chosen.size < 3) {
            val remaining = batters.filter { row -> chosen.none { it == row.str("id") } }
            val role = when (chosen.size) {
                0 -> "Choose the striker, who faces the first ball."
                1 -> "Choose the non-striker."
                else -> "Choose the reserve batter, who comes in if a wicket falls."
            }
            PageHeading("Super Over batter ${chosen.size + 1} of 3")
            Text(role, style = MaterialTheme.typography.bodyLarge)
            if (chosen.isNotEmpty()) {
                val names = chosen.mapNotNull { id -> batters.firstOrNull { it.str("id") == id }?.str("name") }
                Text("Chosen so far: ${names.joinToString()}.", style = MaterialTheme.typography.bodyLarge)
            }
            Gap(8)
            ActionButton("Back", enabled = chosen.isNotEmpty()) { chosen = chosen.dropLast(1) }
            Gap(8)
            for (row in remaining) {
                val id = row.str("id") ?: continue
                ActionButton("${row.str("name") ?: "Batter"}, batting ${row.int("battingRating") ?: 0}, bowling ${row.int("bowlingRating") ?: 0}", enabled = !busy) {
                    chosen = chosen + id
                }
            }
        } else {
            val names = chosen.mapNotNull { id -> batters.firstOrNull { it.str("id") == id }?.str("name") }
            PageHeading("Super Over bowler")
            Text("Batters: ${names.joinToString()}.", style = MaterialTheme.typography.bodyLarge)
            Text("Choose the bowler who will bowl the whole over.", style = MaterialTheme.typography.bodyLarge)
            Gap(8)
            ActionButton("Back", enabled = !busy) { chosen = chosen.dropLast(1) }
            Gap(8)
            for (row in bowlers) {
                val id = row.str("id") ?: continue
                val style = (row.str("bowlingStyle") ?: "").lowercase().replace('_', ' ')
                ActionButton("${row.str("name") ?: "Bowler"}, bowling ${row.int("bowlingRating") ?: 0}, $style", enabled = !busy) {
                    onNominate(chosen, id)
                }
            }
        }
    }
}

/**
 * Patch 231: the ordinary match's "Select your next bowler" screen, filled from the server's list (MatchSimulation.bowlerChoices) and its figures, so an online over asks for
 * its bowler in the same place, with the same rows, as an ordinary match does.
 */
@Composable
private fun BowlerChoiceFrom(v: JsonObject, onConfirm: (Player) -> Unit) {
    val options = v.arr("bowlerOptions").objects()
    val players = options.map { p ->
        Player(
            id = p.str("id") ?: "",
            teamId = v.str("yourTeamId") ?: "",
            name = p.str("name") ?: "Bowler",
            role = runCatching { PlayerRole.valueOf((p.str("role") ?: "").uppercase()) }.getOrDefault(PlayerRole.BOWLER),
            battingRating = p.int("battingRating") ?: 50,
            bowlingRating = p.int("bowlingRating") ?: 50,
            fieldingRating = p.int("fieldingRating") ?: 50,
            bowlingStyle = runCatching { BowlingStyle.valueOf((p.str("style") ?: "").uppercase()) }.getOrDefault(BowlingStyle.PACE)
        )
    }
    val figures = options.map { p ->
        BowlerStats(
            playerId = p.str("id") ?: "",
            playerName = p.str("name") ?: "Bowler",
            overs = p.int("overs") ?: 0,
            balls = p.int("balls") ?: 0,
            maidens = p.int("maidens") ?: 0,
            runsConceded = p.int("runsConceded") ?: 0,
            wickets = p.int("wickets") ?: 0,
            economy = p.dbl("economy") ?: 0.0,
            wides = p.int("wides") ?: 0,
            noBalls = p.int("noBalls") ?: 0
        )
    }
    // Patch 428: the reasons the server sends for the men who cannot bowl this over, in the same words the ordinary match uses.
    val notes = v.arr("bowlerNotes")?.mapNotNull { runCatching { it.asString }.getOrNull() }.orEmpty()
    BowlerSelectionScreen(
        title = v.str("bowlerTitle") ?: "Select your next bowler",
        players = players,
        bowlerStats = figures,
        maxOversPerBowler = v.int("maxOversPerBowler") ?: Int.MAX_VALUE,
        staminaPercentages = options.mapNotNull { p ->
            p.str("id")?.let { id -> p.int("staminaPercent")?.let { id to it } }
        }.toMap(),
        notes = notes,
        onConfirm = onConfirm
    )
}

/**
 * Patch 210: the ordinary match screen's own footwork control, worded, labelled and timed the same way. A tap is the front foot and a press and hold is the back foot,
 * TalkBack offers the two as the control's click and long-click actions, and the ball starts in that same gesture, so the batting screen never asks for the footwork a
 * second time. Copied rather than shared so that the offline match screen is not touched at all.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnlineFaceNextBallControl(onSelected: (FootworkType) -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = "Front foot",
                onLongClickLabel = "Back foot",
                role = Role.Button,
                onClick = { onSelected(FootworkType.FRONT_FOOT) },
                onLongClick = { onSelected(FootworkType.BACK_FOOT) }
            ),
        shape = ButtonDefaults.shape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Space.s12, horizontal = Space.s16),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Face next ball", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(Space.s4))
            Text("Tap for front foot. Press and hold for back foot.", style = MaterialTheme.typography.labelSmall)
        }
    }
}


/**
 * Patch 215: the innings break, worded and laid out like the ordinary match's own break (ui/match/MatchFlowScreens.kt, InningsBreakScreen): the heading carries the news,
 * then the first innings, the last ball, what the chase needs and which side he is on, then Start second innings before Scorecard. The server has stopped the match, so
 * nothing runs on while it is being read.
 */
@Composable
private fun OnlineInningsBreak(
    v: JsonObject,
    title: String,
    lines: List<String>,
    busy: Boolean,
    onStart: () -> Unit,
    onScorecard: () -> Unit
) {
    val services = LocalGameServices.current
    val shown = ArrayList<String>(lines)
    val lastBall = v.str("lastBall")
    if (!lastBall.isNullOrEmpty()) shown.add("Last ball: $lastBall")
    shown.addAll(chaseLines(v))
    shown.add(if (v.str("role") == "batting") "You are batting next." else "You are bowling next.")
    val spoken = (listOf(title) + shown).joinToString(" ")
    val actions = listOf(
        QuickAction("Start second innings") { if (!busy) onStart() },
        QuickAction("Scorecard") { onScorecard() }
    )
    // Said once when it appears, and again only if the words themselves change.
    LaunchedEffect(spoken) { services?.announceSpoken(spoken) }
    BackHandler { }
    PageColumn {
        PageHeading(title, actions)
        Gap(8)
        for (line in shown) Text(line, style = MaterialTheme.typography.bodyLarge)
        Gap(24)
        ActionButton("Start second innings", emphasised = true, enabled = !busy, onClick = onStart)
        ActionButton("Scorecard", onClick = onScorecard)
    }
}
