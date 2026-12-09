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
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.BowlingAngle
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.BowlingStyle
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.BowlingVariation
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.SwingType
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.BattingScreen
import com.cricketsim.ui.match.BowlingSetupMemory
import com.cricketsim.ui.match.DeliveryReveal
import com.cricketsim.ui.match.PitchingScreen
import com.cricketsim.ui.match.RawBowl
import com.google.gson.JsonObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

/**
 * The live online match (patch 196). The server plays the match; this screen asks it what is happening about once a second and shows what this player must do:
 * choose at the toss, choose or keep the bowler at the start of an over, bowl (the ordinary bowling screen), play a shot and time it (the ordinary batting screen), or
 * wait and hear what happened. The ordinary screens are used as they are, with two extra hooks that report the raw choices to the server; nothing is decided on this phone.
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

    val v = view
    val phase = v?.str("phase") ?: ""
    val role = v?.str("role") ?: ""
    val yourTurn = v?.bool("yourTurn") == true
    val prompt = v?.str("prompt") ?: ""
    val lastBall = v?.str("lastBall") ?: ""
    val ballNo = v?.int("ballNo") ?: 0
    refs.ballNo = ballNo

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
    LaunchedEffect(phase, yourTurn, ballNo) {
        // The bowling and batting screens speak for themselves when it is this player's turn.
        val selfSpeaking = yourTurn && (phase == "delivery" || phase == "shot" || phase == "tap")
        if (prompt.isNotEmpty() && !selfSpeaking && phase != "finished" && phase.isNotEmpty()) {
            delay(500)
            services?.announceSpoken(prompt)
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

    // ---------------------------------------------------------------- the interactive screens

    if (v != null && phase == "delivery" && yourTurn && role == "bowling" && bowlSentBall != ballNo) {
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

    if (v != null && (phase == "shot" || phase == "tap") && yourTurn && role == "batting" && batDoneBall != ballNo) {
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

    // ---------------------------------------------------------------- the waiting and choosing page

    val nowMs = System.currentTimeMillis()
    val secondsLeft = if (v == null || phase == "finished") 0L else maxOf(0L, (v.long("secondsLeft") ?: 0L) - (nowMs - receivedAt) / 1000L + tick * 0L)
    PageColumn {
        PageHeading("Online match")
        Gap(8)
        Notice(problem, error = true)
        Notice(message, error = true)
        if (v == null) {
            Notice(if (notFound) "That match was not found. It may have ended when the server restarted." else "Connecting to the match.")
            if (notFound) ActionButton("Back to online play", emphasised = true, onClick = onLeave)
            return@PageColumn
        }
        MatchHeader(v)
        if (phase == "finished") {
            FinishedBlock(v, onLeave)
            return@PageColumn
        }
        Gap(8)
        Text(prompt, style = MaterialTheme.typography.titleMedium)
        if (secondsLeft > 0 && yourTurn) Text("Time left: $secondsLeft seconds.", style = MaterialTheme.typography.bodyLarge)
        Gap(12)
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
        }
        Gap(24)
        if (confirmLeave) {
            Text("Leave the match? You will lose it.", style = MaterialTheme.typography.bodyLarge)
            Gap(8)
            ActionButton("Yes, leave the match", emphasised = true) {
                scope.launch {
                    OnlineApi.call("POST", "/api/match/forfeit", mapOf("id" to matchId), 20_000)
                    onLeave()
                }
            }
            ActionButton("No, stay in the match") { confirmLeave = false }
        } else {
            ActionButton("Leave match") { confirmLeave = true }
        }
    }
}

@Composable
private fun MatchHeader(v: JsonObject) {
    val score = v.obj("score")
    val teams = "${v.str("yourTeam")} (you, ${v.str("you")}) against ${v.str("opponentTeam")} (${v.str("opponent")})"
    Text(teams, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    if (score != null) {
        val target = v.int("target")
        val line = "${v.str("battingTeam")}: ${score.int("runs")} for ${score.int("wickets")}, ${score.int("overs")}.${score.int("balls")} overs" +
            (if (target != null) ". Target $target" else "") + "."
        Text(line, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 4.dp))
        Text(
            "Batting: ${v.str("striker")} and ${v.str("nonStriker")}. Bowling: ${v.obj("bowler")?.str("name")}.",
            style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp)
        )
    }
    val lastBall = v.str("lastBall") ?: ""
    if (lastBall.isNotEmpty()) Text("Last ball: $lastBall", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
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
