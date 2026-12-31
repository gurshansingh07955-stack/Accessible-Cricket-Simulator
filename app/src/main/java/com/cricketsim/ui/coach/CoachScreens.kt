package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.cricketsim.logic.CareerWorld
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.CoachWorld
import com.cricketsim.persistence.CoachStore
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.custom.TextInputPage
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import kotlinx.coroutines.launch
import java.util.UUID

private enum class CoachStep { Menu, Resume, Name, Age, Country, State, Club, Details }

/**
 * Patch 672: Home > Coach mode, part one of the mode: the menu (start a coach, resume a coach) and the pages that make one - his name,
 * his age, his country, his state and the club he coaches - then the coach's own page, which says who he is, where he works and what
 * the game's cricket makes of him so far.
 *
 * WHAT COMES NEXT, so this page is honest about itself: the hub, the season, the squad and the matches are later parts, and the page
 * says so rather than showing an empty menu that looks broken. Nothing here touches a career: a coach lives in `coaches.json` (see
 * [CoachStore]) and `careers.json` is never read or written by this flow.
 *
 * HOW IT IS LAID OUT, the same discipline as My Player, because it is the same player reading it: every page begins with its Back
 * button, then one heading, then one choice per row; a mistake is read out as a live region; a choice that cannot be made is shown
 * switched off with its reason. Every row reads its title and its description together, so a TalkBack user hears what a choice does
 * before taking it.
 */
