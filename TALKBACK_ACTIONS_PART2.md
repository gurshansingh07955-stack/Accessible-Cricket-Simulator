# TalkBack actions, part 2 (patch 171)

**What changed.** The TalkBack actions are now on the WHOLE screen. Before (patch 168) only a screen's title offered them. Now, with the cursor on any button, row or heading, TalkBack's Actions menu lists the screen's actions: on Home, with the cursor on "Play match" you get Play match, Resume match, Tournament, Challenge mode, ... Settings, About, and "Hear the saved match".

**How (no crash).** `ui/accessibility/ScreenActions.kt`: a screen registers its list from a tiny composable (`RegisterScreenActions`); the registry keeps the latest list in plain fields and only the list of labels is Compose state. Every button, outlined button, text button, `clickable`, `selectable` and `toggleable` in the game now comes from that file (the files import these versions; they have the same parameters as the Material and Foundation ones) and adds the actions. Nothing builds a list inside a big screen composable (the cause of the patch 168 crash on the match screen), the match heading stays in its own small composable (patch 170), and every action runs inside a try/catch. The gesture surfaces (batting, fielding) are not changed. Switch it off by making `ScreenActions.labels` always empty.

**Every screen** (the base layer, `RootScreenActions.kt`): **Where am I** (speaks the screen's name), **Go back** (presses system Back, so inside a match it opens the Leave confirmation; not on Home, the welcome screens, the anthems or the match itself), and on the simple screens (play menu, format, ground, teams, match time, Playing XI, toss, About, Credits, Trophies, Full statistics, Settings) **Go to the home screen** and **Open settings**. Never inside a tournament, career, challenge or match flow.

**New page actions**
* Home: **Hear the saved match**, on top of every destination.
* Choose a match format: **Choose One Over / Five Overs / T10 / T20 / One Day International / Test Match**, **Continue with the chosen format**.
* Pick your Playing XI: **Auto-pick my Playing XI**, **Hear how many players are selected**, **Hear my Playing XI so far**, **Continue** (when 11 are picked).
* Toss: **Call heads**, **Call tails**, **Flip the coin**, **Bat first**, **Bowl first**, **Continue**.
* Settings: **Set difficulty to easy / medium / hard / hardest**, **Hear the current difficulty**, **Turn sound effects on or off**, **Turn vibration on or off**.
* Already there (patch 168) and now on every button of their screens: the match read-outs, the popups' buttons, the tournament hub, series, career home, challenge mode.

**Not covered yet:** the other career tabs, the IPL auction hall, net practice, Advanced Customisation editing pages, statistics (they have Where am I, Go back and the other base actions only, plus anything from patch 168).
