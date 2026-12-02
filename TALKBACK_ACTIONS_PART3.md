# TalkBack actions, part 3 (patch 172)

Part 2 put each screen's actions on every element. Part 3 gives the remaining screens their own actions. All of them use the same small registration (`RegisterScreenActions`, ui/accessibility/ScreenActions.kt), built in tiny composables and not inside the long screens, so the crash of patch 168 cannot come back. The registry now lets several registrants share one page (a hub's tab switches plus the open tab's own actions).

* **Career hub**: on every tab, **Show the Home / Game play / Calendar / Points table / Career tab** (the one you are not on) and **Hear the season progress**. Game play adds **Resume my match**, **Play my match**, **Simulate my match**, **Simulate the whole season** (not while it is busy) and **Hear my next match**. Points table adds **Open <competition>** for each competition and **Back to the list of competitions**. Home keeps its patch 168 actions.
* **IPL auction hall**: **Hear the player and the bid**, **Hear my purse and squad**, **Place a bid**, **Pass on this player**, **Next player**, **Check squads**, **Skip the rest of this set**, **Simulate the rest of the auction**, **Leave the auction**. The buttons are offered only when the screen's own buttons are enabled (not while the auction runs by itself).
* **Full statistics**: **Show <tab> statistics** for the other tabs, **Hear the overview**.
* **Trophies**: **Hear my trophies**.
* **Menus**: Advanced Customisation (its four sections), Play match (Quick match, Play series), Net practice (batting, bowling, and the two choices of what to face or bowl).

Not covered, on purpose: the long team and ground lists (dozens of actions would make the menu slower than swiping), and the gesture screens for batting, bowling and fielding. They have Where am I, Go back and the other base actions.