@Composable
fun CoachFlow(onExit: () -> Unit) {
    val context = LocalContext.current
    val store = remember { CoachStore(context) }
    val scope = rememberCoroutineScope()

    var coaches by remember { mutableStateOf<List<CoachProfile>?>(null) }
    // True when the file on the phone held coaches this version could not read. They are kept on the phone (SafeFiles), and the menu
    // says so rather than showing "No saved coaches yet" as if there had never been any.
    var coachesKeptAside by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        coaches = store.load()
        coachesKeptAside = store.damaged()
    }

    var step by remember { mutableStateOf(CoachStep.Menu) }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var ageText by remember { mutableStateOf("") }
    var country by remember { mutableStateOf<String?>(null) }
    var stateName by remember { mutableStateOf<String?>(null) }
    var clubName by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<CoachProfile?>(null) }

    val list = coaches
    if (list == null) {
        BackHandler(onBack = onExit)
        PageColumn {
            PageHeading("Coach mode")
            Spacer(modifier = Modifier.height(Space.s8))
            Text("Loading your coaches.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    // Makes the coach from everything chosen, saves him, and opens his own page.
    val createCoach: () -> Unit = {
        val chosenCountry = country ?: CareerWorld.COUNTRIES.first()
        val chosenState = stateName ?: ""
        val profile = CoachProfile(
            id = UUID.randomUUID().toString(),
            firstName = firstName.trim(),
            lastName = lastName.trim(),
            age = ageText.toIntOrNull() ?: CoachWorld.MIN_AGE,
            country = chosenCountry,
            state = chosenState,
            club = clubName ?: CoachWorld.clubs(chosenCountry, chosenState).firstOrNull() ?: "",
            level = CoachWorld.CLUB,
            createdAt = System.currentTimeMillis(),
            season = 1,
            reputation = 0,
            boardConfidence = 50
        )
        val updated = (list + profile).take(CoachWorld.MAX_COACHES)
        coaches = updated
        selected = profile
        step = CoachStep.Details
        scope.launch { store.save(updated) }
    }

    when (step) {
        CoachStep.Menu -> {
            BackHandler(onBack = onExit)
            PageColumn {
                BackButton(onExit)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Coach mode")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Be the coach. You never bat, bowl or field: you pick the side, make the calls and watch the match. " +
                        "You can keep up to ${CoachWorld.MAX_COACHES} coaches at a time. You have ${list.size}.",
                    style = MaterialTheme.typography.bodyLarge
                )
                if (coachesKeptAside) {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = "A file of saved coaches on this phone could not be read by this version of the game. Nothing in it has " +
                            "been deleted: it has been kept, and it will not be written over. If you start a new coach, the old file is " +
                            "kept beside it, under a name ending in damaged.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Spacer(modifier = Modifier.height(Space.s16))
                val full = list.size >= CoachWorld.MAX_COACHES
                OptionButton(
                    title = "Start new coach",
                    description = if (full) "You already have ${CoachWorld.MAX_COACHES} coaches." else "Add a coach and start at club level.",
                    enabled = !full,
                    emphasised = true
                ) {
                    firstName = ""; lastName = ""; ageText = ""; country = null; stateName = null; clubName = null
                    step = CoachStep.Name
                }
                Spacer(modifier = Modifier.height(Space.s12))
                OptionButton(
                    title = "Resume coach",
                    description = if (list.isEmpty()) "No saved coaches yet." else if (list.size == 1) "1 saved coach." else "${list.size} saved coaches.",
                    enabled = list.isNotEmpty(),
                    emphasised = false
                ) { step = CoachStep.Resume }
            }
        }

        CoachStep.Resume -> {
            val back = { step = CoachStep.Menu }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Resume coach")
                Spacer(modifier = Modifier.height(Space.s8))
                Text("Choose the coach to open.", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                list.forEach { c ->
                    OptionButton(c.fullName, "${c.describe()} ${c.levelLine()}", true, false) {
                        selected = c
                        step = CoachStep.Details
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
            }
        }

        CoachStep.Name -> CoachNamePage(
            first = firstName,
            last = lastName,
            onFirst = { firstName = it },
            onLast = { lastName = it },
            onContinue = { step = CoachStep.Age },
            onBack = { step = CoachStep.Menu }
        )

        CoachStep.Age -> TextInputPage(
            title = "Your age",
            hint = "Type the coach's age, from ${CoachWorld.MIN_AGE} to ${CoachWorld.MAX_AGE}.",
            label = "Age",
            value = ageText,
            onValueChange = { ageText = it.filter(Char::isDigit).take(2) },
            numeric = true,
            validate = { v ->
                val n = v.toIntOrNull()
                if (n == null || n < CoachWorld.MIN_AGE || n > CoachWorld.MAX_AGE) "Please type an age from ${CoachWorld.MIN_AGE} to ${CoachWorld.MAX_AGE}." else null
            },
            onContinue = { step = CoachStep.Country },
            onBack = { step = CoachStep.Name }
        )

        CoachStep.Country -> {
            val back = { step = CoachStep.Age }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your country")
                Spacer(modifier = Modifier.height(Space.s8))
                Text("Choose the country you coach in.", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                CareerWorld.COUNTRIES.forEach { c ->
                    OptionButton(c, "${CareerWorld.states(c).size} states with a domestic team in the game.", true, c == country) {
                        if (country != c) { stateName = null; clubName = null }
                        country = c
                        step = CoachStep.State
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
            }
        }

        CoachStep.State -> {
            val chosenCountry = country ?: CareerWorld.COUNTRIES.first()
            val back = { step = CoachStep.Country }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your state")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Choose your state in $chosenCountry. The clubs you can coach are in it, and its side is the level above you.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s16))
                CareerWorld.states(chosenCountry).forEach { s ->
                    OptionButton(s.name, "Domestic team${if (s.domesticTeams.size > 1) "s" else ""}: ${s.domesticTeams.joinToString(", ")}.", true, s.name == stateName) {
                        if (stateName != s.name) clubName = null
                        stateName = s.name
                        step = CoachStep.Club
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
            }
        }

        CoachStep.Club -> {
            val chosenCountry = country ?: CareerWorld.COUNTRIES.first()
            val chosenState = stateName ?: ""
            val back = { step = CoachStep.State }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your club")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Choose the club you coach in $chosenState. A coach starts at club level; the state side is above you, and the national side above that.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s16))
                CoachWorld.clubs(chosenCountry, chosenState).forEach { club ->
                    OptionButton(club, "A club in $chosenState.", true, club == clubName) {
                        clubName = club
                        createCoach()
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
            }
        }

        CoachStep.Details -> {
            val coach = selected
            val back = { step = CoachStep.Menu }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading(coach?.fullName ?: "Your coach")
                Spacer(modifier = Modifier.height(Space.s8))
                if (coach != null) {
                    Text(coach.describe(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.levelLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.standingLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s24))
                    Text(
                        text = "The season, your squad, the toss and the matches come in the next parts of coach mode. Your coach is saved on this phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(Space.s24))
                    Button(
                        onClick = back,
                        modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                    ) { Text("Back to coach mode") }
                }
            }
        }
    }
}

/**
 * The name page: two boxes, the first focused as the page opens, and a mistake read out rather than only coloured. The same shape as
 * My Player's name page, without the photo, because a coach has no photo in the game yet.
 */
@Composable
private fun CoachNamePage(
    first: String,
    last: String,
    onFirst: (String) -> Unit,
    onLast: (String) -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit
) {
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val lastFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focus.requestFocus()
        } catch (e: Exception) {
            // The box was not on screen yet; the coach can still tap it.
        }
    }
    fun clean(s: String): Boolean = s.isNotBlank() && s.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' }
    val submit: () -> Unit = {
        error = when {
            !clean(first) -> "Please type your first name, using letters only."
            !clean(last) -> "Please type your last name, using letters only."
            else -> null
        }
        if (error == null) onContinue()
    }
    BackHandler(onBack = onBack)
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading("Your name")
        Spacer(modifier = Modifier.height(Space.s8))
        Text("Type the coach's first name and last name.", style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s16))
        OutlinedTextField(
            value = first,
            onValueChange = { error = null; onFirst(it.take(CoachWorld.MAX_NAME_LENGTH)) },
            label = { Text("First name") },
            singleLine = true,
            isError = error != null && !clean(first),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { try { lastFocus.requestFocus() } catch (e: Exception) { } }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus)
        )
        Spacer(modifier = Modifier.height(Space.s12))
        OutlinedTextField(
            value = last,
            onValueChange = { error = null; onLast(it.take(CoachWorld.MAX_NAME_LENGTH)) },
            label = { Text("Last name") },
            singleLine = true,
            isError = error != null && clean(first) && !clean(last),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(lastFocus)
        )
        error?.let {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
            )
        }
        Spacer(modifier = Modifier.height(Space.s24))
        Button(
            onClick = { submit() },
            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
        ) { Text("Continue") }
    }
}
