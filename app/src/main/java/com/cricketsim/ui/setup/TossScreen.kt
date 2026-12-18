package com.cricketsim.ui.setup

import com.cricketsim.ui.accessibility.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.CoinSide
import com.cricketsim.logic.CommentaryCategory
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.TossResult
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.match.TossShow
import kotlin.random.Random

/**
 * Step 5 of the pre-match setup flow: the toss, plus a bat/bowl decision for the user when they win it.
 *
 * WHO CALLS AND WHO FLIPS (logic/TossRoles.kt): sometimes the user calls heads or tails and the other captain
 * flips the coin; sometimes the user flips ("Flip the coin" button) and the other captain calls it in the air.
 * [userCalls] says which: true = the user calls, false = the user flips, null = a neutral ground, settled by
 * chance once for this toss. After the coin lands, the screen says what was called and what the coin showed.
 *
 * Sub-steps, each a flat single-swipe list or a short result readout:
 * 1. The user calls Heads/Tails, OR flips the coin.
 * 2a. The user's side won: pick bat or bowl first.
 * 2b. The opponent won: a readout of what the AI decided (a live region, so it is announced on arrival).
 *
 * AUDIO: the coin-flip sound plays when the coin is flipped, and the toss commentary is queued once the
 * decision is known (the user's own choice, or as soon as the AI's readout appears).
 *
 * THE TOSS PRESENTATION (patch 132): with a [referee] (career mode, international and franchise league matches only) and the recorded clips in the audio pack,
 * a presenter and the two captains speak (ui/match/TossShow.kt) instead of the toss commentary: the welcome, the match referee and the invitation to call when the
 * screen opens; the call, the coin and the question to the winner when the coin has landed; the answers, the question to the other captain and the closing once
 * the decision is known. The result is announced by the phone after the voices, and Continue cuts the voices off. Without a [referee] nothing changes.
 */
@Composable
fun TossScreen(
    userTeam: Team,
    opponentTeam: Team,
    onTossComplete: (TossResult) -> Unit,
    onBack: () -> Unit,
    userCalls: Boolean? = null,
    referee: String? = null,
    stadium: Stadium? = null
) {
    val services = LocalGameServices.current
    val show = remember(referee) { TossShow.create(services?.sound, referee) }
    val userCallsCoin = remember { userCalls ?: Random.nextBoolean() }
    var tossResult by remember { mutableStateOf<TossResult?>(null) }
    var coinNote by remember { mutableStateOf("") }
    // With the presentation: the user's own bat or bowl choice, kept here so the answers can be played before he goes on.
    var userDecision by remember { mutableStateOf<TossDecision?>(null) }
    val result = tossResult

    // The pitch report comes first (patch 134): the ground, the pitch and the weather, with the commentators. Without a ground there is none.
    var reportDone by remember { mutableStateOf(stadium == null) }
    if (!reportDone && stadium != null) {
        PitchReportScreen(stadium = stadium, onContinue = { reportDone = true }, onBack = onBack)
        return
    }

    // The presenter welcomes everyone, names the match referee and invites the captain to call (or the user to flip) the coin.
    LaunchedEffect(show) { show?.play(show.opening(userFlips = !userCallsCoin)) }
    DisposableEffect(show) { onDispose { show?.stop() } }

    if (result == null) {
        if (userCallsCoin) {
            CoinCallStep(
                flipperName = opponentTeam.name,
                onCoinCalled = { choice ->
                    services?.sound?.playCoinFlip()
                    val coin = randomSide()
                    coinNote = "You called ${sideName(choice)}. The coin landed ${sideName(coin)}."
                    val userWon = choice == coin
                    val toss = makeToss(userTeam, opponentTeam, userWon = userWon, stadium = stadium)
                    tossResult = toss
                    // The whole story at once when the computer's captain won (he decides and both answer); when the user won, up to the question to him.
                    show?.play(show.afterCoin(true, choice, coin, userWon) + (if (userWon) emptyList() else show.afterDecision(false, toss.decision)))
                },
                onBack = { show?.stop(); onBack() }
            )
        } else {
            CoinFlipStep(
                callerName = opponentTeam.name,
                onFlip = {
                    services?.sound?.playCoinFlip()
                    val aiCall = randomSide()
                    val coin = randomSide()
                    coinNote = "${opponentTeam.name} called ${sideName(aiCall)}. The coin landed ${sideName(coin)}."
                    val userWon = coin != aiCall
                    val toss = makeToss(userTeam, opponentTeam, userWon = userWon, stadium = stadium)
                    tossResult = toss
                    show?.play(show.afterCoin(false, aiCall, coin, userWon) + (if (userWon) emptyList() else show.afterDecision(false, toss.decision)))
                },
                onBack = { show?.stop(); onBack() }
            )
        }
        return
    }

    val userWonToss = result.winnerId == userTeam.id
    val winnerName = if (userWonToss) userTeam.name else opponentTeam.name

    if (userWonToss) {
        val chosen = userDecision
        if (show != null && chosen != null) {
            // He has chosen: the captains' answers and the closing are played, the phone then says the result, and he continues.
            LaunchedEffect(chosen) {
                show.queue(show.afterDecision(true, chosen))
                show.waitUntilDone()
                services?.announceSpoken("$coinNote $winnerName won the toss and chose to ${if (chosen == TossDecision.BAT) "bat" else "bowl"} first.")
            }
            TossResultStep(
                winnerName = winnerName,
                otherName = opponentTeam.name,
                note = coinNote,
                decision = chosen,
                quiet = true,
                onContinue = {
                    show.stop()
                    onTossComplete(result.copy(decision = chosen))
                }
            )
        } else {
            BatBowlChoiceStep(
                winnerName = winnerName,
                note = coinNote,
                onChoice = { decision ->
                    if (show != null) {
                        userDecision = decision
                    } else {
                        services?.sound?.let {
                            com.cricketsim.audio.ChatterDirector.onMoment(com.cricketsim.audio.ChatterMoment.TOSS, it)
                        }
                        services?.sound?.enqueueCommentary(
                            if (decision == TossDecision.BAT) CommentaryCategory.TOSS_BAT else CommentaryCategory.TOSS_BOWL
                        )
                        onTossComplete(result.copy(decision = decision))
                    }
                },
                onBack = { show?.stop(); tossResult = null }
            )
        }
    } else {
        LaunchedEffect(result) {
            if (show != null) {
                show.waitUntilDone()
                services?.announceSpoken("$coinNote $winnerName won the toss and chose to ${if (result.decision == TossDecision.BAT) "bat" else "bowl"} first.")
            } else {
                services?.sound?.let {
                    com.cricketsim.audio.ChatterDirector.onMoment(com.cricketsim.audio.ChatterMoment.TOSS, it)
                }
                services?.sound?.enqueueCommentary(
                    if (result.decision == TossDecision.BAT) CommentaryCategory.TOSS_BAT else CommentaryCategory.TOSS_BOWL
                )
            }
        }
        TossResultStep(
            winnerName = winnerName,
            otherName = userTeam.name,
            note = coinNote,
            decision = result.decision,
            quiet = show != null,
            onContinue = {
                show?.stop()
                onTossComplete(result)
            }
        )
    }
}

