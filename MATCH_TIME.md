# Match time: morning, afternoon, evening (patch 165)

**Where it is asked.** "When is the match played?" (`ui/setup/MatchTimeScreen.kt`):
* **Quick match**: after the teams are chosen and **before the Playing XI** (`Screen.MatchTimeSelection`; Back from the Playing XI returns to it).
* **Series and tournaments** (a series is a custom tournament; custom tournaments and the game's own leagues and cups share `TournamentFlow`): when **Play match** is pressed, **before anything else** (`TPage.MatchTimePick`), then the Playing XI (the IPL: then the toss, then the Playing XI). Resuming a half-played match does not ask again. Matches the computer plays for the other teams are not affected.
* **Not in career mode** (My Player) and not in challenges (their matches are decided by the game).
* **A Test** (a quick Test, or a series Test) offers only **Morning** (a day match) and **Day-night**.

**What it does** (`WeatherSystem.generateWeatherForStadium(stadium, time)`, kept on `WeatherSnapshot.timeOfDay`):
* **Morning**: a day match; the weather is rolled 4 degrees cooler and a little more humid (8 points).
* **Afternoon**: a day match; 3 degrees hotter and drier (8 points less humid).
* **Evening** (Test: Day-night): a day-night match, **under lights**, 2 degrees cooler and slightly damper (4 points). Under lights the side batting second gets **dew** (the game's existing effect, `getStadiumMatchEffects`, `dewFactor`: the ball is harder to grip and easier to time). A morning or afternoon match has none.
* The pitch report before the toss and the match use the same roll, so what the commentators say is what is played (`MatchWeatherCache.chosenTime`: set by the screen, used by `forReport` and `take`, cleared when the match takes it and whenever Home opens). Match info says "A morning match", "An afternoon match" or "An evening match, under lights".
* **Honest limit**: the only effect on play is the existing dew for a match under lights; the temperature and humidity change the weather the pitch report describes (clear, humid, overcast) but the ball model does not use them. If you want mornings to help the seamers (or afternoons the spinners), that would be a new, measured balance change.
