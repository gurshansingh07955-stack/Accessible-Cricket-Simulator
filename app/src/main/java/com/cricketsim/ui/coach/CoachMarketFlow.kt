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
import com.cricketsim.logic.CoachMarket
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.Team
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 718: the market - the scout's list, one man at a time, with what he costs and what the coach has left.
 *
 * THE PAGES.
 *  1. The scout's list: every man he found, with his club, his ratings and his fee, and what the coach has in the bank at the top of the page.
 *  2. One man: what he is, what he would cost, and three things the coach can do about him - a week's trial, sign him, or go back.
 *  3. Let a man go: his own squad, each man with his fee and what would come back, and the plain warning that he cannot go below eleven.
 *
 * WHAT IS NEVER HIDDEN: the money. The page says what he has, what each man costs, and what a signing would leave him, before he decides. A man he cannot
 * afford says so on his own page rather than after a failed tap.
 */
@Composable
fun CoachMarketFlow(
    coach: CoachProfile,
    squad: Team,
    prospects: List<CoachMarket.Prospect>,
    message: String?,
    onTrial: (CoachMarket.Prospect) -> Unit,
    onSign: (CoachMarket.Prospect) -> Unit,
    onDrop: (String) -> Unit,
    onBack: () -> Unit
) {
    var chosen by remember { mutableStateOf<CoachMarket.Prospect?>(null) }
    var dropping by remember { mutableStateOf(false) }
    val man = chosen

    when {
        man != null -> {
            val back = { chosen = null }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading(man.player.name)
                Spacer(modifier = Modifier.height(Space.s8))
                Text(man.line(), style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = CoachMarket.problem(coach, man) ?: "You have ${coach.budget} thousand, so you can sign him and have ${coach.budget - man.fee} thousand left.",
                    style = MaterialTheme.typography.bodyLarge
                )
                message?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = { onTrial(man) },
                    enabled = coach.budget >= CoachMarket.TRIAL_COST,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("A week's trial, for ${CoachMarket.TRIAL_COST}") }
                Spacer(modifier = Modifier.height(Space.s8))
                Button(
                    onClick = { onSign(man) },
                    enabled = CoachMarket.problem(coach, man) == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Sign him for ${man.fee}") }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the list") }
            }
        }

        dropping -> {
            val back = { dropping = false }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Let a man go")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Every man in your squad, with what would come back to the budget if you let him go. You cannot go below ${CoachMarket.MIN_SQUAD} players.",
                    style = MaterialTheme.typography.bodyLarge
                )
                message?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s16))
                squad.players.forEach { p ->
                    val problem = CoachMarket.dropProblem(squad, p.id)
                    OptionButton(
                        title = p.name,
                        description = "Batting ${p.battingRating}, bowling ${p.bowlingRating}, fielding ${p.fieldingRating}. " +
                            (problem ?: "Letting him go would bring ${CoachMarket.feeOf(p) / 2} thousand back."),
                        enabled = problem == null,
                        emphasised = false
                    ) { onDrop(p.id) }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the list") }
            }
        }

        else -> {
            BackHandler(onBack = onBack)
            PageColumn {
                BackButton(onBack)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("The market")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "You have ${coach.budget} thousand to spend. Your scout has found these men at the other clubs of your state.",
                    style = MaterialTheme.typography.bodyLarge
                )
                message?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s16))
                prospects.forEach { p ->
                    OptionButton(
                        title = "${p.player.name}, ${p.fee} thousand",
                        description = "${p.club}. Batting ${p.player.battingRating}, bowling ${p.player.bowlingRating}, fielding ${p.player.fieldingRating}.",
                        enabled = true,
                        emphasised = false
                    ) { chosen = p }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s12))
                Button(
                    onClick = { dropping = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Let a man go") }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the hub") }
            }
        }
    }
}
