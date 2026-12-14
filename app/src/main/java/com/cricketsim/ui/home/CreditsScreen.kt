package com.cricketsim.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.PageWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.ui.theme.Tracking
import androidx.compose.ui.unit.sp
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.TextButton

/**
 * The Credits page (Home, after Settings; patch 137, rewritten in patch 308).
 *
 * Patch 308 rewrote it because the page had stopped being true. Patch 137 said the English commentary, the umpires, the toss
 * presenter and the appeal sounds were ElevenLabs. They are not any more: the commentary is Gemini Algenib and Alnilam, the
 * field umpire Gemini Orus, the third umpire Kokoro, the toss presenter Gemini Fenrir with the captains in Schedar and
 * Algenib, the press conference in Achird, Kore, Rasalgethi, Zephyr and Schedar, and the six appeals are those voices
 * layered. Only the auctioneer's 850 calls and the sound effects are still ElevenLabs. A credit page that names the wrong
 * engine is worse than none, because it is the page the licence position rests on.
 *
 * So every engine and every source the game ships is now named, each with what it made:
 *   1. How the game is shared (free, no ads, no purchases, non-commercial) - the fact the licences are read against.
 *   2. Developed by Technical Accessibility World.
 *   3. Hindi commentary, recorded by IAS Production Studios.
 *   4. The English voices, engine by engine: Gemini, Kokoro, Piper with the VCTK corpus (its CC BY 4.0 attribution line is
 *      carried word for word, with both source links), and ElevenLabs for the auctioneer and the sound effects.
 *   5. The other sound sources: Delta Productions, the CC0 auction gavel from Freesound, the crowd recording, and the
 *      public-domain national anthems from Wikimedia Commons.
 *   6. The third-party code that wants attribution, all Apache-2.0.
 *   7. The beta testers: the number (21) and the thank you, with no individual names, because he asked for the number and
 *      not a list. BETA_TESTER_COUNT is the one place the number lives.
 *
 * WRITTEN FOR THE EAR, like every other page. Back comes first, the page title is a heading, every section title is a real
 * heading so TalkBack's heading navigation jumps between them, each credit is one body paragraph, each link is a full-width
 * button that says where it goes and that it opens outside the game, and a link that cannot open says so in a live region
 * instead of failing silently. Nothing is an image, nothing needs to be seen, and the reading order is the column order.
 * The page also registers its own TalkBack action, Back, so the Actions menu works here like it does everywhere else.
 */
