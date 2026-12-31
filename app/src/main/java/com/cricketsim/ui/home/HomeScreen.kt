package com.cricketsim.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import com.cricketsim.ui.accessibility.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.quickActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.PageWidth
import com.cricketsim.ui.theme.PictureSize
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.ui.theme.Tracking
import androidx.compose.ui.unit.sp

/**
 * The app's front door: four choices, in this order, and nothing else.
 *
 *   1. Play match     a new match (the setup flow)
 *   2. Resume match   the autosaved match, when there is one
 *   3. Settings       difficulty, sound, vibration, commentary
 *   4. About          what this game is and how it is played
 *
 * DESIGN. Deliberately spare: a small decorative cricket ball, the name,
 * one line describing the game, then the four choices as generously sized
 * rows, left-aligned, with one clear primary action. Play match is filled;
 * the others are outlined, so the eye (and a low-vision user's) has one
 * obvious place to go. The whole column is capped at a comfortable reading
 * width and centred, so it stays calm on a tablet or a landscape phone.
 *
 * ACCESSIBILITY.
 * - The order above is also the TalkBack reading order, and every row is
 *   ONE item that reads its title and its description together ("Play
 *   match. Choose a format, a ground and your team. Button."), so a
 *   screen-reader user hears what each does before choosing.
 * - The brand ("Accessible" over "Cricket Simulator") is one merged
 *   heading, so it is a single stop, not two.
 * - RESUME KEEPS ITS PLACE when there is no saved match. It is shown as
 *   unavailable, with "No saved match yet." as its description, rather than
 *   disappearing: the four choices are always in the same four positions,
 *   which matters for anyone who navigates by memory, and a button that
 *   moves depending on state is worse for a screen-reader user than one
 *   that is plainly switched off. When there IS a saved match its
 *   description is the spoken summary (teams, format, innings, score), so
 *   the user knows what they would be resuming before committing.
 * - Every row is at least 72dp tall, and the whole row is the tap target.
 * - The cricket ball is purely decorative: its semantics are cleared, so it
 *   never becomes a stop.
 *
 * @param savedMatchSummary the spoken description of the saved match, or
 *   null when there isn't one.
 * @param savedMatchUnreadable patch 413: true when a saved match is on the
 *   phone and this build could not read it. The row then says so instead of
 *   "No saved match yet.", which was not true and quietly lost a match for
 *   the person who had it.
 */
@Composable
fun HomeScreen(
    savedMatchSummary: String?,
    savedMatchUnreadable: Boolean = false,
    onPlay: () -> Unit,
    onResume: () -> Unit,
    onTournament: () -> Unit,
    onOnline: () -> Unit,
    onChallenge: () -> Unit,
    onAdvanced: () -> Unit,
    onCareer: () -> Unit,
    onCoach: () -> Unit,
    onNetPractice: () -> Unit,
    onTrophies: () -> Unit,
    onStatistics: () -> Unit,
    onSettings: () -> Unit,
    onYourData: () -> Unit,
    onCredits: () -> Unit,
    onAbout: () -> Unit
) {
    // TalkBack actions on the title (patch 168): every part of the game from the first element, without swiping down the list.
    val homeServices = com.cricketsim.audio.LocalGameServices.current
    // Patch 413: one place decides what the Resume row says, and both the row and the spoken action use it, so they cannot
    // drift apart.
    val resumeDescription = savedMatchSummary
        ?: if (savedMatchUnreadable) "Your saved match could not be restored." else "No saved match yet."
    val homeActions = buildList {
        add(QuickAction("Play match", onPlay))
        if (savedMatchSummary != null) add(QuickAction("Resume match", onResume))
        add(QuickAction("Tournament", onTournament))
        add(QuickAction("Online play", onOnline))
        add(QuickAction("Challenge mode", onChallenge))
        add(QuickAction("My Player, career mode", onCareer))
        add(QuickAction("Coach mode", onCoach))
        add(QuickAction("Net practice", onNetPractice))
        add(QuickAction("Advanced Customisation", onAdvanced))
        add(QuickAction("Trophies", onTrophies))
        add(QuickAction("Full statistics", onStatistics))
        add(QuickAction("Settings", onSettings))
        add(QuickAction("Your data", onYourData))
        add(QuickAction("Credits", onCredits))
        add(QuickAction("About", onAbout))
        add(QuickAction("Hear the saved match") { homeServices?.announceSpoken(resumeDescription) })
    }
    // Patch 171: the same actions on every row of the page, not only on the title.
    RegisterScreenActions(homeActions)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.s32, vertical = Space.s32),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(modifier = Modifier.widthIn(max = PageWidth.narrow).fillMaxWidth()) {
            Spacer(modifier = Modifier.height(Space.s16))
            CricketBallMark()
            Spacer(modifier = Modifier.height(Space.s32))

            // One merged heading, so "Accessible" and "Cricket Simulator"
            // are a single stop rather than two.
            Column(modifier = Modifier.semantics(mergeDescendants = true) { heading() }.quickActions(homeActions)) {
                Text(
                    text = "Accessible",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = Tracking.wide
                )
                Text(
                    text = "Cricket Simulator",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.height(Space.s12))
            Text(
                text = "A full game of cricket, played by ear and by touch.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(Space.s48))

            MenuButton(
                title = "Play match",
                description = "Choose a format, a ground and your team.",
                emphasised = true,
                enabled = true,
                onClick = onPlay
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Resume match",
                description = resumeDescription,
                emphasised = false,
                enabled = savedMatchSummary != null,
                onClick = onResume
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Tournament",
                description = "Play a league season or an international tournament.",
                emphasised = false,
                enabled = true,
                onClick = onTournament
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Online play",
                description = "Sign in and play other players over the internet: random matches, friends, a rating and a leaderboard.",
                emphasised = false,
                enabled = true,
                onClick = onOnline
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Challenge mode",
                description = "Five new challenges every day: chase a target, defend a total, or take over a match in the middle or in the last few overs.",
                emphasised = false,
                enabled = true,
                onClick = onChallenge
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Advanced Customisation",
                description = "Create your own match formats. Custom teams and tournaments are coming soon.",
                emphasised = false,
                enabled = true,
                onClick = onAdvanced
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "My Player",
                description = "Create your own player and follow his career.",
                emphasised = false,
                enabled = true,
                onClick = onCareer
            )
            Spacer(modifier = Modifier.height(Space.s16))
            // Patch 672: Coach mode's own row, beside My Player, so the two ways to follow a season sit together.
            MenuButton(
                title = "Coach mode",
                description = "Be the coach: pick the side, make the calls and watch the match.",
                emphasised = false,
                enabled = true,
                onClick = onCoach
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Net practice",
                description = "Practise batting, bowling or fielding against the best, with a coach who explains every ball.",
                emphasised = false,
                enabled = com.cricketsim.logic.NetPractice.NET_PRACTICE_ENABLED,
                onClick = onNetPractice
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Trophies",
                description = "Every tournament you have won, with the scorecard of the final.",
                emphasised = false,
                enabled = true,
                onClick = onTrophies
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Full statistics",
                description = "The records of every match you have played: all, Test, ODI, T20 and T10, with the fastest fifties and hundreds.",
                emphasised = false,
                enabled = true,
                onClick = onStatistics
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Settings",
                description = "Difficulty, sound, vibration and commentary.",
                emphasised = false,
                enabled = true,
                onClick = onSettings
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "Credits",
                description = "Who made this game, and who made its voices.",
                emphasised = false,
                enabled = true,
                onClick = onCredits
            )
            Spacer(modifier = Modifier.height(Space.s16))
            MenuButton(
                title = "About",
                description = "What this game is, and how it is played.",
                emphasised = false,
                enabled = true,
                onClick = onAbout
            )
            Spacer(modifier = Modifier.height(Space.s24))
        }
    }
}