private fun randomSide(): CoinSide = if (Random.nextDouble() < 0.5) CoinSide.HEADS else CoinSide.TAILS

private fun sideName(side: CoinSide): String = if (side == CoinSide.HEADS) "heads" else "tails"

/** The toss outcome. A user win carries a placeholder decision (BAT) that the bat/bowl step overwrites; the AI picks at random. */
private fun makeToss(userTeam: Team, opponentTeam: Team, userWon: Boolean, stadium: Stadium?): TossResult {
    // The computer's captain reads the pitch, the dew, the sky and the time of day the pitch report gave (patch 167); with no ground to read, it is a coin.
    val weather = stadium?.let { com.cricketsim.logic.MatchWeatherCache.peek(it) }
    val aiDecision = if (stadium != null && weather != null) com.cricketsim.logic.PitchReport.aiTossDecision(stadium, weather, Random.Default)
    else if (Random.nextDouble() > 0.5) TossDecision.BAT else TossDecision.BOWL
    return TossResult(
        winnerId = if (userWon) userTeam.id else opponentTeam.id,
        decision = if (userWon) TossDecision.BAT else aiDecision
    )
}

@Composable
private fun CoinCallStep(flipperName: String, onCoinCalled: (CoinSide) -> Unit, onBack: () -> Unit) {
    RegisterScreenActions(listOf(QuickAction("Call heads") { onCoinCalled(CoinSide.HEADS) }, QuickAction("Call tails") { onCoinCalled(CoinSide.TAILS) }))
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24)
    ) {
        Text(
            text = "Call the coin",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text("The $flipperName captain will flip the coin. Call heads or tails.")
        Spacer(modifier = Modifier.height(Space.s16))

        Text(
            text = "Heads",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = "Call heads",
                    role = Role.Button,
                    onClick = { onCoinCalled(CoinSide.HEADS) }
                )
                .padding(vertical = Space.s16, horizontal = Space.s8)
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Tails",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = "Call tails",
                    role = Role.Button,
                    onClick = { onCoinCalled(CoinSide.TAILS) }
                )
                .padding(vertical = Space.s16, horizontal = Space.s8)
        )

        Spacer(modifier = Modifier.weight(1f))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}

