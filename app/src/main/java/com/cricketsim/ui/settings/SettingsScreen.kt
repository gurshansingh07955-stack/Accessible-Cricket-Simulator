package com.cricketsim.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import com.cricketsim.ui.accessibility.selectable
import androidx.compose.foundation.selection.selectableGroup
import com.cricketsim.ui.accessibility.toggleable
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.BuildInfo
import com.cricketsim.audio.AiCommentaryMode
import com.cricketsim.audio.AudioPack
import com.cricketsim.audio.FieldingMode
import com.cricketsim.audio.HindiPack
import com.cricketsim.audio.HindiPackUpdate
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.Difficulty
import com.cricketsim.online.CallRing
import com.cricketsim.online.DeleteAccountScreen
import com.cricketsim.online.OnlineSession
import com.cricketsim.persistence.CrashGuard
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.match.ScorecardText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The web's settings page, in the same accessible patterns as the setup
 * flow: one linear scrolling column, Back FIRST (it's a long page, so Back
 * is not a dozen swipes away), section headings, and the built-in
 * `toggleable`/`selectable` modifiers so each row is one item that
 * TalkBack announces with its role and state ("Sound effects, switch,
 * on"). The whole row is the tap target, not just the small control.
 *
 * It reads and writes GameServices, so changes apply and are saved the
 * moment they are made, both from the first screen and from inside a
 * match (where it is an overlay on the match screen, since leaving the
 * match screen would throw the match away).
 *
 * Difficulty is here because the web's settings have it and the match
 * screen had it hardcoded to Medium. Its labels are just the four level
 * names: what each level changes lives in MatchEngine's difficulty
 * modifier and is not described in the web's settings UI either.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onYourData: (() -> Unit)? = null) {
    val services = LocalGameServices.current
    // Patch 384: deleting the online account happens on its own screen, in place of the settings list, so it is one place
    // and one way back rather than a dialog on top of everything else.
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        DeleteAccountScreen(onBack = { deleting = false })
        return
    }
    // Patch 528: the ring sound. Three ways to choose it, as he asked on 20 December: the game's own ring, one of the phone's ringtones, or a sound file he
    // picks himself. The two that need a list of their own are pages in place of this one, the same way deleting an account is.
    val context = LocalContext.current
    var ringPage by remember { mutableStateOf("") }
    val pickRing = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            // Back or Cancel in the phone's own file picker: nothing changes, and the game says so rather than leaving him wondering.
            services?.announceSpoken("Nothing was chosen, so the ring is unchanged.")
        } else {
            CallRing.setFile(context, uri)
            services?.announceSpoken("Ring sound set to the file you picked.")
        }
        ringPage = ""
    }
    if (ringPage == "tones") {
        RingTonePage(onBack = { ringPage = "" })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )

        if (services == null) {
            Spacer(modifier = Modifier.height(Space.s16))
            Text("Settings aren't available right now.")
            return@Column
        }

        val settings = services.settings

        // TalkBack actions (patch 171): change the main settings from anywhere on the page.
        RegisterScreenActions(
            Difficulty.values().map { level ->
                val levelName = level.name.lowercase()
                QuickAction("Set difficulty to $levelName") {
                    services.update { it.copy(difficulty = level) }
                    services.announceSpoken("Difficulty set to $levelName.")
                }
            } + listOf(
                QuickAction("Hear the current difficulty") { services.announceSpoken("Difficulty is ${services.settings.difficulty.name.lowercase()}.") },
                QuickAction("Turn sound effects on or off") {
                    val on = !services.settings.soundEffects
                    services.update { it.copy(soundEffects = on) }
                    services.announceSpoken(if (on) "Sound effects on." else "Sound effects off.")
                },
                QuickAction("Turn vibration on or off") {
                    val on = !services.settings.vibration
                    services.update { it.copy(vibration = on) }
                    services.announceSpoken(if (on) "Vibration on." else "Vibration off.")
                }
            )
        )

        SectionHeading("Difficulty")
        Column(modifier = Modifier.selectableGroup()) {
            Difficulty.values().forEach { level ->
                RadioRow(
                    label = level.name.lowercase().replaceFirstChar { it.uppercase() },
                    description = null,
                    selected = settings.difficulty == level,
                    onSelect = { services.update { it.copy(difficulty = level) } }
                )
            }
        }

        SectionHeading("Sound and feel")
        SwitchRow(
            label = "Sound effects",
            description = "Background music, crowd, bat and ball, rain, and the timing ticks for batting and bowling.",
            checked = settings.soundEffects,
            onChange = { on -> services.update { it.copy(soundEffects = on) } }
        )
        SwitchRow(
            label = "Vibration",
            description = "Buzzes for the timing rhythm, wickets and boundaries. The timing beeps still play with this off, so the rhythm can be played by ear.",
            checked = settings.vibration,
            onChange = { on -> services.update { it.copy(vibration = on) } }
        )
        SwitchRow(
            label = "Spoken commentary",
            description = "Reads each ball aloud. Only used when TalkBack is off, because TalkBack already reads it.",
            checked = settings.spokenCommentary,
            onChange = { on -> services.update { it.copy(spokenCommentary = on) } }
        )
        SwitchRow(
            label = "On-field chatter",
            description = "The players and the fielders talk between balls, under the commentary and never over the ball. Offline matches only.",
            checked = settings.chatterOn,
            onChange = { on -> services.update { it.copy(chatterOn = on) } }
        )
        SwitchRow(
            label = "Chatter in Hindi",
            description = "The players talk in Hindi instead of English. The commentary has its own switch just below.",
            checked = settings.chatterHindi,
            onChange = { on -> services.update { it.copy(chatterHindi = on) } }
        )

        HindiCommentarySection(
            hindiOn = settings.commentaryHindi,
            onSetHindi = { on -> services.update { it.copy(commentaryHindi = on) } },
            announce = { words -> services.announceSpoken(words) }
        )

        SectionHeading("Voice calls")
        Text("Ring sound: " + CallRing.describe(context), style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s8))
        Column(modifier = Modifier.selectableGroup()) {
            RadioRow(
                label = "The game's ring",
                description = "The ring picked for the game. It is also what rings if a ringtone or a file you chose cannot be read any more.",
                selected = CallRing.kind == CallRing.Kind.GAME,
                onSelect = {
                    CallRing.setKind(context, CallRing.Kind.GAME)
                    services?.announceSpoken("Ring sound set to the game's ring.")
                }
            )
            RadioRow(
                label = "One of the phone's ringtones",
                description = "Choose from the ringtones already on this phone.",
                selected = CallRing.kind == CallRing.Kind.SYSTEM,
                onSelect = { ringPage = "tones" }
            )
            RadioRow(
                label = "A file you pick",
                description = "Choose a sound file from this phone. The game keeps permission to it, so it plays next time without asking again.",
                selected = CallRing.kind == CallRing.Kind.FILE,
                onSelect = { pickRing.launch(arrayOf("audio/*")) }
            )
        }

        val crowdPercent = (settings.crowdVolume * 100).roundToInt()
        Spacer(modifier = Modifier.height(Space.s8))
        Text("Crowd volume: $crowdPercent percent", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = settings.crowdVolume,
            onValueChange = { value -> services.update { it.copy(crowdVolume = value) } },
            valueRange = 0f..1f,
            steps = 9,
            modifier = Modifier.semantics {
                contentDescription = "Crowd volume"
                stateDescription = "$crowdPercent percent"
            }
        )

        val musicPercent = (settings.musicVolume * 100).roundToInt()
        Spacer(modifier = Modifier.height(Space.s8))
        Text("Background music volume: $musicPercent percent", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = settings.musicVolume,
            onValueChange = { value -> services.update { it.copy(musicVolume = value) } },
            valueRange = 0f..1f,
            steps = 9,
            modifier = Modifier.semantics {
                contentDescription = "Background music volume"
                stateDescription = "$musicPercent percent"
            }
        )

        SectionHeading("Batting controls")
        SwitchRow(
            label = "Batting without gestures",
            description = "Choose footwork, shot and intent from lists with your screen reader's ordinary swipes, instead of tapping and swiping on the screen. The timing tap stays.",
            checked = settings.menuBatting,
            onChange = { on -> services.update { it.copy(menuBatting = on) } }
        )

        if (settings.menuBatting) {
            // Footwork is chosen inside the batting window in this mode, so the button is needed.
            Text(
                "Face next ball stays on while Batting without gestures is on.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = Space.s8, vertical = Space.s8)
            )
        } else {
            SwitchRow(
                label = "Face next ball button",
                description = "On: tap or long-press to face each ball, as before. Off: the ball arrives by itself after a countdown, and you choose front or back foot by tilting your phone left or right.",
                checked = settings.faceNextBall,
                onChange = { on -> services.update { it.copy(faceNextBall = on) } }
            )
            if (!settings.faceNextBall) {
                Text(
                    "Seconds before the next ball",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = Space.s8, vertical = Space.s8)
                )
                listOf(10, 15, 20).forEach { option ->
                    RadioRow(
                        label = "$option seconds",
                        description = null,
                        selected = settings.autoBowlSeconds == option,
                        onSelect = { services.update { it.copy(autoBowlSeconds = option) } }
                    )
                }
            }
        }

        SectionHeading("Manual fielding")
        Text(
            "Choose who does the fielding. With manual fielding your phone's own voice tells you who is catching, his fielding rating and where the catch is coming from, with or without a screen reader.",
            style = MaterialTheme.typography.bodySmall
        )
        Column(modifier = Modifier.selectableGroup()) {
            FieldingMode.values().forEach { mode ->
                RadioRow(
                    label = mode.label,
                    description = mode.description,
                    selected = settings.fieldingMode == mode,
                    onSelect = { services.update { it.copy(fieldingMode = mode) } }
                )
            }
        }

        SectionHeading("Running between the wickets")
        Text(
            "When you bat, your phone's own voice tells you where the ball went and who is closing in on it. Swipe up with two fingers to run, down to stay; no swipe in five seconds means no run. After a run it tells you where the ball and the fielder are and you may go again. In career mode, when you are the non-striker, you accept or refuse your partner's calls.",
            style = MaterialTheme.typography.bodySmall
        )
        Column(modifier = Modifier.selectableGroup()) {
            RadioRow(
                label = "You decide the runs",
                description = "You choose every run. Taking more than the shot is worth is risky.",
                selected = settings.manualRunning,
                onSelect = { services.update { it.copy(manualRunning = true) } }
            )
            RadioRow(
                label = "The computer decides the runs",
                description = "The runs are worked out for you, as they always were.",
                selected = !settings.manualRunning,
                onSelect = { services.update { it.copy(manualRunning = false) } }
            )
        }
        if (settings.manualRunning) {
            Text(
                "How you answer a running decision. Only the way you choose is on the screen.",
                style = MaterialTheme.typography.bodySmall
            )
            Column(modifier = Modifier.selectableGroup()) {
                RadioRow(
                    label = "Swipe with two fingers",
                    description = "Up to run, down to stay. No buttons on the screen.",
                    selected = !settings.runByButtons,
                    onSelect = { services.update { it.copy(runByButtons = false) } }
                )
                RadioRow(
                    label = "Buttons on the screen",
                    description = "A Run button and a Stay button. No swiping.",
                    selected = settings.runByButtons,
                    onSelect = { services.update { it.copy(runByButtons = true) } }
                )
            }
        }

        SectionHeading("Milestone pop-ups")
        Text(
            "A pop-up when a player reaches a milestone: a 50 or a 100, three or more wickets in an innings, a hat-trick or a double hat-trick. It shows how he did it, with the balls, fours, sixes and strike rate for a batter or the overs, runs, wickets and economy for a bowler. The crowd applauds, and you press OK to carry on. In career mode it is for your own player; in every other match it is for both sides.",
            style = MaterialTheme.typography.bodySmall
        )
        Column(modifier = Modifier.selectableGroup()) {
            RadioRow(
                label = "Show milestone pop-ups",
                description = "A pop-up with the crowd's applause after each milestone.",
                selected = settings.milestonePopups,
                onSelect = { services.update { it.copy(milestonePopups = true) } }
            )
            RadioRow(
                label = "Do not show milestone pop-ups",
                description = "The match carries on without stopping for milestones.",
                selected = !settings.milestonePopups,
                onSelect = { services.update { it.copy(milestonePopups = false) } }
            )
        }

        // Patch 465: graphics. The drawn parts of the game - the match view page and the ball coming in on the batting screen - are
        // off until this is turned on, so nothing about a build that has never been asked reads differently from before. Two radios
        // in a selectable group, the same shape as every other on-off setting here, so TalkBack reports the group and which one is on.
        SectionHeading("Graphics")
        Text(
            // Patch 491: this paragraph named the first two drawings the game ever had. Since then the score strip, the over strip, the
            // last ball, the bowling aim, the fielding map, the running, the catch, the DRS pitch, the fall of wickets, the innings break,
            // the toss, the milestones, the result, the league tables, the statistics, the trophies and the career record all draw too.
            // It says what the drawings are now, without reading out a list of seventeen pages to somebody using TalkBack.
            "Drawings, for a player who can see the screen: the match view page; the ball, the field and the aim on the batting, bowling and fielding screens; the scorecard, the innings break and the toss; the milestone and result cards; and the tables, records and trophies pages. Nothing here changes what is spoken, and with graphics off the game reads exactly as it did before.",
            style = MaterialTheme.typography.bodySmall
        )
        Column(modifier = Modifier.selectableGroup()) {
            RadioRow(
                label = "Show graphics",
                description = "The drawn pages, cards and tables throughout the game.",
                selected = settings.graphics,
                onSelect = { services.update { it.copy(graphics = true) } }
            )
            RadioRow(
                label = "No graphics",
                description = "Nothing drawn anywhere. The game reads as it always has.",
                selected = !settings.graphics,
                onSelect = { services.update { it.copy(graphics = false) } }
            )
        }

        SectionHeading("Voice commentary")
        Text(
            "Pre-recorded commentators react to what happens in the match.",
            style = MaterialTheme.typography.bodySmall
        )
        Column(modifier = Modifier.selectableGroup()) {
            AiCommentaryMode.values().forEach { mode ->
                RadioRow(
                    label = mode.label,
                    description = mode.description,
                    selected = settings.aiCommentaryMode == mode,
                    onSelect = { services.update { it.copy(aiCommentaryMode = mode) } }
                )
            }
        }

        Spacer(modifier = Modifier.height(Space.s24))
        OutlinedButton(onClick = { services.resetSettings() }, modifier = Modifier.fillMaxWidth()) {
            Text("Reset to defaults")
        }

        // Patch 309: a copy of everything the game keeps on this phone, and the way to put one back. Not offered from the settings
        // overlay inside a match (onYourData is null there): that is not the moment to be restoring a career.
        onYourData?.let { open ->
            SectionHeading("Your data")
            Text(
                "Save everything the game keeps on this phone into one file, or put a copy back: your careers, a match in progress, " +
                    "the tournaments and series you have started, your trophies, your statistics and the teams and players you made. " +
                    "It is the way to move all of it to a new phone, and to get it back if you ever uninstall the game.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
                Text("Save or restore your data")
            }
        }

        // Patch 384: Play requires that an account can be removed from inside the app, so this is where it happens. Shown only
        // when this phone is signed in, because an account that does not exist cannot be deleted.
        if (OnlineSession.signedIn()) {
            SectionHeading("Your account")
            Text(
                "You are signed in as " + (OnlineSession.username ?: "") + ". The account lives on the server, not on this phone, " +
                    "and it can be deleted from here for good. The game itself can still be played without one.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = { deleting = true },
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.error
            ) { Text("Delete my account", color = MaterialTheme.colorScheme.error) }
        }

        // Patch 391: the two pages on the web, reachable from inside the game. Shown whether or not this phone is signed in,
        // because the privacy policy has to be reachable by anybody using the game, and the deletion page explains how to
        // ask when the game cannot be opened at all.
        val linkContext = LocalContext.current
        var linkProblem by remember { mutableStateOf("") }
        SectionHeading("Privacy and terms")
        Text(
            "Three pages on the web. The first says what the game does with your information. The second says how to delete " +
                "your account, and how to ask us to do it if you cannot open the game. The third is the rules for the online " +
                "part, the part where players talk to each other. Each one opens in your browser, and " +
                "the back button brings you straight back here.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(
            onClick = { linkProblem = openInBrowser(linkContext, LegalPages.PRIVACY) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Privacy policy. Opens your browser.")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(
            onClick = { linkProblem = openInBrowser(linkContext, LegalPages.DELETE_ACCOUNT) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Delete your account. Opens your browser.")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        // Patch 620: the rules for the online part, beside the other two pages.
        OutlinedButton(
            onClick = { linkProblem = openInBrowser(linkContext, LegalPages.TERMS) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Terms of use. Opens your browser.")
        }
        if (linkProblem.isNotEmpty()) {
            Text(linkProblem, style = MaterialTheme.typography.bodyLarge)
        }

        // Patch 413: the sounds can be checked at any time, whether or not anything has gone wrong.
        //
        // This used to be a report that appeared only after a failure, and whenever it appeared it said "the bundled sound
        // did not load". Since patch 412 every healthy phone writes a line into that file, so that sentence was about to be
        // shown to everybody and be false. There is one section now: press the button, the pack is opened for real, and the
        // answer is spoken, shown and offered to share. No crash is needed to read it and none to send it.
        val audioContext = LocalContext.current
        val soundScope = rememberCoroutineScope()
        var soundCheck by remember { mutableStateOf<String?>(null) }
        var soundNotes by remember { mutableStateOf(CrashGuard.audioPackReport(audioContext)) }
        var checkingSounds by remember { mutableStateOf(false) }
        SectionHeading("Check the sounds")
        Text(
            "Check which sounds this phone is using, and share what it finds. Nothing is sent anywhere unless you share it.",
            style = MaterialTheme.typography.bodyMedium
        )
        // Patch 421: which build he is holding, here rather than on a screen of its own, because this is where he already
        // comes to check what the app is doing. The words are BuildInfo's, the same ones the About page and the report use.
        Spacer(modifier = Modifier.height(Space.s8))
        Text(BuildInfo.line(), style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(
            onClick = { services.announceSpoken(BuildInfo.sentence()) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Hear which build this is") }
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(
            onClick = {
                checkingSounds = true
                soundScope.launch {
                    // Off the main thread: the first check can decrypt the whole pack, and that on the main thread freezes
                    // TalkBack for as long as it takes.
                    val text = withContext(Dispatchers.IO) {
                        val packLine = AudioPack.checkNow(audioContext)
                        val notes = CrashGuard.audioPackReport(audioContext)
                        // Patch 421: the build names itself at the top, so a check that is shared says which build it came
                        // from without anybody having to ask.
                        val head = BuildInfo.line() + "\n" + packLine
                        if (notes == null) head else head + "\n\n" + notes.trimEnd()
                    }
                    soundCheck = text
                    soundNotes = CrashGuard.audioPackReport(audioContext)
                    checkingSounds = false
                    services.announceSpoken(text)
                }
            },
            enabled = !checkingSounds,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (checkingSounds) "Checking the sounds." else "Check the sounds on this phone") }
        soundCheck?.let { text ->
            Spacer(modifier = Modifier.height(Space.s8))
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = { ScorecardText.share(audioContext, "Cricket game sounds", text) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Share what it found") }
        }
        if (soundNotes != null) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = {
                    CrashGuard.clearAudioPackReport(audioContext)
                    soundNotes = null
                },
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.error
            ) { Text("Delete the sound notes", color = MaterialTheme.colorScheme.error) }
        }

        // Patch 404: the audio pack's fingerprint and build date used to sit here in a section of their own. They are in the
        // problem report now, and only there. A player opening Settings wants their own things, not a build fingerprint.

        // A crash the game had on this phone (patch 162): the report can be shared so the cause can be found. Shown only when there is one.
        val crashContext = LocalContext.current
        var crashReport by remember { mutableStateOf(CrashGuard.report(crashContext)) }
        crashReport?.let { report ->
            SectionHeading("Problem report")
            Text(
                "The game closed unexpectedly. You can share this report so the cause can be found.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = { ScorecardText.share(crashContext, "Cricket game crash report", report) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Share crash report") }
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = {
                    CrashGuard.clearReport(crashContext)
                    crashReport = null
                },
                modifier = Modifier.fillMaxWidth(),
                borderColor = MaterialTheme.colorScheme.error
            ) { Text("Delete crash report", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Spacer(modifier = Modifier.height(Space.s24))
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() }
    )
    Spacer(modifier = Modifier.height(Space.s4))
}

/**
 * Patch 564: the Hindi commentary on the Settings screen.
 *
 * He asked for the Hindi set to be his own choice rather than something the app does to him: a switch for the
 * commentary, a download he starts himself, and a way to take it off the phone again. It sits right after the chatter
 * switch because both decide which language the match is in, and the chatter description used to say the commentary
 * stays in English, which stops being true the moment this switch exists.
 *
 * The download is offered only while the set is not on the phone, and the switch appears only once it is. A switch that
 * could be turned on with no clips behind it would do nothing and say nothing, and he judges every sound by ear. Each
 * step says what is happening in words, the way every other action on this screen does.
 */
@Composable
private fun HindiCommentarySection(
    hindiOn: Boolean,
    onSetHindi: (Boolean) -> Unit,
    announce: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(HindiPack.installedVersion(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var confirmingRemove by remember { mutableStateOf(false) }

    SectionHeading("Hindi commentary")
    Text(
        if (installed > 0) {
            "The Hindi set is on this phone, version $installed. The two commentators speak Hindi instead of English, and it plays without a connection."
        } else {
            "The commentary can be in Hindi instead of English. It is one download of about 6 megabytes, and after that it plays without a connection."
        },
        style = MaterialTheme.typography.bodyLarge
    )
    Spacer(modifier = Modifier.height(Space.s8))
    if (status.isNotEmpty()) {
        Text(status, style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s8))
    }
    if (installed > 0) {
        SwitchRow(
            label = "Hindi commentary",
            description = "The two commentators speak Hindi instead of English.",
            checked = hindiOn,
            onChange = { on ->
                onSetHindi(on)
                announce(if (on) "Hindi commentary on." else "English commentary on.")
            }
        )
        if (confirmingRemove) {
            Text(
                "Remove the Hindi commentary from this phone? It can be downloaded again.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(Space.s8))
            Row {
                Button(onClick = {
                    HindiPack.clear(context)
                    installed = 0
                    confirmingRemove = false
                    onSetHindi(false)
                    status = "The Hindi commentary has been removed."
                    announce("The Hindi commentary has been removed. The commentary is English again.")
                }) { Text("Remove it") }
                Spacer(modifier = Modifier.width(Space.s16))
                OutlinedButton(onClick = {
                    confirmingRemove = false
                    announce("The Hindi commentary is kept.")
                }) { Text("Keep it") }
            }
        } else {
            OutlinedButton(onClick = {
                confirmingRemove = true
                announce("Remove the Hindi commentary from this phone? Two buttons follow. Remove it, or keep it.")
            }) { Text("Remove the Hindi commentary") }
        }
    } else {
        Button(
            onClick = {
                if (!busy) {
                    busy = true
                    status = "Looking for the Hindi commentary."
                    announce("Looking for the Hindi commentary.")
                    scope.launch {
                        val offer = HindiPackUpdate.offer(context)
                        if (offer == null) {
                            busy = false
                            status = "There is no Hindi commentary to download just now. Try again later."
                            announce("There is no Hindi commentary to download just now. Try again later.")
                            return@launch
                        }
                        status = "Downloading the Hindi commentary."
                        announce("Downloading the Hindi commentary.")
                        var said = 0
                        val failure = HindiPackUpdate.install(context, offer) { percent ->
                            if (percent >= said + 25) {
                                said = percent
                                scope.launch { status = "Downloading the Hindi commentary, " + percent + " per cent." }
                            }
                        }
                        busy = false
                        if (failure == null) {
                            installed = HindiPack.installedVersion(context)
                            status = "The Hindi commentary is ready."
                            onSetHindi(true)
                            announce("The Hindi commentary is ready, and it is on.")
                        } else {
                            status = failure
                            announce(failure)
                        }
                    }
                }
            },
            enabled = !busy
        ) { Text(if (busy) "Downloading the Hindi commentary" else "Download the Hindi commentary") }
    }
    Spacer(modifier = Modifier.height(Space.s12))
}

@Composable
private fun SwitchRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(vertical = Space.s12, horizontal = Space.s8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.width(Space.s16))
        // onCheckedChange = null: the enclosing Row's toggleable() owns the
        // interaction, so the row reads and acts as one switch.
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RadioRow(label: String, description: String?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = Space.s12, horizontal = Space.s8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(modifier = Modifier.width(Space.s16))
        Column {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Patch 528: the phone's own ringtones, as a list inside the game.
 *
 * The phone's ringtone chooser is a system screen whose rows TalkBack reads inconsistently and whose way back is a Cancel button that means something
 * different on every phone, so this page lists them here instead: one row per ringtone, each read as its name with its role, chosen with a tap, and Back
 * at the top like every other page in the game.
 */
@Composable
private fun RingTonePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val services = LocalGameServices.current
    val tones = remember { CallRing.systemRingtones(context) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
        Spacer(modifier = Modifier.height(Space.s8))
        Text("The phone's ringtones", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Spacer(modifier = Modifier.height(Space.s8))
        if (tones.isEmpty()) {
            Text("This phone did not offer any ringtones to the game, so the game's own ring is used.")
        }
        Column(modifier = Modifier.selectableGroup()) {
            for (tone in tones) {
                RadioRow(
                    label = tone.first,
                    description = null,
                    selected = CallRing.systemUri == tone.second,
                    onSelect = {
                        CallRing.setSystem(context, tone.second)
                        services?.announceSpoken("Ring sound set to " + tone.first + ".")
                        onBack()
                    }
                )
            }
        }
    }
}
