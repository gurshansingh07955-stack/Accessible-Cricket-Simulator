package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.BowlerStats
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.Stadium
import com.cricketsim.ui.accessibility.TextButton
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import java.util.Locale

/**
 * Patch 463: the visual match view — the match as a picture, on its own page.
 *
 * WHY THIS EXISTS. Gurshan's game is played by ear: every fact about a match is already a spoken line, and the screens are built for
 * a screen reader first. That is the game's strength and it stays that way. But it also means a sighted person sitting next to a
 * player, or looking at the phone in a shop, has nothing to look at. This page is for them, and for the low-vision players who can
 * see a large, quiet, high-contrast drawing but cannot follow a wall of text.
 *
 * WHAT IT DRAWS, in the order the eye wants it: the scoreboard (the score, the overs, and the same rate, target and win-probability
 * lines the match screen says out loud), this over's balls, the three players in the middle of it, and the field — the nine fielders
 * where the engine actually has them, from FieldingSystem.getPositionCoords, the function that was written for this map and has
 * never had a caller until now.
 *
 * WHAT IT IS NOT. It is static drawings redrawn as the match moves; there is no animation, by his own decision of 14 December
 * ("animation later"). It changes nothing about the match: it only reads MatchState, it has no state of its own, and it never
 * advances a ball. It is a page rather than a tab inside the batting screen, also his decision, because the batting screen's swipes
 * are how a blind player plays and nothing may be taken from it.
 *
 * NOTHING HERE IS CARRIED BY COLOUR. A wicket is a box with a W in it, a boundary has its number, a fielder has a number that its
 * row in the list repeats, and every colour is a token from Theme.kt that patch 425 already measured in light and dark. The three
 * fills used here are the primary (8.67 to 1 with its own label), the error (measured as a pair with onError) and the surface, and
 * each of them carries a printed character as well.
 *
 * FOR TALKBACK. This is one more page in the app, so it has to read properly too, but it must not become eleven swipes of numbers a
 * blind player already hears elsewhere. Back to match comes first, as on every long page here. Each picture is then ONE stop with
 * one sentence describing it — the ball strip says what each ball was, the field map names every fielder and his position — and the
 * drawing's own text is cleared from the semantics so nothing is read twice. The detail a blind player actually wants (his field,
 * his bowlers) stays on the Fielding and Scorecard pages, where it already is.
 */
@Composable
fun MatchViewScreen(
    state: MatchState,
    stadium: Stadium,
    onBack: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        // Back first and full width: this is a long page, so it is never more than one tap away.
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to match") }
        Spacer(modifier = Modifier.height(Space.s12))
        Text(
            text = "Match view",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s4))
        Text(
            text = "A picture of the match, drawn from what the game already says. Nothing here changes the match.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(Space.s16))
        ScoreboardPanel(state = state, stadium = stadium)
        Spacer(modifier = Modifier.height(Space.s24))
        ThisOverPanel(state = state)
        Spacer(modifier = Modifier.height(Space.s24))
        PlayerCards(state = state)
        Spacer(modifier = Modifier.height(Space.s24))
        FieldMapPanel(state = state)
        Spacer(modifier = Modifier.height(Space.s24))
    }
}

/** The tinted panel every block on this page sits on: one shape, one edge, one background, in the palette's own colours. */
@Composable
private fun Panel(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.large)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceVariant)
            .border(LineWidth.hairline, colors.outlineVariant, shape)
    ) {
        content()
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() }
    )
}

/**
 * The scoreboard: the score as the biggest thing on the page, then the same lines the match screen speaks. The wording is not
 * rewritten here — MatchLines produces it, so the picture and the voice cannot drift apart.
 */
@Composable
private fun ScoreboardPanel(state: MatchState, stadium: Stadium) {
    val colors = MaterialTheme.colorScheme
    Panel {
        Column(modifier = Modifier.fillMaxWidth().padding(Space.s16)) {
            Text(
                text = "${state.battingTeam.name} batting at ${stadium.name}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(Space.s4))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${state.score.runs}/${state.score.wickets}",
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${state.score.overs}.${state.score.balls} overs",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(Space.s8))
            SmallLine(MatchLines.currentRunRateLine(state))
            MatchLines.targetLine(state)?.let { SmallLine(it) }
            MatchLines.runsNeededLine(state)?.let { SmallLine(it) }
            MatchLines.requiredRunRateLine(state)?.let { SmallLine(it) }
            MatchLines.winProbabilityLine(state)?.let { SmallLine(it) }
        }
    }
}

@Composable
private fun SmallLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = Space.s4)
    )
}

/**
 * This over, one box per ball: the number of runs, or W for a wicket, wd for a wide and nb for a no-ball. The box is a colour AND a
 * character, so it survives both a black-and-white screenshot and a colour-blind player.
 */