/**
 * One row of the menu. The whole row is a single clickable node, so its
 * title and description merge into one TalkBack item, and when it is
 * disabled TalkBack reports it as unavailable.
 */
@Composable
private fun MenuButton(
    title: String,
    description: String,
    emphasised: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.xlarge)
    val titleColor = if (emphasised) colors.onPrimary else colors.onBackground
    val descriptionColor = if (emphasised) colors.onPrimary.copy(alpha = 0.88f) else colors.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Touch.huge)
            // Patch 425: at 0.5 the words in a switched-off row measured 3.22 to 1, under the 4.5 a body text line
            // needs even though the standard exempts a disabled control. Patch 427 then moved the row onto a tinted
            // panel, where 0.61 measures 4.35, so it is 0.65: 4.90 on the panel. The outline stays below 3, so the
            // words, not the line, are what carries the state.
            .alpha(if (enabled) 1f else 0.65f)
            .clip(shape)
            // Patch 427: Play match is the only filled row on this page. Everything else sits on a tinted panel with a
            // hairline edge instead of a 1.5 dp outline, so thirteen rows stop competing with the one that starts a
            // match. On that panel the title measures 14.26 to 1, the description 8.12 to 1 and the hairline 3.27 to 1.
            .background(if (emphasised) colors.primary else colors.surfaceVariant)
            .then(if (emphasised) Modifier else Modifier.border(LineWidth.hairline, colors.outlineVariant, shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.s24, vertical = Space.s24),
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = titleColor)
        Spacer(modifier = Modifier.height(Space.s4))
        Text(text = description, style = MaterialTheme.typography.bodyMedium, color = descriptionColor)
    }
}

/**
 * A small cricket ball: a warm red disc with two dashed seams, drawn on a
 * canvas so there is no image file. Decorative only — its semantics are
 * cleared so screen readers skip it entirely. The seam is drawn in the
 * background colour, so it reads correctly in both the light and dark
 * schemes.
 */
@Composable
private fun CricketBallMark() {
    val ball = MaterialTheme.colorScheme.tertiary
    val seam = MaterialTheme.colorScheme.background
    Canvas(modifier = Modifier.size(PictureSize.mark).clearAndSetSemantics { }) {
        val radius = size.minDimension / 2f
        val middle = center
        drawCircle(color = ball, radius = radius, center = middle)
        val stitches = Stroke(
            width = radius * 0.07f,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(radius * 0.12f, radius * 0.14f))
        )
        for (offset in floatArrayOf(-0.1f, 0.1f)) {
            val x = middle.x + offset * radius
            val path = Path().apply {
                moveTo(x - 0.5f * radius, middle.y - 0.82f * radius)
                cubicTo(
                    x + 0.2f * radius, middle.y - 0.35f * radius,
                    x + 0.2f * radius, middle.y + 0.35f * radius,
                    x - 0.5f * radius, middle.y + 0.82f * radius
                )
            }
            drawPath(path = path, color = seam, style = stitches)
        }
    }
}
