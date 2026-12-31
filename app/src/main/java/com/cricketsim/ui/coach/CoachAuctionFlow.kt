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
import com.cricketsim.logic.CoachAuction
import com.cricketsim.logic.CoachProfile
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 720: the auction - one lot at a time, four ways to answer it, and the price said before he goes in.
 *
 * HOW THE PAGE WORKS. One man is on the block at a time, with what he is and what he starts at. The coach answers with one of four rows: go in at ten over,
 * go in at twenty five over, go to his limit for the man, or stay out. The lot is settled at once, the line says who took him and for how much, and the
 * next lot comes up. There is no timer and no hurry: an auction on a page a blind man is listening to should wait for him.
 *
 * WHAT IS NEVER HIDDEN: what he has to spend, what the lot starts at, and - once a lot is settled - exactly what he paid and what he has left.
 */
@Composable
fun CoachAuctionFlow(
    coach: CoachProfile,
    lots: List<CoachAuction.Lot>,
    rivals: List<CoachAuction.Rival>,
    message: String?,
    onSettle: (CoachAuction.Lot, Int) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var index by remember { mutableStateOf(0) }
    val lot = lots.getOrNull(index)
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading("The auction")
        Spacer(modifier = Modifier.height(Space.s8))
        Text("You have ${coach.budget} thousand to spend. ${lots.size} lots are being called.", style = MaterialTheme.typography.bodyLarge)
        message?.let {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(modifier = Modifier.height(Space.s16))
        if (lot == null) {
            Text("That is the end of the auction.", style = MaterialTheme.typography.bodyLarge)
        } else {
            Text("Lot ${index + 1} of ${lots.size}", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(Space.s4))
            Text(
                "${lot.player.name}, from ${lot.from}. Batting ${lot.player.battingRating}, bowling ${lot.player.bowlingRating}, fielding ${lot.player.fieldingRating}. Bidding starts at ${lot.startingPrice} thousand.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(Space.s16))
            val steps = listOf(10, 25)
            steps.forEach { step ->
                OptionButton(
                    title = "Go in at ${lot.startingPrice + step} thousand",
                    description = "You bid ${lot.startingPrice + step} for him and the room answers.",
                    enabled = coach.budget >= lot.startingPrice + step,
                    emphasised = false
                ) { onSettle(lot, lot.startingPrice + step); index += 1 }
                Spacer(modifier = Modifier.height(Space.s8))
            }
            OptionButton(
                title = "Go to your limit for him: ${coach.budget} thousand",
                description = "You will not be outbid: you will pay what the room makes you pay, up to everything you have.",
                enabled = coach.budget > lot.startingPrice,
                emphasised = false
            ) { onSettle(lot, coach.budget); index += 1 }
            Spacer(modifier = Modifier.height(Space.s8))
            OptionButton(
                title = "Stay out of this one",
                description = "You pass, and the room decides without you.",
                enabled = true,
                emphasised = false
            ) { onSettle(lot, 0); index += 1 }
            Spacer(modifier = Modifier.height(Space.s12))
            Text("The room: " + rivals.joinToString(", ") { it.club } + ".", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(Space.s16))
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
        ) { Text("Back to the hub") }
    }
}
