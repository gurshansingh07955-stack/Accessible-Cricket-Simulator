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
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.CoachStaff
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 719: the staff page - four jobs, who is in post, and the three men he could have instead.
 *
 * ONE PAGE, READ TOP TO BOTTOM. For each job: who is in post and what he is worth, then the three men on offer with the sentence he would hear about each -
 * what the job does and what the man costs - and a row to let the man in post go. Nothing is behind a second tap, because a coach listening down a page
 * should hear the whole choice in the order he would think about it.
 *
 * WHAT THE PAGE NEVER HIDES: the money at the top, what each man costs, and what the job actually does. A man he cannot afford says so on his own row
 * rather than after a tap.
 */
@Composable
fun CoachStaffFlow(
    coach: CoachProfile,
    message: String?,
    onHire: (CoachStaff.Candidate) -> Unit,
    onRelease: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var opened by remember { mutableStateOf<String?>(null) }
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading("Your staff")
        Spacer(modifier = Modifier.height(Space.s8))
        Text("You have ${coach.budget} thousand to spend. ${CoachStaff.summary(coach)}", style = MaterialTheme.typography.bodyLarge)
        message?.let {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(modifier = Modifier.height(Space.s16))
        CoachStaff.ROLES.forEach { role ->
            val inPost = CoachStaff.qualityOf(coach, role.kind)
            Text(
                text = if (inPost > 0) "${role.title}: your man is in post, quality $inPost." else "${role.title}: nobody in post.",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(Space.s4))
            Text(role.what, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(Space.s8))
            if (inPost > 0) {
                OptionButton("Let your ${role.title.lowercase()} go", "Nothing comes back to the budget: a contract is a contract.", true, false) {
                    onRelease(role.kind)
                }
                Spacer(modifier = Modifier.height(Space.s8))
            }
            if (opened == role.kind) {
                CoachStaff.candidates(coach, role.kind).forEach { man ->
                    val problem = CoachStaff.problem(coach, man)
                    OptionButton(
                        title = "${man.name}, ${man.cost} thousand",
                        description = man.line() + (problem?.let { " $it" } ?: ""),
                        enabled = problem == null,
                        emphasised = false
                    ) { onHire(man) }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                OutlinedButton(
                    onClick = { opened = null },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Close the ${role.title.lowercase()} list") }
            } else {
                OptionButton(
                    title = "See the ${role.title.lowercase()}s available",
                    description = "Three men, of different quality and cost.",
                    enabled = true,
                    emphasised = false
                ) { opened = role.kind }
            }
            Spacer(modifier = Modifier.height(Space.s16))
        }
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
        ) { Text("Back to the hub") }
    }
}