@Composable
private fun ThisOverPanel(state: MatchState) {
    val colors = MaterialTheme.colorScheme
    val balls = state.lastSixBalls
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeading("This over")
        Spacer(modifier = Modifier.height(Space.s8))
        Panel {
            Box(modifier = Modifier.fillMaxWidth().padding(Space.s16)) {
                if (balls.isEmpty()) {
                    Text(
                        text = "No ball bowled yet in this over.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = overDescription(balls)
                        }
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics { contentDescription = overDescription(balls) },
                        horizontalArrangement = Arrangement.spacedBy(Space.s8)
                    ) {
                        balls.forEach { ball -> BallBox(ball = ball, modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BallBox(ball: BallOutcome, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    val boundary = ball.runs >= 4 && !ball.isWide && !ball.isNoBall
    val fill = when {
        ball.isWicket -> colors.error
        boundary -> colors.primary
        else -> colors.surface
    }
    val ink = when {
        ball.isWicket -> colors.onError
        boundary -> colors.onPrimary
        else -> colors.onSurface
    }
    Box(
        modifier = modifier
            .height(Touch.minimum)
            .clip(shape)
            .background(fill)
            .border(LineWidth.medium, colors.outline, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = ballLabel(ball),
            style = MaterialTheme.typography.titleMedium,
            color = ink,
            textAlign = TextAlign.Center
        )
    }
}

private fun ballLabel(ball: BallOutcome): String = when {
    ball.isWicket -> "W"
    ball.isWide -> "wd"
    ball.isNoBall -> "nb"
    else -> ball.runs.toString()
}

/** What the ball strip says to TalkBack: one sentence, the balls in the order they were bowled. */
private fun overDescription(balls: List<BallOutcome>): String {
    if (balls.isEmpty()) return "This over. No ball bowled yet in this over."
    val words = balls.joinToString(", ") { ball ->
        when {
            ball.isWicket -> "wicket"
            ball.isWide -> "wide"
            ball.isNoBall -> "no ball"
            ball.runs == 0 -> "no run"
            ball.runs == 1 -> "one run"
            else -> "${ball.runs} runs"
        }
    }
    return "This over: $words."
}

/**
 * The three players in the middle of it: the two at the crease with the same figures the scorecard carries, and the bowler's spell.
 * These are plain text, so TalkBack reads them as they are and nothing has to be described.
 */
@Composable
private fun PlayerCards(state: MatchState) {
    val innings = state.currentInningsData
    val strikerStats = innings.batsmanStats.firstOrNull { it.playerId == state.striker.id }
    val nonStrikerStats = innings.batsmanStats.firstOrNull { it.playerId == state.nonStriker.id }
    val bowlerStats = innings.bowlerStats.firstOrNull { it.playerId == state.currentBowler.id }
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeading("At the crease")
        Spacer(modifier = Modifier.height(Space.s8))
        BatterCard(
            name = state.striker.name,
            role = "On strike",
            runs = strikerStats?.runs ?: 0,
            balls = strikerStats?.ballsFaced ?: 0,
            fours = strikerStats?.fours ?: 0,
            sixes = strikerStats?.sixes ?: 0,
            strikeRate = strikerStats?.strikeRate ?: 0.0
        )
        Spacer(modifier = Modifier.height(Space.s8))
        BatterCard(
            name = state.nonStriker.name,
            role = "Non-striker",
            runs = nonStrikerStats?.runs ?: 0,
            balls = nonStrikerStats?.ballsFaced ?: 0,
            fours = nonStrikerStats?.fours ?: 0,
            sixes = nonStrikerStats?.sixes ?: 0,
            strikeRate = nonStrikerStats?.strikeRate ?: 0.0
        )
        Spacer(modifier = Modifier.height(Space.s16))
        SectionHeading("Bowling")
        Spacer(modifier = Modifier.height(Space.s8))
        BowlerCard(name = state.currentBowler.name, stats = bowlerStats)
    }
}

@Composable
private fun BatterCard(name: String, role: String, runs: Int, balls: Int, fours: Int, sixes: Int, strikeRate: Double) {
    val colors = MaterialTheme.colorScheme
    Panel {
        Column(modifier = Modifier.fillMaxWidth().padding(Space.s16)) {
            Text(text = name, style = MaterialTheme.typography.titleLarge)
            Text(text = role, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(Space.s8))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s16)) {
                StatBlock(value = runs.toString(), label = "runs", modifier = Modifier.weight(1f))
                StatBlock(value = balls.toString(), label = "balls", modifier = Modifier.weight(1f))
                StatBlock(value = oneDecimal(strikeRate), label = "strike rate", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = "${countText(fours, "four")}, ${countText(sixes, "six", "sixes")}.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BowlerCard(name: String, stats: BowlerStats?) {
    val colors = MaterialTheme.colorScheme
    Panel {
        Column(modifier = Modifier.fillMaxWidth().padding(Space.s16)) {
            Text(text = name, style = MaterialTheme.typography.titleLarge)
            Text(text = "Bowling", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(Space.s8))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s16)) {
                StatBlock(value = "${stats?.overs ?: 0}.${stats?.balls ?: 0}", label = "overs", modifier = Modifier.weight(1f))
                StatBlock(value = (stats?.runsConceded ?: 0).toString(), label = "runs", modifier = Modifier.weight(1f))
                StatBlock(value = (stats?.wickets ?: 0).toString(), label = "wickets", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = "Economy ${twoDecimals(stats?.economy ?: 0.0)}, ${countText(stats?.maidens ?: 0, "maiden")}.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatBlock(value: String, label: String, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(text = value, style = MaterialTheme.typography.headlineSmall)
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** One fielder as the map and its list both show him: his number, his position, his name, and where he stands (0-1, from the engine). */
private data class FieldRow(val number: Int, val position: String, val name: String, val x: Double, val y: Double)

/**
 * The field, from the engine's own coordinates. FieldingSystem.getPositionCoords has laid out "the circular field map" since it was
 * written and nothing has ever drawn it; this is its first caller. The dots are numbered, and the list under the ground repeats every
 * number with the position and the player's name, so the picture is readable as text and the number is the only thing that carries
 * meaning.
 *
 * IT IS A SCHEMATIC, not a survey. The engine places a fielder by sector (an angle) and depth (CLOSE, SHORT, DEEP), and its CLOSE
 * radius is a tenth of the ground, so a slip stands nearer the middle of the picture than he does in life. The map is honest about
 * where each man is and which part of the ground he is in; it is not to scale, and making it so is a change to the engine's geometry,
 * not to this drawing.
 */
@Composable
private fun FieldMapPanel(state: MatchState) {
    val colors = MaterialTheme.colorScheme
    val rows = state.fieldPlacements.mapIndexed { index, spot ->
        val coords = FieldingSystem.getPositionCoords(spot)
        FieldRow(
            number = index + 1,
            position = FieldingSystem.getPositionLabel(spot),
            name = state.bowlingTeam.players.firstOrNull { it.id == spot.playerId }?.name ?: "a fielder",
            // The engine's sector angles run CLOCKWISE from straight, which puts the off side (cover, point, slip) on the
            // right of its own grid. Drawn from behind the striker, the off side is on the left, so x is mirrored here.
            // This is which way round the ground is drawn and nothing else: the engine, its sectors and its depths are
            // untouched, and the depth still decides how far from the middle a fielder stands.
            x = 1.0 - coords.x,
            y = coords.y
        )
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeading("The field")
        Spacer(modifier = Modifier.height(Space.s8))
        // One TalkBack stop for the whole picture: the drawing's numbers and names are read here, once, and the drawing itself is
        // cleared so a player does not hear the same nine names twice.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { contentDescription = fieldDescription(rows) }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                FieldGround(rows = rows)
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "The pitch runs down the middle: striker at the near end, bowler at the far end.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(Space.s4))
                rows.forEach { row ->
                    Text(
                        text = "${row.number}  ${row.position}: ${row.name}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = Space.s4)
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldGround(rows: List<FieldRow>) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
        val side = maxWidth
        Canvas(modifier = Modifier.fillMaxSize()) {
            val edge = LineWidth.medium.toPx()
            drawCircle(color = colors.surfaceVariant, radius = size.minDimension / 2f)
            drawCircle(color = colors.outline, radius = size.minDimension / 2f - edge, style = Stroke(width = edge))
            // The pitch: a plain strip through the middle, so the ground reads as a ground and not as a disc of dots.
            val pitchWidth = Space.s12.toPx()
            drawRect(
                color = colors.outlineVariant,
                topLeft = Offset((size.width - pitchWidth) / 2f, size.height * 0.3f),
                size = Size(pitchWidth, size.height * 0.4f)
            )
        }
        val dot = Space.s32
        rows.forEach { row ->
            Box(
                modifier = Modifier
                    .offset(x = side * row.x.toFloat() - dot / 2, y = side * row.y.toFloat() - dot / 2)
                    .size(dot)
                    .clip(CircleShape)
                    .background(colors.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${row.number}",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onPrimary
                )
            }
        }
    }
}

/** What the field picture says to TalkBack: the nine fielders, numbered as they are drawn, then where the pitch runs. */
private fun fieldDescription(rows: List<FieldRow>): String {
    if (rows.isEmpty()) return "Field map. No fielders are placed yet."
    val listed = rows.joinToString("; ") { "${it.number}, ${it.position}, ${it.name}" }
    return "Field map. ${countText(rows.size, "fielder")}: $listed. " +
        "The pitch runs down the middle, striker at the near end and bowler at the far end."
}

private fun countText(n: Int, singular: String, plural: String = singular + "s"): String =
    "$n ${if (n == 1) singular else plural}"

private fun oneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)

private fun twoDecimals(value: Double): String = String.format(Locale.US, "%.2f", value)