@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    var linkProblem by remember { mutableStateOf(false) }

    fun open(url: String) {
        val opened = runCatching { uriHandler.openUri(url) }.isSuccess
        linkProblem = !opened
    }

    RegisterScreenActions(listOf(QuickAction("Back") { onBack() }))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.s32, vertical = Space.s24),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(modifier = Modifier.widthIn(max = PageWidth.reading).fillMaxWidth()) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = Touch.minimum)) {
                Text("Back", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(Space.s24))

            Text(
                text = "Credits",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = Tracking.wide,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(Space.s12))
            Text(
                text = "The people, the voices and the tools behind the game.",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            if (linkProblem) {
                Spacer(modifier = Modifier.height(Space.s16))
                Text(
                    text = "Sorry, that link could not be opened. Check that this phone has a web browser.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
                )
            }

            // How the game is shared. This is here because of the licences: whether a use is commercial decides what most
            // of the audio below is allowed to do, so the page states it plainly rather than leaving it to be worked out.
            CreditHeading("How this game is shared")
            CreditBody(
                "Accessible Cricket Simulator is free. There are no ads, no purchases, no subscriptions and no donations, " +
                    "and nobody pays to play it. It is a non-commercial project, made for blind and low-vision players, and " +
                    "its source is public."
            )

            // The developer.
            CreditHeading("Developed by")
            CreditBody("Accessible Cricket Simulator is developed by Technical Accessibility World.")
            CreditLink("Open Technical Accessibility World on YouTube") { open(TECHNICAL_ACCESSIBILITY_WORLD_URL) }

            // The Hindi commentary.
            CreditHeading("Hindi commentary")
            CreditBody(
                "The Hindi commentary in this game is original, and it was recorded professionally by IAS Production Studios. " +
                    "All copyright is reserved by them."
            )
            CreditBody(
                "If you would like to work with IAS Production Studios, or to contact them, visit their YouTube channel."
            )
            CreditLink("Open IAS Production Studios on YouTube") { open(IAS_PRODUCTION_STUDIOS_URL) }

            // The English voices, engine by engine.
            CreditHeading("The English voices")
            CreditBody(
                "Every English voice in this game is generated by a computer. None of them is a recording of a real " +
                    "commentator, umpire or player, and no broadcaster's audio is used."
            )

            CreditHeading("Commentary, umpires, toss, press conference and appeals: Google Gemini")
            CreditBody(
                "The commentary box, the field umpire, the toss presenter, the two toss captains, the press conference and " +
                    "the six appeals are all made with Google's Gemini voices."
            )
            CreditBody(
                "In the commentary box, Algenib is the excited lead commentator and Alnilam is the calm co-commentator. Orus " +
                    "is the field umpire, Fenrir is the toss presenter, and the two captains are Schedar and Algenib. The " +
                    "press conference reporters are Achird, Kore, Rasalgethi and Zephyr, and Schedar is the player answering " +
                    "them. Each appeal is five Gemini voices layered together."
            )

            CreditHeading("Third umpire: Kokoro")
            CreditBody(
                "The third umpire's voice is made with Kokoro-82M, an open speech model released under the Apache License 2.0."
            )
            CreditLink("Open the Kokoro-82M model page") { open(KOKORO_URL) }

            CreditHeading("TV director: Piper and the VCTK corpus")
            CreditBody(
                "The TV director's voice was generated with a speech model trained on the VCTK corpus, Centre for Speech " +
                    "Technology Research, University of Edinburgh, licensed under CC BY 4.0, and fine-tuned from a Hi-Fi TTS " +
                    "base model, also licensed under CC BY 4.0. The speech engine is Piper."
            )
            CreditLink("Open the VCTK corpus page") { open(VCTK_URL) }
            Spacer(modifier = Modifier.height(Space.s4))
            CreditLink("Open the Hi-Fi TTS page") { open(HIFITTS_URL) }

            CreditHeading("Auctioneer and sound effects: ElevenLabs")
            CreditBody(
                "The auctioneer's calls are made with ElevenLabs, and so are most of the game's sound effects, including the " +
                    "DRS sounds, the crowd cheers, the rain, the stadium horns and drums, the duck, the run steps and the " +
                    "press conference room."
            )
            CreditBody(
                "Why ElevenLabs: its voices and sounds are generated, not copied from any real commentator, umpire or " +
                    "broadcast, so no one's work is reused without permission. ElevenLabs is named here so that it is always " +
                    "credited, wherever the game goes."
            )
            CreditLink("Open ElevenLabs") { open(ELEVENLABS_URL) }

            // The other sound sources.
            CreditHeading("More sound effects: Delta Productions")
            CreditBody(
                "Delta Productions helped with some of the sound effects in this game, such as the sound of the stumps going " +
                    "down when a batter is bowled out, and others. Thank you, Delta Productions."
            )
            CreditBody("You can find their game on the Google Play Store, and visit their website.")
            CreditLink("Open the Delta Productions game on Google Play") { open(DELTA_PRODUCTIONS_PLAY_STORE_URL) }
            Spacer(modifier = Modifier.height(Space.s4))
            CreditLink("Open the Delta Productions website") { open(DELTA_PRODUCTIONS_WEBSITE_URL) }

            CreditHeading("The auction gavel")
            CreditBody(
                "The auctioneer's gavel is Gavel on wooden desk by Aerny, from Freesound, released under CC0, which puts it " +
                    "in the public domain."
            )
            CreditLink("Open the gavel on Freesound") { open(FREESOUND_GAVEL_URL) }

            CreditHeading("Crowd and national anthems")
            CreditBody(
                "The long crowd sound under a match is a recording by Arunangshu Banerjee. The national anthems are " +
                    "public-domain recordings from Wikimedia Commons, each cut to its first ten seconds."
            )

            // The code.
            CreditHeading("Built with")
            CreditBody(
                "The game is written in Kotlin and built with Jetpack Compose and other libraries from Google and the Kotlin " +
                    "project, all under the Apache License 2.0: AndroidX Core, Lifecycle and Activity Compose, Compose UI and " +
                    "Material 3, Kotlin coroutines, and Gson, which saves a match in progress."
            )

            // The beta testers. The number is what he asked for; he does not want individual names listed.
            CreditHeading("Special game supporters")
            CreditBody(
                "Our special game supporters are the " + BETA_TESTER_COUNT + " beta testers who played this game before " +
                    "anyone else. Thank you for testing it, for your time and your patience, and for your honest feedback. " +
                    "The game is better because of every one of you."
            )

            Spacer(modifier = Modifier.height(Space.s48))
            // A hairline, purely decorative (no semantics, so never a stop).
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(LineWidth.hairline)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            Spacer(modifier = Modifier.height(Space.s32))
            Text(
                text = "Thank you for playing.",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(Space.s24))
        }
    }
}

@Composable
private fun CreditHeading(text: String) {
    Spacer(modifier = Modifier.height(Space.s40))
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.semantics { heading() }
    )
    Spacer(modifier = Modifier.height(Space.s12))
}

@Composable
private fun CreditBody(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onBackground
    )
    Spacer(modifier = Modifier.height(Space.s12))
}

@Composable
private fun CreditLink(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Touch.comfortable)
            .semantics { contentDescription = "$label. Opens in your web browser or app." }
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

private const val TECHNICAL_ACCESSIBILITY_WORLD_URL = "https://youtube.com/@technicalaccessibilityworl"
private const val IAS_PRODUCTION_STUDIOS_URL = "https://youtube.com/@anoopsinghspecialtv"
private const val ELEVENLABS_URL = "https://elevenlabs.io"
private const val KOKORO_URL = "https://huggingface.co/hexgrad/Kokoro-82M"
private const val VCTK_URL = "https://datashare.ed.ac.uk/handle/10283/3443"
private const val HIFITTS_URL = "https://www.openslr.org/109/"
private const val FREESOUND_GAVEL_URL = "https://freesound.org/people/Aerny/sounds/618138"
private const val DELTA_PRODUCTIONS_PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=com.fantacycricket.game"
private const val DELTA_PRODUCTIONS_WEBSITE_URL = "https://deltaproduction.me/"

/**
 * How many beta testers the page thanks. He asked for the number, not the names: the page states 21 and thanks them
 * together, and no individual tester is listed. Change this number, not the sentence.
 */
private const val BETA_TESTER_COUNT = 21