/** The user flips the coin; the other captain calls it. */
@Composable
private fun CoinFlipStep(callerName: String, onFlip: () -> Unit, onBack: () -> Unit) {
    RegisterScreenActions(listOf(QuickAction("Flip the coin") { onFlip() }))
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24)
    ) {
        Text(
            text = "Flip the coin",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text("You flip the coin. The $callerName captain will call it in the air.")
        Spacer(modifier = Modifier.height(Space.s16))
        Button(onClick = onFlip, modifier = Modifier.fillMaxWidth()) {
            Text("Flip the coin")
        }

        Spacer(modifier = Modifier.weight(1f))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}

@Composable
private fun BatBowlChoiceStep(winnerName: String, note: String, onChoice: (TossDecision) -> Unit, onBack: () -> Unit) {
    RegisterScreenActions(listOf(QuickAction("Bat first") { onChoice(TossDecision.BAT) }, QuickAction("Bowl first") { onChoice(TossDecision.BOWL) }))
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24)
    ) {
        Text(
            text = "$note $winnerName won the toss",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text("What would you like to do?")
        Spacer(modifier = Modifier.height(Space.s16))

        Text(
            text = "Bat First",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = "Choose to bat first",
                    role = Role.Button,
                    onClick = { onChoice(TossDecision.BAT) }
                )
                .padding(vertical = Space.s16, horizontal = Space.s8)
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Bowl First",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = "Choose to bowl first",
                    role = Role.Button,
                    onClick = { onChoice(TossDecision.BOWL) }
                )
                .padding(vertical = Space.s16, horizontal = Space.s8)
        )

        Spacer(modifier = Modifier.weight(1f))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}

/** The result readout. [quiet] (the toss presentation is speaking) leaves out the live region, so a screen reader does not talk over the voices; the phone announces it afterwards. */
@Composable
private fun TossResultStep(
    winnerName: String,
    otherName: String,
    note: String,
    decision: TossDecision,
    onContinue: () -> Unit,
    quiet: Boolean = false
) {
    val decisionLabel = if (decision == TossDecision.BAT) "bat" else "bowl"
    RegisterScreenActions(listOf(QuickAction("Continue") { onContinue() }))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "$note $winnerName won the toss and chose to $decisionLabel first.",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics {
                heading()
                if (!quiet) liveRegion = LiveRegionMode.Polite
            }
        )
        // Patch 478: the toss itself, drawn: the two captains' teams, the winner marked in words as well as in fill, and what he chose. Cleared
        // from the accessibility tree inside TossCard, so it adds no stop and no reading; the sentence above says all of it. With Graphics off it
        // is not composed at all. There is no coin face here because the engine keeps no coin side, only the sentence it made.
        if (LocalGameServices.current?.settings?.graphics == true) {
            Spacer(modifier = Modifier.height(Space.s24))
            TossCard(winnerName = winnerName, otherName = otherName, decision = decision)
        }
        Spacer(modifier = Modifier.height(Space.s24))
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text("Continue")
        }
    }
}

/**
 * Patch 478: the toss, drawn: the two teams, the winner marked in words as well as in fill, and the decision.
 *
 * WHAT IT IS. Two chips, the winner's filled and saying so, the other outlined, and the decision underneath. It is drawn only when Graphics is on and
 * it is cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading; the sentence above it says all of it.
 *
 * NO COIN. The engine keeps no coin side - only the sentence the toss produced - so there is no coin face here. A coin drawn from a guess would be a
 * picture of something nobody recorded.
 *
 * COLOUR CARRIES NOTHING ON ITS OWN: the winning chip says "won the toss" in words.
 */
@Composable
private fun TossCard(winnerName: String, otherName: String, decision: TossDecision) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s8)) {
            TossChip(text = "$winnerName, won the toss", filled = true, modifier = Modifier.weight(1f))
            TossChip(text = otherName, filled = false, modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(Space.s12))
        Text(
            text = "Chose to ${if (decision == TossDecision.BAT) "bat" else "bowl"} first.",
            style = MaterialTheme.typography.titleMedium
        )
    }
}

@Composable
private fun TossChip(text: String, filled: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (filled) colors.primary else colors.surface)
            .border(LineWidth.medium, colors.outline, shape)
            .padding(horizontal = Space.s12, vertical = Space.s8),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            color = if (filled) colors.onPrimary else colors.onSurface
        )
    }
}
