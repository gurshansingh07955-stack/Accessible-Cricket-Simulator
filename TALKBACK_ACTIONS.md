# TalkBack actions, part 1 (patch 168)

TalkBack's **Actions menu** (open it on the focused element) lists an element's custom actions. The game now uses it as the quickest route to what a screen offers: **the first element of a screen (its heading) carries shortcuts**, and shortcuts that **read out** information the screen would otherwise make you swipe down to hear. Press-and-hold and gesture controls already had alternatives (a labelled long-click action such as "Back foot", or a list); they are unchanged.

`ui/accessibility/QuickActions.kt`: `QuickAction(label, run)` and `Modifier.quickActions(list)`. (One list per element: with two `customActions` on one element only one is kept.) `PageHeading` takes an optional list of actions, and `ActionOptionButton` is an `OptionButton` that takes them.

**Covered in this part**
* **Home**: the title offers every destination: Play match, Resume match (when there is one), Tournament, Challenge mode, My Player, Net practice, Advanced Customisation, Trophies, Full statistics, Settings, Credits, About.
* **The match** (batting or bowling, quick match, series, tournament, challenge, career): the heading offers **Hear the score**, **Hear the last ball**, **Hear the situation** (target, runs needed, both run rates, win chance, projected score), **Hear the batters and the bowler**, **Open the scorecard**, **Open match info**, **Open settings**, **Leave match**.
* **Every popup built on the shared info screen** (the match result, leave match, innings break, rain delay and the like): its buttons are actions on its heading (View scorecard, Share scorecard, Copy scorecard, Return to home; Keep playing, Save and leave ...).
* **The tournament hub** (every league and cup, custom tournaments, series matches, the IPL season): the title offers **Show Matches / Table / Venues / Stats**, **Hear the next match**, **Play my match** or **Resume my match** or **Simulate next match**, **Simulate until my next match**, **Simulate the rest of the tournament** (not while it is busy), **Leave tournament**.
* **A series' page**: Hear the details, Play this series, Delete this series.
* **Career, the home tab**: Hear my player, Open my squad, Open the clubs, Open my profile, Back to My Player.
* **Challenge mode**: the heading hears today's progress; each ready challenge in the list has **Hear the details** (the whole situation, without opening it); the challenge page can read its situation.

**Not covered yet (next parts)**: the other career tabs (Play, Calendar, Points table), the IPL auction hall, the Playing XI, toss and team-selection screens, Advanced Customisation (editing teams, players, tournaments), net practice, settings, statistics and the rest. Everything that was a button before is still a button.
