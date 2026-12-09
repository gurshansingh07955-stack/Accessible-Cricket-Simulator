package com.cricketsim.online

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.BowlingAngle
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.BowlingStyle
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.BowlingVariation
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsCase
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.SwingType
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.AppealScreen
import com.cricketsim.ui.match.BattingScreen
import com.cricketsim.ui.match.BowlingSetupMemory
import com.cricketsim.ui.match.CatchScreen
import com.cricketsim.ui.match.DeliveryReveal
import com.cricketsim.ui.match.DrsOutcome
import com.cricketsim.ui.match.DrsReviewScreen
import com.cricketsim.ui.match.FieldingReviewScreen
import com.cricketsim.ui.match.PitchingScreen
import com.cricketsim.ui.match.RawBowl
import com.cricketsim.ui.match.countOf
import com.google.gson.JsonArray
import com.google.gson.JsonObject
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
        return if (youCall) "You call the coin. Heads or tails."
        else if (caller != null) "$caller is calling the coin."
        else ""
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

/** "India: 64 for 2, 8.3 overs. Target 165." */
private fun scoreLine(v: JsonObject): String? {
    val score = v.obj("score") ?: return null
    val target = v.int("target")
    return "${v.str("battingTeam")}: ${score.int("runs")} for ${score.int("wickets")}, ${score.int("overs")}.${score.int("balls")} overs" +
        (if (target != null) ". Target $target" else "") + "."
}

