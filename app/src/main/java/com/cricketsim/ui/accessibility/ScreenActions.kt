package com.cricketsim.ui.accessibility

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.selection.selectable as foundationSelectable
import androidx.compose.foundation.selection.toggleable as foundationToggleable
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.cricketsim.ui.theme.DisabledControl
import androidx.compose.ui.unit.dp

/**
 * TalkBack actions on the WHOLE screen (patch 171).
 *
 * In patch 168 the actions were only on a screen's heading, so TalkBack offered them only while the cursor was on the title. Now a screen REGISTERS its
 * actions here and every button, row and heading of that screen offers them: with the cursor on "Play match", the Actions menu lists Play match,
 * Resume match, Tournament, Settings ... as well.
 *
 * Two layers, merged (the page's own first):
 *  - the PAGE layer: set by a screen's heading ([RegisterScreenActions]): what that page can do (Home's destinations, the match's read-outs, the toss calls ...);
 *  - the BASE layer: set once for the whole app from MainActivity (RootScreenActions): Where am I, Go back, Go to the home screen, Open settings.
 *
 * How the actions reach every element. The game's own button and row composables are not touched one by one: the files import the versions of Button,
 * OutlinedButton, TextButton, clickable, selectable and toggleable that are defined BELOW (same parameters as the Material and Foundation ones), and these add
 * [screenActions] to the element. A press-and-hold with its own "Rename team" style action is not changed.
 *
 * Why it cannot crash the way patch 168 did. Nothing here builds a list inside a big screen composable: a screen passes its list to [RegisterScreenActions] (a tiny
 * composable with no early return), the registry keeps the LATEST list in plain fields (so an action always runs with the current state, never a stale one),
 * and only the list of LABELS is Compose state (so elements refresh only when the labels change). Every action runs inside a try/catch.
 */
object ScreenActions {
    // Patch 172: several small registrants can share one page (a hub's tab switches AND the open tab's own actions); their lists are joined in order.
    private val pageEntries = LinkedHashMap<Any, List<QuickAction>>()
    private var pageRuns: List<QuickAction> = emptyList()
    private var baseRuns: List<QuickAction> = emptyList()
    private var baseOwner: Any? = null

    /** The labels every element offers right now (page first, then base). The only state; elements read it. */
    var labels: List<String> by mutableStateOf(emptyList())
        private set

    private fun refresh() {
        val merged = (pageRuns.map { it.label } + baseRuns.map { it.label }).distinct()
        if (merged != labels) labels = merged
    }

    fun setPage(owner: Any, actions: List<QuickAction>) {
        pageEntries[owner] = actions
        pageRuns = pageEntries.values.flatten()
        refresh()
    }

    fun clearPage(owner: Any) {
        if (pageEntries.remove(owner) != null) {
            pageRuns = pageEntries.values.flatten()
            refresh()
        }
    }

    fun setBase(owner: Any, actions: List<QuickAction>) {
        baseOwner = owner
        baseRuns = actions
        refresh()
    }

    fun clearBase(owner: Any) {
        if (baseOwner === owner) {
            baseOwner = null
            baseRuns = emptyList()
            refresh()
        }
    }

    /** Runs the action with this label, using the latest list. Never throws. */
    fun run(label: String) {
        val action = pageRuns.firstOrNull { it.label == label } ?: baseRuns.firstOrNull { it.label == label } ?: return
        try {
            action.run()
        } catch (e: Exception) {
            // An action must never take the game down.
        }
    }
}

/**
 * Registers the page's TalkBack actions for as long as the calling composable is on screen. Call it from a SMALL composable (a heading), never from the
 * middle of a long screen composable with early returns.
 */
@Composable
fun RegisterScreenActions(actions: List<QuickAction>) {
    val token = remember { Any() }
    SideEffect { ScreenActions.setPage(token, actions) }
    DisposableEffect(token) { onDispose { ScreenActions.clearPage(token) } }
}

/** Adds the screen's TalkBack actions to this element. */
fun Modifier.screenActions(): Modifier = composed {
    val labels = ScreenActions.labels
    if (labels.isEmpty()) {
        Modifier
    } else {
        Modifier.semantics {
            customActions = labels.map { label ->
                CustomAccessibilityAction(label) {
                    ScreenActions.run(label)
                    true
                }
            }
        }
    }
}

// ---- Drop-in versions of the Material and Foundation controls (same parameters the game uses) ----------------------------

// Patch 453: a disabled filled button carries this palette's own dimmed fill and label, so the word stays readable.
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    M3Button(
        onClick = onClick,
        modifier = modifier.screenActions(),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = DisabledControl.fill,
            disabledContentColor = DisabledControl.label
        ),
        content = content
    )
}

// Patch 432: an optional border colour, for a button that has to look different from the others without becoming a
// different control. Left out, the button is exactly what it was: the null branch calls Material with no border argument,
// so every other outlined button in the game keeps Material's own border and no colour is invented here.
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderColor: Color? = null,
    content: @Composable RowScope.() -> Unit
) {
    // Patch 455: disabled, the button keeps Material's unfilled shape and gets this palette's readable label and faint edge.
    // The enabled branches below are untouched, so every outlined button that can be pressed draws exactly what it drew before.
    if (!enabled) {
        M3OutlinedButton(
            onClick = onClick,
            modifier = modifier.screenActions(),
            enabled = false,
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = DisabledControl.label),
            border = BorderStroke(1.dp, DisabledControl.border),
            content = content
        )
    } else if (borderColor == null) {
        M3OutlinedButton(onClick = onClick, modifier = modifier.screenActions(), enabled = enabled, content = content)
    } else {
        M3OutlinedButton(
            onClick = onClick,
            modifier = modifier.screenActions(),
            enabled = enabled,
            border = BorderStroke(1.dp, borderColor),
            content = content
        )
    }
}

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    M3TextButton(
        onClick = onClick,
        modifier = modifier.screenActions(),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(disabledContentColor = DisabledControl.label),
        content = content
    )
}

fun Modifier.clickable(enabled: Boolean = true, onClickLabel: String? = null, role: Role? = null, onClick: () -> Unit): Modifier =
    this.foundationClickable(enabled = enabled, onClickLabel = onClickLabel, role = role, onClick = onClick).screenActions()

fun Modifier.selectable(selected: Boolean, enabled: Boolean = true, role: Role? = null, onClick: () -> Unit): Modifier =
    this.foundationSelectable(selected = selected, enabled = enabled, role = role, onClick = onClick).screenActions()

fun Modifier.toggleable(value: Boolean, enabled: Boolean = true, role: Role? = null, onValueChange: (Boolean) -> Unit): Modifier =
    this.foundationToggleable(value = value, enabled = enabled, role = role, onValueChange = onValueChange).screenActions()
