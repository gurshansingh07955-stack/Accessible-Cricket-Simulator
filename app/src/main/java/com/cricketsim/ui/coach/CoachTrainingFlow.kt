package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cricketsim.logic.CoachTraining
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.Team
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.theme.Space

private fun roleWord(role: PlayerRole): String = when (role) {
    PlayerRole.BATSMAN -> "batsman"
    PlayerRole.BOWLER -> "bowler"
    PlayerRole.WICKETKEEPER -> "wicketkeeper"
    else -> "all-rounder"
}

/**
 * Patch 696: the week's training - one man, one part of his game, one page at a time.
 *
 * THE TWO PAGES.
 *  1. Choose a man: every player in the squad as one row, reading his name, his role, his three ratings and how many points of training he has left
 *     this season. A man with none left is on the page but cannot be chosen, and says why, so nothing is silently missing.
 *  2. Choose the work: batting, bowling or fielding, each row saying his rating there before the week. Tapping one is the week, and the hub saves it.
 *
 * WHAT IS NEVER HIDDEN: the number he is working from, and the number of points he has left. The coach is spending something real, and the page says
 * what, before he spends it.
 */
@Composable
fun CoachTrainingFlow(
    team: Team,
    gains: Map<String, Int>,
    // Patch 722: what a specialist coach adds to a week of work, so the page says what the week is actually worth.
    bonus: Int = 0,
    onDone: (CoachTraining.Plan) -> Unit,
    onBack: () -> Unit
) {
    var chosen by remember { mutableStateOf<Player?>(null) }
    val man = chosen

    if (man == null) {
        BackHandler(onBack = onBack)
        PageColumn {
            BackButton(onBack)
            Spacer(modifier = Modifier.height(Space.s16))
            PageHeading("The week's training")
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = "Choose one man to work with. Each man can take ${CoachTraining.MAX_GAIN_PER_SEASON} points of training in a season, and each week gives him one point in one part of his game.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(Space.s16))
            team.players.forEach { p ->
                val left = CoachTraining.MAX_GAIN_PER_SEASON - (gains[p.id] ?: 0)
                val description = "${roleWord(p.role)}. Batting ${p.battingRating}, bowling ${p.bowlingRating}, fielding ${p.fieldingRating}. " +
                    if (left <= 0) "No training left this season." else if (left == 1) "One point of training left this season." else "$left points of training left this season."
                OptionButton(
                    title = p.name,
                    description = description,
                    enabled = left > 0,
                    emphasised = false
                ) { chosen = p }
                Spacer(modifier = Modifier.height(Space.s8))
            }
        }
        return
    }

    val back = { chosen = null }
    BackHandler(onBack = back)
    PageColumn {
        BackButton(back)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading("Work with ${man.name}")
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Choose the part of his game to work on. He gains one point there this week.",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(Space.s16))
        val work = listOf(
            CoachTraining.BATTING to "Batting",
            CoachTraining.BOWLING to "Bowling",
            CoachTraining.FIELDING to "Fielding"
        )
        work.forEach { (focus, label) ->
            val rating = CoachTraining.ratingOf(man, focus)
            OptionButton(
                title = label,
                description = "His ${CoachTraining.focusLabel(focus)} is $rating. A week here makes it ${(rating + 1 + bonus).coerceAtMost(99)}" + (if (bonus > 0) ", because you have a specialist coach on it." else "."),
                enabled = true,
                emphasised = false
            ) { onDone(CoachTraining.Plan(man.id, focus)) }
            Spacer(modifier = Modifier.height(Space.s8))
        }
    }
}
