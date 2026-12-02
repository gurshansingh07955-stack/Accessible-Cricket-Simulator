package com.cricketsim.ui.accessibility

import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics

/**
 * One TalkBack action (patch 168): the name TalkBack lists in the Actions menu of the element it is on, and what it does.
 *
 * Patch 171: the actions of a screen are now on EVERY element of the screen, not only on its heading (see ScreenActions.kt). `quickActions` is the
 * modifier for an element's OWN actions (for example "Hear the details" on one row of a list, or a heading's list): they come first, then the
 * screen's actions that the element does not already offer. Two `customActions` on one element cannot be combined by Compose (only one is kept),
 * so this modifier writes the combined list in one place.
 */
class QuickAction(val label: String, val run: () -> Unit)

/** Adds the element's own TalkBack actions, followed by the screen's actions. */
fun Modifier.quickActions(actions: List<QuickAction>): Modifier = composed {
    val own = actions.map { it.label }
    val extra = ScreenActions.labels.filter { it !in own }
    if (actions.isEmpty() && extra.isEmpty()) {
        Modifier
    } else {
        Modifier.semantics {
            customActions = actions.map { action ->
                CustomAccessibilityAction(action.label) {
                    try { action.run() } catch (e: Exception) { }
                    true
                }
            } + extra.map { label ->
                CustomAccessibilityAction(label) {
                    ScreenActions.run(label)
                    true
                }
            }
        }
    }
}
