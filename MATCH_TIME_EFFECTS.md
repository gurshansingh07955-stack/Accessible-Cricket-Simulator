# Match time: what it changes in play (patch 166)

Patch 165 added the choice (Morning, Afternoon, Evening; a Test: Morning or Day-night). Until now the only effect on play was the dew of a match under lights. Now the time of day nudges the ball itself, **a little, in the directions real cricket goes** (`WeatherSystem.getTimeOfDayEffects`, applied in `MatchEngine.simulateBall` and in `AiBallModel.sample`, so the matches the computer plays for you follow the same rules). Nothing changes when no time was chosen (career mode, challenges, the other teams' matches).

| Time | Fast bowlers | Spinners | Batters |
|---|---|---|---|
| **Morning** (fresh, damp pitch, cool air) | New ball moves: up to **+15% wickets** at the start of the innings, fading to nothing over the first 30% of the overs (a Test: the first 20 overs of the first innings). The second innings gets half. | 2% fewer wickets | Up to 8% fewer fours and sixes early on |
| **Afternoon** (hot, dry, firm) | 3% fewer wickets | As the pitch dries and wears through the match, up to **+7% wickets** by the end | 2% more boundaries in the first innings |
| **Evening** (day-night, lights) | New ball swings a little: up to +6% wickets early on (a day-night Test: +2% throughout, the pink ball) | The dew of the second innings (the existing boost to boundaries) makes the ball slippery: up to **-10% wickets**, more at a ground with heavy dew | The existing dew boost to boundaries in the second innings |

**How big.** All of it together is worth about a tenth of a wicket and a few runs an innings, so it does not decide a match: it nudges. That size is from the formulas (the wicket chance is about 5 percent a ball, so 15 percent of it over the first 6 overs of a T20 is about 0.1 of a wicket); it was **not measured on the full engine**, which cannot be run here. If a morning feels too weak or too strong, the numbers are the 0.15, 0.08, 0.06, 0.07, 0.10 and 0.03 in `getTimeOfDayEffects`.

**The pitch report** now has a "Time of day" section (text only) and the toss advice counts it: a morning leans to bowling first, an afternoon to batting first (the pitch will turn later), an evening to bowling first when the dew is only light (heavy dew already did).

**Not done**: the computer captain's own toss choice does not look at the time of day yet; the Test engine has no separate sessions (morning, afternoon, evening of each day), so a Test only has the first-morning and the day-night effects above.