private fun runRateLine(v: JsonObject): String? {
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

/** The striker, the non-striker and the bowler. The server sends their names (and the bowler's style); it sends no batting or bowling figures yet. */
private fun battersLines(v: JsonObject): List<String> = listOfNotNull(
    v.str("striker")?.let { "Striker: $it." },
    v.str("nonStriker")?.let { "Non-striker: $it." },
    v.obj("bowler")?.str("name")?.let { name ->
        val style = v.obj("bowler")?.str("style")
        "Bowler: $name" + if (style == "SPIN") ", spin." else if (style != null) ", pace." else "."
    }
)

/** The format, the ground and who the opponent is: the online match's share of what "Match info" shows in an ordinary match. */
private fun infoLines(v: JsonObject): List<String> = listOfNotNull(
    v.str("format")?.let { "Format: $it." },
    v.str("stadium")?.let { "Ground: $it." },
    if (v.bool("opponentIsComputer") == true) "Your opponent is the computer." else null
)

/** The plain strings of a JSON array (anything that is not a string is skipped). */
private fun JsonArray?.strings(): List<String> =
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
 * Still short of an ordinary match, because the server sends no more than this: no batting or bowling figures, no scorecard, no field, no reviews, and no coin call (the
 * server draws the toss winner; the player's choice is bat or bowl).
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
    var confirmLeave by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    // Patch 201: which of the match's own pages is open ("scorecard", "info", or "" for the match screen itself).
    var page by remember(matchId) { mutableStateOf("") }
    // Patch 200: the toss is shown once per match, and each ball's screen is opened by this player rather than by the view arriving.
    var tossDone by remember(matchId) { mutableStateOf(TossShown.seen(matchId)) }
    var bowlReadyBall by remember(matchId) { mutableStateOf(-1) }
    var batReadyBall by remember(matchId) { mutableStateOf(-1) }

    val v = view
    val phase = v?.str("phase") ?: ""
    val role = v?.str("role") ?: ""
    val yourTurn = v?.bool("yourTurn") == true
    val prompt = v?.str("prompt") ?: ""
    val lastBall = v?.str("lastBall") ?: ""
    val ballNo = v?.int("ballNo") ?: 0
    refs.ballNo = ballNo
    val nowMs = System.currentTimeMillis()
    val secondsLeft = if (v == null || phase == "finished") 0L else maxOf(0L, (v.long("secondsLeft") ?: 0L) - (nowMs - receivedAt) / 1000L + tick * 0L)
    // The toss step: while the server waits for the winner's choice, or once before the first ball, to say what the other side chose.
    val tossStep = v != null && !tossDone && phase != "finished" &&
        (phase == "toss" || (v.str("tossChoice") != null && ballNo == 0))
    // Whether this player's own ball screen (the pitch screen or the batting screen) is open, so the page behind it does not speak over it.
    val ballScreenOpen = yourTurn && (
        (phase == "delivery" && role == "bowling" && bowlReadyBall == ballNo && bowlSentBall != ballNo) ||
            ((phase == "shot" || phase == "tap") && role == "batting" && batReadyBall == ballNo && batDoneBall != ballNo)
        )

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

    // Manual fielding (patch 204): the server needs to know how this player fields, so it can offer him the chances an ordinary match offers him.
    LaunchedEffect(services?.settings?.fieldingMode) {
        val mode = services?.settings?.fieldingMode?.name ?: "AUTOMATIC"
        OnlineApi.call("POST", "/api/match/fielding", mapOf("id" to matchId, "fieldingMode" to mode), 20_000)
    }

    // Ask the server about once a second (a little less often when the match is over).
    LaunchedEffect(matchId) {
        var failures = 0
        while (true) {
            val res = OnlineApi.call("GET", "/api/match/state?id=$matchId&seq=${refs.lastSeq}", null, 20_000)
            if (res.ok) failures = 0 else failures++
            if (res.ok || failures >= 3 || res.error == "no_match") accept(res)
            if (notFound) break
            delay(if (view?.str("phase") == "finished") 3000L else 1000L)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }

    // What is said aloud: each ball's description, and what this player must do or is waiting for.
    LaunchedEffect(lastBall) {
        if (lastBall.isNotEmpty()) services?.announceSpoken(lastBall)
    }
    LaunchedEffect(phase, yourTurn, ballNo, ballScreenOpen, tossStep, page) {
        // The pitch and batting screens speak for themselves when they are open, the toss step says its own line, and the scorecard and Match info pages speak for themselves.
        if (prompt.isNotEmpty() && !ballScreenOpen && !tossStep && page.isEmpty() && phase != "finished" && phase.isNotEmpty()) {
            delay(500)
            services?.announceSpoken(prompt)
        }
    }
    // The clock's safety net (patch 200): if this player's turn is nearly out and he has not opened the ball screen himself, it opens for him rather than the server
    // playing the ball for him (three timeouts in a row lose the match). The screen then speaks for itself, as it does in an ordinary match.
    LaunchedEffect(phase, ballNo, yourTurn, secondsLeft) {
        if (yourTurn && secondsLeft in 1L..10L && !ballScreenOpen) {
            page = ""
            if (phase == "delivery" && role == "bowling") bowlReadyBall = ballNo
            if ((phase == "shot" || phase == "tap") && role == "batting") batReadyBall = ballNo
        }
    }
    LaunchedEffect(phase) {
        if (phase == "finished") {
            val result = view?.obj("result")
            val change = result?.int("ratingChange") ?: 0
            val extra = if (change > 0) " Your rating went up by $change." else if (change < 0) " Your rating went down by ${-change}." else ""
            delay(800)
            services?.announceSpoken((result?.str("text") ?: "The match is over.") + extra)
        }
    }

    BackHandler {
        message = "Use Leave match at the bottom of the screen if you want to leave."
        services?.announceSpoken(message)
    }

    // ---------------------------------------------------------------- the toss

    if (v != null && tossStep) {
        TossStep(
            v = v,
            problem = problem,
            notice = message,
            busy = busy,
            secondsLeft = secondsLeft,
            confirmLeave = confirmLeave,
            onCall = { side -> post("call", mapOf("call" to side)) },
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
                    message = "Use Leave match on the waiting screen if you want to leave."
                    services?.announceSpoken(message)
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
                            bowlSentBall = -1
                            message = res.message
                            services?.announceSpoken(res.message)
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
        androidx.compose.runtime.key(ballNo) {
            BattingScreen(
                batsman = batter,
                footwork = footwork,
                generateDelivery = { buildReveal(v) },
                onBallPlayed = { _, decision, _ ->
                    // A shot with timing was already sent when its timer started. Only a shot that is left alone ends here.
                    if (decision.shot == NamedShot.LEAVE) {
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
                    batDoneBall = refs.ballNo
                },
                menuMode = services?.settings?.menuBatting == true,
                onTimingStarted = { fw, shot, intent ->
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
                            message = res.message
                            services?.announceSpoken(res.message)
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
                            message = res.message
                            services?.announceSpoken(res.message)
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
        OnlineFieldPage(matchId, onBack = { page = "" })
        return
    }

    // ---------------------------------------------------------------- the appeal and the review (patch 203)

    // A chance for this player's hands (manual fielding, patch 204): the ordinary catch screen, with the chance the server built from the same engine code an ordinary
    // match uses, and his answer sent straight back.
    if (v != null && phase == "fielding" && yourTurn) {
        val chance = chanceFrom(v.obj("fielding"))
        if (chance != null) {
            CatchScreen(
                chance = chance,
                onResolved = { outcome -> post("fielding-answer", mapOf("outcome" to outcome.name)) }
            )
            return
        }
    }

    // The fielding side's review of a not out (patch 205): the ordinary screen, with the third umpire's answer the server worked out, so what he hears is what the match does.
    if (v != null && phase == "field_review" && yourTurn) {
        val fr = v.obj("fieldReview")
        FieldingReviewScreen(
            userReviewing = true,
            kind = reviewKindOf(fr?.str("kind")),
            teamName = fr?.str("teamName") ?: "",
            batterName = fr?.str("batterName") ?: "",
            bowlerName = fr?.str("bowlerName") ?: "",
            reviewsRemaining = fr?.int("reviewsRemaining") ?: 0,
            truthOut = fr?.bool("truthOut") == true,
            qualityTier = tierOrNull(fr?.str("qualityTier")),
            aiChance = 0.0,
            serverVerdict = verdictOrNull(fr?.str("verdict")),
            onFinished = { requested, _ -> post("field-review", mapOf("review" to requested)) }
        )
        return
    }

    // The fielding side's appeal: the ordinary appeal screen, with the umpire's answer the server has already worked out. Nobody has to guess what the umpire saw.
    if (v != null && phase == "appeal" && yourTurn) {
        val a = v.obj("appeal")
        AppealScreen(
            userIsBowling = true,
            kind = dismissalOf(a?.str("kind")),
            bowlerName = a?.str("bowlerName") ?: "",
            batterName = a?.str("batterName") ?: "",
            umpireOut = a?.bool("umpireOut") != false,
            caughtBehind = a?.bool("caughtBehind") == true,
            onDecided = { appealed -> post("appeal", mapOf("appealed" to appealed)) }
        )
        return
    }

    // The batting side's review: the ordinary review screen, showing the server's own report and verdict, so what he hears is what the match does.
    if (v != null && phase == "review" && yourTurn) {
        val r = v.obj("review")
        DrsReviewScreen(
            drsCase = DrsCase(
                reviewingTeamName = v.str("yourTeam") ?: "",
                batterName = r?.str("batterName") ?: "",
                bowlerName = r?.str("bowlerName") ?: "",
                dismissalType = dismissalOf(r?.str("kind")),
                delivery = null,
                timingTier = timingOf(r?.str("timingTier")),
                caughtBehind = r?.bool("caughtBehind") == true
            ),
            userIsReviewing = true,
            reviewsRemaining = r?.int("reviewsRemaining") ?: 0,
            nextBatsmanNeeded = r?.bool("nextBatsmanNeeded") == true,
            serverReport = reviewReport(r),
            onFinished = { outcome -> post("review", mapOf("review" to (outcome is DrsOutcome.Reviewed))) }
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

    // The heading's TalkBack actions, the same ones the ordinary match screen offers (ui/match/MatchHeading.kt), each worked out when it is chosen.
    val actions = listOf(
        QuickAction("Hear the score") { services?.announceSpoken(scoreLine(v) ?: "The first ball has not been bowled yet.") },
        QuickAction("Hear the last ball") { services?.announceSpoken(if (lastBall.isNotEmpty()) lastBall else "No ball bowled yet.") },
        QuickAction("Hear the situation") {
            val situation = (listOfNotNull(scoreLine(v)) + chaseLines(v) + listOfNotNull(runRateLine(v))).joinToString(" ")
            services?.announceSpoken(if (situation.isNotEmpty()) situation else "The first ball has not been bowled yet.")
        },
        QuickAction("Hear the batters and the bowler") { services?.announceSpoken(battersLines(v).joinToString(" ").ifEmpty { "Nobody is batting yet." }) },
        QuickAction("Hear the toss") { services?.announceSpoken(tossLine(v)) },
        QuickAction("Open the scorecard") { page = "scorecard" },
        QuickAction("Open match info") { page = "info" },
        // Patch 203: when this player is bowling the page sets the field, so it is named the way an ordinary match names it ("Set field" / "Hear the field").
        QuickAction(if (role == "bowling") "Set field" else "Hear the field") { page = "field" },
        QuickAction("Leave match") { confirmLeave = true }
    )

    PageColumn {
        PageHeading("${v.str("yourTeam")} vs ${v.str("opponentTeam")}", actions)
        Gap(8)
        Notice(problem, error = true)
        Notice(message, error = true)
        if (phase == "finished") {
            FinishedBlock(v, onLeave)
            return@PageColumn
        }
        Text(teamsLine(v), style = MaterialTheme.typography.bodyLarge)
        val tossText = tossLine(v)
        if (tossText.isNotEmpty()) Text(tossText, style = MaterialTheme.typography.bodyLarge)
        scoreLine(v)?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        if (v.bool("freeHit") == true) {
            Text("Free hit! The batter cannot be out on the next ball.", style = MaterialTheme.typography.titleMedium)
        }
        Gap(12)

        // What this player does now, before the detail, because the server's clock is running.
        when {
            phase == "toss" && yourTurn -> {
                ActionButton("Bat first", emphasised = true, enabled = !busy) { post("toss", mapOf("decision" to "bat")) }
                ActionButton("Bowl first", enabled = !busy) { post("toss", mapOf("decision" to "bowl")) }
            }
            phase == "bowler" && yourTurn -> {
                val current = v.obj("bowler")
                ActionButton("Keep ${current?.str("name") ?: "this bowler"}", emphasised = true, enabled = !busy) { post("bowler", emptyMap()) }
                for (o in v.arr("bowlerOptions").objects()) {
                    val id = o.str("id") ?: ""
                    val label = "${o.str("name")}, ${(o.str("style") ?: "").lowercase()}, rating ${o.int("rating")}, ${o.int("overs") ?: 0} overs bowled"
                    ActionButton(label, enabled = !busy) { post("bowler", mapOf("bowlerId" to id)) }
                }
            }
            role == "batting" -> {
                if ((phase == "shot" || phase == "tap") && yourTurn) {
                    ActionButton("Face next ball", emphasised = true) { batReadyBall = ballNo }
                }
                Text("Footwork for your next ball: ${if (footwork == FootworkType.FRONT_FOOT) "front foot" else "back foot"}.", style = MaterialTheme.typography.bodyLarge)
                Gap(6)
                ActionButton("Use the front foot", emphasised = footwork == FootworkType.FRONT_FOOT) {
                    footwork = FootworkType.FRONT_FOOT
                    services?.announceSpoken("Front foot.")
                }
                ActionButton("Use the back foot", emphasised = footwork == FootworkType.BACK_FOOT) {
                    footwork = FootworkType.BACK_FOOT
                    services?.announceSpoken("Back foot.")
                }
            }
            phase == "delivery" && yourTurn -> {
                ActionButton("Bowl", emphasised = true) { bowlReadyBall = ballNo }
            }
        }

        if (prompt.isNotEmpty()) {
            Gap(8)
            Text(prompt, style = MaterialTheme.typography.titleMedium)
        }
        if (secondsLeft > 0 && yourTurn) Text("Time left: $secondsLeft seconds.", style = MaterialTheme.typography.bodyLarge)

        Gap(8)
        // The scorecard and Match info, opened from the match screen itself as they are in an ordinary match (patch 201).
        ActionButton("Scorecard") { page = "scorecard" }
        ActionButton("Match info") { page = "info" }
        ActionButton(if (role == "bowling") "Set field" else "Hear the field") { page = "field" }

        Gap(8)
        for (line in battersLines(v)) Text(line, style = MaterialTheme.typography.bodyLarge)
        if (lastBall.isNotEmpty()) Text("Last ball: $lastBall", style = MaterialTheme.typography.bodyLarge)
        for (line in chaseLines(v)) Text(line, style = MaterialTheme.typography.bodyMedium)
        runRateLine(v)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        val earlier = v.arr("recent").strings().dropLast(1).reversed()
        if (earlier.isNotEmpty()) {
            Gap(16)
            Text("Earlier this innings", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            for (line in earlier) Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
        }

        Gap(16)
        Text("The match", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        for (line in infoLines(v)) Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))

        Gap(24)
        LeaveBlock(
            confirm = confirmLeave,
            onAsk = { confirmLeave = true },
            onForfeit = {
                scope.launch {
                    OnlineApi.call("POST", "/api/match/forfeit", mapOf("id" to matchId), 20_000)
                    onLeave()
                }
            },
            onStay = { confirmLeave = false }
        )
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
    val coin = v.str("tossCoin")
    val choice = v.str("tossChoice")
    val note = tossLine(v)
    val role = v.str("role")
    val actions = listOf(
        QuickAction("Hear the toss") { services?.announceSpoken(note) },
        QuickAction("Hear the teams") { services?.announceSpoken(teamsLine(v)) },
        QuickAction("Call heads") { if (youCall && coin == null && !busy) onCall("heads") },
        QuickAction("Call tails") { if (youCall && coin == null && !busy) onCall("tails") },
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
    val waiting = secondsLeft > 0 && (if (coin == null) youCall else choice == null && youWon)
    PageColumn {
        PageHeading("The toss", actions)
        Gap(8)
        Notice(problem, error = true)
        Notice(notice, error = true)
        Text(teamsLine(v), style = MaterialTheme.typography.bodyLarge)
        Gap(8)
        Text(note, style = MaterialTheme.typography.titleMedium)
        if (waiting) Text("Time left: $secondsLeft seconds.", style = MaterialTheme.typography.bodyLarge)
        Gap(12)
        when {
            coin == null && youCall -> {
                Text(if (caller.isNotEmpty()) "$caller flips the coin. Call heads or tails." else "Call heads or tails.", style = MaterialTheme.typography.bodyLarge)
                Gap(8)
                ActionButton("Heads", emphasised = true, enabled = !busy) { onCall("heads") }
                ActionButton("Tails", enabled = !busy) { onCall("tails") }
            }
            coin == null -> Text("Waiting for ${caller.ifEmpty { "the other captain" }} to call the coin.", style = MaterialTheme.typography.bodyLarge)
            youWon && choice == null -> {
                ActionButton("Bat first", emphasised = true, enabled = !busy) { onChoose("bat") }
                ActionButton("Bowl first", enabled = !busy) { onChoose("bowl") }
            }
            choice == null -> Text("Waiting for the toss winner to choose.", style = MaterialTheme.typography.bodyLarge)
            else -> {
                if (role == "batting") Text("You are batting.", style = MaterialTheme.typography.bodyLarge)
                if (role == "bowling") Text("You are bowling.", style = MaterialTheme.typography.bodyLarge)
                Gap(8)
                ActionButton("Continue to the match", emphasised = true, onClick = onContinue)
            }
        }
        Gap(24)
        LeaveBlock(confirm = confirmLeave, onAsk = onAskLeave, onForfeit = onForfeit, onStay = onStay)
    }
}

/** Leave match, and the question before it (the same words the ordinary match screen's leave confirmation uses). */
@Composable
private fun LeaveBlock(confirm: Boolean, onAsk: () -> Unit, onForfeit: () -> Unit, onStay: () -> Unit) {
    if (confirm) {
        Text("Leave the match? You will lose it.", style = MaterialTheme.typography.bodyLarge)
        Gap(8)
        ActionButton("Yes, leave the match", emphasised = true, onClick = onForfeit)
        ActionButton("No, stay in the match", onClick = onStay)
    } else {
        ActionButton("Leave match", onClick = onAsk)
    }
}

@Composable
private fun FinishedBlock(v: JsonObject, onLeave: () -> Unit) {
    val result = v.obj("result")
    val change = result?.int("ratingChange") ?: 0
    Gap(8)
    Text(result?.str("text") ?: "The match is over.", style = MaterialTheme.typography.titleMedium)
    if (v.bool("rated") == true && change != 0) {
        Gap(4)
        Text(if (change > 0) "Your rating went up by $change." else "Your rating went down by ${-change}.", style = MaterialTheme.typography.bodyLarge)
    } else if (v.bool("rated") != true) {
        Gap(4)
        Text(v.str("ratedNote") ?: "This match did not change ratings.", style = MaterialTheme.typography.bodyLarge)
    }
    Gap(16)
    ActionButton("Back to online play", emphasised = true, onClick = onLeave)
}
