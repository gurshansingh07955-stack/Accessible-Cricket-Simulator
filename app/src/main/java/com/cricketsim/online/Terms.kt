package com.cricketsim.online

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.settings.LegalPages
import com.cricketsim.ui.settings.openInBrowser
import kotlinx.coroutines.delay

/**
 * Patch 621: accepting the rules for the online part.
 *
 * Play's user-generated-content policy requires that a player accepts the app's terms before they can create or upload anything, and a page a person can
 * reach is not the same thing as an acceptance. This holds the acceptance, on this phone, and the two ways it is asked for: a page shown once before the
 * online part opens to an account that has not accepted, and a row on the page where an account is made.
 *
 * It is kept on the phone rather than on the account because the acceptance is about this device's player and needs no server change; a new phone asks
 * once more, which is the safe direction to be wrong in. The version is stored with it, so changing the rules later can ask again by changing one constant.
 *
 * None of this touches the offline game: it needs no account, it is not behind this page, and the page's own Back button leaves the online part altogether.
 */
object Terms {
    /** The date on the terms page this acceptance is for. Changing it asks everybody once more. */
    const val VERSION = "2026-12-23"
    private const val PREFS = "terms"
    private const val KEY = "accepted_version"

    fun accepted(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) == VERSION

    fun accept(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, VERSION).apply()
    }
}

/**
 * The page an account that has not accepted the rules meets before the online part opens. It says what the rules are for, opens them, and takes the
 * acceptance. It is read out when it appears, because the person who wrote the rules asked for them to be readable by ear and this is the first thing a
 * new player meets.
 */
@Composable
internal fun TermsPage(onAccept: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val services = LocalGameServices.current
    var problem by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        delay(500)
        services?.announceSpoken(
            "The rules for the online part. Accept them to play online. The offline game needs no account, and none of this applies to it."
        )
    }
    BackHandler(onBack = onBack)
    PageColumn {
        BackButton(onBack)
        Gap(16)
        PageHeading("The rules for the online part")
        Text(
            "Before you play online, you have to accept the rules for the online part: what you may not say in a message, a voice message or a call, " +
                "and what happens if you do. They are one page on the web, and the button below opens them in your browser.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap(8)
        Text(
            "The offline game needs no account, and none of this applies to it. You can read the rules at any time afterwards in Settings, " +
                "under Privacy and terms.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        ActionButton("Read the rules. Opens your browser.") { problem = openInBrowser(context, LegalPages.TERMS) }
        if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodyLarge)
        ActionButton("I accept the rules", emphasised = true) { Terms.accept(context); onAccept() }
        ActionButton("Not now") { onBack() }
    }
}

/**
 * The same acceptance on the page where an account is made, as one line and a tick. The whole row is the tick, so it is one stop for a screen reader
 * rather than a checkbox and a label that have to be found separately.
 */
@Composable
internal fun TermsAgreeRow(agreed: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf("") }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = agreed, role = Role.Checkbox, onValueChange = onChange)
    ) {
        Checkbox(checked = agreed, onCheckedChange = null)
        Spacer(Modifier.width(10.dp))
        Text("I accept the rules for the online part.", style = MaterialTheme.typography.bodyLarge)
    }
    ActionButton("Read the rules. Opens your browser.") { problem = openInBrowser(context, LegalPages.TERMS) }
    if (problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodyLarge)
}
