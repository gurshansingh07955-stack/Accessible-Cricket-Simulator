# International captain: choose your squad (patch 184)

When you are the **captain of a national team** in Career mode, the first time you play a match of each international series or tournament the game asks you to name a **squad of 15 to 18 players** first. The Playing XI of every match of that series or tournament is then picked from them (by you, as before, for the matches you play; by the computer for the ones it plays).

## The squad page
- Back, the heading, the count (live), then **Auto select**, **Last squad**, **Confirm squad**, any message, and the list, grouped under Wicketkeepers, Batsmen, All-rounders and Bowlers.
- Each player reads as one line: name, role, batting hand and rating, bowling style and rating, then **his last 15 matches** (runs, innings, average, strike rate; wickets, overs, economy).
- You are always in the squad (you cannot be taken out). A squad needs a wicketkeeper (if the pool has one) and at least five bowlers or all-rounders.
- **Auto select**: two keepers, five batsmen, three all-rounders, five bowlers, you included, picked by rating with recent form moving a player up or down by up to 6 points.
- **Last squad**: the squad you named last time, as far as those players are still available, topped up with auto picks.
- A series uses your country's squad as the series has it. A tournament uses its own squad **and** the rest of your country's players in the game (a tournament squad is only about 15).

## The log of recent matches
Every international match your team plays (live or simulated) adds each XI player's line to `CareerProfile.intlLog` (by player name, last 15 each, `SquadFormLine`). **Matches played before this patch are not in it**: the game kept nothing about other players then, so the page says "No international matches recorded yet." until the log fills.

## Notes
- Confirming cuts your side in that competition's saved state to the squad (`CareerSquad.apply`); the opponent is untouched. Simulating a whole series without ever playing a match uses the full squad.
- Saved in the career: `intlSquads` (tournament id to names), `lastIntlSquad`, `intlLog`, `intlLogged`; all nullable, so older saves load.
- Code: `logic/CareerSquad.kt`, `ui/career/CareerSquadScreen.kt`, the `CPlay.PickSquad` step in `CareerHubScreens.kt`.
