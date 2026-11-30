# The computer's toss, and Test sessions (patch 167)

**The computer's toss.** Until now, when the computer won the toss it chose bat or bowl by a coin. `PitchReport.aiTossDecision` now reads what the pitch report tells the player: the **pitch** (dusty: bat; flat: bat; green or bowling: bowl), the **dew** (only under lights: heavy dew bowl, light dew a little), the **sky** (cloud or rain: bowl), a high **par score** (a flat pitch: bat) and the **time of day** (morning: bowl first, the new ball will move; afternoon: bat first, the pitch will turn later; evening: a little towards bowling). Each reason leans the decision, and the decision keeps some doubt: from 10 to 90 percent for bowling (about 16 points per point of lean), so the computer is sensible but not predictable. It is used in the toss of quick matches, series and tournaments (`TossScreen.makeToss`, reading the weather the pitch report rolled, `MatchWeatherCache.peek`). Not changed: career mode's toss, and the toss between two computer sides in tournaments.

**Test sessions.** A Test day is three sessions of 30 overs (lunch, tea, stumps). They are now **named by the time of day**: a day Test (the morning choice) has the **morning, afternoon and evening** sessions; a day-night Test the **afternoon, evening and night** sessions. The names are in the lunch, tea and stumps pop-ups ("That is the end of the morning session on day 1", "Day 1, afternoon session begins") and in Match info ("Day 2 of 5, evening session"). Each session also has its own small character (`WeatherSystem.getTestSessionEffects`, by the match clock `TestMatch.sessionIndex` and `dayIndex`; the pitch is freshest on day one and worn by day five):

| | Fast bowlers | Spinners | Batters |
|---|---|---|---|
| **Day Test, morning** | up to +13% wickets on day 1, +5% later | -2% | 3 to 6% fewer boundaries |
| **Day Test, afternoon** | -3% | up to +7% as the pitch wears | +2% boundaries |
| **Day Test, evening** | +2% | up to +7% on a worn pitch | |
| **Day-night, afternoon** | -3% | up to +7% | +2% boundaries |
| **Day-night, evening** (lights on) | +6 to 8% (pink ball swing) | | |
| **Day-night, night** | +8% | -3% | 4% fewer boundaries |

All small, in the same spirit as patch 166: they nudge, they do not decide. Not measured on the full engine. The new ball (after 80 overs), the pitch wear and the drinks breaks are unchanged. Not done: the lights do not come on at a particular over, and a Test with no time chosen (a Ranji Trophy match, or an older save) keeps the plain "first, second, third session" names and no effect.
