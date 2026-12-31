package com.cricketsim

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import com.cricketsim.audio.GameServices
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.Screen
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.ScreenActions

/**
 * The TalkBack actions every screen offers (patch 171): "Where am I", "Go back", "Go to the home screen" and "Open settings" where they are safe.
 * They are the BASE layer of ScreenActions; a screen's own heading adds its page actions on top (Home's destinations, the match read-outs ...).
 *
 * "Go back" presses the system Back button, so it does exactly what Back does on that screen (inside a match: the Leave confirmation). It is not offered on
 * Home (it would close the app), the welcome screens, the anthems or the match itself. "Go to the home screen" and "Open settings" are offered only on the
 * simple screens, never inside a tournament, career, challenge or match flow, where leaving would throw away what is on the screen.
 */
@Composable
internal fun RootScreenActions(screen: Screen, onGo: (Screen) -> Unit) {
    val services = LocalGameServices.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val token = remember { Any() }
    val actions = rootActionsFor(screen, services, dispatcher, onGo)
    SideEffect { ScreenActions.setBase(token, actions) }
    DisposableEffect(token) { onDispose { ScreenActions.clearBase(token) } }
}

private fun screenName(screen: Screen): String = when (screen) {
    is Screen.Home -> "the home screen"
    is Screen.Welcome -> "the welcome screens"
    is Screen.Challenge -> "Challenge mode"
    is Screen.About -> "About"
    is Screen.Tournament -> "Tournament"
    is Screen.Career -> "My Player, career mode"
    is Screen.Coach -> "Coach mode"
    is Screen.FullStatistics -> "Full statistics"
    is Screen.Trophies -> "Trophies"
    is Screen.Credits -> "Credits"
    is Screen.NetPractice -> "Net practice"
    is Screen.AdvancedCustomisation -> "Advanced Customisation"
    is Screen.Online -> "Online play"
    is Screen.PlayMenu -> "the Play match menu"
    is Screen.Series -> "Play series"
    is Screen.SeriesPlay -> "a series match"
    is Screen.FormatSelection -> "Choose a match format"
    is Screen.Settings -> "Settings"
    is Screen.YourData -> "Your data"
    is Screen.StadiumSelection -> "Choose a ground"
    is Screen.TeamSelection -> "Choose the teams"
    is Screen.MatchTimeSelection -> "Choose the match time"
    is Screen.PlayingXISelection -> "Pick your Playing XI"
    is Screen.TossSelection -> "the toss"
    is Screen.Anthems -> "the national anthems"
    is Screen.Match -> "the match"
    else -> "this screen"
}

private fun rootActionsFor(
    screen: Screen,
    services: GameServices?,
    dispatcher: OnBackPressedDispatcher?,
    onGo: (Screen) -> Unit
): List<QuickAction> {
    val list = ArrayList<QuickAction>()
    val name = screenName(screen)
    list.add(QuickAction("Where am I") { services?.announceSpoken("You are here: $name.") })
    val hasBack = screen !is Screen.Home && screen !is Screen.Welcome && screen !is Screen.Anthems && screen !is Screen.Match
    if (hasBack) {
        list.add(QuickAction("Go back") { dispatcher?.onBackPressed() })
    }
    val simple = screen is Screen.PlayMenu || screen is Screen.FormatSelection || screen is Screen.StadiumSelection ||
        screen is Screen.TeamSelection || screen is Screen.MatchTimeSelection || screen is Screen.PlayingXISelection ||
        screen is Screen.TossSelection || screen is Screen.About || screen is Screen.Credits || screen is Screen.Trophies ||
        screen is Screen.FullStatistics || screen is Screen.Settings || screen is Screen.YourData
    if (simple) {
        list.add(QuickAction("Go to the home screen") { onGo(Screen.Home) })
        if (screen !is Screen.Settings) {
            list.add(QuickAction("Open settings") { onGo(Screen.Settings(returnTo = screen)) })
        }
    }
    return list
}
