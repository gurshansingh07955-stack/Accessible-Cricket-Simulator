# Bowl without the Continue step (patch 183)

After you tap **Bowl** the ball is bowled at once on Medium, Hard and Hardest. The result page (quality, actual length, swing, Continue) now shows on **Easy** only.

- `PitchingScreen(showResult = ...)`: true keeps the old page, false calls `onDeliveryResolved` straight from the Bowl tap.
- `MatchScreen` passes `settings.difficulty == Difficulty.EASY`, so changing the difficulty in Settings mid-match takes effect on the next ball.
- Net practice keeps the default (true).
- Side effect: on Medium and above you no longer hear the quality tier before the ball; the umpire and commentary still announce no balls.
