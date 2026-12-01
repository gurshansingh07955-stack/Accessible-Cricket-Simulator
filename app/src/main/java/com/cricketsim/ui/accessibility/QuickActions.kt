package com.cricketsim.ui.accessibility

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics

/**
 * One TalkBack action (patch 168): the name TalkBack lists in the Actions menu of the element it is on, and what it does.
 *
 * Why the game has them. TalkBack's Actions menu (open it on the focused element) lists the "custom actions" of that element. They are the quickest way for a screen-reader
 * user to reach something without swiping past everything between: the first element of a screen (its heading) carries shortcuts to what the screen offers, and to
 * information the screen would otherwise make you swipe down to hear ("Hear the score", "Hear the last ball"). A press-and-hold or a gesture always has an alternative
 * (a labelled long-click action, or a list), as before.
 *
 * Several actions go in ONE list per element: when an element gets more than one `customActions`, only one of them is kept.
 */
class QuickAction(val label: String, val run: () -> Unit)

/** Adds the TalkBack actions to an element. An empty list changes nothing. */
fun Modifier.quickActions(actions: List<QuickAction>): Modifier =
    if (actions.isEmpty()) this
    else semantics {
        customActions = actions.map { action ->
            CustomAccessibilityAction(action.label) {
                action.run()
                true
            }
        }
    }
